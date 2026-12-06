# WaveFlow Pocket — Sonic Editorial

La direction de design mobile de WaveFlow Android, et le plan du prototype qui
l'éprouve. Nom de travail interne, pas un nom de produit : l'application reste
« WaveFlow ». Devise de la direction : *Your music. In motion.*

Le brief de l'utilisateur (27/11) en est le cahier des charges. Son constat :
**l'application mobile n'a pas d'âme** — on a recopié le bureau sur le
téléphone. Ce document dit ce que doit être sa version mobile, écran par écran,
puis comment le prototype la montre **sans toucher à l'application de
production**.

État : **Now Playing et le mini-lecteur** sont prototypés et validés (28/11) ;
**l'accueil, la bibliothèque et la page d'un album** le sont à leur tour :
**prototype validé par l'utilisateur le 29/11**, comme direction définitive.
L'intégration en production commence : le prototype entre d'abord sur `main`
(lot P), puis un module de mesure relève la production actuelle (lot M), avant
le premier lot d'intégration — le plan est
`docs/design/integration-sonic-editorial.md`.

## Le diagnostic

L'application actuelle porte fidèlement Fluid Editorial et Liquid Aurora Glass.
C'est précisément son défaut : ces deux langues ont été écrites pour une
fenêtre de bureau — un canevas en douze colonnes, un rail, un panneau, une
barre de lecteur — et Android en a hérité les **pièces**, pas l'**intention**.

| Écran        | Ce que l'utilisateur voit                                       | La cause                                                                                    |
| ------------ | --------------------------------------------------------------- | ------------------------------------------------------------------------------------------- |
| Accueil      | trois pochettes et beaucoup de vide                             | le canevas du bureau (salut, compteurs, grand titre) ne contient presque pas de musique      |
| Bibliothèque | des onglets soulignés serrés, une hiérarchie plate              | la rangée d'onglets de `PrimaryTabRow`, l'apparence Material par défaut                     |
| Album        | une pochette petite, une composition rigide                     | `DetailHeader` partagé par cinq pages : une fiche, pas une page d'album                     |
| Artistes     | une liste sans personnalité                                     | une grille de disques sans hiérarchie ni repli quand la photo manque                       |
| Now Playing  | des contrôles teintés par la pochette, du vide mal réparti      | l'accent pris à la pochette rend le bouton violet sur une pochette violette ; deux `weight(1f)` partagent le vide en parts égales au lieu de le donner à la pochette |

Et surtout : **aucun langage commun entre les écrans**. Chaque écran a été
recomposé selon le bureau, mais rien n'est propre au téléphone — ni un geste, ni
une densité, ni une signature que l'on reconnaisse au pouce.

## Principes

1. **La musique d'abord, au pouce.** La pochette porte presque toute la richesse
   visuelle ; les actions fréquentes vivent dans le tiers bas de l'écran, à
   portée d'une main.
2. **Un vert, une onde.** Un seul accent — l'émeraude de WaveFlow — et une seule
   ornementation — l'onde. Les deux disent « WaveFlow » sur une capture, quelle
   que soit la pochette.
3. **La pochette éclaire, elle ne teint pas.** Ses couleurs donnent une
   atmosphère *locale* (derrière elle, en haut de l'écran qui la montre) ; elles
   ne prennent jamais la place de l'accent sur une commande.
4. **Profondeur par le ton, trois niveaux.** Le canevas (plat, ce qui défile),
   les surfaces de contenu (un ton au-dessus), les surfaces flottantes (feuilles,
   menus). Pas de verre, pas de bordure, une seule ombre : sous une grande
   pochette.
5. **Natif d'abord.** Les comportements Material 3 (feuilles, retour prédictif,
   bord à bord, TalkBack, cibles de 48 dp, échelle de police) ; aucune de ses
   apparences par défaut — ni pastille d'indicateur, ni violet, ni cartes dans
   des cartes.
6. **Le vide se mérite.** Un espace vide doit servir la pochette ou le pouce.
   Une page qui manque de musique se remplit d'actions utiles, pas d'air.
7. **Un mouvement qui répond, jamais qui décore.** Le mouvement suit un geste ou
   un changement d'état. Rien ne tourne pour rien ; sous « Supprimer les
   animations », tout tient encore.

## Ce que les sources ont appris

Les lecteurs du workspace ont été lus pour leurs **solutions**, pas pour leur
apparence. Aucun code ni aucune ressource n'en est repris.

| Source | Ce qui est retenu | Pourquoi | Ce qui est écarté |
| --- | --- | --- | --- |
| **Bureau — Fluid Editorial** | un accent dépensé avec soin ; la profondeur par le ton ; l'onde comme marque *fonctionnelle* (elle mesure, elle souligne) ; la courbe unique `(0.22, 1, 0.36, 1)` ; « la pochette éclaire la page » | c'est la parenté : la même marque, le même goût de la retenue | le canevas en colonnes, le rail, le panneau, Playfair à chaque page : des pièces de fenêtre |
| **Bureau — Liquid Aurora Glass** | un clair qui n'est jamais blanc pur | un clair qui a une matière | le verre, les trois nappes pastel qui dérivent : le brief écarte le verre, et sur un téléphone un flou en défilement coûte des images |
| **waveflow-ios** | laisser les couleurs sémantiques de la plateforme faire le travail ; l'atmosphère de la pochette qui **descend du haut** et s'éteint ; l'en-tête léger « EN LECTURE » | la même marque sur un téléphone : l'iOS n'a jamais copié le bureau | le lecteur forcé en sombre (`preferredColorScheme(.dark)`) : Pocket honore le clair jusque dans le lecteur |
| **CrystalMusic** (Compose, M3 Expressive) | la ligne qui joue se signale **dans la ligne** ; un mini-lecteur qui dit l'avancement d'un regard | ce sont des solutions de téléphone, pas de fenêtre | les couleurs dynamiques violettes, la barre de navigation en capsule flottante, le titre d'écran géant centré sur du vide |
| **sazanami** (Compose, hors ligne) | le **balayage horizontal sur la pochette** pour changer de morceau, avec un seuil ; le geste en complément, jamais seul chemin | le geste le plus naturel d'un lecteur au pouce | la multiplication des habillages (cassette, molette…) : le brief veut **une** identité |
| **Resonus** (React Native) | à l'accueil, les carrousels de grandes pochettes où une troisième dépasse — l'invitation à faire défiler ; des pastilles pour les facettes de la bibliothèque | densité et invitation sans texte | les pastilles grises à icône générique, le cluster d'icônes en haut de l'accueil |
| **Fintunes** (jellyfin-audio-player) | un clair *teinté* par la pochette, à peine ; le titre aligné à gauche sous la pochette ; le temps **restant** en négatif (« −4:19 ») | c'est ce qui rend un clair musical sans verre | les commandes en glyphes noirs pleins, sans accent ni hiérarchie |
| **lokal-mobile** (Flutter) | sa propre note de parité du lecteur : un « pavé de lecture fluorescent » écrase l'écran ; une progression plus fine ; une ligne de métadonnées compacte | l'erreur décrite est celle qui guette un accent vif | le mini-lecteur et la barre en verre flottant au-dessus des pochettes |

