# equusMap server

Self-hosted maps, address search and car navigation for the equusMap Android app. One port, no account, no third party while you use it.

**Young project.** Source, issues and full guide: https://github.com/equusMonoPectoralis/equusmap

## Start

Download `docker-compose.yml` and `example.env` from the [latest release](https://github.com/equusMonoPectoralis/equusmap/releases) into an empty folder, then:

```sh
cp example.env .env
docker compose up -d
docker compose exec api equusmap pair
```

The default region is Monaco. Set `REGION=ile-de-france` in `.env` for the Paris area. This image alone is not enough: the compose file also starts Valhalla for routes.

## Tags

`0.1.0` never changes, `0.1` follows fixes, `latest` is the newest release. Platforms: `linux/amd64`, `linux/arm64`.

Licence GPL-3.0. Map data © OpenStreetMap contributors, ODbL.
