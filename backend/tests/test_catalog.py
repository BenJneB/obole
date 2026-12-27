"""v2, phase A1 : lecture des exports Eurik et construction du catalogue euro.
Fichiers .xls SYNTHÉTIQUES (jamais les vrais exports) et Numista simulé : aucun réseau."""

import asyncio
import json
from datetime import date
from pathlib import Path

import pytest
import xlwt

from app.catalog import (
    Report,
    _match_commemoratives,
    build_catalog,
    denomination_cents,
    dump_catalog,
    euro_types,
    is_set_only,
)
from app.eurik import CommemorativeRow, EurikError, find_exports, is_variant, read_exports
from app.euro import BY_CODE, country_by_name

REG_HEADER = [
    "Pays",
    "Années",
    "Série",
    "2 euro",
    "1 euro",
    "50 cent",
    "20 cent",
    "10 cent",
    "5 cent",
    "2 cent",
    "1 cent",
]
COMM_HEADER = ["Année", "Pays", "Série", "Titre", "Quantité"]


def write_xls(path: Path, sheet_name: str, header: list, rows: list[list]) -> None:
    book = xlwt.Workbook()
    sheet = book.add_sheet(sheet_name)
    for c, value in enumerate(header):
        sheet.write(0, c, value)
    for r, row in enumerate(rows, start=1):
        for c, value in enumerate(row):
            sheet.write(r, c, value)
    book.save(str(path))


@pytest.fixture
def eurik_dir(tmp_path: Path) -> Path:
    directory = tmp_path / "eurik"
    directory.mkdir()
    write_xls(
        directory / "RegCoins_2026-01-01_10-00.xls",
        "Monnaie courante",
        REG_HEADER,
        [
            ["Allemagne", "2002-2003", "", 5.0, 1.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0],
            ["Belgique", 2008.0, "Albert II", 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0],
            ["Finlande", 2006.0, "Les erreurs", 0.0, "", "", "", "", "", "", ""],
            ["Atlantide", "2002-2026", "", 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0],
        ],
    )
    write_xls(
        directory / "CommCoins_2026-01-01_10-00.xls",
        "Commémorative 2€",
        COMM_HEADER,
        [
            ["", "Bulgarie", "", "?", 0.0],
            [2012.0, "Allemagne", "Normales", "Château de Neuschwanstein (Bavière)", 1.0],
            [2012.0, "Allemagne", "Série commune", "10e Anniversaire de l'euro", 4.0],
            [2015.0, "France", "Colorée", "Fête de la fédération (Variété: colorée)", 0.0],
            [2015.0, "France", "Normales", "Fête de la fédération", 1.0],
            [2015.0, "Pays-Bas", "Série com. (col.)", "Drapeau de l'UE (Variété: colorée)", 0.0],
            [2015.0, "Pays-Bas", "Série com. (col.)", "Drapeau de l'UE (Variété: colorée)", 0.0],
            [2027.0, "Saint Marin", "Normales", "Pièce annoncée", 0.0],
        ],
    )
    return directory


def coin_type(type_id, title, min_year, max_year, object_type=1):
    return {
        "id": type_id,
        "title": title,
        "min_year": min_year,
        "max_year": max_year,
        "object_type": {"id": object_type},
        "obverse_thumbnail": f"https://img/{type_id}-a.jpg",
        "reverse_thumbnail": f"https://img/{type_id}-r.jpg",
    }


