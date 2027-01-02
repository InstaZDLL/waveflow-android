# Les données personnelles synchronisées avec le serveur

Règles arrêtées **avant le code**, comme celles des écoutes
(`docs/ecoutes-vers-le-serveur.md`). Chaque règle dit ce qu'on doit observer,
pour pouvoir s'éprouver par un test. Une règle qui change se change ici
d'abord.

Issue #155 (lot A de la vague 7). Les lots B (#157, les playlists du serveur)
et D (#158, les podcasts) reprennent le socle posé ici : la projection, la
relève et la file d'écritures.

Ce qui est dit du serveur a été lu dans son code, au commit `0d378edf` :
`docs/rfcs/RFC-003-waveflow-sync-v2.md`, `src/api/sync/mod.rs`,
`src/storage/sync/mod.rs`, `src/services/sync.rs`, `src/api/favorites.rs`,
`src/services/favorites.rs`, `src/api/bookmarks.rs`,
`src/services/bookmarks.rs`, `src/api/playback.rs`,
`src/services/playback.rs`, `src/api/access.rs`, `src/api/error.rs` et
`src/services/model/personal.rs`.

Les choix de produit ont été tranchés par le mainteneur le 10/12, avant le
code, avec quatre garde-fous : l'isolation des comptes (D1), le chargement des
fiches (D27), les seuils des signets (D29) et l'accusé de réception (D13).

## Le problème

Le client n'appelait aucune route de données personnelles. Un favori posé sur
le bureau ou dans un client Subsonic n'apparaissait pas sur le téléphone, et
le téléphone ne pouvait en poser aucun.

## Ce que le serveur offre

### La lecture

- `GET /api/v2/sync/snapshot` rend, en une seule réponse cohérente, le
  curseur et tout l'état du compte :
  - `favorites` : des **identifiants seuls** (`entity_type`, `entity_id`,
    `starred_at`), le plus récent d'abord ;
  - `ratings` : `entity_type`, `entity_id`, `rating` (1 à 5), `updated_at` ;
  - `history` : les **500 dernières** lignes (`track_id`, `submission`,
    `played_at`), signaux « en cours » (`submission: false`) compris ;
  - `bookmarks` : `position_ms`, `comment`, les dates, et la piste entière
    (`song`) ;
  - `playlists` (avec toutes leurs pistes), `shares` (sans jeton ni adresse)
    et `queue` (avec ses pistes).

  Le curseur est **global** à l'instance, pas propre au compte. La réponse
  n'est pas paginée : un compte aux grandes playlists la rend lourde.
- `GET /api/v2/sync/changes?after=&limit=` (1 à 500) rend les changements du
  compte, dans l'ordre strict du curseur, avec `next_cursor` et `has_more`.
  Chaque changement porte `cursor`, `operation_id`, `origin_device_id`,
  `entity_type`, `entity_id`, `action` et `payload` :

  | `entity_type` | `action` | `payload` |
  |---|---|---|
  | `favorite` | `upsert`, `delete` | `entity_type`, `entity_id`, `starred` |
  | `rating` | `upsert`, `delete` | `entity_type`, `entity_id`, `rating` (0 au `delete`) |
  | `scrobble` | `append` (écoute terminée), `upsert` (en cours) | `track_id`, `submission`, `played_at` |
  | `bookmark` | `upsert`, `delete` | `track_id`, et `position_ms`, `comment` à l'`upsert` |
  | `playlist` | `upsert`, `delete` | identifiant, nom, commentaire, `public`, `track_ids` ordonnés |
  | `share` | `upsert`, `delete` | les champs non secrets |
  | `queue` | `upsert` | `track_ids`, `current`, `position_ms`, `client` |

  Le journal ne porte que des identifiants : un signet ou un favori arrivé
  par `changes` n'a ni titre ni pochette.
- `409` avec `{"code": "cursor_expired"}` : le curseur précède le plus ancien
  événement gardé. **Le même statut sert à `conflict`** (un identifiant
  d'opération réemployé) : c'est le `code` qui décide, jamais le statut. Le
  serveur ne peut pas le rendre aujourd'hui (journal sans purge), mais le
  contrat est écrit.
- Les favoris, les notes, l'historique et les signets ne rendent que ce que le
  compte voit encore (bibliothèques dont il est membre). Un événement du
  journal peut nommer une entité devenue invisible depuis.
- **Aucune lecture groupée en API native** : pour afficher un favori, il faut
  `GET /api/v2/tracks/{id}`, `/albums/{id}` ou `/artists/{id}`, un appel par
  entité. Seul Subsonic (`getStarred2`) rend les favoris entiers. Les fiches
  du catalogue portent déjà `starred_at` et `user_rating`.
- `PUT /api/v2/sync/ack` (`device_id`, `cursor`) note un accusé par appareil,
  pour l'observation et une purge future ; il ne conditionne rien.
- `GET /api/v2/sync/socket?after=` : un WebSocket qui envoie `{"cursor": n}`
  quand l'état du compte a bougé. Il ne transporte aucun état : chaque avis
  appelle un `changes`. Il se ferme en `1008` quand le jeton ne vaut plus, en
  `1011` quand le serveur n'a pas pu le vérifier.

### L'écriture

- `PUT` / `DELETE /api/v2/favorites/{track|album|artist}/{id}`, réponse `204`.
- `PUT /api/v2/ratings/{type}/{id}`, corps `{"rating": 0..5}` (0 efface),
  `204` ; hors de 0 à 5, `422`.
- `PUT /api/v2/bookmarks/{track_id}`, corps `{"position_ms", "comment"}`
  (un `comment` omis efface celui d'avant), `204` ; une position négative,
  `422`. `DELETE /api/v2/bookmarks/{track_id}` répond `204` même sans signet.
- Une entité que le compte ne voit pas répond `404`.
- `X-WaveFlow-Operation-Id` (un UUID) : une opération déjà appliquée,
  renvoyée avec le même identifiant et le même corps, n'écrit rien et répond
  comme la première. **Le rejeu est reconnu avant la vérification de
  l'entité.** Le même identifiant avec un autre corps répond `409`
  `conflict`. Sans l'en-tête, le serveur en tire un.
- `X-WaveFlow-Device-Id` est facultatif ; un appareil révoqué ou d'un autre
  compte y répond `422`.
- **Un signet d'épisode de podcast n'est ni dans le journal ni dans
  `/bookmarks`** (RFC-025, décision 13). Il passe par la même route
  d'écriture, mais se lit dans le `position_ms` de l'épisode : P8 à P10 de
  `docs/podcasts.md`.

## Les règles

### La projection

**D1. Tout ce qui se garde se range par serveur et par compte**, sous la clé
de compte que les écoutes emploient déjà (`cleDuCompte` : l'adresse sous sa
forme canonique, « # », puis le nom d'utilisateur). Deux comptes d'un même
serveur ont deux clés, comme un même nom sur deux serveurs. Le curseur, les
favoris, les notes, l'historique, les signets, les fiches (D27) et les
écritures en attente portent tous cette clé, et chaque lecture la filtre :
rien de ce qu'un compte a reçu ou écrit ne se montre, ni ne part, sous un
autre.

**D2. La première relève d'un compte prend un instantané**, qui remplace en
une transaction Room toute la projection du compte et son curseur. Un compte
sans curseur est un compte jamais relevé. Une relève interrompue ne laisse
jamais une projection à moitié remplacée.

**D3. Ensuite, la relève demande les changements depuis le curseur**, par
pages de 500, tant que `has_more` est vrai. Chaque page s'applique, curseur
compris, dans une seule transaction : une page interrompue ne change rien, et
la suivante repart du dernier curseur écrit.

**D4. Un changement s'applique selon son type et son action** (tableau
ci-dessus), de façon idempotente : recevoir deux fois la même page ne change
rien à la projection. Un type, une action ou un champ inconnus s'ignorent, et
le curseur avance. Un changement d'un type connu dont le corps ne se lit pas
fait jeter la projection du compte et reprendre un instantané (RFC-003).
Un corps qui n'est pas un objet JSON (`null`, un tableau) se lit comme un
corps vide : c'est ce changement seul qui est jugé, pas toute la page.

**D5. Un `409` dont le code est `cursor_expired` fait jeter la projection du
compte et reprendre un instantané**, puis les changements depuis son curseur.
Jamais une reprise au curseur suivant le plus ancien gardé : elle sauterait
en silence ce que la purge a retiré. Un `409` d'un autre code est un échec
ordinaire. La file d'écritures (D14) n'est pas touchée : ce sont des
intentions de l'utilisateur, pas des copies du serveur.

**D6. Une relève écrit sous le compte du jeton qui l'a faite**, celui que
rend `authorize()`. Une session changée pendant la requête n'y change rien :
la réponse reste celle de ce compte, et se range sous lui. Si les données de
ce compte ont été effacées pendant la requête (D8 bis), la réponse se jette :
l'effacement et l'écriture d'une réponse passent l'un après l'autre sous un
même verrou, et l'écriture vérifie sous ce verrou qu'aucun effacement de ce
compte n'est passé depuis le début de la relève. Ce début se lit avant de
demander le jeton : un effacement qui passerait pendant qu'on l'obtient
jette aussi la réponse.

**D7. L'historique ne garde que les écoutes terminées** (`submission: true`,
action `append`) ; les signaux « en cours » s'ignorent. Il garde au plus les
500 plus récentes du compte, la borne de l'instantané lui-même. Une écoute
envoyée par ce téléphone (N1) y revient par le journal comme les autres.

**D8. Un signet par piste et par compte** : un `upsert` le remplace, un
`delete` l'efface, qu'il y en ait un ou non.

**D8 bis. La déconnexion garde les données du compte**, comme la file des
écoutes (décision du lot 13) : la reconnexion au même compte reprend à son
curseur. **Effacer les données d'un compte** est une action à part, proposée
à la déconnexion (« Se déconnecter et effacer ses données ») : elle retire,
en une transaction, le curseur, les favoris, les notes, l'historique, les
signets, les fiches, les écritures en attente et la révision de la file de
lecture (PL36 de `docs/playlists-du-serveur.md`) de ce compte, et de lui
seul. La copie du catalogue et le filtre de source du compte s'effacent avec,
chacun dans sa propre écriture (D8 ter). Les écoutes en attente (N5) restent : ce sont des écoutes faites, pas
une copie du serveur, et la décision du lot 13 les garde à la déconnexion.
Une piste du compte effacé peut jouer encore : rien de ce qu'elle écrit
ensuite (un signet à la pause, à la fin) n'entre en file. Chaque compte a
une **époque**, le nombre de ses effacements depuis le démarrage ; le
lecteur la lit quand une piste commence, avec son compte, et l'écriture la
porte. Elle entre en file sous le verrou de l'effacement, si l'époque n'a
pas bougé : avant l'effacement, qui la retire, ou jamais. L'époque avance
avant l'effacement, même s'il échoue ensuite. Une note ou un favori passent
sous le même verrou, avec le compte que l'écran montrait au toucher : si ce
n'est plus le compte ouvert quand le verrou est pris, ils sont refusés, et
ne passent pas au compte suivant (D24). Une simple
déconnexion ne change pas l'époque : les écritures de la piste en cours
attendent la reconnexion du compte (D18). Un effacement que la base refuse
le dit (« Déconnecté, mais les données du compte n'ont pas pu être
effacées. »), d'où qu'on vienne, avec « Réessayer », sans rouvrir la
session. La demande vaut pour la session qu'elle a fermée : elle retient le
nombre d'ouvertures du compte depuis le démarrage, et l'effacement est
abandonné si le compte est ouvert, ou s'est rouvert depuis — ses données
sont de nouveau celles d'une session, avec ses écritures pas encore
envoyées. Si le compte se rouvre pendant l'effacement même, ses écritures
attendent qu'il finisse, sous le même verrou ; seule une relève faite
entre-temps se perd, et la suivante repart du début. Une déconnexion que
l'appareil n'arrive pas à enregistrer laisse la session ouverte et n'efface
rien : l'écran racine le dit (« La déconnexion n'a pas pu être enregistrée :
la session reste ouverte. »), avec « Réessayer », qui refait la déconnexion
et ce qui devait la suivre, pour la session de la demande seulement : elle
est désignée à la demande par son compte et le nombre d'ouvertures de ce
compte, qu'un jeton renouvelé ne change pas. Si elle a été fermée puis
rouverte entre-temps, ou qu'un autre compte s'est ouvert, le réessai ne
ferme rien et n'efface rien ; fermée sans que le compte se rouvre, il
efface. L'effacement vaut pour la session désignée à la demande, pas pour
celle du réessai. La page du compte s'est déjà fermée, et le formulaire de
connexion ne se montre pas tant que la session reste ouverte.

**D8 ter. L'effacement confirmé survit à la mort du processus.** « Se
déconnecter et effacer ses données » ferme la session, puis efface : si le
processus meurt entre les deux, le démarrage suivant efface. La fermeture
le confirme elle-même : elle écrit, **dans la même écriture que la session
fermée**, le compte parmi les *fermetures pour effacer*, dans le fichier de
la session (`SessionStore`). Les deux atteignent le disque ensemble, ou pas
du tout. Il n'y a pas de demande à part, écrite avant la fermeture : c'est
la fermeture qui fait foi, et une fermeture refusée, abandonnée ou annulée
avant le disque ne confirme rien.

- **Au démarrage**, la relecture de la session lit les fermetures pour
  effacer et efface chacun de ces comptes (`reprendreLesEffacements`),
  **avant de publier la session relue**, sous le verrou de la session :
  aucune connexion, déconnexion ni renouvellement ne passe pendant ce temps,
  aucun écran ne voit de session, et la relève, l'envoi des écoutes et la
  file d'écritures n'ont rien à faire sans elle. Les comptes effacés sortent
  des fermetures.
- **Une reconnexion au compte annule son effacement**, durablement : la
  session ouverte s'écrit en retirant son compte des fermetures, dans la
  même écriture. Ses données sont de nouveau celles d'une session, avec ses
  écritures pas encore envoyées (D8 bis). Une session d'un autre compte, un
  renouvellement, une fermeture simple ou un renouvellement refusé, qui
  ferment la session sans effacer, laissent les fermetures en place.
- **Un effacement fait sur le moment** retire son compte des fermetures,
  sauf si le compte s'est rouvert depuis la fermeture : la fermeture d'une
  session plus récente du même compte reste alors à reprendre. Un effacement
  que la base refuse (« Réessayer », D8 bis) laisse la fermeture : si
  l'utilisateur ne réessaie pas, le démarrage suivant efface. La copie du
  catalogue a sa propre base depuis le 27/12 (C1 de
  `docs/bibliotheque-unifiee.md`) : elle s'efface d'abord, puis le filtre de
  source du compte dans les réglages (E4 de la même note), le reste ensuite,
  même si l'un des deux refuse. L'effacement ne se dit fait que les deux bases
  vidées et le filtre retiré.
- **Un fichier de session illisible** ne reprend rien : sans savoir quels
  comptes sont fermés, rien ne s'efface, et les fermetures attendent un
  démarrage qui sait les lire. La session, elle, se relit fermée, comme
  avant (l'utilisateur se reconnecte). Un fichier corrompu est dans ce cas :
  rien ne s'efface, et c'est voulu, parce qu'une lecture ratée ne dit pas
  qu'une fermeture a eu lieu.
- **Une reprise qui échoue** ne bloque pas la session : le compte qu'une des
  deux bases ou les réglages refusent d'effacer garde sa fermeture, et les autres s'effacent et
  sortent des fermetures. Toute autre panne (une base qui ne s'ouvre pas, par exemple)
  laisse toutes les fermetures pour le démarrage suivant. Dans les deux cas,
  la session relue se publie, celle d'un autre compte comprise.
- **Une sauvegarde d'Android** ne restaure pas les fermetures : le fichier
  de la session est exclu de la sauvegarde et du transfert d'appareil
  (`data_extraction_rules.xml`). Les données restaurées restent jusqu'à
  ce qu'on les efface de nouveau.

**D9. Les partages et la file du serveur s'ignorent** : ni l'instantané ni
les changements n'en gardent rien (décision du mainteneur). Les playlists,
ignorées par ce lot, sont gardées depuis #157 (`docs/playlists-du-serveur.md`,
PL3 à PL7) ; comme ce lot avait fait avancer le curseur sans elles, la
migration de #157 efface les curseurs (PL6) : chaque compte reprend un
instantané complet à sa prochaine relève (D2), et la file d'écritures n'en
est pas touchée.

### Quand relever

**D10. Pas de socket dans ce lot.** Une relève part :

- au démarrage de l'application, une fois la session relue ;
- à l'ouverture d'une session ;
- au retour de l'application au premier plan ;
- après une tournée de la file d'écritures qui a remis au moins une
  écriture (D19), même si la marque de la remise échoue ensuite ;
- à l'ouverture de la page des favoris ;
- quand on tire pour actualiser (U14 de `docs/bibliotheque-unifiee.md`). Le
  geste attend la fin de la relève **qu'il demande** : si une autre tourne
  déjà, elle a pu lire le journal trop tôt, et c'est la suivante qui compte
  (D11).

Pas de minuteur, ni en arrière-plan ni au premier plan, et pas de
`WorkManager` : comme l'envoi des écoutes (N13), la relève vit dans la portée
du processus. Le socket pourra venir plus tard sans rien changer à la
projection : il ne ferait qu'ajouter un réveil.

**D11. Une seule relève à la fois.** Les réveils qui arrivent pendant une
relève se fondent en un seul, qui en relance une à sa fin. Une relève qui
échoue (injoignable, panne) attend le réveil suivant, sans boucle de
relance : rien ne presse, la projection d'avant reste affichée.

**D12. Un jeton refusé se renouvelle, et la relève fait un second essai**,
comme le catalogue et les écoutes. Refusée encore, ou sans session, elle
s'arrête.

**D13. L'accusé de réception part après l'écriture durable.** Après une
relève qui a fait avancer le curseur, `PUT /sync/ack` part une fois, au
mieux, avec l'appareil de la session et le dernier curseur **déjà écrit** :
les données et leur curseur ont été écrits dans Room dans une même
transaction, validée avant l'accusé. Une relève qui a écrit une page puis
échoue sur la suivante accuse quand même ce qu'elle a écrit, quelle que soit
la panne : une erreur du serveur, une réponse illisible ou une base qui
refuse la page ; une relève qui n'a rien écrit n'accuse rien. Un échec de l'accusé se journalise, et rien
d'autre.

### La file d'écritures

**D14. Toute écriture entre d'abord dans une file sur disque**, la table
Room `ecritures_en_attente`, avant le premier essai : un favori posé ou
retiré, une note, un signet posé ou effacé. Chaque ligne garde le compte qui
l'a faite, son identifiant d'opération, la méthode, le chemin, le corps, sa
cible (par exemple `favorite:track:<id>`) et le nombre d'essais comptés. Les
lots B et D y mettront leurs écritures.

**D15. Chaque écriture porte son identifiant d'opération**, un UUID tiré
quand elle entre dans la file, envoyé à chaque essai dans
`X-WaveFlow-Operation-Id` avec le même corps : une écriture reçue sans que la
réponse revienne ne s'applique pas deux fois.

**D16. L'affichage montre la projection, puis les écritures en attente du
compte par-dessus**, dans l'ordre de la file : un cœur touché hors ligne
reste plein. Un changement du serveur sur la même cible ne défait pas une
écriture en attente. Une écriture remise ne quitte pas la file : elle y est
marquée remise, ne part plus, et reste posée sur l'affichage jusqu'à la
relève qui la ramène. Cette relève note, avant sa première requête, la
dernière écriture remise du compte ; elle retire de la file les remises
jusqu'à celle-là dans la transaction de sa dernière page (ou de son
instantané), pas avant : une page du milieu ne les porte peut-être pas
encore. Ainsi ni le cœur ni un signet effacé ne reviennent un instant à la
projection d'avant — une piste répétée ne saute pas à son vieux signet. Une
remise n'écrit pas dans la projection : elle pourrait y rétablir ce qu'une
relève, partie entre-temps, a déjà retiré sur l'ordre d'un autre appareil,
et l'écart resterait jusqu'au changement suivant. La projection et la file
se lisent ensemble, dans une même transaction, à chaque écriture sur l'une
d'elles : lues à part, une relève passée entre les deux lectures rendrait
un signet effacé, pris dans la projection d'avant elle et plus masqué par
la file d'après. Les écritures remises en
attente de leur relève comptent dans le plafond de la file (D21).

**D17. Une nouvelle écriture sur une cible remplace celle qui l'attend
encore sans avoir jamais été essayée**, qui sort de la file. Une écriture
déjà essayée reste : le serveur a pu l'appliquer ; la nouvelle la suit.
Toucher dix fois le cœur hors ligne laisse donc une écriture, pas dix.
L'envoi obtient d'abord un jeton du compte de l'écriture : sans lui (pas de
session, renouvellement impossible hors ligne), elle n'est pas essayée et
reste remplaçable. Puis il la marque « essayée » juste avant de partir ; si
une nouvelle l'a remplacée entre sa lecture et cette marque, elle ne part
pas, et la nouvelle passe ensuite. Une écriture qui ne fait que défaire ce
que sa cible a posé au serveur (une file de lecture vidée,
`docs/playlists-du-serveur.md`, PL25) n'entre pas si elle remplace une
écriture jamais essayée et qu'aucune autre de sa cible n'est encore à
remettre : rien n'est parti qu'elle aurait à défaire. La file la tient pour
acceptée.

