"""Construction du catalogue euro de l'appli Android (v2, phase A1) : « tout ce qui existe ».

Sources (OBOLE-PLAN-V2.md, §5) :
- 2 € commémoratives : export Eurik (catalogue complet), reliées aux types Numista (vignettes, N#) ;
- pièces courantes : séries de l'export Eurik, détaillées année par année et par atelier avec les millésimes
  Numista (/types puis /types/{id}/issues). Une année sans millésime Numista est retirée si Numista connaît
  la série × valeur (non émise), sinon gardée comme case « de repli » ; les deux sont listées dans le rapport.

Le catalogue ne contient AUCUNE donnée de ma collection (quantités) : il est livré dans l'APK.
La construction est pure (aucun accès réseau ici) : les données Numista viennent d'un `NumistaSource`.
"""

import hashlib
import json
import re
from collections import Counter, defaultdict
from dataclasses import dataclass, field
from datetime import date
from typing import Protocol

from rapidfuzz import fuzz

from .eurik import CommemorativeRow, EurikExport, RegularRow
from .euro import BY_CODE, COUNTRIES, DENOMINATIONS_CENTS, EuroCountry, normalize

CATALOG_FORMAT = 1

OBJECT_TYPE_STANDARD = 1  # « Standard circulation coins »
OBJECT_TYPE_COMMEMORATIVE = 2  # « Circulating commemorative coins »
OBJECT_TYPE_NON_CIRCULATING = 3  # « Non-circulating coins » : commémos et coffrets des micro-États

# Commentaire Numista d'un millésime frappé seulement pour les collectionneurs : BU, BE, coffret ou set
# (« Coffret UNC », « In sets only »), coincard, blister, plaquette. Même règle dans l'appli : isSpecialIssue
# (android/.../data/numista/NumistaSync.kt), à garder alignée.
SET_COMMENT = re.compile(
    r"belle .preuve|brillant universel|\bbu\b|\bbe\b|proof|fleur de coin|\bfdc\b"
    r"|\bsets?\b|coffret|coincard|blister|plaquette",
    re.I,
)
# « Dont 10 000 en set FDC » : une partie seulement du millésime va en coffret, le reste circule ;
# « … 4 000 séries hors coffrets » : pièces circulantes (Vatican 2002)
PART_IN_SETS = re.compile(r"^\s*dont\b|hors coffrets?", re.I)

# Titre Numista (fr) -> valeur : « 1 centime », « 20 centimes », « 1 euro », « 2 euros » (+ complément)
DENOMINATION = re.compile(r"^\s*(\d+)\s*(euro|cent)", re.I)

MATCH_MIN_SCORE = 55  # similarité minimale titre Eurik / titre Numista (0-100)
PARTIAL_MIN_LENGTH = 8  # inclusion partielle pour un titre assez long seulement : « d day » se trouve partout
MAX_ASSIGN_ROWS = 8  # au-delà, répartition gloutonne (essai de toutes les répartitions trop long)

# Commémoratives que les titres ne permettent pas de relier : (pays, année, titre Eurik normalisé) -> N#.
# Vérifié à la main ; les variétés suivent leur pièce normale sauf mention ici.
COMMEMORATIVE_OVERRIDES: dict[tuple[str, int, str], int] = {
    # « au cœur des Jeux » : la flamme (fiche colorée comme la variété Eurik) ; Hercule : les Jeux
    ("FR", 2024, "la flamme olympique"): 403198,
    ("FR", 2024, "la flamme olympique (variete: coloree)"): 419643,
    ("FR", 2024, "jeux olympiques d'ete de paris 2024"): 394012,
}
COLOR_TIEBREAK = 1  # un point : départage les types jumeaux sans peser sur le reste
COLOR_NOTE = re.compile(r"\s*\((non )?coloree\)")  # titre Numista normalisé : sans accents
# Type Numista d'une variété colorée (« Sidaction (colorée) »), pas « (non colorée) »
COLORED_TYPE = re.compile(r"(?<!non )color[ée]e", re.I)
VARIANT_SUFFIX = re.compile(r"\s*\(vari[eé]t[eé]\s*:.*\)\s*$", re.I)
MATCH_MIN_GAP = 8  # écart minimal avec le 2e candidat pour trancher sans hésiter


