// Command equusmap runs and administers an equusMap server.
package main

import (
	"bytes"
	"context"
	"errors"
	"flag"
	"fmt"
	"io"
	"log/slog"
	"net/http"
	"net/url"
	"os"
	"os/exec"
	"os/signal"
	"path/filepath"
	"strings"
	"syscall"
	"time"

	qrcode "github.com/skip2/go-qrcode"

	"github.com/equusMonoPectoralis/equusmap/server/internal/api"
	"github.com/equusMonoPectoralis/equusmap/server/internal/prepare"
	"github.com/equusMonoPectoralis/equusmap/server/internal/store"
)

var version = "dev"

const usage = `equusmap - self-hosted maps and navigation

  serve                 run the API (default command of the container)
  prepare [--update]    build the data of the region; --update looks for newer data
  filter OUTLINE        keep the places of an address dump (stdin to stdout) inside a .poly file
  photon                run the address search engine
  pair [--user NAME]    show a single-use QR code to connect a phone
  devices               list connected devices
  revoke ID             disconnect a device
  backup                write users, devices, favorites and trips to stdout
  restore               replace them with a backup read from stdin; stop the API first
  healthcheck URL       exit with an error unless URL answers 200
  version
`

func env(key, def string) string {
	if v := os.Getenv(key); v != "" {
		return v
	}
	return def
}

func main() {
	if len(os.Args) < 2 {
		fmt.Fprint(os.Stderr, usage)
		os.Exit(2)
	}
	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()
	if err := run(ctx, os.Args[1], os.Args[2:]); err != nil {
		fmt.Fprintln(os.Stderr, "error:", err)
		os.Exit(1)
	}
}

func run(ctx context.Context, cmd string, args []string) error {
	switch cmd {
	case "serve":
		return serve(ctx)
	case "prepare":
		return prepareData(ctx, args)
	case "filter":
		return filter(args)
	case "photon":
		return photon(ctx)
	case "pair":
		return pair(args)
	case "devices":
		return devices()
	case "revoke":
		return withStore(func(s *store.Store) error {
			if len(args) != 1 {
				return errors.New("usage: equusmap revoke ID")
			}
			return s.Revoke(0, args[0])
		})
	case "backup":
		return backup(os.Stdout)
	case "restore":
		return restore(os.Stdin)
	case "healthcheck":
		return healthcheck(ctx, args)
	case "version":
		fmt.Println(version)
		return nil
	}
	return fmt.Errorf("unknown command %q\n\n%s", cmd, usage)
}

func logger() *slog.Logger {
	var level slog.Level
	if err := level.UnmarshalText([]byte(env("LOG_LEVEL", "info"))); err != nil {
		level = slog.LevelInfo
	}
	return slog.New(slog.NewTextHandler(os.Stdout, &slog.HandlerOptions{Level: level}))
}

func dataDir() string { return env("DATA_DIR", "/data") }

func openStore() (*store.Store, error) {
	dir := filepath.Join(dataDir(), "db")
	if err := os.MkdirAll(dir, 0o700); err != nil {
		return nil, err
	}
	return store.Open(filepath.Join(dir, "equusmap.db"))
}

func withStore(f func(*store.Store) error) error {
	s, err := openStore()
	if err != nil {
		return err
	}
	defer s.Close()
	return f(s)
}

func backup(w io.Writer) error {
	dir, err := os.MkdirTemp(dataDir(), "backup-")
	if err != nil {
		return err
	}
	defer os.RemoveAll(dir)
	file := filepath.Join(dir, "backup.db")
	if err := withStore(func(s *store.Store) error { return s.Backup(file) }); err != nil {
		return err
	}
	f, err := os.Open(file)
	if err != nil {
		return err
	}
	defer f.Close()
	_, err = io.Copy(w, f)
	return err
}

