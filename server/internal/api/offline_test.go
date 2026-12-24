package api

import (
	"archive/tar"
	"bytes"
	"compress/gzip"
	"encoding/binary"
	"encoding/json"
	"io"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

const parisArea = `{"west":2.3,"south":48.8,"east":2.4,"north":48.9}`

func zipped(b string) string {
	var out bytes.Buffer
	z := gzip.NewWriter(&out)
	io.WriteString(z, b)
	z.Close()
	return out.String()
}

// withData installs one map tile, two road tiles and two places.
func withData(t *testing.T) *env {
	e := setup(t, false)
	root := zipped("\x01\x00\x01\x04\x01") // one tile of 4 bytes covering the world
	h := make([]byte, 127)
	copy(h, "PMTiles\x03")
	h[97] = 2
	at := uint64(127)
	for i, n := range []int{len(root), 2, 0, 4} {
		binary.LittleEndian.PutUint64(h[8+16*i:], at)
		binary.LittleEndian.PutUint64(h[16+16*i:], uint64(n))
		at += uint64(n)
	}
	os.WriteFile(filepath.Join(e.dir, "map", "region.pmtiles"), []byte(string(h)+root+"{}tile"), 0o644)
	var roads bytes.Buffer
	w := tar.NewWriter(&roads)
	for _, name := range []string{"2/000/799/929.gph", "2/000/799/928.gph"} {
		w.WriteHeader(&tar.Header{Name: name, Size: 5, Mode: 0o644})
		io.WriteString(w, "roads")
	}
	w.Close()
	os.WriteFile(filepath.Join(e.dir, "valhalla_tiles.tar"), roads.Bytes(), 0o644)
	os.WriteFile(filepath.Join(e.dir, "map", "places.tsv.gz"), []byte(zipped("s\tRue A\tParis\t\t5\t4885000\t235000\t\ns\tRue B\tLyon\t\t5\t4575000\t483000\t\n")), 0o644)
	return e
}

func (e *env) area() area {
	e.t.Helper()
	w := e.do("POST", "/api/v1/offline", parisArea)
	e.want(w, 202)
	var a area
	for range 200 {
		json.Unmarshal(w.Body.Bytes(), &a)
		if a.Status != "preparing" {
			return a
		}
		time.Sleep(10 * time.Millisecond)
		w = e.do("GET", "/api/v1/offline/"+a.ID, "")
		e.want(w, 200)
	}
	e.t.Fatal("never ready")
	return a
}

func TestOfflineArea(t *testing.T) {
	e := withData(t)
	w := e.do("GET", "/api/v1/offline?west=2.3&south=48.8&east=2.4&north=48.9", "")
	e.want(w, 200)
	if !strings.Contains(w.Body.String(), `"download"`) {
		t.Error(w.Body)
	}
	a := e.area()
	if a.Status != "ready" || len(a.Files) != 3 || a.Data == "" {
		t.Fatalf("%+v", a)
	}
	path := "/api/v1/offline/" + a.ID + "/"
	w = e.do("GET", path+"places.tsv.gz", "")
	e.want(w, 200)
	z, _ := gzip.NewReader(w.Body)
	if b, _ := io.ReadAll(z); !strings.Contains(string(b), "Rue A") || strings.Contains(string(b), "Rue B") {
		t.Errorf("%s", b)
	}
	// An interrupted download goes on where it stopped, only if the file is the same.
	w = e.do("GET", path+"map.pmtiles", "", "Range", "bytes=0-6", "If-Range", `"`+a.Files[0].SHA256+`"`)
	e.want(w, 206)
	if w.Body.String() != "PMTiles" {
		t.Error(w.Body)
	}
	e.want(e.do("GET", path+"map.pmtiles", "", "Range", "bytes=5-", "If-Range", `"other"`), 200)
	e.want(e.do("GET", path+"..%2Ft.db", ""), 404)

	mine := e.token
	e.token = e.pair("someone else")
	e.want(e.do("GET", path+"map.pmtiles", ""), 404)
	e.want(e.do("DELETE", "/api/v1/offline/"+a.ID, ""), 204)
	e.token = mine
	e.want(e.do("GET", "/api/v1/offline/"+a.ID, ""), 200)

	e.want(e.do("DELETE", "/api/v1/offline/"+a.ID, ""), 204)
	e.want(e.do("GET", "/api/v1/offline/"+a.ID, ""), 404)
	if _, err := os.Stat(filepath.Join(e.dir, "offline", a.ID)); !os.IsNotExist(err) {
		t.Error("area left on the disk")
	}
	if strings.Contains(e.logs.String(), "48.8") || strings.Contains(e.logs.String(), a.ID) {
		t.Error("position in the logs")
	}
}

func TestOfflineLimits(t *testing.T) {
	e := withData(t)
	for _, body := range []string{`{}`, `{"west":3,"south":48,"east":2,"north":49}`, `{"west":2,"south":-90,"east":3,"north":90}`} {
		e.want(e.do("POST", "/api/v1/offline", body), 400)
	}
	first := e.area()
	for range maxAreas {
		e.area()
	}
	e.want(e.do("GET", "/api/v1/offline/"+first.ID, ""), 404) // the oldest one made room
	e.token = e.pair("someone else")
	e.want(e.do("POST", "/api/v1/offline", parisArea), 429)

	os.Remove(filepath.Join(e.dir, "map", "places.tsv.gz"))
	e.want(e.do("POST", "/api/v1/offline", parisArea), 503)
}
