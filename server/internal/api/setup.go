package api

import (
	"net/http"
	"os"
	"syscall"

	"github.com/equusMonoPectoralis/equusmap/server/internal/prepare"
	"github.com/equusMonoPectoralis/equusmap/server/internal/regions"
	"github.com/equusMonoPectoralis/equusmap/server/internal/store"
)

type setupAnswer struct {
	prepare.Status
	MapReady  bool  `json:"map_ready"`  // a map can be shown, even if the rest is not ready
	CanChoose bool  `json:"can_choose"` // only the first person of the server chooses for everyone
	Free      int64 `json:"free"`
}

func (s *server) setupState(w http.ResponseWriter, r *http.Request, d store.Device) {
	first, err := s.db.IsFirstUser(d.UserID)
	if err != nil {
		s.internal(w, err)
		return
	}
	st := prepare.ReadStatus(s.cfg.DataDir)
	var disk syscall.Statfs_t
	if err := syscall.Statfs(s.cfg.DataDir, &disk); err != nil {
		s.internal(w, err)
		return
	}
	reply(w, 200, setupAnswer{Status: st, MapReady: exists(s.tilesPath()), CanChoose: first && !st.Fixed, Free: int64(disk.Bavail) * int64(disk.Bsize)})
}

func (s *server) choose(w http.ResponseWriter, r *http.Request, d store.Device) {
	var in struct {
		Region string `json:"region"`
	}
	if !read(w, r, 1024, &in) {
		return
	}
	if first, err := s.db.IsFirstUser(d.UserID); err != nil {
		s.internal(w, err)
		return
	} else if !first {
		fail(w, 403, "not_owner", "Only the first person of this server chooses the map")
		return
	}
	if prepare.ReadStatus(s.cfg.DataDir).Fixed {
		fail(w, 409, "region_fixed", "REGION is set in the .env file of the server")
		return
	}
	if _, ok := regions.Find(in.Region); !ok {
		fail(w, 400, "bad_request", "Unknown region")
		return
	}
	if err := prepare.Choose(s.cfg.DataDir, in.Region); err != nil {
		s.internal(w, err)
		return
	}
	w.WriteHeader(204)
}

func (s *server) regions(w http.ResponseWriter, _ *http.Request, _ store.Device) {
	w.Header().Set("Content-Type", "application/json")
	w.Header().Set("Content-Encoding", "gzip")
	w.Header().Set("Cache-Control", "private, max-age=3600")
	w.Write(regions.Catalogue())
}

func exists(path string) bool { _, err := os.Stat(path); return err == nil }