// restore checks the backup before it touches the current database, which stays
// next to the new one as equusmap.db.old.
func restore(r io.Reader) error {
	dir := filepath.Join(dataDir(), "db")
	if err := os.MkdirAll(dir, 0o700); err != nil {
		return err
	}
	current := filepath.Join(dir, "equusmap.db")
	next := filepath.Join(dir, "restore.db")
	defer os.Remove(next)
	f, err := os.OpenFile(next, os.O_CREATE|os.O_TRUNC|os.O_WRONLY, 0o600)
	if err != nil {
		return err
	}
	head := make([]byte, 16)
	if _, err := io.ReadFull(r, head); err != nil || string(head) != "SQLite format 3\x00" {
		f.Close()
		return errors.New("this is not an equusMap backup")
	}
	_, err = io.Copy(f, io.MultiReader(bytes.NewReader(head), r))
	if err := errors.Join(err, f.Close()); err != nil {
		return err
	}
	s, err := store.Open(next)
	if err != nil {
		return fmt.Errorf("unusable backup: %w", err)
	}
	if err := s.Close(); err != nil {
		return err
	}
	// Folds the journal of the current database into its file before moving it.
	if err := withStore(func(*store.Store) error { return nil }); err != nil {
		return err
	}
	if err := os.Rename(current, current+".old"); err != nil {
		return err
	}
	for _, suffix := range []string{"-wal", "-shm"} {
		os.Remove(current + suffix)
	}
	if err := os.Rename(next, current); err != nil {
		return err
	}
	fmt.Fprintln(os.Stderr, "Restored. The previous database is kept as equusmap.db.old.")
	return nil
}

func serve(ctx context.Context) error {
	log := logger()
	publicURL, err := checkPublicURL(os.Getenv("PUBLIC_URL"))
	if err != nil {
		return err
	}
	return withStore(func(db *store.Store) error {
		srv := &http.Server{
			Addr: env("LISTEN", ":8080"),
			Handler: api.New(api.Config{
				Version: version, DataDir: dataDir(), RoutingDir: env("ROUTING_DIR", "/routing"), FontsDir: env("FONTS_DIR", "/app/fonts"), PublicURL: publicURL,
				PhotonURL:      env("PHOTON_URL", "http://photon:2322"),
				ValhallaURL:    env("VALHALLA_URL", "http://valhalla:8002"),
				HistoryEnabled: env("HISTORY_ENABLED", "false") == "true",
			}, db, log),
			ReadHeaderTimeout: 10 * time.Second, ReadTimeout: 30 * time.Second, IdleTimeout: 2 * time.Minute,
		}
		failed := make(chan error, 1)
		go func() { failed <- srv.ListenAndServe() }()
		log.Info("equusMap server started", "version", version, "listen", srv.Addr)
		select {
		case err := <-failed:
			return err
		case <-ctx.Done():
			end, cancel := context.WithTimeout(context.Background(), 10*time.Second)
			defer cancel()
			return srv.Shutdown(end)
		}
	})
}

func checkPublicURL(v string) (string, error) {
	if v == "" {
		return "", nil
	}
	u, err := url.Parse(v)
	if err != nil || (u.Scheme != "http" && u.Scheme != "https") || u.Host == "" || u.RawQuery != "" {
		return "", errors.New("PUBLIC_URL must look like https://maps.example.com")
	}
	return strings.TrimRight(v, "/"), nil
}

func region() (prepare.Region, error) {
	name := env("REGION", "monaco")
	if name == "custom" {
		r := prepare.Region{PBF: os.Getenv("REGION_PBF_URL"), Addresses: os.Getenv("REGION_ADDRESSES_URL"), Outline: os.Getenv("REGION_OUTLINE_URL")}
		if r.PBF == "" || r.Addresses == "" {
			return r, errors.New("REGION=custom needs REGION_PBF_URL and REGION_ADDRESSES_URL")
		}
		return r, nil
	}
	r, ok := prepare.Presets[name]
	if !ok {
		return r, fmt.Errorf("unknown REGION %q: use monaco, ile-de-france, france or custom", name)
	}
	return r, nil
}

