package prepare

import (
	"context"
	"encoding/json"
	"os"
	"path/filepath"
	"time"

	"github.com/equusMonoPectoralis/equusmap/server/internal/regions"
)

// Choice is written by the API when someone picks a map in the app.
type Choice struct {
	Region string `json:"region"`
	At     int64  `json:"at"`             // choosing the same map again retries it
	Over   string `json:"over,omitempty"` // REGION at that time: when it changes, it wins again
}

const (
	StateChoose    = "choose"
	StatePreparing = "preparing"
	StateReady     = "ready"
	StateFailed    = "failed"
)

// Status tells the app how far the preparation is.
type Status struct {
	State  string `json:"state"`
	Region string `json:"region,omitempty"`
	Name   string `json:"name,omitempty"`
	Step   int    `json:"step,omitempty"`
	Done   int64  `json:"done,omitempty"`
	Total  int64  `json:"total,omitempty"`
	Error  string `json:"error,omitempty"`
}

func choicePath(dir string) string { return filepath.Join(dir, "region.json") }
func statusPath(dir string) string { return filepath.Join(dir, "status.json") }

func readJSON(path string, v any) error {
	b, err := os.ReadFile(path)
	if err != nil {
		return err
	}
	return json.Unmarshal(b, v)
}

func writeJSON(path string, v any) error {
	b, err := json.Marshal(v)
	if err != nil {
		return err
	}
	if err := os.WriteFile(path+".tmp", b, 0o644); err != nil {
		return err
	}
	return os.Rename(path+".tmp", path)
}

func ReadStatus(dir string) Status {
	var s Status
	if readJSON(statusPath(dir), &s) != nil {
		s.State = StateChoose
	}
	return s
}

// Choose asks for a map. first is the value of REGION.
func Choose(dir, region, first string) error {
	return writeJSON(choicePath(dir), Choice{Region: region, At: time.Now().UnixNano(), Over: first})
}

const (
	poll       = 2 * time.Second
	firstRetry = 30 * time.Second // often a source that was away for a moment
	lastRetry  = 10 * time.Minute
)

// Watch prepares the map chosen in the app or, before any choice, the one of the
// configuration, then waits for another choice. region is its value in REGION.
func Watch(ctx context.Context, c Config, region, name string) error {
	if err := os.MkdirAll(c.DataDir, 0o755); err != nil {
		return err
	}
	first := c.PBF != ""
	choice := func() (v Choice) {
		readJSON(choicePath(c.DataDir), &v)
		if _, ok := regions.Find(v.Region); first && (!ok || v.Over != region) {
			return Choice{}
		}
		return v
	}
	// wait returns when the choice is no longer v, or after limit.
	wait := func(ctx context.Context, v Choice, limit time.Duration) {
		end := time.Now().Add(limit)
		for ctx.Err() == nil && choice() == v && (limit == 0 || time.Now().Before(end)) {
			select {
			case <-ctx.Done():
			case <-time.After(poll):
			}
		}
	}
	// What is already ready: looking for newer timetables is then done without a word.
	var ready Choice
	refreshed := false
	retryAfter := firstRetry
	for ctx.Err() == nil {
		current := choice()
		run, status := c, Status{Region: region, Name: name}
		if !first || current.Region != "" {
			r, ok := regions.Find(current.Region)
			if !ok {
				if err := writeJSON(statusPath(c.DataDir), Status{State: StateChoose}); err != nil {
					return err
				}
				c.Log.Info("waiting for a map to be chosen in the app")
				wait(ctx, current, 0)
				continue
			}
			run.Region = Region{PBF: r.PBF, Addresses: r.Addresses, Outline: r.Outline}
			status.Region, status.Name = r.ID, r.Name
		}
		status.State = StatePreparing
		quiet := refreshed && ready == current
		last := time.Time{}
		run.Report = func(step int, done, total int64) {
			if quiet {
				return
			}
			if step == status.Step && time.Since(last) < time.Second {
				return
			}
			last = time.Now()
			status.Step, status.Done, status.Total = step, done, total
			if err := writeJSON(statusPath(c.DataDir), status); err != nil {
				c.Log.Warn("cannot write the state", "error", err)
			}
		}
		run.Report(0, 0, 0)
		work, cancel := context.WithCancel(ctx)
		go func() { wait(work, current, 0); cancel() }() // another choice stops the work in progress
		err := Run(work, run)
		changed := work.Err() != nil
		cancel()
		if ctx.Err() != nil {
			return nil
		}
		if changed && err != nil {
			continue
		}
		status.State, status.Step, status.Done, status.Total = StateReady, 0, 0, 0
		ready, refreshed = current, err == nil
		limit := timetableCheck
		if err != nil {
			c.Log.Error("preparation failed", "error", err, "retry_in", retryAfter)
			status.State, status.Error, limit = StateFailed, err.Error(), retryAfter
			retryAfter = min(2*retryAfter, lastRetry)
		} else {
			retryAfter = firstRetry
		}
		if err := writeJSON(statusPath(c.DataDir), status); err != nil {
			return err
		}
		wait(ctx, current, limit)
	}
	return nil
}
