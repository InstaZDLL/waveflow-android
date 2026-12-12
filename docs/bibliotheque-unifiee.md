# La bibliothèque unifiée : un filtre de source, comme sur le bureau

**Une conception, à valider avant le code.** Rien de ce qui suit n'est
construit. Comme pour les données personnelles (`docs/donnees-personnelles.md`)
et les playlists du serveur (`docs/playlists-du-serveur.md`), les règles sont
écrites d'abord. Chaque règle dit ce qu'on doit observer, pour pouvoir
s'éprouver par un test, et donne sa raison. Une règle qui change se change ici
d'abord. Les choix qui reviennent au mainteneur sont rassemblés à la fin, dans
« Les questions à trancher ».

Issue #176 (lot 25, vague 9). Ce qui est dit des trois dépôts a été lu dans
leur code :

- **Android**, au commit `0658d437` : `ui/library/` (`LibraryViewModel`,
  `LibraryRules`, `LibraryScreen`), `model/Library.kt`, `model/Grouping.kt`,
  `model/Search.kt`, `data/LibraryStore.kt`,
  `data/MediaStoreMusicRepository.kt`, `data/remote/` (`CatalogApi`,
  `HttpCatalogApi`, `CatalogRepository`, `Dto.kt`),
  `ui/server/catalog/CatalogViewModel.kt`, `ui/search/SearchViewModel.kt` et
  le câblage de `MainActivity.kt` ;
- **le bureau** (`WaveFlow`), au commit `c8237fd8e` :
  `src/hooks/useLibrarySource.ts`, `src/components/views/LibraryView.tsx`,
  `src/contexts/RemoteSourceContext.tsx`, `src-tauri/crates/app/src/commands/browse/`
  (`library_sql.rs`, `library_tracks.rs`), `crates/core/src/repository/sqlite/collation.rs`,
  `docs/rfcs/RFC-005-remote-source-and-sync-v2.md` et
  `RFC-006-deduplicating-the-two-catalogues.md` ;
- **le serveur** (`waveflow-server`), au commit `e089afa0` :
  `src/api/catalog.rs`, `src/services/model/browse.rs`,
  `src/services/albums.rs`, `songs.rs`, `artists.rs`, `search.rs`,
  `src/services/model/catalog.rs`, `src/api/libraries.rs` et
  `docs/rfcs/RFC-007-library-event-stream.md`.

Ce qui est **déduit** plutôt que lu est marqué comme tel.

## Le problème

La Bibliothèque d'Android montre les deux sources à part. Albums, Artistes et
Titres ne lisent que l'appareil. Le catalogue du serveur a sa pastille et son
écran, paginé à la demande. Les playlists du serveur ont leur section « Sur le
serveur » (PL1). La Recherche ne lit que l'appareil.

Le bureau, lui, montre une seule bibliothèque, avec un filtre de source. La
décision Android du 30/08 prévoyait une vue « Tout » sans dédoublonnage, qui
n'a jamais été construite. Le mainteneur veut aligner Android sur le bureau.

## Ce que fait le bureau

### Le filtre

- Trois valeurs, `all`, `local` et `remote` (`useLibrarySource.ts`, l. 19),
  **`all` par défaut** (l. 21), sous la clé `library.source_filter`, **par
  profil** (`useProfileSetting`).
- Une valeur absente ou inconnue revient à `all` (`parseFilter`, l. 26-30) :
  une valeur écrite par une version plus récente ne doit pas cacher la moitié
  de la bibliothèque.
- Les listes attendent que la valeur du profil soit lue (`ready`) avant de
  charger, pour ne pas charger deux fois.
- Le même filtre s'applique aux titres, aux albums, aux artistes et aux
  playlists. Les genres, les années et les dossiers l'ignorent : ils ne
  lisent que le local.
- Le sélecteur ne se montre que si des identifiants de serveur existent
  (`RemoteSourceContext`, `available` = `signed_in`). Ce n'est pas un test de
  joignabilité : un serveur injoignable laisse le filtre et les listes
  visibles. Le troisième libellé est le nom d'hôte du serveur quand il est
  connu. Un état vide propre dit qu'un filtre vide la liste.

### Les listes

- **Le catalogue du serveur est copié dans la base du profil** (RFC-005, « The
  catalogue mirror ») : des tables `remote_album`, `remote_artist`,
  `remote_track`, à côté des tables locales. Chaque liste est une requête
  `UNION ALL` des deux moitiés, où la source est une constante projetée
  (`library_sql.rs`, l. 178-236), puis filtrée par `source = ?`.
- **Aucune pagination** : tout est lu d'un coup (`fetch_all`), la
  virtualisation se fait dans l'interface.
- **La raison du miroir**, écrite dans la RFC-005 : une table locale mêlée à
  un point d'accès HTTP paginé ne peut pas être triée, filtrée ni
  virtualisée comme une seule liste, parce que l'ordre de la page 3 dépend de
  lignes que le serveur n'a pas encore envoyées.
- Le miroir se remplit par un parcours, album par album, que l'utilisateur
  lance depuis les réglages ; un second passage ne relit que les albums dont
  `song_count` a bougé, et le flux d'événements de chaque bibliothèque
  (RFC-007) attrape les retouches que le compte ne voit pas.

### Le tri

- Titres : dix-sept clés (titre, artiste, album, durée, année, ajout, note…).
  Albums : titre, artiste, année, ajout. Artistes : nom, nombre d'albums,
  nombre de titres. Une valeur absente va en fin de liste ; l'égalité se
  départage par `source, id`.
