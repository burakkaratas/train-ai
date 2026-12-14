# Yol Haritası

Her satır bir git tag'idir. ADR numaraları plandır; adım sırasında kesinleşir.
Sonraki büyük adımlar sırası geldiğinde step-01 gibi küçük alt adımlara bölünecektir.

## Hedef mimari

```
                 ┌──────────────┐
  istemci ──────▶│ api-gateway  │ :8080  (routing, rate limit, traceId)
                 └──────┬───────┘
        ┌───────────────┼────────────────┐
        ▼               ▼                ▼
 ┌─────────────┐ ┌──────────────┐ ┌───────────────┐
 │event-service│ │booking-service│ │payment-service│
 │ :8081       │ │ :8082 (saga)  │ │ :8083         │
 └──────┬──────┘ └──────┬────────┘ └──────┬────────┘
        │   HTTP Interface (@HttpExchange) + Resilience4j
        └───────────────┼──────────────────┘
                        ▼
                   ┌─────────┐        ┌──────────────────────┐
                   │  Kafka  │──────▶ │ notification-service │ :8084
                   └─────────┘        └──────────────────────┘

 Postgres (servis başına şema) · Redis (cache, koltuk hold, rate limit)
 grafana/otel-lgtm (Loki, Tempo, Prometheus, Grafana) · SonarQube
```

## step-01: Temeller

Her ADR bir adıma bağlıdır. `step-01.7` yeni bir karar getirmez, ADR-0005'i uygular.
Bu yüzden ondan sonraki adımlarda adım numarası ADR numarasından bir fazladır (`step-01.8` → ADR-0007).

| Tag | ADR | İçerik |
|---|---|---|
| `step-01.1` | 0001 Mimari kararları MADR ile kaydet | `git init`, `arch/` yapısı, ADR şablonu ve indeksi |
| `step-01.2` | 0002 Build aracı: Gradle Kotlin DSL | event-service için boş Gradle projesi, wrapper (SHA-256 doğrulamalı), build cache |
| `step-01.3` | 0003 Java 25 ve Spring Boot 4.2 | Toolchain, event-service iskeleti, Actuator, virtual threads |
| `step-01.4` | 0004 Sürüm yönetimi: version catalog ve BOM | `libs.versions.toml`, Spring Boot BOM |
| `step-01.5` | 0005 Mikroservisler ve bağımsız projeler | Klasör yapısı, port haritası |
| `step-01.6` | 0006 Test stratejisi | Test suite'leri (unit/slice, integration), JUnit 6, AssertJ, Mockito agent |
| `step-01.7` | *(ADR-0005'i uygular)* | 4 servis iskeleti daha (gateway, booking, payment, notification), Spring Cloud 2026.0 |
| `step-01.8` | 0007 Convention plugin'ler (`build-logic`) | 5 servisteki build tekrarının tek yere toplanması |
| `step-01.9` | 0008 Kod stili: Spotless ve Checkstyle | Otomatik format, stil kuralları |
| `step-01.10` | 0009 Derleme zamanı hata analizi: Error Prone ve NullAway | JSpecify `@NullMarked` kurallarının derleyicide denetlenmesi |
| `step-01.11` | 0010 Hexagonal paket yapısı ve ArchUnit | Ports & adapters, ortak `architecture-rules` kütüphanesi, her paket `@NullMarked` olmalı |
| `step-01.12` | 0011 REST API kuralları | `/api/v1/events` komut uç noktaları (bellekte), UUID v7, cursor sayfalama, Spring 7 API versiyonlama, `@WebMvcTest`, `@MockitoBean` |
| `step-01.13` | 0012 Kimlik sağlayıcı: Keycloak (OIDC) | Kökte `compose.yaml`: Keycloak 26.8 ve onun PostgreSQL 18 veritabanı; realm dosyası, roller (CUSTOMER, ORGANIZER, ADMIN), test kullanıcıları, `locale` claim |
| `step-01.14` | 0013 JWT doğrulama: gateway ve her servis | `platform-starter` açıldı (güvenlik auto-config), `oauth2-resource-server`, `aud` denetimi, gateway'de ilk route ve token relay, Testcontainers Keycloak, her serviste `SecurityBaselineIT` |
| `step-01.15` | 0014 Yetkilendirme: rol ve sahiplik | Keycloak rolleri ve hiyerarşi (platform-starter), `@PreAuthorize`, `AuthenticatedUser`, `Event.organizerId`, sahiplik ve taslak görünürlüğü domain'de, ArchUnit: her uç nokta yetkisini yazar |
| `step-01.16` | 0015 OpenAPI / springdoc | Belge koddan (platform-starter), Swagger UI'dan Keycloak girişi (PKCE), roller ve `required` belgede, gateway'de toplu UI, sözleşme dosyası + `OpenApiContractIT` + `updateOpenApi`, ArchUnit: her uç nokta `@Operation(operationId, summary)` taşır, yol `/api/v{version}` |
| `step-01.17` | 0016 Hata modeli: sealed exception hiyerarşisi ve RFC 9457 ProblemDetail | 4 exception tipi (tip ve HTTP durumu sınıftan), `EVT-BUS-0001` kodları, ProblemDetail + errorCode + traceId, ArchUnit: başka exception atılamaz |
| `step-01.18` | 0017 i18n ve hata mesajı çözümleme zinciri | Katalog zinciri, ilk katman classpath dosyası; TR (varsayılan) ve EN, `Accept-Language` |
| `step-01.19` | 0018 Yapılandırılmış JSON loglama | ECS formatı, MDC |
| `step-01.20` | 0019 JaCoCo | Kapsama raporu ve alt eşik |
| `step-01.21` | 0020 CI: GitHub Actions | Servis başına build, test, statik analiz, wrapper doğrulama; OpenAPI sözleşmesinde kırıcı değişiklik denetimi (oasdiff) |
| `step-01.22` | 0021 Bağımlılık güvenliği | Dependabot, OWASP dependency-check |
| `step-01.23` | 0022 platform-starter: hata modeli | Exception hiyerarşisi, ProblemDetail handler ve hata kataloğunun platform-starter'a taşınması (starter step-01.14'te güvenlik için açıldı) |

