/*
 * Les mesures de performance de l'application (lot M de l'intégration de
 * Sonic Editorial, `docs/design/integration-sonic-editorial.md`).
 *
 * Un module de test à part, qui installe la variante `benchmark` de `:app` à
 * côté de son propre APK et la pilote de l'extérieur, comme un utilisateur :
 * macrobenchmark chronomètre, UiAutomator touche l'écran. Il se lance à la
 * main, l'émulateur démarré et préparé par `scripts/preparer-avd.sh` :
 *
 *     ./gradlew :benchmark:connectedBenchmarkAndroidTest
 *
 * Les résultats et leur lecture : `docs/design/mesures-sonic-editorial.md`.
 */
plugins {
    alias(libs.plugins.android.test)
}

android {
    namespace = "app.waveflow.benchmark"
    // Le même niveau que `:app`, dont il partage les dépendances androidx.
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        minSdk = 26
        targetSdk = 36

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // Macrobenchmark refuse un émulateur : ses chiffres dépendent de
        // l'hôte. On le lui permet, puisque c'est le seul appareil du dépôt ;
        // la mention reste dans le nom de chaque résultat (`EMULATOR_…`), et
        // ces chiffres ne se comparent qu'au sein d'une même séance.
        testInstrumentationRunnerArguments["androidx.benchmark.suppressErrors"] = "EMULATOR"
    }

    buildTypes {
        // Le seul type de build du module. Il porte le nom de celui de
        // `:app`, qu'il installe ; `matchingFallbacks` couvre les
        // dépendances qui n'ont qu'une release.
        create("benchmark") {
            isDebuggable = true
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += "release"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    targetProjectPath = ":app"
    // L'APK de test se lance lui-même, à côté de l'application : c'est ce qui
    // lui permet de la tuer et de la relancer entre deux itérations.
    experimentalProperties["android.experimental.self-instrumenting"] = true
}

// Pas de variante `debug` : `assembleDebug`, `lintDebug` et
// `testDebugUnitTest`, que lancent `checks.sh` et la CI, n'ont donc rien à
// faire ici. Seuls ktlint et Detekt lisent le module.
androidComponents {
    beforeVariants(selector().all()) { variante ->
        variante.enable = variante.buildType == "benchmark"
    }
}

dependencies {
    implementation(libs.androidx.benchmark.macro.junit4)
    implementation(libs.androidx.test.uiautomator)
    implementation(libs.androidx.test.ext.junit)
}
