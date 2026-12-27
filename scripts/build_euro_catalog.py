"""Obole v2 — construit le catalogue euro livré dans l'appli Android (phase A1).

Lancer depuis la racine du dépôt :

  uv run --project backend python scripts/build_euro_catalog.py
  uv run --project backend python scripts/build_euro_catalog.py --no-numista      # Eurik seul, 0 requête
  uv run --project backend python scripts/build_euro_catalog.py --max-requests 300
  uv run --project backend python scripts/build_euro_catalog.py --max-requests 0     # cache seul, 0 requête

Entrées : les exports Eurik les plus récents de data/eurik/ (RegCoins_*.xls, CommCoins_*.xls).
Sorties :
  - android/app/src/main/assets/euro_catalog.json : le catalogue (sans quantité : ma collection n'y est pas) ;
  - data/eurik/catalog-report.txt : cases sans millésime Numista, rattachements incertains, commémos seules.

Numista : réponses en cache (base SQLite de DATA_DIR) : relancer ne recompte que ce qui manque. Le script
s'arrête proprement à --max-requests ou au quota du mois ; le relancer reprend là où il s'était arrêté.
"""

import argparse
import asyncio
import json
import sys
from datetime import date
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(REPO_ROOT / "backend"))

from app.catalog import Report, build_catalog, dump_catalog  # noqa: E402
from app.config import get_settings  # noqa: E402
from app.db import init_db, make_engine  # noqa: E402
from app.eurik import EurikError, read_exports  # noqa: E402
from app.services.numista import (  # noqa: E402
    OBJECT_TYPE_COINS,
    NumistaClient,
    NumistaError,
    NumistaNotFound,
)

if hasattr(sys.stdout, "reconfigure"):
    sys.stdout.reconfigure(encoding="utf-8")  # console Windows

CATALOG_PATH = REPO_ROOT / "android" / "app" / "src" / "main" / "assets" / "euro_catalog.json"
PAGE_SIZE = 100  # maximum de l'API


def shown(path: Path) -> Path:
    """Chemin à afficher : relatif à la racine du dépôt s'il y est (--out peut en sortir)."""
    path = path.resolve()
    return path.relative_to(REPO_ROOT) if path.is_relative_to(REPO_ROOT) else path


class ClientSource:
    """Données Numista pour app.catalog, via le client du projet (cache, quota et plafond de requêtes)."""

    def __init__(self, client: NumistaClient):
        self.client = client

    async def types(self, issuer: str) -> list[dict]:
        found: list[dict] = []
        page = 1
        while True:
            data = await self.client.search_types(
                issuer=issuer,
                object_type=OBJECT_TYPE_COINS,
                date="1999-2030",
                lang="fr",
                count=PAGE_SIZE,
                page=page,
            )
            found += data.get("types", [])
            if len(found) >= data.get("count", 0) or not data.get("types"):
                break
            page += 1
        print(f"  {issuer} : {len(found)} types  [{self.client.network_requests} requêtes]")
        return found

    async def issues(self, coin_type: dict) -> list[dict]:
        type_id = coin_type["id"]
        try:
            return await self.client.type_issues(type_id, lang="fr", max_year=coin_type.get("max_year"))
        except NumistaNotFound:
            # Type supprimé ou fusionné sur Numista : aucun millésime, sans bloquer la construction
            print(f"  N#{type_id} : millésimes introuvables (404), ignoré")
            return []


def write_report(report: Report, path: Path, requests: int) -> None:
    sections = [
        ("Séries × valeurs inconnues de Numista : années gardées (à vérifier)", report.fallback_cells),
        ("Années absentes de Numista dans une série connue : non émises, retirées", report.absent_years),
        ("Rattachements incertains", report.ambiguous),
        ("Commémoratives non reliées à Numista (pas de vignette ni de N#)", report.unmatched_commemoratives),
        ("Types Numista hors de toute série Eurik", report.unused_types),
        ("Clés de commémos publiées reprises (titre modifié dans Eurik)", report.reused_keys),
    ]
    lines = [f"Requêtes Numista envoyées : {requests}", ""]
    for title, items in sections:
        lines += [f"## {title} ({len(items)})", *(f"- {item}" for item in items), ""]
    path.write_text("\n".join(lines), encoding="utf-8")


