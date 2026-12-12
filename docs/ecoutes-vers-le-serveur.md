# Les écoutes envoyées au serveur

Règles arrêtées **avant le code**, comme celles du déplacement dans un
transcodage. Chaque règle dit ce qu'on doit observer, pour pouvoir s'éprouver
par un test. Une règle qui change se change ici d'abord.

Issue #142. Ce qui est dit du serveur a été lu dans son code
(`src/api/playback.rs`, `src/services/playback.rs`, `src/api/access.rs`,
`src/storage/sync/mod.rs`) et dans `docs/guides/api-v2-guide.md`, au commit
`0d378edf`.

## Le problème

Le téléphone ne notait ses écoutes que dans son historique local. Une piste du
serveur écoutée sur le téléphone restait inconnue du serveur : son historique,
ses compteurs, ses mixes (`never-played`, `forgotten-favourites`) et le
transfert vers ListenBrainz, Maloja ou Last.fm, qu'il fait à partir de
`POST /api/v2/scrobbles`, ne la voyaient pas.

## Ce que le serveur attend

- `POST /api/v2/scrobbles`, corps
  `{"track_id": "<uuid>", "submission": true, "played_at": <i64>}`, réponse
  `204` sans corps.
- **`played_at` est en millisecondes** depuis l'époque Unix : le serveur le
  compare à `now_ms()` (`chrono::Utc::now().timestamp_millis()`). Il refuse en
  `422` une date négative ou de plus de cinq minutes dans son futur.
- La route demande l'accès `write`. **Le jeton du client l'a** : une connexion
  par mot de passe ouvre une session sans liste de scopes
  (`SessionGrant { scopes: &[] }`), et une liste vide accorde tout
  (`Access::granted_by`). Le renouvellement garde les scopes de la session.
- Le serveur reconnaît `X-WaveFlow-Operation-Id` (un UUID) : une opération déjà
  acceptée, renvoyée avec le même identifiant et le même corps, n'écrit rien de
  plus et répond comme la première. Le même identifiant avec un autre corps
  répond `409`. Le rejeu est reconnu **avant** la vérification de la piste.
- Une piste disparue, ou un identifiant qui n'a jamais été une piste, répond
  `404` et rien n'est écrit.

## Les règles

### Ce qui part

**N1. Une écoute terminée d'une piste du serveur part, au moment où
l'historique local la note.** Le même seuil (`ListeningCounter` : vingt
secondes du morceau parcourues en lecture), la même date : l'instant est lu une
seule fois, et l'historique comme l'envoi le reçoivent. `submission` vaut
`true`.

**N2. Une piste de l'appareil ne part jamais.** Elle n'a pas d'identifiant côté
serveur. Une piste du serveur dont l'identifiant n'est pas un UUID ne part pas
non plus : le serveur la refuserait à chaque essai. Ni une radio, ni un
épisode de podcast, qui ne sont pas des pistes du serveur et n'entrent pas
dans l'historique local (D8 de `docs/radios.md`, P7 de `docs/podcasts.md`).

**N3. Une écoute appartient au compte ouvert quand elle est notée** — l'adresse
et le nom d'utilisateur, la clé que la suggestion du jour emploie déjà.
L'adresse y est prise sous la forme où partent les requêtes : `https://musique.test/`
et `https://musique.test` sont le même compte ; un autre schéma, port ou
chemin, un autre compte. Le compte est lu avant l'écriture dans
l'historique : une session qui change pendant cette écriture ne change pas le
compte de l'écoute. Une piste du serveur commencée sous un compte ne donne pas
d'écoute à un autre ouvert depuis : la déconnexion n'arrête pas la lecture, et
le flux en cours a été ouvert sous le premier. L'écoute ne part alors pas.
Elle ne
part que vers ce compte. Une autre session ouverte entre-temps la laisse en
file, sans la compter comme un échec ; elle repartira si ce compte revient.
Une déconnexion explicite ne vide pas non plus la file : ses écoutes repartent
à la reconnexion au même compte.
Notée sans session ouverte, elle ne part pas : il n'y a personne à qui
l'attribuer.

