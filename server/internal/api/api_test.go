package api

import (
	"bytes"
	"encoding/binary"
	"encoding/json"
	"io"
	"log/slog"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"testing"
	"time"

	"github.com/equusMonoPectoralis/equusmap/server/internal/store"
)

type env struct {
	t     *testing.T
	h     http.Handler
	db    *store.Store
	logs  *bytes.Buffer
	token string
	seen  string
	dir   string
	log   *slog.Logger
}

func setup(t *testing.T, history bool) *env {
	t.Helper()
	e := &env{t: t, logs: &bytes.Buffer{}}
	var one sync.Mutex // some searches ask the engine twice at the same time
	engine := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		b, _ := io.ReadAll(r.Body)
		if r.URL.Path != "/status" {
			one.Lock()
			defer one.Unlock()
			e.seen = r.Method + " " + r.URL.String() + " " + string(b)
		}
		w.Write([]byte(`{"ok":true}`))
	}))
	t.Cleanup(engine.Close)
	dir := t.TempDir()
	os.MkdirAll(filepath.Join(dir, "map"), 0o755)
	os.WriteFile(filepath.Join(dir, "map", "region.pmtiles"), []byte("PMTiles-0123456789"), 0o644)
	os.MkdirAll(filepath.Join(dir, "fonts", "Noto Sans Regular"), 0o755)
	os.WriteFile(filepath.Join(dir, "fonts", "Noto Sans Regular", "0-255.pbf"), []byte("font"), 0o644)
	db, err := store.Open(filepath.Join(dir, "t.db"))
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { db.Close() })
	e.db, e.dir = db, dir
	e.log = slog.New(slog.NewTextHandler(e.logs, &slog.HandlerOptions{Level: slog.LevelDebug}))
	e.h = New(Config{Version: "test", DataDir: dir, RoutingDir: dir, FontsDir: filepath.Join(dir, "fonts"),
		PhotonURL: engine.URL, ValhallaURL: engine.URL, TransitURL: engine.URL, HistoryEnabled: history}, db,
		e.log)
	e.token = e.pair("me")
	return e
}

func (e *env) do(method, path, body string, header ...string) *httptest.ResponseRecorder {
	r := httptest.NewRequest(method, path, strings.NewReader(body))
	if e.token != "" {
		r.Header.Set("Authorization", "Bearer "+e.token)
	}
	for i := 0; i+1 < len(header); i += 2 {
		r.Header.Set(header[i], header[i+1])
	}
	w := httptest.NewRecorder()
	e.h.ServeHTTP(w, r)
	return w
}

func (e *env) pair(user string) string {
	e.t.Helper()
	code, err := e.db.NewPairing(user, time.Minute)
	if err != nil {
		e.t.Fatal(err)
	}
	w := e.do("POST", "/api/v1/pair", `{"code":"`+code+`","device_name":"Pixel"}`)
	var out struct{ Token string }
	json.Unmarshal(w.Body.Bytes(), &out)
	if w.Code != 201 || out.Token == "" {
		e.t.Fatalf("pair: %d %s", w.Code, w.Body)
	}
	return out.Token
}

func (e *env) want(w *httptest.ResponseRecorder, code int) {
	e.t.Helper()
	if w.Code != code {
		e.t.Fatalf("status %d, want %d: %s", w.Code, code, w.Body)
	}
}

