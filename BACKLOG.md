# Backlog

Status: to do, in progress, done, blocked. "Done" means built and tested; the evidence is in the last column.

## 0.1

| ID | Feature | Tasks | Acceptance criteria | Branch | Status |
|---|---|---|---|---|---|
| S1 | Accounts and devices | SQLite store, single-use pairing codes, revocation | A code works once and expires; a revoked phone gets 401 | feature/server | in progress |
| S2 | Favorites sync | Revisions, conflict detection | An outdated phone never overwrites a newer change | feature/server | in progress |
| S3 | Trip history | Off by default, erase | 403 unless `HISTORY_ENABLED=true` | feature/server | in progress |
| S4 | Search and routing | Photon and Valhalla behind the API | Results for Monaco; no query in the logs | feature/server | in progress |
| S5 | Map | Planetiler, PMTiles, light and dark styles, fonts | A client draws the map from this server only | feature/server | in progress |
| S6 | Region preparation | Download with resume, address filter, skip when current | `docker compose up -d` in an empty folder | feature/server | in progress |
| S7 | Île-de-France | Measure memory, disk, time | Figures in the documentation | feature/server | to do |
| S8 | Continuous integration | Lint, tests, image, Monaco start, secret scan | Green on GitHub | feature/ci | in progress |
| A1 | App skeleton | Modules, design tokens, themes, icon | Builds and starts on API 29 and 36 | feature/android-base | in progress |
| A2 | Connection | QR code, manual entry, HTTP warning, encrypted token | Pairs with a real server; clear errors | feature/android-pairing | to do |
| A3 | Map and position | Layers, compass, follow mode, long press, `geo:` | Works without Google Play Services | feature/android-map | to do |
| A4 | Search and favorites | Suggestions, recents, home, work, categories, export | Works offline for saved places | feature/android-search | to do |
| A5 | Routes | Two fields, swap, alternatives, manoeuvres | Matches the server answer | feature/android-route | to do |
| A6 | Navigation | Guidance, voice, foreground service, screen off | Simulated drive reaches the arrival | feature/android-navigation | to do |
| A7 | Timed rerouting | 40 m, 8 s, 15 s, network loss | Every case has a unit test | feature/android-navigation | in progress |
| A8 | Privacy | History options, erase phone and server | No request to another host during a session | feature/android-privacy | to do |
| A9 | Quality | TalkBack, large fonts, tablets, start time, battery | Measured on real phones | feature/android-quality | to do |
| D1 | Documentation | README, site, Docker Hub page | Every command tested | feature/docs | to do |

## Later

| Version | Content |
|---|---|
| 0.2 | Download an area and work offline (map, search, routes, rerouting), after a feasibility study with data sizes |
| 0.3 | Walking, cycling, intermediate stops, French |
| 0.4 | Search along the route: restaurants, fuel, charging, hotels |
| 0.5 | Public transport (GTFS, for example with MOTIS) |
| Later | F-Droid, Google Play, iOS, Android Auto, traffic, satellite, street view (Panoramax) |

Nothing is published on Docker Hub before every planned version is finished (owner's decision, 2026-12-23).
