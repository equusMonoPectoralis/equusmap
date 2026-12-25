<p align="center"><img src="docs/images/logo.svg" alt="" width="120"></p>
<h1 align="center">equusMap</h1>
<p align="center">Maps and navigation for Android, with a server you run yourself.</p>
<p align="center">
<a href="https://github.com/equusMonoPectoralis/equusmap/actions/workflows/ci.yml"><img src="https://github.com/equusMonoPectoralis/equusmap/actions/workflows/ci.yml/badge.svg?branch=main" alt="CI"></a>
<a href="LICENSE"><img src="https://img.shields.io/badge/licence-GPL--3.0-1F6A52" alt="Licence GPL-3.0"></a>
</p>

> **Young project.** Do not rely on it as your only way to find your route.

| Map | Place | Route | Public transport | Navigation | Layers |
|---|---|---|---|---|---|
| ![Map](docs/images/map.webp) | ![Place](docs/images/place.webp) | ![Route](docs/images/route.webp) | ![Public transport](docs/images/transit.webp) | ![Navigation](docs/images/navigation.webp) | ![Map layers](docs/images/layers.webp) |

Your phone talks to your server and to nothing else. No Google Play Services, no account, no key, no telemetry.

## Start a server

You need Docker with Compose and a 64-bit x86 machine. Download `docker-compose.yml` and `example.env` from the [latest release](https://github.com/equusMonoPectoralis/equusmap/releases/latest) into an empty folder, then:

```sh
mv example.env .env
docker compose up -d
docker compose exec api equusmap pair
```

The last command shows a QR code and a pairing code for the app. The app then asks which part of the world you need, and the server prepares it.

Each code connects one phone. Run the command again for your other phones, and add `--user alice` for another person, who gets their own places: see [One person or several](docs/server.md#one-person-or-several).

Then read the [server guide](docs/server.md): sizes, HTTPS, Nginx, SWAG, Traefik, updates, backups.

## Install the app

Take the APK from the [latest release](https://github.com/equusMonoPectoralis/equusmap/releases/latest): `arm64-v8a` suits almost every phone. [Obtainium](https://obtainium.imranr.dev) can follow this page and tell you about updates. Android 10 or later.

### Build it yourself

You need JDK 25 and the Android SDK (platform 37.1).

```sh
cd android && ./gradlew assembleDebug
```

The file is `app/build/outputs/apk/debug/app-debug.apk`. See the [app guide](docs/app.md).

## Features

| | Now | Later |
|---|---|---|
| Vector map, light and dark | yes | |
| Address and place search, by kind, nearby and along a route | yes | |
| Stops on the way | yes | |
| Cycle paths, distance measure, area reachable within a time | yes | |
| Routes by car, bicycle and on foot, alternatives, guidance with voice | yes | |
| New route only after 8 s more than 40 m away | yes | |
| Saved places, optional sync, export and import | yes | |
| Trip history, off by default | yes | |
| Offline areas: map, search, routes, guidance | yes | |
| English, French; Kabyle (first version) | yes | |
| Each service can be turned off, and one that fails does not stop the others | yes | |
| [Home Assistant](docs/server.md#home-assistant), without add-on | yes | |
| Public transport, where timetables are open | yes | |

## How it works

![How it works: the app talks to the api container, which asks the others on a private network](docs/images/architecture.svg)

More in [Architecture](docs/ARCHITECTURE.md), the [API description](docs/openapi.yaml) and the [decisions](docs/adr).

## Contribute

See [CONTRIBUTING.md](CONTRIBUTING.md). Report a vulnerability as explained in [SECURITY.md](SECURITY.md).

## Licence

[GPL-3.0](LICENSE). Map data © [OpenStreetMap contributors](https://www.openstreetmap.org/copyright), ODbL. Other components: [NOTICE](NOTICE).
