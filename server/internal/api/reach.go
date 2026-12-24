package api

import (
	"bytes"
	"encoding/json"
	"math"
	"net/http"
	"slices"

	"github.com/equusMonoPectoralis/equusmap/server/internal/store"
)

const mostMinutes = 60 // beyond, the engine needs several seconds

// reach draws what can be reached from a point within some minutes, as GeoJSON polygons.
func (s *server) reach(w http.ResponseWriter, r *http.Request, _ store.Device) {
	if refused(w, s.cfg.RoutingOff, "ROUTING_ENABLED") {
		return
	}
	var in struct {
		Lat     float64 `json:"lat"`
		Lon     float64 `json:"lon"`
		Costing string  `json:"costing"`
		Minutes int     `json:"minutes"`
	}
	if !read(w, r, 1024, &in) {
		return
	}
	if math.Abs(in.Lat) > 90 || math.Abs(in.Lon) > 180 || in.Minutes < 1 || in.Minutes > mostMinutes || !slices.Contains([]string{"auto", "bicycle", "pedestrian"}, in.Costing) {
		fail(w, 400, "bad_request", "lat, lon, costing and 1 to 60 minutes are required")
		return
	}
	body, err := json.Marshal(map[string]any{
		"locations": []location{{Lat: in.Lat, Lon: in.Lon}}, "costing": in.Costing, "contours": []map[string]int{{"time": in.Minutes}}, "polygons": true,
	})
	if err != nil {
		s.internal(w, err)
		return
	}
	s.forward(w, r, "routing", "POST", s.cfg.ValhallaURL+"/isochrone", bytes.NewReader(body))
}
