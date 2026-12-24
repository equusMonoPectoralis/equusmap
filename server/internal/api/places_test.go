package api

import (
	"encoding/json"
	"fmt"
	"io"
	"math"
	"net/http"
	"net/http/httptest"
	"slices"
	"strings"
	"testing"
)

func at(name, city string, lat, lon float64) feature {
	return feature{"Feature", geometry{"Point", []float64{lon, lat}}, map[string]any{"name": name, "city": city, "osm_type": "N", "osm_id": name + city}}
}

func names(list []feature) string {
	var out []string
	for _, f := range list {
		out = append(out, fmt.Sprint(f.Properties["name"], "/", f.Properties["city"]))
	}
	return strings.Join(out, " ")
}

func TestWithoutNumber(t *testing.T) {
	for in, want := range map[string]string{
		"12 rue des Lilas": "rue des Lilas", "12 bis rue des Lilas": "rue des Lilas", "12b, rue des Lilas": "rue des Lilas", "3 avenue Foch 75016 Paris": "avenue Foch 75016 Paris",
		"rue des Lilas": "", "12": "", "75016 Paris": "", "8 mai 1945": "mai 1945", "12 13": "",
	} {
		if got := withoutNumber(in); got != want {
			t.Errorf("%q: %q, want %q", in, got, want)
		}
	}
}

func TestStreetNearbyComesBeforeTheSameNumberFarAway(t *testing.T) {
	here := point{49, 2}
	far, near := at("7", "Far", 49.2, 2), at("7", "Near", 49.001, 2)
	streets := []feature{at("Rue", "Near", 49.001, 2), at("Rue", "Near", 49.002, 2), at("Rue", "Far", 49.2, 2)}
	if got := names(nearerStreets([]feature{far}, streets, here)); got != "Rue/Near 7/Far" {
		t.Error(got)
	}
	if got := names(nearerStreets([]feature{near}, streets, here)); got != "7/Near" {
		t.Error(got)
	}
	if got := names(nearerStreets(nil, streets, here)); got != "Rue/Near Rue/Far" {
		t.Error(got)
	}
}

func TestTrack(t *testing.T) {
	// 0.1 degree of latitude to the north, then to the east.
	r := newTrack([]point{{49, 2}, {49.1, 2}, {49.1, 2.1}})
	if p, d := r.where(5566); math.Abs(p[0]-49.05) > 0.001 || d != 0 {
		t.Error(p, d)
	}
	if _, d := r.where(r.length()); d != 90 {
		t.Error(d)
	}
	if away, along := r.nearest(point{49.05, 2.01}); math.Abs(away-730) > 10 || math.Abs(along-5566) > 10 {
		t.Error(away, along)
	}
}

func TestSpreadKeepsPlacesAllAlong(t *testing.T) {
	var all []candidate
	for i := range 40 {
		all = append(all, candidate{away: float64(i), at: float64(i)}) // all in the first town
	}
	all = append(all, candidate{away: 900, at: 95_000})
	got := spread(all, 100_000, mostPlaces, func(c candidate) float64 { return c.away })
	if len(got) != mostPlaces || got[len(got)-1].at != 95_000 {
		t.Errorf("%d places, last at %v", len(got), got[len(got)-1].at)
	}
}

func TestAlongTellsWhereAndHowLong(t *testing.T) {
	engine := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path == "/reverse" {
			if r.URL.Query().Get("osm_tag") != "amenity:fuel" {
				t.Errorf("asked %s", r.URL.RawQuery)
			}
			// The same two places for each look: one on the way, one too far from it.
			json.NewEncoder(w).Encode(features{"FeatureCollection", []feature{at("On the way", "", 49.05, 2.001), at("Too far", "", 49.05, 2.05)}})
			return
		}
		body, _ := io.ReadAll(r.Body)
		seconds := 600
		if strings.Count(string(body), `"lat"`) == 3 {
			seconds = 720
		}
		fmt.Fprintf(w, `{"trip":{"summary":{"time":%d}}}`, seconds)
	}))
	defer engine.Close()
	e := setup(t, false)
	e.h = New(Config{DataDir: e.dir, PhotonURL: engine.URL, ValhallaURL: engine.URL}, e.db, e.log)
	w := e.do("POST", "/api/v1/along", `{"kind":"fuel","costing":"auto","points":[[49,2],[49.1,2]]}`)
	e.want(w, 200)
	var got features
	json.Unmarshal(w.Body.Bytes(), &got)
	if len(got.Features) != 1 || got.Features[0].Properties["detour_seconds"] != 120.0 || math.Abs(got.Features[0].Properties["along_meters"].(float64)-5566) > 10 {
		t.Errorf("%s", w.Body)
	}
	for _, bad := range []string{`{}`, `{"kind":"x","costing":"auto","points":[[49,2],[49.1,2]]}`, `{"kind":"fuel","costing":"auto","points":[[49,2]]}`, `{"kind":"fuel","costing":"auto","points":[[149,2],[49,2]]}`} {
		e.want(e.do("POST", "/api/v1/along", bad), 400)
	}
	e.want(e.do("GET", "/api/v1/nearby?kind=x&lat=1&lon=1", ""), 400)
}

func TestParseKinds(t *testing.T) {
	known, unknown := ParseKinds(" Fuel, rest;x shop,fuel")
	if !slices.Equal(known, []string{"fuel", "shop"}) || !slices.Equal(unknown, []string{"rest;x"}) {
		t.Errorf("known %v, unknown %v", known, unknown)
	}
	if none, _ := ParseKinds(""); none == nil || len(none) != 0 {
		t.Error("an empty list must be an empty JSON list")
	}
	if all, _ := ParseKinds("all"); len(all) != len(kinds)+len(notSearched) {
		t.Error("all is not all")
	}
}
