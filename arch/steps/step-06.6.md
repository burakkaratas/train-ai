# step-06.6: Ücretsiz APM: Grafana yığını (servis haritası, span metrikleri, uyarılar, profiller)

Karar: [ADR-0063](../adr/0063-apm-grafana-yigini-servis-grafigi-profiller.md) · Üstüne kurulduğu: [ADR-0061](../adr/0061-opentelemetry-sdk-micrometer-kaldirma.md)
(izler), [ADR-0062](../adr/0062-metrikler-opentelemetry-otlp-prometheus.md) (metrikler, kurallar, exemplar) · İlgili:
[ADR-0059](../adr/0059-log-tasima-stdout-collector-loki.md) (LGTM, SigNoz elemesi) · Issue: #53

## Bu adımda ne yaptık?

Issue iki adayı ölçerek karşılaştırmayı öngörüyordu. Tarama farklı bir resim verdi: LGTM imajı Tempo'nun metrics-generator'ını
açık getiriyor, servis grafiği ve span metrikleri Prometheus'ta zaten vardı; Grafana 13.4'te Traces Drilldown ve Pyroscope
kurulu. SigNoz ADR-0059'da elenmişti (SSO tescilli `ee/`'de), ClickHouse ister. Karar: yalnızca Grafana yığını; SigNoz masa
başında karşılaştırıldı, kurulmadı.

* **Servis haritası imajın Tempo'suyla.** Tempo, sunucu span'i olmayan istemci span'lerinin (PostgreSQL, Redis) düğüm adını
  `peer_attributes`'tan okur; imajın Tempo'su kararlı sözleşme adlarını (`db.system.name`, `server.address`; ADR-0061) zaten
  arıyor, sanal kenar etiketi açık. Taslaktaki iki satırlık `tempo-config.yaml` override'ı imajın dosyasıyla yan yana denendi:
  kenar kümesi aynı, override kaldırıldı (Kır ve gör 3). LGTM'de üstüne yazdığımız dosyalar Loki, Prometheus (kurallarla) ve
  Grafana veri kaynakları.
* **Pano ve veri kaynakları kod olarak.** `servis-haritasi` panosu (Tempo `serviceMap` node graph; kenar tablosu istek/s,
  hata oranı, p99; uç nokta başına RED span metriklerinden; altyapı çağrılarının p99'u; iz tabanlı uyarılar; Traces Drilldown
  ve Pyroscope bağlantıları). `infra/lgtm/grafana-datasources.yaml` imajın veri kaynaklarının üstüne, Tempo'ya
  `tracesToProfiles`: zincir pano → exemplar → iz → span → profil / log.
* **İz tabanlı uyarılar:** `DependencyErrorRate` (kenar başına hata oranı %5) ve `SlowDependency` (kenar başına p99 1 s), sanal
  kenarlar dışarıda.
* **Sürekli profil, ajan yok.** `ReservationProfilingAutoConfiguration`: `PYROSCOPE_SERVER_ADDRESS` verilmişse Pyroscope Java
  SDK'sı `PyroscopeAgent.start` ile başlar (JFR; `itimer` CPU, tahsis 512 KiB, kilit 10 ms; 15 s yükleme), uygulama adı ve
  etiketler OpenTelemetry kaynağından; `PyroscopeOtelSpanProcessor` kök span'in örneklerini span kimliğiyle etiketler.
  async-profiler Linux/macOS'ta: Windows'ta uyarı, profil yok; yerel kütüphane yüklemesi için JVM'e
  `--enable-native-access=ALL-UNNAMED` (JEP 472; imaj ve `bootRun`). Adres compose.apps'te (gateway'in kendi bloğunda da,
  Kır ve gör 5) ve Helm `global.profiling.serverAddress` (dev, test); LGTM'de `pyroscope` portu 4040. Profil Collector'dan
  geçmeyen tek sinyal (OTel profil sinyali kararlı olunca).
* **Smoke:** servis grafiğinde `api-gateway → booking-service` kenarı; Pyroscope'ta `payment-service` profili; CI kind'da
  4040 port-forward.

