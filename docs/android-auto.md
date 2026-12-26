# Toucher une piste dans Android Auto

La voiture montre la bibliothèque de l'appareil comme un arbre (`BrowseTree`) :
des albums, des artistes, des playlists, toutes les pistes. Cette note fixe ce
que joue un appui sur une piste. Le code et les tests citent ses règles par
leur numéro. Les radios ont les leurs (`docs/radios.md`, D19 à D24), et la voix
aussi (`docs/recherche-vocale.md`).

## Ce que l'hôte renvoie

Lu dans les sources de media3 1.11.1 (`MediaSessionLegacyStub`,
`MediaSession.Callback`) :

- Android Auto passe par la session héritée : `playFromMediaId(mediaId,
  extras)`. Media3 en fait **un seul `MediaItem`** qui ne porte que ce
  `mediaId`, et les `extras` que l'hôte a bien voulu joindre. Il le remet à
  `onSetMediaItems`, avec un rang et une position non précisés. Rien ne dit
  dans quelle liste la piste a été touchée, et rien ne garantit que l'hôte
  rende les extras de l'élément qu'il a affiché.
- `onSetMediaItems` peut rendre **une autre file** que celle qu'on lui demande,
  avec le rang où commencer. C'est le mécanisme que Media3 prévoit pour cela ;
  `onAddMediaItems` ne rend que des éléments, sans rang.
- Un ajout (`addQueueItem`, ou `addMediaItem` d'un contrôleur Media3) n'appelle
  que `onAddMediaItems`.

## Les règles

**F1 — L'identifiant d'une piste de l'arbre dit son nœud.** La même piste se
montre sous son album, son artiste, des playlists et « Toutes les pistes ». Une
feuille porte donc l'identifiant de son nœud, puis celui de la piste :
`browse:album/10/local:42`. C'est le seul champ que l'hôte rend à coup sûr. Les
pistes **de la file** gardent leur identifiant à elles, `local:42` :
l'historique, les paroles et l'écran de lecture n'en voient pas d'autre.
Redemandée par son identifiant (`onGetItem`), une feuille se retrouve sous le
même.

**F2 — Toucher une piste pose la file de son nœud, à partir d'elle.** Choix du
mainteneur, le 25/12. La file est tout le nœud, dans l'ordre où la voiture le
montre : celui du disque pour un album, celui de la playlist, celui des titres
pour un artiste et pour « Toutes les pistes ». La lecture commence à la piste
touchée, et « Précédent » remonte dans ce qui la précède. Le nœud est relu au
moment de l'appui.

Un aléatoire resté actif est coupé (tranché par le mainteneur, le 25/12), comme
quand l'application lance un morceau précis (« dans cet ordre »). Media3
tirerait sinon toute la file au sort sans tenir compte de la piste touchée :
elle pourrait en être la dernière, et la voiture se tairait après elle. Il ne l'est qu'au moment où la file se pose :
une demande remplacée (F5) n'y touche pas.

**F3 — Une piste qui n'est plus là ne vide pas la file.** Entre l'affichage et
l'appui, la bibliothèque peut changer :

- la piste a quitté son nœud, mais les deux existent encore : elle se joue
  seule, même si le nœud est une playlist devenue vide ;
- la piste n'est plus sur l'appareil, ou son nœud n'existe plus : rien ne
  change, même si la piste, elle, est encore là. La demande échoue, et Media3
  garde la file en cours et son état, comme pour une phrase qui ne trouve rien
  (R9 de `docs/recherche-vocale.md`). L'aléatoire reste tel quel.

Une playlist existe tant qu'on ne l'a pas supprimée. Un album ou un artiste
n'existe que par ses pistes : il disparaît avec la dernière.

**F4 — Une piste ajoutée s'ajoute seule.** Un ajout ne porte que sur ce qu'on a
désigné : le nœud ne compte pas, même s'il n'existe plus.

**F5 — Un appui est une demande comme une autre.** Il se compte avec les
stations et les phrases : le dernier demandé l'emporte (R15 de
`docs/recherche-vocale.md`, D18 de `docs/radios.md`). Une station touchée se
joue toujours seule (D10).

**F6 — Aucune limite de longueur.** « Toutes les pistes » pose toute la
bibliothèque, comme l'onglet Titres de l'application. Elle est déjà en mémoire,
et la file se bâtit d'un seul passage : une vingtaine de millisecondes pour
20 000 pistes, mesurées sous Robolectric et non sur un téléphone. Android
transmet la file d'une session par tranches (`ParceledListSlice`) : sa taille ne
se heurte pas à celle d'une transaction.

## Ce qui n'est pas fait

- **Une piste touchée avant que la bibliothèque ne soit lue** — une liste que
  l'hôte avait gardée d'une session précédente — ne se trouve pas : rien ne
  change (F3). Une phrase, elle, attend cette lecture (R11).
- **Une très longue liste s'affiche tronquée** quand l'hôte la demande sans
  pages : Media3 coupe la réponse à 256 Ko dans l'ancien protocole. C'était déjà
  le cas ; l'identifiant plus long de F1 en prend quelques dizaines d'octets par
  ligne. La file, elle, reste entière.
- **La marque « en cours » dans les listes de la voiture**, si l'hôte en montre
  une en comparant l'identifiant de la ligne à celui de la piste jouée, ne se
  pose plus : ils diffèrent depuis F1. Non vérifié dans la voiture.
