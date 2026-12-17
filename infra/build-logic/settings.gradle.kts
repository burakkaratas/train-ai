// build-logic: tüm servislerin ortak build mantığı (convention plugin'ler, ADR-0007).
//
// Bu bir "included build"dir. Her servis kendi settings.gradle.kts dosyasında
//   pluginManagement { includeBuild("../infra/build-logic") }
// satırıyla bunu dahil eder ve buradaki eklentileri id("reservation.xxx") ile uygular.
rootProject.name = "build-logic"

dependencyResolutionManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
    // Servislerle aynı catalog: eklenti sürümleri de tek yerden yönetilir.
    versionCatalogs {
        create("libs") {
            from(files("../gradle/libs.versions.toml"))
        }
    }
}