class FakeSource:
    """Numista simulé : types par émetteur, millésimes par type ; compte les appels."""

    def __init__(self):
        self.types_by_issuer = {
            "allemagne": [
                coin_type(1, "2 euros (1re carte)", 2002, 2006),
                coin_type(2, "1 euro (1re carte)", 2002, 2006),
                coin_type(3, "1 deutsche mark", 1950, 2001),  # d'avant l'euro : ignoré
                coin_type(4, "10 euros Nebra", 2008, 2008, object_type=47),  # collection : ignoré
                coin_type(10, "2 euros Bavière", 2012, 2012, object_type=2),
                coin_type(11, "2 euros Introduction de l'euro (10 ans)", 2012, 2012, object_type=2),
            ],
            "belgique": [coin_type(20, "50 centimes Albert II (2e type)", 2008, 2008)],
            "france": [coin_type(30, "2 euros Fête de la fédération", 2015, 2015, object_type=2)],
        }
        self.issues_by_type = {
            # 2 € allemande : 2002 dans les 5 ateliers, plus une Belle Épreuve ; rien en 2003 -> 2003 retirée
            1: [
                {"id": 100 + i, "year": 2002, "gregorian_year": 2002, "mint_letter": m, "mintage": 1000}
                for i, m in enumerate("ADFGJ")
            ]
            + [
                {
                    "id": 199,
                    "year": 2002,
                    "gregorian_year": 2002,
                    "mint_letter": "A",
                    "comment": "Belle Épreuve",
                }
            ],
            # 1 € : seulement en coffret en 2003
            2: [
                {"id": 200, "year": 2002, "mintage": 5},
                {"id": 201, "year": 2003, "comment": "Brillant Universel"},
            ],
            20: [{"id": 300, "year": 2008, "gregorian_year": 2008, "mintage": 10}],
        }
        self.calls = 0

    async def types(self, issuer):
        self.calls += 1
        return self.types_by_issuer.get(issuer, [])

    async def issues(self, coin_type):
        self.calls += 1
        return self.issues_by_type.get(coin_type["id"], [])


def build(eurik_dir, source):
    export = read_exports(eurik_dir)
    return asyncio.run(build_catalog(export, source, date(2026, 12, 13)))


def test_read_exports(eurik_dir):
    export = read_exports(eurik_dir)
    assert [(r.country.code, r.year_from, r.year_to, r.label) for r in export.regular] == [
        ("DE", 2002, 2003, ""),
        ("BE", 2008, 2008, "Albert II"),
        ("FI", 2006, 2006, "Les erreurs"),
    ]
    assert export.regular[0].quantities == {200: 5, 100: 1, 50: 0, 20: 0, 10: 0, 5: 0, 2: 0, 1: 0}
    assert export.regular[2].quantities == {200: 0}  # cellules vides : la pièce n'existe pas
    assert export.regular[2].variant
    assert len(export.commemorative) == 7
    assert [s.reason for s in export.skipped] == [
        "pays inconnu « Atlantide »",
        "ligne sans année ou sans titre",
    ]
    germany_common = export.commemorative[1]
    assert germany_common.common and not germany_common.variant and germany_common.quantity == 4


def test_variant_and_country_rules():
    assert is_variant("Relief (variétés)") and is_variant("Série com. (col.)") and is_variant("Avec poinçon")
    assert not is_variant("Relief (normales)") and not is_variant("Série com. (nor.)")
    assert not is_variant("Photo (normales)") and is_variant("Photo (variétés)")
    assert country_by_name("Saint Marin").code == "SM" and country_by_name("GRECE").code == "GR"
    assert denomination_cents("2 euros (2e carte)") == 200
    assert denomination_cents("20 centimes") == 20
    assert denomination_cents("1 deutsche mark") is None
    kept = euro_types(
        [
            coin_type(1, "1 centime", 2002, 2026),
            coin_type(2, "10 euros Nebra", 2008, 2008),
            coin_type(3, "50 cents", 1983, 2004),
        ]
    )
    assert [t["id"] for t in kept] == [1]


def test_missing_export_files(tmp_path):
    with pytest.raises(EurikError, match="RegCoins_"):
        find_exports(tmp_path)


def test_catalog_without_numista(eurik_dir):
    catalog, report = build(eurik_dir, None)
    regular = [c for c in catalog["coins"] if c["kind"] == "regular"]
    # DE : 2 ans × 8 valeurs ; BE : 1 an × 8 ; FI variété : 1 case
    assert len(regular) == 16 + 8 + 1
    assert all(c["numista_type_id"] is None for c in catalog["coins"])
    assert report.fallback_cells == [] and report.absent_years == []
    assert "quantit" not in json.dumps(catalog)  # aucune donnée de ma collection


