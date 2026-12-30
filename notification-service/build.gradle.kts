// Ortak ayarların tamamı (Java 25, test suite'leri, Mockito agent, BOM, Actuator, bootRun) convention
// plugin'den gelir: infra/build-logic/src/main/kotlin/reservation.spring-boot-service.gradle.kts (ADR-0007).
// Burada sadece bu servise özel olanlar durur.
plugins {
    id("reservation.spring-boot-service")
    // ADR-0022: PostgreSQL, kendi rolü ve şeması (application.yaml: reservation.persistence.schema).
    id("reservation.persistence")
    // ADR-0029: Redis, kendi kullanıcısı ve öneki (application.yaml: reservation.redis.namespace).
    id("reservation.redis")
    // ADR-0072: Kafka ve Avro; booking'in olaylarını dinler.
    id("reservation.kafka")
}

dependencies {
    implementation(libs.spring.boot.starter.webmvc)
    // Bildirim e-postası (ADR-0072): JavaMailSender.
    implementation(libs.spring.boot.starter.mail)
}

reservationEvents {
    // Rezervasyon olayları (ADR-0072): şemalar booking-service/src/main/avro'dan.
    consumes("booking-service")
    // Üyelik bildirimleri (ADR-0106): membership-notice.events, şema membership-service/src/main/avro'dan.
    consumes("membership-service")
}