**D18. Une écriture ne part que vers le compte qui l'a faite**, comme une
écoute (N3) : une autre session la laisse en file sans compter d'essai, et
une déconnexion ne vide pas la file (D8 bis).

**D19. Le rythme est celui des écoutes** : une écriture à la fois, la plus
ancienne d'abord ; le premier échec arrête la tournée (N10) ; l'attente qui
suit double de 30 s à 30 min (N11) ; une écriture notée, une session ouverte,
le démarrage et, pendant l'attente qui suit un échec, le retour du réseau
relancent une tournée (N12, avec le même suivi du réseau). Après un refus de
la session (D20), une session qui n'a plus le jeton refusé — renouvelée par
un autre appel, ou rouverte, même sur le même compte — relance aussi une
tournée ; le jeton refusé lui-même ne relance rien. La file
d'écritures a sa propre boucle, à côté de celle des écoutes, et n'y touche
pas.

**D20. Ce que décide une réponse :**

| Réponse | L'écriture | Essai compté |
|---|---|---|
| `2xx` | sort de la file | — |
| `404` : l'entité n'est plus visible du compte | sort, abandonnée | — |
| `409` `conflict` : l'identifiant sert déjà à autre chose | reçoit un nouvel identifiant, reste | oui |
| `422` : le serveur refuse la requête elle-même | sort, abandonnée | — |
| `412` `queue_revision_moved` : la file de lecture a bougé depuis la révision nommée | sort, abandonnée, avec les écritures de file de son compte encore à remettre, si elle est encore en file (l'effacement de son compte a pu la retirer, D8 bis : alors rien ne sort) (`docs/playlists-du-serveur.md`, PL33) | — |
| `401` ou `403` | jeton renouvelé et un second essai, si elle est encore en file (l'effacement de son compte a pu la retirer, D8 bis) ; refusé encore, elle reste | non |
| pas de session ouverte, ou un autre compte | reste | non |
| injoignable, `502`, `503`, `504`, `429`, `3xx` | reste | non |
| le jeton ne se renouvelle pas, pour une autre raison qu'un refus | reste | non |
| toute autre : `500`, `400`, réponse illisible | reste | oui |

Un `409` `conflict` ne vient pas d'un corps changé, que la file ne change
jamais une fois l'écriture essayée (la file de lecture reçoit sa révision à
ce moment-là, avant de partir : PL31 de `docs/playlists-du-serveur.md`) :
il dit que l'identifiant a servi ailleurs, et RFC-003 demande alors un
nouvel identifiant. Un `422` ne changera pas en renvoyant : le client
n'envoie ni note hors de 0 à 5, ni position négative, ni appareil (D22).
Une écriture abandonnée quitte aussi l'affichage (D16) : le cœur revient à
ce que dit la projection.

**D21. Dix essais comptés, puis l'écriture est abandonnée** (N9). La file
tient au plus 1 000 écritures ; au-delà, la plus ancienne sort (N7), sauf
une écriture essayée et pas encore remise. Celle-là est la tête de son
compte : la tournée n'en essaie pas d'autre tant qu'elle n'est pas sortie.
Elle a pu partir, et elle est peut-être en cours d'envoi. Elle ne sort
alors que par sa réponse, par ses dix essais ou par l'effacement de son
compte (D8 bis). La file peut ainsi dépasser 1 000 écritures, d'une au plus
par compte. Sa sortie pendant l'envoi dit donc toujours que son compte a
été effacé, et c'est ce que lisent la remise et le `412` d'une file de
lecture (`docs/playlists-du-serveur.md`, PL33).

**D21 bis. Une file restaurée ne part pas.** La base suit la sauvegarde
d'Android (D30), file d'écritures comprise. Une écriture restaurée a pu être
abandonnée depuis, par l'effacement de son compte (D8 bis) par exemple, et
son identifiant d'opération ne la fait pas reconnaître comme un rejeu si
elle n'a jamais atteint le serveur. Chaque installation pose donc une
marque dans `noBackupFilesDir`, que la sauvegarde n'emporte jamais. À
l'ouverture de la base, avant toute requête, une installation sans marque —
neuve, ou dont la base revient d'une sauvegarde — vide la file et les
révisions de la file de lecture (PL36), puis pose la marque : une
écriture restaurée ne part ni ne s'affiche. Les écritures retirées se
notent au journal, sans avis : l'intention n'est plus celle de l'utilisateur. Une purge que la base refuse fait échouer l'ouverture. Une
marque qui ne se pose pas (plus de place, par exemple) laisse la base
ouverte pour le reste, mais ferme la file : toute écriture est refusée, et
le journal le dit, jusqu'à ce que la marque se pose, retentée à chaque
écriture. La purge de l'ouverture suivante ne perd ainsi rien de ce que
l'utilisateur a fait. Une restauration qui garderait la marque (par-dessus
la même installation, sans désinstaller) n'est pas couverte.

