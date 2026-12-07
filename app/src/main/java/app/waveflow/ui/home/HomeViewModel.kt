package app.waveflow.ui.home

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.waveflow.WaveFlowApp
import app.waveflow.data.LibraryStore
import app.waveflow.data.PlayHistoryRepository
import app.waveflow.data.TirageStore
import app.waveflow.data.remote.SuggestionsDuCatalogue
import app.waveflow.model.Album
import app.waveflow.model.Song
import app.waveflow.playback.localSongIdOf
import app.waveflow.suggestion.PisteDuServeur
import app.waveflow.suggestion.PisteSuggeree
import app.waveflow.suggestion.SansServeur
import app.waveflow.suggestion.ServeurDuTirage
import app.waveflow.suggestion.SorteDeSuggestion
import app.waveflow.suggestion.SourceDuServeur
import app.waveflow.suggestion.SuggestionEpinglee
import app.waveflow.suggestion.TirageDuJour
import app.waveflow.suggestion.apresUnAppui
import app.waveflow.suggestion.epinglee
import app.waveflow.suggestion.epingler
import app.waveflow.suggestion.libelleDeSorte
import app.waveflow.suggestion.pisteDuServeurDe
import app.waveflow.suggestion.pour
import app.waveflow.suggestion.raisonDe
import app.waveflow.suggestion.raisonParAjout
import app.waveflow.suggestion.suggestionDuJour
import app.waveflow.suggestion.valable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Ce que l'accueil a à montrer.
 *
 * @property resume la dernière piste écoutée, s'il en reste une trace et
 *   qu'elle est toujours sur l'appareil.
 * @property resumeAlbum l'album de [resume], pour « Voir l'album » ; nul s'il
 *   n'est plus dans la bibliothèque.
 * @property songCount le nombre de morceaux sur l'appareil, pour la ligne de
 *   compteurs de l'accueil.
 * @property albumCount le nombre d'albums, même usage.
 * @property suggestion la bande « suggestion du jour », nulle quand il n'y a
 *   rien à suggérer (S13 de `docs/suggestion-du-jour.md`).
 */
data class HomeUiState(
    val isLoading: Boolean = true,
    val resume: Song? = null,
    val resumeAlbum: Album? = null,
    val songCount: Int = 0,
    val albumCount: Int = 0,
    val recentlyPlayed: List<Song> = emptyList(),
    val recentlyAdded: List<Album> = emptyList(),
    val suggestion: SuggestionBand? = null,
) {
    /** Rien à proposer : ni écoute passée, ni musique sur l'appareil. */
    val isEmpty: Boolean
        get() = !isLoading && resume == null && recentlyPlayed.isEmpty() && recentlyAdded.isEmpty() &&
            suggestion == null
}

/**
 * La suggestion du jour, prête à dessiner.
 *
 * @property piste de l'appareil ou du serveur (S8).
 * @property kindLabel la sorte dans l'une de ses tournures (« Vous l'adoriez »).
 * @property reason la ligne qui dit pourquoi, nulle quand la sorte n'a pas de
 *   quoi la dire.
 * @property reasonAddedAtMs la date d'ajout retenue au tirage quand [reason] est
 *   celle d'une jamais écoutée par sa date d'ajout (`raisonParAjout`), nulle
 *   sinon : l'accueil la dit plus court, à la même date que le bureau.
 * @property dansLHistorique une piste du serveur que l'historique a déjà
 *   écoutée (S24). Pour une piste de l'appareil, l'écran le lit dans les
 *   écoutes récentes.
 */
data class SuggestionBand(
    val piste: PisteSuggeree,
    val kind: SorteDeSuggestion,
    val kindLabel: String,
    val reason: String?,
    val reasonAddedAtMs: Long? = null,
    val dansLHistorique: Boolean = false,
)

