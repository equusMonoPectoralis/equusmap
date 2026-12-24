#!/bin/sh
# Installs the server in an empty folder with the two release files, on Monaco,
# then checks every feature. Usage: smoke.sh IMAGE TAG
set -eu
here=$(cd "$(dirname "$0")" && pwd)
port=${SMOKE_PORT:-18090}
url=http://127.0.0.1:$port
dir=$(mktemp -d)
cp "$here/../docker-compose.yml" "$dir/"
cp "$here/../example.env" "$dir/.env"
cat >> "$dir/.env" <<ENV
PUBLIC_URL=$url
EQUUSMAP_BIND=127.0.0.1
EQUUSMAP_PORT=$port
IMAGE=$1:$2
EQUUSMAP_VERSION=$2
REGION=custom
REGION_PBF_URL=http://samples/monaco.osm.pbf
REGION_ADDRESSES_URL=http://samples/addresses.jsonl.zst
REGION_OUTLINE_URL=http://samples/monaco.poly
TRANSIT_FEEDS=http://samples/gtfs.zip
SAMPLES=$here
ENV
compose() { docker compose -p equusmap-smoke --project-directory "$dir" -f "$dir/docker-compose.yml" -f "$here/compose.smoke.yml" "$@"; }
finish() {
  code=$?
  if [ $code != 0 ]; then
    curl -s -m 5 "$url/api/v1/health" || true
    df -h / | tail -1
    compose ps -a
    for service in prepare photon valhalla transit api samples; do
      compose logs --no-color --tail 15 $service > "$dir/log" 2>&1 || true
      cat "$dir/log"
      # Shows the end of each log on the run page, readable without an account.
      [ -z "${GITHUB_ACTIONS:-}" ] || echo "::error title=$service::$(cut -c1-300 "$dir/log" | sed 's/%/%25/g' | awk '{printf "%s%%0A", $0}')"
    done
  fi
  compose down -v >/dev/null 2>&1 || true
  rm -r "$dir"
  exit $code
}
trap finish EXIT
fail() { echo "FAIL: $*"; exit 1; }
has() { case "$2" in *"$3"*) echo "ok: $1" ;; *) fail "$1: $2" ;; esac; }

compose up -d
start=$(date +%s)
until curl -s "$url/api/v1/health" | grep -q '"status":"ok"'; do
  [ $(($(date +%s) - start)) -lt 1200 ] || fail "not ready after 20 minutes"
  sleep 3
done
echo "ok: ready after $(($(date +%s) - start)) s"

