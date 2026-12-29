# La recherche vocale (« joue tel album »)

Android Auto, et l'Assistant sur le téléphone, transmettent une phrase plutôt
qu'un identifiant : « joue Nevermind », « mets du Nirvana ». Cette note fixe ce
que l'application en fait. Le code et les tests citent ses règles par leur
numéro.

## Par où la demande arrive

Vérifié dans les sources de media3 1.11.1 (`MediaSessionLegacyStub`,
`MediaSession.Callback`) :

- Android Auto passe par la session héritée : `onPlayFromSearch(query, extras)`
  (ou `onPrepareFromSearch`). Media3 en fait **un seul `MediaItem`** dont le
  `mediaId` est **vide** (`MediaItem.DEFAULT_MEDIA_ID`, et non `null`), sans URI,
  avec `requestMetadata.searchQuery` et `requestMetadata.extras`. Il le remet à
  `onSetMediaItems`, dont l'implémentation par défaut appelle
  `onAddMediaItems` — donc `BrowseCallback.addMediaItems`. Si la résolution
  aboutit, il pose la file et la prépare ; il ne la lance que pour
  `onPlayFromSearch`, pas pour `onPrepareFromSearch`.
- Un `MediaController` de Media3 peut poser le même élément par
  `setMediaItem` : il emprunte le même chemin.
- L'Assistant du téléphone, lui, lance l'**activité** qui déclare l'action
  `android.media.action.MEDIA_PLAY_FROM_SEARCH`, avec la phrase dans
  `SearchManager.QUERY` et les mêmes compléments.

Les compléments sont ceux de `MediaStore` : `EXTRA_MEDIA_FOCUS` dit ce que
l'utilisateur a demandé (un album, un artiste, un morceau…),
`EXTRA_MEDIA_ALBUM`, `EXTRA_MEDIA_ARTIST` et `EXTRA_MEDIA_TITLE` les noms qu'il
a prononcés. Ils peuvent manquer : seule la phrase est garantie.

## Les règles

**R1 — La bibliothèque de l'appareil, et les stations du compte.** La
recherche lit l'instantané qui sert déjà l'arbre de navigation (`BrowseTree`),
pour la même raison que lui : le catalogue du serveur se demande par le réseau,
et une réponse lente ou vide au volant est pire qu'une absence. Les playlists
n'y sont pas cherchées : le moteur existant ne les couvre pas. Seules les
stations de radio du compte ouvert s'y ajoutent, et seulement quand la
bibliothèque ne répond pas déjà exactement (R13, R14) : une station n'existe
que sur le serveur.

**R2 — Le moteur existant, pas un second.** Les comparaisons passent par
`Library.search` (`model/Search.kt`) : sans casse ni accents, les débuts de
texte avant les occurrences au milieu. Un morceau y ressort par son titre, son
artiste ou son album.

**R3 — Une demande vocale se reconnaît à son élément** : pas d'URI, un
`mediaId` vide et un `searchQuery` renseigné. Un élément qui porte un
`mediaId` se résout comme avant, par identifiant ; un élément qui porte une
URI passe tel quel.

**R4 — Une phrase vide joue toute la bibliothèque**, dans l'ordre de l'onglet
Titres. C'est « mets de la musique » : ne rien jouer serait la pièce vide que
le filtre d'intention promet de ne pas ouvrir.

**R5 — Un album demandé joue l'album.** Sous le focus album, on cherche le nom
d'album prononcé (`EXTRA_MEDIA_ALBUM`), à défaut la phrase entière. L'album
dont le titre **est** ce nom est joué, à défaut le premier album du moteur ; ses
pistes dans l'ordre du disque. Le moteur seul ne suffit pas : il compare aussi
l'artiste d'un album, et « Pinkerton » et « Weezer », tous deux de Weezer, y
sortent au même rang — « Pinkerton » d'abord, par l'ordre alphabétique. Les
albums éponymes sont courants.

