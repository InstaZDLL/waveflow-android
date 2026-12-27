package app.waveflow.ui.server

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.Login
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.waveflow.data.remote.hoteAnnonce
import app.waveflow.ui.components.PrimaryPill
import app.waveflow.ui.components.SonicPill
import app.waveflow.ui.theme.WaveFlowTheme

/**
 * De quoi se connecter, une étape à la fois : l'adresse, puis ce que ce
 * serveur permet, et l'attente du navigateur s'il en est.
 */
@Composable
internal fun FormulaireDeConnexion(
    state: ServerUiState,
    actions: ActionsDeConnexion,
    modifier: Modifier = Modifier,
) {
    // `rememberSaveable` : une rotation ne doit pas vider un formulaire à
    // moitié rempli. Au-dessus des étapes : la saisie se retrouve en revenant.
    var adresse by rememberSaveable { mutableStateOf("") }
    var identifiant by rememberSaveable { mutableStateOf("") }

    Column(modifier.fillMaxWidth()) {
        Spacer(Modifier.height(12.dp))
        when (val etape = state.etape) {
            EtapeDeConnexion.Adresse -> EtapeDeLAdresse(
                state = state,
                adresse = adresse,
                onAdresse = {
                    adresse = it
                    actions.onChangerDAdresse()
                },
                onContinuer = { actions.onChercher(adresse) },
            )
            is EtapeDeConnexion.Choix -> EtapeDesChoix(
                state = state,
                etape = etape,
                identifiant = identifiant,
                onIdentifiant = { identifiant = it },
                actions = actions,
                onChangerDAdresse = {
                    // Celle de l'étape : après la mort du processus, le champ
                    // ne l'a peut-être jamais eue.
                    adresse = etape.serverUrl
                    actions.onChangerDAdresse()
                },
            )
            is EtapeDeConnexion.Attente -> EtapeDeLAttente(state, etape, actions)
            EtapeDeConnexion.Echange -> {
                Titre("Se connecter à un serveur")
                Spacer(Modifier.height(16.dp))
                EnCours("Connexion…")
            }
        }
    }
}

@Composable
private fun EtapeDeLAdresse(
    state: ServerUiState,
    adresse: String,
    onAdresse: (String) -> Unit,
    onContinuer: () -> Unit,
) {
    Titre("Se connecter à un serveur")
    Spacer(Modifier.height(4.dp))
    Explication("Écoutez la bibliothèque d'un serveur WaveFlow. Celle de l'appareil reste inchangée.")
    Spacer(Modifier.height(20.dp))
    // Actif pendant la recherche : corriger l'adresse l'abandonne (A4).
    OutlinedTextField(
        value = adresse,
        onValueChange = onAdresse,
        label = { Text("Adresse du serveur") },
        placeholder = { Text("musique.exemple.fr") },
        supportingText = { Text("Sans schéma, l'adresse est jointe en HTTPS.") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Uri,
            imeAction = ImeAction.Go,
            autoCorrectEnabled = false,
        ),
        keyboardActions = KeyboardActions(onGo = { onContinuer() }),
        modifier = Modifier.fillMaxWidth(),
    )
    Erreur(state.errorMessage)
    Spacer(Modifier.height(24.dp))
    if (state.rechercheEnCours) {
        EnCours("Recherche du serveur…")
    } else {
        PrimaryPill(text = "Continuer", icon = Icons.AutoMirrored.Rounded.ArrowForward, onClick = onContinuer)
    }
}

