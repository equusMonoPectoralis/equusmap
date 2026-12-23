# 3. Addresses for a small region

Date: 2026-12-23. Status: accepted.

Ready-made Photon data exists per country only: 1.6 GB for France and Monaco. Building it from OpenStreetMap with Nominatim needs PostgreSQL and far more time and disk.

We download the country file and keep the places inside the Geofabrik outline of the region. The download is large even for Monaco, but the index stays small. Any region can be used with `REGION=custom`.
