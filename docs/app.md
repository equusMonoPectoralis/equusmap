# App guide

Android 10 or later. No Google Play Services needed.

## Connect

Type the address and port of your server, then the pairing code, or scan the QR code. HTTPS is used by default. Plain HTTP is accepted only for a home or VPN address, after a warning. The address can be changed later in the settings without pairing again.

Each phone needs its own code. How to share a server between several people, and how to find your places again after a reinstall: [One person or several](server.md#one-person-or-several).

If the server has no map yet, the app shows the world. Choose a region by touching it, by searching its name, or from your position; touching again goes from a region to its country. You can close the app while the server works. The map opens as soon as it is drawn; addresses and routes follow.

## Use

- **Search** at the top. If a house number is missing, or if the app may not know your position, **Choose on the map** puts the point by hand; the name you typed is kept. Long press the map for any other point.
- **Directions** shows the fastest route and its alternatives. Tap one on the map or in the list. Car, public transport, bicycle and on foot are compared, each with its time; the app remembers your last choice.
- **Public transport** appears when your server has the timetables of your region. Each journey shows its lines in their colours, the walks, the changes and the stops. Tap the time to choose a day and turn the wheels, to leave or to arrive, up to 6 days ahead. These are planned times: delays and strikes are not known, and there is no guidance during the journey.
- **Connected phones**, in the settings, lists the phones that have access to your server. Remove one that is lost or sold.
- **Start** guides you, also with the screen off. The voice is the one installed on the phone; if there is no offline voice, the app says so and guides on screen.
- **Language**, in the settings: English, French, Kabyle, or the one of the phone. Kabyle is a first version, to be read again by speakers; the voice and the driving instructions are in French, because no voice exists. Corrections are welcome in `android/app/src/main/res/values-kab/strings.xml`.
- **Services**: a green tick on the server means that everything works, an orange triangle that a part has stopped, red that nothing answers. Open the line to see each part. If one stops, the map says so and the rest goes on. If your server does not have it, the app says so and links to the guide.
- **Links** `geo:` from other apps open here.

During the guidance, the way already travelled turns grey. By car, two buttons look for fuel and for charging; the magnifying glass looks for these, a rest area, food and more, on what is left of the route, with the time each place adds. One touch makes it a stop; the cross beside a stop removes it. This needs the server.

A new route is computed only when you stay more than 40 m from the route for 8 seconds, and at most every 15 seconds. Coming back cancels it. If the server does not answer, the old route stays and the app tries again.

## Android Auto

The car shows your saved and recent places, the search, the routes and the guidance, on the same map as the phone. During the guidance, the magnifying glass adds a stop on the way. Connect the phone to your server first; it can then stay in your pocket.

**A real car only shows equusMap if it was installed from a store that Android Auto trusts, such as Google Play.** This is a [rule of Google](https://developer.android.com/training/cars/testing). The "Unknown sources" option of Android Auto lifts it for music and messaging apps, not for navigation apps. That is why a music app installed from an APK appears in the car and equusMap does not. equusMap is not on Google Play yet, so for now the guidance runs on the phone.

## Offline maps

Settings, then **Offline maps**, then **Add an area**. The frame shows what is kept, with its size. You can also keep the whole region of your server.

When your server does not answer, the app says "Offline" and uses these areas by itself: map, search, routes, guidance and rerouting. It goes back to the server when it answers again. Kinds of places, such as "pharmacy", work too if the server prepared its addresses with version 0.3.0 or later: it does so at its next update of the data; download the area again after that. Without the server, the search needs the right spelling, and a route must start and end inside the same area. Public transport needs the server.

A download goes on in the background and can be resumed. "Tap to update" appears when your server has newer data.

## What stays where

| Data | Where |
|---|---|
| Recent searches | On the phone. Can be turned off |
| Saved places | On the phone. On your server only if you turn sync on |
| Trips | Nowhere, unless you turn the history on. Destination, time and distance; never the way you took. A second switch copies them to your server |
| Your position | Sent to your server when you search or ask for a route. Not stored there |
| Offline areas | On the phone. The server deletes its copy after the download, or after 24 hours |
| Server token | On the phone, encrypted by Android's keystore |

Settings can erase the phone's data or the server's. Android backups do not include the app.

## Limits

No traffic, no speed limits. Public transport without live delays.
