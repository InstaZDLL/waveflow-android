# Les radios du serveur

Règles arrêtées **avant le code**, comme celles du déplacement dans un
transcodage et des écoutes envoyées au serveur. Chaque règle dit ce qu'on doit
observer, pour pouvoir s'éprouver par un test. Une règle qui change se change
ici d'abord.

Issue #156. Ce qui est dit du serveur a été lu dans son code
(`src/api/radio.rs`, `src/services/radio/mod.rs`,
`src/services/model/personal.rs`) et dans `docs/guides/api-v2-guide.md`
(« Internet radio »), au commit `0d378edf`. Les choix visibles ont été
tranchés par le mainteneur le 10/12.

## Ce que le serveur offre

- `GET /api/v2/radio-stations` : les stations du compte, triées par nom, en un
  seul tableau, sans pagination (500 au plus par compte). Chacune porte `id`,
  `name`, `stream_url`, `homepage_url`, `image_url`, `artwork_hash`,
  `created_at`, `updated_at`.
- `POST`, `PUT` et `DELETE` gèrent la liste. **L'application ne s'en sert
  pas** : on ajoute, modifie et supprime une station depuis le bureau ou le
  client web.
- **Le serveur ne se connecte jamais au flux.** Il vérifie que `stream_url` est
  une adresse `http` ou `https` absolue, la garde telle qu'elle a été tapée et
  la rend. C'est le lecteur qui joint la station : une station hors ligne
  échoue dans le lecteur, pas dans une réponse.
- Seule l'image passe par le serveur : il la télécharge une fois et la rend en
  `artwork_hash`, qui se lit par `/api/v2/artwork/{hash}`, comme une pochette.
- Une station n'est pas une « donnée personnelle » au sens de la
  synchronisation : ni identifiant d'opération ni `/sync/changes`.

## Les règles

### La liste

**D1. Les radios se lisent dans l'écran Serveur de la Bibliothèque**, sous la
première de ses deux pastilles, « Radios », sur laquelle il s'ouvre ; elle
était la troisième tant que l'écran portait les albums et les artistes du
serveur (`docs/bibliotheque-unifiee.md`, U23). La barre du bas ne change pas,
ni le sélecteur de la Bibliothèque.

**D2. La liste vit en mémoire, sans table Room.** Elle se relit chaque fois que
la vue « Radios » s'ouvre. Pendant cette relecture, l'ancienne liste reste
affichée, et un échec ne l'efface pas. Elle se
vide à la déconnexion et se relit quand un autre compte s'ouvre.

**D3. Une station sans `artwork_hash` montre la pochette par défaut de
l'application**, tirée de son nom. Aucune adresse d'image n'est construite
pour elle. L'image d'une station n'est jamais demandée à son propre hôte,
seulement au serveur.

### Le flux

**D4. Une radio se joue depuis son adresse, sans passer par le serveur.** Son
`mediaId` est `radio:<id>`, son URI est `stream_url` telle qu'OkHttp la lit :
ni marqueur `waveflow://`, ni ticket. Le `mediaId` suffit à reconnaître une
radio, sans consulter aucune liste (`estUneRadio`). Une station dont l'adresse
n'est pas `http` ou `https` absolue est écartée dès la lecture de la liste : le
serveur n'en garde pas d'autres, mais une réponse altérée en route ferait lire
une adresse locale ou un marqueur de piste par la chaîne du serveur. Le lecteur
reçoit l'adresse sous la forme qu'OkHttp en écrit, et non la chaîne brute :
OkHttp tolère des blancs autour, `https:hote` ou `https:///hote`, que le lecteur
ne saurait pas ouvrir. L'adresse validée est ainsi celle qui est jouée.

**D5. Le flux d'une radio ne reçoit aucun jeton WaveFlow** : ni en-tête
`Authorization`, ni ticket, ni cookie. Après une redirection non plus. La
station est un hôte tiers, choisi par un utilisateur.

