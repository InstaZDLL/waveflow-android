package app.waveflow.data.remote

import android.net.Uri
import android.util.Log
import app.waveflow.data.local.BibliothequeDuCatalogueEntity
import app.waveflow.data.local.CatalogueDao
import app.waveflow.data.local.CopieDuCompte
import app.waveflow.data.local.TitreDuCatalogueEntity
import app.waveflow.data.local.identifiantsDe
import app.waveflow.model.RemoteAlbum
import app.waveflow.model.RemoteArtist
import app.waveflow.model.RemoteReplayGain
import app.waveflow.model.RemoteSong
import app.waveflow.model.ServerSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.retryWhen

/** Un titre de la copie. [fullHash] est l'empreinte de son fichier préféré (C2). */
data class TitreDeLaCopie(val titre: RemoteSong, val bibliotheque: String, val fullHash: String?)

/** Un album de la copie, et le nombre de ses titres qu'elle porte. */
data class AlbumDeLaCopie(
    val album: RemoteAlbum,
    val bibliotheque: String,
    val ajouteLeMs: Long?,
    val titres: Int,
)

/**
 * Un artiste de la copie. [titres] ne compte que ses crédits d'artiste : zéro
 * pour qui n'est que compositeur ou producteur (C3).
 */
data class ArtisteDeLaCopie(val artiste: RemoteArtist, val bibliotheque: String, val titres: Int)

/** Ce que la copie du compte ouvert donne à montrer. */
sealed interface ContenuDuCatalogue {

    /** La session ou la copie se lit encore. */
    data object Chargement : ContenuDuCatalogue

    data object SansSession : ContenuDuCatalogue

    /** La copie ne se lit pas sur ce téléphone. */
    data class Illisible(val session: SessionDesignee) : ContenuDuCatalogue

    /**
     * Les bibliothèques copiées de [session], sans ordre : le tri est celui
     * des listes (U8). Vide tant qu'aucun relevé n'a abouti (U13).
     *
     * @property bibliotheques celles que ces lignes couvrent, même si elles
     *   n'en ont aucune : la recherche n'interroge le serveur que pour les
     *   autres (U21).
     */
    data class Pret(
        val session: SessionDesignee,
        val titres: List<TitreDeLaCopie>,
        val albums: List<AlbumDeLaCopie>,
        val artistes: List<ArtisteDeLaCopie>,
        val bibliotheques: Set<String>,
    ) : ContenuDuCatalogue
}

