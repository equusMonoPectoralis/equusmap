// Package api is the single HTTP entry point of an equusMap server.
package api

import (
	"bytes"
	"context"
	"embed"
	"encoding/binary"
	"encoding/json"
	"errors"
	"io"
	"log/slog"
	"net/http"
	"net/url"
	"os"
	"path/filepath"
	"regexp"
	"strconv"
	"strings"
	"sync"
	"time"

	"github.com/equusMonoPectoralis/equusmap/server/internal/store"
)

// APIVersion changes only when an older app can no longer talk to the server.
const APIVersion = 1

//go:embed styles/*.json
var styles embed.FS

type Config struct {
	Version, DataDir, RoutingDir, FontsDir, PublicURL, PhotonURL, ValhallaURL, TransitURL string
	HistoryEnabled                                                                        bool
	SearchOff, RoutingOff, TransitOff                                                     bool   // not wanted on this server
	Region                                                                                string // first map, from REGION
	Shown                                                                                 Shown  // places shown by default
}

type server struct {
	cfg    Config
	db     *store.Store
	log    *slog.Logger
	client *http.Client
	pairs  limiter
	areas  areas
	states states
}

type handler func(http.ResponseWriter, *http.Request, store.Device)

func New(cfg Config, db *store.Store, log *slog.Logger) http.Handler {
	s := &server{cfg: cfg, db: db, log: log, client: &http.Client{Timeout: 30 * time.Second}}
	s.areas.clean(s.areasDir())
	m := http.NewServeMux()
	m.HandleFunc("GET /api/v1/health", s.health)
	m.HandleFunc("POST /api/v1/pair", s.pair)
	for pattern, h := range map[string]handler{
		"GET /api/v1/devices":                     s.devices,
		"DELETE /api/v1/devices/{id}":             s.revoke,
		"POST /api/v1/favorites/sync":             s.syncFavorites,
		"GET /api/v1/trips":                       s.history(s.trips),
		"PUT /api/v1/trips/{id}":                  s.history(s.addTrip),
		"DELETE /api/v1/trips":                    s.deleteTrips,
		"DELETE /api/v1/data":                     s.deleteData,
		"GET /api/v1/search":                      s.search,
		"GET /api/v1/reverse":                     s.reverse,
		"GET /api/v1/nearby":                      s.nearby,
		"POST /api/v1/along":                      s.along,
		"POST /api/v1/route":                      s.route,
		"POST /api/v1/reach":                      s.reach,
		"POST /api/v1/transit":                    s.transit,
		"GET /api/v1/region":                      s.region,
		"GET /api/v1/setup":                       s.setupState,
		"PUT /api/v1/setup":                       s.choose,
		"GET /api/v1/regions":                     s.regions,
		"GET /api/v1/offline":                     s.areaSize,
		"POST /api/v1/offline":                    s.cutArea,
		"GET /api/v1/offline/{id}":                s.areaState,
		"DELETE /api/v1/offline/{id}":             s.dropArea,
		"GET /api/v1/offline/{id}/{file}":         s.areaFile,
		"GET /map/region.pmtiles":                 s.tiles,
		"GET /map/tiles/{version}/region.pmtiles": s.tiles,
		"GET /map/styles/{name}":                  s.style,
		"GET /map/fonts/{font}/{range}":           s.font,
	} {
		m.HandleFunc(pattern, s.auth(h))
	}
	m.HandleFunc("/", func(w http.ResponseWriter, _ *http.Request) { fail(w, 404, "not_found", "Not found") })
	return s.logged(m)
}

func reply(w http.ResponseWriter, status int, v any) {
	w.Header().Set("Content-Type", "application/json")
	w.Header().Set("Cache-Control", "no-store")
	w.WriteHeader(status)
	json.NewEncoder(w).Encode(v)
}

func fail(w http.ResponseWriter, status int, code, message string) {
	reply(w, status, map[string]any{"error": map[string]string{"code": code, "message": message}})
}

func (s *server) internal(w http.ResponseWriter, err error) {
	s.log.Error("internal error", "error", err)
	fail(w, 500, "internal", "Internal server error")
}

type recorder struct {
	http.ResponseWriter
	status int
}

func (r *recorder) WriteHeader(c int)           { r.status = c; r.ResponseWriter.WriteHeader(c) }
func (r *recorder) Unwrap() http.ResponseWriter { return r.ResponseWriter }

// logged records the route pattern only: a URL, query, address or token could
// reveal where someone is or what they looked for.
func (s *server) logged(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		start, rec := time.Now(), &recorder{w, 200}
		w.Header().Set("X-Content-Type-Options", "nosniff")
		next.ServeHTTP(rec, r)
		level := slog.LevelInfo
		if r.Pattern == "GET /api/v1/health" || strings.HasPrefix(r.Pattern, "GET /map/") {
			level = slog.LevelDebug
		}
		s.log.Log(context.Background(), level, "request",
			"route", r.Pattern, "status", rec.status, "ms", time.Since(start).Milliseconds())
	})
}

