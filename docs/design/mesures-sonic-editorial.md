# Mesures de l'intégration de Sonic Editorial

Les chiffres du module `:benchmark`, lot par lot. Le lot M y écrit la ligne de
départ : la production **avant** tout changement d'écran. Chaque lot qui touche
un écran y ajoute sa ligne, mesurée dans la même séance qu'une nouvelle ligne
de départ (voir « Comparer »). Le plan est
`docs/design/integration-sonic-editorial.md` (section 3, lot M ; section 4
pour la stratégie de validation).

## Ce qui est mesuré

Cinq scénarios, chacun en `CompilationMode.Partial()` et dix itérations. Le
code des scénarios est dans `benchmark/src/main/java/app/waveflow/benchmark/`.

| Scénario | Test | Ce que fait l'itération | Métriques |
|---|---|---|---|
| 1. Démarrage à froid | `DemarrageBenchmark.demarrageAFroid` | lance l'activité jusqu'à l'accueil, compteurs affichés | `timeToInitialDisplayMs` |
| 2a. Défilement des titres | `DefilementBibliothequeBenchmark.defilementDesTitres` | deux lancers vers le bas, deux vers le haut | `frameDurationCpuMs`, `frameOverrunMs`, `frameCount` |
| 2b. Défilement des albums | `DefilementBibliothequeBenchmark.defilementDesAlbums` | les mêmes lancers sur la grille | idem |
| 3. Défilement de la file | `DefilementFileBenchmark.defilementDeLaFile` | les mêmes lancers sur la file de toute la bibliothèque, lecture en pause | idem |
| 4a. Lecture, mini-lecteur | `LectureBenchmark.lectureSurLeMiniLecteur` | 10 s de lecture sur la liste des titres, sans toucher l'écran | idem ; `frameCount` compte autant que la durée |
| 4b. Lecture, Now Playing | `LectureBenchmark.lectureSurNowPlaying` | 10 s de lecture, le lecteur déplié, sans toucher l'écran | idem |
| 5. Défilement d'une playlist (lot 6) | `DefilementPlaylistBenchmark.defilementDUnePlaylist` | les mêmes lancers sur une playlist de toute la bibliothèque | `frameDurationCpuMs`, `frameOverrunMs`, `frameCount` |

Ce qu'il faut savoir pour lire les chiffres :

- **Chaque scénario part d'une installation neuve** (`pm clear`, puis la
  permission audio par `pm grant`), **une fois par scénario, pas à chaque
  itération** : l'accueil ne dépend pas de ce qu'un autre scénario a joué.
  Le démarrage fait en plus un premier lancement hors mesure, qui crée la
  base et les préférences.
- **D'une itération à l'autre**, le processus est tué, et seul survit ce que
  l'application écrit sur le disque :
  - l'historique d'écoute note une piste après vingt secondes de lecture.
    Le processus n'est tué qu'au début de l'itération suivante, après
    l'écriture de la trace. Dans les logcats de la séance (non versionnés :
    seuls les JSON sont archivés), une itération de
    `lectureSurNowPlaying` joue de 18 à 23 s, et passe les vingt secondes
    dans 5 itérations sur 10 en série 2 et 7 sur 10 en série 3 :
    la première piste entre alors dans l'historique.
    `lectureSurLeMiniLecteur` reste en dessous, de peu (jusqu'à 18,6 s) ;
  - la file, la position de lecture et l'onglet ouvert ne sont pas
    enregistrés ;
  - la suggestion du jour est tirée au premier accueil et gardée pour la
    journée. Le tirage est déterministe : même jour, même bibliothèque et
    même historique donnent la même suggestion.

  La partie mesurée n'en dépend pas. Seul l'accueil lit l'historique, et les
  scénarios de lecture ne le traversent que pendant leur préparation.
  L'écriture à vingt secondes tombe après la fin de la trace, de justesse
  dans un cas. Le démarrage ne joue rien : son historique reste vide, et la
  suggestion, tirée par le lancement hors mesure ou par la première
  itération, est la même aux dix. Ces points sont vérifiés dans le code et
  dans les logcats, pas par une mesure.
- **Limite : ce que l'appareil garde, lui, n'est pas remis à zéro**. Cela
  vaut notamment pour les vignettes de pochettes que le MediaStore fabrique
  à la première demande, et pour le cache de fichiers du système. La
  première itération du premier scénario qui affiche des pochettes peut
  donc payer un travail que les suivantes ne refont pas. Ce n'est pas
  mesuré ; une médiane sur dix itérations y est peu sensible.
- **`Partial()` installe le profil de référence que les bibliothèques
  embarquent** (Compose, Media3…), fusionné par AGP dans
  `assets/dexopt/baseline.prof`. L'application n'a pas de profil propre : il
  est hors du lot M.
- **`timeToFullDisplayMs` n'existe pas** : l'application n'appelle pas
  `reportFullyDrawn`.
- **Les métriques d'images** : `frameDurationCpuMs` et `frameOverrunMs` sont
  des percentiles sur toutes les images des dix itérations ; `frameCount` est
  un nombre par itération, dont on prend la médiane et le P90. Le P90 se
  calcule par interpolation linéaire entre les rangs, comme macrobenchmark le
  fait pour ses percentiles.
- **La file** : la production n'a pas de bouton « Au hasard » sur toute la
  bibliothèque. Toute la bibliothèque entre dans la file par l'appui sur le
  premier titre de la liste, dans l'ordre de la liste. La lecture est mise en
  pause avant la mesure : chaque lancer attend la fin du défilement plusieurs
  secondes, et une lecture en cours y ajouterait son propre redessin.
- **La playlist du scénario 5** se remplit avant la mesure, une fois par
  scénario, par les gestes de l'utilisateur : le menu de chaque ligne de la
  liste des titres, « Ajouter à une playlist », puis « Nouvelle playlist »
  pour le premier titre et le nom de la playlist pour les suivants. La
  variante mesurée n'est pas déboguable : le banc n'atteint pas la base
  autrement. Ces gestes n'ont pas changé au lot 6 : `main` et le lot
  mesurent la même playlist, dans l'ordre de la liste des titres. La liste
  des titres se recompose quand la feuille d'ajout se ferme : le remplissage
  la relit quand un nœud est périmé, et retrouve chaque menu par sa
  description au moment de le toucher. Cette description ne porte que le
  titre : deux morceaux de même titre ne se distinguent pas. Le remplissage
  exige donc autant de menus distincts touchés que l'accueil compte de
  titres sur l'appareil, et arrête le scénario sinon. Un menu touché ne
  prouve pas un titre enregistré — la feuille se ferme avant la fin de
  l'écriture, et un ajout raté n'affiche qu'un message — : le remplissage
  attend ensuite que la vue des playlists compte autant de titres dans la
  playlist du banc, ce que l'ancienne vue et celle du lot affichent toutes
  deux, et n'arrête l'application qu'alors ; il arrête le scénario si le
  compte n'y vient pas en dix secondes. Ce contrôle date du 06/12 : la
  séance du 05/12 ne l'avait pas (voir plus bas). Les glissements du
  remplissage s'arrêtent sans élan, le doigt immobile avant de se lever :
  lâchée en
  pleine vitesse, la liste dépassait la course voulue et laissait passer une
  ligne sans qu'elle soit jamais entière à l'écran. Le remplissage prend
  quelques minutes par passe, hors mesure.
- **Les attentes après un lancer** : `fling` attend jusqu'à 5 s un événement de
  fin de défilement que Compose n'émet pas. Ces secondes ne dessinent rien
  quand rien ne joue ; elles allongent la séance, pas les chiffres.

## Comment mesurer

1. Aucun build Gradle en cours, aucun autre émulateur, rien qui occupe la
   carte graphique de l'hôte : l'émulateur y rend ses images. Démarrer l'AVD
   (`Pixel_8`, en lecture seule si possible : `-read-only`).
2. Préparer la bibliothèque, après **chaque** démarrage de l'émulateur :

   ```bash
   benchmark/scripts/preparer-avd.sh <dossier de musique>
   ```

   Le script prend les 60 premiers `.mp3` du dossier par ordre de nom, les
   pousse sous un nom neutre et les scanne un par un. Il **coupe le Wi-Fi et
   les données** de l'appareil (les services Google de l'image, réveillés au
   fil de la séance, le faisaient swapper), puis attend qu'il soit calme. Il
   imprime deux **empreintes**, à recopier avec les mesures : celle du jeu
   (nom et contenu de chaque fichier), et celle de toute la musique de
   l'appareil, que l'application liste en entier (une image d'AVD peut déjà
   porter des morceaux). Cette dernière couvre, pour chaque morceau, le
   chemin, la taille et ce que l'application en lit : titre, artiste, album,
   leurs identifiants, durée et nom du fichier. Elle laisse dehors ce qui
   change à chaque séance sur un appareil identique (`_id`, `date_added`,
   `date_modified`). Deux mesures n'ont de
   sens l'une face à l'autre qu'avec les deux mêmes ; cela ne suffit pas
   (voir « Comparer »). Pour que le script s'arrête quand l'une diffère de
   celles de la ligne de départ :

   ```bash
   WAVEFLOW_BENCH_JEU_ATTENDU=e6a61e2a537a0495 \
   WAVEFLOW_BENCH_BIBLIOTHEQUE_ATTENDUE=e4166f836ef4980f \
   benchmark/scripts/preparer-avd.sh <dossier de musique>
   ```

   Le jeu doit garder assez d'albums pour
   que leur grille défile : sur une grille qui tiendrait dans l'écran, le
   scénario 2b lancerait la rangée des sous-onglets sans échouer.
