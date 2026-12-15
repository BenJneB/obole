# Obole — Plan projet

*Application personnelle de collection de pièces et billets, avec identification par photo.*

> **Nom du projet : Obole** (l'obole était une petite pièce de la Grèce antique). Nom du dépôt : `obole`.

> Document à transmettre à Claude Code. Il décrit l'objectif, l'architecture, les choix techniques et un plan de réalisation par phases. Claude Code doit commencer par l'**Étape préliminaire** puis la **Phase 0 (POC)** et valider chaque critère d'acceptation avant de passer à la suite.

---

## 1. Objectif

Créer une application personnelle pour **consigner une collection de pièces et de billets**, avec **identification automatique par photo** :

1. Je prends en photo une pièce ou un billet (avers + revers) depuis mon téléphone.
2. Un **modèle d'IA local** analyse les photos et extrait les informations visibles (pays, valeur, année, inscriptions…).
3. L'application **croise ces informations avec le catalogue Numista** (API gratuite) et me propose les fiches les plus probables, avec leurs images.
4. Je confirme (ou corrige), j'ajoute l'état, la quantité, des notes, et l'objet est enregistré dans ma collection.

## 2. Contraintes non négociables

- **Gratuit** : aucun service payant, aucun abonnement, aucune carte bancaire.
- **Indépendant** : aucune dépendance à un compte d'IA en ligne. Le modèle tourne en local.
- **Données à moi** : tout est stocké localement (SQLite + dossier de photos), exportable en CSV/JSON à tout moment.
- **Fonctionne sans reconnaissance** : si le modèle ou Numista est indisponible, je peux toujours saisir un objet à la main.
- **Utilisable depuis mon téléphone Android** (Chrome), à la maison et à l'extérieur via Tailscale.
- **Développement sous Ubuntu, exécution du serveur sous Windows 11** : le code doit être multiplateforme (voir section 10).

## 3. Architecture

```mermaid
flowchart LR
    T[Téléphone<br/>PWA dans le navigateur] -- photos HTTPS --> B[Backend FastAPI<br/>sur le PC]
    B -- image + prompt --> O[Ollama<br/>modèle vision local]
    O -- JSON structuré --> B
    B -- recherche texte --> N[API Numista v3<br/>plan gratuit]
    N -- fiches candidates --> B
    B <--> D[(SQLite<br/>+ dossier photos)]
    B -- candidats + images --> T
```

Le PC fait office de serveur. Le téléphone n'est qu'un écran + appareil photo.

## 4. Choix techniques

| Couche | Choix | Raison |
|---|---|---|
| Frontend | **PWA** : React + TypeScript + Vite + `vite-plugin-pwa` | Installable sur l'écran d'accueil Android via Chrome, pas de store, mises à jour instantanées |
| Appareil photo | `<input type="file" accept="image/*" capture="environment">` | Ouvre directement l'appareil photo arrière sur Android ; pas besoin de `getUserMedia` |
| Backend | **Python 3.12 + FastAPI** + Uvicorn | Simple, rapide, bon écosystème IA |
| ORM / BDD | **SQLModel** (ou SQLAlchemy) + **SQLite** | Un seul fichier, facile à sauvegarder |
| IA locale | **Ollama** + modèle vision open source | Gratuit, hors ligne, API HTTP locale simple |
| Client HTTP | `httpx` (async) | Appels Ollama et Numista |
| Images | `Pillow` | Redimensionnement, rotation EXIF, miniatures |
| Gestion Python | `uv` | Environnement et dépendances reproductibles |
| Accès HTTPS depuis le téléphone | **Tailscale** (gratuit usage perso) avec `tailscale serve` | HTTPS valide sans config réseau, accès aussi hors de la maison |
| IDE | **VS Code** + extensions Python, ESLint, Claude Code | |

Le backend sert aussi les fichiers statiques du frontend compilé : en production, **un seul processus** à lancer.

### Pourquoi pas une appli Android native ?
Une appli Kotlin ou Flutter ajouterait un second projet à maintenir (Android Studio, build, signature, installation d'APK à chaque mise à jour) sans bénéfice réel ici : l'appli a de toute façon besoin du serveur pour l'IA. La PWA, servie par le backend, est à jour dès que le serveur l'est. Si une appli native devient utile plus tard, le backend restera identique.

### HTTPS
Le service worker (installation PWA) exige HTTPS hors `localhost`. Solution retenue : Tailscale (`tailscale serve --bg 8000`), qui fournit une URL `https://<machine>.<tailnet>.ts.net`. Alternative documentée : certificat local avec `mkcert` (plus pénible sur iPhone).

## 5. Modèle d'IA local

- Installer **Ollama**.
- Le modèle doit être **configurable** (variable `VISION_MODEL` dans `.env`), pour pouvoir en changer sans toucher au code.
### Matériel du serveur (PC portable Windows 11 Famille)
- CPU Intel Core i9-11900H (8 cœurs / 16 threads), **16 Go de RAM**
- **GPU NVIDIA GeForce RTX 3070 Laptop, 8 Go de VRAM** (pilote 581.57) + Intel UHD intégré
- Disque C: ~107 Go libres (stocker modèles, base et photos sur C:)

### Choix du modèle
Règle : le modèle doit tenir **entièrement dans les 8 Go de VRAM**, sinon il déborde sur le CPU et devient beaucoup plus lent. Il faut garder de la marge pour l'image et le contexte.

| Priorité | Modèle | Taille approx. | Commentaire |
|---|---|---|---|
| 1 | `qwen2.5vl:7b` | ~6 Go | Choix principal : très bon en lecture de texte sur image (OCR), multilingue, tient dans la VRAM |
| 1 bis | `qwen3-vl:8b` | ~6 Go | À tester s'il est disponible dans la bibliothèque Ollama : successeur probable |
| 2 | `gemma3:4b` | ~3,5 Go | Repli rapide si le premier est trop lent |
| — | `gemma3:12b`, `llama3.2-vision:11b` | ~8 Go | À éviter : trop justes pour 8 Go de VRAM |

Vérifier les noms exacts et tailles sur ollama.com au moment de l'installation. Le POC (Phase 0) doit comparer au moins deux modèles sur mes photos et mesurer le temps par identification (objectif : moins de 15 s sur le GPU).

Réglages Ollama recommandés : `OLLAMA_KEEP_ALIVE=30m` (garder le modèle chargé entre deux photos) ; un seul modèle chargé à la fois. Vérifier avec `ollama ps` que le modèle est bien « 100% GPU ».
- Utiliser la **sortie structurée** d'Ollama (paramètre `format` avec un JSON Schema) et `temperature: 0`.

### Schéma de sortie attendu du modèle

```json
{
  "object_type": "coin | banknote | token | unknown",
  "country": "France",
  "country_confidence": 0.9,
  "currency": "euro",
  "denomination_value": 2,
  "denomination_text": "2 euro",
  "year": 2012,
  "year_visible": true,
  "inscriptions": ["RÉPUBLIQUE FRANÇAISE", "2012"],
  "language_of_inscriptions": "fr",
  "description": "Pièce bimétallique, arbre stylisé dans un hexagone",
  "is_commemorative_guess": false,
  "search_keywords": ["2 euro", "France", "arbre"]
}
```

Règles du prompt : ne rien inventer, mettre `null` si une information n'est pas lisible, transcrire les inscriptions telles quelles. Envoyer avers **et** revers dans la même requête quand les deux photos existent. Redimensionner les images (côté long ≈ 1024 px) avant envoi.

## 6. Croisement avec Numista

- Documentation officielle : https://en.numista.com/api/doc/index.php
- Plan **gratuit** : 2 000 requêtes / mois. L'endpoint « recherche par image » est **payant : ne pas l'utiliser**.
- Base URL : à confirmer dans la doc, `https://api.numista.com/v3` ou `https://api.numista.com/api/v3` selon les sources (rendre la valeur configurable : `NUMISTA_BASE_URL`).
- La clé API est envoyée dans l'en-tête HTTP `Numista-API-Key`. Clé stockée dans `.env`, **jamais commitée**.
- Endpoints utiles (vérifier les paramètres exacts dans la doc) :
  - `GET /issuers` : liste des émetteurs (slugs comme `france`, `united-states`). **À télécharger une fois et mettre en cache local.**
  - `GET /types` : recherche (`q`, `issuer`, `category` = coin/banknote/exonumia, `year`, `lang`, `count`, `page`).
  - `GET /types/{id}` : détail d'une fiche (images, composition, dimensions…).

### Stratégie de recherche (économe en quota)

1. Convertir le pays retourné par le modèle en slug Numista via le cache local des émetteurs (correspondance floue, ex. `rapidfuzz`).
2. Requête précise : `q = denomination_text`, `issuer`, `category`, `year`.
3. Si 0 résultat : élargir (retirer l'année, puis remplacer `q` par d'autres mots-clés).
4. Maximum **3 requêtes de recherche par identification**.
5. Afficher les **5 meilleurs candidats** avec leur miniature, titre et numéro Numista (N#).
6. Ne récupérer le détail (`/types/{id}`) **que pour la fiche choisie**.

### Cache et quota
- Toute réponse Numista est mise en cache dans SQLite (clé = URL + paramètres), durée de vie longue (ex. 90 jours) : le catalogue change peu.
- Compteur de requêtes du mois affiché dans l'appli ; blocage avec message clair si le quota est presque atteint.
- Gestion du HTTP 429 (respect de `Retry-After`).

### Attribution
Afficher le N# Numista et un lien vers la fiche pour chaque objet identifié. Respecter les conditions d'utilisation de Numista.

## 7. Modèle de données (SQLite)

**items** (un objet de la collection)
- `id`, `object_type` (coin/banknote/token), `country`, `issuer_slug`, `denomination`, `currency`, `year`, `mint_mark`
- `numista_id` (nullable), `numista_title`, `numista_url`
- `condition` (grade : UNC, SUP, TTB, TB, B…), `quantity`, `acquired_date`, `acquired_price`, `estimated_value`, `storage_location`, `notes`, `tags`
- `identification_source` (ai_numista / manual), `ai_raw_json`
- `created_at`, `updated_at`

**photos** : `id`, `item_id`, `side` (obverse/reverse/other), `path`, `thumb_path`, `created_at`

**numista_cache** : `key`, `response_json`, `fetched_at`

**api_usage** : `month`, `numista_requests`

**issuers_cache** : `slug`, `name`, `name_fr` (pour la correspondance pays → slug)

Photos stockées dans `data/photos/<item_id>/`, miniatures générées à l'upload.

## 8. API backend (FastAPI)

| Méthode | Route | Rôle |
|---|---|---|
| POST | `/api/identify` | Reçoit 1–2 photos → appelle le modèle → interroge Numista → renvoie extraction IA + candidats |
| GET | `/api/numista/types/{id}` | Détail d'une fiche (via cache) |
| GET | `/api/numista/search?q=…` | Recherche manuelle dans Numista |
| POST | `/api/items` | Crée un objet (+ photos) |
| GET | `/api/items` | Liste avec filtres (pays, type, année, recherche texte) et tri |
| GET/PUT/DELETE | `/api/items/{id}` | Lire / modifier / supprimer |
| GET | `/api/stats` | Nombre d'objets, pays, valeur estimée totale |
| GET | `/api/export.csv` / `/api/export.json` | Export complet |
| GET | `/api/backup.zip` | Base SQLite + photos |
| GET | `/api/health` | État d'Ollama, de Numista, quota restant |

L'identification peut prendre du temps : prévoir un indicateur de progression côté frontend (étapes : « analyse de l'image », « recherche Numista »).

## 9. Écrans de la PWA

1. **Accueil / Collection** : grille de miniatures, recherche, filtres (pays, type, année), compteurs.
2. **Ajouter** : bouton photo avers, bouton photo revers, bouton « Identifier ». Lien « saisie manuelle ».
3. **Résultats** : ce que l'IA a lu (modifiable), puis la liste des candidats Numista avec images ; boutons « C'est celle-ci », « Aucune ne correspond » (→ recherche manuelle ou saisie libre).
4. **Fiche objet** : photos, infos Numista, champs perso (état, quantité, prix, emplacement, notes), édition.
5. **Statistiques** : par pays, par type, par décennie.
6. **Réglages** : état du serveur, modèle utilisé, quota Numista, export / sauvegarde.

Interface en français, pensée mobile d'abord (Android / Chrome), mode sombre.

## 10. Développement sous Ubuntu, exécution sous Windows

### Principe
- Le code est écrit et testé sous **Ubuntu**, poussé sur un **dépôt Git privé** (GitHub), puis récupéré sur **Windows** avec `git pull`.
- Le serveur de production tourne sur le PC Windows, avec Ollama pour Windows et le GPU NVIDIA.

### Règles de portabilité (obligatoires)
- Tous les chemins via `pathlib.Path`, jamais de `/` ou `\` en dur.
- Toute la configuration dans `.env` (lu par `pydantic-settings`), notamment :
  - `OLLAMA_URL` (par défaut `http://localhost:11434`)
  - `VISION_MODEL` (par défaut `qwen2.5vl:7b`)
  - `NUMISTA_API_KEY`
  - `DATA_DIR` (par défaut `./data`)
  - `HOST` / `PORT` (par défaut `127.0.0.1` / `8000`)
- Fichiers texte en UTF-8, fins de ligne gérées par `.gitattributes` (`* text=auto`, `*.ps1 text eol=crlf`, `*.sh text eol=lf`).
- Pas de dépendance Python nécessitant une compilation spécifique à Linux.
- Fournir les scripts dans les deux systèmes : `scripts/*.sh` (Ubuntu) et `scripts/*.ps1` (Windows).

### Utiliser l'IA pendant le développement sous Ubuntu
Trois cas, tous gérés par la seule variable `OLLAMA_URL` :
- **Ubuntu sous WSL2 sur le même PC** : Ollama Windows est joignable depuis WSL (adresse de l'hôte Windows, ou mode réseau « mirrored » de WSL).
- **Ubuntu sur une autre machine** : pointer vers Ollama du PC Windows via Tailscale (`http://<nom-pc-windows>:11434`), avec `OLLAMA_HOST=0.0.0.0` défini côté Windows.
- **Ubuntu en dual boot sur le même PC** : installer aussi Ollama sous Ubuntu (avec le pilote NVIDIA propriétaire), car Windows n'est pas allumé en même temps.

Les tests automatisés (`pytest`) mockent Ollama et Numista : ils ne nécessitent ni GPU ni réseau.

### Déploiement sur Windows
- `scripts/update-server.ps1` : `git pull`, `uv sync`, build du frontend (`npm ci` puis `npm run build`), redémarrage du serveur.
- `scripts/start-server.ps1` : lance `uv run uvicorn app.main:app --host 127.0.0.1 --port 8000` depuis `backend/`. **Avant de lancer**, il vérifie les réglages d'alimentation (`powercfg /query`) et affiche un avertissement bien visible si la mise en veille sur secteur ou l'action « fermer le capot » ne sont pas désactivées. Pendant que le serveur tourne, il empêche la mise en veille (API Windows `SetThreadExecutionState`).
- **Démarrage automatique** : tâche planifiée Windows (Planificateur de tâches, déclencheur « à l'ouverture de session ») qui exécute `start-server.ps1`. Fournir un script `scripts/install-autostart.ps1` qui crée cette tâche. (Windows Famille : pas de dépendance à des fonctions réservées à Windows Pro.)
- Ollama pour Windows démarre déjà automatiquement à l'ouverture de session.
- **Accès HTTPS depuis le téléphone** : `tailscale serve --bg 8000` sur le PC Windows (configuration persistante). URL d'accès : `https://<nom-pc>.<tailnet>.ts.net`.
- Le serveur écoute sur `127.0.0.1` uniquement : il n'est exposé qu'à travers Tailscale, pas au réseau local ni à Internet.
- PC portable : rester branché sur secteur et désactiver la mise en veille (et l'action « fermer le capot ») quand il sert de serveur.

## 11. Plan de réalisation

### Étape préliminaire — Scripts d'installation et README
- Créer `scripts/setup-ubuntu.sh`, `scripts/setup-windows.ps1`, `.env.example`, `.gitignore`, `.gitattributes` et un premier `README.md` (section 13).
- Me demander de lancer le script Ubuntu et de partager son résumé ; corriger les scripts si besoin.
- Me rappeler de cloner le dépôt sur Windows et d'y lancer le script Windows.

### Phase 0 — POC identification (en ligne de commande, sans interface)
- **Avant de lancer le POC : me rappeler de préparer les photos de test** (voir section « Rappels »).
- Script `scripts/poc_identify.py <photo_avers> [photo_revers]` :
  - envoie les images à Ollama avec le schéma JSON ;
  - affiche l'extraction ;
  - interroge Numista et affiche les 5 candidats (N#, titre, URL).
- **Critères d'acceptation** : sur 10 photos de test de ma collection (pièces et billets), le bon objet figure dans les 5 candidats pour au moins 6 d'entre eux. Mesurer le temps moyen par identification. Comparer au moins 2 modèles.

### Phase 1 — Backend MVP
- FastAPI, SQLModel, migrations simples, routes `identify`, `items`, `export`.
- Cache Numista + compteur de quota.
- Tests `pytest` (Numista et Ollama mockés).

### Phase 2 — PWA MVP
- **Avant le premier test sur téléphone : me rappeler la checklist Android** (voir section « Rappels »).
- Écrans Collection, Ajouter, Résultats, Fiche.
- Build servi par FastAPI. Installation sur l'écran d'accueil via Tailscale HTTPS.
- **Critère** : depuis mon téléphone, photographier une pièce et l'ajouter à la collection en moins d'une minute.

### Phase 3 — Confort
- Saisie rapide en série (enchaîner plusieurs objets).
- Statistiques, filtres avancés, tags.
- Détection de doublons (même N# déjà présent → proposer d'augmenter la quantité).
- Sauvegarde ZIP automatique planifiée.

### Phase 4 — Optionnel
- Re-classement des candidats : envoyer au modèle la photo + les miniatures des 5 candidats et lui demander lequel correspond le mieux.
- Recadrage automatique de la pièce sur la photo.
- Synchronisation avec ma collection sur le site Numista (l'API propose un accès aux collections via OAuth ; à vérifier).

## 12. Structure du dépôt

```
obole/
├── backend/
│   ├── app/
│   │   ├── main.py
│   │   ├── config.py          # lecture .env
│   │   ├── models.py          # SQLModel
│   │   ├── routes/
│   │   ├── services/
│   │   │   ├── vision.py      # client Ollama + prompt + schéma
│   │   │   ├── numista.py     # client + cache + quota
│   │   │   └── matching.py    # pays → slug, stratégie de recherche
│   │   └── storage.py         # photos, miniatures
│   ├── tests/
│   └── pyproject.toml
├── frontend/
│   ├── src/
│   ├── vite.config.ts
│   └── package.json
├── scripts/
│   ├── setup-ubuntu.sh        # installation/vérification du poste de dev
│   ├── setup-windows.ps1      # installation/vérification du serveur
│   ├── poc_identify.py
│   ├── dev.sh                 # Ubuntu : backend + frontend en mode dev
│   ├── start-server.ps1       # Windows : lancer le serveur
│   ├── update-server.ps1      # Windows : pull + sync + build + redémarrage
│   └── install-autostart.ps1  # Windows : tâche planifiée au démarrage
├── data/                      # ignoré par git : base + photos
├── .env.example
├── .gitattributes
├── .gitignore
└── README.md                  # installation pas à pas
```

## 13. Prérequis et scripts d'installation (à créer par Claude Code)

**Déjà fait à la main** sur Ubuntu : Git, clonage du dépôt `obole`, installation de Claude Code. Tout le reste doit être automatisé par deux scripts que **Claude Code crée en premier** (Étape préliminaire, avant la Phase 0).

### Exigences communes
- **Idempotents** : relançables sans risque, ils vérifient chaque outil et n'installent que ce qui manque.
- Affichent clairement chaque étape et un **résumé final** (OK / installé / à faire), avec les actions manuelles restantes.
- Ne demandent jamais de secret en clair dans la console ; la clé Numista va dans `.env` (créé à partir de `.env.example` s'il n'existe pas).
- Le modèle est un paramètre (défaut `qwen2.5vl:7b`).

### `scripts/setup-ubuntu.sh` (poste de dev)
- Paquets apt : git, curl, ca-certificates, build-essential, gh (GitHub CLI).
- uv (installeur officiel astral.sh), puis `uv python install 3.12`.
- Node.js LTS via nvm.
- VS Code (snap) + extensions Python, Ruff, ESLint, Prettier.
- Vérification de Claude Code (`claude --version`).
- Tailscale (installeur officiel) ; indiquer `sudo tailscale up` si non connecté.
- Option `--with-ollama` (cas dual boot) : vérifier le pilote NVIDIA (`nvidia-smi`, sinon conseiller `sudo ubuntu-drivers install`), installer Ollama, télécharger le modèle.
- Configurer `git config --global user.name/user.email` s'ils manquent ; vérifier `gh auth status`.

### `scripts/setup-windows.ps1` (serveur)
- Lançable sans droits administrateur : `powershell -ExecutionPolicy Bypass -File .\scripts\setup-windows.ps1`.
- **Messages en ASCII sans accents** (PowerShell 5.1 lit mal l'UTF-8 sans BOM), ou fichier enregistré en UTF-8 avec BOM.
- Installer via **winget** : `Git.Git`, `astral-sh.uv`, `OpenJS.NodeJS.LTS`, `GitHub.cli`, `Ollama.Ollama`, `tailscale.tailscale` ; recharger le PATH de la session après installation.
- `uv python install 3.12`.
- Vérifier le GPU (`nvidia-smi`).
- Variables d'environnement utilisateur : `OLLAMA_KEEP_ALIVE=30m` ; option `-RemoteOllama` → `OLLAMA_HOST=0.0.0.0`. Redémarrer Ollama si elles ont changé, puis attendre qu'il réponde sur `http://localhost:11434/api/version`.
- Télécharger le modèle s'il manque, faire un essai, afficher `ollama ps` et rappeler de vérifier « 100% GPU ».
- **Alimentation** (après confirmation) : `powercfg /change standby-timeout-ac 0`, `powercfg /setacvalueindex SCHEME_CURRENT SUB_BUTTONS LIDACTION 0`, `powercfg /setactive SCHEME_CURRENT`.
- Vérifier la connexion Tailscale et `gh auth status` ; configurer l'identité Git si besoin.

### README
Le README détaille, pas à pas et pour un débutant :
1. les étapes manuelles (comptes Numista, Tailscale, GitHub ; obtention de la clé Numista) ;
2. comment lancer chaque script, ses options, et comment lire son résumé ;
3. ce que fait chaque script, outil par outil ;
4. comment régler à la main ce que le script n'a pas pu faire (variables d'environnement Windows, alimentation, Tailscale) ;
5. lancer l'appli en dev (Ubuntu) et en production (Windows), mettre à jour le serveur, sauvegarder les données.

Claude Code tient scripts et README à jour dès qu'une dépendance système est ajoutée.

## 14. Rappels à me faire (Claude Code)

Je risque d'oublier ces points : les rappeler **au bon moment**, de façon visible.

**À chaque déploiement ou mise à jour du serveur Windows** — alimentation :
- PC branché sur secteur ;
- mise en veille sur secteur : **jamais** ;
- fermer le capot : **ne rien faire** ;
- vérifier que `ollama ps` affiche 100 % GPU après la première identification.

**Avant la Phase 0** — photos de test :
- 10 à 15 objets, **avers et revers**, pièces **et** billets, faciles (euros récents) et difficiles (anciennes, usées, alphabets étrangers) ;
- bonne lumière, fond uni, photo de près, objet bien net ;
- à déposer dans `data/test-photos/`, nommées `01_avers.jpg`, `01_revers.jpg`, `02_avers.jpg`… ;
- noter dans `data/test-photos/attendu.csv` la bonne réponse (numéro Numista si connu) pour mesurer automatiquement le taux de réussite.

**Avant le premier test sur le téléphone (Phase 2)** — checklist Android :
- installer l'appli **Tailscale** depuis le Play Store et se connecter avec le même compte ;
- ouvrir l'URL `https://<nom-pc>.<tailnet>.ts.net` dans **Chrome** ;
- menu ⋮ → **Installer l'application** (ou « Ajouter à l'écran d'accueil ») ;
- autoriser l'accès à l'appareil photo lors de la première photo.

## 15. Consignes pour Claude Code

- Commencer par l'**Étape préliminaire** (scripts + README), puis la **Phase 0**. S'arrêter à la fin de chaque étape pour que je teste avant de continuer.
- Afficher les **rappels de la section 14** aux moments indiqués, même si je ne les demande pas.
- Lire la documentation officielle de l'API Numista avant d'écrire le client ; ne pas deviner les noms de paramètres.
- Vérifier les modèles vision disponibles dans Ollama au moment de l'installation.
- Secrets uniquement dans `.env` ; fournir `.env.example`.
- `data/` dans `.gitignore`.
- Code et commentaires lisibles ; messages d'interface en français.
- Respecter les règles de portabilité de la section 10 : tout code doit tourner à l'identique sous Ubuntu et Windows 11.
- Le README doit expliquer à un débutant, en deux parties (Ubuntu pour le développement, Windows pour le serveur) : installer Python/uv, Node, Ollama, télécharger le modèle, obtenir une clé Numista, configurer Tailscale, lancer l'appli, l'installer sur le téléphone Android, mettre à jour le serveur, sauvegarder ses données.
- Toujours prévoir un repli manuel quand l'IA ou Numista échoue.

## 16. Limites connues

- Les modèles locaux se trompent plus souvent que les grands modèles en ligne, surtout sur les pièces usées, anciennes ou en alphabet non latin. La confirmation humaine reste nécessaire : c'est voulu.
- Le quota Numista gratuit (2 000 requêtes/mois) suffit pour un usage personnel grâce au cache, mais pas pour une numérisation massive en une seule fois : étaler sur plusieurs jours si besoin.
- Le PC portable Windows doit être allumé (et branché) pour utiliser l'application. Pistes futures si gênant : consultation en lecture seule de la collection hors ligne dans la PWA (cache du service worker), ou file d'attente de photos à identifier plus tard.
- 16 Go de RAM système : éviter de lancer des applications lourdes (jeux, montage vidéo) en même temps qu'une session d'identification.
