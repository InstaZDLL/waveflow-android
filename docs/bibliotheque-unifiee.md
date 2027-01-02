# La bibliothèque unifiée : un filtre de source, comme sur le bureau

Règles arrêtées **avant le code**, comme celles des données personnelles
(`docs/donnees-personnelles.md`) et des playlists du serveur
(`docs/playlists-du-serveur.md`). **Le chantier est achevé** : ses cinq lots,
BU1, le tri commun, BU2, la copie du catalogue, BU3, le filtre et les listes
mêlées, BU4, la recherche commune, et BU5, la pastille Serveur réduite, sont
construits. « Ce qu'Android a aujourd'hui » décrit l'état d'avant.
Chaque règle dit ce qu'on doit observer, pour pouvoir s'éprouver par un test,
et donne sa raison. Une règle qui change se change ici d'abord.

Les sept choix de produit que la conception laissait ouverts ont été tranchés
par le mainteneur le 13/12, avant le code, puis, le même jour, les deux
points que ces choix laissaient ouverts et les cinq trous que les trois
passes de la revue et la revue de la PR GitHub y ont trouvés. Ils sont
écrits dans « Les décisions du 13/12 » (Q1 à Q14), et les règles U1 à U24
les appliquent.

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
  `src/services/model/catalog.rs`, `src/services/projections.rs`,
  `src/api/libraries.rs`, `src/api/folders.rs`,
  `src/services/library_folders/mod.rs`, `src/app/router.rs` et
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

Ce chantier ne dédoublonne pas : l'issue l'exclut, et Android n'a aucun des
prérequis (le hash complet des fichiers locaux, les liens prouvés). Mais
« s'aligner sur le bureau » ne veut donc pas dire qu'un album présent des
deux côtés apparaît deux fois sur le bureau : il n'y apparaît qu'une fois
quand la preuve existe. Les prérequis de la RFC-006 sur Android ont leur
issue, #177, qui dépend de la copie du catalogue (BU2) : voir la décision Q1.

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
- **Le compte des titres d'une bibliothèque** :
  `GET /api/v2/libraries/{id}/folders` rend l'arbre des dossiers de la
  bibliothèque en une réponse, jamais une page (le plafond de dossiers le
  borne), avec le `track_count` de chaque dossier et `unfiled_track_count`
  (`src/services/library_folders/mod.rs`, `filed_tree`). Un titre est rangé
  dans un dossier au plus (`track_placement` a le titre pour clé), et ces
  comptes, comme `/api/v2/songs`, ne prennent que les titres disponibles
  (`is_available=1`) : leur somme est le nombre exact de lignes de
  `/api/v2/songs?library_id=`. Depuis la RFC-036, les deux écartent aussi les
  fichiers non préférés d'un titre (`version_of`), par la même règle. Aucune
  autre route de `/api/v2` ne donne de
  total ; `getScanStatus` de Subsonic en donne un, pour tout le compte, mais
  demande un identifiant Subsonic qu'Android n'a pas.
- **La compression** : les réponses de `/api/v2` sont compressées (gzip ou
  brotli, `CompressionLayer` dans `src/app/router.rs`), et le client OkHttp
  d'Android demande gzip de lui-même : ce qui passe sur le réseau est bien
  plus petit que le JSON lu.
- **La relecture groupée** : `POST /api/v2/catalog/lookup` rend en une
  requête les fiches complètes de titres, d'albums et d'artistes nommés par
  leur identifiant, 500 au plus par type. Un identifiant invisible au compte
  manque simplement à la réponse. Elle rend aussi, à la différence des listes,
  un fichier non préféré, avec son `version_of`.
- **Ce que le flux n'annonce pas** (lu au commit `61c2441a`) : **la
  disparition d'un album** n'émet aucun événement, un album vidé par un scan
  se supprime en silence ; un artiste n'en émet un qu'à son portrait ou à une
  décision de crédit. Un titre qui revient peut n'annoncer que lui-même. Le
  `409` d'un curseur trop ancien porte le code `conflict`.
- **Les identifiants** des albums et des artistes sont dérivés de leur
  contenu et survivent à une réinstallation. **Un artiste a un identifiant
  par bibliothèque** : *déduit*, un même artiste présent dans deux
  bibliothèques d'un compte paraît deux fois dans `/api/v2/artists`.

## Les décisions du 13/12

La conception posait sept questions. Le mainteneur les a tranchées le 13/12 ;
chacune dit les règles qu'elle fixe.

**Q1. Pas de dédoublonnage dans ce chantier.** U22 tient : un élément présent
des deux côtés se montre deux fois sous « Tout ». Les prérequis de la RFC-006
sur Android (le hash BLAKE3 du fichier entier de chaque titre de l'appareil,
puis les liens prouvés) ont leur issue, #177, qui dépend de la copie du
catalogue (BU2) : c'est la copie qui porte le `full_hash` des titres du
serveur.

