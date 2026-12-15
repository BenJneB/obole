# Obole — Plan v2 : appli Android autonome (collection euro + onglets)

*Décision du 2026-12-13 : plus de serveur. Obole devient une **appli Android native**, toutes les données sur le téléphone, avec **export complet** à tout moment. La reconnaissance photo/IA est abandonnée pour le moment.*

## 1. Objectif

1. Importer ma collection **Eurik** (euro courant + 2 € commémoratives).
2. Des écrans **inspirés d'Eurik** (même ergonomie, sans reprendre leurs visuels ni leur marque) qui montrent **tout ce qui existe** avec **ma collection par-dessus** : possédé / manquant / quantité / % de complétion.
3. Deux autres onglets : **Autres pièces** et **Billets**.
4. **Export** : CSV, JSON et sauvegarde complète ZIP (base + photos), plus la restauration.
5. **Synchro Numista** dans un seul sens (Obole → Numista), en ajout uniquement, avec aperçu.

### Contraintes
- Gratuit, sans compte ni serveur. **Tout marche hors ligne**, sauf les appels Numista.
- Les données m'appartiennent : export lisible (CSV/JSON) et sauvegarde restaurable.
- APK construit par GitHub Actions (comme FreeDrop), installable sans Play Store.
- Quota Numista gratuit : 2 000 requêtes/mois.

### Hors périmètre
- Reconnaissance photo / IA, serveur, Play Store.
- Accès depuis le PC et sauvegarde sur le PC : inutiles, le téléphone suffit. Les exports vont où je veux via le partage Android (Drive, mail, Téléchargements…).
- Synchro Numista dans les deux sens.
- Coffrets BU/BE, coincards, prix et cotes.

## 2. Architecture

```mermaid
flowchart LR
    subgraph PC["PC (à chaque mise à jour du catalogue)"]
        X[Exports Eurik .xls] --> S[scripts Python du dépôt]
        N[API Numista] --> S
        S --> C[euro_catalog.json<br/>dans l'APK]
    end
    subgraph TEL[Téléphone]
        A[Appli Obole<br/>Kotlin + Compose] <--> R[(Room<br/>+ photos)]
        A -- push / recherche --> N2[API Numista]
        A -- export / sauvegarde --> F[Fichiers : Drive, Téléchargements...]
    end
    C --> A
    E[Exports Eurik .xls<br/>sur le téléphone] -- sélection des fichiers --> A
```

- **Le catalogue euro est livré dans l'APK**, construit sur le PC.
  - L'appli n'a jamais besoin de Numista pour afficher les grilles, et ne consomme pas de quota.
  - Une nouvelle version du catalogue = une nouvelle version de l'APK. L'appli fusionne alors le catalogue sans toucher à ma collection.
- **L'import Eurik se fait sur le téléphone** (décision du 2026-12-13, option 1) : l'appli lit directement les `.xls`
  exportés par Eurik, avec un petit lecteur écrit pour Obole (Apache POI pèserait plusieurs Mo).
- **Le dépôt Obole actuel** garde le Python comme boîte à outils PC.
  - Il fournit le client Numista avec cache et quota, déjà testé, ainsi que le parseur Eurik.
  - L'appli vit dans `android/`, avec son propre workflow CI.

## 3. Choix techniques (repris de FreeDrop)

| Sujet | Choix |
|---|---|
| Langage / UI | Kotlin + Jetpack Compose (Material 3), thème sombre et or (comme Obole v1) |
| Build | Gradle Kotlin DSL, version catalog, mêmes versions que FreeDrop (Kotlin 2.5, compose-bom 2026.12, Room 2.8, KSP) |
| SDK | `minSdk 26`, `targetSdk 37` |
| Stockage | Room (catalogue + collection), DataStore (réglages) ; photos dans le stockage privé de l'appli |
| Réseau | OkHttp + kotlinx.serialization (Numista uniquement) ; vignettes avec Coil 3 (cache disque) |
| Photos | Appareil photo via `ActivityResultContracts.TakePicture` ; miniature générée par l'appli |
| Fichiers | Storage Access Framework (« Enregistrer sous », « Ouvrir ») : aucune permission de stockage |
| Sauvegarde | Export manuel ZIP + sauvegarde Android automatique (base seule, photos exclues : limite de 25 Mo) |
| Architecture | `data/` (base, dépôts, numista, export), `ui/` (un écran par dossier), conteneur manuel (pas de Hilt) |
| Package | `fr.obole.app` |
| Clé Numista | Saisie dans Réglages et stockée sur le téléphone ; jamais dans le dépôt ni dans l'APK |
| CI | GitHub Actions : tests unitaires + lint + APK signé (keystore en secret, comme FreeDrop) |

