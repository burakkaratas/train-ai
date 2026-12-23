---
status: "accepted"
date: 2026-12-20
decision-makers: [proje ekibi]
---

# Loglama standardı: seviye tablosu, sabit mesaj ve alanlar, adlandırılmış olaylar (iş noktalı, güvenlik OWASP), yasak alanlara üç kat, dört log türü; kurallar build'de (Error Prone, ArchUnit, JSON Schema)

## Bağlam ve Problem

ADR-0018 satırın **biçimini** verdi (ECS JSON, `errorCode`, `trace.id`, `user.id`), ADR-0059 satırı **taşıdı** (Collector,
Loki, `log_type`). Satırın **içeriğini** söyleyen bir kural yoktu. Kod tabanında bugün:

* Aynı tür olay farklı seviyelerde: 5xx ERROR (handler), Redis düşmesi WARN, bir yerde INFO ile `getMessage()`.
* Mesajlar karışık: İngilizce ("Quantity hold not written to Redis"), Türkçe ("Süresi geçen 3 tutma silindi"), veri
  mesajın içinde ("Sahte sağlayıcı: ödeme 1 600.00 TRY -> APPROVED"). Loki'de "kaç ödeme onaylandı" sorusu regex ister.
* Güvenlik olaylarının adları bizim uydurmamız (`authorization-denied`), sektör sözlüğünde yok.
* Hassas veriye karşı tek kat: Collector'ın regex'i (ADR-0059). Kod `addKeyValue("password", ...)` yazarsa satır JSON'a
  girer, Collector'a kadar gider.
* Kurallar yalnızca belgede: Error Prone ve ArchUnit loglama için hiçbir şey denetlemiyor; `System.out` serbest.

Araştırma ([Loglama yığını ve standartları](../research/loglama-yigini-ve-standartlari.md)) standardın küçük tutulmasını,
makine tarafından denetlenmesini ve KVKK/GDPR'ın "en aza indir" ilkesine oturmasını önerdi (issue #39).

## Karar Etkenleri

* **Küçük standart, makine denetimi.** Her kural ya derlemede, ya mimari testinde ya da `StructuredLoggingIT`'te kırılmalı;
  yalnızca belgede kalan kural yoktur.
* **Loki'de alanla sorgu.** "Bugün kaç `payment.charge` başarısız?" bir alan eşitliği olmalı, mesaj regex'i değil.
* **Bir hata, bir ERROR.** Alarm ERROR sayısına bağlanacak (step-06.4); ele alınmış durumlar ERROR üretmemeli.
* **Kişisel veri en aza** (KVKK m.4, GDPR m.5/1-c): yasak alanlar listeli, ihlal build'de ve çalışma zamanında yakalanmalı.
* **Servis kodu kütüphane görmez.** Biçim ve çıktı platformun işidir (ADR-0018); servis yalnızca SLF4J yazar.
* **Boot'un biçimleyicisiyle uyum.** `error.code` tuzağı (ADR-0018) yeni alanlarda tekrarlanmamalı.

## Değerlendirilen Seçenekler

**Seviye anlamı:** OpenTelemetry'nin exception kuralı (ERROR = ele alınmamış) · Log4j/Logback geleneği (her yakalanan
exception ERROR) · yalnızca INFO/ERROR.

**Olay adı:** ECS `event.action` + `event.outcome` · OpenTelemetry `event.name` · yalnızca mesaj metni.

**Güvenlik olayı adları:** OWASP Logging Vocabulary · kendi adlarımız (`authorization-denied`) · Spring Security'nin
olay sınıf adları.

**Log türü işareti:** SLF4J Marker → ECS `tags` · `event.category` alanı · ayrı logger adı (`security.*`).

**Hassas anahtar:** biçimleyicide maskele (Boot `StructuredLoggingJsonMembersCustomizer`) · biçimleyicide sil ·
yalnızca Collector (ADR-0059) · yalnızca kod incelemesi.

