package prepare

import (
	"context"
	"log/slog"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

func TestTimetables(t *testing.T) {
	version, gets, broken := "v1", 0, false
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if broken {
			w.WriteHeader(500)
			return
		}
		w.Header().Set("ETag", `"`+version+`"`)
		if r.Method == "GET" {
			gets++
		}
		w.Write([]byte("zip " + version))
	}))
	defer srv.Close()
	dir := t.TempDir()
	c := Config{DataDir: dir, TransitDir: filepath.Join(dir, "transit"), Transit: true, TransitFeeds: []string{srv.URL}, Update: true, TransitRefresh: 72 * time.Hour,
		Log: slog.New(slog.DiscardHandler), Report: func(int, int64, int64) {}}
	text := func(name string) string { b, _ := os.ReadFile(filepath.Join(c.TransitDir, name)); return string(b) }
	run := func() string {
		t.Helper()
		if err := updateTimetables(context.Background(), c, "pbf"); err != nil {
			t.Fatal(err)
		}
		return text(".ready")
	}
	first := run()
	if first == "" || text("feeds/own-1.zip") != "zip v1" || !strings.Contains(text("config.yml"), "own-1:") {
		t.Fatal("not prepared")
	}
	if run(); gets != 1 {
		t.Error("same version downloaded again")
	}
	version = "v2"
	if run() == first || text("feeds/own-1.zip") != "zip v2" {
		t.Error("new version ignored")
	}
	broken, first = true, text(".ready")
	if run() != first || text("feeds/own-1.zip") != "zip v2" {
		t.Error("the previous timetable must stay when the source fails")
	}
	c.Transit = false
	if run() != "" || text("feeds/own-1.zip") != "" {
		t.Error("not turned off")
	}
}