## Couleur

Deux apparences d'**une** identité, pas deux matières. Elles partagent l'accent
(à son palier), la teinte des neutres — un gris très légèrement vert-bleu, celui
de l'eau profonde — et les règles d'usage. Les contrastes sont **mesurés**
(WCAG 2, `contrast` de `ui/theme/Oklch.kt`).

### Sombre — la direction principale

| Jeton | Valeur | Rôle | Contraste mesuré |
| --- | --- | --- | --- |
| `canvas` | `#0B1214` | la page, ce qui défile | — |
| `raised` | `#142023` | la barre de navigation | — |
| `surface` | `#1A282B` | une surface de contenu : le mini-lecteur, une mise en avant, une pastille | — |
| `floating` | `#22333A` | feuilles, menus, dialogues | — |
| `ink` | `#F1F6F4` | titres | 17,3:1 sur `canvas`, 12,0:1 sur `floating` |
| `ink2` | `#A4B3B4` | seconde ligne, corps | 8,7:1 sur `canvas`, 7,0:1 sur `surface`, 6,0:1 sur `floating` |
| `ink3` | `#8A9C9E` | étiquettes, durées, icônes au repos | 6,6:1 sur `canvas`, 5,3:1 sur `surface` |
| `accent` | `#20D39B` | l'action principale, ce qui est allumé | 9,8:1 sur `canvas`, 7,9:1 sur `surface` |
| `onAccent` | `#06231A` | l'encre posée sur l'accent | 8,6:1 sur `accent` |
| `hairline` | blanc 8 % | un séparateur, au besoin | — |

### Clair — un vrai mode, pas une inversion

| Jeton | Valeur | Rôle | Contraste mesuré |
| --- | --- | --- | --- |
| `canvas` | `#F5F6F2` | la page : un blanc cassé neutre, à peine chaud | — |
| `raised` | `#FFFFFF` | la barre de navigation : *plus* blanche que la page | — |
| `surface` | `#E4EEE9` | une surface de contenu — le mini-lecteur, une pastille : la menthe douce | — |
| `floating` | `#FFFFFF` | feuilles, menus — séparés par une ombre teintée | — |
| `ink` | `#142023` | titres — le `raised` du sombre : les deux modes partagent leurs neutres | 15,4:1 sur `canvas` |
| `ink2` | `#46585B` | seconde ligne | 6,9:1 sur `canvas`, 6,3:1 sur `surface` |
| `ink3` | `#586A6D` | étiquettes, durées | 5,2:1 sur `canvas`, 4,8:1 sur `surface` |
| `accent` | `#047857` | l'émeraude au palier 700 | 5,1:1 sur `canvas`, 4,6:1 sur `surface` |
| `onAccent` | `#FFFFFF` | l'encre sur l'accent | **5,5:1** — un libellé de bouton y tient (le palier 600 actuel : 3,77:1) |
| `hairline` | encre 8 % | un séparateur | — |

### Règles d'usage

- **L'accent ne décore jamais** : le bouton de lecture, une bascule allumée, la
  partie jouée de la progression, l'onde sous l'onglet ouvert, la ligne qui
  joue. Rien d'autre.
- **Une bascule allumée** prend l'accent **et** un point sous l'icône : l'état
  ne repose pas sur la couleur seule.
- **`ink3` ne se pose jamais sur `floating` en sombre** (4,0:1) : une feuille
  écrit sa troisième ligne en `ink2`.
- Material 3 reçoit ces jetons sur ses rôles, avec la même règle que la
  production : `secondary` et `tertiary` égaux à l'accent, pour qu'aucun
  composant ne trouve de seconde couleur.

### L'atmosphère de la pochette

La pochette donne **une seule nappe** de lumière, là où elle est montrée :

- **Now Playing** : une nappe elliptique centrée sur la pochette, qui déborde
  vers le haut de l'écran et s'éteint avant les commandes. La nappe prend le ton
  d'ensemble de la pochette (la nuance dominante de Palette), ramené à une
  clarté fixe — sombre en sombre, pâle en clair — pour que deux pochettes ne
  changent pas l'équilibre de l'écran.
- **Album** et **mise en avant de l'accueil** : la même nappe, derrière la
  pochette de l'en-tête (décision du 28/11).
- **Nulle part ailleurs.** Ni la bibliothèque, ni la recherche, ni les listes.

La nappe est **bornée** : son opacité est la plus forte qui garde `ink2` à
4,5:1 au cœur de la nappe (là où le titre peut passer). Pas de flou en temps
réel, pas de dérive : un dégradé radial peint une fois par pochette, fondu en
900 ms au changement de morceau.

## Typographie

**DM Sans seule**, la police variable déjà embarquée (licence OFL dans
`licences/polices/`), avec sa taille optique réglée sur la taille affichée.
Playfair Display italique reste réservée à **une** ligne de l'application : le
salut de l'accueil (décision du 28/11). Une seule famille rend la
hiérarchie par la graisse et la taille, pas par le contraste de deux voix.

| Rôle | Taille | Graisse | Interlettrage | Usage |
| --- | --- | --- | --- | --- |
| Titre d'écran | 32 sp | 640 | −0,03 em | « Bibliothèque », le nom d'un album |
| Mise en avant | 26 sp | 620 | −0,025 em | le titre du lecteur, la reprise de l'accueil |
| Section | 20 sp | 600 | −0,015 em | « Ajouts récents » |
| Titre de piste | 16 sp | 560 | 0 | une ligne de liste, le mini-lecteur (15 sp) |
| Corps / métadonnées | 14 sp | 480 | 0 | l'artiste, la seconde ligne |
| Petite métadonnée | 13 sp | 500 | 0, chiffres tabulaires | durées, compteurs |
| Étiquette | 12 sp | 620 | +0,06 em, capitales | « EN LECTURE » — moins espacée que le bureau : à 12 sp sur un téléphone, 0,1 em disperse le mot |

