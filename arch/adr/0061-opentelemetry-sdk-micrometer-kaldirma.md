---
status: "accepted"
date: 2026-12-20
decision-makers: [proje ekibi]
---

# Gözlemlenebilirlik tek API ile: OpenTelemetry SDK ve kütüphane enstrümantasyonu platformda elle bağlanır, Micrometer projeden çıkar

## Bağlam ve Problem

step-06.1 (ADR-0056) izleri Spring Boot'un OpenTelemetry starter'ıyla üretiyordu: Spring'in Micrometer Observation
gözlemleri bir köprüyle (`micrometer-tracing-bridge-otel`) OpenTelemetry span'ine çevriliyor, OTLP ile Collector'a
gidiyordu. step-06.4 metrikleri de aynı katmana (Micrometer, `micrometer-registry-prometheus`) koyacaktı; taslak hazırdı.

Taslak çalışırken iki katmanın bedeli göründü:

* **İki ad sözlüğü.** Span'in öznitelikleri Micrometer'ın (`uri`, `method`, `client.name`), Collector'a varan izin
  ve Grafana'nın beklediği adlar OpenTelemetry'nin (`http.route`, `url.path`, `server.address`). Köprü bir kısmını
  çevirir, kalanı olduğu gibi geçer; panolar ve süzgeçler iki sözlüğü de bilmek zorunda kalır. Metriklerde de aynı:
  Micrometer adı (`http.server.requests`) Prometheus'a `http_server_requests_seconds` olarak iner, OpenTelemetry'nin
  anlam sözleşmesi `http.server.request.duration` der.
* **İki filtre katmanı.** Yoklamaların ve ebeveynsiz sorguların izi `ObservationPredicate` ile gözlem açılmadan
  süzülüyordu; örnekleme ise OpenTelemetry'nin `Sampler`'ında. Aynı sorunun ("bu span iz olsun mu") iki yeri vardı.
* **Kapsam boşlukları.** Quartz işleri gözlem üretmediği için işlerin sorguları ebeveynsiz kalıyor ve süzülüyordu; JDBC
  için ayrı bir köprü kütüphanesi (datasource-micrometer) gerekiyordu.
