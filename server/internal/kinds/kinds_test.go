package kinds

import (
	"slices"
	"testing"
)

func TestParse(t *testing.T) {
	known, unknown := Parse(" Fuel, rest;x shop,fuel")
	if !slices.Equal(known, []string{"fuel", "shop"}) || !slices.Equal(unknown, []string{"rest;x"}) {
		t.Errorf("known %v, unknown %v", known, unknown)
	}
	if none, _ := Parse(""); none == nil || len(none) != 0 {
		t.Error("an empty list must be an empty JSON list")
	}
	if all, _ := Parse("all"); len(all) != len(Tags)+len(notSearched) {
		t.Error("all is not all")
	}
}

func TestOf(t *testing.T) {
	for in, want := range map[[2]string]string{{"amenity", "fuel"}: "fuel", {"tourism", "motel"}: "hotel", {"amenity", "bench"}: "", {"", ""}: ""} {
		if got := Of(in[0], in[1]); got != want {
			t.Errorf("%v: %q, want %q", in, got, want)
		}
	}
}
