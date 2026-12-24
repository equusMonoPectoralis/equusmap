#!/usr/bin/env python3
"""Writes departments.json: for each French department, points inside it.

The server uses them to know which address files a region needs.
Source: administrative outlines of IGN and INSEE, Licence Ouverte, simplified by france-geojson.
"""
import json, os, urllib.request

URL = "https://raw.githubusercontent.com/gregoiredavid/france-geojson/master/departements-avec-outre-mer.geojson"
STEP = 0.1  # degrees


def inside(rings, x, y):
    hit = False
    for ring in rings:
        for (x1, y1), (x2, y2) in zip(ring, ring[1:]):
            if (y1 > y) != (y2 > y) and x < (x2 - x1) * (y - y1) / (y2 - y1) + x1:
                hit = not hit
    return hit


out = {}
for f in json.load(urllib.request.urlopen(URL))["features"]:
    g = f["geometry"]
    polygons = [g["coordinates"]] if g["type"] == "Polygon" else g["coordinates"]
    rings = [r for p in polygons for r in p]
    xs, ys = [c[0] for r in rings for c in r], [c[1] for r in rings for c in r]
    step, points = STEP, []
    while not points:  # small departments need a finer grid
        points = [
            [round(i * step, 3), round(j * step, 3)]
            for i in range(int(min(xs) / step) - 1, int(max(xs) / step) + 2)
            for j in range(int(min(ys) / step) - 1, int(max(ys) / step) + 2)
            if inside(rings, i * step, j * step)
        ]
        step /= 2
        if len(points) < 4:
            points = []
    out[f["properties"]["code"]] = points
with open(os.path.join(os.path.dirname(__file__), "departments.json"), "w") as f:
    json.dump(dict(sorted(out.items())), f, separators=(",", ":"))
print(len(out), "departments,", sum(map(len, out.values())), "points")
