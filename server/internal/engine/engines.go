package engine

import (
	"context"
	"errors"
	"fmt"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"syscall"
	"time"
)

func read(path ...string) string {
	b, _ := os.ReadFile(filepath.Join(path...))
	return strings.TrimSpace(string(b))
}

func command(dir, name string, args ...string) *exec.Cmd {
	cmd := exec.Command(name, args...)
	cmd.Dir, cmd.Stdout, cmd.Stderr = dir, os.Stdout, os.Stderr
	return cmd
}

// Photon serves the address index, whose folder is replaced as a whole.
func Photon(dir, jar, memory string) Engine {
	index := filepath.Join(dir, "photon_data")
	data := func() string {
		st, err := os.Stat(index)
		if err != nil {
			return ""
		}
		return fmt.Sprint(st.Sys().(*syscall.Stat_t).Ino)
	}
	return Engine{
		Name: "photon", URL: "http://127.0.0.1:2322/status", Data: data, Built: data,
		Command: func() *exec.Cmd {
			return command("", "java", "-Xmx"+memory, "-jar", jar, "serve", "-data-dir", index, "-listen-ip", "0.0.0.0", "-max-results", "20")
		},
	}
}

// Valhalla builds its roads from region.osm.pbf when it starts, with the script of its own image.
func Valhalla(dir, script, threads string) Engine {
	e := Engine{
		Name: "valhalla", URL: "http://127.0.0.1:8002/status",
		Data:  func() string { return read(dir, ".ready") },
		Built: func() string { return read(dir, ".built") },
		Swap: func() error {
			var errs []error
			for _, name := range []string{".built", "valhalla_tiles", "valhalla_tiles.tar", "admins.sqlite", "file_hashes.txt"} {
				errs = append(errs, os.RemoveAll(filepath.Join(dir, name)))
			}
			return errors.Join(errs...)
		},
		Command: func() *exec.Cmd {
			cmd := command(dir, script, "build_tiles")
			// Time zones are only needed for routes at a given time, which the app does not ask for.
			cmd.Env = append(os.Environ(), "use_tiles_ignore_pbf=False", "build_time_zones=False", "server_threads="+threads)
			return cmd
		},
		Clear: func() {},
	}
	e.Running = func(data string) {
		if e.Built() != data && Answers(context.Background(), e.URL) == nil {
			os.WriteFile(filepath.Join(dir, ".built"), []byte(data), 0o644)
		}
	}
	return e
}

// Transit runs MOTIS, which imports new timetables while the previous ones are served.
func Transit(dir, motis string) Engine {
	in := func(name string) string { return filepath.Join(dir, name) }
	return Engine{
		Name: "transit", URL: "http://127.0.0.1:8080/api/v1/health",
		Data:  func() string { return read(dir, ".ready") },
		Built: func() string { return read(dir, "data", ".built") },
		Build: func(ctx context.Context, data string) error {
			if err := os.RemoveAll(in("next")); err != nil {
				return err
			}
			cmd := exec.CommandContext(ctx, motis, "import", "-c", "config.yml", "-d", "next")
			cmd.Dir = dir
			if out, err := cmd.CombinedOutput(); err != nil {
				return fmt.Errorf("%w: %s", err, out[max(0, len(out)-1000):])
			}
			return os.WriteFile(in("next/.built"), []byte(data), 0o644)
		},
		Swap: func() error {
			return errors.Join(os.RemoveAll(in("data")), os.Rename(in("next"), in("data")))
		},
		Command: func() *exec.Cmd { return command(dir, motis, "server", "data") },
		Clear:   func() { os.RemoveAll(in("data")) },
	}
}

// Healthy is also true while there is nothing to serve yet.
func (e Engine) Healthy(ctx context.Context) error {
	if data := e.Data(); data == "" || data != e.Built() {
		return nil
	}
	return Answers(ctx, e.URL)
}

// Answers returns an error unless the address answers 200.
func Answers(ctx context.Context, url string) error {
	ctx, cancel := context.WithTimeout(ctx, 5*time.Second)
	defer cancel()
	req, err := http.NewRequestWithContext(ctx, "GET", url, nil)
	if err != nil {
		return err
	}
	res, err := http.DefaultClient.Do(req)
	if err != nil {
		return err
	}
	res.Body.Close()
	if res.StatusCode != 200 {
		return errors.New(res.Status)
	}
	return nil
}
