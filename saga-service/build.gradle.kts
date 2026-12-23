// Ortak ayarların tamamı (Java 25, test suite'leri, Mockito agent, BOM, Actuator, bootRun) convention
// plugin'den gelir: infra/build-logic/src/main/kotlin/reservation.spring-boot-service.gradle.kts (ADR-0007).
// Burada sadece bu servise özel olanlar durur.
plugins {
    id("reservation.spring-boot-service")
    // ADR-0022: PostgreSQL, kendi rolü ve şeması (application.yaml: reservation.persistence.schema).
    id("reservation.persistence")
    // ADR-0029: Redis, kendi kullanıcısı ve öneki (application.yaml: reservation.redis.namespace).
    id("reservation.redis")
    // ADR-0072, ADR-0076: Kafka ve Avro; booking, payment ve inventory'nin olaylarını dinler, komutlarını yayınlar.
    id("reservation.kafka")
}

dependencies {
    implementation(libs.spring.boot.starter.webmvc)
}

reservationEvents {
    // Saga'nın yanıtları (ADR-0076): şemalar booking, payment ve inventory'nin src/main/avro'sundan.
    consumes("booking-service")
    consumes("payment-service")
    consumes("inventory-service")
}

// Komut sözleşmelerinin taban sınıfı yayıncının paketinde (ADR-0072, ADR-0076): contracts/<tüketici> ->
// adapter.out.messaging. saga HTTP sözleşmesi yazmaz.
contracts {
    setBaseClassMappings(
        mapOf(".*" to "com.reservation.saga.adapter.out.messaging.SagaCommandsBase"),
    )
}
