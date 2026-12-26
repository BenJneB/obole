"""Construit android/app/src/main/assets/world_map.json : carte du monde de l'écran Stats.

Entrées (sur le PC, aucune requête Numista) :
- frontières Natural Earth 1:50m (domaine public), ne_50m_admin_0_countries.geojson :
  https://github.com/nvkelso/natural-earth-vector/blob/master/geojson/ne_50m_admin_0_countries.geojson
- liste des émetteurs Numista (GET /issuers?lang=en) déjà en cache dans data/cache/numista.

Sortie :
- countries : pays projetés (Miller) sur une grille entière de WIDTH unités de large, contours simplifiés
  (Douglas-Peucker). Chaque pays : code (ISO 3166-1 alpha-2, sinon ADM0_A3), nom français, anneaux
  (x, y à plat) ; « dot » : centre d'un pays trop petit pour être vu (Vatican, Monaco…), dessiné en point.
- issuers : code émetteur Numista -> code pays, en remontant les parents jusqu'à un pays de la carte (même
  Wikidata ou même nom) : RFA -> DE, URSS -> RU, provinces et villes -> leur pays.
- names : nom de pays en minuscules (français, anglais) -> code, pour les fiches saisies à la main.

Usage : python scripts/build_world_map.py <ne_50m_admin_0_countries.geojson> [cache_dir]
"""

from __future__ import annotations

import json
import math
import sys
import unicodedata
from pathlib import Path

REPO = Path(__file__).resolve().parents[1]
OUT = REPO / "android/app/src/main/assets/world_map.json"
DEFAULT_CACHE = REPO / "data/cache/numista"

WIDTH = 3000  # unités de la grille ; hauteur ~ WIDTH / 2.07
TOLERANCE = 1.2  # unités : écart maximal des contours simplifiés
DOT_SIZE = 6  # pays dont l'emprise est plus petite : point
MARGIN = 45  # unités de vide à gauche, à droite et en bas
TOP_MARGIN = 45
NORTH = 84  # latitude du haut de la carte (cap Morris Jesup, Groenland : 83,6°)
SKIP = {"AQ"}  # Antarctique

# États disparus sans pays actuel dans la hiérarchie Numista : rattachés à celui qui couvre l'essentiel de
# leur territoire (comme ancienne_urss -> RU, qui l'est déjà par Numista). Les sous-émetteurs suivent leur
# parent.
OVERRIDES = {
    "yugoslavia_section": "RS",
    "tchecoslovaquie_section": "CZ",
    "bohemia_section": "CZ",
    "congo_belge_rwanda_urundi_section": "CD",
    "middle_congo": "CG",
    "indochine": "VN",
    "aof": "SN",
    "aef": "CG",
    "afrique_de_l_est": "KE",
    "afrique_orientale_allemande": "TZ",
    "italian_east_africa": "ET",
    "rhodesie_et_nyassaland": "ZW",
    "ottoman": "TR",
    "papal_states_section": "VA",
}


def miller(lon: float, lat: float) -> tuple[float, float]:
    """Projection cylindrique de Miller, degrés -> unités sans dimension. Le nord garde sa forme habituelle
    (Equal Earth aplatissait l'Arctique contre une ligne de pôle et donnait l'impression d'une carte
    coupée)."""
    return math.radians(lon), 1.25 * math.log(math.tan(math.pi / 4 + 0.4 * math.radians(lat)))


X_MAX = miller(180, 0)[0]
Y_MAX = miller(0, NORTH)[1]
SCALE = WIDTH / (2 * X_MAX)


def project(lon: float, lat: float) -> tuple[float, float]:
    x, y = miller(lon, min(lat, NORTH))
    return (x + X_MAX) * SCALE + MARGIN, (Y_MAX - y) * SCALE + TOP_MARGIN


def simplify(points: list[tuple[float, float]], tolerance: float) -> list[tuple[float, float]]:
    """Douglas-Peucker itératif."""
    if len(points) < 3:
        return points
    keep = [False] * len(points)
    keep[0] = keep[-1] = True
    stack = [(0, len(points) - 1)]
    while stack:
        start, end = stack.pop()
        (x1, y1), (x2, y2) = points[start], points[end]
        dx, dy = x2 - x1, y2 - y1
        length = math.hypot(dx, dy)
        best, index = 0.0, -1
        for i in range(start + 1, end):
            px, py = points[i]
            if length:
                d = abs(dy * px - dx * py + x2 * y1 - y2 * x1) / length
            else:
                d = math.hypot(px - x1, py - y1)
            if d > best:
                best, index = d, i
        if best > tolerance:
            keep[index] = True
            stack += [(start, index), (index, end)]
    return [p for p, k in zip(points, keep, strict=True) if k]


def rings_of(geometry: dict) -> list[list[list[float]]]:
    """Anneaux extérieurs et trous (règle pair-impair au dessin)."""
    polygons = geometry["coordinates"] if geometry["type"] == "MultiPolygon" else [geometry["coordinates"]]
    return [ring for polygon in polygons for ring in polygon]


