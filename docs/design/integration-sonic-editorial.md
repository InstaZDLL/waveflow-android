# Intégrer Sonic Editorial en production

**Statut : intégration achevée.** Découpage validé le 29/11 ; les lots P, M
et 0 à 8 sont faits, et le lot 9 retire le prototype et ce que plus rien
n'emploie (#139). Les sections ci-dessous gardent l'état de chaque lot à sa
date.

Les quatre décisions de l'utilisateur (29/11) :

1. **Le prototype entre d'abord sur `main`**, par une PR à lui (lot P), avant
   tout lot d'intégration : les lots se comparent à lui, et il est retiré au
   lot 9 (2.5).
2. **`material3-adaptive` est ajouté**, au lot 2 (2.4).
3. **Un module macrobenchmark est ajouté**, dans un lot à part (lot M), avant
   le lot 0 : il mesure la production actuelle avant tout changement.
4. **La palette Sonic s'applique à toute l'application dès le lot 0** (2.2).

Sonic Editorial V3 est la direction artistique définitive de WaveFlow Android
(29/11, 9,3/10) ; le design est figé (`docs/design/sonic-editorial.md`). Le
prototype vivait dans `src/debug` (`app/src/debug/java/app/waveflow/prototype/`,
`PocketActivity`), la production dans `src/main` ; il est retiré au lot 9,
et seule la production reste. L'intégration ne refait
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

## 2. Les points d'architecture

### 2.1 L'ordre réel de lecture

Le prototype lit l'ordre aléatoire par un second `MediaController`
(`PlayOrderWatcher`), faute de mieux sans toucher la production. En
production, **un seul contrôleur** : `Media3PlaybackController.syncFrom`
relit déjà la file à chaque changement de timeline ; il y ajoute l'ordre de
lecture (`timeline.getFirstWindowIndex` / `getNextWindowIndex` avec
`shuffleModeEnabled`), et `PlayerUiState` le porte (`playOrder: List<Int>`).
Le second contrôleur, `LocalPlayOrder` et le repli « ordre périmé » de
`queueSections` disparaissent.

*Retenu* : faire ainsi, au lot 1, seul, avec ses tests de contrôleur en
aléatoire et en répétition. Coût : un parcours de timeline à chaque
`refreshQueue`, déjà payé pour la file.

