// Bağımsız Gradle build'i (ADR-0005): yük testleri (ADR-0033). Kökteki composite build de bu build'i içerir.
//
// Servislerin hiçbirine bağımlı değildir: onları HTTP üzerinden, çalışırken sınar. Servis sınıflarını görmez;
// bir yanıt biçimi değişirse bunu derleyici değil, simülasyonun kendi denetimleri yakalar.

pluginManagement {
    // Ortak build mantığı: reservation.load-test buradan gelir (ADR-0007).
    includeBuild("../build-logic")
}

rootProject.name = "load-tests"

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
