package app.waveflow.ui.horsligne

import app.waveflow.data.local.EtatDePiste
import app.waveflow.data.local.FicheGardee
import app.waveflow.data.local.GesteEntity
import app.waveflow.data.local.PisteGardeeEntity
import app.waveflow.data.local.SorteDeGeste
import app.waveflow.horsligne.EtatHorsLigne
import app.waveflow.horsligne.GesteGarde
import app.waveflow.horsligne.RaisonDEchec

internal const val ALICE = "https://musique.test alice"
internal const val BOB = "https://musique.test bob"

internal fun gardee(
    id: String,
    etat: EtatDePiste = EtatDePiste.GARDEE,
    taille: Long? = 10_000_000L,
    cause: RaisonDEchec? = null,
    accord: Boolean = false,
    rendu: String = "original",
    fiche: FicheGardee? = FicheGardee(
        titre = "Titre $id",
        artiste = "Aurore",
        album = "Nuit",
        dureeMs = 180_000L,
        bibliotheque = "b1",
    ),
    introuvable: Boolean = false,
) = PisteGardeeEntity(
    compte = ALICE,
    pisteId = id,
    rendu = rendu,
    taille = taille,
    etat = etat.name,
    cause = cause?.name,
    accordMobile = accord,
    fiche = fiche,
    introuvable = introuvable,
)

internal fun geste(sorte: SorteDeGeste, cible: String, titre: String, vararg pistes: String) = GesteGarde(
    GesteEntity(
        id = (sorte.name + cible).hashCode().toLong(),
        compte = ALICE,
        sorte = sorte.name,
        cibleId = cible,
        titre = titre,
        faitLeMs = 0L,
    ),
    pistes.toList(),
)

internal fun vue(gestes: List<GesteGarde>, vararg pistes: PisteGardeeEntity, compte: String = ALICE) =
    VueHorsLigne(compte, EtatHorsLigne.Pret(gestes, pistes.toList()))
