# Design

Calm map, loud manoeuvre: the map stays quiet and the next action is always the strongest element on screen. Material 3, stable components only.

## Colours

Android 12 and later use the phone's dynamic colours. Otherwise:

| Token | Light | Dark | Use |
|---|---|---|---|
| primary | #1F6A52 | #8CD5B7 | Main actions |
| onPrimary | #FFFFFF | #003828 | Text on primary |
| secondary | #8A5019 | #FFB77C | Favorites |
| surface | #F8FAF6 | #111412 | Sheets, bars |
| onSurface | #191C1A | #E1E3DF | Text |
| route | #1A73C7 | #7DB7F5 | Selected route; never dynamic |
| guidance | #0F5C45 | #0F5C45 | Next manoeuvre, white text; never dynamic |
| routeAlternative | #7D8B96 | #64717B | Other routes |
| error | #BA1A1A | #FFB4AB | Errors |

Map colours live in `server/styles/build.py`.

## Type, space, shape

- System font. Manoeuvre distance 40 sp bold, street 24 sp, title 22 sp, body 16 sp, label 14 sp. All sizes follow the user's font scale.
- Spacing steps: 4, 8, 12, 16, 24, 32 dp. Touch targets: 48 dp at least, 64 dp while driving.
- Corners: 12 dp cards, 28 dp search bar and sheets.

## Layout

- The map fills the screen. The search bar floats at the top, with the layers button below it on the right. Home, work, places and directions are in a dock at the bottom, near the thumb, with the position button above it.
- While a route is shown, its start and destination take the place of the search bar.
- The layers button opens a panel: map colours, shops and places, buildings in 3D.
- Sheets have three heights: summary, half, full. From 840 dp wide, they become a side panel.
- Navigation shows the manoeuvre on top (left in landscape), arrival time and distance at the bottom, and only three buttons: mute, overview, stop.

## Drawings

- The logo is a horseshoe around a navigation arrow. The position is a blue dot on the map, and an arrow while driving.
- A place is an orange pin; the destination of a route is the same pin with a chequered flag.
- All other icons are Material Symbols, rounded.
- Arrows of the guidance are thick, on a lighter square, to be read at a glance; the turn that follows closely is announced below.
- Orange triangle: one part fails and the rest works. Red: nothing works. What is turned off is grey and is not a problem.
- White drawings on coloured discs, on every screen. A thing keeps its colour: home and car blue, work and walking amber, bicycle and routes green, public transport and saved places purple, destination and breakdown red, off grey.

## Connection

- Loss of the server: red notice on the map with what still works and a retry button, red dot on the settings button. Its return shows a green tick for 4 seconds.
- Each problem has its own drawing and sentence. The state of the server is never told by colour alone.

## Motion and states

- 200 to 300 ms, standard Material easing. No motion when the system asks for reduced animations.
- Loading, empty, error and offline each have a drawing, one sentence and one action.
