# Backlog

Status: to do, in progress, done, blocked. "Done" means built and tested; the evidence is in the last column.

## 0.1

| ID | Feature | Tasks | Acceptance criteria | Branch | Status |
|---|---|---|---|---|---|
| S1 | Accounts and devices | SQLite store, single-use pairing codes, revocation | A code works once and expires; a revoked phone gets 401 | feature/server | done |
| S2 | Favorites sync | Revisions, conflict detection | An outdated phone never overwrites a newer change | feature/server | done |
| S3 | Trip history | Off by default, erase | 403 unless `HISTORY_ENABLED=true` | feature/server | done |
| S4 | Search and routing | Photon and Valhalla behind the API | Results for Monaco; no query in the logs | feature/server | done |
| S5 | Map | Planetiler, PMTiles, light and dark styles, fonts | A client draws the map from this server only | feature/server | done |
| S6 | Region preparation | Download with resume, address filter, skip when current | `docker compose up -d` in an empty folder | feature/server | done |
| S7 | Île-de-France | Measure memory, disk, time | Figures in the documentation | feature/server | done |
| S8 | Continuous integration | Lint, tests, image, Monaco start, secret scan | Green on GitHub | feature/ci | done |
| A1 | App skeleton | Modules, design tokens, themes, icon | Builds and starts on API 29 and 36 | feature/android-base | done |
| A2 | Connection | QR code, manual entry, HTTP warning, encrypted token | Pairs with a real server; clear errors | feature/android-pairing | done |
| A3 | Map and position | Layers, compass, follow mode, long press, `geo:` | Works without Google Play Services | feature/android-map | done |
| A4 | Search and favorites | Suggestions, recents, home, work, categories, export | Works offline for saved places | feature/android-search | done |
| A5 | Routes | Two fields, swap, alternatives, manoeuvres | Matches the server answer | feature/android-route | done |
| A6 | Navigation | Guidance, voice, foreground service, screen off | Simulated drive reaches the arrival | feature/android-navigation | done |
| A7 | Timed rerouting | 40 m, 8 s, 15 s, network loss | Every case has a unit test | feature/android-navigation | done |
| A8 | Privacy | History options, erase phone and server | No request to another host during a session | feature/android-privacy | done |
| A9 | Quality | TalkBack, large fonts, tablets, start time, battery | Measured on real phones | feature/android-quality | in progress |
| D1 | Documentation | README, site, Docker Hub page | Every command tested | feature/docs | done |

Still open for A9: voice, QR camera, battery and a real drive on real phones; TalkBack by hand; France as a whole; SWAG and WireGuard on a real network.

## 0.2

| ID | Feature | Tasks | Acceptance criteria | Branch | Status |
|---|---|---|---|---|---|
| O1 | Look | Layers panel at the top right, route fields at the top, map colours, position, pin | Checked on small, wide and large-font screens | feature/design | done |
| O2 | Feasibility | Sizes and engines | Figures in ADR 0006 | feature/offline | done |
| O3 | Areas on the server | Cut the map, the roads and the addresses; resume; delete | Unit tests; Monaco in CI | feature/offline | done |
| O4 | Areas on the phone | Choice, size, download, resume, update, delete | Download cut and app killed, then resumed | feature/offline | done |
| O5 | Without the server | Map, search, routes, guidance, rerouting, return to the server | Simulated drive with two route changes and no server; API 29 and 36 | feature/offline | done |

Not verified: a real phone away from home, a country the size of France, memory use on a small phone.

## 0.3

