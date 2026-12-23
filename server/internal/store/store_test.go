package store

import (
	"encoding/json"
	"errors"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

func open(t *testing.T) *Store {
	t.Helper()
	s, err := Open(filepath.Join(t.TempDir(), "test.db"))
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { s.Close() })
	return s
}

func paired(t *testing.T, s *Store, user string) (Device, string) {
	t.Helper()
	code, err := s.NewPairing(user, time.Minute)
	if err != nil {
		t.Fatal(err)
	}
	d, token, err := s.Pair(strings.ToLower(code), "phone")
	if err != nil {
		t.Fatal(err)
	}
	return d, token
}

func TestPairingIsSingleUseAndExpires(t *testing.T) {
	s := open(t)
	code, _ := s.NewPairing("me", time.Minute)
	if _, _, err := s.Pair(code, "a"); err != nil {
		t.Fatal(err)
	}
	if _, _, err := s.Pair(code, "b"); !errors.Is(err, ErrInvalidCode) {
		t.Fatalf("code reused: %v", err)
	}
	old, _ := s.NewPairing("me", -time.Minute)
	if _, _, err := s.Pair(old, "c"); !errors.Is(err, ErrInvalidCode) {
		t.Fatalf("expired code accepted: %v", err)
	}
}

func TestRevokeIsLimitedToOwner(t *testing.T) {
	s := open(t)
	a, token := paired(t, s, "a")
	b, _ := paired(t, s, "b")
	if err := s.Revoke(b.UserID, a.ID); !errors.Is(err, ErrNotFound) {
		t.Fatalf("user b revoked a device of user a: %v", err)
	}
	if err := s.Revoke(a.UserID, a.ID); err != nil {
		t.Fatal(err)
	}
	if _, err := s.Authenticate(token); !errors.Is(err, ErrNotFound) {
		t.Fatal("revoked token still works")
	}
}

func TestSyncDetectsConflicts(t *testing.T) {
	s := open(t)
	d, _ := paired(t, s, "a")
	fav := func(rev int64, data string) []Favorite {
		return []Favorite{{ID: "home", Rev: rev, Data: json.RawMessage(data)}}
	}
	r1, err := s.SyncFavorites(d.UserID, 0, fav(0, `{"v":1}`))
	if err != nil || r1.Rev != 1 || len(r1.Changes) != 1 {
		t.Fatalf("first sync: %+v %v", r1, err)
	}
	r2, _ := s.SyncFavorites(d.UserID, 1, fav(1, `{"v":2}`))
	if r2.Rev != 2 || len(r2.Conflicts) != 0 {
		t.Fatalf("update: %+v", r2)
	}
	// A second phone still on revision 1 must not overwrite revision 2.
	r3, _ := s.SyncFavorites(d.UserID, 1, fav(1, `{"v":3}`))
	if len(r3.Conflicts) != 1 || string(r3.Conflicts[0].Data) != `{"v":2}` || r3.Rev != 2 {
		t.Fatalf("conflict: %+v", r3)
	}
	// Retrying a change whose answer was lost is harmless.
	r4, _ := s.SyncFavorites(d.UserID, 1, fav(1, `{"v":2}`))
	if len(r4.Conflicts) != 0 || r4.Rev != 2 {
		t.Fatalf("retry: %+v", r4)
	}
	r5, _ := s.SyncFavorites(d.UserID, 2, []Favorite{{ID: "home", Rev: 2, Deleted: true}})
	if len(r5.Changes) != 1 || !r5.Changes[0].Deleted {
		t.Fatalf("delete: %+v", r5)
	}
}

func TestDeleteUserRemovesEverything(t *testing.T) {
	s := open(t)
	d, token := paired(t, s, "a")
	other, otherToken := paired(t, s, "b")
	s.SyncFavorites(d.UserID, 0, []Favorite{{ID: "x", Data: json.RawMessage(`{}`)}})
	s.AddTrip(d.UserID, Trip{ID: "t", StartedAt: 1, Data: json.RawMessage(`{}`)})
	s.AddTrip(other.UserID, Trip{ID: "t", StartedAt: 1, Data: json.RawMessage(`{}`)})
	if err := s.DeleteUser(d.UserID); err != nil {
		t.Fatal(err)
	}
	if _, err := s.Authenticate(token); !errors.Is(err, ErrNotFound) {
		t.Fatal("token survived")
	}
	var n int
	s.db.QueryRow(`SELECT (SELECT count(*) FROM favorites)+(SELECT count(*) FROM trips)`).Scan(&n)
	if n != 1 {
		t.Fatalf("want only the other user's trip, got %d rows", n)
	}
	if _, err := s.Authenticate(otherToken); err != nil {
		t.Fatal("other user was affected")
	}
}
