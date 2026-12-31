# L'écoute hors ligne : garder de la musique du serveur sur le téléphone

Règles proposées **avant le code**, dans la forme de
`docs/bibliotheque-unifiee.md`. **Rien n'est construit et rien n'est
tranché** : le mainteneur valide d'abord cette note et répond aux neuf
questions de la fin. Les règles sont écrites avec la réponse recommandée ;
chacune dit de quelle question elle dépend. Une règle qui change se change ici
d'abord.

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
pour les API 26 à 33. À rouvrir si les mesures de HL1 montrent que le service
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
pendant que l'application est fermée arrive à la relève suivante. Après chaque
relève, **toutes** les pistes gardées passent aussi par `catalog/lookup`, par
500. *Raison* : la copie du catalogue n'a ni les versions non préférées (C2)
ni les bibliothèques jamais relevées (U14) ; leurs changements passeraient
inaperçus.

**HO4. Seul un retrait prouvé efface.** Ne plus voir une piste ne prouve rien :
le serveur omet d'une playlist relue les titres momentanément indisponibles,
et la copie du catalogue peut se recréer vide. La preuve est :

- pour un album, que `catalog/lookup` rende la piste avec un **autre**
  `album_id` ;
- pour une playlist, que le corps d'un changement `playlist` du journal ne
  porte plus la piste dans `track_ids`. Cette liste est celle que le serveur
  garde, pistes invisibles comprises. L'application reçoit déjà ce corps, mais
  n'en lit que l'identifiant (`LectureDuJournal.lirePlaylist`).
  `GET /api/v2/playlists/{id}` ne prouve rien, même entouré de `lookup` : le
  disque peut manquer juste entre les deux.

Dans tout autre cas, réponse en erreur ou partielle comprise, la piste reste ;
si `lookup` ne la rend pas, HO31 s'applique. *Raison* : un disque réseau
démonté retire les pistes de partout, puis les rend ; sans cette règle, il
viderait le téléphone.

**HO5. Une playlist ou un album disparus du serveur restent gardés**, avec la
mention « Plus sur le serveur », jusqu'à ce que l'utilisateur les retire.

### Où, et sous quelle clé

**HO6. Les fichiers vont dans l'espace privé**, sous
`noBackupFilesDir/hors-ligne/`, dans un `SimpleCache` à part avec
`NoOpCacheEvictor`. Ni Android ni l'application ne les évincent. Ils partent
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
annoncée gardée. **Exception : si `hors_ligne.db` vient d'être créée alors que
le cache n'est pas vide, rien ne s'efface.** Les fiches se reconstruisent
depuis l'index de Media3, dont chaque requête porte le compte, l'identifiant,
le rendu, l'empreinte et la taille (`DownloadRequest.data`) ; les titres
reviennent au premier `lookup`, et les pistes sont alors gardées une à une.
*Raison* : une base corrompue ne doit pas effacer dix gigaoctets, ni des
titres qui ne sont plus sur le serveur. **L'inverse ne se rattrape pas** : si
l'index de Media3 est perdu, les fichiers ne sont plus attribuables et
`SimpleCache` les supprime. Tout se retélécharge, sauf les titres qui ne sont
plus sur le serveur ; l'application le dit.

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
transcodage du compte reste à l'écoute.

### L'avancement et les erreurs

**HO19. Une notification montre l'avancement** : « 3 sur 12 », le volume, et
« Mettre en pause ». Android 13 et plus demandent une permission : elle est
demandée au premier « Garder hors ligne », jamais au démarrage. **Un refus
n'empêche rien** ; l'avancement reste visible dans l'application.

**HO20. Le service ne tourne que pour télécharger.** De type `dataSync`, il
démarre au geste, application visible. Dès qu'il ne reste rien à faire, ou que
le réseau permis manque, il s'arrête et la notification part. Un travail
WorkManager unique, contraint au réseau permis et à un stockage non bas,
reprend plus tard, y compris après un redémarrage du téléphone. **Ce travail
télécharge lui-même** : il fait tourner le `DownloadManager` (qu'il doit
sortir de sa pause de départ, `resumeDownloads()`), le suspend avant la fin de
son temps et planifie la suite. Il ne démarre pas `DownloadService` :
Android 12 et plus le refusent depuis l'arrière-plan.

