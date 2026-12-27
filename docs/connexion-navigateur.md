# Se connecter par le navigateur

Règles numérotées, validées avant le code : chacune dit ce qu'on doit observer,
pour pouvoir s'éprouver par un test. Le code et les tests les citent par leur
numéro. Une règle qui change se change ici d'abord.

Lot 32. Un serveur réglé pour n'accepter que son fournisseur d'identité (OIDC :
Authentik, Keycloak…) refuse tout mot de passe. Un compte créé par ce
fournisseur n'a pas non plus de mot de passe connu. Par le seul mot de passe,
ces comptes n'entraient pas dans l'application.

La voie est celle du Desktop : ouvrir la page `/authorize` **du serveur
WaveFlow** dans le navigateur, revenir avec un code à usage unique, et
l'échanger contre une session. L'application ne parle jamais au fournisseur
d'identité et ne voit jamais ses jetons.

Lot 33 : D8 et D9, vérifier l'émetteur du retour ([RFC 9207][rfc9207]).

Lu au commit `5478fec8` de waveflow-server (« serveur » plus bas), `7ad73f29`
de WaveFlow (« Desktop ») et `318f9a3a` de ce dépôt. Pour `iss`, lu au commit
`da36e0ba` de waveflow-server (InstaZDLL/waveflow-server#597, pas encore
fusionnée le 27/12), section « The issuer of the response » de
`docs/guides/api-v2-guide.md`.

## Ce que le serveur offre

| Point | Fait | Où |
|---|---|---|
| Découverte | `GET /api/v2/web/auth/methods` répond `{password, autostart, oidc: {name, available_here} \| null}`, sans session ni en-tête `Origin`. Depuis la v2.4.0. Un serveur plus ancien répond `404` et n'a pas d'OIDC. | serveur `src/api/oidc.rs:108-130`, `tests/oidc/sign_in.rs:334-350` ; `404` : `src/http/webui/mod.rs:37` |
| Page de consentement | `/authorize` lit `client_id`, `redirect_uri`, `code_challenge`, `code_challenge_method`, `state`, `device_name`. Sans session, elle passe par `/login` et revient. Il faut toujours toucher « Autoriser ». | serveur `webapp/src/pages/root/authorize-page.tsx`, `webapp/src/app/routes/root.tsx:74-101` |
| Émission du code | `POST /api/v2/oauth/authorize`, appelé par cette page, jamais par l'application. | serveur `src/api/oauth.rs:37-82` |
| Échange | `POST /api/v2/oauth/token` avec `{code, code_verifier, client_id, redirect_uri}`, en JSON, sans authentification. Rend le même `AuthTokens` que le mot de passe. | serveur `src/api/oauth.rs:84-122` |
| Existence | `/authorize` et l'échange existent depuis la v2.0.0. | `git grep` sur les étiquettes |
| `client_id` | Texte libre, non vide. Il n'y a pas de registre des clients. Il s'affiche sur la page. | serveur `src/services/credentials.rs:90-96` |
| Redirection | Boucle locale en `http`, tout `https`, ou un schéma privé qui contient un point. `waveflow:` serait refusé ; `app.waveflow:` est accepté. | serveur `src/auth/oauth/mod.rs:31-47`, `webapp/src/api/oauth.ts:29-48` |
| Comparaison | `redirect_uri` est comparé **caractère par caractère** à l'échange. | serveur `src/api/oauth.rs:99-105` |
| PKCE | S256 seul, défi de 43 caractères, vérificateur de 43 à 128. | serveur `src/auth/oauth/mod.rs:51-88` |
| Nom d'appareil | 1 à 120 **octets**. | serveur `src/services/credentials.rs:94` |
| Durées | Le code vit 10 minutes. Le détour chez le fournisseur en a 10 autres. | serveur `src/auth/oauth/mod.rs:15`, `src/auth/oidc/attempt.rs:14` |
| Usage unique | Le code est dépensé **à la première présentation**, même ratée. | serveur `src/storage/database/sessions.rs:262-278` |
| Erreurs de l'échange | Un seul `401` pour tout code refusé, quelle que soit la cause, ou un `503`. Un corps mal formé est refusé avant, par un autre `4xx`. | serveur `src/api/oauth.rs:92-121` |
| Retour | `?code&state` après accord, `?error=access_denied&state` après « Annuler ». | serveur `src/auth/oauth/mod.rs:93-106`, `authorize-page.tsx` (`deny`) |
| Émetteur | Avec waveflow-server#597, le retour porte aussi `iss`, après accord comme après refus : l'origine où se trouve le navigateur, `schéma://hôte[:port]`, sans chemin. `methods` l'annonce par `authorization_response_iss_parameter_supported: true`. Un serveur antérieur n'envoie ni l'un ni l'autre. | serveur `docs/guides/api-v2-guide.md`, `src/api/web_session/mod.rs` (`response_issuer`) |
| Échec chez le fournisseur | Il **ne revient pas** à l'application : la page du serveur l'affiche et y reste. | serveur `webapp/src/pages/root/oidc-page.tsx:57-74` |
| Mode fournisseur seul | `POST /api/v2/auth/login` répond `403 password_sign_in_disabled` avant de lire le compte. Chaque démarrage du serveur révoque les sessions que le fournisseur n'a pas ouvertes. | serveur `src/api/auth.rs:39-43`, `src/api/error.rs:219-223`, RFC-031 décision 7 |
| Adresse publique | Quand `WAVEFLOW_PUBLIC_URL` est réglé, la page ne connecte personne depuis une autre adresse, **ni par le fournisseur ni par mot de passe** : elle le dit et ne revient pas. Avec un fournisseur, ce réglage est obligatoire, et en `https` hors boucle locale. `available_here` n'en dit rien : il n'est faux que dans le panneau de Home Assistant. | serveur `src/api/web_session/mod.rs:163-187`, `src/api/auth.rs:128`, `src/api/oidc.rs:124-127`, `src/config/oidc/mod.rs:158` |

