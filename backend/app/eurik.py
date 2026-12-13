"""Lecture des exports Excel d'Eurik (v2) : monnaie courante (RegCoins_*.xls) et 2 € commémoratives
(CommCoins_*.xls). Format analysé le 2026-12-13 (voir OBOLE-PLAN-V2.md, §4).

Les colonnes sont retrouvées par leur en-tête : une colonne déplacée ou ajoutée par Eurik ne casse rien.
Les lignes inexploitables sont renvoyées à part, avec la raison, pour le rapport.
"""

import re
from dataclasses import dataclass, field
from pathlib import Path

import xlrd

from .euro import DENOMINATIONS_CENTS, EuroCountry, country_by_name, normalize

# En-têtes des 8 colonnes de valeurs de RegCoins, dans l'ordre de DENOMINATIONS_CENTS
DENOMINATION_HEADERS = ("2 euro", "1 euro", "50 cent", "20 cent", "10 cent", "5 cent", "2 cent", "1 cent")

# Mots d'une colonne « Série » qui désignent une variété (hors complétion par défaut).
# « Relief (normales) », « Série com. (nor.) » : normales ; « (variétés) », « (var.) », « (col.) » : variétés.
VARIANT_MARKERS = (
    "variet",
    "(var.)",
    "(col.)",
    "colore",
    "erreur",
    "error",
    "poincon",
    "polissage",
    "microlettering",
    "(signes)",
)


class EurikError(ValueError):
    """Fichier Eurik illisible ou d'un format inattendu."""


@dataclass(frozen=True)
class Skipped:
    file: str
    row: int  # numéro de ligne Excel (1 = en-tête)
    reason: str


@dataclass(frozen=True)
class RegularRow:
    """Une ligne de RegCoins : une série de pièces courantes d'un pays sur une période."""

    row: int
    country: EuroCountry
    year_from: int
    year_to: int
    label: str  # colonne « Série » (« Albert II », « Séries 2 », « Les erreurs »... ; vide = série unique)
    # centimes -> quantité possédée sur toute la période ; valeur absente = pas de pièce dans cette série
    quantities: dict[int, int] = field(default_factory=dict)

    @property
    def variant(self) -> bool:
        return is_variant(self.label)


@dataclass(frozen=True)
class CommemorativeRow:
    """Une ligne de CommCoins : une 2 € commémorative (ou une de ses variétés)."""

    row: int
    year: int
    country: EuroCountry
    series: str  # colonne « Série », brute
    title: str
    quantity: int

    @property
    def variant(self) -> bool:
        return is_variant(self.series)

    @property
    def common(self) -> bool:
        """Émission commune à tous les pays (Traité de Rome, 10 ans de l'euro, drapeau de l'UE...)."""
        return "serie com" in normalize(self.series)


@dataclass
class EurikExport:
    regular: list[RegularRow] = field(default_factory=list)
    commemorative: list[CommemorativeRow] = field(default_factory=list)
    skipped: list[Skipped] = field(default_factory=list)


def is_variant(series: str) -> bool:
    text = normalize(series)
    return any(marker in text for marker in VARIANT_MARKERS)


def _sheet(path: Path) -> xlrd.sheet.Sheet:
    try:
        return xlrd.open_workbook(str(path)).sheet_by_index(0)
    except (OSError, xlrd.XLRDError) as exc:
        raise EurikError(f"{path.name} : fichier Excel illisible ({exc})") from exc


def _columns(sheet: xlrd.sheet.Sheet, wanted: tuple[str, ...], path: Path) -> dict[str, int]:
    headers = (
        {normalize(str(cell.value)): index for index, cell in enumerate(sheet.row(0))} if sheet.nrows else {}
    )
    missing = [name for name in wanted if normalize(name) not in headers]
    if missing:
        raise EurikError(
            f"{path.name} : colonnes absentes ({', '.join(missing)}) ; est-ce bien un export Eurik ?"
        )
    return {name: headers[normalize(name)] for name in wanted}