| ID | Feature | Tasks | Acceptance criteria | Branch | Status |
|---|---|---|---|---|---|
| T1 | Settings | Groups, icons, state of the server as an icon | Light, dark, large font, server stopped | feature/travel-modes | done |
| T2 | Walking and cycling | Choice with times, routes, guidance, rerouting | Simulated walk with a detour and no server | feature/travel-modes | done |
| T5 | First map | Catalogue, choice on a world map, progress, change of region | Fresh server: Andorra, then Malta, from the app; unit tests | feature/first-map | done |
| T6 | Android Auto | Map, places, search, routes, guidance, rerouting | Simulated drive with a detour and arrival in the official car emulator | feature/android-auto | done |
| T7 | Public transport | Timetables per region, refresh, journeys, time choice, map | Paris journeys on the emulator; test network in the install test; unit tests | feature/transit | done |
| T8 | Configuration | Addresses, folders and versions in `.env` | Install test with volumes and with folders | feature/settings-and-config | done |
| T3 | Stops on the way | Add, remove, order along the route, guidance, rerouting | Simulated drive through a stop with a detour after it; unit tests | feature/release-and-look | done |
| T12 | World behind the region | Choice with sizes: region only, region and simple world map (countries, cities, main roads), whole world | Size measured and shown before the download | | to do |
| T13 | Point on the map | For a missing address, or without the position | Emulator, light and dark | feature/release-and-look | done |
| T14 | One image, plain compose file | Engines started and watched by the server | Unit tests; install test with 26 checks | feature/release-and-look | done |
| T15 | Dialogs and way back | One look for every question, languages with flags, pages go back to where they were opened, steady choice of an offline area | Emulator, light and dark, French and Kabyle | feature/release-and-look | done |
| T16 | Search nearby and by kind | Around the phone first, street nearby before a far house number, words in three languages | Unit tests; Paris server and emulator | feature/release-and-look | done |
| T17 | Search along the route | Ten places spread along the way with their detour | Unit tests; 70 km route on the Paris server in less than half a second | feature/release-and-look | done |
| T18 | Places on the map | Drawings, choice of the kinds, fewer at the wheel | Unit tests; emulator, light and dark | feature/release-and-look | done |
| T19 | Search along the route while driving | From the guidance screen and in the car; add and remove a stop | Simulated drive in Paris; car emulator; unit tests | feature/0.3.0 | done |
| T20 | Kinds without the server | The offline list of places holds the kind | Unit tests; Paris area on the emulator, server cut | feature/0.3.0 | done |
| T24 | Connected phones | List, removal with a question | Emulator | feature/0.3.0 | done |
| T25 | Smaller APK files | Compressed native libraries, unused code left out | 15 MB instead of 30 for arm64 | feature/0.3.0 | done |
| T26 | Review | Pairing, limits, storage, downloads that go silent, code split by subject | Unit tests with the race detector | feature/0.3.0 | done |
| T21 | Two lists of places | `MAP_PLACES` and `DRIVE_PLACES`, changed in the app; rest areas along the route | Unit tests; emulator, motorway drive | feature/release-and-look | done |
| T22 | Map tools | Cycle paths, names on or off, measure, reachable area | Unit tests; smoke test; emulator, light and dark | feature/release-and-look | done |
| T23 | Lines of public transport on the map | Colours and numbers; `route_shapes` of MOTIS draws them along the rails, tried on Paris: 5 s more | | | later |
| T4 | Languages | Choice in the app; French and Kabyle complete; Kabyle to be read again by a speaker | Android 10 and 16 emulators; every text present in French | feature/services-and-languages | done |
| T9 | Services | On or off in `.env`, state of each one in the app, breakdown isolated | Install test with a service stopped and all turned off; emulator | feature/services-and-languages | done |
| T10 | Look | Dock, directions, day and time | Light, dark, large font | feature/services-and-languages | done |
| T11 | Home Assistant | Example with sensors and an alert | Run in Home Assistant with a real breakdown | feature/services-and-languages | done |

Not verified: a real walk or ride, a real car, the display behind the wheel, the voice in the car. The simulated ride stopped before its end.

## Later

| Version | Content |
|---|---|
| 0.5 | Public transport: live delays, guidance during the journey |
| Next | Google Play test track: the only way to see equusMap in a real car with Android Auto (needs a paid developer account) |
| Later | F-Droid, Google Play, iOS, traffic, satellite, street view (Panoramax) |

0.2.0 is the first public version; 1.0 comes after real use and the versions above (owner's decision, 2026-12-24).