* **Sonraki adım.** step-06.5'te metrikler OpenTelemetry SDK'sından çıkacak (Prometheus exporter'ı ya da OTLP).
  Micrometer kalsaydı metrik için üçüncü bir köprü (`micrometer-registry-otlp` ya da OTel'in Micrometer shim'i) eklenecekti.

Soru: izler, metrikler ve log bağlamı tek bir API ile mi yazılsın; yazılsın ise OpenTelemetry'nin enstrümantasyonu
projeye hangi yoldan girsin?

## Karar Etkenleri

* **Tek sözlük:** span, metrik ve log alanı adları OpenTelemetry'nin anlam sözleşmesinden; Collector, Tempo, Prometheus
  ve Grafana ek çeviri olmadan okur.
* **Spring Boot 4.2 ile uyum:** Boot'un `spring-boot-opentelemetry` modülü SDK bean'ini ve kaynak özniteliklerini
  kurar; Micrometer'sız da çalışır mı?
* **Ajan yok** (ADR-0056'nın gerekçesi sürer: Leyden AOT cache ve native image, step-06.9 ve step-06.10).
* **Var olanı bozma:** `traceId` hata yanıtında (ADR-0016), `trace.id` logda (ADR-0018), `OTEL_EXPORTER_OTLP_ENDPOINT`
  ve `MANAGEMENT_TRACING_SAMPLING_PROBABILITY` compose ve Helm'de aynı kalır; smoke değişmeden geçer.
* **Kontrol platformda:** hangi kütüphanenin nasıl izleneceği platform-starter'da tek yerde; servis kodu ve servis
  build'i değişmez.
* **Kişisel veri:** sorgu parametreleri, token'lar span'e girmez.
* **Ölçülür:** testte bellekte, compose'da Tempo'da ve log satırında.

## Değerlendirilen Seçenekler

Kapsam:

* **Kod da OpenTelemetry API'si, Micrometer kalkar** (seçilen)
* **Yalnızca metrikte OpenTelemetry**, izler Micrometer köprüsünde kalır
* **Micrometer kalır** (ADR-0056'nın yolu, step-06.4 metrik taslağı)

OpenTelemetry'nin giriş yolu:

* **Kütüphane enstrümantasyonu, platformda elle bağlanır** (`opentelemetry-spring-webmvc-6.0`, `-spring-web-3.1`,
  `-jdbc`, `-lettuce-5.1`, `-quartz-2.0`; seçilen)
* **OpenTelemetry'nin Spring Boot starter'ı** (`opentelemetry-spring-boot-starter`)
* **OpenTelemetry Java ajanı**

Log satırına iz kimliği:

* **`ContextStorage` sarmalayıcısı** (platformun kendi sınıfı; seçilen)
* **`opentelemetry-logback-mdc-1.0`** (Logback appender sarmalayıcısı)

## Karar

Seçilen: **kod da OpenTelemetry API'si, Micrometer kalkar; enstrümantasyon platformda elle bağlanır; iz kimliği MDC'ye
`ContextStorage` sarmalayıcısıyla.** Metrikler step-06.5'te aynı SDK'dan çıkar (ADR-0062). Bu ADR, ADR-0056'nın "izi ne
üretsin" ve "hangi span'ler" kararlarının yerini alır; Collector, LGTM, OTLP yolu ve ebeveyne göre örnekleme kararları
ADR-0056'da olduğu gibi sürer.

### 1. Build: Micrometer dışlanır, OpenTelemetry BOM'u gelir

| Ne | Nerede | Değer |
|---|---|---|
| Dışlama | build-logic `reservation.java-conventions`, her yapılandırma | `io.micrometer`: `micrometer-core`, `-jakarta9`, `-java21`, `-tracing`, `-tracing-bridge-otel`, `-registry-otlp`, `-registry-prometheus`, `context-propagation`; `org.springframework.boot`: `spring-boot-micrometer-*`, `spring-boot-starter-micrometer-metrics` |
| İstisna | aynı | `micrometer-observation` ve `micrometer-commons` kalır (aşağıda) |
| BOM | aynı, `implementation`, `testImplementation`, `integrationTest` | `opentelemetry-instrumentation-bom-alpha` 2.34.0-alpha (SDK 1.68.0'ı hedefler; Boot BOM'u da 1.68.0) |
| SDK | platform-starter `api` | `spring-boot-opentelemetry` (Boot'un modülü: `OpenTelemetry` bean'i, kaynak öznitelikleri, `OTEL_*` eşlemesi), `opentelemetry-exporter-otlp` |
| HTTP | platform-starter `implementation` | `opentelemetry-spring-webmvc-6.0` (sunucu filtresi), `opentelemetry-spring-web-3.1` (`RestClient` interceptor'ı) |
| JDBC, Quartz | build-logic `reservation.persistence`, `runtimeOnly` | `opentelemetry-jdbc`, `opentelemetry-quartz-2.0` (datasource-micrometer'ın yerine) |
| Redis | build-logic `reservation.redis`, `runtimeOnly` | `opentelemetry-lettuce-5.1` |
| Kural | architecture-rules `NO_MICROMETER`, beş serviste ve platformda | hiçbir sınıf `io.micrometer..`'a bağımlı olamaz |

**`micrometer-observation` neden kalıyor.** Spring Framework 7.1'in `spring-web` ve `spring-context` modülleri onu
zorunlu (`compile`, `optional` değil) bağımlılık olarak bildirir: `DefaultRestClientBuilder`,
`ScheduledAnnotationBeanPostProcessor` ve `ResponseEntityExceptionHandler` sınıf yüklenirken `ObservationRegistry`'ye
dokunur (`ObservationRegistry.NOOP`). İlk denemede grup bütünüyle dışlandı: `@Scheduled` bean'i açılışta
`NoClassDefFoundError` verdi, `AsyncRequestTimeoutException` işleyicisi de. Jar sınıf yolunda kalır; kayıt yapan bir
registry bean'i yoktur (Boot'un `spring-boot-micrometer-observation` modülü dışlandı), Spring'in gözlemleri `NOOP`'a
gider, kod ona dokunmaz (ArchUnit). Kilit dosyalarında `io.micrometer`'dan yalnızca bu iki satır kalır.

### 2. Platform: `ReservationTracingAutoConfiguration`

Boot'un `OpenTelemetrySdkAutoConfiguration`'ı `OpenTelemetry` bean'ini `ObjectProvider<SdkTracerProvider>` ve
`ObjectProvider<ContextPropagators>`'tan kurar; ikisini platform verir. Boot'un Micrometer Tracing modülünün kurduğu
her şey (`OtlpTracingConfigurations`, `management.tracing.*`) sınıf yolunda yok.

| Bean | Ne |
|---|---|
| `ContextPropagators` | W3C `traceparent` ve `baggage` |
| `SdkTracerProvider` | Boot'un `Resource`'u (`service.name`, `service.namespace`, `deployment.environment.name`); `ReservationSampler`; adres varsa `BatchSpanProcessor(OtlpHttpSpanExporter, gzip)`; ek `SpanProcessor` bean'leri (testin bellek işlemcisi) |
| `FilterRegistrationBean` | `SpringWebMvcTelemetry` servlet filtresi, `HIGHEST_PRECEDENCE + 1` (erişim satırı +2'de `trace.id`'yi görür); span adı yönlendirme kalıbı (`GET /api/v1/events/{id}`), `url.path`, `http.route`, `http.response.status_code` |
| `RestClientCustomizer` | `SpringWebTelemetry` interceptor'ı; HTTP Interface istemcileri ve gateway'in vekili Boot'un `RestClient.Builder`'ını kullanır; `traceparent` başlığa yazılır, `url.full`, `server.address` |
| `TracingDataSourceBeanPostProcessor` (JDBC sınıf yolundaysa) | her `DataSource` bean'i `JdbcTelemetry.wrap` ile sarılır: sorgu başına `CLIENT` span, `db.system.name`, `db.namespace`, temizlenmiş `db.query.text`, parametre değeri yok; bağlantı alma span'i kapalı |
| `ClientResourcesBuilderCustomizer` (Lettuce sınıf yolundaysa) | `LettuceTelemetry.createTracing()`: her komut bir span |
| `TracingQuartzConfigurer` (Quartz sınıf yolundaysa) | `QuartzTelemetry.configure(scheduler)`: her iş çalışması bir `INTERNAL` kök span, adı işin anahtarı; işin sorguları çocuğu |
| `StableSemanticConventionsInstaller` (EPP, bean değil) | `otel.semconv-stability.opt-in=database` sistem özelliğini ilk span'den önce yazar (dışarıdan verilen ezilmez): enstrümantasyon 2.x varsayılanı hâlâ eski veritabanı adları (`db.system`, `db.statement`); kararlı adlar ve `db.client.operation.duration` metriği yalnızca bu ayarla. Kır ve gör: ayar yokken `TracingIT.aQueryIsASpan` iki veri servisinde `db.system.name` bulamadı |

**Adres.** `OTEL_EXPORTER_OTLP_ENDPOINT`'i Boot `management.opentelemetry.tracing.export.otlp.endpoint`'e `/v1/traces`
ekleyerek eşler (`OpenTelemetryEnvironmentVariables`, bytecode'dan okundu); platform önce onu, yoksa ortak
`management.opentelemetry.otlp.endpoint` + `/v1/traces`'i okur. `dev`'de varsayılan
`http://localhost:4318/v1/traces`. Adres yoksa exporter kurulmaz; izler üretilir, dışarı gitmez. Aynı değişken log
exporter'ının adresini de doldurur: `management.logging.export.otlp.enabled=false` sürer (loglar stdout'tan,
ADR-0059). Metrik exporter'ı artık sınıf yolunda yok; onun kapatması kalktı.

### 3. Örnekleme ve süzgeç tek yerde: `ReservationSampler`

`Sampler.parentBased(traceIdRatioBased(oran))` üstüne iki kök kuralı: kökteki `SERVER` span `url.path`'i actuator
yoluna gidiyorsa düşer (yoklama iz değil; çocukları ebeveyni izler, yarım iz kalmaz); kökteki `CLIENT` span `db.*`
öznitelikli ise düşer (bir işin içinde olmayan sorgu: Quartz'ın tetik sorguları, havuzun sağlık sorgusu). ADR-0056'nın
iki `ObservationPredicate`'inin ve iki `reservation.tracing.*` anahtarının yerine; anahtar yok, süzgeç her zaman açık.
Oran `management.tracing.sampling.probability`'den okunur: Boot'un adı korunur ki Helm values ve
`MANAGEMENT_TRACING_SAMPLING_PROBABILITY` değişmesin; anlamı platform verir (`dev`, `test` 1.0; profilsiz, `prod` 0.1).

Düşürülen span da geçerli bir `SpanContext` taşır: hata yanıtı ve log satırı `traceId`'yi alır, Tempo'da karşılığı olmaz.

### 4. `traceId` ve `trace.id`

* **Hata yanıtı (ADR-0016):** `ProblemFactory` `Span.current().getSpanContext()`'ten okur; geçerliyse `traceId` yazılır.
  Micrometer `Tracer` bağımlılığı kalktı.
* **Log satırı (ADR-0018):** `TraceMdcContextStorage` OpenTelemetry'nin `ContextStorage`'ını sarar: bir span bağlama
  girince (`makeCurrent`; enstrümantasyonun her sunucu, istemci, sorgu ve iş span'i) MDC'ye `trace.id` ve `span.id`
  yazılır, kapsam kapanınca önceki değer geri gelir; span'siz bağlam MDC'yi temizler (bir önceki isteğin izi arka plan
  işine sızmaz). ECS adları doğrudan kullanıldığı için `logging.structured.json.rename` ayarı kalktı. Sarmalayıcıyı
  `TraceMdcContextStorageInstaller` (bir `EnvironmentPostProcessor`, ilk bean'den ve ilk span'den önce) takar;
  `ContextStorage.addWrapper` yalnızca saklayıcı ilk kullanılmadan önce etki eder, JVM başına bir kez çağrılır.
  ServiceLoader ile sağlayıcı yazmak denendi: `opentelemetry-sdk-testing` kendi sağlayıcısını getiriyor ve testte seçim
  ona kalıyordu (`theProviderIsOnTheClasspath` düştü); sarmalayıcı hangi sağlayıcı seçilirse onun üstüne biner.
* **Erişim satırı (ADR-0060):** iz filtresi erişim filtresinden önce; satır `trace.id` taşır.

### 5. Testler

| Test | Ne |
|---|---|
| `ReservationSamplerTest` | oran, yoklama kökte düşer (`/actuatorx` düşmez), yoklamanın çocuğu ebeveyni izler, kökteki sorgu düşer, kökteki iş ve HTTP çağrısı izlenir, ebeveyn karar verir |
| `TraceMdcContextStorageTest` | MDC yazılır ve geri alınır, iç içe span, span'siz bağlam temizler, öteki anahtarlar kalır |
| `ReservationTracingAutoConfigurationTest` | Boot'un `OpenTelemetry` bean'i bizim sağlayıcıyla; ek `SpanProcessor` bean'i bağlanır; adres geri dönüşü; `management.opentelemetry.enabled=false` |
| `TracingDefaultsEnvironmentPostProcessorTest` | oran ve adres profil başına, log exporter'ı kapalı, ortam değişkeni üstün |
| `ProblemFactoryTest` | `traceId` o anki span'den, örneklenmeyen span'de de, span yokken yok |
| `AbstractTracingIT`, `AbstractDataTracingIT` (her serviste) | ADR-0056'daki sınamalar OpenTelemetry adlarıyla (`url.path`, `url.full`, `db.system.name`); iş span'i `inSpan` ile açılır (gözlem yok) |
| ArchUnit `NO_MICROMETER` | beş servis ve platform |

Hata kataloğu önbelleğinin ölçümü (ADR-0027) `CaffeineCacheMetrics`'ten `cache().stats()`'e döndü
(`lookupsAreMeasured`, `errorResponsesReadTheCacheNotTheTable`); metrik olarak dışa açılması step-06.5'te.

### Sonuçlar

* İyi, çünkü tek sözlük: span öznitelikleri, metrik adları (step-06.5) ve log alanları OpenTelemetry'nin anlam
  sözleşmesiyle; Collector ve Grafana çeviri yapmaz.
* İyi, çünkü Quartz işleri artık izde (ADR-0056'da yoktu): iş span'i kök, sorguları çocuk.
* İyi, çünkü süzgeç ve örnekleme tek yerde (`Sampler`), iki ayar anahtarı kalktı.
* İyi, çünkü iz daha sade: Spring Security'nin altı yedi span'i yok (ADR-0056'nın "kötü"sü); istek, istemci çağrısı,
  sorgular ve Redis komutları kalır.
* İyi, çünkü ajan yok, Boot'un SDK kurulumu kullanılır; `OTEL_*` değişkenleri ve Helm values aynı.
* Kötü, çünkü enstrümantasyon modülleri `-alpha` ekiyle; sürüm yükseltmede API değişebilir (platformda tek yerde).
* Kötü, çünkü her yeni kütüphane (Kafka, step-08.2) için platforma bir bağlama satırı gerekir; starter ya da ajan bunu
  kendiliğinden yapardı.
* Kötü, çünkü `micrometer-observation` jar'ı Spring'in zorunlu bağımlılığı olarak sınıf yolunda; "Micrometer yok" kodda
  ve davranışta doğru, sınıf yolunda iki jar'lık bir istisna var.
* Kötü, çünkü JWT doğrulamasının süresi artık izde görünmez (güvenlik span'leri yok); gerekirse Spring Security'nin
  kendi OpenTelemetry enstrümantasyonu yok, bir `Filter` span'i elle açılır.
* Kötü, çünkü Actuator'ın `metrics` ucu `dev`'de kalktı (registry yok); step-06.5'e dek ölçüm yok.

### Doğrulama

* Birim testleri (platform-starter, 333) ve entegrasyon testleri (111): geçti; PIT 53/58 (satır %100). İlk koşuda üç düşüş yol gösterdi: `micrometer-observation`'ın Spring
  için zorunlu olduğu (iki test, `NoClassDefFoundError`) ve ServiceLoader sağlayıcısının testte seçilmediği.
* Kilit dosyaları: `io.micrometer`'dan yalnızca `micrometer-observation` ve `micrometer-commons` 1.18.0.
* ArchUnit `NO_MICROMETER` architecture-rules'ta ve platformda; servisler `ArchTests.in` ile alır.
* Beş servis yeşil (birim/entegrasyon): gateway 11/67, inventory 227/258, booking 79/167, payment 52/151, notification 11/128.
  İki düşüş yol gösterdi: `DevProfileIT` artık olmayan `/actuator/metrics` ucunu bekliyordu (`scheduledtasks` oldu);
  inventory `TracingIT` JDBC span'ında `db.system.name` bulamadı: enstrümantasyon 2.x varsayılanı eski
  veritabanı adları, `otel.semconv-stability.opt-in=database` gerekti.
* compose (dev profili, `java -jar`): Tempo'da `GET /api/v{version}/events` SERVER span'i + iki `select` CLIENT span'i; Quartz
  işi `recurring.expired-hold-purge` INTERNAL kök + iki `delete`; `/actuator/health` yoklamalarından iz yok. Log satırında
  `trace.id`: her servisin `StructuredLoggingIT` ve `AccessLogIT`'si.
* CI: bu ADR kabul edilirken.

## Seçeneklerin Artıları ve Eksileri

### Kod da OpenTelemetry API'si, Micrometer kalkar (seçilen)

[OpenTelemetry Java](https://opentelemetry.io/docs/languages/java/), [Semantic conventions](https://opentelemetry.io/docs/specs/semconv/),
[Spring Boot 4.2: OpenTelemetry](https://docs.spring.io/spring-boot/4.2/reference/actuator/observability.html#actuator.observability.opentelemetry)

* İyi, çünkü tek API, tek sözlük; metrikler aynı SDK'dan (step-06.5).
* İyi, çünkü Boot 4.2'nin `spring-boot-opentelemetry` modülü Micrometer'sız da SDK bean'ini kurar (`ObjectProvider`'lar).
* Kötü, çünkü Spring'in kendi gözlemleri (güvenlik, zamanlama, `@Observed`) artık iz üretmez.
* Kötü, çünkü Spring Framework `micrometer-observation`'ı zorunlu ister; jar kalır.

### Yalnızca metrikte OpenTelemetry

* İyi, çünkü ADR-0056'nın iz kurulumu değişmezdi.
* Kötü, çünkü iki sözlük sürer, metrik ile iz arasındaki bağ (exemplar) iki katmandan geçer; "tek API" etkeni karşılanmaz.

### Micrometer kalır

[step-06.4 metrik taslağı](https://github.com/burakkaratas/train-ai/tree/wip/step-06.5-metrics-draft) (parke edildi)

* İyi, çünkü hazırdı: panolar, `CardinalityMeterFilters`, iş metrikleri.
* Kötü, çünkü Micrometer adları Prometheus'a inerken (`_seconds_count`) OpenTelemetry sözleşmesinden uzaklaşır; panolar
  iki ad bilir. Taslağın panoları ve iş metrikleri step-06.5'te OpenTelemetry adlarıyla yeniden yazılır.

### Kütüphane enstrümantasyonu, platformda elle (seçilen)

[Library instrumentation](https://opentelemetry.io/docs/zero-code/java/agent/#library-instrumentation)
([sürümler](https://github.com/open-telemetry/opentelemetry-java-instrumentation/releases): 2.34.0, 2026-11-18;
API'ler jar'lardan `javap` ile doğrulandı: `SpringWebMvcTelemetry.create(otel).createServletFilter()`,
`SpringWebTelemetry.create(otel).createInterceptor()`, `JdbcTelemetry.builder(otel)...build().wrap(dataSource)`,
`LettuceTelemetry.create(otel).createTracing()`, `QuartzTelemetry.create(otel).configure(scheduler)`)

* İyi, çünkü ne izlendiği platformda açık ve okunur; servis kodu değişmez.
* İyi, çünkü Boot'un auto-configuration düzenine oturur (`@ConditionalOnClass`, `BeanPostProcessor`, customizer).
* Kötü, çünkü her kütüphane için bir bağlama; Boot sürüm atlayınca bağlama noktaları (ör. `RestClientCustomizer`) kontrol edilir.

### OpenTelemetry'nin Spring Boot starter'ı

[Spring Boot starter](https://opentelemetry.io/docs/zero-code/java/spring-boot-starter/),
[desteklenen Boot sürümleri](https://opentelemetry.io/docs/zero-code/java/spring-boot-starter/getting-started/)

* İyi, çünkü aynı kütüphaneleri kendi auto-configuration'ıyla bağlar.
* Kötü, çünkü resmî desteği Spring Boot 2.6+ ve 3.1+; Boot 4'ün yeni modül yapısıyla (`org.springframework.boot.restclient`,
  `...data.redis.autoconfigure`) sınanmamış. Kendi SDK kurulumunu da getirir (Boot'unkiyle iki `OpenTelemetry`).

### OpenTelemetry Java ajanı

[Java agent](https://opentelemetry.io/docs/zero-code/java/agent/)

* İyi, çünkü en geniş kapsam, kod yok.
* Kötü, çünkü ADR-0056'daki gerekçeler sürer: imaja ve komut satırına ajan, bytecode her açılışta değişir, native image
  yok, Leyden'le ilişkisi belirsiz. Daha önce reddedildi.

### `ContextStorage` sarmalayıcısı (seçilen)

[Context API: ContextStorage](https://javadoc.io/doc/io.opentelemetry/opentelemetry-context/latest/io/opentelemetry/context/ContextStorage.html)

* İyi, çünkü her thread'de, her kapsamda tek nokta; Logback yapılandırmasına dokunmaz; sanal thread'lerde de MDC
  (thread-local) o anki thread'indir.
* Kötü, çünkü uygulamanın en başında takılmalı; geç kalırsa sessizce etkisiz (bir uyarı satırı). `StructuredLoggingIT`
  `trace.id`'yi her serviste sınar.

### `opentelemetry-logback-mdc-1.0`

[Logback MDC instrumentation](https://github.com/open-telemetry/opentelemetry-java-instrumentation/tree/main/instrumentation/logback/logback-mdc-1.0/library)

* İyi, çünkü hazır: appender sarmalayıcısı, `trace_id`/`span_id`/`trace_flags` (adları ayarlanabilir).
* Kötü, çünkü Boot'un varsayılan Logback yapılandırmasını (`defaults.xml`, `structured-console-appender.xml`) bir
  `logback-spring.xml`'e kopyalamayı gerektirir; Boot'un yapılandırılmış loglama ayarları (`logging.structured.*`) o
  dosyayla çakışır. ADR-0018'in "ek kütüphane yok" ilkesine ters.

## Ek Bilgiler

* **Güncelleme (2026-12-20, [ADR-0063](0063-apm-grafana-yigini-servis-grafigi-profiller.md)):** sürekli profil Pyroscope Java
  SDK'sıyla, `PyroscopeAgent.start(Config)` kütüphane çağrısıyla (platformun auto-configuration'ı); `-javaagent` yok, "ajan yok"
  kararı sürer. `PyroscopeOtelSpanProcessor` bir `SpanProcessor` bean'i olarak sağlayıcıya eklenir (bu ADR'nin "her
  `SpanProcessor` bean'i bağlanır" kuralı).
* **ADR-0056 superseded:** "izi ne üretsin" (Boot'un starter'ı, Micrometer Observation) ve "hangi span'ler"
  (datasource-micrometer, Lettuce gözlemi, güvenlik span'leri, iki `ObservationPredicate`) bu ADR ile değişti; Collector,
  LGTM, OTLP/HTTP yolu, ebeveyne göre örnekleme ve üç katlı doğrulama sürer.
* **ADR-0016, ADR-0018, ADR-0027, ADR-0060 güncellendi:** `traceId` kaynağı, `trace.id`'nin MDC'ye yolu, önbellek
  ölçümü, alan sözlüğündeki kaynak.
* **step-06.5 (ADR-0062):** metrikler OpenTelemetry SDK'sından: `SdkMeterProvider`, `opentelemetry-runtime-telemetry`
  (JVM), HTTP ve JDBC enstrümantasyonunun kendi metrikleri, iş metrikleri `Meter` API'siyle; Prometheus exporter'ı
  (`/actuator/prometheus` yerine) ya da OTLP; toplama yolu orada seçilir.
* **AWS'de:** servis değişmez; Collector (ya da ADOT Collector) izleri X-Ray'e ya da AMP/Tempo'ya exporter'la iletir,
  `OTEL_EXPORTER_OTLP_ENDPOINT` ECS/EKS task tanımından gelir.
* **İlgili:** ADR-0016 (traceId), ADR-0018 (log), ADR-0041 (HTTP Interface), ADR-0044 (Quartz), ADR-0045 (profiller),
  ADR-0056 (Collector, LGTM), ADR-0058 (kilit dosyaları), ADR-0059 (log yolu), ADR-0060 (erişim satırı).
* **Kaynak kod:** `OpenTelemetrySdkAutoConfiguration`, `OpenTelemetryEnvironmentVariables` (spring-boot-opentelemetry
  4.2.0); `spring-web-7.1.0.pom`, `spring-context-7.1.0.pom` (`micrometer-observation` compile).
* **Güncelleme (2026-12-21, [ADR-0072](0072-kafka-avro-olaylar-bildirim.md)):** Kafka da elle bağlanır: üretici fabrikasına `KafkaTelemetry.wrap`
  (`DefaultKafkaProducerFactoryCustomizer`, `opentelemetry-kafka-clients-2.6`), dinleyiciye Spring Kafka'nın
  `RecordInterceptor`'ı (`opentelemetry-spring-kafka-2.7`); yayının izi başlıkla (W3C traceparent) tüketicinin işine bağlanır.
  İki modül `reservation.kafka` eklentisinden `runtimeOnly`, platformda `compileOnly`.
