package app.waveflow.horsligne

import android.util.Log
import app.waveflow.data.local.DepartDAlbumEntity
import app.waveflow.data.local.EtatDePiste
import app.waveflow.data.local.FicheGardee
import app.waveflow.data.local.GesteEntity
import app.waveflow.data.local.HorsLigneDao
import app.waveflow.data.local.ListeDuJournalEntity
import app.waveflow.data.local.PhotoDesGestes
import app.waveflow.data.local.PisteGardeeEntity
import app.waveflow.data.local.enPistes
import app.waveflow.data.local.etatLu
import app.waveflow.data.remote.PlaylistRelue
import app.waveflow.model.StreamRendering
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * Ce que le serveur dit d'une piste gardée.
 *
 * @property version le fichier à télécharger ; `null` si la réponse n'en dit
 *   pas assez pour le nommer : la piste existe, et rien d'elle ne change.
 * @property versionDe la piste dont celle-ci est une autre version.
 */
internal data class FicheDuSuivi(
    val albumId: String?,
    val versionDe: String?,
    val disque: Int?,
    val numero: Int?,
    val version: VersionDuServeur?,
) {
    val bibliotheque: String? get() = version?.fiche?.bibliotheque
}

/**
 * La réponse entière à un [LotDuSuivi].
 *
 * @property albums le nombre de titres de chaque album rendu ; `null` s'il ne le dit pas.
 */
internal class LotRelu(
    val demande: LotDuSuivi,
    val titres: Map<String, FicheDuSuivi>,
    val albums: Map<String, Int?>,
)

/** Ce que le moteur prête au suivi, sous son verrou et pour le temps d'une écriture. */
internal class AccesDuSuivi(
    val dao: HorsLigneDao,
    val magasin: MagasinHorsLigne,
    /** Efface les octets de lignes déjà oubliées, sauf ceux que tient le lecteur (HO36). */
    val oublier: suspend (List<PisteGardeeEntity>) -> Unit,
    /** Fait repartir une piste sans copie entière sous le fichier d'à présent (HO24). */
    val changerDeVersion: suspend (PisteGardeeEntity, VersionDuServeur) -> Unit,
    /** Remet dans la file une piste laissée en échec. */
    val remettreEnFile: suspend (PisteGardeeEntity) -> Unit,
    /** La playlist vient d'être relue : son contenu est en avance sur la relève du journal en cours. */
    val relueEnAvance: (playlist: String) -> Unit,
)

/** Comment finit un passage du suivi. */
internal enum class IssueDuPassage {
    FAIT,

    /** Une liste plus récente est arrivée pendant ce temps : le passage est à refaire. */
    A_REFAIRE,

    /** Une écriture n'a pas pu se faire : ce qu'elle portait attend la relève suivante. */
    NON_ECRIT,
}

/**
 * Le suivi de la musique gardée (HO3 à HO5, HO31 et HO33 de
 * `docs/hors-ligne.md`) : après une relève, ce qui s'est ajouté se télécharge,
 * ce qui est prouvé retiré s'efface, un fichier modifié se remplace.
 *
 * Il lit d'abord, hors du verrou du moteur, puis écrit geste par geste, sous ce
 * verrou, en reprenant chaque preuve. Une panne de lecture arrête le passage
 * avant toute écriture ; interrompu entre deux gestes, il reprend à la relève
 * suivante.
 *
 * @param etatDesPlaylists se lit sous le verrou du moteur.
 * @param sousLeVerrou fait une écriture si la session est relue et son compte
 *   toujours celui-là ; faux sinon, ou si la base l'a refusée.
 */
