#!/usr/bin/env python3
"""Generate the light and dark map styles (OpenMapTiles schema).

Usage: python3 server/styles/build.py
Both themes share one layer list, so they can never drift apart.
"""
import json
import pathlib

LIGHT = dict(
    land="#f3f4f1", water="#9fd0ea", wood="#c9e4bf", grass="#d9ecd0", sand="#f5ebcf", urban="#eeefec",
    building="#e3e4e0", building_line="#d3d5d0", motorway="#f4a95f", motorway_case="#d98a3c",
    primary="#fbd987", primary_case="#e2b95f", road="#ffffff", road_case="#d3d6d6", path="#c9c5ba",
    rail="#bcbfc0", border="#a08fae", text="#2b3135", text_soft="#59636a", halo="#ffffff", water_text="#22617f",
)
DARK = dict(
    land="#171c20", water="#0f3146", wood="#1c3023", grass="#1e3226", sand="#2b2821", urban="#1b2125",
    building="#242b30", building_line="#2e373d", motorway="#b87431", motorway_case="#5f3d1c",
    primary="#84693a", primary_case="#493d25", road="#3b454d", road_case="#20272b", path="#414341",
    rail="#454d53", border="#75668a", text="#e8ebec", text_soft="#abb5ba", halo="#171c20", water_text="#86bbd6",
)

REGULAR, BOLD = ["Noto Sans Regular"], ["Noto Sans Bold"]
NAME = ["coalesce", ["get", "name:latin"], ["get", "name"]]


def width(*stops):
    """Exponential line width from zoom/width pairs."""
    return ["interpolate", ["exponential", 1.5], ["zoom"], *stops]


def is_in(*values, field="class"):
    return ["match", ["get", field], list(values), True, False]