func TestEverythingButHealthNeedsAToken(t *testing.T) {
	e := setup(t, true)
	e.token = ""
	e.want(e.do("GET", "/api/v1/health", ""), 200)
	for _, c := range [][2]string{
		{"GET", "/api/v1/offline"}, {"POST", "/api/v1/offline"}, {"GET", "/api/v1/offline/x"}, {"DELETE", "/api/v1/offline/x"}, {"GET", "/api/v1/offline/x/map.pmtiles"},
		{"GET", "/api/v1/devices"}, {"DELETE", "/api/v1/devices/x"}, {"POST", "/api/v1/favorites/sync"},
		{"GET", "/api/v1/trips"}, {"PUT", "/api/v1/trips/x"}, {"DELETE", "/api/v1/trips"}, {"DELETE", "/api/v1/data"},
		{"GET", "/api/v1/search?q=a"}, {"GET", "/api/v1/reverse?lat=1&lon=1"}, {"GET", "/api/v1/nearby?kind=fuel&lat=1&lon=1"}, {"POST", "/api/v1/along"}, {"POST", "/api/v1/route"}, {"POST", "/api/v1/reach"}, {"POST", "/api/v1/transit"},
		{"GET", "/api/v1/region"}, {"GET", "/map/region.pmtiles"}, {"GET", "/map/styles/light.json"}, {"GET", "/map/fonts/a/0-255.pbf"},
	} {
		if w := e.do(c[0], c[1], "{}"); w.Code != 401 {
			t.Errorf("%s %s: %d, want 401", c[0], c[1], w.Code)
		}
	}
}

func TestPairingAttemptsAreLimited(t *testing.T) {
	e := setup(t, false)
	for range 10 {
		e.want(e.do("POST", "/api/v1/pair", `{"code":"WRONG","device_name":"x"}`), 403)
	}
	e.want(e.do("POST", "/api/v1/pair", `{"code":"WRONG","device_name":"x"}`), 429)
	// A stranger cannot keep the owner out.
	code, err := e.db.NewPairing("me", time.Minute)
	if err != nil {
		t.Fatal(err)
	}
	e.want(e.do("POST", "/api/v1/pair", `{"code":"`+code+`","device_name":"x"}`), 201)
	e.want(e.do("POST", "/api/v1/pair", `{"code":"`+code+`","device_name":"x"}`), 429)
}

func TestLogsHoldNoPersonalData(t *testing.T) {
	e := setup(t, false)
	e.want(e.do("GET", "/api/v1/search?q=ruesecrete&lat=48.123456&lon=2.654321", ""), 200)
	e.want(e.do("POST", "/api/v1/route", `{"locations":[{"lat":48.123456,"lon":2.654321}]}`), 200)
	e.want(e.do("GET", "/api/v1/search?q=7+ruesecrete&lat=48.123456&lon=2.654321", ""), 200)
	e.want(e.do("GET", "/api/v1/nearby?kind=fuel&lat=48.123456&lon=2.654321", ""), 200)
	e.want(e.do("POST", "/api/v1/along", `{"kind":"fuel","costing":"auto","points":[[48.123456,2.654321],[48.2,2.7]]}`), 200)
	e.do("GET", "/unknown/ruesecrete", "")
	for _, private := range []string{"ruesecrete", "48.123456", "2.654321", e.token} {
		if strings.Contains(e.logs.String(), private) {
			t.Errorf("logs contain %q:\n%s", private, e.logs)
		}
	}
}

func TestSearchForwardsOnlyKnownParameters(t *testing.T) {
	e := setup(t, false)
	e.want(e.do("GET", "/api/v1/search?q=gare&limit=5&lang=fr&debug=1", ""), 200)
	if e.seen != "GET /api?lang=fr&limit=5&q=gare " {
		t.Fatalf("forwarded %q", e.seen)
	}
	e.want(e.do("GET", "/api/v1/search?q=", ""), 400)
	e.want(e.do("GET", "/api/v1/reverse?lat=NaN&lon=0", ""), 400)
	e.want(e.do("POST", "/api/v1/route", "[]"), 400)
	e.want(e.do("POST", "/api/v1/route", `{"a":"`+strings.Repeat("x", 70000)+`"}`), 413)
}

func TestTilesSupportRanges(t *testing.T) {
	e := setup(t, false)
	w := e.do("GET", "/map/region.pmtiles", "", "Range", "bytes=0-6")
	e.want(w, 206)
	if w.Body.String() != "PMTiles" || w.Header().Get("ETag") == "" {
		t.Fatalf("got %q %v", w.Body, w.Header())
	}
}