Rien sous 12 sp. Toutes les tailles suivent l'échelle de police du système ; les
écrans s'adaptent à la hauteur restante plutôt que de figer des hauteurs.

## Formes et espace

Une échelle, une règle : **plus l'objet est grand, plus son rayon l'est, sans
jamais l'arrondir en galet**.

| Forme | Rayon | Où |
| --- | --- | --- |
| Vignette | 6 dp | une pochette de 40 à 56 dp dans une ligne |
| Tuile | 10 dp | une pochette de grille, de carrousel |
| Surface | 14 dp | le mini-lecteur, une mise en avant |
| Grande pochette | 16 dp | le lecteur, l'en-tête d'album |
| Feuille | 24 dp en haut | les feuilles du bas |
| Action | pleine (pilule, disque) | boutons, pastilles, la recherche |
| Artiste | disque | toujours |

- Grille de 4 dp. Gouttière **20 dp** sous 400 dp de large, **24 dp** au-delà.
- Entre deux sections : 32 dp. Dans une section : 12 à 16 dp.
- Cibles : 48 dp minimum, le bouton de lecture du lecteur à 72 dp.

## Mouvement

La courbe du bureau, `cubic-bezier(0.22, 1, 0.36, 1)`, et ses durées : 180 ms
pour un ton, 320 ms pour une forme, 900 ms pour une lumière.

- **La pochette respire avec la lecture** : en pause, elle recule à 92 % ; à la
  lecture, elle revient à 100 %. C'est le seul mouvement de taille de l'écran,
  et il dit l'état d'un regard.
- **Le balayage** sur la pochette la suit sous le doigt (amorti au tiers),
  change de morceau passé 96 dp, revient à sa place sinon.
- **Le sillage** (ci-dessous) ondule pendant la lecture, se pose en pause.
- **Sous « Supprimer les animations »** : la pochette ne recule plus, le sillage
  reste droit, les fondus restent. Rien d'autre ne bouge.

## La signature : le sillage

Le bureau dessine sa progression en onde sur toute la partie jouée. Sur un
téléphone, une onde de 300 dp de long devient une texture. Pocket la resserre
en **un sillage** : la partie jouée est une ligne droite et nette, et seuls les
derniers millimètres avant la tête ondulent — l'onde que laisse le son en
passant. La tête est un point lumineux, entouré d'un halo de l'accent.

- **Au repos** (pause), le sillage se pose : la ligne redevient droite.
- **Sous le doigt**, la tête grossit et le halo s'élargit.
- **Dans le mini-lecteur**, le sillage se réduit à une ligne de 2 dp au pied de
  la surface, avec sa tête lumineuse.
- **Sous l'onglet ouvert** de la barre de navigation, l'onde du bureau (le
  `WaveMark`) devient l'indicateur : un trait de 20 dp, pas une pastille.
- **Ailleurs, jamais** : pas d'onde décorative, pas d'onde en fond.

## Composants

Un petit système, nommé par intention.

| Composant | Ce qu'il est |
| --- | --- |
| `PocketTheme` | les jetons ci-dessus sur Material 3, plus ce que Material n'a pas (`ink3`, `raised`, `floating`, `hairline`) |
| `Sillage` | la progression : ligne, sillage, tête ; gestes d'appui, de glissement, clavier, et l'action d'accessibilité |
| `PlayButton` | le disque d'accent, avec l'attente dessinée en anneau autour de lui plutôt qu'à sa place ; pendant un chargement qui va jouer, il propose déjà « Pause » (la règle de Media3, `showsPlayButton`) |
| `ToggleIcon` | une bascule : l'accent et le point quand elle est allumée |
| `CoverStage` | la grande pochette : ombre teintée, recul en pause, balayage, appui |
| `Atmosphere` | la nappe de la pochette, bornée |
| `PocketMiniPlayer` | la surface de contenu posée sur la barre de navigation |
| `PocketNavBar` | trois destinations, l'onde sous l'onglet ouvert |
| `Dock` | la rangée d'actions secondaires au pouce (paroles, file) |
| `PocketPill`, `PrimaryPill` | l'action secondaire sur un ton ; l'action principale d'une page, pleine d'accent |
| `SectionTitle` | le titre d'une section (20 sp) et, au besoin, son action à droite |
| `AlbumTile`, `TileCarousel` | la pochette sans conteneur, titre et artiste dessous ; la rangée qui laisse dépasser une troisième tuile |
| `TrackRow` | la ligne compacte : vignette au besoin, titre, seconde ligne, durée — ou l'onde pour celle qui joue —, menu |
| `ArtistPortrait` | le disque d'un artiste, ses initiales sur une teinte tirée de son nom quand la pochette manque |
| `CategorySelector` | les pastilles défilantes de la bibliothèque, l'ouverte pleine d'encre |
| `EmptyState` | ce qui manque, et ce qu'on peut faire |
| `PocketCollection` | la page d'un album — et, dans la même grammaire, d'un artiste ou d'une playlist |

## Les écrans

### Now Playing — l'écran qui définit WaveFlow

**Intention.** Qu'une capture suffise à dire « c'est WaveFlow » : la pochette
en grand, la lumière qu'elle répand, le disque vert et le sillage. Tout le reste
se tait.

**Composition**, de haut en bas :

1. **Une barre légère** : réduire (à gauche) ; au centre, le symbole de
   WaveFlow, l'étiquette « EN LECTURE » et **où l'on en est** — « Piste 2 sur
   7 » quand la file en compte plusieurs, sinon l'album, ou la source ;
   « Plus » (à droite), qui ouvre une feuille : vitesse, minuterie de veille,
   boucle A-B. Trois éléments, contre cinq aujourd'hui.
