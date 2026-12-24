# 0013 - Smaller APK files

Status: accepted, 2026-12-24

## Decision

- **Native libraries are compressed in the APK** (`useLegacyPackaging`). The map, guidance and routing engines are most of the size. Android then unpacks them at the installation.
- **The keep rules of `valhalla-mobile` are ignored**: they keep whole libraries that the app does not call. Our own rules keep what its native code looks for.
- Only the three languages of the app are kept.

## Consequences

| File | 0.2.0 | 0.3.0 |
|---|---|---|
| arm64 | 30.2 MB | 15.0 MB |
| armv7 | 24.7 MB | 14.1 MB |
| x86_64 | 31.3 MB | 15.2 MB |
| universal | 70.8 MB | 29.9 MB |

The download is half as large. Once installed, the phone holds the file and the unpacked libraries: a little more than before for the single-processor files, less for the universal one. An update of `valhalla-mobile` must be tried with a route without the server in a release build: a missing rule only shows there.
