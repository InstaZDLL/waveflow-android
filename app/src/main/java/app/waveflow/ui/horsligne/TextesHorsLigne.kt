package app.waveflow.ui.horsligne

import android.text.format.Formatter
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import app.waveflow.R
import app.waveflow.data.local.SorteDeGeste
import app.waveflow.horsligne.RaisonDEchec
import app.waveflow.playback.ReseauDuMoment

/** « 3,2 Go », comme le cache de lecture. Android écrirait « 0 octet(s) ». */
@Composable
internal fun taille(octets: Long): String = if (octets == 0L) {
    stringResource(R.string.hl_zero)
} else {
    Formatter.formatShortFileSize(LocalContext.current, octets)
}

/** La cause d'un échec, telle qu'on la dit (HO22). */
@get:StringRes
internal val RaisonDEchec?.texte: Int
    get() = when (this) {
        RaisonDEchec.COPIE_INCOMPLETE, RaisonDEchec.COPIE_PERDUE -> R.string.hl_echec_incomplete
        RaisonDEchec.ERREUR_DU_SERVEUR -> R.string.hl_echec_serveur
        RaisonDEchec.INTROUVABLE -> R.string.hl_echec_introuvable
        RaisonDEchec.STOCKAGE -> R.string.hl_echec_stockage
        RaisonDEchec.RESEAU_PERDU,
        RaisonDEchec.RESEAU_NON_PERMIS,
        RaisonDEchec.SERVEUR_INJOIGNABLE,
        RaisonDEchec.SERVEUR_MUET,
        RaisonDEchec.SERVEUR_OCCUPE,
        -> R.string.hl_echec_reseau
        RaisonDEchec.COMPTE,
        RaisonDEchec.INATTENDUE,
        RaisonDEchec.VERSION_CHANGEE,
        RaisonDEchec.RETIREE,
        null,
        -> R.string.hl_echec_inattendu
    }

@get:StringRes
internal val Attente.titre: Int
    get() = when (this) {
        Attente.PAUSE -> R.string.hl_attente_pause
        Attente.WIFI -> R.string.hl_attente_wifi
        Attente.WIFI_FACTURE, Attente.VPN_FACTURE, Attente.RESEAU_FACTURE -> R.string.hl_attente_non_facture
        Attente.WIFI_SANS_INTERNET, Attente.PAS_DE_RESEAU -> R.string.hl_attente_reseau
        Attente.LIMITE -> R.string.hl_attente_limite
        Attente.STOCKAGE -> R.string.hl_attente_stockage
        Attente.SERVEUR_INJOIGNABLE, Attente.SERVEUR_MUET, Attente.SERVEUR_OCCUPE -> R.string.hl_attente_serveur
        Attente.SON_TOUR -> R.string.hl_attente_tour
    }

/** Ce qui explique l'attente, ou `null` si son titre dit tout. */
@get:StringRes
internal val Attente.detail: Int?
    get() = when (this) {
        Attente.WIFI -> R.string.hl_detail_mobile
        Attente.WIFI_FACTURE -> R.string.hl_detail_wifi_facture
        Attente.VPN_FACTURE -> R.string.hl_detail_vpn
        Attente.RESEAU_FACTURE -> R.string.hl_detail_facture
        Attente.WIFI_SANS_INTERNET -> R.string.hl_detail_wifi_sans_internet
        Attente.PAS_DE_RESEAU -> R.string.hl_detail_sans_reseau
        Attente.LIMITE -> R.string.hl_detail_limite
        Attente.STOCKAGE -> R.string.hl_detail_stockage
        Attente.SERVEUR_INJOIGNABLE -> R.string.hl_detail_injoignable
        Attente.SERVEUR_MUET -> R.string.hl_detail_muet
        Attente.SERVEUR_OCCUPE -> R.string.hl_detail_occupe
        Attente.PAUSE, Attente.SON_TOUR -> null
    }

/** Le bouton de l'accord : « données mobiles » seulement à qui est dessus (HO15). */
@get:StringRes
internal val Attente.accord: Int
    get() = if (this == Attente.WIFI) R.string.hl_continuer_mobiles else R.string.hl_continuer_facture

@get:StringRes
internal val ReseauDuMoment.detail: Int
    get() = when (this) {
        ReseauDuMoment.MOBILE -> R.string.hl_detail_mobile
        ReseauDuMoment.WIFI_FACTURE -> R.string.hl_detail_wifi_facture
        ReseauDuMoment.VPN_FACTURE -> R.string.hl_detail_vpn
        else -> R.string.hl_detail_facture
    }

/** « Gardé avec l'album “…” » (HO37). */
@Composable
internal fun gardeAvec(cible: CibleGardee): String = stringResource(
    if (cible.sorte == SorteDeGeste.PLAYLIST) R.string.hl_garde_avec_playlist else R.string.hl_garde_avec_album,
    cible.titre.orEmpty(),
)

/** Ce qu'annonce un retrait avant de se faire (HO36). */
@Composable
internal fun texteDuRetrait(effet: EffetDuRetrait): String = listOfNotNull(
    effet.titres.takeIf { it > 0 }?.let {
        // Rien d'entier encore : la place ne se promet pas.
        if (effet.octets == 0L) {
            pluralStringResource(R.plurals.hl_retirer_effet_sans_place, it, it)
        } else {
            pluralStringResource(R.plurals.hl_retirer_effet, it, it, taille(effet.octets))
        }
    },
    effet.restent.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.hl_retirer_restent, it, it) },
).joinToString(" ")
