// Bağımsız Gradle build'i: tüm servislerin paylaştığı auto-configuration kütüphanesi (ADR-0013).
//
// Servisler bunu kendi settings.gradle.kts dosyalarında includeBuild("../platform-starter") ile dahil eder ve
// implementation("com.reservation:platform-starter") olarak kullanır. architecture-rules gibi, Gradle bu bağımlılığı
// bir Maven deposundan değil, buradaki kaynak koddan derleyerek karşılar (composite build "dependency substitution").

pluginManagement {
    includeBuild("../infra/build-logic")
}

rootProject.name = "platform-starter"

// ADR-0016: mimari kurallarının bir kısmı (exception tipleri, @NullMarked) bu kütüphanenin kendi koduna da uygulanır.
includeBuild("../infra/architecture-rules")

dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        mavenCentral()
    }
    versionCatalogs {
        create("libs") {
            from(files("../infra/gradle/libs.versions.toml"))
        }
    }
}
