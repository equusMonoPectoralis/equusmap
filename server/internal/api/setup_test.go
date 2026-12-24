package api

import (
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func TestChoosingTheMap(t *testing.T) {
	e := setup(t, false)
	w := e.do("GET", "/api/v1/setup", "")
	e.want(w, 200)
	if b := w.Body.String(); !strings.Contains(b, `"state":"choose"`) || !strings.Contains(b, `"can_choose":true`) || !strings.Contains(b, `"map_ready":true`) {
		t.Error(b)
	}
	w = e.do("GET", "/api/v1/regions", "")
	e.want(w, 200)
	if w.Header().Get("Content-Encoding") != "gzip" {
		t.Error("not compressed")
	}
	e.want(e.do("PUT", "/api/v1/setup", `{"region":"../x"}`), 400)
	e.want(e.do("PUT", "/api/v1/setup", `{"region":"monaco"}`), 204)
	if b, _ := os.ReadFile(filepath.Join(e.dir, "region.json")); !strings.Contains(string(b), `"region":"monaco"`) {
		t.Errorf("choice not kept: %s", b)
	}

	owner := e.token
	e.token = e.pair("someone")
	e.want(e.do("PUT", "/api/v1/setup", `{"region":"monaco"}`), 403)
	if b := e.do("GET", "/api/v1/setup", "").Body.String(); !strings.Contains(b, `"can_choose":false`) {
		t.Error(b)
	}

	e.token = owner
	os.WriteFile(filepath.Join(e.dir, "status.json"), []byte(`{"state":"ready","fixed":true}`), 0o644)
	e.want(e.do("PUT", "/api/v1/setup", `{"region":"monaco"}`), 409)
	e.token = ""
	e.want(e.do("PUT", "/api/v1/setup", `{"region":"monaco"}`), 401)
	e.want(e.do("GET", "/api/v1/regions", ""), 401)
}
