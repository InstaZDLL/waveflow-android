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

**Les règles marquées « à trancher » portent la recommandation de l'ouvrier.**
Elles seront réécrites une fois tranchées par le mainteneur, avant le code.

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
- Hors du périmètre mais à savoir pour #158 : **un signet d'épisode de
  podcast n'est ni dans le journal ni dans `/bookmarks`** (RFC-025,
  décision 13). Il passe par la même route d'écriture, mais se lit ailleurs.

## Les règles

### La projection

**D1. Les données personnelles se rangent par compte**, sous la clé de compte
que les écoutes emploient déjà (`cleDuCompte` : l'adresse sous sa forme
canonique et le nom d'utilisateur). Rien de ce qu'un compte a reçu ne se
montre sous un autre. **À trancher** — recommandation : la projection d'un
compte **reste** à la déconnexion, comme la file des écoutes (décision du
lot 13), et la reconnexion au même compte reprend à son curseur.

**D2. La première relève d'un compte prend un instantané**, qui remplace en
une transaction Room toute la projection du compte et son curseur. Une
relève interrompue ne laisse jamais une projection à moitié remplacée.

**D3. Ensuite, la relève demande les changements depuis le curseur**, par
pages de 500, tant que `has_more` est vrai. Chaque page s'applique, curseur
compris, dans une seule transaction : une page interrompue ne change rien, et
la suivante repart du dernier curseur écrit.

**D4. Un changement s'applique selon son type et son action** (tableau
ci-dessus). Un type, une action ou un champ inconnus s'ignorent, et le
curseur avance. Un changement d'un type connu dont le corps ne se lit pas
fait jeter la projection du compte et reprendre un instantané (RFC-003).

**D5. Un `409` dont le code est `cursor_expired` fait jeter la projection du
compte et reprendre un instantané**, puis les changements depuis son curseur.
Jamais une reprise au curseur suivant le plus ancien gardé : elle sauterait
en silence ce que la purge a retiré. Un `409` d'un autre code est un échec
ordinaire. La file d'écritures (D11) n'est pas touchée : ce sont des
intentions de l'utilisateur, pas des copies du serveur.

**D6. Une relève écrit sous le compte du jeton qui l'a faite**, celui que
rend `authorize()`. Une session changée pendant la requête n'y change rien :
la réponse reste celle de ce compte, et se range sous lui.

**D7. L'historique ne garde que les écoutes terminées** (`submission: true`,
action `append`) ; les signaux « en cours » s'ignorent. Il garde au plus les
500 plus récentes du compte, la borne de l'instantané lui-même. Une écoute
envoyée par ce téléphone (N1) y revient par le journal comme les autres.

**D8. Un signet par piste et par compte** : un `upsert` le remplace, un
`delete` l'efface, qu'il y en ait un ou non.