def layers(c):
    def fill(id, source, color, flt=None, **extra):
        out = {"id": id, "type": "fill", "source": "map", "source-layer": source, "paint": {"fill-color": color}}
        if flt:
            out["filter"] = flt
        out["paint"].update(extra.pop("paint", {}))
        return out | extra

    def line(id, source, color, w, flt=None, **extra):
        out = {"id": id, "type": "line", "source": "map", "source-layer": source,
               "layout": {"line-cap": "round", "line-join": "round"},
               "paint": {"line-color": color, "line-width": w}}
        if flt:
            out["filter"] = flt
        out["paint"].update(extra.pop("paint", {}))
        return out | extra

    def label(id, source, size, flt=None, color="text", font=REGULAR, field=NAME, layout=None, **extra):
        out = {"id": id, "type": "symbol", "source": "map", "source-layer": source,
               "layout": {"text-field": field, "text-font": font, "text-size": size, "text-max-width": 8} | (layout or {}),
               "paint": {"text-color": c[color], "text-halo-color": c["halo"], "text-halo-width": 1.4}}
        if flt:
            out["filter"] = flt
        return out | extra

    out = [
        {"id": "background", "type": "background", "paint": {"background-color": c["land"]}},
        fill("urban", "landuse", c["urban"], is_in("residential", "suburb", "neighbourhood")),
        fill("wood", "landcover", c["wood"], is_in("wood")),
        fill("grass", "landcover", c["grass"], is_in("grass", "farmland", "wetland"), paint={"fill-opacity": 0.7}),
        fill("sand", "landcover", c["sand"], is_in("sand")),
        fill("park", "park", c["grass"], paint={"fill-opacity": 0.5}),
        fill("water", "water", c["water"], ["!=", ["get", "brunnel"], "tunnel"]),
        line("waterway", "waterway", c["water"], width(8, 0.5, 14, 2, 18, 8), ["!=", ["get", "brunnel"], "tunnel"]),
        fill("building", "building", c["building"], minzoom=14,
             paint={"fill-outline-color": c["building_line"], "fill-opacity": ["interpolate", ["linear"], ["zoom"], 14, 0, 15, 1]}),
        line("rail", "transportation", c["rail"], width(11, 0.5, 18, 3), ["all", is_in("rail", "transit"), ["!=", ["get", "brunnel"], "tunnel"]],
             minzoom=11),
        line("path", "transportation", c["path"], width(15, 0.6, 18, 2.5), is_in("path", "track"), minzoom=15,
             paint={"line-dasharray": [2, 1.5]}),
    ]
    roads = [
        ("service", ("service",), "road", 14, (14, 0.8, 18, 9)),
        ("minor", ("minor", "raceway", "busway"), "road", 12, (12, 0.6, 14, 2.5, 18, 16)),
        ("secondary", ("secondary", "tertiary"), "road", 9, (9, 0.6, 14, 5, 18, 22)),
        ("primary", ("trunk", "primary"), "primary", 7, (7, 0.6, 14, 6, 18, 26)),
        ("motorway", ("motorway",), "motorway", 5, (5, 0.6, 14, 7, 18, 28)),
    ]
    for part, suffix in (("tunnel", "-tunnel"), (None, ""), ("bridge", "-bridge")):
        where = ["==", ["get", "brunnel"], part] if part else ["!", is_in("tunnel", "bridge", field="brunnel")]
        cases, fills = [], []
        for name, classes, key, minzoom, stops in roads:
            flt = ["all", where, is_in(*classes)]
            wide = [v + 1.6 if i % 2 else v for i, v in enumerate(stops)]
            faded = {"line-opacity": 0.35} if part == "tunnel" else {}
            cap = {"line-cap": "butt", "line-join": "round"} if part else {"line-cap": "round", "line-join": "round"}
            cases.append(line(f"road-{name}{suffix}-case", "transportation", c[key + "_case"], width(*wide), flt,
                              minzoom=minzoom, paint=faded, layout=cap))
            fills.append(line(f"road-{name}{suffix}", "transportation", c[key], width(*stops), flt,
                              minzoom=minzoom, paint=faded, layout=cap))
        out += cases + fills
    # Hidden until the phone asks for it.
    height = ["coalesce", ["get", "render_height"], 5]
    out.append({
        "id": "building-3d", "type": "fill-extrusion", "source": "map", "source-layer": "building", "minzoom": 15,
        "layout": {"visibility": "none"},
        "paint": {"fill-extrusion-color": c["building"], "fill-extrusion-opacity": 0.85, "fill-extrusion-height": height,
                  "fill-extrusion-base": ["coalesce", ["get", "render_min_height"], 0]},
    })
    along = {"symbol-placement": "line", "text-rotation-alignment": "map"}
    out += [
        line("border", "boundary", c["border"], width(3, 0.6, 12, 2),
             ["all", ["<=", ["get", "admin_level"], 4], ["!=", ["get", "maritime"], 1]],
             paint={"line-dasharray": [3, 2]}),
        label("water-name", "water_name", 13, color="water_text"),
        label("house-number", "housenumber", 10, color="text_soft", field=["get", "housenumber"], minzoom=17),
        label("road-name", "transportation_name", ["interpolate", ["linear"], ["zoom"], 13, 10, 18, 14],
              layout=along, minzoom=13),
        label("poi", "poi", 11, ["<=", ["get", "rank"], 20], color="text_soft", minzoom=16),
        label("place-small", "place", ["interpolate", ["linear"], ["zoom"], 11, 11, 16, 15],
              is_in("village", "hamlet", "suburb", "quarter", "neighbourhood"), color="text_soft", minzoom=11),
        label("place-town", "place", ["interpolate", ["linear"], ["zoom"], 7, 11, 14, 18], is_in("town"), minzoom=7),
        label("place-city", "place", ["interpolate", ["linear"], ["zoom"], 4, 12, 12, 22], is_in("city"), font=BOLD),
        label("place-country", "place", 14, is_in("country"), font=BOLD, maxzoom=7),
    ]
    return out


def style(name, colors):
    return {
        "version": 8,
        "name": f"equusMap {name}",
        "glyphs": "{base}/map/fonts/{fontstack}/{range}.pbf",
        "sources": {"map": {
            "type": "vector",
            "url": "pmtiles://{base}/map/region.pmtiles",
            "attribution": '<a href="https://openmaptiles.org/">© OpenMapTiles</a> '
                           '<a href="https://www.openstreetmap.org/copyright">© OpenStreetMap contributors</a>',
        }},
        "layers": layers(colors),
    }


if __name__ == "__main__":
    target = pathlib.Path(__file__).resolve().parent.parent / "internal/api/styles"
    target.mkdir(parents=True, exist_ok=True)
    for name, colors in (("light", LIGHT), ("dark", DARK)):
        text = json.dumps(style(name, colors), ensure_ascii=False, indent=1)
        (target / f"{name}.json").write_text(text + "\n", encoding="utf-8")
