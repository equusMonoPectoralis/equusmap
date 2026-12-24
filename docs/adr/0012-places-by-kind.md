# 0012 - Places by kind, nearby and along a route

Status: accepted, 2026-12-24

## Decision

- **No new engine and no new data.** Photon already holds the OpenStreetMap tags of its places: its reverse search, limited to a tag, lists what is around a point.
- **Search.** Photon gets the position of the phone with `zoom=14` and `location_bias_scale=0.2`. Stronger values lose "Paris" from its suburbs. The app sends the centre of the map instead when it shows another town.
- **House numbers.** Many are missing from OpenStreetMap. With a number, the server also looks for the street alone and puts it first when it is at least 3 km nearer.
- **Kinds.** The app recognises the words, as it knows the language. The server knows the tags.
- **Along a route.** The server looks every 2 km, keeps what is within 1 km, and asks Valhalla for the detour of at most 30 places, from 8 km before to 8 km after each one. It answers with ten, spread along the way.
- **Matrix.** Valhalla's matrix returned no time by car with our data, so each detour is a short route.
- **Stops** are locations of the Valhalla request. A stop is done within 35 m of it, or once past it.
- **`REGION` is the first map only.** A choice made in the app replaces it; a new value of `REGION` wins again.

- **What the map shows.** Nothing by default, and four kinds while driving. The server proposes two lists from `.env`, in the answer of `/health`; a choice made on the phone wins.
- **Rest areas** are not in the OpenMapTiles map. The app asks the server for those along the route, and leaves out the ones more than 5 minutes away, which are on the other side of the motorway.

## Consequences

On the Paris region: 10 to 40 ms for places nearby, 0.2 to 0.35 s along 70 km. Valhalla keeps about 230 MB per thread once used. A place without name or address may be missing. 

Since 0.3.0, the offline list of places holds the kind in place of "other", in the same field: older apps read it as before, and the list grows by 0.5 % on the Paris region. The phone looks for the nearest ones by itself. Along a route, the server is still needed for the detours. A list prepared by an older version is not rebuilt for this alone, as that means downloading the addresses again; it changes with the next data.
