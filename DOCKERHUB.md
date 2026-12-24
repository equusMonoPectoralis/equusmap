# equusMap server

Self-hosted maps, address search, routes and public transport for the equusMap Android app. One port, no account, no third party while you use it.

**Young project.** Source, issues and full guide: https://github.com/equusMonoPectoralis/equusmap

## Start

Download `docker-compose.yml` and `example.env` from the [latest release](https://github.com/equusMonoPectoralis/equusmap/releases) into an empty folder, then:

```sh
cp example.env .env
docker compose up -d
docker compose exec api equusmap pair
```

The app then asks which part of the world you need, and the server prepares it. This image alone is not enough: the compose file also starts Valhalla for routes and MOTIS for public transport.

## Tags

`0.2.0` never changes, `0.2` follows fixes, `latest` is the newest release. Platforms: `linux/amd64`, `linux/arm64`.

Licence GPL-3.0. Map data © OpenStreetMap contributors, ODbL.
