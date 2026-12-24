package api

import (
	"encoding/json"
	"net/http"
	"net/url"
	"slices"
	"strconv"
	"time"

	"github.com/equusMonoPectoralis/equusmap/server/internal/prepare"
	"github.com/equusMonoPectoralis/equusmap/server/internal/store"
)

type spot struct {
	Lat float64 `json:"lat"`
	Lon float64 `json:"lon"`
}

func (p *spot) valid() bool {
	return p != nil && p.Lat >= -90 && p.Lat <= 90 && p.Lon >= -180 && p.Lon <= 180
}

func (p *spot) String() string {
	return strconv.FormatFloat(p.Lat, 'f', 6, 64) + "," + strconv.FormatFloat(p.Lon, 'f', 6, 64)
}

// What is kept of the answer of the engine; the rest would only make it longer.
type (
	stop struct {
		Name  string  `json:"name"`
		Lat   float64 `json:"lat"`
		Lon   float64 `json:"lon"`
		Track string  `json:"track,omitempty"`
	}
	line struct {
		Points    string `json:"points"`
		Precision int    `json:"precision"`
	}
	leg struct {
		Mode      string    `json:"mode"` // WALK, SUBWAY, BUS, TRAM…
		From      stop      `json:"from"`
		To        stop      `json:"to"`
		Start     time.Time `json:"startTime"`
		End       time.Time `json:"endTime"`
		Distance  float64   `json:"distance,omitempty"`
		Line      string    `json:"displayName,omitempty"`
		Color     string    `json:"routeColor,omitempty"`
		TextColor string    `json:"routeTextColor,omitempty"`
		Headsign  string    `json:"headsign,omitempty"`
		Agency    string    `json:"agencyName,omitempty"`
		Shape     line      `json:"legGeometry"`
		Stops     []stop    `json:"intermediateStops,omitempty"`
	}
	journey struct {
		Start     time.Time `json:"startTime"`
		End       time.Time `json:"endTime"`
		Transfers int       `json:"transfers"`
		Legs      []leg     `json:"legs"`
	}
)

func (s *server) hasTransit() bool { return len(prepare.ReadTransitSources(s.cfg.DataDir)) > 0 }

const maxJourneys = 8

func (s *server) transit(w http.ResponseWriter, r *http.Request, _ store.Device) {
	var in struct {
		From     *spot      `json:"from"`
		To       *spot      `json:"to"`
		Time     *time.Time `json:"time"`
		Arrive   bool       `json:"arrive"`
		Language string     `json:"language"`
	}
	if !read(w, r, 4096, &in) {
		return
	}
	if !in.From.valid() || !in.To.valid() || len(in.Language) > 8 {
		fail(w, 400, "bad_request", "from and to are required")
		return
	}
	if !s.hasTransit() {
		fail(w, 404, "no_transit", "This server has no timetable")
		return
	}
	q := url.Values{"fromPlace": {in.From.String()}, "toPlace": {in.To.String()}, "numItineraries": {"5"}, "arriveBy": {strconv.FormatBool(in.Arrive)}}
	if in.Time != nil {
		q.Set("time", in.Time.UTC().Format(time.RFC3339))
	}
	if in.Language != "" {
		q.Set("language", in.Language)
	}
	req, err := http.NewRequestWithContext(r.Context(), "GET", s.cfg.TransitURL+"/api/v5/plan?"+q.Encode(), nil)
	if err != nil {
		s.internal(w, err)
		return
	}
	res, err := s.client.Do(req)
	if err != nil {
		if r.Context().Err() == nil {
			// The error text holds the positions: never log it.
			s.log.Warn("service unavailable", "service", "transit")
		}
		fail(w, 503, "service_unavailable", "The transit service is not ready")
		return
	}
	defer res.Body.Close()
	var out struct {
		Itineraries []journey `json:"itineraries"`
	}
	if res.StatusCode != 200 || json.NewDecoder(res.Body).Decode(&out) != nil {
		s.log.Warn("service error", "service", "transit", "status", res.StatusCode)
		fail(w, 500, "service_error", "The transit service failed")
		return
	}
	list := out.Itineraries
	if in.Arrive { // the last to leave first
		slices.SortStableFunc(list, func(a, b journey) int { return b.Start.Compare(a.Start) })
	}
	if len(list) > maxJourneys {
		list = list[:maxJourneys]
	}
	if list == nil {
		list = []journey{}
	}
	reply(w, 200, map[string]any{"journeys": list, "sources": prepare.ReadTransitSources(s.cfg.DataDir)})
}