class NumistaSource(Protocol):
    async def types(self, issuer: str) -> list[dict]:
        """Tous les types de pièces (catégorie « Coins ») d'un émetteur, période euro."""
        ...

    async def issues(self, type_id: int) -> list[dict]: ...


@dataclass
class Report:
    """Ce que la construction n'a pas pu faire seule : à relire (et trancher à la main si besoin)."""

    # Série × valeur inconnue de Numista : toutes les années de la période gardées (à vérifier)
    fallback_cells: list[str] = field(default_factory=list)
    # Série × valeur connue de Numista, mais pas cette année-là : considérée comme non émise, retirée
    absent_years: list[str] = field(default_factory=list)
    ambiguous: list[str] = field(default_factory=list)  # rattachements incertains
    unmatched_commemoratives: list[str] = field(default_factory=list)
    unused_types: list[str] = field(default_factory=list)  # types Numista hors de toute série Eurik
    reused_keys: list[str] = field(default_factory=list)  # clés publiées reprises par une commémo renommée


def slug(text: str) -> str:
    return re.sub(r"[^a-z0-9]+", "-", normalize(text)).strip("-")


def denomination_cents(title: str) -> int | None:
    match = DENOMINATION.match(title)
    if not match:
        return None
    value = int(match[1])
    return value * 100 if match[2].lower() == "euro" else value


def series_key(row: RegularRow) -> str:
    """Clé stable d'une série : pays + année de début (+ libellé pour une variété, qui peut commencer la même
    année que la série normale). Jamais l'année de fin : elle avance à chaque export Eurik (2002-2026 -> 2027)
    et changerait la clé de toutes les pièces de la série, donc leur id dans l'appli."""
    base = f"{row.country.code}:{row.year_from}"
    return f"{base}:{slug(row.label) or '-'}" if row.variant else base


def is_set_only(issue: dict) -> bool:
    comment = issue.get("comment") or ""
    return bool(SET_COMMENT.search(comment)) and not PART_IN_SETS.search(comment)


def _similarity(a: str, b: str) -> float:
    """Titres de longueurs très différentes (« 100e Anniversaire de la naissance de l'abbé Pierre » /
    « 2 euros Abbé Pierre ») : le meilleur de la comparaison par mots et de l'inclusion partielle."""
    # « Sidaction (non colorée) » : la mention de couleur ne dit rien du sujet, elle brouille la comparaison
    a, b = normalize(a), COLOR_NOTE.sub("", re.sub(r"^\d+ euros? ", "", normalize(b))).strip()
    if not a or not b:
        return 0
    if min(len(a), len(b)) < PARTIAL_MIN_LENGTH:
        return fuzz.token_set_ratio(a, b)
    return max(fuzz.token_set_ratio(a, b), fuzz.partial_ratio(a, b))


def _commemo_score(row: CommemorativeRow, coin_type: dict) -> float:
    """Similarité des titres, départagée par la couleur entre types jumeaux (« Sidaction (colorée) » /
    « (non colorée) ») : la pièce normale va au type non coloré, une variété « colorée » au type coloré."""
    colored_row = "color" in normalize(row.title)
    colored_type = bool(COLORED_TYPE.search(coin_type["title"]))
    return _similarity(row.title, coin_type["title"]) + (COLOR_TIEBREAK if colored_row == colored_type else 0)


def _object_type(coin_type: dict) -> int | None:
    value = coin_type.get("object_type")
    return value.get("id") if isinstance(value, dict) else value


def euro_types(types: list[dict]) -> list[dict]:
    """Types de la période euro aux valeurs de 1 c à 2 € (exclut francs, pfennigs, pièces de collection)."""
    return [
        t
        for t in types
        if (t.get("min_year") or 0) >= 1999 and denomination_cents(t.get("title", "")) in DENOMINATIONS_CENTS
    ]


def _single_year_two_euro(coin_type: dict) -> bool:
    """2 € « non circulante » d'une seule année : traitée en commémorative (Vatican, Saint-Marin, Monaco...).
    Seuls cas faux connus : les 2 € courantes de séries d'un an (Vatican « Siège vacant » 2005, « Léon XIV »
    2026), gardées en cases de repli. Comparer aux libellés des séries Eurik ne marche pas : ce sont des noms
    de souverains (« Albert II », « Henri »), repris dans les titres des commémoratives."""
    return (
        _object_type(coin_type) == OBJECT_TYPE_NON_CIRCULATING
        and coin_type.get("min_year") == coin_type.get("max_year")
        and denomination_cents(coin_type.get("title", "")) == 200
    )