**N4. « En cours d'écoute » (`submission: false`) ne passe pas par la file.**
Le serveur s'en sert pour `GET /api/v2/now-playing` ; il ne le transfère pas
aux services extérieurs et ne le met pas en file, puisqu'il serait périmé à la
livraison. Le client ne le met pas en file non plus : il suit ses propres
règles, N14 à N18 (#148). Aucun écran du client ne lit `now-playing`.

### La file

**N5. Toute écoute à envoyer entre d'abord dans une file sur disque**, la table
Room `ecoutes_en_attente`, avant le premier essai. Elle survit donc au
redémarrage de l'application, et repart au démarrage suivant. L'écriture dans
l'historique local et l'entrée en file vont au bout ensemble : le service
détruit entre les deux ne fait pas perdre au serveur une écoute que
l'historique a gardée. La table vit dans `waveflow.db`, que la sauvegarde et
le transfert d'appareil emportent comme l'historique ; seule la session en est
exclue.

**N6. Chaque écoute porte son identifiant d'opération**, un UUID tiré quand elle
entre dans la file. Chaque essai l'envoie dans `X-WaveFlow-Operation-Id`, avec
le même corps : une écoute que le serveur a reçue sans que la réponse revienne
ne compte donc pas deux fois.

**N7. La file tient au plus 1 000 écoutes.** Une écoute de plus fait sortir la
plus ancienne. Mille écoutes de vingt secondes au moins, c'est plus de cinq
heures de musique sans réseau ; au-delà, garder les plus récentes.

### Les réponses

**N8. Ce que décide une réponse :**

| Réponse | L'écoute | Essai compté |
|---|---|---|
| `2xx` | sort de la file | — |
| `404` : la piste a disparu | sort de la file, abandonnée | — |
| `409` : l'identifiant sert déjà à autre chose | sort de la file, abandonnée | — |
| `401` ou `403` | jeton renouvelé et un second essai ; refusé encore, elle reste | non |
| pas de session ouverte | reste | non |
| injoignable : pas de réseau, serveur éteint, coupure | reste | non |
| `502`, `503`, `504` : le relais ne joint pas le serveur | reste | non |
| `429` : le serveur demande d'attendre | reste | non |
| `3xx` : une redirection, que l'envoi ne suit pas | reste | non |
| le jeton ne se renouvelle pas, pour une autre raison qu'un refus | reste | non |
| toute autre : `500`, `400`, `422`, réponse illisible | reste | oui |

Un `404` et un `409` ne changeront pas en renvoyant la même requête. C'est le
statut qui classe : une réponse dont le corps se coupe en route garde le sien,
et ne passe pas pour un serveur injoignable. Un `502`
d'un relais (Caddy, nginx) devant un serveur arrêté, c'est le serveur
injoignable. Une redirection n'est pas suivie : suivie, un `302` changerait
l'envoi en `GET` sans corps, et la page d'arrivée (celle de connexion d'un
relais) répondrait `200` sans que le serveur ait vu l'écoute. Elle n'est pas le
fait de l'écoute, d'où l'essai non compté. Un `422` peut venir d'une horloge du téléphone en avance de plus
de cinq minutes : le temps le résout, d'où l'essai compté plutôt que
l'abandon.

**N9. Dix essais comptés, puis l'écoute est abandonnée.** Seule compte une
réponse qui dit un défaut de la requête ou du serveur lui-même : une semaine
sans réseau ne perd aucune écoute (N7 la borne autrement).

### Le rythme

**N10. Un seul envoi à la fois, la plus ancienne écoute d'abord.** Le premier
échec arrête la tournée : un serveur en panne ne reçoit pas toute la file d'un
coup.

**N11. Après un échec, la tournée suivante attend** : 30 s, puis le double à
chaque échec qui suit, sans dépasser 30 min. Un envoi réussi ramène l'attente à
30 s.

**N12. Quatre événements relancent une tournée sans attendre :** une écoute
notée, l'ouverture d'une session, le démarrage de l'application, et, pendant
l'attente qui suit un échec, le retour du réseau. Le réseau revient quand un
réseau par défaut que l'application peut utiliser apparaît : un autre que le
réseau par défaut du moment (celui du début du suivi, puis chaque réseau
annoncé depuis), ou le même après sa perte ou son blocage. Le réseau de départ
qui reprend la main après un autre revient donc. Celui sur
lequel l'envoi vient d'échouer ne relance rien, ni un réseau bloqué pour
l'application (économiseur de données, données en arrière-plan coupées), tant
qu'il le reste. Le suivi s'ouvre avant le premier envoi d'une tournée, si bien
qu'un réseau revenu pendant une requête qui échoue compte, et se ferme quand
la file du compte est vide ou la session bloquée : l'application ne tient pas
de rappel du système pour une file vide. Seul compte un retour vu pendant la
requête qui vient d'échouer ou pendant l'attente : un retour plus ancien, vu
pendant un envoi réussi, désigne le réseau même sur lequel la requête suivante
est partie. Un suivi que le système refuse d'ouvrir (trop de rappels pour
l'application) ne retient pas l'écoute : elle part sans, et l'attente qui suit
un échec va à son terme. Un réveil d'avant une tournée ne lui survit pas :
elle lit déjà la session et toute la file du moment. Ainsi, au démarrage, ni la
session relue ni une écoute notée avant la boucle n'écourtent l'attente qui
suit le premier échec ; seul ce qui arrive pendant une tournée en relance une
autre. Sans
session, la tournée ne reprend qu'à une écoute notée ou à une session
ouverte : rien ne sert de réessayer à l'aveugle. Quand le serveur refuse la
session (le jeton d'origine, puis le renouvelé), la tournée retient le jeton
refusé, et reprend aussi au premier jeton différent : renouvelé par un autre
appel (le catalogue, la relève), ou d'une session rouverte, même au même
compte. Le jeton refusé lui-même ne relance rien : l'envoi ne tourne pas en
boucle sur lui. C'est la règle de la file d'écritures
(`docs/donnees-personnelles.md`, D19).

**N13. L'envoi vit dans l'application**, dans la portée du processus, et non
dans un `WorkManager`. Une écoute part tant que le processus vit ; ce qui reste
en file repart au démarrage suivant (N5, N12).

## « En cours d'écoute »

Issue #148. Lu dans le code du serveur au même commit `0d378edf` :
`src/services/playback.rs`, `src/api/playback.rs`, `src/api/access.rs`,
`src/services/projections.rs`, `src/services/statistics/mod.rs`,
`src/services/mixes/mod.rs`, `src/services/local_similar/mod.rs`,
`src/services/library_lifecycle/missing.rs` et
`migrations-v2/20260802020000_user_data.sql`.

### Ce que le serveur fait du signal

- `POST /api/v2/scrobbles` avec `submission: false` écrit une ligne de
  `play_event` marquée `submission = 0`, puis remplace la ligne du compte dans
  `now_playing` (une par compte) : la piste, et `started_at`, la date de
  `played_at`, ou celle du serveur s'il manque. Réponse `204`.
- **Il ne compte pas d'écoute.** Le nombre d'écoutes et la dernière écoute
  d'une piste ou d'un album, les statistiques, les mixes (`never-played`,
  `forgotten-favourites`, les plus écoutées) et les artistes proches ne lisent
  que `submission = 1`. Il n'entre pas non plus dans la file vers ListenBrainz,
  Maloja ou Last.fm. `GET /api/v2/history` le montre, marqué
  `"submission": false` ; le client ne lit pas cette route. Seule la page des
  pistes disparues, pour l'administrateur, compte toutes les lignes de
  `play_event`.
- **L'état n'expire pas.** `now_playing` n'a pas de durée de vie, et
  `GET /api/v2/now-playing` le lit sans filtre de date. Il disparaît quand le
  même compte envoie une écoute terminée (`submission: true`), quelle que soit
  la piste, ou quand la piste ou le compte est supprimé. Or N1 envoie
  l'écoute après vingt secondes de lecture : sur le serveur, une piste ne
  paraît donc en cours que pendant ses vingt premières secondes environ.
- **L'identifiant d'opération ne sert à rien ici.** Sans
  `X-WaveFlow-Operation-Id`, le serveur en tire un lui-même, et le réserve de
  la même façon. L'en-tête ne sert qu'à reconnaître un renvoi, et le signal
  n'est jamais renvoyé.

### Les règles

**N14. Le signal part une fois par piste du serveur, quand elle commence à
jouer.** Il part quand le son commence, et non quand la piste est seulement
posée dans le lecteur. Une piste changée pendant la pause part donc à la
reprise. Une piste que la répétition relance repart à chaque tour. Le corps
est `{"track_id": "<uuid>", "submission": false}`, sans `played_at` : le
serveur date lui-même le début, à son horloge, et une horloge du téléphone en
avance ne peut pas le faire refuser. Une piste de l'appareil ne part jamais,
ni une piste dont l'identifiant n'est pas un UUID (N2).

**N15. Le signal part sous le compte ouvert quand la piste a commencé**, le
compte que N3 note au changement de piste. Au moment de l'envoi, ce compte est
comparé à celui de la session. S'il a changé, ou s'il n'y a plus de session,
rien ne part. La comparaison précède tout renouvellement du jeton : un signal
qui ne partira pas ne renouvelle pas le jeton d'un autre compte, et ne ferme
pas sa session si le serveur refuse ce renouvellement.

**N16. Le signal part au mieux.** Il n'a ni file, ni renvoi, ni second essai,
ni identifiant d'opération. Une requête perdue ne se rattrape pas, puisque
l'état est périmé dès la piste suivante. Une erreur se journalise, et rien
d'autre : injoignable, refus, panne, ou redirection. Le signal passe par le
même client que les écoutes, qui ne suit pas les redirections (N8). Son corps
ne se rejoue pas : OkHttp ne le renvoie pas de lui-même sur un `408`, ni sur
un `503` qui demande de reprendre sans délai, comme il le fait d'une écoute,
que son identifiant d'opération protège d'un double compte.

**N17. La reprise après une pause ne renvoie rien.** Le temps ne périme pas
l'état : une pause, si longue soit-elle, ne l'efface pas. Ce qui l'efface,
c'est l'écoute de la piste, envoyée vingt secondes après son début (N1). Une
pause prise avant ce moment retrouve donc l'état à la reprise. Une pause prise
après ne le retrouve pas, mais une lecture continue ne le retrouve pas non
plus. Renvoyer le signal à la reprise ne le rétablirait que dans le second
cas, pour le reste de la piste.

Limite, côté serveur : aujourd'hui, une piste ne paraît en cours que jusqu'à
ce que son écoute soit acceptée, soit vingt secondes environ. Une écoute
envoyée en retard depuis la file efface de même l'état de la piste qui joue
alors. Le client reste tel quel ; le défaut est suivi par
[waveflow-server#506](https://github.com/InstaZDLL/waveflow-server/issues/506).
Si le serveur ajoute un jour une expiration à l'état en cours, le client
devra renvoyer le signal à la reprise.

**N18. Un seul signal en vol.** Une piste qui commence annule le signal de la
précédente s'il est encore en vol. Le sien ne part qu'une fois cette
annulation faite, et celles de tous les signaux encore en vol avec elle : un
signal annulé pendant qu'il attend son prédécesseur finit aussitôt, et le
suivant ne doit pas partir avant ce prédécesseur. Une piste sautée avant
d'avoir joué n'envoie rien (N14). Aucune temporisation n'est ajoutée : un
signal attendu n'en serait que plus vite périmé. Un renouvellement du jeton que le signal a lancé va à son terme :
seul l'envoi s'annule. Annulé en route, ce renouvellement perdrait sa réponse,
alors que le serveur aurait déjà remplacé le jeton de rafraîchissement, et la
session serait perdue.

## Ce qui n'est pas éprouvé

- La garde du compte entre la lecture de la session et l'envoi (N3) suit le
  jeton : l'adresse, le nom et le jeton viennent d'une seule prise du verrou de
  la session. Un changement de compte pendant la requête elle-même n'est pas
  éprouvé (l'application ne permet pas de changer de compte directement,
  voir #136).
- La session se suit par son compte, dont seule la dernière valeur compte :
  une déconnexion et une reconnexion au même compte, faites entre deux
  passages de la collecte, ne réveillent pas. Si la tournée a vu la session
  fermée entre les deux, les écoutes attendent la prochaine écoute notée ou le
  démarrage suivant. Il faudrait ressaisir le mot de passe en quelques
  millisecondes ; ce n'est pas éprouvé.
- Le blocage d'un réseau n'est lu qu'à partir d'Android 10, où
  `onBlockedStatusChanged` existe. Avant, un réseau annoncé compte dès
  `onAvailable` ; un réseau bloqué y coûte au plus un essai de plus par
  annonce, sans compter d'échec. Ce chemin n'est éprouvé que sur le rappel
  seul : les tests tournent sous la version récente d'Android de Robolectric.
- La perte du processus entre l'écriture dans l'historique et l'entrée en file
  (N5) : seule l'annulation de la portée du service est couverte. Une base
  qui refuse l'écriture dans la file (`SQLiteException`, disque plein) laisse
  de même l'écoute dans l'historique sans qu'elle parte : c'est journalisé, et
  la lecture continue.
- La reprise après une pause (N17) ne s'éprouve que sur `SignalEnCours`, sans
  le lecteur : sous Robolectric, une piste du serveur mise en pause après
  avoir joué reste en tampon, et la reprise ne la fait jamais rejouer.
- Un signal annulé (N18) dont la requête était déjà arrivée au serveur peut y
  être traité après celui de la piste suivante, et la remplacer dans
  `now_playing`. L'annulation ferme la connexion, mais ce que le serveur fait
  d'une requête déjà lue n'est pas éprouvé.
- Le renouvellement du jeton que l'annulation d'un signal laisse aller à son
  terme (N18) n'est pas éprouvé : c'est une course entre l'annulation et la
  réponse du serveur.
- Une annulation qui tombe pendant la lecture du corps de la réponse n'arrête
  pas cette lecture, qui va à son terme ou au plafond de l'appel, trente
  secondes. Le signal suivant attend jusque-là (N18). La réponse au signal,
  un `204`, n'a pas de corps ; seul un relais qui le servirait au
  compte-gouttes ferait attendre.