code=$(compose exec -T api equusmap pair | awk '/^Code/{print $2}')
body="{\"code\":\"$code\",\"device_name\":\"smoke\"}"
token=$(curl -s "$url/api/v1/pair" -d "$body" | sed 's/.*"token":"\([^"]*\)".*/\1/')
[ ${#token} = 43 ] || fail "no token"
has "code works once" "$(curl -s "$url/api/v1/pair" -d "$body")" invalid_code
get() { curl -s -H "Authorization: Bearer $token" "$@"; }

has "token required" "$(curl -s "$url/map/region.pmtiles")" unauthorized
has "map" "$(get -r 0-6 "$url/map/region.pmtiles")" PMTiles
has "region" "$(get "$url/api/v1/region")" '"west":7.'
has "setup" "$(get "$url/api/v1/setup")" '"state":"ready","region":"custom","name":"Custom"'
has "unknown region refused" "$(get -X PUT "$url/api/v1/setup" -d '{"region":"nowhere"}')" bad_request
get --compressed "$url/api/v1/regions" | grep -q '"id":"monaco"' || fail "list of regions"
has "style" "$(get "$url/map/styles/dark.json")" "pmtiles://$url/map/tiles/"
has "address" "$(get -G --data-urlencode "q=7 avenue de la costa" "$url/api/v1/search")" '"housenumber":"7"'
has "reverse" "$(get "$url/api/v1/reverse?lat=43.7396&lon=7.4273")" Monaco
has "places nearby" "$(get "$url/api/v1/nearby?kind=restaurant&lat=43.7396&lon=7.4273")" '"osm_value":"restaurant"'
has "places along a route" "$(get "$url/api/v1/along" -d '{"kind":"restaurant","costing":"auto","points":[[43.7312,7.4143],[43.7401,7.4269]]}')" detour_seconds
has "reachable area" "$(get "$url/api/v1/reach" -d '{"lat":43.7396,"lon":7.4273,"costing":"pedestrian","minutes":10}')" '"Polygon"'
has "route" "$(get "$url/api/v1/route" -d '{"locations":[{"lat":43.731234,"lon":7.414321},{"lat":43.7401,"lon":7.4269}],"costing":"auto","format":"osrm","banner_instructions":true}')" bannerInstructions
for _ in $(seq 60); do curl -s "$url/api/v1/health" | grep -q '"transit":"ok"' && break; sleep 2; done
has "public transport" "$(get "$url/api/v1/transit" -d '{"from":{"lat":43.7312,"lon":7.4143},"to":{"lat":43.7401,"lon":7.4269}}')" '"displayName":"T1"'
has "favorites" "$(get "$url/api/v1/favorites/sync" -d '{"since":0,"changes":[{"id":"home","data":{"name":"Home"}}]}')" '"rev":1'
compose stop transit >/dev/null 2>&1
has "a stopped service does not stop the rest" "$(curl -s "$url/api/v1/health")" '"routing":"ok"'
has "route without public transport" "$(get "$url/api/v1/route" -d '{"locations":[{"lat":43.731234,"lon":7.414321},{"lat":43.7401,"lon":7.4269}],"costing":"auto","format":"osrm"}')" '"code":"Ok"'
compose start transit >/dev/null 2>&1
area='{"west":7.40,"south":43.72,"east":7.44,"north":43.75}'
id=$(get "$url/api/v1/offline" -d "$area" | sed 's/.*"id":"\([^"]*\)".*/\1/')
for _ in $(seq 60); do get "$url/api/v1/offline/$id" | grep -q '"status":"preparing"' || break; sleep 1; done
has "offline area" "$(get "$url/api/v1/offline/$id")" '"status":"ready"'
get "$url/api/v1/offline/$id/places.tsv.gz" | gunzip | grep -q "Avenue de la Costa" || fail "offline addresses"
get "$url/api/v1/offline/$id/roads.tar.gz" | tar tz | grep -q '^2/.*\.gph' || fail "offline roads"
has "offline map" "$(get -r 0-6 "$url/api/v1/offline/$id/map.pmtiles")" PMTiles
has "history off" "$(get "$url/api/v1/trips")" history_disabled

compose exec -T api equusmap backup > "$dir/backup.db"
compose stop api >/dev/null 2>&1
compose run --rm -T api restore < "$dir/backup.db" 2>/dev/null
compose start api >/dev/null 2>&1
for _ in $(seq 30); do curl -s "$url/api/v1/health" >/dev/null && break; sleep 1; done
has "backup and restore" "$(curl -s -H "Authorization: Bearer $token" "$url/api/v1/devices")" '"name":"smoke"'
if compose logs 2>&1 | grep -iE "costa|43\.7396|43\.7312|$token|$code"; then fail "private data in the logs"; fi
echo "ok: private logs"

compose up -d --force-recreate prepare >/dev/null 2>&1
sleep 5
compose logs prepare 2>&1 | grep -q 'step ' && fail "data was rebuilt although nothing changed"
echo "ok: restart keeps data"
compose up -d --wait >/dev/null 2>&1 || fail "a container is not healthy"
echo "ok: every container is healthy"
sed -i 's/_ENABLED=true/_ENABLED=false/' "$dir/.env"
compose up -d --wait >/dev/null 2>&1 || fail "a container turned off is not healthy"
for _ in $(seq 30); do curl -s "$url/api/v1/health" | grep -q '"status":"ok"' && break; sleep 1; done
has "services turned off" "$(curl -s "$url/api/v1/health")" '"routing":"off","search":"off","transit":"off"},"status":"ok"'
has "refusal of a service turned off" "$(get "$url/api/v1/search?q=a")" service_off
has "erase" "$(get -X DELETE -o /dev/null -w '%{http_code}' "$url/api/v1/data")" 204
has "erased" "$(get "$url/api/v1/devices")" unauthorized
