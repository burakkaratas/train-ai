# step-06.4: OpenTelemetry SDK'ya geçiş, Micrometer'ın kaldırılması

Karar: [ADR-0061](../adr/0061-opentelemetry-sdk-micrometer-kaldirma.md) · Yerini aldığı: [ADR-0056](../adr/0056-izler-opentelemetry-collector-lgtm.md)
(iz üretimi) · İlgili: [ADR-0016](../adr/0016-hata-modeli-problemdetail.md) (traceId), [ADR-0018](../adr/0018-yapilandirilmis-json-loglama.md)
(trace.id), [ADR-0027](../adr/0027-hata-katalogu-onbellek.md) (önbellek ölçümü), [ADR-0060](../adr/0060-loglama-standardi.md) (erişim satırı) · Issue: #56

## Bu adımda ne yaptık?

step-06.4 metrikler olacaktı; taslak Micrometer üstünde çalışırken iki katmanın bedeli göründü (Micrometer'ın adları ile
OpenTelemetry'nin anlam sözleşmesi, iki süzgeç katmanı, Quartz işlerinin izde olmaması) ve karar değişti: gözlemlenebilirlik
tek API ile. Bu adım geçişin kendisi; metrikler step-06.5'te aynı SDK'dan çıkacak.

* **Micrometer projeden çıktı.** build-logic her yapılandırmadan Micrometer'ın metrik, iz ve registry modüllerini ve
  Boot'un `spring-boot-micrometer-*` modüllerini dışlar; ArchUnit `NO_MICROMETER` kodu korur. Tek istisna
  `micrometer-observation` (ve `micrometer-commons`): Spring Framework 7.1 onu zorunlu bağımlılık olarak ister
  (`RestClient`, `@Scheduled`, `ResponseEntityExceptionHandler` sınıf yüklemede `ObservationRegistry.NOOP`'a dokunur).
  Jar durur, kayıt yapan hiçbir şey yok.
* **İzler OpenTelemetry SDK'sı ve kütüphane enstrümantasyonuyla.** Boot 4.2'nin `spring-boot-opentelemetry` modülü
  `OpenTelemetry` bean'ini ve kaynak özniteliklerini kurar; platform `SdkTracerProvider`'ı, W3C yayılımını, Spring MVC
  filtresini, `RestClient` interceptor'ını, JDBC `DataSource` sarmalayıcısını, Lettuce'un izleme kancasını ve Quartz'ın
  iş dinleyicisini bağlar (`ReservationTracingAutoConfiguration`). Ajan yok, topluluk starter'ı yok.
* **Süzgeç ve örnekleme tek yerde:** `ReservationSampler` ebeveyne göre oranın üstüne iki kök kuralı koyar: actuator
  yolu ve ebeveynsiz veritabanı span'i iz değil. İki `ObservationPredicate` ve `reservation.tracing.*` anahtarları kalktı.
  Quartz işleri artık izde (kök `INTERNAL` span, sorguları çocuk).
* **`traceId` ve `trace.id` aynı kaldı:** hata yanıtı `Span.current()`'tan okur; log satırına `TraceMdcContextStorage`
  yazar (OpenTelemetry bağlam saklayıcısının sarmalayıcısı, `ContextStorage.addWrapper`). `logging.structured.json.rename`
  gerekmedi: adlar doğrudan ECS.
* **Ortam değişkenleri aynı:** `OTEL_EXPORTER_OTLP_ENDPOINT` (Boot `/v1/traces` ekleyerek izin adresine çevirir) ve
  `MANAGEMENT_TRACING_SAMPLING_PROBABILITY`; compose, Helm ve smoke değişmedi.
* **Testler OpenTelemetry adlarıyla:** `AbstractTracingIT` (`url.path`, `url.full`), `AbstractDataTracingIT`
  (`db.system.name`); yeni birim testleri `ReservationSamplerTest`, `TraceMdcContextStorageTest`,
  `ReservationTracingAutoConfigurationTest`. Önbellek ölçümü `cache().stats()`'ten.
* Micrometer tabanlı metrik taslağı (panolar, `CardinalityMeterFilters`, iş metrikleri) `wip/step-06.5-metrics-draft`
  dalında parke edildi; step-06.5'te OpenTelemetry adlarıyla yeniden yazılır.

```text
infra/build-logic/.../reservation.java-conventions   Micrometer dışlamaları (observation hariç), OTel instrumentation BOM'u
infra/build-logic/.../reservation.persistence        opentelemetry-jdbc, opentelemetry-quartz-2.0 (runtimeOnly)
infra/build-logic/.../reservation.redis              opentelemetry-lettuce-5.1 (runtimeOnly)
infra/gradle/libs.versions.toml                      spring-boot-opentelemetry, exporter-otlp, instrumentation BOM 2.34.0-alpha,
                                                     spring-webmvc-6.0, spring-web-3.1, jdbc, lettuce-5.1, quartz-2.0
infra/architecture-rules/.../ReservationArchitectureRules   NO_MICROMETER
platform-starter/build.gradle.kts                    Boot'un OTel modülü ve exporter api, HTTP enstrümantasyonu implementation
platform-starter/.../tracing/                        ReservationTracingAutoConfiguration (propagators, SdkTracerProvider,
                                                     MVC filtresi, RestClient interceptor'ı; iç yapılandırmalar: JDBC,
                                                     Lettuce, Quartz), ReservationSampler, TracingDataSourceBeanPostProcessor,
                                                     TracingQuartzConfigurer, TraceMdcContextStorage (+Installer), StableSemanticConventionsInstaller,
                                                     TraceIdOnlySpanProcessor, TracingDefaultsEnvironmentPostProcessor
platform-starter/.../error/web/ProblemFactory        traceId Span.current()'tan; kurucu yalnızca katalog
platform-starter/.../error/admin/...MessageAutoConfiguration   CaffeineCacheMetrics kalktı
platform-starter/.../logging/LoggingDefaults...      rename ayarları kalktı
platform-starter/.../management/ManagementDefaults...   dev uçlarından metrics çıktı
platform-starter/src/testFixtures/.../test/Abstract{Dev,Prod}ProfileIT   `/actuator/metrics` yerine `/actuator/scheduledtasks` (uç artık yok)
platform-starter/src/main/resources/META-INF/spring.factories   TraceMdcContextStorageInstaller, StableSemanticConventionsInstaller
platform-starter/src/testFixtures/.../test/          AbstractTracingIT, AbstractDataTracingIT, AbstractErrorMessageOverrideIT
platform-starter/src/test/.../tracing/               ReservationSamplerTest, TraceMdcContextStorageTest, StableSemanticConventionsInstallerTest,
                                                     ReservationTracingAutoConfigurationTest, TracingDefaults...Test
*/gradle.lockfile                                    io.micrometer yalnızca observation ve commons
```

## Öğrenilecekler

### İki katman, iki sözlük

Spring'in gözlem modeli (Micrometer Observation) bir isteği "gözlem" olarak açar; Micrometer Tracing köprüsü gözlemi
OpenTelemetry span'ine çevirir; aynı gözlem Micrometer metriği de olur. Bu yol kodsuz ve Spring'e yerleşik, ama iki ad
sözlüğü taşır:

| Ne | Micrometer | OpenTelemetry anlam sözleşmesi |
|---|---|---|
| Sunucu span adı | `http.server.requests` | `GET /api/v1/events/{id}` |
| Yol | `uri` (şablon) | `http.route` (şablon), `url.path` (gerçek) |
| İstemci | `client.name`, `uri` | `server.address`, `url.full` |
| Sorgu | `jdbc.query[0]` (köprüsüz), `db.query.text` (köprüyle) | `db.query.text`, `db.system.name` |
| Metrik | `http.server.requests` → Prometheus `http_server_requests_seconds_count` | `http.server.request.duration` (histogram, saniye) |

Collector, Tempo ve Grafana ikinci sözlüğü konuşur. Köprü bir kısmını çevirir, kalanı olduğu gibi geçer; pano yazan iki
sözlüğü de bilmek zorunda kalır. Tek API seçimi bu bedeli kaldırır; bedeli, Spring'in kendi gözlemlerinin (güvenlik,
`@Observed`) artık span üretmemesi.

### Boot 4.2'nin OpenTelemetry modülü Micrometer'sız da çalışır

`spring-boot-opentelemetry` modülü (`OpenTelemetrySdkAutoConfiguration`) `OpenTelemetry` bean'ini şöyle kurar:

```java
OpenTelemetrySdk openTelemetrySdk(ObjectProvider<SdkTracerProvider> tracerProvider,
                                  ObjectProvider<ContextPropagators> propagators,
                                  ObjectProvider<SdkLoggerProvider> loggerProvider,
                                  ObjectProvider<SdkMeterProvider> meterProvider)
```

Her sağlayıcı `ObjectProvider`: varsa bağlanır, yoksa SDK'nın varsayılanı. Boot'un Micrometer Tracing modülü
(`spring-boot-micrometer-tracing-opentelemetry`) `SdkTracerProvider`'ı kuran taraftı; o dışlanınca platform kurar. Kaynak
öznitelikleri (`service.name` ← `spring.application.name`, `management.opentelemetry.resource-attributes`) ve `OTEL_*`
ortam değişkenlerinin eşlemesi modülde kalır: `OTEL_EXPORTER_OTLP_ENDPOINT` →
`management.opentelemetry.tracing.export.otlp.endpoint` (+ `/v1/traces`) ve
`management.opentelemetry.logging.export.otlp.endpoint` (+ `/v1/logs`). İkincisi yüzünden
`management.logging.export.otlp.enabled=false` sürer: loglar stdout'tan gider (ADR-0059).

### Kütüphane enstrümantasyonu: beş bağlama noktası

OpenTelemetry'nin `instrumentation` deposu her kütüphane için "library" modülü yayımlar: ajan olmadan, kodla bağlanır.
Platformdaki beş bağlama noktası Boot'un kendi genişletme noktaları:

| Kütüphane | Modül | Bağlama | Span |
|---|---|---|---|
| Spring MVC | `opentelemetry-spring-webmvc-6.0` | `FilterRegistrationBean`, `HIGHEST_PRECEDENCE + 1` | `SERVER`; adı yönlendirme kalıbı, kalıp isteğin sonunda `HandlerMapping`'den |
| `RestClient` | `opentelemetry-spring-web-3.1` | `RestClientCustomizer` → `requestInterceptor` | `CLIENT`; `traceparent` başlığa |
| JDBC | `opentelemetry-jdbc` | `BeanPostProcessor`: her `DataSource` `JdbcTelemetry.wrap` | `CLIENT`; `db.query.text` temizlenmiş |
| Lettuce | `opentelemetry-lettuce-5.1` | `ClientResourcesBuilderCustomizer` → `tracing(...)` | `CLIENT`; komut adı |
| Quartz | `opentelemetry-quartz-2.0` | `SmartInitializingSingleton`: `QuartzTelemetry.configure(scheduler)` | `INTERNAL` kök; işin anahtarı |

Hepsi `@ConditionalOnClass` ile: gateway'de JDBC, Lettuce ve Quartz yok, o üç yapılandırma hiç yüklenmez. JDBC
sarmalayıcısı `java.sql.Wrapper`'ı uygular; Boot'un `DataSourceUnwrapper`'ı Hikari ayarlarına ve sağlık denetimine
yine ulaşır.

### Örnekleyici süzgeçtir

OpenTelemetry'de `Sampler.shouldSample(parentContext, traceId, name, kind, attributes, links)` span açılmadan önce
çağrılır ve span'in başlangıç özniteliklerini görür. Bu yüzden "yoklama iz değil" kuralı buraya sığar: kökteki `SERVER`
span'in `url.path`'i actuator'a gidiyorsa `DROP`. Çocukları (`parentBased`) ebeveynin kararını izler; yarım iz kalmaz.
ADR-0056 aynı işi gözlem katmanında iki `ObservationPredicate` ile yapıyordu; şimdi tek sınıf, tek test.

`DROP` edilen span kaybolmaz: `PropagatedSpan` olarak geçerli bir `SpanContext` taşır, `traceparent` `-00` bayrağıyla
gider, loglar ve hata yanıtı `traceId`'yi alır. Yalnızca kaydedilmez ve dışarı gitmez.

### `ContextStorage`: iz kimliği loga nasıl girer

OpenTelemetry'de "o anki span" bir `Context`'in içindedir; `Context.makeCurrent()` onu thread'e bağlar. Bağlamayı
yapan `ContextStorage`; `ContextStorage.addWrapper(...)` ile saklayıcı sarılabilir. Platformun sarmalayıcısı `attach`'te
span geçerliyse MDC'ye `trace.id` ve `span.id` yazar, `Scope` kapanınca önceki değeri geri koyar, span'siz bağlamda
anahtarları siler. Her sunucu, istemci, sorgu ve iş span'i `makeCurrent` yaptığı için log satırı her yerde doğru kimliği
taşır; Logback yapılandırmasına dokunulmaz (ADR-0018'in "ek kütüphane yok" ilkesi). Sarmalayıcı saklayıcı ilk kez
kullanılmadan önce takılmalı: `EnvironmentPostProcessor` uygulamanın en erken noktası.

### Java özellikleri

* **Adsız değişkenler (JEP 456, Java 22):** kullanılmayan `Scope` için `try (Scope _ = span.makeCurrent())`;
  testlerde ve fixture'da. Kaynağı kapatmak gerekir, adı gerekmez.
* **`instanceof` kalıbı** (`bean instanceof DataSource dataSource`) `TracingDataSourceBeanPostProcessor`'da.

## Kendin dene

```bash
# 1. Altyapı ve bir servis (dev: her istek izlenir, adres localhost:4318/v1/traces):
docker compose -f infra/compose.yaml up -d
cd inventory-service && ./gradlew bootRun

# 2. Token'sız bir istek; hata yanıtındaki traceId (401 de bir iz):
curl -s localhost:8081/api/v1/events/xyz | jq -r .traceId      # 4bf92f3577b34da6a3ce929d0e0e4736
#    Token'la (step-01.14'teki curl): GET /api/v1/events/{id} → SERVER span, altında SELECT span'i

# 3. Aynı kimlik logda (trace.id) ve Tempo'da:
curl -s -H 'Accept: application/json' localhost:3200/api/traces/<traceId> | jq '[.. | objects | .name? // empty] | unique'
#    Grafana http://localhost:3000 → Explore → Tempo → TraceQL:
#    { resource.service.name = "inventory-service" && span.http.route = "/api/v1/events/{id}" }
#    Quartz işi: { name = "expired-hold-purge" } → INTERNAL kök span, altında sorgular (ADR-0056'da yoktu)

# 4. Yoklama iz değil: curl localhost:8081/actuator/health/readiness; Tempo'da hiç span yok.

# 5. Micrometer geri gelirse: platformda bir sınıfa io.micrometer.observation.ObservationRegistry import edin;
#    ./gradlew :architectureTest → NO_MICROMETER FAILED. Bir bağımlılık onu getirirse kilit dosyasında görünür.
```

## Ölçüm

Yerelde, ayrı worktree'de, platform önce, sonra sırayla:

| Proje | Birim | Entegrasyon | PIT | Not |
|---|---|---|---|---|
| infra/architecture-rules | - | - | mutasyon yok | `NO_MICROMETER` |
| platform-starter | 333 | 111 | %100 satır, 53/58 mutasyon | yeni: `ReservationSamplerTest` (6), `TraceMdcContextStorageTest` (4), `ReservationTracingAutoConfigurationTest` (3); silinen: iki `ObservationPredicateTest` |
| api-gateway | 11 | 67 | mutasyon yok (PIT hedefi yok) | `DevProfileIT` `/actuator/scheduledtasks` ile |
| inventory-service | 227 | 258 | %99 satır, 264/265 | `TracingIT` ilk koşuda `db.system.name` bulamadı (eski sözleşme adları) → `StableSemanticConventionsInstaller` |
| booking-service | 79 | 167 | %99 satır, 58/58 | |
| payment-service | 52 | 151 | %99 satır, 24/24 | |
| notification-service | 11 | 128 | mutasyon yok | |
| infra/load-tests | - | - | - | derlendi (simülasyonlar koşulmadı: sıcak yol değişmedi) |

Kilit dosyaları: `io.micrometer`'dan yalnızca `micrometer-observation` ve `micrometer-commons` 1.18.0; `io.opentelemetry`
1.68.0, `io.opentelemetry.instrumentation` 2.34.0 / 2.34.0-alpha.

## Kır ve gör

Her deney gerçekten çalıştırıldı:

1. **Micrometer grubunun tamamı dışlanınca** (`exclude(group = "io.micrometer")`): platformun birim testlerinde iki düşüş.
   `ReservationSchedulingAutoConfigurationTest`: `ScheduledAnnotationBeanPostProcessor` introspeksiyonu
   `NoClassDefFoundError: io/micrometer/observation/ObservationRegistry`; `ReservationExceptionHandlerTest`:
   `ResponseEntityExceptionHandler.recordObservationError` aynı hata. POM'lar doğruladı: `spring-web-7.1.0` ve
   `spring-context-7.1.0` `micrometer-observation`'ı `compile` kapsamında, `optional` değil. İstisna listeye alındı.
2. **ServiceLoader sağlayıcısı** (`META-INF/services/io.opentelemetry.context.ContextStorageProvider`): birim testinde
   `ContextStorage.get()` bizim sınıf değil `SettableContextStorageProvider.SettableContextStorage` çıktı:
   `opentelemetry-sdk-testing` (testFixtures ile her servisin test sınıf yolunda) kendi sağlayıcısını getiriyor ve seçim
   ona kalıyor. Sağlayıcı yerine `ContextStorage.addWrapper` sarmalayıcısı: hangi sağlayıcı seçilirse onun üstüne biner.
3. **İşlemcisiz `SdkTracerProvider`:** exporter adresi olmayan ve `SpanProcessor` bean'i olmayan bağlamda (platformun
   çoğu IT'si) beş test düştü: hata yanıtında `traceId` yok, erişim satırında `trace.id` null. Sonda filtresi gösterdi:
   filtre span'i açıyor ama bağlamdaki span geçersiz (`traceId=000...`). Bytecode'da neden: `TracerSharedState.noSpanProcessor =
   activeSpanProcessor instanceof NoopSpanProcessor` ve `SdkTracerProvider.tracerBuilder` bu durumda
   `TracerProvider.noop()` döner. Boot'un Micrometer yolu her zaman boş bir bileşik işlemci eklediği için görünmüyordu.
   `TraceIdOnlySpanProcessor` (hiçbir şey yapmayan ama `Noop` olmayan işlemci) eklendi; beş test geçti.
4. **Alpha BOM'un koordinatı:** `opentelemetry-instrumentation-bom-alpha:2.34.0` yok; alpha BOM'un sürümü de `-alpha`
   ekli (`2.34.0-alpha`). İlk kilit denemesi `Could not find` ile düştü.
5. **Spotless:** `because(...)` satırı 120 kolonu aştı; `spotlessApply` böldü. Küçük ama CI'ı düşürürdü (step-06.3'teki ders).