func (s *server) auth(h handler) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		token, ok := strings.CutPrefix(r.Header.Get("Authorization"), "Bearer ")
		if !ok || token == "" {
			fail(w, 401, "unauthorized", "Missing device token")
			return
		}
		d, err := s.db.Authenticate(token)
		if errors.Is(err, store.ErrNotFound) {
			fail(w, 401, "unauthorized", "Unknown or revoked device token")
			return
		} else if err != nil {
			s.internal(w, err)
			return
		}
		h(w, r, d)
	}
}

func read(w http.ResponseWriter, r *http.Request, limit int64, v any) bool {
	err := json.NewDecoder(http.MaxBytesReader(w, r.Body, limit)).Decode(v)
	var big *http.MaxBytesError
	if errors.As(err, &big) {
		fail(w, 413, "too_large", "Request too large")
	} else if err != nil {
		fail(w, 400, "bad_request", "Invalid JSON body")
	}
	return err == nil
}

// limiter counts the failed pairings of the last minute, for the whole server.
type limiter struct {
	sync.Mutex
	window time.Time
	fails  int
}

// fail counts one more, and tells whether there were too many.
func (l *limiter) fail() bool {
	l.Lock()
	defer l.Unlock()
	if time.Since(l.window) > time.Minute {
		l.window, l.fails = time.Now(), 0
	}
	l.fails++
	return l.fails > 10
}

func (s *server) pair(w http.ResponseWriter, r *http.Request) {
	var in struct {
		Code   string `json:"code"`
		Device string `json:"device_name"`
	}
	if !read(w, r, 4096, &in) {
		return
	}
	in.Device = strings.TrimSpace(in.Device)
	if in.Device == "" || len(in.Device) > 100 {
		fail(w, 400, "bad_request", "device_name must have 1 to 100 characters")
		return
	}
	d, token, err := s.db.Pair(in.Code, in.Device)
	if errors.Is(err, store.ErrInvalidCode) {
		// A right code always works: a stranger who sends wrong ones must not lock the owner out.
		// Guessing 80 random bits within the ten minutes of a code is out of reach.
		if s.pairs.fail() {
			w.Header().Set("Retry-After", "60")
			fail(w, 429, "too_many_attempts", "Too many failed attempts, wait a minute")
			return
		}
		fail(w, 403, "invalid_code", "This pairing code is wrong, expired or already used")
		return
	} else if err != nil {
		s.internal(w, err)
		return
	}
	reply(w, 201, map[string]any{"token": token, "device": d})
}

func (s *server) devices(w http.ResponseWriter, _ *http.Request, d store.Device) {
	list, err := s.db.Devices(d.UserID)
	if err != nil {
		s.internal(w, err)
		return
	}
	for i := range list {
		list[i].Current = list[i].ID == d.ID
	}
	reply(w, 200, map[string]any{"devices": list})
}

func (s *server) done(w http.ResponseWriter, err error) {
	if errors.Is(err, store.ErrNotFound) {
		fail(w, 404, "not_found", "Not found")
	} else if err != nil {
		s.internal(w, err)
	} else {
		w.WriteHeader(204)
	}
}

func (s *server) revoke(w http.ResponseWriter, r *http.Request, d store.Device) {
	s.done(w, s.db.Revoke(d.UserID, r.PathValue("id")))
}

var validID = regexp.MustCompile(`^[A-Za-z0-9_-]{1,64}$`)

func isObject(b json.RawMessage) bool { return len(b) > 1 && b[0] == '{' }

func (s *server) syncFavorites(w http.ResponseWriter, r *http.Request, d store.Device) {
	var in struct {
		Since   int64            `json:"since"`
		Changes []store.Favorite `json:"changes"`
	}
	if !read(w, r, 4<<20, &in) {
		return
	}
	for i, c := range in.Changes {
		if !validID.MatchString(c.ID) || (!c.Deleted && !isObject(c.Data)) || len(c.Data) > 16384 {
			fail(w, 400, "bad_request", "Invalid favorite")
			return
		}
		if !c.Deleted {
			var b bytes.Buffer
			json.Compact(&b, c.Data) // already validated by the decoder
			in.Changes[i].Data = b.Bytes()
		}
	}
	res, err := s.db.SyncFavorites(d.UserID, in.Since, in.Changes)
	if err != nil {
		s.internal(w, err)
		return
	}
	reply(w, 200, res)
}

func (s *server) history(h handler) handler {
	return func(w http.ResponseWriter, r *http.Request, d store.Device) {
		if !s.cfg.HistoryEnabled {
			fail(w, 403, "history_disabled", "Trip history is disabled on this server")
			return
		}
		h(w, r, d)
	}
}

