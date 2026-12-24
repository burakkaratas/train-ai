---
status: "accepted"
date: 2026-12-20
decision-makers: [proje ekibi]
---

# Metrikler OpenTelemetry SDK'sından, OTLP ile Collector üzerinden LGTM'in Prometheus'una itilir; panolar ve kurallar anlam sözleşmesinin adlarıyla

## Bağlam ve Problem

ADR-0061 Micrometer'ı projeden çıkardı: izler OpenTelemetry SDK'sı ve kütüphane enstrümantasyonuyla üretiliyor,
`OpenTelemetry` bean'ini Boot'un `spring-boot-opentelemetry` modülü kuruyor. Metrik yok: `SdkMeterProvider` bean'i
olmadığı için enstrümantasyon modülleri (`spring-webmvc`, `spring-web`, `jdbc`) ölçüm üretmiyor, Actuator'ın `metrics`
ucu `dev`'den kalktı, hata kataloğu önbelleğinin ölçümü yalnızca testte (`cache().stats()`).

Sonraki adımların hepsi ölçüm ister: APM karşılaştırması (step-06.6), JVM kaynakları ve konteyner sınırları (step-06.7),
GC seçimi (step-06.9), açılış ve ısınma (step-06.10). Micrometer üstündeki taslak (`wip/step-06.5-metrics-draft`: Prometheus
servisleri yönetim portundan çekiyor, dört Grafana panosu, uyarı kuralları, Helm ve Terraform) Micrometer'la birlikte
geçersiz kaldı; iki kararı yeniden verilmelidir:

1. **Taşıma:** servis metrikleri Prometheus'a nasıl ulaşır? Prometheus servisi çeker (scrape; OpenTelemetry'nin
   `opentelemetry-exporter-prometheus` modülü, alpha) ya da servis OTLP ile iter (`PeriodicMetricReader` + OTLP exporter →
   Collector → LGTM'in Prometheus'unun OTLP alıcısı; `--web.enable-otlp-receiver` imajda zaten açık, iz ve logla aynı yol).
2. **Kapsam:** altyapı metrikleriyle (JVM, HTTP, JDBC, havuz) yetinilir mi, iş metrikleri (tutma, rezervasyon, ödeme) de bu
   adımda mı yazılır?

Yönetim portunun ayrılması da taslaktan kalan bir karardı: Micrometer'ın `/actuator/prometheus` ucunu dışarı kapalı bir
porta koymak içindi.

## Karar Etkenleri

* **Tek yol:** iz, log ve metrik aynı Collector'dan, aynı adresle (`OTEL_EXPORTER_OTLP_ENDPOINT`), aynı Helm values ile.
* **Tek sözlük (ADR-0061):** metrik ve öznitelik adları OpenTelemetry anlam sözleşmesinden; Prometheus'a çeviri kuralı
  bilinir ve panolarda o adlar kullanılır.
