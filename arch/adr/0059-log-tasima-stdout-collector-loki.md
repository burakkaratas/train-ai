---
status: "accepted"
date: 2026-12-20
decision-makers: [proje ekibi]
---

# Loglar stdout'ta kalır; Docker'ın log dosyasını OpenTelemetry Collector okur, ayrıştırır, maskeler ve OTLP ile Loki'ye gönderir; etiket üç, Grafana'ya Keycloak ile giriş

## Bağlam ve Problem

ADR-0018'den beri her servis stdout'a ECS JSON yazıyor: satırda `service.name`, `log.level`, `trace.id`, `span.id`,
`user.id`, `errorCode` ve `error.*` var. Ama satırlar konteynerin logunda kalıyor. "PLT-SYS-0001 bugün kaç kez oldu?"
sorusu için beş konteynerde `docker logs | grep` gerekiyor; "bu izin beş servisteki satırları?" için beş kez. step-06.1
izleri bir yere taşıdı (ADR-0056): servis → Collector → Grafana LGTM (Tempo). Loglar için aynı soru açık:

1. **Depo ne olsun?** Yol haritası Grafana LGTM'i seçmişti (Loki). Elastic/ELK, OpenSearch, VictoriaLogs, ClickStack,
   Graylog, Quickwit ve SigNoz nerede duruyor?
2. **Satır servisten depoya nasıl gitsin?** stdout'u bir toplayıcı mı okusun; servis OTLP ile doğrudan mı göndersin;
   Logstash TCP appender'ı mı; Docker'ın Loki logging driver'ı mı?
3. **Satır nasıl ayrıştırılsın?** Loki'de `trace.id` ile arama ve logdan Tempo'daki ize geçiş ancak Collector satırı
   OTel LogRecord'un alanlarına (TraceId, SpanId, SeverityText, Body, Resource) doğru koyarsa çalışır.
4. **Kişisel veri ve sırlar.** ADR-0018 kodu sorumlu tutuyor ("exception mesajına kişisel veri koymamak"). Son bir ağ
   gerekir mi?
5. **Loki'de ne etiket, ne structured metadata?** Loki yalnızca etiketleri indeksler; yüksek kardinaliteli bir alan etiket
   olursa akış sayısı patlar.
6. **Grafana'ya kim girer?** step-06.1'de Grafana girişsiz ve anonim kullanıcı Admin (yalnızca yerel). Loglar takma adlı
   kişisel veri taşıyor (`user.id`); giriş gerekir.
7. **Ne kadar saklansın?** OWASP: gereken süreden ne önce silinir ne uzun tutulur.

ADR-0018 "OTLP seçeneği step-06'da yeniden değerlendirilecek" demişti; bu ADR o soruyu kapatır.

## Karar Etkenleri

* **Servis kodu değişmez.** Yeni runtime bağımlılığı yok; `docker logs` ve `bootRun`'daki okunur satır aynen kalır.
* **Var olan Collector.** step-06.1'in Collector'ı logları da taşır; ikinci bir ajan (Promtail, Fluent Bit, Alloy) yok.
* **Logdan ize.** Satırdaki `trace.id` Tempo'daki izin kimliği olmalı; Grafana'da tek tık.
* **Ücretsiz Keycloak girişi.** Kimlik sağlayıcı kurulu (ADR-0012); log arayüzüne onunla girilmeli.
* **Kaynak.** Aynı dizüstünde Keycloak, PostgreSQL, Redis, Collector ve LGTM çalışıyor; ileride Kafka ve ClickHouse.
* **Kişisel veri en aza** (KVKK m.4, GDPR m.5/1-c): loga girmemesi gereken, girdiyse depoya varmadan maskelenmeli.
* **Sınanabilir:** compose'da smoke, CI'da yapılandırma doğrulaması ve maskeleme testi.
* **Taşınabilir:** compose'daki düzen Kubernetes'e (DaemonSet, step-05.10) aynı operatörlerle gitmeli.

## Değerlendirilen Seçenekler

Depo: Loki (Grafana LGTM) · Elastic (Elasticsearch, Kibana) · OpenSearch · VictoriaLogs · ClickStack (HyperDX) ·
Graylog, Quickwit, SigNoz.

