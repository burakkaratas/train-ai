# step-06.3: Loglama standardı ve build kuralları

Karar: [ADR-0060](../adr/0060-loglama-standardi.md) · İlgili: [ADR-0018](../adr/0018-yapilandirilmis-json-loglama.md)
(ECS JSON), [ADR-0043](../adr/0043-guvenlik-olaylari.md) (güvenlik olayları), [ADR-0059](../adr/0059-log-tasima-stdout-collector-loki.md)
(Collector, Loki) · Issue: #39 · Araştırma: [Loglama yığını ve standartları](../research/loglama-yigini-ve-standartlari.md)

## Bu adımda ne yaptık?

Loglama ADR'lerinde dağınık duran kuralları tek standartta topladık ve her kurala bir denetçi verdik: kuralı bilmeyen de
build'den öğrenir. Adımın büyük kısmı zaten yapılmıştı (ECS alanları, 5xx ERROR / 4xx DEBUG, güvenlik olayları,
Collector maskesi, `log_type`, saklama, JUL yasağı); eksik olanlar tamamlandı:

* **Seviye tablosu ve "mesaj sabit, veri alanda":** OpenTelemetry'nin seviye kuralı (ERROR ele alınmamış hata, WARN ele
  alınmış olağan dışı, DEBUG gerçek sorun göstermeyen exception). Exception loglanırken nesnenin kendisi verilir;
  `ex.getMessage()` mesaja yazılmaz. 16 yerde `getMessage()` vardı, hepsi düzeltildi; 10 Türkçe mesaj İngilizceye çevrildi.
* **Adlandırılmış olaylar:** iş olayı `event.action` (`payment.charge`, `hold.purge`, `booking.provider-backfill`,
  `idempotent-request.purge`, `payment.settle-stale`) ve `event.outcome`; güvenlik olayları OWASP Logging Vocabulary
  adlarıyla (`authz_fail`, `authn_login_fail`) ve `tags: ["security"]` işaretiyle. Yardımcılar platformda: `LogEvents`,
  `SecurityEvent`, `LogTypes`, `LogFields`, `EventOutcome`.
* **Yasak alanlara ikinci kat:** Boot'un `StructuredLoggingJsonMembersCustomizer`'ı ile `SensitiveKeysJsonMembersCustomizer`
  `password`, `token`, `authorization`, `card`, `iban`, `email`... adlı her alanın değerini `****` yapar (anahtar kalır,
  deneme görünür). Birinci kat testteki `LogLineSchema` (anahtar ve değer kalıbı), üçüncü kat Collector (ADR-0059).
* **Gateway'de erişim satırı:** `AccessLogFilter` istek başına tek INFO satırı (`http.request.method`,
  `http.response.status_code`, `url.path`, `http.route`, `event.duration`, `errorCode`, `user.id`), `tags: ["access"]`;
  yalnızca gateway'de açık (`reservation.logging.access-log=true`). Collector artık türü `tags`'tan türetir: `access`
  yeni `log_type`.
* **Build kuralları:** Error Prone `errorprone-slf4j` 0.1.29 (biçim dizgesi sabit, yer tutucu sayısı, `getMessage()`
  yasağı, logger private final); ArchUnit `NO_STANDARD_STREAMS` ve `LOGGING_GOES_THROUGH_SLF4J`; her serviste
  `StructuredLoggingIT` gerçek token'la bir 500 ve bir 404 üretir, yakalanan her satırı JSON Schema 2020-12'ye
  (`log-line.schema.json`, `networknt/json-schema-validator` 3.0.9) ve yasak anahtar/değer kalıplarına karşı denetler.

```text
platform-starter/.../logging/LogFields, EventOutcome, LogTypes, LogEvents, SecurityEvent     standardın sözlüğü
platform-starter/.../logging/SensitiveKeysJsonMembersCustomizer + META-INF/spring.factories  biçimleyici maskesi
platform-starter/.../logging/AccessLogFilter, ReservationLoggingAutoConfiguration,
                             ReservationRequestAttributes                                    erişim satırı (gateway)
platform-starter/.../security/SecurityEventLogger                                            OWASP adları, tags security
platform-starter/.../error/web/ReservationExceptionHandler, Problem*Handler/EntryPoint         setCause, errorCode isteğe
platform-starter/src/testFixtures/.../logging/log-line.schema.json, LogLineSchema,
                             LoggingScenarioController, AbstractStructuredLoggingIT             şema ve her servisin testi
platform-starter/src/testFixtures/.../test/LogLines                                          awaitFrom (erişim satırı yarışı)
platform-starter/src/integrationTest/.../logging/AccessLogIT, StructuredLoggingIT,
                             security/SecurityEventsIT                                       platformun kendi testleri
api-gateway/src/main/resources/application.yaml, src/integrationTest/.../AccessLogIT          erişim satırı açık ve test
infra/build-logic/.../reservation.error-prone.gradle.kts, infra/gradle/libs.versions.toml    errorprone-slf4j, json-schema-validator
infra/architecture-rules/.../ReservationArchitectureRules                                    iki yeni kural
infra/otel/collector.yaml, redaction-test.sh, redaction-test/sample.jsonl                    log_type tags'tan; access satırı
*-service/.../scheduling/*Job, SimulatedPaymentProvider, Redis*HoldStore, BookingService      event.action, getMessage() düzeltmeleri
```