3. Lancer les scénarios, sans rien d'autre sur la machine :

   ```bash
   ./gradlew :benchmark:connectedBenchmarkAndroidTest
   ```

   Résultats :
   `benchmark/build/outputs/connected_android_test_additional_output/benchmark/connected/<appareil>/app.waveflow.benchmark-benchmarkData.json`.
   Le dossier est vidé à chaque passe : le recopier avant la suivante.
4. Passer **trois séries de suite**, chacune dans les mêmes conditions de
   départ : l'émulateur arrêté puis redémarré en lecture seule, l'étape 2
   refaite, puis l'étape 3. **La première série sert de chauffe et ne compte
   pas** ; la mesure, ce sont les séries 2 et 3. Elles doivent concorder,
   mais **aucun seuil de concordance n'est établi**. Les 15 % relevés à la
   ligne de départ sont un constat, pas un critère : c'est l'écart observé
   entre leurs médianes de durée. Le jugement ne porte que sur les séries 2
   et 3 : la série 1 n'y entre pas. À la ligne de départ, elle s'écartait des
   deux autres de 7 à 39 %, pour une cause qui n'est pas identifiée (voir
   « Série écartée »). Si les séries 2 et 3 divergent nettement, la séance
   ne fait pas de point de comparaison et se refait, ou le scénario qui
   diverge se corrige avant de servir. Pour comparer un lot à `main`, voir
   « Comparer ».

Les traces Perfetto se rapatrient dans le même dossier. Depuis un worktree au
chemin long, leur nom dépasse les 260 caractères de Windows et le rapatriement
échoue (« Not a directory ») : le JSON arrive quand même, seules les traces
manquent.

## Comparer

**Tous les chiffres sont pris avec
`androidx.benchmark.suppressErrors=EMULATOR`** : sur un émulateur, que
macrobenchmark refuse sans cet argument. L'émulateur partage le processeur de
l'hôte et rend ses images par sa carte graphique (`hw.gpu.mode=auto` dans la
configuration de l'AVD : gfxstream sur le GPU de l'hôte, pas un rendu
logiciel). Ses chiffres **ne se comparent qu'au sein d'une même séance** —
même AVD, même machine, même charge, mêmes empreintes. Un lot se mesure donc
avec, dans la même séance, une nouvelle ligne de départ prise sur `main`. On
compare des médianes, jamais un chiffre absolu. Un appareil réel, s'il y en
a un un jour, donne les chiffres qui priment.

**Même au sein d'une séance, les séries dérivent.** À la ligne de départ, la
série 1 s'écartait des séries 2 et 3 de 7 à 39 % sur les durées, sans cause
trouvée. Un écart de cet ordre entre `main` et un lot passés dans des séries
différentes ne prouve donc rien : **le seuil à partir duquel un écart compte
n'est pas établi.**

**L'ordre des séries se contrebalance.** Après la chauffe, passer les séries
de `main` et du lot dans un ordre où chaque côté passe aussi souvent en
premier qu'en second : `main`, lot, lot, `main`. Un ordre simplement alterné
(`main`, lot, `main`, lot) met toujours le lot après `main` : un effet d'ordre
— l'émulateur ou l'hôte qui se réchauffe au fil de la séance, par exemple —
pèserait alors sur chaque paire dans le même sens, et la séance ne pourrait
pas le séparer d'un effet du code. L'ordre suivi se note avec les mesures. Le
lot 0 a passé l'ordre alterné, avant que ce défaut soit relevé : sa séance
est une observation exploratoire (voir « Lot 0 »), et une séance ne suffit
pas à fixer un seuil.

## Les mesures

### Ligne de départ (lot M, 30/11/2026)

- **Code mesuré** : `main` à `a2c85d7`, la production avant Sonic Editorial.
  La branche du lot M n'y ajoute que le module `:benchmark` et le type de
  build `benchmark` ; le code de l'application est celui de `main`
  (`git diff a2c85d7 -- app/` ne touche que `app/build.gradle.kts`).
- **Build mesuré** : la variante `benchmark` de `:app` (`initWith(release)`,
  clé de debug, `profileable`). L'APK `app-benchmark.apk`, construit le
  29/11 et installé tel quel aux trois séries (Gradle le tenait à jour), a
  pour sha256
  `84135f5ff84bf4d74c1f444f32d3ad5c5310e0c1c3dd03fb7b3bc3982513b7ee`.
- **Appareil** : AVD `Pixel_8`, API 37.1, image
  `google_apis_playstore_ps16k` x86_64, 4 Go de mémoire, 4 cœurs, démarré en
  lecture seule et redémarré avant chaque série. Hôte : Ryzen 5 5600X, 32 Go,
  sous Windows, sans aucun build pendant la séance (état relevé chaque minute :
  aucun `cargo`, aucun `rustc`, aucun autre émulateur ; seul le Gradle de la
  série elle-même).
- **Bibliothèque** : **72 morceaux, dont 60 du jeu.** Les 12 autres sont déjà
  dans l'image de l'AVD ; l'application les liste avec le jeu. Empreinte du
  jeu `e6a61e2a537a0495`, empreinte de la bibliothèque `e4166f836ef4980f`.
  Pendant la séance, le script ne hachait que le chemin et la taille, et
  rendait `0058d44d5b8db8e9`, identique aux trois séries. L'empreinte couvre
  depuis les tags que lit l'application. `e4166f836ef4980f` est relevée le
  même jour sur le même AVD, avec la même image et le même jeu (72 morceaux,
  dont 60 du jeu), et redonnée à l'identique après un redémarrage. Seule la
  définition de l'empreinte change, pas l'état de l'appareil mesuré.
- **Commande**, pour chaque série, après `preparer-avd.sh` :
  `ANDROID_SERIAL=emulator-5554 ./gradlew :benchmark:connectedBenchmarkAndroidTest`.
  Le seul argument d'instrumentation est celui que pose
  `benchmark/build.gradle.kts` : **`androidx.benchmark.suppressErrors=EMULATOR`**.
- **Séance** : trois séries de suite, de 11 h 03 à 12 h 46, les six tests
  réussis à chaque série. **La ligne de départ, ce sont les séries 2 et 3** ;
  la série 1, la chauffe, est écartée (voir plus bas).
- **Archives** : les JSON bruts que macrobenchmark a écrits, tels quels, sont
  dans `docs/design/mesures/lot-m/`. Ce sont `serie-1-chauffe.json`,
  `serie-2.json` et `serie-3.json`. Chaque chiffre des tableaux s'en
  recalcule : médiane et P90 par interpolation linéaire, sur les dix valeurs
  de `metrics` ou sur toutes les images de `sampledMetrics`.

Chaque case donne la médiane, puis le P90. Durées en millisecondes ;
`frameCount` en images par itération.

| Scénario | Métrique | Série 2 | Série 3 |
|---|---|---|---|
| 1. Démarrage à froid | `timeToInitialDisplayMs` | 3 534 / 3 875 | 3 204 / 4 236 |
| 2a. Titres | `frameDurationCpuMs` | 41,5 / 66,9 | 47,3 / 81,2 |
| | `frameOverrunMs` | 35,5 / 75,6 | 43,2 / 96,1 |
| | `frameCount` | 169 / 220 | 142 / 178 |
| 2b. Albums | `frameDurationCpuMs` | 55,6 / 90,7 | 57,9 / 88,0 |
| | `frameOverrunMs` | 55,2 / 105,6 | 57,1 / 102,6 |
| | `frameCount` | 151 / 170 | 123 / 159 |
| 3. File | `frameDurationCpuMs` | 71,4 / 159,4 | 76,6 / 151,6 |
| | `frameOverrunMs` | 71,6 / 203,2 | 80,6 / 186,8 |
| | `frameCount` | 76 / 123 | 71 / 116 |
| 4a. Lecture, mini-lecteur | `frameDurationCpuMs` | 105,8 / 148,2 | 103,5 / 143,0 |
| | `frameOverrunMs` | 111,0 / 185,0 | 109,8 / 174,6 |
| | `frameCount` | 149 / 203 | 157 / 194 |
| 4b. Lecture, Now Playing | `frameDurationCpuMs` | 123,2 / 159,0 | 127,1 / 158,1 |
| | `frameOverrunMs` | 140,4 / 199,6 | 143,7 / 201,3 |
| | `frameCount` | 146 / 155 | 142 / 157 |