**D9. Les playlists, les partages et la file du serveur sont rangés, pas
affichés** : c'est #157. **À trancher** — recommandation : une table
générique (le compte, le type, l'identifiant, le corps JSON tel que reçu),
que #157 projettera à sa façon sans nouvelle migration (D30).

### Quand relever

**D10. À trancher** — recommandation : **pas de socket dans ce lot**. Une
relève part :

- au démarrage de l'application, une fois la session relue ;
- à l'ouverture d'une session ;
- au retour de l'application au premier plan ;
- après une tournée de la file d'écritures qui a remis au moins une
  écriture (D19) ;
- à l'ouverture de la page des favoris.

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

**D13. L'accusé de réception.** **À trancher** — recommandation : après une
relève qui a fait avancer le curseur, `PUT /sync/ack` part une fois, au
mieux, avec l'appareil de la session ; un échec se journalise et rien
d'autre.

### La file d'écritures

**D14. Toute écriture entre d'abord dans une file sur disque**, la table
Room `ecritures_en_attente`, avant le premier essai : un favori posé, retiré,
une note, un signet posé ou effacé. Chaque ligne garde le compte qui l'a
faite, son identifiant d'opération, la méthode, le chemin, le corps, sa
cible (par exemple `favorite:track:<id>`) et le nombre d'essais comptés. Les
lots B et D y mettent leurs écritures.

**D15. Chaque écriture porte son identifiant d'opération**, un UUID tiré
quand elle entre dans la file, envoyé à chaque essai dans
`X-WaveFlow-Operation-Id` avec le même corps : une écriture reçue sans que la
réponse revienne ne s'applique pas deux fois.

**D16. L'affichage montre la projection, puis les écritures en attente du
compte par-dessus**, dans l'ordre de la file : un cœur touché hors ligne
reste plein. Un changement du serveur sur la même cible ne défait pas une
écriture en attente. Une fois l'écriture remise, le journal du serveur la
porte après l'autre, et la relève suivante converge.

**D17. Une nouvelle écriture sur une cible remplace celle qui l'attend
encore sans avoir jamais été essayée**, qui sort de la file. Une écriture
déjà essayée reste : le serveur a pu l'appliquer ; la nouvelle la suit.
Toucher dix fois le cœur hors ligne laisse donc une écriture, pas dix.

**D18. Une écriture ne part que vers le compte qui l'a faite**, comme une
écoute (N3) : une autre session la laisse en file sans compter d'essai, et
une déconnexion explicite ne vide pas la file.

**D19. Le rythme est celui des écoutes** : une écriture à la fois, la plus
ancienne d'abord ; le premier échec arrête la tournée (N10) ; l'attente qui
suit double de 30 s à 30 min (N11) ; une écriture notée, une session ouverte,
le démarrage et le retour du réseau relancent (N12). La file d'écritures a
sa propre boucle, à côté de celle des écoutes, et n'y touche pas.

**D20. Ce que décide une réponse :**

| Réponse | L'écriture | Essai compté |
|---|---|---|
| `2xx` | sort de la file | — |
| `404` : l'entité n'est plus visible du compte | sort, abandonnée | — |
| `409` `conflict` : l'identifiant sert déjà à autre chose | reçoit un nouvel identifiant, reste | oui |
| `422` : le serveur refuse la requête elle-même | sort, abandonnée | — |
| `401` ou `403` | jeton renouvelé et un second essai ; refusé encore, elle reste | non |
| pas de session ouverte, ou un autre compte | reste | non |
| injoignable, `502`, `503`, `504`, `429`, `3xx` | reste | non |
| le jeton ne se renouvelle pas, pour une autre raison qu'un refus | reste | non |
| toute autre : `500`, `400`, réponse illisible | reste | oui |

Un `409` `conflict` ne vient pas d'un corps changé, que la file ne change
jamais : il dit que l'identifiant a servi ailleurs. RFC-003 demande alors un
nouvel identifiant. Un `422` ne changera pas en renvoyant : le client
n'envoie ni note hors de 0 à 5, ni position négative, ni appareil (D22).
Une écriture abandonnée quitte aussi l'affichage (D16) : le cœur revient à
ce que dit la projection.

**D21. Dix essais comptés, puis l'écriture est abandonnée** (N9). La file
tient au plus 1 000 écritures ; au-delà, la plus ancienne sort (N7).

**D22. L'en-tête `X-WaveFlow-Device-Id` n'est pas envoyé.** Un appareil
révoqué ferait répondre `422` à toutes les écritures, pour toujours ; et
appliquer de nouveau ses propres écritures, revenues par le journal, ne
change rien à la projection.

### Les favoris et les notes

**D23. À trancher** — recommandation : **seules les entités du serveur**
(pistes, albums, artistes) se mettent en favori ou se notent. Une piste de
l'appareil n'a pas d'identifiant côté serveur, et RFC-003 ne rapproche jamais
une piste locale d'une piste du serveur.

**D24. Le cœur. À trancher** — recommandation :

- à Now Playing, à droite du titre, pour une piste du serveur : l'en-tête du
  lecteur est plein et le reste (voir PASSATION, « L'en-tête du lecteur ») ;
- dans la barre d'actions d'une page d'album ou d'artiste du serveur, à côté
  de Lire et Aléatoire ;
- dans le menu ⋮ d'une ligne de piste du serveur : « Ajouter aux favoris » ou
  « Retirer des favoris ». Pas de cœur sur chaque ligne.

**D25. Les étoiles. À trancher** — recommandation : **dans un menu
seulement**. « Noter… » ouvre une feuille à cinq étoiles, depuis le menu ⋮
d'une ligne, de Now Playing et des pages d'album et d'artiste. Toucher
l'étoile de la note en cours l'efface (`rating: 0`). Les étoiles ne
s'affichent pas dans les listes.

**D26. La page des favoris.** **À trancher** — recommandation : une pastille
« Favoris » dans le sélecteur de la Bibliothèque, après « Playlists ». La
page montre les titres, les albums et les artistes favoris, le plus récent
d'abord. Une piste s'y joue comme dans le catalogue du serveur.

**D27. Les fiches des favoris.** Le journal et l'instantané ne donnent que
des identifiants. **À trancher** — recommandation : une table de fiches
(titre, artiste, album, durée, pochette) par compte, remplie à la demande
par `GET /tracks/{id}`, `/albums/{id}` ou `/artists/{id}`, quatre requêtes
au plus en même temps, et gardée d'une relève à l'autre. Les signets de
l'instantané y versent leur piste. Une entité qui répond `404` ne s'affiche
pas, sans être retirée des favoris (D16) : le serveur la cache peut-être
seulement. Et une issue côté serveur pour une lecture groupée.

### L'historique et les signets

**D28. L'historique du serveur. À trancher** — recommandation : une section
« Écouté récemment sur le serveur » en bas de la page des favoris, les 50
dernières écoutes terminées, fiches résolues comme en D27. L'accueil garde
son historique local tel quel.

**D29. Les signets. À trancher** — recommandation :

- **la reprise** : une piste du serveur qui a un signet et qu'on lance depuis
  son début reprend au signet, par un saut de l'enveloppe (R16 de
  `docs/deplacement-dans-un-transcodage.md`), et un avis le dit avec
  « Depuis le début » ;
- **l'écriture** : le téléphone pose lui-même le signet d'une piste de plus
  de 10 minutes, à la pause, au changement de piste et à l'arrêt, et
  l'efface quand la piste finit (D17 fond ces écritures en une) ;
- une section « Reprendre » sur la page des favoris liste les signets.

### La base

**D30. Une seule migration pour la vague, de la version 3 à la 4.** Elle
ajoute des tables à côté des autres, sans toucher à ce qui existe : le
curseur par compte, les favoris, les notes, l'historique, les signets, les
entités rangées pour #157 (D9), les fiches (D27) et la file d'écritures. La
base reste `waveflow.db`, que la sauvegarde emporte comme l'historique.

## Ce qui n'est pas éprouvé

À remplir avec le code.
