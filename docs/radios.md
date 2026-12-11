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
`Content-Length` y entrerait pourtant, et c'est elle que l'aiguillage tient à
l'écart. La chaîne
de lecture reconnaît le flux d'une radio à son schéma : une adresse `http` ou
`https` qui entre dans la chaîne ne vient jamais du serveur, dont les pistes y
entrent sous leur marqueur.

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

## Ce qui n'est pas fait

- Ajouter, modifier ou supprimer une station depuis l'application.
- Les flux HLS (`.m3u8`) : `media3-exoplayer-hls` n'est pas une dépendance.
  Ni les listes `.pls` et `.m3u`, que le serveur accepte comme adresse. Une
  telle station échoue comme une piste illisible.
- Parcourir les radios dans Android Auto. `BrowseTree` ne sert que la
  bibliothèque de l'appareil ; Auto montre une radio lancée depuis le
  téléphone, sans pouvoir en choisir une.
