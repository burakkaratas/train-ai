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

includeBuild("event-service")
// Sonraki adımlarda eklenecek:
// includeBuild("platform-starter")      // step-01.17
// includeBuild("booking-service")       // step-05
// includeBuild("payment-service")       // step-05
// includeBuild("notification-service")  // step-08
// includeBuild("api-gateway")           // step-12