def is_regular_type(coin_type: dict) -> bool:
    """Pièce courante : circulation standard, ou « non circulante » (coffrets des micro-États, Vatican...)."""
    kind = _object_type(coin_type)
    if kind == OBJECT_TYPE_STANDARD:
        return True
    return kind == OBJECT_TYPE_NON_CIRCULATING and not _single_year_two_euro(coin_type)


def is_commemorative_type(coin_type: dict) -> bool:
    if _object_type(coin_type) == OBJECT_TYPE_COMMEMORATIVE:
        return denomination_cents(coin_type.get("title", "")) == 200
    return _single_year_two_euro(coin_type)


def _ranked(candidates: list, score) -> list[tuple[float, object]]:
    """Candidats avec leur score, du meilleur au moins bon (ordre d'origine gardé à égalité)."""
    return sorted(((score(c), c) for c in candidates), key=lambda sc: -sc[0])


# --- pièces courantes ---------------------------------------------------------------------------


@dataclass
class _Cell:
    series: RegularRow
    series_key: str
    year: int
    cents: int
    issues: list[tuple[dict, dict]] = field(default_factory=list)  # (type, issue)


def _series_for(
    rows: list[RegularRow], year: int, cents: int, type_title: str, report: Report
) -> RegularRow | None:
    """Série Eurik (non variété) d'un millésime : celle qui couvre l'année et propose cette valeur.
    Plusieurs séries possibles (ex. Vatican 2005 : Jean-Paul II et Siège vacant) : la plus proche du titre."""
    candidates = [r for r in rows if r.year_from <= year <= r.year_to and cents in r.quantities]
    if len(candidates) <= 1:
        return candidates[0] if candidates else None
    scored = _ranked(candidates, lambda r: _similarity(r.label, type_title))
    (best, chosen), (second, _) = scored[:2]
    if best - second < MATCH_MIN_GAP:
        report.ambiguous.append(
            f"{chosen.country.code} {year} {cents} c « {type_title} » : séries "
            + " / ".join(f"« {r.label or '-'} » {r.year_from}-{r.year_to}" for _, r in scored)
            + f" -> « {chosen.label or '-'} » retenue"
        )
    return chosen


def _regular_coin(cell: _Cell) -> dict:
    row = cell.series
    issues = cell.issues
    circulation = [(t, i) for t, i in issues if not is_set_only(i)]
    pool = circulation or issues
    main = max(pool, key=lambda ti: ti[1].get("mintage") or 0, default=None)
    mints: dict[str, int | None] = {}
    for _type, issue in sorted(pool, key=lambda ti: ti[1].get("mint_letter") or ""):
        letter = (issue.get("mint_letter") or "").strip()
        if letter and letter not in mints:
            mints[letter] = issue.get("id")
    coin_type = main[0] if main else {}
    return {
        "key": f"R:{cell.series_key}:{cell.year}:{cell.cents}",
        "kind": "regular",
        "country": row.country.code,
        "year": cell.year,
        "cents": cell.cents,
        "series": cell.series_key,
        "variant": row.variant,
        "sets_only": bool(issues) and not circulation,
        "numista_type_id": coin_type.get("id"),
        "numista_issue_id": main[1].get("id") if main and not mints else None,
        "obverse_thumb": coin_type.get("obverse_thumbnail"),
        "reverse_thumb": coin_type.get("reverse_thumbnail"),
        "mints": [{"mark": mark, "numista_issue_id": issue_id} for mark, issue_id in mints.items()],
    }


