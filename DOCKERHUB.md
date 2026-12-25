# equusMap server

Self-hosted maps, address search, routes and public transport for the [equusMap Android app](https://github.com/equusMonoPectoralis/equusmap/releases/latest). One port, no account, no third party while you use it.

**Young project.** Do not rely on it as your only way to find your route.

## Start

You need Docker with Compose, 4 GB of memory for a small region and more for a large one ([sizes](https://github.com/equusMonoPectoralis/equusmap/blob/main/docs/server.md#needs)).

Download `docker-compose.yml` and `example.env` from the [latest release](https://github.com/equusMonoPectoralis/equusmap/releases/latest) into an empty folder, then:

```sh
mv example.env .env
# edit .env: PUBLIC_URL is the address your phone will use, such as http://192.168.1.20:8080
docker compose up -d
docker compose exec api equusmap pair
```

Type the address and the code in the app, or scan the QR code. The app then asks which part of the world you need, and the server prepares it.

Each code connects one phone. For your other phones, run the same `pair` command again. For another person, add a name: `equusmap pair --user alice`. They get their own places and trips.

## What runs

The compose file starts five containers from this one image, on a private network, and opens one port. The variable `SERVICE` tells each one its work.

| `SERVICE` | Work | Program |
|---|---|---|
| `api` | The only one the phone talks to | equusMap |
| `prepare` | Downloads and builds the data | equusMap, Planetiler |
| `photon` | Address search | Photon |
| `valhalla` | Routes | Valhalla |
| `transit` | Public transport | MOTIS |

## Main settings, in `.env`

| Setting | Default | Meaning |
|---|---|---|
| `PUBLIC_URL` | | Address the phone uses |
| `EQUUSMAP_PORT` | `8080` | The only open port |
| `REGION` | | Empty: chosen in the app |
| `SEARCH_ENABLED`, `ROUTING_ENABLED`, `TRANSIT_ENABLED` | `true` | `false` turns a service off |
| `PREPARE_MEMORY` | `2g` | More for a large region |
| `EQUUSMAP_VERSION` | the release | Pin a version to choose when you update |

[Full guide](https://github.com/equusMonoPectoralis/equusmap/blob/main/docs/server.md): every setting, Nginx, SWAG, Traefik, HTTPS, updates, backups, Home Assistant.

## Tags

`0.3.0` never changes, `0.3` follows fixes, `latest` is the newest release. Platforms: `linux/amd64`, `linux/arm64`; ARM64 has not been tried on a real machine.

## Licence

GPL-3.0. Source and issues: https://github.com/equusMonoPectoralis/equusmap. Map data © OpenStreetMap contributors, ODbL. The image holds Valhalla, MOTIS, Photon and Planetiler, unchanged, under their own licences (MIT and Apache-2.0).
