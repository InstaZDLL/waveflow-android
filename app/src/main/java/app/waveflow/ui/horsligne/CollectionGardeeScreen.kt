package app.waveflow.ui.horsligne

import android.net.Uri
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.waveflow.R
import app.waveflow.data.local.SorteDeGeste
import app.waveflow.data.remote.EntiteDuServeur
import app.waveflow.data.remote.PlaylistAffichee
import app.waveflow.data.remote.SORTE_PISTE
import app.waveflow.horsligne.EtatHorsLigne
import app.waveflow.model.RemoteAlbum
import app.waveflow.model.RemoteAlbumDetail
import app.waveflow.model.RemoteSong
import app.waveflow.model.orUnknownArtist
import app.waveflow.playback.mediaId
import app.waveflow.ui.browse.CollectionKind
import app.waveflow.ui.browse.CollectionNotice
import app.waveflow.ui.browse.CollectionPage
import app.waveflow.ui.components.TrackRow
import app.waveflow.ui.library.formatTotal
import app.waveflow.ui.perso.PersoDe
import app.waveflow.ui.perso.SANS_PERSO
import app.waveflow.ui.perso.menuDePiste
import app.waveflow.ui.perso.rememberNotationDePiste
import app.waveflow.ui.trackCountLabel

/** L'album gardé [id], lu sur le téléphone, ou `null` : sa page se montre sans le serveur (HO39). */
internal fun VueHorsLigne.albumGarde(id: String, sansNom: String, pochette: (String) -> Uri?): RemoteAlbumDetail? =
    geste(SorteDeGeste.ALBUM, id)?.let { garde ->
        val titres = titres(garde.pistes, sansNom, pochette)
        RemoteAlbumDetail(
            album = RemoteAlbum(
                id = id,
                title = garde.geste.titre.orEmpty(),
                artist = garde.geste.artiste,
                artistId = null,
                year = null,
                artworkUri = pochetteDe(garde, pochette),
            ),
            songs = titres,
        )
    }

/** Les titres de cette playlist que seul le téléphone sait encore nommer. */
internal fun PlaylistAffichee.avecLesFichesGardees(
    vue: VueHorsLigne,
    sansNom: String,
    pochette: (String) -> Uri?,
): PlaylistAffichee {
    if (pistes.none { it.title.isBlank() }) return this
    return copy(
        pistes = pistes.map { piste ->
            if (piste.title.isBlank() && vue.piste(piste.id).etat != null) {
                vue.titres(listOf(piste.id), sansNom, pochette).single()
            } else {
                piste
            }
        },
    )
}

/**
 * Un album ou une playlist tels qu'ils sont gardés sur ce téléphone, lus et
 * joués sans rien demander au serveur (HO39 de `docs/hors-ligne.md`).
 */
@Composable
internal fun CollectionGardeeScreen(
    cible: CibleGardee,
    vue: VueHorsLigne,
    pochette: (String) -> Uri?,
    nowPlayingMediaId: String?,
    onBack: () -> Unit,
    onPlayAt: (queue: List<RemoteSong>, index: Int) -> Unit,
    onShuffle: (List<RemoteSong>) -> Unit,
    modifier: Modifier = Modifier,
    bottomPadding: Dp = 0.dp,
    persoDe: PersoDe = SANS_PERSO,
) {
    val geste = vue.geste(cible.sorte, cible.id)
    val sansNom = stringResource(R.string.hl_titre_inconnu)
    val titres = remember(vue, cible) { geste?.let { vue.titres(it.pistes, sansNom, pochette) }.orEmpty() }
    val kind = if (cible.sorte == SorteDeGeste.PLAYLIST) CollectionKind.Playlist else CollectionKind.Album
    val artiste = geste?.geste?.artiste
    val notation = rememberNotationDePiste()
    CollectionPage(
        kind = kind,
        title = geste?.geste?.titre.orEmpty(),
        subtitle = artiste,
        artworkUri = geste?.let { vue.pochetteDe(it, pochette) },
        meta = titres.takeIf { it.isNotEmpty() }?.let {
            listOf(kind.label, trackCountLabel(it.size), formatTotal(it.sumOf { titre -> titre.durationMs }))
                .joinToString(" · ")
        },
        onPlay = titres.takeIf { it.isNotEmpty() }?.let { { onPlayAt(it, 0) } },
        onShuffle = titres.takeIf { it.isNotEmpty() }?.let { { onShuffle(it) } },
        notice = when {
            geste != null -> null
            vue.compte == null -> avis(R.string.hl_sans_session_titre, R.string.hl_sans_session_detail)
            vue.etat == EtatHorsLigne.Verification ->
                avis(R.string.hl_verification_titre, R.string.hl_verification_detail)
            vue.etat == EtatHorsLigne.Indisponible ->
                avis(R.string.hl_indisponible_titre, R.string.hl_indisponible_detail)
            else -> avis(R.string.hl_plus_garde_titre, R.string.hl_plus_garde_detail)
        },
        onBack = onBack,
        modifier = modifier,
        bottomPadding = bottomPadding,
    ) { gouttiere, _ ->
        item(key = "hors-ligne") {
            BandeauHorsLigne(cible.copy(titre = geste?.geste?.titre), artiste, geste?.pistes.orEmpty(), gouttiere)
        }
        // La position fait la clé : une playlist peut porter deux fois le même titre.
        itemsIndexed(titres, key = { index, titre -> "$index-${titre.id}" }) { index, titre ->
            val horsLigne = ligneHorsLigne(titre)
            TrackRow(
                title = titre.title,
                subtitle = titre.artist.orUnknownArtist().takeIf { titre.durationMs > 0L && it != artiste },
                durationMs = titre.durationMs,
                showDuration = titre.durationMs > 0L,
                current = titre.mediaId == nowPlayingMediaId,
                artworkUri = titre.artworkUri,
                coverSeed = titre.album ?: titre.title,
                showArtwork = cible.sorte != SorteDeGeste.ALBUM,
                horsLigne = horsLigne.etat,
                onClick = { onPlayAt(titres, index) },
                menu = menuDePiste(persoDe(EntiteDuServeur(SORTE_PISTE, titre.id))) { compte ->
                    notation.ouvrir(compte, titre.id, titre.title)
                } + horsLigne.menu,
                horizontalPadding = gouttiere,
            )
        }
    }
    notation.Feuille(persoDe, sessionFermee = vue.compte == null)
}

@Composable
private fun avis(titre: Int, detail: Int) = CollectionNotice(stringResource(titre), stringResource(detail))