```text
infra/lgtm/grafana-datasources.yaml                            Tempo -> Pyroscope (tracesToProfiles), imajın geri kalanı
infra/lgtm/grafana/dashboards/servis-haritasi.json             servis haritası, kenarlar, uç nokta RED, altyapı p99
infra/lgtm/rules/reservation.yaml                              DependencyErrorRate, SlowDependency
infra/compose.yaml, compose.apps.yaml                          mount'lar, 4040, PYROSCOPE_SERVER_ADDRESS
infra/helm/reservation-infra (otel.yaml, values, Chart)        lgtm-grafana-datasources ConfigMap, pyroscope portu
infra/build-logic (container-image, spring-boot-service)       --enable-native-access=ALL-UNNAMED (async-profiler, JEP 472)
infra/helm/reservation-lib/_configmap.tpl, reservation/values* global.profiling.serverAddress -> PYROSCOPE_SERVER_ADDRESS
infra/terraform/kind/releases.tf, tests/plan.tftest.hcl        grafanaDatasources
infra/smoke/smoke.sh, .github/workflows/ci.yml                 servis grafiği kenarı, Pyroscope profili, port-forward
infra/gradle/libs.versions.toml                                pyroscope 2.10.0, pyroscope-otel 2.2.0
platform-starter/.../profiling/ReservationProfilingAutoConfiguration, PyroscopeProfiler   SDK yaşam döngüsü, span işlemcisi
platform-starter/src/test/.../profiling/*Test                  yapılandırma kaynaktan, platform desteği, bean koşulları
```

## Öğrenilecekler

### Servis grafiği izlerden türer

Tempo'nun metrics-generator'ı her izde istemci span'i ile karşısındaki sunucu span'ini eşler ve kenar üretir
(`client`, `server`); eşleşmeyen istemci span'i sanal düğüme gider (kullanıcı → gateway'de "user", servis → veritabanında
`peer_attributes`'tan okunan ad). Üç sonuç:

* Kenar sayıları **örneklenen** izlerden: `prod`'da örnekleme 0.1 ise istek/s 1/10 görünür; oran ve p99 doğru kalır. Kesin
  sayım HTTP metriğinden (ADR-0062).
* Kenar çağıranı söyler: HTTP metriği `booking-service`'in 5xx oranını verir, servis grafiği `api-gateway → booking-service`
  kenarının. `DependencyErrorRate` bu yüzden iz tabanlı.
* Sözleşme adları metrics-generator'a da girer: `peer_attributes` listesi span'in yazdığı adı (`db.system.name`) içermeseydi
  veritabanı düğümü haritada olmazdı; eksik düğüm yanlış kenar değil, eşleşmeyen addır.

### Span metrikleri ile HTTP metrikleri aynı şey değil

| | `http.server.request.duration` (SDK, ADR-0062) | `traces_spanmetrics_latency` (Tempo) |
|---|---|---|
| Kaynak | her istek, SDK'da ölçülür | yalnızca örneklenen izlerin span'leri |
| Boyut | `http.route`, metot, durum kodu | `span_name` (kalıp), `span_kind`, `status_code` (OTel durumu: 5xx ERROR, 4xx UNSET) |
| Kapsam | HTTP sunucu | her span türü: Quartz işi, veritabanı sorgusu, istemci çağrısı |
| Exemplar | var | var (remote write `send_exemplars`) |

İkisi birbirini tamamlar: panoda hız ve hata oranı HTTP metriğinden, "hangi span yavaş" span metriğinden.

### Profil dördüncü sinyal, ama yolu farklı

OpenTelemetry'nin profil sinyali geliştirme aşamasında: Collector'da feature gate, Pyroscope'un OTLP biçimi deneysel ve
uygulama adını taşımıyor. Bu yüzden Pyroscope SDK'sı doğrudan Pyroscope'a iter; ikinci adres (`PYROSCOPE_SERVER_ADDRESS`),
Helm'de ikinci değişken. Kararlı olunca yol Collector'a alınır ve değişken kalkar.

"Ajan yok" kararı sürer: `PyroscopeAgent.start(Config)` bir kütüphane çağrısı, bytecode'a dokunmaz; `-javaagent` ve
`premain` kullanılmaz. Gömülü async-profiler JVM'e `AsyncGetCallTrace` ile bağlanır; Linux x64/arm64 ve macOS'ta var,
Windows'ta yok. Platform bunu kontrol eder: Windows'ta bean kurulmaz, bir uyarı loglanır.