**D6. Le flux d'une radio ne passe pas par le cache.** Un flux sans fin
remplirait les 200 Mo et chasserait les pistes du serveur déjà lues. Media3
n'écrit pas de lui-même un flux progressif sans longueur
(`FLAG_DONT_CACHE_IF_LENGTH_UNKNOWN`) ; une station qui annonce un
`Content-Length` y entrerait pourtant. Le lecteur reconnaît donc une station
à son identifiant (`radio:`), et lui donne sa propre fabrique de sources, qui
ne lit que par la source HTTP des radios : rien de ce qu'elle charge ne
passe par la chaîne des pistes du serveur, ni par son cache, ni par son
résolveur de tickets. L'application ne pose d'adresse `http` ou `https`, et
de HLS, que pour une station : un tel élément sans identifiant de station,
qu'un autre contrôleur aurait posé, se lit de même. Le cache n'admet ainsi
que les pistes du serveur, et un HLS désigné par un autre schéma
(`file://`, `content://`) échoue sans être lu.

**D7. La redirection de `http` vers `https` est suivie** (et l'inverse), ce
que la source HTTP de Media3 refuse par défaut. Une station en `http` en clair
se joue : `network_security_config.xml` autorise déjà le clair. Une station
sur le réseau local se joue aussi, et une redirection vers lui est suivie : un
Icecast maison est un usage légitime d'un serveur auto-hébergé, et la source
d'une radio n'emporte rien de WaveFlow (D5) qu'une redirection ferait fuir.

### Ce qu'une radio ne laisse pas

**D8. Une radio ne laisse aucune trace d'écoute.** Elle n'envoie ni écoute
(`docs/ecoutes-vers-le-serveur.md`, N1), ni signal « en cours » (N14). Elle
n'incrémente aucun compteur d'écoute et n'entre pas dans l'historique local,
même après vingt secondes.

**D9. Jamais de signet pour une radio.** Elle n'a pas de durée : aucun seuil
de durée ne doit la faire tomber dans les signets automatiques du lot 18
(#155). Elle s'exclut **par son `mediaId`** (`radio:`, D4, `estUneRadio`), et
non par une durée inconnue ou nulle, qu'une piste transcodée peut avoir aussi.
Les signets du lot 18 ne prennent que les pistes du serveur, `remote:` : une
radio n'en pose, n'en lit ni n'en efface jamais, et n'a ni cœur ni note, faute
d'être une entité du serveur (D29 et D24 de `docs/donnees-personnelles.md`).

### La lecture

**D10. Jouer une radio remplace la file** par cette seule station. Rien ne se
joue avant ni après elle. L'écran Serveur n'est pas gardé par la permission
audio, qui seule fait lier le service : sans elle, la station touchée lance
elle-même la liaison et se joue dès qu'elle est établie. Si la liaison échoue,
la station attendue est perdue et le lecteur le dit (« Le lecteur n'a pas pu
démarrer : réessayez. ») ; la tentative ratée ne verrouille pas la suivante, et
toucher de nouveau la station la relance.

**D11. Une radio ne se déplace pas.** La session ne lui offre ni
`COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM`, ni déplacement avec rang
(`COMMAND_SEEK_TO_MEDIA_ITEM`), ni avance ni recul, ni piste précédente ou
suivante, même si son format se prêterait à un déplacement. La notification et
Android Auto n'affichent donc pas de barre de déplacement. Seul reste le retour
à la position par défaut, qui ne choisit aucune position : la session s'en sert
pour relancer d'un appui sur Lecture un flux que la station a terminé.

**D12. Une radio se joue à ×1.** La vitesse choisie reste dans les réglages et
reprend sur la piste suivante. À ×1,5, un direct se viderait et rechargerait
sans fin. Une autre vitesse demandée par un contrôleur pendant le direct est
ramenée à ×1, y compris quand la préférence vaut déjà ×1 et qu'un contrôleur
avait réglé la piste d'avant autrement. La feuille de vitesse du lecteur,
ouverte quand une station démarre, se ferme ; celle de la minuterie reste.
La répétition suit la même règle : suspendue pendant le direct, elle revient dès
qu'il cesse, avec la piste suivante ou la file vidée. Sans cela, une station
qui termine son flux se rouvrirait en boucle, le bouton de la répétition grisé.
Un contrôleur ne la règle pas non plus pendant le direct (la commande est
retirée, comme les déplacements) : ce qui revient est le réglage d'avant la
radio.

**D13. Le titre diffusé (ICY) s'affiche, sans jamais toucher à la lecture.**
Dans la notification et Android Auto, le titre est le morceau annoncé par le
flux (`StreamTitle`), ou le nom de la station tant qu'il n'en annonce aucun, et
le sous-titre est le nom de la station. Un titre vide annoncé
(`StreamTitle=''`) rend son nom à la station ; une annonce sans `StreamTitle`
garde le titre d'avant. Un changement de titre ne change que
les métadonnées : ni nouvelle requête, ni changement de piste, ni pause. Le
titre d'une station ne vaut que pour elle : celle qui la suit dans la file
montre son nom jusqu'à son propre titre.

**D14. Reprendre après une pause revient au direct.** La lecture rouvre le
flux au lieu de rejouer un tampon vieux de plusieurs minutes. Le premier
lancement d'une station n'ouvre le flux qu'une fois, et la reprise aussi : elle
repart de la position par défaut. Préparé à la position de la pause, un flux
qu'on ne peut déplacer ramène ce déplacement à zéro et relance son chargement
(`ProgressiveMediaPeriod.seekToUs`, Media3 1.11.1) : le flux s'ouvrait deux fois.
Seule la source mise en pause se rouvre : une autre station, ou la même posée
de nouveau, ouvre déjà son flux, mais une station ajoutée à la file par un
contrôleur laisse son tampon à celle en pause, qui se rouvre.

**D15. Une coupure se reprend d'elle-même, par la reprise de Media3, et
finit en panne en un temps borné.** Le principe : on se sert de ce que Media3
fait nativement quand cela suffit, et l'on n'ajoute un mécanisme WaveFlow que
devant une limite démontrée par un test.

- Media3 tient un flux sans longueur ni durée pour un direct : coupé, il le
  rouvre depuis le début, sans erreur ni changement de piste. Aucune règle des
  transcodages ne s'en mêle : R25 ne vaut que pour une adresse du serveur.
- Pendant la reprise, le tampon vidé, le lecteur est « en chargement »,
  lecture demandée, dans la session comme à l'écran (« En attente du flux »,
  D17).
- Une station muette rend la panne. Media3 rouvre un direct qui ne rend rien
  sept fois : une réouverture, puis six relances à 0, 1, 2, 3, 4 et 5 s
  d'écart (`DefaultLoadErrorHandlingPolicy` de media3 1.11.1 : le délai
  `min((n − 1) × 1 s, 5 s)`, et `DEFAULT_MIN_LOADABLE_RETRY_COUNT_PROGRESSIVE_LIVE`,
  six, dépassé). Mesuré : **la panne tombe 15 s après la première
  réouverture** quand la station refuse aussitôt chaque liaison, ou à la fin
  du tampon si elle est plus tardive.
