// Package regions is the catalogue of maps that a server can prepare.
package regions

import (
	"bytes"
	"compress/gzip"
	_ "embed"
	"encoding/json"
	"fmt"
	"io"
	"sync"
)

//go:embed regions.json
var file []byte

type Region struct {
	ID             string         `json:"id"`
	Name           string         `json:"name"`
	Parent         string         `json:"parent"`
	Codes          []string       `json:"codes,omitempty"`
	PBF            string         `json:"pbf,omitempty"`
	Outline        string         `json:"outline,omitempty"`
	Addresses      string         `json:"addresses,omitempty"`
	PBFBytes       int64          `json:"pbf_bytes,omitempty"`
	AddressesBytes int64          `json:"addresses_bytes,omitempty"`
	Shape          [][][2]float64 `json:"shape"`
	Download       int64          `json:"download"`
	Storage        int64          `json:"storage"`
}

var all = sync.OnceValue(func() []Region {
	var list []Region
	if err := json.Unmarshal(file, &list); err != nil {
		panic("regions.json: " + err.Error()) // checked by the tests
	}
	for i := range list {
		r := &list[i]
		r.Download = r.PBFBytes + r.AddressesBytes
		// Room needed at the busiest moment: 1 GB of data common to every map, what is
		// built from the extract (measured on Monaco and Île-de-France), the address dump.
		r.Storage = 1_000_000_000 + 7*r.PBFBytes + r.AddressesBytes
	}
	return list
})

func Find(id string) (Region, bool) {
	for _, r := range all() {
		if r.ID == id {
			return r, true
		}
	}
	return Region{}, false
}

// Catalogue is the compressed JSON sent to phones: no address of any other site.
var Catalogue = sync.OnceValue(func() []byte {
	list := append([]Region(nil), all()...)
	for i := range list {
		r := &list[i]
		r.PBF, r.Outline, r.Addresses, r.PBFBytes, r.AddressesBytes = "", "", "", 0, 0
	}
	var b bytes.Buffer
	z := gzip.NewWriter(&b)
	json.NewEncoder(z).Encode(map[string]any{"regions": list})
	z.Close()
	return b.Bytes()
})

func List(w io.Writer) error {
	for _, r := range all() {
		if _, err := fmt.Fprintf(w, "%-40s %-40s %6.1f GB\n", r.ID, r.Name, float64(r.Download)/1e9); err != nil {
			return err
		}
	}
	return nil
}
