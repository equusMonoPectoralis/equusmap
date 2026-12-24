// Package store keeps users, devices, favorites and trips in SQLite.
package store

import (
	"crypto/rand"
	"crypto/sha256"
	"database/sql"
	"encoding/base32"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"errors"
	"strings"
	"time"

	_ "modernc.org/sqlite"
)

var (
	ErrNotFound    = errors.New("not found")
	ErrInvalidCode = errors.New("invalid or expired pairing code")
)

const schema = `
CREATE TABLE IF NOT EXISTS users(
  id INTEGER PRIMARY KEY, name TEXT NOT NULL UNIQUE, rev INTEGER NOT NULL DEFAULT 0);
CREATE TABLE IF NOT EXISTS devices(
  id TEXT PRIMARY KEY, user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  name TEXT NOT NULL, token_hash TEXT NOT NULL UNIQUE, created_at INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS pairings(
  code_hash TEXT PRIMARY KEY, user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  expires_at INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS favorites(
  user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  id TEXT NOT NULL, rev INTEGER NOT NULL, deleted INTEGER NOT NULL, data TEXT NOT NULL,
  PRIMARY KEY(user_id, id));
CREATE TABLE IF NOT EXISTS trips(
  user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  id TEXT NOT NULL, started_at INTEGER NOT NULL, data TEXT NOT NULL,
  PRIMARY KEY(user_id, id));`

type Store struct{ db *sql.DB }

func Open(path string) (*Store, error) {
	db, err := sql.Open("sqlite", "file:"+path+
		"?_pragma=busy_timeout(5000)&_pragma=journal_mode(WAL)&_pragma=foreign_keys(1)&_pragma=secure_delete(1)&_txlock=immediate")
	if err != nil {
		return nil, err
	}
	db.SetMaxOpenConns(1)
	if _, err := db.Exec(schema); err != nil {
		db.Close()
		return nil, err
	}
	return &Store{db}, nil
}

func (s *Store) Close() error { return s.db.Close() }

// Backup writes a consistent copy of the live database.
func (s *Store) Backup(path string) error {
	_, err := s.db.Exec(`VACUUM INTO ?`, path)
	return err
}

func hash(v string) string {
	h := sha256.Sum256([]byte(v))
	return hex.EncodeToString(h[:])
}

func random(n int) []byte {
	b := make([]byte, n)
	rand.Read(b) // crypto/rand.Read never returns an error
	return b
}

// NormalizeCode accepts the code with or without dashes, spaces or lower case.
func NormalizeCode(c string) string {
	return strings.ToUpper(strings.NewReplacer("-", "", " ", "").Replace(c))
}

// NewPairing returns a single-use code. Only its hash is stored.
func (s *Store) NewPairing(user string, ttl time.Duration) (string, error) {
	code := base32.StdEncoding.WithPadding(base32.NoPadding).EncodeToString(random(10))
	tx, err := s.db.Begin()
	if err != nil {
		return "", err
	}
	defer tx.Rollback()
	if _, err = tx.Exec(`DELETE FROM pairings WHERE expires_at < ?`, time.Now().Unix()); err != nil {
		return "", err
	}
	if _, err = tx.Exec(`INSERT INTO users(name) VALUES(?) ON CONFLICT DO NOTHING`, user); err != nil {
		return "", err
	}
	if _, err = tx.Exec(`INSERT INTO pairings SELECT ?, id, ? FROM users WHERE name=?`,
		hash(code), time.Now().Add(ttl).Unix(), user); err != nil {
		return "", err
	}
	return code[:4] + "-" + code[4:8] + "-" + code[8:12] + "-" + code[12:], tx.Commit()
}

type Device struct {
	ID        string `json:"id"`
	User      string `json:"user,omitempty"`
	Name      string `json:"name"`
	CreatedAt int64  `json:"created_at"`
	Current   bool   `json:"current"`
	UserID    int64  `json:"-"`
}

// Pair consumes a code and returns the new device with its bearer token.
func (s *Store) Pair(code, name string) (Device, string, error) {
	tx, err := s.db.Begin()
	if err != nil {
		return Device{}, "", err
	}
	defer tx.Rollback()
	d := Device{ID: hex.EncodeToString(random(8)), Name: name, CreatedAt: time.Now().Unix(), Current: true}
	err = tx.QueryRow(`DELETE FROM pairings WHERE code_hash=? AND expires_at>=? RETURNING user_id`,
		hash(NormalizeCode(code)), time.Now().Unix()).Scan(&d.UserID)
	if errors.Is(err, sql.ErrNoRows) {
		return Device{}, "", ErrInvalidCode
	} else if err != nil {
		return Device{}, "", err
	}
	token := base64.RawURLEncoding.EncodeToString(random(32))
	if _, err = tx.Exec(`INSERT INTO devices(id,user_id,name,token_hash,created_at) VALUES(?,?,?,?,?)`,
		d.ID, d.UserID, name, hash(token), d.CreatedAt); err != nil {
		return Device{}, "", err
	}
	return d, token, tx.Commit()
}

func (s *Store) Authenticate(token string) (Device, error) {
	var d Device
	err := s.db.QueryRow(`SELECT id,user_id,name,created_at FROM devices WHERE token_hash=?`, hash(token)).
		Scan(&d.ID, &d.UserID, &d.Name, &d.CreatedAt)
	if errors.Is(err, sql.ErrNoRows) {
		return d, ErrNotFound
	}
	return d, err
}

