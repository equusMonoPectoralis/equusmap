package api

import (
	"bytes"
	"encoding/json"
	"io"
	"net/http"
	"net/url"
	"regexp"
	"strconv"
	"strings"

	"github.com/equusMonoPectoralis/equusmap/server/internal/store"
)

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
