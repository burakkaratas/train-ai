// Kök "composite build" (ADR-0005).
//
// Servisler BAĞIMSIZ Gradle build'leridir: her biri kendi klasöründe tek başına build edilir
// (cd inventory-service && ./gradlew build). Bu dosya onları birleştirmez, sadece bir arada çalıştırır:
//   - IDE'de depo kökünü açınca tüm servisler tek pencerede görünür.
//   - Kökten tek komutla hepsi build edilir: ./gradlew buildAll
//
// Multi-project build'den farkı: included build'ler birbirinin sınıflarını göremez,
// ortak bir yapılandırma paylaşmaz. Her biri kendi settings, wrapper ve build dosyasına sahiptir.
rootProject.name = "reservation"

includeBuild("api-gateway")
includeBuild("inventory-service")
includeBuild("booking-service")
includeBuild("payment-service")
includeBuild("notification-service")
includeBuild("saga-service")
includeBuild("membership-service")
includeBuild("reporting-service")
// Yönetici arayüzü (Vaadin, ADR-0089).
includeBuild("backoffice-service")
// Tarayıcı uygulamalarının BFF'i (ADR-0095): giriş, oturum, token relay, React uygulamalarının statik dosyaları.
includeBuild("web-bff")
// Ortak ArchUnit kuralları (ADR-0010): buildAll onun da testlerini ve denetimlerini çalıştırır.
includeBuild("infra/architecture-rules")
// Ortak auto-configuration: güvenlik (ADR-0013), API belgesi (ADR-0015), hata modeli ve traceId (ADR-0016), dil (ADR-0017),
// log biçimi (ADR-0018).
includeBuild("platform-starter")
// Yük testleri (ADR-0033): çalışan servise istek atar; buildAll yalnızca derler ve denetler.
includeBuild("infra/load-tests")
// Uçtan uca testler (ADR-0093): çalışan sisteme gateway üzerinden; buildAll yalnızca derler ve denetler.
includeBuild("infra/e2e-tests")
