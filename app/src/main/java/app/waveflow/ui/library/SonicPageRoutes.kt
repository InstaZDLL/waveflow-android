package app.waveflow.ui.library

import app.waveflow.ui.navigation.Routes

/**
 * Les routes dont la page de Sonic Editorial porte elle-même son en-tête :
 * son titre, son sélecteur ou son champ de recherche, sa flèche de retour.
 * La barre du haut de l'application ne s'y dessine pas — ni elle, ni les
 * sous-onglets de la bibliothèque —, sans quoi la page aurait deux
 * sélecteurs, deux champs ou deux retours.
 *
 * Ce sont les écrans du lot 5, et les réglages depuis le lot 8. Les playlists
 * et le serveur gardent la barre et ses sous-onglets jusqu'aux lots 6 et 7 ;
 * l'accueil, jusqu'au lot 2.
 */
val SONIC_PAGE_ROUTES: Set<String> = setOf(
    Routes.SONGS,
    Routes.ALBUMS,
    Routes.ARTISTS,
    Routes.ALBUM_DETAIL,
    Routes.ARTIST_DETAIL,
    Routes.SEARCH,
    Routes.SETTINGS,
)

/** Faux sur une page de Sonic, qui porte son en-tête ([SONIC_PAGE_ROUTES]). */
fun showsAppBar(route: String?): Boolean = route !in SONIC_PAGE_ROUTES