## 4. Ce que contiennent les exports Eurik (analysés le 2026-12-13)

Fichiers dans `data/eurik/` (gitignoré), format **.xls** (Excel 97, lisible avec `xlrd`).

### `CommCoins_*.xls` — « Commémorative 2€ », 752 lignes
- Colonnes : `Année`, `Pays`, `Série`, `Titre`, `Quantité`.
- C'est le **catalogue complet** (pièces à quantité 0 et annonces 2027 comprises) ; j'en possède 135.
- `Série` mélange le type et la variante (`Normales`, `Série commune`, `Série com. (nor./var./col.)`, `Relief (normales/variétés)`, `Colorée`, `Avec poinçon`, `Polissage inversé`, `Photo (variétés)`, `Erreurs`, `Pseudo-série`…).
- Chaque variante est une ligne séparée.
- Pas de lettre d'atelier.
- Une ligne parasite à ignorer : Bulgarie, année vide, titre « ? ».

### `RegCoins_*.xls` — « Monnaie courante », 46 lignes
- Colonnes : `Pays`, `Années` (période), `Série`, puis 8 valeurs `2 euro` … `1 cent`.
- ⚠️ **Agrégé par période, pas par année.** Le nombre = nombre de pièces que j'ai (doublons compris) sur toute la période. Pour l'Allemagne, c'est souvent une par lettre d'atelier.
- Une cellule vide veut dire que la pièce n'existe pas (lignes « Les erreurs », « Colorée »).

## 5. Le catalogue de référence

| Partie | Source | Détail |
|---|---|---|
| 2 € commémoratives | Export Eurik | 752 lignes, variantes marquées |
| Euro courant : séries | Export Eurik | pays × série × période × valeur |
| Euro courant : années + ateliers | Numista `/types` + `/types/{id}/issues` | une case par année, lettres d'atelier rattachées à la case |
| Vignettes | Numista (URL des miniatures) | chargées par l'appli à l'affichage, en cache |

- **Coût Numista estimé** : environ 600 requêtes (200 recherches de type + 370 lectures d'années), une seule fois, sur le PC, en cache.
- **Repli sans Numista** : toutes les années de la période sont générées comme « existantes » ; les lettres d'atelier se saisissent à la main.
- **À vérifier dans le swagger avant de coder** : les champs d'une `issue` (année, lettre d'atelier, mention « coffret uniquement »).

## 6. Modèle de données (Room)

```
euro_series   id, country, label, year_from, year_to, variant, catalog_key
euro_coin     id, kind (REGULAR|COMMEMORATIVE), country, year, cents, series_id, title, eurik_series,
              variant, announced, numista_type_id, numista_issue_id, obverse_thumb, reverse_thumb, catalog_key
euro_mint     id, euro_coin_id, mint_mark, numista_issue_id
item          id, object_type, country, denomination, currency, year, mint_mark, numista_id, numista_title,
              condition, quantity, acquired_date, acquired_price, estimated_value, storage_location, notes, tags,
              euro_coin_id (null), euro_series_id + cents (exemplaires « années à préciser »), created_at, updated_at
photo         id, item_id, side, path, thumb_path
```

- `catalog_key` est stable entre deux versions du catalogue. La mise à jour **ajoute ou modifie** des pièces, sans jamais en supprimer une que je possède.
- Une case de la grille = la somme des `item` reliés à la pièce, toutes lettres confondues.
- **Exemplaires « à préciser »** (import `RegCoins`) : ils sont reliés à une série et une valeur, sans année. La grille affiche « N à placer » et je les place année par année.
- Les champs `item` reprennent ceux d'Obole v1 : l'export CSV/JSON garde le même format.

## 7. Phases

