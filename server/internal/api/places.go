package api

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"maps"
	"math"
	"net/http"
	"net/url"
	"regexp"
	"slices"
	"strconv"
	"strings"
	"sync"
	"unicode"

	"github.com/equusMonoPectoralis/equusmap/server/internal/store"
)

// kinds are the places the app can ask for, with their OpenStreetMap tags.
var kinds = map[string][]string{
	"fuel":        {"amenity:fuel"},
	"charging":    {"amenity:charging_station"},
	"atm":         {"amenity:atm"},
	"bank":        {"amenity:bank"},
	"hotel":       {"tourism:hotel", "tourism:motel", "tourism:hostel", "tourism:guest_house"},
	"restaurant":  {"amenity:restaurant", "amenity:fast_food"},
	"cafe":        {"amenity:cafe", "amenity:bar", "amenity:pub"},
	"supermarket": {"shop:supermarket", "shop:convenience"},
	"bakery":      {"shop:bakery"},
	"pharmacy":    {"amenity:pharmacy"},
	"hospital":    {"amenity:hospital", "amenity:clinic"},
	"parking":     {"amenity:parking"},
	"toilets":     {"amenity:toilets"},
	"rest":        {"highway:rest_area", "highway:services"},
}

// notSearched are the other groups of places drawn on the map.
var notSearched = []string{"shop", "transport", "culture", "other"}

// Shown tells which places the app shows until its user chooses: around, and at the wheel.
type Shown struct {
	Map   []string `json:"map"`
	Drive []string `json:"drive"`
}

// ParseKinds reads a list of kinds separated by commas. What it does not know is returned apart.
func ParseKinds(list string) (known, unknown []string) {
	known = []string{}
	for _, name := range strings.FieldsFunc(strings.ToLower(list), func(r rune) bool { return r == ',' || unicode.IsSpace(r) }) {
		if _, ok := kinds[name]; name == "all" {
			known = append(append(known, slices.Sorted(maps.Keys(kinds))...), notSearched...)
		} else if ok || slices.Contains(notSearched, name) {
			known = append(known, name)
		} else {
			unknown = append(unknown, name)
		}
	}
	slices.Sort(known)
	return slices.Compact(known), unknown
}

// feature is one place as Photon writes it; what is not read here is passed on.
type feature struct {
	Type       string         `json:"type"`
	Geometry   geometry       `json:"geometry"`
	Properties map[string]any `json:"properties"`
}

type geometry struct {
	Type        string    `json:"type"`
	Coordinates []float64 `json:"coordinates"`
}

type features struct {
	Type     string    `json:"type"`
	Features []feature `json:"features"`
}

func (f feature) point() point { return point{f.Geometry.Coordinates[1], f.Geometry.Coordinates[0]} }

func (f feature) id() string { return fmt.Sprint(f.Properties["osm_type"], f.Properties["osm_id"]) }

// point is a latitude and a longitude.
type point [2]float64

// meters is exact enough for the distances of a town or of one step of a route.
func meters(a, b point) float64 {
	x, y := flat(a, b)
	return math.Hypot(x, y)
}

// flat gives the position of b in metres, east and north of a.
func flat(a, b point) (x, y float64) {
	return (b[1] - a[1]) * 111320 * math.Cos(a[0]*math.Pi/180), (b[0] - a[0]) * 111320
}

func (s *server) photon(ctx context.Context, path string, q url.Values) ([]feature, error) {
	var out features
	if err := s.ask(ctx, "GET", s.cfg.PhotonURL+path+"?"+q.Encode(), nil, &out); err != nil {
		return nil, err
	}
	return slices.DeleteFunc(out.Features, func(f feature) bool { return len(f.Geometry.Coordinates) != 2 }), nil
}

var errNoAnswer = errors.New("the engine did not answer")

