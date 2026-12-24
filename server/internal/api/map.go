package api

import (
	"bytes"
	"encoding/binary"
	"encoding/json"
	"errors"
	"io"
	"net/http"
	"net/url"
	"os"
	"path/filepath"
	"regexp"
	"strconv"
	"strings"

	"github.com/equusMonoPectoralis/equusmap/server/internal/store"
)

func (s *server) tilesPath() string { return filepath.Join(s.cfg.DataDir, "map", "region.pmtiles") }

// mapVersion changes with the map file. It is part of the address of the tiles:
// a phone that mixed the index of a map with the tiles of the next one would show holes.
func (s *server) mapVersion() string {
	st, err := os.Stat(s.tilesPath())
	if err != nil {
		return ""
	}
	return versionOf(st)
}

func versionOf(st os.FileInfo) string {
	return strconv.FormatInt(st.ModTime().UnixNano(), 36) + "-" + strconv.FormatInt(st.Size(), 36)
}

func (s *server) tiles(w http.ResponseWriter, r *http.Request, _ store.Device) {
	f, err := os.Open(s.tilesPath())
	if err != nil {
		fail(w, 503, "service_unavailable", "The map is still being prepared")
		return
	}
	defer f.Close()
	st, err := f.Stat()
	if err != nil {
		s.internal(w, err)
		return
	}
	version := versionOf(st)
	w.Header().Set("Cache-Control", "private, no-cache")
	if asked := r.PathValue("version"); asked != "" {
		if asked != version {
			w.Header().Set("Cache-Control", "no-store")
			fail(w, 404, "map_replaced", "The server has a newer map")
			return
		}
		w.Header().Set("Cache-Control", "private, max-age=604800")
	}
	w.Header().Set("Content-Type", "application/vnd.pmtiles")
	w.Header().Set("ETag", `"`+version+`"`)
	http.ServeContent(w, r, "", st.ModTime(), f)
}

// region reads the bounds stored at a fixed place in the PMTiles v3 header.
func (s *server) region(w http.ResponseWriter, _ *http.Request, _ store.Device) {
	f, err := os.Open(s.tilesPath())
	if err != nil {
		fail(w, 503, "service_unavailable", "The map is still being prepared")
		return
	}
	defer f.Close()
	head := make([]byte, 127)
	if _, err := io.ReadFull(f, head); err != nil || string(head[:7]) != "PMTiles" || head[7] != 3 {
		s.internal(w, errors.New("unreadable map file"))
		return
	}
	degrees := func(at int) float64 { return float64(int32(binary.LittleEndian.Uint32(head[at:]))) / 1e7 }
	reply(w, 200, map[string]any{"west": degrees(102), "south": degrees(106), "east": degrees(110), "north": degrees(114), "data": s.dataVersion()})
}

// base is the address written in styles. A phone may reach the server by its
// home address or its public one, so it says which one it uses.
func (s *server) base(r *http.Request) string {
	if u, err := url.Parse(r.URL.Query().Get("base")); err == nil && (u.Scheme == "http" || u.Scheme == "https") && u.Host != "" && u.RawQuery == "" {
		return strings.TrimRight(u.String(), "/")
	}
	if s.cfg.PublicURL != "" {
		return strings.TrimRight(s.cfg.PublicURL, "/")
	}
	scheme := "http"
	if r.TLS != nil || r.Header.Get("X-Forwarded-Proto") == "https" {
		scheme = "https"
	}
	return scheme + "://" + r.Host
}

func (s *server) style(w http.ResponseWriter, r *http.Request, _ store.Device) {
	b, err := styles.ReadFile("styles/" + filepath.Base(r.PathValue("name")))
	if err != nil {
		fail(w, 404, "not_found", "Unknown style")
		return
	}
	base, _ := json.Marshal(s.base(r))
	w.Header().Set("Content-Type", "application/json")
	w.Header().Set("Cache-Control", "private, no-cache")
	b = bytes.ReplaceAll(b, []byte("{base}/map/region.pmtiles"), []byte("{base}/map/tiles/"+s.mapVersion()+"/region.pmtiles"))
	w.Write(bytes.ReplaceAll(b, []byte("{base}"), base[1:len(base)-1]))
}

var validRange = regexp.MustCompile(`^\d{1,5}-\d{1,5}\.pbf$`)

func (s *server) font(w http.ResponseWriter, r *http.Request, _ store.Device) {
	font, rng := r.PathValue("font"), r.PathValue("range")
	if strings.ContainsAny(font, `/\`) || strings.HasPrefix(font, ".") || !validRange.MatchString(rng) {
		fail(w, 404, "not_found", "Unknown font")
		return
	}
	b, err := os.ReadFile(filepath.Join(s.cfg.FontsDir, font, rng))
	if err != nil {
		fail(w, 404, "not_found", "Unknown font")
		return
	}
	w.Header().Set("Content-Type", "application/x-protobuf")
	w.Header().Set("Cache-Control", "private, max-age=604800")
	w.Write(b)
}
