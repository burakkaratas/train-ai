# step-01.7: Servis iskeletleri

Karar: yeni bir karar yok. [ADR-0005](../adr/0005-mikroservisler-monorepo-bagimsiz-build.md)'in uygulamasıdır.
Servis haritası: [arch/services.md](../services.md)

## Bu adımda ne yaptık?

[services.md](../services.md)'deki beş servisin hepsi artık kodda var. Her biri bağımsız bir Gradle build'i:

```
train/
├── api-gateway/            :8080  Spring Cloud Gateway (WebMVC)
├── event-service/          :8081
├── booking-service/        :8082
├── payment-service/        :8083
└── notification-service/   :8084
```

Yeni servislerin her birinde şunlar var: kendi `settings.gradle.kts` ve wrapper dosyası, uygulama sınıfı,
`@NullMarked` paket, `application.yaml` (port ve sanal thread'ler) ve servisin ayağa kalktığını kanıtlayan bir integration testi.
**İş mantığı yok**; o, her servisin kendi adımında gelecek.

Kök composite build beşini de içeriyor:

```
.\gradlew.bat buildAll  ->  5 servis, paralel, 35 sn
```

## Öğrenilecekler

1. **Spring Cloud release train:** Spring Cloud tek bir kütüphane değil, birlikte sürümlenen projelerden
   oluşan bir "tren"dir. Her tren belirli Spring Boot sürümleriyle uyumludur:

   | Spring Cloud | Kod adı | Spring Boot |
   |---|---|---|
   | 2025.1.x | Oakwood | 4.0.x, 4.1.x |
   | **2026.0.x** | **Paddington** | **4.2.x** |

   Uyumsuz bir kombinasyon **derlenir**, ama uygulama başlarken Spring Cloud'un *compatibility verifier*'ı
   `Spring Boot [X] is not compatible with this Spring Cloud release train` hatasıyla durdurur.
   Bu yüzden catalog'da iki sürüm yan yana duruyor ve birlikte yükseltilmeli.

2. **İki BOM bir arada:** api-gateway hem Spring Boot hem Spring Cloud BOM'unu `platform()` ile içe aktarıyor.

3. **Spring Cloud Gateway'in iki varyantı:**
   - `spring-cloud-starter-gateway-server-webflux`: Netty üzerinde, reaktif
   - `spring-cloud-starter-gateway-server-webmvc`: Servlet (Tomcat) üzerinde, sanal thread'lerle uyumlu

   Diğer servislerle aynı modeli kullanmak için şimdilik WebMVC'yi seçtik. Bu **geçici** bir seçim;
   step-12'de ADR ile karşılaştıracağız.

4. **Tekrarın bedeli:** Beş `build.gradle.kts` dosyası neredeyse aynı. Bir ayarı değiştirmek (ör. bir JVM argümanı)
   için beş dosyayı düzenlemek gerekiyor. Bu tekrarı **bilerek bıraktık**; bir sonraki adımda (step-01.8)
   convention plugin ile tek yere toplayacağız. Sorunu önce yaşamak, çözümün neden gerektiğini gösterir.

## Kendin dene

```powershell
# Tüm servisler (kökten)
.\gradlew.bat buildAll

# Tek bir servis, kendi klasöründen
cd booking-service
.\gradlew.bat bootRun
# Başka terminalde:
curl http://localhost:8082/actuator/health
```

Beşini birden çalıştırıp kontrol etmek (her biri ayrı terminalde `bootRun` ile veya jar'larla):

```
api-gateway            :8080  UP
event-service          :8081  UP
booking-service        :8082  UP
payment-service        :8083  UP
notification-service   :8084  UP
```

## Alıştırmalar

1. `gradle/libs.versions.toml` dosyasında `spring-cloud` sürümünü `2025.1.5` (Oakwood) yapın.
   `cd api-gateway; .\gradlew.bat compileJava` çalıştırın: derleme başarılı mı? Şimdi `.\gradlew.bat integrationTest`
   çalıştırın. Hata mesajı ne diyor, uygulama neden başlamıyor? (Sonra `2026.0.0`'a geri alın.)
2. Beş servisin `build.gradle.kts` dosyalarını yan yana açın ve aralarındaki farkları bulun. Kaç satır farklı?
   Bir sonraki adımda bu farklar dışındaki her şey convention plugin'e taşınacak.
3. `payment-service/src/main/resources/application.yaml` içinde portu `8081` yapın, event-service ve payment-service'i
   aynı anda başlatmayı deneyin. Hangi hatayı alıyorsunuz? (Port haritasının neden tek bir dokümanda tutulduğunu görün.)

## Sonraki adım

[`step-01.8`](step-01.8.md): Convention plugin'ler (ADR-0007)