def _int(value: object) -> int | None:
    """Nombre d'une cellule (Excel donne des float : 2008.0) ; None si vide ou non numérique."""
    if isinstance(value, float) and value.is_integer():
        return int(value)
    if isinstance(value, str) and value.strip().isdigit():
        return int(value.strip())
    return None


def _years(value: object) -> tuple[int, int] | None:
    """« 2002-2026 » -> (2002, 2026) ; 2008.0 -> (2008, 2008)."""
    single = _int(value)
    if single is not None:
        return single, single
    match = re.fullmatch(r"\s*(\d{4})\s*-\s*(\d{4})\s*", str(value))
    if match and int(match[1]) <= int(match[2]):
        return int(match[1]), int(match[2])
    return None


def read_regular(path: Path) -> tuple[list[RegularRow], list[Skipped]]:
    sheet = _sheet(path)
    cols = _columns(sheet, ("Pays", "Années", "Série", *DENOMINATION_HEADERS), path)
    rows: list[RegularRow] = []
    skipped: list[Skipped] = []
    for r in range(1, sheet.nrows):
        cells = sheet.row_values(r)
        line = r + 1
        country = country_by_name(str(cells[cols["Pays"]]))
        years = _years(cells[cols["Années"]])
        if country is None:
            skipped.append(Skipped(path.name, line, f"pays inconnu « {cells[cols['Pays']]} »"))
            continue
        if years is None:
            skipped.append(Skipped(path.name, line, f"années illisibles « {cells[cols['Années']]} »"))
            continue
        quantities = {}
        for cents, header in zip(DENOMINATIONS_CENTS, DENOMINATION_HEADERS, strict=True):
            quantity = _int(cells[cols[header]])
            if quantity is not None:
                quantities[cents] = quantity
        rows.append(
            RegularRow(line, country, years[0], years[1], str(cells[cols["Série"]]).strip(), quantities)
        )
    return rows, skipped


def read_commemorative(path: Path) -> tuple[list[CommemorativeRow], list[Skipped]]:
    sheet = _sheet(path)
    cols = _columns(sheet, ("Année", "Pays", "Série", "Titre", "Quantité"), path)
    rows: list[CommemorativeRow] = []
    skipped: list[Skipped] = []
    for r in range(1, sheet.nrows):
        cells = sheet.row_values(r)
        line = r + 1
        country = country_by_name(str(cells[cols["Pays"]]))
        year = _int(cells[cols["Année"]])
        title = str(cells[cols["Titre"]]).strip()
        if country is None:
            skipped.append(Skipped(path.name, line, f"pays inconnu « {cells[cols['Pays']]} »"))
            continue
        if year is None or title in ("", "?"):
            skipped.append(Skipped(path.name, line, "ligne sans année ou sans titre"))
            continue
        quantity = _int(cells[cols["Quantité"]]) or 0
        rows.append(CommemorativeRow(line, year, country, str(cells[cols["Série"]]).strip(), title, quantity))
    return rows, skipped


def find_exports(directory: Path) -> tuple[Path, Path]:
    """Exports les plus récents du dossier (RegCoins_*.xls, CommCoins_*.xls : le nom contient la date)."""
    found = []
    for prefix in ("RegCoins_", "CommCoins_"):
        files = sorted(directory.glob(f"{prefix}*.xls"))
        if not files:
            raise EurikError(f"Aucun fichier {prefix}*.xls dans {directory}")
        found.append(files[-1])
    return found[0], found[1]


def read_exports(directory: Path) -> EurikExport:
    regular_path, commemorative_path = find_exports(directory)
    export = EurikExport()
    export.regular, skipped_regular = read_regular(regular_path)
    export.commemorative, skipped_commemorative = read_commemorative(commemorative_path)
    export.skipped = skipped_regular + skipped_commemorative
    return export
