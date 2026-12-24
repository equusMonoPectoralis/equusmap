// Package prepare downloads OpenStreetMap data and builds the map, the address
// index and the input of the routing engine. Each step is skipped when its
// result already matches the requested region.
package prepare

import (
	"bufio"
	"bytes"
	"context"
	"crypto/md5"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"log/slog"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"strconv"
	"strings"
	"time"

	"github.com/equusMonoPectoralis/equusmap/server/internal/france"
	"github.com/equusMonoPectoralis/equusmap/server/internal/offline"
	"github.com/klauspost/compress/zstd"
)

// Region holds the sources of a map. Outline limits the address index.
type Region struct{ PBF, Addresses, Outline string }

type Config struct {
	Region
	DataDir, RoutingDir, PhotonDir string
	TransitDir                     string // none without public transport
	Transit                        bool
	NoSearch                       bool     // no address index
	FrenchURL                      string   // address files of the French departments; empty: not used
	TransitFeeds                   []string // more timetables than the known ones
	TransitRefresh                 time.Duration
	PlanetilerJar, PhotonJar       string
	ToolVersion                    string
	Memory                         string // Java heap, for example 4g
	Languages                      string
	Update                         bool // look for newer data
	Report                         func(step int, done, total int64)
	Log                            *slog.Logger
}

type state struct {
	PBF       string `json:"pbf"`
	Map       string `json:"map"`
	Addresses string `json:"addresses"`
}

// Run brings every data set up to date with the configuration.
func Run(ctx context.Context, c Config) error {
	for _, d := range []string{filepath.Join(c.DataDir, "map"), filepath.Join(c.DataDir, "cache"), c.RoutingDir, c.PhotonDir} {
		if err := os.MkdirAll(d, 0o755); err != nil {
			return err
		}
	}
	statePath := filepath.Join(c.DataDir, "state.json")
	var st state
	if b, err := os.ReadFile(statePath); err == nil {
		if err := json.Unmarshal(b, &st); err != nil {
			return fmt.Errorf("read %s: %w", statePath, err)
		}
	}
	save := func() error {
		b, _ := json.MarshalIndent(st, "", "  ")
		if err := os.WriteFile(statePath+".tmp", b, 0o644); err != nil {
			return err
		}
		return os.Rename(statePath+".tmp", statePath)
	}
	if c.Report == nil {
		c.Report = func(int, int64, int64) {}
	}
	pbf := filepath.Join(c.RoutingDir, "region.osm.pbf")
	mapFile := filepath.Join(c.DataDir, "map", "region.pmtiles")
	index := filepath.Join(c.PhotonDir, "photon_data")
	places := filepath.Join(c.DataDir, "map", "places.tsv.gz")
	ready := filepath.Join(c.RoutingDir, ".ready")

	if c.Update || !strings.HasPrefix(st.PBF, c.PBF+" ") || !exists(pbf) {
		c.Log.Info("step 1/3: OpenStreetMap data")
		c.Report(1, 0, 0)
		sum, err := remoteMD5(ctx, c.PBF)
		if err != nil {
			return err
		}
		if key := c.PBF + " " + sum; st.PBF != key || !exists(pbf) {
			if err := download(ctx, c, 1, c.PBF, pbf, sum); err != nil {
				return err
			}
			st.PBF = key
			if err := save(); err != nil {
				return err
			}
		}
	}
	// The routing engine rebuilds its roads when this text changes.
	if err := replaceFile(ready, st.PBF); err != nil {
		return err
	}

	if key := st.PBF + " " + c.ToolVersion; st.Map != key || !exists(mapFile) {
		c.Log.Info("step 2/3: map tiles")
		c.Report(2, 0, 0)
		if err := buildMap(ctx, c, pbf, mapFile); err != nil {
			return fmt.Errorf("build map: %w", err)
		}
		st.Map = key
		if err := save(); err != nil {
			return err
		}
	}

	base := c.Addresses + " " + c.Outline + " " + c.Languages + " "
	prefix := base
	if c.FrenchURL != "" {
		prefix += "with-french-addresses "
	}
	if c.NoSearch {
		c.Log.Info("no address index: SEARCH_ENABLED is false")
	} else if c.Update || !strings.HasPrefix(st.Addresses, prefix) || !exists(index) || !exists(places) {
		c.Log.Info("step 3/3: address index")
		c.Report(3, 0, 0)
		sum, err := remoteMD5(ctx, c.Addresses)
		if err != nil {
			return err
		}
		if key := prefix + sum; st.Addresses != key || !exists(index) || !exists(places) {
			complete, err := buildAddresses(ctx, c, sum, index, places)
			if err != nil {
				return fmt.Errorf("build addresses: %w", err)
			}
			if st.Addresses = key; !complete {
				st.Addresses = base + sum // the search works; the next run tries again
			}
			if err := save(); err != nil {
				return err
			}
		}
	}
	if c.TransitDir != "" {
		// Everything else works without timetables.
		if err := updateTimetables(ctx, c, st.PBF); err != nil {
			c.Log.Warn("timetables not updated", "error", err)
		}
	}
	c.Log.Info("all data is ready")
	return nil
}

