// Bu dosya Gradle'a "burası bir build'in köküdür" der.
// Her servis kendi settings.gradle.kts dosyasına sahiptir ve bağımsız olarak build edilir.
rootProject.name = "event-service"

dependencyResolutionManagement {
    // Bağımlılık depoları burada, merkezi olarak tanımlanır.
    // FAIL_ON_PROJECT_REPOS: build.gradle.kts içinde ayrıca repositories {} yazılırsa build hata verir.
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        mavenCentral()
    }

    // Ortak version catalog (ADR-0004). Varsayılan konum bu build'in kendi gradle/ klasörüdür;
    // biz depo kökündeki ortak dosyayı kullanıyoruz.
    versionCatalogs {
        create("libs") {
            from(files("../gradle/libs.versions.toml"))
        }
    }
}
