package app.waveflow.ui.server

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Login
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.waveflow.model.ServerSession
import app.waveflow.model.StreamNetwork
import app.waveflow.model.StreamQuality
import app.waveflow.ui.cache.CacheSection
import app.waveflow.ui.cache.CacheUiState
import app.waveflow.ui.components.EmptyState
import app.waveflow.ui.components.PrimaryPill
import app.waveflow.ui.components.SonicPill
import app.waveflow.ui.library.gutterFor
import app.waveflow.ui.navigation.LibraryTab
import app.waveflow.ui.quality.StreamQualitySection
import app.waveflow.ui.quality.StreamQualityUiState
import app.waveflow.ui.theme.WaveFlowTheme

/**
 * La vue Serveur de la bibliothèque, sans session : le titre et le sélecteur
 * de la bibliothèque, puis de quoi se connecter.
 *
 * Le serveur est une source de la bibliothèque, sa cinquième pastille : la
 * page en garde l'en-tête, pour qu'on en sorte comme d'une autre vue. Rien
 * ici ne dépend de la permission audio ni du MediaStore.
 *
 * @param onSelectTab ouvre la vue d'une autre pastille du sélecteur.
 */
@Composable
fun ServerSignInScreen(
    state: ServerUiState,
    onConnect: (serverUrl: String, username: String, password: String) -> Unit,
    onSelectTab: (LibraryTab) -> Unit,
    modifier: Modifier = Modifier,
    bottomPadding: Dp = 0.dp,
) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        val gouttiere = gutterFor(maxWidth)
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(bottom = bottomPadding + 32.dp),
        ) {
            ServerLibraryHeader(onSelectTab = onSelectTab, gutter = gouttiere)
            ConnectionForm(
                state = state,
                onConnect = onConnect,
                modifier = Modifier
                    .padding(horizontal = gouttiere)
                    .widthIn(max = FORM_MAX_WIDTH),
            )
        }
    }
}

/**
 * Le compte connecté, la sortie, la qualité de lecture et le cache des pistes
 * qu'il a servies : une page de Sonic, sous les réglages.
 *
 * La flèche reste en haut ; le titre défile avec les sections, comme celui
 * des réglages : fixe, à police doublée sur un téléphone en paysage, il ne
 * laisserait qu'une bande au reste.
 *
 * La qualité et le cache trouvent leur place ici plutôt que dans les réglages
 * généraux : ils ne concernent que les pistes du serveur. La qualité vient avant
 * le cache, parce qu'elle décide de ce qu'il contiendra.
 *
 * @param session nulle quand aucune session n'est ouverte : refusée pendant
 *   qu'on était là, ou pas encore relue après la mort du processus. La page
 *   garde alors son retour et son titre, et le dit.
 */
@Composable
fun ServerAccountScreen(
    session: ServerSession.Connected?,
    quality: StreamQualityUiState,
    cache: CacheUiState,
    onBack: () -> Unit,
    onDisconnect: () -> Unit,
    onChooseQuality: (StreamQuality) -> Unit,
    onChooseAutomaticQuality: () -> Unit,
    onChooseQualityOn: (StreamNetwork, StreamQuality) -> Unit,
    onClearCache: () -> Unit,
    onDismissCacheError: () -> Unit,
    modifier: Modifier = Modifier,
    bottomPadding: Dp = 0.dp,
    onDisconnectAndErase: (() -> Unit)? = null,
) {
    val colors = WaveFlowTheme.colors
    Column(modifier.fillMaxSize()) {
        Row(Modifier.heightIn(min = 48.dp).padding(horizontal = 4.dp)) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Retour", tint = colors.ink)
            }
        }
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(bottom = bottomPadding + 32.dp),
        ) {
            Text(
                "Compte",
                style = MaterialTheme.typography.displaySmall,
                color = colors.ink,
                modifier = Modifier
                    .padding(start = ACCOUNT_GUTTER, end = ACCOUNT_GUTTER, bottom = 16.dp)
                    .semantics { heading() },
            )
            if (session == null) {
                EmptyState(
                    title = "Aucune session ouverte.",
                    detail = "Connectez-vous depuis la vue Serveur de la bibliothèque.",
                    horizontalPadding = ACCOUNT_GUTTER,
                )
            } else {
                ConnectedAccount(
                    session = session,
                    onDisconnect = onDisconnect,
                    onDisconnectAndErase = onDisconnectAndErase,
                    modifier = Modifier.padding(horizontal = ACCOUNT_GUTTER),
                )

                HorizontalDivider(Modifier.padding(top = 24.dp, bottom = 8.dp))

                // Des cartes : elles prennent la marge de la page, sans quoi
                // leurs coins toucheraient les bords de l'écran.
                StreamQualitySection(
                    state = quality,
                    onChoose = onChooseQuality,
                    onChooseAutomatic = onChooseAutomaticQuality,
                    onChooseOn = onChooseQualityOn,
                    modifier = Modifier.padding(horizontal = ACCOUNT_GUTTER),
                )

                Spacer(Modifier.height(16.dp))

                CacheSection(
                    state = cache,
                    onClear = onClearCache,
                    onDismissError = onDismissCacheError,
                    modifier = Modifier.padding(horizontal = ACCOUNT_GUTTER),
                )
            }
        }
    }
}

