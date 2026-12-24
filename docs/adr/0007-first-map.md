# 7. Choosing the map of the server

Date: 2026-12-24. Status: accepted.

## Context

The region was a line of `.env`, with Monaco by default. Nobody could guess it, and the first screen of the app was the map of a place where the user does not live.

## Decision

- **The app asks.** Without `REGION`, the server waits. After pairing, the app shows the world, the position of the phone and the regions around it.
- **The catalogue is a file of the server**, built by hand with `server/internal/regions/build.py` from the lists of Geofabrik and GraphHopper: names, sources, sizes, simplified outlines. No third party is asked while choosing, and the phone never contacts one. Regions without a single matching address file are left out (30 of 554).
- **The world map is in the app** (Natural Earth, public domain, 0.7 MB), because the server has none yet.
- **One map per server.** The first person created on the server chooses. Changing replaces the data.
- **Files, not the Docker socket.** The API writes the choice in the data volume and `prepare` watches it. The search and routing containers notice new data and restart their own engine.

## Consequences

- Sizes in the catalogue grow old until the script is run again.
- The addresses of a region come from the file of its whole country: Monaco needs the French one (1.6 GB).
- During a change of region, search and routes are missing or still old for some minutes.
