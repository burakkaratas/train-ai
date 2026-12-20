# step-06.2: Log taşıma: stdout, OpenTelemetry Collector ve Loki

Karar: [ADR-0059](../adr/0059-log-tasima-stdout-collector-loki.md) · İlgili: [ADR-0018](../adr/0018-yapilandirilmis-json-loglama.md)
(ECS JSON), [ADR-0056](../adr/0056-izler-opentelemetry-collector-lgtm.md) (Collector, LGTM), [ADR-0043](../adr/0043-guvenlik-olaylari.md)
(güvenlik olayları) · Issue: #38 · Araştırma: [Loglama yığını ve standartları](../research/loglama-yigini-ve-standartlari.md)

## Bu adımda ne yaptık?

Beş servisin ve altyapı konteynerlerinin logları artık tek yerde aranıyor; servis kodu değişmedi.

* **Servis yine stdout'a yazar** (ADR-0018'in ECS JSON'u). compose her konteyneri Docker'ın `json-file` sürücüsüyle açar
  ve compose servis adını satıra yazar (`x-logging`). Docker Desktop'ın varsayılanı bu makinede `local` sürücüsüydü; o
  dosya okunamaz.
* **step-06.1'in Collector'ı dosyayı okur.** `file_log` alıcısı `/var/lib/docker/containers/*/*-json.log`'u izler (root:
  dosyalar 0640); `container` operatörü Docker zarfını açar, etiketi olmayan konteynerlerin satırı (başka projeler, eski
  konteynerler) süzülür, `json_parser` ECS alanlarını, `trace_parser` iz kimliğini LogRecord'a koyar. Satır Loki'ye
  OTLP ile gider (LGTM imajının içindeki Collector → Loki).
* **Maske son ağ:** `redaction` işlemcisi kart numarası, IBAN, e-posta ve `Bearer` token'ı `****` yapar; `password`,
  `authorization`, `secret` anahtarlarının değerini de. Loglar için alpha; CI'da bir test var.
* **Loki'de üç etiket:** `service_name`, `deployment_environment_name`, `log_type` (`application`, `security`, `infra`).
  `trace_id`, `user_id`, `errorCode` structured metadata. Saklama 14 gün, güvenlik akışı 30 gün.
* **Grafana'ya Keycloak ile giriş:** anonim erişim kapalı, yalnızca ADMIN (`ada` / `test`) girer. Loki'den Tempo'ya tek
  tık, "Reservation: hatalar" panosu hazır.
* **smoke:** ödemenin satırı Loki'de `trace_id` ile bulunur, etiket sayısı sayılır. kind'da log toplayıcı yok (DaemonSet
  step-05.10'un values'una); orada Loki denetimi atlanır.

```text
infra/otel/collector.yaml                          file_log/docker alıcısı ve operatörleri, transform (satır sonu),
                                                   redaction, logs boru hattı, file_storage uzantısı
infra/otel/redaction-test.sh, redaction-test/      örnek Docker satırları gerçek boru hattından: maske ve alan denetimi
infra/lgtm/loki-config.yaml                        Loki: log_type etiketi, saklama (compose bağlar, Helm ConfigMap)
infra/lgtm/grafana/                                "Reservation: hatalar" panosu ve sağlayıcısı
infra/compose.yaml, infra/compose.apps.yaml        x-logging (json-file), Collector root ve bağlamalar, Grafana OIDC
infra/keycloak/reservation-realm.json              grafana client'ı (confidential, PKCE, roles claim'i)
infra/helm/reservation-infra/templates/otel.yaml   Loki ConfigMap, file_storage emptyDir, Grafana anonim kapalı, 3100
infra/terraform/kind/releases.tf                   lokiConfig file()
infra/smoke/smoke.sh                               ödemenin satırı Loki'de; en çok beş etiket
.github/workflows/ci.yml                           config işinde maskeleme testi; kind'da LOKI_URL boş
```

## Öğrenilecekler

### Üç yol, bir karar

| | stdout + Collector (seçilen) | doğrudan OTLP appender | Logstash TCP appender |
|---|---|---|---|
| Servis kodu | değişmez | bağımlılık, `logback-spring.xml`, `install(...)` | bağımlılık, XML |
| Collector kapalıyken | satır diskte, sonra okunur | SDK kuyruğu dolar, satır düşer | appender tamponu |
| `docker logs` | aynen | ikinci appender gerekir | ikinci appender gerekir |
| Arka uç değişince | exporter satırı | exporter satırı | Logstash'e bağlı |

