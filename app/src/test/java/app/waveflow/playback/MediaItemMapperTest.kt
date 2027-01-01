package app.waveflow.playback

import androidx.core.net.toUri
import app.waveflow.model.StreamQuality
import app.waveflow.model.StreamRendering
import app.waveflow.testing.remoteSong
import app.waveflow.testing.song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * La traduction vers Media3, et surtout la distinction des sources.
 *
 * Robolectric pour disposer d'un vrai `android.net.Uri`.
 */
@RunWith(RobolectricTestRunner::class)
class MediaItemMapperTest {

    @Test
    fun `une piste locale garde son identifiant MediaStore`() {
        val item = song(id = 42L, title = "Ciel Bas").toMediaItem()

        assertEquals(42L, item.localSongId)
        assertEquals(TrackSource.Local, item.toPlayingTrack().source)
        assertEquals("Ciel Bas", item.toPlayingTrack().title)
    }

    @Test
    fun `un artiste ou un album sans tag n'est pas publie sous le nom du MediaStore`() {
        // La session montre ces métadonnées à tout le système : ni le
        // « <unknown> » du MediaStore, ni un libellé d'écran pris pour un nom.
        listOf("<unknown>", " ", null).forEach { tag ->
            val item = song(id = 1L, artist = tag, album = tag).toMediaItem()

            assertNull("artiste « $tag »", item.mediaMetadata.artist)
            assertNull("album « $tag »", item.mediaMetadata.albumTitle)
        }
    }

    @Test
    fun `un artiste et un album tagues sont publies tels quels`() {
        val item = song(id = 1L, artist = "Aurore", album = "Nuit Blanche").toMediaItem()

        assertEquals("Aurore", item.mediaMetadata.artist.toString())
        assertEquals("Nuit Blanche", item.mediaMetadata.albumTitle.toString())
    }

    @Test
    fun `une piste distante n'est pas prise pour une piste locale`() {
        // Sans préfixe de source, un UUID rendrait `null` à la conversion en
        // Long — indiscernable d'une piste locale non résolue.
        val item = remoteSong(id = "c07f8d98").toMediaItem()

        assertNull(item.localSongId)
        assertEquals(TrackSource.Remote, item.toPlayingTrack().source)
    }

    @Test
    fun `un identifiant distant purement numerique reste distant`() {
        // Le cas qui piège : `"1234"` se convertit en Long sans erreur.
        val item = remoteSong(id = "1234").toMediaItem()

        assertNull(item.localSongId)
        assertEquals(TrackSource.Remote, item.toPlayingTrack().source)
    }

    @Test
    fun `l'URI d'une piste distante n'est pas joignable telle quelle`() {
        // C'est un marqueur : le frapper au moment de bâtir la file périmerait
        // les tickets des derniers morceaux avant qu'on ne les atteigne.
        val item = remoteSong(id = "c07f8d98").toMediaItem()

        val uri = item.localConfiguration?.uri
        assertEquals("waveflow", uri?.scheme)
        assertEquals("c07f8d98", uri?.let { trackIdOfRemoteUri(it) })
    }

    @Test
    fun `une URI locale n'est pas prise pour une piste a resoudre`() {
        val uri = "content://media/external/audio/media/42".toUri()

        assertNull(trackIdOfRemoteUri(uri))
    }

    @Test
    fun `l'identite d'une piste distante est la meme des deux cotes`() {
        // L'écran s'en sert pour souligner la ligne en cours sans construire de
        // MediaItem : les deux doivent coïncider.
        val remote = remoteSong(id = "c07f8d98")

        assertEquals(remote.mediaId, remote.toMediaItem().toPlayingTrack().mediaId)
    }

    @Test
    fun `un debit qui ne decrit rien n'entre pas dans la cle`() {
        // Zéro n'est pas un rendu : le laisser dans la clé ouvrirait une
        // seconde entrée de cache pour ce que le serveur sert déjà sous
        // l'absence de débit.
        val sansDebit = cacheKeyOf(COMPTE, "piste", "raw")

        assertEquals(sansDebit, cacheKeyOf(COMPTE, "piste", "raw", bitrate = 0))
        assertEquals(sansDebit, cacheKeyOf(COMPTE, "piste", "raw", bitrate = -1))
        assertNotEquals(sansDebit, cacheKeyOf(COMPTE, "piste", "raw", bitrate = 128))
    }

    @Test
    fun `sans compte ouvert une piste n'a pas de cle, et ne se range nulle part`() {
        val item = remoteSong(id = "c07f8d98").toMediaItem().pourLaFile(StreamRendering.ORIGINAL, CopiesGardees(null))

        assertNull(compteOfRemoteUri(item.localConfiguration!!.uri))
        assertNull(item.localConfiguration?.customCacheKey)
    }

