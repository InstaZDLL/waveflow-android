package app.waveflow.data

import app.waveflow.model.Library
import app.waveflow.model.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * La bibliothèque chargée, partagée par toute l'application.
 *
 * Porté au niveau application plutôt que par un ViewModel : plusieurs écrans
 * en dépendent (titres, albums, artistes, playlists, et la recherche à venir),
 * et chacun d'eux instanciant son propre flux relancerait une requête
 * MediaStore complète. Ici, la lecture n'a lieu qu'une fois et survit à la
 * recréation des ViewModels.
 *
 * Chaque bibliothèque publiée a ses vues déjà calculées ([Library.preparer]),
 * sur le fil de [scope] : jamais le fil principal.
 *
 * [scope] vit aussi longtemps que le processus : l'observation du MediaStore
 * n'est pas censée s'arrêter tant que l'application tourne.
 *
 * [accesAccorde] dit si la permission audio est accordée. Sans elle, le
 * MediaStore se lit vide sans échouer (il échoue avant Android 10), et rien
 * n'annonce ensuite qu'elle l'est.
 */
class LibraryStore(
    private val musicRepository: MusicRepository,
    private val scope: CoroutineScope,
    private val accesAccorde: () -> Boolean = { true },
) {

    private val _library = MutableStateFlow(Library())
    val library: StateFlow<Library> = _library.asStateFlow()

    /**
     * Garde [job].
     *
     * Les appels viennent aujourd'hui du thread principal, mais la fin d'une
     * observation est notifiée depuis la coroutine : tester, remplacer et
     * effacer doivent former un tout, sans quoi deux collectes pourraient
     * coexister.
     */
    private val lock = Any()

    private var job: Job? = null

    /** Vrai si [job] a commencé avec la permission audio. Sous [lock], comme lui. */
    private var avecAcces = false

    /**
     * Démarre l'observation de la bibliothèque si elle ne tourne pas déjà, ou
     * si elle a commencé sans la permission audio, accordée depuis.
     *
     * Le service l'appelle à sa création, avec ou sans la permission ; les
     * écrans, chaque fois qu'ils la trouvent accordée.
     */
    fun load() {
        synchronized(lock) {
            // L'état du job fait foi, pas sa présence : entre sa complétion et
            // la prise du verrou par son gestionnaire de fin, il est non nul
            // mais n'observe plus rien.
            if (job?.isActive == true && (avecAcces || !accesAccorde())) return
            observe()
        }
    }

    /** Relance après une erreur. */
    fun retry() = synchronized(lock) { observe() }

    /** À n'appeler que sous [lock]. */
    private fun observe() {
        val previous = job
        // Lu avant la lecture : accordé entre les deux, l'accès ne coûte qu'une relecture de trop.
        val acces = accesAccorde()
        avecAcces = acces
        val started = scope.launch {
            // Attendre la fin de la précédente : deux collectes concurrentes
            // pourraient écrire dans l'état l'une après l'autre et laisser la
            // plus ancienne avoir le dernier mot.
            previous?.cancelAndJoin()
            musicRepository.observeSongs()
                .onStart {
                    _library.update {
                        // Relancée avant d'avoir abouti, une première lecture en reste une.
                        val relecture = !it.isLoading || it.relecture
                        Library(isLoading = true, songs = it.songs, relecture = relecture).preparer()
                    }
                }
                .catch { error ->
                    _library.update {
                        if (!acces) return@update sansAcces(it.songs)
                        it.copy(
                            isLoading = false,
                            errorMessage = error.message ?: "Impossible de lire la bibliothèque.",
                            relecture = false,
                        ).preparer()
                    }
                }
                .collect { songs ->
                    _library.value =
                        if (acces) Library(isLoading = false, songs = songs).preparer() else sansAcces(songs)
                }
        }

        job = started
        started.invokeOnCompletion {
            // Hygiène : `load()` se fie à `isActive`, mais garder la référence
            // d'une observation terminée n'a pas d'intérêt. On n'efface que si
            // personne ne l'a déjà remplacée. Le moniteur est réentrant : une
            // complétion immédiate, notifiée sur place, ne bloque pas.
            synchronized(lock) {
                if (job === started) job = null
            }
        }
    }

    /** Ce que laisse une lecture faite sans la permission audio : une lecture à refaire. */
    private fun sansAcces(songs: List<Song>) =
        Library(isLoading = true, songs = songs, relecture = true, sansAcces = true).preparer()
}
