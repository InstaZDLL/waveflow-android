package app.waveflow.benchmark

import android.graphics.Point
import android.os.Build
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.regex.Pattern

/**
 * Scénario 5 (lot 6) : le défilement d'une longue playlist, qui tient toute la
 * bibliothèque de l'émulateur.
 *
 * La playlist se remplit avant la mesure, une fois par scénario, par les
 * gestes de l'utilisateur ([remplirLaPlaylist]) : la base de l'application ne
 * s'atteint pas autrement depuis le banc, la variante mesurée n'étant pas
 * déboguable. Les mêmes gestes valent pour `main` et pour le lot 6 — le menu
 * d'une ligne de titre, puis la feuille « Ajouter à une playlist », qui n'ont
 * pas changé —, si bien que les deux mesurent la même playlist.
 *
 * Seul le défilement est mesuré : le démarrage et la navigation jusqu'à la
 * playlist se font dans `setupBlock`, hors de la trace.
 */
@RunWith(AndroidJUnit4::class)
class DefilementPlaylistBenchmark {
    @get:Rule
    val regle = MacrobenchmarkRule()

    @Before
    fun preparer() {
        // Sous l'API 34, sur un appareil non rooté, CompilationMode.Partial
        // réinstalle l'application avant la mesure, et sa base avec : la
        // playlist remplie ici n'existerait plus.
        assumeTrue(
            "La playlist du banc ne survit pas à la réinstallation de Partial sous l'API 34",
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
        )
        repartirDUneInstallationNeuve()
        remplirLaPlaylist()
    }

    @Test
    fun defilementDUnePlaylist() = regle.measureRepeated(
        packageName = PAQUET,
        metrics = listOf(FrameTimingMetric()),
        compilationMode = CompilationMode.Partial(),
        iterations = ITERATIONS,
        setupBlock = {
            demarrerSurLAccueil()
            ouvrirLesTitres()
            ouvrirLaPlaylist()
        },
    ) {
        faireDefiler()
    }
}

/** Le nom de la playlist que remplit le banc. */
private const val PLAYLIST = "Banc longue"

/** Au moins autant de titres sur l'appareil : le jeu en pousse 60, l'image de l'AVD en ajoute. */
private const val TITRES_AU_MOINS = 60

/** La part de la hauteur de la liste que parcourt un glissement de remplissage. */
private const val PAS_DE_GLISSEMENT = 0.6f

/**
 * Les pas de chaque segment d'un glissement, de 5 ms chacun : 100 ms pour la
 * course, puis 100 ms le doigt immobile, que le suivi de vitesse lit comme un
 * arrêt avant le lâcher.
 */
private const val ETAPES_DU_GLISSEMENT = 20

/** Deux glissements sans menu nouveau : la liste est au bout. */
private const val GLISSEMENTS_A_VIDE = 2

/** Le compte d'une playlist dans la vue des playlists : « 1 titre », « 72 titres ». */
private val COMPTE_DE_TITRES = Pattern.compile("""\d+ titres?""")

/** Les lancers vers le haut qui ramènent la liste des titres à son en-tête, au plus. */
private const val REMONTEES = 10

/** Les lectures de la liste qu'une recomposition peut périmer avant d'abandonner. */
private const val RELECTURES = 5

/**
 * Depuis la bibliothèque, ouvre la vue des playlists puis la playlist du
 * banc, et attend sa liste. « Aléatoire » est l'action de l'en-tête que
 * l'ancienne page et celle du lot 6 ont en commun.
 */
internal fun MacrobenchmarkScope.ouvrirLaPlaylist() {
    device.wait(Until.findObject(By.text("Playlists")), ATTENTE_MS)?.click()
        ?: error("Introuvable après $ATTENTE_S s : la pastille Playlists")
    device.wait(Until.findObject(By.text(PLAYLIST)), ATTENTE_MS)?.click()
        ?: error("Introuvable après $ATTENTE_S s : la playlist « $PLAYLIST » — le remplissage a-t-il eu lieu ?")
    device.wait(Until.findObject(By.text("Aléatoire")), ATTENTE_MS)
        ?: error("Introuvable après $ATTENTE_S s : la page de la playlist")
}

