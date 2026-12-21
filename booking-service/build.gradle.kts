// Ortak ayarların tamamı (Java 25, test suite'leri, Mockito agent, BOM, Actuator, bootRun) convention
// plugin'den gelir: infra/build-logic/src/main/kotlin/reservation.spring-boot-service.gradle.kts (ADR-0007).
// Burada sadece bu servise özel olanlar durur.
plugins {
    id("reservation.spring-boot-service")
    // ADR-0022: PostgreSQL, kendi rolü ve şeması (application.yaml: reservation.persistence.schema).
    id("reservation.persistence")
    // ADR-0029: Redis, kendi kullanıcısı ve öneki (application.yaml: reservation.redis.namespace).
    id("reservation.redis")
    id("reservation.kafka")
}

dependencies {
    implementation(libs.spring.boot.starter.webmvc)
}

// Mesaj sözleşmesinin taban sınıfı yayıncının paketinde (ADR-0072): contracts/notification -> adapter.out.messaging.
// HTTP sözleşmelerininki web adaptöründe kalır (reservation.contract-test).
contracts {
    setBaseClassMappings(
        mapOf(".*notification.*" to "com.reservation.booking.adapter.out.messaging.NotificationBase"),
    )
}