/**
 * La copie du catalogue du compte ouvert, pour les écrans
 * (`docs/bibliotheque-unifiee.md`, U7 et U13).
 *
 * Elle ne se lit que par la session ouverte : une session qui se ferme ou
 * change retire ce qu'elle montrait avant que la suivante se lise, que les
 * données du compte soient effacées ou non (C1).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CatalogueDuServeur internal constructor(
    private val dao: CatalogueDao,
    private val session: ServerSessionRepository,
    private val releve: ReleveDuCatalogue,
    private val http: ServerHttp,
) {

    private val designee: Flow<SessionDesignee?> =
        session.session.map { session.designee() }.distinctUntilChanged()

    /** L'état de la copie, pour l'avis de la Bibliothèque. */
    val etat: Flow<EtatDuCatalogue> = designee.flatMapLatest { ouverte ->
        if (ouverte == null) {
            releve.liaison.map { EtatDuCatalogue(liaison = it.liaison) }
        } else {
            combine(bibliothequesDe(ouverte), releve.memoire, releve.liaison) { bibliotheques, memoire, liaison ->
                etatDe(ouverte, bibliotheques, memoire, liaison.liaison)
            }
        }
    }.distinctUntilChanged()

    /** Ce que la copie montre ; se relit quand un relevé ou une relève y change quelque chose. */
    val contenu: Flow<ContenuDuCatalogue> = combine(session.restored, designee) { relue, ouverte ->
        relue to ouverte
    }.distinctUntilChanged().flatMapLatest { (relue, ouverte) ->
        when {
            ouverte != null -> contenuDe(ouverte)
            // Le drapeau et la session se collectent à part : il peut passer
            // avant la session qu'il suit. Course non éprouvée.
            relue && session.designee() == null -> flowOf(ContenuDuCatalogue.SansSession)
            else -> flowOf(ContenuDuCatalogue.Chargement)
        }
    }

    /** `null` tant que la base les refuse. */
    private fun bibliothequesDe(ouverte: SessionDesignee): Flow<List<BibliothequeDuCatalogueEntity>?> =
        dao.observerBibliotheques(ouverte.compte)
            .map<List<BibliothequeDuCatalogueEntity>, List<BibliothequeDuCatalogueEntity>?> { it }
            .relanceApres(null)

    /** Une lecture que la base refuse montre [refus], et repart au prochain « Réessayer ». */
    private fun <T> Flow<T>.relanceApres(refus: T): Flow<T> = retryWhen { panne, _ ->
        val vues = releve.relances.value
        Log.w(TAG, "Copie du catalogue illisible : ${panne.javaClass.simpleName}")
        emit(refus)
        val _ = releve.relances.first { it != vues }
        true
    }

    private fun contenuDe(ouverte: SessionDesignee): Flow<ContenuDuCatalogue> = flow {
        emit(ContenuDuCatalogue.Chargement)
        emitAll(
            dao.observerBibliotheques(ouverte.compte)
                // La progression d'un relevé en cours ne change rien à ce qui se montre.
                .map { bibliotheques -> bibliotheques.map { Triple(it.id, it.copie, it.curseur) } }
                .distinctUntilChanged()
                .mapLatest { composer(ouverte, dao.copie(ouverte.compte)) }
                // La session a pu se fermer pendant la lecture.
                .mapNotNull { lue -> lue?.takeIf { session.designee() == ouverte } },
        )
    }.relanceApres(ContenuDuCatalogue.Illisible(ouverte)).flowOn(Dispatchers.Default)

    /** @return `null` si la session n'est plus [ouverte]. */
    private fun composer(ouverte: SessionDesignee, copie: CopieDuCompte): ContenuDuCatalogue.Pret? {
        val connectee = session.session.value as? ServerSession.Connected ?: return null
        val pochettes = Pochettes(ArtworkUrls(connectee.serverUrl, http))
        val bibliotheques = copie.bibliotheques.associate { it.copie to it.id }
        val lignes = copie.lignes
        val titresParAlbum = lignes.titres.mapNotNull { it.albumId }.compter()
        val titresParArtiste = lignes.titres.flatMap { identifiantsDe(it.artistes) }.compter()
        val albumsParArtiste = lignes.albums.flatMap { identifiantsDe(it.artistes) }.compter()
        return ContenuDuCatalogue.Pret(
            session = ouverte,
            titres = lignes.titres.map {
                TitreDeLaCopie(it.enTitre(pochettes), bibliotheques.getValue(it.releve), it.fullHash)
            },
            albums = lignes.albums.map {
                AlbumDeLaCopie(
                    album = RemoteAlbum(it.id, it.titre, it.artiste, it.artisteId, it.annee, pochettes.de(it.pochette)),
                    bibliotheque = bibliotheques.getValue(it.releve),
                    ajouteLeMs = it.ajouteLeMs,
                    titres = titresParAlbum[it.id] ?: 0,
                )
            },
            artistes = lignes.artistes.map {
                ArtisteDeLaCopie(
                    artiste = RemoteArtist(it.id, it.nom, albumsParArtiste[it.id] ?: 0, pochettes.de(it.pochette)),
                    bibliotheque = bibliotheques.getValue(it.releve),
                    titres = titresParArtiste[it.id] ?: 0,
                )
            },
            bibliotheques = copie.bibliotheques.filter { it.copie != null }.mapTo(mutableSetOf()) { it.id },
        )
    }

    private fun etatDe(
        ouverte: SessionDesignee,
        bibliotheques: List<BibliothequeDuCatalogueEntity>?,
        memoire: MemoireDuCatalogue,
        liaison: Liaison,
    ): EtatDuCatalogue {
        // Une mémoire d'une autre session ne dit rien de celle-ci (U7).
        val sue = memoire.takeIf { it.session == ouverte } ?: MemoireDuCatalogue.de(ouverte)
        return EtatDuCatalogue(
            session = ouverte,
            bibliotheques = bibliotheques.orEmpty().map {
                BibliothequeDuCompte(it.id, it.nom, it.copie != null, it.releveDu, it.id in sue.enPause)
            },
            liaison = liaison,
            // L'estimation commence à l'appui : le bouton ne s'offre pas deux fois.
            activite = if (sue.estimationVoulue) ActiviteDuCatalogue.ESTIMATION else sue.activite,
            // Sans réseau, le serveur n'est pas en panne : on ne l'a pas joint (C7).
            panne = if (bibliotheques == null) {
                PanneDuCatalogue.TELEPHONE
            } else {
                sue.panne?.cause?.takeUnless { liaison == Liaison.ABSENTE && it == PanneDuCatalogue.SERVEUR }
            },
            demande = sue.demande,
            sousAccord = sue.accord != null,
        )
    }

    /** Les adresses des pochettes, une fois par image : un album et ses titres ont la même. */
    private class Pochettes(private val adresses: ArtworkUrls) {
        private val connues = HashMap<String, Uri?>()

        fun de(hachage: String?): Uri? = hachage?.let { connues.getOrPut(it) { adresses.forHash(it) } }
    }

    private fun TitreDuCatalogueEntity.enTitre(pochettes: Pochettes) = RemoteSong(
        id = id,
        title = titre,
        album = album,
        albumId = albumId,
        artist = artiste,
        trackNumber = numero,
        durationMs = dureeMs,
        artworkUri = pochettes.de(pochette),
        replayGain = RemoteReplayGain(gainDePiste, picDePiste, gainDAlbum, picDAlbum),
        artistId = artisteId,
        addedAtMs = ajouteLeMs,
    )

    private companion object {
        const val TAG = "CatalogueDuServeur"

        fun List<String>.compter(): Map<String, Int> = groupingBy { it }.eachCount()
    }
}