async def build_regular(
    rows: list[RegularRow],
    types_by_country: dict[str, list[dict]] | None,
    source: NumistaSource | None,
    report: Report,
) -> tuple[list, list]:
    """Séries et cases de la grille.
    Numista désactivé : `types_by_country` et `source` à None (cases de repli seulement)."""
    keys = {id(r): series_key(r) for r in rows}
    series = [
        {
            "key": keys[id(r)],
            "country": r.country.code,
            "label": r.label,
            "year_from": r.year_from,
            "year_to": r.year_to,
            "variant": r.variant,
        }
        for r in rows
    ]
    by_country: dict[str, list[RegularRow]] = defaultdict(list)
    for row in rows:
        by_country[row.country.code].append(row)

    cells: dict[tuple[str, int, int], _Cell] = {}
    for code, country_rows in by_country.items():
        normal = [r for r in country_rows if not r.variant]
        for row in country_rows:
            for cents in row.quantities:
                for year in range(row.year_from, row.year_to + 1):
                    cells[(keys[id(row)], year, cents)] = _Cell(row, keys[id(row)], year, cents)
        if types_by_country is None or source is None:
            continue
        for coin_type in filter(is_regular_type, types_by_country.get(code, [])):
            cents = denomination_cents(coin_type["title"])
            used = False
            for issue in await source.issues(coin_type["id"]):
                year = issue.get("gregorian_year") or issue.get("year")
                row = _series_for(normal, year, cents, coin_type["title"], report) if year else None
                if row is None:
                    continue
                cells[(keys[id(row)], year, cents)].issues.append((coin_type, issue))
                used = True
            if not used:
                report.unused_types.append(f"{code} N#{coin_type['id']} « {coin_type['title']} »")

    # Série × valeur dont Numista connaît au moins un millésime : ses autres années n'ont pas été émises
    known = {(c.series_key, c.cents) for c in cells.values() if c.issues}
    coins = []
    for cell in cells.values():
        if types_by_country is not None and not cell.series.variant and not cell.issues:
            row = cell.series
            label = f"{row.country.code} {cell.year} {cell.cents} c (série « {row.label or '-'} »)"
            if (cell.series_key, cell.cents) in known:
                report.absent_years.append(label)
                continue
            report.fallback_cells.append(label)
        coins.append(_regular_coin(cell))
    return series, coins


# --- 2 € commémoratives -------------------------------------------------------------------------


def _assign(
    rows: list[CommemorativeRow], types: list[dict], min_score: float = MATCH_MIN_SCORE
) -> dict[int, dict]:
    """Répartition un à un des pièces d'une année entre les types (couples de score >= [min_score]),
    de score total maximal : un titre proche de deux types (« Mariage du grand-duc héritier Guillaume » /
    « Grand-Duc Guillaume IV ») ne prend pas celui d'une autre pièce qui n'a que lui. {ligne Eurik : type}."""
    scores = {(r.row, t["id"]): _commemo_score(r, t) for r in rows for t in types}
    if len(rows) > MAX_ASSIGN_ROWS:
        greedy: dict[int, dict] = {}
        used: set[int] = set()
        for score, _line, row, coin_type in sorted(
            ((scores[r.row, t["id"]], r.row, r, t) for r in rows for t in types), key=lambda p: (-p[0], p[1])
        ):
            if score >= min_score and row.row not in greedy and coin_type["id"] not in used:
                greedy[row.row] = coin_type
                used.add(coin_type["id"])
        return greedy

    best: tuple[float, dict[int, dict]] = (-1, {})

    def search(index: int, used: frozenset, total: float, chosen: dict[int, dict]) -> None:
        nonlocal best
        if index == len(rows):
            if total > best[0]:
                best = (total, dict(chosen))
            return
        row = rows[index]
        search(index + 1, used, total, chosen)  # pièce laissée sans type
        for coin_type in types:
            score = scores[row.row, coin_type["id"]]
            if coin_type["id"] not in used and score >= min_score:
                chosen[row.row] = coin_type
                search(index + 1, used | {coin_type["id"]}, total + score, chosen)
                del chosen[row.row]

    search(0, frozenset(), 0, {})
    return best[1]