Le Desktop suit ce protocole avec `client_id=waveflow-desktop`, une redirection
sur la boucle locale, et n'essaie jamais deux fois un code (Desktop
`src-tauri/crates/app/src/remote/auth.rs`). Il ne propose que le navigateur,
jamais le mot de passe.

### Ce qui manque côté serveur

**M1 — La réponse d'un serveur antérieur à waveflow-server#597 ne dit pas qui
l'a émise.** Le retour n'y porte que `code` et `state`. La
[RFC 9700, § 4.4][rfc9700] demande à tout client de plusieurs serveurs de savoir
les distinguer. Le moyen qui convient est le paramètre `iss` de la
[RFC 9207][rfc9207] ; une redirection par serveur n'y suffit pas ici, faute de
registre des clients. Les serveurs qui rendent `iss` sont vérifiés (D8). Pour les
autres, il ne reste que B3.

**M2 — La page de consentement ne nomme pas le compte.** Avec une session déjà
ouverte dans le navigateur, elle propose d'autoriser sans dire pour qui.
Sur un téléphone, l'utilisateur ne le découvre qu'une fois revenu dans
l'application.

**M3 — `methods` ne donne pas l'adresse publique.** L'application ne peut pas
savoir d'avance que l'adresse saisie, locale par exemple, sera refusée par la
page. C'est le cas courant chez soi. En attendant : C7.

Aucun des trois n'empêche ce lot.

## Découvrir le mode du serveur

**A1 — L'adresse d'abord.** L'écran demande l'adresse, puis « Continuer ». Ce
geste, et lui seul, interroge `methods` : rien ne part pendant la frappe. Le
mot de passe n'est demandé qu'ensuite. Ainsi, personne ne tape dans
l'application le mot de passe de son fournisseur d'identité, que le serveur
n'accepterait pas. Une session déjà ouverte ne voit rien de tout cela. Fermée,
par l'utilisateur ou par le serveur, elle ramène à cette étape, le champ vide
comme l'était le formulaire.

**A2 — Ce que l'écran montre ensuite :**

