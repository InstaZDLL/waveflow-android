# La suggestion du jour

Règles arrêtées **avant le code**, comme celles du déplacement dans un
transcodage. Chaque règle dit ce qu'on doit observer, pour pouvoir s'éprouver
par un test. Une règle qui change se change ici d'abord.

L'algorithme est **porté du bureau** : `waveflow_core::home_suggestion`
(`src-tauri/crates/core/src/home_suggestion.rs`) pour l'arithmétique, ses
requêtes dans `commands/home_suggestion.rs`, l'interface dans
`src/lib/tauri/homeSuggestion.ts` et `useHomeSuggestion.ts`. Ce qui ne se
transpose pas est écrit à la fin, dans « Les écarts avec le bureau ». Issue #95 ;
la source du serveur (S8, S18 à S26) vient de l'issue #103.

## Le problème

L'accueil du bureau pose, sous son canevas, une bande : **un morceau et la
raison pour laquelle on le propose**. Le client Android n'avait pas l'algorithme
qui la nourrit ; l'accueil de la #94 l'avait donc laissée de côté plutôt que d'en
inventer un.

## Ce qu'Android a pour la nourrir

- **L'historique d'écoute** (`play_history`) : **une ligne par piste**, son
  `mediaId`, le nombre d'écoutes et la date de la dernière. Ce n'est pas un
  journal d'événements comme le `play_event` du bureau. Une écoute y est notée
  après 20 secondes écoutées (`DELAI_ECOUTE_MS`) ; un morceau sauté avant n'y
  laisse rien.
- **La bibliothèque de l'appareil** (`LibraryStore`) : chaque morceau, son
  artiste, son album, sa date d'ajout au MediaStore.
- L'historique note **les deux sources** : `local:<id>` pour un fichier de
  l'appareil, `remote:<id>` pour une piste du serveur. La bibliothèque, elle,
  ne connaît que l'appareil.
- **Le serveur**, quand une session y est ouverte : ses mixes du jour
  (`GET /api/v2/mixes/{id}`), ses pistes voisines
  (`GET /api/v2/similar-songs/{id}`) et le détail d'une piste
  (`GET /api/v2/tracks/{id}`). Il ne sait rien de ce qu'on écoute sur le
  téléphone : Android ne lui envoie aucune écoute. Ses compteurs ne servent donc
  pas ; seul notre historique dit ce qui a été écouté.

## Les règles

### Le tirage

