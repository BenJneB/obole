# Obole

*Application Android personnelle de collection : euro courant, 2 € commémoratives, autres pièces et billets.*

Toutes les données restent sur le téléphone, sans serveur ni compte. On peut tout exporter à tout moment (CSV, JSON,
sauvegarde ZIP restaurable). Le catalogue euro (« tout ce qui existe ») est livré dans l'APK : il est construit sur le
PC à partir des exports Eurik et de l'API Numista.

```
PC (à chaque mise à jour du catalogue)                 Téléphone
  exports Eurik .xls ─┐                                  Appli Obole (Kotlin + Compose, Room)
  API Numista ────────┴─▶ scripts/build_euro_catalog.py ──▶ euro_catalog.json (dans l'APK)
                                                         ├─ import Eurik (.xls / .db) sur le téléphone
                                                         ├─ recherche et synchro Numista (clé dans Réglages)
                                                         └─ export / sauvegarde via le partage Android
```

## Contenu du dépôt

| Dossier | Rôle |
|---|---|
| [`android/`](android/README.md) | L'appli : construire, signer, installer, développer. **Commencer par là.** |
| `backend/` | Outil catalogue en Python : client Numista (cache SQLite + quota), lecture des exports Eurik, construction du catalogue. |
| `scripts/` | `build_euro_catalog.py` (construit le catalogue), `make_eurik_test_files.py` (fichiers Eurik synthétiques des tests Android). |
| `data/` | Données locales, **jamais versionnées** : exports Eurik, cache Numista, rapport du catalogue. |
| `docs/archive/` | Plan de la v1 (serveur + PWA + IA), abandonnée. |

Plans : [`OBOLE-PLAN-V2.md`](OBOLE-PLAN-V2.md) (l'appli Android, phases A0 à A7) et
[`OBOLE-PLAN-V3.md`](OBOLE-PLAN-V3.md) (ménage, images des pièces, puis fin de la synchro Numista).

## Clé Numista

1. Crée un compte sur <https://fr.numista.com>, puis demande une **clé API** pour un usage personnel (lien « API » en
   bas de page). Le plan gratuit donne **2 000 requêtes par mois**.
2. **Téléphone** : Réglages de l'appli → clé Numista. Elle reste sur le téléphone, hors des sauvegardes.
3. **PC** (outil catalogue) : copie `.env.example` en `.env` et remplis `NUMISTA_API_KEY=`. `.env` n'est jamais
   versionné.

> ⚠️ La clé est un **secret** : ne la colle jamais dans un fichier suivi par git, un ticket ou une capture d'écran.
> N'utilise pas l'endpoint Numista de « recherche par image » : il est **payant**.

## Outil catalogue (PC)

Prérequis : [uv](https://docs.astral.sh/uv/) (`curl -LsSf https://astral.sh/uv/install.sh | sh`). Python et les
dépendances sont installés par uv, aux versions de `backend/uv.lock`.

1. Mets les exports Eurik les plus récents (`RegCoins_*.xls`, `CommCoins_*.xls`) dans `data/eurik/`.
2. Depuis la racine du dépôt :
   ```sh
   uv run --project backend python scripts/build_euro_catalog.py                 # Eurik + Numista
   uv run --project backend python scripts/build_euro_catalog.py --no-numista    # Eurik seul, 0 requête
   uv run --project backend python scripts/build_euro_catalog.py --max-requests 300
   uv run --project backend python scripts/build_euro_catalog.py --max-requests 0     # cache seul, 0 requête
   ```
   - Les réponses Numista sont en cache (`data/obole.sqlite3` ; 90 jours, 2 ans pour les millésimes des types qui ne sont plus frappés) : relancer ne redemande que ce qui manque.
   - Le script s'arrête proprement au plafond ou au quota du mois ; relancé, il reprend où il en était.
3. Résultat : `android/app/src/main/assets/euro_catalog.json` et le rapport `data/eurik/catalog-report.txt`.
4. Publie un nouvel APK : l'appli fusionne le catalogue au démarrage, sans jamais retirer une pièce de ma collection.

Contrôles (les mêmes que la CI) :
```sh
cd backend && uv run ruff check . ../scripts && uv run pytest
```

## Intégration continue (GitHub Actions)

| Workflow | Quand | Quoi |
|---|---|---|
| `android.yml` | PR qui touche `android/`, fusion sur `main` | tests, Android Lint, APK signé ; Release sur `main` |
| `catalogue.yml` | PR qui touche `backend/` ou `scripts/` | ruff + pytest (Numista simulé), Ubuntu |
| `ci.yml` | chaque PR | marqueurs de conflit Git oubliés |

## Historique

- **v1** (novembre 2026) : serveur FastAPI sur un PC Windows, PWA, identification par photo avec un modèle d'IA local
  (Ollama) puis Numista. Abandonnée : sur de vraies photos de téléphone, la lecture des pièces par le modèle restait
  trop peu fiable. Son code est dans l'historique git (jusqu'au commit `7def89f`) ; son plan est dans
  `docs/archive/`.
- **v2** (décembre 2026) : l'appli Android autonome (`android/`).
- **v3** : ménage du dépôt, images des pièces, puis fin de la synchro Numista.