| Réponse | Mot de passe | Navigateur |
|---|---|---|
| `password: true`, `oidc: null` | oui | non |
| `password: true`, fournisseur offert | oui | oui, « Se connecter avec *nom* » |
| `password: false`, fournisseur offert | **non** | oui, seul |
| `404` : serveur antérieur à la v2.4.0 | oui | non |
| `password: false`, sans fournisseur utilisable (`oidc: null` ou `available_here: false`) | non | non ; « Ce serveur n'accepte pas de connexion depuis cette adresse. » |
| `200` illisible, `401`, `403`, `429`, autre `4xx` ou `5xx` | oui | oui, « Se connecter par le navigateur » |

`password: true` avec `available_here: false` se traite comme `oidc: null`.
`autostart` ne change rien à l'écran de l'application.

**A3 — Un serveur injoignable ou une redirection laissent à l'étape de
l'adresse**, avec les messages d'aujourd'hui. L'appel ne suit aucune
redirection : le passage de `http` à `https` se propose comme au lot 16, avant
d'ouvrir le navigateur.

**A4 — Changer l'adresse oublie la réponse.** L'étape revient à « Continuer »
et une réponse arrivée pour l'ancienne adresse est ignorée.

**A5 — Le nom du fournisseur est un texte du serveur.** Il s'affiche en texte
simple, sans caractère de contrôle ni saut de ligne, coupé à 40 caractères.
Vide, il devient « votre fournisseur d'identité ».

**A6 — Le `403` reste un filet.** Si le mode a changé entre-temps, un
`403 password_sign_in_disabled` au mot de passe vide ce champ, le retire et
montre le seul navigateur, avec le message de F1. Sans nom connu, celui d'A5.

## Ouvrir le navigateur

**B1 — Le navigateur du système, jamais une WebView.** La
[RFC 8252, § 8.12][rfc8252] l'interdit : l'application pourrait y lire le mot
de passe. Aucune `WebView` dans l'application.

**B2 — Un Custom Tab, avec repli sur le navigateur entier.** Par
`androidx.browser` (1.10.0, licence Apache 2.0, 289 Ko), l'onglet s'ouvre
par-dessus l'application, avec les sessions et les mots de passe enregistrés du
navigateur, et Android garde l'application au premier plan pendant ce temps
([documentation][customtabs]). C'est moins de risques d'être tuée, pas aucun :
C3 reste utile. L'onglet vise le navigateur par défaut, nommé : une autre
application qui ouvre les liens de cette adresse ne s'y substitue pas. Si ce
navigateur n'a pas les Custom Tabs, la même intention part sans nom, et Android
la donne d'ordinaire au navigateur. Une application que l'utilisateur a
autorisée à ouvrir les liens de ce serveur peut alors la recevoir à sa place :
elle n'y trouve que le `state` et le défi, ni code, ni vérificateur. Reconnaître
soi-même un navigateur demanderait de voir tous ceux de l'appareil, et
laisserait sans issue celui qu'on ne reconnaît pas : ce repli reste donc tel
quel.

Deux voies sont écartées : une simple intention `ACTION_VIEW`, qui fait passer
l'application en arrière-plan, où elle peut être tuée ; et un Auth Tab, qui rend
l'adresse de retour sans passer par le schéma privé
([documentation][authtab]), mais demande Chrome 137 ou plus et garderait le
chemin décrit ici comme repli. Il est à reprendre ensuite.

**B3 — L'adresse est annoncée avant d'ouvrir.** Sous le bouton : « Votre
navigateur s'ouvrira sur *hôte*. Vérifiez cette adresse avant d'autoriser. »
*hôte* comprend le port s'il n'est pas celui par défaut. Face à un serveur qui
ne nomme pas son émetteur (M1), c'est la seule vérification. Un nom accentué
s'affiche sous la forme où il part (`xn--…`).

**B4 — L'adresse ouverte** est `<serveur>/authorize`, construite comme celles
des appels (préfixe de chemin conservé, tout encodé), avec :
- `client_id=waveflow-android` ;
- `redirect_uri=app.waveflow:/connexion` ;
- `code_challenge`, `code_challenge_method=S256`, `state` ;
- `device_name` : le modèle du téléphone, coupé à 120 octets sans casser un
  caractère, « Android » s'il est vide.

