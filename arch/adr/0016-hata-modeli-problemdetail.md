---
status: "accepted"
date: 2026-12-15
decision-makers: [proje ekibi]
---

# Hataları dört kodlu exception tipiyle fırlat, her yanıtı RFC 9457 ProblemDetail olarak platform-starter'dan yaz, traceId ekle

## Bağlam ve Problem

step-01.16 sonunda inventory-service'in hata yanıtları **dört farklı biçimde** dönüyordu. Aynı servis, aynı istemciye:

| Durum | Yanıt (step-01.16, canlı ölçüm) |
|---|---|
| Token yok, rol yetmiyor (401, 403) | Gövde yok; yalnızca `WWW-Authenticate` başlığı |
| Bean Validation, bozuk JSON, yanlış sürüm, olmayan adres, 405, 415 | Spring Boot'un `/error` JSON'u: `{"timestamp","status","error","path"}`; ne olduğu yazmıyor |
| Sahiplik, durum çakışması, geçmiş tarih, bozuk UUID | ProblemDetail, ama `detail` exception'ın kendi mesajı: `"Invalid UUID string: xyz"` |
| Başkasının taslağı (`GET`) | Boş 404 |

Üstelik:

* **Hata kodu yok.** İstemci "taslak değil" ile "iptal edilmiş"i ayırmak için Türkçe metni karşılaştırmak zorunda.
* **İç ayrıntı sızıyor.** `detail`, JDK'nın İngilizce mesajı ya da geliştiricinin log için yazdığı cümle.
* **HTTP durumu bir varsayım.** `TemporaryErrorMapping`, `IllegalStateException`'ı 409'a çeviriyordu. Spring'in ya da
  bir kütüphanenin attığı her `IllegalStateException` de 409 olurdu.
* **Hatayı loglarda bulmanın yolu yok.** Kullanıcı "hata aldım" dediğinde hangi isteğin hangi log satırı olduğu belli
  değil.

Roadmap'te bir ön tasarım vardı (2026-12-14): dört exception tipi, kod biçimi `SERVİS-TİP-NUMARA`, mesajlar katalogda,
ProblemDetail + `errorCode` + `traceId`. Ama iki noktası mevcut API ile çelişiyordu. Önerilen tabloda HTTP durumu
yalnızca tipten geliyordu (Business 422). ADR-0014'te bilerek seçilen 404 (görünmeyen taslak), 403 (sahiplik) ve 409
(durum) bu tabloda yoktu. Ayrıca model önce inventory-service'e yazılıp step-01.23'te platform-starter'a taşınacaktı. Oysa
ADR-0013'ten beri kural, her özelliğin beş projeye birden gelmesi.

Sorular:

1. **Exception modeli:** hata başına sınıf mı, birkaç tip mi? HTTP durumu nereden gelecek?
2. **Yanıt biçimi:** RFC 9457 mi, başka bir biçim mi? `type`, `title`, `instance` nasıl doldurulacak?
3. **Mesaj nereden gelecek?** Exception'ın içinden mi, bir katalogdan mı?
4. **Nerede yazılacak?** Servis başına mı, platform-starter'da mı?
5. **Spring Security'nin 401/403'ü** aynı biçime nasıl girecek? MVC'den önce, filtrede oluşuyorlar.
6. **traceId** nereden gelecek? Tracing (OpenTelemetry) step-06'da planlı.
7. **Kural nasıl korunacak?** Kod string; yazım hatasını derleyici görmez.
8. **API belgesi** hata gövdesini nasıl gösterecek? (ADR-0015 bunu bu adıma bıraktı.)

## Karar Etkenleri

* **Tek biçim:** her hata, hangi katmanda oluşursa oluşsun, aynı alanlarla döner. İstemci tek bir okuyucu yazar.
* **Makine okur, insan okur:** istemci bir kodu karşılaştırır; kullanıcı bir cümle okur. İkisi ayrı alanlardır.
* **Sızıntı yok:** RFC 9457 §5 ve OWASP: stack trace, adres, iç mesaj yanıta girmez; loga girer.
* **ADR-0014 korunur:** 404/403/409 ayrımı, belgede ve testlerde zaten sözleşme.
* **Beş proje:** kod platform-starter'da bir kez; build-logic, architecture-rules ve testFixtures her projeye taşır.
* **Kural build'de:** yanlış tip, eksik mesaj, başka exception, servisin kendi handler'ı build'i kırar.
* **Atılacak kod yazma:** step-06 ve step-01.18 bu adımın üstüne eklenir, onu silmez.

