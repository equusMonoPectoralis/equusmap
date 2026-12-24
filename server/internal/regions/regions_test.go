package regions

import (
	"bytes"
	"compress/gzip"
	"io"
	"strings"
	"testing"
)

func TestCatalogue(t *testing.T) {
	seen := map[string]bool{}
	for _, r := range all() {
		if seen[r.ID] || r.Name == "" || !strings.HasPrefix(r.PBF, "https://") || !strings.HasPrefix(r.Addresses, "https://") || r.PBFBytes == 0 || len(r.Shape) == 0 {
			t.Errorf("bad region %q", r.ID)
		}
		seen[r.ID] = true
	}
	for _, id := range []string{"monaco", "france", "ile-de-france", "us/california"} {
		if _, ok := Find(id); !ok {
			t.Error("missing", id)
		}
	}
	z, err := gzip.NewReader(bytes.NewReader(Catalogue()))
	if err != nil {
		t.Fatal(err)
	}
	b, _ := io.ReadAll(z)
	if strings.Contains(string(b), "http") || !strings.Contains(string(b), `"id":"monaco"`) {
		t.Error("the catalogue names another site, or misses a region")
	}
}