Une adresse qui porte un identifiant (`https://nom:secret@hôte`), une requête ou
un fragment ne sert pas au navigateur : le secret irait sur le disque et dans
son historique, les paramètres se mêleraient à ceux-ci. L'écran le dit au lieu
de l'ouvrir. L'adresse n'est pas corrigée en silence, ce qui changerait la clé
du compte (G1). La voie du mot de passe ne change pas.

**B5 — La demande est écrite sur le disque avant l'ouverture.** Si l'écriture
échoue, le navigateur ne s'ouvre pas ; une demande qui attendait déjà attend
encore. Si aucun navigateur ne s'ouvre, la demande est effacée. Pendant cette
écriture, que rien n'interrompt, les choix d'A2 laissent place à « Ouverture du
navigateur… » : ni l'adresse, ni le mot de passe, ni une autre demande ne
passent. Pendant l'attente (C7), l'écran ne change pas : un second « Rouvrir »
est ignoré, « Annuler » passe.

**B6 — La page attend l'écran.** Elle ne s'ouvre qu'activité reprise : depuis
l'arrière-plan, Android peut refuser l'ouverture sans le dire. Prête avant, elle
est gardée, une rotation comprise, et s'ouvre une seule fois au retour. Elle ne
s'ouvre plus si sa demande a été annulée, remplacée ou a expiré.

## La demande en cours

**C1 — Deux secrets indépendants, tirés pour chaque demande** par
`SecureRandom` : le vérificateur et le `state`, 32 octets chacun, en base64url
sans remplissage (43 caractères). C'est la recommandation de la
[RFC 7636, § 4.1][rfc7636]. Le défi est `base64url(sha256(vérificateur))`,
éprouvé sur l'exemple de son annexe B.

**C2 — Une demande porte** l'adresse du serveur, le vérificateur, le `state`,
l'heure de sa création, et la réponse d'A2 (mot de passe offert ou non, nom du
fournisseur, émetteur annoncé ou non). Cette réponse permet de retrouver les bons
choix après un échec, et de juger l'émetteur (D8), même si le processus est mort
entre-temps. Une demande écrite avant le lot 33 ne dit rien de l'émetteur : elle
se relit, et vaut « non annoncé ». La redirection et le `client_id` sont des
constantes.

**C3 — Elle survit à la mort du processus.** Pendant
que l'on cherche un second facteur dans une autre application, Android peut
tuer la nôtre. Gardée en mémoire seulement, la demande serait perdue et la
connexion à refaire. Elle va dans le fichier `session_serveur`, déjà exclu des
sauvegardes et des transferts. Le vérificateur y est en clair, comme l'est déjà
le jeton de rafraîchissement, qui vaut bien davantage.

**C4 — Une seule demande à la fois.** Une nouvelle remplace l'ancienne.

**C5 — Elle vaut 30 minutes** : de quoi couvrir les 10 minutes chez le
fournisseur, les 10 du code, et une hésitation. Passé ce délai, ou si l'horloge
a reculé avant sa création, elle ne vaut plus rien. L'échéance se vérifie au
retour du navigateur, et chaque fois que l'application revient au premier plan,
démarrage compris : la demande expirée est alors effacée, et l'écran le dit. Sa
seule relecture du disque ne l'efface pas : un retour qui relance l'application
trouverait sinon « aucune demande », et l'onglet resterait ouvert sans rien dire.

**C6 — Ouvrir une session l'efface**, quelle que soit la voie, dans la même
écriture que la session.

**C7 — Pendant l'attente**, l'écran montre « En attente du navigateur », l'hôte,
« Rouvrir la page » et « Annuler ». Il le montre encore après une rotation ou un
redémarrage. L'adresse ne s'y change pas : il faut annuler. « Rouvrir » ouvre
la même demande, ou une nouvelle s'il lui reste moins de 20 minutes ; deux appuis
rapides peuvent ouvrir la même page deux fois, sans autre effet. L'écran
ajoute : « Si la page refuse cette adresse, annulez et saisissez l'adresse
publique du serveur. » Fermer le navigateur sans répondre ne se détecte pas :
l'attente reste, avec ces deux issues.