*Fait au lot 1 (#117)*. `PlaybackState.playOrder` et `PlayerUiState.playOrder`
portent l'ordre ; `queueSections` et `nextUp` vivent dans
`ui/player/QueueSections.kt`, sans le repli « ordre périmé » : l'ordre et la
file sont lus sur la même timeline. Ce que la vraie chaîne a appris :

- **Le coût.** L'ordre se relit au changement de timeline **et** au
  basculement de l'aléatoire, qui ne touche pas la timeline. Sur la JVM du PC
  (Robolectric, chaîne réelle), pour 100, 1 000, 3 000 et 5 000 morceaux en
  aléatoire : 0,03, 0,09, 0,30 et 0,36 ms, contre 0,07, 0,29, 0,51 et
  0,88 ms pour relire la file. Environ 40 % de plus que ce qui était déjà
  payé, jamais aux tics de position. Pas mesuré sur un téléphone, et la sonde
  (200 parcours chronométrés après 50 de chauffe) n'est pas versionnée.
- **Le masquage.** Après `moveMediaItem` ou `removeMediaItem`, le
  `MediaController` publie aussitôt une timeline dont l'ordre aléatoire est
  celui de la liste (`MediaUtils.generateUnshuffledIndices`, media3-session
  1.11.1), puis la session envoie le vrai. Le contrôleur prévoit l'ordre de
  ces deux remaniements et le tient jusqu'à la confirmation. En revanche,
  `setMediaItems` en aléatoire (`playShuffled`) publie encore un instant
  l'ordre de la liste avant l'ordre tiré : la file entière change de toute
  façon à ce moment-là.
- **Pour le lot 3.** En aléatoire, Media3 garde ses **rangs** tirés quand un
  morceau se déplace dans la liste : le morceau déplacé prend la place de
  lecture de son nouveau rang. Glisser une ligne dans une file affichée dans
  l'ordre de lecture ne se traduit donc pas par un simple `moveMediaItem`.
  `playShuffled` démarre aussi sur un rang tiré au hasard, qui n'est pas
  forcément le premier de l'ordre tiré (vu à la cinquième place sur six) : la
  section « passé » contient alors des morceaux jamais joués. Enfin, `PlayerUiState.upNextCount` compte encore dans l'ordre de la
  liste.

### 2.2 Les jetons de thème

Sonic Editorial remplace Fluid Editorial (sombre) et Liquid Aurora Glass
(clair). Les jetons de `PocketColors` deviennent ceux de `ui/theme` (le
`colorScheme` des deux apparences, plus les jetons sémantiques que Material
n'a pas : `canvas`, `raised`, `ink2`, `ink3`, `atmosphere`) ; les formes de
`PocketShapes` rejoignent `WaveFlowShapes`. `WaveFlowTheme` garde son API.

`WaveFlowMaterial` (Fluid/Liquid : du flou, du verre et des lumières) a 39
occurrences dans 12 fichiers. Il reste le temps que les écrans qui le lisent
soient remplacés, puis disparaît au dernier lot.

*Décidé* : au lot 0, la palette Sonic s'applique à toute l'application, y
compris aux écrans pas encore remplacés — ils changent de couleurs, pas de
mise en page. Aucun écran ne casse ; certains, pendant quelques lots, ont les
couleurs de Sonic sur l'ancienne composition.

*Fait au lot 0* :

- Les jetons sont dans `ui/theme/SonicColors.kt` (`SonicDark`, `SonicLight`).
  `WaveFlowTheme.colors` les porte tous, ceux de Material compris (`accent`,
  `ink`, `floating`…). Les composants de Sonic les lisent là, et non dans
  `MaterialTheme`. Le lecteur pose l'accent de la pochette sur `primary`, et le
  `PlayButton` de Sonic reste vert. Les boutons du vieux lecteur prennent
  l'accent de la pochette jusqu'au lot 3, qui les remplace.
- **Un écart au prototype** : `secondaryContainer` vaut `tone`, une marche
  au-dessus de `surface` (blanc 8 % en sombre, encre 10 % en clair). Avec la
  valeur du prototype (`surface`), la piste du cache sur sa carte et
  l'indicateur de la barre de navigation de Material disparaissaient.
- Une seule échelle de formes, celle de `PocketShapes`, dans les deux
  apparences. Les menus déroulants prennent `shapes.medium` (14 dp) :
  `extraLarge` vaut maintenant 24 dp, le rayon des feuilles.
- `WaveFlowMaterial` ne choisit plus que le dessin des anciens composants (la
  ligne de lumière, le verre, les nappes du lecteur). `Color.kt` ne garde que
  les valeurs que ce dessin lit encore. L'échelle typographique et la ligne
  éditoriale des anciens écrans ne changent pas. Le salut de Sonic est
  `WaveFlowTheme.greeting`.
- La lumière du vieux lecteur prend l'accent et la nappe (`atmosphere`) de
  Sonic par défaut. En clair, l'accent tiré d'une pochette prend la clarté du
  palier 700, celle de l'accent de Sonic, et non plus du 600. Sa limite
  (`groundLimit`) passe de 0,058 à 0,056 : l'ancienne laissait la deuxième
  encre de Sonic à 4,49:1.

### 2.3 La navigation, le rail et le panneau

La production a `NavHost`, ses `Routes` et ses piles par onglet
(`OpenTab`, testées par `TabNavigationTest`) ; le prototype a sa pile maison.

*Retenu* : **garder `NavHost`** et ses routes — il restaure la pile
après la mort du processus, il porte les pages du serveur et les tests
existants. On remplace la **coquille** autour de lui : la barre du bas par le
dock (mini-lecteur et navigation d'un seul tenant), le rail et le panneau de
lecture selon la classe de fenêtre, Now Playing par-dessus comme aujourd'hui.
L'onglet Serveur de la bibliothèque reste, comme cinquième pastille.

### 2.4 `material3-adaptive`

*Décidé* : **ajouté, au lot 2**, celui de la coquille.

**Les versions.** Le BOM Compose 2026.11.01 du dépôt fixe déjà les deux
familles, en version stable : `androidx.compose.material3:material3-adaptive-navigation-suite`
en **1.5.0** (comme `material3`) et `androidx.compose.material3.adaptive:adaptive`
(avec `adaptive-layout` et `adaptive-navigation`) en **1.3.0**. Le catalogue
les déclare donc sans version, comme les autres bibliothèques du BOM. Aucune
alpha : les 1.4.0-alpha et 1.6.0-alpha publiées restent hors du dépôt.

**Ce qu'il remplace.**

- `WindowClass.kt` du prototype (seuils de 600 et 840 dp lus sur
  `LocalWindowInfo.containerSize`) cède la place à `currentWindowAdaptiveInfoV2()`
  et à son `windowSizeClass`. Les seuils de 600 et 840 dp sont ceux de
  Material, ceux que lit le prototype : la composition ne change pas.
- La bascule maison entre dock et rail passe par `NavigationSuiteScaffoldLayout`
  (`navigation-suite`), qui place la navigation selon le `NavigationSuiteType`
  qu'on lui donne. On garde la variante *Layout* et non
  `NavigationSuiteScaffold` : le dock de Sonic n'est pas une barre Material (il
  porte le mini-lecteur), et la variante *Layout* prend la navigation en
  paramètre. Le dock et le rail restent les composants de Sonic ; la
  bibliothèque les place.
- **Le type de navigation suit la largeur seule**, par une règle à nous, pure
  et testée : le rail dès 600 dp de large, la barre (le dock) en dessous,
  quelle que soit la hauteur et quelle que soit la posture. C'est la règle du
  prototype. On ne prend pas `NavigationSuiteScaffoldDefaults.navigationSuiteType(adaptiveInfo)` :
  pour une fenêtre large mais basse (un téléphone en paysage, 915 × 411 dp),
  ou en posture « sur table », elle rend une barre du bas. Le dock prendrait
  alors en hauteur ce qui manque le plus, et la composition de Sonic
  changerait. Les cas :

  | Fenêtre | Navigation | Panneau de lecture |
  |---|---|---|
  | Moins de 600 dp de large | le dock (mini-lecteur et onglets) | non |
  | De 600 à 839 dp de large, toute hauteur | le rail, le mini-lecteur seul au pied | non (largeur moyenne) |
  | 840 dp et plus, moins de 560 dp de haut (un téléphone en paysage, 915 × 411 dp) | le rail, le mini-lecteur seul au pied | non (trop basse) |
  | 840 dp et plus, 560 dp de haut ou plus (une tablette) | le rail | oui, masquable |
  | Pliable déplié, ou posture « sur table » | selon la largeur, comme ci-dessus | même règle, hors de la charnière |
- Le panneau de lecture de la fenêtre étendue reste un panneau à nous, posé à
  côté du contenu. Il n'est pas une destination de navigation : on le montre ou
  on le cache, on n'y navigue pas. Le confier à `SupportingPaneScaffold` lui
  donnerait un navigateur et un Retour à lui, en concurrence avec ceux de
  `NavHost`. La règle qui l'affiche (`playbackPanel`, appuyée sur
  `showsPlaybackPanel`) tient en quatre conditions : la largeur étendue de
  Material (840 dp et plus), une hauteur de fenêtre d'au moins 560 dp, un
  morceau chargé, et le panneau pas masqué.
- **Les 560 dp ne sont pas une classe de hauteur de Material**, dont les
  seuils sont 480 et 900 dp. C'est un seuil à nous : la hauteur qu'il faut au
  panneau pour une pochette, un titre et des commandes. Le prototype le compare
  directement à la hauteur de la fenêtre en dp (`LocalWindowInfo.containerSize`).
  Au lot 2, la largeur étendue se lit sur `windowSizeClass`. La hauteur, elle,
  se lit sur la taille réelle de la fenêtre, et non sur sa classe : une classe
  ne donne que la borne basse de sa tranche (480 dp pour toute fenêtre entre
  480 et 899 dp), d'où l'on ne peut pas tirer un seuil à 560.

**Avec `NavHost` et les piles par onglet.** `NavigationSuiteScaffoldLayout`
n'a ni pile ni état de navigation : il enveloppe le `NavHost`, passé en
contenu. L'onglet sélectionné se lit, comme aujourd'hui, sur la destination
courante du `NavBackStackEntry`. Un toucher d'onglet passe par `OpenTab`
(`saveState`, `restoreState`), inchangé, et `TabNavigationTest` le couvre
toujours. Changer de classe de fenêtre (rotation, déplier) change la
navigation affichée, pas la pile.

**Ce qu'il apporte aux pliables.** `WindowAdaptiveInfo.windowPosture` donne
la posture (`isTabletop`) et les charnières (`hingeList`, avec leurs bornes et
si elles séparent l'écran). Au lot 2, l'usage est minimal et mesurable :

- une charnière verticale qui sépare l'écran place le panneau de lecture de
  l'autre côté, plutôt qu'à cheval sur elle ;
- la classe de fenêtre suit le pliage et le dépliage sans recréer la pile.

La posture « sur table » est lue, mais rien n'en dépend : une composition qui
lui soit propre (pochette au-dessus du pli, commandes en dessous) serait un
nouveau concept visuel, hors du design figé. De même, le glisser d'un écran à
l'autre n'est pas prévu. Vérification sur l'AVD pliable d'Android Studio :
pas d'appareil pliable réel.

**Coût.** `adaptive` tire `androidx.window:window`, qui lit la posture par
`WindowInfoTracker` ; c'est ce qui donne les charnières, et c'est le seul
ajout au chemin de classes. Le lot 2 mesure le démarrage avant et après
(lot M).

### 2.5 Le devenir de `src/debug` et de `PocketActivity`

Le prototype entre sur `main` par le lot P, puis reste dans `src/debug`
pendant toute l'intégration : il sert de référence visuelle, et chaque lot
compare la production à lui sur l'émulateur. Il n'est jamais importé par
`src/main`, et une build de release n'en contient rien (vérifié au lot P,
voir plus bas). Ses tests rejoignent
`src/test` à mesure que leur écran y arrive. Au dernier lot, une fois la
production à parité, on supprime le dossier `prototype/`, `PocketActivity`,
son manifeste, son libellé (`pocket_name`) et `src/testDebug/…/prototype/`.

**Fait au lot 9** : `src/debug` et `src/testDebug` sont retirés en entier.
Ce que seuls leurs tests gardaient encore est porté dans `src/test` avant
(voir le lot 9).

### 2.6 Le point d'attache des fonctions optionnelles

Les fonctions optionnelles de la version officielle vivent dans un module
distinct, hors de ce dépôt. Aucun lot de l'intégration ne les construit. Il
faut seulement que la coquille leur laisse une place sans rien supposer
d'elles :

- `src/main` expose une interface, `PlusFeatures`, qui dit ce qui est
  disponible. Le cœur ne lit qu'elle, sans jamais importer le module.
- Deux variantes de produit :
  - `foss` fournit une implémentation qui ne propose rien, sans aucune
    dépendance propriétaire ;
  - `play` branche le module et la facturation.
- Ce qui existe déjà sur `main` reste dans le cœur, aux mêmes conditions,
  ReplayGain et l'égaliseur six bandes compris.
- L'interface et les variantes arrivent avec la première fonction
  optionnelle, pas avant : les lots M à 9 n'en dépendent pas.

## 3. Le découpage en lots

Chaque lot est **une PR**, livrable seule : la production marche à la fin de
chaque lot, et l'ancien écran n'est retiré que dans le lot qui le remplace,
une fois le nouveau vérifié. Deux lots précèdent l'intégration : le
prototype sur `main` (P), puis la mesure de départ (M).

### Lot P — Le prototype sur `main`

- **Périmètre** : la branche `feat/prototype-sonic-editorial` telle quelle,
  c'est-à-dire :
  - `app/src/debug/` : 23 fichiers Kotlin, le manifeste de `PocketActivity`
    et la chaîne `pocket_name` ;
  - `app/src/testDebug/` : 12 classes de test ;
  - les deux notes de design : `docs/design/sonic-editorial.md` et ce plan.
- **Retire** : rien.
- **Contrôles** :
  - aucune classe de `src/main` ni de `src/test` n'importe
    `app.waveflow.prototype` (relu le 29/11 : aucune) ;
  - une build de release n'en contient rien. Relu le 29/11 sur
    `assembleRelease`, avec la build debug comme témoin :

    | | Release | Debug (témoin) |
    |---|---|---|
    | Références à `app/waveflow/prototype` dans les dex | 0 | 111 |
    | `PocketActivity` dans le manifeste fusionné | absente | présente |
    | `pocket_name` dans les ressources | absente | présente |
- **Risques** :
  - **Detekt ne lit pas `src/debug` ni `src/testDebug`**, ni en local ni en CI :
    ses sources par défaut sont `main` et `test`. Les passes faites sur le
    prototype étaient ponctuelles (0 remarque sur `src/debug` le 29/11). Le
    lot P peut ajouter ces deux dossiers aux sources de Detekt, en étendant à
    `**/testDebug/**` les exclusions que `detekt.yml` réserve aux tests
    (`FunctionNaming`, `MagicNumber`, `TooManyFunctions`). Sinon, le prototype
    entre sur `main` sans contrôle.
  - **Les tests du prototype tournent en CI**, dans `testDebugUnitTest` (87 sur
    1004) : c'est le coût du lot en temps de CI.
- **Vérifications** : `checks.sh`, `assembleRelease` et les contrôles
  ci-dessus.

### Lot M — La mesure de départ : un module macrobenchmark

Le lot M mesure **la production actuelle, avant tout changement** : sans ce
point de départ, aucun « avant/après » des lots suivants ne veut rien dire.
Il ne touche aucun écran.

- **Périmètre** :
  - un module `:benchmark` (plugin `com.android.test`,
    `targetProjectPath = ":app"`), avec `androidx.benchmark:benchmark-macro-junit4`
    **1.5.0** (stable) et UiAutomator pour piloter l'application ;
  - côté `:app`, un type de build `benchmark` : `initWith(release)`, signé avec
    la clé de debug, `profileable`, et `matchingFallbacks += "release"`. Il ne
    contient donc pas le prototype (`src/debug`) : on mesure ce que les
    utilisateurs reçoivent. La release a `optimization.enable = false` ; le
    lot M n'y touche pas, il mesure la configuration telle qu'elle est.
- **Ce qu'il mesure** (chaque scénario en `CompilationMode.Partial()`, dix
  itérations, médiane et P90) :

  | Scénario | Métrique | Pourquoi |
  |---|---|---|
  | Démarrage à froid (`StartupMode.COLD`) jusqu'à l'accueil | `StartupTimingMetric` (`timeToInitialDisplayMs`, `timeToFullDisplayMs` si `reportFullyDrawn` est posé) | lots 0, 2 (`material3-adaptive`), 4 |
  | Défilement de la liste des titres, puis de la grille des albums | `FrameTimingMetric` (`frameDurationCpuMs`, `frameOverrunMs`) | lots 5, 6 |
  | Défilement de la file (après « Au hasard » sur toute la bibliothèque) | `FrameTimingMetric` | lots 3, 6 |
  | Redessin pendant la lecture : 10 s sur le mini-lecteur, puis 10 s sur Now Playing, sans toucher l'écran | `FrameTimingMetric` (le nombre d'images compte autant que leur durée) | lots 2, 3 |