**D22. L'en-tête `X-WaveFlow-Device-Id` n'est pas envoyé.** Un appareil
révoqué ferait répondre `422` à toutes les écritures, pour toujours ; et
appliquer de nouveau ses propres écritures, revenues par le journal, ne
change rien à la projection.

### Les favoris et les notes

**D23. Seules les entités du serveur** (pistes, albums, artistes) se mettent
en favori ou se notent. Une piste de l'appareil n'a pas d'identifiant côté
serveur, et RFC-003 ne rapproche jamais une piste locale d'une piste du
serveur.

**D24. Le cœur :**

- à Now Playing, à droite du titre, pour une piste du serveur : l'en-tête du
  lecteur est plein et le reste (voir PASSATION, « L'en-tête du lecteur »).
  Le cœur et « Noter… » ne s'y offrent que si la piste est du compte ouvert :
  son compte est celui ouvert quand elle a commencé (N3), comme pour ses
  écoutes et son signet. Le service le retient au début de chaque lecture
  et le publie, dans le processus qu'il partage avec l'écran : un écran
  rouvert pendant la lecture le retrouve tel quel, même si la session a
  changé depuis. Une piste d'un autre serveur, qui continue après la
  connexion à celui-ci, n'en a pas ; une piste commencée pendant que la
  session se relisait au démarrage non plus, jusqu'à la suivante ;
- dans la barre du haut d'une page d'album ou d'artiste du serveur, à côté
  du retour, avec l'étoile qui ouvre « Noter… » : la rangée de Lire et
  Aléatoire est celle de toutes les collections, et reste telle quelle. Ni
  l'un ni l'autre tant que la page n'est pas chargée : en attente ou en
  échec, la page ne montre que son retour et son avis, sans cette barre. Une
  page fermée par un changement de serveur, dont l'identifiant est celui de
  l'ancien, n'offre donc rien au compte ouvert ;
- dans le menu ⋮ d'une ligne de piste du serveur (pages d'album et
  d'artiste, résultats d'une recherche dans le catalogue, page des favoris) :
  « Ajouter aux favoris » ou « Retirer des favoris ». Pas de cœur sur chaque
  ligne.