**C8 — Un retrait qui échoue sur le disque n'est jamais tenu pour fait.** Si
« Annuler » ne peut pas effacer la demande, l'écran le dit et reste en attente.
Si le retour ne peut pas la retirer, il n'y a **pas d'échange**. Un seul message
pour les deux : « L'appareil n'a pas pu enregistrer ce changement. Annulez, puis
recommencez. »

## Le retour

Le schéma n'est pas un canal sûr. N'importe quelle application peut déclarer
`app.waveflow` ([RFC 8252, § 8.1][rfc8252]), et n'importe quelle page ou
application peut nous envoyer une adresse forgée. Une autre application qui
intercepte le code ne peut rien en faire sans le vérificateur : elle nous
prive de la connexion, elle ne l'obtient pas.

Une application malveillante peut aussi lancer **sa propre** demande sous notre
nom, avec son propre vérificateur : le serveur n'a pas de registre des clients.
Seul le refus de l'utilisateur sur la page de consentement l'arrête
([RFC 8252, § 8.6][rfc8252]). Rien, dans l'application, ne peut l'empêcher. Il ne
faut donc autoriser que ce que l'on vient de demander.

**D1 — Une activité à part reçoit le retour**, exportée, sans interface, avec un
seul filtre : `VIEW`, `DEFAULT`, `BROWSABLE`, schéma `app.waveflow`.
`MainActivity` ne le reçoit pas : lancée en mode standard, elle s'ouvrirait une
seconde fois au-dessus de l'onglet. L'activité de retour transmet l'adresse au
dépôt de la session **en mémoire** et attend son verdict sur le `state`.
- **Bon `state`** : elle relance `MainActivity` avec `NEW_TASK`, `CLEAR_TOP` et
  `SINGLE_TOP`, ce qui ferme l'onglet, puis se termine. Elle n'attend pas la fin
  de l'échange. L'intention remise ne contient **ni l'adresse, ni le code**.
- **Tout le reste** : elle se termine sans rien lancer. Sinon, un retour forgé
  fermerait l'onglet où l'on est en train de s'authentifier.

Elle ne reste pas dans les applications récentes, où l'adresse survivrait, et
n'a pas l'affinité de tâche de l'application : à froid, elle deviendrait sinon la
racine de sa tâche, et l'application entière disparaîtrait des récentes. Une
rotation ne la recrée pas : le verdict attendu serait perdu.

**D2 — Le schéma suit la [RFC 8252, § 7.1][rfc8252]** : un nom de domaine
inversé et une seule barre oblique. Comme un filtre sans hôte ne peut pas
restreindre le chemin ([documentation][data]), c'est le code qui exige
exactement `app.waveflow:/connexion`, sans hôte ni fragment.

**D3 — Une adresse douteuse est refusée sans rien toucher.** Sont refusés :
- plus de 2 048 caractères, avant toute analyse ;
- une adresse opaque (`app.waveflow:connexion`), sur laquelle la lecture des
  paramètres d'Android lève une exception ;
- `code`, `state` ou `error` présent deux fois ;
- `code` et `error` ensemble, ou aucun des deux ;
- un `code` vide ou de plus de 512 caractères.

Les paramètres inconnus sont ignorés, ainsi que les compléments de l'intention.
Un `iss` refusé ne relève pas de cette règle, mais de D8 : avec le bon `state`,
il termine la demande, même si `code` ou `error` sont mal formés.

**D4 — Seul le bon `state` agit, une seule fois.** Comparer le `state`, puis
retirer la demande du disque, se fait en **une seule opération**, sous le verrou
de la session. Entre deux retours simultanés, un seul trouve la demande. Un
faux magasin qui suspend pendant le retrait rend ce cas éprouvable : sans le
verrou, le second retour la trouve encore.

**D5 — Ce qui arrive selon le cas :**

