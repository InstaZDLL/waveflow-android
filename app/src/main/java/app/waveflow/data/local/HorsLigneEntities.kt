package app.waveflow.data.local

import androidx.room.ColumnInfo
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable

/**
 * Un geste « Garder hors ligne », sous le compte qui l'a fait (HO2 de
 * `docs/hors-ligne.md`). Les pistes à garder sont l'union de ce que demandent
 * les gestes.
 *
 * @property id l'ordre des gestes, qui est aussi celui des téléchargements
 *   (HO18).
 * @property compte voir `cleDuCompte`.
 * @property sorte le nom d'une [SorteDeGeste].
 * @property cibleId la piste, l'album ou la playlist, sur le serveur.
 * @property introuvable l'album ou la playlist n'est plus sur le serveur, à sa
 *   dernière réponse (HO5). Le geste et ses pistes restent.
 */
@Entity(
    tableName = "gestes",
    indices = [Index(value = ["compte", "sorte", "cible_id"], unique = true)],
)
data class GesteEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val compte: String,
    val sorte: String,
    @ColumnInfo(name = "cible_id")
    val cibleId: String,
    val titre: String? = null,
    val artiste: String? = null,
    val pochette: String? = null,
    @ColumnInfo(name = "fait_le")
    val faitLeMs: Long,
    @ColumnInfo(defaultValue = "0")
    val introuvable: Boolean = false,
)

/** Ce qu'un geste garde (HO1). Le nom s'écrit sur le disque : il ne se renomme pas. */
enum class SorteDeGeste { PISTE, ALBUM, PLAYLIST }

/**
 * Ce que demande un geste, dans l'ordre de l'album ou de la playlist. Un titre
 * placé deux fois dans une playlist y est deux fois : il n'a qu'une
 * [PisteGardeeEntity], mais la playlist se rejoue telle quelle.
 */
