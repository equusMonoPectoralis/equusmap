# 1. Server technology

Date: 2026-12-23. Status: accepted.

- **Go** for the API and preparation: one static program, low memory, simple builds for amd64 and arm64.
- **SQLite** instead of PostgreSQL: a household needs no extra service, and a backup is one file.
- **PMTiles served by the API**, without Martin: the map is one file read by ranges, so a tile server adds nothing.
- **Planetiler and Photon inside our image**, checked by SHA-256. Both need Java. Photon publishes no official image.
- **Valhalla** from its official scripted image. Since 2026-12-24 it is the base of ours: see [11](0011-one-image.md).
- **One HTTP port, Caddy optional**: most self-hosters already run SWAG, Traefik or Caddy, as with Immich or Vaultwarden.

Consequence: our image is about 610 MB because of Java and the two tools.
