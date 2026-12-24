package api

import (
	"bytes"
	"context"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"time"

	"github.com/equusMonoPectoralis/equusmap/server/internal/prepare"
)

// State of a service, as the app shows it.
const (
	stateOK        = "ok"
	statePreparing = "preparing"
	stateDown      = "down" // wanted in .env, but it does not answer
	stateOff       = "off"  // turned off in .env
	stateNone      = "none" // on, but no timetable exists for this region
)

const (
	engineStart = 2 * time.Minute // a search engine that starts on a new index
	importTime  = 30 * time.Minute
)

func (s *server) up(ctx context.Context, u string) bool {
	ctx, cancel := context.WithTimeout(ctx, 2*time.Second)
	defer cancel()
	req, err := http.NewRequestWithContext(ctx, "GET", u, nil)
	if err != nil {
		return false
	}
	res, err := s.client.Do(req)
	if err != nil {
		return false
	}
	res.Body.Close()
	return res.StatusCode == 200
}

func younger(path string, age time.Duration) bool {
	st, err := os.Stat(path)
	return err == nil && time.Since(st.ModTime()) < age
}

// waiting tells whether the data of a service is not there yet, which is not a breakdown.
func (s *server) waiting(name string) bool {
	st := prepare.ReadStatus(s.cfg.DataDir)
	if st.State == prepare.StatePreparing || st.State == prepare.StateChoose {
		return true
	}
	switch name {
	case "search":
		return younger(filepath.Join(s.cfg.DataDir, "status.json"), engineStart)
	case "routing":
		// The engine of this installation tells which data it has built. Another one does not.
		if !strings.Contains(s.cfg.ValhallaURL, "//valhalla:") {
			return false
		}
		want, err := os.ReadFile(filepath.Join(s.cfg.RoutingDir, ".ready"))
		built, _ := os.ReadFile(filepath.Join(s.cfg.RoutingDir, ".built"))
		return err == nil && !bytes.Equal(bytes.TrimSpace(want), bytes.TrimSpace(built))
	case "transit":
		return younger(filepath.Join(s.cfg.DataDir, "transit.json"), importTime)
	}
	return false
}

func (s *server) state(ctx context.Context, name string) string {
	var off bool
	var check string
	switch name {
	case "map":
		if exists(s.tilesPath()) {
			return stateOK
		} else if prepare.ReadStatus(s.cfg.DataDir).State == prepare.StateFailed {
			return stateDown
		}
		return statePreparing
	case "search":
		off, check = s.cfg.SearchOff, s.cfg.PhotonURL+"/status"
	case "routing":
		off, check = s.cfg.RoutingOff, s.cfg.ValhallaURL+"/status"
	case "transit":
		off, check = s.cfg.TransitOff, s.cfg.TransitURL+"/api/v1/health"
	}
	switch {
	case off:
		return stateOff
	case name == "transit" && !s.hasTransit():
		if prepare.ReadStatus(s.cfg.DataDir).State == prepare.StatePreparing {
			return statePreparing
		}
		return stateNone
	case s.up(ctx, check):
		return stateOK
	case s.waiting(name):
		return statePreparing
	}
	return stateDown
}

var serviceNames = []string{"map", "search", "routing", "transit"}

// states remembers the services for a moment. Anyone may ask for them: without
// this, each request from outside would become three to the engines.
type states struct {
	sync.Mutex
	at    time.Time
	found []string
}

const stateLife = time.Second

func (s *server) services() []string {
	s.states.Lock()
	defer s.states.Unlock()
	if time.Since(s.states.at) < stateLife {
		return s.states.found
	}
	found := make([]string, len(serviceNames))
	var wg sync.WaitGroup
	for i, name := range serviceNames {
		// Not the context of a request: the answer also serves those who wait for it.
		wg.Go(func() { found[i] = s.state(context.Background(), name) })
	}
	wg.Wait()
	s.states.at, s.states.found = time.Now(), found
	return found
}

// health always answers, whatever the state of the other containers.
func (s *server) health(w http.ResponseWriter, _ *http.Request) {
	names, found := serviceNames, s.services()
	status, states := "ok", map[string]string{}
	for i, name := range names {
		states[name] = found[i]
		if found[i] == stateDown && status == "ok" {
			status = "degraded"
		}
		// Journeys arrive after the rest: they do not keep a server from being ready.
		if found[i] == statePreparing && name != "transit" {
			status = "preparing"
		}
	}
	reply(w, 200, map[string]any{
		"name": "equusmap", "status": status, "version": s.cfg.Version, "api_version": APIVersion, "services": states, "map_version": s.mapVersion(),
		"features": map[string]bool{"history": s.cfg.HistoryEnabled}, "places": s.cfg.Shown,
	})
}

// refused answers for a service that is turned off.
func refused(w http.ResponseWriter, off bool, setting string) bool {
	if off {
		fail(w, 501, "service_off", setting+" is false in the .env file of the server")
	}
	return off
}

// unavailable tells a breakdown from data that is not ready yet.
func (s *server) unavailable(w http.ResponseWriter, name string) {
	// The error text of a request holds its address, hence positions and searches: only the name is logged.
	s.log.Warn("service unavailable", "service", name)
	if s.waiting(name) {
		fail(w, 503, "service_unavailable", "The "+name+" service is not ready")
		return
	}
	fail(w, 503, "service_down", "The "+name+" service does not answer")
}
