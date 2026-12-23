package main

import (
	"bytes"
	"strings"
	"testing"
	"time"

	"github.com/equusMonoPectoralis/equusmap/server/internal/store"
)

func devicesOf(t *testing.T) int {
	t.Helper()
	n := 0
	if err := withStore(func(s *store.Store) error {
		d, err := s.Devices(0)
		n = len(d)
		return err
	}); err != nil {
		t.Fatal(err)
	}
	return n
}

func addDevice(t *testing.T) {
	t.Helper()
	if err := withStore(func(s *store.Store) error {
		code, err := s.NewPairing("me", time.Minute)
		if err != nil {
			return err
		}
		_, _, err = s.Pair(code, "phone")
		return err
	}); err != nil {
		t.Fatal(err)
	}
}

func TestBackupAndRestore(t *testing.T) {
	t.Setenv("DATA_DIR", t.TempDir())
	addDevice(t)
	var saved bytes.Buffer
	if err := backup(&saved); err != nil {
		t.Fatal(err)
	}
	addDevice(t)
	for _, bad := range []string{"", "not a database at all", "SQLite format 3\x00 then garbage"} {
		if restore(strings.NewReader(bad)) == nil {
			t.Fatalf("accepted %q", bad)
		}
	}
	if n := devicesOf(t); n != 2 {
		t.Fatalf("a refused backup changed the data: %d devices", n)
	}
	if err := restore(&saved); err != nil {
		t.Fatal(err)
	}
	if n := devicesOf(t); n != 1 {
		t.Fatalf("got %d devices after restore, want 1", n)
	}
}
