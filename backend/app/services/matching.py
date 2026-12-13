"""Croisement de l'extraction IA avec le catalogue Numista.

1. Pays lu par le modèle -> code émetteur Numista (correspondance floue sur les noms en/fr).
2. Recherche /types économe : au plus MAX_SEARCHES requêtes, de la plus précise à la plus large.
"""

import re
from dataclasses import dataclass, field

from rapidfuzz import fuzz, process, utils

from .numista import OBJECT_TYPE_COINS, NumistaClient, type_url

MAX_SEARCHES = 3
TOP_N = 5
# Résultats demandés par recherche (même coût : 1 requête) : Numista ne trie pas par valeur
# exacte (« 2 Euro » ramène d'abord les « 2 Euro Cents ») ; on retrie localement avant de garder
# les TOP_N premiers. Constat : la 2 euro « Pink ribbon » 2017 était 10e sur 29.
SEARCH_COUNT = 50
# Mot qui suit la valeur dans un titre et en fait une subdivision (« 2 Euro Cents ») : pas la même
SUBUNITS = {"cent", "centime", "centimo", "centesimo", "penny", "pence", "pfennig", "kopek", "kopeck"}
ISSUER_MIN_SCORE = 90
# Correspondance floue : le nom lu et le nom Numista doivent avoir des longueurs comparables.
# Sans ce garde-fou, un mot court contenu dans un nom long passe à 90 (WRatio compare aussi des
# morceaux) : « Marianne » -> Îles Mariannes du Nord (pièces américaines), « RF » -> Norfolk.
ISSUER_MIN_LENGTH_RATIO = 0.6

# Réponses du modèle qui veulent dire « pays inconnu » : pas de filtre émetteur
UNKNOWN_COUNTRIES = {
    "none", "null", "n/a", "na", "unknown", "unknown country", "not visible", "illegible",
    "inconnu", "indéterminé", "indetermine", "?",
}

# Noms fréquents chez les modèles qui ne ressemblent pas au nom Numista.
COUNTRY_ALIASES = {
    "rf": "France",
    "république française": "France",
    "republique francaise": "France",
    "french republic": "France",
    "republic of france": "France",
    "usa": "United States",
    "united states of america": "United States",
    "us": "United States",
    "ussr": "Soviet Union",
    "uk": "United Kingdom",
    "great britain": "United Kingdom",
    "england": "United Kingdom",
    # Les billets en euro sont classés sous l'émetteur "Eurozone"
    "european union": "Eurozone",
    "eu": "Eurozone",
    "euro area": "Eurozone",
    "european central bank": "Eurozone",
}


class IssuerIndex:
    """Index nom -> code émetteur, construit à partir de /issuers en anglais et en français."""

    def __init__(self, issuers_en: list[dict], issuers_fr: list[dict]):
        self._names: dict[str, str] = {}
        for issuer in [*issuers_en, *issuers_fr]:
            name, code = issuer["name"], issuer["code"]
            # "Roman Empire (27 BC - 395 AD)" est aussi indexé comme "Roman Empire"
            short = re.sub(r"\s*\([^)]*\)\s*$", "", name)
            for key in {name, short}:
                current = self._names.get(key)
                # Même nom pour un regroupement ("france_section") et le pays ("france") :
                # garder le pays, plus précis pour la recherche
                if current is None or (current.endswith("_section") and not code.endswith("_section")):
                    self._names[key] = code

    def match(self, country: str | None) -> tuple[str | None, str | None, float]:
        """Renvoie (code, nom retenu, score 0-100) ou (None, None, 0) si rien d'assez proche."""
        if not country or country.strip().lower() in UNKNOWN_COUNTRIES:
            return None, None, 0.0
        query = COUNTRY_ALIASES.get(country.strip().lower(), country.strip())
        if query in self._names:
            return self._names[query], query, 100.0
        processed = utils.default_process(query)
        for name, score, _ in process.extract(
            query, self._names.keys(), scorer=fuzz.WRatio, processor=utils.default_process,
            score_cutoff=ISSUER_MIN_SCORE, limit=10,
        ):
            other = utils.default_process(name)
            shorter, longer = sorted((len(processed), len(other)))
            if longer and shorter / longer >= ISSUER_MIN_LENGTH_RATIO:
                return self._names[name], name, float(score)
        return None, None, 0.0


async def load_issuer_index(client: NumistaClient) -> IssuerIndex:
    """2 requêtes la première fois, puis cache local (90 jours)."""
    return IssuerIndex(await client.issuers("en"), await client.issuers("fr"))


async def object_type_ids(client: NumistaClient) -> dict[str, int]:
    """Identifiants Numista des grandes catégories (types racines : pièces, billets, exonumie)."""
    roots = {t["name"].lower(): t["id"] for t in await client.object_types() if not t.get("parent")}
    ids = {"coin": OBJECT_TYPE_COINS}
    for key, wanted in (("banknote", "banknote"), ("token", "exonumia")):
        found = next((i for name, i in roots.items() if wanted in name), None)
        if found is not None:
            ids[key] = found
    return ids


