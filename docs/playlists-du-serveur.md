# Les playlists du serveur, les partages et la file synchronisée

Règles arrêtées **avant le code**, comme celles des données personnelles
(`docs/donnees-personnelles.md`) et des radios (`docs/radios.md`). Chaque
règle dit ce qu'on doit observer, pour pouvoir s'éprouver par un test. Une
règle qui change se change ici d'abord.

Issue #157 (lot B de la vague 7). Ce lot reprend le socle du lot A (#155) :
la projection par compte, la relève et la file d'écritures. Les règles D1 à
D30 de `docs/donnees-personnelles.md` valent ici aussi ; celles qui suivent
les complètent.

Ce qui est dit du serveur a été lu dans son code, au commit `1a28ae8d` :
`docs/rfcs/RFC-020*` (playlists et partages), `RFC-025` (playlists
intelligentes), `src/api/playlists.rs`, `src/api/playlist_moves.rs`,
`src/services/playlists/`, `src/services/playlist_order/mod.rs`,
`src/api/smart_playlists.rs`, `src/services/smart_playlists/`,
`src/api/shares.rs`, `src/services/shares/mod.rs`, `src/api/playback.rs`,
`src/services/playback.rs`, `src/api/sync/mod.rs`, `src/services/sync.rs`,
`src/storage/sync/mod.rs`, `src/api/access.rs` et `src/api/error.rs`.

## Le problème

Les playlists de l'application étaient locales seulement (Room). Celles du
serveur n'apparaissaient pas, les playlists intelligentes non plus, rien ne
se partageait, et la file laissée sur le bureau ne se reprenait pas sur le
téléphone. Pire, le lot A fait avancer le curseur du journal en ignorant les
playlists : une playlist créée avant ce lot ne reviendrait jamais par
`/sync/changes`.

## Ce que le serveur offre

### Les playlists (RFC-020)

