// Bağımsız Gradle build'i (ADR-0005). Kökteki composite build de bu build'i içerir.
rootProject.name = "notification-service"

dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        mavenCentral()
    }
    versionCatalogs {
        create("libs") {
            from(files("../gradle/libs.versions.toml"))
        }
    }
}
