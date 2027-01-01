package app.waveflow.ui.horsligne

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.waveflow.R
import app.waveflow.data.local.RetraitADireEntity
import app.waveflow.horsligne.EtatHorsLigne
import app.waveflow.horsligne.Poids
import app.waveflow.model.RemoteSong
import app.waveflow.ui.settings.LigneDeLaMusiqueGardee
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest

/** Pose la musique gardée au-dessus de [content], pour toutes les lignes et les pages du serveur. */
@Composable
internal fun AvecLaMusiqueGardee(content: @Composable () -> Unit) {
    val viewModel: HorsLigneViewModel = viewModel(factory = HorsLigneViewModel.Factory)
    val vue = viewModel.vue.collectAsStateWithLifecycle()
    val conditions = viewModel.conditions.collectAsStateWithLifecycle()
    val enPreparation = viewModel.enPreparation.collectAsStateWithLifecycle()
    val horsLigne = remember(viewModel) {
        HorsLigneDesEcrans(
            vue,
            conditions,
            enPreparation,
            ActionsHorsLigne(
                onGarder = viewModel::garder,
                onRetirer = { compte, cible -> viewModel.retirer(compte, cible.sorte, cible.id) },
                onReessayer = viewModel::reessayer,
                onContinuer = viewModel::demanderLAccord,
                onReprendre = { viewModel.mettreEnPause(false) },
            ),
        )
    }
    CompositionLocalProvider(LocalHorsLigne provides horsLigne, content = content)
}

/** « Gardé avec l'album “…” » mène à [ouvrir] (HO37) : la navigation naît sous [AvecLaMusiqueGardee]. */
@Composable
internal fun OuvrirDepuisLesMenus(ouvrir: (CibleGardee) -> Unit) {
    val horsLigne = LocalHorsLigne.current ?: return
    SideEffect { horsLigne.ouvrir = ouvrir }
}

/**
 * Ce que la musique gardée dit et demande d'où qu'on soit : les confirmations
 * d'un accord et d'une garde trop grosse, les avis, l'accès retiré à une
 * bibliothèque (HO32) et la permission de notifier (HO19).
 */
@Composable
internal fun EffetsHorsLigne(viewModel: HorsLigneViewModel, snackbarHostState: SnackbarHostState) {
    val textes by rememberUpdatedState(LocalResources.current)
    LaunchedEffect(viewModel) {
        viewModel.avis.collect { snackbarHostState.showSnackbar(textes.getString(it)) }
    }
    DireLesRetraits(viewModel.retraitADire, viewModel::retraitDit, snackbarHostState)
    DemanderLesNotifications(viewModel)

    val accord by viewModel.accord.collectAsStateWithLifecycle()
    accord?.let { ConfirmerLAccord(it, { viewModel.donnerLAccord(it) }, viewModel::refuserLAccord) }
    val avertissement by viewModel.avertissement.collectAsStateWithLifecycle()
    avertissement?.let { AvertirDuManque(it, { viewModel.garderQuandMeme(it) }, { viewModel.renoncer(it) }) }
}

/** Annonce les bibliothèques retirées (HO32), l'une après l'autre. */
@Composable
internal fun DireLesRetraits(
    retraits: Flow<RetraitADireEntity?>,
    onDit: (RetraitADireEntity) -> Unit,
    snackbarHostState: SnackbarHostState,
) {
    val textes by rememberUpdatedState(LocalResources.current)
    val dire by rememberUpdatedState(onDit)
    val cycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(retraits, cycle) {
        // Le compte fermé ou l'application quittée entre-temps, l'avis s'efface
        // et attend le retour : il n'est dit qu'une fois montré jusqu'au bout.
        cycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            retraits.collectLatest { retrait ->
                if (retrait == null) return@collectLatest
                val titres = retrait.titres
                val nom = retrait.bibliotheque
                snackbarHostState.showSnackbar(
                    if (nom == null) {
                        textes.getQuantityString(R.plurals.hl_acces_retire_sans_nom, titres, titres)
                    } else {
                        textes.getQuantityString(R.plurals.hl_acces_retire, titres, titres, nom)
                    },
                )
                dire(retrait)
            }
        }
    }
}

