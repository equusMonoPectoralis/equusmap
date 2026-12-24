# Changelog

Format: [Keep a Changelog](https://keepachangelog.com). Versions: [Semantic Versioning](https://semver.org).

## [Unreleased] - 0.2.0

### Added
- Offline areas: map, search, routes and rerouting on the phone when the server does not answer.
- Android Auto: saved places, search, routes and guidance on the screen of the car.
- The map of the server is chosen in the app, on a world map, among 524 regions; the preparation is followed from the phone. `REGION` in `.env` still works and takes priority.
- Public transport where open timetables exist: journeys with lines, colours, changes and stops, now or at a chosen time. The server finds the timetables of its region and renews them by itself. `TRANSIT_ENABLED` and `TRANSIT_FEEDS` in `.env`.
- `SEARCH_ENABLED`, `ROUTING_ENABLED` and `TRANSIT_ENABLED` in `.env`. The app shows the state of each service, says which one has stopped, and goes on without it.
- Choice of the language: English, French, and a first version in Kabyle.
- Example for Home Assistant in the server guide.
- Layers panel: map colours, shops and places, buildings in 3D.
- Routes and guidance by bicycle and on foot, with and without the server. The times are shown side by side.

### Changed
- New main screen with a dock near the thumb, new directions, new choice of day and time. Arrival time on each route.
- `/api/v1/health`: `services` gives a state instead of true or false, `status` can be `degraded`. The app and the server must be updated together.
- Top bar with a back button on the settings and the lists; the cards of the settings no longer have titles.
- More settings in `.env`: addresses between containers, storage folders, versions of the engines, days between two timetable updates, ports of the HTTPS proxy.
- Settings in coloured groups, with the state of the server at the top and a test button, also when typing an address.
- New logo, destination flag and icons.
- The loss of the server is shown at once on the map, within 30 seconds even when nothing is being done.
- New look for the map, the search and the routes. The layers button is at the top right.
- `docker-compose.yml`: new service `transit` and new volume of the same name. Copy the new file when you update.
- `docker-compose.yml`: `prepare` now stays running, and `REGION` is empty by default. The next start builds the roads again, once.
- `docker-compose.yml`: the `api` service also reads the `routing` volume. The next start prepares the addresses again, once.

### Fixed
- A sheet opened to the top no longer hides the choice of the way of travelling behind the search fields.
- Routes that failed because the server was away are computed again by themselves when it is back.
- The first preparation no longer waits for a file of time zones from GitHub, which nothing used.
- Guidance no longer stays on an old instruction after very short steps or a loss of GPS, and the arrival is seen even when the last step is short.
- A route is no longer hidden behind the sheet, and rotating the phone keeps the place on the map.

## [Unreleased] - 0.1.0

### Added
- Server: map, address search, car routes, pairing by QR code, favorites sync, optional trip history, backup and restore.
- Android app: connection to your own server, map, search, saved places, routes with alternatives, guidance with voice, timed rerouting, light and dark, phones and tablets.