2. **La pochette**, qui prend toute la hauteur qui reste, plafonnée à la
   largeur. Un appui montre les paroles (comme aujourd'hui), un balayage change
   de morceau.
3. **Le titre** en titre d'écran (`displaySmall`, deux lignes au plus),
   l'artiste et l'album sur une ligne en `ink2`. Aligné à gauche.
4. **Le sillage**, le temps écoulé à gauche, le temps **restant** à droite, et
   entre les deux **des pastilles d'état**, *seulement* quand un réglage
   s'écarte de l'ordinaire : « ×1,5 », la lune de la minuterie, « A–B ». Une
   vitesse active et invisible est un défaut qu'on cherche longtemps. Leur
   rangée a une hauteur constante : une pastille qui paraît ne déplace rien
   (posée d'abord sous le titre, elle faisait remonter la pochette).
5. **Les commandes** : aléatoire · précédent · **lecture (72 dp, l'accent)** ·
   suivant · répétition.
6. **Le dock** au pouce : « Paroles » et « Ensuite · *le titre suivant* » (ou
   « File » en fin de file, et en aléatoire ou en répétition, où l'ordre de la
   file n'est pas celui de la lecture), deux actions à étiquette. La file s'ouvre en
   **feuille** (geste natif, glisser pour fermer), au lieu de remplacer la
   pochette.

**Le pont.** Le sillage, les commandes et la rangée des paroles et de la
suite. La seconde version les portait sur une surface levée et arrondie, que
l'essai a jugée « feuille ouverte en permanence » ; la troisième l'a retirée :
les commandes se posent sur l'écran même, et la lumière de la pochette les
rejoint par un **lavis** continu (un dégradé vertical faible, sans bord). Sur
un téléphone, le pont s'appuie au bas de l'écran et la pochette se centre dans
ce qu'il laisse. Dans une colonne bornée (tablette en portrait) ou en deux
volets, il flotte à 16 dp au-dessus de la barre du système, et en portrait la
pochette, le titre et le pont se centrent ensemble.

**Adaptation à la hauteur.** La pochette n'a pas de taille : elle reçoit ce que
le reste lui laisse, plafonné à la largeur (et à 520 dp sur une tablette). Sous
120 dp — une fenêtre basse, une police doublée —, l'écran passe en
**disposition compacte** : une pochette de 96 dp à gauche du titre, et les
commandes gardent leur taille. Le seuil est bas à dessein : essayé à 200 dp, il
faisait passer en vignette un petit téléphone (360 × 640 dp) à police normale,
sous un grand vide, là où une pochette de 160 dp au-dessus des commandes se
lisait mieux. En paysage large, deux volets : la pochette à gauche, le reste à
droite.

**Ce qui change par rapport à l'actuel.**

- Le bouton de lecture est **toujours vert** : l'accent ne vient plus de la
  pochette (décision du 28/11). C'était la cause des « contrôles violets ».
- Le vide n'est plus partagé à parts égales au-dessus et au-dessous de la
  pochette : il va **à la pochette**.
- L'en-tête passe de cinq éléments à trois ; vitesse, minuterie et boucle A-B
  vont dans « Plus », et se signalent par leurs pastilles quand elles agissent.
- La file s'ouvre en feuille ; paroles et file se touchent au pouce.
- Le temps restant remplace la durée totale.
- La lumière : une nappe au lieu de deux (sombre) ou trois (clair), et le clair
  n'est plus du verre.

**Ce qui n'est pas affiché, faute d'exister** : aucun favori (le client n'en a
pas), aucune sortie audio (aucun sélecteur n'est branché), aucune information
de qualité de flux par piste. Le prototype ne les montre pas.

### Mini-lecteur et barre de navigation

**Intention.** Le lecteur ne disparaît pas quand on le réduit : il se range, au
même endroit, avec les mêmes signes — la pochette, le vert, le sillage.

**Composition (seconde version).** **Le dock** : le mini-lecteur et la barre
de navigation d'un seul tenant, sur un même fond levé (`raised`), sans
marge ni carte — la plaque à 8 dp des bords de la première version doublait
les marges et posait une carte sur une barre. Le mini-lecteur fait 70 dp :
le sillage court en fil de 6 dp sur son bord haut, puis une rangée de 64 dp —
la vignette 44 dp, le
titre et l'artiste, le disque de lecture (40 dp, l'accent), le morceau
suivant. Un appui l'ouvre ; un balayage vers le haut aussi ; un balayage
horizontal change de morceau. La page s'arrête au-dessus du dock : rien ne
passe dessous, tout reste atteignable en défilant.

La barre de navigation garde ses trois destinations — Accueil, Bibliothèque,
Recherche —, à 56 dp plus l'encart du système : le dock entier tient en
126 dp. L'onglet ouvert : son icône
pleine en `ink`, son étiquette, et l'onde de 20 dp dessous, dans l'accent. Les
autres : icône au trait en `ink3`. Pas de pastille. À police agrandie,
l'étiquette rétrécit d'un cran plutôt que d'être coupée.

**Ce qui change.** La plaque à liseré de verre et sa lueur en dégradé
disparaissent ; l'indicateur de navigation devient l'onde. La progression,
passée au pied de la plaque dans la première version, revient au bord haut du
dock : c'est la ligne qui sépare la page de la lecture.

### Accueil

**Intention.** Dire tout de suite quoi écouter, même avec trois albums.

**Composition**, chaque bloc seulement s'il a de vraies données :
1. **Le salut** en Playfair italique (« Bonsoir. ») — la seule ligne
   éditoriale de l'application —, **souligné de l'onde**, et dessous, en
   troisième encre, ce que contient l'appareil. Il change de lui-même au palier
   suivant. À sa droite, **les réglages** (sur un téléphone ; ailleurs, le rail
   les porte).
2. **Le module de lecture**, qui ne confond jamais deux choses :
   - **En écoute** — le morceau que le lecteur tient, en lecture ou en pause,
     sa progression au pied de la carte ; le disque joue ou met en pause, le
     reste de la carte ouvre le lecteur ;
   - **Reprendre** — rien n'étant chargé, la dernière écoute réelle
     (l'historique de l'application), relancée dans son album ; le reste de la
     carte ouvre l'album ;
   - **sans historique**, sur la page et non sur une carte : « Votre musique
     est là. », une phrase, et une seule action, *Au hasard*.
3. **Les étagères** : Albums, Artistes, Titres, Playlists, chacune montrée par
   ce qu'elle contient — trois pochettes en éventail, les disques de trois
   artistes — et comptée (« 9 albums »). Pas de pastilles génériques, pas de
   cartes de statistiques.
4. **La suggestion du jour** (#104), sans grande carte : « SUGGESTION DU
   JOUR », la pochette (88 dp), une raison courte — « Jamais écouté · ajouté
   le 28 nov. » plutôt que la phrase longue du bureau —, le titre, l'artiste,
   le disque, et *Autre suggestion* en icône.
5. **Ajouts récents** : un carrousel où deux pochettes et le bord d'une
   troisième tiennent sur la largeur (tuiles bornées de 132 à 200 dp), *Tout
   voir*.
6. **Écoutés récemment** : les albums de l'historique, chacun une fois, sans
   celui de la reprise.

Sur une tablette, l'accueil garde une colonne de 840 dp, centrée. À police
agrandie, la pochette de la reprise passe de 104 à 72 dp : le titre se coupait
au milieu d'un mot.

**Ce qui change.** Les compteurs et le grand titre du bureau partent ; la
musique arrive dans le premier écran ; une bibliothèque de trois albums remplit
l'écran de sa reprise, de ses accès, de sa suggestion et de ses pochettes.

**Les réglages** (seconde version) ouvrent une page empilée qui porte
`SettingsScreen`, l'écran de production : le thème, le son, le serveur. Le
prototype suit désormais le thème qu'on y choisit, comme l'application ; la
ligne du serveur ouvre l'application elle-même, la connexion n'ayant pas
d'écran dans le prototype.

### Bibliothèque

**Intention.** Un vrai navigateur de musique, efficace sur des milliers de
titres.

**Composition.** Le titre d'écran, puis **le sélecteur de catégorie** :
Albums · Artistes · Titres · Playlists, des pastilles plus petites que dans la
première version (le texte en dessine la taille, la cible de 48 dp reste
entière), l'ouverte pleine d'encre — encre claire sur le sombre, encre sombre
sur le clair. Sous elles, **le compte et le tri** sur une ligne : « 9 albums »
à gauche, l'ordre à droite, qui ouvre un menu. Seuls les tris que les données
permettent : titre, artiste, ajout récent pour les albums et les titres ;
nom, nombre de titres pour les artistes ; aucun pour les playlists. Le choix
est gardé par catégorie. Une seule surface qui défile, des clés stables :

- **Albums** en grille : deux colonnes sur un téléphone, quatre sur une
  tablette (tuiles de 150 dp au moins), la pochette sans conteneur ;
- **Artistes** en lignes de 56 dp : le disque de 44 dp, le nom, « 2 albums ·
  9 titres » ; sans pochette, ses initiales sur une teinte tirée de son nom
  (« ? » pour l'artiste inconnu) ;
- **Titres** en lignes de 56 dp : vignette 44 dp, titre, artiste, durée, menu
  (*Ajouter à une playlist*, *Voir l'album*, *Voir l'artiste*) ; celle qui
  joue prend l'accent et l'onde à la place de sa durée ;
- **Playlists** en lignes : la pochette du premier titre, le nom, le compte.

Dès 680 dp, les lignes passent sur deux colonnes. Un artiste et une playlist
s'ouvrent sur la page d'un album, dans la même grammaire.

**Ce qui change.** La rangée d'onglets soulignés part ; les artistes gagnent un
visage qui n'est pas une note de musique ; les listes sont plus denses (56 dp
la ligne) ; un appui sur un titre lit la liste dans l'ordre affiché.

**Ce qui n'y est pas.** Le catalogue du serveur, sous-onglet de
l'application : le prototype ne lit que l'appareil. Il reviendra à
l'intégration comme cinquième pastille.

### Album

**Intention.** Une page d'album, pas une fiche.

**Composition.** La pochette sur sa nappe — 62 % de la largeur, bornée par le
tiers de la hauteur et par 260 dp —, le nom en titre d'écran, l'artiste,
« Album · 9 titres · 42 min », **Lire** (pilule d'accent) et **Aléatoire**
(pilule tonale), puis les pistes sans pochette répétée : le titre, l'artiste
seulement s'il n'est pas celui de l'album, la durée ou l'onde, le menu. Les
écarts sont resserrés : sur un Pixel 8, cinq pistes se voient à l'ouverture,
contre une dans la première version.

En défilant, la pochette recule et pâlit avec le geste, vers son bord bas pour
ne pas mordre sur le titre. La barre du haut (48 dp) **suit le geste** au lieu
de basculer : son fond devient opaque sur la première moitié du repli, et le
nom n'y paraît que sur la fin (à partir de 65 %). Les deux seuils sont des
parts du repli, pas des positions mesurées : sur la fin, le nom de la barre
et celui de l'en-tête se voient un instant ensemble. En colonne, la flèche de
retour n'a plus de disque : la pochette, plus étroite que l'écran, ne passe
pas dessous. À partir de 600 dp, la pochette (36 % de la largeur, 360 dp au
plus) et le texte sont côte à côte ; la pochette part alors du bord, et la
flèche garde son disque.

**Ce qui change.** `DetailHeader` (commun à cinq pages) laisse la place à un
en-tête propre ; la pochette passe de ~140 dp à une vraie pochette, sans
pousser les pistes hors de l'écran.

**Ce qui n'y est pas.** L'année et le numéro de piste : l'application ne les
lit pas dans le MediaStore, et les pistes sont dans l'ordre de la bibliothèque
(par titre). Le prototype ne les invente pas ; les lire est un changement du
dépôt MediaStore, hors de son périmètre.

## Le prototype

**Isolé dans la variante `debug`.** Tout vit dans
`app/src/debug/java/app/waveflow/prototype/` avec son propre manifeste
(`app/src/debug/AndroidManifest.xml`) : une activité `PocketActivity`, une
seconde icône de lanceur **« WaveFlow Pocket »**, nommée par
`app/src/debug/res/values/strings.xml`. Le prototype emprunte à la production ;
la production n'importe rien du prototype, et une build `release` ne contient
ni son code ni son entrée de lanceur. Le retirer, c'est supprimer ces quatre
chemins : le dossier du prototype, son manifeste, sa ressource de nom et ses
tests (`app/src/testDebug/java/app/waveflow/prototype/`), qui ne compileraient
plus sans lui.

**Il lit les vraies données et pilote le vrai lecteur.** Le prototype prend les
ViewModels de la production — `PlayerViewModel` (sa fabrique, donc son
`MediaController`, sa minuterie, sa boucle A-B, ses paroles), `HomeViewModel`
(la reprise et la suggestion du jour), `PlaylistsViewModel` — et le
`LibraryStore` d'`AppContainer`.
Il ne réécrit rien de Media3, du MediaStore, du service ni d'Android Auto. Il
réemploie les feuilles existantes qui portent une logique (`SleepTimerSheet`,
`PlaybackSpeedSheet`, `AddToPlaylistSheet`) en les habillant de ses jetons.
La file et les paroles, elles, sont **propres au prototype** (`PocketQueue`,
`PocketLyrics`) : `QueueScreen` et `LyricsPane` n'y sont pas réemployés, et
sont parmi les écrans que l'intégration porte (lot 3) — les paroles en
gardent les règles (P13 à P15).

**Pour l'ouvrir** : installer l'APK debug, puis l'icône « WaveFlow Pocket », ou

```bash
adb shell am start -n app.waveflow/app.waveflow.prototype.PocketActivity
```

Le thème suit celui des réglages de l'application ; laissé sur « Système », il
suit le système : `adb shell cmd uimode night yes` pour le sombre,
`adb shell cmd uimode night no` pour le clair.

**Ce qu'il montre** : les quatre écrans — l'accueil, la bibliothèque, la page
d'un album (et d'un artiste, d'une playlist), Now Playing —, avec le dock ou
le rail selon la fenêtre, et la page des réglages. L'onglet Recherche dit qu'il n'est
pas l'un des quatre. Les tests de ses composants à logique sont dans
`app/src/testDebug/`, pour que la variante `release` n'ait rien à compiler.

**Detekt ne lit pas ces dossiers.** Sa configuration analyse `src/main` et
`src/test` ; le prototype a été passé à la main, ses dossiers ajoutés à la
volée (sans rien commiter), à la première version puis à la seconde : son
code n'a plus aucune remarque.
Celles qui restent viennent de ses tests — des noms en phrase, des nombres
littéraux —, que la configuration accepte des tests de production, mais sous
`test/` seulement. À l'intégration, le code rejoindra `src/main` et sera lu.

## Décisions arrêtées le 28/11

L'utilisateur a validé la direction de Now Playing et du mini-lecteur le
28/11, et tranché les cinq points que ce document rouvrait. **Elles ne valent
que dans le prototype** (variante `debug`) : l'application de production ne
bouge pas tant que les quatre écrans n'ont pas été revus.

1. **L'accent** : `#20D39B` en sombre (9,8:1 sur la page), `#047857` en clair
   (encre blanche à 5,5:1 : un libellé de bouton y tient). Il remplace
   `#34D399` et `#059669`.
2. **L'accent tiré de la pochette est abandonné.** Le bouton de lecture reste
   toujours vert ; la pochette ne donne que la lumière. Cela revient sur la
   décision du 25/11, cause directe des « contrôles violets ».
3. **L'atmosphère de la pochette** s'étend du lecteur à l'en-tête de la page
   d'album et à la reprise de l'accueil — une seule nappe chaque fois, jamais
   un écran entier teinté.
4. **Le clair passe en tons pleins**, sans verre (`#F5F6F2`, menthe `#E4EEE9`,
   blanc pour ce qui se lève), à la place de *Liquid Aurora Glass*.
5. **La police** : DM Sans seule ; Playfair Display italique ne reste que pour
   la ligne du salut de l'accueil, dans les deux apparences.

## Seconde version (28/11)

L'utilisateur a essayé le prototype : la direction artistique est validée, pas
encore le design. La seconde version ne touche ni aux couleurs ni à la
typographie ; elle reprend la **composition**, les **proportions**, la
**densité** et l'**adaptation** à la fenêtre. Sa règle : *ne pas tout faire
plus grand ou plus décoratif — tout faire plus intentionnel*. Les écrans
ci-dessus décrivent son état ; ce qui suit dit ce qui les relie.

### Trois compositions, choisies par la largeur de la fenêtre

La largeur de la **fenêtre** (pas l'appareil, pas l'orientation) choisit la
composition, aux seuils de Material : moins de 600 dp, **compacte** ; jusqu'à
840 dp, **moyenne** ; au-delà, **étendue**.

- **Compacte** (téléphone) — le dock au pied : mini-lecteur et barre de
  navigation d'un seul tenant. Les réglages sont sur l'accueil.
- **Moyenne** (tablette en portrait, pliable ouvert) — le **rail** à gauche
  (88 dp : les trois destinations, l'onde sous l'ouverte, les réglages en
  bas) ; le mini-lecteur seul au pied de la page.
- **Étendue** (tablette en paysage, bureau) — le rail, la page, et à droite le
  **panneau de lecture** (360 dp) : « EN LECTURE » et la place dans la file,
  la pochette (un appui ouvre Now Playing), le titre, le sillage, les
  commandes, puis **« À suivre »**, la suite de la file, qu'un appui lance —
  en aléatoire ou en répétition, **« La file »** entière, le morceau courant
  marqué, puisque la suite de la liste n'est pas celle de la lecture. Le
  panneau défile d'un bloc, et sa pochette rétrécit dans une fenêtre basse
  plutôt que de pousser les commandes dehors.
  L'accueil y laisse tomber sa carte « En écoute », qui répéterait le
  panneau. Une fenêtre étendue trop basse — moins de 560 dp de haut, un seuil
  à nous et non une classe de hauteur de Material, comme un téléphone en
  paysage (915 × 411 dp) — n'a pas de panneau : le rail, et le mini-lecteur
  seul au pied, comme en fenêtre moyenne. La règle qui fait foi est celle de
  la section 2.4 de `docs/design/integration-sonic-editorial.md` : la
  navigation suit la largeur seule, le panneau la largeur étendue et ces
  560 dp de haut.

Now Playing, ouvert, couvre toujours la fenêtre : une colonne bornée à 560 dp
et centrée en portrait, deux volets en paysage large. Le rail défile dans une
fenêtre trop basse pour garder les réglages à portée.

**Le thème des réglages.** Le prototype suit le thème choisi dans les réglages
de l'application, et règle les icônes des barres du système sur ce thème —
pas sur celui du système au lancement, que `enableEdgeToEdge` retient.
Aucun code de l'application de production ne règle ces icônes après le
lancement : un thème choisi à l'inverse du système devrait y laisser les
icônes de la barre d'état peu lisibles (lu dans le code, pas vu à l'écran).

**Sans nouvelle dépendance.** La classe de fenêtre se calcule sur la taille
du conteneur (`LocalWindowInfo.containerSize`) avec les seuils de Material.
`material3-adaptive` n'est pas dans les dépendances, et `window-core` n'est
sur le chemin de classes qu'à l'exécution (tiré par `material3`) : s'en servir
demanderait de les déclarer. Trois seuils ne le justifiaient pas dans un
prototype ; à l'intégration, `material3-adaptive` (le `NavigationSuiteScaffold`
et les volets) se pèsera avec le reste.

### Les albums en double

Deux tuiles « Doughnut » (TWICE) et deux « Blissful Dreams » (l'une « Lenny
Loops, 96 Zeus », l'autre « cxlt. ») paraissent dans la grille. Ce n'est pas
le prototype : le MediaStore range un album par **nom et dossier**
(`album_id`), et l'émulateur a les mêmes fichiers à deux endroits (la racine
de `Music/`, venue de l'image de l'AVD, et un dossier par album), plus des
pistes en double FLAC et MP3. Deux `album_id`, donc deux albums.

L'artiste affiché diffère pour une autre raison, qui est un défaut de
production : `toAlbums` prend l'artiste du **premier morceau par titre**, et
`MediaStoreMusicRepository` ne lit pas `ALBUM_ARTIST`. Une compilation
prend ainsi l'artiste d'une piste au hasard de l'alphabet. Le prototype
n'en fusionne rien : il montre ce que la production montrerait. La correction
— lire `ALBUM_ARTIST`, et dire « Artistes variés » quand un album en a
plusieurs sans artiste d'album — est un changement du dépôt MediaStore, hors
de son périmètre.

## Troisième version (28/11) — la finition

La seconde version a reçu 9/10, et **Sonic Editorial devient l'identité de
WaveFlow Android**. La troisième ne refait rien : elle finit. Elle touche ce que
l'essai a jugé le moins abouti — Now Playing (8,5), la file (6,5), les paroles —,
la cohérence des états de lecture sur l'accueil, la pochette absente, la
tablette, puis un audit des écrans que personne n'a encore regardés. Ce
paragraphe et les suivants ont d'abord dit ce que la passe prévoyait de
toucher (premier commit de la passe) ; ils disent maintenant ce qu'elle a fait.

### Ce que le code permet, vérifié avant de promettre

- **La file se réordonne** : le contrôleur sait déplacer un élément
  (`moveQueueItem`, donc `MediaController.moveMediaItem`) et en retirer un.
  Le glisser-déposer n'invente aucune fonction.
- **L'ordre réel de lecture est lisible sans toucher Media3** : le `Timeline`
  que la session transmet à ses contrôleurs porte l'ordre aléatoire
  (`shuffledWindowIndices`). La production ne l'expose pas — `PlayerUiState`
  donne la file dans l'ordre où elle a été posée. Le prototype ouvre donc son
  propre `MediaController`, en lecture seule, sur la session existante, et en
  tire l'ordre de lecture (`getNextWindowIndex`). Rien ne change dans le service
  ni dans le contrôleur de production.
- **Pas de mot à mot.** `Lrc.kt` retire les horodatages de mots du LRC enrichi,
  et un `SYLT` horodaté par syllabes est ramené à des lignes : le modèle
  (`SyncedLine`) ne connaît que le début de chaque ligne. Aucun `.lrc` de la
  musique de test n'est d'ailleurs enrichi. Simuler le chant à l'intérieur d'une
  ligne serait inventer un minutage : la ligne active est mise en avant, pas
  ses mots.
- **Pas d'import de paroles.** Une piste de l'appareil ne lit que ses tags puis
  le `.lrc` voisin, sans réseau (décision du 25/11), et aucun écran ne permet
  d'en choisir un. L'état sans paroles dit donc où les poser, sans bouton :
  ajouter une action d'import est une décision de produit, remontée.
- **Pas de favoris, pas de format audio.** Le client n'a pas de favoris, et
  aucun champ de `PlayingTrack` ne dit le format ou le débit : Now Playing n'en
  affiche pas.

### Les écrans touchés

1. **Now Playing** — le « pont » perd sa surface arrondie : la lumière de la
   pochette descend jusqu'aux commandes, sans bord ni carte. La marque « En
   lecture », le sillage qui ondule et la typographie ne bougent pas.
2. **La file** — une feuille propre au prototype remplace `QueueScreen` :
   « Précédents » (repliés), « En cours », « À suivre », dans l'ordre réel de
   lecture. Une poignée de glisser-déposer hors aléatoire ; des actions
   d'accessibilité (monter, descendre, retirer) ; un menu par ligne (lire
   maintenant, retirer).
3. **Sonic Lyrics** — un écran de paroles propre au prototype : la ligne
   active forte, les autres en opacités décroissantes, un défilement qui suit
   la ligne, l'ambiance de la pochette en fond, un appui sur une ligne pour s'y
   rendre. Les paroles simples défilent librement. L'attente, l'absence et
   l'erreur ont chacune leur état.
4. **L'accueil** — chaque composant lit l'état de lecture qui fait foi : la
   carte de lecture n'a plus de disque quand le dock en porte un, la
   suggestion qui joue dit « En écoute » et non « Jamais écouté », et une
   suggestion déjà écoutée ne se dit plus « jamais écoutée ». États revus :
   reprise, en lecture, en pause, terminé, sans historique, sans musique.
5. **La pochette absente** — une pochette de secours dessinée : une teinte
   tirée d'un identifiant stable (le nom de l'album), un léger dégradé, et
   l'onde de WaveFlow, statique, comme seule marque ; en clair et en sombre.
   Sans réseau ni shader.
6. **La tablette** — le panneau de lecture se masque (et se rouvre) ; les
   paroles et la file s'ouvrent depuis lui ; Now Playing en plein écran
   utilise sa largeur pour montrer les paroles à côté des commandes.

### L'audit de cohérence

Il **ne refait pas** ces écrans ; il les aligne. S'il fallait les refaire, ce
serait dit avant.

- **Recherche** — l'onglet n'était qu'un « à venir ». Il prend le modèle de
  recherche de production (`SearchViewModel`, `SearchResults`) et les rangées
  de Pocket : champ, puis titres, albums, artistes.
- **Réglages** — l'écran de production sous les jetons de Pocket (déjà fait en
  V2) : relu en grande police.
- **Playlist et artiste** — la grammaire de la page album : relues, pochettes
  de secours comprises.
- **Navigation du serveur** — absente du prototype, qui ne lit que l'appareil :
  noté, rien à aligner.
- **Menus contextuels** — un seul style (celui des rangées), des libellés
  verbaux.
- **Permission** — l'écran de production (`AudioPermissionGate`) : relu.
- **États vides et d'erreur** — une seule forme (`EmptyState`) partout.
- **Textes** — l'interface est en français en dur : pas d'infrastructure de
  traduction. Les pluriels (zéro et un au singulier) passent par une seule
  fonction ; les titres longs sont relus en police doublée.

### Ce qui se mesure

Les performances ne s'affirment pas : elles se mesurent (`dumpsys gfxinfo`
pour les images lentes en défilement et pendant la lecture, `dumpsys meminfo`
pour la mémoire), et ce qui n'a pas été mesuré est dit tel quel.