**D25. Les étoiles, dans un menu seulement.** « Noter… » ouvre une feuille à
cinq étoiles, depuis le menu ⋮ d'une ligne de piste du serveur, depuis les
options de Now Playing et depuis la barre du haut des pages d'album et
d'artiste. Toucher l'étoile de la
note en cours l'efface (`rating: 0`). Les étoiles ne s'affichent pas dans les
listes. La feuille garde le compte qui l'a ouverte. Le temps d'un
chargement (la session qui se relit après la mort du processus, la vue qui
se relit), elle se cache, et revient avec lui ; une session fermée (une
déconnexion, un jeton refusé) la ferme, et la reconnexion ne la rouvre pas ;
sous un autre compte, elle se ferme, sans quoi ses étoiles écriraient sous
lui. Elle défile : sur une fenêtre basse en
grande police, un long titre ne pousse pas les étoiles hors d'atteinte.

**D26. La page des favoris** s'ouvre par une pastille « Favoris » dans le
sélecteur de la Bibliothèque, après « Playlists ». Elle montre les titres,
les albums et les artistes favoris, le plus récent d'abord ; un favori posé
sur le téléphone et encore en attente vient en tête. Une piste s'y joue comme
dans le catalogue du serveur. Sans session, la page le dit ; pendant que la
session se relit au démarrage, ou que la vue se lit, elle dit qu'elle lit,
sans composer sa liste. Une session relue dont le compte n'est pas encore
arrivé jusqu'à la vue lit encore : « sans session » seulement si aucune n'est
ouverte. Une base illisible le dit aussi, avec « Réessayer »,
qui relance la lecture, comme la réouverture de la page.