func TestStylesPointOnlyToThisServer(t *testing.T) {
	e := setup(t, false)
	for _, name := range []string{"light", "dark"} {
		w := e.do("GET", "/map/styles/"+name+".json", "", "X-Forwarded-Proto", "https")
		e.want(w, 200)
		body := w.Body.String()
		if !json.Valid([]byte(body)) || strings.Contains(body, "{base}") {
			t.Fatalf("invalid %s style", name)
		}
		rest := strings.NewReplacer("https://example.com/", "", "https://www.openstreetmap.org/copyright", "",
			"https://openmaptiles.org/", "").Replace(body)
		rest = strings.ReplaceAll(rest, `"pmtiles://`, `"`)
		if strings.Contains(rest, "://") {
			t.Errorf("%s style uses another host", name)
		}
	}
	e.want(e.do("GET", "/map/styles/none.json", ""), 404)
}

func TestFontsCannotEscapeTheirFolder(t *testing.T) {
	e := setup(t, false)
	e.want(e.do("GET", "/map/fonts/Noto%20Sans%20Regular/0-255.pbf", ""), 200)
	for _, path := range []string{"/map/fonts/..%2ffonts%2fNoto%20Sans%20Regular/0-255.pbf", "/map/fonts/Noto%20Sans%20Regular/..%2f0-255.pbf"} {
		e.want(e.do("GET", path, ""), 404)
	}
}

func TestHistoryIsOffByDefault(t *testing.T) {
	trip := `{"started_at":1,"data":{"km":3}}`
	e := setup(t, false)
	e.want(e.do("PUT", "/api/v1/trips/t1", trip), 403)
	e.want(e.do("DELETE", "/api/v1/trips", ""), 204) // erasing always works
	e = setup(t, true)
	e.want(e.do("PUT", "/api/v1/trips/t1", trip), 204)
	if w := e.do("GET", "/api/v1/trips", ""); !strings.Contains(w.Body.String(), `"km":3`) {
		t.Fatal(w.Body)
	}
}

func TestDeleteDataRevokesAccess(t *testing.T) {
	e := setup(t, false)
	e.want(e.do("POST", "/api/v1/favorites/sync", `{"since":0,"changes":[{"id":"a","data":{ "n": 1 }}]}`), 200)
	e.want(e.do("DELETE", "/api/v1/data", ""), 204)
	e.want(e.do("GET", "/api/v1/devices", ""), 401)
}

func TestStyleUsesTheAddressOfThePhone(t *testing.T) {
	e := setup(t, false)
	if b := e.do("GET", "/map/styles/light.json?base=http://192.168.1.5:8080/", "").Body.String(); !strings.Contains(b, `"pmtiles://http://192.168.1.5:8080/map/tiles/`) {
		t.Error("base ignored")
	}
	if b := e.do("GET", "/map/styles/light.json?base=javascript:x", "").Body.String(); !strings.Contains(b, `"pmtiles://http://example.com/map`) {
		t.Error("invalid base accepted")
	}
}

func TestRegionBounds(t *testing.T) {
	e := setup(t, false)
	e.want(e.do("GET", "/api/v1/region", ""), 500) // the sample file is too short
	head := make([]byte, 127)
	copy(head, "PMTiles\x03")
	for i, v := range []int32{-14000000, 481000000, 35000000, 492000000} {
		binary.LittleEndian.PutUint32(head[102+4*i:], uint32(v))
	}
	os.WriteFile(filepath.Join(e.dir, "map", "region.pmtiles"), head, 0o644)
	if got := strings.TrimSpace(e.do("GET", "/api/v1/region", "").Body.String()); !strings.HasPrefix(got, `{"data":"`) || !strings.HasSuffix(got, `","east":3.5,"north":49.2,"south":48.1,"west":-1.4}`) {
		t.Error(got)
	}
}
