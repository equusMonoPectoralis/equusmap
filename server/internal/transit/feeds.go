// Package transit is the catalogue of open timetables.
package transit

import (
	_ "embed"
	"encoding/json"
	"sync"
)

//go:embed feeds.json
var file []byte

type Feed struct {
	ID      string     `json:"id"`
	Name    string     `json:"name"`
	URL     string     `json:"url,omitempty"`
	License string     `json:"license,omitempty"`
	Centre  [2]float64 `json:"centre,omitzero"` // longitude, latitude
}

var all = sync.OnceValue(func() []Feed {
	var list []Feed
	if err := json.Unmarshal(file, &list); err != nil {
		panic("feeds.json: " + err.Error()) // checked by the tests
	}
	return list
})

// Inside lists the networks whose centre is in an area.
func Inside(contains func(lon, lat float64) bool) []Feed {
	var out []Feed
	for _, f := range all() {
		if contains(f.Centre[0], f.Centre[1]) {
			out = append(out, f)
		}
	}
	return out
}