## Öğrenilecekler

### Seviye, hata kodu değil davranış söyler

"Exception gördüm, ERROR yazayım" alışkanlığı alarmları anlamsızlaştırır: her 404 ve her iş kuralı reddi bir ERROR olursa
"ERROR sayısı" artık hiçbir şey söylemez. OpenTelemetry'nin kuralı basit: ERROR, **kodun ele almadığı** hatadır. Bu projede
bu, servisin döndürdüğü 5xx'tir ve bir kez, sınırda (`ReservationExceptionHandler`) yazılır. 4xx beklenen davranıştır,
DEBUG. Yedek yola düşmek (Redis kapalı, tablo okunuyor) WARN'dır: sistem çalışıyor ama birinin bakması gerekir.

### "Loglayıp yeniden fırlatma" ve `getMessage()`

Bir exception'ı loglayıp yeniden fırlatmak aynı iz için iki ERROR üretir; ya ele alınır ya fırlatılır. Loglanırken
exception **nesnesi** verilir (`setCause(ex)` ya da son argüman); Boot `error.type`, `error.message` ve
`error.stack_trace`'i kendisi yazar. `ex.getMessage()`'ı mesaja gömmek hem bu alanları kaybettirir hem mesajı değişken
yapar (gruplanamaz). `errorprone-slf4j`'nin `Slf4jDoNotLogMessageOfExceptionExplicitly` kuralı tam bunu yakalar: ilk
derleme 16 yer buldu.

### Mesaj gruplamanın anahtarı, alan sorgunun

"Booking b-1 expiry postponed, retry 3" diye 10 bin farklı mesaj olmaz; "Booking expiry postponed, payment still pending"
tek mesaj, `booking.id` ve `booking.expiry.retry` alan olur. Loki'de `message` ile gruplanır, alanla süzülür. Error
Prone'un `Slf4jFormatShouldBeConst` kuralı klasik API'de string birleştirmeyi derlemede durdurur; fluent API'de
(`LOG.atInfo().log("a" + b)`) göremez, orası şema ve incelemeye kalır (aşağıda "Kır ve gör").

### Olayın adı olur

"Ödeme kaç kez reddedildi?" sorusu mesaj metni aramasıyla kırılgandır (mesaj değişince sorgu bozulur). ECS'nin
`event.action` + `event.outcome` çifti bunu alan yapar: `event.action="payment.charge" and event.outcome="failure"`.
OpenTelemetry de 2026'da "olay, adı olan logdur" dedi; biçim aynı (küçük harf, nokta), geçiş ad değişikliğinden ibaret.
Güvenlik olaylarında ad uydurulmaz, OWASP'ın sözlüğü kullanılır: SIEM kuralları bu adları tanır.

### Biçimleyiciyi özelleştirmek: `StructuredLoggingJsonMembersCustomizer`

Spring Boot 4'ün ECS biçimleyicisi kapalı bir sınıf değil; `StructuredLoggingJsonMembersCustomizer<ILoggingEvent>`
`META-INF/spring.factories` ile bulunur ve `JsonWriter.Members`'a `applyingValueProcessor` eklenir: her alanın yolu ve
değeri işlemciden geçer, iç içe nesnelerde de (ölçüldü: `card.number` için üst ad `card` hassas sayılır ve nesnenin
tamamı `****` olur). Anahtar silinmez: "biri `password` yazmaya çalışmış" bilgisi logda kalır.

### Canonical log line

Stripe'ın "istek başına tek zengin satır" fikri: istek bittiğinde kim, hangi yol, hangi rota, kaç ms, hangi durum, hangi
hata kodu tek satırda. Her serviste değil yalnızca gateway'de: aynı istek iki kez yazılmaz, servisin kendi satırları iz
kimliğiyle bağlanır. Satır `finally` içinde yazılır: exception fırlasa da 500 ile çıkar. İnce nokta: 401'i güvenlik
zinciri yazıp hemen gönderir, filtre zinciri ondan sonra çözülür; testte satır istemci yanıtı aldıktan birkaç
milisaniye sonra çıkabilir (`LogLines.awaitFrom`).