Taşıma: stdout + Collector'ın filelog alıcısı · doğrudan OTLP (`opentelemetry-logback-appender`) · Logstash TCP appender ·
Docker'ın Loki logging driver'ı · Grafana Alloy.

Etiket: yalnızca kaynak düzeyinde üç etiket · Loki'nin varsayılan listesi · `trace.id`, `user.id`, `errorCode` etiket.

Grafana girişi: Keycloak OIDC, anonim kapalı · anonim Admin (bugünkü) · Grafana'nın yerel kullanıcıları.

## Karar

**Depo Loki, taşıma stdout + Collector (filelog), Loki'de üç etiket, Grafana'ya Keycloak ile ve yalnızca ADMIN girer.**

```text
servis ──stdout──▶ Docker json-file ──▶ otel-collector (filelog: zarf, ECS, iz, maske) ──OTLP──▶ lgtm (Collector ──▶ Loki)
                   /var/lib/docker/containers/<id>/<id>-json.log                                         ▲
                                                                                            Grafana ─────┘ (Keycloak OIDC)
```

### 1. Docker'ın dosyasından

compose her konteyneri **`json-file` sürücüsüyle** açar (`x-logging`): Docker Desktop'ın varsayılanı bu makinede `local`
sürücüydü, onun dosyası okunamaz. Sürücünün `labels` seçeneğiyle compose'un servis adı her satıra yazılır
(`attrs."com.docker.compose.service"`); Collector dosya adındaki konteyner kimliğinden servis adını çıkaramazdı. Dizin
Collector'a salt okunur bağlanır (Windows Docker Desktop'ta da çalıştı, Doğrulama); dosyalar root'a ait ve 0640 olduğu için
Collector compose'da root çalışır (log toplayıcıların olağan bedeli). Makinedeki **başka konteynerlerin** satırları da
okunur; etiketi (`attrs`) olmayan satır `filter` operatörüyle atılır: yalnızca bu compose'un konteynerleri Loki'ye gider. Collector'ın okuduğu yer
`file_storage` uzantısıyla bir volume'de durur: Collector yeniden başlayınca satırlar ne tekrar ne eksik gelir.

### 2. Ayrıştırma: iki zarf, bir satır

| Adım | Operatör | Ne yapar |
|---|---|---|
| Docker zarfı | `container` (`add_metadata_from_filepath: false`), `move` | `log` → gövde, `time` → zaman damgası, `stream` → `log.iostream`; `attrs."com.docker.compose.service"` → `service.name` (resource) |
| ECS satırı | `json_parser` (`if` gövde `{` ile başlıyor ve `"ecs"` içeriyorsa) | alanlar → attributes; `@timestamp` → zaman damgası, `log.level` → SeverityText |
| İz | `trace_parser` | `trace.id` → TraceId, `span.id` → SpanId (on altılık dizgeden bayta) |
| Gövde | `move` | `message` → gövde; `service.name` → resource (ECS'deki ad compose'unkini ezer: uygulamanın kendi adı) |
| Tür | `add` | `log.type` resource: `infra` (ECS olmayan), `application` (ECS), `security` ya da `access` (ECS `tags` dizisindeki SLF4J işareti; güncelleme: ADR-0060, önce `event.action` varlığıydı) |
| Temizlik | `remove` | `@timestamp`, `trace.id`, `span.id`, `service`, `ecs.version` attributes'tan silinir: artık LogRecord'un kendi alanları |

Kalan ECS alanları (`log.logger`, `user.id`, `errorCode`, `error.type`, `error.stack_trace`, `event.*`, `url.path`,
`process.*`) attribute olarak gider; Loki onları **structured metadata** yapar ve noktayı alt çizgiye çevirir
(`user_id`, `error_stack_trace`). Altyapı konteynerlerinin satırları (PostgreSQL, Keycloak, Redis, LGTM, Collector'ın
kendisi) da gider: gövde olduğu gibi, `service.name` compose'un servis adı, `log.type=infra`. Böylece ADR-0052'nin
`auto_explain` planları da Loki'de.

