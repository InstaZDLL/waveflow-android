# Mesures de l'intégration de Sonic Editorial

Les chiffres du module `:benchmark`, lot par lot. Le lot M y écrit la ligne de
départ : la production **avant** tout changement d'écran. Chaque lot qui touche
un écran y ajoute sa ligne, mesurée dans la même séance qu'une nouvelle ligne
de départ (voir « Comparer »). Le plan est
`docs/design/integration-sonic-editorial.md` (section 3, lot M ; section 4
pour la stratégie de validation).

## Ce qui est mesuré

Quatre scénarios, chacun en `CompilationMode.Partial()` et dix itérations. Le
code des scénarios est dans `benchmark/src/main/java/app/waveflow/benchmark/`.

| Scénario | Test | Ce que fait l'itération | Métriques |
|---|---|---|---|
| 1. Démarrage à froid | `DemarrageBenchmark.demarrageAFroid` | lance l'activité jusqu'à l'accueil, compteurs affichés | `timeToInitialDisplayMs` |
| 2a. Défilement des titres | `DefilementBibliothequeBenchmark.defilementDesTitres` | deux lancers vers le bas, deux vers le haut | `frameDurationCpuMs`, `frameOverrunMs`, `frameCount` |
| 2b. Défilement des albums | `DefilementBibliothequeBenchmark.defilementDesAlbums` | les mêmes lancers sur la grille | idem |
| 3. Défilement de la file | `DefilementFileBenchmark.defilementDeLaFile` | les mêmes lancers sur la file de toute la bibliothèque, lecture en pause | idem |
| 4a. Lecture, mini-lecteur | `LectureBenchmark.lectureSurLeMiniLecteur` | 10 s de lecture sur la liste des titres, sans toucher l'écran | idem ; `frameCount` compte autant que la durée |
| 4b. Lecture, Now Playing | `LectureBenchmark.lectureSurNowPlaying` | 10 s de lecture, le lecteur déplié, sans toucher l'écran | idem |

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