def _match_commemoratives(rows: list[CommemorativeRow], types: list[dict], report: Report) -> dict[int, dict]:
    """Relie les commémoratives d'un pays aux types Numista, année par année.
    Pièces normales : corrections à la main (COMMEMORATIVE_OVERRIDES), puis répartition un à un de score
    total maximal (_assign), puis élimination : autant de pièces que de types restés libres cette année-là
    (hors types colorés, des variétés) se correspondent un à un, même si les titres diffèrent
    (« Monastère de Maulbronn » / « Bade-Württemberg », « Journée mondiale contre le Sida » / « Sidaction »).
    Variétés : leur correction, sinon le type le plus proche s'il est sûr, sinon celui de leur pièce normale.
    Renvoie {ligne Eurik : type}."""
    matched: dict[int, dict] = {}
    by_year: dict[int, list[CommemorativeRow]] = defaultdict(list)
    for row in rows:
        by_year[row.year].append(row)
    for year, year_rows in by_year.items():
        candidates = [t for t in types if (t.get("min_year") or 0) <= year <= (t.get("max_year") or 0)]
        if not candidates:
            continue
        by_id = {t["id"]: t for t in candidates}
        overrides = {}
        for row in year_rows:
            type_id = COMMEMORATIVE_OVERRIDES.get((row.country.code, year, normalize(row.title)))
            if type_id is not None and type_id in by_id:
                overrides[row.row] = by_id[type_id]
        matched |= overrides
        normal = [r for r in year_rows if not r.variant and r.row not in overrides]
        free = [t for t in candidates if t not in overrides.values()]
        matched |= _assign(normal, free)
        left_rows = [r for r in normal if r.row not in matched]
        left_types = [t for t in free if t not in matched.values() and not COLORED_TYPE.search(t["title"])]
        if left_rows and len(left_rows) == len(left_types):
            matched |= _assign(left_rows, left_types, min_score=0)
        normal_types = {
            normalize(r.title): matched[r.row] for r in year_rows if not r.variant and r.row in matched
        }
        for row in year_rows:
            scored = _ranked(candidates, lambda t, row=row: _commemo_score(row, t))
            if row.variant and row.row not in matched:
                base = normal_types.get(normalize(VARIANT_SUFFIX.sub("", row.title)))
                if len(scored) == 1 or scored[0][0] >= MATCH_MIN_SCORE:
                    matched[row.row] = scored[0][1]
                elif base is not None:
                    matched[row.row] = base
            if row.row not in matched and len(candidates) > 1:
                report.ambiguous.append(
                    f"{row.country.code} {year} « {row.title} » : "
                    + " / ".join(f"N#{t['id']} « {t['title']} » ({sc:.0f})" for sc, t in scored[:3])
                    + " -> non relié"
                )
    return matched


async def build_commemoratives(
    rows: list[CommemorativeRow],
    types_by_country: dict[str, list[dict]] | None,
    report: Report,
    today: date,
) -> list:
    matched: dict[int, dict] = {}
    if types_by_country is not None:
        by_country: dict[str, list[CommemorativeRow]] = defaultdict(list)
        for row in rows:
            by_country[row.country.code].append(row)
        for code, country_rows in by_country.items():
            types = [t for t in types_by_country.get(code, []) if is_commemorative_type(t)]
            matched |= _match_commemoratives(country_rows, types, report)

    coins = []
    seen: dict[str, int] = defaultdict(int)
    for row in rows:
        base = f"C:{row.country.code}:{row.year}:{slug(row.series) or '-'}:{slug(row.title)[:60]}"
        seen[base] += 1
        key = (
            base if seen[base] == 1 else f"{base}#{seen[base]}"
        )  # lignes identiques (variétés colorées NL 2015)
        coin_type = matched.get(row.row)
        if types_by_country is not None and coin_type is None:
            report.unmatched_commemoratives.append(f"{row.country.code} {row.year} « {row.title} »")
        coin_type = coin_type or {}
        coins.append(
            {
                "key": key,
                "kind": "commemorative",
                "country": row.country.code,
                "year": row.year,
                "cents": 200,
                "title": row.title,
                "eurik_series": row.series,
                "variant": row.variant,
                "common": row.common,
                "announced": row.year > today.year,
                "numista_type_id": coin_type.get("id"),
                "obverse_thumb": coin_type.get("obverse_thumbnail"),
                "reverse_thumb": coin_type.get("reverse_thumbnail"),
                "mints": [],
            }
        )
    return coins


REUSE_MIN_SCORE = 85  # similarité minimale des titres pour reprendre la clé d'une commémo publiée


