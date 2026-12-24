---
status: "accepted"
date: 2026-12-20
decision-makers: [proje ekibi]
---

# APM Grafana yığınıyla: Tempo'nun servis grafiği ve span metrikleri, Drilldown uygulamaları, Pyroscope ile sürekli profil; SigNoz kurulmaz

## Bağlam ve Problem

step-06.1, 06.2, 06.4 ve 06.5 üç sinyali (iz, log, metrik) OpenTelemetry ile tek Collector'dan Grafana LGTM'e getirdi. Elde
pano ve iz arama var; APM denen şey eksik: **servis haritası** (kim kimi çağırıyor, hangi kenar yavaş ya da hatalı), **uç nokta
başına RED** izlerden (metrik yalnızca servis başına), yavaş bir istekten **ize, loga, metriğe ve profile** geçiş, bunların
üstünde **uyarı**. Sonraki JVM adımları (06.7 kaynaklar, 06.9 GC, 06.10 açılış) gözlemlerini bu araçla yapacak.

Issue (#53) iki adayı aynı veriyle, ölçerek karşılaştırmayı öngörüyordu: Grafana yığını ve SigNoz. Tarama (2026-12-20) iki şeyi
gösterdi: (1) LGTM imajı Tempo'nun metrics-generator'ını zaten açık getiriyor (`service-graphs`, `span-metrics`, Prometheus'a
remote write, exemplar'lı); yerel Prometheus'ta `traces_service_graph_request_total` ve `traces_spanmetrics_*` serileri vardı,
Tempo veri kaynağının `serviceMap`'i Prometheus'a bağlıydı, Grafana 13.4'te Traces/Metrics/Logs Drilldown ve Pyroscope
uygulamaları kuruluydu. (2) SigNoz ADR-0059'da loglar için elenmişti (SSO tescilli `ee/` dizininde); ClickHouse zorunlu,
eski compose dosyaları kaldırılmış, kurulum Foundry/Helm ile.

Karar: SigNoz kurulsun mu, yoksa Grafana yığınının ücretsiz parçaları APM ihtiyacını karşılıyor mu? Karşılıyorsa hangi parçalar
ve profil (dördüncü sinyal) bu adımda mı?

## Karar Etkenleri

* **Aynı veri, aynı yol:** servisler değişmez; Collector'ın çıkışı ve LGTM'in ayarı.
* **Ücretsiz ve kendi kurulumunda:** Grafana Cloud'a özgü ürünler (Application Observability) sayılmaz.
* **Kod olarak:** pano, veri kaynağı, Tempo ayarı, uyarı kuralı depoda; compose, Helm ve Terraform aynı dosyaları kullanır.
* **Ajan yok** (ADR-0061): bytecode ajanı, `-javaagent`, imaja ek dosya yok.
* **Kaynak bütçesi:** kind'daki LGTM 1.5 GiB sınırında; ikinci bir depo (ClickHouse) bütçeyi ikiye katlar.
* **Lisans:** AGPL (Grafana, Loki, Tempo, Pyroscope) ve Apache 2.0 kullanılır; açık çekirdekte kapalı kapıya (SSO) dikkat.

## Değerlendirilen Seçenekler

1. **Grafana yığını, SigNoz masa başı** (seçilen): Tempo servis grafiği ve span metrikleri, Drilldown uygulamaları, Pyroscope.
2. **İkisini compose'da ölçmek:** Collector fan-out ile SigNoz'a da gönderip aynı Gatling koşusunu iki araçta izlemek.
3. **İkisini compose ve kind'da ölçmek:** issue'nun tam kapsamı; SigNoz Helm ile kind'a.
4. **Profil için seçenekler:** Pyroscope Java SDK'sı programatik (seçilen), `-javaagent` (ADR-0061'e aykırı), OBI/eBPF (imajda
   var; Linux çekirdeği ve `--privileged` ister, Kubernetes'te DaemonSet), OpenTelemetry profil sinyali (geliştirme aşamasında).

## Karar

Seçilen: **Grafana yığını; SigNoz masa başında karşılaştırılır, kurulmaz. Servis haritası ve span metrikleri Tempo'nun
metrics-generator'ından, iz tabanlı uyarılar Prometheus kurallarına, sürekli profil Pyroscope Java SDK'sıyla (ajan yok).**

### 1. Servis grafiği ve span metrikleri (Tempo metrics-generator)

İmaj metrics-generator'ı açık getiriyordu: servis grafiği ve span metrikleri Prometheus'ta zaten vardı, altyapı düğümleri
(PostgreSQL, Redis) de. Tempo sunucu span'i olmayan istemci span'i için düğümün adını `peer_attributes` listesinden okur;
imajın Tempo'sunda bu liste kararlı sözleşme adlarını (`db.system.name`, `server.address`; ADR-0061) zaten kapsıyor ve sanal
kenar etiketi (`connection_type="virtual_node"`: kullanıcı → gateway, servis → veritabanı) açık. Taslak iki satırlık bir
`tempo-config.yaml` override'ı yazmıştı; compose'da imajın dosyasıyla yan yana denenince kenar kümesi aynı çıktı ve override
kaldırıldı: Tempo'nun yapılandırması imajın kendisidir, LGTM'de üstüne yazılan dosyalar Loki, Prometheus (kurallarla) ve
Grafana veri kaynaklarıdır (step-06.6 Kır ve gör 3).

Üretilen seriler (Prometheus'ta, remote write ile): `traces_service_graph_request_total`, `_failed_total`,
`_server_seconds_*`, `_client_seconds_*` (`client`, `server`); `traces_spanmetrics_calls_total`, `_latency_*` (`service`,
`span_name`, `span_kind`, `status_code`). Kurallar `promtool check rules` ile CI'da (`infra/lgtm/validate.sh`).

### 2. Panolar, veri kaynakları, Drilldown

* `servis-haritasi` panosu: Tempo veri kaynağının `serviceMap` sorgusuyla node graph; kenar tablosu (istek/s, hata oranı, p99);
  uç nokta başına RED span metriklerinden (sunucu span'leri); altyapı çağrılarının p99'u (sanal kenarlar); iz tabanlı uyarılar.
  Pano bağlantıları Traces Drilldown'a (`grafana-exploretraces-app`: RED izlerden, TraceQL yazmadan) ve Pyroscope'a.
* `infra/lgtm/grafana-datasources.yaml` imajın veri kaynakları dosyasının üstüne: Tempo'ya `tracesToProfiles` (Pyroscope,
  `process_cpu`, `service.name` → `service_name`); `exemplarTraceIdDestinations` ve `tracesToLogsV2` imajdan sürer. Böylece
  zincir tam: pano → exemplar → iz → span → o anın profili / log satırı.
* "Application Observability" Grafana Cloud ürünü; kendi kurulumda karşılığı bu üçlü (servis grafiği + span metrikleri +
  Drilldown).

### 3. İz tabanlı uyarılar (`infra/lgtm/rules/reservation.yaml`)

| Kural | İfade | Neden |
|---|---|---|
| `DependencyErrorRate` | `rate(traces_service_graph_request_failed_total{connection_type!="virtual_node"}[5m]) / rate(…request_total…) > 0.05`, kenar başına, 5 dk | HTTP metriği servis başına; kenar çağıranı da söyler |
| `SlowDependency` | `histogram_quantile(0.99, …request_server_seconds_bucket…) > 1`, kenar başına, 5 dk | yavaşlayan bağımlılık (kır ve gör: inventory'ye gecikme) |

### 4. Sürekli profil: Pyroscope Java SDK'sı, programatik

| Parça | Ne |
|---|---|
| `ReservationProfilingAutoConfiguration` (platform) | adres verilmişse (`pyroscope.server.address`; ortamda `PYROSCOPE_SERVER_ADDRESS`, Pyroscope'un kendi adı) `PyroscopeAgent.start(Config)`; adres yoksa hiçbir şey kurulmaz (yerel, test) |
| `PyroscopeProfiler` | `Config`: uygulama adı `service.name`, etiketler `service_namespace`, `deployment_environment_name`, `service_instance_id` (OpenTelemetry kaynağından); JFR biçimi; `itimer` CPU, tahsis 512 KiB, kilit 10 ms; 15 s yükleme; SDK logu SLF4J'ye |
| `PyroscopeOtelSpanProcessor` bean'i (`io.pyroscope:otel`) | kök span'in profil örnekleri span kimliği ve adıyla etiketlenir; platform her `SpanProcessor` bean'ini sağlayıcıya ekler (ADR-0061) |
| Platform denetimi | gömülü async-profiler Linux x64/arm64 ve macOS'ta; Windows'ta bean'ler kurulmaz, bir uyarı loglanır; konteyner imajları Linux |
| Yerel erişim | async-profiler yerel kütüphanesini `System::load` ile yükler; JEP 472 (JDK 24+) bunu uyarıyla karşılar, ilerde hata: imajın ve `bootRun`'ın JVM seçeneklerine `--enable-native-access=ALL-UNNAMED` (build-logic) |
| Adres | compose.apps `PYROSCOPE_SERVER_ADDRESS=http://lgtm:4040` (gateway'in kendi `environment` bloğunda da: blok ortak `x-service`'i bütünüyle ezer); Helm `global.profiling.serverAddress` (dev ve test `http://lgtm:4040`, prod boş); LGTM servisinde `pyroscope` portu |

`-javaagent` yok: SDK bir kütüphane çağrısıyla başlar, bytecode'a dokunmaz; ADR-0061'in gerekçeleri (Leyden, native image)
etkilenmez (native image'da async-profiler ayrı konu, step-06.11). Profiller Collector'dan geçmeyen tek sinyal: OpenTelemetry
profil sinyali geliştirme aşamasında (Collector'da feature gate), Pyroscope'un OTLP biçimi deneysel ve uygulama adını
taşımıyor; kararlı olunca yol Collector'a alınır.

### 5. SigNoz: masa başı karşılaştırma

| Ölçüt | Grafana yığını (LGTM) | SigNoz v0.149.0 (2026-11) |
|---|---|---|
| Lisans | AGPL-3.0 (Grafana, Loki, Tempo, Pyroscope); hepsi kullanılır | MIT çekirdek + tescilli `ee/` (SSO orada; ADR-0059'daki eleme) |
| Depo | Prometheus, Tempo, Loki, Pyroscope; kind'da 1.5 GiB tek pod | ClickHouse zorunlu; topluluk kaynaklarına göre en az 4 GB RAM |
| OpenTelemetry | Collector → OTLP; servis grafiği izlerden (Tempo) | doğal OTLP; servis haritası, APM görünümleri hazır |
| Kurulum | var olan imaj, iki dosya | eski compose dosyaları kaldırıldı (v0.130+); Foundry (`foundryctl`) ya da Helm |
| Profil | Pyroscope (imajda) | yok |
| Bedel | panoyu ve kuralı kendin yazarsın | ikinci yığın, ikinci kimlik doğrulama, fan-out |

Yeniden değerlendirme kapısı: Grafana'nın servis haritası ya da Drilldown'ı ihtiyacı karşılamazsa SigNoz tek bir compose
denemesiyle (Collector fan-out) ölçülür; o gün bu ADR'ye güncelleme notu düşülür.

### 6. Doğrulama yolu

* `infra/lgtm/validate.sh`: `promtool check rules` (7 kural).
* Smoke: ödemenin izinden `traces_service_graph_request_total{client="api-gateway", server="booking-service"} > 0`;
  Pyroscope'ta `payment-service` profili (okuma API'si zaman aralığı ister: `POST /querier.v1.QuerierService/LabelValues`,
  `{"name","start","end"}` milisaniye); CI kind'da 4040 port-forward.
* Platform testleri: `PyroscopeProfilerTest` (yapılandırma kaynaktan, platform desteği), `ReservationProfilingAutoConfigurationTest`
  (adres yoksa hiçbir bean; adres varsa platforma göre profil ya da uyarı).
* Gatling altında Grafana (servis haritası, span metrikleri) ile rapor karşılaştırması (Doğrulama tablosu).

### Sonuçlar

* İyi, çünkü yeni araç yok: iki yapılandırma dosyası, bir pano, iki kural, bir auto-configuration.
* İyi, çünkü APM zinciri tam ve kod olarak: pano → exemplar → iz → span → profil / log.
* İyi, çünkü servis haritası altyapıyı da gösterir (PostgreSQL, Redis, Keycloak) ve kenar başına uyarı var.
* Kötü, çünkü servis grafiği ve span metrikleri **örneklenen** izlerden türer: `prod`'da örnekleme 0.1 ise hızlar 1/10
  görünür (oranlar ve p99 doğru kalır); kesin sayım HTTP metriğinden (ADR-0062).
* Kötü, çünkü profiller Collector'dan geçmez (ikinci adres, Helm'de ikinci değişken); OpenTelemetry profil sinyali kararlı
  olunca düzelir.
* Kötü, çünkü async-profiler her platformda yok: Windows geliştirme makinesinde profil alınmaz, imaj ve kind'da alınır.
* Kötü, çünkü profil sürekli çalışır: CPU payı (yüzde 1-3 beklenir) ve 15 saniyede bir yükleme; 06.7'nin kaynak ölçümünde
  görünür, gerekirse `prod`'da adres boş bırakılır.

### Doğrulama

2026-12-20, compose'da imajlarla (CI kabul commit'inde):

* Platform: 388 birim, 111 entegrasyon, PIT 53/58 (`PyroscopeProfilerTest`, `ReservationProfilingAutoConfigurationTest`).
* Servis grafiği (smoke trafiği): 9 kenar: `user → api-gateway` (`virtual_node`), `api-gateway → inventory-service`,
  `api-gateway → booking-service`, `booking-service → inventory-service`, `booking-service → payment-service`,
  `booking-service → postgres`, `booking-service → redis`, `inventory-service → postgres`, `inventory-service → redis`,
  `payment-service → postgres` (`database`). Aynı dokuz kenar imajın varsayılan Tempo yapılandırmasıyla da üretildi; override
  kaldırıldı (step-06.6 Kır ve gör 3). Span metrikleri dört serviste (`notification-service` HTTP sunucu span'i üretmez).
* Pyroscope: `service_name` değerleri beş servis + `pyroscope`; gateway ancak compose bloğuna adres yazılınca geldi (Kır ve
  gör 5). JDK'nın yerel erişim uyarısı `--enable-native-access=ALL-UNNAMED` ile kesildi (Kır ve gör 6).
* Gatling `SameSlotHoldSimulation` (gateway üzerinden, 1 058 istek): Tempo span metrikleri inventory `POST
  …/events/{eventId}/holds` = 1 000, `GET …/events/{id}` = 50; HTTP histogramının sayımı ve Gatling raporu aynı. Span
  p95 0,35 s / p99 0,73 s; Gatling istemcide p95 2,2 s: fark sunucu span'i açılmadan önceki kuyruk (ADR-0062 Doğrulama).
  Servis haritası panosunda kenar tablosu ve uç nokta RED aynı koşuyu gösterdi.
* Smoke (compose): iz, log, metrik, servis grafiği kenarı ve profil bölümleri geçti.

## Seçeneklerin Artıları ve Eksileri

### Grafana yığını, SigNoz masa başı (seçilen)

* İyi, çünkü metrics-generator zaten açıktı; eksik olan pano, veri kaynağı geçişi, kurallar ve profil SDK'sıydı.
* İyi, çünkü tek giriş (Keycloak, ADR-0059), tek yetki modeli, tek pano dili.
* Kötü, çünkü "ölçerek seçim" tek araçla yapılır; SigNoz'un görünümleri denenmeden elenir (kaynaklar ve ADR-0059 bulgusuyla).

### İkisini compose'da ölçmek

* İyi, çünkü aynı Gatling koşusunu iki arayüzde görmek öğreticidir.
* Kötü, çünkü ClickHouse + SigNoz bileşenleri yerelde 4 GB'ın üstüne çıkar; fan-out Collector'a ikinci exporter; SSO'suz.

### İkisini compose ve kind'da ölçmek

* İyi, çünkü kaynak tüketimi gerçek ortamda ölçülür.
* Kötü, çünkü kind'ın bellek bütçesi (iki işçi düğümü) SigNoz Helm chart'ını zorlar; bir günden fazla iş, kazanım belirsiz.

### Profil: `-javaagent` ile Pyroscope

* İyi, çünkü sıfır kod.
* Kötü, çünkü ADR-0061'in "ajan yok" kararına aykırı; imaja jar, komut satırına bayrak; Leyden/AOT ile çakışma riski.

### Profil: OBI (eBPF, imajda)

* İyi, çünkü uygulama içinde hiçbir şey yok; dil bağımsız.
* Kötü, çünkü Linux çekirdeği 5.8+ ve BTF, `--privileged` ve `--pid=host`; Docker Desktop (Windows) ve kind'da ayrı DaemonSet;
  Java yığın izleri JIT sembolleri olmadan zayıf.

## Ek Bilgiler

* **AWS'de:** Tempo'nun metrics-generator'ı yerine ADOT Collector'da `servicegraph` ve `spanmetrics` connector'ları, seriler
  Amazon Managed Prometheus'a; panolar Amazon Managed Grafana'ya aynı JSON ile; profil için Grafana Cloud Profiles ya da
  kendi Pyroscope'u (EKS); servis tarafı değişmez (adres değişir).
* İlgili: ADR-0056 ve ADR-0061 (izler), ADR-0059 (LGTM, Keycloak girişi, SigNoz elemesi), ADR-0062 (metrikler, exemplar,
  kurallar), ADR-0027 (önbellek ölçümü).
* Kaynaklar:
  * [Tempo: service graphs](https://grafana.com/docs/tempo/latest/metrics-generator/service_graphs/),
    [span metrics](https://grafana.com/docs/tempo/latest/metrics-generator/span_metrics/),
    [grafana/otel-lgtm](https://github.com/grafana/docker-otel-lgtm)
  * [Grafana Traces Drilldown](https://grafana.com/docs/grafana/latest/explore/simplified-exploration/traces/),
    [Tempo data source: trace to profiles](https://grafana.com/docs/grafana/latest/datasources/tempo/configure-tempo-data-source/),
    [Application Observability (Grafana Cloud)](https://grafana.com/docs/grafana-cloud/monitor-applications/application-observability/)
  * [Pyroscope Java SDK](https://grafana.com/docs/pyroscope/latest/configure-client/language-sdks/java/),
    [pyroscope-java releases](https://github.com/grafana/pyroscope-java/releases),
    [Java span profiles](https://grafana.com/docs/pyroscope/latest/configure-client/trace-span-profiles/java-span-profiles/)
  * [SigNoz](https://github.com/SigNoz/signoz), [SigNoz self-host](https://signoz.io/docs/install/self-host/),
    [SigNoz Kubernetes](https://signoz.io/docs/install/kubernetes/)
* **Güncelleme (2026-12-24, [ADR-0090](0090-admin-panolari-grafana.md)):** `grafana-datasources.yaml`'a ClickHouse veri kaynağı (`uid: clickhouse`, `grafana_ro`) girdi; eklentisi `GF_PLUGINS_PREINSTALL_SYNC` ile kurulur. Kind'da veri kaynakları ConfigMap'ine pano sağlayıcısı da girdi, panolar `lgtm-grafana-dashboards`'ta.