    @Test
    fun `une piste entre en file sous le compte ouvert, et non sous celui qu'elle portait`() {
        // Un contrôleur peut renvoyer une piste lue dans la file d'un autre compte.
        val item = remoteSong(id = "a").toMediaItem()
            .pourLaFile(StreamRendering.ORIGINAL, CopiesGardees("autre", mapOf("a" to "autre:a:raw:e1")))
            .pourLaFile(StreamRendering.ORIGINAL, CopiesGardees(COMPTE))
        val config = item.localConfiguration!!

        assertEquals(COMPTE, compteOfRemoteUri(config.uri))
        assertNull(copieOfRemoteUri(config.uri))
        assertEquals("remote:$COMPTE:a:raw", config.customCacheKey)
    }

    @Test
    fun `une piste dont la copie est gardee la joue, sans rendu ni decalage`() {
        // HO25 et HO26 : ni la qualité choisie, ni un saut, n'en font un flux.
        val cle = "$COMPTE:a:raw:e1"
        val gardee = remoteSong(id = "a").toMediaItem()
            .pourLaFile(StreamRendering("opus", 96), CopiesGardees(COMPTE, mapOf("a" to cle)))

        for (item in listOf(
            gardee,
            gardee.withRendering(StreamRendering("opus", 160)),
            gardee.withStreamOffset(30_000L),
        )) {
            val config = item.localConfiguration!!
            assertEquals(cle, copieOfRemoteUri(config.uri))
            assertEquals(cle, config.customCacheKey)
            assertEquals(COMPTE, compteOfRemoteUri(config.uri))
            assertEquals(StreamRendering.ORIGINAL, renderingOfRemoteUri(config.uri))
            assertEquals(0L, streamOffsetOfRemoteUri(config.uri))
            assertFalse(item.isRemoteTranscode())
        }
    }

    @Test
    fun `le compte reste sur le marqueur quand le rendu ou le decalage change`() {
        val item = remoteSong(id = "a").toMediaItem()
            .pourLaFile(StreamRendering.ORIGINAL, CopiesGardees(COMPTE))
            .withRendering(StreamRendering("opus", 96))
            .withStreamOffset(30_000L)

        assertEquals(COMPTE, compteOfRemoteUri(item.localConfiguration!!.uri))
        assertEquals(30_000L, streamOffsetOfRemoteUri(item.localConfiguration!!.uri))
        assertEquals("remote:$COMPTE:a:opus:96", item.localConfiguration?.customCacheKey)
    }

    @Test
    fun `le rendu pose se relit sur le marqueur, et la cle dit le meme`() {
        // Les deux bouts de la chaîne : le cache nomme l'entrée d'après la clé,
        // le résolveur demande au serveur d'après le marqueur. S'ils ne disent
        // pas le même rendu, une version se range sous le nom d'une autre.
        StreamQuality.entries.forEach { qualite ->
            val rendu = qualite.rendering
            val item = remoteSong(id = "c07f8d98").toMediaItem().depuisLeServeur(COMPTE, rendu)
            val config = item.localConfiguration!!

            assertEquals(qualite.name, rendu, renderingOfRemoteUri(config.uri))
            assertEquals(
                qualite.name,
                cacheKeyOf(COMPTE, "c07f8d98", rendu.format, rendu.bitrate),
                config.customCacheKey,
            )
            assertEquals(qualite.name, "c07f8d98", trackIdOfRemoteUri(config.uri))
        }
    }

    @Test
    fun `reposer un rendu remplace le precedent`() {
        // Une piste remise en file après un changement de réglage : le marqueur
        // ne doit pas cumuler deux formats, dont le résolveur ne lirait que le
        // premier pendant que la clé dirait le second.
        val item = remoteSong(id = "a").toMediaItem()
            .depuisLeServeur(COMPTE, StreamRendering("opus", 96))
            .withRendering(StreamRendering("opus", 160))

        assertEquals(StreamRendering("opus", 160), renderingOfRemoteUri(item.localConfiguration!!.uri))
        assertEquals(cacheKeyOf(COMPTE, "a", "opus", 160), item.localConfiguration?.customCacheKey)
    }

    @Test
    fun `une piste locale ne recoit aucun rendu`() {
        // Elle ne passe pas par le serveur : un format sur son URI la rendrait
        // illisible, `content://` ne sachant qu'en faire.
        val avant = song(id = 42L).toMediaItem()

        assertEquals(avant, avant.withRendering(StreamRendering("opus", 96)))
    }

