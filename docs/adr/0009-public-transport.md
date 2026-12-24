# 9. Public transport

Date: 2026-12-24. Status: accepted.

## Decision

- **MOTIS** (MIT), as one more container behind the API. It reads GTFS timetables and the roads of OpenStreetMap for the walks. It prepared Île-de-France in half a minute, so nothing else was tried.
- **The catalogue of the Mobility Database** is part of the server, like the list of regions. It gives open timetables for the whole world and a copy of each file on one host. Files that need an account or a key are left out.
- **A network belongs to a region when its centre is inside.** Simple, and right for cities and regions. Networks larger than the region are left out; `TRANSIT_FEEDS` adds them.
- **The server renews the timetables by itself every three days**, because many are valid for a few weeks only. The old journeys are served until the new ones are ready.
- **The phone only offers it when the server says so** (`features.transit`), and asks the server for each journey: timetables are too large and too short-lived for offline areas.
- **Planned times only.** Live delays would need a permanent connection from the server to each network.

## Consequences

- Preparing Île-de-France takes about 36 seconds and 3.2 GB of memory for a moment. A server without enough memory keeps everything else.
- The catalogue must be built again now and then (`server/internal/transit/build.py`).
