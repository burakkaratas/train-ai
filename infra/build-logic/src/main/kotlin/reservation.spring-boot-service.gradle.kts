// Convention plugin: çalıştırılabilir Spring Boot servisi.
// Kullanım: plugins { id("reservation.spring-boot-service") }
//
// Eklentiler birbirinin üstüne kurulur: bu eklenti önce reservation.java-conventions'ı uygular.
// Servise özel olan (hangi starter'ın kullanıldığı gibi) servisin kendi build dosyasında kalır.

import org.springframework.boot.gradle.tasks.run.BootRun

plugins {
    id("reservation.java-conventions")
    // Sürüm yazılmaz: eklenti build-logic'in classpath'inde, sürümü catalog'dan (ADR-0004).
    id("org.springframework.boot")
    // ADR-0048: servisler arası HTTP sözleşme testi (contractTest suite'i).
    id("reservation.contract-test")
    // ADR-0049: konteyner imajı (bootBuildImage, Paketo buildpacks).
    id("reservation.container-image")
}

dependencies {
    implementation(library("spring-boot-starter-actuator"))
    // ADR-0013: ortak auto-configuration. Her servis JWT ister; güvenlik kodu servislerde yazılmaz.
    implementation(library("platform-starter"))
    testImplementation(bundle("webmvc-test"))
    // MockMvc'de jwt() ile sahte kimlik: slice testleri Keycloak'suz çalışır.
    testImplementation(library("spring-boot-starter-security-oauth2-resource-server-test"))
    // ADR-0010: ortak mimari kuralları (ArchUnit + JUnit 6 motoru geçişli gelir).
    testImplementation(library("architecture-rules"))
    // ADR-0016: ErrorCatalogTest. Hata kodlarını ve kataloğu build sırasında denetler.
    testImplementation(testFixtures(library("platform-starter")))
}

// ADR-0015: servisin yayınlanmış API sözleşmesi. Koddan üretilen belgenin repodaki kopyasıdır; API değişikliği
// PR diff'inde bu dosyada görünür.
val openApiContract = layout.projectDirectory.file("src/main/openapi/openapi.yaml")
val contractFileProperty = "reservation.openapi.contract-file"

testing.suites.named<JvmTestSuite>("integrationTest") {
    dependencies {
        implementation.bundle(bundle("webmvc-test"))
        // ADR-0013: gerçek Keycloak (Testcontainers) ve her servisin miras aldığı AbstractSecurityBaselineIT.
        // ADR-0015: AbstractOpenApiContractIT, ADR-0016: AbstractErrorModelIT de buradan gelir.
        implementation(testFixtures(library("platform-starter")))
    }
    targets.configureEach {
        testTask.configure {
            systemProperty(contractFileProperty, openApiContract.asFile.absolutePath)
            // Dosya elle değiştirilirse test yeniden çalışır; yoksa Gradle "up-to-date" deyip atlardı.
            inputs.files(openApiContract).withPropertyName("openApiContract")
        }
    }
}

// ADR-0015: bilinçli bir API değişikliğinden sonra sözleşme dosyasını yeniden yazar.
//   ./gradlew updateOpenApi
// Yalnızca sözleşme testi çalışır; Keycloak (Docker) gerekmez.
tasks.register<Test>("updateOpenApi") {
    group = "documentation"
    description = "src/main/openapi/openapi.yaml dosyasını koddan üretilen OpenAPI belgesiyle yeniden yazar."
    val integrationTest = sourceSets.named("integrationTest").get()
    testClassesDirs = integrationTest.output.classesDirs
    classpath = integrationTest.runtimeClasspath
    useJUnitPlatform()
    filter {
        includeTestsMatching("*OpenApiContractIT.publishedContractMatchesCode")
    }
    systemProperty(contractFileProperty, openApiContract.asFile.absolutePath)
    systemProperty("reservation.openapi.update", "true")
    outputs.file(openApiContract)
    outputs.upToDateWhen { _ -> false }
}

tasks.named<BootRun>("bootRun") {
    // JEP 519 (JDK 25): Compact Object Headers. Nesne başlığı 12 bayttan 8 bayta iner. JEP 472: Pyroscope'un async-profiler'ı
    // yerel kütüphanesini System::load ile yükler (ADR-0063); yerel erişim açıkça verilir, imajda da (container-image).
    // ADR-0065: önizleme özellikleri (derlemeyle aynı bayrak).
    jvmArgs("-XX:+UseCompactObjectHeaders", "--enable-native-access=ALL-UNNAMED", "--enable-preview")
    // ADR-0045: geliştirici makinesi "dev" profiliyle çalışır: okunur log, compose'daki parolalar, API belgesi ve
    // geliştirmeye yarayan actuator uçları açık. Profilsiz çalışma (container, CI, üretim) "prod" kadar sıkıdır.
    // Varsayılan profil: --spring.profiles.active=... verilirse o geçerli olur.
    systemProperty("spring.profiles.default", "dev")
}
