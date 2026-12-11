package app.waveflow.ui.podcasts

import app.waveflow.model.EtatDEpisode
import app.waveflow.model.PodcastChannelDetail
import app.waveflow.testing.podcastChannel
import app.waveflow.testing.podcastEpisode
import app.waveflow.ui.server.SessionStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.ZoneOffset

/** Ce que disent les lignes des podcasts et la page d'un abonnement (`docs/podcasts.md`, P2 et P4). */
class PodcastRulesTest {

    private val utc = ZoneOffset.UTC

    @Test
    fun `la ligne d'un episode dit son abonnement, sa parution et son etat`() {
        val episode = podcastEpisode(etat = EtatDEpisode.EnTelechargement).copy(publishedAtMs = 1_709_251_200_000L)

        assertEquals(
            "Les Pieds sur terre · 1 mars 2024 · Téléchargement sur le serveur…",
            ligneDEpisode(episode, avecAbonnement = true, utc),
        )
        assertEquals(
            "1 mars 2024 · Téléchargement sur le serveur…",
            ligneDEpisode(episode, avecAbonnement = false, utc),
        )
        assertEquals("", ligneDEpisode(podcastEpisode(), avecAbonnement = false, utc))
    }

    @Test
    fun `chaque etat se dit, sauf celui qui se joue`() {
        assertNull(libelleDeLEtat(EtatDEpisode.Pret))
        assertEquals("Pas encore sur le serveur", libelleDeLEtat(EtatDEpisode.Absent))
        assertEquals("Le téléchargement a échoué", libelleDeLEtat(EtatDEpisode.EnEchec))
    }

    @Test
    fun `la ligne d'un abonnement compte ses episodes ou dit son echec`() {
        assertEquals("1 épisode", ligneDAbonnement(podcastChannel(episodes = 1)))
        assertEquals("12 épisodes", ligneDAbonnement(podcastChannel(episodes = 12)))
        assertEquals("Le serveur n'a pas pu lire ce flux", ligneDAbonnement(podcastChannel().copy(enErreur = true)))
    }

    @Test
    fun `la page attend la session, dit son absence ou l'autre serveur, puis se tait`() {
        val lue = PageDAbonnement(id = ID, detail = PodcastChannelDetail(podcastChannel(ID), emptyList()))

        assertEquals("Chargement de l'abonnement…", avisDeLaPage(lue, true, SessionStatus.Restoring) {}?.title)
        assertEquals("Aucune session serveur.", avisDeLaPage(lue, true, SessionStatus.Closed) {}?.title)
        assertEquals(
            "Cet abonnement vient d'un autre serveur.",
            avisDeLaPage(PageDAbonnement(id = ID, autreServeur = true), true, SessionStatus.Connected) {}?.title,
        )
        assertNull(avisDeLaPage(lue, true, SessionStatus.Connected) {})
        assertEquals(
            "la page d'un autre abonnement attend la sienne",
            "Chargement de l'abonnement…",
            avisDeLaPage(lue, false, SessionStatus.Connected) {}?.title,
        )
    }

    @Test
    fun `un echec sans rien a montrer se dit, une relecture qui echoue garde la liste`() {
        val echec = PageDAbonnement(id = ID, erreur = "Serveur injoignable.")
        assertEquals("Serveur injoignable.", avisDeLaPage(echec, true, SessionStatus.Connected) {}?.detail)

        val lue = echec.copy(detail = PodcastChannelDetail(podcastChannel(ID), emptyList()))
        assertNull(avisDeLaPage(lue, true, SessionStatus.Connected) {})
    }

    private companion object {
        const val ID = "abonnement-1"
    }
}