### Ce qui a été fait

Tout ce que la liste ci-dessus annonçait, avec ces précisions :

- **La file** suit l'ordre réel : en aléatoire, « À suivre » est l'ordre
  tiré, et la pastille « Ensuite · … » de Now Playing, le panneau de la
  tablette et « Piste n sur N » le suivent aussi — vérifié sur l'émulateur :
  le morceau que l'aléatoire place en dernier n'a rien « à suivre », et
  « Suivant » n'y lance rien. Le glisser-déposer, hors aléatoire, envoie un seul
  déplacement au lâcher ; vérifié à l'écran. En aléatoire, l'ordre est tiré :
  pas de poignée, ni « Monter » ni « Descendre ».
- **L'accueil** : la carte du morceau chargé dit « En écoute », « En pause » ou
  « Écoute terminée » (un déplacement en pause, qui recharge le morceau sans
  rien jouer, reste « En pause », comme « EN PAUSE » au lecteur et dans la
  file) et n'a plus de disque — le dock le porte ; la suggestion
  qui joue se dit « En écoute » et perd son disque ; une suggestion déjà
  écoutée se dit « Écouté récemment ». Un seul bouton de pause par morceau.
- **La recherche** a son propre champ (celui de production, transparent, ne se
  voyait pas sur la page) ; elle lâche le focus quand le lecteur monte, sinon
  le clavier revenait par-dessus lui.
