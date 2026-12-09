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
non plus : le serveur la refuserait à chaque essai.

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

**N4. « En cours d'écoute » (`submission: false`) ne part pas pour
l'instant.** Le serveur l'accepte et s'en sert pour `GET /api/v2/now-playing` ;
il ne le transfère pas aux services extérieurs et ne le met pas en file,
puisqu'il serait périmé à la livraison. Aucun écran du client ne lit
`now-playing`. Son envoi est un chantier à part.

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
session, ou quand la session est refusée, la tournée ne reprend qu'à une
écoute notée ou à une session ouverte : rien ne sert de réessayer à
l'aveugle.

**N13. L'envoi vit dans l'application**, dans la portée du processus, et non
dans un `WorkManager`. Une écoute part tant que le processus vit ; ce qui reste
en file repart au démarrage suivant (N5, N12).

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