**HO21. Une limite de temps suspend, elle n'échoue pas.** Android 15 et plus
donnent au type `dataSync` six heures par vingt-quatre heures en arrière-plan ;
un travail WorkManager a une dizaine de minutes par passage, avec un quota.
`DownloadService.onTimeout` se contente de s'arrêter : le nôtre suspend
d'abord les téléchargements et planifie la suite. Rouvrir l'application
reprend tout de suite. L'écran ne promet donc aucune heure de fin.

**HO22. Un échec garde sa cause.** Media3 ne la garde pas ; nous oui. Réseau
perdu, serveur injoignable, 429 : la piste redevient « en attente » et repart
au réveil suivant. Copie incomplète ou erreur du serveur : trois réveils, puis
« Échec », avec la cause et « Réessayer ». Une piste en échec n'arrête pas les
autres.

**HO23. La pause est durable, et ne lève qu'elle-même.** Elle survit à la mort
du processus et au redémarrage. Une piste peut attendre pour plusieurs causes
à la fois : pause, réseau, place, temps, compte. Elles sont tenues dans
`hors_ligne.db` ; la raison d'arrêt donnée à Media3, piste par piste, en est
déduite, à chaque changement **et à chaque ajout**. *Raison* : Media3 n'en
retient qu'une. Reprendre après une pause ferait sinon partir sur les données
mobiles des pistes qui attendaient le Wi-Fi. `pauseDownloads()` ne convient
pas : il ne vit qu'en mémoire.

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

**HO31. Une piste supprimée du serveur reste gardée et jouable**, avec « Plus
sur le serveur ». (Q9) Si elle revient, la mention part.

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
déconnexion, la piste en cours finit ; les pistes gardées qui la suivent
sortent de la file. Si un autre compte s'ouvre avant la fin, elle s'arrête.
Une copie ne s'ouvre que si son compte est celui de la session. Sa place,
elle, se voit : « Autres comptes : 1,4 Go », avec « Effacer », qui demande
confirmation. *Raison* : sinon la limite serait atteinte sans explication. Un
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
| Disque du serveur démonté, puis remonté | HO4 : rien ne s'efface |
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
| **HL1** Le magasin et le moteur | `hors_ligne.db`, second cache, téléchargement d'un original, résolveur à part, contrôle, causes, réconciliation, sauvegarde. Sans interface : livrable, mais invisible | HO2, HO6 à HO12, HO18, HO22, HO24, HO30 | rien | `MockWebServer` : coupure puis reprise, ticket renouvelé, empreinte changée, compte changé, taille fausse ; Robolectric : redémarrage, base recréée |
| **HL2** La lecture | Marqueur, lecture sans amont, pochettes, paroles, titres sautés, écoutes | HO25 à HO29 | HL1 | Vraie chaîne Media3, serveur éteint : aucune requête |
| **HL3** Le geste et la gestion | Menus, états, page « Musique gardée », service, notification, réveil, réseau, limite, pause, comptes, accès retiré | HO1, HO15 à HO17, HO19 à HO21, HO23, HO32, HO34 à HO39 | HL1, HL2 | ViewModel et règles en JVM ; service et durées sur l'appareil |
| **HL4** Le filtre | « Hors ligne », lignes grisées | HO40 à HO42 | HL3 | Règles pures et ViewModel |
| **HL5** Le suivi | Ajouts, retraits, fichiers modifiés, suppressions | HO3 à HO5, HO31, HO33 | HL3 | `MockWebServer` : disque démonté puis remonté, copie recréée vide, `lookup` en erreur |
| **HL6** La qualité transcodée | Réglage, téléchargeur maison, contrôle de fin | HO13, HO14, HO18, HO26 | HL3 | Flux coupé, flux tronqué terminé proprement |
| **HL7** Android Auto et la voix | Playlists et albums gardés dans l'arbre, recherche vocale | à écrire dans le lot | HL2, HL3 | `MediaBrowser` réel sous Robolectric |