### İzden profile: span işlemcisi

`PyroscopeOtelSpanProcessor` kök span başlarken profil örneklerine span kimliğini ve adını etiket olarak ekler, bitince
kaldırır. Grafana'da Tempo veri kaynağının `tracesToProfiles` ayarı span'in zaman aralığını ve `service_name`'i Pyroscope
sorgusuna çevirir: yavaş bir istekten o anın alev grafiğine. Platform her `SpanProcessor` bean'ini sağlayıcıya eklediği için
(ADR-0061) ek bağlama gerekmedi.

### Java özellikleri

* `switch` ifadesi enum üstünde kapsayıcı (`case DEBUG -> …`, `default` yok): SDK yeni seviye eklerse derleme uyarır.
* `Condition` arayüzü ile platform denetimi: `@Conditional(SupportedPlatform.class)` bean kurulumunu işletim sistemine bağlar.

## Kendin dene

```bash
# 1. Altyapı (LGTM yeni mount'larla) ve servisler konteynerde (profil için Linux gerekir; compose.apps imajları kullanır):
./gradlew bootBuildImage            # her serviste, ya da CI'ın imaj artifact'leri
docker compose -f infra/compose.yaml -f infra/compose.apps.yaml up -d --wait
bash infra/lgtm/validate.sh         # promtool: yapılandırma ve 7 kural

# 2. Trafik (smoke ödeme akışını yürütür) ve servis haritası:
infra/smoke/smoke.sh
#    Grafana http://localhost:3000 → Dashboards → "Reservation: servis haritası (APM)": user → api-gateway → booking-service →
#    inventory-service / payment-service → notification-service; postgresql, redis, keycloak sanal düğümler.
curl -s 'localhost:9090/api/v1/query?query=traces_service_graph_request_total' | jq '.data.result[].metric | [.client, .server]'

# 3. Uç nokta RED izlerden: Explore → Traces (Traces Drilldown) → RED metrics; ya da panodaki "Uç nokta başına p99".

# 4. Profil: Explore → Pyroscope → payment-service, process_cpu; ya da Tempo'da bir span → "Profiles for this span".
curl -s -X POST -H 'Content-Type: application/json' -d "{\"name\":\"service_name\",\"start\":$(( ($(date +%s)-3600)*1000 )),\"end\":$(( $(date +%s)*1000 ))}" \\
  localhost:4040/querier.v1.QuerierService/LabelValues     # okuma API'si zaman aralığı ister

# 5. Uyarı: http://localhost:9090/alerts → DependencyErrorRate, SlowDependency (kır ve gör ile tetiklenir).
```

## Ölçüm

| Proje | Birim | Entegrasyon | PIT | Not |
|---|---|---|---|---|
| platform-starter | 388 | 111 | %100 satır, 53/58 mutasyon | yeni: `PyroscopeProfilerTest` (4 + parametrik), `ReservationProfilingAutoConfigurationTest` (2); build step-06.5 ile ortak (sayılar orada) |
| servisler | - | - | - | kod değişmedi; servis grafiği ve profil smoke ile (compose ve kind) |

## Kır ve gör

Her deney gerçekten çalıştırıldı:

1. **Kullanımdan kalkmış kurucu ve `-Werror`:** `new PyroscopeOtelSpanProcessor(configuration)` 2.2.0'da deprecated; derleme
   uyarısı Error Prone'un `-Werror`'ıyla hata oldu. Bytecode gösterdi: parametresiz kurucu zaten `rootSpanOnly=true`,
   `addSpanName=true` ile kuruyor; yapılandırma nesnesi gereksizdi.
2. **SDK logunu SLF4J'ye taşırken iki Error Prone denetimi:** `Slf4jFormatShouldBeConst` (biçim sabiti değişken olamaz:
   `warn(line)` → `warn("{}", line)`) ve `AnnotateFormatMethod` (`String.format(message, arguments)` çiftini ileten metot
   `@FormatMethod` ister). `error_prone_annotations` platforma `compileOnly` girdi; niyet derleyiciye söylendi, denetim kapatılmadı.
   Üçüncü tur: `warn("{}", line)` da düştü (`Slf4jSignOnlyFormat`: biçimde yer tutucudan başka metin olmalı); satır
   `pyroscope: {}` önekini aldı, Loki'de SDK satırları böylece ayırt edilir.