@dataclass
class Candidate:
    id: int
    title: str
    issuer: str | None
    min_year: int | None
    max_year: int | None
    obverse_thumbnail: str | None
    reverse_thumbnail: str | None

    @classmethod
    def from_type(cls, t: dict) -> "Candidate":
        """Depuis un élément de la réponse Numista GET /types."""
        return cls(
            id=t["id"],
            title=t["title"],
            issuer=(t.get("issuer") or {}).get("name"),
            min_year=t.get("min_year"),
            max_year=t.get("max_year"),
            obverse_thumbnail=t.get("obverse_thumbnail"),
            reverse_thumbnail=t.get("reverse_thumbnail"),
        )

    @property
    def url(self) -> str:
        return type_url(self.id)

    @property
    def years(self) -> str:
        if self.min_year is None:
            return "?"
        if self.max_year is None or self.min_year == self.max_year:
            return str(self.min_year)
        return f"{self.min_year}-{self.max_year}"


@dataclass
class MatchResult:
    issuer_code: str | None
    issuer_name: str | None
    issuer_score: float
    queries: list[dict] = field(default_factory=list)  # paramètres essayés, avec nb de résultats
    candidates: list[Candidate] = field(default_factory=list)


def design_keywords(extraction: dict, issuer_code: str | None) -> list[str]:
    """Mots-clés qui décrivent le motif : sans le pays (déjà filtré) ni la valeur faciale."""
    country = (extraction.get("country") or "").strip().lower()
    denomination = (extraction.get("denomination_text") or "").strip().lower()
    currency = (extraction.get("currency") or "").strip().lower()
    kept = []
    for keyword in extraction.get("search_keywords") or []:
        k = (keyword or "").strip()
        low = k.lower()
        if not k or (issuer_code and low == country) or low in (denomination, currency):
            continue
        if denomination and (low in denomination or denomination in low):
            continue
        kept.append(k)
    return kept


def build_queries(extraction: dict, issuer_code: str | None, object_type: int | None) -> list[dict]:
    """Requêtes de la plus précise à la plus large (dédupliquées, MAX_SEARCHES au plus)."""
    denomination = (extraction.get("denomination_text") or "").strip() or None
    design = design_keywords(extraction, issuer_code)
    year = extraction.get("year")
    date = str(year) if isinstance(year, int) and extraction.get("year_visible") else None

    base = {"issuer": issuer_code, "object_type": object_type}
    queries = []
    if denomination and design and extraction.get("is_commemorative_guess"):
        # Commémorative : beaucoup de types partagent valeur et année (ex. 10 euro allemands 2008) ;
        # le sujet commémoré est ce qui les distingue
        queries.append({**base, "q": f"{denomination} {design[0]}", "date": date})
    if denomination:
        if date:
            queries.append({**base, "q": denomination, "date": date})
        queries.append({**base, "q": denomination})
    if design:
        queries.append({**base, "q": " ".join(design[:3])})
    if issuer_code and denomination:
        # Dernier recours : sans filtre émetteur (le pays a pu être mal reconnu)
        queries.append({"object_type": object_type, "q": denomination, "date": date})

    unique = []
    for q in queries:
        if q not in unique:
            unique.append(q)
    return unique[:MAX_SEARCHES]


def _words(text: str) -> list[str]:
    """Mots en minuscules, au singulier approximatif (« Euros » -> « euro »)."""
    words = re.findall(r"[^\W_]+|½|¼", text.lower())
    return [w[:-1] if len(w) > 3 and w.endswith("s") else w for w in words]


def _same_denomination(title: str, denomination: str) -> bool:
    """Le titre Numista commence par cette valeur faciale, et pas par une subdivision."""
    wanted = _words(denomination)
    head = _words(re.split(r" \(| - ", title, maxsplit=1)[0])
    if not wanted or head[: len(wanted)] != wanted:
        return False
    return len(head) == len(wanted) or head[len(wanted)] not in SUBUNITS


def rank_types(types: list[dict], extraction: dict) -> list[dict]:
    """Retrie les résultats Numista (tri stable : l'ordre de Numista départage) :
    1. valeur faciale identique à celle lue ;
    2. pour une commémorative datée, fiches émises cette seule année d'abord."""
    denomination = (extraction.get("denomination_text") or "").strip()
    year = extraction.get("year") if extraction.get("year_visible") else None
    commemorative = bool(extraction.get("is_commemorative_guess")) and isinstance(year, int)

    def key(t: dict) -> tuple[int, int]:
        same_value = bool(denomination) and _same_denomination(t.get("title") or "", denomination)
        single_year = commemorative and t.get("min_year") == year and t.get("max_year") == year
        return (0 if same_value else 1, 0 if single_year else 1)

    return sorted(types, key=key)


async def find_candidates(
    client: NumistaClient, index: IssuerIndex, extraction: dict, type_ids: dict[str, int]
) -> MatchResult:
    code, name, score = index.match(extraction.get("country"))
    result = MatchResult(issuer_code=code, issuer_name=name, issuer_score=score)
    object_type = type_ids.get(extraction.get("object_type") or "")
    for params in build_queries(extraction, code, object_type):
        data = await client.search_types(count=SEARCH_COUNT, **params)
        result.queries.append({**params, "results": data.get("count", 0)})
        if data.get("types"):
            ranked = rank_types(data["types"], extraction)
            result.candidates = [Candidate.from_type(t) for t in ranked[:TOP_N]]
            break
    return result
