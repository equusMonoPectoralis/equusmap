# Architecture

![How it works: the app talks to the api container, which asks the others on a private network](images/architecture.svg)

| `SERVICE` | Program | Role |
|---|---|---|
| api | equusMap | Only open port. Checks the token, serves the map, forwards searches and routes |
| prepare | equusMap, Planetiler | Downloads OpenStreetMap data, builds the map and the address index, then waits for another choice of region |
| photon | Photon | Address search |
| valhalla | Valhalla | Routes |
| transit | MOTIS | Journeys by public transport; idle without timetables |

One image holds them all: the engines are the official programs, unchanged. `internal/engine` starts each one when its data is ready, and again when the data changes.

Five containers, because they are five programs with their own memory and restarts. The containers find each other by name on the private network that Docker Compose creates; the addresses are `PHOTON_URL`, `VALHALLA_URL` and `TRANSIT_URL` in `.env`. `prepare` does not call the others: it writes files in the volumes, and they notice the change.

## Rules

- The app talks to one address: the server typed by the user.
- Every route except `health` and `pair` needs a device token. The database holds token hashes, never tokens.
- Logs hold the route name, status and duration. Never a query, position or token.
- `prepare` is the only service that needs the Internet once images are downloaded. Valhalla also fetches a table of default speeds the first time it builds a region.
- The API answers while data is being prepared, so the app can show what is missing.

## Later versions

- Other modes and stops: the route body is passed to Valhalla unchanged.
- iOS: MapLibre and Ferrostar exist there, and `docs/openapi.yaml` describes the API.
- Live delays of public transport: MOTIS reads GTFS-RT, but the server would then call the networks all the time.