### Şema, testin sözlüğüdür

`log-line.schema.json` standardın makinece okunur hali: zorunlu alanlar, `trace.id` 32 hex, `errorCode` deseni,
`user` nesnesinde yalnızca `id`, `tags` yalnızca `security`/`access`, ERROR ⇒ `error` zorunlu, `tags` ⇒
`event.action` zorunlu. Her servisin `StructuredLoggingIT`'i yakaladığı **bütün** satırları (Boot'un açılış satırları
dahil) şemaya vurur; standarda aykırı bir alan eklendiğinde yalnızca o servis değil, platformu kullanan beş servis
birden kırılır.

## Kendin dene

```bash
# 1. Bir servisi dev profiliyle aç (okunur log) ve JSON'u görmek için profilsiz:
cd inventory-service && ../gradlew bootRun --args='--spring.profiles.active='   # ECS JSON satırları

# 2. Maskeyi gör: herhangi bir satıra addKeyValue("password", "x") ekleyip çalıştırın; çıktı "password":"****".
#    Aynı satırı StructuredLoggingIT yakalarsa test kırılır (kat 1); biçimleyici yine maskeler (kat 2).

# 3. Erişim satırı: gateway'i açın, token'la bir istek atın; tek satır, tags ["access"], http.route "/api/v1/events/**".
curl -s -H "Authorization: Bearer $TOKEN" localhost:8080/api/v1/events/42 >/dev/null
# {"@timestamp":...,"message":"HTTP request completed","event":{"action":"http.request","outcome":"success","duration":...},
#  "http":{"request":{"method":"GET"},"response":{"status_code":404},"route":"/api/v1/events/**"},"url":{"path":"/api/v1/events/42"},
#  "user":{"id":"..."},"errorCode":"PLT-REQ-0404","tags":["access"],...}

# 4. Collector'ın türü tags'tan türettiğini gör (Docker gerekir):
bash infra/otel/redaction-test.sh          # 15 denetim; "tags access olan satır access" ve "iş olayı application kalır"

# 5. Loki'de (compose açıkken, Grafana http://localhost:3000 → Explore → Loki):
#    {log_type="access"} | json | http_route="/api/v1/bookings"
#    {log_type="security"} | json | event_action="authz_fail"
#    {log_type="application"} | json | event_action="payment.charge" | event_outcome="failure"
```

## Ölçüm

Yerelde, ayrı worktree'de (IDE'nin Gradle eklentisi `build-logic/build`'i bozuyor), platform önce, sonra sırayla:

| Proje | Birim | Entegrasyon | PIT | Not |
|---|---|---|---|---|
| platform-starter | 328 | 111 | - | yeni: `SensitiveKeysJsonMembersCustomizerTest` (parametreli), `AccessLogIT` (4), `StructuredLoggingIT` +1 (maske), `SecurityEventsIT` güncellendi |
| infra/architecture-rules | - | - | mutasyon yok | iki yeni kural; spotless biçimi düzeltildi |
| api-gateway | 67 | | - | yeni `AccessLogIT` (3: tek satır ve rota `/api/v1/events/**`, 401'de `errorCode`), `StructuredLoggingIT` (5) |
| inventory-service | 258 | | %99 | `StructuredLoggingIT` (5) |
| booking-service | 167 | | %100 | |
| payment-service | 151 | | %100 | |
| notification-service | 128 | | - | |

Sayılar `build` görevinin toplamı (birim + entegrasyon). Derleme: `errorprone-slf4j` ilk koşuda 16 `getMessage()`
buldu (platform 8, inventory 8), hepsi düzeltildi. `infra/otel/redaction-test.sh`: 15 denetim (önceki 11 + `tags`
security, `tags` access ve `http.route`, iş olayı `application` kalır, altyapı satırı); `infra/otel/validate.sh` geçerli.
Yeni bağımlılıklar kilitlendi (ADR-0058): dokuz `gradle.lockfile` (`errorprone-slf4j`, `json-schema-validator`,
`com.ethlo.time:itu`).


## Kır ve gör

Her deney gerçekten çalıştırıldı (geçici sınıf eklendi, komut koşuldu, sınıf silindi):

1. **Klasik API'de string birleştirme** (`LOG.info("Booking " + id + " expired")`, `LOG.warn("Failed: {} {}", id)`,
   `LOG.error("Failed: " + e.getMessage())`): `compileJava` üç hatayla durdu: `[Slf4jFormatShouldBeConst] SLF4J
   logging format should be constant value`, `[Slf4jPlaceholderMismatch] Count of placeholder (2) does not match with
   count of parameter (1)`, yine `Slf4jFormatShouldBeConst`. Kural derlemede çalışıyor.