/**
 * Crée la playlist du banc et y met chaque titre de la liste des titres, dans
 * leur ordre, par le menu de chaque ligne : « Ajouter à une playlist », puis
 * « Nouvelle playlist » pour le premier et le nom de la playlist pour les
 * suivants. L'application est arrêtée une fois la playlist enregistrée.
 *
 * Une ligne se reconnaît à son menu (« Options de … ») ; seul un menu entier à
 * l'écran est touché, pour que l'appui ne tombe pas sur la barre voisine. Le
 * menu est retrouvé par sa description au moment de le toucher : la liste se
 * recompose quand la feuille d'ajout se ferme, et un nœud lu avant ne vaut plus.
 *
 * Le menu ne porte que le titre du morceau : deux morceaux de même titre ne
 * se distinguent pas, et le second ne serait jamais ajouté. Le remplissage
 * exige donc autant de menus distincts que l'accueil compte de titres, et
 * s'arrête sinon, plutôt que de laisser mesurer une playlist incomplète.
 *
 * Un menu touché ne prouve pas pour autant un titre enregistré : la feuille se
 * ferme avant que l'écriture ne finisse, et un ajout raté n'affiche qu'un
 * message. Le remplissage attend donc que la vue des playlists compte autant
 * de titres dans celle du banc ([attendreLaPlaylistComplete]) : l'application
 * n'est arrêtée qu'ensuite, et aucune écriture ne meurt avec elle.
 */
internal fun remplirLaPlaylist() {
    val appareil = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
    appareil.executeShellCommand("am start -W -n $PAQUET/.MainActivity")
    val compteur = appareil.attendre(By.textEndsWith(" sur l'appareil"), "les compteurs de l'accueil").text
    val titres = Regex("""^(\d+) titres? · """).find(compteur)?.groupValues?.get(1)?.toInt()
        ?: error("Nombre de titres illisible dans « $compteur »")
    check(titres >= TITRES_AU_MOINS) {
        "$titres titres seulement sur l'appareil : la bibliothèque de l'émulateur est-elle préparée ?"
    }
    appareil.attendre(By.text("Bibliothèque"), "l'onglet Bibliothèque").click()
    appareil.attendre(By.descStartsWith("Options de "), "la liste des titres")

    val faits = mutableSetOf<String>()
    var aVide = 0
    while (aVide < GLISSEMENTS_A_VIDE) {
        val menu = appareil.prochainMenu(faits)
        if (menu == null) {
            appareil.glisserVersLeBas()
            aVide++
            continue
        }
        aVide = 0
        faits += menu
        appareil.attendre(By.desc(menu), "le menu de la ligne $menu").click()
        appareil.attendre(By.text("Ajouter à une playlist"), "le menu de la ligne").click()
        if (faits.size == 1) {
            appareil.attendre(By.text("Nouvelle playlist"), "la feuille d'ajout").click()
            appareil.attendre(By.clazz("android.widget.EditText"), "le champ du nom").text = PLAYLIST
            appareil.attendre(By.text("Créer"), "le bouton Créer").click()
        } else {
            appareil.attendre(By.text(PLAYLIST), "la playlist dans la feuille").click()
        }
        check(appareil.wait(Until.gone(By.text("Nouvelle playlist")), ATTENTE_MS)) {
            "La feuille d'ajout ne s'est pas fermée"
        }
    }
    check(faits.size == titres) {
        "${faits.size} titres distincts dans la playlist, pour $titres sur l'appareil : deux morceaux " +
            "portent-ils le même titre, ou une ligne a-t-elle échappé au défilement ?"
    }
    appareil.attendreLaPlaylistComplete(titres)
    appareil.executeShellCommand("am force-stop $PAQUET")
}

/**
 * Depuis le bout de la liste des titres, ouvre la vue des playlists et attend
 * que la playlist du banc y compte [titres] titres. Ce compte est celui que la
 * base tient, titres résolus dans la bibliothèque — l'ancienne vue et celle du
 * lot 6 l'affichent toutes deux sous le nom. L'attente laisse finir les
 * dernières écritures ; au-delà, le remplissage s'arrête sur le compte lu.
 *
 * La pastille Playlists est dans l'en-tête de la liste, premier élément de sa
 * grille : au bout de la liste, il n'est plus composé, et la liste remonte
 * d'abord jusqu'à lui. La vue des titres affiche aussi « N titres », son propre
 * compte, et reste à l'écran le temps du fondu : le compte de la playlist ne se
 * lit qu'une fois ses lignes parties — aucune vue des playlists n'a de menu
 * « Options de … ».
 */
