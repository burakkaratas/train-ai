// Bağımsız Gradle build'i: tüm servislerin paylaştığı ArchUnit kuralları (ADR-0010).
//
// Servisler bunu kendi settings.gradle.kts dosyalarında includeBuild("../infra/architecture-rules") ile dahil eder ve
// testImplementation("com.reservation:architecture-rules") olarak kullanır. Gradle bu bağımlılığı bir Maven deposundan
// değil, buradaki kaynak koddan derleyerek karşılar (composite build "dependency substitution").

pluginManagement {
    includeBuild("../build-logic")
}

rootProject.name = "architecture-rules"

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