* **Kubernetes ve AWS:** kind'da iki kopya (step-05.10); pod keşfi, ServiceAccount ve scrape ayarı istemeyen yol yeğdir.
  AWS'de aynı yol ADOT Collector → Amazon Managed Prometheus'a gider (ADR-0056'nın AWS notu).
* **Kardinalite ve kişisel veri:** kimlik ya da hassas ad öznitelik olamaz (ADR-0060 sözlüğü); seri sayısı sınırlı.
* **İz ile bağ:** histogram kovasında exemplar (`trace_id`), Grafana'dan Tempo'ya.
* **Ölçülür:** testte bellekte (`InMemoryMetricReader`), compose'da Prometheus'ta, Gatling altında pano ile rapor yan yana.
* **Servis kodu az değişir:** altyapı metrikleri platformdan; iş metrikleri uygulama katmanında, `io.opentelemetry.api.metrics`
  ile, kayıt defteri enjekte edilmez (`OpenTelemetry` bean'inden `Meter` alınır).

## Değerlendirilen Seçenekler

Taşıma:

* **OTLP ile itme, Collector üzerinden** (seçilen)
* **Scrape: Prometheus exporter'ı yönetim portunda** (`opentelemetry-exporter-prometheus`, `PrometheusHttpServer`)
* **İkisi:** üretim yolu OTLP, `dev`'de yerel `PrometheusHttpServer`

Kapsam:

* **İş metrikleri bu adımda** (seçilen)
* **Yalnızca altyapı metrikleri**, iş metrikleri sonraki bir adımda

Yönetim portu:

* **Ayrılmaz** (seçilen)
* **Ayrılır** (`management.server.port`; Helm probe'ları, compose healthcheck'leri, smoke değişir)

## Karar

Seçilen: **OTLP ile itme; iş metrikleri bu adımda; yönetim portu aynı kalır.** Prometheus `up` hedefi olmadığından servis
kaybı `target_info`'nun yaşına ve `absent()`'e bakan kurallarla yakalanır.

### 1. SDK: `ReservationMetricsAutoConfiguration` (platform)

Boot'un `OpenTelemetrySdkAutoConfiguration`'ı `OpenTelemetry` bean'ini `ObjectProvider<SdkMeterProvider>`'dan da kurar
(ADR-0061'deki `SdkTracerProvider` gibi); platform sağlayıcıyı verir, enstrümantasyon modülleri `MeterProvider`'ı
bulunca kendi metriklerini üretmeye başlar (kod değişmez).

| Bean | Ne |
|---|---|
| `SdkMeterProvider` | Boot'un `Resource`'u + `service.instance.id`; adres varsa `PeriodicMetricReader(OtlpHttpMetricExporter, gzip)`, aralık `management.opentelemetry.metrics.export.interval` (varsayılan 15 s; delta değil kümülatif); ek `MetricReader` bean'leri (testin bellek okuyucusu); `View`'lar aşağıda; exemplar süzgeci `traceBased` (örneklenen izin kimliği kovaya yazılır) |
| `RuntimeTelemetry` | `opentelemetry-runtime-telemetry`: `jvm.memory.used`, `jvm.memory.limit`, `jvm.gc.duration`, `jvm.thread.count`, `jvm.cpu.time`, `jvm.cpu.recent_utilization`, `jvm.class.*`, `jvm.buffer.*`; JMX'ten, JFR deneysel metrikleri kapalı; bağlam kapanınca `close()` |
| `HikariMetricsBeanPostProcessor` (HikariCP sınıf yolundaysa) | `HikariTelemetry.createMetricsTrackerFactory()` her `HikariDataSource`'a havuz açılmadan önce (`postProcessBeforeInitialization`): `db.client.connection.count{state}`, `.limit`, `.idle.min`, `.pending_requests`, `.wait_time`, `.use_time`, `.create_time`, `.timeouts` |
| `SchedulerFactoryBeanCustomizer` (Quartz sınıf yolundaysa) | `JobMetricsListener`: `reservation.job.duration` histogramı (saniye), `job.name` ve `job.outcome` (`success`, `failure`) öznitelikleri |
| `LogEventMetrics` | Logback kök logger'ına appender: `reservation.log.events{log.level}` sayacı; ADR-0060'ın seviye kuralı Prometheus'ta ölçülür (ERROR oranı uyarısı) |

HTTP sunucu ve istemci metrikleri (`http.server.request.duration{http.route, http.request.method,
http.response.status_code}`, `http.client.request.duration{server.address}`) `spring-webmvc` ve `spring-web`
enstrümantasyonundan (gateway'in vekil ettiği isteklerde `http.route` RouterFunction kalıbından: `RouterFunctionRouteFilter`,
çünkü OpenTelemetry'nin filtresi rotayı yalnızca controller eşlemelerinden okur; step-06.5 Kır ve gör 9); JDBC
`db.client.operation.duration{db.system.name, db.namespace, db.operation.name}` `jdbc`
enstrümantasyonundan (yalnızca kararlı veritabanı sözleşmesinde, ADR-0061'in `StableSemanticConventionsInstaller`'ı).
Lettuce enstrümantasyonu da aynı histogramı verir (`db.system.name=redis`, `db.operation.name` komut adı): Redis komut süresi
metrikte (taslakta "yalnızca iz" sanılıyordu; `MetricsIT` iki histogram buldu).

**View'lar.**

| Seçici | View |
|---|---|
| her enstrüman | `setAttributeFilter(MetricAttributes::isAllowedKey)`: kimlik gibi görünen (`booking.id`, `userId`, `uuid`) ya da ADR-0060'ın yasak alan adlarından biri (`email`, `card`, `token`…) olan anahtar düşer; sözlük `SensitiveKeysJsonMembersCustomizer` ile aynı; kimlik olmasa da seri patlatan `db.query.text` (JDBC ve Lettuce noktaya yazıyor; `db.query.summary` kalır) ve `network.peer.port` da düşer |
| okuyucu başına | `CardinalityLimitSelector`: enstrüman başına en çok 2000 nokta; sonrası `overflow` özniteliğinde toplanır, seri patlaması Prometheus'a varmaz |

Kova sınırları `View` ile değil enstrümantasyonun tavsiyesinden (OpenTelemetry "advice"): HTTP sunucu ve istemci histogramları 5 ms…10 s
(anlam sözleşmesinin varsayılanı, SLO eşikleri 250 ms ve 1 s dahil), JDBC ve HikariCP kendi kovalarıyla, Quartz işleri için
`JobMetricsListener` 10 ms…300 s. Aynı enstrümana ikinci bir `View` ikinci bir akış açar (iki seri), bu yüzden tek joker `View`
yalnızca öznitelik süzer.

**Adres.** `management.opentelemetry.metrics.export.otlp.endpoint`; yoksa ortak `management.opentelemetry.otlp.endpoint`
+ `/v1/metrics`. Boot `OTEL_EXPORTER_OTLP_ENDPOINT`'i yalnızca iz ve log adreslerine çevirir; metrik adresini
`TracingDefaultsEnvironmentPostProcessor` aynı değişkenden türetir (`/v1/metrics`), `dev`'de varsayılan
`http://localhost:4318/v1/metrics`. Adres yoksa okuyucu kurulmaz: metrikler bellekte toplanır, dışarı gitmez (test).

**Kaynak.** `service.name` (Boot), `service.namespace=reservation`, `deployment.environment.name` (ADR-0061) ve yeni
`service.instance.id`: `HOSTNAME` (konteynerde pod ya da konteyner adı), yoksa rastgele UUID. Prometheus'un OTLP alıcısı
`job`'u `service.namespace/service.name`'den, `instance`'ı `service.instance.id`'den üretir; kimlik olmasaydı kind'daki iki
kopya tek `instance`'ta çakışırdı.

### 2. İş metrikleri (uygulama katmanı, `io.opentelemetry.api.metrics`)

| Servis | Enstrüman | Öznitelikler |
|---|---|---|
| inventory | `reservation.holds` sayacı (`{hold}`) | `hold.kind` (`slot`, `quantity`, `range`), `hold.outcome` (`created`, `released`, `confirmed`, `expired`) |
| booking | `reservation.bookings` sayacı (`{booking}`) | `hold.kind`, `booking.outcome` (`created`, `confirmed`, `failed`, `expired`) |
| payment | `reservation.payments` sayacı (`{payment}`) | `payment.result` (`captured`, `declined`, `failed`, `refunded`), `payment.reason` (reddin nedeni; başka sonuçlarda `none`) |
| platform | `reservation.cache.requests` gözlemlenen sayaç, `reservation.cache.size` gözlemlenen gauge | `cache.name` (`error-messages`), `cache.result` (`hit`, `miss`); ADR-0027'nin ölçümü geri gelir |

Tutar, kimlik, tutan, bölüm öznitelik değil: sayaç "kaç" der, "hangisi" log ve izde (ADR-0060). `Meter` adı servisin
paketi (`com.reservation.inventory`); sınıf `OpenTelemetry` bean'ini alır, enstrümanı kurucuda bir kez kurar.

### 3. Yol: Collector ve LGTM

* `infra/otel/collector.yaml`: `metrics` pipeline'ı (`otlp` → `memory_limiter`, `batch` → `otlphttp/lgtm`); LGTM'in iç
  Collector'ı metrikleri Prometheus'un `/api/v1/otlp` alıcısına iletir (imajın yapılandırması).
* `infra/lgtm/prometheus.yaml`: imajın dosyasının üstüne (compose volume, Helm ConfigMap): OTLP alıcı ayarı korunur
  (`keep_identifying_resource_attributes`, `promote_resource_attributes`: `service.*`, `deployment.environment.name`,
  `k8s.*`), ad çevirisi varsayılan (`UnderscoreEscapingWithSuffixes`: `http.server.request.duration` →
  `http_server_request_duration_seconds_bucket`, `reservation.payments` → `reservation_payments_total`,
  `jvm.memory.used` → `jvm_memory_used_bytes`), `rule_files: /otel-lgtm/rules/*.yaml`, `out_of_order_time_window: 10m`.
  Scrape yok.
* `infra/lgtm/rules/reservation.yaml`: `InstanceSilent` (`time() - timestamp(target_info) > 60`), `ServiceAbsent`
  (`absent(target_info{service_name="…"})`, servis başına), `HighServerErrorRate` (5xx oranı %5, `http_server_request_duration_seconds_count`),
  `JobFailed` (`reservation_job_duration_seconds_count{job_outcome="failure"}` artıyor), `ConnectionPoolSaturated`
  (`db_client_connection_pending_requests > 0`, 2 dk). Alertmanager yok: durum Prometheus'ta ve Grafana'da `ALERTS`.
* Grafana panoları kod olarak, OTel adlarıyla: `servisler-red` (istek hızı, 5xx oranı, p50/p95/p99, exemplar noktaları),
  `jvm` (bellek havuzu, GC süresi, thread, CPU, sınıf), `veritabani` (sorgu süresi işlem başına, havuz durumu, bekleme),
  `is-metrikleri` (tutmalar, rezervasyonlar, ödemeler, işler, önbellek isabeti, log olayları). `hatalar` (ADR-0060) sürer.
* compose: LGTM 9090 yalnızca `127.0.0.1` (arayüz ve smoke). Helm: `lgtm-prometheus` ConfigMap'i (`--set-file
  otel.prometheusConfig`, `otel.prometheusRules`), serviste `prometheus` portu (smoke port-forward); Terraform kind iki
  dosyayı `file()` ile verir. CI `config` işinde `infra/lgtm/validate.sh` (`promtool check config` ve `check rules`,
  imajdaki Prometheus sürümüyle).
* Smoke: `count(count by (service_name) (target_info{service_namespace="reservation"})) == 5`, ödeme sayacı
  `reservation_payments_total{payment_result="captured"} > 0`, gateway'in `http_server_request_duration_seconds_count` serisi,
  etiket adlarında kimlik yok (`/api/v1/labels`).

### 4. Testler

| Test | Ne |
|---|---|
| `ReservationMetricsAutoConfigurationTest` | `OpenTelemetry` bean'inin `MeterProvider`'ı bizimki; ek `MetricReader` bean'i bağlanır; adres yokken okuyucu yok; `management.opentelemetry.enabled=false` |
| `MetricAttributesTest` | yasak anahtar sözlüğü (`booking.id`, `userId`, `uuid`, `email`, `card.number` düşer; `id`, `server.address`, `http.route` kalır) |
| `JobMetricsListenerTest`, `LogEventMetricsTest`, `CacheMetricsTest` | enstrüman adı, birim, öznitelikler, değer |
| `TracingDefaultsEnvironmentPostProcessorTest` | metrik adresi `OTEL_EXPORTER_OTLP_ENDPOINT`'ten ve `dev` varsayılanı |
| `AbstractMetricsIT` (her serviste `MetricsIT`) | bellekte okuyucu: `http.server.request.duration` `http.route` ile ve tavsiye kovalarıyla (5 ms…10 s), kovada exemplar (örnekleme 1.0); JVM metrikleri; veritabanı olan serviste `db.client.connection.count` ve `db.client.operation.duration`; hiçbir noktada yasak öznitelik anahtarı; kaynakta dört öznitelik; nokta sayısı loglanır (Doğrulama tablosu) |
| servis testleri (`QuantityHoldServiceTest`, `RangeHoldServiceTest`, `SlotHoldServiceTest`, `BookingServiceTest`, `PaymentServiceTest`) | iş sayaçlarının değeri ve öznitelikleri, `InMemoryMetricReader` ile |

### Sonuçlar

* İyi, çünkü üç sinyal tek yolda: aynı Collector, aynı adres, aynı Helm values; Kubernetes'te keşif ve ServiceAccount yok.
* İyi, çünkü adlar baştan sona bir: koddaki `http.server.request.duration`, Prometheus'taki
  `http_server_request_duration_seconds`, panodaki sorgu; çeviri kuralı tek ve belgelenmiş.
* İyi, çünkü exemplar OTLP'de doğal: kova satırı örneklenen izin kimliğini taşır, Grafana noktayı Tempo'ya bağlar.
* İyi, çünkü kardinalite ve kişisel veri iki ağda: `View` süzgeci kaynakta, `CardinalityLimitSelector` taşmada.
* Kötü, çünkü Prometheus `up` hedefi yok; servis kaybı metriğin yaşından türetilir (bir dakika gecikme) ve `absent()`
  kuralları servis adlarını bilir (yeni servis eklenince kural da eklenir).
* Kötü, çünkü servis başına bir arka plan iş parçacığı ve 15 saniyede bir OTLP isteği; Collector düşerse exporter yeniden
  dener, kümülatif toplam kaybolmaz, ara noktalar kaybolur.
* Kötü, çünkü yerel `/actuator/prometheus` yok; yerel bakış Prometheus arayüzü (`localhost:9090`) ve Grafana.

### Doğrulama

2026-12-20, compose'da imajlarla (step-06.5 Ölçüm; CI kabul commit'inde):

* `MetricsIT`: gateway 13 metrik / 40 nokta; dört serviste 22 metrik / 71 nokta (`db.query.text` süzülmeden 81). Platform
  388 birim, 111 entegrasyon; PIT 53/58.
* Prometheus: `target_info` beş servis; smoke sonrası 8 420 seri (servislerin OTLP serileri + Tempo'nun ürettikleri);
  gateway'in istek histogramı rota kalıbıyla (`/api/v1/bookings/**`; `RouterFunctionRouteFilter` olmadan `{}` idi).
* Gatling `SameSlotHoldSimulation` gateway üzerinden (1 058 istek, 30 s): rapor 500 ısınma + 500 yarış tutma, 50 seyirci okuma;
  Prometheus inventory `…/events/{eventId}/holds` 409 = 998, 201 = 2 (toplam 1 000), `…/events/{id}` 200 = 50; gateway
  `/api/v1/events/**` 409 = 998. Sayımlar birebir. Gecikme: Gatling istemcide p95 2,2 s / p99 2,24 s (eşik 1,5 s; eşikler
  inventory'ye doğrudan koşu için), gateway'in sunucu histogramı p95 0,45 s / p99 0,49 s, inventory'nin tutma span'i
  (Tempo span metrikleri) p95 0,35 s / p99 0,73 s: fark istek sunucu span'i açılmadan önceki bekleme (500 eşzamanlı bağlantı,
  gateway'in bağlantı kuyruğu), servis içi süre değil.
* Bulgu: inventory'nin tutma histogramı **yeni bir seriydi** ve 1 000 istek tek dışa aktarma aralığına (15 s) sığdı; ilk örnek
  998 ile doğdu, `increase()`/`rate()` sıfır verdi (`histogram_quantile` NaN). Prometheus yeni serinin başlangıcını bilmez;
  OTLP'nin `StartTimeUnixNano`'sunu kullanan `created-timestamp-zero-ingestion` bayrağı LGTM imajının Prometheus komutunda
  yok (yalnızca `exemplar-storage`). Üretimde seriler önceden vardır; yük testinde ısınma seriyi önceden açar (step-06.5 Kır
  ve gör 10).

## Seçeneklerin Artıları ve Eksileri

### OTLP ile itme, Collector üzerinden (seçilen)

[OTel SDK: PeriodicMetricReader](https://opentelemetry.io/docs/languages/java/sdk/#periodicmetricreader),
[Prometheus: OTLP receiver](https://prometheus.io/docs/guides/opentelemetry/),
[Prometheus: OTLP metric naming](https://prometheus.io/docs/practices/naming/#otlp-metric-naming)

* İyi, çünkü iz ve logla tek yol; Kubernetes'te scrape ayarı, ServiceAccount, pod açıklaması yok.
* İyi, çünkü exemplar ve kaynak öznitelikleri (`target_info`) OTLP'nin parçası.
* İyi, çünkü AWS'de aynı boru hattı (ADOT → AMP), kod ve Helm values değişmez.
* Kötü, çünkü `up` yok; Prometheus'un "hedef düştü" sezgisi kuralla kurulur.
* Kötü, çünkü itme aralığı servisin ayarı; Prometheus kendi aralığını dayatamaz.

### Scrape: Prometheus exporter'ı yönetim portunda

[opentelemetry-exporter-prometheus](https://github.com/open-telemetry/opentelemetry-java/tree/main/exporters/prometheus)

* İyi, çünkü Prometheus'un olağan modeli: `up`, hedef sayfası, scrape aralığı Prometheus'ta.
* İyi, çünkü yerelde `curl` ile bakılır.
* Kötü, çünkü exporter `-alpha`; Kubernetes'te keşif (ServiceAccount, Role, pod açıklaması) ve ayrı yönetim portu gerekir
  (taslak bunları yazmıştı); iz ve log OTLP'de, metrik scrape'te: iki yol.
* Kötü, çünkü AWS'de AMP için yine bir toplayıcı (ADOT scrape) gerekir.

### İkisi: itme ve `dev`'de yerel `PrometheusHttpServer`

* İyi, çünkü yerelde `curl` sürer.
* Kötü, çünkü iki okuyucu, iki ayar, alpha bağımlılık yalnızca bir kolaylık için; Prometheus arayüzü zaten yerelde.

### İş metrikleri bu adımda (seçilen)

* İyi, çünkü panolar ve step-06.6'nın APM karşılaştırması iş sayaçlarıyla anlamlı; taslaktaki noktalar belli.
* Kötü, çünkü adım büyür; üç serviste uygulama katmanı değişir.

### Yönetim portu ayrılmaz (seçilen)

* İyi, çünkü dışarı kapalı tutulacak bir metrik ucu yok; `health`/`info` gateway üzerinden zaten erişilemez (ADR-0045).
* Kötü, çünkü ileride ayrılırsa Helm probe'ları, compose healthcheck'leri ve testler o zaman değişir (step-06.7).

## Ek Bilgiler

* **Güncelleme (2026-12-20, [ADR-0063](0063-apm-grafana-yigini-servis-grafigi-profiller.md)):** `infra/lgtm/rules/reservation.yaml`'a
  iz tabanlı iki kural eklendi (`DependencyErrorRate`, `SlowDependency`; Tempo metrics-generator'ın servis grafiği serileri,
  kenar başına); servis grafiği ve span metrikleri Prometheus'a remote write ile gelir (`traces_*`), OTLP alıcısından değil.
* **Güncelleme (2026-12-22, bilinen hata, [#64](https://github.com/burakkaratas/train-ai/issues/64)):** Her enstrümana
  konan öznitelik süzgeci (`View.setAttributeFilter(MetricAttributes::isAllowedKey)`) OpenTelemetry enstrümantasyonunun
  öznitelik önerisini (advice) geçersiz kılıyor. HTTP sunucu süresi bu yüzden `url.path`, `user_agent.original` ve
  `network.peer.address` taşıyor, yoldaki kimlik her rezervasyonda yeni bir seri açıyor. step-10'un kind ölçümünde
  booking ve api-gateway 2000 serilik sınıra dayandı. Düzeltme #64'te.
* **Güncelleme (2026-12-24, [#64](https://github.com/burakkaratas/train-ai/issues/64), düzeltme):** Nedeni SDK'nın kendisi:
  bir enstrümana herhangi bir `View` eşleşince `ViewRegistry` (SDK 1.68) öneriyi hiç uygulamıyor, yalnızca hiçbir view
  eşleşmeyen enstrümanın varsayılan view'ına öneri süzgeci konuyor; süzgeci öneriyle birleştiren genel bir API yok.
  Seçilen (kullanıcı seçti): tek joker `View` kalır, yasak liste önerinin düşüreceği sınırsız anahtarlarla genişler
  (`MetricAttributes`: `url.path`, `url.full`, `url.query`, `user_agent.original`, `network.peer.address`, `client.port`;
  `network.peer.port` ve `db.query.text` zaten vardı). Seçilmeyenler: view'ı kaldırıp öneriye güvenmek (önerisi olmayan
  enstrüman ve platformun kendi sayaçları süzülmezdi, koruma yalnızca IT'de kalırdı), meter kapsamı başına view (öneri
  korunur ama kapsam listesi elle tutulur, yeni bir kütüphane süzgeçsiz gelirdi). Bedeli: HTTP istemci ve veritabanı
  metriklerinde `network.peer.address` (karşı ucun IP'si) de düşer; hedefin adı `server.address` kalır. Doğrulama:
  `AbstractMetricsIT.httpSeriesDoNotGrowWithThePathQueryOrUserAgent` (aynı yönlendirmeye üç farklı sorgu ve
  `User-Agent`: tek nokta; her serviste), `MetricAttributesTest` 6 yeni yasak anahtar; smoke'ta Prometheus etiket adları
  (`url_path`, `user_agent_original`...) ve booking'in HTTP sunucu serilerinin sayısı, yönlendirme × yöntem × durum ile
  sözleşmenin sınırlı anahtarlarına göre gruplanmış sayıya eşit. Kır ve gör: liste eski haline dönünce booking'in
  `MetricsIT`'i düştü (`Expected size: 1 but was: 4`: noktalar `network.peer.address`, `url.query`, `user_agent.original`
  ile ayrıştı). İlk CI koşusunda smoke düştü: etiket adı denetimi bütün Prometheus'a bakıyordu, LGTM imajının kendi
  Collector'ı dışa aktarım sayaçlarına (`otelcol_exporter_sent_*`) hedefin sabit yolunu `url_path` olarak yazıyor. Denetim
  servislerin serileriyle sınırlandı (`service_namespace="reservation"`); düzeltmesiz imajlarla koşan kind kümesinde aynı
  sorgu altı servisin serilerini buldu.
* **AWS'de:** Collector'ın yerine ADOT Collector, `otlphttp/lgtm` yerine `prometheusremotewrite` ile Amazon Managed
  Prometheus (SigV4), panolar Amazon Managed Grafana'ya aynı JSON ile; servis tarafı değişmez.
* Micrometer taslağı (`wip/step-06.5-metrics-draft`) bu ADR'den sonra silinir: panolar ve kurallar OTel adlarıyla
  yeniden yazıldı, kod yeniden yazıldı.
* [OpenTelemetry semantic conventions: HTTP metrics](https://opentelemetry.io/docs/specs/semconv/http/http-metrics/),
  [Database metrics](https://opentelemetry.io/docs/specs/semconv/database/database-metrics/),
  [JVM metrics](https://opentelemetry.io/docs/specs/semconv/runtime/jvm-metrics/),
  [OTel Java instrumentation: runtime-telemetry](https://github.com/open-telemetry/opentelemetry-java-instrumentation/tree/main/instrumentation/runtime-telemetry/runtime-telemetry/library),
  [hikaricp-3.0](https://github.com/open-telemetry/opentelemetry-java-instrumentation/tree/main/instrumentation/hikaricp-3.0/library),
  [Grafana otel-lgtm](https://github.com/grafana/docker-otel-lgtm)
* **Güncelleme (2026-12-24, [ADR-0090](0090-admin-panolari-grafana.md)):** Prometheus hâlâ kazıma yapmaz. Kazınarak alınabilen tek kaynak ClickHouse'un `/metrics`'i (9363): onu Collector'ın `prometheus/clickhouse` alıcısı kazır ve OTLP ile iter. Uçtaki ~3700 seriden panonun ve uyarıların kullandığı 24'ü tutulur.
