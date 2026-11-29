# Intégrer Sonic Editorial en production

**Statut : plan, à valider avant le premier lot.** Rien n'est intégré tant que
l'utilisateur n'a pas validé le découpage ci-dessous.

Sonic Editorial V3 est la direction artistique définitive de WaveFlow Android
(29/11, 9,3/10) ; le design est figé (`docs/design/sonic-editorial.md`). Le
prototype vit dans `src/debug` (`app/src/debug/java/app/waveflow/prototype/`,
`PocketActivity`), la production dans `src/main`. L'intégration ne refait
pas le design : elle porte le prototype dans l'architecture existante, écran
par écran, **sans jamais remplacer une logique de production par une
logique de prototype** — les ViewModels, Media3, le MediaStore, le serveur et
Android Auto restent ceux qui marchent.

## 1. L'audit

Le prototype emprunte déjà toute sa logique à la production. Ce qu'il apporte,
c'est de l'interface ; ce qu'il n'a pas, ce sont des écrans qu'il n'a jamais eu
à montrer.

### Ce que le prototype réutilise déjà de la production

- **Les ViewModels** : `PlayerViewModel` (son `MediaController`, sa minuterie,
  sa boucle A-B, ses paroles), `HomeViewModel` (reprise, suggestion du jour),
  `PlaylistsViewModel`, `SearchViewModel`, `SettingsViewModel`,
  `ServerViewModel`, et le `LibraryStore` d'`AppContainer`.
- **Les feuilles à logique** : `PlaybackSpeedSheet`, `SleepTimerSheet`,
  `AddToPlaylistSheet` ; l'écran `SettingsScreen` tout entier (son, qualité,
  cache, serveur) ; la garde `AudioPermissionGate`.
- **Les règles** : `loopMarks`, `currentLineIndex`, `extrapolatedPositionMs`,
  `keyboardSeekTarget`, `greetingFor`, `formatDuration`, les comptes
  (`trackCountLabel`, `albumCountLabel`), `orUnknownArtist`, `oklch`.
- **Les marques** : `WaveFlowSymbol`, `WaveMark`, et les polices déjà
  embarquées (`res/font/dm_sans.ttf`, `playfair_display_italic.ttf`).

### Écran par écran