| Retour | Effet | Ce que voit l'utilisateur |
|---|---|---|
| aucune demande en cours | ignoré | rien ne s'ouvre |
| `state` absent ou étranger, **même avec `error`** | ignoré, la demande **reste** | l'attente continue |
| second retour de la même demande | ignoré | la connexion ou l'échec du premier |
| retour après « Annuler » | ignoré | rien ne s'ouvre ; l'application montre les choix d'A2 |
| retour d'un ancien serveur, après une nouvelle demande | ignoré (`state` étranger) | l'attente du nouveau |
| bon `state`, demande expirée | effacée, pas d'échange | « La demande a expiré. » |
| bon `state`, émetteur refusé (D8), avec `code` comme avec `error` | effacée, pas d'échange | le message de D9 |
| `error=access_denied` | demande effacée | « Connexion annulée dans le navigateur. » |
| autre `error` | demande effacée | « La connexion n'a pas abouti. » |
| `code` | demande effacée, puis échange | « Connexion… » |

Les lignes se lisent de haut en bas : la première qui convient l'emporte. Un
`state` étranger n'annule pas la demande : sinon, n'importe quelle page
pourrait empêcher de se connecter. Le texte d'`error` n'est jamais affiché.

**D6 — Au démarrage à froid**, le retour attend que la session et la demande
soient relues du disque. À froid comme à chaud, un bon retour mène à la vue
Serveur, où que l'on ait été, le lecteur plein écran et les feuilles ouvertes se
fermant : l'intention remise à `MainActivity` porte un
simple marqueur pour cela. Une autre application qui l'enverrait n'obtiendrait
que l'ouverture de cette vue.

**D7 — Une session déjà ouverte n'est jamais remplacée.** Un retour qui la
trouve efface la demande, n'échange rien, et ne ferme rien. Pour changer de
compte, on se déconnecte d'abord, comme aujourd'hui. **La connexion par mot de
passe suit la même règle** : partie pendant un échange, elle écraserait la
session qu'il vient d'ouvrir. L'écran dit alors « Une session est déjà ouverte.
Déconnectez-vous d'abord. » Dans les deux voies, la vérification et l'appel se
font sous le même verrou.

**D8 — L'émetteur se vérifie avant `code` et `error`** ([RFC 9207][rfc9207]), et
donc avant tout envoi au serveur :

| `iss` dans le retour | Serveur qui l'avait annoncé | Serveur qui n'a rien annoncé |
|---|---|---|
| absent | refusé | accepté |
| une fois, de l'origine ouverte | accepté | accepté |
| une fois, d'une autre origine | refusé | refusé |
| une fois, illisible ou vide | refusé | refusé |
| répété, même à valeurs égales | refusé | refusé |

- **L'origine ouverte** est celle de l'adresse de la demande, donnée au
  navigateur (B4). On compare le schéma, l'hôte et le port **après analyse**,
  jamais les textes : la casse, le port par défaut, l'écriture d'une IPv6 et
  celle d'un nom accentué ne comptent pas. Le chemin de l'adresse saisie non plus.
- **Illisible** : tout ce qui n'est pas exactement `http(s)://hôte[:port]`. Un
  chemin, une barre finale, une requête, un fragment, un identifiant, un blanc, un
  port vide ou un caractère encodé suffisent ; le serveur n'en envoie jamais.
- **L'annonce** est lue par « Continuer » (A1), avant d'ouvrir la page, et gardée
  avec la demande (C2). Si `methods` n'a rien dit de lisible (dernière ligne
  d'A2), rien n'est annoncé ; un `iss` présent se vérifie quand même.
- **Le `state` passe d'abord.** Un retour sans le bon `state` ne lance rien et
  laisse la demande en attente, quel que soit son `iss` (D3, D4).
- **Un refus termine la demande** : le vérificateur est effacé avec elle, le code
  n'est ni gardé ni envoyé. Si le disque refuse, C8 s'applique.

**D9 — Le message du refus** nomme l'hôte attendu, jamais celui reçu, qui est un
texte venu du dehors : « Rien ne confirme que la réponse vient de *hôte*.
Connexion arrêtée. » S'y ajoute, selon l'adresse de la demande :
- en `http` : « Si ce serveur est en https, touchez « Changer d'adresse » et
  saisissez-la avec https://. » C'est le cas honnête d'un navigateur passé seul en `https`, par son
  propre réglage ou par un relais qui ne redirige que les pages ;