@Composable
private fun ConnectionForm(
    state: ServerUiState,
    onConnect: (serverUrl: String, username: String, password: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = WaveFlowTheme.colors
    // `rememberSaveable` : une rotation ne doit pas vider un formulaire à
    // moitié rempli. Le mot de passe en est exclu — il ne part pas dans l'état
    // sauvegardé, qui survit au processus : son état est un simple `remember`,
    // et non `rememberTextFieldState`, qui le sauvegarderait.
    var serverUrl by rememberSaveable { mutableStateOf("") }
    var username by rememberSaveable { mutableStateOf("") }
    val password = remember { TextFieldState() }
    var passwordVisible by rememberSaveable { mutableStateOf(false) }

    fun submit() {
        if (!state.isConnecting) onConnect(serverUrl, username, password.text.toString())
    }

    Column(modifier.fillMaxWidth()) {
        Spacer(Modifier.height(12.dp))
        Text(
            "Se connecter à un serveur",
            style = MaterialTheme.typography.titleLarge,
            color = colors.ink,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(Modifier.height(4.dp))
        Text(
            "Écoutez la bibliothèque d'un serveur WaveFlow. Celle de l'appareil reste inchangée.",
            style = MaterialTheme.typography.bodyMedium,
            color = colors.ink2,
        )
        Spacer(Modifier.height(20.dp))

        OutlinedTextField(
            value = serverUrl,
            onValueChange = { serverUrl = it },
            label = { Text("Adresse du serveur") },
            placeholder = { Text("musique.exemple.fr") },
            supportingText = { Text("Sans schéma, l'adresse est jointe en HTTPS.") },
            singleLine = true,
            enabled = !state.isConnecting,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Uri,
                imeAction = ImeAction.Next,
                autoCorrectEnabled = false,
            ),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))

        OutlinedTextField(
            value = username,
            onValueChange = { username = it },
            label = { Text("Identifiant") },
            singleLine = true,
            enabled = !state.isConnecting,
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.None,
                imeAction = ImeAction.Next,
                autoCorrectEnabled = false,
            ),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(12.dp))

        // Le champ sécurisé de Compose : masqué, il ne montre aucun
        // caractère, pas même le dernier tapé.
        OutlinedSecureTextField(
            state = password,
            label = { Text("Mot de passe") },
            enabled = !state.isConnecting,
            textObfuscationMode = if (passwordVisible) {
                TextObfuscationMode.Visible
            } else {
                TextObfuscationMode.Hidden
            },
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Password,
                imeAction = ImeAction.Done,
            ),
            // « Terminé » doit valider : proposer l'action puis ne rien en faire
            // oblige à revenir chercher le bouton.
            onKeyboardAction = { submit() },
            trailingIcon = {
                IconButton(onClick = { passwordVisible = !passwordVisible }) {
                    Icon(
                        imageVector = if (passwordVisible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                        contentDescription = if (passwordVisible) {
                            "Masquer le mot de passe"
                        } else {
                            "Afficher le mot de passe"
                        },
                    )
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )

        state.errorMessage?.let { message ->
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

        Spacer(Modifier.height(24.dp))
        if (state.isConnecting) {
            // Pendant la connexion, plus de bouton à toucher deux fois : ce qui
            // se passe, dit aussi au lecteur d'écran.
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
            ) {
                CircularProgressIndicator(strokeWidth = 2.dp, color = colors.accent, modifier = Modifier.size(20.dp))
                Text("Connexion…", style = MaterialTheme.typography.labelLarge, color = colors.ink2)
            }
        } else {
            PrimaryPill(text = "Se connecter", icon = Icons.AutoMirrored.Rounded.Login, onClick = { submit() })
        }
    }
}

/**
 * Le compte ouvert, et ses deux sorties : se déconnecter, qui garde les
 * données personnelles du compte pour la prochaine connexion, ou se
 * déconnecter en les effaçant du téléphone, après confirmation
 * (`docs/donnees-personnelles.md`, D8 bis).
 */
@Composable
private fun ConnectedAccount(
    session: ServerSession.Connected,
    onDisconnect: () -> Unit,
    onDisconnectAndErase: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    var confirmer by rememberSaveable { mutableStateOf(false) }
    val colors = WaveFlowTheme.colors
    Column(modifier) {
        Text(session.username, style = MaterialTheme.typography.titleLarge, color = colors.ink)
        Text(session.serverUrl, style = MaterialTheme.typography.bodyMedium, color = colors.ink2)
        Spacer(Modifier.height(12.dp))
        Text(
            "Son catalogue est dans la bibliothèque, sous Serveur, et ses pistes se lisent comme " +
                "celles de l'appareil.",
            style = MaterialTheme.typography.bodyMedium,
            color = colors.ink3,
        )
        Spacer(Modifier.height(16.dp))
        SonicPill(text = "Se déconnecter", icon = Icons.AutoMirrored.Rounded.Logout, onClick = onDisconnect)
        if (onDisconnectAndErase != null) {
            Spacer(Modifier.height(8.dp))
            SonicPill(
                text = "Se déconnecter et effacer ses données",
                icon = Icons.Rounded.DeleteOutline,
                onClick = { confirmer = true },
            )
        }
    }
    if (confirmer && onDisconnectAndErase != null) {
        AlertDialog(
            onDismissRequest = { confirmer = false },
            title = { Text("Effacer les données du compte") },
            text = {
                Text(
                    "Les favoris, les notes, l'historique et les signets de ${session.username} quittent " +
                        "le téléphone, avec les changements pas encore envoyés, qui sont perdus. " +
                        "Ce que le serveur a déjà reçu y reste.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmer = false
                        onDisconnectAndErase()
                    },
                ) { Text("Effacer") }
            },
            dismissButton = { TextButton(onClick = { confirmer = false }) { Text("Annuler") } },
        )
    }
}

/** Le formulaire ne s'étire pas sur une tablette. */
private val FORM_MAX_WIDTH = 560.dp

/** La marge du compte, celle du titre des réglages. */
private val ACCOUNT_GUTTER = 20.dp
