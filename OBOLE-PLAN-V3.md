# Obole — Plan v3 : ménage, images, euro de collection, puis fin de la synchro Numista

*Décision du 2026-12-15. La v2 (appli Android, phases A0 à A6) est en service. La v3 retire ce qui reste de la v1,
ferme un piège de signature, affiche enfin les images des pièces courantes, range les pièces euro de collection et
termine la phase A7 (synchro Numista), reportée en dernier.*

## 1. Objectif

1. Un dépôt qui ne contient plus que ce qui sert : l'appli Android et l'outil catalogue (PC).
2. Une CI qui ne teste que ce qui existe, sans minutes Windows.
3. Aucun moyen de construire par erreur un APK release qui ne s'installe pas par-dessus l'appli publiée.
4. Les images Numista des pièces visibles partout où on regarde une pièce, euro courant compris.
5. La synchro Numista validée en vrai (phase A7 du plan v2).

## 2. Phases

> Règles inchangées : je m'arrête à la fin de chaque phase et ne commence la suivante qu'une fois la précédente
> poussée ; CI verte. Exception : B0, B1 et B2 ont été faites sur la même branche `B0` (demandes du 2026-12-15).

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
- **Clé Numista** : la clé du `.env` n'est plus intégrée qu'au build **release** construit en local (l'appli signée) ;
  « Obole dev » (debug) ne l'a plus. Les APK de la CI restent sans clé.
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

### Phase B2 — Euro de collection (2026-12-15)

Besoin : ranger les pièces euro spéciales (5 € boson de Higgs, 10 € argent…), hors du catalogue de l'appli.
Décisions : dans l'onglet Pièces (la barre reste à 5 onglets), et **seulement mes pièces** (pas de catalogue complet
ni d'avancement, aucun coût en quota Numista).
- Onglet Pièces : sélecteur **Euro de collection / Autres pays** en haut ; filtres propres à chaque section.
- Une pièce est « euro de collection » si sa monnaie est l'euro (« Euro » de Numista, « euros », « € » en saisie
  libre) : aucune migration, les pièces en euro déjà saisies y passent d'elles-mêmes.
