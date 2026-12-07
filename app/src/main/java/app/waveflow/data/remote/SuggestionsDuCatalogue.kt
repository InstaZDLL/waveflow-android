package app.waveflow.data.remote

import app.waveflow.model.RemoteSong
import app.waveflow.model.ServerSession
import app.waveflow.suggestion.SourceDuServeur
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import java.time.Instant
import java.time.ZoneId

/**
 * Ce que la suggestion du jour demande au catalogue du serveur (S19 à S21 de
 * `docs/suggestion-du-jour.md`), par la session qu'il tient.
 *
 * @param session la session ouverte, dont le compte dit à qui sont les
 *   épinglées (S23).
 * @param restauree vrai quand [session] dit ce que sait le disque
 *   ([ServerSessionRepository.restored]).
 */
class SuggestionsDuCatalogue(
    private val catalogue: CatalogRepository,
    session: Flow<ServerSession>,
    restauree: Flow<Boolean>,
) : SourceDuServeur {

    /**
     * Rien tant que la session n'est pas relue : au démarrage, elle vaut
     * « déconnectée » sans l'être, et un tirage fait sur cette foi remplacerait
     * l'épinglée du serveur par une piste de l'appareil (S23).
     *
     * La session n'est lue qu'une fois [restauree] vu vrai, et non combinée
     * avec lui : combinés, les deux flux sont collectés chacun de son côté, et
     * le drapeau pourrait arriver avant la session relue qui le précède. La
     * garde contre cette course entre fils n'est pas éprouvée par les tests,
     * qui n'ont qu'un fil.
     */
    override val serveur: Flow<String?> = flow {
        restauree.first { it }
        emitAll(session.map { (it as? ServerSession.Connected)?.let(::compteDe) })
    }.distinctUntilChanged()

    /**
     * Le décalage horaire de l'appareil accompagne la demande : le serveur en
     * tire le jour du mix, qui reste le même toute la journée locale.
     */
    override suspend fun jamaisEcoutees(limite: Int): List<RemoteSong> =
        catalogue.mix(MIX_JAMAIS_ECOUTEES, limite, decalageMinutes())

    override suspend fun voisines(trackId: String, limite: Int): List<RemoteSong> =
        catalogue.similarSongs(trackId, limite)

    override suspend fun piste(trackId: String): RemoteSong? = catalogue.track(trackId)

    /** Relu à chaque demande : un voyageur change de fuseau sans relancer l'application. */
    private fun decalageMinutes(): Int =
        ZoneId.systemDefault().rules.getOffset(Instant.now()).totalSeconds / SECONDES_PAR_MINUTE

    internal companion object {
        /**
         * La clé du compte de [session] : l'adresse du serveur, puis
         * l'utilisateur. Une adresse ne contient pas « # » une fois
         * normalisée : deux comptes différents ne donnent jamais la même clé.
         */
        fun compteDe(session: ServerSession.Connected): String = "${session.serverUrl}#${session.username}"

        private const val MIX_JAMAIS_ECOUTEES = "never-played"
        private const val SECONDES_PAR_MINUTE = 60
    }
}