async def main() -> int:
    parser = argparse.ArgumentParser(
        description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter
    )
    parser.add_argument("--eurik-dir", type=Path, default=REPO_ROOT / "data" / "eurik")
    parser.add_argument("--out", type=Path, default=CATALOG_PATH)
    parser.add_argument(
        "--no-numista", action="store_true", help="catalogue tiré d'Eurik seul (années de repli)"
    )
    parser.add_argument(
        "--max-requests", type=int, default=900,
        help="plafond de requêtes Numista envoyées (défaut 900 ; 0 = cache seul)",
    )
    args = parser.parse_args()

    try:
        export = read_exports(args.eurik_dir)
    except EurikError as exc:
        print(f"Erreur : {exc}")
        return 1
    print(
        f"Eurik : {len(export.regular)} séries courantes, {len(export.commemorative)} commémoratives, "
        f"{len(export.skipped)} lignes ignorées"
    )
    for skipped in export.skipped:
        print(f"  ignorée : {skipped.file} ligne {skipped.row} ({skipped.reason})")

    source = None
    client = None
    if not args.no_numista:
        settings = get_settings()
        engine = make_engine(settings.data_path)
        init_db(engine, settings.data_path)
        client = NumistaClient(
            settings.numista_api_key.get_secret_value(),
            settings.numista_base_url,
            engine,
            settings.numista_monthly_quota,
            # Vérifié avant chaque envoi réseau seulement : avec 0, reconstruction depuis le cache
            max_network_requests=args.max_requests,
        )
        print(f"Numista : {client.used_this_month()}/{client.monthly_quota} requêtes ce mois-ci au départ")
        source = ClientSource(client)

    try:
        previous = json.loads(args.out.read_text(encoding="utf-8"))["coins"] if args.out.is_file() else []
        catalog, report = await build_catalog(export, source, date.today(), previous)
    except NumistaError as exc:
        done = client.network_requests if client else 0
        print(
            f"\nArrêt : {exc} ({done} requêtes envoyées). Relancer plus tard : le cache reprend où on en est."
        )
        return 2
    requests = client.network_requests if client else 0

    args.out.parent.mkdir(parents=True, exist_ok=True)
    args.out.write_text(dump_catalog(catalog), encoding="utf-8")
    report_path = args.eurik_dir / "catalog-report.txt"
    write_report(report, report_path, requests)

    regular = [c for c in catalog["coins"] if c["kind"] == "regular"]
    commemorative = [c for c in catalog["coins"] if c["kind"] == "commemorative"]
    print(f"\nCatalogue {catalog['version']} -> {shown(args.out)}")
    print(
        f"  {len(catalog['series'])} séries, {len(regular)} cases courantes "
        f"({sum(bool(c['mints']) for c in regular)} avec ateliers, "
        f"{sum(c['numista_type_id'] is not None for c in regular)} reliées à Numista), "
        f"{len(commemorative)} commémoratives "
        f"({sum(c['numista_type_id'] is not None for c in commemorative)} reliées à Numista)"
    )
    print(
        f"  Rapport : {shown(report_path)} — {len(report.fallback_cells)} cases de repli, "
        f"{len(report.absent_years)} années non émises retirées, "
        f"{len(report.ambiguous)} incertitudes, {len(report.unmatched_commemoratives)} commémos non reliées"
    )
    if client:
        print(
            f"  Numista : {requests} requêtes envoyées, "
            f"{client.used_this_month()}/{client.monthly_quota} ce mois-ci"
        )
    return 0


if __name__ == "__main__":
    sys.exit(asyncio.run(main()))