**D27. Les fiches.** Le journal et l'instantané ne donnent que des
identifiants. Une table de fiches (titre, artiste, album, durée, pochette),
rangée par compte (D1), est remplie à la demande par `GET /tracks/{id}`,
`/albums/{id}` ou `/artists/{id}`, et gardée d'une relève à l'autre. Pas de
rafale à l'ouverture de la page :

- une fiche ne se demande que pour une ligne **composée à l'écran**, et la
  demande s'annule quand la ligne en sort avant la réponse ;
- **quatre requêtes au plus** en même temps, pour toute l'application ; une
  même fiche n'est jamais demandée deux fois à la fois ;
- une fiche déjà connue ne se redemande pas : celles de la table, celles
  que portent les pistes des signets de l'instantané, et celles que le
  catalogue vient de rendre (un album et ses pistes, un artiste et ses
  albums, les résultats d'une recherche), rangées sous le compte qui les a lues ;
- une entité qui répond `404` ne s'affiche pas, sans être retirée des
  favoris : le serveur la cache peut-être seulement. Une autre erreur, ou
  une base qui ne dit pas si la fiche est connue, fait dire à la ligne
  « Fiche indisponible » ; une ligne de piste ajoute
  « Touchez pour réessayer », et la toucher redemande. Une ligne d'album ou
  d'artiste ouvre sa page, qui se charge d'elle-même et range sa fiche. La
  prochaine composition redemande aussi. Si l'observation des fiches tombe
  sur une base illisible, toute ligne sans fiche dit « Fiche indisponible »,
  même si sa demande avait abouti, et la demande de fiche suivante relance
  l'observation ;
- une fiche ne vaut que pour le compte qui l'a lue : la page ne pose sur une
  ligne que les fiches du compte de sa vue, et l'observation des fiches
  oublie sa dernière valeur quand plus rien ne la regarde, pour ne pas la
  rendre sous le compte suivant. La réponse d'une requête partie avant
  l'effacement de son compte (D8 bis) se jette, même si le même compte s'est
  reconnecté entre-temps : la requête lit le nombre d'effacements du compte
  avant de partir, et le rangement le compare, sous le verrou de
  l'effacement, comme pour une page du journal ;
- une fiche lue remplace celle qui est rangée ; une absente (`404`) ne
  remplace rien : une fiche rangée pendant que sa requête était en vol, par
  la relève ou le catalogue, reste.

Une lecture groupée côté serveur est demandée :
[InstaZDLL/waveflow-server#507](https://github.com/InstaZDLL/waveflow-server/issues/507).
Elle remplacerait ces appels un par un sans rien changer à la table.

### L'historique et les signets

**D28. L'historique du serveur** s'affiche dans une section « Écouté
récemment sur le serveur » en bas de la page des favoris : les 50 dernières
écoutes terminées, fiches résolues comme en D27. L'accueil garde son
historique local tel quel.

**D29. Les signets.** Une **piste longue** dure 10 minutes au moins. Les
seuils :

- **la reprise** : une piste longue du serveur qui commence (un changement de
  piste, à 5 s au plus de son début) reprend à son signet, s'il est placé à
  30 s au moins du début et à plus de 60 s de la fin. Le saut passe par
  l'enveloppe (R16 de `docs/deplacement-dans-un-transcodage.md`), vers le
  rang de la piste (`seekTo(index, position)`) : le saut dans la piste
  courante n'est offert qu'une fois sa source prête, et un signet lu avant
  serait perdu ; l'ExoPlayer garde le saut vers un rang jusqu'à la
  préparation. Plus près
  de la fin, la piste était écoutée : rien ne reprend ;
- **l'avis** : la reprise le dit (« Repris à 1:23:45 »), avec l'action «
  Depuis le début ». Cette demande explicite ramène la piste à 0:00 et
  efface son signet : la prochaine fois, elle part du début. Le retour au
  début passe lui aussi par le rang de la piste (`seekTo(index, 0)`) :
  touché avant que la source soit prête, un saut dans la piste courante
  serait ignoré en silence par l'enveloppe. Elle ne vaut
  que pour la lecture reprise : chaque changement de piste, chaque
  répétition et l'arrêt en commencent une autre, numérotée par le service.
  Si une autre lecture est en cours quand on la touche — une autre piste, ou
  le même titre relancé —, rien ne se fait : ni retour au début, ni
  effacement. Le service le vérifie encore au moment du saut, sur le fil où
  il publie la lecture : un changement de piste après le toucher n'est pas
  ramené au début. Le signet ne s'efface qu'une fois le saut fait : refusé
  par le service, ou sans écran lié à lui, rien ne s'efface. Un écran qui
  tourne pendant la réponse n'interrompt ni l'un ni l'autre. Deux limites
  restent. Le succès dit que le service a demandé le saut au lecteur, pas
  qu'il est appliqué : dans un flux transcodé déjà décalé, une relance
  différée qui n'aboutit pas laisse la piste où elle était, son signet
  effacé. Et l'effacement vise le signet du titre, pas celui de la lecture
  reprise : une nouvelle lecture du même titre qui reprendrait puis se
  mettrait en pause avant que l'écran ait traité la réponse — une fenêtre de
  quelques millisecondes — verrait son signet effacé. Si la base refuse
  l'effacement, un avis le dit, avec « Réessayer » ; le réessai ne vaut, lui
  aussi, que tant que la lecture reprise est en cours. Sous le lecteur plein
  écran, les avis se posent sur lui ;
- **l'écriture** : le téléphone pose le signet d'une piste longue du
  serveur à la pause, quand on la quitte pour une autre, quand on la relance
  (la même piste touchée de nouveau, qui remplace la file par elle-même) et à
  l'arrêt du lecteur, à la position atteinte, si elle est à 30 s au moins du
  début. Relancée, elle commence ensuite : elle reprend donc à la position
  qu'elle vient d'écrire, et non à un signet plus ancien.
  Plus près du début, il n'écrit rien. À 60 s de la fin ou moins, ou quand
  la piste va à son terme, la piste est écoutée : son signet s'efface. D17
  fond ces écritures en une ;
- le signet part sous le compte ouvert quand la piste a commencé (N3), et la
  reprise lit les signets de ce compte ;
- une radio du serveur (`radio:`) n'a jamais de signet, ni cœur ni note : le
  lecteur ne retient que les pistes `remote:` (D9 de `docs/radios.md`) ;
- un épisode de podcast (`episode:`) suit ces seuils, mais n'a ni cœur ni
  note ; sa position s'écrit par la file sous sa propre cible, et ne se lit
  pas dans la table des signets (P8 à P10 de `docs/podcasts.md`). La section
  « Reprendre » ne le montre pas ;
- une section « Reprendre » sur la page des favoris liste les signets ; une
  piste s'y lance et reprend à son signet par la même règle.

### La base

**D30. Une migration, de la version 3 à la 4.** Elle ajoute des tables à
côté des autres, sans toucher à ce qui existe : le curseur par compte, les
favoris, les notes, l'historique, les signets, les fiches (D27) et la file
d'écritures. #157 ajoute la sienne, de la version 4 à la 5 (PL28 de
`docs/playlists-du-serveur.md`). La base reste `waveflow.db`, que
la sauvegarde emporte comme l'historique ; sa file d'écritures, restaurée,
ne part pas (D21 bis).

## Ce qui n'est pas éprouvé

- **Rien n'a été vu à l'écran.** Le cœur, les étoiles, la page des favoris,
  l'avis « Repris à… » et l'effacement à la déconnexion demandent une
  session ouverte sur un serveur, que seul l'utilisateur ouvre : ils sont
  compilés et câblés, pas regardés.
- **Les signets au lecteur.** Les seuils et le pilote (`SignetsDuLecteur`)
  sont éprouvés sur la JVM ; la traduction des événements de Media3
  (`SuiviDesSignets` : changement de piste, pause, saut, fin, arrêt du
  service) ne l'est pas : Robolectric ne décode pas l'audio, la position
  n'avance pas. L'ordre « discontinuité puis changement de piste » de Media3
  est supposé ; s'il s'inversait, l'écriture de la piste quittée se perdrait
  sans rien casser d'autre.
- **Les courses entre fils** : le verrou du basculement d'un favori (deux
  touchers en rafale), l'effacement d'un compte pendant une relève hors du
  cas testé (effacé pendant la requête de l'instantané ; pas pendant
  l'obtention du jeton, D6), la file qui relit le compte de la session
  après avoir pris un jeton (une session changée entre la lecture d'une
  écriture et son envoi, D18), une écriture remplacée entre sa lecture et sa
  marque « essayée » (D17), un toucher du cœur ou une note pendant
  l'effacement de son compte, une écriture remise pendant la lecture d'une
  relève (elle reste pour la suivante, D16), et une fiche rangée par une
  autre demande entre le regard d'une ligne et sa requête. Les gardes sont
  posées ; `runTest` ne les éprouve pas. Le cas testé de D8 bis est celui
  d'un signet écrit après l'effacement, celui de D18 d'une session déjà
  ouverte sur un autre compte.
- **L'effacement inachevé (D8 ter)** est éprouvé par un « redémarrage » : un
  nouveau dépôt de session sur le même magasin (le vrai, sur un fichier) et
  la même base. La mort réelle du processus ne l'est pas ; l'écriture
  commune de la session fermée et de sa fermeture pour effacer repose sur
  l'atomicité d'une écriture de DataStore. L'écriture d'une session et sa
  publication ne s'annulent pas, puisque DataStore acquitte dans la portée
  de l'appelant une écriture déjà faite dans la sienne : c'est éprouvé sur
  un faux magasin qui imite cet acquittement, pas sur DataStore.
- **Le retour à un binaire d'avant D8 ter** ne connaît pas les fermetures
  pour effacer : il ne les reprend pas, une reconnexion ne les retire pas,
  et sa déconnexion vide tout le fichier de session, elles comprises. Un
  binaire d'avant la copie du catalogue les reprend, mais laisse cette copie,
  qu'il ne connaît pas. Ce
  n'est pas un chemin d'utilisateur : rien n'est distribué (`versionCode`
  vaut encore 1, et un même `versionCode` se réinstalle par-dessus), et une
  distribution le fera avancer. Android refusera alors d'installer un
  `versionCode` plus ancien sans désinstaller, ce qui efface les données ;
  seul `adb install -d` sur une application débogable le contourne.
