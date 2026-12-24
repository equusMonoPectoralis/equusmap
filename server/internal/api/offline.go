package api

import (
	"archive/tar"
	"compress/gzip"
	"crypto/rand"
	"crypto/sha256"
	"encoding/hex"
	"errors"
	"fmt"
	"hash"
	"io"
	"net/http"
	"net/url"
	"os"
	"path/filepath"
	"slices"
	"strconv"
	"sync"
	"time"

	"github.com/equusMonoPectoralis/equusmap/server/internal/offline"
	"github.com/equusMonoPectoralis/equusmap/server/internal/store"
)

const (
	// An area says where someone goes: it is deleted after the download, or after this delay.
	areaLife = 24 * time.Hour
	maxAreas = 4
)

type areaPart struct {
	Name   string `json:"name"`
	Bytes  int64  `json:"bytes"`
	SHA256 string `json:"sha256"`
}

type area struct {
	ID     string     `json:"id"`
	Status string     `json:"status"` // preparing, ready, empty or failed
	Data   string     `json:"data"`
	Files  []areaPart `json:"files"`
	user   int64
}

// areas holds the packages being built or downloaded. They do not survive a restart.
type areas struct {
	sync.Mutex
	list  []*area
	build sync.Mutex // one at a time: a home server has other things to do
}

func (a *areas) clean(dir string) { os.RemoveAll(dir) }

func (s *server) areasDir() string   { return filepath.Join(s.cfg.DataDir, "offline") }
func (s *server) roadsPath() string  { return filepath.Join(s.cfg.RoutingDir, "valhalla_tiles.tar") }
func (s *server) placesPath() string { return filepath.Join(s.cfg.DataDir, "map", "places.tsv.gz") }

// dataVersion changes when any of the data an area is made of changes.
func (s *server) dataVersion() string {
	h := sha256.New()
	for _, f := range []string{s.tilesPath(), s.roadsPath(), s.placesPath()} {
		if st, err := os.Stat(f); err == nil {
			fmt.Fprintln(h, st.Size(), st.ModTime().UnixNano())
		}
	}
	return hex.EncodeToString(h.Sum(nil)[:8])
}

func boundsOf(q url.Values) (b offline.Bounds, ok bool) {
	for key, v := range map[string]*float64{"west": &b.West, "south": &b.South, "east": &b.East, "north": &b.North} {
		f, err := strconv.ParseFloat(q.Get(key), 64)
		if err != nil {
			return b, false
		}
		*v = f
	}
	return b, b.Valid()
}

func (s *server) sizes(b offline.Bounds) (tiles, roads int64, err error) {
	m, err := offline.OpenMap(s.tilesPath(), b)
	if err != nil {
		return 0, 0, err
	}
	defer m.Close()
	if s.cfg.RoutingOff && !exists(s.roadsPath()) {
		return m.Bytes, 0, nil
	}
	roads, err = offline.RoadsSize(s.roadsPath(), b)
	return m.Bytes, roads, err
}

func (s *server) areaProblem(w http.ResponseWriter, err error) {
	switch {
	case errors.Is(err, offline.ErrEmpty):
		fail(w, 404, "empty_area", "This server has no data in this area")
	case errors.Is(err, os.ErrNotExist):
		fail(w, 503, "service_unavailable", "The data is still being prepared")
	default:
		s.internal(w, err)
	}
}

// areaSize estimates an area: what is downloaded, and what it takes on the phone.
func (s *server) areaSize(w http.ResponseWriter, r *http.Request, _ store.Device) {
	b, ok := boundsOf(r.URL.Query())
	if !ok {
		fail(w, 400, "bad_request", "west, south, east and north are required")
		return
	}
	tiles, roads, err := s.sizes(b)
	if err != nil {
		s.areaProblem(w, err)
		return
	}
	places, whole := int64(0), int64(1)
	if st, err := os.Stat(s.placesPath()); err == nil {
		places = st.Size()
	}
	if st, err := os.Stat(s.tilesPath()); err == nil {
		whole = max(st.Size(), 1)
	}
	// Addresses follow the density of the map closely enough for an estimate.
	places = places * min(tiles, whole) / whole
	// Measured on Île-de-France: roads shrink to 36 %, the address index takes 9 times its list.
	reply(w, 200, map[string]int64{"download": tiles + roads*36/100 + places, "storage": tiles + roads + places*9})
}

func (s *server) cutArea(w http.ResponseWriter, r *http.Request, d store.Device) {
	var b offline.Bounds
	if !read(w, r, 1024, &b) {
		return
	}
	if !b.Valid() {
		fail(w, 400, "bad_request", "Invalid area")
		return
	}
	if _, _, err := s.sizes(b); err != nil {
		s.areaProblem(w, err)
		return
	}
	if _, err := os.Stat(s.placesPath()); err != nil {
		s.areaProblem(w, err)
		return
	}
	a := &area{ID: rand.Text(), Status: "preparing", Data: s.dataVersion(), Files: []areaPart{}, user: d.UserID}
	s.areas.Lock()
	if len(s.areas.list) >= maxAreas {
		// A phone that starts again must not be stopped by what it left behind.
		mine := slices.IndexFunc(s.areas.list, func(o *area) bool { return o.user == d.UserID && o.Status != "preparing" })
		if mine < 0 {
			s.areas.Unlock()
			fail(w, 429, "too_many_areas", "Other areas are being prepared, try again later")
			return
		}
		old := s.areas.list[mine]
		s.areas.list = slices.Delete(s.areas.list, mine, mine+1)
		os.RemoveAll(filepath.Join(s.areasDir(), old.ID))
	}
	s.areas.list = append(s.areas.list, a)
	answer := *a
	s.areas.Unlock()
	time.AfterFunc(areaLife, func() { s.remove(a) })
	go s.build(a, b)
	reply(w, 202, answer)
}