**Erişim logu:** gateway'de istek başına tek satır (Stripe "canonical log line") · Tomcat access log · her serviste
istek satırı · hiç.

**Build kuralları:** Error Prone `errorprone-slf4j` · Checkstyle regex · OpenRewrite tarifi · yalnızca inceleme.

**Satır doğrulama:** JSON Schema 2020-12 (`networknt/json-schema-validator` 3.x, Jackson 3) · elle `assertThat` zinciri ·
`json-sKema` (Kotlin).

## Karar

Standart altı maddedir; her maddenin denetçisi yanında.

### 1. Seviye tablosu (denetçi: `StructuredLoggingIT`, JSON Schema)

OpenTelemetry'nin kuralı: **ERROR, uygulama kodunun ele almadığı hatadır; WARN beklenen ve ele alınan olağan dışı durum;
DEBUG gerçek sorun göstermeyen exception.**

| Seviye | Ne zaman | Nerede | Örnek |
|---|---|---|---|
| ERROR | Ele alınmamış hata: servisin döndürdüğü **5xx**. **Bir kez, sınırda**; exception `setCause` ile (`error.*`) | `ReservationExceptionHandler` (ileride Kafka hata işleyicisi) | `PLT-SYS-0001`, `PLT-API-0002` |
| WARN | Ele alınmış ama izlenmesi gereken: yedek yola düşüldü (Redis kapalı, tablo okunuyor), güvenlik reddi, ısınma yarıda | Adapter'lar, `SecurityEventLogger`, `ReadinessWarmup` | "Quantity hold not written to Redis", `authz_fail` |
| INFO | İş yaşam döngüsü ve durum geçişi, anlamlı eylem başına bir satır; açılış, kapanış; erişim satırı | Use case ve adapter'lar, Quartz işleri, `AccessLogFilter` | `payment.charge`, `hold.purge` |
| DEBUG | Tanı ayrıntısı ve **beklenen 4xx**: doğrulama hatası, iş kuralı reddi, bulunamadı | `ReservationExceptionHandler` (4xx), eşzamanlılık çevirisi | `INV-BUS-0013`, `PLT-REQ-0404` |
| TRACE | Payload düzeyi; paylaşılan hiçbir ortamda açık değil | - | - |

Exception **ya ele alınır ya fırlatılır, ikisi birden değil**: loglayıp yeniden fırlatmak aynı iz için iki ERROR üretir.
Exception loglanırken **nesnenin kendisi** verilir (`setCause(ex)` ya da son argüman); `ex.getMessage()` mesaja yazılmaz:
Boot onu `error.message`'a, yığın izini `error.stack_trace`'e (8 KB, kök neden önce; ADR-0018) kendisi koyar. ERROR satırı
`error` nesnesi olmadan geçersizdir (şema).

### 2. Mesaj sabit, veri alanda (denetçi: Error Prone `Slf4jFormatShouldBeConst`, `Slf4jPlaceholderMismatch`)

Mesaj **İngilizce, sabit bir şablondur** ve gruplamanın anahtarıdır ("Request failed with status {}"). Sorgulanacak
her değer `addKeyValue` (ya da MDC) ile ayrı alana yazılır; yer tutucu yalnızca okunurluk içindir, mesaja gömülü değer
sorgulanmaz. Loglar çevrilmez (ADR-0017); Türkçe mesajlar bu adımda İngilizceye çevrildi (10 satır). Döngüde ya da öğe
başına N satır yazılmaz: tek özet satır (`purged: 3`) ya da metrik (step-06.4).

```java
LogEvents.event(LOG.atInfo(), "hold.purge", EventOutcome.SUCCESS)
        .addKeyValue("purged", purged)
        .log("Expired range and quantity holds purged");
```

### 3. Adlandırılmış olaylar (denetçi: şema `event.action` deseni; `SecurityEvent` enum'u)