private fun UiDevice.attendreLaPlaylistComplete(titres: Int) {
    remonterJusquA(By.text("Playlists"), "la pastille Playlists")
    attendre(By.text("Playlists"), "la pastille Playlists").click()
    check(wait(Until.gone(By.descStartsWith("Options de ")), ATTENTE_MS)) {
        "La liste des titres est encore à l'écran après $ATTENTE_S s"
    }
    attendre(By.text(PLAYLIST), "la playlist « $PLAYLIST » dans la vue des playlists")
    // Les données de l'application sont effacées avant le remplissage
    // (`pm clear`) : la playlist du banc est la seule, ce compte est le sien.
    if (wait(Until.hasObject(By.text("$titres titres")), ATTENTE_MS)) return
    val lus = findObjects(By.text(COMPTE_DE_TITRES)).map { it.text }
    error("La playlist « $PLAYLIST » compte $lus dans la vue des playlists, pour $titres titres ajoutés")
}

/**
 * Fait remonter la liste la plus haute de l'écran, lancer après lancer, jusqu'à
 * ce que [cible] soit à l'écran ; s'arrête au bout de [REMONTEES] lancers.
 */
private fun UiDevice.remonterJusquA(cible: BySelector, quoi: String) {
    repeat(REMONTEES) {
        if (hasObject(cible)) return
        val liste = findObjects(By.scrollable(true)).maxByOrNull { it.visibleBounds.height() }
            ?: error("Aucune liste qui défile à l'écran")
        liste.fling(Direction.UP)
        waitForIdle(ATTENTE_MS)
    }
    check(hasObject(cible)) { "Introuvable après $REMONTEES remontées de la liste : $quoi" }
}

/**
 * La description du premier menu entier à l'écran qui n'est pas encore fait, ou
 * null s'il n'y en a pas. Un nœud que la liste recompose pendant la lecture
 * lève StaleObjectException : la liste est alors relue, une fois au repos.
 */
private fun UiDevice.prochainMenu(faits: Set<String>): String? {
    repeat(RELECTURES) {
        try {
            return findObjects(By.descStartsWith("Options de "))
                .firstOrNull {
                    it.contentDescription !in faits && it.visibleBounds.height() >= it.visibleBounds.width()
                }
                ?.contentDescription
        } catch (_: StaleObjectException) {
            waitForIdle(ATTENTE_MS)
        }
    }
    error("La liste des titres se recompose encore après $RELECTURES lectures")
}

/**
 * Fait monter la liste la plus haute de l'écran d'une part de sa hauteur, et
 * de cette part seulement. Le doigt reste immobile au point d'arrivée avant de
 * se lever : lâché en pleine vitesse, il lancerait la liste, qui irait sur son
 * élan au-delà de la course et ferait passer des lignes sans qu'elles soient
 * jamais entières à l'écran (71 titres sur 72 au premier essai du contrôle).
 */
private fun UiDevice.glisserVersLeBas() {
    val liste = findObjects(By.scrollable(true)).maxByOrNull { it.visibleBounds.height() }
        ?: error("Aucune liste qui défile à l'écran")
    val bornes = liste.visibleBounds
    val x = bornes.centerX()
    val course = (bornes.height() * PAS_DE_GLISSEMENT).toInt()
    val depart = Point(x, bornes.centerY() + course / 2)
    val arrivee = Point(x, bornes.centerY() - course / 2)
    swipe(arrayOf(depart, arrivee, arrivee), ETAPES_DU_GLISSEMENT)
    waitForIdle(ATTENTE_MS)
}

private fun UiDevice.attendre(selecteur: BySelector, quoi: String): UiObject2 =
    wait(Until.findObject(selecteur), ATTENTE_MS) ?: error("Introuvable après $ATTENTE_S s : $quoi")