def reuse_commemorative_keys(coins: list[dict], previous: list[dict], report: Report) -> None:
    """La clé d'une commémo vient de son titre Eurik : une faute corrigée, ou deux lignes identiques
    qui changent d'ordre, la changeraient, et l'appli y verrait une nouvelle pièce (la collection perdrait
    son lien).
    Une pièce dont la clé n'existait pas reprend donc celle d'une pièce publiée du même pays, de même année,
    de même nature (variété ou non) et au titre très proche, pas déjà reprise. Modifie `coins` en place."""
    old = [c for c in previous if c.get("kind") == "commemorative"]
    old_keys = {c["key"] for c in old}
    new_keys = {c["key"] for c in coins}
    free = [c for c in old if c["key"] not in new_keys]  # clés publiées que le nouveau catalogue n'a pas
    for coin in coins:
        if not free or coin["key"] in old_keys:
            continue
        candidates = [
            (fuzz.ratio(normalize(coin["title"]), normalize(c["title"])), c)
            for c in free
            if c["country"] == coin["country"]
            and c["year"] == coin["year"]
            and c["variant"] == coin["variant"]
        ]
        score, best = max(candidates, key=lambda sc: sc[0], default=(0, None))
        if best is not None and score >= REUSE_MIN_SCORE:
            report.reused_keys.append(f"{best['key']} : « {best['title']} » -> « {coin['title']} »")
            coin["key"] = best["key"]
            free.remove(best)


# --- catalogue complet --------------------------------------------------------------------------


def _country(country: EuroCountry, order: int) -> dict:
    return {
        "code": country.code,
        "name": country.name,
        "numista_issuer": country.numista_issuer,
        "order": order,
        "aliases": list(country.aliases),  # autres écritures du nom (import Eurik dans l'appli)
    }


async def build_catalog(
    export: EurikExport,
    source: NumistaSource | None,
    today: date,
    previous_coins: list[dict] | None = None,
) -> tuple[dict, Report]:
    """`previous_coins` : pièces du catalogue déjà publié, dont on garde les clés."""
    report = Report()
    types_by_country: dict[str, list[dict]] | None = None
    if source is not None:
        codes = sorted(
            {r.country.code for r in export.regular} | {r.country.code for r in export.commemorative}
        )
        types_by_country = {
            code: euro_types(await source.types(BY_CODE[code].numista_issuer)) for code in codes
        }
    series, regular = await build_regular(export.regular, types_by_country, source, report)
    duplicates = [k for k, n in Counter(s["key"] for s in series).items() if n > 1]
    if duplicates:
        raise ValueError(
            f"Séries Eurik indiscernables (même pays, même année de début) : {sorted(duplicates)}"
        )
    commemorative = await build_commemoratives(export.commemorative, types_by_country, report, today)
    reuse_commemorative_keys(commemorative, previous_coins or [], report)
    coins = sorted(
        regular + commemorative,
        key=lambda c: (c["kind"], c["country"], c["year"], -c["cents"], c["key"]),
    )
    body = {
        "countries": [_country(c, i) for i, c in enumerate(COUNTRIES)],
        "series": sorted(series, key=lambda s: (s["country"], s["year_from"], s["key"])),
        "coins": coins,
    }
    # Version = empreinte du contenu : l'appli ne refusionne le catalogue que s'il a changé
    digest = hashlib.sha256(json.dumps(body, sort_keys=True, ensure_ascii=False).encode()).hexdigest()[:16]
    return {"format": CATALOG_FORMAT, "version": digest, **body}, report


CATALOG_LISTS = ("countries", "series", "coins")


def dump_catalog(catalog: dict) -> str:
    """JSON avec un objet par ligne : lisible, et un diff git par pièce quand le catalogue change.
    `format` et `version` en tête : l'appli lit la version sans décoder le reste (CatalogLoader)."""
    head = {k: v for k, v in catalog.items() if k not in CATALOG_LISTS}
    lines = ["{"]
    lines += [f"  {json.dumps(k)}: {json.dumps(v, ensure_ascii=False)}," for k, v in head.items()]
    for index, name in enumerate(CATALOG_LISTS):
        items = catalog[name]
        lines.append(f'  "{name}": [')
        lines += [
            "    "
            + json.dumps(item, ensure_ascii=False, separators=(",", ":"))
            + ("," if i < len(items) - 1 else "")
            for i, item in enumerate(items)
        ]
        lines.append("  ]" + ("," if index < len(CATALOG_LISTS) - 1 else ""))
    lines.append("}")
    return "\n".join(lines) + "\n"