- **Le retour à un binaire d'avant la version 4 de la base** n'est pas
  prévu. Le binaire de version 3 (celui de `main`) ne configure aucun repli
  destructif : devant une base plus récente que lui, Room lève une erreur à
  l'ouverture, sans rien détruire, et un binaire de version 4 rouvre tout. Rien n'est distribué ; une distribution fera avancer
  `versionCode`, et Android refusera alors de rétrograder sans
  désinstallation.
- **La lecture en cours** que publie le service est éprouvée par ses appels
  (changement de piste, répétition, arrêt) sur un ExoPlayer vide, pas pendant
  une vraie lecture. « Depuis le début » est éprouvé par le vrai service,
  sur un court WAV qui joue sous Robolectric ; l'avis périmé, par son
  numéro, pas par un vrai changement de piste pendant la commande.
- **Les fiches** sont éprouvées contre un faux catalogue, sur de vrais fils
  (concurrence de quatre, une requête par fiche, annulation à la dernière
  ligne) ; pas contre un vrai serveur. Elles partent une par une, en
  attendant la lecture groupée demandée au serveur
  ([InstaZDLL/waveflow-server#507](https://github.com/InstaZDLL/waveflow-server/issues/507)).
  Tant qu'elles se chargent ligne à ligne, la file d'une section de la page
  des favoris ne compte que les titres dont la fiche est déjà là.
- **L'accusé de lecture** part au mieux ; aucun test ne vérifie ce que le
  serveur en fait (la purge du journal, D13).