/**
 * L'accueil, composé de ce que l'appareil sait déjà.
 *
 * L'écoute passée vient de la base locale, les ajouts récents du MediaStore.
 * Seule la suggestion du jour peut demander au serveur, quand une session est
 * ouverte (S18 à S25 de `docs/suggestion-du-jour.md`) ; son épinglée se
 * redessine sans lui. L'écran s'affiche donc hors ligne comme connecté.
 *
 * @param horloge l'heure du tirage et la date du jour (S2) ; le fuseau des
 *   dates que les raisons affichent.
 * @param calcul où se tire la suggestion : elle parcourt la bibliothèque et
 *   l'historique, ce qui n'a rien à faire sur le fil principal.
 * @param serveur ce que la suggestion demande au serveur de la session.
 */
class HomeViewModel(
    libraryStore: LibraryStore,
    history: PlayHistoryRepository,
    private val tirages: TirageStore,
    private val horloge: Clock = horlogeDuSysteme(),
    calcul: CoroutineDispatcher = Dispatchers.Default,
    private val serveur: SourceDuServeur = SansServeur,
) : ViewModel() {

    /**
     * Le dernier tirage que cet accueil a fait, gardé aussi en mémoire (S12).
     *
     * Une écriture en échec ne dit rien à l'appelant ; sans lui, la piste
     * suggérée, une fois écoutée, ne serait plus tirée, et la bande changerait.
     * Il ne vaut que pour son jour et son nombre d'appuis.
     *
     * Lu **et** posé dans le calcul, dont les passages se suivent sans jamais
     * se chevaucher : posé après l'écriture, de l'autre côté du tampon de
     * `flowOn`, un second calcul pouvait partir sans le voir et tirer autre
     * chose. `@Volatile` parce que le dispatcher du calcul peut changer de fil
     * d'un passage à l'autre. La course qu'il ferme ne s'éprouve pas sous
     * `runTest`, dont l'ordonnanceur n'a qu'un fil.
     */
    @Volatile
    private var tenu: TirageDuJour? = null

    /**
     * Le jour que la bande montre, celui de [joursDe] : « Autre suggestion »
     * s'y applique, et non au jour relu sur l'horloge, qui peut l'avoir devancé
     * après un changement de fuseau (S2).
     */
    @Volatile
    private var jourAffiche: Long? = null

    /**
     * Les pistes que le serveur a dites inconnues depuis que l'accueil vit,
     * rangées par compte ([SourceDuServeur.serveur]) comme les épinglées : une
     * épinglée parmi elles fait tirer de nouveau (S23).
     */
    private val retirees = MutableStateFlow<Map<String, Set<String>>>(emptyMap())

    /**
     * Les pistes du serveur vérifiées, ou en cours de l'être, depuis que
     * l'accueil vit : une fois chacune, pour son serveur (S23, S25). Une piste
     * tout juste tirée vient d'être vue sur le serveur et compte pour vérifiée.
     * Lu et écrit sur le fil principal seulement.
     */
    private val verifiees = HashSet<PisteDuServeur.Identite>()

    /**
     * La suggestion du jour, et ce qu'il faut épingler pour qu'elle revienne.
     *
     * Le jour vient de [joursDe] : un accueil laissé ouvert passe de lui-même à
     * la suggestion du lendemain à minuit (S2).
     */
    private val suggestion: Flow<SuggestionBand?> = combine(
        libraryStore.library,
        history.observeRecent(HISTORIQUE_SUGGESTION),
        tirages.tirage,
        joursDe(horloge),
        combine(serveur.serveur, retirees) { adresse, retirees ->
            adresse?.let { ServeurDuTirage(it, serveur, retirees[it].orEmpty()) }
        },
    ) { library, ecoutes, enregistre, jour, duServeur ->
        // Pendant un rechargement, la bibliothèque garde ses morceaux : la
        // bande reste. Au premier chargement, elle est vide et rien n'est tiré
        // (voir suggestionDuJour).
        val depuis = enregistre.pour(jour)
        // Une épinglée enregistrée, et qui vaut encore, passe avant celle tenue
        // en mémoire : après une lecture en échec, qui rend « aucun tirage », la
        // mémoire a pu en tirer une autre, et l'épinglée relue ensuite doit
        // rester. Disparue, elle ne compte plus (S9, S23).
        val enregistreeValable = depuis.epinglee?.valable(library, duServeur) != null
        val effectif = tenu?.takeIf {
            !enregistreeValable && it.jour == depuis.jour && it.essais == depuis.essais
        } ?: depuis
        val tiree = suggestionDuJour(effectif, library, ecoutes, horloge.millis(), duServeur)
        val s = tiree.suggestion
        // S22 : un tirage fait pendant que le serveur ne répondait pas ne
        // s'épingle pas, ni sur disque ni en mémoire.
        // S23 : le tirage a lu le compte à son début, mais ses requêtes
        // partaient vers la session ouverte à leur départ. Changée entre-temps,
        // elle a pu répondre pour un autre compte, ou faire tomber le tirage
        // sur l'appareil faute de réponse de l'ancien : quelle que soit sa
        // source, la piste ne s'épingle pas ; le calcul que ce changement
        // déclenche tire de nouveau.
        val aEpingler = s?.takeIf { tiree.complet }?.epinglee()
            ?.takeIf { it != depuis.epinglee }
            ?.takeIf { pourLeCompteOuvert(duServeur?.adresse) }
        if (aEpingler != null) tenu = depuis.copy(epinglee = aEpingler)
        jourAffiche = jour
        val duServeurTiree = s?.piste as? PisteDuServeur
        Tirage(
            band = s?.let { tiree ->
                SuggestionBand(
                    piste = tiree.piste,
                    kind = tiree.sorte,
                    kindLabel = libelleDeSorte(tiree, jour, depuis.essais),
                    reason = raisonDe(tiree, jour, depuis.essais, horloge.zone),
                    reasonAddedAtMs = tiree.raison.ajouteeMs?.takeIf { raisonParAjout(tiree) },
                    dansLHistorique = duServeurTiree != null &&
                        ecoutes.any { entree -> pisteDuServeurDe(entree.mediaId) == duServeurTiree.song.id },
                )
            },
            depuis = depuis,
            aEpingler = aEpingler,
            duServeur = duServeurTiree?.identite,
            aVerifier = tiree.deLEpinglee,
        )
    }
        .flowOn(calcul)
        .onEach { tirage ->
            // S23 : une épinglée du serveur est vérifiée une fois, sans retenir
            // la bande ; une piste tout juste tirée vient d'être vue.
            tirage.duServeur?.let { cle -> if (tirage.aVerifier) verifier(cle) else verifiees += cle }

            // Un nouveau tirage est gardé pour sa journée : une fois écoutée, la
            // piste ne serait plus tirée dans sa sorte, et l'accueil changerait
            // sous les yeux de l'utilisateur (S9). L'écriture ne vaut que si
            // rien n'a bougé depuis le tirage (S11). Tant qu'elle échoue, elle
            // est retentée au calcul suivant.
            val nouvelle = tirage.aEpingler ?: return@onEach
            tirages.modifier { it.epingler(tirage.depuis, nouvelle, LocalDate.now(horloge).toEpochDay()) }
        }
        .map<Tirage, SuggestionBand?> { it.band }
        // Le premier tirage peut attendre le serveur : le reste de l'accueil
        // ne l'attend pas, et la bande arrive quand elle est prête.
        .onStart { emit(null) }

    val state: StateFlow<HomeUiState> = combine(
        libraryStore.library,
        history.observeRecent(HISTORIQUE),
        suggestion,
        serveur.serveur,
    ) { library, ecoutes, bande, compte ->
        // Les pistes du serveur sont bien notées dans l'historique, mais
        // l'accueil ne sait pas encore les rendre : il faudrait les redemander
        // au catalogue, et l'écran ne parle qu'à l'appareil. Elles sont donc
        // ignorées ici plutôt qu'affichées à moitié.
        val ecoutees = ecoutes.mapNotNull { entree ->
            localSongIdOf(entree.mediaId)?.let { library.songsById[it] }
        }

        val reprise = ecoutees.firstOrNull()
        HomeUiState(
            isLoading = library.isLoading,
            resume = reprise,
            resumeAlbum = reprise?.let { library.album(it.albumId) },
            songCount = library.songs.size,
            albumCount = library.albums.size,
            // La reprise occupe déjà la première : la répéter juste en dessous
            // ferait doublon.
            recentlyPlayed = ecoutees.drop(1).take(RECENTES),
            recentlyAdded = library.albums
                .sortedByDescending { it.addedAtMs }
                .take(AJOUTS),
            // S23 : après un changement de compte, la bande reste celle de
            // l'ancien jusqu'à ce que le nouveau tirage ait fini, peut-être au
            // délai d'expiration de ses requêtes. Son « Écouter » demanderait au
            // nouveau serveur une piste qu'il ne connaît pas : elle ne se montre
            // pas. Hors ligne, le compte reste le même, et la bande avec lui.
            suggestion = bande?.takeUnless { duServeurDUnAutreCompte(it, compte) },
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(ARRET_MS), HomeUiState())

    /**
     * « Autre suggestion » : un appui de plus pour le jour que la bande montre,
     * écrit d'après ce que le fichier contient et non d'après l'écran (S11).
     */
    fun anotherSuggestion() {
        val jour = jourAffiche ?: LocalDate.now(horloge).toEpochDay()
        viewModelScope.launch { tirages.modifier { it.apresUnAppui(jour) } }
    }

    /**
     * Vrai pour une piste du serveur tirée sous un autre compte que [compte],
     * celui de la session ouverte maintenant, nul sans session (S23).
     */
    private fun duServeurDUnAutreCompte(bande: SuggestionBand, compte: String?): Boolean =
        (bande.piste as? PisteDuServeur)?.let { it.serveur != compte } ?: false

    /**
     * Vrai quand le compte de la session ouverte maintenant est encore
     * [compteDuTirage], celui que le tirage a lu à son début, nul sans session
     * (S23). La réponse vaut pour une piste du serveur comme pour une piste de
     * l'appareil, que le tirage a pu choisir faute de réponse de l'ancien
     * compte. La session peut encore changer entre cette lecture et
     * l'écriture : la garde contre cette course entre fils n'est pas éprouvée
     * par les tests, qui n'ont qu'un fil.
     */
    private suspend fun pourLeCompteOuvert(compteDuTirage: String?): Boolean =
        serveur.serveur.first() == compteDuTirage

    /**
     * Demande au serveur s'il connaît encore la piste épinglée [cle], une fois
     * tant que l'accueil vit (S23). Inconnue, elle est retirée pour son serveur,
     * et l'on tire de nouveau ; une demande en échec laisse la bande, et sera
     * refaite au calcul suivant. Une épinglée ne revient que pour le serveur de
     * la session : c'est lui que la demande interroge. Une réponse arrivée
     * après un passage à un autre serveur ne dit rien du sien : elle est
     * ignorée, et la vérification se refera au retour sur lui.
     */
    private fun verifier(cle: PisteDuServeur.Identite) {
        if (!verifiees.add(cle)) return
        viewModelScope.launch {
            val connue = try {
                serveur.piste(cle.id) != null
            } catch (annulation: CancellationException) {
                throw annulation
            } catch (echec: Exception) {
                Log.w(TAG, "Épinglée du serveur non vérifiée", echec)
                verifiees -= cle
                return@launch
            }
            if (serveur.serveur.first() != cle.serveur) {
                verifiees -= cle
                return@launch
            }
            if (!connue) {
                retirees.update { parServeur ->
                    parServeur + (cle.serveur to parServeur[cle.serveur].orEmpty() + cle.id)
                }
            }
        }
    }

    /**
     * Un tirage et l'état d'après lequel il a été fait.
     *
     * @property aEpingler la suggestion à garder pour la journée, nulle quand
     *   c'est déjà celle qui est gardée.
     * @property duServeur la piste suggérée, avec son serveur, quand elle
     *   vient du serveur.
     * @property aVerifier vrai quand cette piste est l'épinglée revenue sans
     *   tirage, que le serveur peut avoir retirée depuis (S23).
     */
    private class Tirage(
        val band: SuggestionBand?,
        val depuis: TirageDuJour,
        val aEpingler: SuggestionEpinglee?,
        val duServeur: PisteDuServeur.Identite?,
        val aVerifier: Boolean,
    )

    companion object {
        private const val TAG = "HomeViewModel"
        private const val HISTORIQUE = 21
        private const val RECENTES = 20

        /** S17 : les lignes de l'historique que la suggestion parcourt, au plus. */
        internal const val HISTORIQUE_SUGGESTION = 20_000

        /** Ce que tient la mosaïque de l'accueil : une tuile de tête et cinq autres. */
        private const val AJOUTS = 6
        private const val ARRET_MS = 5_000L

        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY]
                    as WaveFlowApp
                HomeViewModel(
                    libraryStore = app.container.libraryStore,
                    history = app.container.playHistoryRepository,
                    tirages = app.container.tirageStore,
                    serveur = SuggestionsDuCatalogue(
                        app.container.catalogRepository,
                        app.container.serverSessionRepository.session,
                        app.container.serverSessionRepository.restored,
                    ),
                )
            }
        }
    }
}

