"""Référentiel des pays émetteurs de pièces euro (v2, outils PC du catalogue).

Les noms viennent des exports Eurik (français) ; quelques variantes d'écriture sont acceptées.
Le code ISO 3166-1 alpha-2 sert de clé partout (catalogue JSON, appli Android).
`numista_issuer` : code émetteur Numista de la période euro (vérifié dans /issuers, 2026-12-13).
"""

import unicodedata
from dataclasses import dataclass

DENOMINATIONS_CENTS = (200, 100, 50, 20, 10, 5, 2, 1)  # ordre des colonnes de la grille


@dataclass(frozen=True)
class EuroCountry:
    code: str
    name: str  # nom affiché (français)
    numista_issuer: str
    aliases: tuple[str, ...] = ()


COUNTRIES: tuple[EuroCountry, ...] = (
    EuroCountry("DE", "Allemagne", "allemagne"),
    EuroCountry("AD", "Andorre", "andorre"),
    EuroCountry("AT", "Autriche", "autriche"),
    EuroCountry("BE", "Belgique", "belgique"),
    EuroCountry("BG", "Bulgarie", "bulgarie"),
    EuroCountry("CY", "Chypre", "chypre"),
    EuroCountry("HR", "Croatie", "croatie"),
    EuroCountry("ES", "Espagne", "espagne"),
    EuroCountry("EE", "Estonie", "estonie"),
    EuroCountry("FI", "Finlande", "finlande"),
    EuroCountry("FR", "France", "france"),
    EuroCountry("GR", "Grèce", "grece"),
    EuroCountry("IE", "Irlande", "irlande"),
    EuroCountry("IT", "Italie", "italie"),
    EuroCountry("LV", "Lettonie", "lettonie"),
    EuroCountry("LT", "Lituanie", "lituanie"),
    EuroCountry("LU", "Luxembourg", "luxembourg"),
    EuroCountry("MT", "Malte", "malte"),
    EuroCountry("MC", "Monaco", "monaco"),
    EuroCountry("NL", "Pays-Bas", "pays-bas"),
    EuroCountry("PT", "Portugal", "portugal"),
    EuroCountry("SM", "Saint-Marin", "saint-marin", ("Saint Marin", "San Marino")),
    EuroCountry("SK", "Slovaquie", "slovaquie"),
    EuroCountry("SI", "Slovénie", "slovenie"),
    EuroCountry("VA", "Vatican", "vatican", ("Cité du Vatican",)),
)

BY_CODE = {country.code: country for country in COUNTRIES}


def normalize(text: str) -> str:
    """« Saint-Marin », « SAINT MARIN » -> « saint marin » : minuscules, sans accents ni tirets."""
    decomposed = unicodedata.normalize("NFKD", text)
    ascii_only = "".join(c for c in decomposed if not unicodedata.combining(c))
    return " ".join(ascii_only.lower().replace("-", " ").split())


_BY_NAME = {
    normalize(name): country
    for country in COUNTRIES
    for name in (country.name, country.code, *country.aliases)
}


def country_by_name(name: str | None) -> EuroCountry | None:
    """Pays euro à partir d'un nom (Eurik) ou d'un code ISO ; None si inconnu."""
    if not name:
        return None
    return _BY_NAME.get(normalize(name))