- **Sur quel appareil** : l'AVD Pixel_8 du slot, seul en marche et sans build
  Gradle en même temps.
  - Macrobenchmark refuse un émulateur par défaut. On le lui permet avec
    l'argument d'instrumentation `androidx.benchmark.suppressErrors=EMULATOR`,
    et chaque résultat garde cette mention.
  - **Les chiffres d'un émulateur ne valent qu'entre eux** : même AVD, même
    machine, même charge. Ils dépendent de l'hôte (processeur partagé, GPU
    émulé). On compare des médianes avant/après dans une même séance, jamais
    un chiffre absolu, ni des séances différentes. `frameDurationCpuMs` y est
    plus stable que `frameOverrunMs`.
  - Un appareil réel, s'il y en a un un jour, donne les chiffres qui priment.
    La Fedora sert aux tests JVM, pas aux mesures.
  - **Les fichiers** : un jeu fixe de morceaux poussés sur l'AVD par un script
    du module (le même à chaque mesure), avec la permission audio accordée par
    `pm grant`. La « grande bibliothèque » de quelques milliers de fichiers
    attend le lot 5.
- **Comment il tourne** : à la main, hors de `checks.sh`, par
  `./gradlew :benchmark:connectedBenchmarkAndroidTest` sur l'AVD démarré. Les
  résultats JSON (`benchmark/build/outputs/connected_android_test_additional_output/`)
  se recopient dans un tableau, `docs/design/mesures-sonic-editorial.md` : une
  ligne par lot et par scénario, avec la date, l'appareil et le commit. Le
  lot M y écrit la première ligne, le point de départ.
