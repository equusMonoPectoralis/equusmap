package prepare

import (
	"context"
	"crypto/md5"
	"encoding/hex"
	"log/slog"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

const square = "none\n1\n 0 0\n 10 0\n 10 10\n 0 10\nEND\n!hole\n 4 4\n 6 4\n 6 6\n 4 6\nEND\nEND\n"

func TestOutline(t *testing.T) {
	o, err := ParseOutline(strings.NewReader(square))
	if err != nil || len(o) != 2 {
		t.Fatalf("%v %v", o, err)
	}
	for _, c := range []struct {
		x, y float64
		in   bool
	}{{1, 1, true}, {5, 5, false}, {11, 5, false}, {-1, -1, false}, {9, 5, true}} {
		if o.Contains(c.x, c.y) != c.in {
			t.Errorf("(%v,%v): want %v", c.x, c.y, c.in)
		}
	}
	if _, err := ParseOutline(strings.NewReader("none\n1\n 0 0\n")); err == nil {
		t.Error("truncated outline accepted")
	}
}

func TestFilterKeepsHeadersAndLocalPlaces(t *testing.T) {
	o, _ := ParseOutline(strings.NewReader(square))
	long := strings.Repeat("x", 2<<20) // longer than the read buffer
	in := ` {"type":"NominatimDumpFile","content":{}}` + "\n" +
		`{"type":"Place","content":[{"name":"in","centroid":[1.5,2]}]}` + "\n" +
		`{"type":"Place","content":[{"name":"out","centroid":[50,2]}]}` + "\n" +
		`{"type":"Place","content":[{"name":"` + long + `","centroid":[2,2]}]}` // no final newline
	var b strings.Builder
	n, err := Filter(strings.NewReader(in), &b, o)
	if err != nil || n != 2 {
		t.Fatalf("kept %d, %v", n, err)
	}
	if s := b.String(); strings.Contains(s, `"out"`) || !strings.Contains(s, "NominatimDumpFile") || !strings.Contains(s, long) {
		t.Fatal("wrong lines kept")
	}
	if _, err := Filter(strings.NewReader(`{"type":"Place","content":[{}]}`), &b, o); err == nil {
		t.Error("unknown format accepted silently")
	}
}

func TestDownloadResumesAndChecks(t *testing.T) {
	content := strings.Repeat("equus", 1000)
	h := md5.Sum([]byte(content))
	sum := hex.EncodeToString(h[:])
	var ranges []string
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		ranges = append(ranges, r.Header.Get("Range"))
		http.ServeContent(w, r, "f", time.Time{}, strings.NewReader(content))
	}))
	defer srv.Close()
	dest := filepath.Join(t.TempDir(), "f")
	os.WriteFile(dest+"."+sum[:8]+".part", []byte(content[:100]), 0o644)
	if err := download(context.Background(), Config{Log: slog.Default()}, 1, srv.URL, dest, sum); err != nil {
		t.Fatal(err)
	}
	if b, _ := os.ReadFile(dest); string(b) != content || ranges[0] != "bytes=100-" {
		t.Fatalf("not resumed: %v", ranges)
	}
	bad := strings.Repeat("0", 32)
	if err := download(context.Background(), Config{Log: slog.Default()}, 1, srv.URL, dest+"2", bad); err == nil || exists(dest+"2") {
		t.Fatal("corrupt file accepted")
	}
}

func TestSilentSourceIsGivenUp(t *testing.T) {
	defer func(d time.Duration) { stall = d }(stall)
	stall = 50 * time.Millisecond
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Length", "100")
		w.Write([]byte("start"))
		w.(http.Flusher).Flush()
		<-r.Context().Done()
	}))
	defer srv.Close()
	part := filepath.Join(t.TempDir(), "f")
	if err := fetch(context.Background(), Config{Log: slog.Default()}, 1, srv.URL, part); err == nil {
		t.Fatal("cut file accepted")
	}
	if b, _ := os.ReadFile(part); string(b) != "start" {
		t.Fatalf("nothing kept to resume: %q", b)
	}
}
