// Bağımsız Gradle build'i (ADR-0005): uçtan uca testler (ADR-0093). Kökteki composite build de bu build'i içerir.
//
// Servislerin hiçbirine bağımlı değildir: onları HTTP üzerinden, çalışırken sınar. Servis sınıflarını görmez;
// bir yanıt biçimi değişirse bunu derleyici değil, testin kendi denetimleri yakalar.

pluginManagement {
    // Ortak build mantığı: reservation.e2e-test buradan gelir (ADR-0007).
    includeBuild("../build-logic")
}

rootProject.name = "e2e-tests"

dependencyResolutionManagement {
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