- Une station qui accepte la liaison sans jamais répondre fait en plus
  attendre chaque tentative jusqu'aux délais de la source HTTP de Media3
  (`DEFAULT_CONNECT_TIMEOUT_MILLIS` et `DEFAULT_READ_TIMEOUT_MILLIS`, 8 s
  chacun). Ce cas n'est pas mesuré : par le calcul, sept tentatives de 16 s au
  plus et les 15 s de délais, **un peu plus de deux minutes au pire**.
- **La limite démontrée, et le seul mécanisme ajouté.** Media3 remet son
  compte à zéro dès qu'une liaison a livré du son. Une station qui livre une
  seconde puis coupe, sans cesse, était rouverte chaque seconde, sans fin
  (119 ouvertures en deux minutes, rien d'entendu, aucune erreur). La
  politique d'erreurs du lecteur compte donc les coupures rapprochées d'une
  même station, à moins de 30 s l'une de l'autre, et rend la panne à la
  huitième : le moment même où Media3 renonce à une station muette. Une
  liaison qui a tenu 30 s remet le compte à un.
- Ce compte appartient à une lecture. Une station choisie de nouveau, même
  celle qui jouait, ou relancée après sa panne, repart avec un compte neuf :
  épuisée puis touchée aussitôt, elle se reprend d'une coupure brève. Les
  réouvertures de Media3, elles, ne le remettent pas : le lecteur ne repasse
  pas par l'arrêt et sa file ne change pas.

**D16. Une reprise ne relance jamais la lecture.** Elle rouvre le flux, rien
d'autre : une radio arrêtée pendant une reprise ne se rouvre plus, une autre
station ne fait plus rouvrir la précédente, et une radio mise en pause reste
en pause quand son flux revient. C'est ce que fait Media3 : l'arrêt et le
changement de piste abandonnent le chargement en cours, et la pause ne touche
que la lecture.

### L'écran

**D17. Le lecteur dit « En direct » à la place du curseur.** Pas de durée ni
de boucle A-B. Pas de pastille de vitesse ni de qualité, pas de paroles. La
station en grand, le titre diffusé dessous, ou « En direct » tant qu'elle n'en
annonce aucun. Tant que le lecteur attend le flux, la rangée dit « En attente
du flux ». La minuterie de veille garde sa pastille. Le précédent, le
suivant, l'aléatoire et la répétition restent à leur place, grisés ; la
pochette n'est qu'une image, sans appui, balayage ni action d'accessibilité.
Une police agrandie tronque « En attente du flux » plutôt que la pastille de
veille. Le mini-lecteur et le panneau
latéral suivent les mêmes règles.

Une panne se dit d'une station, pas du serveur : « La station ne répond
pas. », ou « Le flux de cette station n'a pas pu être lu. » pour un format
que l'application ne lit pas.

### Les listes `.pls` et `.m3u` (#160)

**D18. Une station dont l'adresse est une liste joue la première adresse
jouable de cette liste.** Beaucoup de stations publient un `.pls` ou un `.m3u`
qui renvoie au vrai flux ; le serveur l'accepte comme `stream_url` sans le
lire (D4).

- Une liste se reconnaît au **suffixe du chemin** de l'adresse, `.pls` ou
  `.m3u`, sans tenir compte de la casse. Une adresse sans ce suffixe n'est
  jamais sondée : une station en `/stream` n'ouvre toujours son flux qu'une
  fois (D14). Une liste servie sous une adresse qui ne le dit pas
  (`/listen?format=pls`) n'est donc pas lue, et échoue comme un format
  illisible.
- La session lit la liste **avant de poser la file**, dans
  `onAddMediaItems` : par l'application, par Android Auto ou par une phrase,
  la station passe par le même chemin. Le lecteur ne reçoit que l'adresse
  trouvée.
- La liste se lit **par la même source que le flux** (`fluxDesRadios`) : sans
  jeton WaveFlow ni cookie (D5), en suivant les redirections d'un protocole à
  l'autre (D7). Seuls ses 64 premiers Kio sont lus, en dix secondes au plus,
  en plus des délais de connexion et de lecture de la source : une adresse en
  `.m3u` qui serait un flux sans fin, ou une liste qui arrive au
  goutte-à-goutte, ne fait pas attendre la session. Une liste trop lente
  compte comme illisible. Deux listes au plus se lisent à la fois, les
  autres attendent leur tour : une file de centaines de stations, qu'un
  contrôleur quelconque peut poser, n'occupe pas les fils d'entrée-sortie
  de l'application. Une nouvelle demande — une pose, un ajout à la file ou
  une phrase — annule les listes de la précédente qui attendent encore leur
  tour : elles ne se lisent plus, et ne retardent pas celles qui suivent.
  Celles déjà en lecture finissent, et une demande résolue ne change la file
  que si aucune autre n'est arrivée depuis. Cela
  vaut pour la demande d'un autre contrôleur, ou pour une phrase : Media3
  ne passe la demande suivante d'un même contrôleur qu'une fois la
  précédente résolue, et son seul rappel d'avant, `onPlayerCommandRequest`,
  ne distingue pas une pose d'un ajout. Quand la limite coupe la liste, sa dernière ligne,
  inachevée, est écartée : `…/flux.mp3` coupé après `/flux` serait une autre
  adresse valide. Les lignes reçues en entier restent, et la dernière aussi
  quand la liste finit pile à la limite.
- Une liste qui commence par `[playlist]` est un PLS : ses entrées `FileN=`
  se prennent dans l'ordre de leur numéro, celles sans adresse (`File1=`)
  écartées. Toute autre est un M3U : ses lignes
  non vides qui ne commencent pas par `#`, dans l'ordre. Une entrée relative
  se lit par rapport à l'adresse de la liste, redirections suivies. La
  première entrée `http` ou `https` est retenue, sous la forme qu'OkHttp en
  écrit, comme l'adresse d'une station (D4) ; les autres schémas sont écartés.
- Une entrée qui est elle-même une liste se lit à son tour, **trois listes au
  plus** : une liste qui renverrait à elle-même ne fait pas tourner la
  session.
- La station garde son `mediaId`, son nom et son image ; seule son adresse
  change. L'adresse trouvée vaut pour toute la lecture : la reprise après une
  pause (D14) et celle d'une coupure (D15) la rouvrent, sans relire la liste.
  Choisie de nouveau, la station relit sa liste.
- Une liste injoignable, illisible ou sans entrée jouable laisse la station
  telle quelle : le lecteur l'ouvre et échoue comme aujourd'hui (« La station
  ne répond pas. », ou « Le flux de cette station n'a pas pu être lu. »).
- Une adresse HLS (`.m3u8`), celle de la station ou celle que sa liste donne,
  se joue en HLS (D24). Une liste `.m3u` qui est elle-même une liste de
  lecture HLS n'est pas une liste de stations : voir D24.

### Android Auto (#161)

**D19. Une section « Radios » à la racine de la voiture, tant qu'un compte
est ouvert.** Elle suit les playlists et précède « Toutes les pistes ». Sans
compte, elle n'est pas montrée : la place manque à la racine (D21), et une
section qui ne peut rien lister n'y a pas sa place, comme celle des playlists
quand il n'y en a aucune. Elle apparaît quand un compte s'ouvre, disparaît
quand il se ferme, et les navigateurs abonnés en sont prévenus (D22). Choix
tranché par le mainteneur le 12/12 : la section ne s'affiche pas sans compte.
Demandée par son identifiant, elle se résout pourtant en tout temps, et dit
sans compte pourquoi elle ne liste rien (D20) : une voiture qui s'y réabonne au
démarrage, avant que la session ne soit relue, n'est pas refusée.

**D20. La section liste les stations du compte, relues à chaque ouverture.**
Comme dans l'écran Serveur (D2), sans table Room : la première page demandée
(`page` 0) relit `GET /api/v2/radio-stations`. Les pages suivantes se
découpent dans ce que cette lecture a rendu, tant que le compte n'a pas
changé ; à défaut, elles relisent. Après une lecture en échec, elles sont
vides. Une lecture qui se termine sous un autre compte que celui qui l'a
lancée ne se rend pas : elle est refaite pour le compte ouvert. De même
pour une réponse d'un autre compte, même s'il a été rouvert depuis : un
jeton refusé se renouvelle et la requête repart sous la session du moment,
qui a pu basculer vers un autre compte du même serveur. Le catalogue dit
quel compte a répondu. Le service de lecture accepte tout contrôleur : une
seule lecture est en vol par compte, et un passage A, B, puis A la retrouve
pendant qu'elle court ; une ouverture moins de cinq secondes
après la dernière lecture du compte la rend sans relire. Une application qui
demanderait la section en boucle ne multiplie pas les requêtes avec jeton. Les pages suivent la demande de l'hôte
(`page`, `pageSize`) ; une page hors bornes est vide, comme pour les autres
nœuds.

- Chaque station est une feuille jouable `radio:<id>`, ni navigable, avec le
  nom de la station et l'image que sert le serveur (D3). Comme une piste de
  l'arbre, elle n'a pas d'URI : la session la retrouve quand l'hôte la
  demande, dans la dernière liste lue ou en la relisant, puis lit sa liste
  s'il y a lieu (D18). Une station qui n'existe plus ne change pas la file.
  Une station dont le compte se ferme, ou change, pendant que sa liste se
  lit ne la change pas non plus : touchée dans la voiture, demandée de la
  voix, posée ou ajoutée à la file. Le compte se compare sur le fil du
  lecteur, juste avant que la file ne se pose ou que l'ajout ne se fasse :
  la liste se lit sur un autre fil, et un compte fermé pendant cette
  lecture comme après elle ne laisse pas passer la station.
- La lancer remplace la file par elle seule (D10).
- Si la lecture échoue, ou qu'aucun compte n'est ouvert quand l'hôte la
  demande, la section rend **un seul nœud**, en première page, ni navigable
  ni jouable, qui dit pourquoi : « Aucun compte ouvert », avec « Connectez-vous
  à votre serveur depuis le téléphone. » en sous-titre ; sinon la phrase de
  l'écran Serveur, « Session expirée. Reconnectez-vous. », « Serveur
  injoignable. » ou « Le serveur n'a pas pu répondre. ».

**D21. La racine reste dans la limite de l'hôte, sans la lire.** Android Auto
annonce combien d'enfants de la racine il montre
(`MediaConstants.EXTRAS_KEY_ROOT_CHILDREN_LIMIT`, quatre d'ordinaire) ; ceux
de trop sont « omis ou rendus moins visibles ». Avec des playlists et un
compte ouvert, la racine en a cinq : c'est le dernier, « Toutes les pistes »,
qui en pâtit. Les albums et les artistes y mènent aussi, et une liste de
milliers de pistes se parcourt mal au volant.

**D22. Les navigateurs abonnés apprennent l'ouverture et la fermeture d'un
compte**, et seulement elles pour la section des radios : une relecture
réseau à chaque changement de la bibliothèque de l'appareil serait du gaspillage.
Le registre des nœuds suivis reste une liste de candidats : c'est la session
qui dit qui suit encore un nœud. L'annonce ne relit rien : elle donne le
nombre que la dernière lecture du compte connaît, un pour le nœud qui dit
pourquoi la section est vide, et, sans lecture encore, le nombre que Media3
réserve à l'inconnu (`Int.MAX_VALUE`), et non zéro.

**D23. Une station se demande aussi de la voix**, par son nom. Les règles sont
celles de `docs/recherche-vocale.md`, R13 et R14.

### Le HLS (#160)

**D24. Une station HLS se joue en direct, avec les règles de toutes les
radios.** Le module HLS de Media3 (`media3-exoplayer-hls`, de la même version
que les autres modules) est une dépendance ; `DefaultMediaSourceFactory` le
trouve de lui-même.

- **Reconnaître le HLS.** Une adresse dont le chemin finit par `.m3u8` est du
  HLS : Media3 le reconnaît à ce suffixe, sans tenir compte de la casse
  (`Util.inferContentType`), et aucun type MIME n'est posé. Une liste `.m3u`
  dont une ligne commence par `#EXT-X-`, balise propre au HLS (RFC 8216), est
  une liste de lecture HLS et non une liste de stations : ses entrées sont des
  segments ou des variantes, qui ne se jouent pas seuls. La station se joue
  alors sous l'adresse de cette liste, avec le type MIME du HLS
  (`application/x-mpegURL`) que son suffixe ne dit pas à Media3. Une adresse
  HLS qui ne dit rien de tel (`/live?format=hls`) n'est pas reconnue, et
  échoue comme un format illisible.
- **Aucun jeton, aucun cache, aucun fichier (D5, D6).** La liste de lecture,
  ses relectures, le segment d'initialisation et chaque segment passent par
  la source des radios (D6) : sans jeton, hors du cache, même si chaque
  segment annonce sa longueur. La liste vient d'un hôte tiers, et ses
  entrées peuvent porter un autre schéma : la source HTTP de Media3 n'ouvre
  qu'une adresse `http` ou `https`. Une entrée `file://`, `content://` ou
  `waveflow://` ne lit donc ni un fichier de l'appareil ni une piste du
  serveur : la station échoue en erreur d'entrée-sortie, sans rien lire.
  Éprouvé pour `file://` : Media3 échoue sur la conversion de la connexion
  en connexion HTTP, sans relance, et l'écran dit « Le flux de cette station
  n'a pas pu être lu. ». Lu dans le code de Media3, pas éprouvé : un schéma
  que Java ne connaît pas (`content://`, `waveflow://`) échoue dès la
  lecture de l'adresse (`MalformedURLException`), rangée en échec de
  connexion, et l'écran dit « La station ne répond pas. ».
- **Aucun déplacement (D11).** Un direct HLS offre une fenêtre où Media3
  saurait se déplacer ; la session ne l'offre pas plus que pour un autre
  flux : les commandes sont retirées d'après l'identifiant de la station, pas
  d'après le format.
- **Le titre (D13).** Un flux HLS n'a pas d'ICY : son titre arrive dans un
  cadre ID3 (`TIT2`), que Media3 rend comme une métadonnée. Il s'affiche
  comme le `StreamTitle` d'ICY ; les autres cadres (l'artiste, `TPE1`) ne
  disent rien du titre. Sans titre annoncé, la station montre son nom.
- **La reprise après une pause (D14).** En pause, Media3 continue de relire
  la liste et de charger les segments qui paraissent : repris tel quel, il
  jouerait son tampon, aussi loin derrière le direct que la pause a duré. La
  reprise de D14 s'applique sans rien de propre au HLS : elle relit la liste
  et repart de la position par défaut, au début de la fenêtre publiée, dont
  elle redemande les segments, même déjà chargés.
- **Les coupures (D15).** Media3 relance de lui-même une liste ou un segment
  qui échoue, selon sa politique par défaut, et rend la panne au-delà de ses
  relances. Le compte des coupures rapprochées d'une station (D15) ne prend
  que les chargements de son, pas les relectures de la liste : relue toutes
  les quelques secondes sous la même adresse, une liste refusée une fois sur
  deux, puis servie à la relance, aurait mis la station en panne à sa
  huitième relecture refusée, alors qu'elle jouait. Chaque segment a son
  adresse : ses relances s'y comptent, mais Media3 y renonce avant la
  huitième.
- **Le retard sur la fenêtre.** Une liste de lecture en direct ne garde que
  ses derniers segments. Un lecteur qui a pris trop de retard — une liaison
  qui a calé plus longtemps que la fenêtre — ne trouve plus le segment qu'il
  voulait, et Media3 s'arrête sur `ERROR_CODE_BEHIND_LIVE_WINDOW` sans se
  reprendre. Le lecteur repart alors de la position par défaut, près du
  direct, et se prépare de nouveau, comme le recommande la documentation de
  Media3 : la station continue, sans erreur dans la session. Le rattrapage
  se fait au plus huit fois de suite sans que la station joue entre deux : une
  station toujours hors de sa propre fenêtre ne fait pas relire sa liste sans
  fin, en arrière-plan. Au-delà, l'erreur reste et la station s'arrête comme
  pour une autre panne. Le compte repart de zéro dès qu'elle joue, et dès
  qu'une station est posée, fût-ce la même relancée par l'utilisateur : le
  rattrapage, lui, ne pose rien.
- **Ce qui n'est éprouvé que sur la chaîne de test.** La station factice sert
  des segments fMP4 de PCM, que le moteur audio lit sous Robolectric. Les
  segments MPEG-TS et l'AAC des vraies stations ne s'y décodent pas, et le
  titre ID3 n'y est éprouvé que par l'enveloppe, un cadre `TIT2` reçu comme
  métadonnée, pas par un vrai flux.

## Ce qui n'est pas fait

- Ajouter, modifier ou supprimer une station depuis l'application.
- Une adresse HLS qui ne finit pas par `.m3u8` et n'est pas une liste `.m3u`
  (D24).
- Une liste dont l'adresse ne finit pas par `.pls` ou `.m3u` (D18).
- Une feuille de station ne porte pas son compte : touchée dans une liste que
  la voiture n'a pas encore relue après la bascule vers un autre compte, elle
  joue la station de même identifiant de ce compte-là, s'il en a une. Rien du
  premier compte n'y passe : c'est le compte ouvert qui la lit, avec sa
  session. Le porter dans l'identifiant changerait celui de toutes les
  stations déjà en file ou suivies par la voiture (D20, D22).
- **Non vérifié** : l'image d'une station dans la liste de la voiture. Elle
  est servie par `/api/v2/artwork/`, qui demande le jeton de session ; Media3
  la transmet à l'hôte comme une adresse, qu'Android Auto lit lui-même, sans
  jeton. La notification et l'écran de lecture de la voiture, eux, passent
  par le chargeur d'images de la session, qui le porte.
