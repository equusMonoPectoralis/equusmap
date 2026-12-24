#!/usr/bin/env python3
"""Builds feeds.json: every public transport network with open timetables, from the Mobility Database.

Run by hand, about twice a year. The timetables themselves are downloaded by each server."""
import csv, io, json, pathlib, urllib.request

SOURCE = "https://files.mobilitydatabase.org/feeds_v2.csv"
# Networks already inside another feed: each train would be proposed twice.
TWICE = {"tdg-80921", "tdg-67595"}  # older name of Île-de-France Mobilités, Transilien

request = urllib.request.Request(SOURCE, headers={"User-Agent": "equusmap-dev"})
rows = csv.DictReader(io.TextIOWrapper(urllib.request.urlopen(request, timeout=60), "utf-8"))
feeds = []
for r in rows:
    if r["data_type"] != "gtfs" or r["status"] != "active" or r["urls.authentication_type"] not in ("", "0") or r["id"] in TWICE:
        continue
    url = r["urls.latest"] or r["urls.direct_download"]
    try:
        south, north, west, east = (float(r["location.bounding_box." + k]) for k in ("minimum_latitude", "maximum_latitude", "minimum_longitude", "maximum_longitude"))
    except ValueError:
        continue
    if not url.startswith("https://") or "token=" in url or (south, west) == (0, 0):
        continue
    feeds.append({"id": r["id"], "name": r["provider"].strip(), "url": url, "license": r["urls.license"], "centre": [round((west + east) / 2, 4), round((south + north) / 2, 4)]})
feeds.sort(key=lambda f: f["id"])
text = ",\n".join(json.dumps(f, ensure_ascii=False, separators=(",", ":")) for f in feeds)
(pathlib.Path(__file__).parent / "feeds.json").write_text(f"[\n{text}\n]\n", encoding="utf-8")
print(len(feeds), "networks")
