// Package api is the single HTTP entry point of an equusMap server.
package api

import (
	"context"
	"embed"
	"encoding/json"
	"errors"
	"log/slog"
	"net/http"
	"strings"
	"time"

	"github.com/equusMonoPectoralis/equusmap/server/internal/kinds"
	"github.com/equusMonoPectoralis/equusmap/server/internal/store"
)

// APIVersion changes only when an older app can no longer talk to the server.
const APIVersion = 1

//go:embed styles/*.json
var styles embed.FS

type Config struct {
	Version, DataDir, RoutingDir, FontsDir, PublicURL, PhotonURL, ValhallaURL, TransitURL string
	HistoryEnabled                                                                        bool
	SearchOff, RoutingOff, TransitOff                                                     bool        // not wanted on this server
	Region                                                                                string      // first map, from REGION
	Shown                                                                                 kinds.Shown // places shown by default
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
