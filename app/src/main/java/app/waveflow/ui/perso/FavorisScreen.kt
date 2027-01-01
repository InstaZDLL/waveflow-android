package app.waveflow.ui.perso

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.waveflow.data.local.FicheEntity
import app.waveflow.data.remote.EntiteDuServeur
import app.waveflow.data.remote.EtatDeLaVue
import app.waveflow.data.remote.versPiste
import app.waveflow.model.RemoteSong
import app.waveflow.model.orUnknownArtist
import app.waveflow.playback.mediaId
import app.waveflow.ui.components.CategorySelector
import app.waveflow.ui.components.EmptyState
import app.waveflow.ui.components.SectionTitle
import app.waveflow.ui.components.SonicPill
import app.waveflow.ui.components.TrackRow
import app.waveflow.ui.formatDuration
import app.waveflow.ui.horsligne.LigneHorsLigne
import app.waveflow.ui.horsligne.ligneHorsLigne
import app.waveflow.ui.library.LIBRARY_SELECTOR
import app.waveflow.ui.library.gutterFor
import app.waveflow.ui.navigation.LibraryTab
import app.waveflow.ui.theme.WaveFlowTheme

/**
 * La page des favoris du serveur (`docs/donnees-personnelles.md`, D26 à D29) :
 * « Reprendre » (les signets), les titres, les albums et les artistes favoris,
 * puis « Écouté récemment sur le serveur ».
 *
 * Les données personnelles ne portent que des identifiants : chaque ligne
 * demande sa fiche quand elle se compose, et seulement alors (D27).
 *
 * @param etat ce que l'affichage du compte ouvert peut montrer : sa vue, ou
 *   ce que la page dit à la place (chargement, sans session, base illisible).
 * @param fichesEnPanne l'observation des fiches est tombée : une ligne sans
 *   fiche propose de réessayer.
 */
