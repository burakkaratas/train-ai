// Ortak ArchUnit kuralları (ADR-0010). Bir uygulama değil, kütüphane: Spring Boot eklentisi yok.
plugins {
    id("reservation.java-conventions")
    `java-library`
}

dependencies {
    // api: kuralları kullanan servisler ArchUnit'i (JUnit 6 motoruyla birlikte) ayrıca eklemek zorunda kalmaz.
    api(libs.archunit.junit6)
}
