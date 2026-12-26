# 8. Android Auto

Date: 2026-12-24. Status: accepted.

## Decision

- **Android for Cars App Library** (`androidx.car.app`, Apache-2.0), navigation category. It talks to the car system already on the phone and brings no Google Play Services into the app.
- **Same map, same guidance.** The car gives a surface. A virtual display on this surface holds the Compose map of the phone. The guidance belongs to the application, so it can start on one screen and go on with the other.
- **Car API level 7**, for lists beside the map without deprecated templates. An up-to-date Android Auto has it.
- **Only known car systems** may connect to a release build (list of the library). Debug builds accept test tools.
- **Tests** run in the official Android Automotive emulator, through an activity that exists only in debug builds.

## Consequences

- Corrected on 2026-12-26: in a real car, Android Auto only shows apps of the Car App Library that come from a trusted store, such as Google Play. "Unknown sources" does not apply to them ([Google](https://developer.android.com/training/cars/testing)). An APK from GitHub or F-Droid is therefore not shown.
- Cars with Android built in (Android Automotive) are not a target: they install from Google Play only.
