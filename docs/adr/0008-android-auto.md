# 8. Android Auto

Date: 2026-12-24. Status: accepted.

## Decision

- **Android for Cars App Library** (`androidx.car.app`, Apache-2.0), navigation category. It talks to the car system already on the phone and brings no Google Play Services into the app.
- **Same map, same guidance.** The car gives a surface. A virtual display on this surface holds the Compose map of the phone. The guidance belongs to the application, so it can start on one screen and go on with the other.
- **Car API level 7**, for lists beside the map without deprecated templates. An up-to-date Android Auto has it.
- **Only known car systems** may connect to a release build (list of the library). Debug builds accept test tools.
- **Tests** run in the official Android Automotive emulator, through an activity that exists only in debug builds.

## Consequences

- Outside Google Play, each user must allow "Unknown sources" in Android Auto. This is a rule of Android Auto; the app cannot avoid it.
- Cars with Android built in (Android Automotive) are not a target: they install from Google Play only.