### 3. Maske: son ağ

`redaction` işlemcisi logs boru hattında, `batch`'ten önce. `allow_all_keys: true` (izin listesi yok, alanlar oturmadı);
`blocked_values` kart numarası (Visa 4..., Mastercard 51-55...), TR IBAN, e-posta ve `Bearer` token kalıplarını
`****` ile değiştirir; `blocked_key_patterns` `password`, `authorization`, `secret` adlı anahtarların değerini maskeler. Gövdeyi de
maskeler (Doğrulama); `summary: debug` maskelenen anahtarları `redaction.masked.keys` özniteliğine yazar. **Loglar için bu işlemci alpha** (izler için beta): davranışı ya da ayar adları sürüm
yükseltmesinde değişebilir, bu yüzden CI'da bir maskeleme testi var (`infra/otel/redaction-test.sh`). Birinci kat kod
(ADR-0018), ikinci kat Boot'un biçimleyicisi (gelecekteki standart ADR'si), üçüncü kat bu.

### 4. Loki: üç etiket

| Etiket | Kaynak | Değerler |
|---|---|---|
| `service_name` | resource `service.name` (Loki varsayılanı) | beş servis + altyapı konteynerleri (≈10) |
| `deployment_environment_name` | resource `deployment.environment.name` (Collector `DEPLOYMENT_ENVIRONMENT` ortamından; Loki varsayılanı) | `local`, `test`, ... |
| `log_type` | resource `log.type` (Loki'nin `otlp_config`'inde `index_label`) | `application`, `security`, `access` (ADR-0060), `infra` |

Loki'nin varsayılan listesindeki ötekiler (`service.instance.id`, `k8s.*`, `container.name`) kaynakta yok; `otlp_config`
`ignore_defaults` kullanmaz, böylece Kubernetes'te `k8sattributes` eklenince `k8s_namespace_name` gibi etiketler
kendiliğinden gelir. Sınır: **en çok beş etiket**; smoke `/loki/api/v1/labels` ile sayar. `trace_id`, `span_id`,
`severity_text`, `user_id`, `errorCode` structured metadata: sorguda `| errorCode="PLT-SYS-0001"` gibi süzülür, akış
açmaz. Loki `discover_log_levels` ile `detected_level`'ı da ekler.

### 5. Grafana: Keycloak ile, yalnızca ADMIN

LGTM imajı anonim kullanıcıya Admin verir; kapatıldı (`GF_AUTH_ANONYMOUS_ENABLED=false`), giriş formu gizli
(`GF_AUTH_DISABLE_LOGIN_FORM=true`), generic OAuth Keycloak'a: tarayıcıdan `localhost:8180`, arka kanal (token, userinfo)
compose ağından `keycloak:8080` (Keycloak `KC_HOSTNAME_BACKCHANNEL_DYNAMIC`, ADR-0050 ile aynı düzen). Yeni Keycloak
client'ı `grafana` (confidential, PKCE S256, redirect `http://localhost:3000/login/generic_oauth`) realm rollerini ID
token'a ve userinfo'ya `roles` claim'i olarak yazar. Rol eşlemesi `contains(roles[*], 'ADMIN') && 'Admin'` ve
`role_attribute_strict=true`: **ADMIN Grafana Admin olur, başka rol giremez.** Loglar takma adlı kişisel veri taşır;
sağlayıcı ya da müşteri başkalarının satırlarını görmemeli. Gerekirse `PROVIDER && 'Viewer'` eklenir. Grafana'nın yerel
`admin` kullanıcısı kalır (parola ortamdan, varsayılan `admin`): Keycloak kapalıyken ve API için.

