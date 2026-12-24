package france

import (
	"bytes"
	"compress/gzip"
	"slices"
	"strings"
	"testing"
)

func TestDepartments(t *testing.T) {
	paris := func(lon, lat float64) bool { return lon > 2 && lon < 2.6 && lat > 48.7 && lat < 49.05 }
	got := Departments(paris)
	for _, want := range []string{"75", "92", "93", "94", "95"} {
		if !slices.Contains(got, want) {
			t.Errorf("%s missing in %v", want, got)
		}
	}
	if n := len(Departments(func(float64, float64) bool { return true })); n < 96 {
		t.Errorf("only %d departments", n)
	}
	if got := Departments(func(lon, lat float64) bool { return lon > 7.40 && lon < 7.44 && lat > 43.72 && lat < 43.76 }); len(got) != 0 {
		t.Errorf("Monaco needs %v", got)
	}
}

func TestConvert(t *testing.T) {
	var z bytes.Buffer
	g := gzip.NewWriter(&z)
	g.Write([]byte("id;numero;rep;nom_voie;code_postal;nom_commune;nom_ancienne_commune;lon;lat\n" +
		"a;7;;Avenue des Tests;95000;Ville;;2.1;48.9\n" + // new
		"a;7;;Avenue des Tests;95000;Ville;;2.1;48.9\n" + // second position of the same
		"b;8;bis;Avenue des Tests;95000;Ville;Bourg;2.1;48.9\n" +
		"c;9;;Rue de l'Été;95000;Ville;;2.1;48.9\n" + // in OpenStreetMap, written otherwise
		"d;10;;Rue Loin;95000;Ville;;9;48.9\n" + // outside
		"e;11;;Rue Vide;95000;Ville;;;\n"))
	g.Close()
	known, id := Known{}, uint64(0)
	known.Note([]byte(`{"type":"Place","content":[{"housenumber":"9;11","postcode":"95000","address":{"street":"Rue de l’Eté"}}]}`))
	var out strings.Builder
	n, err := Convert(&z, &out, func(lon, _ float64) bool { return lon < 5 }, known, &id)
	if err != nil || n != 2 {
		t.Fatalf("%d %v\n%s", n, err, out.String())
	}
	for _, want := range []string{`"housenumber":"7"`, `"housenumber":"8 bis"`, `"other":["Bourg"]`, `"centroid":[2.1,48.9]`} {
		if !strings.Contains(out.String(), want) {
			t.Errorf("no %s", want)
		}
	}
	z.Reset()
	g = gzip.NewWriter(&z)
	g.Write([]byte("a;b\n1;2\n"))
	g.Close()
	if _, err := Convert(&z, &out, nil, known, &id); err == nil {
		t.Error("unknown format accepted")
	}
}
