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
	"os/signal"
	"path/filepath"
	"strconv"
	"strings"
	"syscall"
	"time"

	qrcode "github.com/skip2/go-qrcode"

	"github.com/equusMonoPectoralis/equusmap/server/internal/api"
	"github.com/equusMonoPectoralis/equusmap/server/internal/engine"
	"github.com/equusMonoPectoralis/equusmap/server/internal/kinds"
	"github.com/equusMonoPectoralis/equusmap/server/internal/prepare"
	"github.com/equusMonoPectoralis/equusmap/server/internal/regions"
	"github.com/equusMonoPectoralis/equusmap/server/internal/store"
)

var version = "dev"

const usage = `equusmap - self-hosted maps and navigation

Without a command, runs the service named by SERVICE: api, prepare, photon, valhalla or transit.

  prepare [--update]    build the data of the region once; --update looks for newer data
  regions               list the maps that can be prepared
  filter OUTLINE        keep the places of an address dump (stdin to stdout) inside a .poly file
  pair [--user NAME]    show a single-use QR code to connect a phone;
                        NAME is another person, with their own places (default: me)
  devices               list connected devices
  revoke ID             disconnect a device
  backup                write users, devices, favorites and trips to stdout
  restore               replace them with a backup read from stdin; stop the API first
  healthcheck           exit with an error when the service named by SERVICE does not work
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
	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()
	var err error
	if len(os.Args) < 2 {
		err = service(ctx, env("SERVICE", "api"))
	} else {
		err = run(ctx, os.Args[1], os.Args[2:])
	}
	if err != nil {
		fmt.Fprintln(os.Stderr, "error:", err)
		os.Exit(1)
	}
}

// service runs one of the containers. They share an image, and differ by this name.
func service(ctx context.Context, name string) error {
	switch name {
	case "api":
		return serve(ctx)
	case "prepare":
		c, name, err := config()
		if err != nil {
			return err
		}
		return prepare.Watch(ctx, c, os.Getenv("REGION"), name)
	}
	e, used, err := findEngine(name)
	if err != nil {
		return err
	}
	if !used {
		logger().Info("not used: turned off in .env, or another engine is named there", "service", name)
		<-ctx.Done()
		return nil
	}
	return e.Run(ctx, logger())
}

// findEngine also tells whether this installation uses the engine.
func findEngine(name string) (e engine.Engine, used bool, err error) {
	var setting, address string
	switch name {
	case "photon":
		e = engine.Photon(env("PHOTON_DIR", "/photon"), env("PHOTON_JAR", "/app/photon.jar"), env("PHOTON_MEMORY", "1g"))
		setting, address = "SEARCH_ENABLED", "PHOTON_URL"
	case "valhalla":
		e = engine.Valhalla(env("ROUTING_DIR", "/routing"), "/valhalla/scripts/docker-entrypoint.sh", env("ROUTING_THREADS", "2"))
		setting, address = "ROUTING_ENABLED", "VALHALLA_URL"
	case "transit":
		e = engine.Transit(env("TRANSIT_DIR", "/transit"), "/app/motis")
		setting, address = "TRANSIT_ENABLED", "TRANSIT_URL"
	default:
		return e, false, fmt.Errorf("unknown SERVICE %q", name)
	}
	here := "//" + name + ":"
	return e, enabled(setting) && strings.Contains(env(address, here), here), nil
}

func run(ctx context.Context, cmd string, args []string) error {
	switch cmd {
	case "prepare":
		return prepareData(ctx, args)
	case "regions":
		return regions.List(os.Stdout)
	case "filter":
		return filter(args)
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
		return healthcheck(ctx, env("SERVICE", "api"))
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
	shown := kinds.Shown{Map: places(log, "MAP_PLACES", ""), Drive: places(log, "DRIVE_PLACES", "fuel,charging,parking,rest")}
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
				Region:         os.Getenv("REGION"),
				Shown:          shown,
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

// places reads a list of kinds of places. An empty line in .env means none; without the line, def is used.
func places(log *slog.Logger, key, def string) []string {
	list, set := os.LookupEnv(key)
	if !set {
		list = def
	}
	known, unknown := kinds.Parse(list)
	if len(unknown) > 0 {
		log.Warn("unknown places ignored", "setting", key, "names", unknown)
	}
	return known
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

// config reads the settings of the preparation, and the name of the map if it is fixed there.
func config() (prepare.Config, string, error) {
	r, name, err := region()
	if err != nil {
		return prepare.Config{}, "", err
	}
	days, err := strconv.Atoi(env("TRANSIT_REFRESH_DAYS", "3"))
	if err != nil || days < 1 || days > 14 {
		return prepare.Config{}, "", errors.New("TRANSIT_REFRESH_DAYS must be from 1 to 14: timetables only cover a few weeks")
	}
	return prepare.Config{
		Region: r, DataDir: dataDir(), RoutingDir: env("ROUTING_DIR", "/routing"), PhotonDir: env("PHOTON_DIR", "/photon"),
		TransitDir: env("TRANSIT_DIR", "/transit"), Transit: enabled("TRANSIT_ENABLED"), NoSearch: !enabled("SEARCH_ENABLED"), TransitFeeds: strings.Fields(os.Getenv("TRANSIT_FEEDS")),
		TransitRefresh: time.Duration(days) * 24 * time.Hour,
		PlanetilerJar:  env("PLANETILER_JAR", "/app/planetiler.jar"), PhotonJar: env("PHOTON_JAR", "/app/photon.jar"),
		ToolVersion: env("MAP_TOOL_VERSION", "unknown"), Memory: env("PREPARE_MEMORY", "2g"),
		Languages: env("SEARCH_LANGUAGES", "en,fr,de"), Log: logger(),
	}, name, nil
}

func prepareData(ctx context.Context, args []string) error {
	fs := flag.NewFlagSet("prepare", flag.ExitOnError)
	update := fs.Bool("update", false, "look for newer data")
	fs.Parse(args)
	c, _, err := config()
	if err != nil {
		return err
	}
	c.Update = *update
	if c.Region.PBF == "" {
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
	kept, err := prepare.Filter(os.Stdin, os.Stdout, area)
	fmt.Fprintln(os.Stderr, "places kept:", kept)
	return err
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

func healthcheck(ctx context.Context, name string) error {
	switch name {
	case "api":
		return engine.Answers(ctx, "http://127.0.0.1:8080/api/v1/health")
	case "prepare":
		return nil // its failures are told by the API, and it tries again by itself
	}
	e, used, err := findEngine(name)
	if err != nil || !used {
		return err
	}
	return e.Healthy(ctx)
}
