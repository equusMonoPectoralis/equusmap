# Changelog

Format: [Keep a Changelog](https://keepachangelog.com). Versions: [Semantic Versioning](https://semver.org).

## [Unreleased]

### Android app
- Functions that Android and the map library no longer recommend are replaced, and libraries for processors that Android no longer runs on are left out.

## [0.2.0] - 2026-12-24

First public version. It is young: do not rely on it as your only way to find your route.

### Server
- One image, a short `docker-compose.yml`, one open port, settings in `.env`, made to run behind your own proxy.
- The map is chosen in the app among 524 regions, from Monaco to whole countries, and prepared by the server. It can be changed there at any time, also when `REGION` gave the first one.
- What is around comes first in the search, and a street nearby before the same house number far away.
- Places of one kind around a point or along a route, with the time each one adds.
- Address search, routes by car, bicycle and on foot, and public transport where open timetables exist.
- Each service can be turned off. One that stops does not stop the others.
- Pairing by QR code, several people, backup and restore, example for Home Assistant.

### Android app
- Map in light and dark, search, saved places, routes with alternatives, guidance with the voice of the phone, new route when you leave the planned one.
- Journeys by public transport with lines, changes and stops, now or at a chosen time. Planned times, without delays.
- A point can be chosen on the map when an address is missing.
- Search by kind, such as "fuel" or "cash machine", in the three languages.
- Stops on the way, and search along the route: fuel, charging, restaurants, hotels and more.
- Drawings for the places of the map. None is shown until one is chosen; while driving: fuel, charging, car parks and rest areas. `MAP_PLACES` and `DRIVE_PLACES` in `.env` set both lists, and each phone can change them.
- Cycle paths on the map, names that can be hidden, a distance measure, and the area reachable within a time.
- Offline areas: map, search, routes and guidance without the server.
- Android Auto, not tried in a real car yet.
- English and French, and a first version in Kabyle.
- No Google Play Services, no telemetry. Trips are never kept unless you ask for it.
