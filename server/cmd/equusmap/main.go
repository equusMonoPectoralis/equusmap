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
	"strconv"
	"strings"
	"syscall"
	"time"

	qrcode "github.com/skip2/go-qrcode"

	"github.com/equusMonoPectoralis/equusmap/server/internal/api"
	"github.com/equusMonoPectoralis/equusmap/server/internal/france"
	"github.com/equusMonoPectoralis/equusmap/server/internal/prepare"
	"github.com/equusMonoPectoralis/equusmap/server/internal/regions"
	"github.com/equusMonoPectoralis/equusmap/server/internal/store"
)

var version = "dev"

const usage = `equusmap - self-hosted maps and navigation

  serve                 run the API (default command of the container)
  prepare [--update]    build the data of the region; --update looks for newer data
  prepare --watch       build the map chosen in the app, and stay for the next choice
  regions               list the maps that can be prepared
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

// enabled reads a setting that is on unless it says false.
func enabled(key string) bool { return env(key, "true") != "false" }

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
	case "regions":
		return regions.List(os.Stdout)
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
				TransitURL:     env("TRANSIT_URL", "http://transit:8080"),
				SearchOff:      !enabled("SEARCH_ENABLED"),
				RoutingOff:     !enabled("ROUTING_ENABLED"),
				TransitOff:     !enabled("TRANSIT_ENABLED"),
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

// region returns the map set in the environment, or nothing when it is chosen in the app.
func region() (prepare.Region, string, error) {
	name := os.Getenv("REGION")
	switch name {
	case "":
		return prepare.Region{}, "", nil
	case "custom":
		r := prepare.Region{PBF: os.Getenv("REGION_PBF_URL"), Addresses: os.Getenv("REGION_ADDRESSES_URL"), Outline: os.Getenv("REGION_OUTLINE_URL")}
		if r.PBF == "" || r.Addresses == "" {
			return r, "", errors.New("REGION=custom needs REGION_PBF_URL and REGION_ADDRESSES_URL")
		}
		return r, env("REGION_NAME", "Custom"), nil
	}
	r, ok := regions.Find(name)
	if !ok {
		return prepare.Region{}, "", fmt.Errorf("unknown REGION %q: leave it empty to choose in the app, or see the list with: equusmap regions", name)
	}
	return prepare.Region{PBF: r.PBF, Addresses: r.Addresses, Outline: r.Outline}, r.Name, nil
}

func prepareData(ctx context.Context, args []string) error {
	fs := flag.NewFlagSet("prepare", flag.ExitOnError)
	update := fs.Bool("update", false, "look for newer data")
	watch := fs.Bool("watch", false, "stay, and follow the map chosen in the app")
	fs.Parse(args)
	r, name, err := region()
	if err != nil {
		return err
	}
	days, err := strconv.Atoi(env("TRANSIT_REFRESH_DAYS", "3"))
	if err != nil || days < 1 || days > 14 {
		return errors.New("TRANSIT_REFRESH_DAYS must be from 1 to 14: timetables only cover a few weeks")
	}
	c := prepare.Config{
		Region: r, DataDir: dataDir(), RoutingDir: env("ROUTING_DIR", "/routing"), PhotonDir: env("PHOTON_DIR", "/photon"),
		TransitDir: env("TRANSIT_DIR", "/transit"), Transit: enabled("TRANSIT_ENABLED"), NoSearch: !enabled("SEARCH_ENABLED"), TransitFeeds: strings.Fields(os.Getenv("TRANSIT_FEEDS")),
		TransitRefresh: time.Duration(days) * 24 * time.Hour,
		PlanetilerJar:  env("PLANETILER_JAR", "/app/planetiler.jar"), PhotonJar: env("PHOTON_JAR", "/app/photon.jar"),
		ToolVersion: env("MAP_TOOL_VERSION", "unknown"), Memory: env("PREPARE_MEMORY", "2g"),
		Languages: env("SEARCH_LANGUAGES", "en,fr,de"), Update: *update, Log: logger(),
	}
	if enabled("FRENCH_ADDRESSES") {
		c.FrenchURL = france.URL
	}
	if *watch {
		return prepare.Watch(ctx, c, name)
	}
	if r.PBF == "" {
		chosen, ok := regions.Find(prepare.ReadStatus(c.DataDir).Region)
		if !ok {
			return errors.New("no map chosen yet")
		}
		c.Region = prepare.Region{PBF: chosen.PBF, Addresses: chosen.Addresses, Outline: chosen.Outline}
	}
	return prepare.Run(ctx, c)
}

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
	kept, err := prepare.Filter(os.Stdin, os.Stdout, area, nil)
	fmt.Fprintln(os.Stderr, "places kept:", kept)
	return err
}

// photon runs the search engine, and restarts it when a new index takes the place of the old one.
func photon(ctx context.Context) error {
	dir := filepath.Join(env("PHOTON_DIR", "/photon"), "photon_data")
	log := logger()
	if !enabled("SEARCH_ENABLED") || !strings.Contains(env("PHOTON_URL", "//photon:"), "//photon:") {
		log.Info("not used: SEARCH_ENABLED is false, or PHOTON_URL names another engine")
		<-ctx.Done()
		return nil
	}
	for told := false; ctx.Err() == nil; {
		index, err := os.Stat(dir)
		if err != nil {
			if !told {
				log.Info("waiting for the address index")
				told = true
			}
			sleep(ctx, 3*time.Second)
			continue
		}
		cmd := exec.Command("java", "-Xmx"+env("PHOTON_MEMORY", "1g"), "-jar", env("PHOTON_JAR", "/app/photon.jar"),
			"serve", "-data-dir", dir, "-listen-ip", "0.0.0.0", "-max-results", "20")
		cmd.Stdout, cmd.Stderr = os.Stdout, os.Stderr
		if err := cmd.Start(); err != nil {
			return err
		}
		ended := make(chan error, 1)
		go func() { ended <- cmd.Wait() }()
		for same := true; same; {
			select {
			case err := <-ended:
				return fmt.Errorf("the search engine stopped: %w", err)
			case <-ctx.Done():
				same = false
			case <-time.After(3 * time.Second):
				now, err := os.Stat(dir)
				same = err != nil || os.SameFile(index, now) // absent for a moment while it is replaced
			}
		}
		cmd.Process.Signal(syscall.SIGTERM)
		select {
		case <-ended:
		case <-time.After(8 * time.Second):
			cmd.Process.Kill()
			<-ended
		}
		if ctx.Err() == nil {
			log.Info("new address index")
		}
	}
	return nil
}

func sleep(ctx context.Context, d time.Duration) {
	select {
	case <-ctx.Done():
	case <-time.After(d):
	}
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