| Écran | Production (`ui/`) | Prototype (`prototype/`) | Ce que le prototype n'a pas |
|---|---|---|---|
| Thème | `theme/` : `Theme.kt` (Fluid sombre, Liquid clair ; `WaveFlowMaterial` : 39 occurrences dans 12 fichiers), `Color.kt`, `Type.kt`, `WaveFlowShapes`, `WaveFlowMotion` | `PocketTheme.kt` (`PocketColors` clair et sombre, `PocketShapes`, Playfair pour le salut), posé **par-dessus** `WaveFlowTheme` | — |
| Coquille et navigation | `MainActivity` (`NavHost`), `navigation/WaveFlowNavigation.kt` (`Routes`, `TopLevelDestination`, `LibraryTab` avec l'onglet Serveur, barre du bas Fluid/Liquid), `OpenTab.kt`, `player/MiniPlayerHost` | `PocketApp.kt` (pile maison, `SaveableStateHolder`), dock, rail, panneau, `WindowClass.kt` | Les routes serveur, la restauration de pile de `NavHost` |
| Accueil | `home/HomeScreen.kt`, `SuggestionOfTheDay.kt` | `PocketHome.kt` | — |
| Bibliothèque | `library/LibraryScreen.kt`, `browse/AlbumsScreen`, `ArtistsScreen`, liste des titres | `PocketLibrary.kt` (sélecteur, tri par catégorie) | **L'onglet Serveur** (le catalogue distant) |
| Album, artiste | `browse/AlbumDetailScreen`, `ArtistDetailScreen`, `DetailHeader` | `PocketCollection.kt` | — |
| Playlists | `playlists/PlaylistsScreen` (créer), `PlaylistDetailScreen` (réordonner, retirer), `PlaylistMenu` (renommer, supprimer), `PlaylistNameDialog` | Liste et page en lecture seule | **Créer, renommer, supprimer, réordonner, retirer** |
| Now Playing | `player/NowPlayingScreen`, `PlayerSeekBar`, `PlayerProgress`, `ArtworkAccent`, `CoverColors` | `PocketNowPlaying.kt`, `Sillage.kt`, `Atmosphere.kt`, `CoverFit.kt` | — |
| File | `player/QueueScreen` | `PocketQueue.kt`, `PocketPlayOrder.kt` (second `MediaController`) | L'ordre réel exposé par la production (voir 2.1) |
| Paroles | `player/LyricsPane` | `PocketLyrics.kt` | — (mot à mot impossible : `Lrc.kt` ne garde que les lignes) |
| Mini-lecteur | `player/MiniPlayer`, `MiniPlayerHost` | `PocketMiniPlayer.kt`, le dock | — |
| Recherche | `search/SearchScreen`, `SearchField` | `PocketSearch.kt` | **« Chercher sur le serveur »** (`onSearchOnServer`) |
| Serveur | `server/ServerScreen` (connexion, compte), `server/catalog/` (catalogue, pages distantes, pagination : 939 lignes) | Renvoie à `MainActivity` | **Tout** : connexion, compte, catalogue, pages album et artiste distants |
| Réglages | `settings/SettingsScreen`, `SonSection`, `quality/StreamQualitySection`, `cache/CacheSection` | Réutilisé tel quel, sous une page Pocket | Sous-catégories (priorité basse, notées pour plus tard) |
| Permission | `permission/AudioPermissionGate` | Réutilisée, posée sur une surface Pocket | — |
| Composants | `components/` : `Artwork`, `MediaRow`, `SongRow`, `Tiles`, `PageParts`, `LibraryStateContainer`, `WaveFlowSheet` | `PocketParts.kt`, `PocketControls.kt`, `PocketCover.kt` (pochette de secours) | — |

### Hors de l'interface : rien ne change

Media3 (`PlaybackService`, le transcodage, le cache, la reprise après coupure),
**Android Auto** (`BrowseTree`, `BrowseCallback`), **la recherche vocale**
(`VoiceSearch`, `PLAY_FROM_SEARCH`), les notifications, la qualité de flux, le
cache, `LibraryStore`, Room, la suggestion du jour. Aucun lot n'y touche, sauf
le lot 1 qui ajoute un champ à l'état du lecteur.

## 2. Les points d'architecture à trancher

### 2.1 L'ordre réel de lecture

Le prototype lit l'ordre aléatoire par un second `MediaController`
(`PlayOrderWatcher`), faute de mieux sans toucher la production. En
production, **un seul contrôleur** : `Media3PlaybackController.syncFrom`
relit déjà la file à chaque changement de timeline ; il y ajoute l'ordre de
lecture (`timeline.getFirstWindowIndex` / `getNextWindowIndex` avec
`shuffleModeEnabled`), et `PlayerUiState` le porte (`playOrder: List<Int>`).
Le second contrôleur, `LocalPlayOrder` et le repli « ordre périmé » de
`queueSections` disparaissent.

*Recommandation* : faire ainsi, au lot 1, seul, avec ses tests de contrôleur en
aléatoire et en répétition. Coût : un parcours de timeline à chaque
`refreshQueue`, déjà payé pour la file.

### 2.2 Les jetons de thème

Sonic Editorial remplace Fluid Editorial (sombre) et Liquid Aurora Glass
(clair). Les jetons de `PocketColors` deviennent ceux de `ui/theme` (le
`colorScheme` des deux apparences, plus les jetons sémantiques que Material
n'a pas : `canvas`, `raised`, `ink2`, `ink3`, `atmosphere`) ; les formes de
`PocketShapes` rejoignent `WaveFlowShapes`. `WaveFlowTheme` garde son API.

`WaveFlowMaterial` (Fluid/Liquid : du flou, du verre et des lumières) a 39
occurrences dans 12 fichiers. Il reste le temps que les écrans qui le lisent
soient remplacés, puis disparaît au dernier lot.

*Recommandation* : au lot 0, la palette Sonic s'applique à toute
l'application, y compris aux écrans pas encore remplacés — ils changent de
couleurs, pas de mise en page. Aucun écran ne casse ; certains, pendant
quelques lots, ont les couleurs de Sonic sur l'ancienne composition.

### 2.3 La navigation, le rail et le panneau

La production a `NavHost`, ses `Routes` et ses piles par onglet
(`OpenTab`, testées par `TabNavigationTest`) ; le prototype a sa pile maison.

*Recommandation* : **garder `NavHost`** et ses routes — il restaure la pile
après la mort du processus, il porte les pages du serveur et les tests
existants. On remplace la **coquille** autour de lui : la barre du bas par le
dock (mini-lecteur et navigation d'un seul tenant), le rail et le panneau de
lecture selon la classe de fenêtre, Now Playing par-dessus comme aujourd'hui.
L'onglet Serveur de la bibliothèque reste, comme cinquième pastille.

### 2.4 `material3-adaptive`, ou pas

Le prototype calcule sa classe de fenêtre sur `LocalWindowInfo.containerSize`
avec les seuils de Material (600 et 840 dp), sans dépendance ; `window-core`
n'est sur le chemin de classes qu'à l'exécution.

*Recommandation* : **ne pas ajouter `material3-adaptive`** pour
l'intégration : trois seuils et un rail maison suffisent, et l'ajouter
changerait la navigation (`NavigationSuiteScaffold`) en plus du design. À
reconsidérer pour les pliables (charnière, postures). **Décision de
l'utilisateur.**

### 2.5 Le devenir de `src/debug` et de `PocketActivity`

Le prototype reste dans `src/debug` pendant toute l'intégration : il sert de
référence visuelle, et chaque lot compare la production à lui sur
l'émulateur. Il n'est jamais importé par `src/main`. Ses tests rejoignent
`src/test` à mesure que leur écran y arrive. Au dernier lot, une fois la
production à parité, on supprime le dossier `prototype/`, `PocketActivity`,
son manifeste, son icône de lanceur et `src/testDebug/…/prototype/`.

## 3. Le découpage en lots

Chaque lot est **une PR**, livrable seule : la production marche à la fin de
chaque lot, et l'ancien écran n'est retiré que dans le lot qui le remplace,
une fois le nouveau vérifié.

### Lot 0 — Les fondations : thème et composants partagés

- **Périmètre** : les jetons Sonic dans `ui/theme` (couleurs, formes, styles de
  texte du salut) ; la pochette de secours dans `components/Artwork.kt` (une
  graine stable) ; `TrackRow`, `AlbumTile`, `PocketPill`, `PlayButton`,
  `EmptyState`, `SectionTitle`, `WaveMark` en composants partagés.
- **Fichiers** : `ui/theme/*`, `ui/components/*` (nouveaux fichiers à côté des
  anciens).
- **Retire** : rien encore (les anciens composants servent les anciens écrans).
- **Risques** : les anciens écrans prennent la palette Sonic sans leur mise en
  page ; contrastes à revérifier sur eux.
- **Vérifications** : `WaveFlowThemeTest` adapté, contrastes AA des jetons,
  captures des écrans existants en clair et en sombre.

### Lot 1 — L'ordre réel de lecture

- **Périmètre** : `playOrder` dans `PlaybackState` et `PlayerUiState`, calculé
  par `Media3PlaybackController` (2.1) ; `queueSections`, `nextUp` en
  production.
- **Fichiers** : `playback/Media3PlaybackController.kt`,
  `playback/PlaybackController.kt`, `ui/player/PlayerUiState.kt`,
  `PlayerViewModel.kt`.
- **Retire** : rien (l'ancienne `QueueScreen` l'ignore).
- **Risques** : coût du parcours de timeline ; cohérence pendant un
  `moveMediaItem` en aléatoire.
- **Vérifications** : tests du contrôleur sous Robolectric (aléatoire,
  répéter un, répéter tout, file modifiée), validation par retrait.

### Lot 2 — La coquille : dock, rail, panneau

- **Périmètre** : la barre du bas devient le dock ; le rail en fenêtre moyenne
  et étendue ; le panneau de lecture masquable ; `WindowClass` ; la page
  s'arrête au-dessus du dock.
- **Fichiers** : `MainActivity.kt` (autour du `NavHost`),
  `ui/navigation/WaveFlowNavigation.kt`, `ui/player/MiniPlayer*.kt`.
- **Retire** : la barre de navigation Fluid/Liquid, `MiniPlayerHost`.
- **Risques** : insets (gestes et trois boutons), Retour, restauration après
  la mort du processus, Snackbar au-dessus du dock.
- **Vérifications** : `TabNavigationTest`, `MiniPlayer*Test` adaptés ; captures
  téléphone, tablette en portrait et en paysage, police doublée ; rotation et
  « ne pas conserver les activités ».

### Lot 3 — Lecture : Now Playing, sillage, file, paroles

- **Périmètre** : le lecteur intégré (lavis, sillage sobre), la file en trois
  parties sur l'ordre du lot 1, Sonic Lyrics, le panneau de la tablette.
- **Fichiers** : `ui/player/*` (`NowPlayingScreen`, `PlayerSeekBar`,
  `PlayerProgress`, `QueueScreen`, `LyricsPane`, `ArtworkAccent`,
  `CoverColors`).
- **Retire** : ces écrans, et les tests qui les décrivent, remplacés.
- **Risques** : le glisser-déposer contre `moveMediaItem` ; le signal des
  paroles à l'écran (deux écrans de paroles sur tablette) ; la sobriété (pas de
  redessin à chaque image).
- **Vérifications** : mesure `gfxinfo` avant/après (2 images par seconde
  attendues en lecture) ; TalkBack sur la file ; paroles synchronisées réelles.

### Lot 4 — L'accueil

- **Périmètre** : `PocketHome` à la place de `HomeScreen` ; états de lecture
  cohérents ; suggestion qui ne double pas la carte.
- **Fichiers** : `ui/home/HomeScreen.kt`, `SuggestionOfTheDay.kt`.
- **Retire** : l'ancien accueil.
- **Risques** : faibles — `HomeViewModel` ne change pas.
- **Vérifications** : `HomeScreenTest` remplacé, états reprise / en lecture / en
  pause / terminé / sans historique / sans musique.

### Lot 5 — Bibliothèque, album, artiste, recherche

- **Périmètre** : `PocketLibrary` (sélecteur, tri), `PocketCollection`,
  `PocketSearch` — avec « Chercher sur le serveur » que la production a.
- **Fichiers** : `ui/library/*`, `ui/browse/*`, `ui/search/*`.
- **Retire** : `LibraryScreen`, `AlbumsScreen`, `ArtistsScreen`,
  `AlbumDetailScreen`, `ArtistDetailScreen`, `DetailHeader`, `SearchScreen`.
- **Risques** : défilement d'une grande bibliothèque (grille, tri mémoïsé) ;
  l'onglet Serveur, qui reste sur l'ancien écran jusqu'au lot 7.
- **Vérifications** : grande bibliothèque mesurée (voir 4) ; police doublée.

### Lot 6 — Les playlists

- **Périmètre** : la liste et la page d'une playlist dans la grammaire de
  Pocket, **avec** ce que la production sait faire et que le prototype n'a pas
  montré : créer, renommer, supprimer, réordonner (les poignées de la file),
  retirer (le menu des lignes). Aucun nouveau concept : les composants du lot 0
  et de la file.
- **Fichiers** : `ui/playlists/*`.
- **Retire** : les anciens écrans de playlists.
- **Vérifications** : `PlaylistDetailScreenTest`, `DragStateTest` adaptés.

### Lot 7 — Le serveur

- **Périmètre** : la connexion, le compte, le catalogue distant et ses pages,
  la pagination, dans la grammaire de Pocket.
- **Fichiers** : `ui/server/*`, `ui/server/catalog/*`.
- **Retire** : les anciens écrans du serveur.
- **Risques** : pagination, erreurs réseau, grand catalogue. Les identifiants
  du serveur, c'est l'utilisateur qui les tape.
- **Vérifications** : avec l'agent serveur, sur un grand catalogue.

### Lot 8 — Les réglages

- **Périmètre** : l'en-tête et la page de Pocket autour de `SettingsScreen` ;
  sections inchangées. Les sous-catégories restent pour plus tard (priorité
  basse).
- **Fichiers** : `ui/settings/SettingsScreen.kt`.
- **Vérifications** : police doublée, TalkBack.

### Lot 9 — Le nettoyage

- **Périmètre** : retirer `WaveFlowMaterial`, Fluid et Liquid, les composants
  devenus orphelins, puis le prototype (2.5).
- **Vérifications** : `checks.sh`, baseline Detekt qui rétrécit, aucune
  référence restante.

### Ce qui peut avancer en parallèle

- **Le lot 0 d'abord**, seul : tous les autres en dépendent.
- Ensuite, **sur des fichiers disjoints**, en même temps :
  - le lot 1 (`playback/`, `PlayerUiState`) ;
  - le lot 4 (`ui/home/`) ;
  - le lot 5 (`ui/library/`, `ui/browse/`, `ui/search/`) ;
  - le lot 8 (`ui/settings/`).
- Le lot 2 touche `MainActivity` et la navigation : seul de son côté, en même
  temps que les précédents s'ils ne touchent pas `MainActivity`.
- Le lot 3 après le lot 1 ; les lots 6 et 7 après le lot 5 (ils reprennent la
  page de collection) — 6 et 7 en parallèle entre eux.
- Le lot 9 en dernier.

## 4. La stratégie de validation

Les performances se **mesurent**, avant et après chaque lot qui touche un
écran, et ce qui n'est pas mesuré se dit tel quel.

| Quoi | Comment | Quand |
|---|---|---|
| Démarrage | `adb shell am start -W` à froid, dix fois, médiane de `TotalTime` | lots 0, 2, 4 |
| Défilement | `dumpsys gfxinfo` (images, centiles) pendant un défilement scripté de la bibliothèque et de la file | lots 3, 5, 6 |
| Redessin pendant la lecture | `dumpsys gfxinfo` sur 10 s, mini-lecteur puis Now Playing (2 images/s attendues) | lots 2, 3 |
| Mémoire | `dumpsys meminfo` (PSS) après défilement d'une grande bibliothèque | lot 5 |
| Recompositions | l'inspecteur de mise en page d'Android Studio, à la main ; pas de dépendance ajoutée | lots 3, 5 |
| Grande bibliothèque locale | quelques milliers de fichiers générés sur l'émulateur, tags distincts | lot 5 |
| Grand catalogue serveur | avec l'agent serveur ; l'utilisateur tape les identifiants | lot 7 |
| Android Auto | Desktop Head Unit : parcours, lecture, recherche vocale | après les lots 1 et 3 (rien n'y change) |
| TalkBack, police doublée | parcours manuel de chaque écran remplacé, plus les tests sémantiques Compose | chaque lot |
| Navigation par gestes et à trois boutons | captures des fins de liste et du dock dans les deux modes | lots 2, 3 |
| Rotation, mort du processus | rotation et « ne pas conserver les activités » | lots 2, 3 |
| Lecture en arrière-plan, notification | écran éteint, application quittée | lots 2, 3 |

Un macrobenchmark mesurerait démarrage et défilement plus finement, mais il
demande un module et une dépendance : **à décider avant de l'ajouter**.

## 5. Ce qui reste hors de l'intégration

- La recherche qui montre plusieurs fois un titre : ce sont des fichiers
  distincts dans le MediaStore (la copie de l'image de l'émulateur, puis le
  FLAC et le MP3 du même morceau), la même cause que #107. `ALBUM_ARTIST` n'y
  joue aucun rôle. Traité à part, sans fusion.
- L'import de paroles : non décidé ; les tags et le `.lrc` voisin restent.
- Les sous-catégories des réglages : plus tard.