Ce que disent ces chiffres :

- **Les séries 2 et 3 concordent** : leurs médianes de durée
  (`timeToInitialDisplayMs`, `frameDurationCpuMs`) restent à 15 % l'une de
  l'autre, celles de `frameOverrunMs` et `frameCount` à 23 %. Les plus
  stables sont `frameDurationCpuMs` de la lecture (2 à 3 %) et des albums
  (4 %) ; la moins stable, celle des titres (14 %).
- **Ces 15 % ne bornent pas l'écart entre deux séries** : dans la même
  séance, la série 1 s'écartait des séries 2 et 3 de 7 à 39 % sur les durées
  (voir « Série écartée »). Le seuil à partir duquel un écart entre `main` et
  un lot compte n'est pas établi (voir « Comparer »).
- **La lecture dessine même quand rien ne bouge à l'écran** : 4a et 4b
  rendent 140 à 160 images en 10 s, avec un temps CPU par image de 103 à
  127 ms, plus haut que celui des défilements.
- Sur cet émulateur, presque chaque image dépasse son échéance
  (`frameOverrunMs` positif dès la médiane) : seule la comparaison entre
  médianes a un sens.

**Empreintes** : un lot se compare à une ligne `main` prise dans sa propre
séance, et les deux doivent avoir les mêmes empreintes. C'est une condition
nécessaire, pas suffisante (voir « Comparer »). Les empreintes de cette page,
jeu `e6a61e2a537a0495` et bibliothèque `e4166f836ef4980f`, ne servent qu'à
rapprocher une séance de ces chiffres-ci, qui ne donnent qu'un ordre de
grandeur. Si elles diffèrent (un jeu changé, une image d'AVD mise à jour),
la séance prend sa propre ligne `main` et note ses empreintes avec ses
mesures.

### Série écartée : la série 1

Mêmes conditions que les séries 2 et 3 : émulateur redémarré, mêmes
empreintes, application déjà installée dans l'image, même tâche Gradle (une
seule exécutée, le reste à jour), aucun build sur l'hôte.

| Scénario | `frameDurationCpuMs` | `frameOverrunMs` | `frameCount` |
|---|---|---|---|
| 2a. Titres | 38,8 / 59,8 | 33,6 / 60,7 | 194 / 214 |
| 2b. Albums | 50,6 / 66,8 | 52,8 / 73,5 | 171 / 193 |
| 3. File | 59,4 / 100,8 | 59,0 / 120,9 | 116 / 127 |
| 4a. Lecture, mini-lecteur | 76,3 / 103,4 | 74,4 / 118,6 | 242 / 257 |
| 4b. Lecture, Now Playing | 93,2 / 111,8 | 96,8 / 130,7 | 191 / 197 |

Démarrage à froid : `timeToInitialDisplayMs` 2 608 / 2 921.

**Pourquoi elle est écartée** : elle est plus rapide partout. Les séries 2 et
3 ont des durées plus longues de 7 à 39 % et rendent jusqu'à 39 % d'images en
moins ; trois médianes ne sont donc pas « du même ordre ».

**La cause n'est pas trouvée.** Ce que les relevés écartent :

- la préparation : mêmes empreintes, application déjà installée dans l'image,
  appareil calme (charge sous 1,5) au départ des trois séries ;
- la compilation : même tâche Gradle à chaque série (une exécutée, 78 à
  jour), réinstallation en `Partial()`, et `dex2oat` autant de fois dans les
  logcats (188, 186 et 186) ;
- les builds sur l'hôte : aucun `cargo`, aucun `rustc`, aucun autre émulateur,
  Java au repos hors du démarrage de chaque série ;
- le cache de l'hôte, qui rendrait les séries suivantes plus rapides, non
  plus lentes.

Ce qui ne départage pas les séries, compté sur les six `logcat-*.txt` de
chacune :

| Relevé | Commande | Série 1 | Série 2 | Série 3 |
|---|---|---|---|---|
| Lignes de GMS | `grep -c 'com.google.android.gms'` | 8 120 | 8 759 | 14 696 |
| Lignes du Play Store | `grep -cE ' Finsky *:'` | 366 | 469 | 285 |
| Processus tués | `grep -c 'lowmemorykiller: Kill'` | 0 | 18 | 0 |
| Charge de l'appareil en fin de série | `/proc/loadavg` | 3,0 | 6,0 | 5,7 |

Les services Google tournent aux trois séries, sans ordre qui suive le
ralentissement. Les 18 processus tués de la série 2 le sont tous en trois
secondes, pendant la première itération du premier test : ils n'expliquent
pas trente minutes plus lentes.

Ce qui reste possible, et que rien ne relève : la température de l'hôte, et
la charge de sa carte graphique, par laquelle l'émulateur rend ses images
(navigateur, vidéo, autre application ouverte pendant la séance).

**Ce que le protocole en tire** : la première série d'une séance sert de
chauffe et ne compte pas (« Comment mesurer », étape 4). Ici, elle n'a pas été
plus lente que les autres ; elle a été la plus rapide. L'écarter ne protège
donc pas d'une dérive d'une série à l'autre : voir « Comparer ».

### Lot 0 : les jetons de Sonic Editorial (nuit du 30/11 au 01/12/2026)

- **Ce qui est mesuré** : le démarrage à froid seul
  (`DemarrageBenchmark.demarrageAFroid`, dix itérations par série). Le lot 0
  change les couleurs et les formes de toute l'application, pas la mise en
  page ; les défilements et la lecture ne sont pas repassés.
- **Code mesuré** : `main` à `a91a177` (un worktree détaché, supprimé après la
  séance) face à la branche `feat/lot-0-fondations` à `7a517f4`. Le commit qui
  ajoute cette section ne touche pas au code de l'application.
- **Builds mesurés** : la variante `benchmark` de `:app`, construite une fois
  de chaque côté avant la séance. Gradle n'a rien reconstruit pendant les
  séries. Sha256 de `app-benchmark.apk` :
  - `main` : `3bead2b9d5f426d1e81c97d3db114dbbd9e988907fbf2347e41e5885e16aa16c` ;
  - lot 0 : `230e241551995f8ba350f1c2cb28986981b705e1c3f251c1fb355d015c097d08`.
- **Appareil et hôte** : ceux de la ligne de départ (AVD `Pixel_8`, image
  `google_apis_playstore_ps16k`, démarré en lecture seule et redémarré avant
  chaque série ; Ryzen 5 5600X). État de l'hôte relevé toutes les quarante
  secondes pendant les séries : aucun `cargo`, aucun `rustc`, un seul
  émulateur aux 21 relevés.
- **Empreintes**, identiques aux cinq séries et vérifiées par le script à
  chaque préparation : jeu `e6a61e2a537a0495`, bibliothèque
  `e4166f836ef4980f` (72 morceaux, dont 60 du jeu).
- **Commande**, depuis le dossier du côté mesuré :
  `ANDROID_SERIAL=emulator-5554 ./gradlew :benchmark:connectedBenchmarkAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.waveflow.benchmark.DemarrageBenchmark`,
  avec `androidx.benchmark.suppressErrors=EMULATOR` que pose
  `benchmark/build.gradle.kts`.
- **Séance** : de 23 h 32 à 0 h 13, cinq séries, une chauffe sur `main` puis
  `main`, lot, `main`, lot. **C'est la première séance qui alterne les
  séries** de `main` et d'un lot. L'ordre n'est pas contrebalancé : le lot
  passe toujours après `main` dans sa paire (voir « Comparer »). **La séance
  est une observation exploratoire**, pas une comparaison qui conclut.
- **Archives** : `docs/design/mesures/lot-0/`, de `serie-1-chauffe-main.json`
  à `serie-5-lot.json`, tels que macrobenchmark les a écrits.

`timeToInitialDisplayMs`, médiane puis P90, en millisecondes :

| Paire | `main` | Lot 0 | Écart des médianes |
|---|---|---|---|
| A (séries 2 et 3) | 2 507 / 2 711 | 2 345 / 2 604 | −6,4 % |
| B (séries 4 et 5) | 2 436 / 2 738 | 2 331 / 2 854 | −4,3 % |

Chauffe (série 1, `main`, écartée) : 2 452 / 2 567.

Ce que disent ces chiffres :

- **Ce qui est observé** : dans les deux paires, la médiane du lot est plus
  basse que celle de `main`, de 4 à 6 %.
- **Ce que la séance ne permet pas de dire** : que le lot 0 est plus rapide,
  ou qu'il ne ralentit pas le démarrage. Le lot passe toujours en second dans
  sa paire, si bien qu'un effet d'ordre et un effet du code y sont confondus ;
  rien ne dit qu'un effet d'ordre a joué, ni qu'il n'a pas joué. Les deux
  séries de `main` s'écartent l'une de l'autre de 2,8 %, celles du lot de
  0,6 %, et **le seuil à partir duquel un écart compte n'est toujours pas
  établi**.
