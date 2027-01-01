package app.waveflow.data.remote

import app.waveflow.data.local.BibliothequeDuCatalogueEntity
import app.waveflow.data.local.RetraitsDuCatalogue

/**
 * La relève par le flux d'événements : elle rattrape les copies que leur
 * bibliothèque a dépassées (U14, C4, C6).
 */
internal class FluxDuCatalogue(private val lecture: LectureDuCatalogue) {

    private val dao = lecture.dao
    private val client = lecture.client

    /** @param tetes la tête du flux de chaque bibliothèque du compte. */
    suspend fun suivre(tetes: Map<String, Long>) {
        for (bibliotheque in dao.bibliotheques(lecture.compte)) {
            val tete = tetes[bibliotheque.id]
            val curseur = bibliotheque.curseur
            if (bibliotheque.releveDu || tete == null || curseur == null) continue
            when {
                tete < curseur -> perimer(bibliotheque)
                tete > curseur -> rattraper(bibliotheque, curseur)
            }
        }
    }

    /** La copie reste montrée, et un relevé complet l'attend. */
    private suspend fun perimer(bibliotheque: BibliothequeDuCatalogueEntity) {
        lecture.ecrire { dao.garder(bibliotheque.copy(perimee = true)) }
    }

    private suspend fun rattraper(bibliotheque: BibliothequeDuCatalogueEntity, depart: Long) {
        var curseur = depart
        var encore = true
        while (encore) {
            val page = page(bibliotheque, curseur) ?: return
            if (page.encore && page.suivant <= curseur) {
                throw ServerException.Unexpected("Le flux n'avance pas.")
            }
            appliquer(bibliotheque, page)
            curseur = page.suivant
            encore = page.encore
        }
    }

    /**
     * @return `null` si le flux ne se suit plus : son curseur est trop ancien
     *   (`409`), ou le compte n'est plus de la bibliothèque (`404`), que la
     *   prochaine liste des bibliothèques retirera.
     */
    private suspend fun page(bibliotheque: BibliothequeDuCatalogueEntity, apres: Long): PageDuFlux? = try {
        val mesure = lecture.mesure(Transfert())
        lecture.demander(mesure) { client.flux(it, bibliotheque.id, apres, mesure) }
    } catch (refus: ServerException.Rejected) {
        when (refus.httpCode) {
            CONFLIT -> perimer(bibliotheque)
            INTROUVABLE -> Unit
            else -> throw refus
        }
        null
    }

    /**
     * Relit ce que [page] nomme, puis l'écrit avec son curseur. Seule la
     * dernière action sur une entité compte : la fiche relue porte déjà les
     * autres.
     */
    private suspend fun appliquer(bibliotheque: BibliothequeDuCatalogueEntity, page: PageDuFlux) {
        val copie = checkNotNull(bibliotheque.copie)
        val dernieres = page.events.associateBy { it.sorte to it.id }.values
        fun nommes(sorte: String) = dernieres.filter { it.sorte == sorte }
        fun aRelire(sorte: String) = nommes(sorte).filter { it.action != RETRAIT }.map { it.id }

        val demande = FichesDemandees(aRelire(TITRE), aRelire(ALBUM), aRelire(ARTISTE))
        val fiches = completer(bibliotheque, copie, relire(demande), demande)
        val lignes = fiches.pourLaCopie(bibliotheque, copie)
        // Une entité nommée dont aucune fiche ne revient n'est plus au compte :
        // un `delete`, ou un titre devenu un autre fichier d'un autre (C2).
        val retraits = RetraitsDuCatalogue(
            titres = nommes(TITRE).map { it.id } - lignes.titres.map { it.id }.toSet(),
            albums = nommes(ALBUM).map { it.id } - lignes.albums.map { it.id }.toSet(),
            artistes = nommes(ARTISTE).map { it.id } - lignes.artistes.map { it.id }.toSet(),
        )
        // Toutes les actions, et non la dernière de chaque titre : un fichier
        // parti puis revenu a pu sortir d'une playlist entre les deux (HO4 de
        // `docs/hors-ligne.md`).
        val disparus = page.events.filter { it.sorte == TITRE && it.action == RETRAIT }.mapTo(mutableSetOf()) { it.id }
        lecture.ecrire {
            if (disparus.isNotEmpty()) lecture.musique.noterLesDisparitions(lecture.compte, disparus)
            dao.appliquer(bibliotheque.copy(curseur = page.suivant), lignes, retraits, derniere = !page.encore)
        }
    }