**R6 — Un artiste demandé joue l'artiste.** Même chose sous le focus artiste,
avec `EXTRA_MEDIA_ARTIST` : l'artiste dont le nom **est** ce nom, à défaut le
premier du moteur ; toutes ses pistes.

**R7 — Un morceau demandé joue les morceaux trouvés**, avec
`EXTRA_MEDIA_TITLE`, à défaut la phrase : ceux dont le titre **est** la phrase
d'abord, puis les autres dans l'ordre du moteur, pour que la voiture ne se
taise pas après une seule piste. Le moteur seul ne suffit pas : il classe
ensemble tout ce qui commence par la phrase, titre, artiste et album
confondus, et « Nevermind » y suivrait « Come As You Are », de l'album du même
nom.

**R8 — Sans focus, le meilleur résultat**, dans cet ordre :

1. un album dont le titre **est** la phrase ;
2. un artiste dont le nom **est** la phrase ;
3. un morceau dont le titre **est** la phrase — les morceaux trouvés, comme
   en R7 ;
4. un album dont le titre **commence par** la phrase ;
5. un artiste dont le nom **commence par** la phrase ;
6. les morceaux trouvés par le moteur, dans son ordre ;
7. un artiste et un album, ou un artiste et un titre, que la phrase nomme
   ensemble (R17).

« Est » et « commence par » s'entendent sur la forme comparable de R2. À
égalité, l'album passe avant l'artiste, et l'artiste avant le morceau : une
phrase qui nomme un album le désigne plus sûrement qu'elle ne désigne un titre
qui lui ressemble. Un focus que rien ne satisfait (R5 à R7), ou que la
recherche ne couvre pas (une playlist, un genre), retombe sur cette règle avec
la phrase entière.

**R9 — Rien trouvé : rien ne change.** Rendre une liste vide viderait le
lecteur : Media3 poserait une file sans rien. Le futur échoue, et Media3 ignore
alors la demande (« the session is free to ignore these requests ») : la file
reste, et son état de lecture aussi — une file en pause n'est pas relancée.
Rien n'est dit à l'utilisateur pour l'instant.

**R10 — Le téléphone relaie à la session.** L'activité qui reçoit
`MEDIA_PLAY_FROM_SEARCH` ne cherche rien elle-même : elle transmet la phrase et
ses compléments au service par le contrôleur de l'application, qui les envoie
dans une **commande de session** propre (`app.waveflow.PLAY_FROM_SEARCH`). La
session la résout par le même chemin que la voiture, puis remplace la file, la
prépare et la lance — comme Media3 le fait pour `onPlayFromSearch`, et **seulement
si la résolution a abouti**. Envoyer à la suite `setMediaItem`, `prepare` et
`play` ne le permettrait pas : le premier échoue sans rien trouver (R9), et
`play` relancerait quand même la file en pause. La commande n'est offerte
qu'aux contrôleurs de confiance, dont l'application ; les autres gardent les
commandes par défaut de Media3. La demande attend que la liaison au service
soit établie — elle arrive souvent au démarrage à froid, avant elle.

L'activité lie elle-même le service à chaque reprise, **si la permission
audio est accordée**, quel que soit l'écran affiché. Autrement, seuls les
écrans gardés par la permission le lieraient ; Réglages et Serveur ne le sont
pas, et une demande reçue là attendrait sans fin. Sans la permission, la
demande attend, sauf si une lecture du serveur a déjà lié le service (voir le
service démarré sans la permission, plus bas) : la recherche ne lit que la
bibliothèque de l'appareil (R1), qu'elle ne pourrait pas lire, et lier le
service ne ferait rien jouer.
L'accueil, gardé, invite à l'accorder ; accordée, dans la boîte de dialogue ou
dans les paramètres système, le service est lié et la demande part.

