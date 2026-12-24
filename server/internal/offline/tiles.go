// Package offline cuts an area out of the server's data, so that a phone can
// keep the map, the roads and the addresses of that area.
package offline

import (
	"bufio"
	"bytes"
	"cmp"
	"compress/gzip"
	"encoding/binary"
	"errors"
	"io"
	"math"
	"os"
	"slices"
)

// Bounds is an area in degrees.
type Bounds struct {
	West  float64 `json:"west"`
	South float64 `json:"south"`
	East  float64 `json:"east"`
	North float64 `json:"north"`
}

func (b Bounds) Valid() bool {
	return b.West >= -180 && b.East <= 180 && b.South >= -85 && b.North <= 85 && b.West < b.East && b.South < b.North
}

func (b Bounds) touches(west, south, east, north float64) bool {
	return west <= b.East && east >= b.West && south <= b.North && north >= b.South
}

const headerSize = 127

var errMap = errors.New("unreadable map file")

// entry is a line of a PMTiles directory: Run tiles from ID share the same content.
type entry struct {
	ID     uint64
	Run    uint32 // 0 for a link to another directory
	Length uint32
	Offset uint64
}

func readDirectory(r io.ReaderAt, offset, length uint64) ([]entry, error) {
	z, err := gzip.NewReader(io.NewSectionReader(r, int64(offset), int64(length)))
	if err != nil {
		return nil, err
	}
	in := bufio.NewReader(z)
	var bad error
	next := func() uint64 {
		v, err := binary.ReadUvarint(in)
		if err != nil && bad == nil {
			bad = err
		}
		return v
	}
	n := next()
	if n > 1<<24 {
		return nil, errMap
	}
	out := make([]entry, n)
	var id uint64
	for i := range out {
		id += next()
		out[i].ID = id
	}
	for i := range out {
		out[i].Run = uint32(next())
	}
	for i := range out {
		out[i].Length = uint32(next())
	}
	for i := range out {
		if v := next(); v > 0 {
			out[i].Offset = v - 1
		} else if i > 0 {
			out[i].Offset = out[i-1].Offset + uint64(out[i-1].Length)
		} else {
			return nil, errMap
		}
	}
	return out, bad
}

func writeDirectory(entries []entry) []byte {
	var b bytes.Buffer
	z, _ := gzip.NewWriterLevel(&b, gzip.BestCompression)
	var buf []byte
	buf = binary.AppendUvarint(buf, uint64(len(entries)))
	var last uint64
	for _, e := range entries {
		buf = binary.AppendUvarint(buf, e.ID-last)
		last = e.ID
	}
	for _, e := range entries {
		buf = binary.AppendUvarint(buf, uint64(e.Run))
	}
	for _, e := range entries {
		buf = binary.AppendUvarint(buf, uint64(e.Length))
	}
	for i, e := range entries {
		if i > 0 && e.Offset == entries[i-1].Offset+uint64(entries[i-1].Length) {
			buf = binary.AppendUvarint(buf, 0)
		} else {
			buf = binary.AppendUvarint(buf, e.Offset+1)
		}
	}
	z.Write(buf)
	z.Close()
	return b.Bytes()
}

// position converts a PMTiles identifier: the tiles of each zoom level follow a Hilbert curve.
func position(id uint64) (z uint8, x, y uint32) {
	var before uint64
	for z = 0; z < 32; z++ {
		count := uint64(1) << (2 * z)
		if id < before+count {
			break
		}
		before += count
	}
	t := id - before
	for s := uint32(1); s < 1<<z; s *= 2 {
		rx := uint32(t/2) & 1
		ry := uint32(t^uint64(rx)) & 1
		if ry == 0 {
			if rx == 1 {
				x, y = s-1-x, s-1-y
			}
			x, y = y, x
		}
		x += s * rx
		y += s * ry
		t /= 4
	}
	return z, x, y
}

func column(lon float64, z uint8) uint32 {
	n := float64(uint32(1) << z)
	return uint32(min(max(math.Floor((lon+180)/360*n), 0), n-1))
}

func row(lat float64, z uint8) uint32 {
	n := float64(uint32(1) << z)
	s := math.Sin(lat * math.Pi / 180)
	return uint32(min(max(math.Floor((0.5-math.Log((1+s)/(1-s))/(4*math.Pi))*n), 0), n-1))
}

// MapCut is the part of a map that an area needs.
type MapCut struct {
	file    *os.File
	header  []byte
	entries []entry // offsets inside the new file
	copies  []entry // offsets inside the source
	bounds  Bounds
	Bytes   int64
}

func (m *MapCut) Close() error { return m.file.Close() }

// OpenMap selects the tiles of an area without reading them.
func OpenMap(path string, b Bounds) (*MapCut, error) {
	f, err := os.Open(path)
	if err != nil {
		return nil, err
	}
	m, err := selectTiles(f, b)
	if err != nil {
		f.Close()
		return nil, err
	}
	return m, nil
}

