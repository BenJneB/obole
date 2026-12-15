plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.room)
}

// Valeurs locales : variable d'environnement, sinon ligne `NOM=valeur` du fichier android/.env, sinon du .env à la
// racine du dépôt (tous deux ignorés par git, modèle dans android/.env.example). Relus à chaque build.
fun readDotEnv(file: RegularFile): Map<String, String> = providers.fileContents(file).asText.orNull
    ?.lineSequence()
    ?.map(String::trim)
    ?.filter { it.isNotEmpty() && !it.startsWith("#") && '=' in it }
    ?.associate { it.substringBefore('=').trim() to it.substringAfter('=').trim().removeSurrounding("\"") }
    .orEmpty()
val dotEnv: Map<String, String> =
    readDotEnv(rootProject.layout.projectDirectory.file("../.env")) + readDotEnv(rootProject.layout.projectDirectory.file(".env"))
fun env(name: String): String? =
    (providers.environmentVariable(name).orNull ?: dotEnv[name])?.takeIf { it.isNotBlank() }

// Signature stable des APK distribués : fournie par GitHub Actions (secrets du dépôt, voir android/README.md)
// ou, en local, par des variables du même nom (environnement ou .env). Sans elle, l'APK release est signé avec la
// clé de debug : il s'installe, mais ne pourra pas être mis à jour par un APK signé avec la vraie clé.
// Chemin relatif : lu depuis android/app/.
val keystorePath = env("ANDROID_KEYSTORE_FILE")
val keystore = keystorePath?.let { file(it) }?.takeIf { it.isFile }
val storePass = env("ANDROID_KEYSTORE_PASSWORD")
val alias = env("ANDROID_KEY_ALIAS")
val keyPass = env("ANDROID_KEY_PASSWORD")
// Les quatre valeurs ou rien : une clé sans mot de passe ferait échouer assembleRelease.
val signingComplete = keystore != null && storePass != null && alias != null && keyPass != null
when {
    keystorePath != null && keystore == null ->
        logger.warn("Keystore introuvable (${file(keystorePath)}) : APK release signé avec la clé de debug.")
    keystorePath == null && (storePass != null || alias != null || keyPass != null) ->
        logger.warn("ANDROID_KEYSTORE_FILE manquant : APK release signé avec la clé de debug.")
    keystore != null && !signingComplete ->
        logger.warn("Signature incomplète (mot de passe ou alias manquant) : APK release signé avec la clé de debug.")
}

// Numéro de version : numéro du passage GitHub Actions, pour que chaque APK s'installe par-dessus le précédent.
// Même calcul dans .github/workflows/android.yml (VERSION_CODE / VERSION_NAME).
val buildNumber = env("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1

android {
    namespace = "fr.obole.app"
    // API 37.1 : exigée par Compose 1.13 (compose-bom 2026.12.00) ; targetSdk reste 37.
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        applicationId = "fr.obole.app"
        minSdk = 26
        targetSdk = 37
        versionCode = buildNumber
        versionName = "2.0.$buildNumber"
        // Clé Numista par défaut (NUMISTA_API_KEY, builds locaux) : évite de la saisir ; lisible dans l'APK, qui ne
        // doit donc pas être distribué. Vide en CI (le workflow ne la fournit pas). Une clé saisie dans Réglages prime.
        buildConfigField("String", "NUMISTA_API_KEY", "\"" + env("NUMISTA_API_KEY").orEmpty().replace("\\", "").replace("\"", "") + "\"")
    }

    signingConfigs {
        if (signingComplete) {
            create("release") {
                storeFile = keystore
                storePassword = storePass
                keyAlias = alias
                keyPassword = keyPass
            }
        }
    }

    buildTypes {
        // APK de développement (installé par USB) : autre paquet, nommé « Obole dev » (src/debug/res), pour
        // cohabiter avec l'APK release signé par la CI.
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-dev"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    // Tests Robolectric (vraie base SQLite sur la JVM, catalogue lu dans les assets) : ressources de l'appli requises.
    testOptions.unitTests.isIncludeAndroidResources = true

    // Android Lint (./gradlew lintDebug, job « Lint » de la CI) : le moindre avertissement fait échouer.
    lint {
        warningsAsErrors = true
        abortOnError = true
        disable += setOf("GradleDependency", "AndroidGradlePluginVersion", "NewerVersionAvailable")
    }
}

// En CI, un avertissement du compilateur Kotlin fait échouer le build (en local, il reste un avertissement).
kotlin {
    compilerOptions {
        allWarningsAsErrors = env("CI") == "true"
    }
}

// Schémas de la base versionnés dans le dépôt, pour écrire les migrations des phases suivantes.
room {
    schemaDirectory("$projectDir/schemas")
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.datastore.preferences)
    implementation(libs.okhttp)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    implementation(libs.androidx.exifinterface)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
}
