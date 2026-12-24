# Architecture

```mermaid
flowchart LR
  App[Android app] -->|HTTPS, device token| RP[Your reverse proxy]
  RP -->|one HTTP port| API[api]
  API --> DB[(SQLite)]
  API --> Map[(region.pmtiles)]
  API --> Photon[photon: addresses]
  API --> Valhalla[valhalla: routes]
  API --> Transit[transit: journeys]
  Prepare --> Transit
  Prepare[prepare] --> Map
  Prepare --> Photon
  Prepare --> Valhalla
```

| Service | Image | Role |
|---|---|---|
| api | equusmap-server | Only open port. Checks the token, serves the map, forwards searches and routes |
| prepare | equusmap-server | Downloads OpenStreetMap data, builds the map and the address index, then waits for another choice of region |
| photon | equusmap-server | Address search. Photon has no official image, so its verified release is included |
| valhalla | official | Routes |
| transit | official (MOTIS) | Journeys by public transport; idle without timetables |
| caddy | official, optional | HTTPS for people without a reverse proxy |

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