// replaceFile writes a short text at once, so that no other container reads half of it.
func replaceFile(path, text string) error {
	if b, err := os.ReadFile(path); err == nil && string(b) == text {
		return nil
	}
	if err := os.WriteFile(path+".tmp", []byte(text), 0o644); err != nil {
		return err
	}
	return os.Rename(path+".tmp", path)
}

func exists(p string) bool { _, err := os.Stat(p); return err == nil }

func get(ctx context.Context, url string, offset int64) (*http.Response, error) {
	req, err := http.NewRequestWithContext(ctx, "GET", url, nil)
	if err != nil {
		return nil, err
	}
	req.Header.Set("User-Agent", "equusmap-server")
	if offset > 0 {
		req.Header.Set("Range", "bytes="+strconv.FormatInt(offset, 10)+"-")
	}
	res, err := http.DefaultClient.Do(req)
	if err != nil {
		return nil, err
	}
	if res.StatusCode != 200 && res.StatusCode != 206 {
		res.Body.Close()
		return nil, fmt.Errorf("download %s: %s", url, res.Status)
	}
	return res, nil
}

func remoteMD5(ctx context.Context, url string) (string, error) {
	res, err := get(ctx, url+".md5", 0)
	if err != nil {
		return "", err
	}
	defer res.Body.Close()
	b, err := io.ReadAll(io.LimitReader(res.Body, 1024))
	if err != nil {
		return "", err
	}
	f := strings.Fields(string(b))
	if len(f) == 0 || len(f[0]) != 32 {
		return "", fmt.Errorf("no checksum at %s.md5", url)
	}
	return f[0], nil
}

// download resumes a partial file, checks its MD5 sum if there is one, then moves it in place.
func download(ctx context.Context, c Config, step int, url, dest, sum string) error {
	part := dest + ".part"
	if sum != "" {
		part = dest + "." + sum[:8] + ".part"
	} else if err := os.Remove(part); err != nil && !errors.Is(err, os.ErrNotExist) { // maybe of another version
		return err
	}
	var err error
	for try := range 5 {
		if try > 0 {
			c.Log.Warn("download interrupted, retrying", "error", err)
			select {
			case <-ctx.Done():
				return ctx.Err()
			case <-time.After(time.Duration(try*5) * time.Second):
			}
		}
		if err = fetch(ctx, c, step, url, part); err == nil {
			break
		}
		if disk := (*os.PathError)(nil); errors.As(err, &disk) {
			return err // a full or read-only disk will not fix itself
		}
	}
	if err != nil {
		return err
	}
	if sum == "" {
		return os.Rename(part, dest)
	}
	f, err := os.Open(part)
	if err != nil {
		return err
	}
	h := md5.New()
	_, err = io.Copy(h, f)
	f.Close()
	if err != nil {
		return err
	}
	if got := hex.EncodeToString(h.Sum(nil)); got != sum {
		os.Remove(part)
		return fmt.Errorf("checksum mismatch for %s: the source may have just been updated, try again", url)
	}
	return os.Rename(part, dest)
}

func fetch(ctx context.Context, c Config, step int, url, part string) error {
	f, err := os.OpenFile(part, os.O_CREATE|os.O_RDWR, 0o644)
	if err != nil {
		return err
	}
	defer f.Close()
	offset, err := f.Seek(0, io.SeekEnd)
	if err != nil {
		return err
	}
	res, err := get(ctx, url, offset)
	if err != nil {
		return err
	}
	defer res.Body.Close()
	if res.StatusCode == 200 && offset > 0 { // the source ignored the range
		if err := f.Truncate(0); err != nil {
			return err
		}
		if offset, err = f.Seek(0, io.SeekStart); err != nil {
			return err
		}
	}
	p := &progress{c: c, step: step, name: filepath.Base(url), done: offset, total: offset + res.ContentLength, last: time.Now()}
	if _, err := io.Copy(io.MultiWriter(f, p), res.Body); err != nil {
		return err
	}
	return f.Close()
}

type progress struct {
	c           Config
	step        int
	name        string
	done, total int64
	last        time.Time
}