- en `https` : « Touchez « Changer d'adresse », vérifiez-la, puis recommencez. »

Ce geste, suivi de « Continuer », relit aussi ce que le serveur annonce ;
toucher de nouveau le bouton du navigateur garderait l'annonce précédente (C2).

L'application n'adopte ni ne propose jamais l'adresse nommée par le retour.
Quand le serveur redirige l'appel de « Continuer », A3 a déjà proposé `https`
avant d'ouvrir le navigateur.

## L'échange

**E1 — Un seul envoi, à l'adresse de la demande.** L'appel part vers le serveur
gardé dans la demande, jamais vers une adresse venue du retour ou du champ
affiché. Il ne suit **aucune redirection**, ne se rejoue pas (ni par nous, ni
par OkHttp : une variante sans jeton de `ServerHttp.postUneFois`), et garde le
plafond de 30 secondes. Une réponse perdue se
recommence par une nouvelle demande, puisque le code est dépensé.

**E2 — Rien ne se journalise** : ni le code, ni le vérificateur, ni le
`state`, ni l'`iss` reçu, ni l'adresse ouverte, ni celle du retour, ni
l'intention, ni le corps de l'échange, **ni les jetons reçus**. Le `toString()` de la demande, du retour,
d'`AuthTokens` et de `ServerSession.Connected` les masque. Une réponse illisible
ne recopie ni le message de l'analyseur JSON, qui peut citer le corps, donc un
jeton, ni sa cause. Le corps d'un refus de l'échange ne sort pas non plus : un
relais pourrait y répéter la requête. Une panne du réseau ne garde que le nom de
sa cause : devant une réponse mal découpée, OkHttp cite ce qu'il a lu, en clair
ou en hexadécimal. Le rafraîchissement suit ces trois règles : son jeton vaut
plus que le code. Des tests passent une connexion réussie, une refusée, un `200`
tronqué et des réponses mal découpées, et cherchent ces valeurs dans le journal
ou dans les exceptions.

**E3 — Le HTTP en clair suit les règles actuelles** : HTTPS par défaut,
`http://` si l'utilisateur l'écrit. Quelqu'un qui écoute ce réseau y lirait les
jetons, comme il lit aujourd'hui le mot de passe. Aucune restriction nouvelle.

**E4 — L'échange ne dépend pas de l'écran** : il tourne dans la portée de
l'application. Une rotation ou un écran quitté ne le coupe pas. Une fois parti,
il ne s'annule plus : « Annuler » a disparu.

**E5 — Le dépôt tient l'état de l'échange** : en cours, ou dernier échec, gardé
jusqu'au geste suivant (recommencer, changer d'adresse, entrer par mot de
passe). Un échec qui arrive après l'ouverture d'une autre session se tait.
Quitter l'écran et y revenir montre « Connexion… », pas un formulaire
vierge. **Tout échec devient un état**, une panne du disque comprise : une
exception perdue dans la portée de l'application la ferait tomber.

**E6 — Si le processus meurt pendant l'échange**, la demande est déjà effacée et
le code dépensé. L'application redémarre sur l'étape de l'adresse, sans
message : il faut recommencer.

### Les messages

**F1 — Au mot de passe :**
- `401` : « Identifiant ou mot de passe refusé. » Si un fournisseur est
  offert, s'y ajoute : « Si votre compte vient de *nom*, connectez-vous avec le
  bouton correspondant. »
- `403 password_sign_in_disabled` : « Ce serveur n'accepte pas de mot de
  passe. Connectez-vous avec *nom*. »
- tout autre `403` : « L'accès au serveur est refusé, peut-être par un relais
  placé devant lui. » Le serveur n'en rend pas d'autre à cet appel.

**F2 — À l'échange :**
- `401`, `403`, autre `4xx`, `5xx` : « Le serveur n'a pas accepté cette
  connexion. Recommencez. » Jamais « mot de passe refusé » ;
- injoignable, redirection, réponse illisible, session non enregistrée : les
  mêmes messages qu'au mot de passe.

Après tout échec, l'écran revient aux choix d'A2 pour la même adresse. Il
suffit de toucher le bouton pour recommencer.