- `GET /api/v2/playlists` rend les playlists du compte, **avec leurs pistes**
  (`songs`, des fiches complètes, dans l'ordre), sans pagination. Avec
  `include_public=true`, il ajoute les playlists publiques des autres comptes.
  `GET /api/v2/playlists/{id}` rend une playlist (`PlaylistItem` : `id`,
  `owner_id`, `owner_username`, `name`, `comment`, `public`, `created_at`,
  `updated_at`, `songs`).
- **Les pistes qu'on ne peut pas lire sont retirées de `songs`** (fichier
  disparu, bibliothèque dont le compte n'est pas membre) mais restent gardées.
  Les positions que comprennent `move`, `remove` et `PATCH` sont celles de la
  liste **affichée**, sans elles. Les doublons sont permis.
- `POST /api/v2/playlists` : `{"name", "track_ids"?}`, réponse `201`. Pas de
  `comment` ni de `public` à la création.
- `PATCH /api/v2/playlists/{id}` : `name`, `comment`, `public`, `add` (ajoute
  en fin), `remove_indexes` (sans aucune garde contre une vue périmée),
  `clear`. Il n'y a ni remplacement de liste ni route `/add`.
- `POST /api/v2/playlists/{id}/move` : `{"from", "to", "track_id"?}` ;
  `POST /api/v2/playlists/{id}/remove` : `{"position", "track_id"?}`, une
  seule entrée. `track_id` est une garde : si la piste affichée à cette
  position n'est plus celle-là, le serveur répond **`409` avec le code
  `conflict`**, le même code qu'un identifiant d'opération réemployé.
- `DELETE /api/v2/playlists/{id}` : `204`.
- Une playlist d'un autre compte, ou absente, répond `404` (jamais `403`). Une
  position hors de la liste affichée, un nom vide ou de plus de 200
  caractères, plus de 10 000 pistes : `422`. Une piste invisible : `404`.
- Toutes ces écritures honorent `X-WaveFlow-Operation-Id` : un rejeu
  n'applique rien et répond l'état courant.

### Le journal

- L'instantané porte `playlists` : les `PlaylistItem` **du compte seul**,
  pistes visibles comprises sous forme de fiches. Il porte aussi `shares`
  (sans l'adresse du partage) et `queue`.
- Le journal porte `playlist` (`upsert`, `delete`), `share` et `queue`. Le
  corps d'un `upsert` de playlist donne `track_ids` : la liste **gardée**,
  pistes invisibles comprises. Ses positions ne sont donc pas celles de la
  liste affichée, et il ne donne aucune fiche.
- Les playlists publiques des autres comptes et les playlists intelligentes
  ne sont ni dans l'instantané ni dans le journal.

### Les playlists intelligentes (RFC-025)

- `GET /api/v2/smart-playlists` : la liste, sans pistes ni évaluation.
  `GET /api/v2/smart-playlists/{id}` : la playlist, évaluée à l'appel, avec
  ses pistes (`songs`, 1 000 au plus, sans pagination). Un budget
  d'évaluation dépassé répond `503`.
- L'écriture (`POST`, `PATCH`, `DELETE`) prend un jeu de règles : quinze
  champs, treize opérateurs, des valeurs typées selon le champ, vingt
  conditions au plus. **Ces routes n'honorent pas l'identifiant
  d'opération.**

### Les partages

- `POST /api/v2/shares` : `{"track_ids", "description"?, "expires_at"?,
  "max_visits"?}`, de 1 à 400 pistes. **Le serveur ne partage que des
  pistes** : partager un album ou une playlist, c'est envoyer ses pistes.
- La réponse (`201`) porte `url` : `{adresse publique}/share/{jeton}`, ou
  `/share/{jeton}` relative quand le serveur n'a pas d'adresse publique
  configurée, ou rien derrière l'accès Home Assistant sans adresse publique.
  Ce dernier cas répond aussi `409` `share_address_missing`. **L'adresse
  n'est rendue qu'à la création** (et à son rejeu) : ni la liste, ni
  l'instantané ne la redonnent.

### La file

- `GET /api/v2/queue` : `{"current", "position_ms", "changed_by",
  "updated_at", "songs"}`, ou `null` sans file. `current` est l'identifiant
  d'une piste, pas un rang ; `songs` sont des fiches complètes, dans l'ordre,
  doublons possibles, pistes illisibles retirées.
- `PUT /api/v2/queue` : `{"track_ids", "current"?, "position_ms",
  "client"?}`, réponse `204`. 10 000 pistes au plus ; une piste invisible
  répond `404`, une position négative `422`. Il honore l'identifiant
  d'opération.

## Les règles

### Où elles se montrent

**PL1. Les playlists du serveur se montrent dans la vue Playlists de la
Bibliothèque, sous les playlists de l'appareil**, dans une section « Sur le
serveur » : jamais mêlées, jamais dédoublonnées (décision du 30/08). Sans
session, la section ne se montre pas. Le sélecteur de la Bibliothèque ne
change pas.

- **Sans la permission audio, la section se montre quand même** (décision
  du 11/12) : ses playlists, ses intelligentes, la file laissée ailleurs et
  « Nouvelle playlist » ne lisent rien de l'appareil. Seule la partie de
  l'appareil garde sa porte : l'invite habituelle, avec son bouton, prend la
  place de ses playlists, et l'en-tête perd leur compte et « Nouvelle
  playlist ». Le scan et la liaison que lance la permission ne partent
  pas ; une lecture lancée de la section ou de ses pages la lance elle-même,
  comme une radio (`docs/radios.md`, D10), et s'y joue une fois établie.
  Sans session et sans permission, la vue reste la porte entière.

**PL2. La section montre, dans cet ordre** : la file laissée ailleurs (PL22),
les playlists du compte, la plus récemment modifiée d'abord, puis ses
playlists intelligentes (PL17), sous leur propre intitulé. Les playlists
publiques des autres comptes ne s'y montrent pas : elles ne sont pas dans le
journal, et ne se modifient pas. Une projection illisible se dit (« Les
playlists du serveur n'ont pas pu être lues. ») à la place des playlists du
compte, même quand la file ou les intelligentes se montrent, sans passer
pour un compte vide, et se relit à la prochaine ouverture de la vue.

### La projection

**PL3. Les playlists du compte se gardent dans Room, sous la clé du compte
(D1)**, avec leurs pistes dans l'ordre de la liste affichée par le serveur.
Les fiches de leurs pistes (titre, artiste, album, durée, pochette) vont
dans la table des fiches de D27 : une playlist s'ouvre et se joue hors
ligne.

**PL4. L'instantané remplace toutes les playlists du compte** dans la
transaction qui remplace le reste de sa projection (D2), avec les fiches de
leurs pistes.

**PL5. Un changement `playlist` du journal fait relire la playlist**, par
`GET /api/v2/playlists/{id}`, avant d'écrire sa page : le corps du journal
donne la liste gardée, pistes invisibles comprises, et sans fiche ; ses
positions ne seraient pas celles que le serveur comprend. La playlist relue
remplace l'ancienne, fiches comprises, dans la transaction de la page (D3).
Une playlist qui revient dans la même page ne se demande et ne se remplace
qu'une fois, à sa première place : relue, elle porte déjà ses changements
suivants.

- Un `404` à cette relecture : la playlist n'est plus au compte (supprimée
  depuis) ; elle sort de la projection.
- Toute autre erreur fait échouer la relève comme une page illisible du
  serveur : rien de la page n'est écrit, le curseur n'avance pas, la relève
  suivante reprend là (D11).
- Un `delete` la retire, avec ses pistes.
- Un corps qui n'est pas un objet se lit comme vide (D4) : seul compte
  l'identifiant de l'entité.

**PL6. Le rattrapage.** Le lot A a fait avancer le curseur en ignorant les
playlists (D9). La migration de la base de la version 4 à la 5 **efface donc
tous les curseurs** : chaque compte reprend un instantané complet à sa
prochaine relève (D2), qui pose ses playlists. Les favoris, les notes,
l'historique, les signets et les fiches restent jusqu'à cet instantané, qui
les remplace d'un bloc ; la file d'écritures et les écoutes en attente ne
sont pas touchées. Ce rattrapage ne se fait qu'une fois, par la migration :
une base créée en version 5 n'a jamais eu de curseur sans playlists.

**PL7. Les partages et la file du journal s'ignorent**, comme au lot A :
l'instantané ne donne pas l'adresse d'un partage, qui ne sert qu'à la
création (PL19), et la file se lit à la demande (PL22).

### Les écritures

**PL8. Chaque écriture d'une playlist passe par la file d'écritures du lot
A** (D14 à D22) : en file d'abord, avec son identifiant d'opération, sous le
compte qui l'a faite, refusée tant que la marque d'installation manque (D21
bis), et sous le verrou de l'effacement avec le compte que l'écran montrait
(D8 bis, D24). Une écriture d'un compte qui n'est plus ouvert est refusée.

**PL9. Les écritures et leur cible** :

| Geste | Requête | Cible |
|---|---|---|
| Créer, avec ou sans un premier titre | `POST /playlists` `{"name", "track_ids"}` | une par création |
| Renommer | `PATCH /playlists/{id}` `{"name"}` | `playlist:{id}:nom` |
| Ajouter un titre | `PATCH /playlists/{id}` `{"add": [id]}` | une par ajout |
| Retirer un titre | `POST /playlists/{id}/remove` `{"position", "track_id"}` | une par retrait |
| Monter, descendre | `POST /playlists/{id}/move` `{"from", "to", "track_id"}` | une par déplacement |
| Supprimer | `DELETE /playlists/{id}` | `playlist:{id}:suppression` |

Seul le renommage se fond (D17) : deux noms tapés hors ligne n'en laissent
qu'un. Un ajout, un retrait ou un déplacement est un geste à part, qui ne
remplace jamais celui d'avant : chacun a sa propre cible.

**PL10. Le retrait passe par `/remove`, jamais par `remove_indexes`** : il
porte la piste attendue (`track_id`), et le serveur refuse au lieu de
retirer une autre piste quand la liste a changé ailleurs. Le déplacement
porte la même garde. Elle porte sur la piste, pas sur l'entrée : avec des
doublons, une autre occurrence du même titre peut occuper la place attendue,
et le serveur la retire ou la déplace. Le titre retiré ou déplacé est bien
celui que l'écran visait, mais l'ordre qui en résulte peut différer de celui
qu'il attendait ; la relève suivante le montre tel qu'il est.

**PL11. Une écriture gardée refusée par un `409` `conflict` est
abandonnée.** Un retrait ou un déplacement refusé ainsi a été décidé sur une
liste qui n'est plus celle du serveur : un nouvel identifiant d'opération ne
le ferait pas passer, et le compter comme un échec (D20) bloquerait la file
derrière lui pendant des heures, jusqu'à son dixième essai. Il sort,
l'affichage revient à la projection, et la relève est réveillée : elle
rapporte la liste du serveur, sur laquelle refaire le geste. Les autres
écritures gardent D20 : un identifiant de cette file n'est jamais réemployé
pour une autre intention.

**PL12. Les positions sont celles de la liste affichée**, écritures en
attente comprises (PL13). La file les envoie dans l'ordre : le serveur
applique chacune sur la liste qu'a laissée la précédente, qui est celle que
l'écran montrait au geste suivant.

**PL13. L'affichage montre la projection, puis les écritures de playlist en
attente du compte par-dessus** (D16), dans l'ordre de la file :

- une création en attente se montre en tête des playlists du compte, avec
  « En attente », et ne s'ouvre pas : elle n'a pas encore d'identifiant ;
- un renommage change le nom, une suppression retire la playlist ;
- un ajout met le titre en fin, avec la fiche que le catalogue a rangée en
  le montrant (D27 : pages d'album, recherche) ; sans fiche, la ligne garde
  sa place et dit « Titre indisponible » jusqu'à la relève qui ramène la
  playlist ;
- un retrait ou un déplacement s'applique à sa position si la piste qui s'y
  trouve est celle qu'il attend, et se saute sinon : le serveur le
  refuserait de même (PL11).

Une écriture remise reste posée jusqu'à la relève qui la ramène (D16). Une
playlist relue par une page du journal emporte ses écritures remises avant
la lecture de cette page, dans la même transaction : elle les porte déjà,
et la superposition ne les rejoue pas, même si la page suivante échoue.

**PL14. Une playlist se modifie depuis sa page** : « Partager le lien » en
bouton de sa barre, « Renommer » et « Supprimer » dans son menu ; « Monter »,
« Descendre » et « Retirer de la playlist » dans le menu ⋮ de chaque titre,
et « Monter », « Descendre » en actions d'accessibilité. **Pas de
glisser-déposer** dans ce lot : la poignée de la page locale suit un titre
par son identifiant, et une playlist du serveur admet des doublons. Retirer
demande confirmation, comme pour une playlist locale.

**PL15. Ajouter un titre du serveur à une playlist du serveur** se fait par
« Ajouter à une playlist du serveur » dans le menu ⋮ de toute ligne de piste
du serveur (pages d'album, résultats d'une recherche du catalogue, page des
favoris, pages des playlists du serveur). La feuille liste les playlists du
compte (sauf les créations en attente) et « Nouvelle playlist », qui la crée
avec ce titre. Une playlist qui contient déjà le titre se montre « Déjà
dans la playlist » et ne se touche pas, comme une playlist locale ne prend
pas deux fois le même titre.

**PL16. « Nouvelle playlist sur le serveur »** se crée aussi depuis la
section « Sur le serveur », vide.

### Les playlists intelligentes

**PL17. Les playlists intelligentes se lisent et se jouent, sans se
modifier.** La liste se relit à chaque ouverture de la vue Playlists, en
mémoire, sans Room : elles ne sont pas dans le journal. Leur page demande
`GET /smart-playlists/{id}` à chaque ouverture, qui l'évalue, et montre ses
titres (1 000 au plus) avec Lire et Aléatoire. Hors ligne, ou sur un `503`,
la page le dit, avec « Réessayer » ; sans compte, sans lui, puisqu'il ne
relancerait rien. La page d'une intelligente ne montre que le résultat de
la sienne : celui d'une autre, ouverte avant, n'y paraît pas.

**PL18. Leur édition n'est pas faite**, pour trois raisons : leurs routes
n'honorent pas l'identifiant d'opération, si bien qu'une création ne peut
pas passer par la file d'écritures sans risquer d'être faite deux fois ;
l'éditeur de règles (quinze champs, treize opérateurs, des valeurs typées)
est un écran à lui seul ; et le bureau comme le client web le proposent
déjà. Elles se créent et se modifient là.

### Les partages

**PL19. « Partager le lien »** crée un partage et copie son adresse dans le
presse-papiers. Il s'offre pour une piste du serveur (menu ⋮ de sa ligne),
un album du serveur (barre de sa page, une fois chargée) et une playlist du
serveur (barre de sa page). Un album ou une playlist se partagent par leurs
pistes, dans l'ordre affiché, avec leur nom en description.

**PL20. Le partage se fait en direct, pas par la file d'écritures** : son
adresse n'est rendue que par la réponse de la création. Chaque geste tire un
identifiant d'opération, que son second essai (jeton renouvelé) reprend :
il ne crée pas deux partages. Hors ligne, il échoue et le dit. Rien du
partage ne se garde sur le téléphone.

**PL21. Ce que dit un partage** :

- l'adresse rendue est copiée telle quelle si elle est absolue ; relative,
  elle se résout sur l'adresse du serveur du compte ;
- sans adresse, ou sur un `409` `share_address_missing` : « Le serveur n'a
  pas d'adresse publique : impossible de partager. » ;
- plus de 400 pistes : refusé avant tout envoi, « Trop de titres pour un
  partage (400 au plus). » ; aucune piste : rien ne s'offre ;
- un `503` : « Le lien n'a pas pu être créé. Le serveur est momentanément
  indisponible. », avec « Réessayer » ;
- copié : « Lien copié », sauf à partir d'Android 13, qui le dit lui-même ;
  le compte se vérifie au moment de la copie : un lien revenu ou resté en
  attente sous un autre compte que celui qui l'a demandé ne se copie pas.

### La file

**PL22. La file laissée ailleurs se lit à la demande.** À chaque ouverture de
la vue Playlists, `GET /api/v2/queue` ; une file non vide se montre en tête
de la section : « File laissée sur {client} », avec son nombre de titres.
Sans file, ou vide, rien ne se montre ; en échec, rien non plus (la vue ne
dépend pas d'elle). Pendant la lecture, la file d'avant ne se propose plus :
un autre appareil l'a peut-être vidée. La toucher **la reprend** : elle
remplace la file du
téléphone, commence à sa piste en cours (sa première occurrence, ou la
première piste si elle n'en a pas) et y saute à sa position.

**PL23. La reprise saute par l'enveloppe**, comme un signet (R16 de
`docs/deplacement-dans-un-transcodage.md`) : la file se pose au début de sa
piste, puis un déplacement la porte à la position. Jamais une position de
départ posée sur l'ExoPlayer. Une reprise à 5 s ou moins est un début de
piste : le signet de la piste, s'il y en a un, l'emporte, comme pour toute
piste commencée à son début (`docs/donnees-personnelles.md`, D29). Au-delà,
le suivi des signets ne saute plus, sa garde voyant la position passée le
début.

**PL24. Le téléphone envoie sa file au serveur sur les événements de son
lecteur, ceux que Media3 publie de lui-même** : un changement de piste, une
pause, et l'arrêt du service. Aucun minuteur, aucun envoi à chaque
déplacement dans la piste. L'envoi passe par la file d'écritures, sous une
cible unique (`queue`) : hors ligne, chaque nouvelle file remplace celle
qui n'est pas encore partie (D17), et seule la dernière part au retour du
réseau.

**PL25. Ce qui part** : les pistes de la file du lecteur dans son ordre
(pas l'ordre aléatoire), la piste en cours, sa position (celle de
l'enveloppe) et le nom de l'appareil en `client`. **Seulement si toute la
file est faite de pistes du serveur** : une piste de l'appareil ou une
radio n'a pas d'identifiant sur le serveur, et une file tronquée tromperait
celui qui la reprend. Au-delà de 10 000 pistes, rien ne part. **Vidée, la
file part vide**, pour que le serveur oublie la sienne : sous le compte et
l'époque de la dernière file non vide que la file d'écritures a acceptée
(une file refusée, faute de marque d'installation par exemple, ne compte
pas), et seulement si aucune file de titres de l'appareil ne l'a remplacée
depuis. Vider une file que la file d'écritures n'a jamais acceptée n'efface
pas celle qu'un autre appareil a laissée. **Une file acceptée mais pas encore
partie, hors ligne, n'efface rien non plus** : la file vide la remplace
(D17), et la file d'écritures dit si l'écriture remplacée a été essayée.
Jamais essayée, et sans autre file de ce compte encore à remettre (une file
partie sans réponse qui tranche, qui repartira), le vidage sort avec elle :
rien ne part, le serveur n'ayant rien reçu de ce téléphone depuis que le
vidage aurait à effacer. Le vidage compte alors comme accepté, et le droit
d'effacer se perd. La décision se prend dans la transaction de la mise en
file : la tournée ne peut pas essayer l'écriture remplacée entre les deux.
Une file essayée part, elle, suivie du vidage. Un vidage que la file
d'écritures refuse garde ce droit : il se réessaie au prochain événement de
la file vide (pause, arrêt du service).

**PL26. La file part sous le compte de sa piste en cours**, celui qui était
ouvert quand elle a commencé (N3), avec l'époque de ce compte (D8 bis) : une
file d'un compte effacé depuis ne part pas. Sans compte, rien ne part.

**PL27. Media3 n'offre rien de plus natif ici.** Il ne synchronise aucune
file ; son seul mécanisme voisin, `onPlaybackResumption`, sert la reprise
demandée par le système (bouton d'un casque, notification après un
redémarrage) et n'est pas implémenté dans l'application (R16). Le brancher
sur la file du serveur demanderait le réseau au démarrage de l'appareil :
écarté de ce lot.

### La base

**PL28. Une migration, de la version 4 à la 5**, la seule de la vague 7
après celle du lot A : deux tables à côté des autres (les playlists du
serveur, leurs pistes), et l'effacement des curseurs (PL6). Effacer les
données d'un compte (D8 bis) retire aussi ses playlists.

## Ce qui n'est pas éprouvé

- **Rien n'a été vu à l'écran, ni contre un vrai serveur.** La section « Sur
  le serveur », les pages, la feuille d'ajout, le presse-papiers et la
  reprise de la file sont composés mais pas regardés ; les contrats viennent
  de la lecture du code de `waveflow-server`, et les tests rejouent ces
  réponses avec `MockWebServer`.
- **La reprise de la file (PL23)** : Robolectric ne décode pas l'audio ; le
  saut par l'enveloppe après `setMediaItems` n'est vérifié que par lecture
  du code, comme le fait que ce saut précède la garde du signet (au-delà de
  5 s, le signet ne doit plus sauter).
- **Le vidage d'une file partie ne désigne aucune version** : le `PUT` vide
  efface la file que le serveur garde, même si un autre appareil l'a
  remplacée depuis. Le contrat du serveur n'a pas de précondition sur la
  file (InstaZDLL/waveflow-server#515) ; une fois en place, le vidage la
  portera et son refus sera un abandon, comme les écritures gardées des
  playlists (#171).
- **Une file partie, puis une autre acceptée hors ligne, puis vidée** : la
  seconde n'a jamais été essayée, et rien ne part (PL25). Le serveur garde
  alors la première, s'il n'en a pas reçu d'autre depuis. C'est le prix de ne
  jamais effacer à l'aveugle la file d'un autre appareil, tant que le vidage
  ne désigne aucune version.
- **Une file sortie par le plafond avant de partir, puis vidée** : le
  plafond de la file d'écritures (D21, 1 000 écritures, tous comptes
  confondus) retire les plus anciennes sans laisser de trace. Le vidage ne
  trouve alors rien à remplacer : il ne distingue pas une file jamais partie
  d'une file remise puis relevée, et il part (PL25). Il efface la file du
  serveur, celle d'un autre appareil comprise, alors que ce téléphone n'en a
  rien envoyé. Il suffit que mille écritures plus récentes, tous comptes
  confondus, entrent en file avant que la file ne parte, hors ligne :
  qu'elles soient remises puis relevées avant le vidage n'y change rien,
  l'éviction est faite. La précondition attendue du serveur (#171) referme
  aussi ce cas.
- **Une écriture remise pendant la relecture d'une playlist** (sa réponse
  arrivée après le relevé des remises de la page, mais le serveur l'ayant
  appliquée avant la relecture) peut se montrer deux fois jusqu'à la relève
  suivante, que sa remise réveille. Seule une course entre deux requêtes en
  vol l'ouvre.
- **La page d'une playlist du serveur s'ouvre sur « Cette playlist n'est
  plus là »** le temps que la projection se lise, à la restauration après la
  mort du processus.
- **Les pistes d'une playlist intelligente n'ont pas de fiche rangée** :
  ajoutée de là à une playlist du serveur, une piste peut dire « Titre
  indisponible » jusqu'à la relève.