2. **Fluent API'de aynı ihlal** (`LOG.atInfo().log("Booking " + id + " expired")`): `compileJava` **geçti** (exit 0).
   `errorprone-slf4j` yalnızca klasik `Logger` metotlarını görür; ADR-0060'ın "sınır" notu doğrulandı. Fluent API'de
   biçim dizgesi disiplini inceleme ve `StructuredLoggingIT`'in şemasına (mesaj alanı, yasak anahtar) kalır.
3. **`System.out.println`** bir platform sınıfında: platform `architectureTest` 12 kuraldan birini düşürdü: `ArchitectureTest > NO_STANDARD_STREAMS FAILED`. Kural bütün servislerde çalışır (architecture-rules).
4. **Logback'e doğrudan bağımlılık** (`((ch.qos.logback.classic.Logger) LoggerFactory.getLogger("x")).setLevel(...)`): `ArchitectureTest > LOGGING_GOES_THROUGH_SLF4J FAILED`. Tek istisna Boot'un JSON özelleştiricisini uygulayan sınıf (`SensitiveKeysJsonMembersCustomizer`), o `ILoggingEvent` tipini görmek zorunda.
5. **Yasak anahtar** (planlanan deney `addKeyValue("password", ...)` yerine gerçek bir vaka çıktı): `ReadinessWarmup`
   "Warmup finished" satırına `warmup.token` (boolean: token alındı mı) alanı koymuştu. Biçimleyici maskesi (kat 2)
   değeri `****` yaptı (`"warmup":{"millis":49,"token":"****",...}`), gateway'in `StructuredLoggingIT`'i (kat 1) anahtarı
   yakalayıp düştü: `[yasak anahtar] Expecting empty but was: ["warmup.token"]`. Alan `warmup.authenticated` oldu.
   İki kat da çalıştı; "token" kelimesi değer boolean olsa bile yasak: ad üzerinden koruma değer türüne bakmaz.


### Bulunanlar

* **Lettuce'un kapanış ERROR'u.** Servislerin `StructuredLoggingIT`'i ilk koşuda dörtte dört düştü: "bir hata, bir ERROR
  satırı" sayımı 3 buldu. Fazladan ikisi `io.netty.util.concurrent.DefaultPromise.rejectedExecution`'ın "Failed to submit a
  listener notification task. Event loop shut down?" satırları: aynı JVM'de önceki test context'i kapanırken Lettuce'un
  event loop'u kapanıyor, Netty bunu ERROR yazıyor. Test artık yalnızca isteğin izine bakıyor (hata yanıtındaki `traceId`
  ile `trace.id` eşleşen satırlar). Kütüphanenin ERROR'u standardın "ele alınmamış hata" tanımına uymuyor; Loki'de
  `logger=~"io.netty.*"` ile ayıklanabilir, seviyesini düşürmek bu adımda yapılmadı (gürültü yalnızca kapanışta).
* **Spring Boot'un açılış satırları test sınıfının adıyla.** `@SpringBootTest` "Starting StructuredLoggingIT using Java
  25..." satırını test sınıfının logger'ıyla yazar; `LoggerFactory.getLogger(getClass())` ile loglayan testler kendi
  satırı yerine bunu buluyordu. Fixture'daki logger artık `AbstractStructuredLoggingIT` sınıfının adıyla, platformun
  testi mesajla seçiyor.
* **Erişim satırı istemci yanıtından sonra çıkabiliyor.** 401'i güvenlik zinciri yazıp gönderir, filtre zinciri sonra
  çözülür; `AccessLogIT` ilk koşuda satırı bulamadı. `LogLines.awaitFrom` (en çok 2 s) eklendi.
* **`card.number` → `card` tamamı maskeli.** `applyingValueProcessor` iç içe nesnede önce üst adı görür: `card` hassas
  olunca `{"card":"****"}` yazılır, `number` hiç çıkmaz. Test buna göre düzeltildi; davranış ADR'de.
* **Spotless** uzun ArchUnit zincirini kırdı (`spotlessApply`); perl ile tek satırda yazılan Java'yı biçimlendirmeden
  bırakmamalı.
* **`lockAll` paralel düşüyor.** Kökten `lockAll` koşusunda `writeLocks-architecture-rules` Java exit 1 ile düştü; proje
  proje `dependencies --write-locks` çalıştı. Not ADR-0058'e güncelleme olarak eklenmedi (yerel araç davranışı), hafızada.