- **Pour conclure**, une séance à l'ordre contrebalancé (`main`, lot, lot,
  `main`), voir « Comparer ».
- Le P90 du lot est tiré par une itération isolée par série (3 362 ms en
  série 3, 3 437 ms en série 5) ; sa médiane n'en dépend pas.
- **Ces chiffres ne se comparent pas à ceux de la ligne de départ** : autre
  séance, autre jour. Seules les paires de cette séance se lisent ensemble.

### Lot 4 : l'accueil de Sonic Editorial (matin du 02/12/2026)

- **Ce qui est mesuré** : le démarrage à froid seul
  (`DemarrageBenchmark.demarrageAFroid`, dix itérations par série). L'accueil
  est l'écran sur lequel l'application démarre : c'est lui que dessine la
  première image mesurée. Les défilements et la lecture ne sont pas repassés.
- **Code mesuré** : `main` à `d3249fa` (un worktree détaché, supprimé après la
  séance) face à la branche `feat/lot-4-accueil` à `0d6ff65`. Le commit qui
  ajoute cette section ne touche pas au code de l'application.
- **Builds mesurés** : la variante `benchmark` de `:app`, construite une fois
  de chaque côté avant la séance. Gradle n'a rien reconstruit pendant les
  séries (une tâche exécutée, 78 à jour, à chacune). Sha256 de
  `app-benchmark.apk` :
  - `main` : `9311f4c2a5221ae24f2921b56d920e4ab0a6bbb887b1f9ea125fb8a4bb4c3969` ;
  - lot 4 : `6955fea78b702a52614cc4d0f5521dae2d4645c0290c01f33be0b45095255752`.
- **Appareil et hôte** : ceux de la ligne de départ (AVD `Pixel_8`, image
  `google_apis_playstore_ps16k`, démarré en lecture seule et redémarré avant
  chaque série, ici sur le port 5560 ; Ryzen 5 5600X). Serveur de WaveFlow mis
  en pause, autres ouvriers sans build. État de l'hôte relevé toutes les
  quarante secondes pendant les séries : aucun `cargo`, aucun `rustc`, un seul
  émulateur aux 21 relevés. Charge de l'appareil sous 1,5 au départ de chaque
  série.
- **Empreintes**, identiques aux cinq séries et vérifiées par le script à
  chaque préparation : jeu `e6a61e2a537a0495`, bibliothèque
  `e4166f836ef4980f` (72 morceaux, dont 60 du jeu).
- **Commande**, depuis le dossier du côté mesuré :
  `ANDROID_SERIAL=emulator-5560 ./gradlew :benchmark:connectedBenchmarkAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.waveflow.benchmark.DemarrageBenchmark`,
  avec `androidx.benchmark.suppressErrors=EMULATOR` que pose
  `benchmark/build.gradle.kts`.
- **Séance** : de 6 h 11 à 7 h 01, cinq séries, une chauffe sur `main` puis
  `main`, lot, lot, `main`. **C'est la première séance à l'ordre
  contrebalancé** (voir « Comparer ») : le lot passe en second dans la
  paire A, en premier dans la paire B. Un premier essai, à 6 h 05, s'est
  arrêté pendant la préparation de la chauffe, avant toute mesure : le
  serveur adb de l'hôte ne répondait plus (erreur 10060 au 41ᵉ envoi).
- **Incident de préparation** : aux séries 2 et 5, les deux séries de `main`
  qui comptent, le serveur adb de l'hôte a encore lâché pendant l'envoi des
  morceaux (« failed to start daemon »). Le script a repris la préparation,
  qui a renvoyé ce qui manquait (33 morceaux en série 2, 1 en série 5) et
  retrouvé les mêmes empreintes. La chauffe et les deux séries du lot n'ont
  pas eu de reprise.
- **Archives** : `docs/design/mesures/lot-4/`, de `serie-1-chauffe-main.json`
  à `serie-5-main.json`, tels que macrobenchmark les a écrits.

`timeToInitialDisplayMs`, médiane puis P90, en millisecondes :

| Paire | `main` | Lot 4 | Écart des médianes |
|---|---|---|---|
| A (séries 2 et 3) | 2 386 / 2 793 | 2 127 / 2 427 | −10,8 % |
| B (séries 4 et 5) | 2 621 / 2 898 | 2 142 / 2 373 | −18,3 % |

Chauffe (série 1, `main`, écartée) : 2 146 / 2 438.

Ce que disent ces chiffres :

- **Ce qui est observé** : dans les deux paires, la médiane du lot est plus
  basse que celle de `main`, de 11 à 18 %, que le lot passe en second
  (paire A) ou en premier (paire B). Les deux séries du lot concordent à
  0,7 % ; celles de `main` s'écartent de 9,9 %.
- **Ce que la séance ne permet pas de dire** : que le lot 4 démarre plus vite
  que `main`. La chauffe, sur `main`, donne 2 146 ms, autant que les séries
  du lot : `main` a donc couru dans la même séance aussi vite que le lot, et
  ses deux séries plus lentes sont précisément celles dont la préparation a
  été reprise après une panne du serveur adb. Rien ne relève que cette panne
  a ralenti l'appareil ; rien ne l'écarte non plus. Et **le seuil à partir
  duquel un écart compte n'est toujours pas établi**.
- **Ce que la séance permet de dire** : rien n'y montre que le lot 4 ralentit
  le démarrage à froid. Ses deux séries sont les plus basses des quatre
  séries comptées, et aucune de ses itérations ne dépasse 2 610 ms.
- La charge de l'appareil en fin de série 4 est plus haute qu'aux autres
  (7,5, contre 2,3 à 2,8). Son effet sur les durées n'est pas déterminé par
  ces mesures. La série reste l'une des deux plus basses, ce qui n'en dit
  rien de plus : sans cette charge, elle aurait pu l'être davantage.
- **Ces chiffres ne se comparent pas à ceux du lot 0 ni de la ligne de
  départ** : autre séance, autre jour. Seules les paires de cette séance se
  lisent ensemble.

### Lot 5 : la bibliothèque, les pages album et artiste, la recherche (02/12/2026)

- **Ce qui est mesuré** : le défilement de la bibliothèque seul
  (`DefilementBibliothequeBenchmark` : 2a, les titres, puis 2b, les albums ;
  dix itérations par test et par série). Le lot 5 remplace ces deux écrans ;
  le démarrage, la file et la lecture ne sont pas repassés.