/**
 * L'horloge du système, dont le fuseau est relu à chaque lecture.
 *
 * `Clock.systemDefaultZone()` fige le fuseau du moment où on la crée : un
 * voyageur qui change de fuseau garderait, tant que l'accueil vit, le jour de
 * l'ancien. Android remet le fuseau par défaut du processus à jour quand celui
 * du système change ; le relire suffit.
 */
internal fun horlogeDuSysteme(): Clock = object : Clock() {
    override fun getZone(): ZoneId = ZoneId.systemDefault()
    override fun withZone(zone: ZoneId): Clock = system(zone)
    override fun instant(): Instant = Instant.now()
}

/**
 * Le jour du calendrier local (S2), émis à nouveau à chaque minuit.
 *
 * L'attente court jusqu'au prochain minuit **de l'horloge**, une heure au plus,
 * puis le jour est relu : un jour relu égal au précédent, que
 * `distinctUntilChanged` tait, fait repartir pour le reste. Le plafond rattrape
 * un fuseau ou une heure changés pendant l'attente, que `delay` ignore : il
 * attend une durée, pas une échéance.
 */
internal fun joursDe(horloge: Clock): Flow<Long> = flow {
    while (true) {
        val maintenant = ZonedDateTime.now(horloge)
        emit(maintenant.toLocalDate().toEpochDay())
        delay(minOf(Duration.between(maintenant, prochainMinuit(maintenant)).toMillis(), RELECTURE_MAX_MS))
    }
}.distinctUntilChanged()

/** Une heure : l'accueil se réveille au plus 24 fois par jour, et seulement affiché. */
private const val RELECTURE_MAX_MS = 3_600_000L

/**
 * Le prochain minuit après [maintenant], dans son fuseau. Un jour qui ne commence
 * pas à minuit — un passage à l'heure d'été posé à 0 h — commence à la première
 * heure qui existe.
 */
internal fun prochainMinuit(maintenant: ZonedDateTime): ZonedDateTime =
    maintenant.toLocalDate().plusDays(1).atStartOfDay(maintenant.zone)