func (s *server) trips(w http.ResponseWriter, _ *http.Request, d store.Device) {
	t, err := s.db.Trips(d.UserID)
	if err != nil {
		s.internal(w, err)
		return
	}
	reply(w, 200, map[string]any{"trips": t})
}

func (s *server) addTrip(w http.ResponseWriter, r *http.Request, d store.Device) {
	var t store.Trip
	if !read(w, r, 4<<20, &t) {
		return
	}
	t.ID = r.PathValue("id")
	if !validID.MatchString(t.ID) || t.StartedAt <= 0 || !isObject(t.Data) {
		fail(w, 400, "bad_request", "Invalid trip")
		return
	}
	s.done(w, s.db.AddTrip(d.UserID, t))
}

func (s *server) deleteTrips(w http.ResponseWriter, _ *http.Request, d store.Device) {
	s.done(w, s.db.DeleteTrips(d.UserID))
}

func (s *server) deleteData(w http.ResponseWriter, _ *http.Request, d store.Device) {
	s.done(w, s.db.DeleteUser(d.UserID))
}

func coordinate(q url.Values, key string, max float64) (string, bool) {
	f, err := strconv.ParseFloat(q.Get(key), 64)
	if err != nil || !(f >= -max && f <= max) {
		return "", false
	}
	return strconv.FormatFloat(f, 'f', 6, 64), true
}

var validLang = regexp.MustCompile(`^[a-z]{2}$`)

func common(in url.Values) url.Values {
	out := url.Values{"limit": {"10"}}
	if n, err := strconv.Atoi(in.Get("limit")); err == nil && n > 0 && n <= 20 {
		out.Set("limit", strconv.Itoa(n))
	}
	if l := in.Get("lang"); validLang.MatchString(l) {
		out.Set("lang", l)
	}
	return out
}

func (s *server) search(w http.ResponseWriter, r *http.Request, _ store.Device) {
	if refused(w, s.cfg.SearchOff, "SEARCH_ENABLED") {
		return
	}
	in := r.URL.Query()
	q := strings.TrimSpace(in.Get("q"))
	if q == "" || len(q) > 300 {
		fail(w, 400, "bad_request", "q must have 1 to 300 characters")
		return
	}
	out := common(in)
	out.Set("q", q)
	lat, ok1 := coordinate(in, "lat", 90)
	lon, ok2 := coordinate(in, "lon", 180)
	if ok1 && ok2 {
		out.Set("lat", lat)
		out.Set("lon", lon)
		// What is around comes first, but a famous place or a city keeps its rank.
		out.Set("zoom", "14")
		out.Set("location_bias_scale", "0.2")
		if street := withoutNumber(q); street != "" {
			s.searchHouse(w, r, out, street)
			return
		}
	}
	s.forward(w, r, "search", "GET", s.cfg.PhotonURL+"/api?"+out.Encode(), nil)
}

func (s *server) reverse(w http.ResponseWriter, r *http.Request, _ store.Device) {
	if refused(w, s.cfg.SearchOff, "SEARCH_ENABLED") {
		return
	}
	in := r.URL.Query()
	lat, ok1 := coordinate(in, "lat", 90)
	lon, ok2 := coordinate(in, "lon", 180)
	if !ok1 || !ok2 {
		fail(w, 400, "bad_request", "lat and lon are required")
		return
	}
	out := common(in)
	out.Set("lat", lat)
	out.Set("lon", lon)
	s.forward(w, r, "search", "GET", s.cfg.PhotonURL+"/reverse?"+out.Encode(), nil)
}

func (s *server) route(w http.ResponseWriter, r *http.Request, _ store.Device) {
	if refused(w, s.cfg.RoutingOff, "ROUTING_ENABLED") {
		return
	}
	var body json.RawMessage
	if !read(w, r, 65536, &body) {
		return
	}
	if !isObject(body) {
		fail(w, 400, "bad_request", "A JSON object is required")
		return
	}
	s.forward(w, r, "routing", "POST", s.cfg.ValhallaURL+"/route", bytes.NewReader(body))
}

func (s *server) forward(w http.ResponseWriter, r *http.Request, name, method, target string, body io.Reader) {
	req, err := http.NewRequestWithContext(r.Context(), method, target, body)
	if err != nil {
		fail(w, 500, "internal", "Internal server error")
		return
	}
	req.Header.Set("Content-Type", "application/json")
	res, err := s.client.Do(req)
	if err != nil {
		if r.Context().Err() == nil {
			s.unavailable(w, name)
		}
		return
	}
	defer res.Body.Close()
	if res.StatusCode >= 500 {
		s.log.Warn("service error", "service", name, "status", res.StatusCode)
	}
	w.Header().Set("Content-Type", "application/json")
	w.Header().Set("Cache-Control", "no-store")
	w.WriteHeader(res.StatusCode)
	io.Copy(w, res.Body)
}