**F3 — Le `403` ne change de sens que pour la connexion.** Le refus garde son
code HTTP et le `code` du serveur ; ailleurs (catalogue, synchronisation,
rafraîchissement), un `403` se traite comme aujourd'hui.

## La session obtenue

**G1 — La même qu'avec un mot de passe.** La réponse a la même forme. L'adresse
de la demande et le nom rendu par le serveur donnent la même clé de compte :
revenir à son compte par l'autre voie retrouve ses favoris, ses écoutes en
attente et ses playlists. Le stockage, le rafraîchissement, le compte des
ouvertures et la déconnexion ne savent pas quelle voie a servi.

**G2 — La déconnexion ferme la session de l'application, pas celle du
navigateur.** Le navigateur reste connecté au serveur WaveFlow et au
fournisseur : la prochaine connexion peut ne demander qu'un accord. Sur un
appareil partagé, il faut aussi se déconnecter dans le navigateur.

**G3 — Si l'écriture de la session échoue après l'échange**, rien n'est ouvert,
la demande est déjà effacée, et une session inutilisée reste sur le serveur
jusqu'à son échéance ou sa révocation. C'est déjà le cas avec un mot de passe.

## L'accessibilité

**H1** — Chaque étape a un titre marqué comme tel. L'attente, le succès de la
découverte et les erreurs s'annoncent par une région active, sans déplacer le
foyer. **H2** — Les boutons sont des textes complets, d'au moins 48 dp. **H3** —
Tout reste atteignable avec une police doublée, en paysage. **H4** — Le champ du
mot de passe garde son comportement actuel : il ne part jamais dans l'état
sauvegardé.

## Ce qui n'est pas fait

- L'Auth Tab (B2).
- Un retour par lien `https` vérifié : il faudrait un domaine commun, alors que
  chacun héberge son serveur.
- Se déconnecter du fournisseur depuis l'application.
- Lier un compte existant au fournisseur, ou installer un serveur par lui : ces
  gestes restent dans le client web.
- Changer de compte sans se déconnecter.
- Une adresse à préfixe de chemin : les appels fonctionnent, mais le client web
  du serveur attend d'être à la racine. La page `/authorize` peut donc ne pas
  s'y charger. Déduit du code (serveur `webapp/src/main.tsx:28`), non éprouvé.

## Ce qui ne s'éprouve que sur un appareil

Avec un vrai navigateur et un vrai fournisseur d'identité :
- le retour quitte bien le navigateur. La page appelle le serveur **puis**
  navigue vers `app.waveflow:` ; Chromium dit accepter cet enchaînement après
  un geste, mais pas après un long délai ([documentation][chromium]). À essayer
  aussi sous Firefox et Samsung Internet, et avec un serveur lent ;
- l'onglet se ferme et une seule `MainActivity` reste ;
- le détour complet : fournisseur, second facteur dans une autre application,
  puis retour ;
- le processus tué pendant l'attente, l'option « Ne pas conserver les
  activités » ;
- « Annuler », le bouton retour, l'onglet fermé ;
- une adresse locale, que la page refuse ;
- l'émetteur d'un serveur qui porte waveflow-server#597, après accord et après
  « Annuler », et une adresse en `http` que le navigateur passe seul en `https` ;
- le client web du serveur installé comme application : l'intention de repli
  pourrait l'ouvrir à la place du navigateur ;
- TalkBack au retour dans l'application.

[rfc7636]: https://www.rfc-editor.org/rfc/rfc7636#section-4.1
[rfc8252]: https://www.rfc-editor.org/rfc/rfc8252
[rfc9207]: https://www.rfc-editor.org/rfc/rfc9207
[rfc9700]: https://www.rfc-editor.org/rfc/rfc9700#section-4.4
[customtabs]: https://developer.android.com/develop/ui/views/layout/webapps/overview-of-android-custom-tabs
[authtab]: https://developer.chrome.com/docs/android/custom-tabs/guide-auth-tab
[data]: https://developer.android.com/guide/topics/manifest/data-element
[chromium]: https://chromium.googlesource.com/chromium/src/+/main/components/external_intents/README.md