> Règles : je m'arrête à la fin de chaque phase et ne commence la suivante qu'une fois la précédente poussée. CI verte, tests unitaires ajoutés à chaque phase, test sur le téléphone en USB (`adb`).

### Phase A0 — Squelette Android + CI
- Créer `android/` (projet Gradle, package `fr.obole.app`, icône Obole).
- Navigation à 5 onglets : **Euro · Commémo · Pièces · Billets · Réglages**, écrans vides.
- Workflow `.github/workflows/android.yml` : tests, lint et APK signé en artefact (keystore en secret ; procédure reprise de FreeDrop).
- README : installer l'APK sur le téléphone, débogage USB.
- **Fini quand :** l'APK de la CI s'installe sur le téléphone et les 5 onglets s'affichent.

### Phase A1 — Catalogue euro (PC + appli)
- Script PC `scripts/build_euro_catalog.py` :
  - lit les deux `.xls` et produit `android/app/src/main/assets/euro_catalog.json` ;
  - prend les commémos et les séries courantes ;
  - inclut une version et des `catalog_key` stables.
- Il utilise le client Numista existant (cache SQLite + quota), **par lots, reprenable**, avec la progression affichée :
  - pour chaque série × valeur, trouver le type, lire ses années et ses lettres ;
  - les cas ambigus vont dans un fichier `ambiguites.csv` que je tranche à la main.
- Appli : base Room et chargement / fusion du catalogue au démarrage (seulement si sa version a changé).
- Les tests utilisent un `.xls` **synthétique**, jamais mes vraies données.
- **Fini quand :** le catalogue contient les 752 commémos et les grilles Allemagne, Belgique et France complètes avec les lettres DE, en moins de 800 requêtes Numista.

### Phase A2 — Import de ma collection Eurik
- Lecteur `.xls` (OLE2 + BIFF8) et parseur Eurik en Kotlin, testés sur des fichiers synthétiques
  (`scripts/make_eurik_test_files.py`) et, en local seulement, sur mes vrais exports.
- Appli : Réglages → « Importer depuis Eurik » (sélection de RegCoins et/ou CommCoins) :
  - aperçu avant d'appliquer : à créer, quantités différentes, lignes inconnues ;
  - le réimport ne crée pas de doublons et ne supprime jamais rien.
- Les commémos deviennent des `item` reliés. Les courantes deviennent des exemplaires « à préciser » par série × valeur.
- **Fini quand :** les 135 commémos possédées sont là, les courantes apparaissent en « à placer », et réimporter ne change rien.

### Phase A3 — Écrans Euro courant
- **Liste des pays** : drapeau, nom, barre et % de complétion, possédé / existant ; tri par nom ou par %.
- **Page pays** : une grille par série, lignes = années, colonnes = 2 € … 1 c.
  - Une case = n'existe pas, manquante ou possédée, avec la quantité si elle dépasse 1.
  - Un bandeau « N à placer » par valeur.
- **Toucher une case** ouvre un panneau du bas :
  - quantité − / +, état, notes ;
  - **lettres d'atelier** avec leur quantité chacune ;
  - « placer ici un exemplaire à préciser ».
- Filtre « manquantes ».
- **Fini quand :** j'ajoute une pièce depuis la grille en moins de 10 s et les % suivent.

### Phase A4 — Écrans Commémo
- Liste groupée par année (défaut) ou par pays, avec vignette, pays, titre et badge possédée/quantité.
- Filtres : pays, année, manquantes, séries communes, variétés (masquées par défaut), annoncées.
- Même panneau qu'en A3.
- Stats : % global, par pays, par année.
- **Fini quand :** c'est fluide avec plus de 750 lignes, hors ligne compris (vignettes en cache).

### Phase A5 — Autres pièces et Billets
- Liste avec recherche, filtres (pays, type, état, tag, emplacement) et tri.
- Fiche : photos avers/revers (appareil photo), champs v1, tags.
- Ajout par **recherche Numista** (clé saisie dans Réglages) ou en saisie libre ; détection des doublons par N#.
- Écran Stats global.
- **Fini quand :** j'ajoute un billet avec photo et fiche Numista depuis le téléphone.