/** Un refus n'empêche rien : l'avancement reste dans l'application (HO19). */
@Composable
private fun DemanderLesNotifications(viewModel: HorsLigneViewModel) {
    val context = LocalContext.current
    val demande = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(viewModel) {
        viewModel.notificationsADemander.collect {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return@collect
            val accordee = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
            if (!accordee) demande.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}

/** La page « Musique gardée », branchée sur [viewModel]. */
@Composable
internal fun MusiqueGardee(
    viewModel: HorsLigneViewModel,
    nowPlayingMediaId: String?,
    onBack: () -> Unit,
    onOuvrir: (CibleGardee) -> Unit,
    onLire: (queue: List<RemoteSong>, index: Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val vue by viewModel.vue.collectAsStateWithLifecycle()
    val conditions by viewModel.conditions.collectAsStateWithLifecycle()
    val poids by viewModel.poids.collectAsStateWithLifecycle()
    val octetsEnRoute = viewModel.octetsEnRoute.collectAsState(0L)
    MusiqueGardeeScreen(
        vue = vue,
        conditions = conditions,
        poids = poids,
        octetsEnRoute = octetsEnRoute,
        pochette = viewModel.pochette,
        nowPlayingMediaId = nowPlayingMediaId,
        actions = ActionsDeLaMusiqueGardee(
            onBack = onBack,
            onOuvrir = onOuvrir,
            onLire = onLire,
            onRetirer = { compte, cible -> viewModel.retirer(compte, cible.sorte, cible.id) },
            onRetirerTout = viewModel::retirerTout,
            onEffacerLesAutres = viewModel::effacerLesAutresComptes,
            onReessayer = viewModel::reessayer,
            onPause = viewModel::mettreEnPause,
            onContinuer = viewModel::demanderLAccord,
            onToujoursSurMobiles = viewModel::toujoursSurMobiles,
            onLimiter = viewModel::limiter,
        ),
        modifier = modifier,
    )
}

/** Ce que le compte ouvert garde, dit avant de le fermer (HO34). */
sealed interface MusiqueDuCompte {
    data object Aucune : MusiqueDuCompte

    /** Quelque chose est peut-être gardé, sans qu'on sache combien. */
    data object Illisible : MusiqueDuCompte

    data class Gardee(val octets: Long) : MusiqueDuCompte
}

internal fun musiqueDuCompte(vue: VueHorsLigne, poids: Poids?): MusiqueDuCompte = when {
    vue.compte == null -> MusiqueDuCompte.Aucune
    vue.etat is EtatHorsLigne.Pret && vue.gestes.isEmpty() -> MusiqueDuCompte.Aucune
    poids == null || vue.etat !is EtatHorsLigne.Pret -> MusiqueDuCompte.Illisible
    // Pesé avant que les premiers octets n'arrivent : il en reste peut-être déjà.
    poids.de(vue.compte) == 0L -> MusiqueDuCompte.Illisible
    else -> MusiqueDuCompte.Gardee(poids.de(vue.compte))
}

/**
 * La ligne « Musique gardée » des réglages : sous un compte ouvert, ou tant que
 * de la musique d'un compte fermé prend de la place (HO35).
 */
@Composable
internal fun ligneDesReglages(vue: VueHorsLigne, poids: Poids?, onOuvrir: () -> Unit): LigneDeLaMusiqueGardee? {
    val prise = poids?.place?.prise ?: 0L
    if (vue.compte == null && prise == 0L) return null
    return LigneDeLaMusiqueGardee(
        resume = when {
            vue.etat == EtatHorsLigne.Indisponible -> stringResource(R.string.hl_resume_reglages_illisible)
            poids == null && vue.gestes.isNotEmpty() -> stringResource(R.string.hl_place_inconnue)
            prise == 0L -> stringResource(R.string.hl_resume_reglages_rien)
            else -> stringResource(R.string.hl_resume_reglages, taille(prise))
        },
        onOuvrir = onOuvrir,
    )
}