func (s *server) tilesPath() string { return filepath.Join(s.cfg.DataDir, "map", "region.pmtiles") }

// mapVersion changes with the map file. It is part of the address of the tiles:
// a phone that mixed the index of a map with the tiles of the next one would show holes.
func (s *server) mapVersion() string {
	st, err := os.Stat(s.tilesPath())
	if err != nil {
		return ""
	}
	return versionOf(st)
}

func versionOf(st os.FileInfo) string {
	return strconv.FormatInt(st.ModTime().UnixNano(), 36) + "-" + strconv.FormatInt(st.Size(), 36)
}

func (s *server) tiles(w http.ResponseWriter, r *http.Request, _ store.Device) {
	f, err := os.Open(s.tilesPath())
	if err != nil {
		fail(w, 503, "service_unavailable", "The map is still being prepared")
		return
	}
	defer f.Close()
	st, err := f.Stat()
	if err != nil {
		s.internal(w, err)
		return
	}
	version := versionOf(st)
	w.Header().Set("Cache-Control", "private, no-cache")
	if asked := r.PathValue("version"); asked != "" {
		if asked != version {
			w.Header().Set("Cache-Control", "no-store")
			fail(w, 404, "map_replaced", "The server has a newer map")
			return
		}
		w.Header().Set("Cache-Control", "private, max-age=604800")
	}
	w.Header().Set("Content-Type", "application/vnd.pmtiles")
	w.Header().Set("ETag", `"`+version+`"`)
	http.ServeContent(w, r, "", st.ModTime(), f)
}

// region reads the bounds stored at a fixed place in the PMTiles v3 header.
func (s *server) region(w http.ResponseWriter, _ *http.Request, _ store.Device) {
	f, err := os.Open(s.tilesPath())
	if err != nil {
		fail(w, 503, "service_unavailable", "The map is still being prepared")
		return
	}
	defer f.Close()
	head := make([]byte, 127)
	if _, err := io.ReadFull(f, head); err != nil || string(head[:7]) != "PMTiles" || head[7] != 3 {
		s.internal(w, errors.New("unreadable map file"))
		return
	}
	degrees := func(at int) float64 { return float64(int32(binary.LittleEndian.Uint32(head[at:]))) / 1e7 }
	reply(w, 200, map[string]any{"west": degrees(102), "south": degrees(106), "east": degrees(110), "north": degrees(114), "data": s.dataVersion()})
}

// base is the address written in styles. A phone may reach the server by its
// home address or its public one, so it says which one it uses.
func (s *server) base(r *http.Request) string {
	if u, err := url.Parse(r.URL.Query().Get("base")); err == nil && (u.Scheme == "http" || u.Scheme == "https") && u.Host != "" && u.RawQuery == "" {
		return strings.TrimRight(u.String(), "/")
	}
	if s.cfg.PublicURL != "" {
		return strings.TrimRight(s.cfg.PublicURL, "/")
	}
	scheme := "http"
	if r.TLS != nil || r.Header.Get("X-Forwarded-Proto") == "https" {
		scheme = "https"
	}
	return scheme + "://" + r.Host
}

func (s *server) style(w http.ResponseWriter, r *http.Request, _ store.Device) {
	b, err := styles.ReadFile("styles/" + filepath.Base(r.PathValue("name")))
	if err != nil {
		fail(w, 404, "not_found", "Unknown style")
		return
	}
	base, _ := json.Marshal(s.base(r))
	w.Header().Set("Content-Type", "application/json")
	w.Header().Set("Cache-Control", "private, no-cache")
	b = bytes.ReplaceAll(b, []byte("{base}/map/region.pmtiles"), []byte("{base}/map/tiles/"+s.mapVersion()+"/region.pmtiles"))
	w.Write(bytes.ReplaceAll(b, []byte("{base}"), base[1:len(base)-1]))
}

var validRange = regexp.MustCompile(`^\d{1,5}-\d{1,5}\.pbf$`)

func (s *server) font(w http.ResponseWriter, r *http.Request, _ store.Device) {
	font, rng := r.PathValue("font"), r.PathValue("range")
	if strings.ContainsAny(font, `/\`) || strings.HasPrefix(font, ".") || !validRange.MatchString(rng) {
		fail(w, 404, "not_found", "Unknown font")
		return
	}
	b, err := os.ReadFile(filepath.Join(s.cfg.FontsDir, font, rng))
	if err != nil {
		fail(w, 404, "not_found", "Unknown font")
		return
	}
	w.Header().Set("Content-Type", "application/x-protobuf")
	w.Header().Set("Cache-Control", "private, max-age=604800")
	w.Write(b)
}