La fonction devient visible à **HL3**, assez gros pour se couper en deux : le
moteur (service, réveil, causes d'arrêt), puis les écrans. **HL5 doit suivre de
près** : jusque-là, un album ou une playlist gardés sont une photo du jour, et
l'écran doit le dire. HL4, HL5 et HL6 sont indépendants.
Ensuite, chacun dans son lot : favoris, artiste, podcasts, carte SD.

## Ce qui reste à essayer

Aucun test JVM ne peut le montrer. À faire sur le Z Flip 8 (One UI) et le
Pocophone F1 (Android 10, MIUI 12) :

1. un album de 1 Go, écran éteint : le service tient-il jusqu'au bout ? Rien
   ne doit être promis sur One UI ni MIUI avant cette mesure ;
2. le Wi-Fi qui revient, application fermée : délai réel du réveil ;
3. le quota de six heures épuisé, abrégé par
   `adb shell device_config put activity_manager data_sync_fgs_timeout_duration` :
   `startForeground` peut alors lever, et Media3 relance l'exception
   (`Util.Api29.startForeground`) ; le service ne doit pas planter ;
4. la suspension laisse-t-elle vraiment `DownloadService` s'arrêter (HO20) ;
5. un redémarrage du téléphone au milieu d'un transfert ;
6. un stockage réellement plein ;
7. le temps avant qu'une piste non gardée soit sautée (HO28) : les relances de
   Media3 passent d'abord ;
8. le saut dans une copie Opus gardée (HL6) ;
9. un serveur en réseau local sans Internet (HO42) ;
10. la consommation de batterie d'un long transfert.

## Les questions au mainteneur

**Q1. Que peut-on garder dans la première version ?**
a) Pistes, albums et playlists du serveur. b) La même chose, plus les titres
favoris. c) Seulement pistes et playlists, comme le bureau.
*Recommandation : a.* L'album est le geste le plus attendu. Les favoris
viennent juste après, sans rien refaire.

**Q2. Une playlist gardée suit-elle ses changements ?**
a) Oui : les ajouts se téléchargent, les retraits s'effacent. b) Les ajouts
seulement. c) Non, c'est une photo du jour, comme sur le bureau.
*Recommandation : a, pour les albums aussi.* Sinon la playlist gardée et la
vraie divergent sans qu'on le voie.

**Q3. Quelle qualité garder ?**
a) Le fichier d'origine d'abord, le choix d'une qualité réduite dans un lot
suivant. b) Une qualité réduite par défaut dès le début. c) La même que celle
de l'écoute.
*Recommandation : a.* Plus de place prise, mais un téléchargement qui se
reprend et se contrôle. La qualité réduite prend environ 70 Mo par heure en
« Haute », mais repart de zéro à chaque coupure.

**Q4. Et sur les données mobiles ?**
a) Wi-Fi par défaut, avec « Continuer sur les données mobiles » au cas par cas
et un réglage pour toujours l'autoriser. b) Wi-Fi seulement, sans exception.
c) Tout réseau, sans demander.
*Recommandation : a.* Personne n'use son forfait sans l'avoir voulu.

**Q5. Quelle limite de place par défaut ?**
a) 10 Go, réglable. b) Aucune limite, sauf garder 1 Go libre. c) Demander au
premier usage.
*Recommandation : a.* Environ 300 titres en FLAC. À la limite, l'application
s'arrête et prévient ; elle n'efface jamais seule.

**Q6. Sans réseau, que faire d'un titre non gardé au milieu de la file ?**
a) Le sauter et le dire. b) Arrêter la lecture, comme le bureau.
*Recommandation : a.* La musique continue dans le métro. Le prix : l'ordre
prévu a des trous.

**Q7. Comment voir ce qui se joue sans réseau ?**
a) Un filtre « Hors ligne » qu'on choisit soi-même. b) Le même, activé tout
seul quand le réseau manque. c) Pas de filtre : seulement la page « Musique
gardée ».
*Recommandation : a.* Les listes ne changent pas dans le dos de
l'utilisateur ; les titres injoignables sont grisés dans tous les cas.

**Q8. Que devient la musique gardée quand on se déconnecte ?**
a) Elle reste, cachée, et le dialogue dit sa taille ; « effacer ses données »
l'efface. b) Elle s'efface toujours. c) L'application demande à chaque fois.
*Recommandation : a.* C'est la règle actuelle des autres données du compte.
Se reconnecter ne retélécharge rien.

**Q9. Et si la musique disparaît du serveur ?**
a) Un titre supprimé reste gardé ; une bibliothèque à laquelle on n'a plus
accès est effacée du téléphone. b) Tout reste jusqu'au retrait par
l'utilisateur. c) Tout s'efface.
*Recommandation : a.* Un disque débranché côté serveur ne vide pas le
téléphone, et un accès retiré est respecté. Le client ne sait pas si la
bibliothèque a été retirée ou supprimée : les deux effacent.
