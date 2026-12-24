// Package kinds names the kinds of places that the app shows and looks for.
package kinds

import (
	"maps"
	"slices"
	"strings"
	"unicode"
)

// Tags are the kinds the app can ask for, with their OpenStreetMap tags.
var Tags = map[string][]string{
	"fuel":        {"amenity:fuel"},
	"charging":    {"amenity:charging_station"},
	"atm":         {"amenity:atm"},
	"bank":        {"amenity:bank"},
	"hotel":       {"tourism:hotel", "tourism:motel", "tourism:hostel", "tourism:guest_house"},
	"restaurant":  {"amenity:restaurant", "amenity:fast_food"},
	"cafe":        {"amenity:cafe", "amenity:bar", "amenity:pub"},
	"supermarket": {"shop:supermarket", "shop:convenience"},
	"bakery":      {"shop:bakery"},
	"pharmacy":    {"amenity:pharmacy"},
	"hospital":    {"amenity:hospital", "amenity:clinic"},
	"parking":     {"amenity:parking"},
	"toilets":     {"amenity:toilets"},
	"rest":        {"highway:rest_area", "highway:services"},
}

// notSearched are the other groups of places drawn on the map.
var notSearched = []string{"shop", "transport", "culture", "other"}

// Shown tells which places the app shows until its user chooses: around, and at the wheel.
type Shown struct {
	Map   []string `json:"map"`
	Drive []string `json:"drive"`
}

// Parse reads a list of kinds separated by commas. What it does not know is returned apart.
func Parse(list string) (known, unknown []string) {
	known = []string{}
	for _, name := range strings.FieldsFunc(strings.ToLower(list), func(r rune) bool { return r == ',' || unicode.IsSpace(r) }) {
		if _, ok := Tags[name]; name == "all" {
			known = append(append(known, slices.Sorted(maps.Keys(Tags))...), notSearched...)
		} else if ok || slices.Contains(notSearched, name) {
			known = append(known, name)
		} else {
			unknown = append(unknown, name)
		}
	}
	slices.Sort(known)
	return slices.Compact(known), unknown
}

// byTag gives the kind of each tag.
var byTag = func() map[string]string {
	out := map[string]string{}
	for kind, tags := range Tags {
		for _, tag := range tags {
			out[tag] = kind
		}
	}
	return out
}()

// Of returns the kind of a place from its OpenStreetMap tag, or nothing.
func Of(key, value string) string { return byTag[key+":"+value] }