func (p *progress) Write(b []byte) (int, error) {
	p.done += int64(len(b))
	if p.c.Report != nil {
		p.c.Report(p.step, p.done, p.total)
	}
	if time.Since(p.last) > 10*time.Second && p.total > 0 {
		p.last = time.Now()
		p.c.Log.Info("downloading", "file", p.name, "percent", p.done*100/p.total, "total_mb", p.total/1e6)
	}
	return len(b), nil
}

func java(ctx context.Context, c Config, args ...string) *exec.Cmd {
	cmd := exec.CommandContext(ctx, "java", append([]string{"-Xmx" + c.Memory}, args...)...)
	cmd.Stdout, cmd.Stderr = os.Stdout, os.Stderr
	return cmd
}

func buildMap(ctx context.Context, c Config, pbf, dest string) error {
	cache := filepath.Join(c.DataDir, "cache")
	tmp := filepath.Join(c.DataDir, "map", "building.pmtiles")
	if err := java(ctx, c, "-jar", c.PlanetilerJar, "--osm-path="+pbf, "--output="+tmp, "--force", "--download",
		"--download-dir="+filepath.Join(cache, "sources"), "--tmpdir="+filepath.Join(cache, "tmp")).Run(); err != nil {
		return err
	}
	return os.Rename(tmp, dest)
}

func buildAddresses(ctx context.Context, c Config, sum, index, places string) (complete bool, err error) {
	dump := filepath.Join(c.DataDir, "cache", "addresses.jsonl.zst")
	if err := download(ctx, c, 3, c.Addresses, dump, sum); err != nil {
		return false, err
	}
	var area Outline
	if c.Outline != "" {
		var err error
		if area, err = remoteOutline(ctx, c.Outline); err != nil {
			return false, err
		}
	}
	f, err := os.Open(dump)
	if err != nil {
		return false, err
	}
	defer f.Close()
	size := int64(0)
	if st, err := f.Stat(); err == nil {
		size = st.Size()
	}
	z, err := zstd.NewReader(&reading{f, func(done int64) { c.Report(4, done, size) }, 0})
	if err != nil {
		return false, err
	}
	defer z.Close()

	french, complete := downloadFrench(ctx, c, area)
	var known france.Known
	if len(french) > 0 {
		known = france.Known{}
	}

	building := index + ".building"
	if err := os.RemoveAll(building); err != nil {
		return false, err
	}
	cmd := java(ctx, c, "-jar", c.PhotonJar, "import", "-import-file", "-", "-data-dir", building, "-languages", c.Languages)
	in, err := cmd.StdinPipe()
	if err != nil {
		return false, err
	}
	if err := cmd.Start(); err != nil {
		return false, err
	}
	// The same lines feed the search engine and the list for offline phones.
	pr, pw := io.Pipe()
	listed := make(chan error, 1)
	go func() {
		err := offline.BuildPlaces(pr, places, strings.Split(c.Languages, ","))
		pr.CloseWithError(err)
		listed <- err
	}()
	both := io.MultiWriter(in, pw)
	kept, filterErr := Filter(z, both, area, known)
	if filterErr == nil {
		var added int
		if added, filterErr = addFrench(french, both, area, known); added > 0 {
			c.Log.Info("French addresses added", "places", added)
		}
	}
	in.Close()
	pw.CloseWithError(filterErr)
	if err := errors.Join(filterErr, <-listed, cmd.Wait()); err != nil {
		return false, err
	}
	if kept == 0 {
		return false, errors.New("no address found inside the region outline")
	}
	c.Log.Info("addresses imported", "places", kept)
	if err := os.RemoveAll(index); err != nil {
		return false, err
	}
	if err := os.Rename(building, index); err != nil {
		return false, err
	}
	return complete, os.Remove(dump)
}

// downloadFrench gets the address files of the French departments of the area.
// Without them the search still works, so a failure is only told.
func downloadFrench(ctx context.Context, c Config, area Outline) (files []string, complete bool) {
	if c.FrenchURL == "" || area == nil {
		return nil, true
	}
	for _, code := range france.Departments(area.Contains) {
		dest := filepath.Join(c.DataDir, "cache", "addresses-"+code+".csv.gz")
		if err := download(ctx, c, 3, fmt.Sprintf(c.FrenchURL, code), dest, ""); err != nil {
			c.Log.Warn("French addresses missing", "department", code, "error", err)
			return files, false
		}
		files = append(files, dest)
	}
	return files, true
}