- **Code mesuré** : `main` à `d3249fa` (un worktree détaché, supprimé après la
  séance) face à la branche `feat/lot-5-bibliotheque` à `e46bb15`, avant
  son rebase sur le lot 1 (#120), qui ne touche ni à ces écrans ni au
  module `:benchmark`. Le scénario est le même des deux côtés : le lot ne
  change dans `benchmark/` que `lancerLePremierTitre`, que ce test
  n'appelle pas. Le
  commit qui ajoute cette section ne touche pas au code de l'application.
- **Builds mesurés** : la variante `benchmark` de `:app`, construite une fois
  de chaque côté avant la séance. Gradle n'a rien reconstruit pendant les
  séries (`compileBenchmarkKotlin` et `packageBenchmark` à jour aux cinq).
  Sha256 de `app-benchmark.apk` :
  - `main` : `f66005cce02873d99184377c4f277e60d3504bf277687353372910a89fd9dda7` ;
  - lot 5 : `6f5ad9a1b6dd86f26d5543fa29f53218f35521892c52d0861fc40c501e5c355c`.
- **Appareil et hôte** : ceux de la ligne de départ (AVD `Pixel_8`, image
  `google_apis_playstore_ps16k`, démarré en lecture seule et redémarré avant
  chaque série ; Ryzen 5 5600X). État de l'hôte relevé toutes les quarante
  secondes pendant les séries : aucun `cargo`, aucun `rustc`, un seul
  émulateur aux 82 relevés.
- **Empreintes**, identiques aux cinq séries et vérifiées par le script à
  chaque préparation : jeu `e6a61e2a537a0495`, bibliothèque
  `e4166f836ef4980f` (72 morceaux, dont 60 du jeu). Le serveur adb de l'hôte
  a lâché une fois pendant la préparation de la chauffe ; la préparation a
  été reprise de zéro et a rendu ces empreintes.
- **Commande**, depuis le dossier du côté mesuré :
  `ANDROID_SERIAL=emulator-5562 ./gradlew :benchmark:connectedBenchmarkAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.waveflow.benchmark.DefilementBibliothequeBenchmark`,
  avec `androidx.benchmark.suppressErrors=EMULATOR` que pose
  `benchmark/build.gradle.kts`.
- **Séance** : de 7 h 11 à 8 h 33, cinq séries, **dans l'ordre
  contrebalancé** : une chauffe sur `main`, puis `main`, lot, lot, `main`
  (voir « Comparer »). C'est la première séance contrebalancée.
- **Archives** : `docs/design/mesures/lot-5/`, de `serie-1-chauffe-main.json`
  à `serie-5-main.json`, tels que macrobenchmark les a écrits.

Chaque case donne la médiane, puis le P90. Durées en millisecondes ;
`frameCount` en images par itération. La colonne « regroupé » prend ensemble
les images (ou les itérations) des deux séries d'un même côté.

| Scénario | Métrique | `main` s. 2 | Lot s. 3 | Lot s. 4 | `main` s. 5 | `main` regroupé | Lot regroupé |
|---|---|---|---|---|---|---|---|
| 2a. Titres | `frameDurationCpuMs` | 34,5 / 53,7 | 35,2 / 62,2 | 34,3 / 58,7 | 32,8 / 52,0 | 33,6 / 52,9 | 34,7 / 60,9 |
| | `frameOverrunMs` | 29,9 / 54,2 | 31,0 / 71,9 | 28,6 / 64,4 | 23,9 / 52,7 | 26,0 / 53,5 | 30,5 / 67,2 |
| | `frameCount` | 204 / 228 | 183 / 206 | 185 / 207 | 229 / 247 | 216 / 243 | 185 / 207 |
| 2b. Albums | `frameDurationCpuMs` | 48,5 / 65,3 | 47,8 / 65,9 | 46,4 / 62,6 | 48,0 / 63,4 | 48,3 / 64,3 | 47,2 / 64,4 |
| | `frameOverrunMs` | 47,2 / 70,6 | 44,6 / 71,8 | 41,7 / 64,2 | 45,3 / 68,6 | 46,0 / 69,8 | 42,9 / 70,1 |
| | `frameCount` | 178 / 194 | 217 / 234 | 193 / 228 | 156 / 202 | 169 / 202 | 201 / 231 |

Chauffe (série 1, `main`, écartée) : titres 34,8 / 52,0 ms
(`frameDurationCpuMs`), 32,1 / 53,9 ms (`frameOverrunMs`), 192 / 213 images ;
albums 49,4 / 67,0 ms, 51,2 / 74,2 ms, 162 / 198 images.

Ce que disent ces chiffres :

- **Les albums ne bougent pas** : les médianes de `frameDurationCpuMs` des
  quatre séries tiennent entre 46,4 et 48,5 ms, celles du lot sous celles
  de `main` de 0,4 à 4,3 % ; les P90 se mêlent (62,6 à 65,9 ms). Rien n'y
  distingue le lot de `main`.
- **Les titres : les médianes se mêlent, la queue est plus lourde sur le
  lot.** Les médianes de `frameDurationCpuMs` tiennent entre 32,8 et
  35,2 ms, et la série 4 du lot passe sous la série 2 de `main`. Le P90, lui,
  est plus haut dans les deux séries du lot (58,7 et 62,2 ms) que dans les
  deux de `main` (52,0 et 53,7 ms) : +15 % en regroupant. `frameOverrunMs`
  dit la même chose, plus fort (P90 regroupé 67,2 ms contre 53,5 ms,
  +26 %). L'ordre étant contrebalancé, un effet d'ordre qui pousserait
  toujours le même côté est écarté ; ne reste qu'un effet qui chargerait le
  milieu de la séance, que rien n'indique mais que la séance ne peut pas
  exclure.
- **Ce que la séance ne permet pas de dire** : que le lot ralentit le
  défilement des titres. Deux séries par côté, et le seuil à partir duquel un
  écart compte n'est toujours pas établi (voir « Comparer »). C'est **un
  signe à suivre** : la prochaine séance qui repasse ce scénario dira s'il
  tient. Sa cause n'est pas cherchée ici.
- **`frameCount` ne se compare pas d'un côté à l'autre** : les deux écrans
  n'ont ni la même mise en page ni la même hauteur de ligne (l'en-tête de
  Sonic défile avec la liste, la grille des albums est adaptative), et les
  mêmes lancers n'y parcourent pas la même distance. Il ne se lit qu'entre
  séries d'un même côté.
- **Ces chiffres ne se comparent pas à ceux de la ligne de départ ni du
  lot 0** : autre séance, autre jour.

#### Une grande bibliothèque, après la séance

Une passe à part, après les cinq séries et hors de leurs chiffres : la
bibliothèque de la séance ne compte que 72 morceaux, et rien n'y éprouve
l'écran sur des milliers.

- **Les morceaux** : 3 000 fichiers MP3 d'une seconde, générés sur l'hôte
  depuis un même fichier, aux tags tous distincts (« Morceau 0001 » à
  « Morceau 3000 », 300 artistes, 600 albums de cinq titres), poussés dans
  `Music/grande/` de l'émulateur puis scannés un par un (`scan_file`, 53 min
  pour les 3 000). Le MediaStore tient alors 3 072 morceaux, 660 albums.
  Aucun n'est versionné.
- **La passe** : l'application lancée à froid (`force-stop`), puis 30 lancers
  vers le bas sur les titres, retour en haut, 30 lancers sur la grille des
  albums, puis `dumpsys meminfo app.waveflow`. Une fois avec l'APK
  `benchmark` du lot, une fois avec celui de `main`, sur le même démarrage
  de l'émulateur ; et une fois avec le lot sur les 72 morceaux, avant de
  pousser les autres, pour référence.
- **Ce qui s'est vu** : l'accueil du lot affiche « 3072 titres » 9 s après
  le lancement. Les deux côtés défilent les titres jusque vers le
  1 800ᵉ–1 900ᵉ et la grille jusqu'à sa fin, sans erreur ni blocage.
- **La remise en état** : l'émulateur, démarré en lecture seule, oublie les
  fichiers à l'arrêt. Redémarré, il rend de nouveau l'empreinte
  `e4166f836ef4980f` (72 morceaux) à la préparation.

Mémoire après la passe, PSS en kilo-octets (un relevé chacun) :

| Relevé | Tas Java | Tas natif | Code | Total |
|---|---|---|---|---|
| Lot 5, 72 morceaux | 13 152 | 42 900 | 1 488 | 74 226 |
| Lot 5, 3 072 morceaux | 17 780 | 60 392 | 1 660 | 94 763 |
| `main`, 3 072 morceaux | 18 272 | 64 016 | 33 444 | 133 769 |

- **De 72 à 3 072 morceaux**, le lot prend 4,6 Mo de tas Java et 17,5 Mo de
  tas natif. Un relevé unique ne dit rien d'une fuite.
- **Face à `main`**, les tas Java et natif du lot sont un peu plus bas
  (78 172 Ko contre 82 288 Ko, −5 %). Le total ne se compare pas : l'écart
  vient presque entier du code (33 444 Ko contre 1 660 Ko), et l'APK de
  `main` venait d'être installé alors que celui du lot l'était depuis une
  heure, et lancé plusieurs fois depuis. L'état de compilation des deux
  n'est pas relevé : c'est la cause la plus probable de l'écart, non
  vérifiée.
- **Un relevé par côté, non répété** : un ordre de grandeur, pas une mesure.

### Lot 2 : la coquille, le dock, le rail et le panneau de lecture (nuit du 03 au 04/12/2026)

- **Ce qui est mesuré** : le démarrage à froid
  (`DemarrageBenchmark.demarrageAFroid`) et la lecture sur le mini-lecteur
  (`LectureBenchmark.lectureSurLeMiniLecteur`), dix itérations par test et
  par série. Le lot 2 change ce qui entoure toutes les pages : la barre du
  bas devient le dock, le mini-lecteur change. Les défilements, la file et la
  lecture sur Now Playing ne sont pas repassés.
- **Code mesuré** : `main` à `7d8162e` (un worktree détaché, supprimé après
  la séance) face à la branche `feat/lot-2-coquille` à `4d3eb2a`. Le module
  `:benchmark` est le même des deux côtés : le lot n'y touche pas. Le commit
  qui ajoute cette section ne touche pas au code de l'application.
- **Builds mesurés** : la variante `benchmark` de `:app`, construite une fois
  de chaque côté avant la séance. Gradle n'a rien reconstruit pendant les
  séries (une tâche exécutée, 78 à jour, à chacune ; `compileBenchmarkKotlin`
  et `packageBenchmark` à jour aux cinq). Sha256 de `app-benchmark.apk`,
  identiques avant et après la séance :
  - `main` : `4bd59767e6c89d7551e43c145961a392004faed9f98b8c98fdab4434e2fb41c1` ;
  - lot 2 : `5063c5b1e03ccbea1fbe8ebaaaa9daf934b92c52103e243626daef1881ae95da`.
- **Appareil et hôte** : ceux de la ligne de départ (AVD `Pixel_8`, image
  `google_apis_playstore_ps16k`, démarré en lecture seule et redémarré avant
  chaque série, ici sur le port 5556 ; Ryzen 5 5600X). Serveur de WaveFlow mis
  en pause, autres ouvriers sans build. État de l'hôte relevé toutes les
  quarante secondes pendant les séries : aucun `cargo`, aucun `rustc`, un seul
  émulateur aux 49 relevés. Charge de l'appareil sous 1,5 au départ de chaque
  série.
