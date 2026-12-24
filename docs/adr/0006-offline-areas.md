# 6. Offline areas

Date: 2026-12-24. Status: accepted.

## Study

Measured with the Île-de-France server (12,000 km²).

| Area | Map | Roads (compressed) | Addresses | Download | On the phone | Server time |
|---|---|---|---|---|---|---|
| Paris and suburbs, 18 × 11 km | 26 MB | 63 MB | 4 MB | 93 MB | about 220 MB | 4 s |
| Whole region | 159 MB | 129 MB | 14 MB | 302 MB | 596 MB | 8 s |

Roads come in squares of 0.25°, 1° and 4°, so a small area still brings whole squares. A country the size of France has not been measured.

## Decision

- **Same engines, same files.** The phone uses Valhalla (`valhalla-mobile`, MIT) on the server's own road tiles, and MapLibre on a PMTiles file. Routes and map look the same with and without the server. The engine adds about 8 MB per phone type.
- **The server cuts the area** in Go: PMTiles extract, road squares, address lines. The PMTiles extract is our own code (300 lines) because the reference library brings the clients of several cloud providers.
- **Addresses**: Photon needs Java and does not run on a phone. During preparation the server also writes a list with one line per street and its house numbers. The phone builds a full text index with Android's SQLite. The search accepts the beginning of words but no typing errors, unlike Photon.
- **Switching is automatic.** When the server does not answer, or there is no network, the app uses an area that covers the place. It looks for the server every 15 seconds while a screen or the guidance needs it.
- **Privacy**: an area says where someone goes. The server deletes it after the download, or after 24 hours, shows it only to its user, and never logs its limits.