// Devices lists one user's devices, or everyone's when userID is 0.
func (s *Store) Devices(userID int64) ([]Device, error) {
	rows, err := s.db.Query(`SELECT d.id,u.name,d.name,d.created_at FROM devices d JOIN users u ON u.id=d.user_id
		WHERE ?1=0 OR d.user_id=?1 ORDER BY d.created_at, d.id`, userID)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := []Device{}
	for rows.Next() {
		var d Device
		if err := rows.Scan(&d.ID, &d.User, &d.Name, &d.CreatedAt); err != nil {
			return nil, err
		}
		out = append(out, d)
	}
	return out, rows.Err()
}

// Revoke removes a device. userID 0 means the administrator.
func (s *Store) Revoke(userID int64, id string) error {
	r, err := s.db.Exec(`DELETE FROM devices WHERE id=?2 AND (?1=0 OR user_id=?1)`, userID, id)
	if err != nil {
		return err
	}
	if n, _ := r.RowsAffected(); n == 0 {
		return ErrNotFound
	}
	return nil
}

type Favorite struct {
	ID      string          `json:"id"`
	Rev     int64           `json:"rev"`
	Deleted bool            `json:"deleted"`
	Data    json.RawMessage `json:"data"`
}

type SyncResult struct {
	Rev       int64      `json:"rev"`
	Changes   []Favorite `json:"changes"`
	Conflicts []Favorite `json:"conflicts"`
}

// SyncFavorites applies changes whose Rev matches the stored revision. For the
// others it returns the server copy as a conflict and leaves it untouched.
// Resending a change that was already applied is not a conflict.
func (s *Store) SyncFavorites(userID, since int64, changes []Favorite) (SyncResult, error) {
	res := SyncResult{Changes: []Favorite{}, Conflicts: []Favorite{}}
	tx, err := s.db.Begin()
	if err != nil {
		return res, err
	}
	defer tx.Rollback()
	if err := tx.QueryRow(`SELECT rev FROM users WHERE id=?`, userID).Scan(&res.Rev); err != nil {
		return res, err
	}
	for _, c := range changes {
		if c.Deleted || len(c.Data) == 0 {
			c.Data = json.RawMessage(`{}`)
		}
		cur := Favorite{ID: c.ID}
		var data string
		err := tx.QueryRow(`SELECT rev,deleted,data FROM favorites WHERE user_id=? AND id=?`, userID, c.ID).
			Scan(&cur.Rev, &cur.Deleted, &data)
		if err != nil && !errors.Is(err, sql.ErrNoRows) {
			return res, err
		}
		if err == nil && cur.Rev != c.Rev {
			if cur.Deleted != c.Deleted || data != string(c.Data) {
				cur.Data = json.RawMessage(data)
				res.Conflicts = append(res.Conflicts, cur)
			}
			continue
		}
		res.Rev++
		if _, err := tx.Exec(`INSERT INTO favorites(user_id,id,rev,deleted,data) VALUES(?,?,?,?,?)
			ON CONFLICT(user_id,id) DO UPDATE SET rev=excluded.rev, deleted=excluded.deleted, data=excluded.data`,
			userID, c.ID, res.Rev, c.Deleted, string(c.Data)); err != nil {
			return res, err
		}
	}
	if _, err := tx.Exec(`UPDATE users SET rev=? WHERE id=?`, res.Rev, userID); err != nil {
		return res, err
	}
	if err := collectSince(tx, userID, since, &res); err != nil {
		return res, err
	}
	return res, tx.Commit()
}

func collectSince(tx *sql.Tx, userID, since int64, res *SyncResult) error {
	rows, err := tx.Query(`SELECT id,rev,deleted,data FROM favorites WHERE user_id=? AND rev>? ORDER BY rev`, userID, since)
	if err != nil {
		return err
	}
	defer rows.Close()
	for rows.Next() {
		var f Favorite
		var data string
		if err := rows.Scan(&f.ID, &f.Rev, &f.Deleted, &data); err != nil {
			return err
		}
		f.Data = json.RawMessage(data)
		res.Changes = append(res.Changes, f)
	}
	return rows.Err()
}

type Trip struct {
	ID        string          `json:"id"`
	StartedAt int64           `json:"started_at"`
	Data      json.RawMessage `json:"data"`
}

func (s *Store) AddTrip(userID int64, t Trip) error {
	_, err := s.db.Exec(`INSERT INTO trips(user_id,id,started_at,data) VALUES(?,?,?,?)
		ON CONFLICT(user_id,id) DO UPDATE SET started_at=excluded.started_at, data=excluded.data`,
		userID, t.ID, t.StartedAt, string(t.Data))
	return err
}

func (s *Store) Trips(userID int64) ([]Trip, error) {
	rows, err := s.db.Query(`SELECT id,started_at,data FROM trips WHERE user_id=? ORDER BY started_at DESC`, userID)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := []Trip{}
	for rows.Next() {
		var t Trip
		var data string
		if err := rows.Scan(&t.ID, &t.StartedAt, &data); err != nil {
			return nil, err
		}
		t.Data = json.RawMessage(data)
		out = append(out, t)
	}
	return out, rows.Err()
}

func (s *Store) DeleteTrips(userID int64) error {
	_, err := s.db.Exec(`DELETE FROM trips WHERE user_id=?`, userID)
	return err
}

// DeleteUser removes the user and, by cascade, every device, favorite and trip.
func (s *Store) DeleteUser(userID int64) error {
	_, err := s.db.Exec(`DELETE FROM users WHERE id=?`, userID)
	return err
}

// IsFirstUser tells whether this is the person who installed the server.
func (s *Store) IsFirstUser(id int64) (bool, error) {
	var first int64
	err := s.db.QueryRow("SELECT MIN(id) FROM users").Scan(&first)
	return first == id, err
}
