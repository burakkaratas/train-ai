// Ortak ayarların tamamı convention plugin'den gelir (ADR-0007). Burada sadece gateway'e özel olanlar durur.
plugins {
    id("reservation.spring-boot-service")
}

dependencies {
    // Spring Cloud release train BOM'u: Spring Boot 4.2 ile uyumlu sürüm 2026.0 (Paddington).
    implementation(platform(libs.spring.cloud.bom))
    // Gateway'in Servlet/WebMVC varyantı (geçici seçim; WebFlux karşılaştırması step-12'de).
    implementation(libs.spring.cloud.starter.gateway.server.webmvc)
}
