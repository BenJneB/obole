"""Fichiers Eurik synthétiques pour les tests de l'appli Android (lecteur .xls et import, phase A2).

Aucune donnée de ma collection : pays, séries et titres inventés ou génériques, quantités arbitraires.
Assez de textes pour que la table des chaînes (SST) déborde sur des enregistrements CONTINUE, avec des
accents (Latin-1) et des « € » (UTF-16) de part et d'autre des coupures.

Usage : uv run --project backend python scripts/make_eurik_test_files.py
"""

from pathlib import Path

import xlwt

OUT = Path(__file__).resolve().parents[1] / "android/app/src/test/resources/eurik"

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


def write(path: Path, sheet_name: str, header: list, rows: list[list]) -> None:
    book = xlwt.Workbook(encoding="utf-8")
    sheet = book.add_sheet(sheet_name)
    for c, value in enumerate(header):
        sheet.write(0, c, value)
    for r, row in enumerate(rows, start=1):
        for c, value in enumerate(row):
            if value is not None:
                sheet.write(r, c, value)
    book.save(str(path))


def main() -> None:
    OUT.mkdir(parents=True, exist_ok=True)
    regular = [
        ["Allemagne", "2002-2026", "", 5.0, 5.0, 4.0, 3.0, 2.0, 1.0, 0.0, 0.0],
        ["Belgique", "2008", "Albert II", 1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0],
        [
            "Belgique",
            "2008",
            "Les erreurs",
            1.0,
            None,
            None,
            None,
            None,
            None,
            None,
            None,
        ],  # variété, 2 € seule
        ["Saint Marin", "2002-2017", "Séries 1", 2.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0],  # alias du pays
        ["Atlantide", "2002", "", 1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0],  # pays inconnu
        ["France", "vers 2002", "", 1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0],  # années illisibles
    ]
    write(OUT / "RegCoins_2026-12-13_10-00.xls", "Monnaie courante", REG_HEADER, regular)

    commemorative = [
        [2012.0, "Allemagne", "Normales", "Château de Neuschwanstein (Bavière)", 5.0],
        [2012.0, "Allemagne", "Série commune", "10e Anniversaire de l'euro", 1.0],
        [
            2015.0,
            "Pays-Bas",
            "Série com. (col.)",
            "30e anniversaire du drapeau de l'UE - variété colorée",
            1.0,
        ],
        [
            2015.0,
            "Pays-Bas",
            "Série com. (col.)",
            "30e anniversaire du drapeau de l'UE - variété colorée",
            2.0,
        ],
        [2027.0, "France", "Normales", "Pièce annoncée 2 € — titre provisoire", 0.0],
        ["", "Bulgarie", "", "?", 0.0],  # ligne vide d'Eurik
        [2020.0, "Atlantide", "Normales", "Pays inconnu", 1.0],
    ]
    # Remplissage : ~600 lignes uniques pour dépasser 8 224 octets de chaînes (SST + CONTINUE)
    for i in range(600):
        title = (
            f"Commémorative n°{i} — 2 € « édition spéciale »"
            if i % 3 == 0
            else f"Pièce de test numéro {i} éè"
        )
        commemorative.append([2004.0 + i % 20, "Finlande", "Normales", title, float(i % 3)])
    write(OUT / "CommCoins_2026-12-13_10-00.xls", "Commémorative 2€", COMM_HEADER, commemorative)
    print(f"Écrit dans {OUT}")


if __name__ == "__main__":
    main()