- **L'audit** a trouvé et corrigé : l'écran de permission illisible (son texte
  prenait l'encre noire par défaut, hors d'une surface Pocket) ; le message de
  la bibliothèque vide décalé d'une gouttière, et son menu de tri affiché sans
  rien à trier ; une ligne de paroles chantée qui débordait du bord une fois
  agrandie. Les pluriels passent par une seule fonction (`countOf`).
  Playlist et artiste reprennent la page album, pochettes de secours comprises ;
  les réglages sont relus en grande police ; la navigation du serveur n'existe
  pas dans le prototype.

### La signature, sobre — et ce que mesure l'émulateur

Le sillage ondulait sur l'horloge d'images, la progression glissait entre deux
tics de position, le W de « En lecture » respirait, et les paroles
extrapolaient leur position à chaque image : pendant toute une écoute,
l'application redessinait à 60 images par seconde — même quand seul le
mini-lecteur était à l'écran. Désormais : la tête du sillage avance aux tics
de position (deux par seconde), l'onde est un tracé fixe qui la suit, le W est
au repos, et les paroles attendent le début de la ligne suivante.

Mesures sur l'émulateur Pixel 8 (rendu logiciel), 10 s chacune, un seul passage
— `dumpsys gfxinfo` pour les images, `/proc/<pid>/stat` pour le processeur, en
part d'un cœur. Le processus porte aussi le décodage (service de lecture).

