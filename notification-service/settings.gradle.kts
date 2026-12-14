// Bağımsız Gradle build'i (ADR-0005). Kökteki composite build de bu build'i içerir.

pluginManagement {
    // Ortak build mantığı: ticketing.* convention plugin'leri buradan gelir (ADR-0007).
    includeBuild("../build-logic")
}

rootProject.name = "notification-service"

dependencyResolutionManagement {
    // Depolar merkezi olarak burada tanımlanır; build dosyasında repositories {} yazılırsa build kırılır.
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        mavenCentral()
    }
    // Ortak version catalog (ADR-0004).
    versionCatalogs {
        create("libs") {
            from(files("../gradle/libs.versions.toml"))
        }
    }
}