@Composable
private fun EtapeDesChoix(
    state: ServerUiState,
    etape: EtapeDeConnexion.Choix,
    identifiant: String,
    onIdentifiant: (String) -> Unit,
    actions: ActionsDeConnexion,
    onChangerDAdresse: () -> Unit,
) {
    val choix = etape.choix
    val hote = hoteAnnonce(etape.serverUrl)
    val occupe = state.isConnecting || state.ouvertureEnCours
    // Hors de l'état sauvegardé, qui survit au processus : un simple
    // `remember`, et non `rememberTextFieldState`, qui le sauvegarderait (H4).
    // Le champ retiré (A6) ou l'étape quittée, il est oublié.
    val motDePasse = remember(choix.motDePasse) { TextFieldState() }

    Titre("Se connecter à un serveur")
    Spacer(Modifier.height(4.dp))
    Text(
        "Serveur : $hote",
        style = MaterialTheme.typography.bodyLarge,
        color = WaveFlowTheme.colors.ink2,
        // L'étape change sans que le foyer bouge : c'est ce qui dit qu'il a répondu (H1).
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
    if (!occupe) {
        Spacer(Modifier.height(8.dp))
        SonicPill(
            text = "Changer d'adresse",
            icon = Icons.Rounded.Edit,
            fullTouchTarget = true,
            onClick = onChangerDAdresse,
        )
    }
    Spacer(Modifier.height(20.dp))

    val valider = {
        if (!occupe) actions.onConnect(etape.serverUrl, identifiant, motDePasse.text.toString())
    }
    if (choix.motDePasse) {
        ChampsDuMotDePasse(
            identifiant = identifiant,
            onIdentifiant = onIdentifiant,
            motDePasse = motDePasse,
            actifs = !occupe,
            onValider = valider,
        )
    }
    if (!choix.motDePasse && !choix.navigateur) {
        Explication("Ce serveur n'accepte pas de connexion depuis cette adresse.")
    }
    Erreur(state.errorMessage)
    if (occupe) {
        // Plus de bouton à toucher deux fois.
        Spacer(Modifier.height(24.dp))
        EnCours(if (state.isConnecting) "Connexion…" else "Ouverture du navigateur…")
        return
    }
    if (choix.motDePasse) {
        Spacer(Modifier.height(24.dp))
        PrimaryPill(text = "Se connecter", icon = Icons.AutoMirrored.Rounded.Login, onClick = valider)
    }
    if (choix.navigateur) {
        Spacer(Modifier.height(24.dp))
        BoutonDuNavigateur(
            texte = choix.fournisseur?.let { "Se connecter avec $it" } ?: "Se connecter par le navigateur",
            seul = !choix.motDePasse,
            onClick = actions.onNavigateur,
        )
        Spacer(Modifier.height(8.dp))
        // L'adresse avant d'ouvrir : c'est à l'utilisateur de reconnaître son serveur (B3).
        Explication("Votre navigateur s'ouvrira sur $hote. Vérifiez cette adresse avant d'autoriser.")
    }
}

/** L'action principale quand elle est [seul]e, sinon la seconde après le mot de passe. */
@Composable
private fun BoutonDuNavigateur(texte: String, seul: Boolean, onClick: () -> Unit) {
    val icone = Icons.AutoMirrored.Rounded.OpenInNew
    // Le nom vient du serveur, et la police peut être doublée : jamais coupé (H2).
    if (seul) {
        PrimaryPill(text = texte, icon = icone, onClick = onClick, maxLines = Int.MAX_VALUE)
    } else {
        SonicPill(text = texte, icon = icone, fullTouchTarget = true, onClick = onClick, maxLines = Int.MAX_VALUE)
    }
}

@Composable
private fun ChampsDuMotDePasse(
    identifiant: String,
    onIdentifiant: (String) -> Unit,
    motDePasse: TextFieldState,
    actifs: Boolean,
    onValider: () -> Unit,
) {
    var visible by rememberSaveable { mutableStateOf(false) }
    OutlinedTextField(
        value = identifiant,
        onValueChange = onIdentifiant,
        label = { Text("Identifiant") },
        singleLine = true,
        enabled = actifs,
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.None,
            imeAction = ImeAction.Next,
            autoCorrectEnabled = false,
        ),
        modifier = Modifier.fillMaxWidth(),
    )
    Spacer(Modifier.height(12.dp))
    // Le champ sécurisé de Compose : masqué, il ne montre aucun caractère, pas
    // même le dernier tapé.
    OutlinedSecureTextField(
        state = motDePasse,
        label = { Text("Mot de passe") },
        enabled = actifs,
        textObfuscationMode = if (visible) TextObfuscationMode.Visible else TextObfuscationMode.Hidden,
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Password,
            imeAction = ImeAction.Done,
        ),
        // « Terminé » doit valider : proposer l'action puis ne rien en faire
        // oblige à revenir chercher le bouton.
        onKeyboardAction = { onValider() },
        trailingIcon = {
            IconButton(onClick = { visible = !visible }) {
                Icon(
                    imageVector = if (visible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                    contentDescription = if (visible) "Masquer le mot de passe" else "Afficher le mot de passe",
                )
            }
        },
        modifier = Modifier.fillMaxWidth(),
    )
}

/** Le navigateur est ouvert. Le fermer sans répondre ne se voit pas d'ici : les deux issues restent offertes (C7). */
@Composable
private fun EtapeDeLAttente(state: ServerUiState, etape: EtapeDeConnexion.Attente, actions: ActionsDeConnexion) {
    Titre("En attente du navigateur", annonce = true)
    Spacer(Modifier.height(4.dp))
    Explication("Terminez la connexion à ${hoteAnnonce(etape.serverUrl)} dans votre navigateur.")
    Spacer(Modifier.height(8.dp))
    Explication("Si la page refuse cette adresse, annulez et saisissez l'adresse publique du serveur.")
    Erreur(state.errorMessage)
    Spacer(Modifier.height(24.dp))
    PrimaryPill(text = "Rouvrir la page", icon = Icons.AutoMirrored.Rounded.OpenInNew, onClick = actions.onRouvrir)
    Spacer(Modifier.height(8.dp))
    SonicPill(text = "Annuler", icon = Icons.Rounded.Close, fullTouchTarget = true, onClick = actions.onAnnuler)
}

/** @param annonce si le lecteur d'écran doit le dire dès qu'il paraît. */
@Composable
private fun Titre(texte: String, annonce: Boolean = false) {
    Text(
        texte,
        style = MaterialTheme.typography.titleLarge,
        color = WaveFlowTheme.colors.ink,
        modifier = Modifier.semantics {
            heading()
            if (annonce) liveRegion = LiveRegionMode.Polite
        },
    )
}

@Composable
private fun Explication(texte: String) {
    Text(texte, style = MaterialTheme.typography.bodyMedium, color = WaveFlowTheme.colors.ink2)
}

@Composable
private fun Erreur(message: String?) {
    if (message == null) return
    Spacer(Modifier.height(16.dp))
    Text(
        text = message,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.error,
        modifier = Modifier
            .fillMaxWidth()
            // Le message apparaît sans que le foyer bouge : sans région
            // active, TalkBack ne dirait rien de l'échec.
            .semantics { liveRegion = LiveRegionMode.Polite },
    )
}

/** Ce qui se passe, à la place du bouton, dit aussi au lecteur d'écran. */
@Composable
private fun EnCours(texte: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .heightIn(min = 48.dp)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
    ) {
        CircularProgressIndicator(
            strokeWidth = 2.dp,
            color = WaveFlowTheme.colors.accent,
            modifier = Modifier.size(20.dp),
        )
        Text(texte, style = MaterialTheme.typography.labelLarge, color = WaveFlowTheme.colors.ink2)
    }
}
