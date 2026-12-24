package api

import (
	"cmp"
	"context"
	"math"
	"net/http"
	"net/url"
	"slices"
	"strconv"
	"sync"

	"github.com/equusMonoPectoralis/equusmap/server/internal/kinds"
	"github.com/equusMonoPectoralis/equusmap/server/internal/store"
)

const (
	lookEvery  = 2000.0 // metres between two looks around the route
	mostLooks  = 200    // beyond, the looks are further apart
	fromRoute  = 1000.0 // metres at most between the route and a place
	mostPlaces = 10     // unless the app asks for more
	mostAsked  = 30
	parts      = 10     // of the route, each with its own places
	leaveAt    = 8000.0 // metres before and after the place where the detour is measured
	atOnce     = 6      // requests to an engine at the same time
	mostPoints = 3000
)

type alongRequest struct {
	Kind    string  `json:"kind"`
	Costing string  `json:"costing"`
	Lang    string  `json:"lang"`
	Limit   int     `json:"limit"`
	Points  []point `json:"points"`
}

// track is a route with the distance of each of its points from the start.
type track struct {
	points []point
	at     []float64
}

func newTrack(points []point) track {
	t := track{points, make([]float64, len(points))}
	for i := 1; i < len(points); i++ {
		t.at[i] = t.at[i-1] + meters(points[i-1], points[i])
	}
	return t
}

func (t track) length() float64 { return t.at[len(t.at)-1] }

// where returns the point at a distance from the start, and its direction in degrees.
func (t track) where(m float64) (point, int) {
	i, _ := slices.BinarySearch(t.at, m)
	i = min(max(i, 1), len(t.points)-1)
	a, b := t.points[i-1], t.points[i]
	part := 0.0
	if long := t.at[i] - t.at[i-1]; long > 0 {
		part = min(max((m-t.at[i-1])/long, 0), 1)
	}
	x, y := flat(a, b)
	return point{a[0] + (b[0]-a[0])*part, a[1] + (b[1]-a[1])*part}, (int(math.Atan2(x, y)*180/math.Pi) + 360) % 360
}

// nearest returns how far p is from the route, and where along it.
func (t track) nearest(p point) (away, at float64) {
	away = math.Inf(1)
	for i := 1; i < len(t.points); i++ {
		bx, by := flat(t.points[i-1], t.points[i])
		px, py := flat(t.points[i-1], p)
		part := 0.0
		if long := bx*bx + by*by; long > 0 {
			part = min(max((px*bx+py*by)/long, 0), 1)
		}
		if d := math.Hypot(px-part*bx, py-part*by); d < away {
			away, at = d, t.at[i-1]+part*(t.at[i]-t.at[i-1])
		}
	}
	return away, at
}

type candidate struct {
	feature
	away, at float64
	detour   float64 // seconds; negative when there is no way
}

// along lists places of one kind close to a route, in the order they are met,
// with the time each one adds.
func (s *server) along(w http.ResponseWriter, r *http.Request, _ store.Device) {
	if refused(w, s.cfg.SearchOff, "SEARCH_ENABLED") || refused(w, s.cfg.RoutingOff, "ROUTING_ENABLED") {
		return
	}
	var in alongRequest
	if !read(w, r, 262144, &in) {
		return
	}
	tags, known := kinds.Tags[in.Kind]
	if !known || len(in.Points) < 2 || len(in.Points) > mostPoints || !slices.Contains([]string{"auto", "bicycle", "pedestrian"}, in.Costing) ||
		slices.ContainsFunc(in.Points, func(p point) bool { return math.Abs(p[0]) > 90 || math.Abs(p[1]) > 180 }) {
		fail(w, 400, "bad_request", "kind, costing and 2 to 3000 points are required")
		return
	}
	most := mostPlaces
	if in.Limit > 0 {
		most = min(in.Limit, mostAsked)
	}
	t := newTrack(in.Points)
	found, err := s.around(r.Context(), t, tags, common(url.Values{"lang": {in.Lang}, "limit": {"20"}}))
	if err != nil {
		s.places(w, r, nil, err)
		return
	}
	// The closest to the route is not always the quickest to reach, on a motorway above all.
	found = spread(found, t.length(), 3*most, func(c candidate) float64 { return c.away })
	parallel(len(found), func(i int) { found[i].detour = s.detour(r.Context(), t, found[i], in.Costing) })
	if r.Context().Err() != nil {
		return
	}
	found = slices.DeleteFunc(found, func(c candidate) bool { return c.detour < 0 })
	found = spread(found, t.length(), most, func(c candidate) float64 { return c.detour })
	out := []feature{}
	for _, c := range found {
		c.Properties["along_meters"], c.Properties["detour_seconds"] = math.Round(c.at), math.Round(c.detour)
		out = append(out, c.feature)
	}
	s.places(w, r, out, nil)
}

