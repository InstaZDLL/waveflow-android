package app.waveflow.testing

import app.waveflow.data.remote.ServerException
import app.waveflow.model.RemoteSong
import app.waveflow.suggestion.SourceDuServeur
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow

/** L'adresse du serveur des tests de la suggestion. */
const val SERVEUR_DE_TEST = "https://musique.example"

/**
 * Le serveur tel que la suggestion du jour le voit, sans réseau.
 *
 * Il se comporte comme le catalogue : il rend au plus ce qu'on lui demande, une
 * piste qu'il ne connaît pas n'a pas de voisines (le 404 du serveur, rendu
 * vide) et n'a pas de détail (nul). Une piste qu'il a rendue dans un mix ou
 * parmi des voisines, il la connaît aussi en détail. [panne] fait échouer
 * chaque demande comme un serveur injoignable ; [attente], tant qu'elle n'est
 * pas tenue, retient chaque réponse comme un réseau lent. Il compte ce qu'on lui
 * demande : c'est ce que coûte un tirage (S25 de `docs/suggestion-du-jour.md`).
 */
class FauxServeurDeSuggestion(
    adresse: String? = SERVEUR_DE_TEST,
    var jamais: List<RemoteSong> = emptyList(),
    var voisinesDe: Map<String, List<RemoteSong>> = emptyMap(),
    var pistes: Map<String, RemoteSong> = emptyMap(),
    var panne: Boolean = false,
    var attente: CompletableDeferred<Unit>? = null,
) : SourceDuServeur {

    override val serveur = MutableStateFlow(adresse)

    val demandesJamais = mutableListOf<Int>()
    val demandesDeVoisines = mutableListOf<String>()
    val demandesDePiste = mutableListOf<String>()

    override suspend fun jamaisEcoutees(limite: Int): List<RemoteSong> {
        demandesJamais += limite
        attente?.await()
        echouerSiEnPanne()
        return jamais.take(limite)
    }

    override suspend fun voisines(trackId: String, limite: Int): List<RemoteSong> {
        demandesDeVoisines += trackId
        attente?.await()
        echouerSiEnPanne()
        return voisinesDe[trackId].orEmpty().take(limite)
    }

    override suspend fun piste(trackId: String): RemoteSong? {
        demandesDePiste += trackId
        attente?.await()
        echouerSiEnPanne()
        return pistes[trackId]
            ?: jamais.firstOrNull { it.id == trackId }
            ?: voisinesDe.values.flatten().firstOrNull { it.id == trackId }
    }

    private fun echouerSiEnPanne() {
        if (panne) throw ServerException.Unreachable("serveur injoignable")
    }
}