Loki veri kaynağı `trace_id` structured metadata'sını Tempo'ya bağlar (imajın hazır `derivedFields`'ı); Tempo'dan
Loki'ye `tracesToLogsV2` (`service.name` → `service_name`). "Reservation: hatalar" panosu provisioning ile gelir:
servis başına ERROR/dk, `errorCode` ve `event_action` tabloları, ERROR satırları.

### 6. Saklama

Loki'nin compactor'ı açık (`retention_enabled`, `delete_request_store: filesystem`), `retention_period` **336h (14 gün)**;
`retention_stream` `{log_type="security"}` için **720h (30 gün)**. Bu LGTM dev ve test içindir (veri kalıcı değil,
ADR-0056). Üretim önerisi: uygulama logu 30 gün, güvenlik olayları 12 ay (PCI DSS 10.5.1 kapsamdaysa; bu projenin sahte
ödeme sağlayıcısıyla kapsamda olup olmadığı açık soru), denetim kaydı log değil (step-14.10). Loki'de `retention_stream`
süresi en az 24 saat olmalı.

### Ne nerede?

| Ne | Nerede |
|---|---|
| Collector logs boru hattı (filelog, operatörler, redaction, transform) | `infra/otel/collector.yaml` |
| Maskeleme testi (CI `config` işi) | `infra/otel/redaction-test.sh`, `infra/otel/redaction-test/` (örnek satırlar, katman yapılandırması) |
| Loki yapılandırması (etiket, saklama) | `infra/lgtm/loki-config.yaml` (compose bağlar, Helm ConfigMap) |
| Grafana panosu ve sağlayıcısı | `infra/lgtm/grafana/` |
| json-file sürücüsü, Collector ve LGTM ayarları | `infra/compose.yaml` (`x-logging`), `infra/compose.apps.yaml` |
| Keycloak `grafana` client'ı | `infra/keycloak/reservation-realm.json` |
| Helm: Loki ConfigMap, Grafana anonim kapalı, 3100 portu | `infra/helm/reservation-infra/templates/otel.yaml` |
| smoke: ödemenin satırı Loki'de, etiket sayısı | `infra/smoke/smoke.sh` |

### Sonuçlar

* İyi: servis kodu ve servis build'i değişmedi; Boot'un ECS satırı olduğu gibi kaldı, `docker logs` aynı.
* İyi: ADR-0016'nın `traceId`'si, ADR-0018'in `trace.id`'si ve Tempo'daki iz aynı kimlik; Grafana'da logdan ize tek tık.
* İyi: altyapı konteynerlerinin logları da aranabilir (`{service_name="postgres"} |= "duration"`).
* İyi: depo Collector'ın arkasında; VictoriaLogs ya da ClickStack'e geçmek bir exporter satırı.
* Kötü: Docker'ın dosyası dönünce (`max-size`, `max-file`) Collector geride kaldıysa satır kaybolur; `kubectl logs
  --previous` gibi sonradan okuma yok. Yerelde kabul edilir.
* Kötü: iki JSON ayrıştırma (zarf, satır) satır başına maliyet; Collector'ın CPU'su loglarla büyür.
* Kötü: redaction alpha; `blocked_values` regex'leri kullanıcı metnindeki rastgele 16 haneyi de maskeler (yanlış pozitif).
* Kötü: Kubernetes'te bu alıcı DaemonSet ister (her düğümün `/var/log/pods`'u); kind'da bugün log toplanmıyor
  (step-05.10'un values'una). Grafana'ya Keycloak girişi de kind'da yok: Keycloak'ın tarayıcıdan görünen adresi yok.
* Dikkat: Loki'de `log_type=infra` akışında beş konteynerin satırı tek akışta; `per_stream_rate_limit` (3 MB/s) yerelde
  yetiyor.

### Doğrulama

* `redaction-test.sh` (CI `config` işi ve yerelde, 4-5 s): dört etiketli örnek satır gerçek boru hattından geçti; gövdedeki kart
  numarası, e-posta ve Bearer token `****`, `cardNumber`, `iban`, `password` değerleri `****` (`redaction.masked.keys`
  özniteliği üçünü sayıyor); ERROR satırında TraceId/SpanId, `service.name` ve `log.type=application`, `errorCode`
  attribute; `event` olan satır `security`; PostgreSQL satırı compose adıyla `infra` ve satır sonu atılmış; etiketsiz
  konteynerin satırı süzüldü.
* compose (Windows 11, Docker Desktop 29.9.3): altyapı açılınca Loki'de **tam üç etiket** (`deployment_environment_name`,
  `log_type`, `service_name`), `service_name` değerleri keycloak, keycloak-db, lgtm, otel-collector, postgres, redis;
  `log_type` application, infra, security. Loki'nin çalışan yapılandırmasında `retention_enabled`, `retention_period: 2w`,
  `{log_type="security"}` kuralı ve `log.type` `index_label` görüldü (`/config`).
* inventory-service imajıyla, PostgreSQL durdurulunca: `GET /api/v1/events/{id}` 500 (`PLT-SYS-0001`); satır Loki'de
  `{service_name="inventory-service"} | errorCode="PLT-SYS-0001"` ile bulundu, structured metadata `trace_id` isteğin
  `traceparent`'ındaki iz, `user_id` token'ın `sub`'ı, `error_type` `CannotCreateTransactionException`,
  `detected_level=error`. Collector satırı yazıldıktan 86-155 ms sonra gördü (`observed_timestamp` − zaman damgası);
  yanıt döndükten sonraki ilk sorguda Loki'deydi. İsteğin kendisi 31 s sürdü (Hikari bağlantı zaman aşımı). Aynı izin
  altı satırı `{log_type="application"} | trace_id="..."` ile geldi (Hikari uyarısı, hata satırı, sağlık yoklamaları).
* Token'sız istek: `authorization-denied` satırı `log_type=security`, `event_action`, `url_path`, `trace_id` ile; `user_id`
  yok. İlk denemede `application` çıktı: Boot `event.action`'ı iç içe yazıyor, koşul düz anahtara bakıyordu (düzeltildi,
  örnek satır da gerçek biçime çevrildi).
* Grafana: anonim istek 401; `ada` (ADMIN) Keycloak üzerinden girdi (`/api/user` login `ada`, `authLabels` Generic OAuth),
  org rolü **Admin**; `ayse` (CUSTOMER) Keycloak'ta doğrulandı ama Grafana reddetti (`/login`'e döndü, API 401). Pano
  `Reservation: hatalar` `Reservation` klasöründe; Loki veri kaynağının `trace_id` → Tempo bağlantısı ve Tempo'nun
  `tracesToLogsV2` sorgusu hazır. Realm değişikliği için `down -v` gerekti: "Realm already exists. Import skipped".
* Kır ve gör (step-06.2): `trace.id` etiket yapılıp akış sınırı 10'a çekilince 15 isteğin 8 satırı kaldı, 19 örnek
  `reason="stream_limit"` ile atıldı; `container` operatörü `add_metadata_from_filepath` açıkken her satırda hata; Docker
  Desktop'ın `local` sürücüsü okunamadı; başka projenin eski konteyneri (`crm-postgres`, 2 414 satır) süzgeçsiz
  `unknown_service` olarak geliyordu.
* CI: üç koşu. a2070ef: smoke geçti (Loki denetimleri ok) ama config işi Helm şablonundaki çift `annotations` anahtarıyla düştü (kubeconform); fc3bc9e: config işi `redaction-test.sh` çalıştırma izni olmadan commit'lendiği için düştü (Windows'ta `chmod +x` git moduna yansımadı, `git update-index --chmod=+x`); 8912504: 21 iş yeşil (sonar, terraform, config, 8 build, 5 imaj, smoke, kind), 24 dk

## Seçeneklerin Artı ve Eksileri

### Loki, Grafana LGTM (seçilen)

[Loki 3.7](https://grafana.com/docs/loki/latest/release-notes/v3-7/) (3.7.11, 2026-11-27), AGPLv3; LGTM imajında Grafana
13.4, Loki 3.7.11, Tempo 3.1.2.

* İyi: step-06.1'in LGTM'i zaten çalışıyor; imajın içindeki Collector OTLP loglarını Loki'ye kendisi iletir.
* İyi: logdan ize ve izden loga bağlantılar imajda hazır; Grafana OSS'ta Keycloak girişi ücretsiz.
* İyi: hafif (tek ikili); yalnızca etiketleri indeksler, structured metadata ile yüksek kardinaliteli alanlar süzülebilir.
* Kötü: tam metin indeksi yok, `|= "metin"` araması veriyi tarar.
* Kötü: Promtail 2026-03-02'de EOL (3.7.3'te koddan çıktı); Helm chart'ı 2026-03-16'dan beri topluluğun bakımında
  (`grafana-community/helm-charts`); etiket disiplini ister (`max_label_names_per_series` 15).

### Elastic (Elasticsearch, Kibana)

[Elastic 9.5](https://www.elastic.co/blog/whats-new-elastic-9-5-0) (2026-08-04), AGPLv3 / SSPL / ELv2.

* İyi: ECS'nin sahibi, Boot'un satırını eşlemesiz okur; en güçlü tam metin araması; iş piyasasında en yaygın.
* Kötü: **Keycloak/OIDC girişi Basic katmanda yok**, Platinum ister
  ([abonelikler](https://www.elastic.co/subscriptions)).
* Kötü: en ağır seçenek (JVM heap, Kibana); Kibana'nın 2026 güvenlik duyuruları (ESA-2026-187, ESA-2026-204) yama temposu
  demek. Görselleştirme Grafana ile çakışır.

### OpenSearch

[OpenSearch 3.6 LTS](https://www.linuxfoundation.org/press/opensearch-software-foundation-strengthens-enterprise-readiness-with-new-long-term-support-versions)
(2026-04-16), Apache 2.0.

* İyi: ücretsiz OIDC (Security eklentisi); Elastic deneyimi.
* Kötü: ağır (JVM); ikinci bir görselleştirme aracı. İsteğe bağlı yan adım olarak kalır: aynı Collector'a bir exporter.

### VictoriaLogs

[VictoriaLogs](https://docs.victoriametrics.com/victorialogs/) (v1.53; LTS v1.52.1), Apache 2.0.

* İyi: en hafif (üretici iddiası); OTLP alır; yüksek kardinaliteli alanlar sorun değil.
* Kötü: yetkilendirme yok (vmauth gerekir); Grafana eklentisi ayrı. Loki yetmezse ilk aday.

### ClickStack (HyperDX)

[ClickStack](https://clickhouse.com/docs/clickstack/overview.md), MIT.

* İyi: log, iz ve metrik tek ClickHouse deposunda; projeye ClickHouse gelecek (step-14).
* Kötü: genç; 4 GB RAM / 2 çekirdek test için; OSS'ta SSO belirsiz. step-14'te yeniden değerlendirilir.

### Graylog, Quickwit, SigNoz

* Graylog 7.2: gömülü OpenSearch ile iki sistem; lisans SSPL. Quickwit: Datadog 2025-01-09'da satın aldı, odak kaydı.
  SigNoz: SSO tescilli `ee/` dizininde (open-core). Üçü de elenir.

### stdout + Collector filelog (seçilen)

[filelog receiver](https://github.com/open-telemetry/opentelemetry-collector-contrib/blob/main/receiver/filelogreceiver/README.md)
(beta: logs), [container operatörü](https://github.com/open-telemetry/opentelemetry-collector-contrib/blob/main/pkg/stanza/docs/operators/container.md).

* İyi: Kubernetes'in ve twelve-factor'ın yolu; servis değişmez; önce diske yazılır, servis çökse de satır kalır.
* İyi: aynı Collector, aynı exporter; Kubernetes'te aynı operatörler (`/var/log/pods`, `container` operatörü CRI biçimi).
* Kötü: iki ayrıştırma; dosya dönerse kayıp; Docker sürücüsü `json-file` olmalı.
* Not: hazır `container` operatörü Docker biçimini tanır ve `attrs`'ı (compose servis adı) korur; dosya yolundan
  Kubernetes metadata'sı çıkarması (`add_metadata_from_filepath`) kapatılır, Docker'ın yolu o kalıpta değil ve açıkken
  her satırda hata yazıyordu (Doğrulama).

### Doğrudan OTLP (`opentelemetry-logback-appender`)

[Spring Boot: Loggers](https://docs.spring.io/spring-boot/reference/actuator/loggers.html): Boot `SdkLoggerProvider`'ı
kurar ama Logback'i ona **köprülemez**; appender ve `OpenTelemetryAppender.install(...)` elle eklenir.

* İyi: alanlar baştan OTel modeli (TraceId gerçek bayt); zarf yok.
* Kötü: yeni runtime bağımlılığı ve `logback-spring.xml`; Collector kapalıyken `BatchLogRecordProcessor` kuyruğu bellekte
  dolar ve satır düşer (ADR-0018'in zaten yazdığı zaaf); `docker logs` için ikinci appender gerekir.

### Logstash TCP appender

* Kötü: `logstash-logback-encoder` ve Logstash; uygulama arka uca sıkı bağlı; ELK'ye özgü. Elenir.

### Docker'ın Loki logging driver'ı

* Kötü: host'a eklenti kurulur; Kubernetes'e taşınmaz; Loki'ye özgü. Elenir.

### Grafana Alloy

[Alloy 1.22](https://grafana.com/whats-new/2026-11-13-grafana-alloy-v122-has-arrived/), Apache 2.0.

* İyi: Grafana'nın Collector dağıtımı; `loki.source.docker` Docker soketinden okur (dosya bağlamadan);
  Kubernetes'te `loki.source.kubernetes` API'den okur.
* Kötü: ikinci bir ajan ve ikinci bir yapılandırma dili (River); izler zaten Collector'da. Dosya bağlama çalıştığı için
  gerek kalmadı; çalışmasaydı yedek yol buydu.

### Üç etiket (seçilen) · Loki varsayılanı · `trace.id`, `user.id`, `errorCode` etiket

* Üç etiket: akış sayısı küçük ve öngörülür; sorgular `| alan="değer"` ile structured metadata'dan süzer.
* Loki varsayılanı (17 öznitelik): `service.instance.id` ve `k8s.pod.name` Loki'nin kendi belgesinde artık önerilmiyor
  (kardinalite); yine de `ignore_defaults` kullanılmadı, kaynakta olmayan öznitelik etiket olmaz.
* Yüksek kardinaliteli etiket: her iz, her kullanıcı yeni akış; `max_global_streams_per_user` (5 000) dolar, Loki
  satırı reddeder. Kır ve gör deneyi (step-06.2).

### Grafana girişi: Keycloak, anonim kapalı (seçilen) · anonim Admin · yerel kullanıcılar

* Keycloak: tek kimlik; roller realm'den; çıkış Keycloak'tan da çıkarır. Kötü: Keycloak kapalıyken OIDC girişi yok
  (yerel `admin` kalır).
* Anonim Admin: yalnızca `127.0.0.1`'e açık olsa da loglardaki `user.id` ile girişsiz arayüz kabul edilmez.
* Yerel kullanıcılar: ikinci parola deposu; Keycloak varken gereksiz.

## Ek Bilgiler

* **Güncelleme (2026-12-20, [ADR-0063](0063-apm-grafana-yigini-servis-grafigi-profiller.md)):** SigNoz APM adayı olarak
  yeniden ele alındı ve yine kurulmadı (açık çekirdek `ee/`, ClickHouse, ikinci yığın); LGTM imajının Tempo metrics-generator'ı,
  Drilldown uygulamaları ve Pyroscope'u APM ihtiyacını karşılıyor. Grafana veri kaynakları artık `infra/lgtm/grafana-datasources.yaml`
  ile bağlanır (imajınkiler + Tempo → Pyroscope).
* **Güncelleme (2026-12-20, [ADR-0060](0060-loglama-standardi.md)):** Collector `log.type`'ı `event.action`'ın
  varlığından değil ECS `tags` dizisinden türetir (`security`, `access`): iş olayları da `event.action` taşır, güvenlik
  akışına düşmemeli. Dördüncü tür `access` (gateway'in erişim satırı) eklendi; saklaması uygulama loguyla aynı.
* **ADR-0018'e güncelleme:** "OTLP seçeneği step-06'da yeniden değerlendirilecek" sorusu bu ADR ile kapandı: doğrudan
  OTLP değil, stdout + Collector. ECS alanları OTel modeline Collector'da eşlenir.
* **Kapsam dışı:** Kubernetes DaemonSet'i ve Loki chart'ı (step-05.10 values), Terraform modülü (step-05.11), loglama
  standartları ADR'si (seviye, olay adı, yasak alanlar; `arch/research/loglama-yigini-ve-standartlari.md`), denetim
  kaydı (step-14.10), OpenSearch yan adımı, doğrudan OTLP deneyi.
* **AWS'de** (kurulum planlı, adımı yol haritasına eklenecek): düzen aynı kalır, servis stdout'a yazar. EKS'te Collector
  DaemonSet (`/var/log/pods`, aynı `container` operatörü, `k8sattributes`); Loki'nin deposu S3 (tek ikili yerine
  topluluk chart'ı ya da Grafana Cloud); alternatif olarak CloudWatch Logs (`awscloudwatchlogs` exporter) ve Grafana'nın
  CloudWatch veri kaynağı orada karşılaştırılır. Grafana'nın redirect adresi ve Keycloak'ın hostname'i gerçek alan
  adı olur. Değişen yalnızca exporter ve adresler; operatörler, etiketler ve maske aynı.
* **Yeniden değerlendirme:** ClickHouse gelince ClickStack (step-14); Loki'nin etiket ya da sorgu sınırı projeyi
  zorlarsa VictoriaLogs; redaction işlemcisi logs için beta olunca ayarlar gözden geçirilir.
* **İlgili kararlar:** ADR-0012 (Keycloak), ADR-0016 (`traceId`), ADR-0018 (ECS JSON), ADR-0043 (güvenlik olayları),
  ADR-0050 (Keycloak arka kanal), ADR-0052 (`auto_explain`), ADR-0056 (Collector, LGTM).
* **Kaynaklar:**
  * [Araştırma: Loglama yığını ve standartları](../research/loglama-yigini-ve-standartlari.md)
  * [filelog receiver](https://github.com/open-telemetry/opentelemetry-collector-contrib/blob/main/receiver/filelogreceiver/README.md),
    [stanza operatörleri: json_parser](https://github.com/open-telemetry/opentelemetry-collector-contrib/blob/main/pkg/stanza/docs/operators/json_parser.md),
    [trace_parser](https://github.com/open-telemetry/opentelemetry-collector-contrib/blob/main/pkg/stanza/docs/operators/trace_parser.md),
    [move](https://github.com/open-telemetry/opentelemetry-collector-contrib/blob/main/pkg/stanza/docs/operators/move.md),
    [container](https://github.com/open-telemetry/opentelemetry-collector-contrib/blob/main/pkg/stanza/docs/operators/container.md)
  * [redaction processor](https://github.com/open-telemetry/opentelemetry-collector-contrib/blob/main/processor/redactionprocessor/README.md),
    [transform processor](https://github.com/open-telemetry/opentelemetry-collector-contrib/blob/main/processor/transformprocessor/README.md),
    [file_storage extension](https://github.com/open-telemetry/opentelemetry-collector-contrib/blob/main/extension/storage/filestorage/README.md)
  * [Docker json-file logging driver](https://docs.docker.com/engine/logging/drivers/json-file/)
  * [Loki: OpenTelemetry ile alım](https://grafana.com/docs/loki/latest/send-data/otel/),
    [Loki: saklama](https://grafana.com/docs/loki/latest/operations/storage/retention/),
    [Loki: yapılandırma](https://grafana.com/docs/loki/latest/configure/),
    [LogQL](https://grafana.com/docs/loki/latest/query/log_queries/)
  * [Grafana: generic OAuth](https://grafana.com/docs/grafana/latest/setup-grafana/configure-security/configure-authentication/generic-oauth/),
    [Grafana: Keycloak](https://grafana.com/docs/grafana/latest/setup-grafana/configure-security/configure-authentication/keycloak/),
    [Grafana: provisioning](https://grafana.com/docs/grafana/latest/administration/provisioning/)
  * [grafana/otel-lgtm](https://github.com/grafana/docker-otel-lgtm) (veri kaynakları, `run-grafana.sh`)
  * [OpenTelemetry Logs Data Model](https://opentelemetry.io/docs/specs/otel/logs/data-model/),
    [OWASP Logging Cheat Sheet](https://cheatsheetseries.owasp.org/cheatsheets/Logging_Cheat_Sheet.html)