@Composable
fun FavorisScreen(
    etat: EtatDeLaVue,
    fiches: Map<EntiteDuServeur, FicheEntity>,
    nowPlayingMediaId: String?,
    actions: FavorisActions,
    modifier: Modifier = Modifier,
    fichesEnPanne: Boolean = false,
    persoDe: PersoDe = SANS_PERSO,
    bottomPadding: Dp = 0.dp,
) {
    val ouvrir by rememberUpdatedState(actions.onOuvrir)
    LaunchedEffect(Unit) { ouvrir() }
    val vue = (etat as? EtatDeLaVue.Prete)?.vue
    val page = remember(vue, fiches, fichesEnPanne) { vue?.let { pageDesFavoris(it, fiches, fichesEnPanne) } }
    val notation = rememberNotationDePiste()

    BoxWithConstraints(modifier.fillMaxSize()) {
        val gouttiere = gutterFor(maxWidth)
        // Pas de liste tant qu'il n'y a rien à montrer, comme la
        // bibliothèque : composée sur deux éléments, elle ramènerait en haut
        // la position de défilement restaurée.
        if (page == null) {
            Column(Modifier.fillMaxSize()) {
                Entete(actions.onSelectTab, gouttiere)
                SansVue(etat, gouttiere, actions.onOuvrir)
            }
            return@BoxWithConstraints
        }
        LazyColumn(
            contentPadding = PaddingValues(bottom = bottomPadding + 24.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            item(key = "entete") { Entete(actions.onSelectTab, gouttiere) }
            when {
                page.vide -> item(key = "message") {
                    EmptyState(
                        "Aucun favori.",
                        "Touchez le cœur d'une piste, d'un album ou d'un artiste du serveur.",
                        horizontalPadding = gouttiere,
                    )
                }
                else -> sections(page, nowPlayingMediaId, gouttiere, actions, persoDe, notation)
            }
        }
    }
    notation.Feuille(persoDe, sessionFermee = etat == EtatDeLaVue.SansSession)
}

/** Ce que la page dit à la place des favoris. */
@Composable
private fun SansVue(etat: EtatDeLaVue, gouttiere: Dp, reessayer: () -> Unit) {
    when (etat) {
        EtatDeLaVue.SansSession -> EmptyState(
            "Aucune session.",
            "Les favoris sont ceux du serveur : connectez-vous depuis la pastille Serveur.",
            horizontalPadding = gouttiere,
        )
        EtatDeLaVue.Illisible -> EmptyState(
            "Les favoris n'ont pas pu être lus.",
            "La base de l'appareil a refusé la lecture.",
            action = { SonicPill(text = "Réessayer", onClick = reessayer) },
            horizontalPadding = gouttiere,
        )
        else -> EmptyState("Lecture des favoris…", "Un instant.", horizontalPadding = gouttiere)
    }
}

@Suppress("LongParameterList") // Les sections partagent l'état de toute la page.
private fun LazyListScope.sections(
    page: PageDesFavoris,
    nowPlayingMediaId: String?,
    gouttiere: Dp,
    actions: FavorisActions,
    persoDe: PersoDe,
    notation: NotationDePiste,
) {
    // Une file par section, faite une fois : chaque ligne la partage.
    val aReprendre = page.reprendre.mapNotNull { it.fiche?.versPiste() }
    val titres = page.titres.mapNotNull { it.fiche?.versPiste() }
    section("reprendre", "Reprendre", page.reprendre, gouttiere) { ligne ->
        LignePiste(ligne, gouttiere, nowPlayingMediaId, actions, persoDe, notation, aReprendre)
    }
    section("titres", "Titres", page.titres, gouttiere) { ligne ->
        LignePiste(ligne, gouttiere, nowPlayingMediaId, actions, persoDe, notation, titres)
    }
    section("albums", "Albums", page.albums, gouttiere) { ligne ->
        LigneCollection(ligne, gouttiere, actions) { actions.onOpenAlbum(ligne.entite.id) }
    }
    section("artistes", "Artistes", page.artistes, gouttiere) { ligne ->
        LigneCollection(ligne, gouttiere, actions) { actions.onOpenArtist(ligne.entite.id) }
    }
    section("historique", "Écouté récemment sur le serveur", page.historique, gouttiere) { ligne ->
        // Une écoute passée se lit seule : l'historique n'est pas une file.
        LignePiste(ligne, gouttiere, nowPlayingMediaId, actions, persoDe, notation, null)
    }
}

private fun LazyListScope.section(
    cle: String,
    titre: String,
    lignes: List<LigneDeFavori>,
    gouttiere: Dp,
    ligne: @Composable (LigneDeFavori) -> Unit,
) {
    if (lignes.isEmpty()) return
    item(key = "titre-$cle") { SectionTitle(titre, Modifier.padding(horizontal = gouttiere, vertical = 4.dp)) }
    items(lignes, key = { "$cle-${it.cle}" }) { ligne(it) }
}

/**
 * Demande la fiche de [ligne] tant qu'elle est composée sans (D27).
 *
 * @return ce que la ligne fait de son attente : si la demande a échoué, ou
 *   si l'observation des fiches est tombée depuis, la ligne le dit, et la
 *   toucher redemande.
 */
@Composable
private fun demandeLaFiche(ligne: LigneDeFavori, actions: FavorisActions): AttenteDeFiche {
    var essai by remember(ligne.entite) { mutableIntStateOf(0) }
    var echec by remember(ligne.entite) { mutableStateOf(false) }
    if (ligne.fiche == null) {
        val demander by rememberUpdatedState(actions.onDemanderFiche)
        LaunchedEffect(ligne.entite, essai) {
            echec = false
            echec = !demander(ligne.entite)
        }
    }
    return AttenteDeFiche(echec = (echec || ligne.ficheIndisponible) && ligne.fiche == null, reessayer = { essai++ })
}

/** Une ligne sans fiche : sa demande a-t-elle échoué, et comment la relancer. */
private class AttenteDeFiche(val echec: Boolean, val reessayer: () -> Unit) {
    val titre: String get() = if (echec) INDISPONIBLE else EN_ATTENTE
    val sousTitre: String? get() = REESSAYER.takeIf { echec }
}

@Suppress("LongParameterList")
@Composable
private fun LignePiste(
    ligne: LigneDeFavori,
    gouttiere: Dp,
    nowPlayingMediaId: String?,
    actions: FavorisActions,
    persoDe: PersoDe,
    notation: NotationDePiste,
    file: List<RemoteSong>?,
) {
    val attente = demandeLaFiche(ligne, actions)
    val piste = ligne.fiche?.versPiste()
    val titre = ligne.fiche?.titre ?: attente.titre
    val horsLigne = piste?.let { ligneHorsLigne(it) } ?: LigneHorsLigne()
    TrackRow(
        title = titre,
        subtitle = attente.sousTitre
            ?: ligne.positionMs?.let { "Reprendre à ${formatDuration(it)}" }
            ?: ligne.fiche?.artiste.orUnknownArtist().takeIf { ligne.fiche != null },
        durationMs = piste?.durationMs ?: 0L,
        current = piste != null && piste.mediaId == nowPlayingMediaId,
        artworkUri = piste?.artworkUri,
        coverSeed = ligne.fiche?.album ?: titre,
        showDuration = piste != null,
        onClick = {
            when {
                piste != null -> actions.onPlay(file?.takeIf { piste in it } ?: listOf(piste), piste)
                attente.echec -> attente.reessayer()
            }
        },
        horizontalPadding = gouttiere,
        menu = menuDePiste(persoDe(ligne.entite)) { compte -> notation.ouvrir(compte, ligne.entite.id, titre) } +
            horsLigne.menu,
        horsLigne = horsLigne.etat,
        introuvable = horsLigne.introuvable,
    )
}

@Composable
private fun LigneCollection(ligne: LigneDeFavori, gouttiere: Dp, actions: FavorisActions, onClick: () -> Unit) {
    // La toucher ouvre sa page, qui se charge d'elle-même, fiche ou pas ; en
    // échec, elle redemande aussi sa fiche, pour le retour.
    val attente = demandeLaFiche(ligne, actions)
    val fiche = ligne.fiche
    TrackRow(
        title = fiche?.titre ?: attente.titre,
        subtitle = fiche?.artiste,
        durationMs = 0L,
        current = false,
        artworkUri = fiche?.pochette?.let(android.net.Uri::parse),
        coverSeed = fiche?.titre ?: ligne.entite.id,
        showDuration = false,
        onClick = {
            if (attente.echec) attente.reessayer()
            onClick()
        },
        horizontalPadding = gouttiere,
    )
}

/** L'en-tête de toute vue de la bibliothèque : le titre d'écran, le sélecteur, Favoris ouvert. */
@Composable
private fun Entete(onSelectTab: (LibraryTab) -> Unit, gouttiere: Dp) {
    Column {
        Text(
            "Bibliothèque",
            style = MaterialTheme.typography.displaySmall,
            color = WaveFlowTheme.colors.ink,
            modifier = Modifier
                .padding(start = gouttiere, top = 20.dp)
                .semantics { heading() },
        )
        CategorySelector(
            entries = LIBRARY_SELECTOR,
            selected = LibraryTab.Favorites,
            label = { it.label },
            onSelect = onSelectTab,
            gutter = gouttiere,
            modifier = Modifier.padding(vertical = 4.dp),
        )
    }
}

/** Le titre d'une ligne dont la fiche n'est pas encore là. */
private const val EN_ATTENTE = "Chargement…"

/** Le titre d'une ligne dont la fiche n'a pas pu être lue. */
private const val INDISPONIBLE = "Fiche indisponible"

/** Le sous-titre d'une ligne de piste dont la fiche n'a pas pu être lue. */
private const val REESSAYER = "Touchez pour réessayer"
