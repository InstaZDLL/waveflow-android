package app.waveflow.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Une écoute d'une piste du serveur, notée sur le téléphone, que le serveur
 * n'a pas encore reçue (`docs/ecoutes-vers-le-serveur.md`, N5).
 *
 * Elle garde tout ce que son envoi doit répéter à l'identique : la même
 * opération ([operationId]), la même piste, la même date. Le serveur reconnaît
 * une opération déjà acceptée à son identifiant, et la refuse (`409`) si le
 * corps a changé (N6).
 *
 * @property id l'ordre d'arrivée dans la file : la plus ancienne part la
 *   première (N10), et c'est elle qui sort quand la file est pleine (N7).
 * @property compte le compte ouvert quand l'écoute a été notée, et le seul
 *   vers qui elle part (N3) ; voir `cleDuCompte`.
 * @property playedAtMs l'instant de l'écoute, en millisecondes depuis l'époque
 *   Unix, l'unité du serveur.
 * @property essais les réponses du serveur qui ont compté comme un échec (N9).
 */
@Entity(
    tableName = "ecoutes_en_attente",
    indices = [Index(value = ["operation_id"], unique = true)],
)
data class EcouteEnAttenteEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    @ColumnInfo(name = "operation_id")
    val operationId: String,
    val compte: String,
    @ColumnInfo(name = "track_id")
    val trackId: String,
    @ColumnInfo(name = "played_at")
    val playedAtMs: Long,
    val essais: Int = 0,
)