- **Empreintes**, identiques aux cinq séries et vérifiées par le script à
  chaque préparation : jeu `e6a61e2a537a0495`, bibliothèque
  `e4166f836ef4980f` (72 morceaux, dont 60 du jeu).
- **Incident de préparation** : aux séries 4 (lot) et 5 (`main`), le serveur
  adb de l'hôte a lâché pendant l'envoi des morceaux. Le script a repris la
  préparation, qui a renvoyé ce qui manquait (2 morceaux en série 4, 10 en
  série 5) et retrouvé les mêmes empreintes. Les séries 1 à 3 n'ont pas eu de
  reprise.
- **Commande**, depuis le dossier du côté mesuré :
  `ANDROID_SERIAL=emulator-5556 ./gradlew :benchmark:connectedBenchmarkAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.waveflow.benchmark.DemarrageBenchmark,app.waveflow.benchmark.LectureBenchmark#lectureSurLeMiniLecteur`,
  avec `androidx.benchmark.suppressErrors=EMULATOR` que pose
  `benchmark/build.gradle.kts`.
- **Séance** : de 1 h 00 à 2 h 13, cinq séries, **dans l'ordre
  contrebalancé** : une chauffe sur `main`, puis `main`, lot, lot, `main`
  (voir « Comparer »). Les deux tests réussis à chaque série.
- **Archives** : `docs/design/mesures/lot-2/`, de `serie-1-chauffe-main.json`
  à `serie-5-main.json`, tels que macrobenchmark les a écrits.

Chaque case donne la médiane, puis le P90. Durées en millisecondes ;
`frameCount` en images par itération. La colonne « regroupé » prend ensemble
les images (ou les itérations) des deux séries d'un même côté.

| Scénario | Métrique | `main` s. 2 | Lot s. 3 | Lot s. 4 | `main` s. 5 | `main` regroupé | Lot regroupé |
|---|---|---|---|---|---|---|---|
| 1. Démarrage à froid | `timeToInitialDisplayMs` | 2 585 / 2 915 | 2 361 / 2 618 | 2 961 / 3 348 | 2 777 / 3 051 | 2 740 / 3 041 | 2 639 / 3 288 |
| 4a. Lecture, mini-lecteur | `frameDurationCpuMs` | 48,6 / 63,8 | 23,2 / 29,4 | 28,2 / 44,8 | 49,1 / 65,6 | 48,8 / 64,8 | 25,3 / 38,2 |
| | `frameOverrunMs` | 46,9 / 71,8 | 9,7 / 16,0 | 14,7 / 35,3 | 49,5 / 72,7 | 47,8 / 72,3 | 11,6 / 27,9 |
| | `frameCount` | 352 / 370 | 19 / 19 | 19 / 20 | 342 / 363 | 344 / 370 | 19 / 20 |

Chauffe (série 1, `main`, écartée) : démarrage 2 548 / 3 036 ms ; lecture
47,0 / 59,3 ms (`frameDurationCpuMs`), 41,6 / 61,3 ms (`frameOverrunMs`),
378 / 391 images.

Ce que disent ces chiffres :

- **La lecture sur le mini-lecteur dessine dix-huit fois moins d'images** :
  19 par itération de 10 s sur le lot, aux deux séries, contre 342 à 352 sur
  `main`. La cause est dans le code, pas dans la séance : le mini-lecteur du
  lot suit la position aux tics du contrôleur, un toutes les 500 ms
  (`Media3PlaybackController.POSITION_POLL_MS`), soit 20 en 10 s, et ne
  glisse pas entre eux (`playbackProgress`, voir `MiniPlayer.kt`). Celui de
  `main` faisait glisser sa progression et onduler sa ligne à chaque image
  (`rememberGlidingProgress`, `ProgressLine`). L'écart ne dépend ni de
  l'ordre ni de la dérive entre séries : les deux séries de chaque côté
  concordent sur ce compte.