L'activité ne relaie que les demandes neuves. Recréée (rotation, processus
tué) ou rouverte depuis les récents (`FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY`),
elle reçoit encore l'intention qui l'a lancée : la rejouer remplacerait la file
posée depuis. Une intention dont les compléments ne se lisent pas est écartée
aussi : l'activité est exportée, une autre application peut y glisser une
valeur inconnue, et la lire ferait tomber l'activité.

**R11 — Une demande attend la première lecture de la bibliothèque.** Au
démarrage à froid, la liaison qui porte la demande est aussi celle qui crée le
service, et le MediaStore n'a pas encore répondu : chercher tout de suite ne
trouverait rien. La résolution attend donc que l'arbre porte une bibliothèque
lue. L'attente se termine toujours : une lecture faite sans la permission
audio, vide ou en échec, compte ici pour faite, tant que la permission manque.
Accordée depuis, même pendant cette lecture, le service fait relire la
bibliothèque si rien ne l'a encore fait, et la phrase attend cette relecture.
Pendant cette attente, une piste ou une station touchée se joue sans l'attendre ; une autre
phrase l'attend aussi. La dernière demande l'emporte : la phrase du téléphone,
une fois résolue, ne remplace pas une file demandée après elle, piste, station
ou phrase.

**R12 — Les compléments départagent les homonymes.** Sous le focus album, un
artiste isolé par l'hôte (`EXTRA_MEDIA_ARTIST`) écarte les albums d'autres
artistes : « Greatest Hits » de Foo Fighters ne joue pas celui de Queen. Sous
le focus morceau, l'artiste et l'album isolés écartent de même les autres
morceaux. Si l'indice n'écarte pas tout, il s'applique ; s'il écarte tout, il
est ignoré — l'hôte découpe parfois mal la phrase, et mieux vaut un homonyme
que rien.

**R13 — Une station demandée joue la station.** Sous le focus radio
(`MediaStore.Audio.Radio.ENTRY_CONTENT_TYPE`), la phrase se cherche parmi les
stations du compte ouvert, lues à ce moment (D20 de `docs/radios.md`) : la
station dont le nom **est** la phrase, à défaut la première dont le nom
**commence par** elle, à défaut la première qui la **contient** — sur la forme
comparable de R2, dans l'ordre du serveur. Elle se joue seule (D10), après la
lecture de sa liste s'il y a lieu (D18). Sans compte, sans station qui
convienne, ou si le serveur ne répond pas, le focus n'est pas satisfait : la
demande retombe sur R8 et R14, dont la dernière étape souffre une lettre
d'écart.

**R14 — Sans focus, une station passe après les noms exacts de la
bibliothèque.** L'ordre de R8 devient :

1. à 3. les étapes exactes de R8 (album, artiste, morceau dont le nom **est**
   la phrase) ;
4. une station dont le nom **est** la phrase ;
5. à 7. les étapes 4 à 6 de R8 ;
8. une station dont le nom commence par la phrase, puis qui la contient ;
9. l'étape 7 de R8, un artiste et un nom dans la même phrase (R17) ;
10. la station dont le nom entier est **à une lettre** de la phrase, si elle est
   la seule.

La dixième étape rattrape une faute de la reconnaissance vocale. Relevé le
25/12 au micro du Desktop Head Unit : « Joue la radio RTS La Première » arrive
sous la forme « RTL La Première », sans focus radio, et rien ne jouait. Une
lettre changée, ajoutée ou retirée suffit, sur la forme comparable de R2. La
tolérance est étroite, parce qu'elle ne s'appuie sur aucun mot sûr :

- elle ne vaut que si **rien d'autre** n'a répondu, ni dans la bibliothèque ni
  parmi les stations ;
- le nom de la station compte **au moins dix lettres** : une faute sur dix au
  plus. Dans un nom court, une lettre fait une autre station : « RTL 2 » ne joue
  pas « RTS 2 », ni « RTL Info » « RTS Info » ;
- **un chiffre n'est jamais une faute** : « France Bleu 1 » et « France Bleu 2 »
  sont deux stations ;
- **deux stations à une lettre** de la phrase ne se départagent pas : rien ne
  joue (R9).

