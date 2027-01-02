# L'écoute hors ligne : garder de la musique du serveur sur le téléphone

Règles arrêtées **avant le code**, comme celles de
`docs/bibliotheque-unifiee.md`. **HL1, HL2, HL3a, HL3b et HL5 sont
construits** : le magasin et le moteur, la lecture, les téléchargements en
arrière-plan, les écrans et les comptes, puis le suivi ; les autres lots ne le sont pas. Voir
les sections « Ce que … a construit ». Chaque règle dit ce qu'on doit observer, pour pouvoir s'éprouver, et donne sa raison quand elle ne va pas de
soi. Une règle qui change se change ici d'abord.

Les choix de produit ont été tranchés le 31/12/2026 : huit par le mainteneur,
un retenu par défaut (Q4). Ils sont dans « Les décisions du 31/12 », et les
règles y renvoient par leur numéro.

Trois degrés de certitude, jamais mêlés :

- sans marque : **lu dans le code** cité, aux commits ci-dessous ;
- **(déduit)** : conséquence du code lu, qu'aucun test n'a montrée ;
- **(à essayer)** : seul un appareil peut le dire ; la liste est dans « Ce qui
  reste à essayer ».

Sources lues : Android au commit `78587a3` ; le bureau (`WaveFlow`) au commit
`9220e724` ; le serveur (`waveflow-server`, 2.6.0) au commit `ad0f9e5a` ;
Media3 dans ses sources 1.11.1 ; les règles d'Android sur
developer.android.com, le 31/12.

Hors du sujet : la musique de l'appareil, qui se joue déjà sans réseau, et le
miroir complet de la bibliothèque du serveur.

## Ce qui existe

### Sur Android

Relevé avant HL1 ; ce que les lots ont changé depuis est dans leurs sections.

- **Le cache de lecture n'est pas une garde.** `RemoteMediaCache` tient
  200 Mo dans `cacheDir/media-serveur` et évince le moins récent. Android peut
  vider ce dossier. Sa clé (`MediaItemMapper.cacheKeyOf`) porte l'identifiant
  et le rendu, ni le compte ni l'empreinte du fichier.
- **Le cache est placé avant le résolveur.** Une piste entière en cache se lit
  sans demander de ticket (`RemoteMediaCache.dataSourceFactory`). Le marqueur
  `waveflow://track/<id>?format=…` ne devient une URL qu'à l'ouverture, dans
  `RemoteStreamResolver`.
- **Le rendu voyage sur le marqueur**, posé à l'entrée en file
  (`BrowseCallback`) ; `PistesAVenir` réécrit les pistes non commencées quand
  le réseau change (Q5 à Q9 de `docs/qualite-automatique.md`).
- **Une erreur de lecture arrête la file.** Aucun code ne passe à la piste
  suivante. Aucun `onPlaybackResumption` n'est écrit : une file ne revient pas
  après la mort du processus.
- **La copie du catalogue** (`CatalogueEntities.kt`) porte `full_hash`, le
  numéro, la pochette et les gains, mais ni la taille, ni le disque, ni
  l'extension. Elle peut se recréer vide. Elle ne contient que les versions
  préférées (`version_of` en sort).
- **Les playlists du serveur et leurs entrées sont dans Room.** Les pages
  album et artiste du serveur, elles, ne se lisent qu'en ligne
  (`CatalogViewModel.openAlbum`, `openArtist`).
- **Les pochettes** sont dans le cache disque de Coil, qui évince ; **les
  paroles du serveur** ne sont qu'en mémoire, 32 au plus (`LyricsRepository`).
- **Écoutes et favoris partent déjà par des files durables** : la table
  `ecoutes_en_attente` (N5 à N12 de `docs/ecoutes-vers-le-serveur.md`, 1 000
  écoutes au plus) et `ecritures_en_attente` (D14 à D21 de
  `docs/donnees-personnelles.md`), qui porte aussi les notes et les signets.
  Seul « en cours d'écoute » se perd hors ligne, comme prévu (N14 à N16).
- **La session survit à l'absence de réseau** : `authorize()` lève
  `Unreachable` et la garde. Seul un renouvellement refusé la ferme.
- **Android Auto et la recherche vocale** ne servent que l'appareil et les
  radios (`BrowseTree`).
- **Aucune playlist mêlée n'existe** : une playlist locale ne range que des
  identifiants MediaStore (`PlaylistSongEntity.songId`).

### Sur le bureau

Le bureau garde une piste, ou une playlist par une boucle qui en télécharge
les pistes une à une. Il n'a de garde ni pour un album, ni pour un artiste, ni
pour les favoris. Il prend toujours l'original, vérifie sa taille et son
empreinte BLAKE3 quand il les connaît, et joue la copie gardée avant le cache
et le réseau. Il n'a ni reprise, ni limite de place, ni suivi d'une playlist
qui change, ni vue de ce qui est gardé (seulement un total et « Vider »). Tout
reste à la déconnexion. Ses mots : « Garder hors ligne », « Gardé hors ligne »
(`commands/remote_auth/transfer.rs`, `remote/download.rs`,
`remote/playback.rs`, `PlaylistView.tsx`).

Android reprend ses mots et sa préférence pour l'original. Il s'en écarte là
où le téléphone l'impose : reprise, limite de place, vue de gestion.

### Ce que le serveur offre

- Un ticket de flux (`POST /api/v2/tracks/{id}/stream-ticket`) vaut une heure
  par défaut, sert plusieurs fois, et n'est vérifié qu'à l'ouverture : un
  transfert commencé finit après son expiration.
- **L'original** a une taille et accepte les plages : il se reprend. Il n'a ni
  `ETag` ni `If-Range` : rien, dans la réponse, ne dit que le fichier a changé
  entre deux morceaux.
- **Un transcodé fait à la demande** n'a ni taille ni plages ; une reprise au
  milieu reçoit 416. Une fois entier dans le cache du serveur, il en a. Si
  l'encodage échoue en route, le flux se termine **comme s'il était complet**
  (`src/media/transcode.rs`).
- Deux transcodages à la fois par compte, quatre en tout, **partagés avec
  l'écoute** ; au-delà, 429.
- `POST /api/v2/catalog/lookup` rend, pour 500 identifiants au plus, la fiche
  avec `size`, `full_hash`, `disc` et `library_id`. Un identifiant absent est
  supprimé, invisible ou momentanément indisponible, sans dire lequel.
- Un fichier absent au scan (disque réseau démonté) envoie un `delete` ; il
  peut revenir avec le même identifiant. La perte d'accès à une bibliothèque
  n'envoie rien : la bibliothèque sort de `/api/v2/libraries`.
- Aucun droit de téléchargement par compte.

Rien de cela ne bloque le premier périmètre.

## Le mécanisme : Media3, et où il s'arrête

`DownloadManager` et un second `SimpleCache` font l'essentiel : index durable,
reprise à l'octet atteint, tâches interrompues remises en file après la mort
du processus. **L'expiration du ticket ne demande pas de mécanisme maison** :
`ProgressiveDownloader` garde l'URI de la requête et rouvre sa source à chaque
essai. Avec le marqueur `waveflow://` comme URI et un résolveur dans la
chaîne, chaque reprise demande un ticket neuf.

Ce résolveur ne peut pas être `RemoteStreamResolver` tel quel : il prend le
compte ouvert à ce moment (`CatalogRepository.streamUrl`) et ne sait rien de
la version du fichier. Or Media3 relance et reprend **sans nous prévenir**.
Les téléchargements ont donc le leur, dès HL1, qui vérifie les deux à chaque
ouverture (HO24, HO30).

Six limites, lues dans les sources, demandent du code à nous :

| Limite de Media3 1.11.1 | Conséquence | Notre part |
|---|---|---|
| `CacheWriter` reprend un flux sans longueur à l'octet N | 416, puis cinq essais, puis `STATE_FAILED` | Pour un transcodé seulement : un `DownloaderFactory` qui retire l'entrée et repart de zéro |
| Une fin de flux propre est consignée comme la longueur du contenu | Un transcodé tronqué passe pour entier | Contrôler taille ou durée avant de dire « gardé » |
| Après cinq relances sans progrès (une dizaine de secondes), `STATE_FAILED`, sans reprise ni cause gardée | Une coupure de réseau suffit à tout arrêter | Garder la cause, relancer plus tard |
| Sur API 31 et plus, `DownloadService` n'appelle pas son planificateur et **reste au premier plan** en attendant le Wi-Fi | Notification permanente, et temps de service consommé pour rien | Suspendre, laisser le service s'arrêter, réveiller par WorkManager |
| Un téléchargement n'a qu'**une** raison d'arrêt ; `setStopReason(null, …)` écrase celle de tous | Lever une pause ferait partir sur le forfait ce qui attendait le Wi-Fi | Tenir les causes nous-mêmes (HO23) |
| `SimpleCache` **supprime** au démarrage un fichier absent de son index | Perdre l'index perd toute la musique gardée | Un index à part (HO7), et retélécharger (HO11) |

WorkManager est une **dépendance nouvelle**. Media3 a un planificateur
(`PlatformScheduler`), mais il démarre un service au premier plan depuis
l'arrière-plan, ce qu'Android 12 et suivants refusent : c'est pourquoi
`DownloadService` ne l'appelle plus à partir de l'API 31.