- **Chaque image coûte aussi moins** : médiane de `frameDurationCpuMs`
  regroupée 25,3 ms contre 48,8 ms, et des dépassements d'échéance moins
  grands, mais toujours là (`frameOverrunMs` 11,6 ms contre 47,8 ms : la
  moitié des images manque encore son échéance d'au moins autant). Ces
  durées ne portent pas sur le même travail : sur `main`, des images
  d'animation ; sur le lot, un redessin par tic. Elles ne disent pas qu'une même image se dessine
  deux fois plus vite. Les deux séries du lot s'écartent l'une de l'autre
  (23,2 et 28,2 ms) plus que celles de `main` (48,6 et 49,1 ms), sur 188 et
  190 images seulement.
- **Le démarrage à froid : rien de conclu.** Le lot passe sous `main` dans
  la paire A (−8,7 %) et au-dessus dans la paire B (+6,7 %) ; regroupé, sa
  médiane est plus basse de 3,7 % et son P90 plus haut de 8,1 %. Les deux
  séries du lot s'écartent de 25 % l'une de l'autre, celles de `main` de
  7,4 %. Les deux séries les plus lentes de chaque côté, 4 et 5, sont
  celles dont la préparation a été reprise après une panne du serveur adb ;
  au lot 4 aussi, les deux séries reprises étaient les deux plus lentes de
  la séance.
  Rien ne relève que la panne ralentit l'appareil, rien ne l'écarte, et
  **le seuil à partir duquel un écart compte n'est toujours pas établi**.
- **Ce que la séance permet de dire** : pendant la lecture, le mini-lecteur
  ne redessine plus l'écran qu'aux tics de position. Sur le démarrage,
  elle ne dit ni que le lot le ralentit, ni qu'il ne le ralentit pas.
- **Ces chiffres ne se comparent pas à ceux des autres séances** : autre
  jour, autre charge. Seules les paires de cette séance se lisent ensemble.

### Lot 6 : la liste et la page d'une playlist (soir du 05/12/2026)

- **Ce qui est mesuré** : le défilement d'une playlist seul
  (`DefilementPlaylistBenchmark.defilementDUnePlaylist`, scénario 5 ; dix
  itérations par série). Le lot 6 remplace la page d'une playlist ; le
  démarrage, les autres défilements et la lecture ne sont pas repassés.
- **Un scénario nouveau** : le scénario 5 vient avec le lot, et `main` ne
  l'a pas. Il a tourné sur `main` par une copie de
  `DefilementPlaylistBenchmark.kt` posée sans commit dans le worktree de
  `main`, puis supprimée avec lui. Ses gestes ne passent que par ce que les
  deux côtés ont en commun (la liste des titres, son menu, la feuille
  d'ajout, la vue des playlists), et le module `:benchmark` est le même des
  deux côtés.
- **Code mesuré** : `main` à `84c70ab` (un worktree détaché, supprimé après
  la séance) face à la branche `feat/lot-6-playlists` à `f212b57` pour
  l'application. Le scénario mesuré est celui de `330a3a3`, qui ne touche
  qu'à `benchmark/`. Le commit qui ajoute cette section ne touche pas au code
  de l'application.
- **Builds mesurés** : la variante `benchmark` de `:app`, construite une fois
  de chaque côté avant la séance. Gradle n'a rien reconstruit pendant les
  séries (`compileBenchmarkKotlin` et `packageBenchmark` de `:app` à jour aux
  cinq). Sha256 de `app-benchmark.apk`, identiques avant et après la séance :
  - `main` : `6890ba7b03b9797740d71875fb534941a757a7c666ac2abd494661137ead2e6d` ;
  - lot 6 : `2b4afd21c32f9d53e87171b688c18e84233cb24548c356661b4ebc711e5c9ed3`.

  Sha256 de l'APK de test (`benchmark-benchmark.apk`) des séries 2 à 5,
  le même des deux côtés :
  `0fa76a64c03f9160f9601e52745bf76bab9764f0f9359000ec6498b000b989b7`.
- **Le scénario a changé pendant la séance** : la chauffe a tourné sur le
  scénario d'avant `330a3a3`, les séries 2 à 5 sur le scénario corrigé. Le
  premier essai de la série 2 est tombé dans le remplissage de la playlist,
  avant toute image mesurée : la liste des titres se recompose quand la
  feuille d'ajout se ferme, et le filtre lisait la description d'un nœud
  périmé (`StaleObjectException`). Le remplissage relit désormais la liste et
  retrouve chaque menu par sa description au moment de le toucher. La mesure
  elle-même (`ouvrirLaPlaylist` et les lancers) n'a pas changé ; la chauffe
  n'entre dans aucun chiffre comparé.
- **La playlist mesurée ne comptait probablement pas toute la bibliothèque.**
  Le remplissage de cette séance n'exigeait que 60 titres, et ses glissements
  lâchaient la liste en pleine vitesse. Le lendemain, sur le même AVD aux
  mêmes empreintes, le remplissage avec le contrôle d'égalité n'a ajouté que
  71 titres sur 72. Les 72 titres de l'appareil sont pourtant distincts
  (relevés par `content query`) : la liste, lancée sur son élan, a laissé
  passer une ligne. Ce qui est connu : les deux côtés passaient par le même
  remplissage, sur le même écran des titres, et la mesure lance la liste de
  la même façon. Ce qui ne l'est pas : le nombre exact de titres de chaque
  série, probablement 71 sur 72, peut-être différent d'une série ou d'un
  côté à l'autre ; et l'effet de cet écart sur les chiffres, que rien ne
  mesure. Avec les glissements sans élan, le lendemain et sur le même AVD,
  le remplissage a ajouté les 72 titres : le contrôle d'égalité est passé,
  et la page de la playlist affichait « 72 titres », 72 titres distincts
  relevés ligne à ligne, les mêmes que ceux du MediaStore. La séance est
  gardée telle quelle et n'est pas refaite : c'est la décision du
  mainteneur, prise le 06/12 en connaissance de cet écart.
- **Appareil et hôte** : ceux de la ligne de départ (AVD `Pixel_8`, image
  `google_apis_playstore_ps16k`, démarré en lecture seule et redémarré avant
  chaque série, ici sur le port 5556 ; Ryzen 5 5600X). Serveur de WaveFlow mis
  en pause, autres ouvriers sans build. État de l'hôte relevé toutes les
  quarante secondes de 20 h 17 à 23 h 35 : aucun `cargo`, aucun `rustc`,
  jamais plus d'un émulateur aux 289 relevés. Au repos, avant la séance, le
  processeur de l'hôte tenait 40 à 55 % : un processus `UninstallMonitor`
  prenait un cœur entier. Il l'a pris pendant la chauffe, puis a presque
  cessé vers 21 h 02 (3 à 5 % d'un cœur dans les séries 2 à 5). Charge
  médiane de l'hôte pendant les mesures : 37 % à la chauffe, puis 33, 34, 34
  et 31 % ; mémoire libre 6,5 à 6,9 Go à la chauffe, 9,5 à 10,6 Go ensuite.
  Les quatre séries comparées ont tourné sur un hôte dans le même état.
- **Musique** : le dossier `C:/Users/probu/Music/Music/SpotifyMP3` de l'hôte,
  passé à `preparer-avd.sh`.
- **Empreintes**, identiques aux cinq séries et vérifiées par le script à
  chaque préparation : jeu `e6a61e2a537a0495`, bibliothèque
  `e4166f836ef4980f` (72 morceaux, dont 60 du jeu).
- **Incident de démarrage** : au premier essai de la série 2, l'émulateur n'a
  pas été relancé. `emu.sh stop` envoie `adb emu kill`, qui rend la main
  avant que l'émulateur soit sorti ; `emu.sh start`, appelé aussitôt, a
  encore vu son numéro de série dans `adb devices` et n'a rien lancé, et la
  préparation a attendu un appareil absent. Le script de la séance attend
  depuis que le numéro de série ait quitté `adb devices` et qu'aucun `qemu`
  ne tourne, puis exige `sys.boot_completed`. Aucune mesure n'avait commencé.
- **Commande**, depuis le dossier du côté mesuré :
  `ANDROID_SERIAL=emulator-5556 ./gradlew :benchmark:connectedBenchmarkAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.waveflow.benchmark.DefilementPlaylistBenchmark`,
  avec `androidx.benchmark.suppressErrors=EMULATOR` que pose
  `benchmark/build.gradle.kts`.
- **Séance** : chauffe de 20 h 29 à 20 h 40, puis, après les deux incidents,
  les séries comptées de 22 h 29 à 23 h 35 ; cinq séries, **dans l'ordre
  contrebalancé** : une chauffe sur `main`, puis `main`, lot, lot, `main`
  (voir « Comparer »). Le test a réussi à chaque série comptée.
- **Archives** : `docs/design/mesures/lot-6/`, de `serie-1-chauffe-main.json`
  à `serie-5-main.json`, tels que macrobenchmark les a écrits.

Chaque case donne la médiane, puis le P90. Durées en millisecondes ;
`frameCount` en images par itération. La colonne « regroupé » prend ensemble
les images (ou les itérations) des deux séries d'un même côté.

| Scénario | Métrique | `main` s. 2 | Lot s. 3 | Lot s. 4 | `main` s. 5 | `main` regroupé | Lot regroupé |
|---|---|---|---|---|---|---|---|
| 5. Playlist | `frameDurationCpuMs` | 48,4 / 75,6 | 48,8 / 83,9 | 48,1 / 74,6 | 48,4 / 69,9 | 48,4 / 72,6 | 48,5 / 79,4 |
| | `frameOverrunMs` | 45,8 / 87,5 | 48,3 / 97,1 | 45,5 / 88,1 | 46,1 / 80,0 | 45,9 / 82,3 | 47,0 / 93,1 |
| | `frameCount` | 147,5 / 184,0 | 146,5 / 157,3 | 155,5 / 174,6 | 172,5 / 184,1 | 160,0 / 184,0 | 150,5 / 169,5 |

Images mesurées : 1 486, 1 473, 1 567 et 1 673 par série ; 3 159 pour `main`
regroupé, 3 040 pour le lot.

Chauffe (série 1, `main`, écartée, ancien remplissage) : 50,3 / 89,4 ms
(`frameDurationCpuMs`), 51,1 / 103,3 ms (`frameOverrunMs`), 138 / 161,3
images, sur 1 333 images.

Ce que disent ces chiffres :

- **Les médianes ne bougent pas** : celles de `frameDurationCpuMs` tiennent
  entre 48,1 et 48,8 ms aux quatre séries, et les deux côtés regroupés à
  0,1 ms l'un de l'autre.
- **La queue est plus lourde sur le lot une fois regroupée, par une seule
  série.** Le P90 regroupé de `frameDurationCpuMs` est de 79,4 ms sur le lot
  contre 72,6 ms sur `main` (+9,4 %), celui de `frameOverrunMs` de 93,1 ms
  contre 82,3 ms (+13 %). L'écart tient presque entier à la série 3 : la
  série 4 du lot (74,6 ms) passe sous la série 2 de `main` (75,6 ms). C'est
  le motif qu'a laissé le lot 5 sur les titres : médianes mêlées, queue plus
  lourde au milieu de la séance.
- **La séance dérive** : le P90 de `frameDurationCpuMs` baisse d'un bout à
  l'autre de chaque côté (75,6 puis 69,9 ms sur `main`, −7,5 % ; 83,9 puis
  74,6 ms sur le lot, −11 %), et `frameCount` monte de chaque côté, lu
  d'une série du côté à l'autre (147,5 puis 172,5 sur `main` ; 146,5 puis
  155,5 sur le lot). L'ordre contrebalancé répartit cette dérive
  entre les deux côtés ; il n'efface pas un effet qui chargerait le milieu
  de la séance, que rien n'indique ici et que la séance ne peut pas exclure.
- **Ce que la séance ne permet pas de dire** : que le lot ralentit le
  défilement d'une playlist. Deux séries par côté, et le seuil à partir
  duquel un écart compte n'est toujours pas établi (voir « Comparer »).
  C'est **un signe à suivre**, avec celui du lot 5 ; sa cause n'est pas
  cherchée ici.
- **`frameCount` ne se compare pas d'un côté à l'autre** : il dépend de la
  mise en page de la page, que le lot change. Il ne se lit qu'entre séries
  d'un même côté.
- **Ces chiffres ne se comparent pas à ceux des autres séances** : autre
  jour, autre charge, et le scénario 5 n'a pas d'autre séance.

### Lot 3 : Now Playing, la file, les paroles et le panneau de lecture (05/12/2026)

- **Ce qui est mesuré** : le défilement de la file
  (`DefilementFileBenchmark.defilementDeLaFile`) et la lecture sur Now
  Playing (`LectureBenchmark.lectureSurNowPlaying`), dix itérations par test
  et par série. Le lot 3 refait le lecteur plein écran et la file ; le
  démarrage, les défilements de la bibliothèque et le mini-lecteur ne sont
  pas repassés. Now Playing s'ouvre depuis le mini-lecteur du dock des deux
  côtés, `main` ayant déjà le dock du lot 2.
- **Code mesuré** : `main` à `84c70ab` (un worktree détaché, supprimé après
  la séance) face à la branche `feat/lot-3-lecture` à `6aee8a7`, avant
  ses rebases sur le lot 6 (#134) puis sur le lot 7 (#133). Ni l'un ni
  l'autre ne touche à ces écrans ou aux parcours mesurés : le lot 6
  n'ajoute au module `:benchmark` que `DefilementPlaylistBenchmark.kt`, et
  le lot 7 n'y touche pas. Le commit qui ajoute cette section ne touche pas
  au code de l'application.
- **Le module `:benchmark` n'est pas le même des deux côtés** : le lot change
  `ouvrirLaFile` dans `Parcours.kt`. L'en-tête de la file s'y reconnaît dans
  ses deux versions (« FILE D'ATTENTE » ou « File d'attente »). La liste ne
  s'y reconnaît pas de la même façon :
  - `main` la repère à ses boutons « Retirer … », que les lignes du lot n'ont
    plus (le retrait y est une action du lecteur d'écran, qu'UiAutomator ne
    voit pas) ;
  - le lot la repère à son identifiant, `file-d-attente`, que `QueueScreen`
    expose (`testTagsAsResourceId`).

  Les lancers et les attentes sont les mêmes. Ce que la liste contient ne
  l'est pas : la file du lot est en trois parties (ce qui est passé, le
  morceau en cours, la suite), celle de `main` d'un seul tenant.
- **Builds mesurés** : la variante `benchmark` de `:app`, construite une fois
  de chaque côté avant la séance. Gradle n'a rien reconstruit pendant les
  séries (une tâche exécutée, 78 à jour, à chacune). Sha256 de
  `app-benchmark.apk`, identiques avant et après la séance :
  - `main` : `d9e471d066151708b393d0b548c55fae18c14749e49fbc8d6a7370628a40b03c` ;
  - lot 3 : `696c2ed5e2bd9cf84b6ce48daac57e4b0b56cc3bfa8323fd11adec0644b448bd`.
- **Appareil et hôte** : ceux de la ligne de départ (AVD `Pixel_8`, image
  `google_apis_playstore_ps16k`, démarré en lecture seule et redémarré avant
  chaque série, ici sur le port 5558 ; Ryzen 5 5600X). Serveur de WaveFlow
  mis en pause, autres ouvriers sans build. État de l'hôte relevé toutes les
  quarante secondes de 14 h 18 à 16 h 08 (164 relevés) : aucun `cargo`, aucun
  `rustc`, un seul émulateur pendant les mesures (deux relevés en comptent
  deux, au redémarrage entre deux séries), et pour seuls `java` de Gradle
  ceux de la séance. Charge de l'appareil entre 1,25 et 1,47 au départ de
  chaque série.
- **Empreintes**, identiques aux cinq séries et vérifiées par le script à
  chaque préparation : jeu `e6a61e2a537a0495`, bibliothèque
  `e4166f836ef4980f` (72 morceaux, dont 60 du jeu).
- **Incident de préparation** : au premier départ de la série 2 (`main`), le
  serveur adb de l'hôte a lâché pendant l'envoi des morceaux, au septième.
  Rien n'était mesuré : la série a été reprise en entier, l'émulateur
  redémarré. Les autres séries n'ont pas eu de reprise.
- **Commande**, depuis le dossier du côté mesuré :
  `ANDROID_SERIAL=emulator-5558 ./gradlew :benchmark:connectedBenchmarkAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.waveflow.benchmark.DefilementFileBenchmark,app.waveflow.benchmark.LectureBenchmark#lectureSurNowPlaying`,
  avec `androidx.benchmark.suppressErrors=EMULATOR` que pose
  `benchmark/build.gradle.kts`.
- **Séance** : de 14 h 18 à 16 h 08, cinq séries, **dans l'ordre
  contrebalancé** : une chauffe sur `main`, puis `main`, lot, lot, `main`
  (voir « Comparer »). Les deux tests réussis à chaque série.
- **Archives** : `docs/design/mesures/lot-3/`, de `serie-1-chauffe-main.json`
  à `serie-5-main.json`, tels que macrobenchmark les a écrits.

Chaque case donne la médiane, puis le P90. Durées en millisecondes ;
`frameCount` en images par itération. La colonne « regroupé » prend ensemble
les images (ou les itérations) des deux séries d'un même côté.

| Scénario | Métrique | `main` s. 2 | Lot s. 3 | Lot s. 4 | `main` s. 5 | `main` regroupé | Lot regroupé |
|---|---|---|---|---|---|---|---|
| 3. Défilement de la file | `frameDurationCpuMs` | 49,9 / 81,4 | 48,5 / 91,1 | 48,3 / 95,9 | 56,1 / 97,4 | 52,1 / 88,5 | 48,5 / 92,5 |
| | `frameOverrunMs` | 50,3 / 98,0 | 48,7 / 115,1 | 46,0 / 123,6 | 56,3 / 127,5 | 53,3 / 110,0 | 47,1 / 118,2 |
| | `frameCount` | 130,5 / 150,7 | 127,5 / 156,4 | 122 / 157,4 | 104 / 122,3 | 111 / 146,4 | 124 / 156,4 |
| 4b. Lecture, Now Playing | `frameDurationCpuMs` | 49,3 / 66,4 | 37,5 / 55,6 | 39,3 / 66,7 | 55,1 / 77,0 | 51,5 / 71,3 | 38,1 / 59,3 |
| | `frameOverrunMs` | 50,8 / 75,5 | 24,6 / 44,5 | 26,6 / 54,0 | 55,4 / 88,3 | 53,7 / 80,5 | 25,7 / 49,5 |
| | `frameCount` | 334,5 / 345,4 | 19 / 20,1 | 18,5 / 20,0 | 286 / 299,5 | 301,5 / 345,0 | 19 / 20,0 |

Chauffe (série 1, `main`, écartée) : file 45,8 / 65,7 ms
(`frameDurationCpuMs`), 40,9 / 76,3 ms (`frameOverrunMs`), 161,5 / 180,3
images ; Now Playing 47,4 / 63,6 ms, 45,5 / 72,0 ms, 351 / 359,4 images.

Ce que disent ces chiffres :

- **La lecture sur Now Playing dessine quinze à dix-huit fois moins
  d'images** : 19 par itération de 10 s sur le lot, aux deux séries, contre
  286 à 335 sur `main`. La cause est dans le code, la même qu'au
  mini-lecteur du lot 2 : le sillage du lot suit la position aux tics du
  contrôleur, un toutes les 500 ms, et ne glisse pas entre eux (voir
  `Sillage.kt`) ; la barre de position de `main` glissait à chaque image
  (`rememberGlidingProgress`, `PlayerSeekBar`). Les deux séries de chaque
  côté concordent sur ce compte.
- **Ce que l'utilisateur voit** : pendant l'écoute, la tête du sillage
  avance **par crans de 500 ms** au lieu de glisser, deux sauts par seconde.
  La courte onde derrière la tête la suit d'un même saut, sans onduler
  entre deux. Sur `main`, la barre glissait de façon continue et la ligne
  ondulait. C'est un choix du lot (moins de travail
  pour l'appareil pendant l'écoute), pas un effet de la séance ; il se voit.
  L'utilisateur l'a accepté le 05/12/2026 : le sillage garde ses crans de
  500 ms.
- **Chaque image y coûte aussi moins** : médiane de `frameDurationCpuMs`
  regroupée 38,1 ms contre 51,5 ms, dépassements d'échéance 25,7 ms contre
  53,7 ms, plus bas dans les deux paires. Comme au lot 2, ces durées ne
  portent pas sur le même travail (un redessin par tic d'un côté, des images
  d'animation de l'autre) et ne disent pas qu'une même image se dessine plus
  vite. Les dépassements restent : la moitié des images du lot manque son
  échéance d'au moins 25 ms.
- **Le défilement de la file : rien de conclu.** La médiane du lot est plus
  basse dans les deux paires (−2,8 % dans la paire A, −13,9 % dans la paire
  B), son P90 plus haut dans la paire A (+11,9 %) et à peine plus bas dans la
  paire B (−1,5 %) ; regroupé, médiane plus basse de 6,9 %, P90 plus haut de
  4,5 %. Les deux séries du lot concordent (48,5 et 48,3 ms), celles de `main`
  non (49,9 et 56,1 ms) : la paire B porte la dérive de `main`. Les deux
  côtés ne défilent pas non plus la même liste (voir plus haut), et
  `frameCount` en dépend : il varie de 104 à 130,5 sur `main` entre ses deux
  séries.
- **La séance a dérivé** : `main` est plus lent en série 5 qu'en série 2 sur
  les deux scénarios (médiane de `frameDurationCpuMs` +12,4 % sur la file,
  +11,8 % sur Now Playing). Le relevé de l'hôte n'y montre rien d'autre que
  la séance. L'ordre contrebalancé répartit cette dérive entre les deux
  côtés ; il ne la fait pas disparaître des paires.
- **Ce que la séance permet de dire** : pendant la lecture, Now Playing ne
  redessine plus l'écran qu'aux tics de position. Sur le défilement de la
  file, elle ne dit ni que le lot l'alourdit, ni qu'il l'allège, et **le
  seuil à partir duquel un écart compte n'est toujours pas établi**.
- **Ces chiffres ne se comparent pas à ceux des autres séances** : autre
  jour, autre charge. Seules les paires de cette séance se lisent ensemble.