| Situation | Images en 10 s, avant → après | Processeur, avant → après |
|---|---|---|
| Mini-lecteur à l'écran, en lecture | 617 → 46 | ≈ 88 % → 37 % |
| Now Playing, en lecture | 624 → 37 | 99 % → 36 % |
| Paroles synchronisées, en lecture | 621 → 72 | 102 % → 38 % |
| Animations supprimées, Now Playing | 46 → 46 | 28 % → 35 % |
| Animations supprimées, paroles | 52 → 49 | 34 % → 40 % |
| Lecture en arrière-plan | 0 → 0 | 19 % → 24 % |
| Paroles, en pause (avant seulement) | 0 | 0 % |

Il reste environ quatre à cinq images par seconde. Les tics de position en
expliquent deux (le sillage et l'heure se redessinent dans la même image) ; le
reste n'est **pas attribué**. Avec les animations supprimées, rien ne tournait
déjà ; les écarts de processeur là, et en arrière-plan (19 % → 24 %, où rien
ne se dessine), ne sont pas attribuables sur un seul passage. Aucun test ne
prouve qu'il n'y a plus de redessin à chaque image : ce sont ces mesures qui le
montrent. Le taux d'images lentes que donne l'émulateur, en rendu logiciel, ne
dit rien d'un téléphone : il n'est pas repris ici.

**Pas mesuré** : le défilement d'une grande bibliothèque (l'émulateur en a
24 titres), la mémoire, les recompositions une à une (pas de traceur sur
l'émulateur), un vrai téléphone.

### Limites qui restent

- **Pas de mot à mot** dans les paroles : `Lrc.kt` retire les horodatages de
  mots ; le porter demanderait de changer le modèle de production.
- **Pas d'import de paroles** : aucune fonction ne le permet aujourd'hui ;
  c'est une décision de produit.
- **Pas de favoris, ni de format audio** dans Now Playing : ni l'un ni l'autre
  n'existe dans le client.
- **L'ordre de lecture tient à un second contrôleur** propre au prototype ; à
  l'intégration, `PlayerUiState` devrait le porter lui-même.
- **En aléatoire, la file ne se réorganise pas** (ExoPlayer replace l'élément
  dans la liste, pas dans l'ordre tiré).
- **Le glisser-déposer fait défiler la file près de ses bords** : tenue à
  moins de 64 dp du haut ou du bas, la ligne en main fait défiler la liste,
  d'autant plus vite qu'elle est près du bord (jusqu'à 12 dp par image), et
  rien ne défile loin des bords. Le geste se poursuit au-delà de ce qu'on voit,
  et un seul déplacement part au lâcher. Éprouvé sous Robolectric (un test
  qui tient la ligne au bord) ; pas encore vérifié à la main sur l'émulateur.
- **Le panneau masqué** est un état sauvegardé : il survit à une rotation comme
  à la mort du processus ; la rotation elle-même n'a pas été rejouée.
- **Android Auto et les commandes du système** : non touchés par le
  prototype, non revérifiés.
