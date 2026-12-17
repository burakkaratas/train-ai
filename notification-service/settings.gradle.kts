// Bağımsız Gradle build'i (ADR-0005). Kökteki composite build de bu build'i içerir.

pluginManagement {
    // Ortak build mantığı: reservation.* convention plugin'leri buradan gelir (ADR-0007).
    includeBuild("../build-logic")
}

rootProject.name = "notification-service"

// Ortak ArchUnit kuralları (ADR-0010): testImplementation("com.reservation:architecture-rules") kaynak koddan derlenir.
includeBuild("../architecture-rules")
// Ortak auto-configuration (ADR-0013): implementation("com.reservation:platform-starter") da kaynak koddan derlenir.
includeBuild("../platform-starter")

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
