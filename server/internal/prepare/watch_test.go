package prepare

import (
	"context"
	"log/slog"
	"strings"
	"testing"
	"time"
)

func eventually(t *testing.T, what string, ok func() bool) {
	t.Helper()
	for range 100 {
		if ok() {
			return
		}
		time.Sleep(50 * time.Millisecond)
	}
	t.Fatal("never happened: " + what)
}

func TestWatchWaitsForAChoiceThenTellsItsProgress(t *testing.T) {
	dir := t.TempDir()
	ctx, cancel := context.WithCancel(context.Background())
	done := make(chan error, 1)
	c := Config{DataDir: dir, RoutingDir: dir + "/r", PhotonDir: dir + "/p", Log: slog.New(slog.DiscardHandler)}
	// A closed port instead of the real source: the preparation fails at once.
	c.PBF, c.Addresses = "http://127.0.0.1:1/x.pbf", "http://127.0.0.1:1/x.zst"
	go func() { done <- Watch(ctx, c, "test", "Test") }()
	eventually(t, "failure", func() bool { return ReadStatus(dir).State == StateFailed })
	if s := ReadStatus(dir); s.Name != "Test" || !strings.Contains(s.Error, "refused") {
		t.Errorf("%+v", s)
	}
	// The app can choose another map than the one of the configuration.
	if err := Choose(dir, "monaco", "test"); err != nil {
		t.Fatal(err)
	}
	eventually(t, "other map", func() bool { return ReadStatus(dir).Region == "monaco" })
	// A choice made over another REGION no longer counts: the last change wins.
	if err := Choose(dir, "monaco", "before"); err != nil {
		t.Fatal(err)
	}
	eventually(t, "back to REGION", func() bool { return ReadStatus(dir).Region == "test" })
	cancel()
	if err := <-done; err != nil {
		t.Error(err)
	}

	dir = t.TempDir()
	ctx, cancel = context.WithCancel(context.Background())
	defer cancel()
	c = Config{DataDir: dir, RoutingDir: dir + "/r", PhotonDir: dir + "/p", Log: slog.New(slog.DiscardHandler)}
	go func() { done <- Watch(ctx, c, "", "") }()
	eventually(t, "question", func() bool { s := ReadStatus(dir); return s.State == StateChoose })
	if err := Choose(dir, "no-such-place", ""); err != nil {
		t.Fatal(err)
	}
	time.Sleep(2500 * time.Millisecond)
	if s := ReadStatus(dir); s.State != StateChoose {
		t.Errorf("unknown region accepted: %+v", s)
	}
	cancel()
	if err := <-done; err != nil {
		t.Error(err)
	}
}
