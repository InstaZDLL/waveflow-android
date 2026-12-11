package app.waveflow.model

import android.net.Uri

/**
 * Une radio web que le compte tient sur son serveur (`docs/radios.md`).
 *
 * Ce n'est pas une piste : ni album, ni durée, ni écoute. Le serveur garde son
 * adresse sans jamais s'y connecter, et c'est le lecteur qui joint la station
 * (D4).
 *
 * @property streamUrl l'adresse du flux, telle que le compte l'a saisie :
 *   `http` ou `https`, absolue. Passée au lecteur telle qu'OkHttp l'a lue,
 *   sous sa forme écrite (schéma en minuscules, hôte après `//`).
 * @property artworkUri l'image que le serveur a téléchargée pour elle, lue
 *   comme une pochette ; nulle sans image (D3).
 */
data class RadioStation(
    val id: String,
    val name: String,
    val streamUrl: String,
    val artworkUri: Uri?,
)