- Ajout depuis cette section : résultats Numista des pays de la zone euro en premier ; monnaie « Euro » par défaut
  (saisie libre, ou fiche Numista dont le détail n'a pas pu être lu).
- Fiche d'un objet (Pièces, Billets) : sans photo, l'image Numista s'affiche en entier (plus atténuée), marquée
  « image Numista » ; toucher une image l'agrandit (photo originale Numista, ou ma photo entière).
- Recherche Numista : elle porte sur les mots du titre ; le 5 € « boson de Higgs » s'appelle « 5 euros Découverte du
  Boson BEH » (Belgique 2014, N# 67433) : chercher « boson ».
- Images Numista rondes partout pour les pièces (le cercle retire le fond blanc des JPEG), rectangulaires pour les
  billets ; une seule vignette (`CoinThumb`) et un seul agrandissement (`ImageZoom`).
- Revue de code et nettoyage de tout le projet (fin de B2) :
  - corrigé : la monnaie « Euro » par défaut ne va qu'aux fiches d'un pays de la zone euro depuis 1999 ;
  - corrigé : une erreur Numista 5xx n'est plus enregistrée comme « sans millésime » ;
  - corrigé : changer de clé Numista demande un nouveau jeton ;
  - retirés : code mort et doublons ; cache de build Gradle activé.
- **Fini quand :** vérifié sur le téléphone (appli signée 2.0.21) : sélecteur, recherche « boson », 5 € boson ajouté
  par moi, fiche avec images Numista et agrandissement.
- Retouches après essai (2026-12-19) :
  - Recherche Numista : texte et résultats gardés ; revenir d'une fiche ouverte depuis les résultats (sans
    l'enregistrer) ramène aux résultats, sans nouvel appel à Numista. « Ajouter » depuis la liste repart à vide.
  - Filtre **Possédées** à côté de « Manquantes » (Commémo, années d'une série) ; les deux s'excluent.
  - Stats : nombre d'exemplaires identique entre euro courant et commémoratives (202 et 202) : exact, mes exports
    Eurik comptent bien 202 pièces de chaque (coïncidence) ; requête vérifiée par un test.
  - Années d'une série : les filtres sont sur la ligne de la série (dans la barre de titre, ils coupaient le pays).
  - Vérifié sur le téléphone (appli signée 2.0.23) : retour aux résultats de recherche, « Possédées » (Commémo,
    années de la série Philippe), filtres exclusifs.
- Marquage BU (« coffrets seulement ») vérifié (2026-12-19) : il recopie Numista. Ex. Belgique Philippe 1 € et 2 € :
  Numista (relu en direct) ne liste que BE et BU de 2014 à 2026, sauf le 2 € 2019 (3,2 M en circulation) ; Allemagne :
  « BU Uniquement » / « BE Uniquement » explicites. La règle n'était pas trop large mais trop étroite : elle ratait
  « Coffret UNC », « UNC set », « en set uniquement », « coincard », « blister ». Corrigée (mot « set », coincard,
  blister ; « Dont N en set FDC » n'est plus pris pour un coffret seul) et catalogue reconstruit depuis le cache
  (0 requête) : 62 cases passent en BU (Pays-Bas 42, Vatican 9, Malte 5, Saint-Marin 4, Allemagne 2), aucune n'en
  sort ; 26 cases en circulation pointent désormais sur le millésime de circulation et non plus sur celui du coffret
  (utile pour la synchro A7). Appli signée 2.0.24 installée, catalogue rechargé, collection intacte. Limite : un
  millésime récent peut être marqué BU tant que Numista n'a pas encore saisi sa frappe de circulation.
- Revue de code et nettoyage (2026-12-19) : « … séries hors coffrets » (Vatican 2002 1 c) n'est plus pris pour un
  coffret ; la synchro Numista applique la même règle que le catalogue (isSpecialIssue, testée des deux côtés) ;
  filtre de possession unique (Tous / Manquantes / Possédées) partagé par Commémo et les années d'une série.
  Appli signée 2.0.25 installée et vérifiée.

### Phase A7 — Synchro Numista (reprise du plan v2, §7 et §8 nonies)

Le code est écrit et testé (branche A7). Reste à faire par moi :
1. Saisir ma clé dans l'appli signée, **Comparer**.
2. Envoyer **une seule** pièce, la vérifier sur numista.com (fiche, année, atelier, état).
3. **Tout envoyer**, puis **Comparer** à nouveau.

- **Fini quand :** le push complet donne 0 erreur et le relancer n'envoie rien.
- Le format réel de la collection Numista (lecture et ajout) n'a jamais été vu : le premier envoi est aussi un test.
- État au 2026-12-19 (Comparer depuis l'appli signée 2.0.25, 2 requêtes) : **414 exemplaires déjà sur Numista**
  (envoi complet déjà fait) ; reste 2 envois (FI 2005 2 € ONU N# 2194, SM 2006 1 c N# 196, sans millésime),
  17 exemplaires de commémos sans fiche Numista (à « Relier »), 2 pièces seulement sur Numista (gardées).
  Les 2 envois restants faits par moi le même jour : envoyés 2, erreurs 0. Reste : Comparer à nouveau (doit ne
  plus rien proposer) et les 17 exemplaires sans fiche Numista.
- Rapprochement commémos ↔ Numista corrigé dans le catalogue (2026-12-19) : répartition de l'année au meilleur total
  (plus « meilleur couple d'abord »), pas d'inclusion partielle pour un titre court (« D-Day »), élimination quand il
  reste autant de pièces que de types libres, mention de couleur ignorée et départage normale → non colorée /
  variété colorée → colorée, variétés reliées comme leur pièce normale, corrections à la main pour FR 2024
  (COMMEMORATIVE_OVERRIDES). 705 → 737 commémos reliées ; il n'en reste que 12, toutes de 2026-2027 (pas encore
  sur Numista). Erreurs corrigées : FR 2014 Sida relié au D-Day, LU 2012 Mariage relié à Guillaume IV, normales
  reliées au type coloré (FR 2008, 2015, 2017, NL 2013, PT 2017, PT 2024), FR 2024 Jeux ↔ flamme.
- Sur Numista : 5 pièces envoyées sur le type coloré par erreur supprimées à ma demande (script ponctuel, N# 54432,
  77126, 78890, 105042, 124498). Appli signée 2.0.26 : Comparer propose 22 exemplaires en 20 envois, plus aucune
  pièce sans fiche.

## 3. Écarté pour le moment (2026-12-15)

Idées proposées, non retenues pour la v3 ; à reprendre si le besoin apparaît :
- catalogue téléchargeable depuis une Release GitHub (sans nouvel APK) ;
- choix C1 / C2 dans l'aperçu d'import Eurik `.db` (voir plan v2, §8 octies) ;
- sauvegarde ZIP automatique planifiée vers un dossier choisi ;
- liste de manques partageable, vue des doubles à échanger ;
- synchro Numista dans les deux sens, prix et cotes, retour de la reconnaissance photo.