func (s *server) ask(ctx context.Context, method, target string, body, out any) error {
	var in io.Reader
	if body != nil {
		b, err := json.Marshal(body)
		if err != nil {
			return err
		}
		in = bytes.NewReader(b)
	}
	req, err := http.NewRequestWithContext(ctx, method, target, in)
	if err != nil {
		return err
	}
	req.Header.Set("Content-Type", "application/json")
	res, err := s.client.Do(req)
	if err != nil {
		return errNoAnswer // the original error holds the address, and so the search
	}
	defer res.Body.Close()
	if res.StatusCode != 200 {
		return fmt.Errorf("the engine answered %d", res.StatusCode)
	}
	return json.NewDecoder(res.Body).Decode(out)
}

func (s *server) places(w http.ResponseWriter, r *http.Request, found []feature, err error) {
	if err != nil {
		if r.Context().Err() == nil {
			s.unavailable(w, "search")
		}
		return
	}
	if found == nil {
		found = []feature{}
	}
	reply(w, 200, features{"FeatureCollection", found})
}

var houseNumber = regexp.MustCompile(`(?i)^\d{1,4}\s?(?:bis|ter|quater|[a-d])?[\s,]+(\D.{2,})$`)

// withoutNumber returns the street of "7 bis rue des Lilas", or nothing when there is no house number.
func withoutNumber(q string) string {
	if m := houseNumber.FindStringSubmatch(q); m != nil {
		return m[1]
	}
	return ""
}

// searchHouse also looks for the street alone: many houses are missing from
// OpenStreetMap, and the street nearby is worth more than the same number far away.
func (s *server) searchHouse(w http.ResponseWriter, r *http.Request, q url.Values, street string) {
	alone := url.Values{}
	for k, v := range q {
		alone[k] = v
	}
	alone.Set("q", street)
	alone.Set("layer", "street")
	var houses, streets []feature
	var err1, err2 error
	var wait sync.WaitGroup
	wait.Go(func() { houses, err1 = s.photon(r.Context(), "/api", q) })
	wait.Go(func() { streets, err2 = s.photon(r.Context(), "/api", alone) })
	wait.Wait()
	lat, _ := strconv.ParseFloat(q.Get("lat"), 64)
	lon, _ := strconv.ParseFloat(q.Get("lon"), 64)
	s.places(w, r, nearerStreets(houses, streets, point{lat, lon}), errors.Join(err1, err2))
}

const (
	muchNearer  = 3000.0 // metres
	mostStreets = 3
)

// nearerStreets puts in front the streets that are clearly nearer than the first house found.
func nearerStreets(houses, streets []feature, at point) []feature {
	limit := math.Inf(1)
	if len(houses) > 0 {
		limit = meters(at, houses[0].point()) - muchNearer
	}
	var first []feature
	seen := map[string]bool{}
	for _, f := range streets {
		// A street is cut in several pieces: one per town is enough.
		key := fmt.Sprint(f.Properties["name"], f.Properties["city"])
		if len(first) < mostStreets && meters(at, f.point()) < limit && !seen[key] {
			seen[key] = true
			seen[f.id()] = true
			first = append(first, f)
		}
	}
	for _, f := range houses {
		if !seen[f.id()] {
			first = append(first, f)
		}
	}
	return first
}

// nearby lists the places of one kind around a point, the nearest first.
func (s *server) nearby(w http.ResponseWriter, r *http.Request, _ store.Device) {
	if refused(w, s.cfg.SearchOff, "SEARCH_ENABLED") {
		return
	}
	in := r.URL.Query()
	lat, ok1 := coordinate(in, "lat", 90)
	lon, ok2 := coordinate(in, "lon", 180)
	tags, ok3 := kinds[in.Get("kind")]
	if !ok1 || !ok2 || !ok3 {
		fail(w, 400, "bad_request", "lat, lon and a known kind are required")
		return
	}
	out := common(in)
	out.Set("lat", lat)
	out.Set("lon", lon)
	out["osm_tag"] = tags
	var found []feature
	var err error
	for _, km := range []string{"5", "50"} {
		out.Set("radius", km)
		if found, err = s.photon(r.Context(), "/reverse", out); err != nil || len(found) >= 5 {
			break
		}
	}
	s.places(w, r, found, err)
}