def test_catalog_with_numista(eurik_dir):
    source = FakeSource()
    catalog, report = build(eurik_dir, source)
    coins = {c["key"]: c for c in catalog["coins"]}

    de_2002_2e = coins["R:DE:2002:2002:200"]
    assert [m["mark"] for m in de_2002_2e["mints"]] == ["A", "D", "F", "G", "J"]
    assert de_2002_2e["mints"][0]["numista_issue_id"] == 100  # l'émission courante, pas la Belle Épreuve
    assert de_2002_2e["numista_type_id"] == 1 and not de_2002_2e["sets_only"]
    assert "R:DE:2002:2003:200" not in coins  # série connue de Numista, mais pas en 2003 : retirée
    assert coins["R:DE:2002:2003:100"]["sets_only"]  # 1 € 2003 : coffret seulement
    assert coins["R:DE:2002:2002:100"]["numista_issue_id"] == 200  # sans atelier : millésime direct
    assert coins["R:BE:2008:2008:50"]["numista_type_id"] == 20
    assert "DE 2003 200 c (série « - »)" in report.absent_years
    # Valeurs sans aucun type Numista : gardées en repli
    assert "DE 2002 50 c (série « - »)" in report.fallback_cells

    # Commémos : appariement un à un dans l'année (« 10 ans de l'euro » ne prend pas « Bavière »)
    by_title = {c["title"]: c for c in catalog["coins"] if c["kind"] == "commemorative"}
    assert by_title["Château de Neuschwanstein (Bavière)"]["numista_type_id"] == 10
    assert by_title["10e Anniversaire de l'euro"]["numista_type_id"] == 11
    assert (
        by_title["Fête de la fédération (Variété: colorée)"]["numista_type_id"] == 30
    )  # variété : même type
    assert by_title["Fête de la fédération (Variété: colorée)"]["variant"]
    assert by_title["Pièce annoncée"]["announced"]
    assert by_title["10e Anniversaire de l'euro"]["common"]
    # Deux lignes identiques (NL 2015 colorée) : clés distinctes et stables
    nl = sorted(c["key"] for c in catalog["coins"] if c["country"] == "NL")
    assert len(nl) == 2 and nl[1] == nl[0] + "#2"


def test_catalog_is_reproducible_and_parseable(eurik_dir):
    first, _ = build(eurik_dir, FakeSource())
    second, _ = build(eurik_dir, FakeSource())
    assert first["version"] == second["version"]  # même contenu -> même version : pas de refusion inutile
    text = dump_catalog(first)
    assert json.loads(text) == first
    assert text.count("\n") > len(first["coins"])  # une pièce par ligne (diff lisible)


def test_keys_stable_when_eurik_period_grows(eurik_dir, tmp_path):
    """Export de l'année suivante : la série « 2002-2003 » devient « 2002-2004 », les clés ne bougent pas."""
    first, _ = build(eurik_dir, None)
    later = tmp_path / "later"
    later.mkdir()
    write_xls(
        later / "RegCoins_2027-01-01_10-00.xls",
        "Monnaie courante",
        REG_HEADER,
        [
            ["Allemagne", "2002-2004", "", 5.0, 1.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0],
        ],
    )
    (later / "CommCoins_2027-01-01_10-00.xls").write_bytes(
        next(eurik_dir.glob("CommCoins_*.xls")).read_bytes()
    )
    second, _ = build(later, None)
    first_keys = {c["key"] for c in first["coins"] if c["country"] == "DE" and c["kind"] == "regular"}
    second_keys = {c["key"] for c in second["coins"] if c["country"] == "DE" and c["kind"] == "regular"}
    assert first_keys < second_keys  # mêmes clés, plus celles de 2004
    assert {c["key"] for c in second["series"]} >= {"DE:2002"}


def test_commemorative_keys_survive_title_fix(eurik_dir, tmp_path):
    published, _ = build(eurik_dir, FakeSource())
    old_key = next(
        c["key"] for c in published["coins"] if c.get("title") == "Château de Neuschwanstein (Bavière)"
    )

    fixed = tmp_path / "fixed"
    fixed.mkdir()
    (fixed / "RegCoins_2027-01-01_10-00.xls").write_bytes(next(eurik_dir.glob("RegCoins_*.xls")).read_bytes())
    write_xls(
        fixed / "CommCoins_2027-01-01_10-00.xls",
        "Commémorative 2€",
        COMM_HEADER,
        [
            [2012.0, "Allemagne", "Normales", "Château de Neuschwanstein en Bavière", 1.0],  # titre corrigé
            [2012.0, "Allemagne", "Série commune", "10e Anniversaire de l'euro", 4.0],
        ],
    )
    export = read_exports(fixed)
    rebuilt, report = asyncio.run(build_catalog(export, FakeSource(), date(2027, 1, 1), published["coins"]))
    keys = {c["title"]: c["key"] for c in rebuilt["coins"] if c["kind"] == "commemorative"}
    assert keys["Château de Neuschwanstein en Bavière"] == old_key
    assert len(report.reused_keys) == 1


