# step-06.5: Metrikler (OpenTelemetry SDK, Prometheus ve Grafana)

Karar: [ADR-0062](../adr/0062-metrikler-opentelemetry-otlp-prometheus.md) · Üstüne kurulduğu: [ADR-0061](../adr/0061-opentelemetry-sdk-micrometer-kaldirma.md)
(OpenTelemetry SDK'sı) · İlgili: [ADR-0027](../adr/0027-hata-katalogu-onbellek.md) (önbellek ölçümü geri geldi),
[ADR-0059](../adr/0059-log-tasima-stdout-collector-loki.md) (LGTM yapılandırması), [ADR-0060](../adr/0060-loglama-standardi.md)
(öznitelik sözlüğü, log seviyesi sayacı) · Issue: #52

## Bu adımda ne yaptık?

step-06.4 izleri OpenTelemetry SDK'sına taşımıştı; bu adım aynı SDK'dan metrikleri çıkarır. Micrometer taslağındaki
panolar, kardinalite süzgeçleri ve iş sayaçları OpenTelemetry'nin adlarıyla yeniden yazıldı; taslak dalı silindi.

* **Toplama yolu: itme.** Servis `PeriodicMetricReader` ile 15 saniyede bir OTLP/HTTP (gzip) gönderir; adres izlerle
  aynı değişkenden (`OTEL_EXPORTER_OTLP_ENDPOINT` + `/v1/metrics`, `dev`'de `localhost:4318`). Collector'ın yeni `metrics`
  pipeline'ı LGTM'e iletir, LGTM'in iç Collector'ı Prometheus'un OTLP alıcısına yazar. Scrape yok, `/actuator/prometheus`
  yok, yönetim portu ayrılmadı. Servis kaybı `up` yerine `target_info`'nun yaşından ve `absent()` kurallarından.
* **Platformda tek otomatik yapılandırma:** `ReservationMetricsAutoConfiguration` `SdkMeterProvider` bean'ini verir, Boot'un
  `OpenTelemetrySdkAutoConfiguration`'ı onu `OpenTelemetry` bean'ine bağlar; step-06.4'teki kütüphane enstrümantasyonları
  (Spring MVC, `RestClient`, JDBC, Lettuce) `MeterProvider` bulunca kendi metriklerini üretmeye başlar, kod değişmez
  (Lettuce'un `db.client.operation.duration` verdiği burada görüldü: Redis komut süresi de metrikte). Yeni
  bağlamalar: JVM (`RuntimeTelemetry`, JMX), HikariCP (`HikariTelemetry`, havuz açılmadan önce `BeanPostProcessor`),
  Quartz (`JobMetricsListener`: `reservation.job.duration`), Logback (`LogEventMetrics`: `reservation.log.events{log.level}`),
  hata kataloğu önbelleği (`CacheMetrics`: `reservation.cache.requests`, `reservation.cache.size`).
* **İki ağ:** tek joker `View` yasak öznitelik anahtarlarını düşürür (kimlik gibi görünenler ve ADR-0060'ın sözlüğü,
  `MetricAttributes`); okuyucu başına `CardinalityLimitSelector` enstrüman başına 2000 noktada keser. Kovalar
  enstrümantasyonun tavsiyesinden; aynı enstrümana ikinci `View` ikinci akış açtığı için kova `View`'ı yok.
* **İş metrikleri `Meter` API'siyle:** `reservation.holds{hold.kind, hold.outcome}` (inventory),
  `reservation.bookings{hold.kind, booking.outcome}` (booking), `reservation.payments{payment.result, payment.reason}`
  (payment). Tutar, kimlik ve tutan öznitelik değil; sayaç "kaç" der.
* **Kaynak:** `service.instance.id` eklendi (`HOSTNAME`, yoksa UUID): Prometheus `instance` etiketini buradan üretir, kind'daki
  iki kopya ayrışır.
* **Prometheus ve Grafana kod olarak:** `infra/lgtm/prometheus.yaml` (imajın dosyası + `rule_files`), beş kural
  (`InstanceSilent`, `ServiceAbsent`, `HighServerErrorRate`, `JobFailed`, `ConnectionPoolSaturated`), dört yeni pano
  (`servisler-red`, `jvm`, `veritabani`, `is-metrikleri`); exemplar noktaları Tempo'ya bağlı. compose volume ve Helm
  ConfigMap (`--set-file`), Terraform `file()`, CI'da `promtool check` (`infra/lgtm/validate.sh`), smoke beş servisin
  `target_info`'sunu, ödeme sayacını ve etiket adlarında kimlik olmadığını doğrular.
* **Testler:** `AbstractMetricsIT` (her serviste `MetricsIT`) bellekte okuyucuyla HTTP histogramı, exemplar, JVM,
  veritabanı havuzu ve sorgu süresi, yasak anahtar yokluğu ve kaynağı doğrular; servis testleri iş sayaçlarını
  `InMemoryMetricReader`'dan okur.

```text
platform-starter/.../metrics/ReservationMetricsAutoConfiguration   SdkMeterProvider (View, okuyucu, exemplar), RuntimeTelemetry,
                                                                    Hikari ve Quartz bağlamaları, LogEventMetrics
platform-starter/.../metrics/MetricAttributes                       izinli öznitelik anahtarı sözlüğü (View süzgeci)
platform-starter/.../metrics/HikariMetricsBeanPostProcessor         HikariDataSource'a MetricsTrackerFactory, havuz açılmadan
platform-starter/.../metrics/JobMetricsListener                     Quartz: reservation.job.duration{job.name, job.outcome}
platform-starter/.../metrics/LogEventMetrics                        Logback appender: reservation.log.events{log.level}
platform-starter/.../metrics/CacheMetrics                           Caffeine: reservation.cache.requests, reservation.cache.size
platform-starter/.../tracing/TracingDefaultsEnvironmentPostProcessor metrik adresi (/v1/metrics) ve service.instance.id
platform-starter/.../tracing/RouterFunctionRouteFilter              gateway'in RouterFunction rotası span'e ve http.route'a
platform-starter/.../error/admin/ReservationErrorMessageAutoConfiguration  önbellek ölçümü (ADR-0027) CacheMetrics ile
platform-starter/src/testFixtures/.../AbstractMetricsIT, MetricsTestConfiguration   bellekte okuyucu, beş doğrulama
inventory-service/.../HoldMetrics, booking-service/.../BookingMetrics, payment-service/.../PaymentMetrics   iş sayaçları
*/src/integrationTest/.../MetricsIT                                 beş serviste
infra/otel/collector.yaml                                           metrics pipeline'ı
infra/lgtm/prometheus.yaml, rules/reservation.yaml, validate.sh     Prometheus yapılandırması, kurallar, promtool
infra/lgtm/grafana/dashboards/{servisler-red,jvm,veritabani,is-metrikleri}.json   panolar
infra/compose.yaml, helm/reservation-infra, terraform/kind, smoke/smoke.sh, .github/workflows/ci.yml   yol ve doğrulama
infra/gradle/libs.versions.toml, build-logic reservation.persistence   runtime-telemetry, hikaricp-3.0
infra/build-logic/.../reservation.error-prone                       StringConcatToTextBlock kapalı (2.53.0'da çöküyor)
```

## Öğrenilecekler

### Üç sinyal, bir yol

İz, log ve metrik aynı Collector'a, aynı adresle gider. Metrik için fark yalnızca okuyucu: izde `BatchSpanProcessor`
span biter bitmez kuyruğa alır, metrikte `PeriodicMetricReader` belli aralıkla toplar (`collect`) ve gönderir. Toplam
kümülatiftir: Collector bir süre düşse exporter yeniden dener, sayaç sıfırlanmaz, yalnızca ara noktalar kaybolur. Scrape'te
bunun tersi olurdu: Prometheus servise gelemeyince boşluk kalır ama servis hiçbir şey yapmaz.

Boot `OTEL_EXPORTER_OTLP_ENDPOINT`'i yalnızca iz ve log adresine çevirir (`/v1/traces`, `/v1/logs`); metrik için böyle bir
eşleme yok. Platformun ortam son işlemcisi aynı değişkenden `/v1/metrics` üretir: compose ve Helm değişmedi.

### Prometheus'un OTLP alıcısı adları nasıl çevirir

| OpenTelemetry | Prometheus | Neden |
|---|---|---|
| `http.server.request.duration` (histogram, `s`) | `http_server_request_duration_seconds_bucket`, `_sum`, `_count` | nokta → alt çizgi, birim son ek, histogram üç seri |
| `reservation.payments` (`{payment}`, monoton) | `reservation_payments_total` | sayaç `_total` alır, `{…}` birimi atılır |
| `jvm.memory.used` (`By`) | `jvm_memory_used_bytes` | UCUM birimi okunur ada çevrilir |
| `payment.result` özniteliği | `payment_result` etiketi | nokta → alt çizgi |
| `service.name`, `service.namespace`, `service.instance.id` | `job` (`reservation/payment-service`), `instance`; ayrıca `service_name` etiketi (`promote_resource_attributes`) | kaynak öznitelikleri `target_info`'da, yükseltilenler her seride |

Kural: koddaki adı yaz, çeviriyi uygula, panoda onu kullan. Grafana'da `service_name` etiketi üzerinden süzmek `job`'u
parçalamaktan kolay.

### `up` yoksa ne var

Scrape'te Prometheus her hedef için `up` üretir; itmede hedef yok. Yerine iki kural: `time() - timestamp(target_info) > 60`
(kopya sustu) ve `absent(target_info{service_name="…"})` (servis hiç yok). İkincisi servis adlarını bilir: yeni servis
eklenince kural da eklenir. Bir dakikalık gecikme kabul edilen bedel.

### Kardinalite: iki ağ, kovalar tavsiyeden

* `View.setAttributeFilter`: anahtar sözlüğü kaynakta. Kimlik gibi görünen (`booking.id`, `userId`, `uuid`) ve ADR-0060'ın
  yasak alanları (`email`, `card`, `token`) düşer; `http.route` kalıp olduğu için kalır, `url.path` metrikte zaten yok.
* `CardinalityLimitSelector`: enstrüman başına 2000 nokta; 2001'inci `otel.metric.overflow=true` noktasında toplanır.
  Seri patlaması Prometheus'a varmaz, yalnızca toplam doğru kalır.
* Kovalar `View` ile değil enstrümantasyonun tavsiyesinden ("advice"): HTTP 5 ms…10 s, Quartz için bizim dinleyicide
  10 ms…300 s. Aynı enstrümana ikinci bir `View` ikinci bir akış (ikinci seri) açar; tek joker `View` yeter.

### Exemplar: kovadan ize

`ExemplarFilter.traceBased()` (varsayılan): örneklenen bir izin içinde kaydedilen ölçüm, kovaya `trace_id` ve `span_id`
ile yazılır. Prometheus `exemplar-storage` ile saklar, Grafana histogram panelinde nokta olarak çizer, tıklayınca Tempo
açılır. Yoklamalar izde olmadığı için (`ReservationSampler`) onların kovasında exemplar yok: `MetricsIT` bunu da doğrular.

### Hikari'ye metrik takmanın zamanı

`HikariDataSource.setMetricsTrackerFactory` havuz açıldıktan sonra çağrılırsa `IllegalStateException`. Spring Boot'un
`DataSource`'u `@Bean` metodunda kurulur, havuz ilk bağlantıda açılır; `postProcessBeforeInitialization` ikisinin
arasındadır. İz tarafındaki `JdbcTelemetry.wrap` ise `postProcessAfterInitialization`'da sarmalar; iki işlemci aynı bean'e
farklı anlarda dokunur.

### Java özellikleri

* `var _ = cache.getIfPresent(key)`: adsız değişken (JEP 456), Error Prone'un `CheckReturnValue`'sunu susturmanın
  dürüst yolu; sonuç gerçekten gerekmez.
* `CardinalityLimitSelector` tek metotlu arayüz: lambda `instrumentType -> CARDINALITY_LIMIT`.

## Kendin dene

```bash
# 1. Altyapı (LGTM yeni mount'larla) ve bir servis:
docker compose -f infra/compose.yaml up -d --force-recreate lgtm otel-collector
bash infra/lgtm/validate.sh                      # promtool check config + rules, imajdaki sürümle
cd payment-service && ./gradlew bootRun

# 2. Prometheus'ta (http://localhost:9090):
#    target_info{service_namespace="reservation"}               → job, instance, service_name, deployment_environment_name
#    rate(http_server_request_duration_seconds_count[1m])       → istek hızı; birkaç curl sonrası
#    jvm_memory_used_bytes{jvm_memory_type="heap"}
#    curl -s 'localhost:9090/api/v1/labels' | jq '.data[] | select(test("id$"))'   → yalnızca service_instance_id

# 3. Grafana (http://localhost:3000, ada / test): Dashboards → Reservation: servisler (RED), JVM, veritabanı, iş metrikleri.
#    Gecikme panelinde noktalar exemplar; tıkla → Tempo'daki iz.

# 4. Ödeme sayacı: step-04'teki akışla bir ödeme yap;
#    reservation_payments_total{payment_result="captured"} 1 artar, payment_reason="none".

# 5. Kurallar: http://localhost:9090/alerts → servisi kapat, 1 dk sonra InstanceSilent, 5 dk sonra ServiceAbsent.
```

## Ölçüm

| Proje | Birim | Entegrasyon | PIT | Not |
|---|---|---|---|---|
| infra/architecture-rules | - | - | mutasyon yok | `LOGGING_GOES_THROUGH_SLF4J` appender istisnası |
| platform-starter | 388 | 111 | %100 satır, 53/58 mutasyon | yeni: `ReservationMetricsAutoConfigurationTest` (4), `MetricAttributesTest`, `JobMetricsListenerTest`, `LogEventMetricsTest`, `CacheMetricsTest`, `RouterFunctionRouteFilterTest` (2); `TracingDefaultsEnvironmentPostProcessorTest` +1 |
| api-gateway | 11 | 72 | mutasyon yok (PIT hedefi yok) | `MetricsIT`: 13 metrik, 40 nokta; `db.` yok |
| inventory-service | 230 | 263 | %99 satır, 281/283 | `MetricsIT`: 22 metrik, 71 nokta (`db.query.text` süzülmeden 81). `QuantityHoldApiIT.noDatabaseConnectionIsHeldWhileTheStoreIsCalled` bir koşuda düştü (havuzun toplam aktif bağlantısı 1: eşzamanlı Quartz küme kaydı), üç yeniden koşuda geçti; ölçüm yöntemi bu adımdan önce de buna açıktı |
| booking-service | 80 | 172 | %99 satır, 67/67 | `MetricsIT`: 22 metrik, 71 nokta |
| payment-service | 53 | 156 | %99 satır, 33/33 | `MetricsIT`: 22 metrik, 71 nokta |
| notification-service | 11 | 133 | mutasyon yok | `MetricsIT`: 22 metrik, 71 nokta |
| infra/load-tests | - | - | - | derlendi; `SameSlotHoldSimulation` gateway üzerinden bir kez (1 058 istek; sayımlar Prometheus'la birebir, ADR-0062 Doğrulama); p95 eşiği gateway üzerinden tutmaz (2,2 s > 1,5 s), eşikler doğrudan koşu içindir |

Aynı build step-06.6'nın kodunu da içerir (iki adım aynı çalışma ağacında doğrulandı); profil testleri platform sayısında.

## Kır ve gör

Çalıştırılan deneyler (4, 5, 7, 8, 9, 10) ve kodu yazarken kaynakta ya da kodda görülüp tasarımı değiştirenler (1, 2, 3, 6):

1. **Boot'un adres çevirisi metrikte yok** (Boot 4.2 kaynağında): `OTEL_EXPORTER_OTLP_ENDPOINT` yalnızca
   `management.opentelemetry.tracing.export.otlp.endpoint` ve `…logging…` özelliklerine çevrilir; `metrics` için eşleme yok.
   Okuyucu kurulmaz, Prometheus boş kalırdı. Platformun son işlemcisi aynı değişkenden `/v1/metrics` türetir.
2. **İkinci `View` ikinci akış** (SDK 1.68 `SdkMeterProvider` kaynağında): bir enstrümana eşleşen her `View` ayrı bir akış
   üretir; joker süzgecin yanına HTTP histogramı için SLO kovalı `View` eklense aynı enstrümandan iki seri çıkardı. Tek joker
   `View` (öznitelik süzgeci) kaldı, kovalar tavsiyeden.
3. **Eski veritabanı sözleşmesi metrik üretmiyor** (enstrümantasyonun `SemconvStability` kaynağında): `db.client.operation.duration` yalnızca kararlı sözleşmede var;
   step-06.4'ün `StableSemanticConventionsInstaller`'ı olmasa `MetricsIT`'nin veritabanı doğrulaması düşerdi.
4. **Error Prone 2.53.0 `StringConcatToTextBlock` çöküyor:** iki dosyada `NoSuchElementException` (`Iterables.getLast`)
   ile derleme durdu; denetim build-logic'te kapatıldı (gerekçe yorumda).
5. **`CheckReturnValue` ve Caffeine:** `cache.getIfPresent(k)` sonucu atılınca derleme hatası; `var _ =` ile niyet açık.
6. **Micrometer kalıntısı testlerde:** taslaktan alınan servis testleri `SimpleMeterRegistry` kullanıyordu; ArchUnit
   `NO_MICROMETER` ve kilit dosyası onu derlenmeden yakalardı. Testler `InMemoryMetricReader`'a çevrildi.
7. **Sorgu metni metrikte:** ilk `MetricsIT` koşusunda JDBC ve Lettuce histogramlarının noktaları `db.query.text` (tam sorgu
   metni) ve Lettuce'unki `network.peer.port` (istemcinin geçici portu) taşıyordu: sorgu ve bağlantı başına bir seri.
   Kimlik süzgeci yakalamıyordu; `MetricAttributes`'a iki anahtarlık kardinalite listesi eklendi (`db.query.summary` kalır).
8. **Havuz metriğinin adı:** fixture `db.client.connection.max` bekliyordu, HikariCP enstrümantasyonu kararlı sözleşmede
   `db.client.connection.limit` yazıyor; dört serviste `MetricsIT` düştü, ad fixture'da, panoda ve ADR'de düzeltildi.
9. **Gateway'in serisi rotasız:** compose'da smoke, gateway'in `http_server_request_duration_seconds_count{http_route=~"/api/v.*"}`
   serisini bulamadı; Prometheus'ta yalnızca `/actuator/health*` rotalı ve rotasız (`{}`) seriler vardı, Tempo'da gateway'in
   span adı `POST`. Neden: OpenTelemetry'nin WebMVC filtresi (`HttpRouteSupport`) rotayı yalnızca
   `RequestMappingInfoHandlerMapping`'den okur (controller ve actuator); Spring Cloud Gateway MVC'nin rotaları `RouterFunction`.
   Spring'in `RouterFunctionMapping`'i eşleşen kalıbı `BEST_MATCHING_PATTERN_ATTRIBUTE` olarak isteğe yazıyor; platformun
   `RouterFunctionRouteFilter`'ı (zincirin sonunda) onu `HttpServerRoute.update` ile span'e ve metriğe geçirir. Rota kalıptır
   (`/api/v1/bookings/**`), kardinalite artmaz. Smoke seriyi bekleme döngüsünde arar.
10. **Tek aralığa sığan patlama `rate()`'e görünmez:** Gatling'in 1 000 tutma isteği 15 saniyelik dışa aktarma aralığının içinde
    bitti; inventory'nin `…/holds` histogramı Prometheus'ta ilk örneğini 998 ile aldı. Sayım doğru, ama `increase()` ve
    `histogram_quantile` NaN: Prometheus yeni serinin sıfırdan başladığını varsaymaz. OTLP başlangıç zamanını taşır
    (`StartTimeUnixNano`); Prometheus'un `created-timestamp-zero-ingestion` bayrağı onu sıfır örneğe çevirir, LGTM imajının
    komutunda yok. Gateway'in aynı rotadaki serisi smoke'tan önceden vardı, p99'u hesaplandı; Tempo'nun span metrikleri de
    (üreteç seriyi koşunun ortasında yazmaya başladı). Ders: yük testi ölçümünde seri ısınmayla önceden açılır ya da sayım
    (`_count` farkı) kullanılır.