func (s *server) remove(a *area) {
	s.areas.Lock()
	defer s.areas.Unlock()
	if i := slices.Index(s.areas.list, a); i >= 0 {
		s.areas.list = slices.Delete(s.areas.list, i, i+1)
	}
	os.RemoveAll(filepath.Join(s.areasDir(), a.ID))
}

func (s *server) build(a *area, b offline.Bounds) {
	s.areas.build.Lock()
	defer s.areas.build.Unlock()
	files, err := s.cut(filepath.Join(s.areasDir(), a.ID), b)
	s.areas.Lock()
	switch {
	case err == nil:
		a.Files, a.Status = files, "ready"
	case errors.Is(err, offline.ErrEmpty):
		a.Status = "empty"
	default:
		a.Status = "failed"
		s.log.Error("area not prepared", "error", err)
	}
	gone := !slices.Contains(s.areas.list, a)
	s.areas.Unlock()
	if err != nil || gone { // refused, or given up meanwhile
		os.RemoveAll(filepath.Join(s.areasDir(), a.ID))
	}
}

func (s *server) cut(dir string, b offline.Bounds) ([]areaPart, error) {
	if err := os.MkdirAll(dir, 0o700); err != nil {
		return nil, err
	}
	m, err := offline.OpenMap(s.tilesPath(), b)
	if err != nil {
		return nil, err
	}
	defer m.Close()
	var out []areaPart
	for _, step := range []struct {
		name  string
		zip   bool
		write func(io.Writer) error
	}{
		{"map.pmtiles", false, m.Write}, // already compressed
		{"roads.tar.gz", true, s.writeRoads(b)},
		{"places.tsv.gz", true, s.writePlaces(b)},
	} {
		part, err := writePart(filepath.Join(dir, step.name), step.zip, step.write)
		if err != nil {
			return nil, err
		}
		part.Name = step.name
		out = append(out, part)
	}
	return out, nil
}

// An area of a server without routes or without search still has its map.
func (s *server) writeRoads(b offline.Bounds) func(io.Writer) error {
	return func(w io.Writer) error {
		if s.cfg.RoutingOff && !exists(s.roadsPath()) {
			return tar.NewWriter(w).Close()
		}
		return offline.WriteRoads(s.roadsPath(), b, w)
	}
}

func (s *server) writePlaces(b offline.Bounds) func(io.Writer) error {
	return func(w io.Writer) error {
		if s.cfg.SearchOff && !exists(s.placesPath()) {
			return nil
		}
		return offline.WritePlaces(s.placesPath(), b, w)
	}
}

type counter struct {
	hash hash.Hash
	n    int64
}

func (c *counter) Write(b []byte) (int, error) { c.n += int64(len(b)); return c.hash.Write(b) }

func writePart(path string, zip bool, write func(io.Writer) error) (areaPart, error) {
	f, err := os.OpenFile(path, os.O_CREATE|os.O_TRUNC|os.O_WRONLY, 0o600)
	if err != nil {
		return areaPart{}, err
	}
	defer f.Close()
	c := &counter{hash: sha256.New()}
	var w io.Writer = io.MultiWriter(f, c)
	if zip {
		z := gzip.NewWriter(w)
		err = errors.Join(write(z), z.Close())
	} else {
		err = write(w)
	}
	if err := errors.Join(err, f.Close()); err != nil {
		return areaPart{}, err
	}
	return areaPart{Bytes: c.n, SHA256: hex.EncodeToString(c.hash.Sum(nil))}, nil
}

// find returns a copy of the user's own area.
func (s *server) find(r *http.Request, d store.Device) (*area, area) {
	s.areas.Lock()
	defer s.areas.Unlock()
	for _, a := range s.areas.list {
		if a.ID == r.PathValue("id") && a.user == d.UserID {
			return a, *a
		}
	}
	return nil, area{}
}

func (s *server) areaState(w http.ResponseWriter, r *http.Request, d store.Device) {
	a, state := s.find(r, d)
	if a == nil {
		fail(w, 404, "unknown_area", "This area is no longer on the server")
		return
	}
	reply(w, 200, state)
}

func (s *server) dropArea(w http.ResponseWriter, r *http.Request, d store.Device) {
	if a, _ := s.find(r, d); a != nil {
		s.remove(a)
	}
	w.WriteHeader(204)
}

func (s *server) areaFile(w http.ResponseWriter, r *http.Request, d store.Device) {
	a, state := s.find(r, d)
	i := slices.IndexFunc(state.Files, func(p areaPart) bool { return p.Name == r.PathValue("file") })
	if a == nil || i < 0 {
		fail(w, 404, "unknown_area", "This area is no longer on the server")
		return
	}
	f, err := os.Open(filepath.Join(s.areasDir(), a.ID, state.Files[i].Name))
	if err != nil {
		fail(w, 404, "unknown_area", "This area is no longer on the server")
		return
	}
	defer f.Close()
	w.Header().Set("Content-Type", "application/octet-stream")
	w.Header().Set("Cache-Control", "no-store")
	w.Header().Set("ETag", `"`+state.Files[i].SHA256+`"`)
	http.ServeContent(w, r, "", time.Time{}, f)
}
