package api

import (
	"fmt"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func TestTransit(t *testing.T) {
	e := setup(t, false)
	ask := `{"from":{"lat":48.8566,"lon":2.3522},"to":{"lat":48.8924,"lon":2.236},"time":"2026-12-24T12:00:00Z"}`
	e.want(e.do("POST", "/api/v1/transit", ask), 404) // no timetable
	os.WriteFile(filepath.Join(e.dir, "transit.json"), []byte(`[{"name":"City","license":"ODbL"}]`), 0o644)
	e.want(e.do("POST", "/api/v1/transit", `{"from":{"lat":148,"lon":2},"to":{"lat":48,"lon":2}}`), 400)
	w := e.do("POST", "/api/v1/transit", ask)
	e.want(w, 200) // the engine answers without any journey
	if b := w.Body.String(); !strings.Contains(b, `"journeys":[]`) || !strings.Contains(b, `"City"`) {
		t.Error(b)
	}
	if !strings.Contains(e.seen, "fromPlace=48.856600%2C2.352200") || !strings.Contains(e.seen, "time=2026-12-24T12%3A00%3A00Z") {
		t.Error(e.seen)
	}
	if strings.Contains(e.logs.String(), "48.85") {
		t.Error("position in the logs")
	}
	if b := e.do("GET", "/api/v1/health", "").Body.String(); !strings.Contains(b, `"transit":"ok"`) {
		t.Error(b)
	}
	e.token = ""
	e.want(e.do("POST", "/api/v1/transit", ask), 401)
}

func TestTransitArriveBy(t *testing.T) {
	e := setup(t, false)
	engine := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, _ *http.Request) {
		var list []string
		for h := 1; h <= 9; h++ {
			list = append(list, fmt.Sprintf(`{"startTime":"2026-12-24T0%d:00:00Z","endTime":"2026-12-24T0%d:30:00Z"}`, h, h))
		}
		fmt.Fprintf(w, `{"itineraries":[%s]}`, strings.Join(list, ","))
	}))
	defer engine.Close()
	os.WriteFile(filepath.Join(e.dir, "transit.json"), []byte(`[{"name":"City"}]`), 0o644)
	e.h = New(Config{DataDir: e.dir, TransitURL: engine.URL}, e.db, e.log)
	b := e.do("POST", "/api/v1/transit", `{"from":{"lat":1,"lon":1},"to":{"lat":2,"lon":2},"time":"2026-12-24T10:00:00Z","arrive":true}`).Body.String()
	if !strings.HasPrefix(b, `{"journeys":[{"startTime":"2026-12-24T09:00:00Z"`) || strings.Contains(b, "T01:00:00Z") {
		t.Error(b)
	}
}

func TestTransitKeepsOnlyWhatIsShown(t *testing.T) {
	e := setup(t, false)
	engine := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, _ *http.Request) {
		w.Write([]byte(`{"itineraries":[{"startTime":"2026-12-24T12:06:00Z","endTime":"2026-12-24T12:34:00Z","transfers":0,"legs":[{"mode":"SUBWAY","displayName":"1","tripId":"secret","from":{"name":"A"},"to":{"name":"B"},"startTime":"2026-12-24T12:09:00Z","endTime":"2026-12-24T12:29:00Z","legGeometry":{"points":"xx","precision":6}}]}]}`))
	}))
	defer engine.Close()
	os.WriteFile(filepath.Join(e.dir, "transit.json"), []byte(`[{"name":"City"}]`), 0o644)
	e.h = New(Config{DataDir: e.dir, TransitURL: engine.URL}, e.db, e.log)
	b := e.do("POST", "/api/v1/transit", `{"from":{"lat":1,"lon":1},"to":{"lat":2,"lon":2}}`).Body.String()
	if !strings.Contains(b, `"displayName":"1"`) || strings.Contains(b, "secret") {
		t.Error(b)
	}
}
