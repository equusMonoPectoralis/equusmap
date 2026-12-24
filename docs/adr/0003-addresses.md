# 3. Addresses for a small region

Date: 2026-12-23. Status: accepted.

Ready-made Photon data exists per country only: 1.6 GB for France and Monaco. Building it from OpenStreetMap with Nominatim needs PostgreSQL and far more time and disk.

We download the country file and keep the places inside the Geofabrik outline of the region. The download is large even for Monaco, but the index stays small. Any region can be used with `REGION=custom`.

## Addition, 2026-12-24: French house numbers

OpenStreetMap lacks many French house numbers. For a region that touches France, the server also reads the files of its departments from the **Base Adresse Nationale** (Licence Ouverte 2.0) and adds the addresses that the first file does not have. `departments.json` holds points inside each department, so that only the useful files are downloaded, about 10 MB each. If they cannot be read, the search is built without them and completed at the next preparation.

Other countries have similar files, each in its own format; they can be added in the same way when someone needs them. Everywhere, a point can be chosen on the map.