### Phase A6 — Export, sauvegarde, restauration
- Export **CSV** (Excel, même colonnes que la v1) et **JSON**, via « Enregistrer sous » (Drive, Téléchargements…).
- **Sauvegarde complète ZIP** (base + photos + réglages hors clé API) et **restauration** depuis ce ZIP, avec confirmation.
- Rappel discret si la dernière sauvegarde a plus de 30 jours.
- Sauvegarde Android automatique de la base (photos exclues).
- **Fini quand :** sauvegarde → désinstallation → réinstallation → restauration retrouve tout, photos comprises.

### Phase A7 — Synchro Numista
- Lier les pièces possédées à un type et un millésime Numista : déjà fait pour les courantes en A1, par recherche avec validation pour les commémos.
- OAuth `client_credentials` depuis le téléphone.
- Aperçu « N à envoyer », ajout seulement, lettre d'atelier transmise si Numista la porte.
- **Premier push réel sur une seule pièce**, vérifiée sur numista.com, avant tout envoi en masse.
- **Fini quand :** le push complet donne 0 erreur et le relancer n'envoie rien.

## 8. Décisions (2026-12-13)
- Pas de serveur : appli Android native, modèle FreeDrop, avec export complet (A6).
- Pas d'accès ni de sauvegarde côté PC ; pas de reprise des données d'Obole v1.
- `RegCoins` : le nombre = pièces possédées sur la période → import en « années à préciser ».
- Les quantités non détaillées (commémo DE × 5) sont importées sans lettre, à préciser ensuite.
- Variétés hors complétion par défaut, avec un réglage pour les inclure.
- Grille : une case par année ; les lettres d'atelier sont visibles et modifiables dans le panneau de la case.

