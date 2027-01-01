package app.waveflow.ui.library

import app.waveflow.ui.navigation.Routes

/**
 * Les routes dont la page de Sonic Editorial porte elle-même son en-tête :
 * son titre, son sélecteur ou son champ de recherche, sa flèche de retour.
 * La barre du haut de l'application ne s'y dessine pas, sans quoi la page
 * aurait deux titres.
 *
 * Toutes les routes y sont, sauf l'accueil : son salut porte les réglages, et
 * la barre ne s'y dessine que lorsque la porte de la permission le remplace
 * (`showsTopBar`).
 */
val SONIC_PAGE_ROUTES: Set<String> = setOf(
    Routes.SONGS,
    Routes.ALBUMS,
    Routes.ARTISTS,
    Routes.ALBUM_DETAIL,
    Routes.ARTIST_DETAIL,
    Routes.SEARCH,
    Routes.SETTINGS,
    Routes.PLAYLISTS,
    Routes.PLAYLIST_DETAIL,
    // Les favoris du serveur, depuis le lot 18.
    Routes.FAVORITES,
    // Le serveur, depuis le lot 7 : sa vue de la bibliothèque, son compte et
    // les pages de son catalogue.
    Routes.SERVER,
    Routes.SERVER_ACCOUNT,
    Routes.KEPT_MUSIC,
    Routes.KEPT_DETAIL,
    Routes.SERVER_ALBUM_DETAIL,
    Routes.SERVER_ARTIST_DETAIL,
    // Les playlists du serveur et les intelligentes, depuis le lot 20.
    Routes.SERVER_PLAYLIST_DETAIL,
    Routes.SMART_PLAYLIST_DETAIL,
    // La page d'un abonnement aux podcasts, depuis le lot 21.
    Routes.SERVER_PODCAST_DETAIL,
)

/** Faux sur une page de Sonic, qui porte son en-tête ([SONIC_PAGE_ROUTES]). */
fun showsAppBar(route: String?): Boolean = route !in SONIC_PAGE_ROUTES
