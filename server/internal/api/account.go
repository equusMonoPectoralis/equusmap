package api

import (
	"bytes"
	"encoding/json"
	"errors"
	"net/http"
	"regexp"
	"strings"
	"sync"
	"time"

	"github.com/equusMonoPectoralis/equusmap/server/internal/store"
)

// limiter counts the failed pairings of the last minute, for the whole server.
type limiter struct {
	sync.Mutex
	window time.Time
	fails  int
}

// fail counts one more, and tells whether there were too many.
func (l *limiter) fail() bool {
	l.Lock()
	defer l.Unlock()
	if time.Since(l.window) > time.Minute {
		l.window, l.fails = time.Now(), 0
	}
	l.fails++
	return l.fails > 10
}

func (s *server) pair(w http.ResponseWriter, r *http.Request) {
	var in struct {
		Code   string `json:"code"`
		Device string `json:"device_name"`
	}
	if !read(w, r, 4096, &in) {
		return
	}
	in.Device = strings.TrimSpace(in.Device)
	if in.Device == "" || len(in.Device) > 100 {
		fail(w, 400, "bad_request", "device_name must have 1 to 100 characters")
		return
	}
	d, token, err := s.db.Pair(in.Code, in.Device)
	if errors.Is(err, store.ErrInvalidCode) {
		// A right code always works: a stranger who sends wrong ones must not lock the owner out.
		// Guessing 80 random bits within the ten minutes of a code is out of reach.
		if s.pairs.fail() {
			w.Header().Set("Retry-After", "60")
			fail(w, 429, "too_many_attempts", "Too many failed attempts, wait a minute")
			return
		}
		fail(w, 403, "invalid_code", "This pairing code is wrong, expired or already used")
		return
	} else if err != nil {
		s.internal(w, err)
		return
	}
	reply(w, 201, map[string]any{"token": token, "device": d})
}

func (s *server) devices(w http.ResponseWriter, _ *http.Request, d store.Device) {
	list, err := s.db.Devices(d.UserID)
	if err != nil {
		s.internal(w, err)
		return
	}
	for i := range list {
		list[i].Current = list[i].ID == d.ID
	}
	reply(w, 200, map[string]any{"devices": list})
}

func (s *server) done(w http.ResponseWriter, err error) {
	if errors.Is(err, store.ErrNotFound) {
		fail(w, 404, "not_found", "Not found")
	} else if err != nil {
		s.internal(w, err)
	} else {
		w.WriteHeader(204)
	}
}

func (s *server) revoke(w http.ResponseWriter, r *http.Request, d store.Device) {
	s.done(w, s.db.Revoke(d.UserID, r.PathValue("id")))
}

var validID = regexp.MustCompile(`^[A-Za-z0-9_-]{1,64}$`)

func isObject(b json.RawMessage) bool { return len(b) > 1 && b[0] == '{' }

func (s *server) syncFavorites(w http.ResponseWriter, r *http.Request, d store.Device) {
	var in struct {
		Since   int64            `json:"since"`
		Changes []store.Favorite `json:"changes"`
	}
	if !read(w, r, 4<<20, &in) {
		return
	}
	for i, c := range in.Changes {
		if !validID.MatchString(c.ID) || (!c.Deleted && !isObject(c.Data)) || len(c.Data) > 16384 {
			fail(w, 400, "bad_request", "Invalid favorite")
			return
		}
		if !c.Deleted {
			var b bytes.Buffer
			json.Compact(&b, c.Data) // already validated by the decoder
			in.Changes[i].Data = b.Bytes()
		}
	}
	res, err := s.db.SyncFavorites(d.UserID, in.Since, in.Changes)
	if err != nil {
		s.internal(w, err)
		return
	}
	reply(w, 200, res)
}

func (s *server) history(h handler) handler {
	return func(w http.ResponseWriter, r *http.Request, d store.Device) {
		if !s.cfg.HistoryEnabled {
			fail(w, 403, "history_disabled", "Trip history is disabled on this server")
			return
		}
		h(w, r, d)
	}
}

func (s *server) trips(w http.ResponseWriter, _ *http.Request, d store.Device) {
	t, err := s.db.Trips(d.UserID)
	if err != nil {
		s.internal(w, err)
		return
	}
	reply(w, 200, map[string]any{"trips": t})
}

func (s *server) addTrip(w http.ResponseWriter, r *http.Request, d store.Device) {
	var t store.Trip
	if !read(w, r, 4<<20, &t) {
		return
	}
	t.ID = r.PathValue("id")
	if !validID.MatchString(t.ID) || t.StartedAt <= 0 || !isObject(t.Data) {
		fail(w, 400, "bad_request", "Invalid trip")
		return
	}
	s.done(w, s.db.AddTrip(d.UserID, t))
}

func (s *server) deleteTrips(w http.ResponseWriter, _ *http.Request, d store.Device) {
	s.done(w, s.db.DeleteTrips(d.UserID))
}

func (s *server) deleteData(w http.ResponseWriter, _ *http.Request, d store.Device) {
	s.done(w, s.db.DeleteUser(d.UserID))
}
