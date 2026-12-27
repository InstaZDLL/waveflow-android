package app.waveflow.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Les deux comparaisons du bureau, sur ses propres cas : ceux de
 * `collation/tests.rs`, puis ceux de la règle U8.
 */
class TriCommunTest {

    private fun parFold(vararg textes: String) = textes.toList().rangesPar(::CleFold)

    private fun parNom(vararg noms: String?) = noms.toList().rangesPar { it?.let(::CleNom) }

    // --- FOLD --------------------------------------------------------------------

    @Test
    fun `une initiale accentuee se range avec sa lettre`() {
        assertEquals(
            listOf("Alain", "Émilie", "eric", "Oasis", "Ödland", "Zoé"),
            parFold("Zoé", "Émilie", "eric", "Alain", "Ödland", "Oasis"),
        )
    }

    @Test
    fun `les lettres hors de la table se replient aussi`() {
        assertEquals(
            listOf("Lima", "Łódź", "Řeka", "Rosa", "Sara", "Ştefan", "Zeta"),
            parFold("Zeta", "Řeka", "Rosa", "Ştefan", "Łódź", "Lima", "Sara"),
        )
        // Ce que NFD laisse entier : ø vient d'une table, đ, ħ, ı et ŧ de l'autre.
        assertEquals(
            listOf("da", "đb", "dc", "ha", "ħb", "hc", "ia", "ıb", "ic", "oa", "øb", "oc", "ta", "ŧb", "tc"),
            parFold("ŧb", "øb", "ıb", "ħb", "đb", "tc", "oc", "ic", "hc", "dc", "ta", "oa", "ia", "ha", "da"),
        )
    }

    @Test
    fun `une egalite de pli se departage par l'accent, puis par le texte brut`() {
        assertTrue(CleFold("Eric") < CleFold("Éric"))
        // L'accent compte avant la casse, puis la capitale passe devant.
        assertTrue(CleFold("eric") < CleFold("Éric"))
        assertTrue(CleFold("è") < CleFold("É"))
        assertTrue(CleFold("eric") > CleFold("Eric"))
        assertEquals(0, CleFold("Éric").compareTo(CleFold("Éric")))
        assertNotEquals(0, CleFold("E\u0301ric").compareTo(CleFold("Éric")))
        assertEquals(listOf("E\u0301ric", "Erin"), parFold("Erin", "E\u0301ric"))
    }

    @Test
    fun `les autres ecritures gardent l'ordre de leurs points de code`() {
        assertEquals(listOf("Abba", "Ябеда", "東京"), parFold("東京", "Abba", "Ябеда"))
        // Hors du plan de base : après « Ａ » pleine chasse, malgré l'UTF-16.
        assertEquals(listOf("Ａ", "😀"), parFold("😀", "Ａ"))
    }

    @Test
    fun `la minuscule se prend lettre par lettre`() {
        // Un sigma final écrit « Σ » reste un « σ », qui suit « ς » : en
        // regardant le contexte, les deux seraient à égalité de pli.
        assertTrue(CleFold("ΑΣ") > CleFold("ας"))
        assertTrue(CleFold("ΑΣ") > CleFold("αςα"))
        // « İ » a pour minuscule un i suivi d'un point combinant, qui passe
        // après « á » : un simple « i » rangerait « İa » avant.
        assertTrue(CleFold("İa") > CleFold("iá"))
    }

    // --- La clé canonique ----------------------------------------------------------

    @Test
    fun `la cle canonique est celle du bureau`() {
        assertEquals("boney m", cleCanonique("Boney M."))
        assertEquals("bob marley and the wailers", cleCanonique("Bob Marley & The Wailers"))
        assertEquals("beyonce", cleCanonique("Beyoncé"))
        assertEquals("bjork", cleCanonique("Bjo\u0308rk"))
        assertEquals("a ha", cleCanonique("A-ha"))
        assertEquals("l imperatrice", cleCanonique("  L\u2019Impératrice "))
        assertEquals("東京 事変", cleCanonique("東京・事変"))
        assertEquals("e mc²", cleCanonique("E = mc²"))
        assertEquals("", cleCanonique("???"))
    }

    // --- NAME --------------------------------------------------------------------

    @Test
    fun `l'article initial s'ecarte`() {
        assertEquals(
            listOf("Air", "The Beatles", "Blur", "L'Impératrice", "Muse", "Les Rita Mitsouko"),
            parNom("The Beatles", "Air", "Les Rita Mitsouko", "L'Impératrice", "Blur", "Muse"),
        )
        assertEquals(listOf("Abba", "A-ha"), parNom("A-ha", "Abba"))
    }

    @Test
    fun `chaque article de la liste du bureau s'ecarte`() {
        val articles = listOf(
            "The", "A", "An", "Le", "La", "Les", "L'", "Der", "Die", "Das", "Het", "El", "Los", "Las", "Il", "Lo",
            "Gli",
        )
        articles.forEach { article ->
            assertEquals(article, listOf("Ma", "$article Mb", "Mc"), parNom("Mc", "$article Mb", "Ma"))
        }
    }

    @Test
    fun `ce qui n'est pas un article reste`() {
        // Un mot qui commence comme un article, un nom qui n'en est qu'un, le
        // « de » écarté de la liste, et un article au plus.
        assertEquals(
            listOf("De La Soul", "Lana Del Rey", "Sade", "The", "The The", "Theory of a Deadman", "Ugo"),
            parNom("Ugo", "Theory of a Deadman", "The The", "The", "Sade", "Lana Del Rey", "De La Soul"),
        )
    }

    @Test
    fun `le nom entier departage`() {
        assertTrue(CleNom("Kills") < CleNom("The Kills"))
        assertEquals(0, CleNom("The Kills").compareTo(CleNom("The Kills")))
    }

    @Test
    fun `deux graphies d'un nom sont a egalite, et gardent l'ordre recu`() {
        assertEquals(0, CleNom("Björk").compareTo(CleNom("bjork")))
        assertEquals(listOf("bjork", "Björk", "Blur"), parNom("Blur", "bjork", "Björk"))
        assertEquals(listOf("Björk", "bjork", "Blur"), parNom("Blur", "Björk", "bjork"))
    }

    // --- Les absences et le coût ---------------------------------------------------

    @Test
    fun `une valeur absente se range en dernier`() {
        assertEquals(listOf("Abba", "東京", null, null), parNom(null, "東京", null, "Abba"))
    }

    @Test
    fun `chaque cle se calcule une seule fois`() {
        var calculs = 0
        val ranges = (1..500).shuffled().rangesPar {
            calculs++
            it
        }

        assertEquals((1..500).toList(), ranges)
        assertEquals(500, calculs)
    }
}