    @Test
    fun `les metadonnees d'une piste distante suivent jusqu'au lecteur`() {
        val track = remoteSong(
            id = "a",
            title = "Résonance",
            artist = "Bruit de Fond",
            album = "Écho",
            artworkUri = ARTWORK,
        ).toMediaItem().toPlayingTrack()

        assertEquals("Résonance", track.title)
        assertEquals("Bruit de Fond", track.artist)
        assertEquals("Écho", track.album)
        assertTrue(track.source == TrackSource.Remote)
    }

    @Test
    fun `une piste distante emporte sa pochette dans la metadonnee`() {
        // Cette assertion a longtemps affirmé l'inverse, au motif que la v2
        // n'exposait aucun point d'accès aux pochettes. Ce n'est plus vrai
        // depuis `/api/v2/artwork`, mais l'assertion, elle, est restée : elle
        // verrouillait l'omission au lieu de la signaler. La fixture par défaut
        // rendant `null` de toute façon, elle passait des deux côtés du
        // correctif — d'où une pochette obtenue par [ArtworkUrls] et posée ici.
        //
        // Tout ce qui lit la métadonnée de session en dépend, au-delà de nos
        // propres écrans : la notification, l'écran de verrouillage, et demain
        // Android Auto.
        val track = remoteSong(id = "a", artworkUri = ARTWORK).toMediaItem().toPlayingTrack()

        assertEquals(ARTWORK, track.artworkUri)
    }

    @Test
    fun `une piste distante sans pochette n'en invente pas`() {
        val track = remoteSong(id = "a", artworkUri = null).toMediaItem().toPlayingTrack()

        assertNull(track.artworkUri)
    }

    @Test
    fun `une piste distante emporte la duree du catalogue`() {
        // Un transcodage en direct n'annonce aucune durée : sans celle-ci, le
        // curseur resterait désactivé.
        val item = remoteSong(id = "a", durationMs = 245_000L).toMediaItem()

        assertEquals(245_000L, item.mediaMetadata.durationMs)
    }

    @Test
    fun `une duree inconnue du catalogue n'est pas inventee`() {
        val item = remoteSong(id = "a", durationMs = 0L).toMediaItem()

        assertNull(item.mediaMetadata.durationMs)
    }

    @Test
    fun `le decalage pose se relit sur le marqueur, sans toucher au rendu ni a la cle`() {
        val avant = remoteSong(id = "a").toMediaItem().withRendering(StreamRendering("opus", 96))

        val segment = avant.withStreamOffset(133_000L)
        val uri = segment.localConfiguration!!.uri

        assertEquals(133_000L, streamOffsetOfRemoteUri(uri))
        assertEquals(StreamRendering("opus", 96), renderingOfRemoteUri(uri))
        assertEquals("a", trackIdOfRemoteUri(uri))
        assertEquals(avant.localConfiguration?.customCacheKey, segment.localConfiguration?.customCacheKey)
    }

    @Test
    fun `revenir au debut rend le marqueur d'avant le segment`() {
        // C'est ce qui rend à la piste son cache : un marqueur qui garderait
        // une trace du segment ne serait plus celui sous lequel elle est rangée.
        val avant = remoteSong(id = "a").toMediaItem().withRendering(StreamRendering("opus", 96))

        val revenu = avant.withStreamOffset(133_000L).withStreamOffset(0L)

        assertEquals(avant, revenu)
    }

    @Test
    fun `l'original et une piste locale ne recoivent aucun decalage`() {
        // Le serveur refuse un décalage sur `raw`, et l'original se déplace par
        // plages ; une piste locale ne passe pas par le serveur.
        val original = remoteSong(id = "a").toMediaItem()
        val locale = song(id = 42L).toMediaItem()

        assertEquals(original, original.withStreamOffset(133_000L))
        assertEquals(locale, locale.withStreamOffset(133_000L))
    }

    @Test
    fun `seul un marqueur porte un decalage`() {
        // L'aiguillage hors du cache ne regarde que les marqueurs : une URL qui
        // n'en est pas un ne doit pas passer pour un segment.
        val url = "https://musique.test/api/v2/stream/ticket?format=opus&offset_ms=133000".toUri()

        assertEquals(0L, streamOffsetOfRemoteUri(url))
    }

    @Test
    fun `reposer un rendu efface le decalage`() {
        // Une piste qui entre dans la file part du début.
        val item = remoteSong(id = "a").toMediaItem()
            .withRendering(StreamRendering("opus", 96))
            .withStreamOffset(133_000L)
            .withRendering(StreamRendering("opus", 96))

        assertEquals(0L, streamOffsetOfRemoteUri(item.localConfiguration!!.uri))
    }

    private companion object {
        val ARTWORK = "https://serveur.test/api/v2/artwork/1f2e3d".toUri()
        const val COMPTE = "0c0a"
    }
}
