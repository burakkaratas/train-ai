// Ortak ayarların tamamı (Java 25, test suite'leri, Mockito agent, BOM, Actuator, bootRun) convention
// plugin'den gelir: build-logic/src/main/kotlin/ticketing.spring-boot-service.gradle.kts (ADR-0007).
// Burada sadece bu servise özel olanlar durur.
plugins {
    id("ticketing.spring-boot-service")
}

dependencies {
    implementation(libs.spring.boot.starter.webmvc)
    // İstek DTO'larının biçim denetimi: @NotBlank, @Positive (ADR-0011).
    implementation(libs.spring.boot.starter.validation)
}
