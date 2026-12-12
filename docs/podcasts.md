# Les podcasts du serveur

Règles arrêtées **avant le code**, comme celles des radios et des données
personnelles. Chaque règle dit ce qu'on doit observer, pour pouvoir s'éprouver
par un test. Une règle qui change se change ici d'abord.

Issue #158 (lot D de la vague 7). Ce qui est dit du serveur a été lu dans son
code, au commit `1a28ae8d` : `docs/rfcs/RFC-025-smart-playlists-and-podcasts.md`
(décisions 7 à 14 et l'amendement sur les pochettes), `src/api/podcasts.rs`,
`src/services/podcasts/` (`mod.rs`, `channels.rs`, `episodes.rs`),
`src/services/bookmarks.rs`, `src/services/playback.rs`,
`src/services/access/mod.rs` et `src/media/stream.rs`.

## Ce que le serveur offre

- **Une liste par instance.** Un administrateur s'abonne, et tous les comptes
  lisent les abonnements et jouent ce qui est téléchargé. Celui qui peut gérer
  les podcasts (s'abonner, actualiser, télécharger, se désabonner) est un
  administrateur actif d'un serveur où la fonction est allumée
  (`WAVEFLOW_PODCASTS`, éteinte par défaut). Une écriture d'un autre compte
  répond `404`.
- `GET /api/v2/podcasts` rend `enabled` (la fonction est allumée),
  `can_manage` (ce compte peut gérer) et `channels` : pour chaque abonnement,
  `id`, `title`, `description`, `site_url`, `artwork_hash`, `status`
  (`completed` ou `error`), `error`, `episode_count`, et `url` (l'adresse du
  flux, `null` pour qui ne gère pas). Éteinte, la fonction laisse lisible ce
  qui a été gardé.
- `GET /api/v2/podcasts/{id}` rend l'abonnement et ses épisodes, du plus récent
  au plus ancien (500 au plus). `GET /api/v2/podcast-episodes/newest?count=`
  rend les derniers parus de tous les abonnements (20 par défaut, 500 au plus).
  `GET /api/v2/podcast-episodes/{id}` rend un épisode.
- Un épisode porte `id`, `channel_id`, `channel_title`, `artwork_hash` (celle
  de son abonnement), `title`, `description`, `published_at`, `duration_ms`
  (celle que le flux annonce, parfois absente), `status` (`new`,
  `downloading`, `completed`, `error` ou `deleted`), `error` et
  **`position_ms`, la position de ce compte**, tirée de son signet.
- **Un épisode se télécharge sur le serveur, jamais relayé.** Seul un épisode
  `completed` se joue. Il passe alors par les mêmes routes de diffusion qu'une
  piste (ticket de `/api/v2/tracks/{id}/stream-ticket`, transcodage et débit
  compris) : le serveur cherche l'identifiant parmi les pistes du compte, puis
  parmi les épisodes téléchargés.
- `POST /api/v2/podcasts` (`{"url": …}`) s'abonne : le flux est lu avant que
  rien ne soit gardé. Réponses : `201` et l'abonnement ; `409` déjà abonné,
  ou l'instance au plafond (500 abonnements) ; `422` avec
  `{"code": "feed_rejected", "reason": …}` pour un flux illisible ou une
  adresse refusée. `POST /api/v2/podcasts/refresh` relit tous les flux en
  arrière-plan (`202`). `DELETE /api/v2/podcasts/{id}` se désabonne pour toute
  l'instance, fichiers compris (`204`).
  `POST /api/v2/podcast-episodes/{id}/download` met le téléchargement en file
  (`202`) : l'état passe à `downloading`, puis `completed` ou `error`.
- **La position est un signet** (RFC-025, décision 13) : `PUT` et `DELETE
  /api/v2/bookmarks/{id}` acceptent l'identifiant d'un épisode, rangé à part
  des signets des pistes. Un signet d'épisode n'est **ni dans l'instantané ni
  dans le journal** de la synchronisation, et `GET /api/v2/bookmarks` ne liste
  que des pistes : il se relit dans le `position_ms` de l'épisode. Le serveur
  ne vérifie pas l'identifiant d'opération pour un épisode : la dernière
  écriture reçue l'emporte.
- **Un épisode n'est pas une écoute.** `POST /api/v2/scrobbles` vérifie que
  l'identifiant est une piste du compte : pour un épisode, il répond `404`,
  écoute terminée comme signal « en cours ». Les favoris et les notes ne
  prennent que des pistes, des albums et des artistes. Le client web joue un
  épisode à part, sans l'envoyer comme écoute.

## Les règles

### La liste

**P1. Les podcasts se lisent dans l'écran Serveur de la Bibliothèque**, sous
une quatrième pastille « Podcasts », après « Radios » ; quand les pastilles
ne tiennent pas dans la largeur, elles défilent, et le bouton du compte garde
sa place. La vue montre, dans cet
ordre, les « Derniers épisodes » (les 20 plus récents, tous abonnements
confondus) puis les « Abonnements ». Toucher un abonnement ouvre sa page : son
titre, sa description, puis ses épisodes, du plus récent au plus ancien. La
barre du bas ne change pas, ni le sélecteur de la Bibliothèque.

**P2. Tout vit en mémoire, sans table Room.** La vue se relit chaque fois
qu'elle s'ouvre, la page d'un abonnement chaque fois qu'elle s'ouvre. Pendant
une relecture, ce qui était affiché reste, et un échec ne l'efface pas : il se
dit dessous, avec « Réessayer ». Tout se vide à la déconnexion, et se relit
quand un autre compte s'ouvre. Une page d'abonnement ouverte quand le compte
change se relit sous le nouveau s'il est du même serveur ; venue d'un autre
serveur, elle le dit et ne relit rien, même rouverte : un identifiant ne vaut
que pour le serveur qui l'a donné. La navigation garde ce serveur avec la
page : rouverte après la mort du processus, elle ne le prend pas du compte
ouvert. Le même identifiant venu d'un autre serveur est un autre abonnement,
qui se lit comme une autre page. Les adresses se comparent normalisées, comme la clé
d'un compte : une « / » finale ne compte pas, le schéma, le port et le chemin
si.

**P3. Fonction éteinte.** Un serveur qui rend `enabled: false` sans
abonnement fait dire à la vue que les podcasts n'y sont pas activés. S'il en
garde, ils se montrent et se jouent comme les autres, sans action de gestion.

**P4. L'état de chaque épisode se voit.** Un épisode `completed` se joue d'un
toucher. Les autres se montrent sans se jouer, avec leur état : « Pas encore
sur le serveur » (`new`, `deleted`), « Téléchargement sur le serveur… »
(`downloading`), « Le téléchargement a échoué » (`error`). La ligne d'un
épisode dit son abonnement (dans les derniers parus), sa date de parution et
sa durée quand le flux l'annonce. Sa pochette est celle de son abonnement
(`artwork_hash`), sinon la pochette par défaut tirée de son titre ; l'image
n'est jamais demandée à l'hôte du flux.

### La lecture

**P5. Jouer un épisode remplace la file par lui seul**, sans aléatoire.
Comme une station, il lance lui-même la liaison au lecteur si rien ne l'a
faite (l'écran Serveur ne la fait pas sans la permission audio). Rien
ne vient avant ni après : un épisode n'est pas un morceau d'album. Son
`mediaId` est `episode:<id>` (`estUnEpisode`) ; son URI est le marqueur des
pistes du serveur, `waveflow://track/<id>`, si bien qu'il suit toute la chaîne
d'une piste du serveur : ticket demandé à l'ouverture, cache, qualité choisie
et déplacement dans un transcodage (`docs/deplacement-dans-un-transcodage.md`).
Le titre est celui de l'épisode, l'artiste celui de son abonnement, la durée
celle du flux. Le lecteur dit « Podcast du serveur » pour sa source, et
« Un épisode de podcast n'a pas de paroles. » à la place des paroles.

**P6. Media3 d'abord.** La vitesse, le déplacement et la reprise après une
coupure sont ceux de Media3, comme pour une piste du serveur : la vitesse est
le réglage du lecteur, gardée d'un épisode à l'autre et d'un morceau à
l'autre. Aucun mécanisme propre aux podcasts n'est ajouté tant qu'un test n'a
pas démontré une limite de Media3.

### Ce qu'un épisode ne laisse pas

**P7. Un épisode ne compte pas comme une écoute de musique.** Il n'envoie ni
écoute (`docs/ecoutes-vers-le-serveur.md`, N1), ni signal « en cours » (N14),
que le serveur refuserait de toute façon en `404`. Il n'entre pas dans
l'historique local et n'incrémente aucun compteur, même après vingt secondes.
Il n'a ni cœur ni note (D23 et D24 de `docs/donnees-personnelles.md`) : il
s'exclut **par son `mediaId`**, comme une radio (D8 de `docs/radios.md`).

### La position

**P8. La position d'un épisode se garde par les signets du lot 18**, aux mêmes
seuils (D29 de `docs/donnees-personnelles.md`) : un épisode long (10 minutes
au moins) qui commence reprend à sa position si elle est à 30 s au moins du
début et à plus de 60 s de la fin, et l'écran le dit (« Repris à… », avec
« Depuis le début ») ; la position s'écrit à la pause, quand on le quitte,
quand on le relance (touché de nouveau, il reprend alors à la position qu'il
vient d'écrire) et à l'arrêt du lecteur ; elle s'efface quand il va à son
terme ou qu'on demande le début. Elle s'écrit sous le compte ouvert quand
l'épisode a commencé (N3), et pas sur des données effacées depuis (D8 bis).
Un épisode dont le flux n'annonce pas la durée n'a ni position ni reprise,
comme une piste du serveur sans durée.

**P9. Elle s'écrit par la file d'écritures du lot 18** (D14 à D22) :
`PUT /api/v2/bookmarks/<id>` avec `{"position_ms": …}`, ou `DELETE`, hors
ligne compris. La cible est propre aux épisodes, `podcast-bookmark:<id>` :
une nouvelle position remplace celle qui attend encore (D17), mais elle ne se
pose pas sur l'affichage des données personnelles, dont la section
« Reprendre » ne montre que des pistes.

**P10. Elle se relit du serveur et de la file.** Le serveur ne la met ni dans
l'instantané ni dans le journal : il la rend dans le `position_ms` de
l'épisode, qui se garde en mémoire à chaque lecture de la vue ou d'une page.
À la reprise, la position est, dans cet ordre :

1. la dernière écriture de la file pour cet épisode **pas encore remise**
   (une position, ou rien si elle efface) ;
2. sinon la position connue en mémoire : celle de la dernière lecture du
   serveur, ou celle que le téléphone vient d'écrire ;
3. sinon la dernière écriture remise, que la relève suivante retirera ;
4. sinon rien.

Une lecture du serveur ne remplace pas une position que le serveur n'avait pas
encore quand elle est partie : celle d'une écriture du téléphone faite
pendant la requête, ou encore dans la file, pas remise, à son départ. Sa
réponse porte la position d'avant ; gardée en mémoire, elle passerait devant
l'écriture une fois remise. Pour une écriture encore dans la file au départ,
c'est sa position qui se garde en mémoire à la place de la réponse : après
un redémarrage, la mémoire est vide, et la relève retire l'écriture une fois
remise ; sans cela, plus rien ne dirait la position. Deux lectures en vol
ensemble rangent dans l'ordre de leur départ : la plus ancienne, finie la
dernière, ne remplace pas ce que la plus récente a rangé. Des données effacées (D8 bis) emportent les
positions que la mémoire tenait pour ce compte, comme la file qu'elles vident,
et une lecture partie avant l'effacement ne range rien.

### La gestion

**P11. Seul un compte qui peut gérer voit les actions de gestion**
(`can_manage`) ; les autres ne les voient pas, le serveur les refusant en
`404`. `can_manage` vient avec la vue : la page d'un abonnement rouverte
seule, après la mort du processus, relit aussi la vue pour le savoir. Si
cette lecture échoue, la page le dit, avec « Réessayer ». Ces actions sont :

- **S'abonner**, dans la vue, en tapant l'adresse du flux. Un abonnement
  réussi relit la vue. Un refus se dit : « Déjà abonné, ou le serveur tient
  déjà autant d'abonnements qu'il peut. » (`409`), « Ce flux n'a pas pu être
  lu : vérifiez l'adresse. » (`422`). La raison détaillée du serveur n'est
  pas reprise : elle est en anglais, et l'adresse est ce que l'on peut
  corriger. Le formulaire reste ouvert sur un refus, et se ferme sur un
  abonnement réussi. Fermé avant la réponse, il ne la garde pas pour sa
  prochaine ouverture : un refus se dit alors dans la vue. Rouvert avant la
  réponse, il la reçoit ;
- **Actualiser**, dans la vue : le serveur relit tous les flux en
  arrière-plan ; la vue se relit tout de suite, puis de nouveau au bout de
  10 s ;
- **Se désabonner**, dans la page de l'abonnement, après une confirmation qui
  dit que c'est pour tous les comptes du serveur, fichiers compris. La page
  se ferme, et la vue se relit ;
- **Télécharger sur le serveur**, sur un épisode qui n'est pas `completed`.
  L'état passe à « Téléchargement sur le serveur… ».

Supprimer le fichier d'un épisode ne se fait pas depuis l'application.

**P12. Ces écritures partent tout de suite, une fois, sans file.** Ce ne sont
pas des données personnelles, et l'utilisateur attend leur réponse. Elles ne
suivent pas les redirections (comme les écritures du lot 16) et ne se
rejouent pas d'elles-mêmes. Un jeton refusé se renouvelle, et l'écriture fait
un second essai, comme le catalogue, mais seulement sous le même compte :
une écriture de gestion ne part jamais sous un autre que celui qui l'a lancée.
Elle porte le compte que l'écran présentait quand on l'a touchée, et ne part
pas si la session n'est plus la sienne, ou si une connexion en cours la
remplace. Un changement de compte
abandonne les actions de gestion en cours : leur issue ne se dit pas sous le
compte suivant, sans que l'écriture déjà reçue par le serveur en soit défaite.

**P13. Un téléchargement se suit.** Tant qu'un épisode de la page ouverte est
`downloading`, la page se relit toutes les 5 s, au plus 120 fois (dix
minutes) ; elle s'arrête dès qu'aucun ne l'est plus, ou quand la page n'est
plus suivie.

## Ce qui n'est pas fait

- Parcourir les podcasts dans Android Auto. Un épisode lancé depuis le
  téléphone s'y montre, sans qu'on puisse en choisir un.
- Supprimer le fichier d'un épisode, importer ou exporter des abonnements
  (OPML).
- Afficher l'adresse d'un flux, même au gestionnaire.
- Une vitesse propre aux podcasts : la vitesse est celle du lecteur (P6).
