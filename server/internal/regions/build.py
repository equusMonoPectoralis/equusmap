#!/usr/bin/env python3
"""Builds regions.json: every region that can be prepared, with its sources, sizes and simplified outline.

Run by hand, about twice a year. Sources: Geofabrik (extracts) and GraphHopper (address dumps)."""
import concurrent.futures as cf, json, pathlib, re, urllib.request

HERE = pathlib.Path(__file__).parent
DUMPS = "https://download1.graphhopper.com/public/"
INDEX = "https://download.geofabrik.de/index-v1.json"


def fetch(url, method="GET"):
    return urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": "equusmap-dev"}, method=method), timeout=60)


def size(url):
    return int(fetch(url, "HEAD").headers["Content-Length"])


def dumps():
    """Country code -> address dump and its size."""
    row = re.compile(r'<td><a href="' + re.escape(DUMPS) + r'([^"]+)index\.html">[^<]*</a></td>\s*<td[^>]*>[^<]*</td>\s*<td>([^<]*)</td>')
    out = {}
    for continent in ("africa", "asia", "australia-oceania", "europe", "north-america", "south-america"):
        for path, codes in row.findall(fetch(f"{DUMPS}{continent}/index.html").read().decode()):
            page = fetch(f"{DUMPS}{path}index.html").read().decode()
            files = re.findall(r'href="(photon-dump-[^"/]+-1\.0-latest\.jsonl\.zst)"', page)
            if files:
                url = DUMPS + path + files[0]
                entry = (url, size(url))
                out.update({c.strip(): entry for c in codes.split(",")})
    return out


def simplify(ring, tolerance):
    """Douglas-Peucker, without recursion."""
    keep, stack = {0, len(ring) - 1}, [(0, len(ring) - 1)]
    while stack:
        a, b = stack.pop()
        (ax, ay), (bx, by) = ring[a], ring[b]
        dx, dy, best, at = bx - ax, by - ay, tolerance, None
        length = (dx * dx + dy * dy) ** 0.5
        for i in range(a + 1, b):
            x, y = ring[i][0] - ax, ring[i][1] - ay
            d = abs(dx * y - dy * x) / length if length else (x * x + y * y) ** 0.5
            if d > best:
                best, at = d, i
        if at:
            keep.add(at)
            stack += [(a, at), (at, b)]
    return [ring[i] for i in sorted(keep)]


def outline(geometry):
    polygons = geometry["coordinates"] if geometry["type"] == "MultiPolygon" else [geometry["coordinates"]]
    rings = []
    for polygon in polygons:
        ring = [p[:2] for p in polygon[0]]
        extent = max(max(p[i] for p in ring) - min(p[i] for p in ring) for i in (0, 1))
        half = len(ring) // 2  # a closed ring has no length between its ends: cut it in two
        tolerance = min(0.05, extent / 40)
        short = simplify(ring[: half + 1], tolerance)[:-1] + simplify(ring[half:], tolerance)
        rings.append([[round(x, 3), round(y, 3)] for x, y in short])
    return rings


def main():
    addresses = dumps()
    features = {f["properties"]["id"]: f for f in json.load(fetch(INDEX))["features"]}

    def codes(props):
        while props:
            if props.get("iso3166-1:alpha2"):
                return props["iso3166-1:alpha2"]
            props = features[props["parent"]]["properties"] if props.get("parent") in features else None
        return []

    def entry(f):
        p = f["properties"]
        found = {addresses.get(c) for c in codes(p)}
        if len(found) != 1 or None in found or "pbf" not in p["urls"]:
            return p["id"], None
        url, bytes_ = found.pop()
        parent = p.get("parent")
        return p["id"], {
            "id": p["id"], "name": re.sub(r"<.*?>", " ", p["name"]).strip(), "parent": parent, "codes": codes(p),
            "pbf": p["urls"]["pbf"], "outline": p["urls"]["poly"], "addresses": url,
            "pbf_bytes": size(p["urls"]["pbf"]), "addresses_bytes": bytes_, "shape": outline(f["geometry"]),
        }

    with cf.ThreadPoolExecutor(3) as pool:
        done = dict(pool.map(entry, features.values()))
    regions = sorted((r for r in done.values() if r), key=lambda r: r["id"])
    names = {i: f["properties"]["name"] for i, f in features.items()}
    for r in regions:
        r["parent"] = names.get(r["parent"], "")
    text = ",\n".join(json.dumps(r, ensure_ascii=False, separators=(",", ":")) for r in regions)
    (HERE / "regions.json").write_text(f"[\n{text}\n]\n", encoding="utf-8")
    print(len(regions), "regions; left out:", sorted(i for i, r in done.items() if not r))


main()
