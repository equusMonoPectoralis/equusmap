package transit

import (
	"strings"
	"testing"
)

func TestCatalogue(t *testing.T) {
	seen := map[string]bool{}
	for _, f := range all() {
		if seen[f.ID] || strings.ContainsAny(f.ID, "/\\ ") || !strings.HasPrefix(f.URL, "https://") || strings.Contains(f.URL, "token=") {
			t.Errorf("bad network %+v", f)
		}
		seen[f.ID] = true
	}
	paris := Inside(func(lon, lat float64) bool { return lon > 1.5 && lon < 3.5 && lat > 48.2 && lat < 49.2 })
	found := false
	for _, f := range paris {
		found = found || f.Name == "Île-de-France Mobilités"
	}
	if !found {
		t.Error("the Paris network is missing")
	}
}