- **Les chaînes se comparent par deux collations écrites en Rust**
  (`collation.rs`) qui ont remplacé `COLLATE NOCASE` : `FOLD` met de côté la
  casse et les accents (décomposition NFD, marques retirées, puis quelques
  lettres barrées comme « ł » ou « ø »), puis départage sans la casse mais
  avec les accents (« è » avant « É »), puis octet par octet. `NAME`, pour
  les noms d'albums et d'artistes, compare de même le nom privé d'un
  article initial (`the`, `a`, `an`, `le`, `la`, `les`, `l'`, `der`, `die`,
  `das`, `het`, `el`, `los`, `las`, `il`, `lo`, `gli`), puis le nom entier,
  selon un réglage actif par défaut (`library.sort_ignore_articles`). Le
  commentaire de tête en donne la raison : `NOCASE` range « Émilie » après
  « Zoé ».
- **Les albums et les artistes ne se trient pas sur leur nom affiché**, mais
  sur une clé canonique calculée à l'écriture par `normalize_name`
  (`crates/core/src/metadata/name_match.rs`) : en minuscules, « & » devenu
  « and », accents repliés, ponctuation et blancs réduits à une seule
  espace. C'est elle que `NAME` compare : « A-ha » devient « a ha », dont
  l'article « a » s'écarte, et « Abba » passe devant.

### La provenance et l'appui

- Un élément du serveur porte une pastille de texte (« Serveur »), sans
  icône ; **un élément local ne porte rien**. Les libellés du filtre sont
  « Tout », « Cet appareil » et « Serveur ».
- Un album ou un artiste du serveur ouvre sa page du serveur, qui interroge
  le serveur en direct (`GET /api/v2/albums/{id}`), pas le miroir : hors
  ligne, elle échoue.
- Lancer un titre ne met en file que **les titres de la même source** : les
  deux files restent séparées (décision 9 de la RFC-005).

### La recherche

La recherche de la barre du haut **ignore le filtre** et ne cherche que dans
le local. Le miroir n'est pas interrogé.

### Un écart avec l'issue : le bureau dédoublonne déjà