def normalize(name: str) -> str:
    text = unicodedata.normalize("NFKD", name.lower())
    return "".join(c for c in text if not unicodedata.combining(c)).replace("’", "'").strip()


def country_code(props: dict) -> str:
    for key in ("ISO_A2_EH", "ISO_A2"):
        if props.get(key) and props[key] != "-99":
            return props[key]
    return props["ADM0_A3"]


def merge_country(previous: dict, entry: dict) -> None:
    """Territoire au même code qu'un pays déjà lu (Ashmore-et-Cartier -> AU) : un seul pays par code, sinon
    l'appli (pays indexés par code) garde le dernier et perd le pays principal. Nom de la partie dessinée ;
    point seulement si toutes les parties en sont."""
    if entry["rings"] and not previous["rings"]:
        previous["name"] = entry["name"]
    previous["rings"] += entry["rings"]
    if "dot" not in entry:
        previous.pop("dot", None)


def build_countries(geojson: dict) -> tuple[list[dict], dict[str, str], dict[str, str]]:
    countries, by_wikidata, names, by_code = [], {}, {}, {}
    for feature in geojson["features"]:
        props = feature["properties"]
        code = country_code(props)
        if code in SKIP:
            continue
        rings, xs, ys = [], [], []
        for ring in rings_of(feature["geometry"]):
            projected = [project(lon, lat) for lon, lat in ring]
            xs += [p[0] for p in projected]
            ys += [p[1] for p in projected]
            simple = simplify(projected, TOLERANCE)
            flat = [round(v) for point in simple for v in point]
            # Points confondus une fois arrondis : un anneau de moins de 3 points ne se dessine pas
            if len({(flat[i], flat[i + 1]) for i in range(0, len(flat), 2)}) >= 3:
                rings.append(flat)
        entry = {"code": code, "name": props["NAME_FR"] or props["NAME"], "rings": rings}
        if max(xs) - min(xs) < DOT_SIZE and max(ys) - min(ys) < DOT_SIZE or not rings:
            entry["dot"] = [round((max(xs) + min(xs)) / 2), round((max(ys) + min(ys)) / 2)]
        if code in by_code:
            merge_country(by_code[code], entry)
        else:
            by_code[code] = entry
            countries.append(entry)
        if props.get("WIKIDATAID"):
            by_wikidata.setdefault(props["WIKIDATAID"], code)
        for key in ("NAME_FR", "NAME", "NAME_LONG", "ADMIN", "FORMAL_EN"):
            if props.get(key):
                names.setdefault(normalize(props[key]), code)
    return countries, by_wikidata, names


def load_issuers(cache_dir: Path) -> list[dict]:
    for path in sorted(cache_dir.glob("*.json")):
        data = json.loads(path.read_text(encoding="utf-8"))
        if data.get("path") == "/issuers" and data.get("params", {}).get("lang") == "en":
            return data["response"]["issuers"]
    raise SystemExit(f"Aucune liste d'émetteurs Numista (lang=en) en cache dans {cache_dir}")


def map_issuers(issuers: list[dict], by_wikidata: dict[str, str], names: dict[str, str]) -> dict[str, str]:
    by_code = {issuer["code"]: issuer for issuer in issuers}

    def own(issuer: dict) -> str | None:
        if issuer["code"] in OVERRIDES:
            return OVERRIDES[issuer["code"]]
        return by_wikidata.get(issuer.get("wikidata_id") or "") or names.get(normalize(issuer["name"]))

    result = {}
    for issuer in issuers:
        current, seen = issuer, set()
        while current and current["code"] not in seen:
            seen.add(current["code"])
            code = own(current)
            if code:
                result[issuer["code"]] = code
                break
            current = by_code.get((current.get("parent") or {}).get("code", ""))
    return result


def main() -> None:
    if len(sys.argv) < 2:
        raise SystemExit(__doc__)
    geojson = json.loads(Path(sys.argv[1]).read_text(encoding="utf-8"))
    cache_dir = Path(sys.argv[2]) if len(sys.argv) > 2 else DEFAULT_CACHE
    countries, by_wikidata, names = build_countries(geojson)
    issuers = load_issuers(cache_dir)
    mapped = map_issuers(issuers, by_wikidata, names)
    # Sans l'Antarctique, le bas du monde est vide : hauteur coupée sous la terre la plus au sud (+ marge)
    south = max(ring[j] for c in countries for ring in c["rings"] for j in range(1, len(ring), 2))
    height = south + MARGIN
    out = {
        "source": "Natural Earth 1:50m admin 0 countries (public domain); Numista issuers",
        "width": WIDTH + 2 * MARGIN,
        "height": height,
        "countries": countries,
        "issuers": dict(sorted(mapped.items())),
        "names": dict(sorted(names.items())),
    }
    OUT.write_text(json.dumps(out, ensure_ascii=False, separators=(",", ":")), encoding="utf-8")
    points = sum(len(r) // 2 for c in countries for r in c["rings"])
    print(f"{OUT.relative_to(REPO)} : {len(countries)} pays, {points} points, "
          f"{len(mapped)}/{len(issuers)} émetteurs, {OUT.stat().st_size // 1024} Ko")


if __name__ == "__main__":
    main()