func prepareData(ctx context.Context, args []string) error {
	fs := flag.NewFlagSet("prepare", flag.ExitOnError)
	update := fs.Bool("update", false, "look for newer data")
	fs.Parse(args)
	r, err := region()
	if err != nil {
		return err
	}
	return prepare.Run(ctx, prepare.Config{
		Region: r, DataDir: dataDir(), RoutingDir: env("ROUTING_DIR", "/routing"), PhotonDir: env("PHOTON_DIR", "/photon"),
		PlanetilerJar: env("PLANETILER_JAR", "/app/planetiler.jar"), PhotonJar: env("PHOTON_JAR", "/app/photon.jar"),
		ToolVersion: env("MAP_TOOL_VERSION", "unknown"), Memory: env("PREPARE_MEMORY", "2g"),
		Languages: env("SEARCH_LANGUAGES", "en,fr,de"), Update: *update, Log: logger(),
	})
}

// filter makes a small address dump to share or to use with REGION=custom.
func filter(args []string) error {
	if len(args) != 1 {
		return errors.New("usage: equusmap filter OUTLINE < dump.jsonl > region.jsonl")
	}
	f, err := os.Open(args[0])
	if err != nil {
		return err
	}
	defer f.Close()
	area, err := prepare.ParseOutline(f)
	if err != nil {
		return err
	}
	kept, err := prepare.Filter(os.Stdin, os.Stdout, area)
	fmt.Fprintln(os.Stderr, "places kept:", kept)
	return err
}

// photon waits for the first index, then becomes the search engine.
func photon(ctx context.Context) error {
	dir := filepath.Join(env("PHOTON_DIR", "/photon"), "photon_data")
	for told := false; ; told = true {
		if _, err := os.Stat(dir); err == nil {
			break
		}
		if !told {
			logger().Info("waiting for the address index")
		}
		select {
		case <-ctx.Done():
			return nil
		case <-time.After(3 * time.Second):
		}
	}
	bin, err := exec.LookPath("java")
	if err != nil {
		return err
	}
	return syscall.Exec(bin, []string{"java", "-Xmx" + env("PHOTON_MEMORY", "1g"), "-jar", env("PHOTON_JAR", "/app/photon.jar"),
		"serve", "-data-dir", dir, "-listen-ip", "0.0.0.0", "-max-results", "20"}, os.Environ())
}

func pair(args []string) error {
	fs := flag.NewFlagSet("pair", flag.ExitOnError)
	user := fs.String("user", "me", "user who owns the device")
	fs.Parse(args)
	publicURL, err := checkPublicURL(os.Getenv("PUBLIC_URL"))
	if err != nil {
		return err
	}
	const ttl = 10 * time.Minute
	return withStore(func(s *store.Store) error {
		code, err := s.NewPairing(*user, ttl)
		if err != nil {
			return err
		}
		if publicURL == "" {
			fmt.Println("PUBLIC_URL is not set, so there is no QR code. In the app, type your server address and this code.")
		} else {
			q, err := qrcode.New("equusmap://pair?"+url.Values{"url": {publicURL}, "code": {code}}.Encode(), qrcode.Low)
			if err != nil {
				return err
			}
			fmt.Println(q.ToSmallString(false))
			fmt.Println("Server:", publicURL)
		}
		fmt.Printf("Code:   %s\nValid once, for %d minutes.\n", code, int(ttl.Minutes()))
		return nil
	})
}

func devices() error {
	return withStore(func(s *store.Store) error {
		list, err := s.Devices(0)
		for _, d := range list {
			fmt.Printf("%s  %s  %s  %s\n", d.ID, time.Unix(d.CreatedAt, 0).Format("2006-01-02"), d.User, d.Name)
		}
		return err
	})
}

func healthcheck(ctx context.Context, args []string) error {
	if len(args) != 1 {
		return errors.New("usage: equusmap healthcheck URL")
	}
	ctx, cancel := context.WithTimeout(ctx, 5*time.Second)
	defer cancel()
	req, err := http.NewRequestWithContext(ctx, "GET", args[0], nil)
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