internal class Suivi(
    private val serveur: ServeurHorsLigne,
    private val maintenant: () -> Long,
    private val etatDesPlaylists: EtatDesPlaylists,
    private val sousLeVerrou: suspend (compte: String, ecriture: suspend AccesDuSuivi.() -> Unit) -> Boolean,
) {

    /**
     * Un passage pour [compte].
     *
     * @param tetes voir [aRelire].
     * @throws Exception la panne de la lecture, sans l'adresse du serveur.
     */
    suspend fun passer(compte: String, tetes: Map<String, Long>?): IssueDuPassage {
        var lue: PhotoDesGestes? = null
        val photographie = sousLeVerrou(compte) {
            val photo = dao.photo(compte)
            val reculs = if (tetes == null) emptyList() else photo?.reculs(tetes).orEmpty()
            lue = if (reculs.isEmpty()) {
                photo
            } else {
                // Ce qu'on avait vu des playlists date d'avant la sauvegarde.
                dao.repartirDUneSauvegarde(compte, reculs)
                dao.photo(compte)
            }
        }
        if (!photographie) return IssueDuPassage.NON_ECRIT
        val photo = lue
        val plan = photo?.aRelire(tetes, maintenant())
        if (plan == null || plan.vide) return IssueDuPassage.FAIT

        val debut = maintenant()
        val reponse = Reponse(debut, plan.lots.map { serveur.relire(compte, it) })
        val playlists = plan.playlists.map { geste ->
            geste to if (plan.complet) relirePlaylist(photo, geste, plan.suivies, reponse) else null
        }
        val fiches = photo.pistes.associate { it.pisteId to it.fiche }
        val albums = plan.albums.map { it to relireAlbum(photo, fiches, it, reponse) }
        return ecrire(photo, plan, reponse, playlists, albums)
    }

    /** Les écritures d'un passage, une par geste ou par poignée de pistes. Le retour est celui de [passer]. */
    private suspend fun ecrire(
        photo: PhotoDesGestes,
        plan: PlanDuSuivi,
        reponse: Reponse,
        playlists: List<Pair<GesteEntity, PlaylistRelue?>>,
        albums: List<Pair<GesteEntity, List<String>?>>,
    ): IssueDuPassage {
        val compte = photo.compte
        var ecrit = true
        // Faux aussi tant qu'un fichier qui a changé se transfère encore : les têtes attendent.
        var complet = true
        var depassee = false
        for ((geste, relue) in playlists) {
            val ecrite = sousLeVerrou(compte) {
                if (!suivrePlaylist(geste, photo.listes[geste.id], plan.suivies, reponse, relue)) depassee = true
            }
            ecrit = ecrite && ecrit
        }
        for ((geste, page) in albums) {
            ecrit = sousLeVerrou(compte) { suivreAlbum(geste, reponse, page) } && ecrit
        }
        for (pistes in reponse.demandees.chunked(PAR_ECRITURE)) {
            ecrit = sousLeVerrou(compte) {
                pistes.forEach { complet = suivrePiste(compte, it, reponse.titres[it]) && complet }
            } && ecrit
        }
        val issue = issueDe(depassee, ecrit)
        if (issue == IssueDuPassage.FAIT && complet) retenirLesTetes(photo, plan)
        return issue
    }

    private fun issueDe(depassee: Boolean, ecrit: Boolean) = when {
        depassee -> IssueDuPassage.A_REFAIRE
        ecrit -> IssueDuPassage.FAIT
        else -> IssueDuPassage.NON_ECRIT
    }

    private suspend fun retenirLesTetes(photo: PhotoDesGestes, plan: PlanDuSuivi) {
        if (plan.suivis.isEmpty()) return
        val _ = sousLeVerrou(photo.compte) {
            // Un geste fait depuis la photo n'a pas été relu.
            val memes = dao.gestesDe(photo.compte).map { it.id } == photo.gestes.map { it.id }
            if (memes) dao.rangerLesSuivis(plan.suivis)
        }
    }

    /** Toutes les réponses d'un passage, demandées après [debut]. */
    private class Reponse(val debut: Long, val lots: List<LotRelu>) {
        val demandees: List<String> = lots.flatMap { it.demande.titres }
        val titres: Map<String, FicheDuSuivi> = buildMap { lots.forEach { putAll(it.titres) } }

        /** Ceux qu'un lot a rendus, et le nombre de leurs titres. */
        val albums: Map<String, Int?> = buildMap { lots.forEach { putAll(it.albums) } }

        /** Vrai si [album] est dans la même réponse que [piste]. */
        fun ensemble(piste: String, album: String): Boolean =
            lots.any { piste in it.titres && album in it.albums }
    }

    /**
     * La playlist telle qu'elle est à présent, si une de ses pistes a l'air
     * retirée ou si le journal l'a perdue de vue ; `null` sans elle.
     */
    private suspend fun relirePlaylist(
        photo: PhotoDesGestes,
        geste: GesteEntity,
        suivies: Set<String>,
        reponse: Reponse,
    ): PlaylistRelue? {
        val liste = photo.listes.getValue(geste.id)
        val absentes = photo.contenus[geste.id].orEmpty().toSet() - liste.pistes.orEmpty().enPistes().toSet()
        val vues = liste.vues.enPistes().toSet()
        val jugeable = liste.auBout && absentes.any { it in vues && reponse.titres[it]?.bibliotheque in suivies }
        if (liste.pistes != null && !jugeable) return null
        return serveur.playlist(photo.compte, geste.cibleId)
    }

    /**
     * Les pistes de l'album dans l'ordre de sa page, si ses fiches ne suffisent
     * pas à dire que rien n'a bougé ; `null` sans elle.
     */
    private suspend fun relireAlbum(
        photo: PhotoDesGestes,
        fiches: Map<String, FicheGardee?>,
        geste: GesteEntity,
        reponse: Reponse,
    ): List<String>? {
        if (geste.cibleId !in reponse.albums) return null
        val contenu = photo.contenus[geste.id].orEmpty().distinct()
        val dedans = contenu.filter { reponse.titres[it]?.estDans(geste.cibleId) == true }
        val dehors = contenu.any { reponse.titres[it]?.estDans(geste.cibleId) == false }
        val deplacees = dedans.any { piste ->
            val relue = reponse.titres.getValue(piste)
            fiches[piste]?.let { it.disque != relue.disque || it.numero != relue.numero } == true
        }
        // Autant de titres que l'album en compte, tous à lui : ce sont les siens.
        if (reponse.albums[geste.cibleId] == dedans.size && !dehors && !deplacees) return null
        return serveur.album(photo.compte, geste.cibleId)
    }

    /** Vrai si sa page de [album] la montre : les versions préférées seulement. */
    private fun FicheDuSuivi.estDans(album: String): Boolean = albumId == album && versionDe == null

    // Les écritures, chacune sous le verrou du moteur

    /** @return faux si une autre liste est arrivée depuis [lue]. */
    private suspend fun AccesDuSuivi.suivrePlaylist(
        geste: GesteEntity,
        lue: ListeDuJournalEntity?,
        suivies: Set<String>,
        reponse: Reponse,
        relue: PlaylistRelue?,
    ): Boolean {
        val actuel = dao.geste(geste.id) ?: return true
        // Avant la liste : une écriture ne quitte la file qu'une fois notée celle qui la porte.
        val enAttente = etatDesPlaylists.ecritureEnAttente(geste.compte, geste.cibleId)
        val connue = etatDesPlaylists.dateConnue(geste.compte, geste.cibleId)
        val enBase = dao.liste(geste.id)
        if (enBase == null || enBase != lue) return false
        val contenu = dao.contenuDe(geste.id)
        val derniere = enBase.pistes?.enPistes()
        val absentes = contenu.toSet() - derniere.orEmpty().toSet()
        when {
            // Relue faute de liste, elle dit ce qui s'ajoute, et ne prouve aucun retrait.
            // Ce qu'elle montre compte comme vu : une liste d'après peut le dire retiré.
            derniere == null -> if (relue != null) {
                ajuster(actuel, contenu, relue.titres, parties = emptySet(), reponse)
                val vues = enBase.vues.enPistes().toSet() + relue.titres
                dao.rangerLaListe(enBase.copy(vues = vues.joinToString(" "), jugee = true))
                relueEnAvance(geste.cibleId)
            }
            // Elle porte une piste que sa dernière liste n'a plus, ou elle date d'avant : le serveur a reculé (HO4).
            relue != null && (relue.estAvant(connue) || absentes.any { it in relue.titres }) ->
                dao.oublierCeQuOnAVu(geste.id)
            else -> {
                val indice = Indice.HorsDeLaListe(lue, enBase, relue, connue, enAttente, suivies)
                appliquerLaListe(actuel, contenu, indice, reponse)
                dao.rangerLaListe(enBase.copy(jugee = true))
            }
        }
        return true
    }

    private suspend fun AccesDuSuivi.appliquerLaListe(
        geste: GesteEntity,
        contenu: List<String>,
        indice: Indice.HorsDeLaListe,
        reponse: Reponse,
    ) {
        val derniere = indice.enBase?.pistes.orEmpty().enPistes()
        val connues = contenu.toSet()
        val absentes = connues - derniere.toSet()
        val parties = absentes.filterTo(mutableSetOf()) {
            preuveDuRetrait(Constat(it, reponse.titres[it], indice)) == Verdict.PARTIE
        }
        // Une piste que le serveur ne rend pas ne se téléchargerait pas : elle attend d'être rendue.
        val serveur = derniere.filter { it in connues || reponse.titres[it]?.version != null }
        ajuster(geste, contenu, serveur, parties, reponse)
    }

    private suspend fun AccesDuSuivi.suivreAlbum(geste: GesteEntity, reponse: Reponse, page: List<String>?) {
        val actuel = dao.geste(geste.id) ?: return
        val introuvable = geste.cibleId !in reponse.albums
        if (actuel.introuvable != introuvable) dao.modifierLeGeste(actuel.copy(introuvable = introuvable))
        val contenu = dao.contenuDe(geste.id)
        val avant = dao.departsDuGeste(geste.id).associateBy { it.pisteId }
        val instant = maintenant()
        val versions = contenu.any { reponse.titres[it]?.versionDe != null }
        val entieres = if (versions) entieres(actuel, contenu, reponse) else emptySet()
        val dansLaPage = page?.toSet()
        val parties = mutableSetOf<String>()
        val departs = mutableListOf<DepartDAlbumEntity>()
        for (piste in contenu.toSet()) {
            val rendue = reponse.titres[piste]
            val indice = Indice.HorsDeLAlbum(
                album = geste.cibleId,
                albumRendu = reponse.ensemble(piste, geste.cibleId),
                page = dansLaPage,
                depart = avant[piste],
                prefereesEntieres = entieres,
                relueLe = reponse.debut,
            )
            when (preuveDuRetrait(Constat(piste, rendue, indice))) {
                Verdict.RESTE -> Unit
                Verdict.PARTIE -> parties += piste
                Verdict.A_CONFIRMER -> {
                    val album = rendue?.albumId?.takeIf { it != geste.cibleId }
                    // Une horloge qui a reculé repart d'à présent.
                    val depuis = avant[piste]?.takeIf { it.album == album && it.vueLeMs <= instant }?.vueLeMs
                    departs += DepartDAlbumEntity(geste.id, piste, depuis ?: instant, album)
                }
            }
        }
        if (page != null) ajuster(actuel, contenu, page, parties, reponse)
        if (departs.toSet() != avant.values.toSet()) {
            dao.oublierLesDeparts(geste.id)
            dao.insererDeparts(departs)
        }
    }

    /** Les pistes de [contenu] gardées, entières sur le disque, et que le serveur met dans l'album de [geste]. */
    private suspend fun AccesDuSuivi.entieres(
        geste: GesteEntity,
        contenu: List<String>,
        reponse: Reponse,
    ): Set<String> = contenu.toSet()
        .filter { reponse.titres[it]?.estDans(geste.cibleId) == true }
        .filterTo(mutableSetOf()) { piste ->
            dao.pistesDe(geste.compte, piste).any { ligne ->
                val cle = ligne.cle
                val taille = ligne.taille
                ligne.etatLu == EtatDePiste.GARDEE && cle != null && taille != null &&
                    withContext(Dispatchers.IO) { magasin.estEntiere(cle, taille) }
            }
        }

    /** Donne à [geste] le contenu que dit [serveur], sans [parties]. */
    private suspend fun AccesDuSuivi.ajuster(
        geste: GesteEntity,
        avant: List<String>,
        serveur: List<String>,
        parties: Set<String>,
        reponse: Reponse,
    ) {
        val contenu = fusionner(avant, serveur, parties)
        if (contenu == avant) return
        val nouvelles = (contenu.toSet() - avant.toSet()).map { piste ->
            // Sans accord pour les données mobiles : celui du geste ne valait que pour lui (HO15).
            val ligne = PisteGardeeEntity(
                compte = geste.compte,
                pisteId = piste,
                rendu = StreamRendering.FORMAT_ORIGINAL,
            )
            reponse.titres[piste]?.version?.let(ligne::avec) ?: ligne
        }
        oublier(dao.ajuster(geste, contenu, nouvelles, parties))
    }

    /**
     * Ce que le serveur dit d'une piste gardée, quel que soit le geste qui la demande.
     *
     * @return faux si un transfert en route finit un fichier déjà dépassé : la
     *   piste est à relire à la relève suivante.
     */
    private suspend fun AccesDuSuivi.suivrePiste(compte: String, piste: String, rendue: FicheDuSuivi?): Boolean {
        for (ligne in dao.pistesDe(compte, piste)) {
            if (ligne.introuvable != (rendue == null)) dao.modifier(ligne.copy(introuvable = rendue == null))
        }
        val version = rendue?.version ?: return true
        val lignes = dao.pistesDe(compte, piste)
        val gardee = lignes.lastOrNull { it.etatLu == EtatDePiste.GARDEE && it.cle != null }
        val autres = lignes.filter { it.id != gardee?.id }
        when {
            gardee == null -> autres.forEach { rafraichir(it, version) }
            gardee.empreinte == version.empreinte -> {
                rafraichir(gardee, version)
                // Le fichier est revenu à celui qu'on a : rien ne le remplace plus.
                if (autres.isNotEmpty()) {
                    dao.retirerPistes(autres)
                    oublier(autres)
                }
            }
            autres.isNotEmpty() -> autres.forEach { rafraichir(it, version) }
            // L'ancienne copie se joue jusqu'à ce que celle-ci soit entière (HO33).
            else -> {
                val nouvelle = PisteGardeeEntity(compte = compte, pisteId = piste, rendu = gardee.rendu)
                dao.insererPistes(listOf(nouvelle.avec(version)))
            }
        }
        return autres.none { it.etatLu == EtatDePiste.EN_COURS && it.empreinte != version.empreinte }
    }

    /** Met à jour la fiche de [ligne], ou la fait repartir si son fichier a changé. */
    private suspend fun AccesDuSuivi.rafraichir(ligne: PisteGardeeEntity, version: VersionDuServeur) {
        if (ligne.cle == null &&
            (ligne.etatLu != EtatDePiste.ECHEC || ligne.empreinte in setOf(null, version.empreinte))
        ) {
            // Sa fiche se lira à son tour ; en échec, le même fichier échouerait de même.
            reprendre(ligne)
            return
        }
        if (ligne.empreinte != version.empreinte) {
            // En route, elle finit d'abord : entière, elle se remplacera comme une autre.
            if (ligne.etatLu != EtatDePiste.EN_COURS) changerDeVersion(ligne.copy(essais = 0), version)
            return
        }
        val jour = when {
            ligne.fiche == version.fiche -> ligne
            // La pochette peut changer : l'accord du téléchargement ne valait pas pour elle (HO15).
            ligne.etatLu == EtatDePiste.GARDEE -> ligne.copy(fiche = version.fiche, accordMobile = false)
            else -> ligne.copy(fiche = version.fiche)
        }
        if (jour != ligne) {
            dao.modifier(jour)
            if (jour.etatLu == EtatDePiste.GARDEE) consigner(jour)
        }
        reprendre(jour)
    }

    /** Une piste qu'on avait laissée, faute de la trouver, revient. */
    private suspend fun AccesDuSuivi.reprendre(ligne: PisteGardeeEntity) {
        if (ligne.etatLu != EtatDePiste.ECHEC || ligne.cause != RaisonDEchec.INTROUVABLE.name) return
        remettreEnFile(ligne)
    }

    /**
     * Récrit la fiche dans l'index de Media3, d'où elle se relirait si la base
     * se perdait (HO11). Un échec n'arrête rien : le démarrage la récrit.
     */
    private suspend fun AccesDuSuivi.consigner(ligne: PisteGardeeEntity) {
        val demande = ligne.demande(ligne.remise.orEmpty()) ?: return
        try {
            withContext(Dispatchers.IO) { magasin.consigner(demande, entiere = true) }
        } catch (panne: IOException) {
            val _ = Log.w(TAG, "Fiche non consignée, au prochain démarrage", panne)
        }
    }

    private companion object {
        const val TAG = "SuiviHorsLigne"

        /** Une écriture courte : un geste de l'utilisateur ne l'attend pas longtemps. */
        const val PAR_ECRITURE = 50
    }
}
