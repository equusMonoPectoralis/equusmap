package api

import (
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"

	"github.com/equusMonoPectoralis/equusmap/server/internal/offline"
)

func TestServiceStates(t *testing.T) {
	e := setup(t, false)
	ok := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, _ *http.Request) { w.Write([]byte("{}")) }))
	defer ok.Close()
	gone := "http://127.0.0.1:1"
	file := func(name, text string) {
		p := filepath.Join(e.dir, name)
		os.WriteFile(p, []byte(text), 0o644)
		os.Chtimes(p, time.Now().Add(-time.Hour), time.Now().Add(-time.Hour))
	}
	file("status.json", `{"state":"ready"}`)
	file("transit.json", `[{"name":"City"}]`)
	health := func(c Config) string {
		c.DataDir, c.RoutingDir = e.dir, e.dir
		e.h = New(c, e.db, e.log)
		return e.do("GET", "/api/v1/health", "").Body.String()
	}
	has := func(got string, want ...string) {
		t.Helper()
		for _, w := range want {
			if !strings.Contains(got, w) {
				t.Errorf("no %s in %s", w, got)
			}
		}
	}
	has(health(Config{PhotonURL: ok.URL, ValhallaURL: ok.URL, TransitURL: ok.URL}), `"status":"ok"`, `"transit":"ok"`)

	// Public transport breaks down: everything else goes on.
	has(health(Config{PhotonURL: ok.URL, ValhallaURL: ok.URL, TransitURL: gone}), `"status":"degraded"`, `"transit":"down"`, `"routing":"ok"`)
	journey := `{"from":{"lat":48.85,"lon":2.35},"to":{"lat":48.89,"lon":2.23}}`
	has(e.do("POST", "/api/v1/transit", journey).Body.String(), "service_down")
	e.want(e.do("POST", "/api/v1/route", `{}`), 200)

	// Turned off: not a problem.
	off := health(Config{PhotonURL: gone, ValhallaURL: gone, TransitURL: gone, SearchOff: true, RoutingOff: true, TransitOff: true})
	has(off, `"status":"ok"`, `"search":"off"`, `"routing":"off"`, `"transit":"off"`)
	for _, c := range [][3]string{{"GET", "/api/v1/search?q=a", ""}, {"GET", "/api/v1/reverse?lat=1&lon=1", ""}, {"POST", "/api/v1/route", "{}"}, {"POST", "/api/v1/transit", journey}} {
		w := e.do(c[0], c[1], c[2])
		e.want(w, 501)
		has(w.Body.String(), "service_off")
	}

	// Being prepared: not a breakdown either.
	file("status.json", `{"state":"preparing"}`)
	has(health(Config{PhotonURL: gone, ValhallaURL: gone, TransitURL: ok.URL}), `"status":"preparing"`, `"search":"preparing"`)
	file("status.json", `{"state":"ready"}`)
	file(".ready", "new")
	file(".built", "old")
	has(health(Config{PhotonURL: ok.URL, ValhallaURL: "http://valhalla:1", TransitURL: ok.URL}), `"routing":"preparing"`)
	file(".built", "new\n")
	has(health(Config{PhotonURL: ok.URL, ValhallaURL: "http://valhalla:1", TransitURL: ok.URL}), `"routing":"down"`)
	file("transit.json", `[]`)
	has(health(Config{PhotonURL: ok.URL, ValhallaURL: ok.URL, TransitURL: gone}), `"status":"ok"`, `"transit":"none"`)
	if strings.Contains(e.logs.String(), "48.8") {
		t.Error("position in the logs")
	}
}

func TestAreaWithoutSearchAndRoads(t *testing.T) {
	e := setup(t, false)
	s := &server{cfg: Config{DataDir: e.dir, RoutingDir: filepath.Join(e.dir, "none"), SearchOff: true, RoutingOff: true}}
	for _, write := range []func() error{
		func() error {
			_, err := writePart(filepath.Join(e.dir, "a"), true, s.writeRoads(offline.Bounds{West: 1, South: 1, East: 2, North: 2}))
			return err
		},
		func() error {
			_, err := writePart(filepath.Join(e.dir, "b"), true, s.writePlaces(offline.Bounds{West: 1, South: 1, East: 2, North: 2}))
			return err
		},
	} {
		if err := write(); err != nil {
			t.Error(err)
		}
	}
}

// The index of a map must never be used with the tiles of the next one.
func TestMapReplaced(t *testing.T) {
	e := setup(t, false)
	address := func() string {
		_, rest, _ := strings.Cut(e.do("GET", "/map/styles/light.json?base=http://x", "").Body.String(), `"pmtiles://http://x`)
		path, _, _ := strings.Cut(rest, `"`)
		return path
	}
	old := address()
	e.want(e.do("GET", old, ""), 200)
	os.WriteFile(filepath.Join(e.dir, "map", "region.pmtiles"), []byte("PMTiles-another-map"), 0o644)
	w := e.do("GET", old, "", "Range", "bytes=0-6")
	e.want(w, 404)
	if now := address(); now == old {
		t.Error("same address for another map")
	} else {
		e.want(e.do("GET", now, ""), 200)
	}
}