// around looks at regular distances along the route.
func (s *server) around(ctx context.Context, t track, tags []string, q url.Values) ([]candidate, error) {
	step := max(lookEvery, t.length()/mostLooks)
	looks := int(t.length()/step) + 1
	q["osm_tag"] = tags
	// Two circles side by side must cover the whole band along the route.
	q.Set("radius", strconv.FormatFloat(math.Hypot(step/2, fromRoute)/1000, 'f', 2, 64))
	answers, errs := make([][]feature, looks), make([]error, looks)
	parallel(looks, func(i int) {
		p, _ := t.where((float64(i) + 0.5) * t.length() / float64(looks))
		one := url.Values{"lat": {strconv.FormatFloat(p[0], 'f', 6, 64)}, "lon": {strconv.FormatFloat(p[1], 'f', 6, 64)}}
		for k, v := range q {
			one[k] = v
		}
		answers[i], errs[i] = s.photon(ctx, "/reverse", one)
	})
	seen := map[string]bool{}
	var out []candidate
	for i, list := range answers {
		if errs[i] != nil {
			return nil, errs[i]
		}
		for _, f := range list {
			if seen[f.id()] {
				continue
			}
			seen[f.id()] = true
			if away, at := t.nearest(f.point()); away <= fromRoute {
				out = append(out, candidate{feature: f, away: away, at: at})
			}
		}
	}
	return out, nil
}

// spread keeps n places all along the route instead of all in the first town: the
// best of each part, then the second best of each, and so on. The lower the score, the better.
func spread(all []candidate, length float64, n int, score func(candidate) float64) []candidate {
	slices.SortFunc(all, func(a, b candidate) int { return cmp.Compare(score(a), score(b)) })
	type ranked struct {
		candidate
		rank int
	}
	met := map[int]int{}
	list := make([]ranked, len(all))
	for i, c := range all {
		part := min(int(c.at/length*parts), parts-1)
		list[i] = ranked{c, met[part]}
		met[part]++
	}
	slices.SortStableFunc(list, func(a, b ranked) int { return cmp.Compare(a.rank, b.rank) })
	var kept []candidate
	for _, r := range list[:min(n, len(list))] {
		kept = append(kept, r.candidate)
	}
	slices.SortFunc(kept, func(a, b candidate) int { return cmp.Compare(a.at, b.at) })
	return kept
}

type location struct {
	Lat       float64 `json:"lat"`
	Lon       float64 `json:"lon"`
	Heading   *int    `json:"heading,omitempty"`
	Tolerance int     `json:"heading_tolerance,omitempty"`
}

// detour compares the way through the place with the way past it, between a
// point before and a point after: the rest of the route stays the same.
func (s *server) detour(ctx context.Context, t track, c candidate, costing string) float64 {
	on := func(m float64) location {
		p, direction := t.where(m)
		return location{p[0], p[1], &direction, 60}
	}
	from, to := on(max(c.at-leaveAt, 0)), on(min(c.at+leaveAt, t.length()))
	p := c.point()
	past, ok1 := s.seconds(ctx, costing, from, to)
	through, ok2 := s.seconds(ctx, costing, from, location{Lat: p[0], Lon: p[1]}, to)
	if !ok1 || !ok2 {
		return -1
	}
	return max(through-past, 0)
}

func (s *server) seconds(ctx context.Context, costing string, stops ...location) (float64, bool) {
	var out struct {
		Trip struct {
			Summary struct {
				Time float64 `json:"time"`
			} `json:"summary"`
		} `json:"trip"`
	}
	err := s.ask(ctx, "POST", s.cfg.ValhallaURL+"/route", map[string]any{"locations": stops, "costing": costing, "directions_type": "none"}, &out)
	return out.Trip.Summary.Time, err == nil
}

// parallel runs work for 0 to n-1, a few at a time: the engines also serve others.
func parallel(n int, work func(int)) {
	var wait sync.WaitGroup
	slots := make(chan struct{}, atOnce)
	for i := range n {
		slots <- struct{}{}
		wait.Go(func() { defer func() { <-slots }(); work(i) })
	}
	wait.Wait()
}
