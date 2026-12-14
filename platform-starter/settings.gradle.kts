// Bağımsız Gradle build'i: tüm servislerin paylaştığı auto-configuration kütüphanesi (ADR-0013).
//
// Servisler bunu kendi settings.gradle.kts dosyalarında includeBuild("../platform-starter") ile dahil eder ve
// implementation("com.ticketing:platform-starter") olarak kullanır. architecture-rules gibi, Gradle bu bağımlılığı
// bir Maven deposundan değil, buradaki kaynak koddan derleyerek karşılar (composite build "dependency substitution").

pluginManagement {
    includeBuild("../build-logic")
}

rootProject.name = "platform-starter"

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
