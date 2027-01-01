package app.waveflow.horsligne

import app.waveflow.data.local.PisteGardeeEntity
import app.waveflow.data.remote.EtatDeLiaison
import app.waveflow.data.remote.Liaison
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.update

/**
 * Qui décide qu'une piste peut se télécharger maintenant (HO15 à HO17 et HO23
 * de `docs/hors-ligne.md`).
 *
 * [MoteurHorsLigne] le demande avant chaque remise à Media3, puis pour chaque
 * piste en cours à chaque [changements] : une piste qui perd son droit s'arrête
 * à l'octet atteint, et le retrouve plus tard.
 *
 * Il le demande aussi, pour une piste déjà gardée, avant d'aller chercher sa
 * pochette ou ses paroles (HO27). Celles-là pèsent peu : commencées, elles vont
 * au bout.
 */
interface DroitDePartir {
    /**
     * Émet quand une réponse a pu changer. Cela ne retente pas ce qui vient
     * d'échouer : c'est le rôle de [MoteurHorsLigne.reveiller].
     */
    val changements: Flow<Unit>

    /**
     * Ce qui retient [piste] ; vide, elle part. Sans attendre ni lire le
     * disque : le moteur la pose sous son verrou.
     *
     * @param reste voir [causesDAttente].
     */
    fun causes(piste: PisteGardeeEntity, reste: Long, etat: EtatDuMoteur): Set<CauseDAttente>

    /**
     * Le réseau de cet instant, lu juste avant de s'en servir : les [causes] ne
     * savent que le dernier annoncé, et Media3 rouvre une connexion coupée sans
     * nous prévenir. Le téléphone a pu passer entre deux du Wi-Fi aux données
     * mobiles.
     */
    fun reseau(): Liaison
}

/** Rien ne part : les gestes se retiennent, sans télécharger. Ne sert qu'aux tests. */
object RienNePart : DroitDePartir {
    override val changements: Flow<Unit> = emptyFlow()

    override fun causes(piste: PisteGardeeEntity, reste: Long, etat: EtatDuMoteur) = setOf(CauseDAttente.TEMPS)

    override fun reseau() = Liaison.ABSENTE
}

/** Ce qui tient l'application en vie pendant qu'elle télécharge (HO20). */
enum class Tenant { ECRAN, SERVICE, TRAVAIL }

/**
 * Le droit de l'application. [ArrierePlan] lui dit le réseau et ce qui tient le
 * processus ; les deux repartent de rien avec lui, et rien ne part donc avant
 * d'avoir été mesuré.
 *
 * @param mesurer lit le réseau de cet instant.
 */
class DroitSelonLesCauses(private val mesurer: () -> EtatDeLiaison) : DroitDePartir {

    /** Le dernier réseau annoncé ; `null` tant qu'aucun ne l'a été. */
    val liaison = MutableStateFlow<EtatDeLiaison?>(null)

    val tenants = MutableStateFlow<Set<Tenant>>(emptySet())

    override val changements: Flow<Unit> = combine(liaison, tenants) { _, _ -> }

    fun tenir(tenant: Tenant) = tenants.update { it + tenant }

    fun lacher(tenant: Tenant) = tenants.update { it - tenant }

    override fun causes(piste: PisteGardeeEntity, reste: Long, etat: EtatDuMoteur): Set<CauseDAttente> =
        causesDAttente(piste, reste, etat, liaison.value?.liaison, tenu = tenants.value.isNotEmpty())

    override fun reseau(): Liaison = mesurer().liaison

    /** Reprend le réseau de cet instant, sans attendre qu'Android l'annonce. */
    fun remesurer() {
        liaison.value = mesurer()
    }
}
