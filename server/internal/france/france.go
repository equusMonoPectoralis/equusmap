// Package france adds the house numbers of the French national address base
// (Base Adresse Nationale, Licence Ouverte 2.0), most of which OpenStreetMap lacks.
package france

import (
	"compress/gzip"
	_ "embed"
	"encoding/csv"
	"encoding/json"
	"errors"
	"fmt"
	"hash/fnv"
	"io"
	"sort"
	"strconv"
	"strings"
	"sync"
)

// URL is where the file of a department is; %s is its code.
const URL = "https://adresse.data.gouv.fr/data/ban/adresses/latest/csv/adresses-%s.csv.gz"

//go:embed departments.json
var file []byte

var points = sync.OnceValue(func() map[string][][2]float64 {
	var m map[string][][2]float64
	if err := json.Unmarshal(file, &m); err != nil {
		panic("departments.json: " + err.Error()) // checked by the tests
	}
	return m
})

// Departments lists those that have a part inside an area.
func Departments(contains func(lon, lat float64) bool) []string {
	var out []string
	for code, list := range points() {
		for _, p := range list {
			if contains(p[0], p[1]) {
				out = append(out, code)
				break
			}
		}
	}
	sort.Strings(out)
	return out
}

// Known remembers the addresses already there, so that none is listed twice.
type Known map[uint64]struct{}

var folder = strings.NewReplacer(
	"à", "a", "â", "a", "ä", "a", "ç", "c", "é", "e", "è", "e", "ê", "e", "ë", "e", "î", "i", "ï", "i",
	"ô", "o", "ö", "o", "ù", "u", "û", "u", "ü", "u", "ÿ", "y", "œ", "oe", "æ", "ae",
	"-", "", "'", "", "’", "", " ", "", ".", "",
)

func key(number, street, postcode string) uint64 {
	h := fnv.New64a()
	for _, s := range []string{number, street, postcode} {
		io.WriteString(h, folder.Replace(strings.ToLower(s)))
		h.Write([]byte{0})
	}
	return h.Sum64()
}

func (k Known) has(number, street, postcode string) bool {
	_, ok := k[key(number, street, postcode)]
	return ok
}

// Note reads the address of one line of a Photon dump, if it has one.
func (k Known) Note(line []byte) {
	var record struct {
		Content []struct {
			Number   string `json:"housenumber"`
			Postcode string `json:"postcode"`
			Address  struct {
				Street json.RawMessage `json:"street"`
			} `json:"address"`
		} `json:"content"`
	}
	if json.Unmarshal(line, &record) != nil {
		return
	}
	for _, p := range record.Content {
		var street string
		if p.Number == "" || json.Unmarshal(p.Address.Street, &street) != nil {
			continue
		}
		for _, n := range strings.FieldsFunc(p.Number, func(r rune) bool { return r == ';' || r == ',' }) {
			k[key(n, street, p.Postcode)] = struct{}{}
		}
	}
}

type address struct {
	Street string   `json:"street"`
	City   string   `json:"city"`
	Other  []string `json:"other,omitempty"`
}

type point struct {
	Type        string     `json:"type"`
	Coordinates [2]float64 `json:"coordinates"`
}

type place struct {
	ID         string     `json:"place_id"`
	ObjectType string     `json:"object_type"`
	ObjectID   uint64     `json:"object_id"`
	Key        string     `json:"osm_key"`
	Value      string     `json:"osm_value"`
	Categories []string   `json:"categories"`
	Type       string     `json:"address_type"`
	Importance float64    `json:"importance"`
	Number     string     `json:"housenumber"`
	Address    address    `json:"address"`
	Postcode   string     `json:"postcode"`
	Country    string     `json:"country_code"`
	Centroid   [2]float64 `json:"centroid"`
	Geometry   point      `json:"geometry"`
}

type line struct {
	Type    string  `json:"type"`
	Content []place `json:"content"`
}

// Convert writes the addresses of a department file as lines of a Photon dump.
func Convert(r io.Reader, w io.Writer, contains func(lon, lat float64) bool, known Known, id *uint64) (int, error) {
	z, err := gzip.NewReader(r)
	if err != nil {
		return 0, err
	}
	in := csv.NewReader(z)
	in.Comma, in.LazyQuotes, in.ReuseRecord, in.FieldsPerRecord = ';', true, true, -1
	head, err := in.Read()
	if err != nil {
		return 0, err
	}
	at := map[string]int{}
	for i, name := range head {
		at[strings.TrimPrefix(name, "\ufeff")] = i
	}
	last := 0
	for _, name := range []string{"numero", "rep", "nom_voie", "code_postal", "nom_commune", "nom_ancienne_commune", "lon", "lat"} {
		i, ok := at[name]
		if !ok {
			return 0, fmt.Errorf("unsupported address file: no column %s", name)
		}
		last = max(last, i)
	}
	out, count, own := json.NewEncoder(w), 0, Known{}
	out.SetEscapeHTML(false)
	for {
		f, err := in.Read()
		if errors.Is(err, io.EOF) {
			return count, nil
		} else if err != nil {
			return count, err
		}
		if len(f) <= last {
			continue
		}
		number, street, postcode, city := f[at["numero"]], f[at["nom_voie"]], f[at["code_postal"]], f[at["nom_commune"]]
		lon, err1 := strconv.ParseFloat(f[at["lon"]], 64)
		lat, err2 := strconv.ParseFloat(f[at["lat"]], 64)
		if number == "" || number == "0" || street == "" || err1 != nil || err2 != nil || !contains(lon, lat) {
			continue
		}
		if rep := f[at["rep"]]; rep != "" {
			number += " " + rep
		}
		if known.has(number, street, postcode) || own.has(number, street, postcode) {
			continue
		}
		own[key(number, street, postcode)] = struct{}{}
		*id++
		p := place{
			ID: "ban" + strconv.FormatUint(*id, 10), ObjectType: "N", ObjectID: *id, Key: "place", Value: "house", Categories: []string{"osm.place.house"},
			Type: "house", Importance: 0.00001, Number: number, Address: address{Street: street, City: city}, Postcode: postcode, Country: "fr",
			Centroid: [2]float64{lon, lat}, Geometry: point{"Point", [2]float64{lon, lat}},
		}
		if old := f[at["nom_ancienne_commune"]]; old != "" {
			p.Address.Other = []string{old}
		}
		if err := out.Encode(line{"Place", []place{p}}); err != nil {
			return count, err
		}
		count++
	}
}
