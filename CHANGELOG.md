# Changelog

Format: [Keep a Changelog](https://keepachangelog.com). Versions: [Semantic Versioning](https://semver.org).

## [Unreleased] - 0.2.0

### Added
- Offline areas: map, search, routes and rerouting on the phone when the server does not answer.
- Layers panel: map colours, shops and places, buildings in 3D.
- Routes and guidance by bicycle and on foot, with and without the server. The times are shown side by side.

### Changed
- Settings in coloured groups, with the state of the server at the top and a test button, also when typing an address.
- New logo, position mark, destination flag and icons.
- The loss of the server is shown at once on the map, within 30 seconds even when nothing is being done.
- New look for the map, the search and the routes. The layers button is at the top right.
- `docker-compose.yml`: the `api` service also reads the `routing` volume. The next start prepares the addresses again, once.

### Fixed
- Guidance no longer stays on an old instruction after very short steps or a loss of GPS, and the arrival is seen even when the last step is short.
- A route is no longer hidden behind the sheet, and rotating the phone keeps the place on the map.

## [Unreleased] - 0.1.0

### Added
- Server: map, address search, car routes, pairing by QR code, favorites sync, optional trip history, backup and restore.
- Android app: connection to your own server, map, search, saved places, routes with alternatives, guidance with voice, timed rerouting, light and dark, phones and tablets.
