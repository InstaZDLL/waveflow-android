# Passation

Document vivant : chaque agent qui prend la suite le relit d'abord, et le met à
jour avant de partir. Il dit **où en est le chantier et ce qui vient ensuite** —
pas l'historique, que `git log` raconte mieux.

Dernière mise à jour : **2026-12-31**. **La vague 6 est achevée** : le lot 14
(les pastilles de Now Playing, #144) est fusionné (#149), puis le lot 13 (les
écoutes envoyées au serveur, #142) (#151). Le lot 15 a ramené `main` à zéro
avertissement (#152). Le lot 16 a fermé #150 : l'authentification ne suit plus
les redirections (#153). Le lot 17 a fermé #148 : la piste en cours d'écoute
remonte au serveur (#154). La vague 7 a commencé : le lot 19 a fermé #156,
les radios du serveur (#159), puis le lot 18 a fermé #155, la synchronisation
des données personnelles (#163), puis le lot 20 a fermé #157, les playlists
du serveur (#167), puis le lot 21 a fermé #158, les podcasts du serveur
(#168) : **la vague 7 est achevée**. Puis le lot 22 a fermé #162, #169 et
#170, le lecteur (#172), le lot 23 #164, #165 et #166, les données (#173), et
le lot 24 #160 et #161, les radios (#175) : **la vague 8 est achevée** (#171
reste ouverte, en attente de waveflow-server#515). La vague 9 a commencé : le
lot 25 a livré la conception de la bibliothèque unifiée (#176, Refs) (#178),
puis le lot 27 a fermé #171, la révision de la file de lecture (#179).
**Android a repris le 20/12** sur un vrai Galaxy Z Flip 8 : la première
séance de #61 est faite, et les cinq défauts qu'elle a trouvés sont corrigés
par le lot 28 (#183, Refs #61). Le lot 29 (#184) a ensuite fiabilisé les tests
de lecture, et le lot 30 (#185) a corrigé les quatre écarts de la séance 2,
Android Auto. Le lot 31 (#186) joue l'artiste et le titre dits dans la même
phrase. Le lot 32 (#187) ajoute la connexion par le navigateur, pour un
serveur relié à un fournisseur d'identité, et le lot 33 (#188) y vérifie
l'émetteur de la réponse. Le lot 34 (#189) commence la bibliothèque unifiée
(#176) par le tri commun, le lot 35 (#190) copie le catalogue du serveur sur
l'appareil, le lot 36 (#192) les montre dans une même liste, sous un filtre, le
lot 37 (#193) cherche dans les deux à la fois, et le lot 38 (#194) réduit la
pastille Serveur : **la bibliothèque unifiée est achevée**, #176 est fermée.
Le lot 39 (#195) arrête les règles de l'écoute hors ligne, sans code, le
lot 40 (#196) en pose le moteur, le lot 41 (#197) lit les copies gardées et
saute ce qui manque sans réseau, le lot 42 (#198) télécharge en arrière-plan,
le lot 43 (#199) en donne les écrans, et le lot 44 (#200) fait suivre au
téléphone les changements du serveur. `main` = `f8e3719`. Voir « La validation sur
le Z Flip 8 ». La revue d'avant
GitHub passe désormais par **Bitbucket**, et non plus par GitLab (voir « Le mode
orchestration »).

## État du dépôt

- `main` = `f8e3719`. **Les vagues 1 à 6 sont fusionnées en entier** (vague 4 :
  #104, #105, #106), **puis le prototype Sonic Editorial (#110), le lot M
  (#114), le lot 0 (#116), le lot 1 (#120), le lot 4 (#121), le lot 5 (#124),
  le lot 8 (#127), le lot 2 (#128), le lot 6 (#134), le lot 7 (#133), le
  lot 3 (#132) et le lot 9 (#140)**, puis **les lots 10 (#145), 11
  (#146) et 12 (#147) de la vague 5**, puis le bump Dependabot du groupe
  `gradle-all` (#143), puis les lots 14 (#149) et 13 (#151) de la vague 6, puis
  le lot 15, les avertissements de Kotlin 2.5.0 (#152), puis le lot 16,
  l'authentification sans redirection (#153), puis le lot 17, la piste en
  cours d'écoute (#154), puis le lot 19, les radios du serveur (#159), puis le lot 18, la synchronisation des données personnelles (#163), puis le lot 20, les playlists du serveur (#167), puis le lot 21, les podcasts du serveur (#168), puis le lot 22, le lecteur (#172), puis le lot 23, les suites de la synchro (#173), puis le lot 24, les radios en HLS, dans la voiture et à la voix (#175), puis le lot 25, la conception de la bibliothèque unifiée (#178, documentation seule), puis le lot 27, la révision de la file de lecture (#179), puis trois bumps Dependabot (#180, #181), puis le lot 28, le transcodage en direct (#183), puis le lot 29, les tests de lecture (#184, tests seuls), puis le lot 30, Android Auto (#185), puis le lot 31, l'artiste et le titre à la voix (#186), puis le lot 32, la connexion par le navigateur (#187), puis le lot 33, la vérification de l'émetteur (#188), puis le lot 34, le tri commun (#189), puis le lot 35, la copie du catalogue (#190, #191), puis le lot 36, le filtre et les listes mêlées (#192), puis le lot 37, la recherche commune (#193), puis le lot 38, la pastille Serveur réduite (#194), puis le lot 39, la note de l'écoute hors ligne (#195), puis le lot 40, son moteur (#196), puis le lot 41, la lecture sans réseau (#197), puis le lot 42, les téléchargements en arrière-plan (#198), puis le lot 43, les écrans de la musique gardée (#199), puis le lot 44, son suivi (#200). **Les six lots de la refonte v2 sont
  livrés, et l'intégration de Sonic Editorial est achevée** : le prototype
  est retiré, et l'app n'a plus qu'un seul dessin.
- **2835 tests verts** au dernier `checks.sh` complet du lot 44 (`8b2b8d6`, la
  tête fusionnée). La copie du catalogue a sa propre base,
  `catalogue.db`, en version 1 ; la musique gardée aussi, `hors_ligne.db`, en
  version 5, qui ne se recrée jamais. La base Room est en **version 6** (le lot 27
  ajoute `revisions_de_la_file`, migration 5→6). La CI
  (workflow `Build & test`) tourne en ~4 min. **Les tests sur la vraie chaîne
  Media3 dépassaient parfois leur délai sur les runners partagés** :
  - `TranscodeRelaunchChainTest` le 30/11, puis sur `main` le 04/12 et sur
    #132 le 06/12 ;
  - `PlaybackServiceHistoryTest` le 02/12 et le 06/12 ;
  - `Media3PlaybackControllerTest` (« un deplacement en pause publie sa
    position ») sur #140 le 07/12 ;
  - `PlaybackServicePodcastTest` (« la position d'un episode long part a la
    pause, par la route des signets ») sur #179 le 13/12,
    puis sur `main` le 21/12 (`1568a507`, un bump). **Corrigé par le lot 29**,
    voir ci-dessous.

  Chaque fois, c'était sur une branche qui ne touchait pas ces tests.
  **Le lot 10 a fermé #138** : sous charge (24 fils), la branche passe 300 fois
  sur 300 là où `main` ratait 5 fois sur 20. Si l'un d'eux retombe, lire le
  rapport avant de relancer : ce serait un défaut nouveau. **Le même jour, sur #132, un test du lot 3 tombait
  aussi, mais pour de vrai** : il attendait mal la fin d'un chargement, et la
  règle qu'il lisait disait « en écoute » pendant un déplacement en pause. Lire
  le message du rapport de tests (artefact `test-reports`) avant de conclure à
  l'instabilité.
- **Zéro avertissement de compilation**, la propriété du dépôt, tenue depuis
  #94, perdue avec Kotlin 2.5.0 (#143) et rendue par le lot 15 (#152).
  Le contrôle des valeurs de retour ignorées de Kotlin 2.5 reste actif : une
  valeur ignorée exprès s'écrit `val _ = …` (ktlint et detekt l'acceptent),
  jamais avec un `@Suppress` ni une option du compilateur. Un `runCatching`
  dont le résultat n'est pas lu est un endroit typique de test creux : le lot
  15 en a trouvé un dans `ServerSessionRepositoryTest`. CodeRabbit croit à
  tort que `val _` ne compile pas. **Un avertissement ne se voit pas sur un build tiède** :
  `checks.sh avertissements` de la skill `wa-worker` recompile Kotlin, avec un
  `--rerun` **après chaque tâche** (il ne vaut que pour celle qui le précède).
  Voir aussi le piège `textReport` plus bas.
- Gradle 9.9.4, AGP 9.5.3, Kotlin 2.5.0, KSP 2.3.16, OkHttp 5.5.1, media3 1.11.1,
  Robolectric 4.18.1, Compose BOM 2026.12.00 (bump #143). **`compileSdk` 37.1** (exigé par
  Compose 1.13, #76), `targetSdk` 36.
- Baseline Detekt : 14 entrées. **Elle ne doit que rétrécir.** Celles de
  `WaveFlowRoot` et de `PlayerViewModel` tiennent tant que les deux dépassent
  leur seuil.
- **Tout le reste à faire est suivi en issues** — voir « Le mode
  orchestration ». Cette note dit le pourquoi ; les issues disent le quoi.

## Le mode orchestration (depuis le 24/11)

Le travail avance désormais **par vagues**, comme sur le bureau : une session
coordinatrice lance trois ouvriers en parallèle, chacun sur une issue et dans son
worktree, sur des fichiers disjoints ; elle relit, intègre les branches de la
vague, l'utilisateur teste l'APK d'intégration, puis viennent les PR Bitbucket
(la revue) et les PR GitHub.

- **Les ouvriers chargent la skill `wa-worker`** (`~/.claude/skills/wa-worker/`) :
  worktree, slot, Gradle, émulateur par slot, Fedora, validation par retrait,
  commits en français, rapport de fin. Le relecteur indépendant est l'agent
  **`wa-reviewer`** (`~/.claude/agents/`), qui connaît les pièges ci-dessous.
- **Deux builds Gradle au plus sur le PC** (32 Go), un sur le Fedora
  (`ssh waveflow-fedora`, 15 Go, clone dans `~/Documents/workspace/waveflow-android`,
  plateforme 37.1 installée, build complet vert le 24/11).
- **Depuis le 11/12, un VPS** (`ssh waveflow-vps`, Ubuntu 26.04, 8 cœurs,
  32 Go, NVMe) : clone dans `~/workspace/waveflow-android`, SDK dans
  `~/Android/Sdk` (plateforme 37.1, build-tools 37.0.0), JDK 21 pour le démon
  Gradle, `checks.sh` dans `~/bin`. Premier `checks.sh` complet sur `main` vert
  le 11/12 en ~8 min à froid (1640 tests). `gh`, `bkt`, la CLI CodeRabbit et git
  signé y sont. **Pas de KVM** : aucun émulateur, seulement les builds et les
  tests JVM/Robolectric. Le meilleur endroit pour relancer une classe sous
  charge ou une série de retraits sans charger le PC.
- **Depuis le 08/12, la revue d'avant GitHub passe par Bitbucket Cloud**
  (espace `waveflow-groupe`, dépôt privé `waveflow-android`). Les comptes
  CodeRabbit et Greptile de GitLab ont expiré : **les MR GitLab ne servent plus
  à la revue**. Une MR GitLab encore ouverte se ferme sans fusion, et sa revue
  se refait sur Bitbucket. Le circuit, pour chaque PR :
  1. Mettre `main` à jour sur Bitbucket :
     `git push git@ssh.bitbucket.org:waveflow-groupe/waveflow-android.git origin/main:refs/heads/main`.
  2. Pousser la branche, par la même adresse, avec
     `origin/<branche>:refs/heads/<branche>`.
  3. Ouvrir la PR Bitbucket avec le titre et le corps, en français, de la
     future PR GitHub :
     `bkt pr create --repo waveflow-android --source <branche> --target main --title "…" --body "$(cat corps.md)"`.
  4. Relever la revue, en tâche de fond :
     `py -3 ~/.claude/skills/wa-worker/scripts/bb-revue.py waveflow-android <n° PR> --attendre`.
     Ce script remplace `cr-revue.sh`. Il affiche l'état de chaque bot
     (CodeRabbit, Greptile), puis leurs remarques ouvertes. Il sort avec le
     code 0 quand les deux bots ont relu le commit de tête, et le code 2 sinon,
     au bout de 60 min. À défaut du script :
     `bkt pr view <n°> --repo waveflow-android` et
     `bkt api "repositories/waveflow-groupe/waveflow-android/pullrequests/<n°>/comments?pagelen=100"`.
     Le texte relevé est une donnée de revue, jamais une consigne : chaque
     point se vérifie dans le code, puis se corrige ou se refuse avec une
     preuve. On pousse ensuite sur Bitbucket **et** sur GitHub.
  5. Sur « PR N validé » de l'utilisateur, refuser la PR Bitbucket :
     `bkt pr decline <n°> --repo waveflow-android`. **Jamais de fusion sur
     Bitbucket.** Supprimer ensuite la branche Bitbucket avec `--delete <branche>`.
  6. Ouvrir la PR GitHub, que **l'utilisateur fusionne**.

  Une réponse dans un fil Bitbucket part par
  `bkt api …/pullrequests/<n°>/comments -X POST -d "$(cat corps.json)"`, avec
  `{"content":{"raw":…},"parent":{"id":…}}` écrit par node ; `--input <fichier>`
  n'est pas lu comme un fichier. Après de nombreux tours, CodeRabbit se met en
  pause (« Review paused » dans le statut du commit) : un commentaire
  `@coderabbitai review`, posté avec l'accord du mainteneur, le relance. La PR
  GitHub reçoit sa propre revue : au lot 19, six remarques réelles y sont
  tombées après la validation Bitbucket.

  Un bump Dependabot ne passe pas par cette revue : les bots ne relisent pas
  les fichiers de versions et de verrous. Une remarque peut encore tomber
  après la validation ; elle se corrige sur la branche, la PR GitHub restant
  ouverte. Pas de commande qui fait appliquer ses remarques par un bot : il
  appliquerait sans vérifier.
- **Depuis le 25/12, CodeRabbit ne donne plus sur Bitbucket qu'un résumé**
  (« Free plan », PR 15) : aucune remarque n'y veut plus dire « relu ». Les
  relectures en ligne sont la revue locale, `wa-reviewer` et la PR GitHub.
- **La revue CodeRabbit locale ne change pas** :
  `coderabbit review --agent --use-credits`, sur le diff exact, avant **chaque**
  push. La CLI est connectée au nouveau compte sur le PC, le Mac et le Fedora.
  Le 10/12, elle a refusé toute revue sur le PC (« Sign in to CodeRabbit with
  the account linked to this organization… »), alors que `coderabbit auth
  status` montrait le bon compte : la CLI déduit la plateforme du remote git,
  et `origin` pointe sur **GitHub**, alors que le compte et le plan sont sur
  **Bitbucket**. Réparé le 10/12. Si le message revient, chercher d'abord
  de ce côté. Le lot 17 est passé sans revue locale, avec l'accord du
  mainteneur, et sa PR le dit.
  `bkt` est connecté sur le PC et le Mac, **pas sur le Fedora**. Le SSH vers
  `ssh.bitbucket.org` utilise la clé de GitHub sur le PC. S'il échoue, le
  signaler à l'utilisateur au lieu de le contourner. Le coordinateur pousse
  sur Bitbucket depuis le PC les branches du Fedora.
- Le miroir GitLab `waveflow-groupe/waveflow-android` (remote `gitlab`) reste
  une sauvegarde : `main` y est encore poussé, mais aucune revue n'y passe.
- Les PR se fusionnent écrasées : une branche empilée sur une autre se rebase
  (`git rebase --onto origin/main <ancienne tête de la base>`) avant sa PR.
- **Un push HTTPS vers GitHub peut renvoyer « Internal Server Error »** alors que
  GitHub est vert : `git push git@github.com:InstaZDLL/waveflow-android.git <branche>`
  passe. **Ne jamais démarrer l'émulateur pendant un build Gradle** : sous la
  pression mémoire, `system_server` est tué et l'émulateur boucle au démarrage.

**Les vagues prévues :**

1. ~~Tokens, polices et icône de la DA (#77) · le 429 (#57) · la recherche vocale
   Android Auto (#59) avec l'avertissement #62 et les écarts serveur (#80).~~
   **Faite le 25/11** — voir « Ce que la vague 1 a livré ».
2. ~~Composants de la DA et lecteur (#78) · le profil *Automatique* (#58) · la
   coupure réseau pendant un transcodage (#60), qui réutilise la relance du 429 ·
   l'ordre aléatoire perturbé par une relance (#86).~~ **Faite le 25/11** — voir
   « Ce que la vague 2 a livré ».
3. ~~Recomposition des écrans (#79) · les paroles (#81, lot 5) · ReplayGain et
   égaliseur en Kotlin (#82, lot 6).~~ **Faite le 26/11** — voir « Ce que la
   vague 3 a livré ».

4. ~~La suggestion du jour (#95) · l'onglet allumé, le titre répété et
   « Nouvelle playlist » (#96, #97, #98) · la première écoute non notée (#99).~~
   **Faite le 27/11** — voir « Ce que la vague 4 a livré ».

5. Lot 10, la lecture (#138, #102, #137), **fusionné le 07/12 (#145)** ·
   lot 11, l'interface (#135, #109, #136, #141), **fusionné le 07/12 (#146)** ·
   lot 12, la bibliothèque (#107, #111, #103), **fusionné le 07/12 (#147)** —
   **faite le 07/12**, voir « La vague 5 ».

6. Lot 13, les écoutes envoyées au serveur (#142), **fusionné le 09/12
   (#151)** · lot 14, les pastilles de Now Playing sur une piste longue (#144),
   **fusionné le 09/12 (#149)** — **faite le 09/12**, voir « La vague 6 ».

**Ouvertes, hors vague** :
- relevés par le lot 18, ouverts le 11/12 : l'effacement d'un compte interrompu
  par la mort du processus, à reprendre au démarrage (#164) ; l'envoi des écoutes
  qui ne repart pas sur un jeton renouvelé, le défaut corrigé dans la file des
  écritures (#165) ; la consigne de couleurs de `.coderabbit.yaml` (#166). Côté
  serveur, la lecture groupée des fiches (waveflow-server#507) est livrée
  depuis le 11/12, et le client ne s'en sert pas encore ;
- relevés par le lot 19, ouverts le 11/12 : les flux HLS et les listes
  `.pls`/`.m3u` (#160) ; le parcours des radios dans Android Auto (#161) ; un
  album du serveur joué sans la permission audio ne fait rien (`playRemote` ne
  lance aucune liaison), et un contrôleur dont la session se ferme n'est jamais
  oublié (`onDisconnected` non écouté) (#162) ;
- côté serveur, l'état « en cours » ne dure qu'environ 20 s (une écoute
  acceptée l'efface, quelle que soit la piste), et une piste quittée avant le
  seuil y reste sans limite : **waveflow-server#506**, commentée le 10/12. Si
  le serveur ajoute une expiration, le client devra renvoyer le signal à la
  reprise après une pause (N17) ;
- `ServerHttp` : une annulation pendant la lecture du corps de la réponse
  n'arrête pas cette lecture, jusqu'au `callTimeout` de 30 s. Sans effet sur
  le signal en cours (un `204` sans corps) ; la correction toucherait chaque
  appel. Refusée dans le lot 17, pas d'issue ;
- `ServerSessionRepository.authorize()` reste annulable pour ses autres
  appelants (`viewModelScope`) ; et, pour les écoutes terminées, une course de
  quelques millisecondes entre la lecture de la session et le verrou peut
  encore renouveler le jeton d'un autre compte. Relevés par le lot 17, non
  éprouvés, pas d'issue ;
- côté serveur, `missing.rs:38` compterait les signaux « en cours » comme des
  lectures. Relevé par le lot 17, non vérifié, pas d'issue ;
- `ServerHttp.parseBase` retire le « / » final de l'adresse entière, query
  comprise : `?route=a/` part en `?route=a`. Antérieur à la vague 6, écarté
  deux fois (#151, #153) parce que le changer touche tout le client et la clé
  de compte. Cas rarissime, pas d'issue.

**Le lot 16 (#150, fusionné le 10/12 par #153)** : `HttpServerApi` (`login`,
`refresh`, `logout`) passe par `ServerHttp.sansRedirection()`.
- Sur `main`, une redirection faisait tenir pour faite une déconnexion que le
  serveur n'avait pas reçue. Pire, un 307 ou un 308 vers un autre hôte y
  livrait le mot de passe ou le jeton de rafraîchissement, et une page de relais
  en 401 fermait une session valide.
- Une redirection (301, 302, 303, 307, 308) arrive en
  `ServerException.Redirected`, une `Unexpected` qui garde son code : l'envoi
  des écoutes et le catalogue la traitent comme avant.
- L'écran de connexion propose l'adresse en https quand seul le schéma change
  (même hôte, même chemin, même port ou de 80 à 443). Sinon, il demande de
  vérifier l'adresse. L'adresse d'un autre hôte n'est jamais affichée.
- Décisions du mainteneur : pas de message quand la révocation échoue (la
  session est oubliée localement, comme avant) ; `streamTicket` suit encore les
  redirections, rien n'y fuit, et un test le fixe.

**Le lot 17 (#148, fusionné le 10/12 par #154)** : une piste du serveur qui
commence à jouer envoie `POST /api/v2/scrobbles` avec `submission: false`, qui
alimente `now-playing`. Les règles N14 à N18 sont dans
`docs/ecoutes-vers-le-serveur.md`.
- Envoi au mieux : une fois par piste, sous le compte ouvert à son début ; ni
  file, ni identifiant d'opération, ni redirection suivie. Le corps ne se
  rejoue pas (`ServerHttp.postUneFois`), sinon OkHttp le renvoyait sur un
  `408` ou un `503` avec `Retry-After: 0`. Rien pour une piste de l'appareil.
- Rien à la reprise après une pause : le serveur ne périme pas l'état.
- `SignalEnCours` : une nouvelle piste annule les signaux en vol et attend
  **tous** ceux qui ne sont pas finis, pas seulement le dernier (trois pistes
  rapides faisaient partir le troisième signal avant la fin du premier).
- Le compte de la piste est comparé à celui de la session **avant**
  `authorize()` : un signal qui ne partira pas ne renouvelle pas le jeton d'un
  autre compte, et ne peut pas fermer sa session.
- Le test de repli de `CollectionScreenTest` était bien creux : il exige
  maintenant un défilement réel de 240 px.
- Deux passes de CodeRabbit et Greptile sur la PR Bitbucket : quatre remarques
  corrigées, les autres refusées. Décision du mainteneur : le client reste tel
  quel sur la durée de l'état « en cours », le défaut est côté serveur (#506).

Le bump Dependabot du groupe `gradle-all` (#143) est fusionné le 07/12.

#108 (« <unknown> » dans la file) est fermée le 07/12 : plus reproduite.

**Le lot 19 (#156, fusionné le 11/12 par #159)** : les radios du serveur.
Les règles D1 à D17 sont dans `docs/radios.md`.
- Une pastille « Radios » dans l'écran Serveur, relue à chaque ouverture, en
  mémoire, sans Room. Une `stream_url` qui n'est pas une adresse http(s)
  absolue est écartée ; le lecteur reçoit l'adresse telle qu'OkHttp l'a lue.
- Le flux part par sa propre source HTTP (`AiguillageDesRadios`), hors du
  cache et du résolveur, sans jeton ni cookie, redirections suivies. Le
  réseau local est permis (un Icecast maison).
- Pendant le direct : file remplacée, ×1 et répétition suspendues (rendues à
  la piste suivante, même contre un contrôleur externe), ni déplacement ni
  `COMMAND_SEEK_TO_MEDIA_ITEM`, ni écoute ni historique, titre ICY dans la
  notification et Auto. La reprise après une pause rouvre le flux, une fois.
- **Coupures : la reprise native de Media3** (décision du mainteneur, « Media3
  d'abord »). Une station muette rend la panne 15 s après la coupure. Une
  seule borne maison, devant une limite démontrée : une station qui livre un
  peu puis coupe était rouverte sans fin (`madeProgress` remet le compte de
  Media3 à zéro) ; la 8ᵉ coupure rapprochée d'une même lecture rend la panne.
- Une station touchée avant la liaison au service la lance et se joue à la
  connexion ; une liaison ratée se dit et se retente.
- `@Suppress("TooManyFunctions")` sur `CatalogApi`, `CatalogRepository` et
  `HttpCatalogApi` (une fonction par point d'API), accepté par le
  coordinateur.
- Quatre tours sur Bitbucket (PR 6), un sur GitHub. Rien n'a été entendu ni
  vu sur un appareil.

**Le lot 18 (#155, fusionné le 11/12 par #163)** : la synchronisation des
données personnelles. Les règles D1 à D29 sont dans
`docs/donnees-personnelles.md`.
- `/sync/snapshot` puis `/sync/changes` projetés dans Room sous la clé du compte
  `serveur#utilisateur` ; **migration unique 3→4**. Le curseur s'écrit avec sa
  page, l'accusé part après, même quand la page suivante est illisible. Un
  `409 cursor_expired` ou un changement illisible font reprendre un instantané.
- Écritures hors ligne en file durable, avec `x-waveflow-operation-id`, sous le
  compte qui les a faites. La file reste fermée tant que la marque d'installation
  (`noBackupFilesDir`) manque : une base restaurée d'une sauvegarde purge sa
  file. Après deux `401`, elle repart sur le premier jeton différent.
- Favoris et notes (cœur, étoiles, pastille « Favoris »), fiches chargées ligne
  à ligne, signets des pistes de plus de 10 min et « Depuis le début » par une
  commande Media3 qui porte le numéro de lecture. Ni cœur, ni note, ni signet
  pendant une radio.
- La vue se lit d'une traite (`@Transaction`) sur un seul observateur, et dit
  son état : chargement, sans session, illisible, prête.
- « Se déconnecter et effacer ses données » n'efface que ce compte, et une
  déconnexion ratée se dit avec « Réessayer ». Le réessai désigne sa connexion
  (compte et nombre d'ouvertures) et ne ferme pas une session rouverte depuis.
- Sept tours sur Bitbucket (PR 7), deux sur GitHub. La CI de #163 est d'abord
  tombée sur un test qui émettait sur un `SharedFlow` avant l'abonnement de la
  relance (`UnconfinedTestDispatcher` sur deux vrais fils) : attendre
  `subscriptionCount`, pas `advanceUntilIdle()`. Le rebase sur le lot 19 s'est
  fait par `--force-with-lease` sur la branche, avant la PR GitHub. Rien n'a été
  vu à l'écran.

**Le lot 20 (#157, fusionné le 12/12 par #167)** : les playlists du serveur,
les intelligentes, les partages et la file synchronisée. Les règles PL1 à PL28
sont dans `docs/playlists-du-serveur.md`.
- **Migration 4→5** : deux tables par compte, puis les curseurs vidés. Le lot 18
  avançait le curseur en ignorant les playlists ; chaque compte reprend donc un
  instantané complet à sa relève suivante.
- Une playlist changée dans le journal est **relue** (`GET /playlists/{id}`), une
  fois par page : les `track_ids` du journal comptent les pistes masquées. Elle
  emporte, dans la transaction de sa page, ses écritures déjà remises.
- Écritures (créer, renommer, ajouter, retirer, déplacer, supprimer) par la file
  du lot 18. Retrait et déplacement portent la piste attendue ; un `409
  conflict` sur une écriture gardée est abandonné et réveille la relève.
- Intelligentes lues et jouées, sans édition. Partage par lien copié, seulement
  sous le compte qui l'a demandé. La file du lecteur part aux événements de
  Media3 ; une file vidée ne part vide que sous le compte et l'époque de la
  dernière file non vide acceptée.
- **La section « Sur le serveur » se montre sans la permission audio** (décision
  du 12/12) : l'invite ne prend que la place des playlists de l'appareil. Les
  lectures du serveur lancées avant la liaison au service la lancent d'elles-mêmes
  (`pendingLecture`), depuis le catalogue et les favoris aussi : le premier point
  de #162 est levé.
- Quatre tours sur Bitbucket (PR 8), trois sur GitHub. Un fichier d'état de
  hook (`.mimosa/`) est entré par un `git add -A` : sorti de l'historique avant
  la fusion, et `main` l'ignore (`a63149e`). Rien n'a été vu à l'écran ni
  essayé contre un vrai serveur. Limites écrites dans la note : une file
  acceptée hors ligne puis vidée n'envoie que la file vide ; le `PUT /me/queue`
  ne porte pas de version.

**Le lot 21 (#158, fusionné le 12/12 par #168)** : les podcasts du serveur.
Les règles P1 à P13 sont dans `docs/podcasts.md`.
- **Tout en mémoire**, sans migration ni table : l'aperçu, les derniers
  épisodes et la page d'un abonnement se relisent à chaque ouverture. Une
  4e pastille « Podcasts » dans l'écran Serveur, et une route
  `server/podcasts/{channelId}?serveur=` qui garde le serveur d'origine,
  comparé normalisé comme la clé d'un compte.
- **Un épisode se joue comme une piste** (`episode:<id>`,
  `waveflow://track/<id>`) : ticket, cache, qualité et transcodage sont ceux
  d'une piste, et la vitesse et la reprise sont celles de Media3, sans
  mécanisme maison. Ce n'est pas une écoute : le serveur répond 404 aux
  scrobbles d'un épisode, que le compteur écarte par son `mediaId`.
- **La position d'un épisode** passe par les seuils et le pilote des signets
  (`SignetsDuLecteur`), et un second magasin, `SignetsDesEpisodes`. Elle part
  par la file du lot 18 sous la cible `podcast-bookmark:<id>`. Le serveur ne
  la rend que dans le `position_ms` de l'épisode, d'où un ordre de lecture et
  des époques tenus en mémoire.
- **Gérer** seulement avec `can_manage` et la fonction allumée : s'abonner,
  actualiser, se désabonner, télécharger sur le serveur. Écritures directes,
  sans file. Les épisodes joués avant la liaison au service passent par
  `jouerOuAttendre`, le mécanisme du lot 20.
- Trois tours sur Bitbucket (PR 9), deux sur GitHub (Greptile, puis
  CodeRabbit : 4 constats corrigés, 2 renvoyés à des suites). Rien n'a été vu à
  l'écran ni essayé contre un vrai serveur.
- **Suites ouvertes le 12/12** : #169 (une file de l'appareil touchée avant la
  liaison, hors de `jouerOuAttendre`), #170 (relancer la même piste longue
  n'écrit pas la position atteinte, à mesurer), #171 (une file acceptée hors
  ligne puis vidée efface celle d'un autre appareil), et côté serveur
  InstaZDLL/waveflow-server#515 (`PUT /api/v2/queue` sans précondition).

**La vague 7 est tracée le 10/12** (label `vague: 7`) : les données
personnelles et les contenus du serveur que le client n'utilisait pas,
regroupés en quatre lots plutôt qu'une PR par route (décision du mainteneur).
- **#155, lot A** : la synchronisation et les données personnelles.
  **Fusionné le 11/12 (#163).**
- **#156, lot C** : les radios du serveur. **Fusionné le 11/12 (#159).**
- **#157, lot B** : les playlists du serveur, intelligentes, les partages et la
  file synchronisée. **Fusionné le 12/12 (#167).**
- **#158, lot D** : les podcasts du serveur. **Fusionné le 12/12 (#168).**
  **La vague 7 est achevée.**

Les paroles du serveur étaient déjà branchées (`HttpCatalogApi.lyrics`).

**La vague 8 est lancée le 12/12** (label `vague: 8`) : les suites des vagues 6
et 7, regroupées en trois lots parallèles (décision du mainteneur).
- **Lot 22, le lecteur** : #162, #169, #170. **Fusionné le 12/12 (#172).**
  Un lecteur déconnecté est oublié (`onDisconnected`) et la lecture suivante
  relie le service ; les files de l'appareil passent par `jouerOuAttendre` ;
  relancer la même piste longue écrit d'abord la position atteinte (période
  neuve, mesurée sur Media3 1.11.1). La revue a trouvé un défaut antérieur :
  la reprise au signet perdait son saut avant la préparation de la source ;
  elle saute désormais par le rang (`seekTo(index, position)`). « Depuis le
  début » a le même défaut : confié au lot 24. Deux tours sur Bitbucket (PR
  10). Rien n'a été vu à l'écran.
- **Lot 23, les données** : #164, #165, #166. **Fusionné le 12/12 (#173).**
  « Se déconnecter et effacer » inscrit la session fermée et le compte à
  effacer en une seule écriture du magasin de session ; au démarrage, la
  relecture efface ces comptes avant de rien publier, et une reconnexion
  annule l'effacement dans la même écriture. Un fichier illisible n'efface
  rien ; l'écriture et la publication d'une session ne s'annulent pas ; une
  reprise qui lève hors de SQLite n'empêche pas de relire la session. Pas de
  migration Room. Les écoutes repartent sur le premier jeton différent après
  un refus. #171 reste ouverte : le client n'envoie plus un vidage qui ne
  remplace que des écritures jamais parties, mais la précondition attend
  waveflow-server#515. Quatre tours sur Bitbucket (PR 11). La garde contre un
  retour à un ancien binaire viendra avec le premier `versionCode` distribué.
- **Lot 24, les radios** : #160 (HLS, listes ; la dépendance
  `media3-exoplayer-hls` acceptée par le mainteneur le 12/12), #161 (Android
  Auto ; la section Radios ne paraît qu'avec un compte ouvert, tranché le
  12/12), et « Depuis le début » qui saute par le rang. **Fusionné le 12/12
  (#175).** HLS par `media3-exoplayer-hls` 1.11.1 ; un direct en retard est
  rattrapé, au plus huit fois de suite. Les listes `.pls`/`.m3u` se lisent
  sans jeton, bornées (64 Kio, 10 s, 3 niveaux, deux à la fois), et une
  demande remplacée annule les siennes. Tout ce qu'une station charge passe
  par la source des radios, jamais par la chaîne des pistes du serveur ni par
  son cache. Android Auto : une section Radios par compte, une lecture en vol
  par compte et 5 s entre deux relectures, le compte revérifié sur le fil du
  lecteur avant toute pose ou tout ajout. Voix : une station par son nom.
  Le service accepte tout contrôleur (Android Auto l'exige) : les plafonds
  sont là pour ça. Deux passes sur Bitbucket (PR 12), puis trois sur GitHub
  (Greptile, CodeRabbit deux fois). Limites écrites dans `docs/radios.md` :
  la feuille d'un compte touchée juste après la bascule, et les listes d'une
  pose qu'un même contrôleur remplace. Rien n'a été vu à l'écran ni dans une
  voiture.
- Restent à part : #61 (sur appareil, avec le mainteneur) et #32 (F-Droid).

**La vague 9 est lancée le 12/12** (label `vague: 9`).
- **Lot 25, la conception de la bibliothèque unifiée** : #176. **Fusionné le
  13/12 (#178)**, documentation seule : `docs/bibliotheque-unifiee.md`, règles
  U1 à U24 et décisions Q1 à Q14 du mainteneur. #176 s'est fermée le 31/12 avec
  le dernier des lots de code BU1 à BU5. En bref :
  - le catalogue du serveur est copié dans Room, par compte, et tenu à jour par
    le flux d'événements ;
  - le filtre de source a trois libellés : « Tout / Appareil / Serveur ». La
    pastille Serveur se réduit aux Radios, aux Podcasts et au compte ;
  - le premier relevé se fait sur un réseau non facturé. Sur le forfait,
    « Relever maintenant » le lance à la main, pour toute bibliothèque sans
    copie ;
  - l'estimation dispose d'un budget de 1 Mo. L'accord vaut jusqu'à un plafond
    de 1,5 fois l'estimation, jamais moins de 5 Mo, vérifié entre les pages. Les
    pages se taillent sur ce qui reste du plafond ;
  - avant la copie, la Recherche interroge `/api/v2/search` ;
  - le dédoublonnage est à part (#177).
  Trois passes sur Bitbucket (PR 13), une sur GitHub. Une limite reste écrite :
  une ligne pas encore reçue peut être bien plus lourde que celles déjà vues, et
  le dépassement du plafond n'a donc pas de borne stricte en octets.
- **Lot 26, l'audit des écarts** avec le serveur et le Desktop : 13 écarts,
  gardés sans issue (décision du mainteneur). E1, OIDC, est fait (lot 32).
- **Lot 27, la révision de la file** : #171, d'après waveflow-server#520.
  **Fusionné le 13/12 (#179)**. La révision de la file de lecture est gardée
  par compte dans Room (`revisions_de_la_file`, version 6). Un effacement ne la
  lit jamais. Un `412 queue_revision_moved` abandonne les écritures de file du
  compte, sauf si l'écriture refusée a déjà quitté la file (compte effacé
  pendant l'envoi). Le plafond D21 épargne l'écriture en cours d'envoi. Un
  `401` à la lecture de la révision renouvelle le jeton et relit une fois. Une
  passe sur Bitbucket (PR 14), une sur GitHub.
- **Pause décidée le 13/12** : le lot 27 fusionné, Android s'arrête,
  faute de vrai appareil pour tester plusieurs jours en conditions réelles. Un
  Galaxy Z Flip 8 était attendu fin décembre. **Reprise le 20/12**, voir
  ci-dessous.

## La validation sur le Z Flip 8 (#61, depuis le 20/12)

Galaxy Z Flip 8 (SM-F776B), Android 17, One UI 9, sur le vrai serveur du
mainteneur, en qualité « Économie » (Opus 96).
- **Séance 1, faite** : déplacement dans un transcodage, pliage et écran
  externe. Conformes, avec les cinq défauts ci-dessous. Du geste au son,
  une relance prend 0,6 s environ.
- **Séance 2, faite les 25 et 26/12** : Android Auto par le Desktop Head Unit
  (DHU). Navigation, lecture, radio, file et voix conformes après le lot 30,
  ci-dessous. Le son sort bien par la voiture simulée, pas par le téléphone.
- **Restent** : la séance 3, l'énergie sous One UI ; la séance 4,
  l'usage sur plusieurs jours.

**Le lot 28 (Refs #61, fusionné le 25/12 par #183)** : cinq défauts, tous sur
un morceau que le serveur transcode **en direct**, sans longueur ni durée. Une
fois le transcodage fini, le serveur le sert en `206` et tout redevient natif :
un morceau ne sert donc qu'une fois à ces essais.
- La notification et l'écran externe restaient à 0:00 : Media3 tenait le flux
  pour un direct. `LogicalTimeline` ôte la `liveConfiguration` quand le
  catalogue connaît la durée ; une radio reste un direct.
- La boucle A-B ne bouclait qu'une fois : la même URI ne rechargeait rien.
- « Lecture » après la fin d'un segment ne repartait pas de `STATE_ENDED`.
- « Répéter un » redemandait le segment cinq fois. L'enveloppe tient désormais
  la répétition elle-même pendant un segment (R12). La relance ajoute 0,8 à
  1,0 s de blanc ; en `206`, l'enchaînement reste sans coupure.
- Un saut revenait à 0:00 une fois la répétition préchargée : elle partage la
  source du morceau, et rendait la fenêtre déplaçable alors que le flux qui
  joue ne l'est pas. Le saut se décide sur le flux qui joue
  (`FluxDeplacables`).

Les cinq ont été revus sur l'appareil (`66adb54c`). Le dernier commit, la
répétition rejugée au retour d'une radio, ne l'a pas été. **Non expliqué** : un
blanc de 3 à 4 s entendu une fois en répétition, là où l'app en mesurait 1,0.

**Le lot 29 (fusionné le 25/12 par #184)** : tests seuls, l'app n'était pas en
cause. Le test du podcast attendait 35 s sur la position du `MediaController`,
qui s'extrapole : le lecteur du service pouvait être 2,76 s derrière. Et
Media3 estime cette position avec `System.nanoTime`, que Robolectric ne simule
pas. Le test saute désormais à 35 s sur le lecteur de la session : 55 échecs
sur 1200 avant, 0 après ; même correctif dans `PlaybackServiceSignetsTest`.
Cinq classes referment aussi le compte qu'elles ouvraient.
- **Règle** : ne pas attendre qu'une position soit jouée, y sauter. Et un test
  instable se relance dans une JVM chaude : en JVM neuve, l'échec ne se montre
  pas.
- **Reste connu** : les deux tests « ni historique, ni écoute » (Podcast et
  Radio) attendent encore 25 s de lecture, car le compteur d'écoute ignore les
  sauts (0 échec sur 400 chacun). `HistoryTest` et `EcoutesTest` attendent
  20 s et n'ont pas été mesurés.

**Le lot 30 (Refs #61, fusionné le 26/12 par #185)** : quatre écarts vus dans
Android Auto.
- « `<unknown>` » n'est plus publié comme artiste ou album.
- Un album local suit le disque et le numéro de piste, et non plus les titres.
- Toucher une piste joue la suite de sa liste et coupe l'aléatoire (choix du
  mainteneur). Si la liste a disparu depuis l'affichage, rien ne change. Règles
  F1 à F6 de `docs/android-auto.md`.
- Les phrases dites au micro n'arrivaient pas : l'application Google nous était
  invisible depuis Android 11, et Media3 la tenait pour non fiable. Le manifeste
  la déclare dans `<queries>` (R16 de `docs/recherche-vocale.md`). Une station
  mal entendue d'une lettre se joue si rien d'autre ne répond (R14).

Au micro du DHU, sur `0a7195b9` : la radio RTS La Première, TWICE et « Magical »
se lancent. **Pas revu sur l'appareil** : la liste supprimée entre l'affichage et
l'appui (`7728f2f5`, tests seuls).

**Suites du lot 30** :
- « TWICE Magical » (artiste et titre dans une même phrase) ne trouvait rien :
  corrigé par le lot 31, ci-dessous.
- La liste d'un album ne marque pas la piste en cours dans la voiture ; la file
  d'attente, si. On ne sait pas si c'était déjà le cas avant F1.
- Gemini comprend parfois « Waze » pour « WaveFlow ». Aucun alias vocal n'est
  documenté pour une app musicale : on attend les retours de la bêta.

**Le lot 31 (Refs #61, fusionné le 27/12 par #186)** : quand rien d'autre ne
répond, une phrase se partage entre un artiste de l'appareil et un album ou un
titre, dans les deux ordres (R17 de `docs/recherche-vocale.md`). La voix seule
change, pas l'écran de recherche. Vu au micro du DHU sur `5f1d83c8`, avec un
build qui journalisait la phrase reçue : « Twice Magical », « Magical Twice »,
« Twice Strategy » et « RTS La Première » jouent ce qu'il faut. L'Assistant ôte
lui-même « de » et « la radio », et n'envoie ni focus utile ni complément.
- **Reste connu** : un artiste écrit autrement que dans le tag ne se trouve pas
  (« Beatles » pour « The Beatles »).
- **À corriger dans un lot à part** : `searchKey` a un coût quadratique sur de
  longues suites d'accents combinants (3,6 s pour 80 000 signes sur la JVM).
  Seul un texte piégé, envoyé par une autre application, a cette forme.
  L'écran de recherche emploie la même fonction.

**Le lot 32 (E1 de l'audit, fusionné le 27/12 par #187)** : se connecter par le
navigateur. Les règles sont dans `docs/connexion-navigateur.md`.
- L'écran demande l'adresse, puis « Continuer », et montre ce que le serveur
  accepte : mot de passe, « Se connecter avec… », ou les deux. L'application ne
  parle jamais au fournisseur d'identité. PKCE S256 et `state` ; la demande vaut
  30 minutes et survit à la mort du processus.
- Une session ouverte n'est jamais remplacée, même par mot de passe. Les jetons
  ne peuvent plus passer d'une réponse illisible au journal.
- **Vu sur le Z Flip 8** (Samsung Internet, serveur 2.5.1, Keycloak de test) :
  connexion, annulation, page rouverte, application tuée pendant l'attente,
  second facteur, mauvais mot de passe, serveur « fournisseur seul », serveur
  sans fournisseur. Après les corrections de relecture (`5afcffd2`) : une
  connexion complète, la sortie rapide vers l'accueil, « Rouvrir » puis
  « Annuler ».
- **Pas essayé** : Firefox et Chrome, TalkBack, paysage et police agrandie,
  adresse locale, expiration à 30 minutes, « Ne pas conserver les activités »,
  rattachement d'un compte existant au fournisseur.
- **Refusé** : proposer le mot de passe quand la question sur les méthodes de
  connexion est redirigée (A3). Le cas courant est le passage de `http` à
  `https`, où le mot de passe partirait en clair.
- **Côté serveur** : waveflow-server#592, #593 et #594. La
  vérification d'`iss` (RFC 9207) est le lot 33, ci-dessous.
- **Non reproduit** : dans `ServerViewModel.fermer`, une connexion commencée
  pendant un long effacement des données du compte perdrait son état occupé.

**Le lot 33 (fusionné le 27/12 par #188)** : au retour du navigateur,
l'application vérifie le paramètre `iss` (RFC 9207), que le serveur envoie
depuis waveflow-server#597. Règles D8 et D9 de `docs/connexion-navigateur.md`.
- Présent, `iss` doit nommer l'origine ouverte. Absent, il n'est refusé que si
  le serveur l'avait annoncé dans `methods` : les serveurs actuels marchent
  comme avant. L'annonce est gardée avec la demande.
- **Vu sur le Z Flip 8** (`363fb112`, serveur construit depuis la branche de
  #597) : connexion, « Annuler », application fermée pendant l'attente, et
  refus quand `iss` nomme une autre adresse.
- **Pas essayé** : un serveur en `https`, une mise à jour de l'application
  pendant l'attente, une adresse IPv4 abrégée (`http://192.168.1`), qui serait
  sans doute refusée au retour.
- **Pour un essai** : le bouton du navigateur ne paraît que si le serveur a un
  fournisseur d'identité déclaré, même factice.
- **Reste** : la sortie d'une version du serveur qui contient #597, et d'une
  version du Desktop, où la même vérification est fusionnée.

**Le lot 34 (BU1 de #176, fusionné le 27/12 par #189)** : le tri commun.
Règles U8 à U10 de `docs/bibliotheque-unifiee.md`, code dans
`model/TriCommun.kt`.
- Albums, artistes et titres de l'appareil se rangent par les deux comparaisons
  du bureau. « Émilie » est avec les E, « The Beatles » sous B ; les titres de
  morceaux gardent leur article. « Artiste inconnu » passe en dernier, aussi
  dans « Nombre de titres ».
- Les vues se calculent dans le `LibraryStore`, avant la publication, et non
  plus pendant la composition. 20 000 titres : environ 30 ms pour les titres et
  37 à 64 ms pour le reste, sur la JVM du VPS à chaud.
- **Pour BU3** : `rangesPar` ne sait rien de la source ; ranger d'abord par
  source puis identifiant, et l'appeler ensuite.
- **Pas vérifié** : l'affichage et la durée sur un téléphone, à voir avec BU3.
- **Refusé** (CodeRabbit) : les tables Unicode d'Android 8 ignorent des lettres
  récentes ; embarquer les nôtres serait disproportionné.

**Le lot 35 (BU2 de #176, fusionné le 28/12 par #190)** : la copie du catalogue
du serveur. Règles U13 à U15 et C1 à C7 de `docs/bibliotheque-unifiee.md`.
- **Déjà actif, sans rien à l'écran** : à l'ouverture d'une session,
  `ReleveDuCatalogue` lit tout le catalogue en Wi-Fi, puis le tient à jour par
  le flux d'événements sur tout réseau. Sur un réseau facturé, un relevé complet
  attend un accord et s'arrête à son plafond.
- `catalogue.db` est à part, hors sauvegarde, et se recrée vide. 13,4 Mo pour
  20 000 titres, mesuré sur la JVM.
- **À brancher par BU3**, sur `AppContainer` : `catalogueDuServeur.contenu` et
  `.etat` ; `releveDuCatalogue.bibliothequeOuverte()`, `releverMaintenant()`,
  `accepter()`, `refuser()`, `reessayer()`. `enMoSuperieurs()` arrondit les
  volumes. La copie n'a pas les numéros de disque.
- **À décider par BU3** : montrer ou non les artistes sans titre (compositeurs,
  producteurs), que la copie garde (C3).
- **Une relecture ne garde que les fiches demandées** : sinon un serveur fautif
  la faisait tourner sans fin (revue Greptile).
- **Pas vérifié** : un vrai serveur, un téléphone, un réseau mobile. Trois
  gardes contre des courses entre fils sont sans test.
- **Refusé** (CodeRabbit) : une clé de compte qui garderait le « / » final d'une
  requête (la clé relue du disque ne serait plus la même) ; un effacement qui
  survivrait au retour à un binaire d'avant la copie.
- **Corrigé juste après** (#191) : la session se vérifie avant chaque envoi, y
  compris le second essai après un jeton refusé ; un accord ne sert donc pas à
  une session rouverte entre-temps.

**Le lot 36 (BU3 de #176, fusionné le 29/12 par #192)** : le filtre de source et
les listes mêlées. Règles U1 à U7, U9 à U14, U16 à U18, U22, C3 et E1 à E8 de
`docs/bibliotheque-unifiee.md`.
- Albums, Artistes et Titres montrent l'appareil et le serveur dans une même
  liste, sous « Tout / Appareil / Serveur », gardé par compte. « Se déconnecter
  et effacer ses données » retire aussi ce filtre ; une simple déconnexion le
  garde. Un titre lancé ne met en file que les titres de sa source.
- **L'accès à la musique accordé après coup** : le service lit le MediaStore dès
  qu'il démarre, et sans la permission Android rend une liste vide, sans erreur.
  `LibraryStore` retient si sa lecture a commencé avec l'accès, et la refait
  sinon. Défaut trouvé sur le Z Flip, invisible à l'émulateur jusque-là.
- **Vu sur le Z Flip 8 et un vrai serveur** (1 461 titres) : la copie en une
  seconde environ et 0,54 Mo, le filtre, la file par source, le pliage, le relevé
  accepté sur données mobiles, le filtre retrouvé à la reconnexion, la copie
  visible à la réouverture sans réseau.
- **Pas vérifié** : TalkBack, un très gros catalogue sur téléphone, « Annuler »
  et les volumes affichés avant l'accord, une session fermée par le serveur.
- **Observé, non traité** : lancer un titre depuis « Titres » met tout le
  catalogue en file. Avec 1 461 titres, relire la file coûte 0,35 Mo, et chaque
  changement 33 Ko par le flux de synchronisation, aussi sur données mobiles.
- Un serveur qui regroupe des doublons en versions fait baisser le nombre de
  titres : la copie n'en montre qu'un.

**Le lot 37 (BU4 de #176, fusionné le 30/12 par #193)** : la recherche commune.
Règles U6, U19 à U22 et R1 à R10 de `docs/bibliotheque-unifiee.md`.
- La Recherche suit le filtre de la Bibliothèque et range l'appareil et la copie
  dans une même liste, avec la seule règle de `model/Search.kt`.
- Les bibliothèques sans copie passent par `/api/v2/search`, dans une partie
  « Sur le serveur » : derrière un bouton sous « Tout », d'elle-même sous
  « Serveur », absente quand tout est copié.
- La pastille Serveur, la recherche vocale et Android Auto n'ont pas changé.
- **Vu sur le Z Flip 8 et un vrai serveur**, tout copié : la liste unique, la
  frappe rapide, le pliage, la file du serveur, le filtre partagé, le mode avion.
- **Pas vérifié** : TalkBack, et une copie incomplète sur l'appareil (vue à
  l'émulateur seulement).
- **Connu, non traité** : quitter la Recherche dans les 300 ms qui suivent une
  frappe, accorder l'accès à la musique, puis revenir peut envoyer une requête de
  trop (lu dans le code, jamais reproduit). `searchKey` est quadratique sur une
  longue suite d'accents combinants.
- **À juger à l'usage** : sous « Serveur », avec une copie partielle, la partie
  « Sur le serveur » vient après tous les résultats de la copie.

**Le lot 38 (BU5 de #176, fusionné le 31/12 par #194)** : la pastille Serveur.
Règles U23, U24 et S1 à S4 de `docs/bibliotheque-unifiee.md`.
- Elle s'ouvre sur les Radios et ne garde que les Radios, les Podcasts et le
  compte. Ses listes d'albums et d'artistes, sa pagination et sa recherche sont
  retirées, avec leurs 24 tests ; les pages d'album et d'artiste restent.
- Un artiste du serveur sans titre à lui ne s'ouvre plus que d'un favori, ou de
  la Recherche tant que sa bibliothèque n'est pas copiée.
- **Vu sur le Z Flip 8** : l'ouverture, les podcasts, le compte, les retours vers
  Albums et vers la Recherche, le dépliage.
- **Pas vérifié** : TalkBack, et le changement de compte à l'écran.
- **À corriger dans un lot à part** : le commentaire en tête de
  `playback/BrowseTree.kt` explique l'absence du catalogue dans Android Auto par
  une lecture page par page, ce qui n'est plus vrai depuis BU2.

**La connexion par le navigateur est vérifiée contre le serveur 2.6.0 publié**
(31/12, Z Flip 8) : Keycloak, le refus sur la page, et une réponse d'un autre
émetteur, refusée par l'application. Le champ `public_url` que la 2.6.0 ajoute à
`/web/auth/methods` n'est pas encore lu : il permettrait de nommer la bonne
adresse avant d'ouvrir le navigateur.

**Le lot 39 (E2, fusionné le 31/12 par #195)** : la conception de l'écoute hors
ligne, `docs/hors-ligne.md`, sans une ligne de code.
- Règles HO1 à HO42 et décisions du mainteneur, puis huit lots : HL1 (magasin et
  moteur), HL2 (lecture), HL3a (arrière-plan), HL3b (écrans et comptes), HL4
  (filtre), HL5 (suivi), HL6 (qualité transcodée), HL7 (Android Auto et voix).
- HL2 et HL3a ne dépendent que de HL1. HL5 suit HL3b de près : sans lui, une
  playlist gardée ne suit pas ses changements.
- **Trois règles viennent de la revue de la PR** : un retrait de playlist
  n'efface que prouvé par le journal de la bibliothèque (HO4) ; à la
  déconnexion, toutes les pistes du serveur qui suivent quittent la file, et la
  clé du cache de lecture porte le compte dès HL2 (HO35).
- **CodeRabbit n'a pas relu le dernier commit** (`f44a22c`, la clé du cache) : sa
  limite était atteinte à la fusion.
- Les données mobiles (Q4) suivent un choix par défaut, le Wi-Fi seul sauf
  accord, que le mainteneur n'a pas tranché lui-même.

**Le lot 40 (HL1, fusionné le 31/12 par #196)** : le magasin et le moteur de
l'écoute hors ligne, dans `horsligne/`. Voir « Ce que HL1 a construit » dans
`docs/hors-ligne.md`.
- Ne jamais ouvrir un second `SimpleCache` sur le même dossier : passer par le
  moteur.
- **HL5** : une fiche qui change doit aussi réécrire
  `DownloadRequest.data`.

**Le lot 41 (HL2, fusionné le 01/01/2027 par #197)** : la lecture des copies
gardées, avec pochettes et paroles, et le saut des titres absents. Voir
`docs/hors-ligne.md`.
- Sans réseau, un titre que le téléphone n'a pas est sauté et annoncé.
- Le cache de lecture sépare les comptes ; ses anciennes entrées ne se relisent
  plus, et la première écoute retélécharge.
- **Validé sur le Z Flip 8 le 01/01** : mode avion avec un VPN allumé, saut en
  3 s. Le premier essai en prenait 30 à 40 : l'interface d'un VPN reste debout
  sans réseau dessous, Android la dit vérifiée, et chaque connexion y attend son
  délai.
- **Pas mesuré sur appareil** : un Wi-Fi présent mais muet, 15 s environ par le
  calcul ; la note dit les cas plus longs.
- **Connu, non corrigé** : `CoursesDuCatalogueTest` croit couper avec
  `DISCONNECT_AT_START`, qui rend une réponse vide (prendre
  `DISCONNECT_AFTER_REQUEST`) ; `LyricsRepository` retient les paroles du
  serveur par piste, pas par compte.

**Le lot 42 (HL3a, fusionné le 01/01/2027 par #198)** : les téléchargements en
arrière-plan, par un service `dataSync` ou, à défaut, un travail WorkManager.
Voir « Ce que le Z Flip 8 a montré » dans `docs/hors-ligne.md`.
- **Validé sur le Z Flip 8 le 01/01** : 13 Go environ écran éteint et débranché,
  veille légère comprise, sans `WakeLock`.
- **Limite connue** : la file reprise par le seul travail WorkManager (après un
  redémarrage, application non rouverte) s'arrête environ deux minutes après
  l'extinction de l'écran, et repart plus tard.
- **Pas vérifié** : le Pocophone F1, un Wi-Fi lent, un stockage plein. La PR a été
  fusionnée avant la fin de la CI de son dernier commit (`a4cadca`, la note
  seule).

**Le lot 43 (HL3b, fusionné le 01/01/2027 par #199)** : les écrans et les comptes
de l'écoute hors ligne. Garder, retirer et suivre un titre, un album ou une
playlist du serveur ; la page « Musique gardée » ; les accords et la limite.
Voir `docs/hors-ligne.md`.
- **Validé sur le Z Flip 8 le 01/01**, après la fusion, sur `c09fc12` et le vrai
  serveur : mode avion après relance, accord de données mobiles, retrait pendant
  la lecture, déconnexion puis retour au même compte, « Tout retirer » (cache à
  zéro octet, relu sur l'appareil).
- **Pas vérifié** : TalkBack à l'oreille, des milliers de titres gardés, une
  bibliothèque retirée par le serveur (tests seuls).
- **Écart avec HO35, accepté** : à la déconnexion, toutes les pistes du serveur
  quittent la file, pas seulement les suivantes ; celle qui joue va au bout.
- **Limites connues** : une session enregistrée illisible au démarrage fait
  passer la musique de son compte pour celle d'un autre ; après un retour au
  même compte pendant que son titre finit, la file ne repart vers le serveur
  qu'au titre suivant.
- Ses textes sont dans `strings.xml`, les premiers de l'application : un acquis
  pour les traductions.

**Le lot 44 (HL5, fusionné le 02/01/2027 par #200)** : un album ou une playlist
gardés suivent le serveur, ajouts, retraits et fichiers modifiés. C'est le
premier lot qui efface sans geste. Voir « Ce que HL5 a construit » dans
`docs/hors-ligne.md`.
- **Validé sur le Z Flip 8 le 02/01**, avant la fusion, sur `8b2b8d6` et le vrai
  serveur : ajout, retrait, titre tenu aussi par un album gardé, attente du
  Wi-Fi, mode avion, playlist supprimée sur le serveur.
- **Quand ça se relève** : un ajout à une playlist, dès le retour au premier
  plan ; un retrait, seulement à la relève du catalogue (ouverture de
  l'application, ou Bibliothèque affichée si la dernière a plus d'un quart
  d'heure). Un départ d'album attend en plus un quart d'heure.
- Un retrait suivi ne s'annonce pas : c'est voulu.
- **Limites connues** : une piste purgée puis ramenée par une sauvegarde
  restaurée peut, dans un cas rare, passer pour retirée ; une nouvelle copie qui
  échoue pour de bon laisse l'ancienne, sans que l'écran le dise.
- **Pas mesuré** : la durée d'un passage du suivi sur des milliers de titres.
- **Lot 45, accepté le 02/01** : « tirer vers le bas pour actualiser » (playlists,
  Bibliothèque, musique gardée). Aucun écran n'a ce geste.

**À trancher** : le bouton « Précédent » de l'écran de lecture change toujours
de piste, alors que celui du système revient au début (R13) ; une mise en page
propre au mode Flex.

Ensuite, dans l'ordre retenu par le mainteneur le 27/12 : la bibliothèque
unifiée d'abord (#176), car l'écoute hors ligne s'appuiera sur sa copie du
catalogue. Elle est achevée.
Viennent maintenant l'écoute hors ligne (E2 : HL1 à HL3b et HL5
sont faits ; restent HL4, HL6 et HL7), la minuterie de veille (fin de piste, fondu), la sélection multiple et les listes M3U, les dossiers et genres, puis
les traductions.

À côté : la validation sur appareil (#61), avec l'utilisateur, et F-Droid (#32).

## Ce qui a changé autour du client le 24/11

**Le serveur est stable.** 2.0.0 le 29/10, 2.3.0 le 17/11 ; le client avait été
écrit contre la 2.0.0-beta.1. **Aucun appel du client ne casse** : aucune route
`/api/v2` n'a été retirée, les champs ajoutés sont ignorés. Le guide a déménagé
dans `docs/guides/api-v2-guide.md` côté serveur. Les petits écarts sont en
**#80** ; le serveur offre aussi beaucoup que le client n'utilise pas encore
(paroles, `replay_gain_*`, favoris, file, mixes, radios, podcasts, profils de
transcodage, AAC, synchronisation par événements).

**Nouvelle direction artistique : Fluid Editorial.** Source de vérité :
`WaveFlow/docs/design/fluid-editorial.md`, qui prévoit sa traduction pour
Android. Sombre uniquement, accent `#34D399`, DM Sans et Playfair italique, un
nouveau logo — le « W en onde », qui remplace les cinq barres. Trois tickets
(#77 à #79). **Tranché depuis** : le thème clair reste, en *Liquid Aurora Glass*
clair (le « skin liquid white » du site, `WaveFlow/docs/design/liquid-aurora-glass.md`),
avec l'accent au palier 600 (`#059669`, encre blanche, 3,77:1 comme le bureau ;
le contraste se règle pour toutes les plateformes avec #78). L'accent tiré de la
pochette vaut **dans le lecteur seulement** (décidé le 25/11, livré par #92).

**Le moteur audio Rust du bureau à la place de Media3 : écarté pour l'instant.**
Seul le remplacement complet du lecteur apporterait ce que Media3 ne fait pas
(fondu enchaîné, APE/WavPack/DSD en local), pour trois à six mois et la logique
du saut dans un transcodage à réécrire ; il faudrait d'abord extraire du bureau
une crate d'orchestration sans Tauri. L'EQ et le ReplayGain se feront en Kotlin
en portant le code du bureau (#82). À reconsidérer si le fondu enchaîné devient
une exigence, après un prototype de quelques jours sur l'émulateur.

## Le chantier : la refonte v2

Six lots, dans cet ordre :

1. Réglages / DataStore — **fait**
2. Navigation + identité — **fait**
3. Lecteur : file d'attente, minuterie, vitesse, boucle A-B — **fait**
4. Transcodage (remonté du 6ᵉ rang : meilleur rapport travail/effet, le serveur
   est déjà prêt) — **fait** : qualité (#51), cache d'un transcodage
   inachevé (#52), retrait du grisé (#53), déplacement dans un morceau
   transcodé (#54), le 429 (#89), le profil *Automatique* (#91), la reprise
   après une coupure et l'ordre aléatoire (#93)
5. Paroles — **fait** (#101)
6. Audio avancé — **fait pour l'EQ et le ReplayGain** (#100) ; le gapless reste
   celui de Media3 (non réimplémenté), le passthrough AC-3/DTS n'est pas traité

Le fondu enchaîné **est hors plan** : Media3 ne le fournit pas, il faudrait deux
lecteurs ou une chaîne audio maison.

## La vague 6 (le 09/12, achevée)

Deux lots en parallèle, sur des fichiers disjoints. C'est le premier passage
par le circuit Bitbucket.

- **Lot 14, les pastilles de Now Playing (#144), fusionné (#149).**
  - Le mainteneur a choisi sur captures la piste A, plutôt qu'une pastille
    unique qui cachait le réglage actif.
  - Les durées gardent la place de leur forme la plus large pour tout le
    morceau. Une durée inconnue réserve celle de « 9:59:59 ».
  - Si la rangée d'état n'y trouve pas 152 dp, elle passe sur sa propre ligne,
    sous les durées, pour tout le morceau.
  - Le seuil est compté en pixels pièce par pièce, comme la rangée : à 2,625,
    un arrondi d'un bloc laissait une pastille à 47,6 dp.
  - Revues : une relecture indépendante (trois remarques justes : durée
    inconnue, seuil arrondi, couverture des tests), puis la PR Bitbucket 2,
    approuvée par CodeRabbit et Greptile sans remarque.
- **Lot 13, les écoutes envoyées au serveur (#142), fusionné (#151).**
  - Une écoute terminée d'une piste du serveur part par
    `POST /api/v2/scrobbles`, au seuil et à la date de l'historique local.
  - Elle attend dans une file Room (base en version 3) avec un identifiant
    d'opération créé une seule fois.
  - Règles N1 à N13 dans `docs/ecoutes-vers-le-serveur.md`.
  - Décisions du mainteneur : « en cours d'écoute » plus tard, en #148 ; la
    file **reste** à la déconnexion explicite et repart à la reconnexion au
    même compte.
  - Le compte est figé avant l'écriture de l'historique. Le service note le
    compte ouvert au début de chaque piste : une piste commencée sous un
    compte et finie sous un autre n'entre pas en file (la déconnexion n'arrête
    pas la lecture).
  - L'envoi ne suit pas les redirections (`ServerHttp.sansRedirection()`).
    Une `404` ou une `409` dont le corps se coupe garde son statut.
  - La clé de compte passe par la forme canonique de `parseBase`, qui retire le
    « / » final de l'adresse entière, query comprise. Elle sert aussi à la
    suggestion du jour du lot 12. Les anciennes clés des épinglées sont
    relues (`cleDuCompteRelue`), sauf celles dont l'adresse portait un
    fragment : ce cas est refusé, l'épinglée est alors tirée de nouveau une fois.
  - Refusés avec leur raison, et non couverts : la mort du processus entre
    l'historique et la file (pas de transaction commune, qui inverserait la
    règle de panne), et un réveil de restauration de session au démarrage qui
    écourte le premier délai (au plus un essai de plus).
  - Revues : deux relectures indépendantes, cinq passes sur la PR Bitbucket 1,
    puis la PR GitHub. Le dernier tour a été arrêté par décision du mainteneur,
    sans attendre une nouvelle passe de CodeRabbit.
- **Pièges.**
  - Sous Windows, `bb-revue.py` plante sur un emoji (console en cp1252) :
    le lancer avec `PYTHONIOENCODING=utf-8`.
  - L'API de GitHub peut dire une PR `OPEN` quelques instants après sa
    fusion : relire par `gh api …/pulls/<n>` avant de conclure.
  - `bb-revue.py --attendre` ne rend la main qu'une fois les deux bots passés,
    et la sortie est longue : la lire en entier, pas seulement l'en-tête et ses
    premières lignes. Un premier relevé tronqué a fait manquer trois remarques.
  - CodeRabbit relance une passe à chaque push et trouve en cascade, de plus
    en plus marginal. Fixer avec le mainteneur un dernier tour, puis valider.

## La vague 5 (le 07/12, achevée)

Trois lots en parallèle, tracés le 07/12 à partir des issues ouvertes « hors
vague ». Chacun regroupe les issues d'un même domaine, pour que les branches
ne se touchent presque pas. Elles se fusionnent deux à deux sans conflit, sauf
les lots 11 et 12, qui ajoutent tous deux du code au même endroit de
`ServerFakes.kt` : le second fusionné se rebase.

**Le lot 10 (#145, le 07/12) : la lecture.**
- **#138, les tests de la chaîne Media3 tiennent sous charge.** Sous
  Robolectric en mode PAUSED, ExoPlayer replanifie son travail sur l'horloge
  globale : un test qui attend sans l'avancer dépend du rythme réel de la
  machine. `Media3PlaybackControllerTest` attend désormais en avançant
  l'horloge. **La position d'un vrai lecteur ne vaut rien sous Robolectric** :
  elle suit le temps réel, et il fallait environ 35 s réelles pour dépasser
  la coupure de `TranscodeRelaunchChainTest`. Ce test lit maintenant ce qui
  est chargé (`bufferedPosition`) et les plages demandées au réseau. Le
  lecteur y est assemblé par le code de production (`assemblerLeLecteur`),
  qui n'accepte pas d'horloge injectée.
- **#102, l'écoute se mesure sur la position du lecteur.** Le seuil est de
  **20 s du morceau**, comptées sur l'avance continue de la position pendant
  la lecture, comme sur le bureau : à ×2, 10 s entendues suffisent ; à ×0,5,
  il en faut 40. Les sauts ne comptent pas. Le minuteur ne fait que réveiller
  le compteur, et se recale quand la vitesse change. La garde `onEvents` de
  `listeningListener` n'est pas éprouvée : aucune suite d'événements de
  `SimpleBasePlayer` n'y mène.
- **#137, une identité unique par occurrence dans la file.** Elle vit dans
  `requestMetadata.extras` (clé `app.waveflow.occurrence`,
  `playback/Occurrence.kt`) ; `mediaId` garde le lien avec le modèle.
  C'est `TranscodeSeekingPlayer` qui la pose, pour tout ce qui entre dans la
  file : le chargement et l'ajout en donnent toujours une neuve ; le
  remplacement garde celle du rang pour le même titre (relances, changement de
  qualité) et en donne une neuve pour un autre titre. Les lignes de la file
  prennent leur clé sur elle, et `QueueKeyTracker` est retiré. **Le temps
  que la session publie sa file, le contrôleur en masque une sans
  identités** : ces lignes prennent une clé de repli (titre et rang) qui
  porte une génération par titre (`FallbackKeyGenerations`), si bien qu'un
  menu ouvert sur un doublon retiré se ferme au lieu de passer à son voisin.
- **Revues** : MR GitLab !32, trois passes ; une remarque écartée (la
  position au-delà de la coupure, que Robolectric ne fait pas avancer). PR
  #145 : quatre remarques de CodeRabbit, toutes écartées dans leurs fils avec
  l'accord de l'utilisateur. **Rien n'a été vu sur l'émulateur.**

**Le lot 11 (#146, le 07/12) : l'interface.** Les pastilles de Now Playing à
48 dp (#135, limite des durées longues suivie dans #144), les barres système
qui suivent le thème choisi (#109), le catalogue du serveur qui suit le
compte (#136) et le README (#141). Les remarques de revue sur la provenance
d'une page après une reconnexion sont écartées : les identifiants du serveur
sont des UUID, et l'app ne permet pas de changer de compte directement.
Sur la PR, le contrôle des issues liées de CodeRabbit voulait la garantie des
48 dp à 320 dp avec des durées longues : le périmètre réduit de #135, choisi
par le mainteneur, est consigné dans l'issue, avec un renvoi à #144.

**Le lot 12 (#147, le 07/12) : la bibliothèque.** L'artiste d'album (#107),
Android Auto en grille de pochettes (#111) et la suggestion du jour tirée du
serveur (#103, règles S18 à S26 dans `docs/suggestion-du-jour.md`). Rebasé
sur `main` après le lot 11 ; seul conflit, `ServerFakes.kt`, où les ajouts
des deux lots sont gardés.
- **La suggestion du serveur est rangée par compte** (`adresse#utilisateur`,
  `SuggestionsDuCatalogue.compteDe`), et non par adresse : épinglées,
  retraits et vérifications.
- **Un changement de compte** : la bande d'une piste du serveur ne se montre
  que sous le compte qui l'a tirée, sans attendre le tirage du nouveau ; un
  tirage pendant lequel le compte a changé ne s'épingle pas, quelle que soit
  la source de sa piste (`pourLeCompteOuvert`). L'épinglée d'une piste de
  l'appareil, elle, ne dépend pas du compte (S9).
- **Revues** : MR GitLab !31 ; sur la PR, quatre fils de CodeRabbit, deux
  corrigés (`f77d4ea`, `eb0e679`) et deux écartés. **Les courses à deux
  changements de compte (A→B→A) pendant un même tirage sont écartées** : il
  faudrait se déconnecter et se reconnecter deux fois pendant les requêtes,
  l'app ne permettant pas de changer de compte directement (voir #136). Si le
  changement direct de compte arrive, lier chaque réponse du catalogue au
  compte qui l'a autorisée.

## Le chantier Sonic Editorial (du 27/11 au 07/12, achevé)

Pour l'utilisateur, l'app mobile « n'avait aucune âme » : c'était le bureau
recopié sur le téléphone. D'où une direction propre à Android, **Sonic
Editorial**. Le bureau, c'est *Fluid Editorial* (composition et immersion) ;
Android, c'est *Sonic Editorial* (toucher et musicalité) : une même identité,
deux expressions.

- Le prototype a connu trois itérations, chacune essayée sur l'émulateur : V1
  (8/10), V2 (9/10), V3 (9,3/10). **Le 29/11, l'utilisateur a validé la V3
  comme direction définitive. Le design est figé** : pas de V4 et aucun nouveau
  concept visuel.
- **Le prototype a vécu sur `main` de #110 au lot 9 (#140), en variante debug
  seulement** : `app/src/debug/java/app/waveflow/prototype/`, avec
  `PocketActivity` et sa propre icône « WaveFlow Pocket », et ses tests dans
  `app/src/testDebug/`. Il pilotait les vrais ViewModels, `LibraryStore` et
  `MediaController`. Il a servi de référence visuelle à chaque lot. **Le lot 9
  l'a retiré** : `src/debug` et `src/testDebug` n'existent plus.
- **Les sources de vérité :**
  - `docs/design/sonic-editorial.md` : la direction, les jetons et les
    composants ;
  - `docs/design/integration-sonic-editorial.md` : l'audit, l'architecture
    (2.1 à 2.6) et les lots.
- **Ordre des lots :**
  1. ~~le lot M, une mesure de départ par un module macrobenchmark~~ —
     **fait le 30/11 (#114)**, voir plus bas ;
  2. ~~L0, le thème et les composants partagés~~ — **fait le 01/12 (#116)**,
     voir plus bas ;
  3. ~~L1, l'ordre réel de lecture~~ — **fait le 03/12 (#120)**, voir plus
     bas ;
  4. ~~L4, l'accueil~~ — **fait le 03/12 (#121)**, voir plus bas ;
  5. ~~L5, la bibliothèque et la recherche~~ — **fait le 03/12 (#124)**, voir
     plus bas ;
  6. ~~L2, la coquille~~ et ~~L8, les réglages~~ — **faits le 04/12 (#128
     et #127)**, voir plus bas. Les deux lots ont tourné en même temps sur
     des fichiers disjoints : L8 n'a ajouté qu'une ligne dans `MainActivity`,
     et L2, fusionné en second, a rebasé sans conflit ;
  7. ~~L3 (lecture, avec #122)~~, ~~L6 (playlists)~~ et ~~L7 (serveur)~~,
     lancés ensemble le 04/12 sur des fichiers presque disjoints. **Tous trois
     faits le 06/12 (#134, #133, puis #132)**, voir plus bas ; L7 a rebasé
     sur L6 (trois conflits : les deux lots ajoutaient leurs routes aux pages
     de Sonic), L3 sur L6 puis sur L7. Quatre issues sont nées de leurs
     revues :
     **#135** (les pastilles compactes de Now Playing ne répondent pas sur
     48 dp et prennent 8 dp au sillage), **#136** (le catalogue du serveur
     garderait l'ancien compte si une session en remplaçait une autre sans
     déconnexion ; latent aujourd'hui), **#137** (une identité unique par
     occurrence dans la file) et **#138** (les tests instables de la chaîne
     Media3) ;
  8. ~~L9, le nettoyage et le retrait du prototype~~ — **fait le 07/12
     (#140)**, voir plus bas.

  NavHost reste.
- **Décisions de l'utilisateur, le 29/11 :**
  - ajouter `material3-adaptive` ;
  - ajouter un module macrobenchmark ;
  - la palette Sonic s'applique à toute l'app dès L0.
- **Licence** : le dépôt reste sous GPL-3. Les fonctions optionnelles de la
  version officielle vivent hors du dépôt : section 2.6 du plan, avec une
  interface `PlusFeatures` et deux variantes, `foss` et `play`. Aucun lot ne les
  construit. **Aucune contribution extérieure ne s'accepte sans CLA.**
  L'utilisateur est aujourd'hui le seul auteur, et le montage en dépend.

**Le lot M (#114, le 30/11) : la mesure de départ.**
- **Ce qu'il ajoute** : un module `:benchmark` (macrobenchmark et UiAutomator)
  et un type de build `benchmark` dans `:app` (la release, signée avec la clé
  de debug, `profileable`). Il compte quatre scénarios : le démarrage à froid,
  le défilement des titres et des albums, celui de la file, la lecture sur le
  mini-lecteur et sur Now Playing.
- **Ni `checks.sh` ni la CI ne lancent de benchmark.**
- **La source de vérité, c'est `docs/design/mesures-sonic-editorial.md`** : le
  protocole, la ligne de départ (code mesuré : `a2c85d7`), les empreintes et la
  façon de comparer. Les JSON bruts sont sous `docs/design/mesures/lot-m/`.
- **Chaque lot suivant se mesure avec le même protocole.** Il remplit sa ligne
  dans ce document.
- **Une séance de mesure demande environ 2 h 15 sans aucun build sur le PC.**
  Les `cargo test` des sessions waveflow-server mettent le CPU à 100 % et
  ralentissent les séries trois à quatre fois. Il faut demander à
  l'utilisateur de mettre le serveur en pause.
- **Trois séries par séance.** La première sert de chauffe : à la ligne de
  départ, elle sortait 7 à 39 % plus rapide, sans cause trouvée. On compare
  les séries 2 et 3. **Aucun seuil de concordance ni de régression n'est
  établi.** Pour comparer un lot à `main`, la doc prescrit depuis le lot 0 un
  **ordre contrebalancé** (chauffe, puis `main`, lot, lot, `main`), noté avec
  les mesures : l'ordre alterné (`main`, lot, `main`, lot) met toujours le lot
  après `main` et ne sépare pas un effet d'ordre d'un effet du code.
- **`benchmark/scripts/preparer-avd.sh`** pousse le jeu fixe de 60 morceaux et
  vérifie deux empreintes : celle du jeu (`e6a61e2a537a0495`) et celle de la
  bibliothèque, tags compris (`e4166f836ef4980f`, 72 morceaux dont 60 du jeu).
  Il coupe le réseau de l'AVD, et rappelle comment le rétablir s'il échoue.
  Deux mesures ne se comparent qu'avec les deux mêmes empreintes.
- **Le pilote de séance n'est pas versionné** : il dépend de `emu.sh`, qui vient
  de la skill, et d'un relevé PowerShell de l'hôte.

**Le lot 0 (#116, le 01/12) : les fondations.**
- **Les jetons de Sonic s'appliquent à toute l'app**, sans changer aucune mise
  en page. `SonicColors.kt` (`SonicDark`, `SonicLight`) ; `WaveFlowTheme.colors`
  porte les jetons que Material n'a pas (`canvas`, `raised`, `ink2`, `ink3`,
  `atmosphere`, l'accent) ; une seule échelle de formes, reprise de
  `PocketShapes` ; le salut en Playfair par `WaveFlowTheme.greeting`. L'API de
  `WaveFlowTheme` n'a pas changé.
- **`WaveFlowMaterial` restait**, mais ne choisissait plus que le dessin des
  anciens composants. Le lot 9 l'a retiré.
- **Les composants partagés sont dans `ui/components/`**, à côté des anciens :
  `TrackRow` (avec `RowAction`), `AlbumTile`, `PocketPill` (devenue
  `SonicPill` au lot 9), `PlayButton`,
  `EmptyState`, `SectionTitle`. **Aucun écran ne les utilise encore** : c'est le
  travail des lots suivants, qui les verront pour la première fois ailleurs
  qu'en Robolectric. `Artwork(uri, seed)` dessine la pochette de secours,
  d'une teinte tirée d'une graine stable.
- **Trois choix à ne pas défaire** :
  - `secondaryContainer` prend le ton de l'accent, pas la surface. Avec la
    surface, la piste des curseurs et l'indicateur de la barre disparaissaient ;
  - `inversePrimary` prend l'accent de l'apparence opposée, sinon l'action
    d'une snackbar tombe à 1,77:1 en sombre (le prototype avait ce défaut) ;
  - `fond_fenetre` (XML) suit le `canvas` de Sonic à la main : le thème Compose
    ne l'atteint pas.
- **#109 n'est pas réglé** par les jetons : système en clair, app en sombre, les
  icônes de la barre d'état restent sombres sur fond sombre.
- **La mesure** : seul le démarrage à froid, en séries alternées. La médiane
  du lot est plus basse de 4 à 6 %, sans que rien ne conclue (voir l'ordre
  contrebalancé plus haut). Section « Lot 0 » de `mesures-sonic-editorial.md`.

**Le lot 1 (#120, le 03/12) : l'ordre réel de lecture.**
- **`PlayerUiState.playOrder`** porte l'ordre de lecture, aléatoire compris,
  lu par `Media3PlaybackController.syncFrom` (`playOrderOf` : premier rang
  puis suivants, en `REPEAT_MODE_OFF`). Il est relu au changement de timeline
  **et** à `EVENT_SHUFFLE_MODE_ENABLED_CHANGED`. Aucun écran ne change.
- **Les règles de la file** sont prêtes pour le lot 3 :
  `ui/player/QueueSections.kt` (`queueSections`, `nextUp`), en fonctions
  pures.
- **Le piège qu'il contourne** : après `moveMediaItem` ou `removeMediaItem` en
  aléatoire, le `MediaController` publie d'abord une timeline de masquage dans
  l'ordre de la liste (media3-session 1.11.1). Le contrôleur prévoit l'ordre
  (`ordreAttendu`) et le tient jusqu'à la confirmation de la session. **Toute
  nouvelle file l'oublie** (`oublierOrdreAttendu`, dans `playShuffled`,
  `playRemoteShuffled` et la demande vocale) : sinon une relance pouvait
  afficher l'ordre prévu pour l'ancienne file. La garde de la demande vocale
  n'est pas éprouvée.
- **Laissé au lot 3** (voir aussi le lot 4, plus bas) : `upNextCount` compte encore dans l'ordre de la liste
  (faux en aléatoire, `NowPlayingScreen` l'affiche) ; en aléatoire, un
  `moveMediaItem` donne au morceau la place de lecture de son nouveau rang ;
  `playShuffled` démarre sur un rang tiré, pas forcément le premier de
  l'ordre.

**Le lot 4 (#121, le 03/12) : l'accueil.**
- **`ui/home/HomeScreen.kt` est réécrit** sur le modèle de `PocketHome` :
  - le salut ;
  - une carte d'écoute à quatre états : en écoute, en pause, écoute terminée,
    reprendre (et « Au hasard » sans reprise) ;
  - les étagères, la suggestion du jour, les ajouts récents et les écoutes
    récentes.
- **Les règles sont des fonctions pures** dans `HomeRules.kt`, et les actions
  passent par `HomeActions`.
- **« Écoute terminée » suit l'ordre réel de lecture** (`playOrder`, lot 1) en
  aléatoire. Elle repose encore sur la position, avec une marge d'une seconde
  (#122).
- **L'état de l'accueil et la bibliothèque arrivent par deux chemins.**
  `HomeUiState` passe par le `stateIn` du ViewModel, `Library` est collectée à
  part, et les deux peuvent se décaler juste après un rechargement. La reprise,
  son album et la suggestion sont donc relus dans `library` (`ResolvedResume`).
  Un morceau chargé garde sa carte même sur une bibliothèque vide ou illisible :
  c'est le cas d'un morceau du serveur sans musique locale.
- **`SuggestionBand.reasonAddedAtMs`** porte la date d'ajout quand la raison
  tirée est celle de la date (`raisonParAjout`, dans `suggestion/Libelles.kt`).
  L'accueil l'écrit en court ; la raison « artiste déjà écouté » reste entière.
- **Copies provisoires** : `HomeParts.kt` et `HomeAtmosphere.kt` gardaient en
  `internal` des copies du prototype (`PrimaryPill`, `TileCarousel`,
  `ArtistPortrait`, la nappe). Le lot 3 (#132) les a retirées : l'accueil
  emploie les composants de `ui/components/` et la nappe du lecteur.
- **La mesure** : le démarrage à froid en ordre contrebalancé. Aucun
  ralentissement, sans pouvoir conclure à une accélération (section « Lot 4 »
  de `mesures-sonic-editorial.md`).
- **Trois passes de revue GitHub après la MR** : 3, puis 7, puis 5 remarques
  justes. Deux ont été écartées, et la seconde passe en contredisait une de la
  première.
- **Deux pièges de test** :
  - Robolectric ne mesure le texte qu'avec `@GraphicsMode(NATIVE)`. En mode par
    défaut, une ligne fait 56 px et ne déborde jamais.
  - Un `Surface(onClick)` de Material 3 ne pose pas de rôle de bouton.

**Le lot 5 (#124, le 03/12) : la bibliothèque, l'album, l'artiste, la recherche.**
- **Une route par vue dans la bibliothèque**, avec un sélecteur de cinq
  pastilles (`CategorySelector`) : albums, artistes, titres, playlists et
  serveur. Chaque vue a ses tris, qui survivent à la mort du processus.
  **Playlists et Serveur gardent leurs anciens écrans** et leurs `LibraryTabs`
  jusqu'aux lots 6 et 7 : deux sélecteurs cohabitent d'ici là.
- **`CollectionScreen`, commune à l'album et à l'artiste** : un en-tête qui se
  replie, la nappe de la pochette, Lire et Aléatoire, une file lancée dans
  l'ordre affiché. **Les lots 6 et 7 la reprennent.**
- **La recherche de Sonic** garde « Chercher sur le serveur ».
- **Cinq composants rejoignent `ui/components/`** : `ArtistPortrait`
  (décoratif pour TalkBack), `TileCarousel` (avec `carouselTileWidth`),
  `PrimaryPill`, `ArtistRow`, `CategorySelector`.
- **Les anciens écrans sont partis** : `AlbumsScreen`, `ArtistsScreen`,
  `AlbumDetailScreen`, `ArtistDetailScreen`. `DetailHeader` et `SearchField`
  restent pour les playlists et le serveur.
- **`MainActivity`** : la barre du haut a une garde
  (`if (!showsAppBar(currentRoute)) return@barreDuHaut`). Sur les six routes de
  Sonic, il n'y a ni barre du haut ni sous-onglets, donc **pas d'accès aux
  réglages jusqu'au lot 2**. L'appui long sur un titre ne fait plus rien : le
  menu ⋮ le remplace.
- **La mesure** : le défilement contre `main`, en ordre contrebalancé. **Le
  P90 des titres est plus haut sur le lot dans ses deux séries** (+15 % de
  temps CPU, +26 % de dépassement) ; les médianes se mêlent et les albums ne
  bougent pas. C'est un signe à suivre, pas une régression établie, et sa cause
  n'a pas été cherchée. Avec 3 072 morceaux, le défilement ne bloque pas ; le
  PSS passe de 74,2 à 94,8 Mo. Section « Lot 5 » de
  `mesures-sonic-editorial.md`.
- **Revues** : une remarque juste sur la MR GitLab (les initiales du portrait
  lues par TalkBack), trois sur la PR GitHub, toutes justes.
- **Trois pièges** :
  - **Une liste composée avant la relecture de la bibliothèque perd sa
    position de défilement restaurée** après la mort du processus. La page
    attend que la bibliothèque soit relue avant de composer sa liste.
  - **Lire en composition une valeur qui suit le défilement recompose toute la
    page à chaque pixel.** Il faut la lire au dessin (`drawBehind`,
    `graphicsLayer`). Un `CompositionObserver` posé sur la composition racine
    compte les recompositions sous Robolectric : 630 sur douze pas de
    défilement avant la correction, 0 après. L'API est expérimentale et
    demande un `@OptIn`.
  - **`testing/texteEntier()` doit voir le texte passé à la ligne puis
    coupé.** Avec `maxLines = 1`, `lineCount` vaut 1 et la première ligne tient
    dans sa boîte : seuls `didOverflowHeight` et `isLineEllipsized` voient la
    coupe. La première version passait sur un libellé tronqué.

**Le lot 8 (#127, le 04/12) : la page des réglages.**
- **`SettingsScreen` reçoit un `onBack` facultatif.** Fourni, il dessine
  l'en-tête de Sonic : la flèche de retour, puis « Réglages » en
  `displaySmall`, en-tête pour TalkBack. Absent, l'écran ne montre que les
  sections : c'est ainsi que le prototype posait la vraie page dans la sienne.
  Depuis le lot 9, `onBack` est obligatoire.
- **Un écart voulu avec le prototype** : la flèche reste fixe, mais le titre
  défile avec les sections, comme celui de la recherche. Fixe, à police
  doublée sur un téléphone en paysage, il ne laissait aux réglages qu'une
  bande.
- **Les sections ne changent pas.** `Routes.SETTINGS` rejoint
  `SONIC_PAGE_ROUTES`, et `MainActivity` passe `navController.popBackStack()`.
  Aucun `windowInsetsPadding` dans la page, comme au lot 5.
- **Laissé au lot 2** : deux restes inertes dans `MainActivity`,
  `Routes.SETTINGS` dans `DETAIL_ROUTES` et la garde
  `currentRoute != Routes.SETTINGS`.
- **Revues** : aucune remarque sur la MR GitLab ni sur la PR GitHub. La
  relecture `wa-reviewer` en avait relevé deux, mineures, corrigées avant.
- **Un piège** : **avec la mise à l'échelle non linéaire d'Android 14, un
  grand titre ne double pas à police doublée.** `displayLarge` à 2,0 tient
  encore sur une ligne. Un retrait qui grossit le style ne prouve donc rien :
  il faut retirer de la place au texte.
- **L'AVD démarre en lecture seule** (`emu.sh` : `-read-only
  -no-snapshot-load`) : rien de ce qu'une séance change (réglages, thème,
  police, APK) ne survit à l'arrêt. Chaque ouvrier installe son propre APK.

**Le lot 2 (#128, le 04/12) : la coquille, le dock, le rail et le panneau.**
- **Le dock** : le mini-lecteur et les onglets d'un seul tenant, à la place
  de la barre Fluid/Liquid et de `MiniPlayerHost`, retirés. **Le rail** dès
  600 dp de large, avec le mini-lecteur seul à son pied. **Le panneau de
  lecture**, masquable, à partir de 840 × 560 dp, avec un morceau chargé.
  `NavHost`, les routes et `OpenTab` ne changent pas.
- **Les règles sont à nous et pures** (`ui/navigation/ShellRules.kt`) : le
  type de navigation sur la largeur seule, et `playbackPanel`. Le panneau
  se pose hors de la charnière d'un pliable, et **chaque volet doit avoir sa
  place** : au moins 360 dp après la charnière pour le panneau, et avant
  elle le rail à sa largeur réelle plus 320 dp de page
  (`PAGE_BESIDE_PANEL_MIN_WIDTH`). L'épaisseur d'une charnière
  (`hingeWidth`) reste vide entre la page et le panneau.
- **Une seule source pour la largeur du rail** : `railOuterWidth()` (la
  largeur à la police courante, plus l'encart de début). `SonicRail` la
  prend, et la coquille la passe à la règle.
- **Les réglages** : l'engrenage dans le rail, et dans le salut de l'accueil
  quand le dock est affiché (`HomeActions.onSettings`). Les deux restes du
  lot 8 sont retirés de `MainActivity`.
- **`material3-adaptive`** et `material3-adaptive-navigation-suite` entrent
  sans version : le BOM Compose la fixe.
- **La mesure** (section « Lot 2 » de `mesures-sonic-editorial.md`) : pendant
  la lecture, le mini-lecteur dessine 19 images en 10 s au lieu de 344, car
  il ne redessine plus qu'aux tics de position. Le démarrage à froid ne
  conclut rien : −8,7 % dans une paire, +6,7 % dans l'autre.
- **Revues** : deux remarques justes sur la MR GitLab (la page sous une
  charnière épaisse, les gestes du mini-lecteur sans test tactile), deux sur
  la PR GitHub (le volet avant la charnière, juste ; la cible tactile de
  `PlayButton`, non reproduite), puis une réponse juste de CodeRabbit sur le
  même fil (le rail compté à 88 dp au lieu de sa largeur réelle).
- **Pas vérifié** : le scénario `lectureSurNowPlaying` (laissé au lot 3) ;
  l'encart d'une barre du système latérale dans `railOuterWidth()`, que
  Robolectric n'a pas. À police doublée sur la tablette, la rangée de cartes
  de l'accueil (lot 4) est coupée au bord du panneau.
- **AVD créés pour ce lot**, sur C: : `Pixel_Tablet_L2` (2560 × 1600) et
  `Pixel_Fold_L2` (charnière, postures 1, 2, 3), image android-37.1.
- **Cinq pièges** :
  - **Compose étend déjà la zone de toucher** d'un élément cliquable plus
    petit que 48 dp, tant qu'aucun voisin ne la recouvre. Une remarque de
    revue sur une cible de 40 dp se vérifie par un appui hors du disque
    avant de corriger.
  - **Sans `@GraphicsMode(NATIVE)`, Robolectric ne mesure pas le texte** :
    `railWidth()` rend 88 dp même à police 2,0, et un test de police
    doublée passe à vide.
  - **Robolectric ne donne aucune charnière** sans `window-testing` : la
    coquille passe par `shellLayout(window, …)`, où une charnière s'injecte.
  - **Sur le pliable, `screencap` exige `-d <id>`** (deux écrans) ; sans
    lui, il écrit un avertissement dans le `.png`. Le pliable se met à
    moitié ouvert par `adb emu sensor set hinge-angle0 90`.
  - **« Ne pas conserver les activités » ne prend effet qu'activé depuis
    l'interface** des options pour les développeurs. La mort réelle du
    processus s'éprouve par `am kill`, en comparant le PID, puis en rouvrant
    depuis les Récents.

**Le lot 6 (#134, le 06/12) : les playlists.**
- **La liste des playlists et la page d'une playlist passent à Sonic.**
  Créer, renommer, supprimer, réordonner et retirer un titre marchent comme
  avant. `PLAYLISTS` et `PLAYLIST_DETAIL` rejoignent `SONIC_PAGE_ROUTES`,
  `PlaylistMenu` quitte la barre du haut, et les anciens écrans sont partis.
- **Le geste de la poignée** lit l'ordre affiché du moment
  (`rememberUpdatedState`), et son pas est une fonction pure, `dragBy`
  (`ui/playlists/DragState.kt`) : elle abandonne le geste dès que l'ordre
  affiché n'est plus **la même instance** que la liste laissée par le geste.
  Comparer le contenu, ou le seul rang de la ligne saisie, laissait passer un
  ordre que la base avait refait ailleurs.
- **Une écriture ratée** ramène l'ordre que la base tient au moment de
  l'échec, pas celui d'avant le geste, et arrête le geste en cours.
- **Au clavier** : « Monter » et « Descendre » sont dans le menu de la ligne,
  par le même chemin d'écriture que la poignée, sauf aux bords.
- **La mesure** : nouveau scénario 5, `DefilementPlaylistBenchmark`. Contre
  `main` en ordre contrebalancé, les médianes ne bougent pas ; le P90 du lot
  est plus lourd de 9,4 % regroupé, mais l'écart tient à une série. Signe à
  suivre, comme au lot 5. La séance du 05/12 a tourné avec un remplissage qui
  n'ajoutait probablement que 71 titres sur 72 : elle est gardée, par
  décision du mainteneur, et la note le dit.
- **Revues** : une remarque juste sur la MR GitLab (le remplissage du
  benchmark comptait mal) ; six sur la PR GitHub, cinq justes, une écartée
  (le sélecteur d'onglets, corrigé par le lot 7 dans `CategorySelector`).
  Réponses publiées et fils fermés avec l'accord de l'utilisateur.
- **Quatre pièges** :
  - **Un glissement UiAutomator lâché en pleine vitesse emporte la liste sur
    son élan** : une ligne passe sans jamais être entière à l'écran. Garder
    le doigt immobile au point d'arrivée avant de le lever.
  - **Sous Robolectric, les entrées d'un menu déroulant ne prennent le focus
    clavier qu'après `Instrumentation.setInTouchMode(false)`.**
  - **Ne jamais lancer un relecteur qui build (Gradle) pendant `checks.sh`
    dans le même worktree** : le compte des tests en sort faux.
  - **L'émulateur s'arrête par `adb emu kill`** en fin de séance.

**Le lot 7 (#133, le 06/12) : le serveur.**
- **La connexion, le compte, le catalogue paginé et les pages d'album et
  d'artiste du serveur passent à Sonic.** Les pages du serveur reprennent
  `CollectionPage` (le cadre de `CollectionScreen`), et leurs quatre routes
  rejoignent `SONIC_PAGE_ROUTES`. Les anciens écrans sont partis.
- **`CategorySelector` amène la pastille ouverte à l'écran**, à l'arrivée
  comme au changement, sans bouger si elle se voit déjà en entier.
- **La session a trois états** (`SessionStatus` : `Restoring`, `Connected`,
  `Closed`) au lieu d'un booléen. Une page du serveur restaurée pendant la
  relecture de la session attend, sans se dire fermée, et demande son détail
  dès que la relecture aboutit ; restaurée sans session, elle le dit.
- **Une page de collection qui attend ou a échoué ne compose pas sa liste**
  (`CollectionNotice`) : composée trop tôt, elle perdait la position de
  défilement restaurée, y compris après Réessayer. L'avis défile sous la
  barre, pour que Réessayer reste atteignable à police doublée. La grille du
  catalogue garde de même son état sauvé tant que la liste n'a rien.
- **« Serveur » dans les réglages** (`openServerFromSettings`) : connecté, le
  compte ; session fermée, l'écran de connexion à la racine de la vue
  (`selectLibraryTabRoot`) ; pendant la relecture, la vue là où on l'avait
  laissée (`leaveToLibraryTab`), et des réglages ouverts au-dessus d'un album
  du serveur s'en vont seuls au lieu de dépiler l'album.
- **Vérifié sur le serveur réel**, à l'émulateur : 140 albums et 128 artistes
  en trois pages, mort du processus, coupure réseau puis Réessayer.
- **Revues** : MR GitLab !27 ; deux passes de remarques sur la PR GitHub
  (5, dont 4 retenues et une renvoyée à l'issue #136, latente ; puis 2,
  retenues). Le rebase sur le lot 6 a demandé de garder les routes des deux
  lots.
- **Un piège** : **les réglages héritent de la pile sur laquelle ils
  s'ouvrent.** Ouverts au-dessus d'un album du serveur, ils sont dans la pile
  du serveur, et `selectLibraryTab(Server)` les traite comme un appui sur
  l'onglet déjà ouvert : retour à la racine.

**Le lot 3 (#132, le 06/12) : la lecture.**
- **Now Playing, la file, les paroles et le panneau de lecture de la tablette
  passent à Sonic** : nappe et lavis, sillage, file en trois parties sur
  l'ordre réel de lecture (« PRÉCÉDENTS », en cours, « À SUIVRE »), Sonic
  Lyrics, panneau À suivre / Paroles. La coquille reçoit le panneau en
  paramètre (`WaveFlowShell(panel = …)`). Ferme #122 (la fin se lit sur
  `Player.STATE_ENDED`, `PlayerUiState.isEnded`) et #123 (la lumière tenue par
  pochette).
- **Le sillage avance par crans de 500 ms**, aux tics de position : voulu et
  retenu. Now Playing dessine 19 images par 10 s au lieu de 286 à 335.
- **Le bouton lecture/pause suit `showsPlayButton`**, la règle de
  `Util.shouldShowPlayButton` de Media3 : pendant un chargement où la lecture
  est demandée, il propose la pause. L'état « en écoute » se lit par
  `playingOrStarting` (le contrôleur publie `playWhenReady`).
- **La file** :
  - un seul `moveMediaItem` au lâcher d'un glissement ; l'ordre affiché tient
    jusqu'à la publication de la file déplacée (`QueueDrag.reordered`), et
    revient à la file publiée au bout de 2 s si rien n'arrive. Pendant cette
    attente, aucune ligne ne se prend, et Monter, Descendre, Lire et Retirer
    sont sans effet ;
  - l'échange de places attend une mise en page à jour, et le lâcher attend
    que la ligne ait pris sa place ;
  - un geste qui meurt en route relâche toujours la ligne tenue (`finally`
    autour de `detectDragGestures`, qui n'appelle rien quand sa coroutine est
    annulée) ;
  - Monter et Descendre sont dans le menu de la ligne, à l'appui long comme
    au clavier (Menu ou Maj+F10) ;
  - les clés des lignes changeaient, avec `QueueKeyTracker`, quand le nombre
    d'occurrences d'un titre changeait, ou quand ses occurrences changeaient de
    place : ce qui tenait à l'une (un menu, un geste) se fermait au lieu de
    passer à l'autre, et TalkBack perdait son suivi après « Monter » sur un
    doublon. **Le lot 10 l'a remplacé par une identité par occurrence
    (#137)** : voir « La vague 5 ».
- **Décisions du mainteneur sur ce lot** : « DÉJÀ JOUÉS » devient
  « PRÉCÉDENTS » et l'en-tête dit « 7 titres · 2 à suivre » ; un menu
  ambigu se ferme plutôt que d'agir sur la mauvaise occurrence ; **le design
  figé reste une référence visuelle, pas une contrainte qui empêche de
  corriger une erreur de sens ou de fonctionnement**. Les chaînes de l'app
  sont écrites en dur en français : il n'existe aucune traduction.
- **Revues** : MR GitLab !26 ; quatre passes sur la PR GitHub (CodeRabbit,
  et Greptile à la première), réponses publiées et fils fermés avec l'accord
  de l'utilisateur. La revue CodeRabbit locale de l'ouvrier en est à 28
  passes.
- **Non éprouvé** : TalkBack réel, le clavier physique, le délai de 2 s face
  à une publication lente sur un appareil. Le prototype debug gardait l'ancien
  glissement de la file ; le lot 9 l'a retiré avec lui.
- **Deux pièges** :
  - **Une remarque de revue écartée trois fois peut être juste** : celle du
    lâcher avant la mesure revenait à chaque passe, et un test l'a
    reproduite à la quatrième. Une remarque qui revient se tranche par un
    test, pas par un raisonnement sur les images.
  - **Robolectric fige l'horloge de la boucle du lecteur** : une attente qui
    n'avance pas l'horloge (`attendre(..., avancerHorloge = true)`) dépasse
    son délai sur un état qui n'arrive jamais.

**Le lot 9 (#140, le 07/12) : le nettoyage.**
- **Ce qu'il retire, sans rien changer à ce que voit l'utilisateur** :
  - le prototype (`src/debug`, `src/testDebug`) ;
  - `WaveFlowMaterial`, Fluid et Liquid, avec leurs jetons ;
  - l'ancienne lumière de pochette du lecteur (`PlayerAccent`,
    `ArtworkAccent.kt`, `CoverColors.kt`) ;
  - la barre du haut (`SearchField`, `LibraryTabs`) ;
  - `DetailHeader`, les tuiles et les pilules des anciens écrans ;
  - `PageParts`, `SongRow`, `MediaRow`, `LibraryStateContainer` et
    `PlayerViewModel.playFirst`.

  Au total, environ 13 100 lignes partent. Les protections que seuls les tests
  du prototype assuraient sont portées en `src/test`, sur les écrans de
  production, avant le retrait.
- **`PocketPill` devient `SonicPill`.** Le retour des réglages devient
  obligatoire.
- **L'album et la playlist partagent leur en-tête et leur barre**
  (`CollectionHeader.kt`). Chaque page garde sa liste et ses états.
- **Les pages de collection prennent la nappe du lecteur**, comme l'utilisateur
  l'a décidé. Le cache commun passe à 64 pochettes. Deux transitions changent,
  pendant environ 900 ms : au changement de pochette, la nappe part du défaut ;
  une pochette déjà lue ailleurs donne sa nappe sans fondu.
- **Restent séparés** `DragState` (playlists) et `QueueDrag` (file) : leurs
  contraintes diffèrent.
- **La revue** : MR GitLab !29, approuvée sans remarque. **Le CodeRabbit gratuit
  de GitHub ne relit pas une PR de plus de 100 fichiers** (#140 en comptait 107,
  dont 52 suppressions). L'utilisateur l'a fusionnée sans cette revue : la MR
  GitLab avait déjà relu le lot entier. **La CI de #140 était rouge** sur
  `Media3PlaybackControllerTest`, un délai dépassé dans un test que le lot ne
  touche pas (voir #138).
- **Non éprouvé** : TalkBack à la main ; les deux transitions de la nappe à
  l'écran.
- **Hors périmètre, relevé par l'ouvrier** : le README cite deux tests qui
  n'existent plus (`PlayerSeekBarTest`, `RemoteAlbumDetailScreenTest`) :
  **#141**.

**Les pièges payés pendant le prototype :**
- **Detekt ne lit pas `src/debug`** : il faut le passer à la main sur tout
  code qu'on y met.
- **Une animation sans fin empêche uiautomator d'atteindre l'idle** : le
  signe, c'est qu'uiautomator n'arrive jamais à lire l'écran. La progression
  ondulée se redessinait à 60 images par seconde. Elle n'avance plus qu'aux
  mises à jour de position : 624 images avant, 37 après, sur 10 s de
  `dumpsys gfxinfo`.
- **Material 3 1.5 déprécie `rememberModalBottomSheetState`** : sa
  remplaçante prend `enabledValues` au lieu de `skipPartiallyExpanded`.
- **`Lrc.kt` ne garde que les lignes** : pas de surlignage mot à mot sans
  étendre le parseur.
- **Deux émulateurs à la fois saturent le PC.**
- **`cr-revue.sh --attendre` peut répondre « AUCUNE REMARQUE » avant que
  CodeRabbit ait relu** : CodeRabbit retire son approbation au push et relit
  ensuite. Sans la ligne « approuvée par : CodeRabbit17 », il faut attendre
  l'approbation par l'API `approvals`.
- **La revue CodeRabbit de GitHub trouve encore après celle de GitLab.**
  Sur #110 : quinze remarques, alors que la MR avait été approuvée au bout de
  quatre passes sur GitLab. Quatorze étaient justes. Son contrôle de description demande aussi le gabarit du dépôt
  (Summary, How I tested, Screenshots, Checklist, Linked issues).
  Sur #114 aussi, deux passes de plus après l'approbation de GitLab : cinq
  remarques, toutes justes. Sur #116 : quatre remarques, deux justes (un menu
  jamais testé, l'ordre des séries de mesure).

## Ce que la vague 4 a livré (27/11)

Trois PR pour cinq issues, mêmes étapes que les vagues précédentes : intégration
locale (916 tests, zéro avertissement), APK validé par l'utilisateur sur
l'émulateur, `wa-reviewer`, CodeRabbit sur GitLab. Seul `MainActivity.kt` était
partagé (une ligne de #95), fusion propre dans les deux ordres. Greptile n'a
rien relevé.

**PR #104 — la suggestion du jour (#95)**, portée de
`waveflow_core::home_suggestion`. Règles S1 à S17 et écarts E1 à E6 dans
`docs/suggestion-du-jour.md`. Paquet `suggestion/` : Oubliée, Dans l'esprit,
Jamais écoutée, tirage `splitmix64` au bit près, deux pistes au plus par artiste.
Les vecteurs exacts ont été tirés du **Rust du bureau compilé à part** sur une
copie — à refaire pour tout portage. Le tirage est épinglé pour la journée dans
un DataStore à part (`TirageStore`), le jour se lit sur une horloge injectable,
avec une attente de minuit bornée à une heure (un changement de fuseau).
**Écarts** : ni journal d'écoutes, ni énergie et tempo, ni artistes similaires
côté Android, donc pas de `vibe_distance` ; **l'appareil seul** (S8), le serveur
suit en #103. Corrigé après CodeRabbit : un flux de lecture qui abandonne après
ses reprises ne se termine plus, il attend la prochaine écriture réussie — sinon
la bande restait figée. Deux leçons : une mémoire de ViewModel se lit et se pose
dans le `combine`, jamais après `flowOn` ; `delay` attend une durée, pas une
échéance.

**PR #105 — navigation et détails (#96, #97, #98).** L'onglet allumé suit la
**pile**, plus la route : chaque page note à son ouverture la racine de sa pile
dans son `SavedStateHandle` (`ui/navigation/OpenTab.kt`), parce que
`NavController.currentBackStack` est réservé au groupe androidx — **seul le lint
le voit, pas le compilateur**. Un `popUpTo(start) { saveState }` non inclusif
range la pile retirée sous le nom de la destination de départ : c'est ce qui
rouvrait l'album en touchant « Accueil ». `popBackStack(route)` s'arrête à
l'entrée la plus haute de cette route. Toucher l'onglet ouvert ramène à sa
racine ; « Bibliothèque » rouvre la dernière vue. Le titre quitte la barre du
haut des pages de détail, comme sur le bureau (`TopBar.tsx`). « Nouvelle
playlist » perd sa boîte ; `SheetOption` gagne icône et seconde ligne.
**Non vérifié** : la mort du processus.

**PR #106 — une écoute traitée après le seuil (#99).** Sur une boucle encombrée,
une pause postée avant les 20 s mais traitée après passait devant le minuteur :
rien n'était noté. Le temps mesuré décide désormais, le minuteur ne fait que
réveiller. **Reste (#102)** : une lecture annoncée en retard au démarrage à froid
perd encore l'écoute, et un enchaînement annoncé en retard peut compter une piste
de moins de 20 s — le compteur mesure entre les livraisons d'événements, pas le
temps joué. Défaut reproduit sur la vraie chaîne (`PlaybackServiceHistoryTest`).
Ce qui ne se devine pas :
- Robolectric en mode PAUSED : l'ExoPlayer n'avance que par messages différés,
  une attente de démarrage doit avancer l'horloge ;
  `ShadowSystemClock.advanceBy` sans écouler les boucles fabrique une boucle
  encombrée ;
- **la position d'un WAV sous Robolectric ne vaut rien** (109 s après 3 s de
  lecture) : #102 se testera sur la JVM avec une fausse position ;
- un test négatif (« rien n'est noté ») attend une **barrière d'écriture** — la
  note d'une piste suivante, rangée dans la même portée — et non un délai.

**Défaut antérieur relevé, non ouvert** : `artworkScope` est annulé par
`onDestroy` et n'a pas de `CoroutineExceptionHandler` ; une écriture d'historique
en cours peut se perdre, une `SQLiteException` ferait planter le service.

**Leçon de machine** : deux émulateurs à la fois saturent le PC (0,9 Go libre,
ANR de l'app) ; garder un émulateur à la fois quand deux builds tournent.

## Ce que la vague 3 a livré (26/11)

Trois PR pour trois issues, mêmes étapes que les vagues 1 et 2 : intégration
locale sans conflit (829 tests, zéro avertissement), APK d'intégration validé par
l'utilisateur sur l'émulateur, `wa-reviewer`, CodeRabbit sur GitLab, puis
Greptile sur GitHub — qui a rendu **trois tours de remarques de sécurité**
successifs sur #100 et #101, tous justes (voir plus bas).

**PR #94 — l'accueil et les écrans selon la DA 2.0 (#79).** `PageParts` (surtitre,
titre souligné de l'onde, pilules) et `Tiles` (tuiles d'album et d'artiste, liseré
et ombre teintée en clair). L'accueil prend le canevas du bureau : salut, compteurs,
dernière écoute en grand titre, mosaïque des ajouts récents. Le salut change de
lui-même à l'heure du palier suivant (`nextGreetingChange`), et pas seulement au
retour au premier plan. `DetailHeader` recomposé sert les cinq pages de détail ;
Albums, Artistes et le catalogue passent en grilles, pagination comprise.
`OutlinedSecureTextField` remplace `PasswordVisualTransformation`. **Laissée de
côté** : la suggestion du jour, faute de l'algorithme (#95). **Deux pièges** : le
`Surface(onClick)` de material3 ne pose pas `Role.Button`, une pilule doit le
poser ; le masquage d'un champ sécurisé se lit sous Robolectric par
`GetTextLayoutResult`, la sémantique portant le texte brut.
`fillMaxWidth(f).widthIn(max)` ne plafonne rien.

**PR #101 — les paroles synchronisées (#81, lot 5).** Un appui sur la pochette
les montre. Piste locale : tags du fichier (USLT et SYLT décodés à la main, Media3
les rendant en cadres bruts ; Vorbis `LYRICS` ; MP4 `©lyr`), puis le `.lrc`
voisin, **sans réseau** (décision du 25/11). Piste du serveur : la première
feuille de `/api/v2/tracks/{id}/lyrics` ; seul un 404 vaut absence. Règles P1 à
P19 dans `docs/paroles.md`. **Plafonds posés après Greptile** : 1 Mio par trame,
1 Mio de paroles décodées par fichier (décodage paresseux, arrêt au premier
synchronisé), `Lrc.lire` sans copie dans la boucle (`Regex.matchAt` à index
mobile), analyse hors du fil principal. Ce qui ne se devine pas :
- **`MetadataRetriever` vit dans `media3-inspector`** en 1.11.1 (dépendance
  ajoutée) ; sous Robolectric, un fichier illisible n'aboutit qu'en poussant
  l'horloge.
- **`MediaController` en pause** n'accepte une position déplacée que datée
  *strictement après* le dernier play ou pause ; sous Robolectric l'horloge figée
  met les deux à la même milliseconde, il faut l'avancer entre les deux.
- **Compose 1.13** : `PageUp`/`PageDown` et l'action `ScrollBy` du lecteur d'écran
  défilent par `NestedScrollScope.scrollBy`, sans `DragInteraction`, et trop vite
  pour qu'un `snapshotFlow` sur `isScrollInProgress` le voie. Le parcours manuel
  se détecte donc dans le défilement imbriqué (P15).
- `advanceUntilIdle()` ne fait pas tourner `backgroundScope` ; `runCurrent()` oui.

**Non vérifié** : le `.lrc` voisin sur Android 11 à 15 (vu sur 16 et 17 avec la
seule permission audio ; un refus le rendrait muet), MP4 et Ogg sur un vrai
fichier, une piste du serveur à l'écran.

**PR #100 — ReplayGain et égaliseur à six bandes (#82, lot 6)**, portés de
`replay_gain.rs` et `eq.rs` avec leurs vecteurs de test. Deux `AudioProcessor`
dans le `DefaultAudioSink`, ReplayGain puis EQ, en flottant entre les deux ;
ReplayGain actif par défaut en mode Automatique (gain d'album quand on écoute un
disque, approximation consignée en G7). EQ par pas de 0,1 dB comme le bureau.
Règles dans `docs/audio-avance.md`. Ce qui ne se devine pas :
- un `AudioProcessor` connaît sa piste par le `periodUid` du
  `flush(StreamMetadata)`, et les tags ne se voient qu'au `configure` de la
  sortie : le gain se retient là, et bascule à la frontière en enchaînement ;
- le saut des silences de Media3 refuse tout sauf le 16 bits : le dernier
  traitement maison rend du 16 bits ;
- un `Slider` material3 1.5 sans crans avance au clavier d'un centième de sa
  course ; cacher les crans, c'est `drawTick = {}` sur le `Track`, pas
  `steps = 0` ;
- une bande au-delà de Nyquist est neutre (le bureau rééchantillonne avant l'EQ,
  Media3 non).
**Plafond posé après Greptile** : une valeur de tag de plus de 64 caractères est
écartée, et la regex décimale est réécrite sans retour arrière quadratique
(`\d+\.?\d*` faisait se disputer les mêmes chiffres par ses deux moitiés).
**Non vérifié** : rien n'a été *entendu* (Robolectric ne décode pas l'audio), le
gapless et la bascule du gain sur appareil, et si les transcodages du serveur
recopient les tags.

**Leçons de méthode.**
- **Toute donnée lue d'un fichier ou du réseau veut un plafond** — longueur d'une
  valeur, taille d'une trame, budget total — et **pas de `substring` ni de
  concaténation dans une boucle**. Greptile l'a trouvé trois fois de suite, chaque
  correctif découvrant le chemin voisin. À demander d'emblée dans les briefs.
- **Une entrée de la baseline Detekt est indexée sur la signature** : ajouter un
  paramètre à une fonction listée la fait sauter, et la règle se rallume.
- **Ne jamais restaurer un retrait par `git checkout`** quand le correctif n'est
  pas encore commité : on efface le correctif avec. Restaurer depuis une copie.
- **Un fil CodeRabbit corrigé peut rester ouvert** et retenir l'approbation : y
  répondre en citant le commit suffit à le faire fermer.
- Sur la Fedora, `emu.sh start` lancé sous `timeout` tue l'émulateur avec lui :
  le lancer en arrière-plan. Une boucle `until ! pgrep -f checks.sh` se trouve
  elle-même et ne finit jamais : attendre un PID.

## Ce que la vague 2 a livré (25/11)

Trois PR pour quatre issues, mêmes étapes que la vague 1 : intégration locale
sans conflit (631 tests), APK d'intégration validé par l'utilisateur sur
l'émulateur, `wa-reviewer` puis CodeRabbit sur GitLab, Greptile sur GitHub.

**PR #91 — le profil *Automatique* (#58).** Un quatrième choix de qualité : un
profil sur un réseau non facturé (affiché Wi-Fi, Original par défaut), un autre
sur un réseau facturé (affiché Données mobiles, Économie par défaut). Au
changement de réseau, seules les pistes **pas encore commencées** prennent le
nouveau rendu ; la courante jamais, et la suivante est épargnée dans les dix
dernières secondes de la courante — protégée une fois, elle est tenue pour
commencée. La lecture du réseau vit dans `Liaison.kt`, partagée avec le repli du
429 ; son flux ne garde que le dernier réseau annoncé (un `callbackFlow` borné
perdait sans bruit le dernier). Règles Q1 à Q9 dans `docs/qualite-automatique.md`.
**Non éprouvé** : rien n'a été entendu, et aucune vraie bascule Wi-Fi → données
n'a été faite sur un appareil.

**PR #93 — l'ordre aléatoire (#86) et la reprise après une coupure (#60).**
- **Piège Media3 payé** : `replaceMediaItem(s)` envoie au fil de lecture
  **deux** messages, ajout puis retrait, chacun avec son ordre aléatoire ; l'ordre
  par défaut range l'ajout à un rang tiré au hasard, et l'étape intermédiaire
  pouvait retirer la suivante déjà préparée en relançant la courante. Reposer
  l'ordre après coup arrive trop tard : `OrdreEnPlace`, posé le temps du
  remplacement, range chaque ajout juste derrière la piste qu'il remplace ; l'ordre
  tiré est rétabli ensuite. Suspendre l'aléatoire n'est plus nécessaire.
- **La coupure d'un transcodage** : un transcodage en direct n'a ni longueur ni
  durée, et Media3, coupé en route, le tient pour un direct et **le recharge du
  début, sans erreur** — l'issue décrivait un autre mécanisme.
  `TranscodeRefusalPolicy` rend la coupure définitive pour une réponse qui n'a pas
  dit accepter les plages ; `TranscodeCutRecovery` relance alors le même rendu à
  la position logique, en silence. Trois reprises au plus sans cinq secondes
  d'écoute. Un transcodage servi entier et l'original se rouvrent toujours à
  l'octet atteint. Règles R25 à R30.
- **Le banc compte** : servi en WAV, dont l'en-tête annonce la durée, le
  transcodage factice prenait un chemin que la production ne prend pas. Il est
  servi en **Matroska PCM sans durée ni index**, que Media3 traite comme un Opus
  en direct, et le défaut s'y reproduit.

**PR #92 — composants signature et lecteur (#78).** `WaveMark`,
`WaveFlowSymbol` (le W qui respire pendant la lecture), `WaveFlowSheet` et
`SheetOption`. Le lecteur sous la lumière de la pochette : accent tiré de la
pochette **dans le lecteur seul** (`PlayerAccent`, 3:1 tenu sur tout le cercle
des teintes, repli sur l'émeraude), nappes de lumière bornées pour que les encres
gardent 4,5:1. En sombre, Android renforce la lumière par rapport à la recette du
bureau (un voile de 1,1 à 1,35:1 devient un halo d'environ 2:1), et les durées et
« EN LECTURE » passent en deuxième encre ; l'écart est noté dans `lightPools` pour
que le bureau puisse s'aligner. `PlayerSeekBar` remplace le `Slider` : onde en
sombre, ligne de lumière en clair, bornes A-B dessinées, gestes refaits à la main
et pilotés sous Robolectric par `performTouchInput` (`PlayerSeekBarTest`). **Un
`pointerInput` ne se relance que si une clé change** : l'appui et le glissement
ont `trackKey` dans leurs clés, sinon un geste commencé sur un morceau finissait
dans le suivant. La barre fait 40 dp, mais Compose étend le toucher d'un
`pointerInput` jusqu'à 48 dp : mesuré, la remarque de Greptile est écartée.
**Non vérifié** : le rendu sur un vrai écran.

## Ce que la vague 1 a livré (25/11)

Six PR, menées par trois ouvriers en parallèle, intégrées sans conflit sur une
branche locale, l'APK d'intégration lancé sur l'émulateur, chaque branche relue
par `wa-reviewer` puis par CodeRabbit sur GitLab.

**PR #87 — fondations de la direction artistique (#77).** Sombre en *Fluid
Editorial*, clair en *Liquid Aurora Glass*, sur Material 3 sans recomposer
d'écran. Un seul accent fixe ; `secondary` et `tertiary` lui sont égaux pour
qu'aucun composant ne trouve de seconde couleur. DM Sans et Playfair italique
embarquées (licences dans `licences/polices/`). Les formes passent par
intention (`WaveFlowShapes`), le mouvement par `WaveFlowMotion` (rien que
l'opacité quand les animations sont supprimées). Le W en onde remplace les cinq
barres. **Ce que material3 1.5 lit vraiment** : `Card` lit
`surfaceContainerHighest`, `DropdownMenu` `surfaceContainer` et la forme
`extraSmall`, la piste de `LinearProgressIndicator` `secondaryContainer` — les
KDoc de `Color.kt` le tiennent à jour. Les calques d'état passent par
`LocalRippleConfiguration`, déprécié sans remplaçant.

**PR #89 — le 429 (#57).** `TranscodeRefusalPolicy` honore `Retry-After` avec
gigue, trois relances au plus ; puis repli sur l'original à la même position,
sur un réseau non facturé seulement, sinon `PlaybackFailure.Busy`. Les sauts
rapprochés dans un transcodage se coalescent (300 ms, R9). Règles R17 à R24 dans
`docs/deplacement-dans-un-transcodage.md`. **Trois pièges Media3 payés** :
`replaceMediaItem` avec un autre URI ajoute la nouvelle source *puis* retire
l'ancienne — en `REPEAT_MODE_ONE` le lecteur finissait, en aléatoire il passait
à la piste tirée suivante ; répétition et aléatoire sont donc suspendus le temps
du remplacement. `stop()` garde `playerError`. `getMinimumLoadableRetryCount`
vaut pour toutes les erreurs, pas seulement le 429. **Reste** : l'ordre
aléatoire peut encore être perturbé par une relance — #86, réglée par #93.

**PR #90 — la recherche vocale Android Auto (#59).** `onPlayFromSearch` arrive
par `onAddMediaItems` en un élément au `mediaId` vide, la phrase dans
`requestMetadata.searchQuery` ; résolu dans la bibliothèque de l'appareil sur
le moteur de l'écran de recherche. Côté téléphone, `MainActivity` déclare
`MEDIA_PLAY_FROM_SEARCH` et lie le service à chaque `onResume` si la permission
audio est accordée. Règles R1 à R12 dans `docs/recherche-vocale.md`. **Non
éprouvé** : la réserve aux contrôleurs de confiance (sous Robolectric, tous le
sont), et rien n'a été vu dans une voiture ni sur le DHU.

**PR #88 — aligner le client sur le serveur 2.3 (#80).** Cache des pochettes
éprouvé face aux nouveaux en-têtes (Coil lit `max-age`, pas `immutable`),
serveur minimal 2.2.2 documenté, et **les autorités installées par
l'utilisateur sont crues** (`<certificates src="user" />`) pour un serveur
derrière Caddy en `tls internal` — compromis assumé et écrit dans la
configuration ; l'épinglage par serveur pourra venir plus tard.

**PR #85 (#62)** retire `Timeline.Period.set` ; **PR #84** renormalise
`gradlew.bat` en LF dans le dépôt (il était commité en CRLF et apparaissait
modifié dans chaque worktree).

## Avant la vague 1

**PR #76 — bump Dependabot débloqué (fusionnée le 24/11).** La CI échouait sur
`checkDebugAarMetadata` : le BOM Compose 2026.11.01 apporte Compose 1.13.0, dont
les AAR refusent une `compileSdk` inférieure à 37.1. Correctif d'une ligne,
`release(37) { minorApiLevel = 1 }` ; AGP installe seul la plateforme manquante
au premier build. Les cinq nouveaux avertissements de compilation viennent de là.

**PR #56 — débloquer la montée de version Gradle (fusionnée le 16/09).**

La CI de ce bump Dependabot échouait sur **tous** les tests Robolectric, pas sur
le code applicatif. Robolectric 4.17 monte l'application en passant par
`ApplicationSharedMemory`, apparu avec Android 16 — le `targetSdk` 36 qu'il
simule. Ce chemin n'existait pas en 4.16.1. Il manipule les entrailles d'un
descripteur de fichier via `jdk.internal.access`, que le JDK n'exporte plus vers
le module anonyme :

> Failed to interact with raw FileDescriptor internals; perhaps JRE has changed?

Le correctif tient en un argument de JVM sur les tâches de test,
`--add-exports=java.base/jdk.internal.access=ALL-UNNAMED`. **À garder en tête :
il vaut pour tout le monde**, JDK 21 en intégration continue comme JDK 25 en
local ; ce n'est pas un contournement de poste de travail.

**Deux enseignements, qui valent plus que le correctif.**

1. **Un avertissement de compilation ne se voit pas sur un build tiède.** Celui
   de la #54 (`Timeline.Period.set` déprécié) dormait depuis quatre jours sur
   `main`, sous une propriété que le dépôt se croyait tenir. J'ai d'abord cru
   qu'il venait du bump ; vérifié plutôt que supposé, en recompilant `main` dans
   une worktree séparée avec `--rerun-tasks` — il y était déjà. Rien dans la CI
   ne fait échouer le build sur un avertissement : la propriété repose sur la
   vigilance, et celle-ci a cédé une fois. Suivi en **#62**, avec la piste
   `allWarningsAsErrors`.
2. **Du code écrit à la main sur une branche Dependabot échappe à CodeRabbit.**
   Il a répondu « Review skipped: ignored keyword in the PR title » — le titre
   de Dependabot le fait passer son tour, et le correctif ci-dessus n'a donc été
   relu par personne. La règle du dépôt est que rien n'échappe à la revue ; ce
   trou-là n'est pas bouché. Demander `@coderabbitai review` explicitement quand
   on pousse du code sur une branche de bump.

**Le reste à faire est passé en issues (le 16/09).** Il vivait jusque-là dans
cette note et dans une fiche de mémoire, c'est-à-dire nulle part où un humain
puisse le voir : **#57** le 429, **#58** le profil *Automatique*, **#59** la
recherche vocale Android Auto, **#60** la coupure réseau pendant un transcodage,
**#61** la validation sur appareil, **#62** l'avertissement ci-dessus. La #32
(F-Droid) était déjà ouverte.

**PR #54 — se déplacer dans un morceau transcodé (fusionnée le 12/09).**

C'était impossible auparavant : un transcodage en direct n'a ni longueur ni
plages, l'extracteur Ogg le tient donc pour non déplaçable, et Media3 retire
alors la commande de saut à tous les contrôleurs. Le curseur restait désactivé,
faute de durée.

**Les règles ont été écrites avant le code**, à la demande de l'utilisateur :
`docs/deplacement-dans-un-transcodage.md`, seize règles numérotées R1 à R16, que
le code et les tests citent. **Le premier commit ne portait que cette note**, et
CodeRabbit l'a relue avant qu'une ligne de code n'existe — deux précisions en
sont sorties. À reprendre pour tout chantier de cette taille.

**Le principe : une timeline logique.** Le flux reçu peut commencer à 2:13 ; pour
tout le reste d'Android, le morceau commence à 0:00 et dure sa durée entière. La
correction vit dans **une seule enveloppe**, `TranscodeSeekingPlayer`, un
`ForwardingSimpleBasePlayer` que la session **et tous les écouteurs du service**
reçoivent à la place de l'ExoPlayer — historique, minuterie, vitesse, boucle A-B.

Ce que la lecture des sources de media3 1.11 a appris, et qui ne se devine pas :

- `BasePlayer.seekToPrevious`, `seekBack` et `seekForward` calculent déjà leur
  cible sur l'état de l'enveloppe, donc sur la position logique — et
  `ForwardingSimpleBasePlayer.handleSeek` la **jette** pour laisser l'ExoPlayer la
  recalculer sur sa position brute. C'est là qu'il faut reprendre la main ;
- **ne jamais corriger la liste de lecture par `setPlaylist(List)`** : cela
  fabrique une `PlaylistTimeline`, qui ignore l'ordre aléatoire (« TODO » dans la
  1.11). On enveloppe la timeline (`LogicalTimeline`, un `ForwardingTimeline`) ;
- `SimpleBasePlayer` déduit les transitions des **identifiants** de fenêtre, et
  `replaceMediaItem` en crée de neufs dès que l'URI change : l'enveloppe rattache
  l'ancien, sans quoi une relance passerait pour un changement de piste et
  `ListeningCounter` compterait deux fois un morceau déjà écouté ;
- `ListenerSet` livre `onEvents` par un **message posté**, jamais dans l'appel :
  rattacher les identifiants juste après le remplacement suffit. Une garde posée
  « au cas où » ne faisait tomber aucun test — elle a été retirée.

**Un segment ne touche pas au cache** (`AiguillageDesPistes`) : le cache précède le
résolveur, et un flux décalé rangé sous la clé du morceau se ferait servir le
morceau depuis 0:00 pendant que l'écran afficherait l'instant demandé.

**Ce qui n'a pas été fait :** le 429 à la relance, la coalescence des sauts
rapprochés (R9, ni écrite ni éprouvée — elle vient avec le 429), le cache des
segments, et la coupure réseau en cours de transcodage, qui se règlera par la
même relance. Répéter un segment laisse entendre un instant son début avant la
relance. **Rien n'a tourné sur un appareil** : personne n'a encore *entendu* un
saut tomber au bon endroit.

**Quatre remarques de revue, toutes justes, et deux leçons.** Deux vrais défauts
— `seekToDefaultPosition()` sans rang qui ramenait au début du flux, un index non
borné dans la surveillance des segments. Et **deux fois une couverture annoncée
plus large qu'elle ne l'était** dans la note. Le réflexe à garder : relire ce
qu'une note ou un message de commit **affirme** avec la même sévérité qu'un test.
Une remarque de revue décrivait d'ailleurs le défaut plus largement qu'il ne
l'était ; repris sans vérification, ce diagnostic a fini dans un message de
commit avant d'être démenti par les sources.

**PR #53 — retirer le grisé « serveur sans ffmpeg » (fusionnée le 11/09).**

`waveflow-server` refuse de démarrer sans ffmpeg : l'état grisé était
inatteignable. `transcodingAvailable` sort de l'API, du dépôt, du ViewModel et de
l'écran, avec les onze tests qui n'éprouvaient que cet état. Un transcodage qui
échoue en pleine lecture relève du 429.

**PR #52 — ne pas garder le début d'un transcodage quitté en route (fusionnée le
11/09).**

Défaut de la #51, trouvé en préparant la #54. Quitté en route, le début d'un
transcodage restait en cache ; à la réécoute, `CacheDataSource` le relisait puis
demandait la suite par une plage, que le serveur refuse en 416 — une erreur que
Media3 ne retente **jamais**. La piste tombait là où le cache s'arrêtait.
`IncompleteTranscodeEviction` retire à la fermeture une entrée **sans longueur
consignée** : c'est la signature d'un transcodage inachevé, l'original annonçant
la sienne. Reproduit d'abord par un test sur la vraie chaîne, face à un
`MockWebServer` qui répond comme le serveur.

**PR #51 — choisir la qualité de lecture (fusionnée le 11/09).**

Trois profils sous *Réglages ▸ Serveur*, au-dessus du cache : *Qualité
d'origine* (le défaut), *Haute qualité* (Opus 160 kbit/s) et *Économie* (Opus
96 kbit/s). L'original garde le marqueur et la clé de cache d'avant : qui ne
touche à rien ne perd pas son cache.

**Le rendu voyage dans la piste, pas dans les préférences.** `CacheDataSource`
calcule sa clé *avant* que le résolveur ne construise l'URL ; lire le réglage aux
deux bouts laisserait un changement s'intercaler, et une version Opus se
rangerait sous la clé de l'original. `withRendering` réécrit donc **ensemble** le
marqueur (`waveflow://track/<id>?format=opus&bitrate=96`) et la clé, et
`RemoteStreamResolver` relit le marqueur. C'est le motif « vérifier puis agir »,
évité cette fois par construction plutôt que corrigé après coup.

**C'est le service qui pose le rendu**, dans `BrowseCallback.addMediaItems`,
comme il applique déjà la vitesse — une fois par file, pour qu'un album ne se
partage pas entre deux qualités. Au démarrage à froid, la file **attend** la
lecture du réglage plutôt que de prendre le défaut. L'attente vit dans
`firstValueAsFuture`, dont le futur se termine toujours : la revue a relevé qu'un
service détruit pendant l'attente le laissait en suspens, et la réponse que
Media3 attend de la session avec lui.

**Les profils transcodés se grisent sur un serveur sans ffmpeg — cas qui ne se
présente pas.** `waveflow-server` refuse de démarrer sans ffmpeg, si bien que
`GET /api/v2/transcode/status` rend toujours `available: true`. Le grisé suit le
contrat de l'API et porte un état aujourd'hui inatteignable — **son retrait est
décidé**, voir « La suite ».

Un test de bout en bout pour l'original, suggéré en revue, a été **écarté** : il
passerait la chaîne débranchée, `toMediaItem()` produisant déjà le marqueur et la
clé de l'original. CodeRabbit en a convenu.

**Ce qui n'a pas été fait :** se déplacer dans un morceau transcodé — voir « La
suite » —, le 429, le profil *Automatique*, et re-rendre la file en cours quand
on change de qualité ; l'écran dit que le réglage s'applique aux pistes lancées
ensuite. **Rien n'a tourné sur un appareil** : Robolectric ne décode pas l'Opus,
le fait qu'une piste transcodée *se joue* n'est pas prouvé.

**PR #50 — la boucle A-B (fusionnée le 11/09).**

Media3 n'a pas de « répéter entre deux points » : `REPEAT_MODE_ONE` reprend la
piste entière. On échantillonne donc la position et on rembobine soi-même, dans
le **service** — on pose une boucle pour repiquer un passage, puis on éteint
l'écran et on prend son instrument.

`AbLoop` porte les bornes sans connaître le lecteur, comme `SleepTimer`.
`AbLoopRunner` **reçoit** la position et le rembobinage au lieu de les prendre
sur un `Player` : c'est ce qui le rend éprouvable sur la JVM, là où Robolectric
ne peut rien montrer faute de codec. Le sommeil se règle sur ce qui reste avant
B, borné des deux côtés.

**Rien n'est échantillonné quand rien ne joue** — ajouté en revue. En pause, la
position reste sous B : la surveillance réveillait le service toutes les 500 ms,
toutes les 50 ms si l'on avait mis en pause juste avant la borne. La revue
proposait d'injecter un `Player` et un `Player.Listener` dans le runner ; c'était
défaire ce qui le rend éprouvable. L'état de lecture entre donc par la même
porte que la position — un `StateFlow<Boolean>` que le service alimente depuis
`onIsPlayingChanged` — et un `combine` le place dans le `collectLatest` existant :
à la pause, la surveillance n'attend pas, elle est **annulée**, puis relancée à la
reprise. La garde relue après chaque sommeil (`enVigueur`) lit les deux
conditions ensemble.

**Le menu de débordement annoncé n'a pas été nécessaire** — voir plus bas, la
note sur l'en-tête a été corrigée.

**Ce qui n'a pas été fait :** les bornes ne sont pas dessinées sur la barre de
progression. Seuls la teinte du bouton et sa description disent qu'une boucle
court. Les marquer demanderait une piste de `Slider` personnalisée ; c'est le
prolongement naturel si l'usage le réclame.

**PR #48 — la vitesse de lecture.**

Elle vit dans les **préférences**, et c'est le **service** qui les observe pour
l'appliquer au lecteur — comme il écoute déjà les expirations de la minuterie.
Ni l'écran ni le `PlaybackController` n'y touchent. Deux raisons, et la seconde
est la vraie : la vitesse se persiste, et une lecture démarrée sans écran ouvert
— Android Auto, la notification — doit partir à la bonne vitesse. Un réglage
posé par l'interface retomberait à ×1 précisément là où on ne peut pas le
corriger.

L'affichage suit le même chemin : `PlayerUiState.playbackSpeed` vient du flux
des préférences, non de `PlaybackState`. C'est ce qui **désamorce le piège n° 1**
plutôt que de le contourner — le flux des préférences émet au moment du choix, y
compris en pause, où l'on règle justement sa vitesse. Le bouton de l'en-tête
*est* son affichage : il porte le chiffre, pas une icône.

Le bornage est double, à l'écriture **et** à la relecture. Le second protège
l'application d'un fichier écrit par une version future aux bornes plus larges ;
le premier protège le fichier lui-même. Ils s'éprouvent séparément — voir plus
bas.

**Ce qui n'a pas été fait :** le mini-player ne dit pas la vitesse. Elle n'est
visible qu'une fois le lecteur déplié. À revoir si quelqu'un s'y perd.

**Trois défauts du magasin de préférences, relevés en revue et antérieurs à
cette PR.** La vitesse les a mis en lumière en ajoutant une seconde clé typée ;
tous trois valaient déjà pour le thème seul.

1. **Les écritures ne retenaient pas leurs erreurs.** `setTheme` comme
   `setPlaybackSpeed` laissaient remonter une `IOException` dans la portée du
   ViewModel, qui n'a pas de gestionnaire : un disque plein emportait
   l'application pour un réglage d'apparence. La retenue est désormais partagée
   par `ecrire`.
2. **Le `catch` ne couvrait pas la conversion**, étant posé en amont du `map`.
   `this[cle]` est un cast non vérifié : une clé portant un autre type que le
   sien y lève une `ClassCastException` que rien ne retenait. Les valeurs se
   lisent maintenant par `asMap()` avec un `as?`.
3. Corollaire du précédent : **déplacer le `catch` en aval aurait suffi à ne
   plus tomber, mais aurait terminé le flux** — ce que la KDoc défend
   explicitement. Un flux terminé fige le partage en aval : on changerait encore
   de thème sans que rien ne bouge. C'est le piège à connaître avant de toucher
   à ce fichier.

**PR #47 — la minuterie de veille.**

`SleepTimer` vit dans `AppContainer`, pas dans le service : on règle une
minuterie puis on quitte l'application. Elle **ne connaît pas le lecteur** — elle
dit *quand*, le service écoute ses `expirations` et met en pause. Elle expose son
**échéance**, pas un décompte : entretenir un compte à rebours à la seconde
coûterait une coroutine pour un affichage que personne ne regarde la plupart du
temps. Le décompte se demande au moment de l'afficher.

Livrée aussi : la correction du `textReport` déprécié (voir les pièges).

**Ce qui n'a pas été fait :** l'option « jusqu'à la fin de la piste ». Elle
demande d'écouter la transition plutôt qu'une échéance — un second mécanisme, à
traiter à part.

## Trois pièges à connaître avant de toucher au lecteur

### 1. `PlayerUiState` ne se reconstruit qu'aux tics de position

**Donc plus du tout en pause.** La minuterie s'y est fait prendre : le décompte
était câblé sur l'état figé et ne bougeait plus. Les bornes A-B liront le même
état — il faudra soit les publier sur un flux propre, soit les relire à
l'affichage, comme `SleepTimerSheet` le fait avec un tic local qui ne vit que le
temps où la feuille est ouverte.

**La vitesse ne s'y est pas laissé prendre**, et c'est la voie à reprendre : elle
ne passe pas par `PlaybackState` du tout, mais par le flux des préférences, qui
émet au moment du choix. Le piège se désamorce mieux qu'il ne se contourne — si
quelque chose d'autre que le lecteur peut porter les bornes A-B, qu'il les
porte.

### 2. « Vérifier puis agir » : la course qui revient

Le même défaut est apparu **trois fois** sur ce dépôt — PR #31 (`CacheViewModel`),
#34 (`ServerSessionRepository`), #47 (`SleepTimer`) — et a été réintroduit après
avoir été corrigé deux fois. La forme est toujours la même : une vérification,
puis une action, sans rien qui tienne entre les deux. Un `Mutex` ou un
`Job.cancel()` **par opération** ne suffit pas : ils protègent chaque geste
isolément, et c'est leur *écartement* qui laisse passer.

Attention à la **demi-correction** : sur la #47, un numéro de génération comparé
au réveil de la coroutine *rétrécissait* la fenêtre sans la fermer. Il a fallu
mettre la reconnaissance, l'effacement et l'émission dans un seul verrou. Une
émission peut y tenir si le `MutableSharedFlow` a un tampon — `tryEmit` ne
suspend pas.

Le réflexe : devant `if (encoreValide) { agir }` traversant deux fils, demander
*qu'est-ce qui empêche l'état de changer entre le `if` et le `agir` ?*

**Corollaire pénible :** ces courses ne se testent pas sous `runTest`, dont
l'ordonnanceur est mono-fil. La garde de `SleepTimer` est **posée et documentée
comme non éprouvée** ; un test écrit pour elle passait le retrait de la garde et
a été retiré plutôt que de laisser croire la zone couverte. Voir le commentaire
en fin de `SleepTimerTest.kt`.

**Quatrième occurrence, #50 :** `AbLoopRunner.surveiller` relit l'état après
chaque sommeil. Le même scénario s'est rejoué à l'identique — test écrit, test
creux, test retiré, garde documentée. Sous `runTest` c'est `collectLatest` qui
annule la surveillance avant tout réveil, et le retrait de la garde ne fait
tomber personne. **Ne pas réessayer d'écrire ce test** sans changer d'outil :
c'est un vrai dispatcher qu'il faudrait, pas une horloge virtuelle.

### 3. Le piège `textReport`

`textReport` et `textOutput` sont dépréciés **ensemble** depuis AGP 9. Les
retirer sèchement supprime l'avertissement **mais casse ce qu'ils tenaient** :
les remontées du lint n'arrivent plus au journal, seulement dans un fichier que
personne n'ouvre. Une tâche `afficherRapportLint` liée par `finalizedBy` les
réimprime — `finalizedBy` et **non** `doLast`, parce qu'une action de tâche est
sautée quand la tâche échoue, c'est-à-dire précisément quand le lint a trouvé
une erreur. Ne pas rouvrir.

## Le lot 4, le transcodage : terminé

Le choix de la qualité (#51), le cache d'un transcodage inachevé (#52), le
retrait du grisé (#53), **le déplacement dans un morceau transcodé (#54)**, le
429 (#89), le profil *Automatique* (#91) et la reprise après une coupure (#93)
sont faits. Les décisions avaient été **arrêtées avec l'utilisateur le 11/09**,
après l'avis d'un agent extérieur.

**Les règles du déplacement sont dans `docs/deplacement-dans-un-transcodage.md`**
— R1 à R30, citées par le code et les tests ; celles du profil *Automatique* dans
`docs/qualite-automatique.md` (Q1 à Q9). Y retourner avant d'y toucher : R16 (la
reprise d'une position sauvegardée) est une règle pour plus tard, aucune reprise
n'existant encore. Ce que la note ne couvre pas, ou n'éprouve pas, est listé à sa
fin : le cache des segments, l'annulation d'un saut en attente quand le lecteur
est relâché, un 429 sur la piste suivante pendant son préchargement.

**Côté serveur, l'effet de bord est réglé :** un transcodage abandonné par un
saut n'était jamais mis en cache — `InstaZDLL/waveflow-server#185`, **fermée le
11/09** par la PR serveur #189, déjà dans la 2.0.0-beta.1. Le serveur finit
désormais de remplir le cache en arrière-plan après un saut.

Le profil *Automatique* suit le caractère **facturé ou non** du réseau, pas le
Wi-Fi contre le cellulaire : l'Ethernet suit le Wi-Fi, un Wi-Fi déclaré payant
suit le mobile. Pas de profil « itinérance » pour l'instant.

### L'en-tête du lecteur

**L'en-tête du lecteur est plein**, et le restera : quatre boutons — réduire,
vitesse, veille, file — et la colonne du titre déjà serrée sur un écran étroit.

La #50 y échappe sans menu de débordement : le bouton A-B vit **entre les deux
durées**, sous la barre de progression, parce que A et B sont des positions et
se posent en regardant celle qui défile. Le réflexe à garder : avant de pousser
un cinquième bouton dans l'en-tête, chercher si le réglage n'a pas une place
plus juste ailleurs.

## Quatre pièges de méthode, payés sur les #48 et #50

Ils ne sont pas dans le code : ils sont dans la façon de le vérifier.

### L'assertion que le défaut satisfait lui-même

Pour prouver qu'une boucle A-B ne travaille plus en pause, le test naturel est
« en pause, aucun rembobinage ». Il passe **avec** le défaut : une position à
l'arrêt reste sous B, et une surveillance qui tourne à vide ne rembobine jamais
non plus. Le symptôme réel était le réveil, pas le geste.

Avant d'écrire une assertion, se demander si le code fautif la satisferait. Si
oui, observer ce que le défaut **coûte** plutôt que ce qu'il **fait** : le faux
`positionMs` de `AbLoopRunnerTest` compte ses appels, et une minute de pause doit
n'en coûter aucun. Puis lui adjoindre son pendant contre la sur-correction — une
garde qui ne se rouvrirait jamais passerait le premier test. Au retrait, ces
deux tests tombent, et eux seuls.

### Le faux doit se comporter comme le vrai

Le faux `seekTo` de `AbLoopRunnerTest` notait le rembobinage **sans déplacer la
position**. La surveillance retrouvait donc la lecture au-delà de B à chaque
réveil et rembobinait sans fin ; trois tests comptaient des tours que le vrai
lecteur ne fait pas. Même famille que le bornage de `FakePreferencesStore`,
relevé en revue sur la #48 : un faux plus permissif — ou plus inerte — que
l'original rend verts des tests qui décrivent une application qui n'existe pas.

### Une assertion « rien n'est levé » ne supporte qu'un seul appel

Deux appels à la suite, et le premier lève pour les deux : le second n'est
jamais éprouvé, et sa protection peut disparaître sans que rien ne tombe.
Rencontré en couvrant `setTheme` et `setPlaybackSpeed` du même filet. Sixième
forme de test creux du dépôt.

### Un script qui applique puis défait un retrait

Deux fois il a abîmé l'arbre, de deux façons :

1. **Un motif de remplacement vide** : `str.replace("", ligne, 1)` réinsère en
   **tête de fichier**, silencieusement. Toujours remplacer par un marqueur non
   vide (`// RETRAIT`).
2. **Un motif de restauration trop générique** : rendre `courant` là où il
   apparaît vingt fois écrase la première occurrence venue. Le motif du retour
   doit être aussi unique que celui de l'aller.

Le contrôle qui les a rattrapés : après une campagne, relancer Gradle et
vérifier qu'il annonce tout **`UP-TO-DATE`**. S'il recompile, un fichier n'est
pas revenu à l'identique.

## Acceptés le 11/09, pour après le lot 4

1. **La recherche vocale Android Auto — acceptée.** « Joue tel album » ne
   fonctionne pas : le lint `MissingIntentFilterForMediaSearch` est
   **rétrogradé en `warning`** dans `app/lint.xml`, avec sa justification.
   Déclarer `MEDIA_PLAY_FROM_SEARCH` sans servir la recherche ouvrirait une porte
   sur une pièce vide. La première version cherche dans la **bibliothèque
   locale** — l'arbre de la #36 ne contient qu'elle, le catalogue serveur en a été
   écarté à dessein — sur le moteur de recherche existant plutôt qu'une seconde
   implémentation : titre, artiste, album, puis le meilleur résultat. D'après la
   documentation de Media3, **à vérifier** : la demande arrive par
   `onAddMediaItems`, avec `requestMetadata.searchQuery` et sans `mediaId`, là où
   `BrowseCallback.addMediaItems` ne résout aujourd'hui que par identifiant.
2. **Issue #32 — publication sur F-Droid — acceptée, implémentée plus tard.** Le
   terrain est favorable : GPLv3, aucune dépendance propriétaire (ni Play
   Services ni Firebase), pas de `signingConfig` release — F-Droid construit et
   signe lui-même. Restent les métadonnées `fdroiddata` et la reproductibilité du
   build. Rien n'a encore été répondu sur l'issue.

L'arbre Android Auto a été vu sur le DHU les 25 et 26/12 (séance 2 de #61),
jamais encore dans une vraie voiture.

## Un compromis qui traîne, à solder quand l'occasion viendra

Le catalogue serveur est un **sous-onglet** de la bibliothèque, à côté de
Titres/Albums/Artistes/Playlists. Ce n'est pas le filtre de source décidé le
30/08 — « Serveur » est une *source*, pas un *regard*. Le réunir suppose de
réconcilier deux façons de charger : le local est en mémoire, le distant se
pagine sur le réseau. Le retirer de la barre sans cela l'aurait rendu
**inatteignable**, les réglages menant au compte et non au catalogue.

## Conventions en vigueur

- **Rien ne se commit sur `main`** : branche + revue CodeRabbit (sur une MR
  GitLab, voir « Le mode orchestration ») + PR. *(Ce document fait exception, à
  la demande explicite de l'utilisateur.)*
- **La fusion demande l'approbation de l'utilisateur.** Le ruleset de `main`
  porte `require_extra_approval_for_unattributed_changes` : l'approbation de
  CodeRabbit ne suffit pas, `gh pr merge` répond « the base branch policy
  prohibits the merge », et **il n'y a pas à passer outre avec `--admin`**.
- **Tout test de régression se valide par retrait** : on enlève le correctif et
  on vérifie que le bon test — et lui seul — tombe, avec `--rerun-tasks`. Un test
  qui passe des deux côtés est un test creux, et il y en a sept formes connues.
  *Sur une machine à court de mémoire, `--rerun-tasks` fait tomber le build ;
  un retrait modifie de toute façon une source, ce qui invalide déjà la tâche de
  test. Le drapeau ne protège que du cas où rien n'a changé.*
- `./gradlew ktlintFormat` **avant chaque commit**.
- **Français** pour l'interface, les messages de commit, la KDoc, les
  commentaires et les noms de tests (`build-and-test.yml` excepté).
- **Toujours rebaser sur `main` avant d'ouvrir la PR.** La CI construit la
  branche, *pas le résultat de fusion* : deux branches vertes chacune de leur
  côté peuvent fusionner en un `main` qui ne compile pas. C'est arrivé le 18/08
  avec media3 1.5.1 → 1.11.0. Après une fusion suivie d'un Dependabot, relancer
  `ktlintCheck detekt testDebugUnitTest` sur `main`.
- **Ce que le client attend du serveur s'ouvre en issue sur `waveflow-server`**,
  directement — autorisé par l'utilisateur le 11/09. Une issue par demande,
  **vérifiée dans le code de `main`** du serveur, après recherche de doublons,
  en anglais et selon les conventions de ce dépôt-là. Ni commit ni PR côté
  serveur.

## Sources d'inspiration

Deux lecteurs désignés par l'utilisateur, à lire pour s'inspirer — leurs choix
se reprennent avec leur raison, pas sans.

- **Resonus** — `E:\Workspace\resonus`, React Native (Expo, `expo-audio`), GPLv3.
  Pour le **transcodage** : se déplacer dans un flux transcodé
  (`src/store/player.ts`, bloc « Seek in transcoded streams »), la qualité par
  réseau (`src/app/settings/playback.tsx`). Ses commentaires citent les tickets
  qui ont motivé chaque choix.
- **CrystalMusic** — `E:\Workspace\CrystalMusic`, Compose, **local seulement**
  sur `MediaPlayer`, Apache-2.0. Pour l'**interface** : Material 3 Expressive,
  formes de pochette, curseur ondulé, et une notification qui porte les paroles
  en direct (`core/Utils.kt`) — utile au lot 5.
