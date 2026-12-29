// Ortak ayarların tamamı (Java 25, test suite'leri, Mockito agent, BOM, Actuator, bootRun) convention
// plugin'den gelir: infra/build-logic/src/main/kotlin/reservation.spring-boot-service.gradle.kts (ADR-0007).
// Burada sadece bu servise özel olanlar durur.
plugins {
    id("reservation.spring-boot-service")
    // ADR-0022: PostgreSQL, kendi rolü ve şeması (application.yaml: reservation.persistence.schema).
    id("reservation.persistence")
    // ADR-0029: Redis, kendi kullanıcısı ve öneki (application.yaml: reservation.redis.namespace).
    id("reservation.redis")
    // ADR-0072, ADR-0076: saga'nın komutlarını (CHARGE, REFUND) dinler; sonucu payment.events'e yazar.
    id("reservation.kafka")
}

dependencies {
    implementation(libs.spring.boot.starter.webmvc)
}

reservationEvents {
    // Ödeme orkestrasyonu (ADR-0076): saga'nın komutları, şemalar saga-service/src/main/avro'dan.
    consumes("saga-service")
    // Üyelik dönemlerinin ücreti (ADR-0104).
    consumes("membership-service")
}

// Olay sözleşmelerinin taban sınıfı yayıncının paketinde (ADR-0072, ADR-0076): contracts/saga/events ->
// adapter.out.messaging. payment HTTP sözleşmesi yazmaz: tek tüketicisi saga, o da Kafka'dan konuşur.
contracts {
    setBaseClassMappings(
        mapOf(".*events.*" to "com.reservation.payment.adapter.out.messaging.PaymentEventsBase"),
    )
}