Kubernetes'in ve twelve-factor'ın yolu ilk sütun. Bedeli: satır iki kez ayrıştırılır (Docker zarfı, ECS). ADR-0018 OTLP
seçeneğini "step-06'da yeniden değerlendirilecek" diye bırakmıştı; bu adım soruyu kapattı.

### Bir satırın yolculuğu

```text
stdout:   {"@timestamp":"...","log":{"level":"ERROR",...},"service":{"name":"inventory-service"},"message":"Request failed...",
           "trace.id":"4bf9...","span.id":"af77...","errorCode":"PLT-SYS-0001","user":{"id":"47c2..."},"error":{...},"ecs":{...}}
Docker:   {"log":"<yukarıdaki satır>\n","stream":"stdout","attrs":{"com.docker.compose.service":"inventory-service"},"time":"..."}
Collector (file_log/docker operatörleri):
  container      log -> gövde, time -> zaman damgası, stream -> log.iostream, attrs kalır
  move           attrs."com.docker.compose.service" -> resource service.name          (altyapı için bu kalır)
  json_parser    gövde "{" ile başlıyor ve "ecs" içeriyorsa: alanlar -> attributes; @timestamp -> zaman, log.level -> severity
  trace_parser   trace.id -> TraceId, span.id -> SpanId (on altılık -> bayt)
  move           message -> gövde; service.name -> resource (uygulamanın adı compose'unkini ezer)
  add            log.type: infra | application | security (event.action varsa)
  remove         @timestamp, trace.id, span.id, service, ecs: artık LogRecord'un kendi alanları
Loki:     akış {service_name="inventory-service", deployment_environment_name="local", log_type="application"}
          structured metadata: trace_id, span_id, severity_text, detected_level, errorCode, user_id, log_logger, error_type,
          error_stack_trace, ...; satır: "Request failed with status 500: ..."
```

Docker zarfını `json_parser` ile elle de açabilirdik; `container` operatörü üç konteyner biçimini (docker, containerd,
cri-o) tanıdığı için Kubernetes'te aynı operatör kalır. Tek ayar: `add_metadata_from_filepath: false`, yoksa Docker'ın
yolunu Kubernetes kalıbında arayıp her satırda hata yazıyor (Kır ve gör).

### Etiket mi, structured metadata mı?

Loki yalnızca etiketleri indeksler; her farklı etiket kümesi bir **akış**tır ve her akışın kendi parçaları vardır.
`trace.id` etiket olsaydı her istek yeni bir akış açardı: binlerce küçük parça, `max_global_streams_per_user` (5 000)
dolunca reddedilen satırlar. Structured metadata satırın yanında durur, indekslenmez ama `| trace_id="..."` ile süzülür.
Kural: etiket az ve öngörülür (servis, ortam, tür), gerisi metadata. OTLP alımında Loki bunu kendisi yapar: yalnızca kısa
bir resource özniteliği listesi etiket olur (`service.name`, `deployment.environment.name`, `k8s.*`, ...); `log.type`'ı
`otlp_config` ile ekledik.

### ADR-0018'in üç sorusu, LogQL ile

```logql
# 1. PLT-SYS-0001 bugün kaç kez? (metrik sorgusu; Grafana'da aralık "today")
sum by (service_name) (count_over_time({log_type="application"} | errorCode="PLT-SYS-0001" [24h]))

# 2. Bu izin beş servisteki bütün satırları (iz kimliği hata yanıtındaki traceId)
{log_type="application"} | trace_id="4bf92f3577b34da6a3ce929d0e0e4736"

# 3. Bu kullanıcının dünkü hataları (user_id = token'ın sub'ı; aralık dün)
{log_type="application"} | user_id="47c20268-4b87-4149-a6e1-5bba9e4e524f" | severity_text="ERROR"
```

Üçü de alan süzgeci; mesaj metni ayrıştırılmaz. Altyapı: `{service_name="postgres"} |= "duration"` (ADR-0052'nin
`auto_explain` planları).