L'issue et le brief disent que le dédoublonnage de la RFC-006 n'est pas
encore construit sur le bureau. **Le code dit le contraire** : depuis le
commit `1d64eb9d1` (InstaZDLL/WaveFlow#571, le 31/08), `library_sql.rs` exclut de la moitié
serveur un album dont toutes les pistes sont liées une à une, par un lien
`confirmed`, aux pistes d'un album local (`album_pair_proven!`), et un
artiste dont les liens concordent (`artist_pair_proven!`) ; `library_tracks.rs`
exclut un titre du serveur lié `confirmed` à un titre local disponible.
L'en-tête de la RFC-006 dit encore « Implementation: none yet » : c'est lui
qui est périmé.

Ce lot ne dédoublonne pas : l'issue l'exclut, et Android n'a aucun des
prérequis (le hash complet des fichiers locaux, les liens prouvés). Mais
« s'aligner sur le bureau » ne veut donc pas dire qu'un album présent des
deux côtés apparaît deux fois sur le bureau : il n'y apparaît qu'une fois
quand la preuve existe. Voir la question Q1.

## Ce qu'Android a aujourd'hui

### L'appareil

- `LibraryStore` lit **tout le MediaStore en mémoire**, une fois, et le
  relit à chaque changement. Albums et artistes sont dérivés des titres
  (`Grouping.kt`).
- **Les trois listes ne sont pas rangées par la même règle.** Les titres
  sortent du MediaStore en `TITLE COLLATE NOCASE` (le `NOCASE` de SQLite, qui
  ne replie que l'ASCII). Les albums et les artistes sont triés en Kotlin
  par `lowercase()`, qui replie « É » en « é » mais compare ensuite les
  points de code : « Émilie » passe après « Zoé » dans les deux cas, mais
  « École » et « école » ne se rangent pas pareil.
- Les tris proposés (`sortOrdersFor`) : Titre, Artiste, Ajout récent pour
  les albums et les titres ; Nom et Nombre de titres pour les artistes. Le
  tri choisi est gardé par vue dans l'état sauvé de sa route
  (`rememberSaveable`), pas sur le disque.
- Un artiste inconnu s'affiche « Artiste inconnu » et se trie à ce nom-là,
  donc parmi les A.
- Les vues sont derrière la porte de la permission audio (`gated`). Les
  playlists du serveur ont montré qu'une partie qui ne lit pas l'appareil
  peut s'en passer (PL1).

### Le serveur

- `CatalogViewModel` pagine **les albums et les artistes** par pages de 50
  (`CATALOG_PAGE_SIZE`), en `offset` et `limit`, **sans paramètre de tri** :
  le serveur applique son ordre par défaut. **Android ne lit aucune liste de
  titres du serveur** : un titre du serveur ne se voit que dans un album, une
  playlist, une recherche ou les favoris.
- Les DTO ne lisent pas tout : `AlbumResponse` ignore `created_at` et
  `song_count`, `ArtistResponse` n'a pas de nombre de titres.
- La pastille Serveur porte quatre vues (`CatalogView`) : Albums, Artistes,
  **Radios** et **Podcasts**. Sans session, elle montre l'écran de connexion ;
  le compte s'ouvre depuis elle.
- Les pages se vident quand le compte change (`AccountKey`) ; un jeton
  renouvelé ne recharge rien.
- Les fiches de D27 (`docs/donnees-personnelles.md`) gardent par compte le
  titre, l'artiste et la pochette des pistes, albums et artistes que le
  catalogue a rendus. C'est un cache à la demande, **pas une copie du
  catalogue** : on ne peut pas en tirer « tous les albums du serveur ».

### La recherche

`SearchViewModel` filtre la bibliothèque en mémoire (`Library.search`) :
requête et champs repliés (NFD, marques retirées, minuscules), une
correspondance en début de champ avant une correspondance au milieu, puis
l'ordre de la liste. Le serveur a sa propre recherche, dans sa pastille ; la
Recherche y mène par « Chercher sur le serveur » quand une session est
ouverte.

### La lecture

Le lecteur a deux entrées : `playFrom(List<Song>)` pour l'appareil,
`playRemoteFrom(List<RemoteSong>)` pour le serveur. **Une file ne mêle pas
les deux sources.**

## Ce que le serveur offre

- **Les listes.** `GET /api/v2/albums` et `GET /api/v2/songs` prennent
  `offset`, `limit` (100 par défaut, **500 au plus**, au-delà un `422`) et
  `sort`. **`GET /api/v2/artists` ne prend aucun tri** : toujours
  `ORDER BY name COLLATE NOCASE, id`.
- **Les tris** (`AlbumOrder`, `SongOrder`, le vocabulaire du `type` de
  Subsonic) : `alphabeticalByName` (par défaut), `alphabeticalByArtist`,
  `newest`, `highest`, `frequent`, `recent`, `starred`, `random`, `byYear`,
  `byGenre`, et `alphabeticalByAlbum` pour les titres. **Un `sort` inconnu
  répond `422`.** Il n'y a pas de paramètre `order` : le sens est fixé par le
  tri (`newest` est décroissant).
- **Les comparaisons sont celles de SQLite, `COLLATE NOCASE`**, sur le titre
  ou le nom bruts : ni `sort_name`, ni accents repliés. Toutes les clés,
  sauf `random`, finissent par `id` : l'ordre est total, et une page ne
  répète ni ne saute une ligne **tant que le catalogue ne bouge pas**.
- **Une valeur absente** va en tête pour les albums
  (`COALESCE(album_artist_name, '')`) et en fin pour les titres (`NULLS
  LAST`) : l'écart est voulu et figé par la compatibilité Subsonic
  (`browse.rs`, l. 178-185).
- **Aucun total** : un tableau nu. La fin se lit à une page plus courte que
  `limit`.
- **Les champs utiles au tri** : l'album porte `title`, `artist`, `year`,
  `created_at`, `song_count` ; l'artiste `name`, `sort_name`, `album_count`,
  mais **ni date d'ajout ni nombre de titres** ; le titre porte `title`,
  `artist`, `album`, `album_id`, `disc`, `track`, `year`, `created_at` et
  `full_hash` (le BLAKE3 du fichier entier, la clé de la RFC-006).
- **La recherche** (`GET /api/v2/search`) : un index FTS5
  `unicode61 remove_diacritics 2`, donc insensible à la casse et aux
  accents ; des mots reliés par ET, **le dernier seul en préfixe** ; un
  album se trouve par ses pistes. Chaque type se pagine à part
  (`artist_offset`, `album_offset`, `song_offset`) et se range **par ordre
  alphabétique `NOCASE`, sans pertinence**.
- **Le flux d'événements du catalogue** (RFC-007) :
  `GET /api/v2/libraries/{id}/events?after=&limit=` (500 au plus), un
  curseur par bibliothèque, des `upsert` et `delete` de `track`, `album` et
  `artist`, `has_more`, `purged_through`. Un curseur trop ancien répond
  `409` ; la règle est alors de relire le catalogue par ses listes, qui
  tiennent lieu d'instantané. Les événements se gardent 30 jours, et jamais
  moins de 10 000 par bibliothèque. L'appartenance à une bibliothèque se
  vérifie à chaque lecture.
- **La tête du flux** : `GET /api/v2/libraries` rend, pour chaque
  bibliothèque du compte, `events_cursor`, le curseur le plus avancé où un
  client peut se tenir (`src/storage/catalog/libraries.rs`, l. 59-67). C'est
  là qu'un client qui vient de relire le catalogue commence à suivre le
  flux : `after=0` sur un flux déjà élagué répond `409` sans dire où
  l'élagage s'arrête.
- **La relecture groupée** : `POST /api/v2/catalog/lookup` rend en une
  requête les fiches complètes de titres, d'albums et d'artistes nommés par
  leur identifiant, 500 au plus par type.
- **Les identifiants** des albums et des artistes sont dérivés de leur
  contenu et survivent à une réinstallation. **Un artiste a un identifiant
  par bibliothèque** : *déduit*, un même artiste présent dans deux
  bibliothèques d'un compte paraît deux fois dans `/api/v2/artists`.

## 1. Le chargement sous « Tout »

Deux façons de mêler une liste en mémoire, celle de l'appareil, et une liste
qui arrive du serveur.

### Option A : fusionner des pages au fil du défilement

Les deux listes sont triées par la même clé, et on les fusionne comme deux
paquets de cartes triés : à chaque pas, la plus petite des deux têtes. La
liste de l'appareil est entière ; celle du serveur arrive par pages. **Un
élément de l'appareil ne peut se montrer que s'il est avant le dernier
élément du serveur déjà reçu**, ou si le serveur a rendu sa dernière page :
sinon, un élément du serveur encore à venir pourrait devoir passer devant
lui. Atteindre le bas de ce qui est montré demande la page suivante.

Ce que ça demande :

- **Que le client range exactement comme le serveur**, sans quoi la
  fusion place mal des éléments à la jonction des pages : chaque clé du
  tri du serveur, dans son ordre, comparée en `NOCASE` (l'ASCII replié,
  puis l'ordre des points de code, qui est celui des octets UTF-8), puis
  l'identifiant. Par exemple, les albums par artiste se rangent par
  l'artiste d'album (absent en tête), puis par le titre, puis par
  l'identifiant. Il faut alors **retrier la liste de l'appareil selon ces
  clés** et non plus selon `lowercase()`.
- Que chaque tri proposé existe des deux côtés. Voir le tableau du tri
  commun : « Nombre de titres » des artistes n'existe pas sur le serveur, ni
  aucun tri des artistes autre que le nom.
- Une première liste de titres du serveur : `GET /api/v2/songs`, jamais lu
  par Android.

Ce que ça coûte : peu. Pas de table, pas de migration, pas de relève. La
pagination de `CatalogViewModel` se reprend, avec un `sort` en plus.

Les risques :

- **L'ordre est celui que le bureau a abandonné.** `NOCASE` range « Émilie »
  après « Zoé ». Le bureau a remplacé `NOCASE` par `FOLD` pour cette raison
  exacte ; une fusion de pages oblige Android à garder l'ordre du serveur,
  et donc à **diverger du bureau** sur toute liste qui contient une
  majuscule accentuée. Le serveur ne sait pas trier autrement : le corriger
  serait une demande au serveur (`COLLATE` personnalisée ou clé de tri
  repliée), qui toucherait aussi l'ordre de `getAlbumList2`, figé par la
  compatibilité Subsonic.
- **Pas de total** : sous « Tout » et « Serveur », la rangée du tri ne peut
  pas dire « 1 204 albums » avant d'avoir tout lu.
- **Un saut dans la liste lit tout ce qui précède** : aller à la fin, ou à
  une lettre si une réglette A-Z vient un jour, demande toutes les pages du
  serveur d'avant. Pour 20 000 titres, 40 pages de 500.
- **Une page décalée** : si le serveur ajoute ou retire des titres pendant
  le défilement, l'`offset` glisse. Un doublon se repère par l'identifiant ;
  un élément sauté ne se repère pas.
- **Rien hors ligne** : sous « Tout », un serveur injoignable ne laisse que
  l'appareil, et une ligne d'erreur à la jonction.
- **La fusion se refait à chaque changement de tri**, et la position de
  défilement d'une page restaurée après la mort du processus n'a plus ses
  éléments : il faut relire les pages jusqu'à elle.
- **Aucun pas vers la RFC-006**, qui demande les deux catalogues en entier
  sur l'appareil.

### Option B : une copie du catalogue du serveur dans Room

Le catalogue du compte se copie dans Room, sous la clé du compte (D1),
comme les playlists du serveur (PL3) : les albums, les artistes et les
titres, avec les seuls champs qu'Android montre ou trie. Chaque liste de la
Bibliothèque se compose alors de deux listes entières en mémoire, triées
ensemble par le client.

Ce que ça demande :

- **Un premier relevé** par les listes du serveur, par pages de 500 :
  `/api/v2/albums`, `/api/v2/artists`, `/api/v2/songs`. Le bureau parcourt
  album par album parce qu'à l'époque la seule liste de titres
  (`/libraries/{id}/tracks`) ne donnait ni album ni numéro de piste ;
  `/api/v2/songs`, ajoutée depuis, les donne. Pour un compte de 20 000
  titres et 2 000 albums : environ 50 requêtes.
- **Des relèves incrémentales** par le flux d'événements de chaque
  bibliothèque (`/api/v2/libraries` donne la liste et la tête de chaque
  flux), à partir d'un curseur gardé par bibliothèque et par compte : la tête
  lue juste avant le relevé (U15). Les titres, albums et artistes
  qu'une page d'événements touche se relisent d'un coup par
  `POST /api/v2/catalog/lookup` (500 identifiants par type au plus) ; un
  `delete` retire. Un artiste n'émet d'événement que si son portrait change
  (RFC-007, décision 6) : un artiste nouveau se découvre par le titre ou
  l'album qui le cite, et **un artiste que plus aucun titre ni album de la
  copie ne cite ne se montre plus**, et sort de la copie à la relève. Ses
  comptes (albums, titres) se comptent dans la copie, jamais sur la fiche
  du serveur, qui ne reçoit pas d'événement quand ils changent. Un `409`
  refait le relevé complet de cette bibliothèque.
- **Une migration** de Room (version 5 à 6) : trois tables et une table de
  curseurs, toutes sous la clé du compte.
- **Son effacement** avec le reste du compte, par « Se déconnecter et effacer
  ses données » (D8 bis), et sa conservation à la simple déconnexion.

Ce que ça coûte :

- **Du code** : une relève de plus, sur le modèle de celle des données
  personnelles (D2 à D11 : une à la fois, page par page en transactions,
  jeton renouvelé), mais par bibliothèque. C'est le plus gros des lots
  proposés plus bas.
- **Du réseau au premier relevé.** Un `SongItem` est une fiche lourde
  (plus de quarante champs, dont les contributeurs, les genres, l'ISRC) :
  *estimé* entre 1 et 2 Ko par titre, soit **20 à 40 Mo pour 20 000
  titres**, une fois. Ensuite, quelques requêtes par relève.
- **Du disque** : *estimé* à quelques centaines d'octets par titre pour les
  seuls champs gardés, soit **quelques Mo pour 20 000 titres**.
- **De la mémoire** : la copie se lit en mémoire comme la bibliothèque de
  l'appareil. Le `LibraryStore` tient déjà des milliers de titres ainsi.

Les risques :

- **Une copie périmée.** Entre deux relèves, un titre retiré du serveur se
  montre encore ; l'appui sur sa page répond `404`. La page le dit, comme
  une fiche absente le dit déjà (D27).
- **Un relevé interrompu ou décalé** : la pagination par `offset` n'est
  stable que si le catalogue ne bouge pas. Un relevé se vérifie donc par le
  curseur d'événements de sa bibliothèque, et se refait s'il a bougé (U15) ;
  pendant ce temps, la liste montre ce qui est arrivé, en le disant (U13).
- **Un catalogue que le serveur ne laisse plus voir** : la bibliothèque dont
  le compte n'est plus membre cesse de répondre ; sa copie se retire au
  relevé suivant. Ce que l'appareil a déjà reçu y reste jusque-là, ce que la
  RFC-007 accepte de tout cache (décision 2).
- **La batterie et le forfait** : le premier relevé est gros. Il ne part
  qu'avec une session ouverte et l'application au premier plan, ou sur un
  réseau non facturé (question Q4).

Ce que ça rapporte :

- **Le tri du bureau** : la copie se trie par le client, avec la règle
  `FOLD` et `NAME` du bureau, et tous les tris de l'appareil existent pour
  les deux sources, « Nombre de titres » compris (compté dans la copie).
- **Les comptes exacts** sous « Tout » et « Serveur ».
- **Les listes hors ligne** : albums, artistes et titres du serveur se
  montrent sans réseau. Les pages d'un album ou d'un artiste du serveur
  interrogent encore le serveur (U17) ; les lire dans la copie est un pas
  de plus, hors de ce chantier.
- **La recherche sous une seule règle**, en mémoire, pour les deux sources.
- **Le premier prérequis de la RFC-006** : la copie porte `full_hash`.

### Une troisième voie, écartée : tout relire en mémoire à chaque ouverture

Relire toutes les pages du serveur à l'ouverture de la Bibliothèque, sans
les garder, donne le tri du bureau sans table. Mais c'est le réseau du
premier relevé **à chaque ouverture**, rien hors ligne, et la liste des
titres du serveur ne se lit pas en un instant. Elle n'a que les défauts des
deux autres.

### Ce que le bureau a fait, et pourquoi

Le bureau a choisi la copie (RFC-005, « The catalogue mirror »), pour la
raison écrite plus haut : l'ordre d'une page du serveur dépend de lignes pas
encore reçues. Puis il a changé de collation (`FOLD`, `NAME`) pour un ordre
de lecteur, ce qu'aucune fusion de pages du serveur actuel ne permet.

### La recommandation : l'option B

**Une copie du catalogue dans Room, sous la clé du compte.** C'est le seul
chemin qui donne à Android le même ordre que le bureau, les mêmes tris pour
les deux sources, des comptes justes et des listes hors ligne. Le serveur
offre déjà tout ce qu'elle demande (`/api/v2/songs` trié et paginé, le flux
d'événements, `full_hash`) : aucune demande au serveur n'est nécessaire. Le
prix est un lot de données de la taille du lot A de la vague 7, découpé
ci-dessous pour que le filtre arrive tôt.

L'option A reste défendable si le mainteneur veut le filtre vite et accepte
l'ordre `NOCASE` et l'absence de comptes et d'artistes triés autrement que
par nom. Voir la question Q2.

## Les règles

Les règles qui suivent supposent l'option B. Celles que l'option A
changerait le disent.

### Le filtre

**U1. Trois valeurs : « Tout », « Appareil » et « Serveur », « Tout » par
défaut.** Le bureau dit « Tout », « Cet appareil » et « Serveur » ;
« Appareil » tient mieux dans une pastille de téléphone et reprend le mot
que l'application donne déjà à cette source (« Aucun morceau sur
l'appareil »). Le défaut est celui du bureau : la bibliothèque montre tout
ce qu'on a.

**U2. Le filtre se garde par compte**, sous la clé de compte de D1, dans le
DataStore des réglages. Un compte qui n'a jamais choisi a « Tout ». Une
valeur illisible ou inconnue se lit « Tout », comme sur le bureau : une
valeur écrite par une version plus récente ne doit pas cacher la moitié de
la bibliothèque. La raison du « par compte » : le bureau le garde par profil,
et sur Android le compte tient lieu de profil.

**U3. Un seul filtre pour Albums, Artistes et Titres.** Le changer dans une
vue le change dans les deux autres. Les Playlists gardent leur section « Sur
le serveur » (PL1) et les Favoris restent ceux du serveur (D26) : ni l'une
ni l'autre ne reçoit le filtre dans ce chantier. La raison : PL1 est une
décision du 30/08 que ce lot ne rouvre pas ; le bureau, lui, applique le
filtre aux playlists (question Q6).

**U4. Le filtre se montre dans la rangée du compte et du tri**, sous les
pastilles, et reste visible quand il vide la liste. Une liste que le filtre
vide le dit : « Aucun album sur le serveur. », « Aucun album sur
l'appareil. », avec l'action de revenir à « Tout ». La raison : sans elle,
une liste vide ressemble à une bibliothèque vide.

**U5. Le filtre ne se montre qu'avec une session ouverte.** Sans session,
les listes ne montrent que l'appareil, sans filtre ni marque. La valeur
gardée du compte ne change pas : elle revient à la reconnexion. La raison :
sur le bureau, une déconnexion avec « Serveur » gardé laisse, *déduit*, une
liste du seul serveur sans bouton pour en sortir ; ici, la valeur gardée ne
s'applique que si son compte est ouvert.

**U6. Sans la permission audio, le filtre se réduit au serveur.** Avec une
session, Albums, Artistes et Titres montrent la copie du serveur, sans
filtre ni marque, et l'invite habituelle, avec son bouton, se pose au-dessus
de la liste, à la place de ce que l'appareil y aurait mis. Le scan et la
liaison au lecteur ne partent pas ; une lecture lancée d'un élément du
serveur la lance elle-même, comme PL1 le fait pour les playlists. Sans
session et sans permission, la vue reste la porte entière, comme
aujourd'hui. La raison : rien de ce que montre le serveur ne lit l'appareil
(PL1, décision du 11/12).

**U7. Un changement de compte change de filtre et de copie d'un même pas.**
Le filtre gardé du nouveau compte et sa copie remplacent ceux de l'ancien ;
aucune ligne de l'ancien compte ne se montre sous le nouveau, même une
fraction de seconde. La raison : D1, rien de ce qu'un compte a reçu ne se
montre sous un autre.

### Le tri commun

**U8. Une seule règle de comparaison pour les deux sources : celle du
bureau.** `FOLD` pour les titres de morceaux (casse et accents mis de côté,
puis les accents sans la casse, puis le texte brut), `NAME` pour les noms
d'albums et d'artistes, comparés sur la clé canonique du bureau
(`normalize_name`, portée elle aussi) : `FOLD` sur la clé privée d'un
article initial de la liste du bureau, puis `FOLD` sur la clé entière
(« Kills » avant « The Kills », « Abba » avant « A-ha »). U10 ne départage qu'après tout cela. La règle est écrite en
Kotlin, éprouvée sur les cas du bureau (« Émilie » avant « Zoé », « Björk » à côté de « bjork », « The Beatles »
sous B, « Les Rita Mitsouko » sous R), et **elle s'applique aussi quand
seul l'appareil est montré**. La raison : une règle par source ferait
sauter un album de place quand on change de filtre. Cela change l'ordre
actuel de l'appareil : « Émilie » quitte la fin de la liste.

- Le SQLite du framework, celui de Room ici, ne laisse pas une application
  déclarer sa propre collation, et ses collations `UNICODE` et `LOCALIZED`
  (celles d'ICU) ne sont pas celles du bureau ni n'écartent d'article : le
  tri se fait en mémoire, comme aujourd'hui pour les albums.
  Une clé repliée peut se calculer à l'écriture de la copie pour l'accélérer.
- L'article écarté suit le réglage par défaut du bureau ; Android n'a pas de
  réglage pour l'éteindre (question Q5).
- *Option A* : la règle serait `NOCASE`, puis l'identifiant, celle du
  serveur, et non celle du bureau.

**U9. Une valeur absente se range en dernier**, quel que soit le tri : un
titre sans artiste après tous les artistes nommés, sous « Artiste inconnu ».
La raison : c'est ce que fait le bureau pour les titres (`expr IS NULL` en
tête de clé), et ce que fait le serveur pour les siens (`NULLS LAST`), et
ranger « Artiste inconnu » parmi les A, comme aujourd'hui, mélange un nom et
une absence. « Artistes variés » est un nom, et se range comme tel.

**U10. Une égalité se départage par la source, l'appareil d'abord, puis par
l'identifiant.** La raison : un ordre total, donc stable d'une composition à
l'autre et d'un filtre à l'autre ; c'est le départage du bureau (`source,
id`).

**U11. Les tris proposés sont ceux que les deux sources savent donner :**

| Vue | Tri | Appareil | Serveur (copie) |
|---|---|---|---|
| Albums | Titre | titre de l'album | `title` |
| Albums | Artiste | artiste d'album (`Grouping.kt`) | `artist` |
| Albums | Ajout récent | ajout le plus récent de ses pistes | `created_at` de l'album |
| Titres | Titre | `TITLE` | `title` |
| Titres | Artiste | `ARTIST` | `artist` |
| Titres | Ajout récent | `DATE_ADDED` | `created_at` |
| Artistes | Nom | nom | `name` |
| Artistes | Nombre de titres | compté | compté dans la copie |

Aucun tri nouveau dans ce chantier : l'année, la durée ou la note du bureau
viendront avec leur propre issue. Sous l'option B, aucun tri n'est « inconnu
du serveur » : le client trie la copie. *Option A* : « Nombre de titres »
n'existe pas sur le serveur ; il disparaîtrait sous « Tout » et « Serveur »
et ne resterait que sous « Appareil ». L'ajout récent d'un album n'a pas
tout à fait le même sens des deux côtés (la piste la plus récente sur
l'appareil, la création de l'album sur le serveur) : l'écart est accepté,
les deux disent « arrivé récemment ».

**U12. Le tri choisi se garde comme aujourd'hui**, par vue, dans l'état
sauvé de sa route ; il ne dépend pas du filtre. La raison : changer de filtre
ne doit pas changer d'ordre.

### Le chargement

**U13. Sous « Tout », une liste montre ce que les deux sources ont déjà**,
sans attendre l'autre. Une copie jamais relevée, ou en cours de premier
relevé, laisse l'appareil se montrer, avec une ligne discrète : « Catalogue
du serveur en cours de lecture… ». Une relève en échec ne vide rien : la
copie reste, et la ligne dit « Serveur injoignable » avec « Réessayer ». Une
copie restée partielle (U15) le dit de même : « Catalogue du serveur
incomplet ». Sous « Serveur », la même ligne se montre. La raison : le
serveur ne doit jamais rendre la bibliothèque de l'appareil plus lente à
paraître, et une liste incomplète ne doit pas passer pour entière.

**U14. La copie se relève à l'ouverture d'une session, à l'ouverture de la
Bibliothèque si la dernière relève date de plus de quinze minutes, et sur
« Réessayer ».** Une seule relève à la fois, comme D11. La raison : le
catalogue d'un serveur change peu ; le flux d'événements rend une relève
sans changement presque gratuite. Le seuil est à confirmer (question Q4).

**U15. Un relevé ne vaut que si sa bibliothèque n'a pas bougé pendant
lui.** Il se fait bibliothèque par bibliothèque (`library_id`), page par
page, chaque page écrite dans sa transaction. La tête du flux de la
bibliothèque (`events_cursor` de `GET /api/v2/libraries`) se lit **avant**
le relevé et se relit **après**. Le curseur de départ est toujours cette
tête, jamais un `0` posé par défaut : sur un flux élagué, `after=0` répond
`409` sans dire d'où repartir. Une tête qui vaut `0` (un flux sans aucun
événement) est une tête comme une autre, et se suit depuis `0`. La tête lue
avant devient le curseur de la copie, d'où partiront les relèves
suivantes :

- **la même tête** : aucun événement n'est arrivé, le relevé est complet.
  Ce que la copie avait de cette bibliothèque et que le relevé n'a pas vu en
  sort ;
- **une tête plus avancée** : le relevé se refait, depuis la première page.
  Un retrait ou un titre renommé pendant le relevé décale l'`offset` des
  pages suivantes, et une ligne inchangée peut glisser dans une page déjà
  lue : aucun événement ne la ramènerait. Après trois essais, la copie
  garde ce qu'elle a, se dit partielle (U13), et la relève suivante refait
  le relevé.

Un relevé interrompu reprend à sa page si la tête n'a pas bougé depuis
son début, et depuis la première sinon, pour la même raison. Le relevé qui
suit un `409` obéit à la même règle. Les doublons qu'un ajout pendant le
relevé ferait paraître se reconnaissent à l'identifiant et ne s'écrivent
qu'une fois.

### La provenance et l'appui

**U16. Sous « Tout », un élément du serveur porte une marque discrète ; un
élément de l'appareil n'en porte pas.** Une petite icône de nuage, à la suite
du sous-titre d'une ligne ou dans le coin d'une tuile d'album, décrite
« Sur le serveur » pour TalkBack. Sous « Appareil » ou « Serveur », aucune
marque : tous les éléments ont la même. La raison : le bureau ne marque que
le serveur, et l'appareil reste la source par défaut du téléphone.

**U17. Un élément ouvre la page de sa source.** Un album de l'appareil
ouvre `ALBUM_DETAIL`, un album du serveur `SERVER_ALBUM_DETAIL`, et de même
pour les artistes. Les deux pages existent déjà. Aucune page ne mêle les deux
sources. La raison : pas de fusion (décision du 30/08, RFC-006).

**U18. Un titre lancé de la liste met en file les titres de sa source**,
dans l'ordre affiché : appuyer sur un titre du serveur sous « Tout » joue
les titres du serveur de la liste, à partir de lui, et saute ceux de
l'appareil. La raison : le lecteur n'a pas de file mixte (`playFrom` et
`playRemoteFrom`), et le bureau fait de même (décision 9 de la RFC-005).

### La recherche

**U19. La Recherche suit le filtre de la Bibliothèque**, avec la même marque
de provenance. La raison : l'issue le demande (point 4). **C'est un écart
avec le bureau**, dont la recherche ignore le filtre et ne lit que le local.

**U20. Une seule règle de correspondance, celle de l'appareil**, appliquée
à la copie comme à l'appareil : la requête et les champs repliés, un début de
champ avant un milieu, puis l'ordre de U8. Le bouton « Chercher sur le
serveur » disparaît : la Recherche cherche déjà dans la copie. La raison : la
recherche du serveur range par ordre alphabétique `NOCASE`, ne cherche que
des débuts de mots et trouve un album par le genre de ses pistes ; mêler ses
résultats à ceux de l'appareil ferait deux règles dans une même liste.

**U21. Tant que la copie n'est pas relevée, la part du serveur vient de
la copie déjà reçue et de `/api/v2/search`**, une page de 50 par type,
réunies et sans doublon (un même identifiant ne paraît qu'une fois), puis
classées par la règle de U20 ; un résultat que la règle de l'appareil ne
retrouve pas dans ses champs passe après les autres. Cette part est **partielle, et le dit** par la ligne de
U13 : le serveur ne cherche que des débuts de mots (« mil » ne trouve pas
« Émilie », que la règle de l'appareil trouve), et seule sa première page
est lue. Un « Plus de résultats du serveur » au bas de chaque section lit la
page suivante de ce type (`song_offset`, `album_offset`, `artist_offset`).
La raison de ne pas faire mieux : la copie, une fois relevée, rend cette
étape inutile. *Option A* : c'est ainsi que la recherche marcherait
toujours, avec ses limites.

### Ce qui ne change pas

**U22. Aucune fusion, aucun dédoublonnage.** Un album présent sur
l'appareil et sur le serveur se montre deux fois sous « Tout », une fois par
source, chacun avec sa page. Deux artistes du serveur de même nom, dans deux
bibliothèques du compte, restent deux lignes. La raison : l'issue (point 5)
et la décision du 30/08 ; le dédoublonnage demande les prérequis de la
RFC-006, et c'est l'objet de la question Q1.

## La pastille Serveur

Aujourd'hui, elle porte quatre vues (Albums, Artistes, Radios, Podcasts),
l'écran de connexion sans session, l'entrée du compte et la recherche du
serveur.

- **Option 1 : la garder telle quelle.** Rien à déplacer. Mais ses Albums et
  ses Artistes refont, avec une autre pagination et un autre ordre, ce que
  montre le filtre « Serveur » : deux chemins vers les mêmes éléments, qui
  ne se rangent pas pareil.
- **Option 2 : la retirer.** Le filtre couvre les albums et les artistes.
  Mais les Radios et les Podcasts doivent trouver une autre place (deux
  pastilles à elles, ou l'Accueil), et l'écran de connexion et le compte
  aussi (les réglages les portent déjà).
- **Option 3, recommandée : la garder pour ce que le filtre ne couvre pas.**
  Elle perd ses Albums et ses Artistes, et garde les Radios, les Podcasts,
  la connexion et le compte. Son nom peut rester « Serveur ». Rien ne se
  perd, et aucun élément n'a plus deux chemins.

Le choix se fait au dernier lot : les premiers n'y touchent pas. Voir la
question Q3.

## Le découpage en lots

Chaque lot se livre seul, avec ses tests, et laisse l'application cohérente.

**BU1. Le tri commun** (petit). La comparaison `FOLD` et `NAME` en Kotlin
(U8), l'absence en dernier (U9), appliquées aux trois listes de l'appareil.
Indépendant de tout le reste, et utile même sans serveur : il range enfin
les trois listes par la même règle. Éprouvé sur la JVM, sur les cas du
bureau.

**BU2. La copie du catalogue** (gros, données seulement). Les tables sous la
clé du compte, la migration, le premier relevé par `/albums`, `/artists` et
`/songs`, la relève par le flux d'événements, le `409`, l'effacement avec le
compte (U13 à U15). Aucune interface. Éprouvé par
`MockWebServer` et un vrai Room, comme la relève du lot A de la vague 7.

**BU3. Le filtre et les listes mêlées** (moyen). Le filtre gardé par compte
(U1 à U7), les listes mêlées et triées (U10 à U12), la marque, l'appui et la
file (U16 à U18), les états vides. Dépend de BU1 et BU2. Vérifié à
l'émulateur sur le serveur réel.

**BU4. La recherche** (petit). U19 à U21. Dépend de BU2 et BU3.

**BU5. La pastille Serveur** (petit), selon la décision Q3.

Hors de ce chantier : les pages d'album et d'artiste du serveur lues dans la
copie hors ligne, les tris nouveaux (année, durée), le filtre des Playlists
(Q6) et le dédoublonnage (Q1).

*Option A* : BU2 disparaît, remplacé par la fusion de pages et la liste des
titres du serveur, et BU1 devient le tri `NOCASE` du serveur.

## Les questions à trancher

**Q1. Le dédoublonnage.** Le bureau dédoublonne déjà les albums, artistes et
titres prouvés identiques (WaveFlow#571), alors que l'issue et la décision du 30/08
l'excluent. Garder Android sans dédoublonnage (recommandé pour ce chantier,
U22), ou ouvrir une issue pour les prérequis de la RFC-006 : le hash BLAKE3
du fichier entier de chaque titre de l'appareil, puis les liens prouvés ?
Hacher des milliers de fichiers sur un téléphone a un coût qu'il faudrait
mesurer. Et l'en-tête de la RFC-006 du bureau est à corriger
(« Implementation: none yet »).

**Q2. Le chargement.** La copie dans Room (option B, recommandée), ou la
fusion de pages (option A), plus rapide à livrer mais rangée par `NOCASE`,
sans comptes, et sans tri des artistes autre que le nom ?

**Q3. La pastille Serveur.** La garder telle quelle, la retirer, ou la garder
pour les Radios, les Podcasts et le compte seulement (recommandé) ?

**Q4. Le premier relevé.** Sur tout réseau, ou seulement hors réseau
facturé ? Et le seuil de relève à l'ouverture de la Bibliothèque : quinze
minutes ?

**Q5. Les articles.** Écarter « The », « Le », « Les »… du tri des noms
comme le bureau par défaut (recommandé), avec ou sans réglage pour
l'éteindre ?

**Q6. Les playlists.** PL1 les montre en deux sections ; le bureau leur
applique le filtre. Garder PL1 (recommandé pour ce chantier), ou les passer
au filtre plus tard ?

**Q7. Le libellé.** « Appareil » (recommandé, le mot de l'application) ou
« Cet appareil », celui du bureau ? Et le troisième : « Serveur », ou le nom
d'hôte du serveur comme le bureau quand il le connaît ?
