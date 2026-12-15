# Obole — Plan v3 : ménage, images des pièces, puis fin de la synchro Numista

*Décision du 2026-12-15. La v2 (appli Android, phases A0 à A6) est en service. La v3 retire ce qui reste de la v1,
ferme deux pièges (signature, clé Numista dans l'APK), affiche enfin les images des pièces courantes et termine la
phase A7 (synchro Numista), reportée en dernier.*

## 1. Objectif

1. Un dépôt qui ne contient plus que ce qui sert : l'appli Android et l'outil catalogue (PC).
2. Une CI qui ne teste que ce qui existe, sans minutes Windows.
3. Aucun moyen de construire par erreur un APK release qui ne s'installe pas par-dessus l'appli publiée.
4. Les images Numista des pièces visibles partout où on regarde une pièce, euro courant compris.
5. La synchro Numista validée en vrai (phase A7 du plan v2).

## 2. Phases

> Règles inchangées : je m'arrête à la fin de chaque phase et ne commence la suivante qu'une fois la précédente
> poussée ; CI verte. Exception : B0 et B1 ont été faites ensemble, sur la branche `B0` (demande du 2026-12-15).

### Phase B0 — Ménage du dépôt

- **Retiré** (reste dans l'historique git, jusqu'au commit `7def89f`) :
  - `frontend/` (PWA de la v1) ;
  - le serveur FastAPI de `backend/` : routes, identification par IA, recadrage, re-classement, sauvegarde
    automatique, synchro Numista côté serveur, et leurs tests ;
  - les scripts du serveur et du poste v1 : `dev.sh`, `setup-ubuntu.sh`, `setup-windows.ps1`, `start-server.ps1`,
    `update-server.ps1`, `install-autostart.ps1`, `common.ps1`, `poc_identify.py`.
- **Gardé** dans `backend/` : l'outil catalogue (`catalog.py`, `eurik.py`, `euro.py`, `config.py`, `db.py`,
  `models.py`, client Numista réduit au catalogue). Base et cache inchangés (`data/obole.sqlite3`, même numéro de
  schéma : la migration 3 de la v1 est gardée vide). Dépendances retirées : FastAPI, Uvicorn, Pillow,
  python-multipart.
- **CI** : `ci.yml` ne garde que la recherche de marqueurs de conflit (toutes les PR) ; nouveau `catalogue.yml`
  (ruff + pytest, Ubuntu seul, seulement si `backend/` ou `scripts/` changent).
- **Signature** : sans les quatre variables `ANDROID_KEYSTORE_*`, `assembleRelease` échoue avant de commencer au lieu
  de signer en silence avec la clé de debug. La CI sans secrets garde son APK d'essai via
  `OBOLE_RELEASE_DEBUG_SIGNING=true` (jamais publié en Release).
- **Docs** : `README.md` réécrit pour l'appli et l'outil catalogue ; `.env.example` réduit à Numista et à la
  signature ; plan v1 rangé dans `docs/archive/OBOLE-PLAN-V1.md`.
- **Clé Numista** : le `.env` local ne la met plus que dans le build debug (« Obole dev ») ; un APK release construit
  en local ne la contient plus.
- **`--max-requests 0`** reconstruit le catalogue depuis le cache seul : le plafond est vérifié par le client Numista
  avant chaque envoi réseau, plus avant chaque lecture (qui pouvait venir du cache).
- Correctif au passage : `build_euro_catalog.py --out` hors du dépôt plantait à l'affichage final.
- **Fini quand :** CI verte ; le catalogue reconstruit depuis le cache est identique à celui de l'APK (vérifié le
  2026-12-15, 0 requête) ; `assembleRelease` sans clé échoue avec un message clair, le build debug marche.

### Phase B1 — Images des pièces

Constat : le catalogue a les vignettes Numista de 3 985 cases courantes sur 3 995, mais seule la liste Commémo les
affichait (petite vignette ronde) ; les grilles Euro et les panneaux n'avaient aucune image.
- **Panneaux** (case d'une année, type, commémo) : avers et revers (vignettes 180 px). Toucher une face l'agrandit
  avec la photo originale de Numista (~0,5 Mo, téléchargée seulement à ce moment-là, même cache disque).
- **Page d'un pays** : une vignette par série (côté national de la plus haute valeur, année la plus récente), pour
  distinguer Albert II, Philippe, la carte de 2007…
- **Pas d'image dans les cases de la grille** : 8 cases par ligne, illisibles en image, et on perdrait la lecture
  or / gris.
- Images Numista non disponibles hors ligne tant qu'elles n'ont pas été vues une fois.
- **Fini quand :** vérifié sur le téléphone (appli dev, 2026-12-15) : vignettes des séries belges, faces du 2 €
  Philippe et d'une commémo 2026, agrandissement net.

### Phase A7 — Synchro Numista (reprise du plan v2, §7 et §8 nonies)

Le code est écrit et testé (branche A7). Reste à faire par moi :
1. Saisir ma clé dans l'appli signée, **Comparer**.
2. Envoyer **une seule** pièce, la vérifier sur numista.com (fiche, année, atelier, état).
3. **Tout envoyer**, puis **Comparer** à nouveau.

- **Fini quand :** le push complet donne 0 erreur et le relancer n'envoie rien.
- Le format réel de la collection Numista (lecture et ajout) n'a jamais été vu : le premier envoi est aussi un test.

## 3. Écarté pour le moment (2026-12-15)

Idées proposées, non retenues pour la v3 ; à reprendre si le besoin apparaît :
- catalogue téléchargeable depuis une Release GitHub (sans nouvel APK) ;
- choix C1 / C2 dans l'aperçu d'import Eurik `.db` (voir plan v2, §8 octies) ;
- sauvegarde ZIP automatique planifiée vers un dossier choisi ;
- liste de manques partageable, vue des doubles à échanger ;
- synchro Numista dans les deux sens, prix et cotes, retour de la reconnaissance photo.