## Sonraki adımlar

| Adım | Konu | Kalite / test |
|---|---|---|
| step-02 | Postgres, Flyway, Hibernate 7, N+1; taslak görünürlüğünün SQL karşılığı (`status <> 'DRAFT' OR organizer_id = :me`); hata kataloğu için DB katmanı (`error_message` tablosu) ve Caffeine L1 cache | `@DataJpaTest`, Testcontainers Postgres |
| step-03 | Optimistic locking (`@Version`) | Eşzamanlılık testi, PIT mutation testing |
| step-04 | Redis cache ve koltuk hold (`SET NX PX`); hata kataloğu için Redis L2 cache ve pub/sub ile L1 temizleme | Gatling yük testi (aynı koltuğa 500 istek) |
| step-05 | booking- ve payment-service iş mantığı, HTTP Interface | Konteynerleştirme, Trivy, Spring Cloud Contract (HTTP), SonarQube, smoke test |
| step-06 | Distributed tracing ve logging (OpenTelemetry, LGTM) | Trace doğrulama |
| step-07 | Resilience: Spring 7 `@Retryable` ve Resilience4j | WireMock ile hata enjeksiyonu, circuit breaker testleri |
| step-08 | Kafka ve notification-service, retry, DLT | Contract testing (Kafka mesajları) |
| step-09 | Saga: Choreography | Saga senaryo ve telafi testleri |
| step-10 | Transactional Outbox | Tutarlılık testleri |
| step-11 | Saga: Orchestration | Saga senaryo testleri, step-09 ile karşılaştırma |
| step-12 | api-gateway: routing, rate limit, circuit breaker; `X-Forwarded-*` ve `trusted-proxies` (step-01.14'teki `Location` sorunu) | Rate limit testleri |
| step-13 | Uçtan uca testler | E2E, tam sistem Gatling, CI'da smoke ve E2E aşamaları |

## Güvenlik tasarımı

Kararlar 2026-12-14'te alındı; ayrıntılar ve alternatifler ADR-0012, ADR-0013 ve ADR-0014'te yazılacak.

* **Kimlik sağlayıcı:** Keycloak (OIDC). Kullanıcı yönetimi, giriş ekranı ve token üretimi servislerin işi değildir.
  Yerelde Docker Compose ile çalışır; realm tanımı repoda dosya olarak durur ve açılışta içe aktarılır.
* **Roller:** `CUSTOMER` (bilet alır), `ORGANIZER` (etkinlik oluşturur ve yönetir), `ADMIN` (her şey).
* **Doğrulama iki yerde:** Gateway token'ı doğrular ve servislere iletir (token relay). Her servis de token'ı
  kendisi doğrular (`oauth2-resource-server`). Gateway atlanırsa servis yine korunur (zero trust).
* **Yetki: rol ve sahiplik.** Rol, uç noktaya kimin gelebileceğini belirler (`@PreAuthorize`). Sahiplik, kaynağın
  kime ait olduğunu belirler: bir organizatör yalnızca kendi etkinliğini yayınlayabilir veya iptal edebilir. Bu bir
  iş kuralıdır ve domain'de denetlenir (`Event.organizerId`).
* step-01.12'deki REST API step-01.14'ten beri geçerli bir JWT ister (kimlik), step-01.15'ten beri rol ve sahiplik denetler.
* Ret yanıtları: rol yetmezse 403, görünmeyen kaynak (başkasının taslağı) 404, görünen ama başkasına ait kaynak 403 (ADR-0014).
* Her uç nokta metodu `@PreAuthorize` taşır; eksikse ArchUnit build'i kırar.
* API belgesi (Swagger UI) Keycloak'a public istemci `ticketing-web` ve PKCE ile girer. Belge üretimde
  `SPRINGDOC_API_DOCS_ENABLED=false` ile kapatılır (ADR-0015).
* **Bilinen sorunlar:**
  * `@Valid` doğrulaması `@PreAuthorize`'dan önce çalışır. Yetkisiz kullanıcı geçersiz gövdeyle 403 yerine 400 alır
    ve doğrulama kurallarını öğrenir (step-01.16'da görüldü; kurallar zaten belgede açık).
  * Belgeyi üretimde kapatmak dağıtımın işi; ilk dağıtımda (step-05) bu ayar eklenmeli.
  * palantir-java-format, build-logic değişikliğinden sonra arada bir `NoClassDefFoundError` ile çöküyor. Kök neden
    bilinmiyor (ADR-0015, Ek bilgiler). Görülürse `./gradlew --no-daemon` ile tekrar çalıştırın.
* Güvenlik kuralları `platform-starter`'da bir kez yazılır ve beş servise auto-configuration ile gelir (ADR-0013).

## Hata yönetimi tasarımı

Hedef tasarım (kararlar 2026-12-14'te alındı; ayrıntılar ve alternatifler ilgili ADR'lerde yazılacak):

* **Hata başına exception sınıfı yazılmaz.** `EventNotFoundException` gibi sınıflar yoktur. Sadece dört **tip** sınıfı vardır:
  `sealed` bir `TicketingException`, yalnızca `BusinessException`, `ValidationException`, `ApiCallException` ve
  `SystemException` alt tiplerine izin verir (`permits`). Handler bunları pattern matching `switch` ile eksiksiz işler.
* **Tip, fırlatılan exception'dan gelir; katalog tip tutmaz.** Geliştirici dört sınıftan birini fırlatır, katalog sadece
  kodun mesajlarını sağlar:

  ```java
  throw new BusinessException("EVT-BUS-0001", eventId);
  throw new ValidationException("EVT-VAL-0001", date);
  ```

* **HTTP durumu da tipten gelir.** Handler `switch` ile eşler; ilk öneri şöyle (ADR-0016'da kesinleşecek):

  | Tip | HTTP |
  |---|---|
  | `ValidationException` | 400 |
  | `BusinessException` | 422 |
  | `ApiCallException` | 502 / 503 |
  | `SystemException` | 500 |

* **Ortak dış katalog yalnızca kod ve mesajları tutar**, kodda tanım yoktur:

  ```
  code         | locale | message
  EVT-BUS-0001 | tr     | Etkinlik bulunamadı: {0}
  EVT-BUS-0001 | en     | Event not found: {0}
  ```

  Kod biçimi `SERVİS-TİP-NUMARA`'dır. Koddaki tip parçası (`BUS`, `VAL`, `API`, `SYS`) destek ekibinin kodu okuyarak
  tipi anlaması içindir ve fırlatılan sınıfla tutarlı olmalıdır.
  Katalogda bulunmayan bir kod, mesaj yerine kodun kendisiyle döner ve uyarı olarak loglanır.
* **Katalog zinciri:** `cache → DB → classpath dosyası`. Her katman kendi adımında eklenir:

  | Katman | Adım |
  |---|---|
  | Classpath dosyası (TR/EN mesajlar; son çare, her zaman var) | step-01.18 |
  | DB: `error_message` tablosu (deploy etmeden ekleme ve değiştirme) | step-02 |
  | L1 Caffeine (servis belleği) | step-02 |
  | L2 Redis (servisler arası) ve pub/sub ile L1 temizleme | step-04 |

* **Build sırasında doğrulama:** Kod string olduğu için yazım hatası derleyicide yakalanmaz. Bir test şunları denetleyecek:
  kaynak koddaki her kod classpath kataloğunda TR ve EN olarak var mı, ve koddaki tip parçası fırlatılan sınıfla
  uyumlu mu (`new BusinessException("EVT-VAL-...")` hatadır).
* Başka exception atılmasını bir ArchUnit kuralı yasaklar (step-01.17).
* İlk olarak event-service'te yazılır; step-01.23'te platform-starter'a taşınır ve beş servis onu kullanır.

## i18n tasarımı

Kararlar 2026-12-14'te alındı; ayrıntılar ve alternatifler ADR-0017'de (step-01.18) yazılacak.

* **Fırlatma:** Hata başına ek tanım yoktur. Exception kodu ve parametreleri taşır:
  `throw new BusinessException("EVT-BUS-0002", eventName, 3);`
* **Parametre biçimi:** Java `MessageFormat`, sıralı parametreler (`{0}`, `{1}`). Spring'in varsayılanıdır, ek kütüphane gerekmez.
  Sayı ve tarih parametreleri locale'e göre biçimlenir (`{1,number}`, `{2,date,long}`).

  ```properties
  # messages_tr.properties
  EVT-BUS-0002={0} için sadece {1} koltuk kaldı
  # messages_en.properties
  EVT-BUS-0002=Only {1} seat(s) left for {0}
  ```

* **Çevrilen alanlar:** ProblemDetail'de `title` (tipe göre kısa başlık, ör. "İş kuralı ihlali") ve `detail` (kodun mesajı).
  `errorCode` ve `traceId` hiçbir zaman çevrilmez. Yanıt `Content-Language` başlığı taşır. Validation hatalarında
  alan başına çevrilmiş bir `errors` listesi döner.
* **Locale belirleme:** Öncelik sırası:
  1. Kullanıcının profilde seçtiği dil (Keycloak'taki `locale` özniteliği, JWT'de `locale` claim'i olarak gelir; istek dışı mesajlar, ör. notification-service e-postaları için de gerekli)
  2. `Accept-Language` başlığı, `q` değerlerine göre desteklenen dillerle en iyi eşleşme (`en-GB` → `en`)
  3. Varsayılan `tr`. Bu değer yapılandırmadan gelir, JVM'in `Locale.getDefault()` değerinden değil.

  Desteklenen diller açıkça listelenir: `tr`, `en`. Gateway `Accept-Language` başlığını servislere aynen iletir.
* **Loglar çevrilmez:** Log satırı kullanıcının dilinden bağımsız olarak hep aynıdır: kod ve İngilizce açıklama.
* **Kalite kuralları:**
  * Bir test, `messages_tr` ve `messages_en` dosyalarında aynı anahtarların ve aynı parametre numaralarının bulunduğunu denetler.
    Eksik çeviri build'i kırar.
  * Türkçe locale tuzağı: Türkçe locale'de `"title".toUpperCase()` `"TİTLE"` (noktalı İ) döner. Locale'siz
    `toUpperCase()`, `toLowerCase()` ve `String.format(...)` çağrıları Checkstyle ile yasaklanır; `Locale.ROOT` zorunludur.
  * Bean Validation mesajları (`@NotNull`, `@Size`) ayrı bir `ValidationMessages.properties` dosyasından değil, aynı katalogdan
    ve aynı kod biçiminden okunur.
  * Eksik anahtarda güvenli düşüş: istenen dil → `tr` → kodun kendisi, uyarı logu ile. Kullanıcı asla boş mesaj veya stack trace görmez.
