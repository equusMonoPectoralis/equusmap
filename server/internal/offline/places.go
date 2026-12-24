package offline

import (
	"bufio"
	"cmp"
	"compress/gzip"
	"database/sql"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"math"
	"os"
	"slices"
	"strconv"
	"strings"

	"github.com/equusMonoPectoralis/equusmap/server/internal/kinds"
	_ "modernc.org/sqlite"
)

/*
The place list is text, one place per line, fields separated by tabs:

	kind (t town, s street, one of package kinds, p other), name, detail, other names, rank (0 to 100),
	latitude, longitude (1/100000 degree), house numbers

House numbers are "12:LAT,LON;12 bis:LAT,LON", relative to the street. One line
per street instead of one per house keeps the list small.
*/

type dumpPlace struct {
	Key        string                     `json:"osm_key"`
	Value      string                     `json:"osm_value"`
	Type       string                     `json:"address_type"`
	Importance float64                    `json:"importance"`
	Name       map[string]json.RawMessage `json:"name"`
	Number     string                     `json:"housenumber"`
	Postcode   string                     `json:"postcode"`
	Address    struct {
		Street json.RawMessage `json:"street"`
		City   json.RawMessage `json:"city"`
		County json.RawMessage `json:"county"`
	} `json:"address"`
	Centroid [2]float64 `json:"centroid"`
}

// first reads a text, or the first text of a list.
func first(raw json.RawMessage) string {
	var one string
	if json.Unmarshal(raw, &one) == nil {
		return clean(one)
	}
	var many []string
	if json.Unmarshal(raw, &many) == nil && len(many) > 0 {
		return clean(many[0])
	}
	return ""
}

var cleaner = strings.NewReplacer("\t", " ", "\n", " ", "\r", " ")

func clean(s string) string { return strings.TrimSpace(cleaner.Replace(s)) }

var numberCleaner = strings.NewReplacer(":", " ", ";", " ", ",", " ")

func join(sep string, parts ...string) string {
	return strings.Join(slices.DeleteFunc(parts, func(s string) bool { return s == "" }), sep)
}

// BuildPlaces turns the lines of a Photon dump into the place list at dest.
func BuildPlaces(r io.Reader, dest string, languages []string) error {
	work := dest + ".work"
	for _, f := range []string{work, work + "-journal"} {
		os.Remove(f)
	}
	defer os.Remove(work)
	db, err := sql.Open("sqlite", work+"?_pragma=journal_mode(off)&_pragma=synchronous(off)")
	if err != nil {
		return err
	}
	defer db.Close()
	db.SetMaxOpenConns(1)
	if _, err := db.Exec(`CREATE TABLE raw (kind TEXT, name TEXT, detail TEXT, also TEXT, rank INT, lat INT, lon INT, number TEXT)`); err != nil {
		return err
	}
	tx, err := db.Begin()
	if err != nil {
		return err
	}
	defer tx.Rollback()
	insert, err := tx.Prepare(`INSERT INTO raw VALUES (?,?,?,?,?,?,?,?)`)
	if err != nil {
		return err
	}
	other := []string{"alt_name", "short_name", "official_name"}
	for _, l := range languages {
		other = append(other, "name:"+l)
	}

	in := bufio.NewReaderSize(r, 1<<20)
	for {
		line, readErr := in.ReadBytes('\n')
		var record struct {
			Type    string          `json:"type"`
			Content json.RawMessage `json:"content"`
		}
		if len(line) > 1 {
			if err := json.Unmarshal(line, &record); err != nil {
				return fmt.Errorf("read places: %w", err)
			}
		}
		if record.Type == "Place" {
			var places []dumpPlace
			if err := json.Unmarshal(record.Content, &places); err != nil {
				return fmt.Errorf("read places: %w", err)
			}
			for _, p := range places {
				if err := store(insert, p, other); err != nil {
					return err
				}
			}
		}
		if readErr == io.EOF {
			break
		} else if readErr != nil {
			return readErr
		}
	}
	if err := tx.Commit(); err != nil {
		return err
	}

	part := dest + ".part"
	defer os.Remove(part)
	f, err := os.Create(part)
	if err != nil {
		return err
	}
	defer f.Close()
	z := gzip.NewWriter(f)
	if err := group(db, z); err != nil {
		return err
	}
	if err := errors.Join(z.Close(), f.Close()); err != nil {
		return err
	}
	return os.Rename(part, dest)
}

func fixed(v float64) int { return int(math.Round(v * 1e5)) }