    /**
     * Ajoute à [fiches] les albums et les artistes qu'elles citent et que la
     * copie n'a pas : le serveur peut n'annoncer qu'un titre qui revient (C4).
     *
     * La boucle finit : [relire] ne rend que ce qu'on lui demande. Les titres
     * ne changent donc pas, ni les albums qu'ils citent, ni leurs artistes.
     */
    private suspend fun completer(
        bibliotheque: BibliothequeDuCatalogueEntity,
        copie: Long,
        fiches: FichesRecues,
        demande: FichesDemandees,
    ): FichesRecues {
        var completes = fiches
        val albumsDemandes = demande.albums.toMutableSet()
        val artistesDemandes = demande.artistes.toMutableSet()
        while (true) {
            val titres = completes.titres.filter { it.versionDe == null }
            val albums = titres.mapNotNullTo(mutableSetOf()) { it.albumId } - albumsDemandes
            val artistes = titres.flatMapTo(mutableSetOf()) { it.artistes + it.autresCredits }
                .plus(completes.albums.flatMap { it.artistes }) - artistesDemandes
            val manquants = FichesDemandees(
                albums = (albums - dao.albumsPresents(bibliotheque.compte, copie, albums)).toList(),
                artistes = (artistes - dao.artistesPresents(bibliotheque.compte, copie, artistes)).toList(),
            )
            if (manquants.vide) return completes
            albumsDemandes += manquants.albums
            artistesDemandes += manquants.artistes
            val relues = relire(manquants)
            completes = completes.copy(
                albums = completes.albums + relues.albums,
                artistes = completes.artistes + relues.artistes,
            )
        }
    }

    /** Les fiches de [demande], et elles seules, par tranches que le serveur accepte. */
    private suspend fun relire(demande: FichesDemandees): FichesRecues {
        val titres = demande.titres.chunked(VolumeDuReleve.PAGE)
        val albums = demande.albums.chunked(VolumeDuReleve.PAGE)
        val artistes = demande.artistes.chunked(VolumeDuReleve.PAGE)
        var recues = FichesRecues()
        repeat(maxOf(titres.size, albums.size, artistes.size)) { rang ->
            val tranche = FichesDemandees(
                titres.getOrElse(rang) { emptyList() },
                albums.getOrElse(rang) { emptyList() },
                artistes.getOrElse(rang) { emptyList() },
            )
            val mesure = lecture.mesure(Transfert())
            val fiches = lecture.demander(mesure) { client.fiches(it, tranche, mesure) }.parmi(tranche)
            recues = FichesRecues(
                recues.titres + fiches.titres,
                recues.albums + fiches.albums,
                recues.artistes + fiches.artistes,
            )
        }
        return recues
    }

    /** Ces fiches, sans celles que [demande] ne nomme pas : elles en feraient relire d'autres, sans fin. */
    private fun FichesRecues.parmi(demande: FichesDemandees) = FichesRecues(
        titres = titres.filter { it.id in demande.titres },
        albums = albums.filter { it.id in demande.albums },
        artistes = artistes.filter { it.id in demande.artistes },
    )

    private companion object {
        const val CONFLIT = 409
        const val INTROUVABLE = 404
        const val TITRE = "track"
        const val ALBUM = "album"
        const val ARTISTE = "artist"
        const val RETRAIT = "delete"
    }
}
