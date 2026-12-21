---
status: "accepted"
date: 2026-12-15
decision-makers: [proje ekibi]
---

# Logları ECS JSON yaz: Spring Boot'un yerleşik biçimi, yerelde okunur satır; satırda iz, hata kodu ve yalnızca kullanıcının UUID'si

## Bağlam ve Problem

step-01.17 ve 01.18'de her hata yanıtı bir `errorCode` ve bir `traceId` taşıyor (ADR-0016, ADR-0017). Kullanıcı destek
ekibine ekran görüntüsünü gönderdiğinde bu iki değer elde. Ama loglar hâlâ Spring Boot'un varsayılan satırı:

```text
2026-12-15T09:47:52.046+03:00 ERROR 48648 --- [inventory-service] [nio-8081-exec-1] [4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7] c.t.p.e.w.ReservationExceptionHandler : Request failed with status 500: ...
java.lang.IllegalStateException: ...
	at com.reservation.inventory...
	(120 satır daha)
```

Bu satırla üç soru zor yanıtlanır:

1. **"PLT-SYS-0001 hatası bugün kaç kez oldu?"** Kod mesajın içinde bile değil; yanıttaydı, logda yok.
2. **"Bu traceId'li isteğin beş servisteki bütün satırları?"** İz kimliği köşeli parantez içinde bir metin parçası. Log
   aracı (step-06'da Loki) onu ancak her servis için ayrı bir regex'le çıkarır.
3. **"Bu kullanıcının dünkü hataları?"** Satırda kullanıcı yok.

Ayrıca yığın izi çok satırlı. Log toplayıcı her satırı ayrı bir olay sayar, bir hata 120 olaya bölünür.

Çözüm, satırı **alanlarıyla** yazmak: bir satır bir JSON nesnesi, sorgu da alan üzerinden (`errorCode="PLT-SYS-0001"`).
Karar verilecekler:

* Hangi JSON şeması: ECS, Logstash, GELF ya da OpenTelemetry?
* Hangi kütüphane: Spring Boot'un yerleşik desteği mi, `logstash-logback-encoder` mı?
* Geliştirici makinesinde de mi JSON?
* Satıra kullanıcının ne kadarı girer: UUID mi, kullanıcı adı mı, e-posta mı?

## Karar Etkenleri

* **Beş projede aynı alanlar.** Loki'de tek sorgu bütün servislerde çalışmalı; servis kendi biçimini seçmemeli.
* **Yanıttaki değerler logda aynı adla.** Kullanıcının elindeki `errorCode` ve `traceId` logda aranabilmeli.
* **Az bağımlılık.** Boot'un kendi çözümü yetiyorsa ek kütüphane yok (ADR-0013, 0015 ile aynı ilke).
* **Okunabilirlik.** Geliştirici terminalde JSON okumak zorunda kalmamalı. Ama üretimde biçim unutulamamalı.
* **Kişisel veri en aza** (KVKK m.4, GDPR m.5/1-c): loga yalnızca sorunu bulmak için gereken girer.
* **Sınanabilir.** Biçim bir testle denetlenmeli; bir alanın kaybolduğu build'de görülmeli.

## Değerlendirilen Seçenekler

**Şema:**

* ECS (Elastic Common Schema)
* Logstash JSON
* GELF (Graylog)
* OpenTelemetry log veri modeli (OTLP ile gönderim)

**Kütüphane:**

* Spring Boot yerleşik yapılandırılmış loglama (`logging.structured.*`)
* `logstash-logback-encoder`
* Kendi `logback-spring.xml`'imiz

**Ne zaman JSON:**

* Varsayılan JSON, `local` profilinde okunur satır
* Varsayılan okunur satır, `json` profilinde JSON
* Her zaman JSON

**Kullanıcı:**

* Yalnızca token'ın `sub`'ı (UUID)
* `sub` ve kullanıcı adı
* Hiçbiri

## Karar

**Şema ECS, kütüphane Spring Boot'un kendisi; varsayılan JSON, `bootRun`'da okunur satır. Satırda kullanıcının yalnızca
UUID'si.**

**Varsayılanlar** (`LoggingDefaultsEnvironmentPostProcessor`, platform-starter, beş projeye birden):

```properties
logging.structured.format.console=ecs
# Yığın izi kök nedenden başlar ve 8 KB'ta kesilir (JDK'nın "... 42 more" kısaltması Boot'ta zaten varsayılan).
logging.structured.json.stack-trace.root=first
logging.structured.json.stack-trace.max-length=8192
# Micrometer MDC'ye traceId/spanId yazar; ECS'deki adları trace.id/span.id.
logging.structured.json.rename[traceId]=trace.id
logging.structured.json.rename[spanId]=span.id
```

Bu kaynak **en düşük önceliğe** eklenir (`addLast`). Servisin `application.yaml`'ı, ortam değişkeni ya da komut satırı
her zaman üstün gelir. `local` profili etkinse yalnızca ilk satır (`format.console=ecs`) eklenmez ve Boot'un okunur
satırı kalır. Diğerleri yine eklenir: geliştirici yerelde JSON'u açarsa (`--logging.structured.format.console=ecs`)
üretimdekiyle aynı alan adlarını görür. İlk denemede bütün kaynak atlanıyordu ve yerel JSON'da `trace.id` yerine
`traceId` çıkıyordu.

**`bootRun` = `local`** (build-logic, `reservation.spring-boot-service`): `spring.profiles.default=local`. Bu "default"
profil: `--spring.profiles.active=...` verilince devreden çıkar ve log JSON olur. Jar'ı (`java -jar`), container'ı ve
testleri bu ayar etkilemez, onlar JSON yazar. Testler de üretimdeki biçimi görür.

**Bir satır** (platform-starter'ın `StructuredLoggingIT` testinde yakalanan, kısaltılmış):

```json
{
  "@timestamp": "2026-12-15T06:51:15.558231600Z",
  "log": {"level": "ERROR", "logger": "com.reservation.platform.error.web.ReservationExceptionHandler"},
  "process": {"pid": 24612, "thread": {"name": "http-nio-auto-1-exec-1"}},
  "service": {"name": "inventory-service"},
  "message": "Request failed with status 500: ...",
  "user": {"id": "47c20268-4b87-4149-a6e1-5bba9e4e524f"},
  "trace.id": "4bf92f3577b34da6a3ce929d0e0e4736",
  "span.id": "af77260d48cbb0de",
  "errorCode": "PLT-SYS-0001",
  "error": {"type": "java.lang.IllegalStateException", "message": "...", "stack_trace": "...(en çok 8192 karakter)..."},
  "ecs": {"version": "8.11"}
}
```

Alanların kaynağı:

| Alan | Nereden |
|---|---|
| `service.name` | `spring.application.name` (Boot kendisi ekler) |
| `trace.id`, `span.id` | Micrometer Tracing'in MDC'si (ADR-0016), yeniden adlandırılmış. Yanıttaki `traceId` ile aynı değer |
| `user.id` | `UserLogContextFilter`: token'ın `sub`'ı, MDC'ye konur |
| `errorCode` | `ReservationExceptionHandler`: SLF4J'nin `addKeyValue`'su. Yanıttaki alanla aynı ad |
| `error.*` | Exception'ın kendisi; yığın izi tek bir alan, satır tek kalır |

**`user.id`** (`UserLogContextFilter`): güvenlik zincirinde `BearerTokenAuthenticationFilter`'dan hemen sonra.
Controller'ın, servisin ve hata işleyicinin her satırı onu taşır. İstek bitince MDC'den silinir
(`MDC.putCloseable`): thread başka isteğe geçince eski kullanıcı loga sızmaz. Bean değildir, yoksa Boot onu bir de
servlet filtresi olarak kaydederdi.

**`errorCode`, `error.code` değil:** ECS'de hata kodu için `error.code` alanı var. Ama Boot'un ECS biçimleyicisi
exception'ı `error` nesnesine yazıyor; anahtar-değer çiftindeki `error.code` aynı adı ikinci kez yazmaya kalkıyor.
Sonuç ölçüldü: `IllegalStateException: The name 'error' has already been written`, Logback **satırı hiç yazmıyor**. Hata
yalnızca stderr'deki Logback durum mesajında görünüyor. Bu yüzden alan, yanıttakiyle aynı adı taşıyor: `errorCode`.
Bu bir ECS alanı değil, kendi alanımız. Büyük harf ECS'nin hiçbir alanıyla çakışmaz.

**Noktalı anahtar ve iç içe nesne birlikte:** `rename` çıktısı `"trace.id"` (noktalı anahtar), MDC'nin `user.id`'si
`"user":{"id"}` (iç içe). ECS iki yazımı da tanır; Elasticsearch noktalı anahtarı iç içe nesneye açar, Loki'nin `json`
ayrıştırıcısı ikisini de `trace_id`, `user_id` etiketine çevirir. Testlerdeki `LogLines.text(line, "user.id")` ikisini
de okur.

### Ne nerede?

| Ne | Nerede |
|---|---|
| Biçim varsayılanları | platform-starter `logging/LoggingDefaultsEnvironmentPostProcessor` |
| Kullanıcı alanı | platform-starter `logging/UserLogContextFilter`, `security/ReservationSecurityAutoConfiguration` |
| Hata kodu alanı | platform-starter `error/web/ReservationExceptionHandler` |
| `bootRun` = `local` | build-logic `reservation.spring-boot-service.gradle.kts` |
| Her servisin testi | platform-starter testFixtures `AbstractStructuredLoggingIT`, her projede `StructuredLoggingIT` |
| İstek satırının testi | platform-starter `integrationTest` `logging/StructuredLoggingIT` (gerçek Keycloak token'ı) |

### Sonuçlar

* İyi: üç soru alanla yanıtlanır. `errorCode`, `trace.id`, `user.id` beş serviste aynı adla aynı yerde.
* İyi: hata tek satır, en çok ~9 KB. Kök neden ilk satırda.
* İyi: ek kütüphane yok. Boot sürümüyle birlikte gelir.
* İyi: profil unutulsa bile üretimde JSON çıkar; yanlış varsayılan okunur satır olurdu.
* Kötü: ECS'nin `error.code` alanı kullanılamıyor (yukarıda). Elastic'in hazır panoları bu alanı bekliyorsa eşleme gerekir.
* Kötü: testlerin konsol çıktısı JSON. Okumak için bir JSON görüntüleyici ya da `jq` gerekir.
* Kötü: MDC `ThreadLocal` tabanlı. Bir istek işini başka bir thread'e verirse (`@Async`, `StructuredTaskScope`) `user.id`
  ve `trace.id` oraya geçmez. Bu adımda böyle bir kod yok; ilk ihtiyaç saga'da (step-09), orada bakılacak.
* Dikkat: `message` exception'ın mesajını içerir (`ex.getMessage()`). Yanıta sızmaz (ADR-0016) ama loga girer;
  exception mesajına parola ya da kişisel veri koymamak kodun sorumluluğu.

### Doğrulama

* `LoggingDefaultsEnvironmentPostProcessorTest`: varsayılan ECS; `local` varsayılan profilde biçim yok; başka bir profil
  seçilince ECS; ortam değişkeni üstün gelir.
* `UserLogContextFilterTest`: istek sürerken `user.id` = `sub`, istek bitince silinmiş; anonim istekte yok; token dışı
  kimlikte yok. Kullanıcı adı ve e-posta token'da olsa bile alınmaz.
* platform-starter `StructuredLoggingIT` (gerçek Keycloak): 500 hatasının satırında `errorCode` = `PLT-SYS-0001`,
  `trace.id` = gönderilen `traceparent`'ın izi, `user.id` = `/api/v1/me`'nin döndürdüğü UUID; satırda kullanıcı adı
  `orhan` yok. Token'sız istekte hiçbir satırda `user.id` yok.
* Her projede `StructuredLoggingIT`: satır ECS JSON, `service.name` = `spring.application.name`, anahtar-değer ayrı
  alan; yığın izi kök nedenden başlıyor ve 8192 karakteri aşmıyor.
* Negatif denemeler: alan adı `error.code` yapılınca satır yazılmadı ve test kırıldı; filtre güvenlik zincirinden
  çıkarılınca `user.id` testi kırıldı.

## Seçeneklerin Artı ve Eksileri

### ECS (seçilen)

* İyi: alan adları açık bir şemada tanımlı (`log.level`, `service.name`, `trace.id`, `user.id`, `error.*`). Kendi
  adlarımızı icat etmeyiz.
* İyi: OpenTelemetry semantic conventions ile birleşme sürecinde; Elasticsearch, Loki, Datadog ve OpenSearch okur.
* İyi: `service.name`'i Boot kendisi doldurur.
* Kötü: Boot'un biçimleyicisi exception'ı `error` nesnesine yazdığından `error.*` altına kendi alanımızı koyamayız.

### Logstash JSON

* İyi: Boot'ta yerleşik (`logstash`); ELK yığınında yaygın.
* Kötü: şema değil, gelenek (`@version`, `level`, `logger_name`). Alanlar servisler arasında uyuşsa bile başka bir
  araçla anlamı tanımsız.

### GELF

* İyi: Boot'ta yerleşik (`gelf`).
* Kötü: Graylog'a özgü; kendi alanlar `_` önekiyle (`_user_id`). Loki kullanacağız, Graylog değil.

### OpenTelemetry log modeli (OTLP)

* İyi: iz ve metrikle aynı protokol; geleceğin yönü.
* Kötü: loglar konsol yerine ağ üzerinden bir collector'a gider. Collector yokken (bu adım) log kaybolur ya da iki yere
  yazmak gerekir. step-06'da collector kurulunca yeniden değerlendirilecek; ECS alanları OTel'e eşlenebilir.

### Spring Boot yerleşik (seçilen)

* İyi: tek property; stack trace kısaltma, yeniden adlandırma, alan ekleme/çıkarma (`logging.structured.json.*`)
  hazır. MDC ve SLF4J anahtar-değer çiftlerini kendisi yazar.
* İyi: `logback-spring.xml` yok; Boot'un Logback ayarları (renk, `logging.level.*`) aynen geçerli.
* Kötü: biçimleyiciyi değiştirmek `StructuredLogFormatter` yazmayı gerektirir. Şimdilik ihtiyaç yok.

### `logstash-logback-encoder`

* İyi: olgun ve çok esnek (`StructuredArguments`, maskeleme, composite encoder).
* Kötü: ek bağımlılık ve `logback-spring.xml`; Boot 3.4'ten beri aynı iş yerleşik. Jackson sürümüne bağlı
  (9.0 yalnızca Jackson 3).

### Kendi `logback-spring.xml`'imiz

* Kötü: beş projede aynı dosya ya da platform-starter'dan içerme; Boot'un varsayılanlarını yeniden yazmak.

### Varsayılan JSON, `local` profilinde okunur (seçilen)

* İyi: unutulan ayar üretimde doğru sonucu verir. Geliştirici `bootRun`'da hiçbir şey yapmadan okunur satır görür.
* Kötü: `java -jar` ile yerelde çalıştıran JSON görür; `--spring.profiles.active=local` vermeli.

### Varsayılan okunur, `json` profilinde JSON

* Kötü: container'da profil unutulursa loglar ayrıştırılamaz ve bu ancak üretimde, sorun anında fark edilir.

### Her zaman JSON

* Kötü: terminalde okunmaz; geliştirici `jq` borusu kurar ya da logları okumayı bırakır.

### Yalnızca `sub` (seçilen)

* İyi: takma ad (pseudonymous, GDPR m.4/5): UUID'nin kime ait olduğunu yalnızca Keycloak'a erişimi olan çözer. Log
  aracına erişim kişisel veriye erişim olmaz.
* İyi: değişmez. Kullanıcı adını ya da e-postasını değiştirse de geçmiş satırlar aynı kişiyi gösterir.
* Kötü: destek ekibi bir şikâyette önce kullanıcının UUID'sini bulmalı (Keycloak yönetim konsolu).

### `sub` ve kullanıcı adı

* İyi: logda doğrudan okunur.
* Kötü: kullanıcı adı çoğu zaman kişiyi tanıtır (`ayse.yilmaz`). Silme talebinde (KVKK m.7, GDPR m.17) bütün loglar
  taranmalı.

### Hiçbiri

* Kötü: "bu kullanıcının hataları" sorusu yanıtsız; iz kimliği ancak kullanıcı ekran görüntüsü gönderirse bulunur.

## Ek Bilgiler

* **Güncelleme (2026-12-20, [ADR-0061](0061-opentelemetry-sdk-micrometer-kaldirma.md)):** `trace.id` ve `span.id` MDC'ye
  Micrometer Tracing'den değil, platformun `TraceMdcContextStorage`'ından gelir (OpenTelemetry bağlam saklayıcısının
  sarmalayıcısı; span bağlama girince yazar, kapsam kapanınca geri alır). Adlar doğrudan ECS olduğu için
  `logging.structured.json.rename` ayarı kalktı. Satırın biçimi ve alanları değişmedi.
* **Güncelleme (2026-12-20, [ADR-0059](0059-log-tasima-stdout-collector-loki.md)):** "OTLP seçeneği step-06'da yeniden
  değerlendirilecek" sorusu kapandı: doğrudan OTLP değil, stdout kaldı. Konteynerin stdout'unu OpenTelemetry Collector okur,
  ECS alanlarını OTel LogRecord'a eşler (`trace.id` → TraceId, `log.level` → SeverityText, `message` → Body,
  `service.name` → resource) ve Loki'ye gönderir. Bu ADR'nin alan adları ve biçimi değişmedi.
* **Güncelleme (2026-12-20, [ADR-0060](0060-loglama-standardi.md)):** satırın içeriği standartlaştı: seviye tablosu
  (ERROR yalnızca ele alınmamış 5xx), sabit İngilizce mesaj ve veri alanda, `event.action`/`event.outcome`, OWASP
  güvenlik olayı adları, yasak alanlar üç katta (kod, biçimleyici maskesi, Collector), JSON Schema testi. Buradaki
  "exception mesajına kişisel veri koymamak kodun sorumluluğu" notu standart maddesi oldu. `error.code` tuzağının
  `event` için geçerli olmadığı ölçüldü: Boot'un ECS biçimleyicisi `event` nesnesi yazmıyor.
* **Scoped Values (JEP 506):** step-01.3'te istek bağlamı için düşünülmüştü. Logback MDC'yi `ThreadLocal`'dan okur ve
  Micrometer Tracing iz kimliğini MDC'ye yazar. Bağlamı Scoped Value'da tutmak, değeri MDC'ye ayrıca kopyalamayı
  gerektirir; kazanç yok. ScopedValue tabanlı bir MDC modülü Maven Central'da var (`logback-scoped-mdc`), ama
  kullanılmadı. Bağlamın alt görevlere taşınması gereken yer saga (step-09); orada yeniden bakılacak.
  **Güncelleme (2026-12-20, [ADR-0065](0065-onizleme-ozellikleri-ve-modern-java.md)):** `RequestScope.USER_ID` eklendi: `UserLogContextFilter` `sub`'ı MDC'ye koyduğu
  yerde Scoped Value olarak da bağlar; MDC log satırı için kalır (Logback `ThreadLocal` okur), Scoped Value isteğin
  içinde açılan Structured Concurrency alt görevlerine miras kalır (MDC kalmaz; test gösterir). Maliyet Gatling'le
  ölçüldü (ADR-0065 Doğrulama). `logback-scoped-mdc` yine kullanılmadı.
* **İlgili kararlar:** ADR-0013 (JWT, `sub`), ADR-0016 (hata modeli, `traceId`), ADR-0017 (loglar çevrilmez), step-06
  (Loki, Grafana, OpenTelemetry collector).
* **Kaynaklar:**
  * [Spring Boot 4.2: Structured Logging](https://docs.spring.io/spring-boot/4.2/reference/features/logging.html#features.logging.structured)
  * [Spring blog: Structured logging in Spring Boot 3.4](https://spring.io/blog/2024/08/23/structured-logging-in-spring-boot-3-4)
  * [ECS logging libraries (Elastic)](https://www.elastic.co/docs/reference/ecs/logging/intro),
    [ECS: Log fields](https://www.elastic.co/guide/en/ecs/current/ecs-log.html),
    [ECS: Tracing fields](https://elastic.co/guide/en/ecs/8.2/ecs-tracing.html)
  * [OpenTelemetry Logs Data Model](https://opentelemetry.io/docs/specs/otel/logs/data-model/)
  * [Grafana Loki: LogQL log queries (`json` ayrıştırıcı)](https://grafana.com/docs/loki/next/query/log_queries/)
  * [logstash-logback-encoder](https://github.com/logfellow/logstash-logback-encoder)
  * [SLF4J: MDC](https://slf4j.org/api/org/slf4j/MDC.html),
    [Logback: LogbackMDCAdapter (thread başına)](https://logback.qos.ch/apidocs/ch.qos.logback.classic/ch/qos/logback/classic/util/LogbackMDCAdapter.html),
    [logback-scoped-mdc](https://mvnrepository.com/artifact/ch.qos.logback/logback-scoped-mdc)
  * [OWASP Logging Cheat Sheet](https://cheatsheetseries.owasp.org/cheatsheets/Logging_Cheat_Sheet.html)
  * [GDPR m.4/5 (pseudonymisation), m.5/1-c (veri en aza indirme)](https://eur-lex.europa.eu/eli/reg/2016/679/oj),
    [KVKK m.4](https://www.mevzuat.gov.tr/mevzuatmetin/1.5.6698.pdf)
  * [JEP 506: Scoped Values](https://openjdk.org/jeps/506)
