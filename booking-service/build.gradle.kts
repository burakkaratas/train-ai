// Ortak ayarların tamamı (Java 25, test suite'leri, Mockito agent, BOM, Actuator, bootRun) convention
// plugin'den gelir: infra/build-logic/src/main/kotlin/reservation.spring-boot-service.gradle.kts (ADR-0007).
// Burada sadece bu servise özel olanlar durur.
plugins {
    id("reservation.spring-boot-service")
    // ADR-0022: PostgreSQL, kendi rolü ve şeması (application.yaml: reservation.persistence.schema).
    id("reservation.persistence")
    // ADR-0029: Redis, kendi kullanıcısı ve öneki (application.yaml: reservation.redis.namespace).
    id("reservation.redis")
    // ADR-0072, ADR-0074: booking.events'i yayınlar; ödemenin sonucunu payment'tan ve inventory'den dinler.
    id("reservation.kafka")
}

dependencies {
    implementation(libs.spring.boot.starter.webmvc)
}

reservationEvents {
    // Ödeme koreografisi (ADR-0074): şemalar payment-service/ ve inventory-service/src/main/avro'dan.
    consumes("payment-service", "inventory-service")
}

// Mesaj sözleşmelerinin taban sınıfı yayıncının paketinde (ADR-0072, ADR-0074): booking'in bütün sözleşmeleri
// olaylarının (contracts/notification, contracts/payment, contracts/inventory) -> adapter.out.messaging. booking HTTP
// sözleşmesi yazmaz, yalnızca tüketir (reservation.contract-test).
contracts {
    setBaseClassMappings(
        mapOf(".*" to "com.reservation.booking.adapter.out.messaging.BookingEventsBase"),
    )
}