3. **Tempo override'ı gereksiz çıktı:** taslak, altyapı düğümleri için `peer_attributes: [peer.service, db.system.name,
   server.address]` ve `enable_virtual_node_label: true` yazan bir `tempo-config.yaml` bağlıyordu. Deney: LGTM imajın kendi
   dosyasıyla yeniden açıldı, smoke trafiği verildi, `count by (client, server, connection_type) (traces_service_graph_request_total)`
   iki kurulumda aynı dokuz kenarı verdi (`user → api-gateway` `virtual_node`; `booking-service → postgres`, `inventory-service →
   redis` `database`...). Dosya, compose mount'u, Helm ConfigMap'i, Terraform değeri ve `tempo -config.verify` kaldırıldı: imajın
   Tempo'su kararlı adları zaten arıyor. Ders: "varsayılan yetmez" varsayımı ölçülmeden koda girmişti.
4. **Pyroscope'un okuma API'si zaman aralığı ister:** `GET /pyroscope/label-values?label=service_name` `missing time range in
   the query` döndü (`from`/`until` sorgu parametreleri de kabul edilmedi); Connect uç noktası
   `POST /querier.v1.QuerierService/LabelValues` `{"name","start","end"}` (milisaniye) ile çalıştı. Smoke ve "Kendin dene" ona
   geçti; yanıtta `pyroscope`'un kendi profili de var.
5. **Gateway profil göndermiyordu:** Pyroscope'un servis listesinde dört servis vardı, `api-gateway` yoktu; konteynerin
   ortamında `PYROSCOPE_SERVER_ADDRESS` yoktu. compose.apps'te gateway'in `environment` bloğu ortak `x-service`'inkini
   **bütünüyle** ezer (YAML merge anahtarı derin birleştirmez; `OTEL_EXPORTER_OTLP_ENDPOINT` da bu yüzden orada yineleniyordu).
   Adres gateway'e de yazıldı; Helm'de sorun yok, `_configmap.tpl` her servise aynı değişkeni basar.
6. **JDK'nın yerel erişim uyarısı:** konteyner logunda `WARNING: java.lang.System::load has been called by
   io.pyroscope.vendor.one.profiler.AsyncProfiler in an unnamed module` (JEP 472: ilerde hata). İmajın ve `bootRun`'ın JVM
   seçeneklerine `--enable-native-access=ALL-UNNAMED` eklendi; uyarı kesildi.
7. **İstemcinin gördüğü ile sunucu span'i aynı süre değil:** Gatling 500 eşzamanlı tutma isteğinde istemcide p95 2,2 s ölçtü;
   Tempo'nun span metriği inventory'nin tutma span'ine p95 0,35 s, gateway'in sunucu histogramı 0,45 s dedi. Üçü de doğru:
   span istek Tomcat'e alınınca başlar, bağlantı kuyruğunda geçen süre hiçbir sunucu metriğinde yok. RED panosu "servis
   yavaş" demezken kullanıcı bekleyebilir; kuyruk için istemci tarafı ölçüm (gateway'in istemci histogramı, Gatling) gerekir.
8. **Yerelde geçen, CI'da düşen chart denetimi:** `helm template` yerelde Chart.yaml'daki kurulum komutuyla koşuldu ve geçti;
   CI'ın `infra/k8s/check-charts.sh`'ı kendi `--set-file` listesini taşır ve step-06.5/06.6'nın üç zorunlu dosyasını
   (`otel.prometheusConfig`, `otel.prometheusRules`, `otel.grafanaDatasources`) bilmiyordu: "otel.prometheusConfig gerekli".
   İki liste tek yerden gelmediği için ayrıştı; liste betikte tamamlandı, Chart.yaml'daki komutla aynı. Aynı koşuda api-gateway
   işi Maven Central'dan 429 (Too Many Requests) aldı: geçici, yeniden koşuldu.