- **Effet sur `checks.sh` et la CI** :
  - le module n'a que le type de build `benchmark` (la variante `debug` est
    désactivée par `androidComponents.beforeVariants`). `assembleDebug`,
    `lintDebug` et `testDebugUnitTest` ne le touchent donc pas ;
  - ktlint et Detekt, appliqués à tous les modules par le `build.gradle.kts`
    racine, lisent ses quelques fichiers ;
  - la CI (`build-and-test.yml`, sans émulateur) ne lance aucun benchmark. Son
    seul coût est la configuration du module et ce contrôle de style ;
  - `:app` gagne un type de build : ses tâches `…Benchmark` ne sont lancées ni
    par `checks.sh` ni par la CI.
- **Hors du lot** : un profil de référence (Baseline Profile). Il changerait ce
  qu'on mesure ; il fera l'objet d'une décision à part, une fois l'intégration
  faite.
- **Vérifications** : chaque scénario passe trois fois de suite sur l'AVD avec
  des médianes du même ordre (sinon le scénario est instable et se corrige
  avant d'être un point de départ), et `checks.sh` reste vert sans
  avertissement nouveau.
- **Livré** : la ligne de départ, la façon de mesurer et les écarts au plan
  sont dans `docs/design/mesures-sonic-editorial.md`. Les écarts :
  - la production n'a pas d'« Au hasard » sur toute la bibliothèque. La file
    s'y remplit par l'appui sur le premier titre de la liste, et se mesure
    lecture en pause ;
  - pas de `timeToFullDisplayMs` : l'application ne pose pas
    `reportFullyDrawn` ;
  - les scénarios 2 et 4 ont chacun deux mesures (titres et albums,
    mini-lecteur et Now Playing) ; chaque scénario part d'une installation
    neuve ;
  - des trois séries, la première, plus rapide partout, ne remplissait pas
    le critère : la ligne de départ retient les séries 2 et 3, et le
    protocole fait de la première série de chaque séance une chauffe qui ne
    compte pas.

### Lot 0 — Les fondations : thème et composants partagés

- **Périmètre** : les jetons Sonic dans `ui/theme` (couleurs, formes, styles de
  texte du salut) ; la pochette de secours dans `components/Artwork.kt` (une
  graine stable) ; `TrackRow`, `AlbumTile`, `SonicPill`, `PlayButton`,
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

- **Périmètre** :
  - la barre du bas devient le dock ;
  - le rail en fenêtre moyenne et étendue ;
  - le panneau de lecture masquable ;
  - la page s'arrête au-dessus du dock ;
  - **`material3-adaptive` entre ici** (2.4) : `currentWindowAdaptiveInfoV2()`
    pour la classe de fenêtre et la posture, `NavigationSuiteScaffoldLayout`
    autour du `NavHost`, et le panneau placé hors de la charnière.
- **Fichiers** : `gradle/libs.versions.toml`, `app/build.gradle.kts` (les deux
  dépendances, sans version : le BOM la fixe), `MainActivity.kt` (autour du
  `NavHost`), `ui/navigation/WaveFlowNavigation.kt`, `ui/player/MiniPlayer*.kt`.
- **Retire** : la barre de navigation Fluid/Liquid, `MiniPlayerHost`. La
  `WindowClass` maison n'entre jamais en production.
- **Risques** :
  - les encarts, en navigation par gestes et à trois boutons ;
  - Retour ;
  - la restauration après la mort du processus ;
  - la Snackbar au-dessus du dock ;
  - le coût de `window` au démarrage, mesuré par le lot M.
- **Vérifications** :
  - `TabNavigationTest` et `MiniPlayer*Test`, adaptés ;
  - captures sur téléphone, sur tablette en portrait et en paysage, avec la
    police doublée ;
  - la règle du type de navigation, en test pur, sur les quatre cas de 2.4 ;
  - les captures de chaque cas : un téléphone en paysage (rail, pas de
    panneau), une tablette, l'AVD pliable plié, déplié et posé « sur table »,
    la pile conservée ;
  - rotation et « ne pas conserver les activités » ;
  - la vraie mort du processus, scénario à part (voir 4) ;
  - démarrage à froid et redessin pendant la lecture, au macrobenchmark, avant
    et après.
- **Fait au lot 2** :
  - **La coquille est un composant à elle** (`ui/navigation/WaveFlowShell.kt`) :
    `NavigationSuiteScaffoldLayout` place le dock ou le rail, la page à côté,
    le panneau au bord de fin. `MainActivity` lui passe sa page (le
    `Scaffold`, sa barre du haut, sa Snackbar et le `NavHost`) ; Now Playing
    reste posé par-dessus. La page reçoit les bords du système qu'elle doit
    encore éviter : le dock, le rail et le panneau prennent les leurs. **Elle
    s'arrête au-dessus du dock** : les écrans ne reçoivent plus de marge
    basse (`bottomPadding` vaut 0 partout).
  - **Les règles sont pures et testées** (`ShellRules.kt`) :
    `navigationSuiteTypeFor` (le rail dès 600 dp de large, la hauteur et la
    posture n'y entrent pas) et `playbackPanel`, appuyée sur
    `showsPlaybackPanel` (840 dp de large, 560 dp de haut sur la taille réelle
    de la fenêtre, un morceau chargé, le panneau pas masqué). Le panneau prend
    360 dp ; une charnière verticale qui sépare l'écran lui donne le volet qui
    la suit, et un volet de moins de 360 dp ne le porte pas. Le volet de
    début doit aussi tenir le rail et une page d'au moins 320 dp : rien ne
    garantit une charnière au milieu (fenêtre partagée, écran double). Le
    rail y compte pour sa largeur réelle (`railOuterWidth`, la même que
    `SonicRail` prend) : 88 dp à la police par défaut, plus à police
    agrandie ou avec une barre du système au bord de début. Le Pixel Fold
    déplié laisse 420 dp, et garde son panneau à police normale. L'épaisseur
    d'une charnière (celle d'un écran double, qui n'a pas de pixels) reste
    vide, à fond nu : la page s'arrête à son bord de début, le panneau
    commence à son bord de fin.
  - **Le panneau de lecture montre ce que la production a aujourd'hui** : la
    pochette (qui ouvre le lecteur), le titre, l'artiste et l'album, le
    sillage compact, le précédent, le disque et le suivant. La file et les
    paroles viennent au lot 3. Masqué, il rend le mini-lecteur au pied de la
    page, et le rail porte de quoi le rouvrir ; l'état masqué survit à la
    rotation (`rememberSaveable`).
  - **Le mini-lecteur** est celui du prototype : le sillage au bord haut, la
    vignette, le titre, le disque de Sonic (l'attente en anneau autour, comme
    partout depuis le lot 0) et le suivant. Un appui ou un balayage vers le
    haut ouvre le lecteur, un balayage horizontal change de morceau ; le
    précédent, que rien ne montre, est une action de TalkBack. Le panneau
    affiché, il s'efface.
  - **L'entrée des réglages** : au pied du rail, ou à droite du salut de
    l'accueil quand le dock est affiché (`SettingsButton`). L'accueil perd sa
    barre du haut (`showsTopBar`), sauf quand la porte de la permission audio
    remplace la page et son salut : la barre reprend alors l'engrenage, seule
    entrée des réglages (et du compte du serveur) sans la permission. Les
    playlists et le serveur gardent leur barre, avec l'engrenage quand le dock
    est affiché. La page des réglages, page de Sonic depuis le lot 8, n'a que
    son propre retour, qui la dépile : ouverte du salut, elle ramène à
    l'accueil ; ouverte du rail, à la page quittée.
  - **Le rail s'élargit à police agrandie** : à police doublée, « Bibliothèque »
    ne tient pas dans 88 dp, même rétrécie à 9 sp. Le rail prend la largeur de
    l'étiquette la plus longue à sa plus petite taille. Le prototype la
    coupait.
  - **La posture « sur table » n'est pas lue** : seules les charnières le
    sont (`windowPosture.hingeList`). Rien d'autre n'en dépendait.
  - Retirés : `WaveFlowBottomBar` (Fluid/Liquid) et `MiniPlayerHost`, avec
    `MiniPlayerHostTest`.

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
- **Vérifications** :
  - redessin pendant la lecture et défilement de la file, au macrobenchmark,
    avant et après (environ 2 images par seconde attendues en lecture) ;
  - TalkBack sur la file ;
  - des paroles synchronisées réelles.
- **Fait au lot 3** :
  - **Le lecteur plein écran est celui du prototype** (`NowPlayingScreen`) :
    la nappe de la pochette et le lavis sous les commandes, la pochette qui
    prend ce que le reste lui laisse (`fitCover`, une vignette sous 120 dp,
    deux volets en paysage large), le sillage, les pastilles d'état (vitesse,
    minuterie) entre les durées, le pied *Paroles* / *Ensuite · …*, et le
    menu ⋮ (vitesse, minuterie, boucle A-B). Ses actions tiennent dans
    `NowPlayingActions`. L'accent est le vert de Sonic partout : la lumière
    de la pochette ne teinte plus aucun bouton.
  - **Le sillage remplace la barre et la ligne de progression**
    (`PlayerSeekBar`, `PlayerProgress`, retirés) : il ne se redessine
    qu'aux tics de position, garde les gestes de la barre (appui, glissement
    appliqué au lâcher, clavier, lecteur d'écran) et oublie un geste commencé
    sur une autre occurrence du morceau.
  - **La file en trois parties** (précédents repliés, en cours, à suivre),
    dans l'ordre réel de lecture du lot 1, s'ouvre en feuille
    (`QueueSheet`). Hors aléatoire, une poignée déplace une ligne ; la
    liste défile d'elle-même au bord, et **un seul** `moveMediaItem` part au
    lâcher. Arrêtée au bout de la liste, elle repart quand la ligne est
    portée à l'autre bord, même d'un seul mouvement. La ligne en main n'échange sa place que sur une mise en page qui
    suit l'ordre affiché : un second mouvement dans la même image attend la
    mesure suivante, au lieu de lire les positions d'avant l'échange et de
    ramener la ligne d'où elle part ; un doigt au-delà des lignes visibles
    vise la dernière, ou la première. Un lâcher qui tombe avant cette mesure
    l'attend aussi : le déplacement part une fois la ligne à sa place. Jusqu'à ce que le lecteur publie la file déplacée, l'écran
    montre un ordre que les rangs de la file ne disent pas encore : aucune
    autre ligne ne se prend, Monter et Descendre se retirent, et Lire et
    Retirer restent sans effet sur ces lignes. Si rien ne
    vient en deux secondes (le lecteur a ignoré le déplacement), l'écran
    revient à la file. Un geste qui meurt en route (l'aléatoire retire les
    poignées, la ligne sort de la liste) relâche la ligne tenue. Monter,
    Descendre et Retirer sont aussi des actions de TalkBack. Chaque ligne a
    pour clé l'identité de son occurrence, posée à son entrée dans la file
    (#137, lot 10) : déplacée, même par-dessus une autre occurrence du même
    titre, elle garde son menu ouvert et le suivi du lecteur d'écran ; le
    lot 3 fermait le menu d'un titre en double à chaque changement d'ordre.
    Une ligne encore sans identité (la file que le contrôleur masque le
    temps que la session publie la sienne) prend une clé de repli, titre et
    rang ; quand les doublons de ce titre changent, sa génération change, et
    un menu ouvert se ferme au lieu de passer à la voisine.
    La ligne en cours se retire comme les autres (appui long, action
    « Retirer de la file »), sans se déplacer : un morceau seul dans sa file
    n'en sortait plus, quand `main` le laissait retirer. Au clavier, chaque
    ligne prend le focus, et la touche Menu ou Maj+F10 ouvre le menu de
    l'appui long. Ce menu, le même au doigt et au clavier, porte Monter et
    Descendre là où la ligne se déplace (ni en aléatoire, ni au bord, ni
    pendant cette attente),
    aux mêmes conditions que les actions du lecteur d'écran, comme le menu
    (⋮) d'une ligne de playlist (lot 6) : sans écran tactile ni lecteur
    d'écran, on retire et on réordonne encore (`main` avait des boutons
    « Monter … », « Descendre … » et « Retirer … » par ligne). En aléatoire, la file ne se réorganise pas (voir 2.1) : ni poignée ni action
    de déplacement, le retrait reste.
  - **Les paroles de Sonic** (`LyricsPane`) : `docs/paroles.md`, P6, P11 et
    P18, dit ce qui a changé.
  - **Le panneau de lecture** porte maintenant le sillage où l'on se déplace,
    le transport du lecteur (aléatoire et répétition compris), et deux
    onglets : *À suivre*, la suite de la file avec « Tout voir » qui ouvre la
    feuille, et *Paroles*. La coquille lui fait sa place (largeur, charnière,
    condition d'affichage, inchangées) et le reçoit en paramètre (`panel`) ;
    `MainActivity` y compose `PlaybackPanel` avec les actions du lecteur
    plein écran et les paroles.
  - **Le parcours de mesure** de la file (`ouvrirLaFile`, module
    `benchmark`) repère l'en-tête « File d'attente » ou « FILE D'ATTENTE »,
    et la liste par son identifiant `file-d-attente` : les lignes ne portent
    plus de boutons « Retirer … ».
  - **La fin réelle (#122)** : `PlayerUiState.isEnded` porte
    `Player.STATE_ENDED`. « TERMINÉ », et « Écoute terminée » sur l'accueil,
    ne se disent qu'au bout de la file ; une pause dans la dernière seconde
    reste une pause.
  - **La lumière du lecteur (#123)** suit la pochette : la teinte de la
    précédente n'est plus reprise quand la nouvelle n'est pas encore lue.
  - **La nappe** de l'accueil et du lecteur est une seule recette
    (`ui/player/Atmosphere.kt`) ; les copies de l'accueil (`HomeParts.kt`,
    `HomeAtmosphere.kt`) laissent place aux composants partagés.
  - **Restent pour le lot 9** : `PlayerAccent` et `playerLight`, que plus
    aucun écran du lecteur ne lit (`DetailHeader` garde
    `rememberPlayerLight`) ; la nappe de `ui/browse/`, seconde copie de la
    même recette ; le `DragState` des playlists, distinct de celui de la file.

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
- **Fait au lot 5** :
  - **Une route par vue, comme avant.** La bibliothèque est un seul écran
    (`LibraryScreen`), composé par les routes des titres, des albums et des
    artistes. Le sélecteur à pastilles ouvre la route de chaque vue par
    `selectLibraryTab`. Les routes, `OpenTab`, la pile et sa restauration
    après la mort du processus ne changent pas. Le tri choisi est gardé par
    vue, dans l'état sauvé de sa route.
  - **Le sélecteur a cinq pastilles** : Albums, Artistes, Titres, Playlists,
    Serveur. Les playlists et le serveur ont encore leurs anciens écrans,
    avec la barre du haut et ses sous-onglets : jusqu'aux lots 6 et 7, la
    bibliothèque a donc deux sélecteurs différents selon la vue.
  - **Les pages de Sonic portent leur en-tête** (`SONIC_PAGE_ROUTES`) : sur
    les titres, les albums, les artistes, la page d'un album ou d'un
    artiste et la recherche, la barre du haut de l'application ne se dessine
    pas. La page a son titre, son sélecteur ou son champ, et son retour. **Les
    réglages ne s'ouvrent plus depuis ces pages** : seulement depuis
    l'accueil, les playlists et le serveur, jusqu'au lot 2.
  - Les pages d'album et d'artiste sont un seul écran (`CollectionScreen`).
    Restaurée pendant que la bibliothèque se relit, une page **attend** au
    lieu de se dire introuvable, ce que faisait l'ancien écran. Le menu d'une
    ligne n'y propose pas la page ouverte (« Voir l'album » sur un album).
    La nappe de l'en-tête suit la recette du prototype (`Atmosphere.kt`),
    portée dans `ui/browse/` : la lumière du vieux lecteur ne garantit pas la
    seconde encre à cette opacité.
  - La recherche propose « Chercher sur le serveur » quand l'appareil ne
    trouve rien et qu'un serveur est connecté, comme l'ancien écran.
  - **L'appui long sur un titre ne fait plus rien** : il ouvrait « Ajouter à
    une playlist ». Comme dans le prototype, le menu de la ligne (⋮) le
    propose, avec « Voir l'album » et « Voir l'artiste ». `TrackRow` n'a pas
    d'appui long.
  - Une page restaurée ne compose sa liste qu'une fois la bibliothèque relue :
    composée plus tôt, la liste perdait sa position de défilement.
  - Le module de mesure reconnaît une ligne de titre à son menu
    (`lancerLePremierTitre`) : le tri, cliquable, précède désormais les titres.
  - `ArtistPortrait`, `ArtistRow`, `TileCarousel`, `PrimaryPill` et
    `CategorySelector` rejoignent `ui/components/`. `PrimaryPill` dit son
    libellé une fois : le prototype le posait aussi en description.
  - **Restent** : `DetailHeader` (pages de playlist et du serveur) et
    `SearchField` (catalogue du serveur), retirés aux lots 6 et 7.

### Lot 6 — Les playlists

- **Périmètre** : la liste et la page d'une playlist dans la grammaire de
  Pocket, **avec** ce que la production sait faire et que le prototype n'a pas
  montré : créer, renommer, supprimer, réordonner (les poignées de la file),
  retirer (le menu des lignes). Aucun nouveau concept : les composants du lot 0
  et de la file.
- **Fichiers** : `ui/playlists/*`.
- **Retire** : les anciens écrans de playlists.
- **Vérifications** : `PlaylistDetailScreenTest`, `DragStateTest` adaptés.
- **Fait au lot 6** :
  - **La liste des playlists est une vue de la bibliothèque**, comme dans le
    prototype : le titre « Bibliothèque », le sélecteur à pastilles
    (« Playlists » ouverte), la rangée du compte, puis une ligne par
    playlist (`TrackRow` : la pochette de son premier titre, son nom, son
    compte), sur deux colonnes dès 680 dp. **« Nouvelle playlist » tient la
    place du tri** : l'utilisateur range lui-même ses playlists. Elle n'est
    pas proposée tant que la base n'a pas répondu, ni quand elle a échoué.
  - **La page d'une playlist suit celle d'un album** : la pochette du premier
    titre sur sa nappe, le nom, « Playlist · 9 titres · 42 min », Lire et
    Aléatoire, l'en-tête qui se replie. Elle n'emprunte pas
    `CollectionScreen` (au lot 7 en même temps, et sans menu de barre ni
    poignée) : elle reprend ses règles publiques (`coverSideFor`,
    `collapseProgress`, la nappe) dans `ui/playlists/`. Les deux pages se
    replient de même ; les réunir revient au lot 9.
  - **Rien de ce que savait faire la production n'est perdu** : renommer et
    supprimer par le menu ⋮ de la barre de la page (`PlaylistMenu`, qui
    quitte la barre de l'application) ; retirer un titre par le menu de sa
    ligne, après confirmation, l'appui long n'existant plus ; réordonner par
    la poignée de chaque ligne (`DragState`), et par « Monter » et
    « Descendre » pour le lecteur d'écran. La poignée n'a pas de libellé,
    comme dans la file du prototype : elle ne fait rien que TalkBack
    puisse déclencher. Une playlist d'un titre n'en a pas.
  - **Le menu d'une ligne** est celui de toute ligne de titre (« Ajouter à
    une playlist », « Voir l'album », « Voir l'artiste »), suivi de
    « Monter » et « Descendre » là où la ligne se déplace, puis de
    « Retirer de la playlist ».
  - **Une page restaurée attend** que les playlists et la bibliothèque
    soient relues, au lieu de dire « Cette playlist n'existe plus », ce que
    faisait l'ancien écran, et retrouve sa position de défilement. Une
    bibliothèque illisible se dit, avec « Réessayer » : sans elle, une
    playlist pleine se serait dite vide. Une base de playlists illisible se
    dit sans relance, aucune ne la reprenant.
  - **Le geste de la poignée suit l'état du moment** : son `pointerInput`,
    dont la clé est le titre, n'est pas relancé quand la base répond.
    L'ancien écran y gardait l'ordre affiché de la première composition,
    recréé depuis à chaque réponse : après un premier déplacement écrit, un
    glisser écrivait dans un état que plus rien n'affichait, et la ligne
    revenait à sa place au lâcher jusqu'à la réponse de la base, et un geste
    annulé ou une écriture ratée n'y ramenait plus l'ordre stocké. Le geste
    lit et écrit désormais l'ordre affiché, l'ordre stocké et l'écriture du
    moment (`rememberUpdatedState`). **Une réponse de la base pendant un
    geste l'abandonne** : l'ordre affiché vient de changer sous le doigt,
    et ses rangs ne disent plus rien ; la ligne revient à sa place et le
    lâcher n'écrit rien. **Une écriture ratée ramène l'ordre que la base
    tient quand l'échec arrive**, et non celui d'avant le déplacement : une
    écriture précédente a pu réussir entre-temps, et la base publier son
    ordre. Un échec qui tombe pendant un autre geste l'abandonne, comme
    une réponse de la base.
  - **Les routes des playlists rejoignent `SONIC_PAGE_ROUTES`** : la barre
    de l'application et ses sous-onglets ne s'y dessinent plus.
    `PAGE_HEADER_ROUTES` et `topBarTitle` gardent leurs entrées des
    playlists, comme celles de l'album après le lot 5 : elles ne servent
    plus, et partent au lot 9.
  - **Laissés en place** : `PlayerViewModel.playFirst` et
    `ui/components/SongRow.kt`, que plus rien n'appelle (« Lire » passe par
    `playFrom`, comme sur la page d'un album) ;
    le défilement automatique aux bords pendant un glisser, que l'ancien
    écran n'avait pas.

### Lot 7 — Le serveur

- **Périmètre** : la connexion, le compte, le catalogue distant et ses pages,
  la pagination, dans la grammaire de Pocket.
- **Fichiers** : `ui/server/*`, `ui/server/catalog/*`.
- **Retire** : les anciens écrans du serveur.
- **Risques** : pagination, erreurs réseau, grand catalogue. Les identifiants
  du serveur, c'est l'utilisateur qui les tape.
- **Vérifications** : avec l'agent serveur, sur un grand catalogue.
- **Depuis** (30/12, `docs/bibliotheque-unifiee.md`, U23) : la vue Serveur n'a
  plus ni catalogue, ni champ, ni pagination ; elle garde les radios, les
  podcasts et le compte. Ce qui suit décrit l'état du lot 7.
- **Fait au lot 7** :
  - **Le serveur reste la cinquième pastille de la bibliothèque** (2.3) :
    sa vue garde « Bibliothèque » et le sélecteur, Serveur ouvert, et l'on
    en sort par une autre pastille. Sans session, la vue porte le
    formulaire de connexion ; avec, le catalogue. Depuis les réglages, la
    ligne du serveur mène au compte une fois connecté, sinon à cette vue.
    Le sélecteur fait désormais défiler la pastille ouverte jusqu'à
    l'écran, à l'arrivée comme au changement : « Serveur », la dernière,
    était coupée au bord, et hors de l'écran à police doublée. Les pages
    locales en profitent aussi.
  - **Le catalogue tient dans une seule grille** : l'en-tête, le champ qui
    cherche sur le serveur, deux pastilles serrées pour ses albums et ses
    artistes, l'accès au compte, puis les tuiles d'albums (deux colonnes
    sur un téléphone, davantage dès qu'une tuile de 150 dp y tient) ou les
    artistes en lignes. Une recherche y remplace la liste par ses
    résultats, groupés comme ceux de l'appareil. Le champ ne quitte jamais
    la grille : taper la première lettre ne lui fait pas perdre le clavier.
    Chaque contenu a son état de défilement, gardé avec la route.
  - **La pagination** : la page suivante se demande à cinq éléments de la
    fin. L'échec d'une page suivante se dit au pied, sans rien effacer, et
    son « Réessayer » ne redemande qu'elle ; il repartait de la première
    page, effaçant ce qui était lu. L'échec de la première page se dit à la
    place de la liste, et son « Réessayer » repart de zéro ; tant qu'aucune
    entrée n'est lue, rien ne la redemande de soi-même. Une autre requête se
    lit depuis ses premiers résultats. Après la mort du
    processus, la grille ne reprend sa position qu'une fois la première page
    revenue ; une position au-delà de la première page n'est pas retrouvée.
  - **Les pages d'album et d'artiste reprennent la page de collection**
    du lot 5 : `CollectionScreen` délègue désormais son cadre à
    `CollectionPage` (en-tête, nappe, repli, barre), que les pages du
    serveur reprennent avec leurs propres éléments. Cette délégation ne
    change rien aux pages de l'appareil ; seul leur échec de lecture se dit
    désormais hors de la liste (plus bas). L'album du serveur a Lire et
    Aléatoire ; l'artiste du
    serveur montre ses albums en tuiles, sans Lire : le serveur rend ses
    albums, pas ses pistes. Un écart de 16 dp, celui de deux rangées, sépare
    la première rangée de l'en-tête, dont elle touchait la nappe. Une page
    attend son détail avant de composer sa liste, qui retrouve sa position
    après la mort du processus.
  - **Un détail dit pour quelle page il vaut** (`DetailState.id`) : le
    ViewModel n'en tient qu'un par sorte, et revenir sur l'album A après
    avoir ouvert B montrait B sous la route de A. Un détail déjà lu ne se
    relit pas au retour sur sa page, qui garde ainsi sa position ; la
    session fermée sous une page de détail le lui dit, avec Réessayer, et
    la page se relit à la reconnexion. Une page restaurée après la mort du
    processus distingue trois états de la session (`SessionStatus`) : pendant
    sa relecture, elle attend sans composer sa liste, qui garde la position
    sauvée ; relue sans session, elle le dit ; dès qu'il y a une session, elle
    demande son détail d'elle-même. L'état du serveur part de ce que le dépôt
    sait déjà : quand la session est relue avant la création du ViewModel, la
    page la demande dès la première composition, au lieu d'une image plus
    tard (~1,7 s sur l'émulateur, mesuré avant ce correctif). Un échec de
    lecture se dit lui aussi hors de la liste (`CollectionNotice`), sur la
    page d'une collection du serveur comme sur celle de l'appareil ; l'avis
    défile sous la barre, et Réessayer reste atteignable à police doublée. La
    position sauvée survit donc à une première réponse en échec, puis à
    Réessayer. La grille du catalogue garde de même son état sauvé de côté
    tant que la liste n'a rien, pas seulement pendant le chargement. La
    session fermée, « Serveur » dans les réglages mène à l'écran de
    connexion, à la racine de la vue, et non à une page restée dans sa pile ;
    pendant la relecture de la session, la pile garde ses pages
    (`leaveToLibraryTab` : ouverts dans la pile du serveur, les réglages
    s'en vont seuls).
  - **Les quatre routes du serveur rejoignent `SONIC_PAGE_ROUTES`** : la
    barre du haut ne s'y dessine plus. Le compte devient une page de Sonic
    (la flèche fixe, le titre qui défile, comme les réglages) ; sans
    session, il garde sa flèche et le dit.
  - **Restent pour le lot 9** : `SearchField` et `LibraryTabs`, qu'aucune
    page du serveur n'emploie plus ; seule la barre du haut de
    `MainActivity` les dessine encore. Dans `ui/components/`, `CoverTile` et
    `PortraitTile`, que seul l'ancien serveur employait. `DetailHeader`, que
    la page d'une playlist n'emploie plus depuis le lot 6, fusionné avant
    celui-ci. Avec lui, `AccentPill` et `GhostPill`, qu'il est seul à
    employer, et `Kicker`, qu'emploie aussi `CoverTile`. Ces six composants
    n'ont donc plus d'emploi.

### Lot 8 — Les réglages

- **Périmètre** : l'en-tête et la page de Pocket autour de `SettingsScreen` ;
  sections inchangées. Les sous-catégories restent pour plus tard (priorité
  basse).
- **Fichiers** : `ui/settings/SettingsScreen.kt`.
- **Vérifications** : police doublée, TalkBack.
- **Fait au lot 8** :
  - **`SettingsScreen` reçoit un `onBack` facultatif.** Fourni, il dessine
    l'en-tête de Sonic : la flèche de retour, puis « Réglages » en
    `displaySmall`, en-tête pour le lecteur d'écran. Absent, l'écran ne
    montre que les sections : c'est ainsi que le prototype pose la vraie page
    dans la sienne, et il ne bouge pas.
  - **La flèche reste en haut, le titre défile avec les sections**, comme
    celui de la recherche. Dans le prototype, les deux sont fixes ; à police
    doublée, sur un téléphone en paysage, un titre fixe ne laissait aux
    réglages qu'une bande de quelques lignes.
  - **Les sections ne changent pas.** Le prototype les reprend telles
    quelles : elles avaient déjà les jetons du lot 0 par le thème.
  - **La route des réglages rejoint `SONIC_PAGE_ROUTES`** : la barre du haut
    ne s'y dessine plus. `MainActivity` passe le retour de la pile à la page.
    Les réglages s'ouvrent toujours par la roue de la barre, depuis l'accueil,
    les playlists et le serveur, jusqu'au lot 2.
  - **Les encarts** : la page ne pose aucun `windowInsetsPadding`, comme les
    pages du lot 5. Sans barre du haut, le `Scaffold` compte la barre d'état
    dans sa marge intérieure ; la coquille doit continuer de la donner.

### Lot 9 — Le nettoyage

- **Périmètre** : retirer `WaveFlowMaterial`, Fluid et Liquid, les composants
  devenus orphelins, puis le prototype (2.5).
- **Vérifications** : `checks.sh`, baseline Detekt qui rétrécit, aucune
  référence restante.
- **Fait (#139)**, sans rien changer à l'écran :
  - **Les tests d'abord** : ce que seuls les tests du prototype gardaient
    passe dans `src/test` (le contraste de la teinte d'un artiste, la
    progression du sillage, la place de la pochette, le balayage du
    mini-lecteur sur le second passage d'un titre, la relance de la
    bibliothèque, les albums récents de l'accueil).
  - **Le prototype** : `src/debug` et `src/testDebug` (2.5).
  - **Le thème** : `WaveFlowMaterial` et ses deux locaux, `Color.kt`,
    `FluidEditorial` et `LiquidEditorial`, et les champs de
    `WaveFlowColors` que seuls Fluid et Liquid lisaient (`hairlineStrong`,
    `glow`, `glowDeep`, `ghost`). Sonic est la seule apparence.
  - **La lumière de l'ancien lecteur** : `PlayerAccent`, `playerLight`,
    `rememberPlayerLight` et les couleurs de pochette qui les nourrissaient.
  - **La barre du haut** : elle ne se dessine plus que sur l'accueil derrière
    la demande de permission ; elle garde son titre et la roue des réglages,
    et perd `SearchField`, `LibraryTabs`, `PAGE_HEADER_ROUTES` et la
    détection des pages de détail.
  - **Les composants orphelins** : `DetailHeader`, `CoverTile`,
    `PortraitTile`, `Kicker`, `AccentPill`, `GhostPill` et leurs pièces,
    `SongRow`, `MediaRow`, `LibraryStateContainer`, l'ancienne `Artwork`,
    `PlayerViewModel.playFirst`.
  - **Les noms** : `PocketPill` devient `SonicPill` ; les réglages ont
    toujours une flèche de retour, que seul le prototype omettait.
  - **La baseline Detekt** ne rétrécit pas : ses deux entrées encore liées
    au lot (`WaveFlowRoot`, `PlayerViewModel`) dépassent toujours leur seuil
    une fois le code mort retiré.
  - **Une seule nappe** : celle de `ui/browse/` (`CollectionAtmosphere`),
    seconde copie de celle du lecteur, laisse place à
    `ui/player/Atmosphere.kt`. L'état posé ne change pas ; deux transitions,
    acceptées par l'utilisateur, prennent celles du lecteur : au changement
    de pochette, la nappe part de celle par défaut plutôt que de la
    pochette d'avant (comme le lecteur depuis #123), et une pochette déjà
    lue par un autre écran s'affiche d'emblée, le cache étant commun. Ce
    cache garde 64 pochettes, la place des deux caches de 32 d'avant.
  - **Un seul en-tête** : la page d'une playlist prend l'en-tête et la
    barre de celle d'un album (`ui/browse/CollectionHeader.kt` :
    `CollectionHeader`, `CollectionBar` et son emplacement pour le menu).
    Sa liste, ses états vide, échec et introuvable, et son attente restent
    les siens.
- **Laissés en place** : le `DragState` des playlists, distinct de celui de
  la file (décidé le 07/12).

### Ce qui peut avancer en parallèle

- **Le lot P d'abord** : le prototype sur `main`, la référence de tous les
  autres.
- **Puis le lot M** : la mesure de départ, sur la production encore
  intacte. Elle doit être faite avant que le lot 0 change quoi que ce soit.
- **Puis le lot 0**, seul : tous les lots d'intégration en dépendent.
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
| Démarrage | macrobenchmark (lot M) : démarrage à froid, dix itérations, médiane et P90 | point de départ au lot M ; lots 0, 2, 4 |
| Défilement | macrobenchmark : `FrameTimingMetric` sur la bibliothèque et la file | point de départ au lot M ; lots 3, 5, 6 |
| Redessin pendant la lecture | macrobenchmark : 10 s sur le mini-lecteur, puis sur Now Playing (environ 2 images par seconde attendues après le lot 3) ; `dumpsys gfxinfo` pour un contrôle rapide en cours de lot | point de départ au lot M ; lots 2, 3 |
| Mémoire | `dumpsys meminfo` (PSS) après défilement d'une grande bibliothèque | lot 5 |
| Recompositions | l'inspecteur de mise en page d'Android Studio, à la main ; pas de dépendance ajoutée | lots 3, 5 |
| Grande bibliothèque locale | quelques milliers de fichiers générés sur l'émulateur, tags distincts | lot 5 |
| Grand catalogue serveur | avec l'agent serveur ; l'utilisateur tape les identifiants | lot 7 |
| Android Auto | Desktop Head Unit : parcours, lecture, recherche vocale | après les lots 1 et 3 (rien n'y change) |
| TalkBack, police doublée | parcours manuel de chaque écran remplacé, plus les tests sémantiques Compose | chaque lot |
| Navigation par gestes et à trois boutons | captures des fins de liste et du dock dans les deux modes | lots 2, 3 |
| Recréation de l'activité | rotation, et « ne pas conserver les activités » | lots 2, 3 |
| Vraie mort du processus | une page ouverte (un album, la file), l'application mise en arrière-plan, puis `adb shell am kill app.waveflow`, qui tue le processus sans retirer la tâche. On relève le PID avant et après (`pidof app.waveflow`), on rouvre depuis Récents, et l'on vérifie que le PID a changé et que la pile, l'onglet et la page sont restaurés. C'est un scénario distinct de la recréation : là, le processus survit | lots 2, 3, 5 |
| Lecture en arrière-plan, notification | écran éteint, application quittée | lots 2, 3 |

Les chiffres du macrobenchmark s'inscrivent dans
`docs/design/mesures-sonic-editorial.md`, créé au lot M. Sur l'émulateur, ils
ne se comparent qu'au sein d'une même séance (voir le lot M).

## 5. Ce qui reste hors de l'intégration

- La recherche qui montre plusieurs fois un titre : ce sont des fichiers
  distincts dans le MediaStore (la copie de l'image de l'émulateur, puis le
  FLAC et le MP3 du même morceau), la même cause que #107. `ALBUM_ARTIST` n'y
  joue aucun rôle. Traité à part, sans fusion.
- L'import de paroles : non décidé ; les tags et le `.lrc` voisin restent.
- Les sous-catégories des réglages : plus tard.
- Les fonctions optionnelles : seul leur point d'attache est décrit (2.6).