func selectTiles(f *os.File, b Bounds) (*MapCut, error) {
	h := make([]byte, headerSize)
	if _, err := f.ReadAt(h, 0); err != nil {
		return nil, err
	}
	if string(h[:7]) != "PMTiles" || h[7] != 3 || h[97] != 2 {
		return nil, errMap
	}
	at := func(i int) uint64 { return binary.LittleEndian.Uint64(h[i:]) }
	m := &MapCut{file: f, header: h, bounds: b}

	type box struct{ x0, x1, y0, y1 uint32 }
	var boxes [32]box
	for z := range boxes {
		boxes[z] = box{column(b.West, uint8(z)), column(b.East, uint8(z)), row(b.North, uint8(z)), row(b.South, uint8(z))}
	}
	wanted := func(id uint64) bool {
		z, x, y := position(id)
		a := boxes[z]
		return x >= a.x0 && x <= a.x1 && y >= a.y0 && y <= a.y1
	}

	moved := map[uint64]uint64{}
	var size uint64
	keep := func(e entry, id uint64) {
		to, ok := moved[e.Offset]
		if !ok {
			to = size
			moved[e.Offset] = to
			m.copies = append(m.copies, entry{Offset: at(56) + e.Offset, Length: e.Length})
			size += uint64(e.Length)
		}
		if n := len(m.entries); n > 0 && m.entries[n-1].Offset == to && m.entries[n-1].ID+uint64(m.entries[n-1].Run) == id {
			m.entries[n-1].Run++
			return
		}
		m.entries = append(m.entries, entry{ID: id, Run: 1, Length: e.Length, Offset: to})
	}
	var walk func(offset, length uint64, depth int) error
	walk = func(offset, length uint64, depth int) error {
		if depth > 4 {
			return errMap
		}
		list, err := readDirectory(f, offset, length)
		if err != nil {
			return err
		}
		for _, e := range list {
			if e.Run == 0 {
				if err := walk(at(40)+e.Offset, uint64(e.Length), depth+1); err != nil {
					return err
				}
				continue
			}
			for i := range uint64(e.Run) {
				if wanted(e.ID + i) {
					keep(e, e.ID+i)
				}
			}
		}
		return nil
	}
	if err := walk(at(8), at(16), 0); err != nil {
		return nil, err
	}
	if len(m.entries) == 0 {
		return nil, ErrEmpty
	}
	m.Bytes = int64(size)
	return m, nil
}

// ErrEmpty means that the server has no data in the area.
var ErrEmpty = errors.New("no data in this area")

// Write stores the area as a complete PMTiles file.
func (m *MapCut) Write(w io.Writer) error {
	slices.SortFunc(m.entries, func(a, b entry) int { return cmp.Compare(a.ID, b.ID) })
	root, leaves := writeDirectory(m.entries), []byte(nil)
	// Readers fetch the header and the root in the first 16 KiB.
	for size := 4096; len(root) > 16384-headerSize; size *= 2 {
		var links []entry
		leaves = nil
		for part := range slices.Chunk(m.entries, size) {
			b := writeDirectory(part)
			links = append(links, entry{ID: part[0].ID, Length: uint32(len(b)), Offset: uint64(len(leaves))})
			leaves = append(leaves, b...)
		}
		root = writeDirectory(links)
	}
	le := binary.LittleEndian
	h := slices.Clone(m.header)
	meta := make([]byte, le.Uint64(h[32:]))
	if _, err := m.file.ReadAt(meta, int64(le.Uint64(h[24:]))); err != nil {
		return err
	}
	var tiles, offset uint64 = 0, headerSize
	for _, e := range m.entries {
		tiles += uint64(e.Run)
	}
	for i, n := range []uint64{uint64(len(root)), uint64(len(meta)), uint64(len(leaves)), uint64(m.Bytes)} {
		le.PutUint64(h[8+16*i:], offset)
		le.PutUint64(h[16+16*i:], n)
		offset += n
	}
	le.PutUint64(h[72:], tiles)
	le.PutUint64(h[80:], uint64(len(m.entries)))
	le.PutUint64(h[88:], uint64(len(m.copies)))
	degrees := func(at int, v float64) { le.PutUint32(h[at:], uint32(int32(math.Round(v*1e7)))) }
	degrees(102, m.bounds.West)
	degrees(106, m.bounds.South)
	degrees(110, m.bounds.East)
	degrees(114, m.bounds.North)
	degrees(119, (m.bounds.West+m.bounds.East)/2)
	degrees(123, (m.bounds.South+m.bounds.North)/2)
	for _, part := range [][]byte{h, root, meta, leaves} {
		if _, err := w.Write(part); err != nil {
			return err
		}
	}
	for _, c := range m.copies {
		if _, err := io.Copy(w, io.NewSectionReader(m.file, int64(c.Offset), int64(c.Length))); err != nil {
			return err
		}
	}
	return nil
}
