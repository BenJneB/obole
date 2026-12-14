// Le dépôt Google ne sert que pour ses propres groupes. Sans ce filtre, toute dépendance y est cherchée d'abord, et
// une erreur serveur passagère de Google arrête la résolution au lieu de passer au dépôt suivant (CI A2/A3 : plugin
// Kotlin Compose « introuvable »).
fun RepositoryHandler.googleOnly() = google {
    content {
        includeGroupByRegex("com\\.android(\\..*)?")
        includeGroupByRegex("com\\.google(\\..*)?")
        includeGroupByRegex("androidx(\\..*)?")
    }
}

pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android(\\..*)?")
                includeGroupByRegex("com\\.google(\\..*)?")
                includeGroupByRegex("androidx(\\..*)?")
            }
        }
        // Miroir de Maven Central chez Google, d'abord : Maven Central limite les téléchargements des machines de la CI
        // (« 429 Too Many Requests ») ; il reste en secours.
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        googleOnly()
        // Miroir de Maven Central chez Google, d'abord : Maven Central limite les téléchargements des machines de la CI
        // (« 429 Too Many Requests ») ; il reste en secours.
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        mavenCentral()
    }
}
rootProject.name = "Obole"
include(":app")