func store(insert *sql.Stmt, p dumpPlace, other []string) error {
	lat, lon := fixed(p.Centroid[1]), fixed(p.Centroid[0])
	street, city := first(p.Address.Street), first(p.Address.City)
	if city == "" {
		city = first(p.Address.County)
	}
	town := join(" ", clean(p.Postcode), city)
	number := strings.Join(strings.Fields(numberCleaner.Replace(clean(p.Number))), " ")
	if street != "" && number != "" {
		if _, err := insert.Exec("s", street, town, "", 0, lat, lon, number); err != nil {
			return err
		}
	}
	name := first(p.Name["name"])
	if name == "" {
		return nil
	}
	var also []string
	for _, k := range other {
		if v := first(p.Name[k]); v != "" && v != name && !slices.Contains(also, v) {
			also = append(also, v)
		}
	}
	kind, detail := cmp.Or(kinds.Of(p.Key, p.Value), "p"), join(", ", join(" ", number, street), town)
	rank := int(min(max(p.Importance, 0), 1) * 100)
	switch {
	case p.Key == "highway" && p.Type == "street":
		kind, detail = "s", town
	case p.Key == "place" && p.Type != "house":
		kind = "t"
		if city == name {
			detail = clean(p.Postcode)
		}
	}
	_, err := insert.Exec(kind, name, detail, strings.Join(also, "; "), rank, lat, lon, "")
	return err
}

// group writes one line per street with its house numbers, and removes duplicates.
func group(db *sql.DB, w io.Writer) error {
	rows, err := db.Query(`SELECT kind, name, detail, also, rank, lat, lon, number FROM raw ORDER BY kind, name, detail, number = '', length(number), number`)
	if err != nil {
		return err
	}
	defer rows.Close()
	type line struct {
		kind, name, detail, also string
		rank, lat, lon           int
		number                   string
	}
	out := bufio.NewWriter(w)
	var same []line
	flush := func() {
		if len(same) == 0 {
			return
		}
		head := same[len(same)-1] // lines without a number come last
		var lat, lon, n int
		for _, l := range same {
			head.rank = max(head.rank, l.rank)
			if l.also != "" {
				head.also = l.also
			}
			// The road itself says better where the street is than its houses.
			if (l.number == "") == (same[len(same)-1].number == "") {
				lat, lon, n = lat+l.lat, lon+l.lon, n+1
			}
		}
		if head.kind == "s" {
			head.lat, head.lon = lat/n, lon/n
		}
		var numbers strings.Builder
		last := ""
		for _, l := range same {
			if l.number == "" || l.number == last {
				continue
			}
			last = l.number
			if numbers.Len() > 0 {
				numbers.WriteByte(';')
			}
			fmt.Fprintf(&numbers, "%s:%d,%d", l.number, l.lat-head.lat, l.lon-head.lon)
		}
		fmt.Fprintf(out, "%s\t%s\t%s\t%s\t%d\t%d\t%d\t%s\n", head.kind, head.name, head.detail, head.also, head.rank, head.lat, head.lon, numbers.String())
		same = same[:0]
	}
	for rows.Next() {
		var l line
		if err := rows.Scan(&l.kind, &l.name, &l.detail, &l.also, &l.rank, &l.lat, &l.lon, &l.number); err != nil {
			return err
		}
		if len(same) > 0 && (same[0].kind != l.kind || same[0].name != l.name || same[0].detail != l.detail) {
			flush()
		}
		same = append(same, l)
	}
	flush()
	return errors.Join(rows.Err(), out.Flush())
}

// WritePlaces copies the lines of the places inside the area.
func WritePlaces(path string, b Bounds, w io.Writer) error {
	f, err := os.Open(path)
	if err != nil {
		return err
	}
	defer f.Close()
	z, err := gzip.NewReader(f)
	if err != nil {
		return err
	}
	in, out := bufio.NewReaderSize(z, 1<<20), bufio.NewWriter(w)
	for {
		line, err := in.ReadString('\n')
		if err == io.EOF {
			return out.Flush()
		} else if err != nil {
			return err
		}
		fields := strings.SplitN(line, "\t", 8)
		if len(fields) != 8 {
			return errors.New("unreadable place list")
		}
		lat, err1 := strconv.Atoi(fields[5])
		lon, err2 := strconv.Atoi(fields[6])
		if err := errors.Join(err1, err2); err != nil {
			return err
		}
		x, y := float64(lon)/1e5, float64(lat)/1e5
		if b.touches(x, y, x, y) {
			out.WriteString(line)
		}
	}
}
