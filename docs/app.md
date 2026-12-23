# App guide

Android 10 or later. No Google Play Services needed.

## Connect

Type the address and port of your server, then the pairing code, or scan the QR code. HTTPS is used by default. Plain HTTP is accepted only for a home or VPN address, after a warning. The address can be changed later in the settings without pairing again.

## Use

- **Search** at the top. Long press the map for any other point.
- **Directions** shows the fastest route and its alternatives. Tap one on the map or in the list.
- **Start** guides you, also with the screen off. The voice is the one installed on the phone; if there is no offline voice, the app says so and guides on screen.
- **Links** `geo:` from other apps open here.

A new route is computed only when you stay more than 40 m from the route for 8 seconds, and at most every 15 seconds. Coming back cancels it. If the server does not answer, the old route stays and the app tries again.

## What stays where

| Data | Where |
|---|---|
| Recent searches | On the phone. Can be turned off |
| Saved places | On the phone. On your server only if you turn sync on |
| Trips | Nowhere, unless you turn the history on. Destination, time and distance; never the way you took. A second switch copies them to your server |
| Your position | Sent to your server when you search or ask for a route. Not stored there |
| Server token | On the phone, encrypted by Android's keystore |

Settings can erase the phone's data or the server's. Android backups do not include the app.

## Limits of 0.1

Car only, English only, no offline map, no traffic, no speed limits.
