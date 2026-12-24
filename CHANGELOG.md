# Changelog

Format: [Keep a Changelog](https://keepachangelog.com). Versions: [Semantic Versioning](https://semver.org).

## [Unreleased] - 0.2.0

### Added
- Offline areas: map, search, routes and rerouting on the phone when the server does not answer.
- Layers panel: map colours, shops and places, buildings in 3D.

### Changed
- New look for the map, the search and the routes. The layers button is at the top right.
- `docker-compose.yml`: the `api` service also reads the `routing` volume. The next start prepares the addresses again, once.

### Fixed
- A route is no longer hidden behind the sheet, and rotating the phone keeps the place on the map.

## [Unreleased] - 0.1.0

### Added
- Server: map, address search, car routes, pairing by QR code, favorites sync, optional trip history, backup and restore.
- Android app: connection to your own server, map, search, saved places, routes with alternatives, guidance with voice, timed rerouting, light and dark, phones and tablets.