**Écarté pour commencer : les transferts lancés par l'utilisateur** (« user-
initiated data transfer jobs », API 34). Android les recommande pour ce cas,
mais ni Media3 ni Jetpack ne les gèrent, et il faudrait garder l'autre voie
pour les API 26 à 33. À rouvrir si les mesures de HL3a montrent que le service
s'arrête trop tôt.

**Écartée : la réutilisation du cache de lecture.** Une piste déjà écoutée se
télécharge de nouveau. La clé de ce cache ne dit ni le compte ni la version
du fichier, et une copie doit être prouvée entière.

## Les règles

### Ce qu'on garde

**HO1. On garde une piste, un album ou une playlist du serveur.** (Q1) La
commande n'existe que sur eux. Une piste de l'appareil ne la montre pas : elle
est déjà là. Attendent : les titres favoris, un artiste, les playlists
intelligentes (leurs pistes n'ont pas de fiche rangée) et les épisodes de
podcast (tout en mémoire, P2, et sans empreinte).

**HO2. L'application retient le geste, pas seulement les fichiers.** Garder un
album enregistre « cet album est gardé », par compte, sur disque. Les pistes à
garder sont l'union de ce que demandent les gestes. Une piste gardée par un
album et une playlist n'a **qu'un fichier**, et ne s'efface que quand plus rien
ne la demande.

**HO3. Un album ou une playlist gardés suivent leur contenu.** (Q2) Une piste
ajoutée se télécharge ; une piste retirée s'efface si rien d'autre ne la
demande. Le suivi se fait après les relèves qui existent déjà : un ajout fait
pendant que l'application est fermée arrive à la relève suivante, ou quand on tire
pour actualiser (U14 de `docs/bibliotheque-unifiee.md`). Après une
relève du catalogue, les pistes et les albums gardés passent aussi par
`catalog/lookup`, par 500. Une bibliothèque dont la tête n'a pas bougé depuis
n'a rien de neuf : ses pistes ne se redemandent qu'au bout d'un jour, sauf ce
qui est en suspens (introuvable, départ à confirmer, liste à appliquer). Un
album qui a l'air d'avoir changé se relit par `GET /api/v2/albums/{id}`.
*Raison* : la copie du catalogue n'a ni les versions non préférées (C2) ni les
bibliothèques jamais relevées (U14) ; leurs changements passeraient inaperçus.
Le contenu d'un album est celui de sa page : les versions préférées seulement.

**HO4. Seul un retrait prouvé efface.** Ne plus voir une piste ne prouve rien :
le serveur omet d'une playlist relue les titres momentanément indisponibles,
et la copie du catalogue peut se recréer vide. Dans tous les cas,
`catalog/lookup` doit **encore rendre la piste** ; sinon elle n'est pas
retirée, elle est introuvable (HO31). Il faut en plus :

- pour une playlist, que le serveur ait montré la piste dans **cette** playlist,
  et que le dernier `track_ids` reçu ne la porte plus. Cette liste
  est celle que le serveur garde, pistes invisibles comprises ; la purge d'un
  fichier manquant l'en retire aussi, d'où le `lookup`, qui part **après** la
  réception de cette liste, sous le même compte, et répond en entier. Un
  résultat lu avant elle, même de peu, ne compte pas. La playlist se relit
  enfin : si elle porte encore la piste, rien ne s'efface ;
- pour un album, que la piste ait un autre `album_id`, que l'ancien album soit
  rendu par le **même** `lookup`, que sa page relue ne la montre plus, et
  qu'une relève faite un quart d'heure plus tard au moins le confirme.
  L'identifiant d'un album se calcule sur ses étiquettes (`src/config/pid.rs`
  du serveur) : corriger son titre le change, et l'ancien disparaît. HO5
  s'applique alors, rien ne s'efface ;
- ou, pour un album, que la piste soit devenue une autre version d'un titre de
  cet album (`version_of`), et que la version préférée soit gardée, entière.
  Sinon l'album jouerait le titre deux fois.

Dans tout autre cas, réponse en erreur ou partielle comprise, la piste reste.
*Raison* : une piste de trop ne coûte que de la place ; une piste effacée à
tort manque au moment où il n'y a pas de réseau.

**Le `track_ids` d'une playlist gardée se range dans `hors_ligne.db` avant que
le curseur du journal avance**, dès que le geste existe (HL3b). *Raison* : le
journal ne le redonne pas, et l'application n'en lit aujourd'hui que
l'identifiant de la playlist (`LectureDuJournal.lirePlaylist`). Un instantané
n'en porte pas : après un curseur expiré, une piste absente du `track_ids`
suivant reste, gardée seule. La playlist se relit alors une fois, pour ce qui s'y
est ajouté pendant le trou, et de nouveau quand le catalogue bouge : elle omet un
titre dont le disque est démonté. Elle ne prouve aucun retrait ; ce qu'elle montre
compte comme vu pour la liste d'après.

**Le contenu du geste compte aussi comme vu**, pour les pistes que le serveur
avait déjà rendues dans cette playlist : sinon le premier retrait après
« Garder » ne se suivrait jamais. Mais ce contenu, comme une playlist relue, peut
être **en avance** sur le journal. Une absence ne se juge donc que :

- **le journal rattrapé** : une relève partie après le geste, ou après la
  relecture, l'a lu jusqu'au bout, et le `lookup` vient après elle. Une relève
  coupée entre deux pages a peut-être laissé la liste où la piste est entrée ;
- **sans écriture du téléphone en attente sur cette playlist**, ni encore à
  envoyer, ni reçue par le serveur sans être revenue par la relève. Une écriture
  quitte la file avec la première page qui relit sa playlist ; si la liste qui la
  porte est dans une page suivante, c'est la condition précédente qui protège. Un
  titre que seul le téléphone avait mis dans la playlist ne compte pas comme vu,
  même si son écriture est ensuite abandonnée.

**L'ordre est la preuve.** L'identifiant d'une piste est tiré au hasard à sa
création, et ne resert jamais (`src/storage/catalog/apply.rs` du serveur, dans
`v2.6.0`). Une piste que le `lookup` rend encore après la liste qui ne la porte
plus n'a donc pas été purgée : quelqu'un l'a retirée. Cette règle disait
d'abord l'identifiant calculé sur les étiquettes, ce qui n'est vrai que d'un
album, et demandait en plus de prouver que la piste n'avait pas disparu
entre-temps. C'était faux : un fichier purgé puis retrouvé revient sous un
autre identifiant.

**Un identifiant ne revient que d'une sauvegarde du serveur restaurée.** Une
piste purgée, donc sortie de la playlist, y revient alors, et le `lookup` la
rend de nouveau : sans autre garde, elle passerait pour retirée. Le journal ne
dit pas qu'il a reculé, il répond une page vide. Trois choses le montrent : la
tête d'une bibliothèque plus basse que celle déjà suivie, la playlist relue qui
porte la piste que sa dernière liste n'a plus, et la playlist relue dont
l'`updated_at` est plus ancien que celui que la relève avait lu (le serveur
l'avance à chaque changement, purge comprise). Ce qu'on a vu repart alors à
zéro, comme après une liste illisible, un curseur expiré ou un instantané : il
faut que le serveur montre de nouveau la piste, puis une liste sans elle. Une
piste dont la bibliothèque n'a pas encore de tête retenue ne se juge pas : rien ne
dirait la restauration.

**Au moment d'écrire, tout se revérifie** sous le verrou du moteur : la session
relue, le même compte, le même geste toujours là, la même dernière liste. Une
liste plus récente arrivée entre-temps fait recommencer.

**HO5. Une playlist ou un album disparus du serveur restent gardés**, avec la
mention « Introuvable sur le serveur », jusqu'à ce que l'utilisateur les
retire.

### Où, et sous quelle clé

**HO6. La musique va dans l'espace privé**, sous
`noBackupFilesDir/hors-ligne/`, dans un `SimpleCache` à part avec
`NoOpCacheEvictor`. Ni Android ni l'application ne l'évincent. Elle part
avec la désinstallation ou « Effacer les données ». La carte SD attend : elle
peut se retirer en pleine lecture.

**HO7. Les fiches vont dans une base à part**, `hors_ligne.db` : les gestes,
les pistes gardées (compte, identifiant, rendu, empreinte, taille, état, cause
d'échec) et la fiche entière (titre, artiste, album, disque, numéro, durée,
gains, bibliothèque, pochette, paroles). *Raison* : `catalogue.db` peut se
recréer vide, et ne porte ni taille ni disque. `size`, `full_hash` et `disc`
se lisent par `catalog/lookup` au moment de garder ; `catalogue.db` ne change
pas. À l'inverse de `catalogue.db`, cette base **n'est jamais recréée pour
changer de version** : elle a de vraies migrations. L'index de Media3 pour
les copies va lui aussi dans un fichier à part, `hors_ligne_media3.db`
(`DefaultDatabaseProvider`), et non dans `exoplayer_internal.db`, que le cache
de lecture utilise.

**HO8. Rien de cela n'est sauvegardé.** `hors_ligne.db`,
`hors_ligne_media3.db` et `exoplayer_internal.db`, avec leurs fichiers `-wal`,
`-shm` et `-journal`, sont exclus dans `backup_rules.xml` et
`data_extraction_rules.xml`. La troisième existe déjà et ne l'est pas
aujourd'hui. *Raison* : restaurées sans
les fichiers, ces bases annonceraient une musique absente.

**HO9. La clé porte le compte, l'identifiant, le rendu et l'empreinte.** Deux
comptes, deux qualités ou deux versions du fichier ne se mêlent jamais.

**HO10. « Gardé » se dit après contrôle.** Une copie d'un original devient
lisible quand son nombre d'octets est celui de `size`. Sinon elle est effacée
et retentée (HO22). Pour un transcodé (HL6), une fin propre ne prouve rien :
l'application rouvre le flux sur son premier octet. Un encodage réussi est
alors dans le cache du serveur, qui en donne la taille ; un encodage échoué
n'y est jamais (déduit de `transcode.rs`). Si le serveur ne donne pas de
taille, reste la durée, à deux secondes près : elle écarte une copie
nettement tronquée, **pas** une coupure plus courte. L'empreinte BLAKE3 n'est
pas vérifiée : la brique n'existe pas sur Android (#177). Un fichier remplacé
par un autre de même taille, avant le scan du serveur, passerait donc
(déduit).

**HO11. Au démarrage, les fiches et les fichiers se réconcilient.** Une piste
dite gardée dont la copie n'est plus entière redevient « à télécharger » ; un
fichier sans fiche s'efface. Avant la fin de ce contrôle, aucune piste n'est
annoncée gardée.

**Si `hors_ligne.db` a été recréée alors que le cache n'est pas vide, les
fiches se reconstruisent d'abord.** Une marque « reconstruction finie »
s'écrit dans la même transaction que les fiches ; **tant qu'elle manque, aucun
fichier ne s'efface**, même après un processus tué au milieu. La source est
l'index de Media3 : chaque requête porte, dans `DownloadRequest.data`, le
compte, l'identifiant, le rendu, l'empreinte, la taille et la fiche de HO7,
sauf les paroles, redemandées au serveur. Les pistes sont alors gardées
une à une : les gestes sur les albums et les playlists sont perdus. *Raison* :
une base corrompue ne doit pas effacer dix gigaoctets, ni laisser sans nom, ou
hors de portée de HO32, des titres que le serveur ne rend plus.

**L'inverse ne se rattrape pas** : si l'index de Media3 est perdu, les fichiers
ne sont plus attribuables et `SimpleCache` les supprime. Tout se retélécharge,
sauf les titres qui ne sont plus sur le serveur ; l'application le dit.

### La qualité

**HO12. On garde le fichier d'origine.** (Q3) *Raison* : il se reprend, sa
taille est connue d'avance et se contrôle, il ne prend aucun des deux
transcodages du compte, et c'est ce que fait le bureau. Son prix est la place :
environ 30 Mo pour un titre en FLAC (ordre de grandeur, à mesurer).

**HO13. La qualité gardée a son propre réglage**, à côté de ceux de l'écoute :
« Qualité d'origine » par défaut, puis « Haute » et « Économie » quand le lot
HL6 est livré. Avant HL6, le réglage ne se montre pas.

**HO14. Changer ce réglage ne touche pas ce qui est gardé.** Il vaut pour les
pistes téléchargées ensuite ; l'écran le dit. *Raison* : retélécharger dix
gigaoctets doit être un geste, pas l'effet d'un réglage.

### Le réseau et la place

**HO15. Le Wi-Fi non facturé par défaut.** (Q4) Sur un réseau facturé, la piste
attend et le dit : « En attente du Wi-Fi ». « Continuer sur les données
mobiles » montre le volume, demande confirmation, et vaut pour **ce qui
attend à ce moment**, pas pour la suite. Un réglage, éteint par défaut,
autorise toujours les données mobiles. La mesure est celle de
`surLiaisonNonFacturee` : un Wi-Fi déclaré facturé compte comme tel. Les
conditions de Media3 valent pour tout le gestionnaire : l'accord au cas par
cas passe par les causes d'arrêt de HO23.

**HO16. Une limite de place, choisie par l'utilisateur.** (Q5) 10 Go par
défaut ; 5, 10, 20, 50 ou sans limite. Elle compte tous les comptes. De plus,
un téléchargement ne commence pas s'il laisse moins de 1 Go libre.

**HO17. À la limite, on s'arrête et on le dit ; on n'efface jamais pour faire
de la place.** Les pistes restantes attendent : « Limite de place atteinte ».
Elles reprennent si la limite monte ou si de la place se libère. Baisser la
limite sous la place prise n'efface rien. Avant de garder un album ou une
playlist, l'application compare leur taille à la place disponible et le dit
s'ils ne tiennent pas.

**HO18. Deux téléchargements à la fois, dans l'ordre des gestes**, puis dans
l'ordre de l'album ou de la playlist. Pour un transcodé, un seul : le second
transcodage du compte reste à l'écoute. La file d'attente est dans
`hors_ligne.db` : l'application ne confie à Media3 que les pistes qui peuvent
partir tout de suite. *Raison* : Media3 ordonne sur l'heure d'ajout seule, à la
milliseconde, et une piste relancée repasse derrière toutes les autres.

### L'avancement et les erreurs

**HO19. Une notification montre l'avancement** : « 3 sur 12 », le volume, et
« Mettre en pause ». Android 13 et plus demandent une permission : elle est
demandée au premier « Garder hors ligne », jamais au démarrage. **Un refus
n'empêche rien** ; l'avancement reste visible dans l'application.

**HO20. Le service ne tourne que pour télécharger.** De type `dataSync`, il
démarre au geste, application visible. Dès qu'il ne reste rien à faire, ou que
le réseau permis manque, il s'arrête et la notification part. Un travail
WorkManager unique, contraint au réseau permis et à un stockage non bas,
reprend plus tard, y compris après un redémarrage du téléphone. Il télécharge
**lui-même**, sans demander le service : Android 12 et plus refusent de le
démarrer depuis l'arrière-plan.

**Un seul objet, porté par l'application, décide de reprendre et de suspendre**
le `DownloadManager` ; le service et le travail ne font que tenir le processus
en vie. Le travail ne suspend, à la fin de son temps, que si le service ne
tourne pas. *Raison* : les deux peuvent tourner ensemble, quand l'application se
rouvre pendant un travail.

**HO21. Une limite de temps suspend, elle n'échoue pas.** Android 15 et plus
donnent au type `dataSync` six heures par vingt-quatre heures en arrière-plan ;
un travail WorkManager a une dizaine de minutes par passage, avec un quota.
Le `DownloadService` de Media3 se contente de s'arrêter : notre service suspend
d'abord les téléchargements, et la suite est planifiée. Rouvrir l'application
reprend tout de suite. L'écran ne promet donc aucune heure de fin.

**HO22. Un échec garde sa cause.** Media3 ne la garde pas ; nous oui. Réseau
perdu, serveur injoignable, 429 : la piste redevient « en attente » et repart
au réveil suivant. Copie incomplète ou erreur du serveur : trois réveils, puis
« Échec », avec la cause et « Réessayer ». Une piste en échec n'arrête pas les
autres.

**HO23. La pause est durable, et ne lève qu'elle-même.** Elle survit à la mort
du processus et au redémarrage. Une piste peut attendre pour plusieurs causes
à la fois : pause, réseau, place, temps, compte. Ce que l'utilisateur a décidé
est tenu dans `hors_ligne.db`, le reste se remesure (voir « Ce que HL3a a
construit ») ; ce que Media3 a le droit de télécharger en est déduit, piste
par piste, à chaque changement, à chaque ajout, **et au démarrage du processus,
avant toute reprise**. *Raison* : Media3 ne retient qu'une raison d'arrêt, et
reprendre après une pause ferait partir sur les données mobiles des pistes qui
attendaient le Wi-Fi. De même, le service de Media3 redémarrerait seul après la
mort du processus (`START_STICKY`) et remettrait en route ce qui était en cours,
quel que soit le réseau. `pauseDownloads()` ne convient pas : il ne vit qu'en mémoire.

**HO24. Chaque ouverture vérifie la version.** Le résolveur des téléchargements
relit `full_hash` avant chaque ticket, relances de Media3 comprises. S'il a
changé, il refuse, et l'application efface le début et repart. *Raison* : sans
`If-Range`, la fin du nouveau fichier se collerait au début de l'ancien. Reste
la fenêtre entre le remplacement et le scan, et l'instant entre cette lecture
et l'ouverture ; HO10 en rattrape la plupart, par la taille. L'empreinte
vérifiée les fermerait toutes : à ajouter quand #177 l'apportera.

### La lecture

**HO25. Une copie gardée se joue toujours de préférence**, quels que soient le
réseau et la qualité d'écoute choisie : elle ne demande ni ticket ni octet. La
décision se pose **sur le marqueur**, à l'entrée en file, comme le rendu. Une
copie qui se termine pendant la lecture ne vaut que pour les pistes non
commencées. `PistesAVenir` ne change pas une piste marquée. Une copie
illisible repasse au réseau s'il y en a un, et redevient « à télécharger ».

**HO26. Rien d'autre ne change à l'oreille.** Le début, l'enchaînement et le
ReplayGain (par les gains de la fiche) marchent sans réseau. Le saut dans une
copie est celui de Media3 ; il ne relance jamais un flux par `offset_ms`. Pour
une copie Opus : (à essayer), avant de livrer HL6.

**HO27. Les pochettes et les paroles se gardent avec la piste.** Une pochette
par empreinte, servie par l'`ImageLoader` de l'application : la notification
et l'écran verrouillé l'ont donc aussi, par `CoilBitmapLoader`. Si l'une
manque, la piste reste gardée et jouable.

**HO28. Sans réseau, une piste injouable est sautée.** (Q6) « Jouable sans
réseau » veut dire gardée, **ou entière dans le cache de lecture** pour le
rendu de son marqueur : celle-là se joue déjà aujourd'hui, et ne doit pas se
perdre. La lecture passe à la prochaine piste jouable et le dit : « 2 titres
sautés : pas gardés hors ligne ». S'il n'y en a plus, elle s'arrête avec
l'erreur d'aujourd'hui. Le saut ne vaut que pour une panne de **réseau** : un
404 ou un fichier illisible gardent leur comportement. Avec la répétition, un
tour entier sans piste jouable arrête la lecture. *Raison* : dans un tunnel,
la file ne doit pas s'arrêter au premier titre manquant.

**HO29. Les écoutes, favoris et notes faits hors ligne partent au retour du
réseau**, par les files qui existent. Une piste gardée y entre comme une piste
diffusée : même identifiant, même compte. Rien à construire, un test à écrire.

### Le compte et les changements du serveur

**HO30. Une session expirée sans réseau n'empêche pas d'écouter.** La session
reste ouverte tant que le serveur n'a pas refusé. Un téléchargement, lui, ne
part que sous le compte qui l'a demandé, vérifié à chaque ouverture ; sinon il
attend.

**HO31. Une piste que le serveur ne rend plus reste gardée et jouable**, avec
« Introuvable sur le serveur ». (Q9) Si elle revient, la mention part. *Raison
du mot* : `lookup` ne distingue pas une piste supprimée d'un disque débranché ;
dire « supprimée » serait parfois faux.

**HO32. Une bibliothèque retirée au compte emporte ses pistes gardées.** (Q9)
Quand une réponse réussie de `/api/v2/libraries` ne la contient plus, ses
pistes sont effacées et l'application le dit : « 14 titres retirés : vous
n'avez plus accès à “Jazz” ». Une réponse en échec ne prouve rien. Le client
ne distingue pas un accès retiré d'une bibliothèque supprimée.

**HO33. Un fichier modifié se retélécharge**, quand `full_hash` a changé, avec
les règles de réseau et de place. L'ancienne copie se joue jusqu'à ce que la
nouvelle soit entière. Si seule la fiche a changé, seule la fiche est mise à
jour. Un simple changement d'étiquettes dans le fichier change l'empreinte :
il se retélécharge aussi.

**HO34. Se déconnecter garde les fichiers, et le dit.** (Q8) Comme les autres
données du compte (D8 bis), ils deviennent invisibles et attendent son retour.
Le dialogue donne leur taille : « 3,2 Go de musique gardée resteront sur ce
téléphone ». « Se déconnecter et effacer ses données » les efface, avec la
même époque et la même reprise au démarrage (D8 bis, D8 ter).

**HO35. Un compte ne voit ni n'écoute jamais la musique d'un autre.** À la
déconnexion, la piste en cours finit ; toutes les pistes du serveur qui la
suivent sortent de la file, gardées, dans le cache de lecture ou à diffuser.
Si un autre compte s'ouvre avant la fin, elle s'arrête. **La clé du cache de
lecture porte aussi le compte** (`cleDuCompte`), dès HL2 : celui de la session
quand la piste entre en file. *Raison* : ce cache passe avant le résolveur de
tickets, et une piste entière s'y lit sans rien demander au serveur. Sa clé ne
nomme aujourd'hui ni le serveur ni le compte : les octets rangés sous l'un se
joueraient sous un autre, sans que le serveur ait pu refuser. Les entrées
d'avant, sans compte, ne se lisent plus ; elles s'évincent avec le temps.
Une copie ne s'ouvre que si son compte est celui de la session ; la piste en
cours fait exception tant qu'aucun autre compte n'est ouvert, sinon un saut
l'interromprait. La place prise par les autres comptes, elle, se voit : « Autres comptes : 1,4 Go »,
avec « Effacer », qui demande confirmation. *Raison* : sinon la limite serait atteinte sans explication. Un
serveur est une partie du compte (`cleDuCompte`) : changer son adresse fait un
autre compte, donc d'autres fichiers.

**HO36. Effacer se fait en deux temps.** La piste disparaît tout de suite des
listes ; si elle joue, son fichier s'efface quand la lecture la quitte. Un
effacement interrompu reprend au démarrage. « Retirer » agit sans demander
pour une piste ; pour un album, une playlist ou tout, il annonce le nombre et
la place.

### Ce qu'on voit

**HO37. « Garder hors ligne », « Gardé hors ligne », « Retirer du
téléphone ».** Le geste est dans le menu d'une piste et dans les pages album
et playlist. Une piste demandée aussi par un album ou une playlist ne se
retire pas seule : le menu le dit (« Gardé avec l'album “…” ») et mène à lui.
Sans cela, le retrait serait défait à la relève suivante.

**HO38. L'état se voit sur la ligne et la page**, sous quatre formes : en
attente, en cours, gardé, échec. Toujours une icône **et** un texte pour
TalkBack (« Gardé hors ligne »), jamais la couleur seule ; cibles de 48 dp ;
l'accent reste réservé à ce que `docs/design/` lui donne. Une page partielle
dit « 8 titres sur 12 ». TalkBack annonce le début et la fin d'un geste, pas
chaque pour cent.

**HO39. « Musique gardée » montre tout**, sous Réglages ▸ Serveur : place
prise et limite, ce qui est en cours, les albums, playlists et pistes gardés
avec leur taille, « Retirer », « Tout retirer », pause et reprise, réglages de
réseau et de limite. Elle est distincte du « Cache de lecture ». **Tout y
marche sans réseau** : un album ou une playlist gardés s'y ouvrent et s'y
jouent depuis `hors_ligne.db`, et la page d'un album gardé se lit de même
d'où qu'on l'ouvre.

**HO40. Un filtre « Hors ligne ».** (Q7) Quatrième valeur du filtre de source
(E1), il montre l'appareil et les pistes gardées. Une piste qui n'est que dans
le cache de lecture n'y est pas : elle peut disparaître à tout moment.
**L'application ne le choisit jamais seule.** Il a son état vide. Une version
plus ancienne le lit comme « Tout » (U2). La file reste d'une seule source
(U18).

**HO41. Sans réseau, ce qui ne se jouera pas se voit avant de toucher.** Une
piste du serveur injouable (HO28) est grisée et se dit « Pas gardée hors
ligne ». La toucher ne remplace pas la file ; elle explique.

**HO42. Une absence de réseau est un indice, pas un verdict.** Android dit un
réseau « validé » quand il atteint Internet ; un serveur à la maison peut
répondre sans cela. L'indication de HO41 ne bloque donc jamais une lecture que
le serveur accepterait : un toucher tente d'abord le serveur si un réseau
quelconque est là. En revanche, `Requirements` de Media3 exige un réseau
validé : **sur un Wi-Fi sans Internet, les téléchargements attendent**, et
l'écran le dit.

## Les cas limites

| Cas | Ce qu'on observe |
|---|---|
| Garder deux fois le même album | Rien de plus : un seul geste, les mêmes fichiers |
| Retirer pendant le téléchargement | La tâche s'arrête, ses octets s'effacent |
| Garder sans réseau | Le geste est retenu ; il commence quand le réseau permis revient |
| Le même titre deux fois dans une playlist | Un fichier, compté une fois |
| Le téléphone se remplit pendant un transfert | Arrêt, « Plus de place sur le téléphone », ce qui est entier reste |
| Processus tué à la moitié d'une piste | Original : reprise à l'octet atteint. Transcodé : depuis le début |
| Disque du serveur démonté, puis remonté | Rien ne s'efface ; « Introuvable sur le serveur » entre les deux |
| Fichier manquant purgé par le serveur | Il sort des playlists du serveur, il reste sur le téléphone, « Introuvable sur le serveur » (HO4, HO31). Retrouvé ensuite, il revient sous un autre identifiant : c'est une autre piste |
| Sauvegarde du serveur restaurée | Rien ne s'efface tant que le serveur n'a pas montré de nouveau la piste, puis une liste sans elle (HO4). Une exception rare est dite dans « Ce que HL5 a construit » |
| Album renommé ou réétiqueté | Rien ne s'efface ; l'ancien album reste gardé, « Introuvable sur le serveur » (HO5) |
| `hors_ligne.db` illisible | HO11 : les fichiers restent, les fiches se reconstruisent |
| Index de Media3 illisible | HO11 : tout redevient « à télécharger », et l'application le dit |
| Version non préférée d'un titre | Gardée sous son propre identifiant ; sa fiche vient de `hors_ligne.db`, la copie du catalogue ne l'ayant pas |
| Compte rouvert pendant l'effacement | Comme D8 bis : l'effacement finit, puis le compte repart de rien |
| Horloge du téléphone changée | Aucun effet : une copie n'a pas de date limite |

## Le découpage en lots

Chaque lot se livre seul et laisse l'application entière. « Prouvé » veut dire
un test JVM qui échoue sans le code.

| Lot | Contenu | Règles | Dépend de | Prouvé par |
|---|---|---|---|---|
| **HL1** Le magasin et le moteur (**construit**) | `hors_ligne.db`, second cache, téléchargement d'un original, résolveur à part, contrôle, causes d'échec, réconciliation, sauvegarde. Sans interface : livrable, mais invisible | HO2, HO6 à HO9, HO10 pour l'original, HO11, HO12, HO18, HO22, HO24, HO30 | rien | `MockWebServer` : coupure puis reprise, ticket renouvelé, empreinte changée, compte changé, taille fausse ; Robolectric : redémarrage, base recréée, reconstruction interrompue |
| **HL2** La lecture (**construit**) | Marqueur, lecture sans amont, pochettes, paroles, titres sautés, écoutes | HO25 à HO29, HO35 pour la clé du cache de lecture | HL1 | Vraie chaîne Media3, serveur éteint : aucune requête ; deux comptes, un même identifiant, deux sons différents : le second ne reçoit jamais les octets du premier |
| **HL3a** Le moteur en arrière-plan (**construit**) | Service, notification et sa pause, réveil, réseau, limite de place, causes d'arrêt. Sans geste ni écran : livrable, mais invisible | HO15 à HO17 et HO19 pour le moteur, HO20, HO21, HO23 | HL1 | Règles pures (causes, limite) ; Robolectric : le service s'arrête quand le réseau manque, la pause survit au redémarrage, un processus relancé en réseau facturé ne télécharge rien, service et travail ensemble ; durées et quotas sur l'appareil |
| **HL3b** Les écrans et les comptes (**construit**) | Menus, états, page « Musique gardée », réglages et accords, permission de notifier, déconnexion, accès retiré, `track_ids` rangé | HO1, HO4 pour `track_ids`, HO32, HO34 à HO39, et la part visible de HO15 à HO17 et HO19 | HL2, HL3a | ViewModel en JVM ; page ouverte serveur éteint ; à la déconnexion, les pistes du serveur qui suivent quittent la file ; `MockWebServer` : bibliothèque retirée, réponse en échec |
| **HL4** Le filtre | « Hors ligne », lignes grisées | HO40 à HO42 | HL3b | Règles pures et ViewModel |
| **HL5** Le suivi (**construit**) | Ajouts, retraits, fichiers modifiés, suppressions | HO3 à HO5, HO31, HO33 | HL3b | `MockWebServer` : disque démonté puis remonté, purge, piste purgée puis restaurée pendant le délai de grâce, piste supprimée dont le fichier revient sous un autre identifiant, sauvegarde du serveur restaurée, album réétiqueté, copie recréée vide, `lookup` en erreur |
| **HL6** La qualité transcodée | Réglage, téléchargeur maison, contrôle de fin | HO10 pour le transcodé, HO13, HO14, HO18, HO26 | HL3b | Flux coupé, flux tronqué terminé proprement |
| **HL7** Android Auto et la voix | Playlists et albums gardés dans l'arbre, recherche vocale | à écrire dans le lot | HL2, HL3b | `MediaBrowser` réel sous Robolectric |

**La fonction devient visible à HL3b.** Avant lui, HL1 et HL3a ne changent rien
à l'écran, et HL2 un seul point : sans réseau, un titre injouable est sauté et
annoncé (HO28), au lieu d'arrêter la file. HL2 et HL3a sont indépendants. HL4,
HL5 et HL6 le sont aussi.
Ensuite, chacun dans son lot : favoris, artiste, podcasts, carte SD.

## Ce que HL1 a construit

Le code est dans `app/src/main/java/app/waveflow/horsligne`, la base dans
`HorsLigneDatabase.kt`, à côté des autres (`data/local`). `MoteurHorsLigne` est la seule porte : garder,
retirer, réessayer, réveiller, observer, effacer un compte. **Dans
l'application livrée, rien ne se télécharge** : aucun écran n'appelle encore le
moteur. Tant que rien n'a été gardé,
le démarrage regarde si la base et le dossier existent, et s'arrête là : ni
fichier, ni requête.

Aucune règle n'a changé. Voici ce qu'elles ne disaient pas, et que le code a
tranché :

- **La file d'attente n'est pas une table.** C'est la requête des pistes « en
  attente », dans l'ordre des gestes puis de leur contenu (HO18) : une table à
  part pourrait se désaccorder des gestes.
- **Une piste naît sans fiche** : garder sans réseau retient le geste, et la
  fiche se lit quand la piste peut partir. Dans un lot de 500 au plus, et sans
  laisser une piste suivante passer devant.
- **La clé porte le compte haché** (SHA-256), pas en clair : il contient
  l'adresse du serveur, et Media3 écrit la clé dans le journal quand un
  téléchargement échoue. `DownloadRequest.data`, qui n'est pas journalisé, le
  garde en clair pour HO11.
- **Certaines causes arrêtent toute la file jusqu'au réveil** : serveur
  injoignable, 429, compte, stockage. Les pistes suivantes échoueraient de même,
  une à une. Une piste déjà partie qui réussit entre-temps ne rouvre pas la file.
  Un transfert coupé n'arrête que la sienne, puisque le serveur venait
  de répondre. « Introuvable » se compte comme une erreur du serveur.
- **Un échec d'avant le dernier réveil n'arrête rien** : le réseau est peut-être
  revenu depuis. Celui d'un téléchargement se note, et la piste repart une fois
  sans attendre un autre réveil ; sauf au quatrième échec compté, qui la met en
  « Échec » comme toujours (HO22). Celui d'une lecture de fiches ne se note même
  pas : la file la redemande.
- **Un fichier vide ou sans empreinte passe pour introuvable** : sa copie ne
  pourrait ni se nommer ni se contrôler. Les autres pistes du lot continuent.
- **Une fin que la base n'a pas pu noter se rejoue au réveil** : Media3 ne la dit
  qu'une fois.
- **Après une copie de mauvaise taille, la fiche se relit** : c'est peut-être la
  taille annoncée qui était fausse.
- **Une version changée fait repartir la piste aussitôt, une seule fois par
  réveil** (HO24).
- **Une réponse finie avant sa longueur annoncée compte comme une coupure**, et
  se reprend à l'octet atteint ; sans cela le cache consignerait une longueur
  fausse, et tout serait à refaire.
- **La réconciliation mesure les fichiers eux-mêmes** : le cache s'en tient à la
  longueur de son index, et ne verrait pas un fichier tronqué (HO11).

Trois faits de Media3 1.11.1 s'ajoutent aux six limites du tableau, lus dans les
sources :

- `DownloadManager` ne rattrape que les `IOException` en lisant son index : une
  seule ligne abîmée ferait tomber l'application à chaque démarrage.
  `IndexTolerant` la saute ;
- `SimpleCache` ne lève pas quand son index ne s'ouvre pas, il se dit vide. Il
  faut le lui demander (`checkInitialization`) avant de réconcilier, sinon tout
  passerait pour perdu ;
- `CacheDataSource` écrit dans l'index l'adresse d'où viennent les octets quand
  elle diffère de celle demandée : le ticket et l'adresse du serveur. La source
  des téléchargements lui rend donc le marqueur.

**Ce qui attend
HL3b** : `effacerLeCompte` est prêt et éprouvé, mais « Se déconnecter et effacer
ses données » ne l'appelle pas encore (HO34).

## Ce que HL2 a construit

Une piste gardée se joue depuis le téléphone, avec sa pochette et ses paroles,
et un titre injouable sans réseau est sauté. Le geste « Garder » n'existe
toujours pas : dans l'application livrée, seuls changent le saut (HO28) et la clé
du cache de lecture (HO35). Ce que le code a tranché :

**La copie (HO25, HO26)**

- **Le marqueur porte le compte et la copie** :
  `waveflow://track/<id>?compte=<haché>&copie=<clé>`, ou le rendu à la place de
  la copie. `BrowseCallback` les pose à l'entrée en file et écrase ce que
  l'appelant aurait écrit. `AiguillageDesPistes` choisit la source à
  l'ouverture : une copie se lit dans le magasin du moteur, sans rien derrière.
- **Une copie n'a ni rendu ni décalage.** Le nouveau rendu d'un changement de
  réseau, la répétition et la boucle A-B la laissent telle quelle ; un saut est
  celui de Media3.
- **Le contrôle du démarrage peut ne pas être fini** quand une file se pose. Elle
  l'attend trois secondes au plus, sans bloquer le fil principal ; une file de
  l'appareil n'attend rien. Au-delà, ses pistes partent du serveur, et celles qui
  n'ont pas commencé prennent leur copie quand le contrôle finit.
- **Une copie qui finit pendant l'écoute** vaut pour les pistes à venir, sous
  les gardes de Q6 à Q9. La piste en cours reste en flux ; si le réseau tombe,
  elle continue depuis sa copie, à la même position.
- **Une copie retirée pendant qu'elle joue** : ce qui est ouvert ou déjà lu
  d'avance s'entend encore. Dès qu'il faut rouvrir le fichier, la piste repasse
  au serveur à la même position, ou se saute sans réseau.
- **Une copie illisible repasse au serveur**, et le moteur l'apprend
  (`signalerIllisible`). Il remet « à télécharger » celle à qui il manque des
  octets. Si tous les octets sont là, c'est peut-être le fichier du serveur qui
  ne se lit pas : la copie n'est refaite que si ce même original vient de se lire
  depuis le serveur, et une fois par processus au plus, complétée ou refaite.

**Le compte (HO35)**

- La clé du cache de lecture commence par le compte haché, comme celle des
  copies. **Celle des épisodes aussi** : ils passent par la même fonction et le
  même cache, et la raison vaut pour eux. Une piste entrée en file
  sans session n'y lit ni n'y écrit ; entrée sous un compte, elle s'y lit encore
  une fois la session fermée, et la piste en cours finit. Les radios n'y passent pas.
- Une piste ne s'ouvre pas quand un autre compte est ouvert, copie, cache ou
  flux. Sortir les pistes de la file à la déconnexion attend HL3b.
- Le cache de lecture rend le marqueur comme adresse : les deux caches font de
  même.

**Le saut (HO28)**

- Il vient après les relances de Media3 : **3,7 s** mesurées sous Robolectric, à
  l'horloge du lecteur, quand la connexion se ferme aussitôt. Trois relances
  espacées de 0, 1 et 2 s en font l'essentiel.
- **Sans aucun réseau, rien ne se tente** : l'ouverture échoue aussitôt, et le
  saut garde ce délai. Un VPN seul n'est pas un réseau : son interface reste
  debout en mode avion, Android la dit vérifiée, et chaque connexion y attendait
  dix secondes, soit 30 à 40 s avant le saut sur un Z Flip 8. Au moindre doute, le
  réseau est là : service absent, droit refusé, réseau sans Internet (le serveur
  peut être sur le Wi-Fi de la maison), serveur sur le téléphone, partage de
  connexion ouvert.
- **Un réseau présent mais muet** : un ticket s'attend 7 s au plus, nom du
  serveur et corps compris (le double au pire, si cinq tickets abandonnés
  occupent encore les places d'OkHttp), et passé 10 s sans rien recevoir,
  l'échec suivant suffit au lieu du quatrième. Cela fait deux essais, environ 14
  s ; c'est un calcul, non une mesure sur l'appareil. Quatre cas durent plus :
  un jeton à renouveler garde les délais des autres appels, parce qu'une coupure
  en vol fermerait la session ; un serveur qui donne le ticket puis se tait
  garde les 8 s de Media3 par essai, soit 16 s ; un titre dont le début vient du
  cache demande un essai de plus, soit 22 s environ ; un flux coupé net pendant
  qu'il arrivait aussi, soit 15 s après la coupure. Des octets reçus du réseau
  sont une réponse, et l'attente repart de là : un essai qui en rend
  quelques-uns puis se tait attend ses 8 s de lecture, puis deux tickets de 7 s,
  soit 25 s environ, moins ce que le tampon joue pendant ce temps. Un serveur
  qui en rendrait un peu à chaque essai garde les relances de Media3, sans borne
  de temps.
- **Une panne n'est jamais définitive**, sauf celle d'un transcodage coupé en
  route, que le serveur ne sait pas reprendre à l'octet : elle garde sa propre
  reprise (R25 de `docs/deplacement-dans-un-transcodage.md`). Pour le reste,
  Media3 redemande sans fin une piste préparée d'avance, toutes les 5 s au plus.
  Le réseau revenu avant son tour, elle se joue. Seul un retour juste avant peut
  encore la faire sauter : dans les 5 dernières secondes, ou les 12 si le réseau
  était muet et qu'un essai attendait.
- **Panne de réseau** : pas de connexion, ou aucune réponse. Tout code HTTP est
  une réponse et garde son erreur, `503` compris. Un serveur éteint alors que le
  réseau va bien fait donc sauter aussi : le téléphone ne voit pas la différence.
- La suivante est celle de l'ordre réel, aléatoire et répétition compris. Un
  tour sans rien de jouable laisse l'erreur. **Répéter un titre fait un tour de
  ce seul titre** : la lecture s'arrête.
- **« Précédent » vers un titre injouable** repart vers le prochain jouable, qui
  peut être celui qu'on quittait.
- **En pause, rien ne se saute** : l'erreur reste, et la reprise réessaie.
- L'annonce se dit quand la piste atteinte est prête, une fois pour tous les
  titres passés. Écran fermé, elle se perd, comme celle du repli sur l'original.

**Les pochettes et les paroles (HO27)**

- Elles se demandent **après** « gardée », une à la fois, si `DroitDePartir`
  accorde la piste. Une panne de réseau, de compte ou de place attend le réveil ;
  les autres échecs se comptent, et la piste s'en passe au quatrième. Rien de
  cela n'arrête la file de la musique.
- **Les images sont à côté du dossier de la musique**, dans
  `noBackupFilesDir/hors-ligne-pochettes/`, et non dedans comme le disait HO6 :
  `SimpleCache` supprime de son dossier ce qu'il ne reconnaît pas. Une par compte
  et par empreinte ; elles partent avec la dernière piste qui les montre.
- Une réponse qui n'est pas une image lisible ne se garde pas : un portail Wi-Fi
  répond `200` avec sa page, et une image vide passerait devant la bonne.
- **`hors_ligne.db` passe en version 2** par une vraie migration, qui ajoute la
  table `complements` : les paroles, et ce qui reste à demander.
- Des paroles gardées se lisent sans demander le serveur : corrigées là-bas,
  elles ne changent pas ici avant HL5. « Pas de paroles » ne sert que s'il ne
  répond pas.

**Les écoutes (HO29)** : rien n'a été construit. Une copie se note, entre en
file et part au retour du réseau comme une piste diffusée.

**Ce qui attend HL3b** : pour effacer en deux temps (HO36), savoir
quelle copie joue (`copieOfRemoteUri` sur la piste courante) et attendre qu'elle
la quitte ; à la déconnexion, sortir de la file les pistes dont
`compteOfRemoteUri` est ce compte ; pour jouer un album gardé sans serveur,
bâtir les pistes depuis `FicheGardee`, gains compris.

## Ce que HL3a a construit

Les pistes gardées se téléchargent, application ouverte, fermée ou processus
mort. Aucun écran ne commande encore rien (HL3b) : dans l'application livrée,
rien ne change à l'écran. Tant que rien n'a été gardé, il n'y a ni service, ni
travail, ni canal de notification, ni suivi du réseau, et WorkManager ne
s'initialise même pas (`WaveFlowApp.workManagerConfiguration`).

**Les causes d'attente (HO15 à HO17, HO23)**

- **`causesDAttente` les calcule toutes, piste par piste**, à chaque décision du
  moteur ; une piste part quand il n'en reste aucune. Le moteur donne à Media3 une
  seule raison d'arrêt, et n'en lit aucune : en lever une ne lève donc jamais les
  autres.
- **Seul ce que l'utilisateur a demandé est écrit** dans `hors_ligne.db`, en
  version 3 : la pause, le réglage des données mobiles, la limite, et l'accord de
  chaque piste (`accord_mobile`). *Écart avec HO23*, qui les voulait toutes dans
  la base : le réseau, la place, le temps et le compte d'un processus mort ne
  disent rien du suivant. Ils se remesurent, et retiennent tout tant qu'ils ne
  l'ont pas été.
- **Le temps est une cause comme les autres** : il manque quand ni l'écran, ni le
  service, ni un travail de fond ne tient l'application (`Tenant`).
- **L'accord tombe** quand la piste est gardée puis perdue, ou passe en
  « Échec » : « Réessayer » n'est pas accepter les données mobiles. De même quand
  ce qui est reçu s'efface pour repartir de zéro, parce que la taille est fausse ou
  que le fichier a changé : l'accord valait pour le volume annoncé.

**Le réseau (HO15, HO42)**

- **Il se lit deux fois** : suivi par `liaisonsPourTelecharger`, puis relu juste
  avant chaque demande, entre le ticket et le flux compris. Media3 rouvre une
  connexion coupée sans prévenir, et l'annonce d'Android peut tarder. Seules les
  fiches d'un lot, les pochettes et les paroles ne le relisent pas une fois la
  demande lancée, même si un jeton refusé la fait recommencer.
- **Media3 n'en juge plus** (`Requirements(0)`) : en désaccord avec nous, il
  garderait « en file » une piste que le moteur croit partie, et le service
  attendrait avec elle.
- **Un réseau qu'Android n'a pas vérifié compte pour absent** : un Wi-Fi sans
  Internet, un portail. Un serveur du réseau local attend donc aussi (HO42).
- **Un VPN compte pour ce qu'Android en dit**, s'il a un réseau sous lui :

| Cas | `surLiaisonNonFacturee` | WorkManager | `Requirements` de Media3 | Téléchargements |
|---|---|---|---|---|
| VPN sans réseau dessous, dit vérifié | Faux d'ordinaire : Android le suppose facturé | `CONNECTED` satisfait (déduit) | Réseau présent | **Absent**, accord ou non |
| VPN non facturé sur un Wi-Fi | Vrai | `UNMETERED` satisfait | Non facturé | Partent |
| VPN facturé sur un Wi-Fi | Faux | `UNMETERED` refusé | Facturé | Attendent un accord |

  La première ligne explique le second rappel réseau, sur les réseaux physiques :
  la perte du Wi-Fi sous un VPN n'est pas celle du VPN. La dernière : une
  application de VPN qui vise Android 10 ou plus sans `setMetered(false)` est
  facturée, même sur un Wi-Fi qui ne l'est pas. L'écran de HL3b devra offrir
  « Continuer sur les données mobiles » dans ce cas aussi.

- **Un réseau muet n'est pas un réseau coupé**, et ne s'annonce pas : après 45 s
  sans un octet, la piste n'est plus retentée et la file s'arrête jusqu'au réveil
  suivant. Mesuré sur l'émulateur : le service descend en 51 s.

**La place (HO16, HO17)**

- **Prise** : le cache, début de pistes compris, plus les pochettes, tous comptes
  confondus. Les deux totaux se tiennent en mémoire, sans relire le disque.
  **Réservé** : ce qui manque aux pistes parties. Deux pistes ne comptent donc
  jamais sur les mêmes octets, et une piste ne reçoit pas plus que la taille
  annoncée.
- **Les pochettes et les paroles** : leur poids n'est annoncé nulle part. La
  limite ne les retient pas, pour qu'un album gardé ait son image, mais le poids
  des pochettes compte ensuite contre les pistes suivantes. La limite peut donc
  être dépassée de quelques images. Les paroles, dans la base, ne se comptent pas.
  Le gigaoctet libre, lui, retient aussi les pochettes.
- **La file s'arrête à la première piste qui ne tient pas** : une plus courte ne
  passe pas devant.
- **1 Go vaut un milliard d'octets**, comme dans les réglages d'Android.

**Le service et le travail (HO20, HO21)**

- **Le service est à nous, pas le `DownloadService` de Media3.** Trois raisons,
  lues dans la source 1.11.1 : il appelle `startForeground` depuis un message à
  lui, où un refus d'Android ferait tomber l'application sans qu'on puisse
  l'attraper ; il s'arrête dès que `DownloadManager` est inactif, donc entre deux
  pistes dont on lit les fiches, et ne peut plus se relever en arrière-plan ;
  depuis Android 12, il attend le réseau au premier plan. Le `DownloadManager`
  reste celui de Media3, et reste unique.
- **Il démarre par `startService`, application visible** : `startForegroundService`
  promet un premier plan qu'Android peut ensuite refuser, et fait tomber
  l'application pour l'avoir manqué. Un refus est retenu jusqu'à la prochaine
  ouverture de l'application, et le travail prend la suite.
- **Il ne revient pas seul** (`START_NOT_STICKY`, *écart avec HO23*, qui décrivait
  celui de Media3) : le travail est prévu dès qu'il reste quelque chose, et non à
  l'arrêt seulement. Un processus tué n'a pas le temps d'en prévoir un.
- **Le travail cède la main au service** s'il est debout ou se lève, sans couper
  le transfert : Android compterait à l'un le temps de l'autre. Il repasse plus
  tard, et s'oublie s'il ne reste rien.
- **`ArrierePlan` est l'objet unique de HO20.** Il ne commande pas Media3 : il dit
  au droit le réseau et ce qui tient l'application, et déduit de
  `MoteurHorsLigne.activite` s'il faut un service, une notification, un travail.

**La notification (HO19)** : « 3 sur 12 · 340 Mo sur 1,2 Go » et « Mettre en
pause ». Ni titre, ni serveur, ni compte. Le compte repart de zéro quand la file
s'est vidée, ou avec un processus neuf. Celle d'un travail s'efface d'elle-même
en une minute si Android le tue.

**WorkManager 2.12.0** est la seule dépendance ajoutée (Apache 2.0, sans service
Google). Elle ajoute au manifeste une seule permission,
`RECEIVE_BOOT_COMPLETED`, et 250 Ko à l'application publiée, avec notre code.

**Ce que l'émulateur a montré** (Android 17, faux serveur) : un processus tué
sans réseau est relancé 37 s après le retour du Wi-Fi, et reprend à l'octet
atteint ; un temps épuisé, abrégé à dix secondes, passe au travail dans la
seconde ; un redémarrage en pleine file reprend une minute après, application
fermée.

**Ce qui attend HL3b** : `mettreEnPause`, `continuerSurMobiles`,
`toujoursSurMobiles`, `limiter` et `activite` sont prêts. `commandes` est nul
tant que rien n'a été gardé : ses défauts sont ceux de `Commandes()`. Régler la
limite avant de rien garder crée la base.

## Ce que HL3b a construit

La fonction est visible. Les écrans sont dans `ui/horsligne`, et ne parlent
qu'à `MoteurHorsLigne`. Ouvrir un écran ne crée ni base, ni service, ni
travail ; régler la limite ou le réseau avant d'avoir rien gardé crée la base.

**Les gestes et l'état (HO1, HO37, HO38)**

- **Chaque geste porte le compte que l'écran montrait**, et le moteur le compare
  à la session sous son verrou : garder, retirer, réessayer, accepter les données
  mobiles, effacer les autres comptes. Le compte changé entre-temps, rien ne se
  fait et l'application le dit.
- **L'état d'une ligne** se lit dans `VueHorsLigne`, rangée une fois par
  changement de la base et non par ligne. Une ligne ne se recompose que si son
  état à elle change. Les octets reçus ne sont lus que par la ligne qui les montre.
- **Une playlist intelligente** n'a pas le geste, mais les lignes de ses pistes
  l'ont. De même pour les favoris et les listes mêlées.
- **La cause d'une attente est une seule phrase** (`attenteDe`) : pause, puis
  réseau, puis place, puis serveur. C'est celle que l'utilisateur peut lever
  d'abord.

**« Musique gardée » (HO39)**

- Un album ou une playlist s'y ouvre dans sa propre page, lue dans
  `hors_ligne.db` seule. La page d'un album ouverte ailleurs montre la copie tant
  que le serveur n'a pas répondu, ou s'il ne répond pas. Celle d'une playlist
  vient de la synchronisation ; `hors_ligne.db` y nomme les titres sans fiche, et
  la remplace si elle n'est plus là.
- Si le serveur échoue, la page de l'album gardé le dit et propose de recharger.
  Son lien de partage attend les titres du serveur : une copie peut dater.
- Vide, en vérification et inaccessible sont trois états différents.
- Chaque confirmation relit ce qu'elle annonce tant qu'elle est ouverte, et se
  ferme si le compte change. Deux limites : un retrait annonce la place des titres
  entiers, pas ce qui est reçu des autres, et l'avertissement avant de garder (HO17)
  dit la place du moment où il s'est ouvert.

**Les accords (HO15, HO17, HO42)**

- `ReseauDuMoment` nomme ce qui retient : données mobiles, Wi-Fi facturé, VPN
  facturé sur un Wi-Fi, Wi-Fi sans Internet. « Continuer sur les données mobiles »
  ne s'affiche que sur les données mobiles ; ailleurs, « Télécharger quand même ».
- Le volume vient des fiches déjà lues, sinon du serveur ; s'il ne répond pas, ou
  s'il manque une seule taille, l'écran dit qu'il ne le connaît pas.
- **L'accord vaut pour les titres que l'écran a montrés**, et pas pour un titre
  gardé depuis. Les pochettes et les paroles encore attendues des titres déjà
  gardés en profitent aussi, sans être comptées.
- **Avant de garder un album ou une playlist**, leur taille se demande au serveur,
  quatre secondes au plus. Sans réponse, le geste se fait sans avertir : la limite,
  elle, tient toujours.

**Les comptes (HO34 à HO36)**

- **À la déconnexion, les pistes du serveur qui précèdent la piste en cours
  sortent aussi de la file.** *Écart avec HO35*, qui ne parlait que des
  suivantes : « Précédent », la répétition et l'aléatoire les ramèneraient. La
  piste en cours sort à son tour une fois finie, sans se répéter.
- Dès la déconnexion, la file ne part plus au serveur, même si la piste en cours y
  était seule : elle n'est plus celle que le compte a voulue.
- **Le lecteur dit les copies qu'il tient** (`CopiesTenues`), celle qui joue et la
  suivante, qu'il a pu ouvrir d'avance. Retirées, elles quittent les listes tout
  de suite, et leurs fichiers s'effacent quand il les quitte. Le processus mort
  avant, le contrôle du démarrage les efface (HO11). Gardée de nouveau pendant
  qu'elle joue, une copie reste, une fois sa fiche relue ; sans réseau d'ici à ce
  que le lecteur la quitte, elle se téléchargera de nouveau.
- « Autres comptes » pèse la musique reçue de chaque compte, pas les pochettes.
- **Avant que la session soit relue, au démarrage, aucune musique n'est celle
  d'un « autre compte ».** La session se dit alors fermée sans l'être : les écrans
  disent qu'ils vérifient, et le moteur refuse d'effacer.

**Ce que les relèves apprennent (HO4, HO32)**

- `hors_ligne.db` passe en **version 4** : la liste reçue du journal pour chaque
  playlist gardée, les pistes disparues (que HL5 a retirées), les retraits à
  annoncer, et ce qui s'est fait une fois pour toutes.
- **Le `track_ids` se range avant le curseur.** Une écriture
  refusée arrête la relève, qui relit la même page. Un instantané, ou une copie de
  bibliothèque refaite, efface ce qu'on avait vu : la preuve repart de là.
- L'avis d'un accès retiré attend dans la base que son compte soit ouvert et
  l'application visible.

**Ce que HL4 trouve prêt** : `VueHorsLigne.piste(id).etat` pour le filtre et les
lignes grisées.

## Ce que HL5 a construit

Un album ou une playlist gardés suivent le serveur. Le suivi (`Suivi`) part à la
fin d'une relève, sans dépendre d'aucun écran : il lit d'abord, hors du verrou du
moteur, puis écrit geste par geste, sous ce verrou. Rien de gardé, il ne demande
rien et ne crée rien.

**Ce qui prouve un effacement**

`preuveDuRetrait` est la seule fonction qui en décide, à partir de ce que le verrou
vient de relire. Il faut **toutes** les lignes d'une colonne ; une seule qui
manque, et la piste reste.

| | Retirée d'une playlist | Passée dans un autre album | Devenue une autre version |
|---|---|---|---|
| Le serveur la rend encore, dans un `lookup` entier | oui | oui | oui |
| Ce que le serveur dit du contenu | la dernière liste du journal, lue **avant** ce `lookup`, ne la porte pas | l'ancien album est dans la **même** réponse, et sa page relue après ne la montre pas | de même |
| Ce qu'on en avait vu | le serveur la montrait dans cette playlist : liste du journal, playlist relue, ou contenu du geste qu'il avait déjà rendu | le même autre album, dans une relève d'au moins un quart d'heure plus tôt | rien |
| Ce qui contredirait | la playlist relue après ne la porte pas et n'est pas plus ancienne que celle déjà connue, la tête de sa bibliothèque était déjà retenue et n'a pas reculé, et aucune écriture du téléphone n'attend sur cette playlist | | la version préférée est gardée, entière sur le disque |
| Au moment d'écrire | la même liste est toujours la dernière, et une relève partie après le geste a lu le journal jusqu'au bout | | |
| Toujours | la session relue, le même compte, le même geste | de même | de même |

La piste quitte alors ce geste. Elle ne s'efface que si aucun autre ne la demande
(HO2), et ses octets attendent que le lecteur la quitte (HO36).

**Ce qui ne prouve rien** : une réponse en erreur, coupée, ou sans ses deux listes
(`tracks` et `albums` sont obligatoires) arrête le passage avant toute écriture.
Une réponse entière et vide ne retire rien : tout se dit introuvable, jusqu'à la
relève qui le rend.

**Ce qui change dans les règles, et pourquoi**

- **Une tête inchangée évite la relecture** (HO3) : la table `suivis` retient la
  tête de chaque bibliothèque au dernier passage complet. Des milliers de pistes
  gardées ne coûtent rien quand rien n'a bougé. Un jour passé, tout se relit.
- **Un départ d'album attend un quart d'heure** (HO4) : « la relève suivante »
  pouvait suivre de quelques secondes, au milieu du même scan du serveur.
- **Un album se compare par son nombre de titres**, que le `lookup` donne, à celui
  des titres gardés que le serveur y met encore. S'il diffère, sa page se relit : un
  titre remplacé par un autre se voit donc aussi. La copie du catalogue n'y sert pas.
- **Après le journal seul**, le suivi n'ajoute que ce qu'une nouvelle liste de
  playlist apporte. Il n'efface rien : sans les têtes du catalogue, rien ne dirait
  que le serveur vient d'être restauré. Cette relève part à l'ouverture de
  l'application, et à l'affichage de la Bibliothèque si la dernière a plus d'un
  quart d'heure : un retrait peut donc attendre jusque-là.
- **Le premier passage complet après un geste ne juge aucun retrait de playlist**
  pour une bibliothèque nouvelle : il en retient la tête. Le suivant juge.
- **Une playlist sans liste du journal se relit**, une fois après le geste, puis
  quand une bibliothèque déjà gardée bouge, ou au bout d'un jour, et à chaque relève
  du catalogue si plus rien n'y est gardé : une requête par playlist. Le contenu que
  montrait l'écran a pu changer pendant que le geste se confirmait.
- **Une piste absente que le serveur n'avait jamais montrée dans la playlist reste
  dans le geste** : titre retiré juste avant le geste, ou pendant un trou du journal.

**Un fichier modifié (HO33)** a deux lignes le temps du remplacement : l'ancienne,
entière, qui se joue, et la nouvelle, qui attend son réseau et sa place. Il faut
donc un moment la place des deux ; sans elle, l'ancienne reste. Une piste sans
aucune copie passe avant un remplacement. Un transfert déjà en route finit d'abord.
Si la nouvelle copie échoue pour de bon, l'ancienne reste et l'écran n'en dit rien :
elle repart quand le fichier change encore. Entière, la nouvelle retire l'ancienne
dans la même écriture, et le démarrage finit ce qu'une mort du processus a laissé.
Les paroles se redemandent, celles d'avant servent d'ici là, et une réponse
demandée pour l'ancien fichier ne compte plus. Une fiche qui change
seule se récrit dans la base et dans l'index de Media3, sans rien télécharger.

**L'accord de données mobiles ne se transmet pas** (HO15) : ce que le suivi ajoute
ou remplace attend un réseau permis, même si le geste avait eu l'accord.

**À l'écran**, « Copie du moment du geste » a disparu. Un album, une playlist ou un
titre que le serveur ne rend plus disent « Introuvable sur le serveur » ; la page
d'un album ou d'une playlist compte ses titres introuvables. Un retrait suivi ne
s'annonce pas.

`hors_ligne.db` passe en **version 5** : la mention, le départ d'un album et la tête
suivie ; `disparitions` n'existe plus, l'ordre des lectures la remplace. Ce qu'une
version 4 avait vu des playlists repart de la dernière liste reçue ; une playlist
dont le journal n'avait rien dit se relit.

**Une limite connue** : une piste purgée, puis ramenée par une sauvegarde d'avant
son entrée dans la playlist, peut passer pour retirée. Il faut en plus que la
playlist ait été modifiée depuis la restauration et avant la relève, et que les
têtes du serveur aient déjà rejoint celles que le téléphone connaissait.

**L'avertissement de place compte aussi les gestes d'avant** : les tailles pesées
s'écrivent avec le geste. Une taille que le serveur n'a pas donnée à temps manque
encore au compte ; la limite, elle, tient toujours.

## Ce que le Z Flip 8 a montré

Essayé le 01/01/2027 (One UI, Wi-Fi rapide, VPN actif), sur des fichiers
d'origine :

- **Écran éteint, débranché, service au premier plan** : 13 Go environ en
  8 min 17 s, jusqu'au bout de la file. Android est entré en veille légère après
  deux minutes ; les six minutes suivantes ont gardé le même débit. Aucun
  `WakeLock` n'a donc été ajouté. Un Wi-Fi lent, où le processeur aurait le
  temps de s'endormir entre deux paquets, n'a pas été essayé.
- **Le travail WorkManager, lui, s'arrête à la veille légère**, deux minutes
  environ après l'extinction de l'écran : Android lui retire le réseau. Il est
  reparti seul une fois le téléphone rebranché. C'est le cas d'une file reprise
  après un redémarrage, sans rouvrir l'application : l'écran de HL3b ne doit pas
  promettre qu'elle finira téléphone en veille.
- Wi-Fi coupé : le service descend en moins de trois secondes, et rien ne part
  sur les données mobiles sans accord.
- Wi-Fi revenu, processus tué : reprise seule en quatre secondes.
- Temps du service épuisé, abrégé à dix secondes : pas de plantage, le travail
  prend la suite.
- Redémarrage en pleine file : reprise seule huit secondes après le
  déverrouillage, sans retélécharger ce qui était gardé.
- Le VPN essayé se déclare non facturé : il ne bloque pas les téléchargements.

## Ce qui reste à essayer

Aucun test JVM ne peut le montrer.

1. sur le Pocophone F1 (Android 10, MIUI 12), tous les cas ci-dessus : rien ne
   doit être promis sur MIUI avant ;
2. un long transfert écran éteint sur un Wi-Fi lent : s'il s'endort, un
   `WakeLock` est la première chose à ajouter ;
3. un stockage réellement plein ;
4. le temps avant qu'une piste non gardée soit sautée (HO28) : les relances de
   Media3 passent d'abord ;
5. le saut dans une copie Opus gardée (HL6) ;
6. un serveur en réseau local sans Internet (HO42) ;
7. la consommation de batterie d'un long transfert ;
8. TalkBack lui-même sur les pages de HL3b, et la fluidité d'une page de plusieurs
   milliers de titres gardés ;
9. la durée d'un passage du suivi sur plusieurs milliers de pistes, avec un vrai
   serveur et un vrai téléphone.

## Les décisions du 31/12

Prises par le mainteneur le 31/12/2026, sauf Q4.

| | Sujet | Décision | Écarté | Règles |
|---|---|---|---|---|
| **Q1** | Ce qu'on garde d'abord | Titres, albums et playlists du serveur | Ajouter tout de suite les favoris ; s'en tenir aux titres et playlists, comme le bureau | HO1 |
| **Q2** | Le suivi | Une playlist ou un album gardés suivent leurs ajouts et leurs retraits | Les ajouts seuls ; une photo du jour, comme le bureau | HO3, HO4 |
| **Q3** | La qualité | Le fichier d'origine d'abord ; la qualité réduite dans un lot suivant (HL6) | Une qualité réduite dès le début ; celle de l'écoute | HO12 à HO14 |
| **Q4** | Les données mobiles | **Retenue par défaut, pas encore décidée par le mainteneur** : Wi-Fi par défaut, accord au cas par cas, réglage pour toujours autoriser | Wi-Fi seulement ; tout réseau sans demander | HO15 |
| **Q5** | La place | 10 Go, réglables | Aucune limite sauf 1 Go libre ; demander au premier usage | HO16, HO17 |
| **Q6** | Un titre injouable sans réseau | Le sauter et le dire | Arrêter la lecture, comme le bureau | HO28 |
| **Q7** | Voir ce qui se joue sans réseau | Un filtre « Hors ligne », choisi à la main | Le même, activé tout seul ; pas de filtre | HO40 |
| **Q8** | La déconnexion | La musique gardée reste, cachée ; « effacer ses données » l'efface | Toujours effacer ; demander à chaque fois | HO34 |
| **Q9** | Ce qui disparaît du serveur | Un titre supprimé reste ; une bibliothèque supprimée ou inaccessible s'efface | Tout garder ; tout effacer | HO31, HO32 |
