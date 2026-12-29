// Ortak ayarların tamamı (Java 25, test suite'leri, Mockito agent, BOM, Actuator, bootRun) convention
// plugin'den gelir: infra/build-logic/src/main/kotlin/reservation.spring-boot-service.gradle.kts (ADR-0007).
// Burada sadece bu servise özel olanlar durur.
plugins {
    id("reservation.spring-boot-service")
    // ADR-0022: PostgreSQL, kendi rolü ve şeması (application.yaml: reservation.persistence.schema).
    id("reservation.persistence")
    // ADR-0029: Redis, kendi kullanıcısı ve öneki (application.yaml: reservation.redis.namespace).
    id("reservation.redis")
    // ADR-0072, ADR-0076: saga'nın satış komutunu dinler; satışın sonucunu inventory.events'e yazar.
    id("reservation.kafka")
}

dependencies {
    implementation(libs.spring.boot.starter.webmvc)
    // Bean Validation (@NotBlank, @Positive; ADR-0011) platform-starter'dan gelir: mesajları katalogdadır (ADR-0017).
}

reservationEvents {
    // Ödeme orkestrasyonu (ADR-0076): saga'nın komutları, şemalar saga-service/src/main/avro'dan.
    consumes("saga-service")
    // Üyeliğin yerel kopyası (ADR-0105): membership.events, şema membership-service/src/main/avro'dan.
    consumes("membership-service")
}

// Olay sözleşmelerinin taban sınıfı yayıncının paketinde (ADR-0072, ADR-0076): contracts/saga/events ->
// adapter.out.messaging; katalogunki de (contracts/reporting/catalog -> CatalogEventsBase, ADR-0083). HTTP
// sözleşmelerininki web adaptöründe kalır (contracts/booking -> BookingBase).
contracts {
    setBaseClassMappings(
        mapOf(
            ".*events.*" to "com.reservation.inventory.adapter.out.messaging.SaleEventsBase",
            ".*catalog.*" to "com.reservation.inventory.adapter.out.messaging.CatalogEventsBase",
        ),
    )
}
