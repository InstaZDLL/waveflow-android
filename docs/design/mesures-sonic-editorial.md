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
  permission audio par `pm grant`). Aucun historique d'écoute ; l'accueil ne
  dépend donc pas de ce qu'un autre scénario a joué. Le démarrage fait un
  premier lancement hors mesure, qui crée la base et les préférences.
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

1. Aucun build Gradle en cours, aucun autre émulateur. Démarrer l'AVD
   (`Pixel_8`, en lecture seule si possible : `-read-only`).
2. Préparer la bibliothèque, après **chaque** démarrage de l'émulateur :

   ```bash
   benchmark/scripts/preparer-avd.sh <dossier de musique>
   ```

   Le script prend les 60 premiers `.mp3` du dossier par ordre de nom, les
   pousse sous un nom neutre et les scanne un par un. Il **coupe le Wi-Fi et
   les données** de l'appareil (les services Google de l'image, réveillés au
   fil de la séance, le faisaient swapper), puis attend qu'il soit calme. Il
   imprime deux **empreintes**, à recopier avec les mesures : celle du jeu, et
   celle de toute la musique de l'appareil, que l'application liste en entier
   (une image d'AVD peut déjà porter des morceaux). Deux séances ne se
   comparent qu'avec les deux mêmes. Pour que le script s'arrête quand l'une
   diffère de celles de la ligne de départ :

   ```bash
   WAVEFLOW_BENCH_JEU_ATTENDU=e6a61e2a537a0495 \
   WAVEFLOW_BENCH_BIBLIOTHEQUE_ATTENDUE=0058d44d5b8db8e9 \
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
   pas** ; la mesure, ce sont les séries 2 et 3. Elles doivent concorder
   (à la ligne de départ, leurs médianes de durée restent à 15 % l'une de
   l'autre) ; sinon, la séance ne fait pas de point de comparaison et se
   refait, ou le scénario qui diverge se corrige avant de servir.

Les traces Perfetto se rapatrient dans le même dossier. Depuis un worktree au
chemin long, leur nom dépasse les 260 caractères de Windows et le rapatriement
échoue (« Not a directory ») : le JSON arrive quand même, seules les traces
manquent.

## Comparer

**Tous les chiffres sont pris avec
`androidx.benchmark.suppressErrors=EMULATOR`** : sur un émulateur, que
macrobenchmark refuse sans cet argument. L'émulateur rend en logiciel sur un
processeur partagé avec l'hôte ; ses chiffres **ne se comparent qu'au sein
d'une même séance** — même AVD, même machine, même charge, même jeu de
morceaux. Un lot se mesure donc avec, dans la même séance, une nouvelle ligne
de départ prise sur `main`. On compare des médianes, jamais un chiffre absolu.
`frameDurationCpuMs` y est plus stable que `frameOverrunMs`. Un appareil réel,
s'il y en a un un jour, donne les chiffres qui priment.

## Les mesures

### Ligne de départ (lot M, 30/11/2026)

- **Code mesuré** : `main` à `a2c85d7`, la production avant Sonic Editorial.
  La branche du lot M n'y ajoute que le module `:benchmark` et le type de
  build `benchmark` ; le code de l'application est celui de `main`.
- **Appareil** : AVD `Pixel_8`, API 37.1, image
  `google_apis_playstore_ps16k` x86_64, 4 Go de mémoire, 4 cœurs, démarré en
  lecture seule et redémarré avant chaque série. Hôte : Ryzen 5 5600X, 32 Go,
  sous Windows, sans aucun build pendant la séance (état relevé chaque minute :
  aucun `cargo`, aucun `rustc`, aucun autre émulateur ; seul le Gradle de la
  série elle-même).
- **Bibliothèque** : **72 morceaux, dont 60 du jeu.** Les 12 autres sont déjà
  dans l'image de l'AVD ; l'application les liste avec le jeu. Empreinte du
  jeu `e6a61e2a537a0495`, empreinte de la bibliothèque `0058d44d5b8db8e9`,
  identiques aux trois séries.
- **Pris avec `androidx.benchmark.suppressErrors=EMULATOR`.**
- **Séance** : trois séries de suite, de 11 h 03 à 12 h 46, les six tests
  réussis à chaque série. **La ligne de départ, ce sont les séries 2 et 3** ;
  la série 1 est écartée (voir plus bas).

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
- **Ce que la ligne permet de voir** : un lot ne se distingue de `main` que
  si l'écart dépasse celui des séries 2 et 3 d'une même séance, soit ici
  15 % sur une médiane de durée et 23 % sur `frameOverrunMs` ou
  `frameCount`.
- **La lecture dessine même quand rien ne bouge à l'écran** : 4a et 4b
  rendent 140 à 160 images en 10 s, avec un temps CPU par image de 103 à
  127 ms, plus haut que celui des défilements.
- Sur l'émulateur, presque chaque image dépasse son échéance
  (`frameOverrunMs` positif dès la médiane) : le rendu logiciel le veut, et
  seule la comparaison entre médianes a un sens.

**Règle de comparaison** : une mesure d'un lot suivant ne se compare à cette
ligne que si les deux empreintes sont les mêmes, jeu `e6a61e2a537a0495` et
bibliothèque `0058d44d5b8db8e9`. Avec une autre bibliothèque, ou un autre
nombre de morceaux, les chiffres ne disent plus la même chose ; il faut une
nouvelle ligne de départ sur `main` dans la même séance.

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

**La cause, d'après les relevés, sans certitude** : l'activité des
applications Google de l'image, qui varie d'un démarrage à l'autre malgré le
réseau coupé.

| Relevé (logcat des six tests) | Série 1 | Série 2 | Série 3 |
|---|---|---|---|
| Lignes de `com.google.android.gms` | 8 120 | 8 759 | 14 696 |
| Lignes du Play Store (`vending`, `Finsky`) | 7 | 52 | 63 |
| Processus tués par `lowmemorykiller` | 0 | 18 | 0 |
| Charge de l'appareil en fin de série | 3,0 | 6,0 | 5,7 |

En série 1, le Play Store ne fait que planifier ses tâches. En série 2, son
processus se charge pendant les mesures, et le manque de mémoire fait tuer
dix-huit processus en arrière-plan ; en série 3, aucun n'est tué, mais GMS
écrit presque deux fois plus que dans les deux autres. Ce qui n'explique
rien :
- la compilation : `dex2oat` apparaît autant de fois à chaque série (188, 186
  et 186), et chaque série réinstalle l'application en `Partial()` ;
- le cache de l'hôte, qui rendrait les séries suivantes plus rapides, non
  plus lentes ;
- l'hôte lui-même : aucun build, Java au repos hors du démarrage de chaque
  série.

La température de l'hôte, elle, n'est pas relevée : elle reste possible.
Les relevés ne permettent pas de trancher.

**Ce que le protocole en tire** : la première série d'une séance sert de
chauffe et ne compte pas (« Comment mesurer », étape 4). Ici, elle n'a pas été
plus lente que les autres ; elle a été la plus rapide. L'écarter ne garantit
donc pas que deux séances se ressemblent : seule la comparaison au sein d'une
même séance le garantit, avec une nouvelle ligne de départ sur `main` et les
mêmes empreintes.