* **İş olayı:** `event.action` küçük harfli ve noktalı, `<varlık>.<eylem>`: `payment.charge`, `payment.refund`,
  `hold.purge`, `booking.provider-backfill`, `idempotent-request.purge`. `event.outcome`: `success` / `failure` /
  `unknown`. Biçim OpenTelemetry'nin `event.name` örnekleriyle aynı; OTel Mart 2026'da span event'lerini bırakıp
  "olay, adı olan logdur" dedi, geçiş ad değişikliğinden ibaret kalır. Yardımcı: platform `LogEvents.event(...)`.
* **Güvenlik olayı:** OWASP Logging Vocabulary'nin adı aynen: `authz_fail` (token'sız istek ve yetmeyen rol),
  `authn_login_fail` (geçersiz token: imza, süre, `iss`, `aud`). Sözlükte "geçersiz token" diye ayrı bir olay yok;
  kaynak sunucuya token sunmak bu projenin "login"idir, `authn_login_fail` onu karşılar. OWASP `authz_fail` için CRITICAL
  önerir; burada **WARN**: korunan yola token'sız gelen her istek (tarayıcı, bot, yanlış yapılandırılmış istemci) bu
  olayı üretir, CRITICAL anlamsızlaşır; alarm eşiği Grafana'da sayıyla kurulur. `SecurityEvent.AUTHZ_FAIL.warn(LOG)`
  işareti, adı ve sonucu birlikte koyar; servis kodu ad yazmaz. İleride: `excess_rate_limit_exceeded` (step-12),
  `input_validation_fail` (yalnızca güvenlik anlamı taşıyan doğrulama; sıradan 400 değil).
