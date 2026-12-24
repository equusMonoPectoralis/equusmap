package api

import (
	"io"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"

	"github.com/equusMonoPectoralis/equusmap/server/internal/store"
)

func TestReach(t *testing.T) {
	var path, asked string
	engine := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		b, _ := io.ReadAll(r.Body)
		path, asked = r.URL.Path, string(b)
		io.WriteString(w, `{"type":"FeatureCollection","features":[]}`)
	}))
	defer engine.Close()
	s := &server{cfg: Config{ValhallaURL: engine.URL}, client: engine.Client()}
	call := func(body string) *httptest.ResponseRecorder {
		w := httptest.NewRecorder()
		s.reach(w, httptest.NewRequest("POST", "/api/v1/reach", strings.NewReader(body)), store.Device{})
		return w
	}
	if w := call(`{"lat":43.7,"lon":7.4,"costing":"pedestrian","minutes":15}`); w.Code != 200 || path != "/isochrone" || !strings.Contains(asked, `"contours":[{"time":15}]`) {
		t.Errorf("%d %s %s", w.Code, path, asked)
	}
	for _, bad := range []string{`{"lat":43.7,"lon":7.4,"costing":"auto","minutes":61}`, `{"lat":95,"lon":7.4,"costing":"auto","minutes":5}`, `{"lat":43.7,"lon":7.4,"costing":"truck","minutes":5}`} {
		if w := call(bad); w.Code != 400 {
			t.Errorf("%s: %d, want 400", bad, w.Code)
		}
	}
}