@Entity(
    tableName = "contenus_des_gestes",
    primaryKeys = ["geste_id", "position"],
    foreignKeys = [
        ForeignKey(
            entity = GesteEntity::class,
            parentColumns = ["id"],
            childColumns = ["geste_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("piste_id")],
)
data class ContenuDeGesteEntity(
    @ColumnInfo(name = "geste_id")
    val gesteId: Long,
    val position: Int,
    @ColumnInfo(name = "piste_id")
    val pisteId: String,
)

/**
 * Une piste à garder, ou gardée (HO7).
 *
 * Elle naît avec le geste, sans réseau : ce que seul le serveur sait dire
 * ([empreinte], [taille], [fiche], et donc [cle]) y manque jusqu'à la première
 * lecture de sa fiche.
 *
 * Une piste n'a en général qu'une ligne par compte. Rien ne l'impose : pendant
 * qu'un fichier modifié se retélécharge, l'ancienne copie et la nouvelle ont
 * chacune la leur (HO33).
 *
 * @property rendu le format demandé au serveur ; l'original seul pour
 *   l'instant (HO12).
 * @property empreinte le `full_hash` du serveur pour les octets qu'on garde.
 * @property cle la clé des octets dans le cache et celle du téléchargement ;
 *   elle porte le compte, la piste, le rendu et l'empreinte (HO9).
 * @property etat le nom d'un [EtatDePiste].
 * @property cause le nom de la dernière cause d'échec, tant qu'elle vaut (HO22).
 * @property essais les échecs comptés depuis la dernière réussite (HO22).
 * @property remise la dernière remise à Media3. Ses nouvelles arrivent en
 *   différé : celles d'une remise précédente ne disent plus rien de cette ligne.
 * @property accordMobile l'utilisateur a accepté que cette piste parte sur un
 *   réseau facturé (HO15). L'accord vaut pour ce téléchargement : il tombe si la
 *   piste échoue pour de bon, ou si sa copie est à refaire.
 * @property introuvable le serveur ne rendait plus la piste, à sa dernière
 *   réponse (HO31). Sa copie reste, et se joue.
 */
@Entity(
    tableName = "pistes_gardees",
    indices = [
        Index(value = ["compte", "piste_id"]),
        Index(value = ["cle"], unique = true),
        Index("etat"),
    ],
)
data class PisteGardeeEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val compte: String,
    @ColumnInfo(name = "piste_id")
    val pisteId: String,
    val rendu: String,
    val empreinte: String? = null,
    val taille: Long? = null,
    val cle: String? = null,
    val etat: String = EtatDePiste.EN_ATTENTE.name,
    val cause: String? = null,
    val essais: Int = 0,
    val remise: String? = null,
    @ColumnInfo(name = "accord_mobile", defaultValue = "0")
    val accordMobile: Boolean = false,
    @ColumnInfo(defaultValue = "0")
    val introuvable: Boolean = false,
    @Embedded(prefix = "fiche_")
    val fiche: FicheGardee? = null,
)

/**
 * Ce qui attend dans une file.
 *
 * @property sansTaille les pistes dont la fiche n'est pas encore lue.
 * @property accordees celles qui peuvent partir sur un réseau facturé.
 */
data class ResumeDeLAttente(
    val nombre: Int,
    val octets: Long,
    @ColumnInfo(name = "sans_taille")
    val sansTaille: Int,
    val accordees: Int,
)

/** Une copie entière, réduite à ce que la lecture en demande. */
data class CopieEntiere(
    @ColumnInfo(name = "piste_id")
    val pisteId: String,
    val cle: String,
)

/**
 * Une pochette ou des paroles gardées avec les pistes de [compte] (HO27). Sans
 * ligne, rien n'a encore été demandé.
 *
 * @property sorte le nom d'une [SorteDeComplement].
 * @property cible l'empreinte de la pochette, qui sert à tout un album, ou
 *   l'identifiant de la piste pour des paroles.
 * @property etat le nom d'un [EtatDeComplement].
 * @property essais les échecs comptés.
 * @property contenu les paroles ; une pochette est un fichier.
 */
@Entity(tableName = "complements", primaryKeys = ["compte", "sorte", "cible"])
data class ComplementEntity(
    val compte: String,
    val sorte: String,
    val cible: String,
    val etat: String,
    val essais: Int = 0,
    val contenu: String? = null,
)

/** Ce qui se garde avec une piste. Le nom s'écrit sur le disque : il ne se renomme pas. */
enum class SorteDeComplement { POCHETTE, PAROLES }

/** Où en est un complément. Le nom s'écrit sur le disque : il ne se renomme pas. */
enum class EtatDeComplement {
    GARDE,

    /** Le serveur a répondu qu'il n'y en a pas. */
    ABSENT,

    /** Un essai a échoué ; un autre suivra, au prochain réveil. */
    A_REPRENDRE,

    /** Essayé trop de fois : la piste s'en passe. */
    ABANDONNE,
}

/** Où en est une piste gardée. Le nom s'écrit sur le disque : il ne se renomme pas. */
enum class EtatDePiste {
    /** À télécharger, dès que son tour vient et qu'elle en a le droit. */
    EN_ATTENTE,

    /** Remise à Media3. */
    EN_COURS,

    /** Entière et contrôlée : lisible sans réseau (HO10). */
    GARDEE,

    /** Essayée trop de fois : elle attend « Réessayer » (HO22). */
    ECHEC,
}

/**
 * L'état de cette ligne. Un nom inconnu se lit « en attente » : la piste se
 * vérifie de nouveau, et rien n'est annoncé gardé sans preuve.
 */
val PisteGardeeEntity.etatLu: EtatDePiste
    get() = EtatDePiste.entries.firstOrNull { it.name == etat } ?: EtatDePiste.EN_ATTENTE

/**
 * La fiche d'une piste, telle que le serveur la décrivait (HO7) : de quoi la
 * montrer et la jouer sans lui. Elle est aussi copiée dans la demande de
 * Media3, d'où elle se relit si `hors_ligne.db` est perdue (HO11).
 *
 * @property pochette l'empreinte de l'image, pas son adresse.
 */
@Serializable
data class FicheGardee(
    val titre: String,
    val artiste: String? = null,
    @ColumnInfo(name = "artiste_id")
    val artisteId: String? = null,
    val album: String? = null,
    @ColumnInfo(name = "album_id")
    val albumId: String? = null,
    val disque: Int? = null,
    val numero: Int? = null,
    @ColumnInfo(name = "duree")
    val dureeMs: Long,
    @ColumnInfo(name = "gain_piste")
    val gainDePiste: Double? = null,
    @ColumnInfo(name = "pic_piste")
    val picDePiste: Double? = null,
    @ColumnInfo(name = "gain_album")
    val gainDAlbum: Double? = null,
    @ColumnInfo(name = "pic_album")
    val picDAlbum: Double? = null,
    val bibliotheque: String,
    val pochette: String? = null,
)

/**
 * Ce que le journal du serveur a dit d'une playlist gardée (HO4). Sans ligne,
 * il n'en a rien dit depuis le geste.
 *
 * Rien ne s'efface d'après elle seule : voir `preuveDuRetrait`.
 *
 * @property pistes son dernier `track_ids`, séparés par des espaces ; `null`
 *   depuis un trou du journal, ou si le dernier ne se lit pas.
 * @property vues les pistes que le serveur y a montrées, sans trou du journal
 *   jusqu'à maintenant. Une piste absente de là n'a rien qui la dise retirée.
 * @property jugee le suivi a déjà tiré de cette liste ce qu'il pouvait.
 * @property recue son rang parmi les listes et les trous reçus : deux listes
 *   pareilles ne se confondent pas, une autre a pu passer entre elles.
 * @property auBout une relève partie après le geste a lu le journal jusqu'au
 *   bout depuis cette liste : il n'en a pas de plus récente à donner.
 */
@Entity(
    tableName = "listes_du_journal",
    foreignKeys = [
        ForeignKey(
            entity = GesteEntity::class,
            parentColumns = ["id"],
            childColumns = ["geste_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class ListeDuJournalEntity(
    @PrimaryKey
    @ColumnInfo(name = "geste_id")
    val gesteId: Long,
    val pistes: String?,
    val vues: String,
    @ColumnInfo(defaultValue = "0")
    val jugee: Boolean = false,
    @ColumnInfo(defaultValue = "0")
    val recue: Long = 0,
    @ColumnInfo(name = "au_bout", defaultValue = "0")
    val auBout: Boolean = false,
)

/**
 * Une piste qui a l'air partie d'un album gardé, sans que ce soit encore
 * prouvé (HO4) : chaque relève la redemande, jusqu'à la preuve ou son retour.
 *
 * @property vueLeMs quand le serveur l'a dite pour la première fois dans un
 *   autre album, le même depuis.
 * @property album cet autre album ; `null` si elle est devenue une autre
 *   version d'un titre du même.
 */
@Entity(
    tableName = "departs_d_album",
    primaryKeys = ["geste_id", "piste_id"],
    foreignKeys = [
        ForeignKey(
            entity = GesteEntity::class,
            parentColumns = ["id"],
            childColumns = ["geste_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class DepartDAlbumEntity(
    @ColumnInfo(name = "geste_id")
    val gesteId: Long,
    @ColumnInfo(name = "piste_id")
    val pisteId: String,
    @ColumnInfo(name = "vue_le")
    val vueLeMs: Long,
    val album: String?,
)

/**
 * Jusqu'où le suivi a relu les pistes gardées d'une bibliothèque (HO3) : tant
 * que sa tête n'a pas bougé, le serveur n'a rien de neuf à en dire.
 *
 * @property tete la tête de son flux d'événements, lue avant les fiches.
 */
@Entity(tableName = "suivis", primaryKeys = ["compte", "bibliotheque"])
data class SuiviEntity(
    val compte: String,
    val bibliotheque: String,
    val tete: Long,
    @ColumnInfo(name = "fait_le")
    val faitLeMs: Long,
)

/**
 * Des titres retirés avec l'accès à leur bibliothèque (HO32), tant que
 * l'application ne l'a pas dit.
 *
 * @property bibliotheque son nom ; `null` si le téléphone ne le connaissait pas.
 */
@Entity(tableName = "retraits_a_dire")
data class RetraitADireEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val compte: String,
    val bibliotheque: String?,
    val titres: Int,
)

/** Ce qui a été fait une fois pour toutes dans cette base. */
@Entity(tableName = "marques")
data class MarqueEntity(
    @PrimaryKey
    val nom: String,
) {
    companion object {
        /**
         * Les fiches ont été relues de l'index de Media3, ou il n'y avait rien
         * à relire. Tant qu'elle manque, aucun fichier ne s'efface (HO11).
         */
        const val RECONSTRUCTION_FINIE = "reconstruction_finie"

        /** La permission de notifier a été demandée, au premier geste (HO19). */
        const val NOTIFICATIONS_DEMANDEES = "notifications_demandees"
    }
}

/**
 * Ce que l'utilisateur a demandé aux téléchargements : la pause, le réglage des
 * données mobiles, la limite de place (HO15, HO16 et HO23). Une ligne absente
 * vaut le réglage d'origine.
 *
 * @property nom s'écrit sur le disque : il ne se renomme pas.
 */
@Entity(tableName = "commandes")
data class CommandeEntity(
    @PrimaryKey
    val nom: String,
    val valeur: Long,
)