## 8 bis. Résultat de la phase A1 (2026-12-13)
- Catalogue : 46 séries, 3 995 cases courantes (3 985 reliées à Numista, 1 567 avec lettres d'atelier), 749 commémoratives (705 reliées à Numista). 601 requêtes Numista au total.
- Choix faits en construisant :
  - une recherche Numista par pays sur la catégorie « Coins » (147) ; on trie ensuite les courantes (catégorie 1, plus les « non circulantes » des micro-États) et les commémoratives (catégorie 2 et les 2 € non circulantes d'une seule année) ;
  - **une année absente de Numista dans une série connue est considérée comme non émise** et retirée (205 cases, par exemple : Estonie certaines années, 2 € allemande 2007) ;
  - seules 2 cases restent « de repli » (Vatican : Siège vacant 2005, Léon XIV 2026).
- Le rapport détaillé est dans `data/eurik/catalog-report.txt` : 37 rattachements incertains, 44 commémos non reliées, dont les annonces 2026-2027.
- Décision : la v1 PC (serveur + PWA) n'est plus utilisée ni maintenue. Le Python ne sert plus qu'à reconstruire le catalogue.

## 8 ter. Résultat de la phase A2 (2026-12-13)
- Import sur le téléphone, vérifié avec mes exports : 301 lignes reconnues, 0 inconnue, 404 pièces (135 commémos, soit 202 exemplaires ; 202 pièces courantes « à placer »). Réimporter : 0 ajout.
- Le lecteur `.xls` lit mes deux fichiers à l'identique de xlrd (800 lignes, 0 écart).
- Suivi : table `eurik_import` (dernière quantité importée par ligne) ; un réimport n'ajoute que la hausse, une baisse est montrée puis ignorée.
- Correspondance : commémos par pays + année + série + titre Eurik (2 lignes identiques → les 2 pièces de même titre, dans l'ordre) ; courantes par pays + année de début + libellé de série.

## 8 quater. Résultat de la phase A3 (2026-12-13)
- Onglet Euro : liste des pays (drapeau, barre, possédées / existantes, %, « à placer » ; tri nom ou %), puis grille par série (années × valeurs) avec filtre « manquantes ».
- Case : or = possédée (quantité au-delà de 1), grise = manquante, bord or = un exemplaire de la série est à placer, « BU » = connue seulement en coffrets (d'après Numista).
- Panneau d'une case : − / + sans lettre et par atelier, « placer ici » (au choix de la lettre) depuis le lot « à placer », état (FDC, SUP, TTB, TB, B) et notes.
- Réglage « Compter les variétés dans la complétion » (désactivé par défaut).
- Base v3 : état et notes par pièce dans `coin_notes`, à part des objets. `items` ne contient que des exemplaires réels (un objet ramené à 0 est supprimé).

## 9. Que devient le code v1
- `backend/` reste comme **outils PC** : client Numista, cache, quota, parseur Eurik. Ils servent uniquement à construire le catalogue (A1). Le serveur FastAPI n'est plus déployé.
- `frontend/` (PWA) est gelé. Le supprimer ou l'archiver est une décision à prendre plus tard, pas dans ce plan.
- Le serveur Windows (tâche planifiée « Obole - serveur », Ollama) peut être arrêté et désinstallé quand je veux.

## 8 quinquies. Résultat de la phase A4 (2026-12-13)
- Onglet Commémo : liste groupée par année (défaut) ou par pays, en-têtes fixes avec l'avancement du groupe
  (possédées / existantes, %), vignette (côté national, Numista), pays ou année, titre, badges variété / commune /
  annoncée, pastille or avec la quantité.
- Filtres : pays, année, manquantes, émissions communes, variétés (masquées par défaut), annoncées (affichées). Changer
  de regroupement ou de filtre ramène la liste en haut.
- Avancement : les annoncées ne comptent jamais, les variétés selon le réglage (même règle que les pièces courantes).
  Avec mes données : 134 / 624 (21 %).
- Même panneau qu'en A3 (quantité, état, notes), avec le titre de la pièce.
- Vignettes : Coil + OkHttp, cache disque dédié (200 Mo max), relues sans réseau une fois téléchargées.
- Fluidité mesurée sur le téléphone en build release : < 1 % d'images en retard au défilement (médiane 7 ms) sur
  les 749 lignes. Le build debug saccade (Compose non optimisé) : ne pas juger la fluidité dessus.

## 8 sexies. Phase A4b : onglet Euro par type (2026-12-14)
- Constat : l'export Eurik des pièces courantes ne donne ni années ni ateliers (une ligne par pays × série, un
  nombre par valeur). Je collectionne par type ; une grille par année obligeait à placer 202 pièces à la main.
- Écran principal d'un pays : une ligne par série, une case par valeur (2 € … 1 c), or si j'ai au moins un
  exemplaire du type (sans année ou placé sur une année). Avancement = types possédés / types existants, même
  règle que le reste (retirées, annoncées, variétés selon le réglage).
- Panneau d'un type : exemplaires sans année (− / +), exemplaires placés sur une année, accès aux années.
- La grille par année reste accessible par série (« années › ») pour préciser un millésime ou un atelier.
- Plus tard : import d'une sauvegarde Eurik détaillée (années, ateliers) si j'en trouve une.
- Une seule source pour les pièces courantes : une ligne par type (requête `regularTypes`), d'où sont tirés la
  liste des pays et la page d'un pays ; même règle d'avancement que les commémoratives (`Completion.kt`).
- À faire avant A5/A7 : donner au type une identité dans le catalogue (table `euro_types`, id stable, ids Numista),
  et y rattacher les exemplaires sans année au lieu de `euroSeriesKey` + `cents`. Nécessaire pour la synchro
  Numista (un type Obole peut correspondre à plusieurs types Numista) et pour les stats par type.


## 8 septies. Résultat de la phase A5 (2026-12-14)
- Prérequis d'A4b fait : table `euro_types` (clé « <série>:<centimes> », types Numista du type, retrait sans
  suppression), rechargée avec le catalogue ; les exemplaires sans année y sont reliés (`items.euroTypeKey`).
- Base v4 (migration manuelle 3 → 4, vérifiée sur le téléphone : 202 exemplaires sans année et 135 commémos
  gardés) : `euro_types`, champs d'Obole v1 dans `items` (pays, valeur, monnaie, année, atelier, N#, état, achat,
  valeur estimée, emplacement, notes, tags), table `photos` (avers / revers).
- Onglets Pièces et Billets : liste avec recherche (sans accents, N# compris), filtres pays / état / tag /
  emplacement, tri récents / pays / année / valeur. Pas de filtre « type » : les onglets séparent déjà pièces et
  billets.
- Fiche : photos par l'appareil photo ou la galerie (réduites à 1 600 px, redressées), champs v1, tags avec
  suggestions, quantité, suppression avec confirmation. Rien n'est écrit avant « Enregistrer » ; les photos d'une
  saisie abandonnée sont effacées (et, au démarrage, celles sans objet de plus d'un jour).
- Ajout : recherche Numista (1 requête, puis 1 pour le détail de la fiche choisie) ou saisie libre. Doublons :
  même N# déjà possédé (ajouter un exemplaire / ouvrir / nouvelle fiche) ou pièce du catalogue euro (renvoi vers
  Euro ou Commémo).
- Clé Numista dans Réglages, stockée à part (DataStore « secrets », exclu des sauvegardes) ; compteur des requêtes
  du mois faites depuis le téléphone.
- Écran Statistiques (Réglages) : types euro, commémos, autres pièces, billets, valeur estimée, pays.
- Chaque onglet garde son état quand on en change (fiche en cours, filtres, pays ouvert).
- Reste à vérifier par moi : recherche Numista réelle avec ma clé (non testée sur le téléphone, faute de clé
  saisie) et le critère de fin (un billet avec photo et fiche Numista).

## 8 octies. Résultat de la phase A6 (2026-12-14)
- Réglages → « Export et sauvegarde » ; fichiers créés par « Enregistrer sous » (Drive, Téléchargements…).
- **Export CSV** : colonnes d'Obole v1 dans le même ordre (BOM UTF-8, virgule, CRLF), puis `euro_kind`
  (commemorative / regular / regular_without_year) et `euro_key`. Une pièce euro est décrite par le catalogue :
  pays, valeur (« 2 € », « 50 c »), monnaie « euro », année, titre ou série, N# Numista, état et notes de la pièce.
  **Export JSON** : `{ exported_at, items: [...] }` comme la v1, photos en liste.
- **Sauvegarde ZIP** : `backup.json` (objets, photos, états et notes, suivi de l'import Eurik, réglage des
  variétés ; jamais la clé Numista) + `photos/`. Les pièces y sont désignées par leur clé du catalogue, pas par
  leur id : la restauration marche après une réinstallation. Le catalogue n'y est pas (il vient de l'APK).
- **Restauration** : aperçu (date, fiches, exemplaires, photos, lignes inconnues du catalogue de cette version),
  confirmation, puis remplacement complet de la collection. Chemins du ZIP limités à `photos/<nom>.jpg`.
- **Rappel** : pastille sur Réglages et ligne « Pense à en faire une » si la collection n'est pas vide et que la
  dernière sauvegarde date de plus de 30 jours (ou n'existe pas).
- Sauvegarde Android automatique : déjà en place depuis A0 (base et réglages ; photos et clé exclues).
- Vérifié sur le téléphone (appli dev) : sauvegarde (301 fiches, 404 exemplaires) puis restauration sur place,
  identique.
- Critère de fin vérifié le 2026-12-15 (appli dev) : billet avec photo ajouté, sauvegarde ZIP (302 fiches, 405
  exemplaires, 1 photo) → désinstallation → réinstallation → restauration : collection identique (comparaison
  champ par champ, clés du catalogue au lieu des id) et photo identique octet pour octet.
- Constaté : à la réinstallation, Android remet de lui-même une ancienne copie de la base (sauvegarde Android
  automatique, ici en v3 et vide), migrée au lancement ; la restauration ZIP la remplace ensuite entièrement.
- Ajout (2026-12-15) : import d'une **sauvegarde Eurik `.db`** (même bouton « Importer depuis Eurik »). Table
  `MyCollection`, code `PPAAAAVVV` + type R/C/S + numéro + lettre d'atelier (`-` = sans lettre) : années et ateliers
  réels. Complète la collection jusqu'aux quantités Eurik (lettre donnée à un exemplaire sans lettre, puis exemplaire
  « à placer » rangé, puis ajout) ; marque les clés `eurik_import` pour qu'un import Excel ultérieur ne double rien.
  C1/C2 : ordre Eurik ≠ export Excel (Allemagne) → rattachés seulement si les quantités possédées ne laissent qu'un
  choix (ou si aucun choix ne change rien). Essai sur l'appli dev avec ma vraie sauvegarde : 202 « à placer »
  rangés, 76 lettres ajoutées, 11 lignes non reprises (DE 2015 C1/C2 avec ateliers, MT 2017 variété « F »).
- Import fait dans l'appli signée (2.0.11) le 2026-12-15. **À compléter à la main** (pièces déjà dans la
  collection, sans lettre d'atelier ; Eurik ne dit pas quel numéro correspond à quelle pièce) :
  - **DE 2015** (2 × 4 exemplaires) — « 25e Anniversaire de la réunification Allemande » et « Eglise Saint-Paul
    de Francfort (Hesse) » ; Eurik : C1 = D, F, G, J ; C2 = A, D, F, J. Voir dans Eurik laquelle est C1.
  - **DE 2020** (2 × 1) — « 50ème anniversaire de la génuflexion de Varsovie » et « Palais de Sanssouci à
    Potsdam » ; Eurik : C1 = F, C2 = D.
  - **MT 2017 C1F** — « Haġar Qim » : le « F » est la variété « F dans une étoile », déjà possédée telle quelle
    (variété). Rien à faire.
  - Correction à la main : Commémo → fiche de la pièce → retirer un exemplaire « sans lettre », ajouter la lettre
    (une fois par lettre). Réimporter le .db ne résout rien (mêmes lignes listées, rien n'est changé pour elles).
  - Piste si ça revient : dans l'aperçu d'import, laisser choisir quelle pièce est C1 / C2 pour une année ambiguë
    (EurikDbImporter.plan, bloc « Numéros C1, C2… »), au lieu de la correction à la main.

## 8 nonies. Phase A7 — synchro Numista (en cours, 2026-12-15)
- Réglages → « Synchro Numista » : **Comparer** (jeton OAuth `client_credentials` + lecture de ma collection Numista,
  et la première fois une requête par commémo possédée pour lire ses millésimes, gardés en cache), puis aperçu :
  à envoyer, déjà sur Numista, seulement sur Numista (jamais retirés), sans fiche Numista. Envoi **ligne par ligne**
  (« Envoyer ») ou **Tout envoyer** après confirmation ; une requête POST par fiche × millésime × état.
- Ajout seulement : par fiche et millésime, seuls les exemplaires en plus de ceux déjà sur Numista partent ; relancer
  après un envoi complet ne donne plus rien. Envoi bloqué si la liste Numista paraît incomplète ou illisible (pas de
  doublons).
- Millésime : celui de l'atelier de l'exemplaire, sinon celui de la pièce ; commémo : celui de son année (et de sa
  lettre si Numista distingue les ateliers). Lettre inconnue alors que Numista a plusieurs ateliers → envoyée sans
  millésime (comptées à part dans l'aperçu). État : FDC → unc, SUP → xf, TTB → vf, TB → f, B → vg.
- Commémos sans fiche Numista au catalogue (14 lignes chez moi, 17 pièces, dont DE 2013 Maulbronn, FR 2014
  Débarquement…) : bouton « Relier » → recherche Numista → fiche gardée (`numista_links`, par clé du catalogue,
  incluse dans la sauvegarde ZIP). Base v5 (`numista_links`, `numista_issues`).
- Choix du millésime parmi ceux de Numista (commémos, et pièces courantes sans lettre ou à lettre inconnue du
  catalogue) : frappes hors circulation écartées (BE, BU, coincard, blister, coffret), puis, sans lettre, celui sans
  lettre (2 € GR 2002 sans lettre = Athènes, que le catalogue A1 n'a pas gardé). Comparaison réelle le 2026-12-15
  (appli dev, 188 requêtes au total) : lecture de ma collection Numista OK (vide), 387 exemplaires en 377 envois,
  16 sans millésime (DE 2015/2020 sans lettre, ES 2009 étoiles, FR 2015/2017 que Numista ne liste qu'en BU/BE…),
  18 sans fiche.
- **Reste à faire par moi** : saisir ma clé, Comparer, envoyer **une seule** pièce, la vérifier sur numista.com
  (fiche, année, atelier, état), puis Tout envoyer et Comparer à nouveau (critère : 0 erreur, puis rien à envoyer).
  Le format exact de la collection Numista (lecture / ajout) n'a jamais été vu en vrai : premier essai = test.
