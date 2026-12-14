// Convention plugin: çalıştırılabilir Spring Boot servisi.
// Kullanım: plugins { id("ticketing.spring-boot-service") }
//
// Eklentiler birbirinin üstüne kurulur: bu eklenti önce ticketing.java-conventions'ı uygular.
// Servise özel olan (hangi starter'ın kullanıldığı gibi) servisin kendi build dosyasında kalır.

import org.springframework.boot.gradle.tasks.run.BootRun

plugins {
    id("ticketing.java-conventions")
    // Sürüm yazılmaz: eklenti build-logic'in classpath'inde, sürümü catalog'dan (ADR-0004).
    id("org.springframework.boot")
}

dependencies {
    implementation(library("spring-boot-starter-actuator"))
    testImplementation(bundle("webmvc-test"))
    // ADR-0010: ortak mimari kuralları (ArchUnit + JUnit 6 motoru geçişli gelir).
    testImplementation(library("architecture-rules"))
}

testing.suites.named<JvmTestSuite>("integrationTest") {
    dependencies {
        implementation.bundle(bundle("webmvc-test"))
    }
}

tasks.named<BootRun>("bootRun") {
    // JEP 519 (JDK 25): Compact Object Headers. Nesne başlığı 12 bayttan 8 bayta iner.
    jvmArgs("-XX:+UseCompactObjectHeaders")
}
