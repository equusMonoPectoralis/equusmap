package offline

import (
	"archive/tar"
	"errors"
	"io"
	"os"
	"strconv"
	"strings"
)

// Valhalla cuts the world into squares of these sizes, in degrees, one size per road level.
var squares = map[int]float64{0: 4, 1: 1, 2: 0.25}

// square returns the area of a road tile from its name: 2/000/799/929.gph.
func square(name string) (west, south, side float64, ok bool) {
	level, rest, found := strings.Cut(strings.TrimSuffix(strings.TrimPrefix(name, "./"), ".gph"), "/")
	l, err1 := strconv.Atoi(level)
	id, err2 := strconv.Atoi(strings.ReplaceAll(rest, "/", ""))
	side, known := squares[l]
	if !found || err1 != nil || err2 != nil || !known || !strings.HasSuffix(name, ".gph") {
		return 0, 0, 0, false
	}
	columns := int(360 / side)
	return float64(id%columns)*side - 180, float64(id/columns)*side - 90, side, true
}

// eachRoadTile reads the archive of the routing engine. The index at its start
// is skipped: the engine reads the archive itself when there is none.
func eachRoadTile(path string, b Bounds, f func(*tar.Header, io.Reader) error) error {
	in, err := os.Open(path)
	if err != nil {
		return err
	}
	defer in.Close()
	t := tar.NewReader(in)
	for {
		h, err := t.Next()
		if errors.Is(err, io.EOF) {
			return nil
		} else if err != nil {
			return err
		}
		w, s, side, ok := square(h.Name)
		if !ok || !b.touches(w, s, w+side, s+side) {
			continue
		}
		if err := f(h, t); err != nil {
			return err
		}
	}
}

func RoadsSize(path string, b Bounds) (n int64, err error) {
	err = eachRoadTile(path, b, func(h *tar.Header, _ io.Reader) error { n += h.Size; return nil })
	return n, err
}

// WriteRoads copies the road tiles that touch the area into a smaller archive.
func WriteRoads(path string, b Bounds, w io.Writer) error {
	out := tar.NewWriter(w)
	count := 0
	err := eachRoadTile(path, b, func(h *tar.Header, r io.Reader) error {
		count++
		if err := out.WriteHeader(&tar.Header{Name: h.Name, Mode: 0o644, Size: h.Size, Format: tar.FormatUSTAR}); err != nil {
			return err
		}
		_, err := io.Copy(out, r)
		return err
	})
	if err != nil {
		return err
	}
	if count == 0 {
		return ErrEmpty
	}
	return out.Close()
}
