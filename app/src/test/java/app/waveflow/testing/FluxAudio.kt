package app.waveflow.testing

import java.nio.ByteBuffer
import java.nio.ByteOrder

/*
 * Des flux audio que le moteur de Media3 lit sous Robolectric, sans décodeur :
 * du PCM, en WAV ou en Matroska. Partagés par les tests des relances d'un
 * transcodage et par ceux des radios.
 */

/**
 * Un flux WAV PCM 16 bits mono à 8 kHz, muet, de [secondes] secondes : ce que
 * le moteur audio lit sous Robolectric sans décodeur.
 */
internal fun wav(secondes: Int): ByteArray {
    val donnees = FREQUENCE * OCTETS_PAR_ECHANTILLON * secondes
    val entete = ByteBuffer.allocate(TAILLE_ENTETE).order(ByteOrder.LITTLE_ENDIAN)
        .put("RIFF".toByteArray()).putInt(TAILLE_ENTETE - 8 + donnees).put("WAVE".toByteArray())
        .put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
        .putInt(FREQUENCE).putInt(FREQUENCE * OCTETS_PAR_ECHANTILLON)
        .putShort(OCTETS_PAR_ECHANTILLON.toShort()).putShort(16)
        .put("data".toByteArray()).putInt(donnees)
    return entete.array() + ByteArray(donnees)
}

internal const val FREQUENCE = 8_000
internal const val OCTETS_PAR_ECHANTILLON = 2
internal const val TAILLE_ENTETE = 44

/**
 * Un flux Matroska PCM 16 bits mono à 8 kHz, muet, de [secondes] secondes,
 * **sans durée ni index** : comme un Opus en direct pour Media3, qui n'en
 * connaît ni la longueur ni la durée et le tient pour non déplaçable ; mais
 * lisible par le moteur audio sous Robolectric, sans décodeur.
 *
 * [fini], c'est le même morceau une fois écrit en entier : sa durée et son
 * index en tête, donc déplaçable.
 */
internal fun mkv(secondes: Int, fini: Boolean = false): ByteArray {
    val sortie = java.io.ByteArrayOutputStream()
    sortie.write(
        ebml(
            0x1A45DFA3,
            uint(0x4286, 1) + uint(0x42F7, 1) + uint(0x42F2, 4) + uint(0x42F3, 8) +
                ebml(0x4282, "matroska".toByteArray()) + uint(0x4287, 4) + uint(0x4285, 2),
        ),
    )
    // Le segment, de taille inconnue, comme un flux qu'on écrit encore.
    sortie.write(id(0x18538067) + byteArrayOf(0x01) + ByteArray(7) { 0xFF.toByte() })
    val duree = ebml(0x4489, ByteBuffer.allocate(8).putDouble(secondes * 1_000.0).array())
    val infos = ebml(0x1549A966, uint(0x2AD7B1, 1_000_000) + if (fini) duree else ByteArray(0))
    val audio = ebml(0xB5, ByteBuffer.allocate(8).putDouble(FREQUENCE.toDouble()).array()) +
        uint(0x9F, 1) + uint(0x6264, 16)
    val pistes = ebml(
        0x1654AE6B,
        ebml(
            0xAE,
            uint(0xD7, 1) + uint(0x73C5, 1) + uint(0x83, 2) +
                ebml(0x86, "A_PCM/INT/LIT".toByteArray()) + ebml(0xE1, audio),
        ),
    )
    val bloc = FREQUENCE * OCTETS_PAR_ECHANTILLON / BLOCS_PAR_SECONDE
    val grappes = List(secondes) { s ->
        var grappe = uint(0xE7, s * 1_000L)
        repeat(BLOCS_PAR_SECONDE) { b ->
            val decalage = (b * 1_000 / BLOCS_PAR_SECONDE).toShort()
            val entete = ByteBuffer.allocate(4).put(0x81.toByte()).putShort(decalage).put(0x80.toByte()).array()
            grappe += ebml(0xA3, entete + ByteArray(bloc))
        }
        ebml(0x1F43B675, grappe)
    }
    sortie.write(infos + pistes)
    if (fini) sortie.write(index(infos.size + pistes.size, grappes))
    grappes.forEach(sortie::write)
    return sortie.toByteArray()
}

/**
 * L'index d'un Matroska fini : le rang de chaque seconde, compté depuis le
 * début du segment, [avant] octets et l'index lui-même le précédant. Sa taille
 * ne dépend pas des rangs, tous écrits sur huit octets : on la mesure d'abord.
 */
private fun index(avant: Int, grappes: List<ByteArray>): ByteArray {
    fun depuis(debut: Int): ByteArray {
        val points = grappes.runningFold(debut) { rang, grappe -> rang + grappe.size }.dropLast(1)
            .mapIndexed { s, rang ->
                ebml(0xBB, uint(0xB3, s * 1_000L) + ebml(0xB7, uint(0xF7, 1) + uint(0xF1, rang.toLong())))
            }
        return ebml(0x1C53BB6B, points.reduce(ByteArray::plus))
    }
    return depuis(avant + depuis(0).size)
}

private const val BLOCS_PAR_SECONDE = 10

private fun id(valeur: Int): ByteArray {
    val octets = ByteBuffer.allocate(4).putInt(valeur).array()
    return octets.dropWhile { it == 0.toByte() }.toByteArray()
}

/** Un élément EBML : son identifiant, sa taille sur huit octets, son contenu. */
private fun ebml(identifiant: Int, contenu: ByteArray): ByteArray =
    id(identifiant) + byteArrayOf(0x01) +
        ByteBuffer.allocate(8).putLong(contenu.size.toLong()).array().copyOfRange(1, 8) +
        contenu

private fun uint(identifiant: Int, valeur: Long): ByteArray = ebml(
    identifiant,
    ByteBuffer.allocate(8).putLong(valeur).array(),
)

private fun uint(identifiant: Int, valeur: Int): ByteArray = uint(identifiant, valeur.toLong())
