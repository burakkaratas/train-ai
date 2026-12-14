// Kök "composite build" (ADR-0005).
//
// Servisler BAĞIMSIZ Gradle build'leridir: her biri kendi klasöründe tek başına build edilir
// (cd event-service && ./gradlew build). Bu dosya onları birleştirmez, sadece bir arada çalıştırır:
//   - IDE'de depo kökünü açınca tüm servisler tek pencerede görünür.
//   - Kökten tek komutla hepsi build edilir: ./gradlew buildAll
//
// Multi-project build'den farkı: included build'ler birbirinin sınıflarını göremez,
// ortak bir yapılandırma paylaşmaz. Her biri kendi settings, wrapper ve build dosyasına sahiptir.
rootProject.name = "ticketing"

includeBuild("api-gateway")
includeBuild("event-service")
includeBuild("booking-service")
includeBuild("payment-service")
includeBuild("notification-service")
// Ortak ArchUnit kuralları (ADR-0010): buildAll onun da testlerini ve denetimlerini çalıştırır.
includeBuild("architecture-rules")
// Ortak auto-configuration (ADR-0013): güvenlik; step-01.23 ile hata modeli de buraya taşınır.
includeBuild("platform-starter")
