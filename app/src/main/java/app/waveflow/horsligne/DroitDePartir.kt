package app.waveflow.horsligne

import app.waveflow.data.local.PisteGardeeEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/**
 * Qui décide qu'une piste peut se télécharger maintenant : le réseau, la
 * place, la pause (HO15 à HO17 et HO23 de `docs/hors-ligne.md`).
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

    /** Sans attendre ni lire le disque : le moteur la pose sous son verrou. */
    fun accorde(piste: PisteGardeeEntity): Boolean
}

/**
 * Rien ne part. C'est le droit de l'application tant que rien ne surveille le
 * réseau ni la place (HL3a) : le moteur retient les gestes, sans télécharger.
 */
object RienNePart : DroitDePartir {
    override val changements: Flow<Unit> = emptyFlow()

    override fun accorde(piste: PisteGardeeEntity): Boolean = false
}
