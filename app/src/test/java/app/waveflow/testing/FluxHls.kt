package app.waveflow.testing

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

/*
 * Un direct HLS que le moteur de Media3 lit sous Robolectric, sans décodeur :
 * des segments MP4 fragmentés (fMP4) de PCM 16 bits mono à 8 kHz, muets,
 * précédés d'un segment d'initialisation (`#EXT-X-MAP`). Construits à la main,
 * boîte par boîte, comme le Matroska de `FluxAudio.kt`.
 */

/**
 * Le segment d'initialisation : `ftyp`, puis `moov` avec une seule piste audio
 * PCM (`sowt`, petit-boutiste) et `mvex`, qui annonce des fragments.
 */
internal fun initHls(): ByteArray {
    val ftyp = boite("ftyp", "isom".toByteArray() + entier(0x200) + "isom".toByteArray() + "iso6".toByteArray())
    val mvhd = boitePleine(
        "mvhd",
        entier(0) + entier(0) + entier(ECHELLE_DU_FILM) + entier(0) +
            entier(0x0001_0000) + court(0x0100) + ByteArray(10) + MATRICE + ByteArray(24) + entier(2),
    )
    val tkhd = boitePleine(
        "tkhd",
        entier(0) + entier(0) + entier(PISTE) + entier(0) + entier(0) + ByteArray(8) +
            court(0) + court(0) + court(0x0100) + court(0) + MATRICE + entier(0) + entier(0),
        drapeaux = 7,
    )
    val mdhd = boitePleine("mdhd", entier(0) + entier(0) + entier(FREQUENCE) + entier(0) + court(LANGUE_UND) + court(0))
    val hdlr = boitePleine("hdlr", entier(0) + "soun".toByteArray() + ByteArray(12) + byteArrayOf(0))
    val sowt = boite(
        "sowt",
        ByteArray(6) + court(1) + ByteArray(8) +
            court(1) + court(16) + court(0) + court(0) + entier(FREQUENCE shl 16),
    )
    val stbl = boite(
        "stbl",
        boitePleine("stsd", entier(1) + sowt) +
            boitePleine("stts", entier(0)) + boitePleine("stsc", entier(0)) +
            boitePleine("stsz", entier(0) + entier(0)) + boitePleine("stco", entier(0)),
    )
    val dinf = boite("dinf", boitePleine("dref", entier(1) + boitePleine("url ", ByteArray(0), drapeaux = 1)))
    val minf = boite("minf", boitePleine("smhd", court(0) + court(0)) + dinf + stbl)
    val trak = boite("trak", tkhd + boite("mdia", mdhd + hdlr + minf))
    val mvex = boite("mvex", boitePleine("trex", entier(PISTE) + entier(1) + entier(0) + entier(0) + entier(0)))
    return ftyp + boite("moov", mvhd + trak + mvex)
}

/**
 * Le segment numéro [numero] d'un direct découpé en segments de [secondes]
 * secondes : un fragment (`moof`) daté de son début, puis ses échantillons
 * (`mdat`), un par dixième de seconde.
 */
internal fun segmentHls(numero: Long, secondes: Int): ByteArray {
    val echantillons = secondes * ECHANTILLONS_PAR_SECONDE
    val duree = FREQUENCE / ECHANTILLONS_PAR_SECONDE
    val taille = duree * OCTETS_PAR_ECHANTILLON
    fun moof(decalage: Int): ByteArray {
        val trun = boitePleine(
            "trun",
            entier(echantillons) + entier(decalage) +
                (0 until echantillons).fold(ByteArray(0)) { acc, _ -> acc + entier(duree) + entier(taille) },
            drapeaux = TRUN_DECALAGE or TRUN_DUREES or TRUN_TAILLES,
        )
        val tfhd = boitePleine("tfhd", entier(PISTE), drapeaux = TFHD_BASE_DANS_MOOF)
        val tfdt = boitePleine("tfdt", long(numero * secondes * FREQUENCE), version = 1)
        return boite("moof", boitePleine("mfhd", entier((numero + 1).toInt())) + boite("traf", tfhd + tfdt + trun))
    }
    // Les données commencent après le fragment et l'en-tête de `mdat`.
    val fragment = moof(decalage = moof(0).size + EN_TETE_DE_BOITE)
    return fragment + boite("mdat", ByteArray(echantillons * taille))
}

/**
 * La liste de lecture d'un direct : [nombre] segments de [secondes] secondes à
 * partir du numéro [premier], sans `#EXT-X-ENDLIST`. Les segments s'appellent
 * `segN.m4s`, à côté de la liste ; l'initialisation est à l'adresse [init].
 */
internal fun listeHlsEnDirect(
    premier: Long,
    nombre: Int,
    secondes: Int,
    init: String = "init.mp4",
): String = buildString {
    appendLine("#EXTM3U")
    appendLine("#EXT-X-VERSION:7")
    appendLine("#EXT-X-TARGETDURATION:$secondes")
    appendLine("#EXT-X-MEDIA-SEQUENCE:$premier")
    appendLine("#EXT-X-MAP:URI=\"$init\"")
    for (n in premier until premier + nombre) {
        appendLine("#EXTINF:$secondes.0,")
        appendLine("seg$n.m4s")
    }
}

private fun boite(type: String, contenu: ByteArray): ByteArray =
    entier(EN_TETE_DE_BOITE + contenu.size) + type.toByteArray(Charsets.US_ASCII) + contenu

private fun boitePleine(type: String, contenu: ByteArray, version: Int = 0, drapeaux: Int = 0): ByteArray =
    boite(type, entier((version shl 24) or drapeaux) + contenu)

private fun entier(valeur: Int): ByteArray = ByteBuffer.allocate(4).putInt(valeur).array()
private fun court(valeur: Int): ByteArray = ByteBuffer.allocate(2).putShort(valeur.toShort()).array()
private fun long(valeur: Long): ByteArray = ByteBuffer.allocate(8).putLong(valeur).array()

/** La matrice identité d'une piste ou d'un film. */
private val MATRICE: ByteArray = ByteArrayOutputStream().apply {
    listOf(0x0001_0000, 0, 0, 0, 0x0001_0000, 0, 0, 0, 0x4000_0000).forEach { write(entier(it)) }
}.toByteArray()

private const val EN_TETE_DE_BOITE = 8
private const val PISTE = 1
private const val ECHELLE_DU_FILM = 1_000
private const val ECHANTILLONS_PAR_SECONDE = 10

/** `und`, langue indéterminée, sur trois lettres de cinq bits. */
private const val LANGUE_UND = 0x55C4
private const val TFHD_BASE_DANS_MOOF = 0x02_0000
private const val TRUN_DECALAGE = 0x00_0001
private const val TRUN_DUREES = 0x00_0100
private const val TRUN_TAILLES = 0x00_0200