Les stations ne se lisent que si aucune des trois premières étapes ne trouve
de résultat, et qu'un compte est ouvert : une phrase qui nomme un album de l'appareil
ne part pas sur le réseau. « Joue FIP » joue la station FIP plutôt que le
premier morceau dont le titre contient « fip ».

**R15 — Une file demandée pendant l'attente l'emporte, d'où qu'elle vienne.**
Une phrase qui attend les stations, ou une station dont la liste se lit (D18),
peut attendre le réseau plusieurs secondes, et non plus seulement la première
lecture de la bibliothèque (R11). Toute file posée par `onSetMediaItems` dont
la résolution n'est pas immédiate se compte comme une demande ; quand elle
aboutit, elle ne remplace la file que si aucune autre n'a été demandée
entre-temps, piste, station ou phrase, par la voiture ou par le téléphone. Sinon
Media3 ignore la demande, comme en R9. La vérification et le remplacement se
font sur le fil de la session, d'un seul tenant : Media3 pose la file dans le
même passage quand le résultat arrive sur ce fil.

**R16 — L'Assistant doit nous être visible pour être écouté.** Dans la voiture,
la phrase dite au micro ne vient pas d'Android Auto mais de l'application Google
(`com.google.android.googlequicksearchbox`), qui parle à la session sans se lier
au service. Media3 cherche son paquet avant de lui faire confiance
(`MediaSessionManager.isTrustedForMediaControl`) ; depuis Android 11, un paquet
qui ne nous est pas visible est introuvable. Le contrôleur est alors en lecture
seule, et la demande est écartée avant d'atteindre l'application. Le manifeste le
déclare donc dans `<queries>`. Vu sur un Galaxy Z Flip 8, le 25/12 : sans la
ligne, aucune phrase n'arrive ; avec elle, l'Assistant est de confiance et
« Twice » joue. Aucun autre paquet n'est déclaré : il faudrait d'abord l'avoir vu
écarté.

**R17 — Une phrase peut nommer un artiste et ce qu'il joue.** « TWICE Magical »
ne trouvait rien : le moteur de R2 compare la phrase entière à chaque champ. Relevé
le 26/12 au micro du Desktop Head Unit, où « TWICE » et « Magical » seuls jouent.
La phrase se partage donc en deux noms, un artiste et un album ou un artiste et
un titre, dans les deux ordres.

La comparaison se fait **mot à mot**, sur la forme comparable de R2 : un mot est
une suite de lettres ou de chiffres, avec les signes qu'ils portent ; la
ponctuation et les emojis ne comptent pas. Les deux noms expliquent **toute** la
phrase :

- l'artiste y est en entier, au début ou à la fin : celui du morceau ou celui de
  l'album, tel qu'il est tagué ;
- le reste **est** le titre, ou en est le début, par mots entiers : « TWICE
  Strategy » trouve « Strategy (feat. …) ». « TWICE bonjour » ne trouve rien, et
  « TWICE Mag » non plus.

Un mot de liaison peut relier un titre à l'artiste qui le suit : de, du, des, d',
par, by. Il compte d'abord comme un mot du nom, et ne s'ignore qu'ensuite :
« Stand By Oasis » joue « Stand By » si Oasis en a un, « Stand » sinon.

Quand la phrase se partage de plusieurs façons, elles s'essaient dans cet ordre :
le nom d'artiste le plus long (« De Palmas » avant « Palmas »), puis l'artiste
qui ouvre la phrase, puis celui qui la ferme, et enfin le mot de liaison ignoré.
Un titre qui **est** le reste, dans n'importe lequel de ces partages, passe avant
un titre qui ne fait que **commencer par** lui. Dans un même partage, l'album
passe avant le morceau, comme en R8 ; « Album inconnu », le libellé des pistes
sans tag, n'est pas un album qu'on nomme. Un album joue ses pistes. Un titre joue ce qu'il jouerait dit seul
(R7), les morceaux de l'artiste nommé d'abord : un titre que plusieurs ont chanté
commence par le sien.

