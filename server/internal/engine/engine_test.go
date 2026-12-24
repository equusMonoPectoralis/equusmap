package engine

import (
	"context"
	"io"
	"log/slog"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

var quiet = slog.New(slog.NewTextHandler(io.Discard, nil))

func write(t *testing.T, text string, path ...string) {
	t.Helper()
	if err := os.WriteFile(filepath.Join(path...), []byte(text), 0o755); err != nil {
		t.Fatal(err)
	}
}

func eventually(t *testing.T, what string, ok func() bool) {
	t.Helper()
	for range 500 {
		if ok() {
			return
		}
		time.Sleep(10 * time.Millisecond)
	}
	t.Fatal(what)
}

// A program that writes what it serves, in place of MOTIS.
const fake = `#!/bin/sh
if [ "$1" = import ]; then
  grep -q broken config.yml && { echo "bad timetable"; exit 1; }
  mkdir next && cp config.yml next/; exit
fi
trap 'echo stop >> log; exit 0' TERM
echo "start $(cat data/config.yml)" >> log
while :; do sleep 0.02; done
`

func TestNewDataReplacesTheOld(t *testing.T) {
	poll, retry = 10*time.Millisecond, 20*time.Millisecond
	dir := t.TempDir()
	write(t, fake, dir, "motis")
	e := Transit(dir, filepath.Join(dir, "motis"))
	ctx, cancel := context.WithCancel(context.Background())
	done := make(chan error, 1)
	go func() { done <- e.Run(ctx, quiet) }()
	log := func() string { return strings.ReplaceAll(read(dir, "log"), "\n", ",") }

	if e.Healthy(ctx) != nil {
		t.Error("waiting for data is not a breakdown")
	}
	write(t, "one", dir, "config.yml")
	write(t, "1", dir, ".ready")
	eventually(t, "first data not served", func() bool { return log() == "start one" })

	write(t, "broken", dir, "config.yml")
	write(t, "2", dir, ".ready")
	time.Sleep(100 * time.Millisecond)
	if log() != "start one" || e.Built() != "1" {
		t.Fatal("a failed import must leave the previous data in use:", log())
	}
	write(t, "three", dir, "config.yml")
	write(t, "3", dir, ".ready")
	eventually(t, "new data not served", func() bool { return log() == "start one,stop,start three" })

	write(t, "", dir, ".ready")
	eventually(t, "data kept without timetables", func() bool {
		_, err := os.Stat(filepath.Join(dir, "data"))
		return os.IsNotExist(err) && strings.HasSuffix(log(), "three,stop")
	})
	cancel()
	if err := <-done; err != nil {
		t.Error(err)
	}
}

func TestRoads(t *testing.T) {
	poll = 10 * time.Millisecond
	dir := t.TempDir()
	write(t, "#!/bin/sh\necho \"$1 $server_threads $use_tiles_ignore_pbf\" >> log\n[ -f crash ] && exit 3\nexec sleep 100\n", dir, "script")
	write(t, "old", dir, ".built")
	write(t, "old roads", dir, "valhalla_tiles.tar")
	write(t, "new", dir, ".ready")
	e := Valhalla(dir, filepath.Join(dir, "script"), "2")
	ctx, cancel := context.WithCancel(context.Background())
	done := make(chan error, 1)
	go func() { done <- e.Run(ctx, quiet) }()
	eventually(t, "not started", func() bool { return read(dir, "log") == "build_tiles 2 False" })
	if read(dir, "valhalla_tiles.tar") != "" || e.Built() != "" {
		t.Error("roads of the previous region kept")
	}
	cancel()
	if err := <-done; err != nil {
		t.Error(err)
	}
	write(t, "", dir, "crash")
	if err := e.Run(context.Background(), quiet); err == nil {
		t.Error("a crash must stop the container, so that Docker starts it again")
	}
}
