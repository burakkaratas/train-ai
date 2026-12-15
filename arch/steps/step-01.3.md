# step-01.3: Java 25 ve Spring Boot 4.2

Karar: [ADR-0003](../adr/0003-java-25-ve-spring-boot-4-2.md)

## Bu adımda ne yaptık?

- event-service artık çalışan bir Spring Boot 4.2 uygulaması (port 8081).
- Gradle **toolchain** ile Java 25 sabitlendi.
- **Sanal thread'ler** açıldı. Her HTTP isteği bir sanal thread'de işleniyor ve bu bir testle doğrulanıyor.
- Actuator ile `/actuator/health` ve `/actuator/info` uç noktaları açıldı.

## Bu adımda kullandığımız yenilikler

| Yenilik | Eskiden | Şimdi | Projede nerede? |
|---|---|---|---|
| **public olmayan main** (Java 25, JEP 512) | `public static void main(String[] args)` | `static void main(String[] args)` | `EventServiceApplication.java` |
| **Sanal thread'ler** (Java 21) ve **pinning'siz synchronized** (Java 24, JEP 491) | Tomcat 200 platform thread'i ile çalışır; her bekleyen istek bir OS thread'ini tutar | Her istek bir sanal thread'de; bekleme sırasında taşıyıcı thread serbest kalır | `application.yaml` → `spring.threads.virtual.enabled`, `ThreadInfoController`, test: `requestsAreHandledOnVirtualThreads` |
| **Compact Object Headers** (Java 25, JEP 519) | Nesne başlığı 12 bayt | 8 bayt, daha az heap kullanımı | `build.gradle.kts` → `bootRun` JVM argümanı |
| **Gradle toolchain** | Hangi JDK ile çalışırsa onunla derlenir (JAVA_HOME'a bağlı) | Java 25 build'de sabit, yoksa build hata verir | `build.gradle.kts` → `java.toolchain` |
| **Modüler starter'lar** (Boot 4) | `spring-boot-starter-web` her şeyi getirir | `spring-boot-starter-webmvc`; her starter'ın kendi test starter'ı var | `build.gradle.kts` → `dependencies` |
| **RestTestClient** (Framework 7) | `TestRestTemplate` (4.2'de deprecated) veya MockMvc | Gerçek sunucuya istek atan akıcı test istemcisi | `EventServiceApplicationTest` |
| **Jackson 3** (Boot 4) | `com.fasterxml.jackson.databind.ObjectMapper` | `tools.jackson.databind.ObjectMapper` (anotasyonlar eski pakette kaldı) | `ThreadInfo` JSON dönüşümü |
| **JSpecify null güvenliği** (Framework 7) | Spring'e özel `@Nullable`, çoğu yerde belirsiz | `@NullMarked`: paket varsayılan olarak null olamaz | `package-info.java` dosyaları |
| **`record`** (Java 16) | Getter, equals, hashCode yazılan sınıflar | Tek satırda değişmez veri taşıyıcı | `ThreadInfoController.ThreadInfo` |

## Java yenilikleri projede ileride nerede kullanılacak?

Her özellik, projede gerçek bir ihtiyacı karşıladığı adımda devreye girecek:

| Özellik | Adım | Projedeki ihtiyaç |
|---|---|---|
| **Flexible Constructor Bodies** (JEP 513) | *(kullanılmadı)* | Plan: `BusinessException` alt sınıflarında `super(...)`'dan önce kod doğrulaması. step-01.17'de alt sınıf yazılmadı ve kod, çalışma zamanında değil build'de bir testle doğrulandı (ADR-0016) |
| **sealed + pattern matching switch** (Java 21) | step-01.17, step-08 | Hata tiplerinin ve Kafka olay hiyerarşisinin kapalı tanımı. `switch`'te eksik durum derleme hatası verir |
| **Scoped Values** (JEP 506) | step-09 | Saga bağlamını `ThreadLocal` yerine güvenli biçimde taşımak. İstek bağlamı (traceId, kullanıcı) için step-01.19'da kullanılmadı: Logback onu MDC'den, yani `ThreadLocal`'dan okur (ADR-0018) |
| **Compact Source Files ve Module Import** (JEP 512, 511) | step-05 | `java scripts/SmokeTest.java` ile derleme gerektirmeyen smoke test betiği (`import module java.net.http;`) |
| **Sanal thread'lerin yük altında ölçümü** | step-04 | Gatling ile aynı koltuğa 500 eşzamanlı istek: platform ve sanal thread karşılaştırması, HikariCP havuz sınırı |

## Kendin dene

```powershell
cd event-service
.\gradlew.bat bootRun

# Başka bir terminalde:
curl http://localhost:8081/internal/thread-info
#   {"name":"VirtualThread[#62,tomcat-handler-0]/runnable@ForkJoinPool-1-worker-1","virtual":true,"javaVersion":"25.0.3+9-LTS"}
curl http://localhost:8081/actuator/health
curl http://localhost:8081/actuator/info

# Testler (rastgele bir portta sunucuyu kaldırıp gerçek HTTP isteği atar)
.\gradlew.bat test
```

## Alıştırmalar

1. `application.yaml`'da `spring.threads.virtual.enabled: false` yapın, uygulamayı yeniden başlatıp
   `/internal/thread-info`'yu çağırın. Thread adı ne oldu? Sonra `.\gradlew.bat test` çalıştırın:
   hangi test kırıldı ve neden? (Bir kararın testle korunması böyle görünür.)
2. `ThreadInfoController.threadInfo()` metodunun `return null;` döndürmesini sağlayın.
   IntelliJ'nin `@NullMarked` sayesinde uyarı verdiğini görün. Sonra `system/package-info.java`'yı silin, uyarı kayboldu mu?
3. **Jackson 3'ü keşfedin:** `ThreadInfo` record'u JSON'a hangi kütüphaneyle çevriliyor?
   ```powershell
   .\gradlew.bat dependencies --configuration runtimeClasspath -q | Select-String jackson
   ```
   Çıktıda `tools.jackson.core:jackson-databind:3.1.8` ile `com.fasterxml.jackson.core:jackson-annotations:2.21`'i görün.
   Jackson 3'te `ObjectMapper` gibi sınıflar yeni `tools.jackson` paketine taşındı, ama `@JsonProperty` gibi
   anotasyonlar geriye uyumluluk için eski paketinde kaldı. İnternetteki Boot 3 örneklerini kopyalarken
   `import com.fasterxml.jackson.databind.ObjectMapper` satırının neden derlenmeyeceğini artık biliyorsunuz.

## Sonraki adım

[`step-01.4`](step-01.4.md): Sürüm yönetimi, version catalog ve BOM (ADR-0004)