L'étape ne sert que si rien d'autre ne répond : aucune phrase que R8 ou une
station du compte satisfait déjà ne change de résultat. Elle passe donc après
les stations dont le nom contient la phrase, qui la reprennent mot pour mot, et
avant la station mal entendue (R14), qui suppose une faute là où le partage
explique tout. Seule une phrase qui ne trouvait que cette station-là peut
maintenant jouer un morceau.

Sous un focus dont les compléments manquent ou ne trouvent rien, la phrase
entière retombe sur R8, et donc ici.

## Ce qui n'est pas fait

- La **liste de résultats** que la voiture affiche quand on tape une recherche
  (`onSearch`, `onGetSearchResult`) : seule la lecture directe est servie.
- **Un artiste que la phrase n'écrit pas comme son tag** échappe à R17 : « Help
  des Beatles » ne trouve pas « The Beatles », ni « TWICE Strategy » un morceau
  tagué « TWICE, Megan Thee Stallion » sans artiste d'album. De même un album
  sans artiste d'album dont les pistes ont plusieurs artistes : seuls ses
  morceaux se trouvent.
- **Trois noms dans la même phrase** — un titre, un album et un artiste — ou un
  mot de plus — « la chanson Magical de TWICE » — ne trouvent rien.
- **Une phrase que R17 explique attend les stations** quand un compte est ouvert,
  comme toute phrase sans nom exact (R14) : une station peut porter ce nom.
- **Le focus ne départage pas R17** : « Strategy de TWICE », sous le focus morceau
  mais sans compléments, joue l'album du même nom, comme R8.
- L'écran de recherche ne partage pas la phrase : R17 ne vaut que pour la voix.
- **Aucun message** quand rien n'est trouvé (R9).
- Une file se compte quand Media3 la confie à `onSetMediaItems`, pas à son
  arrivée : Media3 fait attendre les commandes d'un même contrôleur derrière la
  précédente, mais pas une phrase. Deux stations touchées à la suite pendant
  que la première attend le rendu (quelques millisecondes au démarrage à
  froid), puis une phrase : la seconde station se compte après la phrase, qui
  s'efface à tort. Le seul rappel à l'arrivée, `onPlayerCommandRequest`, est
  déprécié.
- Un service **démarré sans la permission** audio — lié par la voiture avant
  qu'elle soit accordée, ou par une lecture du serveur (titre, radio,
  épisode) — garde une bibliothèque vide après l'accord, jusqu'à ce que
  l'application passe au premier plan, qu'une phrase arrive ou que l'arbre
  change : elle se relit alors, une fois. La navigation dans la voiture partage
  ce vide, indépendamment de la recherche. Une phrase dite avant l'accord, la
  première lecture finie, ne trouve rien (R9) si elle atteint ce service :
  depuis la voiture, ou depuis le téléphone quand une lecture du serveur a déjà
  lié l'application. Elle n'est pas gardée pour après.
- **Non éprouvé** : la commande réservée aux contrôleurs de confiance (R10).
  Ceux des tests ont l'UID de l'application, et le sont tous. L'effet de R16 ne
  s'éprouve pas non plus : un test tient la ligne du manifeste, rien d'autre. De
  même, l'intention illisible n'est
  éprouvée qu'avec un `Bundle` mal formé lu sous l'API 36, pas avec le
  `Serializable` inconnu qui ferait tomber les API 26 à 32.
- Rien de tout cela n'a été vu **dans une vraie voiture**. Sur le Desktop Head
  Unit, le 25/12, une phrase dite au micro qui nomme un artiste a joué ses
  pistes ; la dixième étape de R14 n'y a pas encore été rejouée, ni R17. Sous
  Robolectric, le trajet d'une phrase est éprouvé sur la vraie chaîne Media3 ;
  les règles de choix le sont surtout sur la fonction seule.