### Grafana'ya Keycloak ile

Grafana generic OAuth: tarayıcı Keycloak'a `localhost:8180` üzerinden gider, Grafana token'ı ve userinfo'yu compose
ağından `keycloak:8080`'den alır (ADR-0050'deki arka kanal). Realm rolleri ID token'a `roles` claim'i olarak yazılır
(`grafana` client'ının mapper'ı); `role_attribute_path = contains(roles[*], 'ADMIN') && 'Admin'` ve
`role_attribute_strict = true`: ADMIN Grafana Admin, başka rol giremez. Anonim erişim ve giriş formu kapalı; yerel
`admin` kullanıcısı API için kalır.

## Kendin dene

Altyapı ve bir servis (imaj önce üretilir: `cd inventory-service && ./gradlew bootBuildImage`):

```bash
docker compose -f infra/compose.yaml -f infra/compose.apps.yaml up -d --wait inventory-service
# Realm dosyası değiştiyse (grafana client'ı yeni): önce docker compose -f infra/compose.yaml down -v
```

**Loki'nin etiketleri** (üç olmalı; `trace_id`, `user_id`, `errorCode` yok):

```bash
curl -s localhost:3100/loki/api/v1/labels
# {"status":"success","data":["deployment_environment_name","log_type","service_name"]}
curl -s localhost:3100/loki/api/v1/label/service_name/values
# keycloak, keycloak-db, lgtm, otel-collector, postgres, redis (+ açtığınız servisler)
```

**Bir 500 ve satırı.** PostgreSQL durdurulunca inventory'nin her sorgusu 30 saniye (Hikari) bekleyip `PLT-SYS-0001` döner:

```bash
TOKEN=$(curl -s -d client_id=reservation-dev-cli -d username=ayse -d password=test -d grant_type=password \
  localhost:8180/realms/reservation/protocol/openid-connect/token | jq -r .access_token)
TRACE=$(od -An -N16 -tx1 /dev/urandom | tr -d " \n")
docker compose -f infra/compose.yaml stop postgres
docker run --rm --network reservation_default alpine:3.21 wget -qO- -S \
  --header "Authorization: Bearer $TOKEN" --header "traceparent: 00-$TRACE-$(od -An -N8 -tx1 /dev/urandom | tr -d " \n")-01" \
  http://inventory-service:8081/api/v1/events/00000000-0000-0000-0000-000000000001      # HTTP/1.1 500
docker compose -f infra/compose.yaml start postgres
curl -s -G --data-urlencode 'query={service_name="inventory-service"} | errorCode="PLT-SYS-0001"' --data-urlencode since=5m \
  localhost:3100/loki/api/v1/query_range | jq '.data.result[].stream | {trace_id, user_id, error_type, detected_level}'
```

Yanıt döndükten sonraki ilk sorguda satır oradaydı; `trace_id` gönderdiğiniz izin kimliği. Aynı izin bütün satırları:
`{log_type="application"} | trace_id="$TRACE"` (altı satır: Hikari uyarısı, hata, sağlık yoklamaları).

**Grafana'ya Keycloak ile.** http://localhost:3000 → "Sign in with Keycloak" → `ada` / `test` (ADMIN). `ayse` / `test`
(CUSTOMER) Keycloak'ta doğrulanır ama Grafana reddeder (`role_attribute_strict`). Explore → Loki → sorgu; satırı açın:
`trace_id`'nin yanındaki "Trace: ..." bağlantısı Tempo'daki ize götürür. Dashboards → Reservation → "Reservation: hatalar".
Aynı akış bu adımda `curl` ile de yürütüldü (Keycloak formu doldurulup geri dönüldü): `GET /api/user` `ada`, org rolü
Admin; anonim istek 401.

**Güvenlik akışı.** Token'sız bir istek `authorization-denied` satırı yazar:
`{log_type="security"} | event_action="authorization-denied"`.