* **Boot'un biçimleyicisi `event` yazmıyor:** jar'daki `ElasticCommonSchemaStructuredLogFormatter`'ın sabitleri
  `@timestamp`, `log`, `level`, `logger`, `process`, `pid`, `thread`, `name`, `service`, `message`, `error`, `type`,
  `stack_trace`, `tags`, `ecs`, `version`; `event` yok. `event.action` iç içe `"event":{"action":...}` olarak çıkıyor
  (`SecurityEventsIT`). ADR-0018'in `error.code` tuzağı bu adlar için geçerli değil; `error.*` ve `log.*` altına
  kendi alanımız yine konmaz (`LogFields` Javadoc'u).

### 4. Alan sözlüğü ve yasak alanlar (denetçi: `SensitiveKeysJsonMembersCustomizer`, `LogLineSchema`, Collector)

| Alan | Kaynak | Not |
|---|---|---|
| `@timestamp`, `log.level`, `log.logger`, `message`, `service.name`, `ecs.version`, `process.*` | Boot | zorunlu (şema) |
| `trace.id`, `span.id` | MDC (ADR-0018; OpenTelemetry bağlamından, ADR-0061) | 32 / 16 hex |
| `user.id` | `UserLogContextFilter` | yalnızca `sub` (UUID); `user` nesnesinde başka alan yok (şema `additionalProperties: false`) |
| `errorCode` | handler, güvenlik yazıcıları | `^[A-Z]{3}-[A-Z]{3}-[0-9]{4}$`, yanıttakiyle aynı |
| `event.action`, `event.outcome`, `event.duration` | `LogEvents`, `SecurityEvent`, `AccessLogFilter` | duration nanosaniye |
| `error.type`, `error.message`, `error.stack_trace` | Boot, `setCause` | ERROR'da zorunlu |
| `tags` | SLF4J Marker (`LogTypes`) | yalnızca `security`, `access` |
| `http.request.method`, `http.response.status_code`, `http.route`, `url.path` | `AccessLogFilter` | `http.route` OpenTelemetry adı |
| `<varlık>.<alan>` (`booking.id`, `payment.amount`, `purged`) | servis kodu | skaler: kimlik, enum, sayı, süre |

**Yasak:** parola, token (erişim, yenileme, Bearer başlığı), çerez, API anahtarı, kart numarası / CVV / PAN, IBAN,
e-posta, adres, telefon; entity, DTO, istek gövdesi ve başlık haritası bütünüyle. Kişisel veri yerine kimlik (`user.id`).
Savunma üç kat:

1. **Kod:** `LogLineSchema.sensitiveKeys` her satırın her derinliğinde bu adları arar (`password`, `cardNumber`,
   `http.request.headers.authorization`...; parçalara bölerek, büyük-küçük harf ve ayırıcıdan bağımsız) ve
   `StructuredLoggingIT` kırılır; değer kalıpları (kart, IBAN, e-posta, `Bearer ...`) satırın tamamında aranır.
2. **Biçimleyici:** `SensitiveKeysJsonMembersCustomizer` (Boot `StructuredLoggingJsonMembersCustomizer`,
   `spring.factories`) aynı adlı alanın değerini `****` yapar; anahtar silinmez, deneme görünür kalır. Yalnızca JSON
   biçiminde çalışır: `dev`'in okunur satırında maske yok, oraya kişisel veri yazmamak kodun kuralıdır (kat 1).
3. **Collector:** ADR-0059'un `redaction` işlemcisi mesaj metnindeki kart, IBAN, e-posta ve Bearer kalıplarını maskeler
   (anahtar değil değer; ilk iki kat anahtara bakar).

Exception mesajı loga girer (`error.message`): mesaja parola ya da kişisel veri koymamak kodun kuralı (ADR-0018'in notu
artık standart maddesi); `payment-service` PAN, CVV ve sağlayıcı sırrını DEBUG'da bile yazmaz.

### 5. Dört log türü, bir "log değil" (denetçi: `LogTypes` işareti → Collector `log_type`)

| Tür | İşaret | Ne | Nerede | Saklama (ADR-0059 §6) |
|---|---|---|---|---|
| Uygulama | yok | tanı satırları, iş olayları | Loki `log_type="application"` | 14 gün yerel; üretim önerisi 30 gün |
| Güvenlik | `tags: ["security"]` | `SecurityEvent` satırları | `log_type="security"` | 30 gün yerel; PCI kapsamındaysa 12 ay (10.5.1; yalnızca ikincil kaynakla doğrulandı) |
| Erişim | `tags: ["access"]` | gateway'in istek başına tek satırı | `log_type="access"` | uygulama ile aynı |
| Altyapı | yok (compose etiketi) | PostgreSQL, Redis, Keycloak... | `log_type="infra"` | uygulama ile aynı |
| **Denetim kaydı** | **log değil** | kim neyi değiştirdi (görevli, yönetici) | servisin veritabanı, iş işlemiyle aynı transaction (step-14.10) | yıllar, iş ve hukuk kuralıyla |

Collector türü artık `event.action`'ın varlığından değil `tags`'tan türetir (ADR-0059 güncellendi): iş olayları da
`event.action` taşır, güvenlik akışına düşmemeli. KVKK'da loga özgü bir saklama süresi yok; Kurul 2024/2196 kararında
"gerekli log kayıtlarına ulaşılamaması"nı eksiklik saydı: log hem tutulur hem süresi dolunca silinir (OWASP: ne erken ne
geç). Kullanıcı UUID'si takma addır, yine kişisel veridir; sınırlı saklama silme talebini süreyle karşılar.

**Erişim satırı** (`AccessLogFilter`, yalnızca gateway: `reservation.logging.access-log=true`): istek bitince, `finally`
içinde, INFO; `http.request.method`, `http.response.status_code`, `url.path` (sorgu dizgesi yok), `http.route`
(gateway'de rotanın deseni `/api/v1/events/**`, MVC'de şablon), `event.duration`, varsa `errorCode` (handler ve
401/403 yazıcıları isteğin özniteliğine koyar) ve `user.id` (filtre MDC'yi kapattığı için istek özniteliğinden).
`/actuator/**` yazılmaz. Servislerde kapalı: aynı istek iki kez yazılmaz, servisin satırları izle bağlanır.

### 6. Build kuralları (denetçi: derleme ve `architectureTest`)

* **Error Prone `errorprone-slf4j` 0.1.29** (build-logic `reservation.error-prone`, Java 25 ve Error Prone 2.53 ile
  denendi): `Slf4jFormatShouldBeConst` (string birleştirme, `String.format`), `Slf4jPlaceholderMismatch`,
  `Slf4jSignOnlyFormat`, `Slf4jDoNotLogMessageOfExceptionExplicitly`, `Slf4jLoggerShouldBePrivate`,
  `Slf4jLoggerShouldBeFinal` ERROR; `Slf4jLoggerShouldBeNonStatic` kapalı (logger'larımız static). İlk derleme 16 yer
  buldu (hepsi `getMessage()`), düzeltildi. **Sınır:** eklenti yalnızca klasik API'yi (`LOG.warn(...)`) görür; fluent
  API'deki (`LOG.atWarn().log(...)`) ihlali yakalamaz, orası `StructuredLoggingIT`'in şemasına ve incelemeye kalır.
* **ArchUnit** (`infra/architecture-rules`): `NO_STANDARD_STREAMS` (`System.out`/`err`), `LOGGING_GOES_THROUGH_SLF4J`
  (Logback, Log4j, Commons Logging, JUL'a bağımlılık yok; tek istisna Boot'un JSON özelleştiricisini uygulayan sınıf),
  var olan `NO_JAVA_UTIL_LOGGING`. Platform-starter'ın `ArchitectureTest`'i de çalıştırır.
* **`StructuredLoggingIT`** (her serviste, `AbstractStructuredLoggingIT`): gerçek Keycloak token'ıyla bir 500 ve bir
  404 üretir (`LoggingScenarioController`, yalnızca testin context'inde); bir hata tam bir ERROR satırı (kod, iz,
  kullanıcı, sabit mesaj), 4xx ERROR üretmez; yakalanan **her** satır JSON Schema 2020-12'ye uyar
  (`logging/log-line.schema.json`), yasak anahtar ve yasak değer kalıbı taşımaz.

**Açık soru kapandı:** prod'da `loggers` actuator ucu açılmaz. `dev`'de zaten açık (ADR-0045); üretimde seviye Helm
values ile değişir ve rollout gerektirir. Çalışırken seviye değiştirme ihtiyacı doğarsa yönetim portu ve `ADMIN` koşuluyla
ayrı bir ADR.

### Ne nerede?

| Ne | Nerede |
|---|---|
| Alan adları, sonuç, işaretler, olay yardımcısı | platform-starter `logging/LogFields`, `EventOutcome`, `LogTypes`, `LogEvents` |
| Güvenlik olayları (OWASP) | platform-starter `logging/SecurityEvent`; kullanan `security/SecurityEventLogger` |
| Hassas anahtar maskesi | platform-starter `logging/SensitiveKeysJsonMembersCustomizer`, `META-INF/spring.factories` |
| Erişim satırı | platform-starter `logging/AccessLogFilter`, `ReservationLoggingAutoConfiguration`, `ReservationRequestAttributes`; api-gateway `application.yaml` |
| Hata kodunun isteğe yazılması | platform-starter `error/web/ReservationExceptionHandler`, `ProblemAuthenticationEntryPoint`, `ProblemAccessDeniedHandler` |
| Şema ve denetim yardımcısı | platform-starter testFixtures `logging/log-line.schema.json`, `LogLineSchema`, `LoggingScenarioController`, `AbstractStructuredLoggingIT` |
| Error Prone eklentisi | build-logic `reservation.error-prone.gradle.kts`; katalog `errorprone-slf4j` |
| ArchUnit kuralları | architecture-rules `ReservationArchitectureRules` |
| Collector türü | `infra/otel/collector.yaml` (`tags` → `log.type`), `redaction-test/sample.jsonl` |

### Sonuçlar

* İyi: "kaç `payment.charge` başarısız" bir alan sorgusu; ERROR sayısı alarm için anlamlı; güvenlik akışı yalnızca
  güvenlik olayı taşır.
* İyi: her kuralın bir denetçisi var; kuralı bilmeyen de build'den öğrenir.
* İyi: hassas anahtara üç kat; ikinci kat kodun hatasını üretimde de yakalar.
* Kötü: `errorprone-slf4j` fluent API'yi görmüyor; biçim dizgesi kuralı orada yalnızca incelemeyle.
* Kötü: her servisin `StructuredLoggingIT`'i artık Keycloak ister ve kendi context'ini açar (`@Import`): servis başına
  bir uygulama açılışı daha.
* Kötü: WARN'daki exception de yığın izi taşır (8 KB'a kadar); Redis kapalıyken her çağrı bir iz yazar. Kabul edildi:
  nadir ve tanı için değerli; gürültü olursa `Slf4jDoNotLogMessageOfExceptionExplicitly` kuralı korunarak WARN'da
  `error.type` alanı tartışılır.
* Dikkat: `dev`'in okunur satırında maske yok; geliştirici yerelde kişisel veri görürse bu kat 1'in ihlalidir.

### Doğrulama

Ölçümler step-06.3'ün yerel koşusundan (ayrıntı ve komutlar `arch/steps/step-06.3.md`). CI: ilk koşu (14f5054) `spotlessJavaCheck`'te düştü (yerelde `build` değil `compileAll test integrationTest` koşulmuştu); biçim düzeltmeleri a93e340 ve 43d64dc, koşu 50612845411 yeşil (build, image, smoke, kind).

| Denetçi | Sonuç |
|---|---|
| Error Prone `errorprone-slf4j` 0.1.29 (altı kural ERROR) | ilk derleme 16 `getMessage()` buldu (platform 8, inventory 8), düzeltildi; kır ve gör: klasik API'de birleştirme ve yer tutucu sayısı derlemeyi durdurdu, fluent API'de geçti (sınır belgelendi) |
| ArchUnit `NO_STANDARD_STREAMS`, `LOGGING_GOES_THROUGH_SLF4J` | platform `architectureTest` 12 kural; `System.out.println` ve Logback'e doğrudan erişim denemeleri ilgili kuralı düşürdü |
| JSON Schema (`log-line.schema.json`, networknt 3.0.9) + yasak anahtar/değer | her serviste `StructuredLoggingIT` 5 test; gerçek vaka: `warmup.token` alanı yasak anahtar olarak yakalandı (kat 1), değeri biçimleyici zaten `****` yapmıştı (kat 2) |
| `SensitiveKeysJsonMembersCustomizer` | parametreli birim testi + `StructuredLoggingIT.sensitiveKeysAreMaskedByTheFormatter` (MDC ve `addKeyValue`, iç içe `card`) |
| `AccessLogFilter` | platform `AccessLogIT` 4, gateway `AccessLogIT` 3 (tek satır, `http.route` `/api/v1/events/**`, 401'de `errorCode` PLT-SEC-0001, `/actuator` yazılmaz) |
| `SecurityEvent` (OWASP adları, `tags`) | `SecurityEventsIT`: `authz_fail` ve `authn_login_fail`, `tags: ["security"]`, `event.outcome: failure` |
| Collector `log_type` `tags`'tan | `redaction-test.sh` 15 denetim geçti (security, access + `http.route`, iş olayı application kalır) |
| Testler | platform 328 birim + 111 entegrasyon; gateway 67; inventory 258 (PIT %99); booking 167 (%100); payment 151 (%100); notification 128 |


## Seçeneklerin Artı ve Eksileri

### OpenTelemetry seviye kuralı (seçilen)

* İyi: yazılı, araçtan bağımsız bir kaynak; "ele alınmamış = ERROR" alarmı anlamlı kılar.
* Kötü: alışkanlığa ters; yakalanan her exception'ı ERROR yazan kod gözden geçirilir.

### Her yakalanan exception ERROR

* Kötü: Redis kapalıyken dakikada yüzlerce ERROR, gerçek hata gömülür.

### ECS `event.action` + `event.outcome` (seçilen) · OTel `event.name`

* İyi: ADR-0018'in şemasıyla aynı; Boot'un biçimleyicisiyle çakışmıyor (ölçüldü).
* Kötü: OTel'in adı `event.name`; Collector'da yeniden adlandırma gerekebilir. Değer biçimi aynı tutuldu.

### OWASP Logging Vocabulary (seçilen) · kendi adlarımız · Spring'in sınıf adları

* İyi: sektör sözlüğü; SIEM kuralları ve ekipler arası dil ortak.
* Kötü: seviyeleri (CRITICAL) bu projeye uymuyor, sapma belgelendi; "geçersiz token" için ayrı ad yok.
* Kendi adlarımız: kimse bilmez. Spring sınıf adları: kütüphane değişince ad değişir.

### SLF4J Marker → `tags` (seçilen) · `event.category` · ayrı logger

* İyi: SLF4J'nin kendi kavramı; Boot `tags` dizisine yazar; Collector tek koşulla okur; iş olayları etkilenmez.
* `event.category`: ECS'nin değer listesi (`authentication`, `iam`, `web`) yetki reddini tam karşılamıyor. Ayrı logger:
  sınıf adıyla çakışır, `log.logger` anlamını yitirir.

### Biçimleyicide maskele (seçilen) · sil · yalnızca Collector

* İyi: değer JVM'den çıkmaz; anahtar görünür kalır, test ve inceleme yakalar.
* Sil: deneme görünmez olur, kural öğrenilmez. Yalnızca Collector: değer dosyaya yazılmış olur; `docker logs` ve `dev`
  için geç.

### Gateway'de canonical log line (seçilen) · Tomcat access log · her serviste

* İyi: istek başına bir satır, `errorCode` ve `user.id` ile; Tomcat'in satırı metin, JSON değil, alanlarımız yok.
* Her serviste: aynı istek beş kez; servislerin satırları zaten izle bağlı.

### `errorprone-slf4j` (seçilen) · Checkstyle regex · OpenRewrite

* İyi: derlemede, AST üzerinde; `String.format` ve birleştirmeyi tek kuralla.
* Kötü: fluent API dışarıda; son sürüm Haziran 2025 (0.1.29), Error Prone ile sürüm bağı yok, 2.53'te çalıştı.
* Checkstyle regex kırılgan; OpenRewrite düzeltir ama denetlemez.

### JSON Schema, `networknt/json-schema-validator` 3.0.9 (seçilen) · elle assert · `json-sKema`

* İyi: şema dosyası okunur bir sözleşme; 3.x Jackson 3 (`tools.jackson`) üzerinde, Boot 4 ile aynı; yalnızca
  testFixtures'ta.
* Elle assert: her alan için ayrı test, şema değişince dağınık. `json-sKema`: Kotlin bağımlılığı.

## Ek Bilgiler

* **Güncelleme (2026-12-20, [ADR-0061](0061-opentelemetry-sdk-micrometer-kaldirma.md)):** alan sözlüğündeki `trace.id` ve
  `span.id`'nin kaynağı Micrometer MDC değil, platformun OpenTelemetry bağlam sarmalayıcısı; erişim satırı iz filtresinin
  içinde yazıldığı için `trace.id`'yi taşımaya devam eder. ArchUnit'e `NO_MICROMETER` eklendi.
* **ADR-0018 güncellendi:** "exception mesajına kişisel veri koymamak kodun sorumluluğu" notu standart maddesi oldu;
  `error.code` tuzağının `event` için geçerli olmadığı ölçüldü.
* **ADR-0043 güncellendi:** güvenlik satırlarının adı `authorization-denied` / `authentication-failed` yerine OWASP'ın
  `authz_fail` / `authn_login_fail`; satır `tags: ["security"]` taşır.
* **ADR-0059 güncellendi:** Collector `log.type`'ı `event`'ten değil `tags`'tan türetir; `access` türü eklendi.
* **Kapsam dışı:** denetim kaydı (step-14.10), `excess_rate_limit_exceeded` (step-12), Kafka tüketicisinin ERROR'u
  (step-08.2), Logback `DuplicateMessageFilter` ve Collector'da log örnekleme (hacim sorun olursa), `logback-scoped-mdc`
  (ADR-0018 notu, step-09).
* **AWS'de:** standart değişmez; CloudWatch Logs Insights alanları (`log.level`, `event.action`) ECS adlarıyla okur,
  `log_type` CloudWatch'ta log grubu ayrımı olur.
* **İlgili kararlar:** ADR-0016 (hata modeli), ADR-0017 (loglar çevrilmez), ADR-0018 (ECS JSON), ADR-0043 (güvenlik
  olayları), ADR-0045 (`dev`'de `loggers` ucu), ADR-0059 (Collector, Loki, saklama), ADR-0009 (Error Prone), ADR-0010
  (ArchUnit).
* **Kaynaklar:**
  * [OpenTelemetry: Semantic conventions for exceptions in logs](https://opentelemetry.io/docs/specs/semconv/exceptions/exceptions-logs/)
  * [OpenTelemetry: Deprecating span events (2026)](https://opentelemetry.io/blog/2026/deprecating-span-events/)
  * [ECS: Event fields](https://www.elastic.co/docs/reference/ecs/ecs-event), [ECS: Base fields (`tags`)](https://www.elastic.co/docs/reference/ecs/ecs-base)
  * [OWASP Logging Vocabulary Cheat Sheet](https://cheatsheetseries.owasp.org/cheatsheets/Logging_Vocabulary_Cheat_Sheet.html),
    [OWASP Logging Cheat Sheet](https://cheatsheetseries.owasp.org/cheatsheets/Logging_Cheat_Sheet.html)
  * [Stripe: Canonical log lines](https://stripe.com/blog/canonical-log-lines)
  * [Spring Boot 4.2: Structured logging (customizer, `include`/`exclude`)](https://docs.spring.io/spring-boot/reference/features/logging.html#features.logging.structured),
    `JsonWriter.Members#applyingValueProcessor` (spring-boot 4.2.0)
  * [errorprone-slf4j](https://github.com/KengoTODA/errorprone-slf4j), [findbugs-slf4j kuralları](https://github.com/KengoTODA/findbugs-slf4j)
  * [ArchUnit GeneralCodingRules](https://www.javadoc.io/doc/com.tngtech.archunit/archunit/latest/com/tngtech/archunit/library/GeneralCodingRules.html)
  * [networknt/json-schema-validator](https://github.com/networknt/json-schema-validator), [JSON Schema 2020-12](https://json-schema.org/draft/2020-12)
  * [PCI DSS 10.5.1 (ikincil kaynak)](https://withpci.pages.dev/requirements/10/10.5/10.5.1),
    [KVKK Kurul kararları özeti (2024/2196)](https://www.erdem-erdem.av.tr/uploads/file/kisisel-verileri-koruma-kurulu-kararlarinda-one-cikanlar.pdf),
    [GDPR m.4/5, m.5/1-c](https://eur-lex.europa.eu/eli/reg/2016/679/oj)

**Güncelleme (2026-12-23, [ADR-0077](0077-gateway-hiz-siniri-devre-kesici-sureler.md)):** `excess_rate_limit_exceeded` geldi (`SecurityEvent`): WARN, `tags:
["security"]`, çağıran başına pencerede bir satır; alanlar `rate_limit.policy`, `rate_limit.limit` ve MDC'den `user.id`.
