// Ortak ayarların tamamı (Java 25, test suite'leri, Mockito agent, BOM, Actuator, bootRun) convention
// plugin'den gelir: infra/build-logic/src/main/kotlin/reservation.spring-boot-service.gradle.kts (ADR-0007).
// Burada sadece bu servise özel olanlar durur.
plugins {
    id("reservation.spring-boot-service")
    // ADR-0022: PostgreSQL, kendi rolü ve şeması (application.yaml: reservation.persistence.schema).
    id("reservation.persistence")
    // ADR-0029: Redis, kendi kullanıcısı ve öneki (application.yaml: reservation.redis.namespace).
    id("reservation.redis")
    // ADR-0104: üyeliğin olayları ve ödeme komutları (outbox), payment'ın sonuçları.
    id("reservation.kafka")
}

dependencies {
    implementation(libs.spring.boot.starter.webmvc)
}

reservationEvents {
    // Üyelik ücretinin sonucu (ADR-0104): şema payment-service/src/main/avro'dan.
    consumes("payment-service")
}

// Komut sözleşmelerinin taban sınıfı yayıncının paketinde (ADR-0072): contracts/<tüketici> -> adapter.out.messaging.
contracts {
    setBaseClassMappings(
        mapOf(".*" to "com.reservation.membership.adapter.out.messaging.MembershipCommandsBase"),
    )
}