**Maske testi** (CI'dakinin aynısı, Docker yeter): `infra/otel/redaction-test.sh`.

## Ölçüm

| Ne | Sonuç |
|---|---|
| Loki etiketleri | 3 (`deployment_environment_name`, `log_type`, `service_name`); structured metadata satır başına 15-20 anahtar |
| Satırın Collector'a varışı | yazıldıktan 86-155 ms sonra (`observed_timestamp` − `@timestamp`, iki ERROR satırı) |
| Satırın Loki'de bulunması | yanıt döndükten sonraki ilk sorguda (toplu gönderim 2 s + LGTM'in Collector'ı); kabul kriteri 30 s |
| 500'ün süresi (PostgreSQL kapalı) | 31 s: Hikari `connectionTimeout` 30 s; logla ilgisi yok |
| `redaction-test.sh` | 13 denetim, 4-5 s |
| Collector `validate` | katmanla ve katmansız geçerli |
| Grafana girişi | `ada` Admin, `ayse` reddedildi, anonim 401; pano ve veri kaynağı bağlantıları hazır |
| CI smoke (a2070ef) | ödemenin satırı Loki'de payment-service akışında, sahte sağlayıcı mesajı; etiketler tam üç (`deployment_environment_name`, `log_type`, `service_name`); `trace_id`, `user_id`, `errorCode` etiket değil; iz denetimi aynen (75 span) |
| Yerel build | `bootBuildImage` IDE'nin Gradle daemon'ıyla çakıştı (bilinen tuzak); var olan inventory imajı kullanıldı, CI kendi imajını üretir |

## Kır ve gör

1. **`trace.id` etiket olursa.** Deney katmanı: transform `set(resource.attributes["trace.id"], log.trace_id.string)`,
   Loki'de `trace.id` `index_label` ve `max_global_streams_per_user: 10`. 15 token'sız istek (her biri yeni iz):
   etiket listesine `trace_id` eklendi, **8 satır kaldı, 19 örnek atıldı**
   (`loki_discarded_samples_total{reason="stream_limit"} 19`). Her iz bir akış; sınır dolunca Loki satırı reddeder, gönderen
   taraf (LGTM'in Collector'ı) 429 alır, bizim Collector bunu görmez bile. Üretimde sınır 5 000: bir günde biter.
2. **`container` operatörü varsayılanıyla.** `add_metadata_from_filepath` açıkken her satır için
   "Failed to process entry" hatası: Docker'ın yolu Kubernetes kalıbında (`/var/log/pods/<ns>_<pod>_<uid>/<container>/`)
   değil. Satır yine geçiyor ama Collector logu dolup taşıyor. Kapatınca sıfır hata.
3. **Docker'ın `local` sürücüsü.** Bu makinede daemon varsayılanı `local`: `/var/lib/docker/containers/<id>/local-logs/`
   ikili biçim, filelog okuyamaz. compose `json-file`'ı açıkça seçmeden hiçbir satır gelmedi.
4. **Etiketsiz konteynerler.** Süzgeç olmadan makinedeki başka bir projenin eski PostgreSQL konteyneri (2 414 satır,
   Temmuz) `unknown_service` adıyla Loki'ye aktı; üç satırı da `container` operatörünü düşürdü ("could not split
   timestamp"). `filter` operatörü (`resource["service.name"] == nil`) yalnızca etiketli konteynerleri bırakıyor.
5. **Realm değişikliği.** Keycloak var olan realm'i yeniden içe aktarmaz ("Realm already exists. Import skipped"):
   `grafana` client'ı ancak `down -v` sonrası geldi; Grafana o güne dek Keycloak'tan hata sayfası aldı.
6. **Boot'un iç içe anahtarları.** `event.action` ECS'de düz anahtar gibi görünür ama Boot `"event":{"action":...}`
   yazar; koşul düz anahtara bakınca güvenlik satırları `application` kaldı. Örnek satır da yanlıştı; gerçek biçime
   çevrildi, test yakalar.

### Bulunanlar

* compose bind mount'ı içerik değişince konteyneri yeniden oluşturmaz: `collector.yaml` değişince
  `docker compose restart otel-collector`.
* Windows Git Bash'te `mktemp -d` `/tmp` verir; Docker bunu sanal makinenin `/tmp`'si sayar, host dosya görmez.
  `redaction-test.sh` yolu `cygpath -m` ile Windows biçimine çevirir.
* Docker Desktop'ın sanal makine saati host'tan yaklaşık 30 s geriydi: host saatiyle ölçülen gecikme yanıltıcı; ölçüm
  `observed_timestamp` ile VM saatinde.
