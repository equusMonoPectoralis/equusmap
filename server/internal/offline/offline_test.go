package offline

import (
	"archive/tar"
	"bytes"
	"compress/gzip"
	"encoding/binary"
	"errors"
	"fmt"
	"io"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func TestPosition(t *testing.T) {
	// Values from the PMTiles specification.
	for id, want := range map[uint64][3]uint32{0: {0, 0, 0}, 1: {1, 0, 0}, 2: {1, 0, 1}, 3: {1, 1, 1}, 4: {1, 1, 0}, 5: {2, 0, 0}, 19078479: {12, 3423, 1763}} {
		if z, x, y := position(id); [3]uint32{uint32(z), x, y} != want {
			t.Errorf("%d: got %d/%d/%d, want %v", id, z, x, y, want)
		}
	}
}

// world writes a map where each tile holds its own identifier, except zoom 3, one shared tile.
func world(t *testing.T, leaf bool) string {
	var entries []entry
	var data []byte
	add := func(id uint64, run uint32, text string) {
		entries = append(entries, entry{ID: id, Run: run, Length: uint32(len(text)), Offset: uint64(len(data))})
		data = append(data, text...)
	}
	for id := range uint64(21) {
		add(id, 1, fmt.Sprintf("tile %d", id))
	}
	add(21, 64, "sea")
	root, leaves := writeDirectory(entries), []byte(nil)
	if leaf {
		leaves = root
		root = writeDirectory([]entry{{ID: 0, Length: uint32(len(leaves))}})
	}
	h := make([]byte, headerSize)
	copy(h, "PMTiles\x03")
	h[97] = 2
	at := uint64(headerSize)
	for i, n := range []int{len(root), 2, len(leaves), len(data)} {
		binary.LittleEndian.PutUint64(h[8+16*i:], at)
		binary.LittleEndian.PutUint64(h[16+16*i:], uint64(n))
		at += uint64(n)
	}
	path := filepath.Join(t.TempDir(), "world.pmtiles")
	if err := os.WriteFile(path, bytes.Join([][]byte{h, root, []byte("{}"), leaves, data}, nil), 0o600); err != nil {
		t.Fatal(err)
	}
	return path
}

func content(t *testing.T, path string) map[string]string {
	f, err := os.Open(path)
	if err != nil {
		t.Fatal(err)
	}
	defer f.Close()
	h := make([]byte, headerSize)
	f.ReadAt(h, 0)
	at := func(i int) uint64 { return binary.LittleEndian.Uint64(h[i:]) }
	list, err := readDirectory(f, at(8), at(16))
	if err != nil {
		t.Fatal(err)
	}
	out := map[string]string{}
	for _, e := range list {
		b := make([]byte, e.Length)
		f.ReadAt(b, int64(at(56)+e.Offset))
		for i := range uint64(e.Run) {
			z, x, y := position(e.ID + i)
			out[fmt.Sprintf("%d/%d/%d", z, x, y)] = string(b)
		}
	}
	return out
}

func TestMapCut(t *testing.T) {
	for _, leaf := range []bool{false, true} {
		m, err := OpenMap(world(t, leaf), Bounds{West: 1, South: 1, East: 80, North: 60})
		if err != nil {
			t.Fatal(err)
		}
		dest := filepath.Join(t.TempDir(), "cut.pmtiles")
		f, _ := os.Create(dest)
		if err := m.Write(f); err != nil {
			t.Fatal(err)
		}
		f.Close()
		m.Close()
		got := content(t, dest)
		// North-east quarter: one tile per level, then four at zoom 3.
		if len(got) != 7 || got["0/0/0"] != "tile 0" || got["1/1/0"] != "tile 4" || got["2/2/1"] == "" || got["3/4/2"] != "sea" || got["3/5/3"] != "sea" {
			t.Errorf("leaf %v: %v", leaf, got)
		}
	}
}

func TestLargeMapUsesLeaves(t *testing.T) {
	m := &MapCut{header: make([]byte, headerSize)}
	src := filepath.Join(t.TempDir(), "src")
	os.WriteFile(src, []byte("x"), 0o600)
	m.file, _ = os.Open(src)
	defer m.Close()
	for i := range uint64(200000) {
		m.entries = append(m.entries, entry{ID: i * 3, Run: 1, Length: uint32(i*7919%50000) + 1, Offset: i * i % 1000003})
	}
	var b bytes.Buffer
	if err := m.Write(&b); err != nil {
		t.Fatal(err)
	}
	le, r := binary.LittleEndian, bytes.NewReader(b.Bytes())
	root := le.Uint64(b.Bytes()[16:])
	if root > 16384-headerSize {
		t.Fatalf("root of %d bytes", root)
	}
	links, err := readDirectory(r, headerSize, root)
	if err != nil {
		t.Fatal(err)
	}
	total := 0
	for _, l := range links {
		part, err := readDirectory(r, le.Uint64(b.Bytes()[40:])+l.Offset, uint64(l.Length))
		if err != nil || l.Run != 0 || part[0].ID != l.ID {
			t.Fatal("broken link", err)
		}
		total += len(part)
	}
	if total != 200000 {
		t.Fatalf("%d entries", total)
	}
}

func TestMapCutRefuses(t *testing.T) {
	bad := filepath.Join(t.TempDir(), "bad")
	os.WriteFile(bad, make([]byte, 200), 0o600)
	if _, err := OpenMap(bad, Bounds{0, 0, 1, 1}); err == nil {
		t.Error("not a map, but accepted")
	}
}

func TestRoads(t *testing.T) {
	if w, s, side, ok := square("2/000/799/929.gph"); !ok || w != 2.25 || s != 48.75 || side != 0.25 {
		t.Fatal(w, s, side, ok)
	}
	for _, name := range []string{"index.bin", "7/000/001.gph", "2/a/b.gph", "2/000/799/929.txt"} {
		if _, _, _, ok := square(name); ok {
			t.Error("accepted", name)
		}
	}
	src := filepath.Join(t.TempDir(), "roads.tar")
	f, _ := os.Create(src)
	w := tar.NewWriter(f)
	for _, name := range []string{"index.bin", "0/003/105.gph", "2/000/799/929.gph", "2/000/799/928.gph"} {
		w.WriteHeader(&tar.Header{Name: name, Size: int64(len(name)), Mode: 0o644})
		io.WriteString(w, name)
	}
	w.Close()
	f.Close()
	paris := Bounds{2.3, 48.8, 2.4, 48.9}
	if n, err := RoadsSize(src, paris); err != nil || n != 13+17 {
		t.Fatal(n, err)
	}
	var out bytes.Buffer
	if err := WriteRoads(src, paris, &out); err != nil {
		t.Fatal(err)
	}
	r, names := tar.NewReader(&out), ""
	for h, err := r.Next(); err == nil; h, err = r.Next() {
		names += h.Name + " "
	}
	if names != "0/003/105.gph 2/000/799/929.gph " {
		t.Error(names)
	}
	if err := WriteRoads(src, Bounds{100, 0, 101, 1}, io.Discard); !errors.Is(err, ErrEmpty) {
		t.Error(err)
	}
}

func TestPlaces(t *testing.T) {
	house := func(n string, lon float64) string {
		return fmt.Sprintf(`{"type":"Place","content":[{"osm_key":"place","address_type":"house","housenumber":%q,"postcode":"75004","address":{"street":"Rue de Rivoli","city":"Paris"},"centroid":[%f,48.857]}]}`, n, lon)
	}
	dump := strings.Join([]string{
		`{"type":"NominatimDumpFile","content":{"version":"0.1.0"}}`,
		house("12", 2.351), house("12", 2.351), house("4", 2.352), house("12 bis", 2.3512),
		`{"type":"Place","content":[{"osm_key":"highway","address_type":"street","importance":0.05,"name":{"name":"Rue de Rivoli"},"postcode":"75004","address":{"city":"Paris"},"centroid":[2.35,48.857]}]}`,
		`{"type":"Place","content":[{"osm_key":"place","address_type":"city","importance":0.82,"name":{"name":"Paris","old_name":"Lutèce","name:en":"Paris","name:de":"Pa\tris!"},"address":{},"centroid":[2.35,48.85]}]}`,
		`{"type":"Place","content":[{"osm_key":"tourism","address_type":"house","housenumber":"5","name":{"name":"Tour Eiffel","name:en":"Eiffel Tower"},"postcode":"75007","address":{"street":"Avenue Anatole France","city":["Paris"]},"centroid":[2.2945,48.8582]}]}`,
		`{"type":"Place","content":[{"osm_key":"amenity","osm_value":"fuel","address_type":"house","name":{"name":"Total"},"address":{"city":"Paris"},"centroid":[2.35,48.85]}]}`,
	}, "\n")
	dest := filepath.Join(t.TempDir(), "places.tsv.gz")
	if err := BuildPlaces(strings.NewReader(dump), dest, []string{"en", "de"}); err != nil {
		t.Fatal(err)
	}
	f, _ := os.Open(dest)
	defer f.Close()
	z, _ := gzip.NewReader(f)
	b, _ := io.ReadAll(z)
	want := "fuel\tTotal\tParis\t\t0\t4885000\t235000\t\n" +
		"p\tTour Eiffel\t5 Avenue Anatole France, 75007 Paris\tEiffel Tower\t0\t4885820\t229450\t\n" +
		"s\tAvenue Anatole France\t75007 Paris\t\t0\t4885820\t229450\t5:0,0\n" +
		"s\tRue de Rivoli\t75004 Paris\t\t5\t4885700\t235000\t4:0,200;12:0,100;12 bis:0,120\n" +
		"t\tParis\t\tPa ris!\t82\t4885000\t235000\t\n"
	if string(b) != want {
		t.Fatalf("got\n%s\nwant\n%s", b, want)
	}
	var out bytes.Buffer
	if err := WritePlaces(dest, Bounds{2.29, 48.85, 2.30, 48.86}, &out); err != nil || strings.Count(out.String(), "\n") != 2 {
		t.Fatal(out.String(), err)
	}
}