*Ajouté le 27/12, en construisant BU2 :* depuis la RFC-036 du serveur, la
copie ne porte que le `full_hash` du fichier **préféré** de chaque titre. Les
autres fichiers d'un même titre n'y sont pas ; #177 devra en tenir compte
(voir « La copie telle qu'elle est construite », C2).

**Q2. Le catalogue du serveur se copie dans Room** (l'option B de la partie
suivante). Les règles U13 à U15 et le lot BU2 en découlent ; la fusion de
pages au fil du défilement est écartée.

**Q3. La pastille Serveur ne garde que les Radios, les Podcasts et le
compte**, avec l'écran de connexion sans session. Les albums, les artistes et
les titres du serveur passent dans les listes mêlées de la Bibliothèque, sous
le filtre. Voir « La pastille Serveur » et le lot BU5.

**Q4. Le premier relevé ne part que sur un réseau non facturé.** Ensuite, la
relève par le flux d'événements suit sur tout réseau. Tant que le premier
relevé n'a pas abouti, « Tout » montre l'appareil seul, avec un avis. Voir
U13 et U14.

**Q5. Les articles s'ignorent dans le tri des noms**, comme sur le bureau
(« The », « Le », « Les »…), **sans réglage** pour l'éteindre. Voir U8.

**Q6. Les playlists gardent PL1**, leurs deux sections séparées. Le filtre ne
vaut que pour Albums, Artistes, Titres et la Recherche. Voir U3.

**Q7. Les libellés sont « Tout », « Appareil » et « Serveur ».** Le troisième
ne prend pas le nom d'hôte du serveur. Voir U1.

Q3 et Q4 ensemble laissaient un téléphone qui ne voit jamais de réseau non
facturé sans aucun chemin vers le catalogue du serveur, une fois la pastille
réduite (BU5) ; et la Recherche, avant le premier relevé, ne cherchait plus
que dans l'appareil. Le mainteneur a tranché ces deux points le même jour :

**Q8. Un relevé lancé à la main, sur le forfait.** Tant que le premier
relevé n'a pas abouti, l'avis de « Tout » propose « Relever maintenant ». Le
bouton lance le relevé complet sur le réseau du moment, forfait compris,
après une confirmation qui estime le volume. Le relevé automatique reste
réservé au réseau non facturé (Q4). Voir U13 et U14.

**Q9. La Recherche interroge le serveur tant que la copie n'existe pas.**
Avant le premier relevé, elle cherche dans l'appareil et sur le serveur
(`/api/v2/search`), comme aujourd'hui ; une fois le relevé fait, elle passe à
la copie. Voir U20 et U21.

La revue de la conception a relevé deux trous dans Q8 et Q9 : la
confirmation ne couvrait pas les essais répétés, et une bibliothèque
rejointe après le premier relevé restait sans copie et sans chemin. Le
mainteneur les a tranchés le même jour :

**Q10. L'accord vaut jusqu'à un plafond de transfert.** Le plafond couvre
tous les essais du relevé accepté ; au-delà, le relevé s'arrête, garde ce
que ses règles de reprise gardent, et redemande l'accord en disant le volume
déjà reçu. L'estimation de la confirmation est une estimation (« environ »),
pas une borne. Voir U14 et U15.

**Q11. Le bouton et la recherche du serveur valent pour toute bibliothèque
sans copie**, et non pour le seul premier relevé du compte : « Relever
maintenant » se propose tant qu'une bibliothèque du compte n'a pas de copie,
et la Recherche interroge `/api/v2/search` pour elle. Voir U13, U14 et U21.

La seconde passe de la revue a montré qu'un plafond qui coupe en pleine page
peut bloquer un relevé : une page plus lourde que le plafond restant serait
coupée à chaque nouvel accord, sans jamais s'écrire. Le mainteneur l'a
tranché le même jour :

**Q12. Une page commencée se finit.** Le plafond se vérifie entre les
pages : une page commencée sous le plafond va au bout et s'écrit. Le
dépassement est borné par une page, et le relevé progresse toujours. Cela
remplace la coupure en pleine page. Voir U14 et U15.

La troisième passe a montré que 500 lignes ne bornent pas le poids d'une
page : avec un plafond de 5 Mo, une page de 40 Mo commencée juste dessous
serait reçue entière, quand l'utilisateur a lu « vers 5 Mo ». Le mainteneur
l'a tranché le même jour :

**Q13. Les pages s'adaptent au plafond.** Sur un réseau facturé, la taille
de chaque page (`limit`) se calcule avant de la demander, sur ce qui reste
du plafond et sur le poids de la ligne la plus lourde reçue jusque-là,
compressé, entre 1 et 500 lignes. Le dépassement reste de l'ordre de
quelques lignes, et chaque accord fait avancer d'au moins une ligne : la
progression de Q12 tient. Voir U14 et U15.

La revue de la PR GitHub a relevé que rien ne bornait les octets reçus
avant l'accord, par l'estimation elle-même. Le mainteneur l'a tranché le
même jour :

**Q14. L'estimation a un budget, de 1 Mo.** Ses
requêtes se comptent comme le plafond, en octets compressés reçus sur un
réseau facturé. Au budget, la lecture s'annule, même au milieu d'une page :
rien n'est écrit, il n'y a pas de progression à garder. La confirmation
s'ouvre alors sans volume, avec ce qui est exact, et le plafond tombe à son
plancher. Aucun octet au-delà du budget ne part sans accord, et l'accord
reste éclairé. Voir U14.

Le seuil de quinze minutes de U14 reste une valeur de départ.

## 1. Le chargement sous « Tout »

Deux façons de mêler une liste en mémoire, celle de l'appareil, et une liste
qui arrive du serveur. La seconde, la copie, a été retenue le 13/12 (Q2) ;
la première reste décrite pour la raison du choix.

### Option A, écartée : fusionner des pages au fil du défilement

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

### Option B, retenue : une copie du catalogue du serveur dans Room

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
  demande le relevé complet de cette bibliothèque (U14).
- **Une base à elle**, `catalogue.db`, hors de la sauvegarde d'Android :
  trois tables et une table de curseurs, toutes sous la clé du compte. La
  conception prévoyait une migration de `waveflow.db` ; voir C1 pour la
  raison du changement.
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
- **Du disque** : *mesuré* le 27/12 sur un catalogue fabriqué, **13,4 Mo pour
  20 000 titres**, 2 000 albums et 1 500 artistes, soit environ 670 octets
  par titre. Le double le temps de relire une copie existante (C5).
- **De la mémoire** : la copie se lit en mémoire comme la bibliothèque de
  l'appareil. Le `LibraryStore` tient déjà des milliers de titres ainsi.

Les risques :

- **Une copie périmée.** Entre deux relèves, un titre retiré du serveur se
  montre encore ; l'appui sur sa page répond `404`. La page le dit, comme
  une fiche absente le dit déjà (D27).
- **Un relevé interrompu ou décalé** : la pagination par `offset` n'est
  stable que si le catalogue ne bouge pas. Un relevé se vérifie donc par le
  curseur d'événements de sa bibliothèque, et se refait s'il a bougé (U15) ;
  pendant ce temps, les listes montrent ce qu'elles montraient avant, et
  l'avis de U13 le dit.
- **Un catalogue que le serveur ne laisse plus voir** : la bibliothèque dont
  le compte n'est plus membre cesse de répondre ; sa copie se retire au
  relevé suivant. Ce que l'appareil a déjà reçu y reste jusque-là, ce que la
  RFC-007 accepte de tout cache (décision 2).
- **La batterie et le forfait** : le premier relevé est gros. Il ne part
  de lui-même que sur un réseau non facturé (décision Q4, U14) ; sur un
  téléphone qui ne voit jamais de Wi-Fi, c'est l'utilisateur qui le lance
  sur son forfait, après une estimation du volume et dans un plafond de
  transfert (décisions Q8 et Q10).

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

### La décision : l'option B (Q2, 13/12)

**Une copie du catalogue dans Room, sous la clé du compte.** C'est le seul
chemin qui donne à Android le même ordre que le bureau, les mêmes tris pour
les deux sources, des comptes justes et des listes hors ligne. Le serveur
offre déjà tout ce qu'elle demande (`/api/v2/songs` trié et paginé, le flux
d'événements, `full_hash`) : aucune demande au serveur n'est nécessaire. Le
prix est un lot de données de la taille du lot A de la vague 7, découpé
ci-dessous pour que le filtre arrive tôt. L'option A aurait livré le filtre
plus vite, mais rangé par `NOCASE`, sans comptes, et sans tri des artistes
autre que le nom.

## Les règles

### Le filtre

**U1. Trois valeurs : « Tout », « Appareil » et « Serveur », « Tout » par
défaut** (décision Q7). Le bureau dit « Tout », « Cet appareil » et
« Serveur », ou le nom d'hôte du serveur quand il le connaît ; Android garde
« Serveur », sans nom d'hôte. « Appareil » tient mieux dans une pastille de
téléphone et reprend le mot que l'application donne déjà à cette source
(« Aucun morceau sur l'appareil »). Le défaut est celui du bureau : la
bibliothèque montre tout ce qu'on a.

**U2. Le filtre se garde par compte**, sous la clé de compte de D1, dans le
DataStore des réglages. Un compte qui n'a jamais choisi a « Tout ». Une
valeur illisible ou inconnue se lit « Tout », comme sur le bureau : une
valeur écrite par une version plus récente ne doit pas cacher la moitié de
la bibliothèque. La raison du « par compte » : le bureau le garde par profil,
et sur Android le compte tient lieu de profil.

**U3. Un seul filtre pour Albums, Artistes, Titres et la Recherche**
(décision Q6). Le changer dans une vue le change dans les autres. Les
Playlists gardent leurs deux sections, celles de l'appareil puis « Sur le
serveur » (PL1), et les Favoris restent ceux du serveur (D26) : ni l'une ni
l'autre ne reçoit le filtre. C'est un écart voulu avec le bureau, qui
applique le filtre aux playlists : PL1 est une décision du 30/08, confirmée
le 13/12.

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
serveur la lance elle-même, comme PL1 le fait pour les playlists. Tant que
le premier relevé n'a pas abouti, la liste du serveur est vide et l'avis de
U13 tient sa place, sous l'invite. Sans session et sans permission, la vue
reste la porte entière, comme aujourd'hui. La raison : rien de ce que montre
le serveur ne lit l'appareil (PL1, décision du 11/12).

**Ce qui a été lu sans la permission ne compte pas.** Un titre du serveur
démarre le service, qui lit l'appareil sans attendre l'accord : Android rend
une liste vide, sans erreur, et ne dit rien quand l'accord arrive. L'appareil
reste donc « à lire », jamais « vide », et l'accord, donné dans l'application
ou dans les paramètres d'Android, le fait relire une fois. Pendant cette
relecture, « Tout » garde les lignes du serveur, comme en E7.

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
(« Kills » avant « The Kills », « Abba » avant « A-ha »). U10 ne départage
qu'après tout cela. La règle est écrite en Kotlin, éprouvée sur les cas du
bureau (« Émilie » avant « Zoé », « Björk » à côté de « bjork », « The
Beatles » sous B, « Les Rita Mitsouko » sous R), et **elle s'applique aussi
quand seul l'appareil est montré**. La raison : une règle par source ferait
sauter un album de place quand on change de filtre. Cela change l'ordre
actuel de l'appareil : « Émilie » quitte la fin de la liste.

- **L'article initial s'écarte toujours, sans réglage** (décision Q5) : c'est
  le comportement par défaut du bureau, et Android n'offre pas de quoi
  l'éteindre. La liste des articles est celle du bureau, à garder alignée
  avec elle (`collation.rs`, `src/lib/sortName.ts`).
- Le SQLite du framework, celui de Room ici, ne laisse pas une application
  déclarer sa propre collation, et ses collations `UNICODE` et `LOCALIZED`
  (celles d'ICU) ne sont pas celles du bureau ni n'écartent d'article : le
  tri se fait en mémoire, comme aujourd'hui pour les albums. Une clé
  repliée peut se calculer à l'écriture de la copie pour l'accélérer.
- **Les deux sources passent par `normalize_name`**, y compris l'appareil. Le
  bureau ne le fait que pour le serveur : ses clés locales viennent de
  `canonical_name`, qui garde les accents et ne change pas « & » en « and ».
  Une seule clé pour les deux est ce qui met « Björk » et « bjork » à égalité.
- Un nom fait de seule ponctuation (« ??? ») a une clé vide : il se range
  avant tous les autres, comme sur le bureau. Ce n'est pas une absence.

**U9. Une valeur absente se range en dernier**, quel que soit le tri : un
titre sans artiste après tous les artistes nommés, sous « Artiste inconnu ».
La raison : c'est ce que fait le bureau pour les titres (`expr IS NULL` en
tête de clé), et ce que fait le serveur pour les siens (`NULLS LAST`), et
ranger « Artiste inconnu » parmi les A, comme aujourd'hui, mélange un nom et
une absence. « Artistes variés » est un nom, et se range comme tel. Par nombre
de titres aussi, « Artiste inconnu » reste après tous les artistes nommés, même
quand il en a le plus. Pour un album sans tag (« Album inconnu »), l'absence est
celle du titre. Dans le tri par titre, il passe en dernier ; dans le tri par
artiste, il suit les autres albums de son artiste. Dans le tri par ajout, sa date
est connue, et c'est elle qui le place.

**U10. Une égalité se départage par la source, l'appareil d'abord, puis par
l'identifiant.** La raison : un ordre total, donc stable d'une composition à
l'autre et d'un filtre à l'autre ; c'est le départage du bureau (`source,
id`). Avant ce départage, une égalité d'artiste, de date d'ajout ou de nombre
de titres garde l'ordre des titres ou des noms, comme avant ce chantier. Le
bureau fait de même, sauf pour ses albums par ajout, qu'aucun titre ne départage.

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
viendront avec leur propre issue. Aucun tri n'est « inconnu du serveur » :
le client trie la copie, et compte lui-même ce que le serveur ne trie pas
(« Nombre de titres »). L'ajout récent d'un album n'a pas tout à fait le
même sens des deux côtés (la piste la plus récente sur l'appareil, la
création de l'album sur le serveur) : l'écart est accepté, les deux disent
« arrivé récemment ».

**U12. Le tri choisi se garde comme aujourd'hui**, par vue, dans l'état
sauvé de sa route ; il ne dépend pas du filtre. La raison : changer de filtre
ne doit pas changer d'ordre.

### Le chargement

**U13. Tant que le premier relevé d'un compte n'a pas abouti, « Tout »
montre l'appareil seul, avec un avis** (décision Q4). L'avis est une ligne
discrète au-dessus de la liste, qui dit pourquoi le serveur n'y est pas :
« Le catalogue du serveur se lira sur un réseau non facturé (Wi-Fi). » tant
que le relevé attend ce réseau, « Catalogue du serveur en cours de
lecture… » pendant qu'il se fait. Tant que le relevé attend son réseau et
que le téléphone en a un, facturé, l'avis porte « Relever maintenant »
(décisions Q8 et Q11, U14) ; sans réseau du tout, il ne le porte pas, le
bouton n'aurait rien sur quoi partir. Sous « Serveur », l'avis tient lieu de
liste. La liste du serveur ne paraît qu'une fois le relevé complet (U15),
jamais à moitié : un premier relevé interrompu ne montre rien de ce qu'il a
déjà reçu.

Ensuite, les listes montrent la copie telle qu'elle est, sans attendre une
relève. Une relève en échec ne vide rien : la copie reste, et l'avis dit
« Serveur injoignable » avec « Réessayer ». Une copie restée partielle
(U15), ou qui attend un relevé complet (U14), le dit de même : « Catalogue
du serveur incomplet ». Une bibliothèque du compte qui n'a pas encore de
copie (rejointe après le premier relevé) ne paraît pas dans les listes, et
cet avis la nomme : « La bibliothèque « Jazz » se lira sur un réseau non
facturé (Wi-Fi). », avec « Relever maintenant » aux mêmes conditions que
plus haut (décision Q11). La raison : le serveur ne doit jamais rendre la
bibliothèque de l'appareil plus lente à paraître, et une liste incomplète
ne doit pas passer pour entière.

**U14. Deux sortes de relève, deux règles de réseau** (décisions Q4 et
Q8) :

- **un relevé complet** (le premier relevé d'un compte, le relevé d'une
  bibliothèque que le compte vient de rejoindre, celui qu'un `409` demande,
  et celui qui suit trois essais décalés, U15) **ne part de lui-même que
  sur un réseau non facturé** (`NET_CAPABILITY_NOT_METERED`). Il attend ce
  réseau ; s'il le perd en chemin, il s'arrête à sa page et reprend selon
  U15. La raison : c'est le gros du réseau, des dizaines de Mo pour un
  grand catalogue ;
- **une relève par le flux d'événements** part **sur tout réseau** : à
  l'ouverture d'une session, à l'ouverture de la Bibliothèque si la
  dernière relève date de plus de **quinze minutes**, sur « Réessayer », et
  quand on tire pour actualiser.
  Quinze minutes est une valeur de départ, que la décision Q4 n'a pas
  discutée, à revoir à l'usage. La raison : le catalogue d'un serveur change
  peu, et une relève sans changement ne coûte que la liste des
  bibliothèques ; s'y ajoutent, pour une bibliothèque qui a bougé, les pages
  de son flux et la relecture de ce qu'elles nomment (C6).

Un relevé complet qui échoue autrement que par la perte de son réseau (le
serveur injoignable, un `5xx`) s'arrête à sa page, et l'avis de U13 dit
« Serveur injoignable » avec « Réessayer », même avant le premier relevé
abouti. « Réessayer », comme l'ouverture de la Bibliothèque passé le seuil,
relance ce qui attend : le relevé complet si le réseau n'est pas facturé,
la relève par le flux sinon. Un relevé complet n'attend donc jamais un
réseau qu'il a déjà. Un relevé lancé à la main (plus bas) garde son
accord : « Réessayer » le relance sur le réseau du moment, quel qu'il soit,
dans son plafond.

**Tirer pour actualiser.** La Bibliothèque, la liste des playlists, la page
d'une playlist du serveur et « Musique gardée » se tirent vers le bas. Le
geste demande les relèves qui existent déjà, sans rien y ajouter :

- **d'abord le journal** (D10 de `docs/donnees-personnelles.md`), **puis le
  flux d'événements**, sans attendre les quinze minutes. Dans cet ordre, un
  titre retiré d'une playlist gardée se juge au premier geste (HO4 de
  `docs/hors-ligne.md`) ; dans l'autre, il en faudrait deux. Le geste ne prouve
  rien lui-même, et ne raccourcit aucun délai : un départ d'album attend
  toujours son quart d'heure ;
- **jamais de relevé complet de plus** : ni estimation, ni accord, ni
  « Réessayer ». Sur un réseau facturé, un relevé complet attend toujours ;
- **l'indicateur tourne jusqu'à la fin** de ces deux relèves et du passage du
  suivi, réussis ou non. Il n'attend ni les téléchargements, ni un relevé
  complet en cours, qui peut durer des minutes : l'avis de U13 le dit, et le
  flux le suit. Il s'arrête aussitôt que la session se ferme ou change, sans
  rien dire d'un compte qu'on ne voit plus. Un serveur qui n'a pas répondu au
  journal n'est pas redemandé pour le catalogue, sauf si c'est le réseau qui a
  changé en route ;
- **un échec se dit** en passant : « Pas de réseau. », « Serveur
  injoignable. », « L'actualisation n'a pas abouti. » ;
- un geste fait pendant une actualisation, d'où qu'elle soit partie, s'y fond ;
- le lecteur d'écran a la même chose par l'action « Actualiser » du titre de la
  page, par le menu d'une playlist, et par l'avis « Cette playlist n'est plus
  là. » quand il remplace la page. Il entend le début et la fin.

Sans session, et sous le filtre « Appareil », la page ne se tire pas : rien
n'y vient du serveur, et l'appareil se suit déjà de lui-même.

Une seule relève à la fois, comme D11. Un relevé complet qui attend son
réseau n'est pas en cours : il n'empêche pas les relèves par le flux des
autres bibliothèques du compte.

**Le relevé lancé à la main** (décisions Q8, Q10 et Q11). « Relever
maintenant », dans l'avis de U13, se propose **pour tout relevé complet qui
attend son réseau** : celui d'une bibliothèque sans copie, que ce soit au
premier relevé du compte ou pour une bibliothèque rejointe après lui
(Q11), et celui qu'un `409` ou trois essais sans suite (U15) ont laissé en
attente sur une copie existante. Le bouton ouvre une confirmation, puis
lance ces relevés sur le réseau du moment, forfait compris. Annuler la
confirmation ne change rien : les relevés attendent toujours leur réseau.

Le relevé qui suit un `409` suit donc la même règle que celui d'une
bibliothèque rejointe : il ne part de lui-même que sur un réseau non
facturé, et le bouton le lance sur le forfait. La différence est dans ce
qu'on voit pendant l'attente : la bibliothèque rejointe n'a rien à montrer,
celle du `409` garde sa copie, qui se lit et se cherche, et l'avis la dit
incomplète (U13). La raison de lui donner le bouton quand même : après un
`409`, le flux ne peut plus rattraper la copie ; sans Wi-Fi, elle resterait
périmée sans limite, et les titres retirés du serveur y resteraient. Un
`409` ne vient d'ailleurs qu'après plus de trente jours sans relève, et
plus de 10 000 événements, puisque la relève par le flux part sur tout
réseau.

**L'accord et son plafond** (décision Q10). L'accord vaut pour les relevés
qu'il a lancés, jusqu'à ce qu'ils aboutissent, et dans un **plafond de
transfert** qui couvre tous leurs essais : une reprise après une perte de
réseau, un essai refait depuis la première page parce que la tête a bougé
(U15), « Réessayer » après un `5xx`. Ils reprennent sans redemander, sur
tout réseau, tant que le plafond n'est pas atteint. L'accord ne se garde
pas et n'est pas un réglage : un relevé complet d'après attend de nouveau
un réseau non facturé, et le bouton se propose de nouveau.

- **Le plafond vaut une fois et demie l'estimation, et jamais moins de
  5 Mo.** La raison : l'estimation est une moyenne de vingt lignes, et une
  moitié de plus laisse aboutir un relevé dont le catalogue est plus lourd
  qu'elle ne l'a vu, ou qui a refait quelques pages ; un second essai
  entier depuis la première page (deux fois l'estimation) le dépasse, et
  c'est précisément le cas où l'utilisateur doit savoir ce qu'il paie. Le
  plancher de 5 Mo évite de redemander pour un petit catalogue, où la
  question coûterait plus d'attention que les données.
- **Le transfert se compte en octets reçus sur le réseau, compressés** :
  les corps des réponses, tels qu'un intercepteur réseau d'OkHttp les voit
  passer, avant que le client ne les décompresse (un intercepteur réseau
  observe les données « telles qu'elles passent sur le réseau », gzip
  compris, contrairement à un intercepteur d'application). Ne comptent que
  les octets reçus pendant que le réseau du moment est facturé : ce que le
  Wi-Fi apporte ne coûte rien au forfait. Les en-têtes ne comptent pas,
  quelques centaines d'octets pour une page de 500 lignes.
- **Le plafond se vérifie entre les pages** (décision Q12). Avant de
  demander une page, le relevé compare le transfert compté au plafond :
  au-dessous, il demande la page, qui va au bout et s'écrit dans sa
  transaction (U15), même si elle fait passer le plafond ; au-dessus ou à
  égalité, il s'arrête là. La raison : une page coupée en chemin n'est pas
  écrite ; plus lourde que le plafond restant, elle serait coupée à chaque
  nouvel accord, et le relevé consommerait le forfait sans jamais avancer.
- **La page se taille sur ce qui reste** (décision Q13). Sur un réseau
  facturé, sous un accord, la taille de la page se calcule avant chaque
  demande :

  `limit = min(500, max(1, ⌊R / (2 × P)⌋))`

  où `R` est ce qui reste du plafond (le plafond moins le transfert
  compté, en octets compressés) et `P` le **poids de référence** de la
  liste lue (titres, albums ou artistes), dans la même unité.
  - **Le poids d'une ligne, compressé, s'estime** : gzip compresse une
    réponse entière, et le poids compressé d'une ligne seule ne se lit nulle
    part. Il vaut la taille de la ligne dans le JSON lu, multipliée par le
    taux de compression de sa page (les octets reçus sur les octets
    décompressés). Une ligne lourde le reste ainsi, au lieu de se fondre
    dans la moyenne de sa page.
  - **Le poids de référence** est, pour la première page d'une liste, celui
    de la ligne la plus lourde de l'échantillon de l'estimation (la page de
    vingt lignes de cette liste) ; ensuite, le plus lourd observé dans
    cette liste, échantillon et pages reçues ensemble. Il ne fait que
    monter, liste par liste : une liste d'artistes légère ne taille pas les
    pages de titres. Si l'échantillon d'une liste est revenu vide, elle n'a
    pas encore de poids de référence : sa première page se demande d'une
    ligne, et la ligne reçue, s'il y en a une, donne `P`. Une liste encore
    vide se sait finie à cette page d'une ligne revenue vide.
  - **Le facteur 2** est la marge de la règle : une page se taille pour
    peser la moitié de ce qui reste, si ses lignes pèsent la plus lourde
    déjà vue. Les pages raccourcissent à mesure que le plafond approche,
    jusqu'à une ligne quand il reste moins de deux poids de référence
    (`R < 2 × P`).
  - **Quand une page passe le plafond.** Tant que `R ≥ 2 × P`, une page ne
    le passe que si ses lignes pèsent en moyenne plus du double de la plus
    lourde déjà vue. Quand `R < 2 × P`, le minimum d'une ligne s'applique,
    et cette ligne peut passer le plafond sans être plus lourde que les
    autres : une ligne de 1 800 octets quand il reste 1 500 octets et que
    `P` vaut 1 000. Elle le passe alors d'au plus son propre poids. Le poids
    d'une page compte aussi son enveloppe compressée (l'en-tête gzip, les
    crochets du tableau), quelques dizaines d'octets, qui s'ajoutent au
    transfert compté comme le reste.
  - **Le dépassement** est donc de l'ordre d'une ligne : la dernière page
    demandée sous le plafond fait une ligne et le passe d'au plus son
    poids, ou elle est plus longue et ne le passe que si ses lignes pèsent
    plus du double de tout ce qu'on a vu. Ce n'est pas une
    borne stricte en octets (une ligne n'en a pas), mais une page de 40 Mo
    sous un plafond de 5 Mo, taillée pour 2,5 Mo au plus, demanderait des
    lignes seize fois plus lourdes que les plus lourdes reçues. Chaque
    accord avance d'au moins une ligne :
    la progression de Q12 tient.
  - **Sans accord en cours**, sur un réseau non facturé, les pages font 500
    lignes : rien n'est compté.

  Vérifié dans le serveur : les trois listes du relevé valident leur page
  par `BrowsePage::new` (`src/services/model/browse.rs`), qui accepte tout
  `limit` de 1 à 500 (`MAX_BROWSE_LIMIT`) et tout `offset` positif ou nul,
  et répond `422` hors de ces bornes. Leurs requêtes portent
  `LIMIT ? OFFSET ?` sur un ordre total, fini par l'identifiant : l'`offset`
  compte des lignes, et la ligne qui s'y trouve ne dépend pas de la taille
  des pages d'avant.
- **Au plafond**, le relevé s'arrête entre deux pages, la dernière écrite.
  Il garde ce que ses règles de reprise gardent : il reprendra à sa
  première ligne non écrite si la tête n'a pas bougé, depuis la première
  sinon. L'avis
  demande de nouveau l'accord, avec le volume déjà reçu et ce qui reste,
  sous la même forme que la confirmation : « 12,4 Mo reçus sur le réseau
  mobile. Il reste environ 4 Mo à lire ; le relevé s'arrêtera de nouveau
  vers 6 Mo pour redemander. Continuer ? ». Ce qui reste s'estime avec les poids de ligne de
  l'estimation, **liste par liste** : rien pour une liste finie,
  l'estimation de la liste moins les lignes déjà lues pour celle en cours,
  l'estimation entière pour une liste pas commencée ; tout, si la tête a
  bougé. Une liste de titres finie ne masque donc pas les albums ou les
  artistes qui restent. Un nouvel accord ouvre un nouveau plafond, sur ce
  reste. Refuser laisse le relevé en attente d'un réseau non facturé.

**L'estimation du volume**, lue avant la confirmation, sans relevé, pour
les seules bibliothèques que le bouton va relever :

0. **Les bibliothèques** : `GET /api/v2/libraries`, qui dit lesquelles sont
   encore à relever. Quelques centaines d'octets, comptés dans le budget. La
   copie s'aligne sur cette réponse, comme à toute relève : celle d'une
   bibliothèque que le compte n'a plus est retirée.
1. **Le nombre de titres** : pour chaque bibliothèque,
   `GET /api/v2/libraries/{id}/folders` ; la somme des `track_count` et de
   `unfiled_track_count` est le nombre exact de titres que le relevé lira
   (voir « Ce que le serveur offre »). La réponse porte tout l'arbre : de
   quelques Ko à, *déduit*, quelques centaines de Ko compressés pour une
   bibliothèque au plafond de 5 000 dossiers (`MAX_FOLDERS_PER_LIBRARY`,
   `src/services/library_folders/mod.rs`). Une bibliothèque rangée d'après
   ses dossiers du disque (`src/services/library_folders/disk.rs`, #496 du
   serveur) en reçoit un par dossier, et une grande collection classée par
   artiste et par album en a des milliers.
2. **Le poids d'une ligne** : une page de vingt lignes de `/api/v2/songs`,
   de `/api/v2/albums` et de `/api/v2/artists`, sans filtre de
   bibliothèque, comptée comme le plafond, en octets compressés reçus. Le
   poids moyen d'une ligne de chaque liste en sort, et le poids estimé de la
   plus lourde, qui sert de poids de référence à la première page de la
   liste (Q13, plus haut). Mesuré et non fixé : une
   ligne de titre porte des listes (artistes, genres, contributeurs) dont la
   longueur dépend du catalogue. Une page de vingt lignes se compresse moins
   bien qu'une page de 500 : la mesure penche du côté prudent.
3. **L'estimation** : chaque titre compte pour une ligne de titre, une ligne
   d'album et une ligne d'artiste. Il y a au plus autant d'albums que de
   titres, puisqu'un album n'est listé qu'avec un titre disponible
   (`src/services/projections.rs`) ; un artiste par titre est une marge,
   *déduite* : un catalogue a bien moins d'artistes que de titres. **Ce
   n'est pas une borne** : la moyenne de vingt lignes peut se tromper, dans
   un sens ou dans l'autre. C'est le plafond qui protège le forfait. Les
   lignes déjà écrites d'un relevé interrompu ne se comptent pas, si la tête
   n'a pas bougé : il reprendra après elles (U15).

La confirmation donne le nombre de titres, l'estimation et le plafond, tous
deux arrondis au Mo supérieur, par exemple : « Relever le catalogue du
serveur sur le réseau mobile ? 12 412 titres, environ 8 Mo. Le relevé
s'arrêtera vers 12 Mo pour vous redemander. » Le plafond s'y lit avec son
plancher : pour une estimation de 2 Mo, « vers 5 Mo ». La raison : l'accord
permet d'aller jusqu'au plafond sans nouvelle question, et l'utilisateur
doit voir ce qu'il permet, pas seulement ce qu'on prévoit. Le texte dit
« vers » et non « au plus » parce que le plafond se vérifie entre les pages
(Q12) : l'arrêt vient à la fin de la page qui le passe. Les pages taillées
sur ce qui reste (Q13) font de ce dépassement l'affaire d'une ligne, sauf
des lignes plus du double plus lourdes que toutes celles déjà vues ; « vers »
le dit sans promettre un octet près.

**Le budget de l'estimation** (décision Q14). Les requêtes de l'estimation partent
sur le forfait sans accord, puisque sans elles la confirmation ne dirait
rien ; mais une ligne peut être très lourde (Q13), et l'arbre des dossiers
aussi : rien ne bornerait ce qu'elles reçoivent. Elles ont donc un budget.

- **1 Mo, compté comme le plafond** : octets compressés des corps reçus
  pendant que le réseau est facturé, par le même intercepteur réseau. La
  valeur : la coordination proposait 256 Ko, assez pour une estimation
  ordinaire (quelques dizaines de Ko), mais l'arbre d'une bibliothèque au
  plafond de 5 000 dossiers pèse, *déduit*, quelques centaines de Ko : à
  256 Ko, la confirmation perdrait son volume précisément pour les grandes
  collections, où il compte le plus. 1 Mo couvre cet arbre et les trois
  échantillons, et reste un cinquième du plancher de 5 Mo : il ne décide
  jamais à lui seul de la facture.
- **L'ordre des requêtes** : d'abord `/folders` pour chaque bibliothèque,
  puis les échantillons des titres, des albums et des artistes. Le nombre
  de titres, exact, passe avant le poids des lignes, qui n'est qu'une
  moyenne.
- **Au budget**, la requête en cours s'annule, même au milieu d'une
  réponse : l'estimation n'écrit aucune ligne du catalogue, seulement la liste
  des bibliothèques, et n'a pas de progression à garder.
  Ce qu'elle a déjà reçu sert, ce qui est coupé s'oublie.
- **Si les échantillons dépassent le budget**, la confirmation s'ouvre sans
  volume : elle garde le nombre de titres, exact, et le plafond tombe à son
  plancher, par exemple « 12 412 titres, volume inconnu. Le relevé
  s'arrêtera vers 5 Mo pour vous redemander. » Une liste dont l'échantillon
  n'est pas arrivé entier n'a pas de poids de référence : sa première page
  se demande d'une ligne (Q13, plus haut).
- **Si `/folders` lui-même dépasse le budget**, les comptes déjà reçus ne
  font pas un total, et aucun échantillon n'est demandé : la confirmation
  s'ouvre sans nombre de titres ni volume, avec le plafond à son plancher,
  « Volume inconnu. Le relevé s'arrêtera vers 5 Mo pour vous
  redemander. » Il faudrait plusieurs bibliothèques à des milliers de
  dossiers chacune.
- **Au plafond, sans estimation**, la nouvelle demande estime ce qui reste
  avec les poids de ligne observés pendant le relevé, liste par liste,
  comme plus haut ; une liste pas encore commencée y compte pour un poids
  inconnu, et le texte dit « volume restant inconnu ». Le nouveau plafond
  suit la même règle, plancher compris.

Ainsi, aucun octet au-delà du budget ne part sans accord, à celui près qui le
constate, et l'accord reste éclairé : l'utilisateur voit toujours où le relevé
s'arrêtera. Ce que le
réseau avait déjà en route quand la requête s'annule n'est pas compté : le
téléphone ne le voit pas.

Si l'une des requêtes de l'estimation échoue, aucune
confirmation ne s'ouvre : l'avis dit « Serveur injoignable » avec
« Réessayer », comme un relevé en échec. Ici, « Réessayer » relance
l'estimation, puis ouvre la confirmation, et non la relève par le flux :
aucun accord n'existe encore, et sans cela le relevé demandé resterait en
attente de son réseau.

**U15. Un relevé ne vaut que si sa bibliothèque n'a pas bougé pendant
lui.** Il se fait bibliothèque par bibliothèque, page par page, chaque page
écrite dans sa transaction. Les trois listes du serveur prennent un filtre
`library_id`, et chaque album, artiste et titre qu'elles rendent porte le
sien : chaque ligne de la copie le garde, et le relevé d'une bibliothèque
ne touche que ses lignes, jamais celles d'une autre bibliothèque du compte. La tête du flux de la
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
  lue : aucun événement ne la ramènerait. Après trois essais, le relevé
  s'arrête et repart à la prochaine occasion de U14 (ouverture de la
  Bibliothèque passé le seuil, « Réessayer »), sur un réseau non facturé,
  ou par « Relever maintenant ». Un relevé lancé à la main s'arrête de même
  après trois essais, même sous son plafond, et son accord prend fin : trois
  têtes qui bougent disent un serveur en plein scan, qu'un quatrième essai
  sur le forfait ne rattraperait pas mieux.
  Une copie déjà montrée garde ce qu'elle a et se dit incomplète (U13) ; un
  premier relevé ne montre toujours rien.

Un relevé interrompu reprend à sa première ligne non écrite si la tête n'a
pas bougé depuis son début, et depuis la première sinon, pour la même
raison. Les pages n'ont pas toutes la même taille (Q13, U14) : le relevé ne
garde donc pas un numéro de page, mais, par liste, l'`offset` de sa
première ligne non écrite, qui avance du nombre de lignes de chaque page
écrite. La reprise redemande à cet `offset`, avec la taille que la règle de
U14 donne à ce moment. Une liste se sait finie à une page plus courte que
le `limit` **demandé pour elle**, et non que 500. Une page interrompue par
une perte de réseau ou un `5xx` n'est pas écrite et se redemande ; le
plafond, lui, n'interrompt jamais une page : il arrête le relevé entre deux
pages, la dernière écrite (décisions Q12 et Q13, U14). Le relevé qui suit
un `409` obéit à la même règle. Les doublons qu'un ajout pendant le
relevé ferait paraître se reconnaissent à l'identifiant et ne s'écrivent
qu'une fois.

### La copie telle qu'elle est construite

Ajouté le 27/12 avec le lot BU2 (lot 35), là où le code a demandé une règle
de plus.

**C1. La copie a sa propre base Room, `catalogue.db`**, et `waveflow.db` ne
change pas. La raison : la copie se redemande au serveur, l'historique et les
playlists de l'appareil non. Séparées, la première peut être vidée sans
toucher aux secondes.

- Elle **n'entre ni dans la sauvegarde d'Android ni dans le transfert
  d'appareil**, elle et ses fichiers annexes (`-wal`, `-shm`, `-journal`) :
  ce qui se relit n'a pas à prendre la place de ce qui ne se relit pas. La
  sauvegarde s'arrête à 25 Mo pour toute l'application, et la copie de
  20 000 titres en prend treize.
- Absente, illisible ou d'une autre version, elle **se recrée vide**, et un
  relevé complet se redemande selon U14. L'application ne tombe pas.
- L'effacement d'un compte touche donc deux bases, et n'est plus une seule
  transaction. **La copie s'efface d'abord**, puis le filtre du compte dans les
  réglages (E4), le reste ensuite, et la fermeture du compte reste à reprendre
  au démarrage (D8 ter) tant que tout n'est pas fait. La copie ne se lit que par la session ouverte :
  celle d'un compte fermé ne se montre pas, même entre les deux.

**C2. La copie suit `/api/v2/songs`** : un titre y a une ligne, celle de son
fichier préféré. Un titre que la relève relit avec un `version_of` en sort.
La raison : sinon, un même titre se montrerait une fois après un relevé, et
deux après une relève. **La limite, pour #177** : le `full_hash` des fichiers
non préférés n'est pas dans la copie, et un fichier de l'appareil identique à
l'un d'eux ne s'y reconnaîtra pas.

**C3. Un artiste crédité seulement comme compositeur, producteur ou autre
reste dans la copie**, comme dans `/api/v2/artists`. Son nombre de titres ne
compte que ses crédits d'artiste : il peut être nul. La raison : la liste du
serveur les montre ; les écarter est un choix d'affichage. **La vue Artistes ne
montre pas ceux qui n'ont aucun titre à eux** (28/12, BU3). La raison : leur
ligne dirait « 0 titre », et l'appareil, qui déduit ses artistes de ses
titres, n'en a jamais. Depuis BU5, qui retire la liste d'artistes de la
pastille Serveur, leur page ne s'ouvre plus que d'un favori, ou de la partie
« Sur le serveur » de la Recherche tant que leur bibliothèque n'est pas
copiée. C'est un écart avec le bureau, lu au commit
`903691e52` : sa moitié locale demande un titre (`track_artist`), sa moitié
serveur liste tout `remote_artist`, sans raison écrite. Un artiste d'album
sans titre crédité à son nom n'y est donc pas non plus ; ses albums restent
dans la vue Albums.

**C4. Rien dans la copie ne cite un absent.** Un album sans plus aucun titre
sort de la copie à la fin de la relève, puisque le serveur n'annonce pas sa
disparition ; de même un artiste que plus rien ne cite. À l'inverse, un titre
relu qui cite un album ou un artiste que la copie n'a pas fait relire cet
album et cet artiste, dans la même page : le serveur peut n'annoncer que le
titre. Si l'album reste introuvable, le titre s'écrit sans album ; un artiste
introuvable, de même, ne laisse que son nom. Une fiche que la relecture n'a pas
demandée est jetée : sinon, un serveur fautif en ferait relire sans fin.

**C5. Un relevé en cours ne se voit pas.** Ses lignes portent un numéro de
relevé, propre à une bibliothèque du compte, et la copie montrée est celle
dont sa bibliothèque porte le numéro : la publication change ce numéro et
retire les anciennes lignes, dans une transaction. Une copie existante reste entière pendant qu'on la relit, au
prix du double de place le temps du relevé.

**C6. Une tête derrière le curseur gardé vaut un `409`.** Un serveur restauré
d'une sauvegarde peut reculer ; il répondrait alors des pages vides, et la
copie se croirait à jour. Elle attend un relevé complet. À l'inverse, une tête
égale au curseur dit que rien n'a bougé : aucune requête ne part pour cette
bibliothèque.

**C7. Un réseau perdu n'est pas une panne.** Une relève coupée parce que le
réseau a changé ne dit pas « Serveur injoignable » : elle repart quand un
réseau arrive. Une relève en panne se retente aussi d'elle-même sur un autre
réseau, jamais sur celui où elle a échoué. L'estimation, elle, ne repart que
sur « Réessayer » : sa confirmation ne doit pas s'ouvrir longtemps après
l'appui.

### Les écrans tels qu'ils sont construits

Ajouté le 28/12 avec le lot BU3 (lot 36), là où le code a demandé une règle
de plus.

**E1. Le filtre est un menu**, à côté de celui du tri, replié sur la valeur
choisie. La raison : trois pastilles de plus, sous les six du sélecteur, ne
tiennent pas à côté d'un compte et d'un tri sur un téléphone. À grande police
ou sur un écran étroit, la rangée passe à la ligne au lieu de couper ce qui
est choisi.

**E2. La copie se lit à la première ouverture d'Albums, d'Artistes, de
Titres ou de la Recherche** (R1), pas au démarrage, puis se tient à jour : un retour sur la liste la
retrouve telle quelle. L'appareil se montre toujours d'abord ; les lignes du
serveur s'y ajoutent quand elles sont prêtes, même si la copie a été lue la
première. **La limite** : après la mort du processus, une position restaurée
au-delà des lignes de l'appareil retombe sur la dernière d'entre elles. Sous
« Serveur », la liste déjà montrée ne bouge pas quand l'appareil finit de se
lire. La raison : U13, le serveur ne retarde jamais l'appareil, et l'inverse.

**E3. Un état ne se montre que sous sa session.** Le filtre, les listes et
l'avis se publient ensemble, avec la session dont ils viennent, et l'écran
compare cette session à celle du moment juste avant de dessiner. Une
reconnexion au même compte est une autre session. La raison : l'état suivant
se calcule encore quand la session change, et l'ancien resterait le temps d'une
image (U7). **L'appareil, lui, reste montré** : quand la session se ferme, la
liste perd ses lignes du serveur, son filtre et son avis, et garde les morceaux
déjà lus. Sa position se garde si la première ligne visible est de l'appareil ;
sinon cette ligne n'existe plus, et la liste s'arrête à un autre endroit.

**E4. L'effacement des données d'un compte efface aussi son filtre**
(décision du 28/12). « Se déconnecter et effacer ses données » retire la clé
de ce compte des réglages, et ne touche ni aux autres comptes ni aux autres
réglages. La raison : la clé porte l'adresse du serveur et l'identité du
compte, et les réglages entrent dans la sauvegarde d'Android. Une simple
déconnexion garde le filtre (U5).

- Il s'efface avec le reste (D8 bis et D8 ter de `docs/donnees-personnelles.md`),
  avec les mêmes garanties que la copie : des réglages en panne n'empêchent pas
  d'effacer le reste, l'effacement ne se dit alors pas fait, et il se reprend à
  l'ouverture suivante.
- Un filtre ne se garde que sous la session que l'écran montrait au toucher,
  et sous le verrou de l'effacement : il s'écrit avant lui, qui le retire, ou
  jamais. Un choix fait à l'instant même de la déconnexion peut donc se perdre.

**E5. Les états de l'avis que U13 ne nommait pas** :

- la copie que le téléphone n'a pas pu lire ou écrire : « La copie du
  catalogue ne se lit pas, ou ne s'écrit pas, sur ce téléphone. », avec
  « Réessayer » ;
- l'estimation en cours : « Volume du catalogue en cours d'estimation… ».
  Sans elle, l'appui sur « Relever maintenant » n'aurait aucun effet visible ;
- un relevé dû qui a déjà un réseau non facturé : « Catalogue du serveur en
  cours de lecture… », dès la relève par le flux qui le précède ; après trois
  essais sans suite (U15), « Catalogue du serveur incomplet », avec
  « Réessayer ». Lui promettre un Wi-Fi qu'il a serait faux ;
- un relevé accepté qui a perdu son réseau : « La lecture du catalogue
  reprendra au retour du réseau. » Tout réseau lui convient ;
- plusieurs bibliothèques rejointes se nomment dans une même phrase ;
- une relève par le flux ne se dit pas pour une copie entière. La toute
  première, qui lit la liste des bibliothèques, se dit : « Catalogue du serveur
  en cours de lecture… ».

**E6. Une demande remplacée ne s'annonce pas.** Un accord donné à une demande
qui n'est plus la bonne ne lance rien et ne dit rien : la demande qui l'a
remplacée se montre à sa place, avec ses volumes. Écarter la confirmation, par
« Annuler » ou à côté d'elle, la refuse.

**E7. L'appareil en échec ne cache pas le serveur.** Sous « Tout », le message
d'échec et son « Réessayer » se posent au-dessus des lignes du serveur. Elles
restent pendant la relecture, sous « Lecture de la bibliothèque… », jusqu'à ce
que l'appareil s'y mêle. Sous « Appareil », les morceaux relus se montrent sans
attendre ce mélange. Seule la première lecture de l'appareil retient la
liste (U13). Un appareil sans musique ne dit rien si le serveur a de quoi montrer, et attend
que la copie soit lue avant de se dire vide.

**E8. Un titre du serveur a le menu qu'il avait dans la recherche de la
pastille Serveur** : favori, note, playlist du serveur, partage.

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

**U19. La Recherche suit le filtre de la Bibliothèque** (U3), avec la même
marque de provenance. La raison : l'issue le demande (point 4), et la
décision Q6 le confirme. **C'est un écart avec le bureau**, dont la
recherche ignore le filtre et ne lit que le local.

**U20. Une seule règle de correspondance, celle de l'appareil**, appliquée
à la copie comme à l'appareil : la requête et les champs repliés, un début de
champ avant un milieu, puis l'ordre de U8. Une fois toutes les
bibliothèques du compte copiées, le bouton « Chercher sur le serveur »
disparaît : la Recherche cherche déjà dans la copie (U21 dit ce qui vaut
pour une bibliothèque sans copie). La raison : la
recherche du serveur range par ordre alphabétique `NOCASE`, ne cherche que
des débuts de mots et trouve un album par le genre de ses pistes ; mêler ses
résultats à ceux de l'appareil ferait deux règles dans une même liste.

**U21. Pour une bibliothèque sans copie, la Recherche interroge le serveur
comme aujourd'hui** (décisions Q9 et Q11) : l'appareil et les bibliothèques
copiées par la règle de U20, dans une même liste ; les bibliothèques sans
copie par `/api/v2/search`, **dans une partie séparée**, jamais dans la même
liste. Sous « Tout », la liste, puis « Chercher sur le serveur », qui montre
sous elle une partie « Sur le serveur » ; le bouton reste même quand la
liste répond, puisque « Tout » promet toutes les sources. Sous « Serveur »,
la partie « Sur le serveur » vient sans bouton, le serveur étant la seule
source demandée. Sous « Appareil », rien ne change. Le bouton et l'appel ne
sont là qu'avec une session ouverte (U5), et tant qu'une bibliothèque du
compte n'a pas de copie : avant le premier relevé, c'est toutes ; ensuite,
celles rejointes depuis.

**Les requêtes.** `/api/v2/search` prend un `library_id`, une bibliothèque
au plus (`SearchQuery`, `src/api/catalog.rs`) ; sans lui, il cherche dans
toutes celles du compte. Quand aucune bibliothèque n'a de copie, une
requête sans filtre suffit. Sinon, une requête par bibliothèque sans copie,
pour ne pas rapporter du serveur ce que la copie trouve déjà ; leurs
résultats se fusionnent par la clé du serveur, le titre ou le nom en
`COLLATE NOCASE`, puis l'identifiant (`src/services/search.rs`). `NOCASE`
ne replie que les 26 lettres ASCII, ce que le client reproduit exactement :
la partie a l'ordre qu'aurait une seule requête. Chaque requête garde son
propre décalage pour la page suivante, comme chaque type le garde déjà
(`artist_offset`, `album_offset`, `song_offset`). Un compte a peu de
bibliothèques, et sous « Tout », la partie ne se lit que sur l'appui du
bouton ; sous « Serveur », elle se lit avec la requête, sans bouton.

Une fois une bibliothèque copiée, la Recherche la lit dans la copie, sous
les règles U19 et U20 : une seule liste, une seule règle, plus d'appel à
`/api/v2/search` pour elle. La raison de la partie séparée : la recherche du
serveur ne trouve que des débuts de mots (« mil » ne trouve pas « Émilie »,
que la règle de l'appareil trouve) et range par `NOCASE` sans pertinence ;
mêlée à celle de l'appareil, elle ferait deux règles dans une même liste.
Les résultats du serveur mènent à ses pages (U17) et se lisent par sa file
(U18).

Avant BU4, le bouton menait à la recherche de la pastille Serveur, que BU5 a
retirée (U23) : la partie « Sur le serveur » est donc venue dans la Recherche
avant que la pastille ne la perde.

### La recherche telle qu'elle est construite

Ajouté le 29/12 avec le lot BU4 (lot 37), là où le code a demandé une règle
de plus.

**R1. La Recherche lit les listes de la Bibliothèque**, et n'en range pas
d'autres : même session, même filtre, mêmes éléments, même ordre. Ouvrir la
Recherche lit donc la copie, comme ouvrir la Bibliothèque (E2), mais ne lance
aucune relève : U14 ne la prévoit qu'à l'ouverture de la Bibliothèque. L'avis
de U13 et « Relever maintenant » restent dans la Bibliothèque.

**R2. Les formes comparables se préparent d'avance.** Replier les champs de
20 000 titres, 2 000 albums et 1 500 artistes à chaque lettre prenait 35 à
51 ms sur la JVM du PC de développement (82 à froid). Elles se calculent une
fois, à l'ouverture de l'écran et quand les listes ou la source changent (20 à
34 ms, 41 à froid) ; une frappe ne fait plus que les comparer (0,8 à 12,3 ms
selon la requête). Le tout hors du fil principal. L'écran quitté les rend.

**R3. Rien ne se montre d'une autre session ni d'une autre source.** Un
résultat porte la session, la requête et la source auxquelles il répond ;
l'écran les compare à celles du moment avant de dessiner. D'une frappe à
l'autre, les résultats d'avant restent le temps du calcul : les retirer
faisait clignoter l'écran, une image vide par lettre avec 5 000 titres copiés
sur l'émulateur. Mais rien ne se dit absent avant que la requête du moment ait
sa réponse, et une requête effacée ne laisse que l'invite. Quand les listes seules ont changé, les résultats déjà
trouvés restent, mais une absence de résultat attend les nouvelles, et, sous
« Tout », que les deux sources y soient mêlées.

**R4. « Aucun résultat » ne se dit que de ce qui a été lu.** Un appareil en
lecture ou en échec, une copie qui s'ouvre, le disent à sa place, comme dans
la Bibliothèque (E7) : sous « Tout », au-dessus de ce que le serveur a trouvé.
Quand la partie « Sur le serveur » est ouverte sous « Tout », la liste ne se
dit sans résultat qu'une fois le serveur revenu sans rien, lui aussi.
Sous un filtre, la phrase propose « Revenir à « Tout » ».

**R5. Une bibliothèque est « sans copie » si la liste ne la montre pas.** Le
compte de référence est ce que les listes contiennent, pas ce que la base
annonce : entre les deux, un relevé qui finit la ferait disparaître de partout.
Une copie que le téléphone ne peut pas lire ne couvre rien, et tout se demande
au serveur. Tant qu'on ne sait pas ce qui est copié, ni bouton, ni appel.

**R6. L'appui sur le bouton vaut pour une requête et une session.** Une
requête modifiée ramène le bouton, même si on la retape. Une bibliothèque copiée entre-temps
restreint la recherche demandée, qui repart sans nouvel appui. Sous
« Serveur », la demande part 300 ms après la dernière lettre ; un appui
n'attend pas. Une frappe coupe la demande en vol.

**R7. Une requête part sous la session qui l'a demandée, ou ne part pas.** Cela
se vérifie avant chaque envoi, second essai après un jeton refusé compris. Une
reconnexion au même compte est une autre session (E3).

**R8. Les pages.** Une page demande 50 lignes de chaque sorte. Le serveur ne
dit pas combien il en reste : le compte d'une section s'écrit « 50+ », et
« Plus de titres », « Plus d'albums » ou « Plus d'artistes » demande la page
suivante de toutes les bibliothèques non finies. Les lignes qu'une
bibliothèque pas encore finie pourrait devancer attendent sa page suivante.
Une bibliothèque en échec fait échouer la page entière : l'ordre commun serait
faux sans elle. Les pages lues restent, avec « Réessayer ». Chaque page refond
toutes celles d'avant, hors du fil principal, comme le reste (R2).

**R9. La réponse se garde quand on quitte l'écran** : revenir d'un album
retrouve les mêmes pages, sans nouvel appel. Rien de neuf ne part tant que
l'écran n'est pas rouvert, pas même la demande qu'un délai de frappe retenait :
au retour, elle ne part que si elle est encore voulue, sous le filtre et avec
les copies du moment.

**R10. La file d'un titre de la partie « Sur le serveur »** est celle des
titres montrés dans cette partie ; celle d'un titre de la liste, les titres
trouvés de sa source (U18). Les deux ne se mêlent pas. Le nuage s'y montre
comme ailleurs, sous « Tout » seulement (U16).

### Ce qui ne change pas

**U22. Aucune fusion, aucun dédoublonnage.** Un album présent sur
l'appareil et sur le serveur se montre deux fois sous « Tout », une fois par
source, chacun avec sa page. Deux artistes du serveur de même nom, dans deux
bibliothèques du compte, restent deux lignes. La raison : l'issue (point 5),
la décision du 30/08 et la décision Q1 du 13/12 ; le dédoublonnage demande
les prérequis de la RFC-006, qui ont leur issue, #177, après la copie
(BU2).

## La pastille Serveur

Avant ce chantier, elle portait quatre vues (Albums, Artistes, Radios,
Podcasts), l'écran de connexion sans session, l'entrée du compte et la
recherche du serveur. Trois options étaient posées : la garder telle quelle (deux chemins
vers les mêmes albums, rangés de deux façons), la retirer (les Radios, les
Podcasts et le compte à reloger), ou la garder pour ce que le filtre ne
couvre pas. La troisième a été retenue le 13/12 (décision Q3).

**U23. La pastille Serveur ne garde que les Radios, les Podcasts et le
compte.** Ses vues Albums et Artistes, et sa recherche dans le catalogue,
disparaissent : les albums, les artistes et les titres du serveur se
trouvent dans Albums, Artistes et Titres sous « Tout » ou « Serveur », et
dans la Recherche (U19), qui interroge elle-même le serveur pour toute
bibliothèque sans copie (U21). Sans session, elle montre toujours l'écran de
connexion ; avec une session, l'entrée du compte reste où elle est. Son nom
reste « Serveur ». Les pages d'album et d'artiste du serveur
(`SERVER_ALBUM_DETAIL`, `SERVER_ARTIST_DETAIL`) restent : les listes mêlées
y mènent (U17). La raison : aucun élément n'a plus deux chemins, et rien ne
perd sa place.

**U24. La pastille ne change qu'une fois les listes mêlées livrées.** Les
vues Albums et Artistes de la pastille sont restées jusqu'au lot BU5, qui
suit BU3 et BU4. La raison : sans la copie et le filtre, elles étaient le seul
chemin vers le catalogue du serveur. Après BU5, sur un téléphone sans
réseau non facturé, toute bibliothèque sans copie, au premier relevé du
compte comme rejointe après lui, garde deux chemins : « Relever
maintenant » (U13, U14) et la partie « Sur le serveur » de la Recherche
(U21). Une bibliothèque copiée se parcourt et se cherche dans la copie.

### La pastille telle qu'elle est construite

Ajouté le 30/12 avec le lot BU5 (lot 38), là où le code a demandé une règle
de plus.

**S1. Elle s'ouvre sur les Radios**, la première des deux vues, puis sur la
dernière choisie, gardée avec la route. Les radios se relisent donc à chaque
ouverture de la pastille (`docs/radios.md`, D2). Elle ne demande plus
elle-même aucune liste d'albums ni d'artistes ; seule la relève de la copie
(U14) les lit.

**S2. La vue ouverte survit à la mort du processus, pas à une mise à jour.**
Android oublie l'état sauvé d'une application qu'il met à jour, même quand
elle dormait en arrière-plan (vu à l'émulateur, Android 17) : l'ancienne
énumération des vues est donc partie sans rien laisser derrière elle.

**S3. Une session refusée se découvre sans les listes de la pastille.** La
relève du catalogue et celle des données du compte demandent un jeton à
chaque session, sur tout réseau ; un renouvellement que le serveur refuse
ferme la session, d'où qu'il vienne. La pastille montre alors l'écran de
connexion.

**S4. Une page du serveur fermée par un changement de serveur renvoie à la
bibliothèque**, et non plus à la vue Serveur : c'est là qu'elle se rouvre.
« Session fermée » renvoie toujours à la vue Serveur, qui porte l'écran de
connexion.

## Le découpage en lots

Chaque lot se livre seul, avec ses tests, et laisse l'application cohérente.

**BU1. Le tri commun** (petit, **construit** : `model/TriCommun.kt`). La
comparaison `FOLD` et `NAME` en Kotlin (U8), l'absence en dernier (U9),
appliquées aux trois listes de l'appareil.
Indépendant de tout le reste, et utile même sans serveur : il range enfin
les trois listes par la même règle. Éprouvé sur la JVM, sur les cas du
bureau.

**BU2. La copie du catalogue** (gros, données seulement). *Construit le
27/12 (lot 35).* Les tables sous la
clé du compte, dans leur propre base (C1), le premier relevé par
`/albums`, `/artists` et `/songs` sur un réseau non facturé, le relevé lancé à la main sur tout
réseau, l'estimation de son volume, son plafond de transfert compté en
octets compressés et ses pages taillées sur ce qui reste, la reprise par
`offset` de ligne, la relève par le flux d'événements sur tout réseau, le
`409`, l'effacement avec le compte (U14, U15). Aucune interface. Éprouvé
par `MockWebServer` et un vrai Room, comme la relève du lot A de la
vague 7 ; le plafond, par des réponses gzip de taille connue.

**BU3. Le filtre et les listes mêlées** (moyen). *Construit le 28/12
(lot 36).* Le filtre gardé par compte
(U1 à U7), les listes mêlées et triées (U10 à U12), l'avis et l'attente du
premier relevé, avec « Relever maintenant », sa confirmation et la
nouvelle demande au plafond (U13, U14), l'avis d'une bibliothèque rejointe
sans copie, la marque, l'appui et la file (U16 à U18), les états
vides. Dépend de BU1 et BU2. Vérifié à l'émulateur sur le serveur réel.

**BU4. La recherche** (petit). *Construit le 29/12 (lot 37).* U19 à U21, dont la partie « Sur le serveur »
des bibliothèques sans copie, que la Recherche prend à la pastille, avec une
requête par bibliothèque et la fusion par la clé du serveur. Dépend de BU2
et BU3.

**BU5. La pastille Serveur** (petit). *Construit le 30/12 (lot 38).* U23 et
U24 : ses vues Albums et Artistes et sa recherche s'en vont. Dépend de BU3 et
BU4. Dernier lot : le chantier est achevé.

Hors de ce chantier : les pages d'album et d'artiste du serveur lues dans la
copie hors ligne, les tris nouveaux (année, durée), et le dédoublonnage, qui
a son issue (#177) et attend BU2. Le filtre des Playlists n'est pas prévu
(décision Q6).

## Ce qui reste ouvert

Aucun choix de produit n'attend. Deux mentions :

- **Le seuil de quinze minutes** de U14 est une valeur de départ, à revoir à
  l'usage.
- **L'en-tête de la RFC-006 du bureau** dit encore « Implementation: none
  yet » alors que WaveFlow#571 l'a mise en œuvre. Le corriger revient au
  dépôt du bureau.