## Değerlendirilen Seçenekler

HTTP durumu:

* **Dört tip; `BusinessException` bir sebep alır (`Reason`), durum sebepten gelir** (seçilen)
* Dört tip; `BusinessException`'ın sabit alt tipleri (`NotFoundException`, `ConflictException`, ...)
* Dört tip, durum yalnızca tipten (iş kuralı hep 422)
* Durum katalogda, kodun yanında

Yanıt biçimi:

* **RFC 9457 ProblemDetail, Spring'in yerleşik desteğiyle** (seçilen)
* Zalando `problem-spring-web` kütüphanesi
* Google AIP-193 biçimi (`google.rpc.Status` + `ErrorInfo`)
* Microsoft/Azure biçimi (`{"error":{"code","message","target","details"}}`)

`type` ve `title`:

* **`type` yazılmaz (`about:blank`), `title` HTTP durumunun Türkçe ifadesi** (seçilen)
* Sorun türü başına bir `type` URI'si (`tag:` ya da çözümlenebilir bir belge adresi)

Yer:

* **Şimdi platform-starter, beş projeye birden** (seçilen)
* Önce inventory-service, step-01.23'te platform-starter'a taşıma

traceId:

* **Micrometer Tracing + OpenTelemetry köprüsü, exporter'sız** (seçilen)
* `spring-boot-starter-opentelemetry` (exporter'larıyla)
* Kendi `X-Request-Id` filtremiz
* step-06'ya kadar traceId yok

## Karar

**Exception modeli** (`com.reservation.platform.error`, Spring'siz; domain de kullanır):

```java
public abstract sealed class ReservationException extends RuntimeException
        permits BusinessException, ValidationException, ApiCallException, SystemException { ... }

throw new BusinessException(Reason.CONFLICT, "INV-BUS-0002", status);
throw new ValidationException("INV-VAL-0004", startsAt);
```

| Tip | Kod tipi | Ne zaman? | HTTP |
|---|---|---|---|
| `ValidationException` | `VAL` | Girdi geçersiz, sistemin durumuna bakmadan | 400 |
| `BusinessException(RULE_VIOLATION)` | `BUS` | Kural reddetti; aşağıdakilerin hiçbiri değil | 422 |
| `BusinessException(NOT_FOUND)` | `BUS` | Yok ya da bu kullanıcı için yok sayılıyor (ADR-0014) | 404 |
| `BusinessException(ACCESS_DENIED)` | `BUS` | Görünüyor ama bu kullanıcının değil (sahiplik) | 403 |
| `BusinessException(CONFLICT)` | `BUS` | Kaynağın şu anki durumu izin vermiyor | 409 |
| `ApiCallException` | `API` | Bağımlı servis yanıt vermedi | 502 |
| `SystemException` | `SYS` | Sistemin kendi hatası | 500 |

Eşleme, `default`'suz bir `switch` ile yapılır (`ReservationExceptionHandler.statusOf`). Yeni bir tip ya da sebep
eklenirse handler derlenmez. `Reason` iş anlamı taşır (bulunamadı, sahibi değil), HTTP bilmez. Durum kodunu domain
değil handler seçer.

**Yanıt** (her yol aynı alanları üretir):

```json
{"detail":"Sadece taslak etkinlik yayınlanabilir; etkinliğin durumu: PUBLISHED",
 "errorCode":"INV-BUS-0002","status":409,"title":"Çakışma","traceId":"0a84f08d2d3b12d86e1a9d86922096eb"}
```

* `type` yazılmaz (`about:blank`). Sebep ile durum birebir eşleşir; sorunun türünü HTTP durumu söyler, ayrıntıyı
  `errorCode`. RFC 9457 §4.2.1'e göre bu durumda `title` durumun ifadesidir (çevrilebilir): "Çakışma",
  "Bulunamadı".
* `detail`: kodun katalogdaki mesajı. Spring'in İngilizce metni ve exception'ın kendi metni yanıta girmez.
* `instance` yazılmaz: Spring 7.1 onu artık istek yoluyla doldurmuyor, olayın kendisini `traceId` tanımlıyor.
* Bean Validation'da ek alan: `errors: [{"field","message"}]`.

**Kodlar ve katalog:** kod biçimi `SERVİS-TİP-NUMARA`. Mesajlar classpath'te:

| Dosya | Kimin? | Önek |
|---|---|---|
| `errors/platform-messages.properties` (platform-starter jar'ı) | Ortak kodlar ve yanıt başlıkları | `PLT` |
| `errors/messages.properties` (her projenin `src/main/resources`'u) | Servisin kendi kodları | `INV`, `GTW`, `BKG`, `PAY`, `NTF` |

Biçim Java `MessageFormat`: `{0}`, `{1}`. Kesme işareti iki kez yazılır (`token''ı`); `alwaysUseMessageFormat` açık,
kural her mesajda aynı. Dil bu adımda sabit (Türkçe). Katalogda olmayan kod, mesaj yerine kodun kendisiyle döner ve
uyarı loglanır.

Platform'un kodları:

| Kod | Ne zaman? | HTTP |
|---|---|---|
| `PLT-VAL-0001` | Bean Validation: gövde alanı ya da parametre geçersiz (`errors` listesiyle) | 400 |
| `PLT-VAL-0002` | Gövde okunamadı, parametre tipi yanlış (ör. bozuk UUID) | 400 |
| `PLT-VAL-0003` / `0004` | API sürümü desteklenmiyor / belirtilmemiş | 400 |
| `PLT-VAL-0005` | Bu adreste kaynak yok | 404 |
| `PLT-VAL-0006` | Yöntem desteklenmiyor (`Allow` başlığı korunur) | 405 |
| `PLT-VAL-0007` | Medya tipi desteklenmiyor | 406 / 415 |
| `PLT-SEC-0001` | Token yok, geçersiz, süresi dolmuş | 401 |
| `PLT-SEC-0002` | Token geçerli, rol yetmiyor | 403 |
| `PLT-API-0001` | Bağımlı servise bağlanılamadı (`ResourceAccessException`) | 502 |
| `PLT-SYS-0001` | Yakalanmamış her exception | 500 |
| `PLT-SYS-0002` | Güvenlik zinciri geçti ama kimlik okunamadı | 500 |

`SEC` beşinci bir kod tipidir. Exception sınıfı yoktur; yalnızca güvenlik zinciri kullanır. Sahiplik reddi `SEC` değil,
servisin kendi `BUS` kodudur (`INV-BUS-0004`). İki 403'ü `errorCode` ayırır.

**traceId:** `spring-boot-micrometer-tracing-opentelemetry` + `micrometer-tracing-bridge-otel` (platform-starter'da
`api`). Exporter yok; veri dışarı gönderilmez. W3C `traceparent` gelirse iz sürer, gelmezse yeni iz başlar. Gateway'in
`RestClient`'ı izi servise taşır; aynı traceId log satırlarına da girer (`[traceId-spanId]`).

**Kural build'de:**

* `ONLY_RESERVATION_EXCEPTIONS_ARE_THROWN` (ArchUnit): `com.reservation..` içinde dört tipten başka exception oluşturulmaz.
* `ERRORS_ARE_HANDLED_BY_THE_PLATFORM` (ArchUnit): servislerde `@ControllerAdvice` ve `@ExceptionHandler` yok.
* `ErrorCatalogTest` (testFixtures, her projede): kod biçimi, tip ile sınıf uyumu, her kodun mesajı, her mesajın
  kullanımı, tek önek, MessageFormat ve kesme işareti, tekrarlanan anahtar.
* `ErrorModelIT` (testFixtures, her projede): 401 ProblemDetail, `WWW-Authenticate` yerinde, `traceparent` sürüyor,
  tek handler platform'unki.

### Ne nerede?

| Parça | Yer | Görevi |
|---|---|---|
| `ReservationException` ve dört alt tip, `PlatformErrorCodes` | platform-starter, `error` (Spring'siz) | Fırlatılan tipler, ortak kodlar |
| `ErrorCatalog`, `ClasspathErrorCatalog` | platform-starter, `error.catalog` | Kod → mesaj; step-01.18'de dil, step-02/04'te DB ve önbellek |
| `ProblemFactory` | platform-starter, `error.web` | Bütün ProblemDetail'lerin tek kaynağı: başlık, mesaj, kod, traceId |
| `ReservationExceptionHandler` | platform-starter, `error.web` | `@RestControllerAdvice`, `ResponseEntityExceptionHandler`'dan türer |
| `ProblemAuthenticationEntryPoint`, `ProblemAccessDeniedHandler` | platform-starter, `error.web` | 401/403 gövdesi; başlığı Spring Security'nin `BearerToken...` sınıfları yazar |
| `ProblemSchema`, `ProblemResponseCustomizer` | platform-starter, `openapi` | Belgede `ProblemDetail` şeması, her 4xx/5xx `application/problem+json` |
| `AbstractErrorCatalogTest`, `AbstractErrorModelIT` | platform-starter testFixtures | Her projede boş alt sınıfla çalışır |
| İki ArchUnit kuralı | architecture-rules | Servislerde ve platform-starter'da (platform'da yalnızca exception kuralı) |
| `errors/messages.properties` | her projenin `src/main/resources`'u | Servisin kodları; dört serviste henüz boş |

### Sonuçlar

* İyi, çünkü 17 farklı hata durumu (canlı ölçüm, step-01.17 belgesi) aynı beş alanla dönüyor; gateway'den geçen de
  doğrudan gelen de.
* İyi, çünkü sızıntı kapandı: `"Invalid UUID string: xyz"` yerine `PLT-VAL-0002`, `"db password=hunter2"` taşıyan bir
  exception yerine `PLT-SYS-0001` (`ProblemDetailIT` bunu sınar).
* İyi, çünkü kullanıcı "hata aldım" dediğinde traceId ile gateway'in ve servisin log satırı bulunuyor. İz, gateway'den
  servise aynı kimlikle geçiyor (canlı doğrulandı).
* İyi, çünkü servis kodu küçüldü: `TemporaryErrorMapping` silindi; servis yalnızca `throw` yazar ve mesajını dosyaya
  ekler.
* İyi, çünkü RFC 6750 başlıkları (`WWW-Authenticate: Bearer error="invalid_token"`) korundu. OAuth istemcileri başlığı,
  insanlar gövdeyi okur.
* Kötü, çünkü kod bir string: derleyici yazım hatasını görmez. Bunu kaynak kodu metin olarak tarayan bir test kapatıyor;
  metin taraması, koda bir sabit üzerinden verilen kodun tipini denetleyemez (`PlatformErrorCodes`).
* Kötü, çünkü bu adımda **tek yanıtta iki dil** var: `title` ve `detail` Türkçe (bizim katalog), Bean Validation'ın
  alan mesajları ise `Accept-Language`'a göre Hibernate Validator'dan (`must not be blank`, `'1' değerinden büyük yada
  eşit olmalı`, `muss größer-gleich 1 sein`). Dil seçimi ve alan mesajlarının katalogdan gelmesi step-01.18'de (ADR-0017).
* Kötü, çünkü `type` yazılmadığı için RFC 9457'nin "sorun türü belgesi" fikrini kullanmıyoruz. Bir gün kod başına
  açıklama sayfası gerekirse `type` çözümlenebilir bir adres olur; alanı eklemek kırıcı bir değişiklik değildir.
* Kötü, çünkü tracing artık her istekte çalışıyor (küçük bir maliyet). Exporter yok; örnekleme oranı varsayılan (%10)
  ve yalnızca dışarı gönderimi etkiler, traceId her istekte var.

### Doğrulama

| Ne? | Nasıl? |
|---|---|
| Bütün yollar tek biçimde | `ProblemDetailIT` (platform-starter, gerçek Keycloak, 18 test): dört sebep, dört tip, Bean Validation (gövde ve parametre), bozuk JSON, olmayan adres, 405 ve `Allow`, rol reddi, geçersiz token, iki yolun aynı alanları |
| Sızıntı yok | `ProblemDetailIT`: `10.0.0.7`, `disk full`, `hunter2` yanıtta yok |
| Her projede | `ErrorModelIT` ×6 (401 biçimi, `traceparent`, tek handler), `ErrorCatalogTest` ×6 |
| Rol reddi 500'e dönmüyor | Handler'daki `leaveToSecurityChain` silindi: `ProblemDetailIT` "403 bekleniyordu, 500 geldi" ile kırıldı |
| Yeni sebep unutulmaz | `Reason`'a `GONE` eklendi: handler derlenmedi ("the switch expression does not cover all possible input values") |
| Katalog denetimi | Tek kesme işareti, yanlış tip (`BusinessException` + `INV-VAL-...`), mesajsız kod: üçü de `ErrorCatalogTest`'i kırdı |
| ArchUnit | Domain'e `new IllegalStateException(...)` ve servise bir `@RestControllerAdvice` eklendi: iki kural da kırıldı |
| Canlı (8081) | 17 durum ölçüldü, eski ve yeni yanıtlar step-01.17 belgesinde |
| İz gateway'den servise | Gateway'in DEBUG logundaki iz (`a6e3babd...`) servisin yanıtındaki `traceId` ile aynı |
| Gateway'in kendi hataları | Servis kapalı: `502 PLT-API-0001`, gateway'in ERROR logunda aynı traceId. `@RestControllerAdvice` gateway'in functional route'larında da çalışıyor |

## Seçeneklerin Artı ve Eksileri

### Dört tip, `BusinessException` sebep alır (seçilen)

* İyi, çünkü sınıf sayısı küçük kalıyor (dört) ve ADR-0014'ün 404/403/409 ayrımı korunuyor.
* İyi, çünkü sebep, fırlatıldığı yerde okunuyor: `new BusinessException(Reason.CONFLICT, ...)`.
* İyi, çünkü RFC 9110'un ayrımına uyuyor. 409: "a conflict with the current state of the target resource"; 422:
  içerik doğru ama "unable to process the contained instructions".
* Kötü, çünkü durum bilgisi tipte değil argümanda. `catch (ConflictException e)` yazılamaz; ama zaten servis içinde
  exception yakalayıp dallanmak istemiyoruz.

### `BusinessException`'ın alt tipleri

* İyi, çünkü durum tamamen tipten gelir; `switch` ve `catch` tiple çalışır.
* Kötü, çünkü "hata başına sınıf yok" kuralı aşınır: önce dört, sonra "bir tane daha" ile sınıf sayısı büyür.

### Durum yalnızca tipten (iş kuralı hep 422)

* İyi, çünkü en basiti; roadmap'teki ilk öneri buydu.
* Kötü, çünkü bulunamadı, sahiplik ve çakışma 422 olur. ADR-0014'ün kararı, belge ve testler değişir; istemci HTTP
  durumundan değil yalnızca `errorCode`'dan ayırt eder.

### Durum katalogda

* İyi, çünkü durum deploy etmeden değiştirilebilir.
* Kötü, çünkü bir veritabanı satırı API sözleşmesini değiştirebilir hâle gelir. Katalog mesaj tutar, sözleşme değil.

### RFC 9457 ProblemDetail, Spring'in yerleşik desteği (seçilen)

* İyi, çünkü standart (`application/problem+json`), Spring Framework 7 tarafından birinci sınıf destekleniyor
  (`ProblemDetail`, `ErrorResponse`, `ResponseEntityExceptionHandler`); ek kütüphane yok.
* İyi, çünkü uzantı alanları standart: "Clients … MUST ignore any such extensions that they don't recognize."
* Kötü, çünkü `ProblemDetail`'in uzantıları bir haritada; belgedeki şema elle yazıldı (`ProblemSchema`).

### Zalando `problem-spring-web`

* Kötü, çünkü bakım modunda: "This project is in maintenance mode because Spring provides support for RFC 9457 …
  Please migrate to Spring's Error Responses feature." Spring Boot 4 desteği belirtilmiyor.

### Google AIP-193

* İyi, çünkü `ErrorInfo` (`reason`, `domain`, `metadata`) makine okuması için zengin.
* Kötü, çünkü gRPC dünyasından geliyor (`google.rpc.Status`); HTTP/JSON API'de standart değil, Spring desteği yok.

### Microsoft/Azure biçimi

* İyi, çünkü `code` ve `x-ms-error-code` başlığı ile kodu başlıkta da taşıyor.
* Kötü, çünkü özel bir biçim; RFC 9457 aynı ihtiyacı standart olarak karşılıyor.

### `about:blank` ve durum ifadesi (seçilen)

* İyi, çünkü RFC'nin tanımladığı varsayılan; sebep ile durum birebir eşleştiği için ek bir tür bilgisi yok.
* Kötü, çünkü RFC "resolvable type URIs are encouraged" diyor; bizde kod başına belge sayfası yok.

### Sorun türü başına `type` URI'si

* İyi, çünkü RFC'nin önerdiği zengin kullanım; istemci türü URI ile tanır.
* Kötü, çünkü adresleri kalıcı tutmak ve belgelemek bir iş; bu adımda `errorCode` aynı işi görüyor.

### Şimdi platform-starter (seçilen)

* İyi, çünkü beş proje aynı anda aynı biçimde konuşuyor; step-01.23 (taşıma adımı) gereksiz kaldı ve kaldırıldı.
* İyi, çünkü gateway'in kendi hataları (olmayan adres, bağımlı servis kapalı) da aynı biçimde.
* Kötü, çünkü platform-starter büyüyor; ama iş mantığı içermiyor, yalnızca HTTP'ye çeviri.

### Önce inventory-service, sonra taşıma

* Kötü, çünkü gateway ve diğer servisler bir süre eski biçimde kalırdı; taşıma da ayrı bir adım ve ayrı bir risk.

### Micrometer Tracing + OTel köprüsü, exporter'sız (seçilen)

* İyi, çünkü step-06'da yalnızca exporter (`spring-boot-starter-opentelemetry`) ve adres eklenecek; bu adımın kodu
  değişmeyecek.
* İyi, çünkü W3C `traceparent` varsayılan; gateway'in `RestClient`'ı izi kendiliğinden taşıyor ("use the
  auto-configured `RestClient.Builder` …").
* Kötü, çünkü iki kütüphane daha; ama ikisi de Boot BOM'unda.

### `spring-boot-starter-opentelemetry`

* Kötü, çünkü bu adımda gereksiz exporter'lar getiriyor (OTLP iz ve `micrometer-registry-otlp` metrik). Adres
  verilmedikçe iz gönderilmiyor; metrik exporter'ı da ayrıca kapatılmalı.

### Kendi `X-Request-Id` filtremiz

* Kötü, çünkü step-06'da atılacak kod; standart dışı bir başlık.

### step-06'ya kadar traceId yok

* Kötü, çünkü yanıtın biçimi step-06'da yeniden değişirdi ve bu adımın asıl getirisi (hatayı logda bulmak) gecikirdi.

## Ek Bilgiler

* **Güncelleme (2026-12-20, [ADR-0061](0061-opentelemetry-sdk-micrometer-kaldirma.md)):** `traceId`'nin kaynağı değişti.
  Micrometer Tracing'in `Tracer`'ı projeden çıktı; `ProblemFactory` OpenTelemetry'nin `Span.current().getSpanContext()`'inden
  okur, kurucusu yalnızca kataloğu alır. Alanın anlamı, adı ve değeri aynı: yanıttaki `traceId` logdaki `trace.id`.
* **Bulunanlar (deneyerek):**
  * **`@PreAuthorize` reddi önce MVC'ye gelir.** Spring Security belgesine göre `ExceptionTranslationFilter`, method
    security'nin attığı `AccessDeniedException`'ı yakalar. Ama exception controller çağrısında oluşur ve önce MVC'nin
    exception handler'larından geçer. Genel `@ExceptionHandler(Exception.class)` onu yakalar ve 403, 500 olurdu. Handler
    aynı exception'ı yeniden atar; Spring onu loglamadan zincire bırakır (`leaveToSecurityChain`).
  * **Derleyicinin gizli exception'ı.** `default`'suz `switch`, derleyicinin eklediği bir `throw new MatchException(...)`
    içerir (ayrı derlenen bir jar yeni bir alt tip getirirse). ArchUnit kuralı ilk çalıştığında bunu yakaladı;
    `MatchException` kural dışı tutuldu.
  * **Kendi testFixtures'ımız jar olarak gelir.** platform-starter'ın ArchUnit testi `DoNotIncludeTests` ile testFixtures'ı
    dışlamadı: kendi test classpath'inde klasör değil `platform-starter-test-fixtures.jar`.
  * **Belge customizer'larının sırası tanımsız.** 401/403 yanıtlarını ekleyen customizer, ProblemDetail gövdesini
    yazandan sonra çalıştı; 401'in gövdesi boş kaldı. Gövdeyi 401/403'ü ekleyen customizer kendisi yazıyor.
  * **Katalog testi kendi örneğini yakaladı.** Belgedeki şemada örnek olarak yazılan `"INV-BUS-0002"`, platform'un
    kataloğunda olmayan bir kod olarak raporlandı. Örnek `PLT-SEC-0002` oldu; Javadoc'taki örnekler için test yorumları
    atlıyor.
  * **Spring 7.1:** "the ProblemDetail instance field is no longer set to the path" (Framework 7.1 belgesi).
* **Bilerek ertelenenler:** dil seçimi ve Bean Validation mesajlarının katalogdan gelmesi (step-01.18, ADR-0017);
  DB ve önbellek katmanları (step-02, step-04); 503 ve circuit breaker (step-07); iz gönderimi ve görselleştirme
  (step-06).
* **İlgili kararlar:** ADR-0010 (domain çerçeve bilmez; exception tipleri Spring'siz pakette), ADR-0013 (platform-starter,
  `WWW-Authenticate`), ADR-0014 (404/403 ayrımı), ADR-0015 (belge; hata gövdesi şeması bu adımda).
* **Kaynaklar:**
  * [RFC 9457: Problem Details for HTTP APIs](https://www.rfc-editor.org/rfc/rfc9457.html)
  * [RFC 9110: HTTP Semantics (409, 422)](https://www.rfc-editor.org/rfc/rfc9110.html)
  * [RFC 6750: Bearer Token Usage (WWW-Authenticate)](https://www.rfc-editor.org/rfc/rfc6750.html)
  * [W3C Trace Context](https://www.w3.org/TR/trace-context/)
  * [Spring Framework: Error Responses](https://docs.spring.io/spring-framework/reference/web/webmvc/mvc-ann-rest-exceptions.html)
  * [Spring Framework: ResponseEntityExceptionHandler](https://docs.spring.io/spring-framework/docs/current/javadoc-api/org/springframework/web/servlet/mvc/method/annotation/ResponseEntityExceptionHandler.html)
  * [Spring Framework: Controller Advice](https://docs.spring.io/spring-framework/reference/web/webmvc/mvc-controller/ann-advice.html)
  * [Spring Boot: Tracing](https://docs.spring.io/spring-boot/reference/actuator/tracing.html)
  * [Spring Boot: Observability](https://docs.spring.io/spring-boot/reference/actuator/observability.html)
  * [Spring Boot: Spring MVC (problemdetails)](https://docs.spring.io/spring-boot/reference/web/servlet.html)
  * [Spring Blog: OpenTelemetry with Spring Boot](https://spring.io/blog/2025/11/18/opentelemetry-with-spring-boot/)
  * [Spring Security: OAuth 2.0 Resource Server](https://docs.spring.io/spring-security/reference/servlet/oauth2/resource-server/index.html)
  * [Spring Security: Architecture (ExceptionTranslationFilter)](https://docs.spring.io/spring-security/reference/servlet/architecture.html)
  * [Spring Security: Method Security](https://docs.spring.io/spring-security/reference/servlet/authorization/method-security.html)
  * [Zalando problem-spring-web](https://github.com/zalando/problem-spring-web)
  * [Zalando RESTful API Guidelines: Problem JSON](https://opensource.zalando.com/restful-api-guidelines/#176)
  * [Google AIP-193: Errors](https://google.aip.dev/193)
  * [Microsoft Azure REST API Guidelines](https://github.com/microsoft/api-guidelines/blob/vNext/azure/Guidelines.md)
  * [OWASP Error Handling Cheat Sheet](https://cheatsheetseries.owasp.org/cheatsheets/Error_Handling_Cheat_Sheet.html)
* **Güncelleme (2026-12-21, [ADR-0069](0069-dayaniklilik-yeniden-deneme-devre-kesici.md)):** ertelenen "503 ve circuit breaker"
  geldi: `ApiCallException` devre açıkken (`isUnavailable()`) 503 ve `Retry-After` başlığı, kod `PLT-API-0004`; öbür API hataları
  502 kalır.
* **Güncelleme (2026-12-23, [ADR-0077](0077-gateway-hiz-siniri-devre-kesici-sureler.md)):** yeni `Reason` `TOO_MANY_REQUESTS` (429, `PLT-BUS-0006`,
  `BusinessException.tooManyRequests`). `Retry-After` `ReservationException`'ın alanı oldu: 503 ve 429 aynı yoldan,
  saniyeye yukarı yuvarlanarak yazılır.

* **Güncelleme (2026-12-24, [ADR-0089](0089-backoffice-vaadin.md)):** `ONLY_RESERVATION_EXCEPTIONS_ARE_THROWN` derleyicinin `$deserializeLambda$`
  yöntemini kural dışı tutar: serileştirilebilir lambdalar (Vaadin'in dinleyicileri) için derleyici bu yöntemi yazar,
  tanımadığı lambda için `IllegalArgumentException` atar (`MatchException` gibi).