@pytest.mark.parametrize(
    ("comment", "expected"),
    [
        ("Brillant Universel", True),
        ("BU Uniquement", True),
        ("Coffret UNC (Blister Maastricht)", True),
        ("(en) UNC set", True),
        ("(en) Type B; In sets only", True),
        ("Plaquettes UNC distribuée aux habitants de la principauté pour 3,88€", True),
        ("en set uniquement", True),
        ("(en) In mini sets", True),
        ("Holland coincard", True),
        ("UNC - Blister Maastricht", True),
        # Une partie seulement en coffret : le reste circule
        ("Dont 10 000 en set FDC", False),
        ("Dont 13 000 en set FDC et 2 000 en set BU", False),
        (
            "Les 6 000 séries de pièces circulantes correspondent aux 2 000 starterkits"
            " + 4 000 séries hors coffrets.",
            False,
        ),
        ("", False),
        ("(en) Type B", False),
        ("logo sous le manche de l'épée", False),
        ("(en) Circulation", False),
        ("(en) Malta Mint, Valletta", False),
    ],
)
def test_is_set_only(comment, expected):
    assert is_set_only({"comment": comment}) is expected


def _commemo(row: int, title: str, series: str = "Normales", country: str = "FR", year: int = 2014):
    return CommemorativeRow(row, year, BY_CODE[country], series, title, 1)


def _numista(type_id: int, title: str, year: int = 2014) -> dict:
    return {"id": type_id, "title": f"2 euros {title}", "min_year": year, "max_year": year}


def _links(rows, types) -> dict[str, int]:
    matched = _match_commemoratives(rows, types, Report())
    return {r.title: matched[r.row]["id"] for r in rows if r.row in matched}


def test_commemoratives_titre_court_et_jumeaux_colores():
    # « D-Day » ne prend pas le Sida (titre court) ; normale : type non coloré ; variété colorée : coloré
    rows = [
        _commemo(1, "Journée Mondiale contre le Sida"),
        _commemo(2, "70e Anniversaire du débarquement en Normandie, le 6 juin 1944"),
        _commemo(3, "Journée Mondiale contre le Sida (Variété: colorée)", series="Colorée"),
    ]
    types = [
        _numista(60800, "D-Day"),
        _numista(67264, "Sidaction (non colorée)"),
        _numista(67424, "Sidaction (colorée)"),
    ]
    assert _links(rows, types) == {
        "Journée Mondiale contre le Sida": 67264,
        "70e Anniversaire du débarquement en Normandie, le 6 juin 1944": 60800,
        "Journée Mondiale contre le Sida (Variété: colorée)": 67424,
    }


def test_commemoratives_repartition_globale_et_elimination():
    # « Mariage … Guillaume » ressemble à « Guillaume IV » : il ne le prend pas à la pièce Guillaume IV
    rows = [
        _commemo(
            1, "100 Ans depuis le décès de William IV, Grand Duc du Luxembourg", country="LU", year=2012
        ),
        _commemo(
            2, "Mariage du grand-duc héritier Guillaume et de la comtesse Stéphanie", country="LU", year=2012
        ),
        _commemo(3, "10e Anniversaire de l'euro", country="LU", year=2012),
    ]
    types = [
        _numista(28323, "Introduction de l'euro (10 ans)", 2012),
        _numista(41672, "Mariage princier", 2012),
        _numista(29640, "Grand-Duc Guillaume IV", 2012),
    ]
    links = _links(rows, types)
    assert links["Mariage du grand-duc héritier Guillaume et de la comtesse Stéphanie"] == 41672
    assert links["100 Ans depuis le décès de William IV, Grand Duc du Luxembourg"] == 29640
    # Élimination : titres sans rapport, mais seuls restés libres cette année-là
    rows = [
        _commemo(1, "Traité de l'Élysée", country="DE", year=2013),
        _commemo(2, "Monastère de Maulbronn au pays de Bade", country="DE", year=2013),
    ]
    types = [_numista(41786, "Traité de l'Élysée", 2013), _numista(42149, "Bade-Württemberg", 2013)]
    assert _links(rows, types)["Monastère de Maulbronn au pays de Bade"] == 42149