**S1. Trois sortes, qui tournent.** *Oubliée* (un morceau beaucoup écouté puis
délaissé), *Dans l'esprit* (un morceau d'un artiste écouté ces jours-ci),
*Jamais écoutée* (un morceau jamais lancé). Pour le jour `j` et `e` appuis sur
« Autre suggestion », la sorte essayée d'abord est la `((j + e) mod 3)`ᵉ de
cette liste — modulo euclidien, jamais négatif —, puis les deux suivantes dans
l'ordre circulaire, en repli quand la première n'a rien à offrir (une
bibliothèque neuve n'a pas de favori oublié). C'est `kind_order` du bureau.

**S2. Le jour est celui du calendrier de l'utilisateur.** Le nombre de jours
depuis le 1ᵉʳ janvier 1970 de la **date locale** (`LocalDate.toEpochDay`), pas
de la date UTC — comme `localDayIndex` du bureau. Il se lit sur une **horloge
injectée** ; à minuit, un accueil resté ouvert passe de lui-même à la suggestion
du nouveau jour, sans attendre un retour au premier plan. Le fuseau est relu à
chaque lecture de l'horloge, et l'attente de minuit dure une heure au plus :
après un changement de fuseau ou d'heure, le jour suit dans l'heure.
« Autre suggestion » vaut pour le jour que la bande montre.

**S3. Le tirage est stable.** Parmi les `n` pistes de la courte liste, le rang
tiré est `splitmix64(graine) mod n`, la graine mêlant le jour, le nombre d'appuis
et la sorte, en arithmétique non signée sur 64 bits. C'est `pick_index` du
bureau, au bit près : le même jour, le même nombre d'appuis et la même sorte
donnent toujours la même piste.

**S4. La courte liste.** Les 20 premières pistes de la sorte, les meilleures
d'abord, **deux au plus par artiste** — une seule pour *Jamais écoutée* —, pour
que l'artiste le plus écouté ne soit pas toutes les suggestions. Une piste sans
artiste n'est jamais plafonnée. C'est `shortlist` du bureau.

Les candidats de *Oubliée* et de *Jamais écoutée* sont pris dans les 400
premiers du classement, comme les requêtes du bureau (`POOL_LIMIT`).

### Les sortes

**S5. *Oubliée* : écoutée au moins 3 fois, et pas depuis 60 jours.** Classée
par nombre d'écoutes décroissant, puis la dernière écoute la plus ancienne
d'abord, puis l'identifiant de la piste. La raison dit le nombre d'écoutes et le
mois de la dernière ; sans l'un ou l'autre (un fichier abîmé), pas de raison.

**S6. *Dans l'esprit* : un morceau d'un artiste écouté ces deux dernières
semaines, qu'on n'a pas entendu depuis 30 jours.** Les artistes récents sont les
5 qui comptent le plus de pistes **dont la dernière écoute tombe dans les
14 derniers jours** ; à égalité, l'identifiant d'artiste le plus petit. Les
candidats sont leurs pistes dont la dernière écoute date de plus de 30 jours, ou
qui n'ont jamais été écoutées, classées par identifiant de piste. La raison
nomme l'artiste récent dont le morceau vient.

**S7. *Jamais écoutée* : aucune trace dans l'historique.** Une seule par
artiste, la dernière ajoutée (à égalité, l'identifiant le plus petit). Classées
par nombre d'écoutes de leur artiste décroissant — la somme des écoutes de ses
pistes —, puis la plus récemment ajoutée, puis l'identifiant. La raison nomme
l'artiste quand on l'a déjà écouté, sinon la date d'ajout ; un fichier que le
MediaStore ne date pas n'a pas de raison.

### La source

**S8. Deux sources : l'appareil et le serveur.** Une piste de l'appareil est
*disponible* quand elle est dans la bibliothèque chargée ; ses sortes suivent S5
à S7, sur les lignes `local:` de l'historique. Le serveur n'est une source
qu'avec une session ouverte ; ses sortes suivent S19 à S21, sur les lignes
`remote:`. Sans session, l'appareil est seul, et rien n'est demandé au réseau.
Pendant un rechargement du MediaStore, la bibliothèque garde ses morceaux, et la
bande reste. Au premier chargement, elle est vide sans l'être : rien n'est tiré,
rien n'est demandé au serveur, et rien ne s'épingle ; seule une épinglée du
serveur peut revenir (S23). Une bibliothèque illisible suit S26.

### L'épinglage

**S9. Une suggestion tirée est gardée pour sa journée.** Le jour, le nombre
d'appuis, la sorte, la piste et ce que dit la raison sont écrits sur disque. Ils
reviennent tels quels, raison comprise, **tant que la piste reste dans la
bibliothèque** — même une fois écoutée, quand elle ne serait plus tirée dans sa
sorte, et même après un redémarrage de l'application. Une piste disparue fait
tirer de nouveau, et le nouveau tirage remplace l'ancien. Une piste du serveur suit S23.

**S10. Le tirage d'un autre jour est périmé.** Il compte pour zéro appui et rien
d'épinglé : le jour recommence à sa première suggestion.

**S11. « Autre suggestion » ajoute un appui et efface l'épinglée**, en une
seule écriture faite sur ce que le fichier contient au moment d'écrire, et non
sur l'état affiché : deux appuis rapides valent deux appuis. Un nouveau tirage ne
s'écrit que si le fichier porte encore le jour, le nombre d'appuis et l'épinglée
d'après lesquels il a été fait : un appui arrivé entre le tirage et son écriture
n'est pas écrasé par elle, pas plus qu'un tirage du lendemain — fait juste après
minuit — par celui de la veille. Un tirage daté d'un jour que l'horloge n'a pas
encore atteint, d'un côté comme de l'autre, est tenu pour périmé : enregistré, il
ne bloque rien ; à écrire, il ne s'écrit pas.

**S12. Une écriture en échec ne fait rien tomber.** Elle est notée au journal, et
retentée au calcul suivant. La bande garde ce qu'elle montre : l'accueil retient
aussi en mémoire la suggestion qu'il a tirée pour ce jour et ce nombre d'appuis,
et la préfère tant qu'il vit — sans quoi la piste suggérée, une fois écoutée, ne
serait plus tirée —, sauf quand le fichier porte, pour ce jour et ce nombre
d'appuis, une épinglée encore dans la bibliothèque : celle-là passe avant. Une
**lecture** en échec rend « aucun tirage » et reprend trois fois ; au-delà, le
fichier n'est plus relu de lui-même, mais la prochaine écriture réussie le fait
relire — « Autre suggestion » n'écrit jamais dans le vide. « Autre suggestion » reste sans effet
tant que le fichier refuse d'écrire.

### L'affichage

**S13. Rien à suggérer, pas de bande.** Ni cadre vide ni message : quand
ni l'appareil ni le serveur n'ont de candidat — une bibliothèque vide sans
session, par exemple —, il n'y a rien à proposer, et un cadre vide se lit comme
une panne. Une bibliothèque vide avec une session ouverte peut avoir une
suggestion du serveur (S8), et l'accueil la montre (S26).

**S14. La bande se pose sous le canevas**, avant les ajouts récents, comme sur le
bureau : le surtitre « Suggestion du jour », la sorte dans la voix éditoriale,
le titre, l'artiste et l'album (tu quand il porte le nom du morceau), la raison
en troisième encre, puis « Écouter » et, comme le bureau en français, « Autre
suggestion ».

**S15. Les mots d'une suggestion ne changent pas dans la journée.** Chaque sorte
a trois tournures, chaque raison deux ou trois, celles du bureau en français. La
tournure est la `((((j + e) × 7 + id × 13 + sel) mod n) + 1)`ᵉ — positive même
pour un identifiant négatif —, `sel` valant 0 pour la sorte, 1 pour *Oubliée*,
2 pour *Dans l'esprit*, 3 et 4 pour les deux raisons de *Jamais écoutée*.

**S16. « Écouter » joue la piste, puis la bibliothèque à sa suite**, comme un
appui sur un morceau de l'accueil. Une piste du serveur se joue seule (S24).

### Les plafonds

**S17. L'historique lu est borné.** Au plus les 20 000 lignes les plus
récemment écoutées, des deux sources, en une requête. Au-delà, les plus
anciennes sont ignorées : une piste écoutée seulement avant elles pourrait
passer pour jamais écoutée.
La bibliothèque est déjà en mémoire et n'a pas d'autre borne que l'appareil :
chaque sorte filtre puis trie ses candidats en entier, hors du fil principal.
Ceux de *Oubliée* et de *Jamais écoutée* se coupent ensuite à 400 (S4) ; *Dans
l'esprit* n'a pas de coupe, le bureau ne coupant les siens (5 000) que pour
borner sa requête, et la courte liste s'arrêtant de toute façon à 20.

### Le serveur

**S18. La source où l'on écoute passe d'abord.** On compte, dans l'historique,
les lignes dont la dernière écoute tombe dans les 30 derniers jours : `local:`
d'un côté, `remote:` de l'autre. La source qui en a le plus est essayée
d'abord ; à égalité, l'appareil. Pour chaque sorte, dans l'ordre de S1, la
première source puis l'autre, avant de passer à la sorte suivante. Qui écoute
sur l'appareil ne fait donc aucune requête tant que l'appareil a quelque chose à
offrir dans la sorte essayée.

**S19. *Jamais écoutée* du serveur.** Les candidats sont le mix
`never-played` du jour (`limit=20`, avec le décalage horaire de l'appareil),
dans l'ordre du serveur, moins les pistes qui ont une ligne `remote:` dans
l'historique. Une seule par artiste (par son `artist_id` ; une piste sans
artiste n'est jamais plafonnée), puis le tirage de S3. La raison dit la date
d'ajout au serveur ; jamais l'artiste, faute de compter ses écoutes (E9).

**S20. *Dans l'esprit* du serveur.** L'ancre est la ligne `remote:` écoutée le
plus récemment, si elle tombe dans les 14 derniers jours. Les candidats sont
ses voisines (`similar-songs`, `limit=20`), dans l'ordre du serveur, moins
l'ancre et les pistes entendues depuis moins de 30 jours. Deux par artiste au
plus, puis le tirage de S3. Pas de raison (E8).

**S21. *Oubliée* du serveur.** Les candidats sont les lignes `remote:` écoutées
au moins 3 fois et pas depuis 60 jours, classées comme S5 ; les 20 premières,
sans plafond par artiste (E7). Le rang est tiré par S3, puis la piste est
demandée au serveur (`GET /tracks/{id}`). Une piste qu'il ne connaît plus
(404) sort de la liste, et l'on tire de nouveau parmi les restantes, cinq
requêtes au plus. La raison est celle de S5.

**S22. Un serveur qui ne répond pas ne fixe pas la journée.** Une requête en
échec — réseau coupé, délai dépassé, erreur du serveur, `429`, session
refusée — laisse la sorte sans rien de ce côté, et le tirage continue : l'autre
source, puis les sortes suivantes. Ce tirage-là **ne s'épingle pas**, ni sur
disque ni en mémoire (S12) : il se refait au prochain calcul, quand l'historique
ou la bibliothèque change, ou au retour sur l'accueil. Une 404 n'est pas un
échec : le serveur n'a rien à offrir, et le tirage s'épingle.

**S23. L'épinglée du serveur se suffit à elle-même.** Avec elle sont écrits
le compte qui l'a tirée — l'adresse du serveur et l'utilisateur —, l'identifiant, le titre, l'artiste, l'album, la pochette,
la durée et les gains ReplayGain de la piste : la bande se redessine sans
réseau, hors ligne comme après un redémarrage. Elle ne vaut que pour le compte
de la session ouverte ; sans session, sur un autre serveur, ou sous un autre
utilisateur du même serveur, on tire de nouveau : le titre épinglé par l'un ne
s'affiche pas chez l'autre. Une bande du serveur ne se montre que sous le
compte qui l'a tirée : après un changement de compte, celle de l'ancien
s'efface sans attendre le tirage du nouveau, que son serveur peut faire
attendre jusqu'au délai d'expiration de ses requêtes, et ne se lance donc pas
chez un serveur qui ne connaît pas sa piste. Hors ligne, le compte ne change
pas, et la bande reste. Un tirage pendant lequel la session a changé de compte
ne s'épingle pas, ni sur disque ni en mémoire, quelle que soit la source de sa
piste : ses réponses ont pu venir du nouveau compte, ou manquer chez l'ancien et
le faire tomber sur l'appareil, alors que le nouveau aurait offert une piste du
serveur. Une piste du serveur qu'il a tirée ne se montre pas (voir plus haut) ;
une piste de l'appareil se montre jusqu'au nouveau tirage, que ce changement
déclenche. Au démarrage, la suggestion attend que la session soit relue du
disque : avant, elle paraît fermée sans l'être. Tant que l'accueil vit, elle est vérifiée une fois auprès du serveur,
sans retenir la bande : une 404 fait tirer de nouveau, comme une piste disparue
de l'appareil (S9). Une vérification en échec laisse la bande, et se refait au
calcul suivant.

**S24. « Écouter » une piste du serveur la joue seule.** Hors ligne, la lecture
échoue comme celle de toute piste du serveur, sauf si elle est en cache, et
l'échec se dit à l'écran, par le message du lecteur. Une *Jamais écoutée* du
serveur qu'on a écoutée depuis se dit « Écouté récemment », comme sur
l'appareil. Quand le lecteur l'a déjà chargée, la carte de lecture la montre,
et la bande s'efface, comme pour une piste de l'appareil. L'accueil sait toujours
lancer une piste du serveur : l'action est obligatoire, et le compilateur
refuse un écran qui l'oublierait, sans quoi une épinglée du serveur cacherait la
bande, et « Autre suggestion » avec elle, toute la journée.

**S25. Ce que coûte le serveur.** À l'ouverture de l'accueil, avec une épinglée
de l'appareil : aucune requête ; avec une épinglée du serveur : une, la
vérification de S23. Par tirage — le premier du jour, puis chaque « Autre
suggestion » — une requête au plus par sorte essayée de ce côté, et jusqu'à
cinq pour *Oubliée* (S21). Le reste de l'accueil n'attend pas ces requêtes : la
bande arrive quand le tirage est fait.

**S26. Une bibliothèque vide ou illisible ne cache pas la suggestion du
serveur.** Qui n'écoute que le serveur n'a souvent rien sur l'appareil :
l'accueil montre alors la bande sous la carte de lecture, au-dessus du message
« Aucun morceau sur l'appareil » ou de l'échec de lecture, avec « Écouter » et
« Autre suggestion ». Seule une piste du serveur y passe : une piste de
l'appareil que la bibliothèque ne connaît pas ne se lancerait pas.

Une bibliothèque **illisible** n'est pas vide : elle garde les morceaux de sa
dernière lecture réussie, qui ne disent plus ce que l'appareil contient.
L'appareil n'est alors pas une source : ni ses morceaux ni son épinglée ne sont
proposés, et le serveur seul est tiré. Ce tirage se montre, mais **ne s'épingle
pas**, comme celui de S22 : il ne sait pas si l'épinglée de l'appareil vaut
encore, et elle revient quand la bibliothèque se relit. Sans session ouverte
sur un serveur, une bibliothèque illisible n'a pas de suggestion (S13). Hors
ligne, la session reste ouverte : une épinglée du serveur qui vaut encore se
montre, comme en S23.

## Les vecteurs de test

Ceux de `home_suggestion/tests.rs` sont repris, mêmes entrées et mêmes
sorties : la rotation par jour et par appui, la stabilité du tirage et son
domaine, le plafond par artiste. Le bureau n'y vérifie que des propriétés ; pour
tenir « au bit près » (S3), des **valeurs exactes** de `kind_order` et de
`pick_index` ont été calculées en compilant ses fonctions telles quelles, et le
test Kotlin les attend.

Le vecteur de `vibe_distance` n'est pas repris : voir l'écart E3.

## Les écarts avec le bureau

**E1. Pas de journal d'écoutes.** Le bureau compte les écoutes d'un artiste
*dans* les 14 derniers jours ; Android ne sait que la dernière écoute de chaque
piste. S6 compte donc les pistes de l'artiste écoutées dans la fenêtre — une
écoute au moins chacune, ce qui minore le compte du bureau sans en changer
l'idée. Et seulement les pistes encore sur l'appareil, pour S6 comme pour les
écoutes d'artiste de S7 : d'un fichier effacé, on ne sait plus l'artiste.

**E2. Une écoute compte à 20 secondes, et un morceau sauté n'est pas noté.** Le
bureau compte une écoute à 15 secondes ou au bout du morceau, et note aussi les
sauts : un morceau sauté hier n'y est ni *oublié* ni *jamais écouté*. Sur Android
il peut l'être, l'historique n'en sachant rien.

**E3. Ni énergie, ni tempo, ni artistes similaires.** Le bureau rapproche les
candidats de *Dans l'esprit* de l'énergie et du tempo écoutés ces jours-ci
(`vibe_distance`) et élargit aux artistes similaires de son cache. Android n'a
aucune analyse des pistes ni ce cache : la distance serait la même pour toutes,
et le bureau classe alors par identifiant, ce que fait S6. `vibe_distance` n'est
pas porté — une fonction qu'aucune donnée n'alimente serait du code mort.

**E4. Pas de radio.** « Écouter » lance sur le bureau la piste suivie de titres
proches ; Android n'a pas de radio, il joue la piste puis la bibliothèque (S16).

**E5. Pas de profils.** Le bureau garde un tirage par profil ; Android n'en a
qu'un.

**E6. L'artiste inconnu.** Le MediaStore donne un identifiant même à l'artiste
d'un fichier sans tag (`<unknown>`). Compté comme un artiste, il prendrait deux
places de la courte liste pour tous les fichiers non tagués ; il est donc tenu
pour *sans artiste*, comme le `primary_artist` nul du bureau : jamais plafonné
(S4), jamais parmi les artistes récents (S6), et dans S7 chacun de ses morceaux
fait son propre groupe, à zéro écoute d'artiste.

## Les écarts propres au serveur

**E7. Ni plafond par artiste pour *Oubliée*, ni bibliothèque à la suite.**
L'historique ne garde que l'identifiant d'une piste du serveur : connaître
l'artiste des 20 candidats coûterait 20 requêtes. Et « Écouter » joue la piste
seule (S24) : l'application n'a pas le catalogue du serveur en mémoire pour lui
donner une suite.

**E8. *Dans l'esprit* du serveur n'a pas de raison.** Nommer l'artiste de l'ancre
demanderait une requête de plus, et le serveur choisit les voisines sans dire
de quel artiste elles viennent. Les voisines sont aussi les siennes, et non
celles des cinq artistes récents de S6.

**E9. *Jamais écoutée* du serveur suit l'ordre du serveur.** Le mix
`never-played` a son propre classement et son plafond (un dixième des pistes
par artiste) ; S19 garde son ordre, mais y applique son propre plafond d'une
piste par artiste, et non le compte d'écoutes par artiste de S7, que
l'historique ne sait pas faire pour le serveur.

**E10. L'historique ne dit pas de quel serveur vient une écoute.** Une ligne
`remote:<id>` ne porte que l'identifiant de la piste. Le serveur tire ces
identifiants au hasard (des UUID) : deux serveurs ne donnent pas le même à deux
pistes, et une écoute faite sur le premier ne correspond à aucune piste du
second. Elle ne sort donc rien de *Jamais écoutée* (S19). Elle compte pourtant
parmi les lignes `remote:` de S18, et peut faire passer le serveur d'abord.
*Dans l'esprit* peut la prendre pour ancre, à la place d'une écoute plus
ancienne du second qui en aurait fourni, et *Oubliée* lui demander une telle
piste (S20, S21) : le second ne la connaît pas, et la sorte n'a alors rien de
ce côté. Aucune piste d'un serveur n'est jouée sur l'autre, mais le choix du
jour peut en être appauvri. Retenir le serveur dans l'historique, ce que le
format de ses lignes ne prévoit pas, éviterait ces écarts. Les retraits et les
vérifications de S23, eux, sont rangés par compte.
