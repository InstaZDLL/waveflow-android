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

**D1. Les radios se lisent dans l'écran Serveur de la Bibliothèque**, sous une
troisième pastille « Radios », après « Albums » et « Artistes ». La barre du
bas ne change pas, ni le sélecteur de la Bibliothèque.

**D2. La liste vit en mémoire, sans table Room.** Elle se relit chaque fois que
la vue « Radios » s'ouvre. Pendant cette relecture, l'ancienne liste reste
affichée, et un échec ne l'efface pas. Comme le reste du catalogue, elle se
vide à la déconnexion et se relit quand un autre compte s'ouvre.

**D3. Une station sans `artwork_hash` montre le symbole par défaut.** Aucune
adresse d'image n'est construite pour elle. L'image d'une station n'est jamais
demandée à son propre hôte, seulement au serveur.

### Le flux

**D4. Une radio se joue depuis son adresse, sans passer par le serveur.** Son
`mediaId` est `radio:<id>`, son URI est `stream_url` telle quelle : ni marqueur
`waveflow://`, ni ticket. Le `mediaId` suffit à reconnaître une radio, sans
consulter aucune liste (`estUneRadio`).

**D5. Le flux d'une radio ne reçoit aucun jeton WaveFlow** : ni en-tête
`Authorization`, ni ticket, ni cookie. Après une redirection non plus. La
station est un hôte tiers, choisi par un utilisateur.

**D6. Le flux d'une radio ne passe pas par le cache.** Un flux sans fin
remplirait les 200 Mo et chasserait les pistes du serveur déjà lues. La chaîne
de lecture reconnaît le flux d'une radio à son schéma : une adresse `http` ou
`https` qui entre dans la chaîne ne vient jamais du serveur, dont les pistes y
entrent sous leur marqueur.

**D7. La redirection de `http` vers `https` est suivie** (et l'inverse), ce
que la source HTTP de Media3 refuse par défaut. Une station en `http` en clair
se joue : `network_security_config.xml` autorise déjà le clair.

### Ce qu'une radio ne laisse pas

**D8. Une radio ne laisse aucune trace d'écoute.** Elle n'envoie ni écoute
(`docs/ecoutes-vers-le-serveur.md`, N1), ni signal « en cours » (N14). Elle
n'incrémente aucun compteur d'écoute et n'entre pas dans l'historique local,
même après vingt secondes.

**D9. Jamais de signet pour une radio.** Elle n'a pas de durée : aucun seuil
de durée ne doit la faire tomber dans les signets automatiques du lot 18
(#155). Elle s'exclut **par son `mediaId`** (`radio:`, D4), et non par une
durée inconnue ou nulle, qu'une piste transcodée peut avoir aussi.

### La lecture

**D10. Jouer une radio remplace la file** par cette seule station. Rien ne se
joue avant ni après elle.

**D11. Une radio ne se déplace pas.** La session ne lui offre ni
`COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM`, ni avance ni recul, ni piste précédente
ou suivante, même si son format se prêterait à un déplacement. La
notification et Android Auto n'affichent donc pas de barre de déplacement.

**D12. Une radio se joue à ×1.** La vitesse choisie reste dans les réglages et
reprend sur la piste suivante. À ×1,5, un direct se viderait et rechargerait
sans fin.

**D13. Le titre diffusé (ICY) s'affiche, sans jamais toucher à la lecture.**
Dans la notification et Android Auto, le titre est le morceau annoncé par le
flux (`StreamTitle`), ou le nom de la station tant qu'il n'en annonce aucun, et
le sous-titre est le nom de la station. Un changement de titre ne change que
les métadonnées : ni nouvelle requête, ni changement de piste, ni pause.

**D14. Reprendre après une pause revient au direct.** La lecture rouvre le
flux au lieu de rejouer un tampon vieux de plusieurs minutes. Le premier
lancement d'une station n'ouvre le flux qu'une fois.

**D15. Une coupure en cours d'écoute se reprend une fois, d'elle-même.**
Une liaison qui cède après avoir reçu des octets (la même définition que R25
pour un transcodage) rouvre le flux après une seconde. Une seconde coupure
avant que la station n'ait rejoué arrête sur l'erreur.

**D16. La reprise s'annule si l'auditeur a arrêté la radio ou changé de
station entre-temps.** Elle ne relance jamais une radio mise en pause, ni une
station qui n'est plus la piste courante.

### L'écran

**D17. Le lecteur dit « En direct » à la place du curseur.** Pas de durée ni
de boucle A-B. Pas de pastille de vitesse ni de qualité, pas de paroles. La
station en grand, le titre diffusé dessous.

## Ce qui n'est pas fait

- Ajouter, modifier ou supprimer une station depuis l'application.
- Les flux HLS (`.m3u8`) : `media3-exoplayer-hls` n'est pas une dépendance.
  Ni les listes `.pls` et `.m3u`, que le serveur accepte comme adresse. Une
  telle station échoue comme une piste illisible.
- Parcourir les radios dans Android Auto. `BrowseTree` ne sert que la
  bibliothèque de l'appareil ; Auto montre une radio lancée depuis le
  téléphone, sans pouvoir en choisir une.
