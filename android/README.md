# Obole — appli Android (v2)

Collection de pièces euro, commémoratives, autres pièces et billets, **entièrement sur le téléphone** : pas de
serveur, export complet à tout moment. Plan et phases : [`../OBOLE-PLAN-V2.md`](../OBOLE-PLAN-V2.md).

> État : phases A0 à A6 faites (catalogue euro, import Eurik `.xls` et `.db`, Euro courant, Commémo, Pièces,
> Billets, export et sauvegarde). Synchro Numista (A7) écrite, à valider par un premier envoi réel : voir
> [`../OBOLE-PLAN-V3.md`](../OBOLE-PLAN-V3.md).

## 1. Créer la clé de signature (une seule fois)

Chaque APK doit être signé avec **la même clé**, sinon le téléphone refuse les mises à jour.
Garde le fichier `.jks` et son mot de passe en lieu sûr (gestionnaire de mots de passe) : si tu les perds, il
faudra désinstaller l'appli, **et donc ses données** (fais d'abord un export), pour installer les versions suivantes.

Depuis la racine du dépôt :
```sh
keytool -genkeypair -v -keystore obole.jks -alias obole \
  -keyalg RSA -keysize 4096 -validity 10000 -dname "CN=Obole"
base64 -w0 obole.jks > obole.jks.b64
```
Choisis un mot de passe quand `keytool` le demande (le même pour la clé et le fichier, c'est plus simple).
`*.jks` et `*.jks.b64` sont ignorés par git : ne les mets **jamais** dans le dépôt.

## 2. Ajouter les secrets dans GitHub

Dans le dépôt : **Settings › Secrets and variables › Actions › New repository secret**, quatre fois
(ou `gh secret set NOM < fichier` en ligne de commande) :

| Name | Secret |
|---|---|
| `ANDROID_KEYSTORE_BASE64` | le contenu de `obole.jks.b64` (une longue ligne) |
| `ANDROID_KEYSTORE_PASSWORD` | le mot de passe du fichier |
| `ANDROID_KEY_ALIAS` | `obole` |
| `ANDROID_KEY_PASSWORD` | le mot de passe de la clé (le même, si tu n'en as choisi qu'un) |

## 3. Construire l'APK (GitHub Actions)

Workflow `.github/workflows/android.yml`, lancé sur chaque **pull request** qui modifie `android/` :
- **Tests unitaires** (`./gradlew testDebugUnitTest`) ; en CI, un avertissement du compilateur Kotlin fait échouer ;
- **Android Lint** (`./gradlew lintDebug`) en mode strict (exceptions dans `app/lint.xml`) ;
- si les deux passent, **APK** signé dans les **artefacts** du passage.

Chaque **fusion sur `main`** qui modifie `android/` publie une Release `android-v2.0.N` avec `obole-2.0.N.apk`.
Lancement manuel : **Actions › Obole Android › Run workflow** (case « Publier une Release » pour une pré-version).
Sans les secrets, l'APK est signé avec une clé de debug et aucune Release n'est publiée.

## 4. Installer sur le téléphone

1. Sur le téléphone, connecté à GitHub (le dépôt est privé), ouvre **Releases** et télécharge le dernier `.apk`.
2. Ouvre le fichier. Android demande d'**autoriser l'installation d'applis inconnues** pour Chrome (ou le
   gestionnaire de fichiers) : accepte, reviens en arrière et touche **Installer**.
3. Sur Xiaomi, l'analyse de sécurité de HyperOS peut s'afficher : **Installer quand même**.

## Développement (PC + téléphone en USB)

Prérequis : JDK 21, SDK Android (`android/local.properties` : `sdk.dir=...`, ignoré par git), téléphone en
**débogage USB** (Options pour les développeurs) visible dans `adb devices`.

Depuis `android/` :
```sh
./gradlew testDebugUnitTest lintDebug   # contrôles de la CI
./gradlew installDebug                  # installe « Obole dev » sur le téléphone branché
```

Le build **debug** s'installe à côté de l'appli publiée : paquet `fr.obole.app.debug`, nommé « Obole dev », avec
ses propres données.

**Signature en local** : copie `.env.example` en `.env` (ignoré par git) et remplis-le (ou mets les mêmes
variables dans le `.env` à la racine du dépôt). Sans les quatre valeurs, `assembleRelease` **échoue** dès le départ :
un APK release signé avec la clé de debug ne s'installerait pas par-dessus l'appli publiée (il faudrait la
désinstaller, donc perdre ses données). Avant d'installer un APK construit en local par-dessus l'appli signée,
compare quand même les certificats : `apksigner verify --print-certs obole.apk`.

Organisation du code (`app/src/main/java/fr/obole/app/`) :
- `MainActivity.kt`, `OboleApp.kt` : points d'entrée ; `AppContainer` (dépendances) charge le catalogue au démarrage ;
- `data/db/` : base Room (`OboleDatabase`, schémas versionnés dans `app/schemas/`) ;
- `data/catalog/` : lecture de `assets/euro_catalog.json` et fusion dans la base (par `key`, sans jamais supprimer) ;
- `data/collection/` : modifications de ma collection depuis les écrans (`CollectionRepository`) ;
- `data/settings/` : réglages (DataStore) ;
- `data/eurik/` : lecteur `.xls` (`XlsReader`), parseur des exports Eurik et import dans ma collection (`EurikImporter`) ;
- `ui/` : écrans Compose (`AppRoot` : barre des 5 onglets ; `Tab` : liste des onglets ; `euro/` : pays, grille, panneau d'une case ;
  `commemo/` : liste des commémoratives, filtres, avancement par année ou par pays). Vignettes : Coil, cache disque
  `cache/thumbnails` (200 Mo max, hors sauvegarde Android) ;
- `ui/theme/` : thème sombre et or.

Tests de l'import Eurik : fichiers synthétiques dans `app/src/test/resources/eurik/` (régénérés par
`uv run --project backend python scripts/make_eurik_test_files.py`). `RealEurikFilesTest` lit en plus mes vrais
exports s'ils sont dans `data/eurik/` (jamais versionné) et écrit son bilan dans `app/build/eurik-real/` ; il est
ignoré ailleurs, en CI notamment.

## Catalogue euro (`app/src/main/assets/euro_catalog.json`)

« Tout ce qui existe » : séries et commémoratives d'Eurik, années et ateliers de Numista. Il est construit sur le PC
(`uv run --project backend python scripts/build_euro_catalog.py`, voir OBOLE-PLAN-V2.md) et ne contient aucune donnée
de ma collection. Le reconstruire (nouvelles commémos...) puis publier un APK : l'appli fusionne la nouvelle version
au démarrage, ma collection reste reliée aux mêmes pièces.

Sauvegarde Android (`res/xml/`) : base et réglages ; la clé Numista et les photos en sont exclues (les photos vont
dans la sauvegarde ZIP de l'appli, phase A6).
