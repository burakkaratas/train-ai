// Ortak ayarların tamamı (Java 25, test suite'leri, Mockito agent, BOM, Actuator, bootRun) convention
// plugin'den gelir: infra/build-logic/src/main/kotlin/reservation.spring-boot-service.gradle.kts (ADR-0007).
// Burada sadece bu servise özel olanlar durur.
plugins {
    id("reservation.spring-boot-service")
    // ADR-0022: PostgreSQL, kendi rolü ve şeması (application.yaml: reservation.persistence.schema).
    id("reservation.persistence")
    // ADR-0029: Redis, kendi kullanıcısı ve öneki (application.yaml: reservation.redis.namespace).
    id("reservation.redis")
    // ADR-0072, ADR-0076: booking.events'i yayınlar; ödemenin sonucunu saga'nın komutlarından dinler.
    id("reservation.kafka")
}

dependencies {
    implementation(libs.spring.boot.starter.webmvc)
}

reservationEvents {
    // Ödeme orkestrasyonu (ADR-0076): saga'nın komutları, şemalar saga-service/src/main/avro'dan.
    consumes("saga-service")
    // İptal (ADR-0094): sağlayıcının iptali inventory'nin katalog olaylarından, şemalar inventory-service/src/main/avro'dan.
    consumes("inventory-service")
}

// Mesaj sözleşmelerinin taban sınıfı yayıncının paketinde (ADR-0072, ADR-0076): booking'in bütün sözleşmeleri
// olaylarının (contracts/notification, contracts/saga) -> adapter.out.messaging. booking HTTP
// sözleşmesi yazmaz, yalnızca tüketir (reservation.contract-test).
contracts {
    setBaseClassMappings(
        mapOf(".*" to "com.reservation.booking.adapter.out.messaging.BookingEventsBase"),
    )
}
