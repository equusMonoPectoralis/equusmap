# 3. Addresses for a small region

Date: 2026-12-23. Status: accepted.

Ready-made Photon data exists per country only: 1.6 GB for France and Monaco. Building it from OpenStreetMap with Nominatim needs PostgreSQL and far more time and disk.

We download the country file and keep the places inside the Geofabrik outline of the region. The download is large even for Monaco, but the index stays small. Any region can be used with `REGION=custom`.

## Addition, 2026-12-24: no other source

OpenStreetMap lacks some house numbers. Adding the national address file of France was built, then removed before any release: every country would need its own case, and the server would no longer show the open data as it is. A missing address is added to OpenStreetMap, where everyone gets it. In the app, a point can be chosen on the map.