func addFrench(files []string, w io.Writer, area Outline, known france.Known) (total int, err error) {
	var id uint64
	for _, name := range files {
		f, err := os.Open(name)
		if err != nil {
			return total, err
		}
		n, err := france.Convert(f, w, area.Contains, known, &id)
		f.Close()
		if total += n; err != nil {
			return total, fmt.Errorf("%s: %w", filepath.Base(name), err)
		}
		os.Remove(name)
	}
	return total, nil
}

// reading tells how much of a file was read.
type reading struct {
	io.Reader
	told func(int64)
	done int64
}

func (r *reading) Read(b []byte) (int, error) {
	n, err := r.Reader.Read(b)
	r.done += int64(n)
	r.told(r.done)
	return n, err
}

// Outline is a list of rings; a point is inside when it is in an odd number of them.
type Outline [][][2]float64

func remoteOutline(ctx context.Context, url string) (Outline, error) {
	res, err := get(ctx, url, 0)
	if err != nil {
		return nil, err
	}
	defer res.Body.Close()
	return ParseOutline(res.Body)
}

// ParseOutline reads the Osmosis polygon format used by Geofabrik.
func ParseOutline(r io.Reader) (Outline, error) {
	var out Outline
	var ring [][2]float64
	inside := false
	sc := bufio.NewScanner(r)
	for first := true; sc.Scan(); first = false {
		f := strings.Fields(sc.Text())
		switch {
		case first || len(f) == 0:
		case f[0] == "END" && inside:
			out, ring, inside = append(out, ring), nil, false
		case f[0] == "END":
			if len(out) == 0 {
				return nil, errors.New("empty region outline")
			}
			return out, nil
		case !inside:
			inside = true // ring name
		default:
			if len(f) < 2 {
				return nil, errors.New("invalid region outline")
			}
			x, err1 := strconv.ParseFloat(f[0], 64)
			y, err2 := strconv.ParseFloat(f[1], 64)
			if err := errors.Join(err1, err2); err != nil {
				return nil, err
			}
			ring = append(ring, [2]float64{x, y})
		}
	}
	return nil, errors.Join(errors.New("truncated region outline"), sc.Err())
}

func (o Outline) Contains(x, y float64) bool {
	in := false
	for _, ring := range o {
		for i, j := 0, len(ring)-1; i < len(ring); j, i = i, i+1 {
			a, b := ring[i], ring[j]
			if (a[1] > y) != (b[1] > y) && x < (b[0]-a[0])*(y-a[1])/(b[1]-a[1])+a[0] {
				in = !in
			}
		}
	}
	return in
}

var (
	placeMark    = []byte(`"type":"Place"`)
	centroidMark = []byte(`"centroid":[`)
	numberMark   = []byte(`"housenumber":`)
)

// Filter copies header lines and the places inside the outline. A country dump
// holds tens of gigabytes of JSON, so the position is read without decoding.
// The addresses that have a number are noted in known, if there is one.
func Filter(r io.Reader, w io.Writer, area Outline, known france.Known) (kept int, err error) {
	in, out := bufio.NewReaderSize(r, 1<<20), bufio.NewWriterSize(w, 1<<20)
	for {
		line, readErr := readLine(in)
		if len(line) > 0 {
			place := bytes.Contains(line[:min(len(line), 64)], placeMark)
			keep := true
			if place && area != nil {
				x, y, ok := centroid(line)
				if !ok {
					return kept, errors.New("place without position: unsupported address dump format")
				}
				keep = area.Contains(x, y)
			}
			if keep {
				if _, err := out.Write(line); err != nil {
					return kept, err
				}
				if place {
					if known != nil && bytes.Contains(line, numberMark) {
						known.Note(line)
					}
					kept++
				}
			}
		}
		if readErr == io.EOF {
			return kept, out.Flush()
		} else if readErr != nil {
			return kept, readErr
		}
	}
}

// readLine avoids a copy for every line that fits in the buffer.
func readLine(r *bufio.Reader) ([]byte, error) {
	line, err := r.ReadSlice('\n')
	if err != bufio.ErrBufferFull {
		return line, err
	}
	head := bytes.Clone(line)
	rest, err := r.ReadBytes('\n')
	return append(head, rest...), err
}

func centroid(line []byte) (x, y float64, ok bool) {
	i := bytes.Index(line, centroidMark)
	if i < 0 {
		return 0, 0, false
	}
	rest := line[i+len(centroidMark):]
	end := bytes.IndexByte(rest, ']')
	if end < 0 {
		return 0, 0, false
	}
	a, b, found := strings.Cut(string(rest[:end]), ",")
	x, err1 := strconv.ParseFloat(strings.TrimSpace(a), 64)
	y, err2 := strconv.ParseFloat(strings.TrimSpace(b), 64)
	return x, y, found && err1 == nil && err2 == nil
}
