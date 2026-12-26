# Changelog

Format: [Keep a Changelog](https://keepachangelog.com). Versions: [Semantic Versioning](https://semver.org).

## [0.3.0] - Unreleased

### Android app
- **On the way, while driving**: a button looks for fuel, a rest area, food and more on what is left of the route. One touch makes it a stop, on the phone and in the car. A stop can be removed the same way.
- **Kinds of places without the server**: "pharmacy" or "fuel" also works in an offline area. The area must have been downloaded from a 0.3.0 server whose addresses were prepared by that version.
- **Connected phones**, in the settings: see which phones have access to your server, and remove a lost one.
- The APK files are half as large: 15 MB for most phones instead of 30.
- Fuller icons for places, and a sharp turn that looks like one.
- A missed turn shows "Recalculating" at once in place of the manoeuvre and the time left, and a lost GPS signal is said, on the phone and in the car.
- The locate button and the map credits sit just above the bottom bar, and buttons are about 10 % smaller.
- Choosing one of several buttons side by side no longer changes their size.
- The compass stays on screen during guidance: one touch puts the north at the top, another the road, and the map keeps following.
- The way already travelled turns grey, on the phone and in the car.
- Fuel and charging have their own buttons during guidance by car. The row of places before the start is gone: it is on the way that they are needed.
- The guide said that a setting makes equusMap appear in a car without Google Play. That is wrong for navigation apps, and corrected.
- A long server name stays on one line in the settings.
- Fixed: "Wrong, expired or already used code" shown although the phone was connected. The QR code was read twice.
- Fixed: the port `:443` shown after the name of the server.
- Fixed: a full storage could stop the app. An unreadable data file is now kept aside instead of being lost.
- Security: a pairing link opened from another app or a web page only fills the fields, you confirm. File names given by a server are checked. Erasing the phone also erases the pieces of map already seen.
- Screen functions that Android no longer recommends are replaced, and libraries for processors that Android no longer runs on are left out.

### Server
- Security: wrong pairing codes sent by a stranger no longer keep a right one out.
- `/api/v1/health`, which needs no token, asks the services at most once a second.
- A data source that stops sending is given up after two minutes and tried again, instead of blocking the preparation.
- The list of places for offline areas tells their kind. Older apps can still read it.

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
