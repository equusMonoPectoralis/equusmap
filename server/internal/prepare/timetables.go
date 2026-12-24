package prepare

import (
	"context"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"maps"
	"net/http"
	"os"
	"path/filepath"
	"regexp"
	"slices"
	"strings"
	"time"

	"github.com/equusMonoPectoralis/equusmap/server/internal/transit"
)

// Timetables cover a few weeks only: they are looked for again after this time.
const (
	timetableAge   = 3 * 24 * time.Hour
	timetableCheck = 6 * time.Hour // after a failure
)

type timetables struct {
	Key   string            `json:"key"` // region and networks asked for
	At    int64             `json:"at"`
	Built int64             `json:"built"` // first day of the journeys
	Late  bool              `json:"late"`  // a network did not answer
	Stamp map[string]string `json:"stamp"` // version of each file
}

func (t timetables) age() time.Duration {
	if t.Late {
		return timetableCheck
	}
	return timetableAge
}

// TransitSource is named under the journeys, as the licences ask.
type TransitSource struct {
	Name    string `json:"name"`
	License string `json:"license,omitempty"`
}

// ReadTransitSources tells which networks the prepared journeys use.
func ReadTransitSources(dir string) []TransitSource {
	var s []TransitSource
	readJSON(filepath.Join(dir, "transit.json"), &s)
	return s
}

var plainMD5 = regexp.MustCompile(`^[0-9a-f]{32}$`)

// updateTimetables downloads the timetables of the region and names them to
// the transit engine, which builds its own data. A network that fails is left
// out, or keeps its previous file: it never blocks the rest.
func updateTimetables(ctx context.Context, c Config, pbfKey string) error {
	dir := filepath.Join(c.TransitDir, "feeds")
	if err := os.MkdirAll(dir, 0o755); err != nil {
		return err
	}
	ready := filepath.Join(c.TransitDir, ".ready")
	recordPath := filepath.Join(c.TransitDir, "timetables.json")
	key := fmt.Sprint(c.Transit, c.TransitFeeds, c.Outline, pbfKey)
	var old timetables
	readJSON(recordPath, &old)
	if !c.Update && old.Key == key && time.Since(time.Unix(old.At, 0)) < old.age() {
		return nil
	}

	var feeds []transit.Feed
	if c.Transit {
		if c.Outline != "" {
			area, err := remoteOutline(ctx, c.Outline)
			if err != nil {
				return err
			}
			feeds = transit.Inside(area.Contains)
		}
		for i, url := range c.TransitFeeds {
			feeds = append(feeds, transit.Feed{ID: fmt.Sprintf("own-%d", i+1), Name: "", URL: url})
		}
	}
	c.Log.Info("timetables", "networks", len(feeds))
	c.Report(5, 0, 0)
	now := timetables{Key: key, At: time.Now().Unix(), Built: time.Now().Unix(), Stamp: map[string]string{}}
	var sources []TransitSource
	var config strings.Builder
	config.WriteString("osm: /routing/region.osm.pbf\nstreet_routing: true\ntimetable:\n  first_day: TODAY\n  num_days: 28\n  with_shapes: true\n  datasets:\n")
	for _, f := range feeds {
		path := filepath.Join(dir, f.ID+".zip")
		stamp, err := fetchFeed(ctx, c, f.URL, path, old.Stamp[f.ID])
		if ctx.Err() != nil {
			return ctx.Err()
		}
		if err != nil {
			c.Log.Warn("timetable not updated", "network", f.ID, "error", err)
			now.Late = true
			if !exists(path) {
				continue
			}
			stamp = old.Stamp[f.ID]
		}
		now.Stamp[f.ID] = stamp
		// JSON strings are valid YAML.
		quoted, _ := json.Marshal("/transit/feeds/" + f.ID + ".zip")
		fmt.Fprintf(&config, "    %s:\n      path: %s\n", f.ID, quoted)
		if s := (TransitSource{f.Name, f.License}); f.Name != "" && !slices.Contains(sources, s) {
			sources = append(sources, s)
		}
	}
	files, err := os.ReadDir(dir)
	if err != nil {
		return err
	}
	for _, f := range files { // networks of another region
		id, _, _ := strings.Cut(f.Name(), ".")
		if _, used := now.Stamp[id]; !used {
			if err := os.Remove(filepath.Join(dir, f.Name())); err != nil {
				return err
			}
		}
	}
	if err := os.WriteFile(filepath.Join(c.TransitDir, "config.yml"), []byte(config.String()), 0o644); err != nil {
		return err
	}
	// The engine knows four weeks from the day it built its data: it starts again after a few days even without news.
	if old.Key == key && maps.Equal(old.Stamp, now.Stamp) && time.Since(time.Unix(old.Built, 0)) < timetableAge {
		now.Built = old.Built
	}
	want := "" // no network: the engine stops
	if len(now.Stamp) > 0 {
		h := sha256.Sum256(fmt.Append(nil, key, now.Stamp, now.Built, config.String()))
		want = hex.EncodeToString(h[:])
	}
	if sources == nil {
		sources = []TransitSource{}
	}
	return errors.Join(writeJSON(filepath.Join(c.DataDir, "transit.json"), sources), replaceFile(ready, want), writeJSON(recordPath, now))
}

// fetchFeed downloads a file only when its version changed, and returns that version.
func fetchFeed(ctx context.Context, c Config, url, path, old string) (string, error) {
	req, err := http.NewRequestWithContext(ctx, "HEAD", url, nil)
	if err != nil {
		return "", err
	}
	req.Header.Set("User-Agent", "equusmap-server")
	res, err := http.DefaultClient.Do(req)
	if err != nil {
		return "", err
	}
	res.Body.Close()
	if res.StatusCode != 200 {
		return "", fmt.Errorf("%s: %s", url, res.Status)
	}
	stamp := strings.Trim(strings.TrimPrefix(res.Header.Get("ETag"), "W/"), `"`)
	sum := ""
	if plainMD5.MatchString(stamp) && res.Header.Get("X-Goog-Stored-Content-Length") != "" {
		sum = stamp // the storage of the Mobility Database gives the MD5 sum
	}
	if stamp == "" {
		stamp = res.Header.Get("Last-Modified") + " " + res.Header.Get("Content-Length")
	}
	if stamp == old && exists(path) {
		return stamp, nil
	}
	return stamp, download(ctx, c, 5, url, path, sum)
}
