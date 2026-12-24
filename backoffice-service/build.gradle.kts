// Ortak ayarların tamamı (Java 25, test suite'leri, Mockito agent, BOM, Actuator, bootRun) convention
// plugin'den gelir: infra/build-logic/src/main/kotlin/reservation.spring-boot-service.gradle.kts (ADR-0007).
// Burada sadece bu servise özel olanlar durur.
plugins {
    id("reservation.spring-boot-service")
    // ADR-0089: ADMIN backoffice'i Vaadin Flow ile, sunucu tarafında BFF. Veritabanı, Redis, Kafka yok: veriyi gateway
    // üzerinden sahip servislerden ve reporting-service'ten okur.
    id("reservation.vaadin")
}

dependencies {
    // Kullanılan Vaadin bileşenleri (ADR-0089); geri kalan katalog reservation.vaadin'de dışarıda.
    implementation(libs.bundles.backoffice.vaadin.components)
}

testing.suites.named<JvmTestSuite>("integrationTest") {
    dependencies {
        // ADR-0089: gateway'in yerinde WireMock; adaptörün yolları, başlıkları ve hata çevirisi gerçek HTTP'de.
        implementation(libs.wiremock.jetty12)
    }
}
