# Server guide

## Needs

| Region | Disk | Memory while preparing | Memory at rest | Preparation |
|---|---|---|---|---|
| Monaco | 0.9 GB of data | 2 GB allowed by default | about 0.45 GB | under 1 min + download |
| Île-de-France | 2.7 GB of data, 1.1 GB of timetables, more while preparing | 4.5 GB for `prepare`, 1.6 GB for `valhalla`, 3.2 GB for `transit` | about 0.65 GB, 2 GB with public transport | about 5 min + download |

Add 1.1 GB for the image. Measured on a Ryzen 9 5900X with, for Île-de-France, `PREPARE_MEMORY=4g` and `ROUTING_THREADS=8`. A small server takes longer. The address download (1.6 GB, about 17 minutes from its public source) is not counted. France as a whole has not been measured.

The image is built for x86-64 and ARM64; ARM64 has not been tested yet.

## Install

You need Docker with Compose, on any 64-bit x86 Linux machine: a home server, a NAS, a rented server.

1. **Get the files.** Download `docker-compose.yml` and `example.env` from the [latest release](https://github.com/equusMonoPectoralis/equusmap/releases/latest) into an empty folder. Docker downloads the images by itself.

2. **Settings.** `cp example.env .env`, then edit `.env`. The one to change is `PUBLIC_URL`: the address your phone will use, for example `http://192.168.1.20:8080`.

3. **Start.**

   ```sh
   docker compose up -d
   docker compose exec api equusmap pair
   ```

4. **Outside your home**, choose a way in [Reach it from outside](#reach-it-from-outside).

To build the image yourself instead:

```sh
git clone https://github.com/equusMonoPectoralis/equusmap.git && cd equusmap/server
docker build -t equusmonopectoralis/equusmap-server:latest .
```

The containers are named `equusmap-api-1`, `equusmap-photon-1` and so on.

Connect the app with this code. It shows a world map, proposes the regions around you and gives the size of each one. The server then downloads and builds the region you choose, and the app shows the progress. An interrupted download resumes, and a restart does not rebuild anything.

There are 524 regions, from Monaco to whole countries. Only the first person created on the server chooses, because the map is the same for everyone. Change it later in Settings, **Map of the server**: the new map replaces the old one.

To choose without the app, set `REGION` in `.env`. `docker compose run --rm api regions` lists the names. `docker compose logs -f prepare` follows the work.

## Settings

Everything is in `.env`. After a change: `docker compose up -d`.

| Setting | Meaning |
|---|---|
| `PUBLIC_URL` | Address the phone uses. Written in the QR code |
| `EQUUSMAP_PORT`, `EQUUSMAP_BIND` | The only port opened. Use `127.0.0.1` if your proxy runs on the same machine |
| `REGION` | First map of the server: a name from the list, such as `ile-de-france`, or `custom`. Empty: it is chosen in the app. The app can change it later; a new value here wins again |
| `REGION_NAME`, `REGION_PBF_URL`, `REGION_ADDRESSES_URL`, `REGION_OUTLINE_URL` | For `custom`: name shown in the app, OpenStreetMap extract (.osm.pbf), [Photon dump](https://download1.graphhopper.com/public/) of the country (.jsonl.zst), Geofabrik outline (.poly) |
| `SEARCH_LANGUAGES` | Languages of place names |
| `MAP_PLACES` | Places drawn on the map until the phone chooses, separated by commas: `fuel`, `charging`, `parking`, `restaurant`, `cafe`, `bakery`, `supermarket`, `shop`, `hotel`, `atm`, `bank`, `pharmacy`, `hospital`, `toilets`, `transport`, `culture`, `other`, or `all`. Empty or missing: none |
| `DRIVE_PLACES` | The same while driving, with `rest` for the rest areas along the route. Missing: `fuel,charging,parking,rest`. Empty: none |
| `PREPARE_MEMORY`, `PHOTON_MEMORY`, `ROUTING_THREADS` | Memory and processors |
| `SEARCH_ENABLED`, `ROUTING_ENABLED`, `TRANSIT_ENABLED` | `false` turns a service off. See [Services](#services) |
| `TRANSIT_FEEDS` | Addresses of more timetables (GTFS, .zip), separated by spaces |
| `TRANSIT_REFRESH_DAYS` | Days between two searches for newer timetables, from 1 to 14 |
| `HISTORY_ENABLED` | Accept the trips of phones that opted in. Off by default |
| `LOG_LEVEL` | `debug`, `info`, `warn` or `error` |
| `EQUUSMAP_VERSION` | Pin a version to choose when you update |
| `PHOTON_URL`, `VALHALLA_URL`, `TRANSIT_URL` | Advanced. Where `api` finds the other containers. Change one to use an engine you already run |
| `DATA_LOCATION`, `ROUTING_LOCATION`, `PHOTON_LOCATION`, `TRANSIT_LOCATION` | Advanced. Docker volumes, or folders such as `./data`. Create the folders first: `mkdir data && sudo chown 1000:1000 data`. Choose before the first start: changing later starts again from nothing |

## Services

| Container | Work | Setting | When it stops |
|---|---|---|---|
| `api` | The only one the phone talks to; map, places, phones | always on | The app uses its offline areas |
| `prepare` | Downloads and builds the data | always on | Nothing changes, the data gets older |
| `photon` | Address search, by Photon | `SEARCH_ENABLED`, `PHOTON_URL` | No search, except in offline areas |
| `valhalla` | Routes, by Valhalla | `ROUTING_ENABLED`, `VALHALLA_URL` | No new route, except in offline areas |
| `transit` | Public transport, by MOTIS | `TRANSIT_ENABLED`, `TRANSIT_URL` | Public transport is no longer offered |

They all use one image, which holds the official programs unchanged; `SERVICE` in `docker-compose.yml` tells each container its work.

All are on by default, and one that fails never stops the others. Docker starts it again by itself.

- **On (`true`) and not answering**: the app says which service has a problem.
- **Off (`false`)**: the app says this server does not have it. The container stays but does nothing, and its memory is free. Turning the search off also avoids the address download.

To add a service: set it to `true` in `.env`, then `docker compose up -d`. The data it needs is prepared first.

The state of each one is in the settings of the app, and at `/api/v1/health`: `ok`, `preparing`, `down`, `off`, or `none` when no timetable exists for the region.

To use a Photon, Valhalla or MOTIS that you already run, give its address in `PHOTON_URL`, `VALHALLA_URL` or `TRANSIT_URL`. It must hold the data of the same region. The Photon and Valhalla containers of equusMap then do nothing.

## Public transport

The server knows 2,727 open timetables, from the [Mobility Database](https://mobilitydatabase.org). It takes those whose centre is inside your region, and looks for new ones every three days by itself. One container serves every network of the region, wherever it is in the world. Where there are none, the app does not show public transport.

- With `REGION=custom`, the region is the one of `REGION_OUTLINE_URL`. Without it, only `TRANSIT_FEEDS` is used.
- A network larger than your region, such as national trains, is not taken by itself: add its address to `TRANSIT_FEEDS`.
- Networks that ask for an account or a key are not in the list.

`docker compose logs prepare transit` shows what was found.

## Connect a phone

```sh
docker compose exec api equusmap pair
```

In the app, type the address and the code, or scan the QR code. A code works once and expires after 10 minutes: run the command again for each phone.

### One person or several

There are no accounts and no passwords. The code says who the phone belongs to.

| You want to connect | Command |
|---|---|
| Your phone | `docker compose exec api equusmap pair` |
| Your second phone, or your phone again after a reinstall | the same command |
| Someone else | `docker compose exec api equusmap pair --user alice` |
| Another phone of that person | the same command, with the same name |

- Without `--user`, the phone belongs to the person named `me`.
- A new name creates a new person. Write it the same way each time: `alice` and `Alice` are two people.
- Each person has their own saved places and trips. The map of the server is shared, and only the first person created can change it.
- Phones of one person share their places once **Sync saved places** is on, in the settings of each phone. It is off by default. After a reinstall, turn it on again and the places come back.
- Recent searches, settings and offline areas stay on each phone. Trips sent to the server are kept there, but the app does not bring them back.

### See and remove phones

```sh
docker compose exec api equusmap devices   # also in the settings of the app
docker compose exec api equusmap revoke ID
```

## Reach it from outside

Use HTTPS or a VPN. The app refuses plain HTTP to a public address. The server uses one HTTP port and no WebSocket, so any reverse proxy works. Set `PUBLIC_URL=https://maps.example.com`.

### Nginx or SWAG

With SWAG, save this in `nginx/proxy-confs/equusmap.subdomain.conf` and add your usual `ssl` lines. Replace the address by the one of your server.

```nginx
server {
    listen 80;
    server_name maps.example.com;
    location / {
        proxy_pass http://192.168.1.20:8080;
        proxy_set_header Host $host;
        proxy_set_header X-Forwarded-Proto $scheme;
        proxy_buffering off;
    }
}
```

Proxies write their own access logs, which hold search texts and positions. Add `access_log off;` in this block to keep them out.

### Traefik

A file read by the file provider:

```yaml
http:
  routers:
    equusmap:
      rule: Host(`maps.example.com`)
      service: equusmap
  services:
    equusmap:
      loadBalancer:
        servers:
          - url: http://192.168.1.20:8080
```

Add your usual `entryPoints` and `tls` lines.

### No proxy yet

Caddy gets the certificate by itself. Ports 80 and 443 must reach this machine. Put these two files next to `docker-compose.yml`:

`Caddyfile`

```
maps.example.com {
    reverse_proxy api:8080
}
```

`docker-compose.override.yml`, which Docker Compose reads by itself:

```yaml
services:
  caddy:
    image: caddy:2
    restart: unless-stopped
    ports:
      - 80:80
      - 443:443
    volumes:
      - ./Caddyfile:/etc/caddy/Caddyfile:ro
      - caddy:/data

volumes:
  caddy:
```

Then `docker compose up -d`. For a name that exists only at home, add a line `tls internal` in the block of the `Caddyfile`, then install this certificate on the phone (Settings, "CA certificate"):

```sh
docker compose cp caddy:/data/caddy/pki/authorities/local/root.crt equusmap-ca.crt
```

### WireGuard

Any WireGuard server works: give the phone access to the private address of this machine and type it in the app, for example `192.168.1.20:8080`. The app asks you to confirm, because HTTP is not encrypted outside the tunnel.

## Update

```sh
docker compose exec -T api equusmap backup > equusmap-backup.db
docker compose pull
docker compose up -d
```

If `EQUUSMAP_VERSION` names a version in `.env`, change it first. Read the notes of the release: when they say that `docker-compose.yml` has changed, take the new one too. If you build the image yourself, `git pull` and `docker build` replace `docker compose pull`.

To go back, set the previous `EQUUSMAP_VERSION` in `.env`, run `docker compose up -d`, and restore the backup if the app reports errors.

Newer map data, whenever you like:

```sh
docker compose run --rm prepare prepare --update
```

## Back up and restore

The backup holds people, phones, saved places and trips. Keep it private. Map data can always be rebuilt.

```sh
docker compose exec -T api equusmap backup > equusmap-backup.db
```

```sh
docker compose stop api
docker compose run --rm -T api restore < equusmap-backup.db
docker compose start api
```

## Home Assistant

No add-on is needed: Home Assistant can read the server directly. This file warns you when a service stops and shows when to leave for a journey you often make. Put it in `packages/equusmap.yaml` and change the addresses and positions.

```yaml
rest:
  - resource: http://192.168.1.20:8080/api/v1/health
    scan_interval: 60
    sensor:
      - name: equusMap
        unique_id: equusmap_status
        value_template: "{{ value_json.status }}"
        json_attributes_path: "$.services"
        json_attributes: [map, search, routing, transit]
  - resource: http://192.168.1.20:8080/api/v1/transit
    method: POST
    scan_interval: 300
    headers:
      Authorization: !secret equusmap_token
      Content-Type: application/json
    payload: '{"from": {"lat": 48.8566, "lon": 2.3522}, "to": {"lat": 48.8925, "lon": 2.2361}}'
    sensor:
      - name: Next journey
        unique_id: equusmap_next_journey
        device_class: timestamp
        value_template: "{{ (value_json.journeys | first).startTime }}"

automation:
  - alias: equusMap has a problem
    triggers:
      - trigger: state
        entity_id: sensor.equusmap
        to: ["degraded", "unavailable"]
        for: "00:05:00"
    actions:
      - action: persistent_notification.create
        data:
          message: "equusMap: {{ states('sensor.equusmap') }}"
```

`configuration.yaml` must have `homeassistant: {packages: !include_dir_named packages}`. The state alone needs no token. The journey does: create a code with `docker compose exec api equusmap pair`, exchange it, and copy the token to `secrets.yaml` as `equusmap_token: "Bearer TOKEN"`.

```sh
curl http://192.168.1.20:8080/api/v1/pair -H 'Content-Type: application/json' \
  -d '{"code": "CODE", "device_name": "Home Assistant"}'
```

Remove this access at any time with `equusmap devices` and `equusmap revoke`.

## Remove everything

`docker compose down -v` erases the map, people and places of this server.

## Problems

| Symptom | Try |
|---|---|
| The app says the server is preparing | `docker compose logs -f prepare` |
| `prepare` stops without a message | Not enough memory: raise `PREPARE_MEMORY`, or free some |
| The app says a service has stopped | `docker compose ps` shows which one is not healthy, `docker compose logs NAME` tells why |
| No public transport in the app | `docker compose logs prepare transit`. Maybe no open timetable, or not enough memory |
| Address or house number unknown | The addresses are those of OpenStreetMap, unchanged. If one is missing: [add it](https://www.openstreetmap.org). In the app, **Choose on the map** puts the point by hand |
| "preparation failed" with "connection refused" | The site of the maps was away for a moment. The server tries again by itself, first after 30 seconds, then less and less often |

Logs hold the route name, status and duration. Never a search, position or token.
