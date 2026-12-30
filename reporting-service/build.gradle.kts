// Ortak ayarların tamamı (Java 25, test suite'leri, Mockito agent, BOM, Actuator, bootRun) convention
// plugin'den gelir: infra/build-logic/src/main/kotlin/reservation.spring-boot-service.gradle.kts (ADR-0007).
// Burada sadece bu servise özel olanlar durur.
plugins {
    id("reservation.spring-boot-service")
    // ADR-0079, ADR-0080, ADR-0081: okuma modeli ClickHouse'ta; göçler açılışta, raporlar salt okur kullanıcıyla
    // (application.yaml: reservation.clickhouse). PostgreSQL'i yok.
    id("reservation.clickhouse")
    // ADR-0085: raporların önbelleği Redis'te, kendi kullanıcısı ve öneki (application.yaml: reservation.redis.namespace).
    id("reservation.redis")
    // ADR-0082, ADR-0083, ADR-0107: okuma modelini booking, payment, inventory ve membership olayları besler (toplu dinleyici, Avro).
    id("reservation.kafka")
}

dependencies {
    implementation(libs.spring.boot.starter.webmvc)
    // ADR-0087: günlük mutabakat Quartz'la, bellekte (veritabanı yok; günde tek koşu Redis kilidiyle). İşin span'i (ADR-0061).
    implementation(libs.spring.boot.starter.quartz)
    runtimeOnly(libs.opentelemetry.quartz)
}

reservationEvents {
    // Okuma modelinin kaynakları (ADR-0082, ADR-0083, ADR-0107): şemalar üreticilerin src/main/avro'sundan.
    consumes("booking-service", "payment-service", "inventory-service", "membership-service")
}
