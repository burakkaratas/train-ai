---
status: "accepted"
date: 2026-12-15
decision-makers: [proje ekibi]
---

# Hata yanıtını kullanıcının dilinde yaz: profil, Accept-Language, varsayılan; alan mesajları da aynı katalogdan, kısıt başına kodla

## Bağlam ve Problem

step-01.17'de hata modeli kuruldu (ADR-0016): her hata `errorCode` ve katalogdan bir mesaj taşıyor. Ama katalog yalnızca
Türkçeydi ve dil seçimi yoktu. Sonuç, **tek yanıtta iki dil**:

```http
GET /api/v1/events?limit=0
Accept-Language: de
```

```json
{
  "title": "Geçersiz istek",
  "detail": "İstekteki bazı alanlar geçersiz. Ayrıntılar errors listesinde.",
  "errorCode": "PLT-VAL-0001",
  "errors": [ { "field": "limit", "message": "muss größer-gleich 1 sein" } ]
}
```

`title` ve `detail` bizim katalogdan, Türkçe. `errors` listesindeki mesaj ise Hibernate Validator'ın kendi çevirisinden
(`ValidationMessages_de.properties`) geliyor ve `Accept-Language`'a uyuyor. Hibernate Validator 9.1.6 jar'ı Almanca ve Türkçe
dahil 27 dil getiriyor; biz iki dil destekliyoruz. İngilizce isteyen bir kullanıcı (john, profil dili `en`) Türkçe
`detail` alıyordu.

Cevaplanacak sorular:

1. Dil nereden belirlenir? Token'daki profil dili mi, `Accept-Language` mı, ikisi de mi, hangi sırayla?
2. `Accept-Language` nasıl eşlenir (`en-GB`, `q` değerleri, desteklenmeyen dil, bozuk başlık)?
3. Hangi alanlar çevrilir, hangileri asla çevrilmez?
4. Bean Validation'ın alan mesajları nereden gelir? Her alana ayrı kod mu, kısıt başına ortak kod mu?
5. Eksik bir çeviri nasıl yakalanır? Çalışma anında ne olur?
6. Türkçe locale tuzağı (`"title".toUpperCase()` → `"TİTLE"`) nasıl önlenir?
7. 401/403 güvenlik zincirinde, MVC'den önce yazılıyor. Onlar da aynı dilde mi?

## Karar Etkenleri

* **Tek yanıt, tek dil:** `title`, `detail` ve `errors[].message` aynı dilde; yanıt dilini `Content-Language` söyler.
* **Makine alanları sabit:** `errorCode`, `errors[].code`, `traceId`, `field` hiçbir dilde değişmez; istemci bunları
  karşılaştırır (RFC 9457 §3.1.3: `title` "SHOULD NOT change ... except for localization").
* **JVM'in dili hiçbir adımda kullanılmaz:** aynı imaj her sunucuda aynı davranır.
* **Eksik çeviri build'de yakalanır**, çalışma anında değil. Çalışma anında güvenli düşüş: istenen dil → varsayılan →
  kodun kendisi; kullanıcı boş mesaj görmez.
* **Beş proje:** her şey platform-starter, build-logic ve architecture-rules'da; servis DTO'suna bir şey yazmaz.
* **Yeni kütüphane yok:** JDK'nın `MessageFormat`'ı ve RFC 4647 uygulaması, Spring'in `MessageSource`'u yeterli.

## Değerlendirilen Seçenekler

Dilin kaynağı:

* **Profil dili (JWT `locale`) → `Accept-Language` → varsayılan** (seçilen; 2026-12-14'te karar verildi)
* Yalnızca `Accept-Language`
* Sorgu parametresi (`?lang=en`, Spring'in `LocaleChangeInterceptor`'ı) ya da oturum/çerez

`Accept-Language` eşlemesi:

* **JDK'nın RFC 4647 "lookup" uygulaması: `Locale.LanguageRange.parse` + `Locale.lookup`** (seçilen)
* Spring'in `AcceptHeaderLocaleResolver`'ı
* Spring Boot'un varsayılanı (`spring.web.locale-resolver=accept-header`, desteklenen dil listesi yok)

Bean Validation mesajları:

* **Kısıt başına platform kodu (`@NotBlank` → `PLT-VAL-0103`), gerekirse anotasyonda servisin kendi kodu** (seçilen)
* Her anotasyonda `message = "{INV-VAL-00xx}"` zorunlu
* `LocalValidatorFactoryBean.setValidationMessageSource(...)`: Hibernate'in mesaj çözümü Spring `MessageSource`'tan
* Hibernate Validator'ın kendi çevirileri (`ValidationMessages_*.properties`), olduğu gibi

Türkçe locale tuzağı:

* **Error Prone `StringCaseLocaleUsage` ve `DefaultLocale` + ArchUnit kuralı (method reference için)** (seçilen)
* Checkstyle regex kuralı (roadmap'teki ilk plan)
* forbidden-apis (`jdk-unsafe` imzaları)

## Karar

**Dil seçimi** (`com.reservation.platform.i18n`, beş projeye birden):

| Sıra | Kaynak | Örnek |
|---|---|---|
| 1 | Token'daki `locale` claim'i: Keycloak'taki kullanıcı özniteliği, `profile` kapsamının hazır eşleyicisi yazar | john → `en` |
| 2 | `Accept-Language`, RFC 4647 lookup, `q` sırasıyla | `en-GB` → `en`; `de, en;q=0.5` → `en`; `en;q=0.4, tr;q=0.9` → `tr` |
| 3 | `reservation.i18n.default-locale` | `tr` |

Desteklenmeyen dil ya da bozuk değer hata değildir, bir sonraki adıma geçilir. Desteklenen diller açıkça listelidir:
`reservation.i18n.supported-locales=tr,en`. Varsayılan dil desteklenenler arasında değilse uygulama açılmaz
(`PLT-SYS-0003`).

`ReservationLocaleResolver`, Spring MVC'nin aradığı `localeResolver` adıyla kaydolur; Boot'un kendi çözücüsü geri çekilir.
Güvenlik zincirinin 401/403 yanıtları MVC'den önce yazıldığı için aynı çözücüyü doğrudan çağırır.

**Ne çevrilir?**

| Alan | Çevrilir mi? |
|---|---|
| `title` (HTTP durumunun ifadesi) | Evet: "Çakışma" / "Conflict" |
| `detail` | Evet |
| `errors[].message` | Evet |
| `errorCode`, `errors[].code`, `errors[].field`, `traceId` | **Hayır** |
| `Content-Language` başlığı | Yanıtın dili: `tr` / `en` |
| Log satırı | **Hayır**: kod ve İngilizce açıklama, kullanıcının dilinden bağımsız |

Yanıt, aynı istek İngilizce profilden gelince:

```json
{
  "title": "Bad Request",
  "status": 400,
  "detail": "Some fields of the request are invalid. See the errors list for details.",
  "errorCode": "PLT-VAL-0001",
  "traceId": "4bf92f3577b34da6a3ce929d0e0e4736",
  "errors": [ { "field": "limit", "code": "PLT-VAL-0106", "message": "Must be greater than or equal to 1." } ]
}
```

**Katalog:** her dil ayrı bir dosya, dilsiz dosya yok.

| Dosya | İçerik |
|---|---|
| `errors/platform-messages_tr.properties`, `_en` | `PLT-...` kodları, `problem.title.*`, kısıt mesajları (`PLT-VAL-0100`–`0122`) |
| `errors/messages_tr.properties`, `_en` (her serviste) | Servisin kodları (`INV-...`) |

Dilsiz `messages.properties` olsaydı Java'nın `ResourceBundle`'ı onu her dilin gizli yedeği yapardı: İngilizce dosyada
eksik bir mesaj sessizce Türkçe gelirdi. Yedek açık ve loglanır (`ClasspathErrorCatalog`): istenen dil → varsayılan dil
→ kodun kendisi. Sayılar dile göre biçimlenir: `1500` Türkçede "1.500", İngilizcede "1,500".

**Bean Validation:** `errors` listesinin her elemanı bir kod taşır. Kod kısıttan gelir (`ConstraintCode`):

```java
@Positive int capacity                                    // PLT-VAL-0110: "Sıfırdan büyük olmalı."
@Size(max = 200, message = "{INV-VAL-0005}") String name  // servisin kendi kodu: "Etkinlik adı en fazla 200 karakter olabilir."
```

Jakarta'nın 22 standart kısıtının her birinin kodu var; standart olmayan kısıt (Hibernate'in `@Length`) genel
`PLT-VAL-0100` "Değer geçersiz." alır. Parametreler kısıtın özniteliklerinden, `ConstraintCode`'da yazılan sırayla gelir
(`@Size`: `{0}` = min, `{1}` = max); Spring'in alfabetik sırası kullanılmaz. `@Pattern`'in düzenli ifadesi mesaja girmez.
Bean Validation artık platform-starter'dan gelir (`api`); inventory-service kendi bağımlılığını sildi.

**Türkçe locale tuzağı:**

| Kural | Ne yakalar? | Nerede? |
|---|---|---|
| Error Prone `StringCaseLocaleUsage` (ERROR) | locale'siz `toUpperCase()`, `toLowerCase()` çağrısı | build-logic, derleme |
| Error Prone `DefaultLocale` (ERROR) | locale'siz `String.format`, `formatted`, `MessageFormat`, `NumberFormat`... | build-logic, derleme |
| ArchUnit `CASE_CONVERSION_NAMES_A_LOCALE` | `String::toLowerCase` method reference'ı (Error Prone görmez) | architecture-rules |

**Build'de denetim** (`ErrorCatalogTest`, her projede, ADR-0016'nın denetimlerine ek): desteklenen her dilin dosyası
var; diller aynı anahtarları ve aynı parametre numaralarını taşıyor; dilsiz dosya yok; `"{INV-VAL-0005}"` biçimindeki
kod da kullanım sayılıyor. `ConstraintCodeTest`: Jakarta'ya yeni bir standart kısıt gelirse kodu olmadığı için kırılır.

### Ne nerede?

| Parça | Yer |
|---|---|
| `I18nProperties`, `ReservationLocaleResolver`, `ReservationI18nAutoConfiguration` | platform-starter `com.reservation.platform.i18n` |
| `ErrorCatalog` (dil parametreli), `ClasspathErrorCatalog` (açık yedek) | platform-starter `error.catalog` |
| `ConstraintCode`, `Content-Language`, dil çözümü | platform-starter `error.web` |
| `errors[].code` şemada | platform-starter `openapi.ProblemSchema`; beş projenin `openapi.yaml`'ı yenilendi |
| Katalog ve dil eşliği testi | platform-starter testFixtures `AbstractErrorCatalogTest` |
| Dil senaryoları her projede | testFixtures `AbstractErrorModelIT.rejectionFollowsTheRequestedLanguage` |
| Error Prone kontrolleri | build-logic `reservation.error-prone.gradle.kts` |
| ArchUnit kuralı | architecture-rules `ReservationArchitectureRules` |

### Sonuçlar

* İyi, çünkü bir yanıt tek dilde ve bu dil başlıkta yazılı; istemci `errorCode` ile dallanmaya devam eder.
* İyi, çünkü kullanıcı dilini bir kez profilde seçer; her cihazda ve istek dışı mesajlarda (step-05'in e-postaları) aynı
  dil kullanılır. `ErrorCatalog` dili parametre olarak alır, istekten okumaz.
* İyi, çünkü eksik çeviri, kayan parametre numarası ve dilsiz dosya build'i kırar.
* İyi, çünkü servis DTO'suna yalnızca kısıtı yazar; mesaj ve kod platform'dan gelir. Özel mesaj gerekirse bir satır.
* Kötü, çünkü genel kısıt mesajları alan adını bilmez ("Sıfırdan büyük olmalı."). Alan `field`'da, istemci ikisini
  birlikte gösterir; daha iyi bir cümle gerekirse servis kendi kodunu verir.
* Kötü, çünkü profil dili başlıktan önce geldiği için John tarayıcısı Türkçe olsa da İngilizce yanıt alır. Bu bilerek
  seçildi: profil, kullanıcının açık tercihidir; tarayıcı dili bir tahmindir.
* Kötü, çünkü `@Size(min = 3)` gibi tek sınırlı kullanımda genel mesaj "Boyutu 3 ile 2.147.483.647 arasında olmalı."
  olur. Böyle bir alan kendi kodunu almalı.

### Doğrulama

| Ne? | Nasıl? |
|---|---|
| Dil seçimi | `ReservationLocaleResolverTest` (17 durum): başlık yok, `en-GB`, `de`, `q` sırası, `*`, `en;q=0`, profil başlıktan önce, desteklenmeyen ve bozuk claim, yanlış yapılandırma |
| Katalog ve yedek | `ClasspathErrorCatalogTest`: iki dil, bölge (`en-GB`), sayı biçimi (1.500 / 1,500), eksik çeviri → Türkçe, eksik kod → kod |
| Kısıt kodları | `ConstraintCodeTest`: 22 standart kısıtın hepsi, `@Size` parametre sırası, `@Pattern` ifadesi sızmıyor, servisin kendi kodu, `@Length` → genel kod |
| Gerçek token'larla | `ProblemDetailIT`: john (en) Türkçe istese de İngilizce; orhan (tr) İngilizce istese de Türkçe; alan hataları kodlu ve tek dilde; 403 de çevriliyor |
| Her projede | `AbstractErrorModelIT` ×6: `en-GB` ve `de, en;q=0.5` → İngilizce; `de` ve `tr` → Türkçe; `Content-Language` doğru |
| Eksik çeviri | `messages_en`'den bir satır silindi, bir parametre `{1}` → `{2}` yapıldı, `messages.properties` eklendi: üçü de `ErrorCatalogTest`'i kırdı |
| Türkçe tuzağı | inventory-service'e `s.toUpperCase()`, `String.format("%,d", n)`, `"%d".formatted(n)` yazıldı: derleme kırıldı. `map(String::toLowerCase)` derlemeyi geçti, ArchUnit kırdı |
| Canlı | gateway (8080) ve inventory-service (8081), step-01.18 belgesinde |

## Seçeneklerin Artı ve Eksileri

### Profil dili → `Accept-Language` → varsayılan (seçilen)

* İyi, çünkü kullanıcının açık tercihi (profil) tarayıcının tahmininden önce gelir.
* İyi, çünkü istek dışı mesajlar (e-posta, bildirim) için başka kaynak yok: orada başlık yoktur ama kullanıcının profili
  vardır.
* İyi, çünkü ek bir çağrı gerekmez: Keycloak, `profile` kapsamındaki hazır `locale` eşleyicisiyle claim'i token'a zaten
  yazıyor (token'da doğrulandı: john `"locale":"en"`, ayse `"locale":"tr"`).
* Kötü, çünkü profil dili token'ın ömrü boyunca sabit: kullanıcı dilini değiştirirse yeni token'a kadar eski dil.

### Yalnızca `Accept-Language`

* İyi, çünkü HTTP'nin standart yolu (RFC 9110 §12.5.4) ve en basiti.
* Kötü, çünkü e-posta gibi istek dışı mesajlar için dil yok; aynı kullanıcı telefonda ve bilgisayarda farklı dil alır.

### Sorgu parametresi, oturum ya da çerez

* İyi, çünkü sunucu tarafında oluşturulan sayfalarda (Spring'in `LocaleChangeInterceptor`'ı + `CookieLocaleResolver`)
  alışılmış yol.
* Kötü, çünkü API'miz durumsuz: oturum yok, çerez yok. `?lang=` her uç noktanın sözleşmesine bir parametre ekler.

### JDK'nın RFC 4647 lookup'ı (seçilen)

* İyi, çünkü `q` değerlerini kendisi sıralar ve `q=0`'ı ("kabul edilmez") dışlar; bölgeyi kısaltarak dener (`en-GB` →
  `en`). RFC 4647 §3.4'ün tanımı.
* İyi, çünkü servlet container'ın ayrıştırmasına ve JVM'in diline bağlı değil (aşağıya bakın).
* Kötü, çünkü Spring'in hazır sınıfı yerine bizim yazdığımız 15 satır; testi bizde.

### Spring'in `AcceptHeaderLocaleResolver`'ı

* İyi, çünkü hazır; `setSupportedLocales` ve `setDefaultLocale` ile `en-GB` → `en` eşler.
* Kötü, çünkü servlet container'ın `request.getLocale()` değerine dayanır. **Ölçüldü:** gömülü Tomcat 11.0.27, JVM dili
  `en-US` iken `Accept-Language: en;q=0` ("İngilizce istemiyorum") isteğinde `getLocale()` olarak `en-US` döndü
  (kabul edilen dil kalmayınca sunucunun varsayılanı). Spring onu `en` ile eşler: istemci tam istemediği dilde yanıt
  alır; Türkçe bir sunucuda aynı istek Türkçe alırdı. `*` ve bozuk başlıkta Tomcat `und` döndürür, orada Spring
  varsayılana doğru düşer.

### Spring Boot'un varsayılanı

* İyi, çünkü hiçbir şey yazmadan çalışır.
* Kötü, çünkü desteklenen dil listesi vermez: `Accept-Language: de` gelince `de` döner, katalogda Almanca yoktur ve
  `Content-Language` yanlış olur.

### Kısıt başına platform kodu (seçilen)

* İyi, çünkü servis hiçbir şey yazmadan beş projede çalışır; 22 standart kısıtın mesajı iki dilde bir kez yazılır.
* İyi, çünkü `errors[].code` istemciye makinenin okuyacağı bir alan verir (form alanının yanında kendi metnini gösterebilir).
* İyi, çünkü özel mesaj tek satır: `message = "{INV-VAL-0005}"`; katalog testi bu kodu da denetler.
* Kötü, çünkü genel mesaj alan adını bilmez (bkz. Sonuçlar).

### Her anotasyonda kendi kodu zorunlu

* İyi, çünkü her mesaj alana özel ve en açık hali.
* Kötü, çünkü her alan için katalogda iki dilde ayrı bir satır; beş servis × onlarca alan. Zorunluluğu denetlemek için
  ek bir test gerekir.

### `setValidationMessageSource(...)`

* İyi, çünkü Spring'in belgelediği yol: `{key}` biçimindeki mesajlar `MessageSource`'tan çözülür (Spring
  `LocalValidatorFactoryBean` Javadoc'u: "instead of relying on JSR-303's default ValidationMessages.properties").
* Kötü, çünkü dil `LocaleContextHolder`'dan gelir; güvenlik zinciri gibi MVC dışındaki yollarda başka değer olabilir.
  Ayrıca mesaj metin olarak döner, kod döndürmez; `errors[].code` için yine kısıtı çözmek gerekir.

### Hibernate Validator'ın çevirileri, olduğu gibi

* İyi, çünkü 27 dil hazır.
* Kötü, çünkü bizim dil listemizi bilmez: `de` isteyen kullanıcı Almanca alan mesajı ve Türkçe `detail` alır (bu
  adımdan önceki durum). Mesajlar bizim katalogda olmadığı için testimiz denetleyemez.

### Error Prone + ArchUnit (seçilen)

* İyi, çünkü Error Prone derlemede çalışıyor (`-Werror`, ADR-0009) ve tipi biliyor: yalnızca `String` ve `Formatter`
  çağrılarını yakalar. `StringCaseLocaleUsage` zaten açıktı (Error Prone'da varsayılan WARNING); `DefaultLocale`
  varsayılan olarak **kapalı**, açtık.
* İyi, çünkü `DefaultLocale`, `String.format`'tan fazlasını görür: `formatted`, `MessageFormat`, `NumberFormat`,
  `DateTimeFormatter.ofPattern`, `Formatter`.
* Kötü, çünkü Error Prone **method reference'ı görmez**: `map(String::toLowerCase)` derlemeyi geçti (denendi). Bu
  yüzden bytecode'a bakan bir ArchUnit kuralı da var.

### Checkstyle regex

* İyi, çünkü Checkstyle zaten var (ADR-0008).
* Kötü, çünkü metin eşleştirmesi: tipi bilmez, kendi `toUpperCase()` metodu olan sınıfta yanlış alarm verir;
  Checkstyle'ın bu iş için hazır bir kontrolü yok.

### forbidden-apis (`jdk-unsafe`)

* İyi, çünkü bytecode'a bakar ve varsayılan locale, charset ve saat dilimini kullanan JDK metotlarının hazır listesi var.
* Kötü, çünkü yeni bir Gradle eklentisi ve ayrı bir görev; aynı işin büyük kısmını Error Prone zaten yapıyor.

## Ek Bilgiler

* **Bulunanlar (deneyerek):**
  * **Tomcat, kabul edilen dil kalmayınca JVM'in diline döner.** Gömülü Tomcat ile ölçüldü (yukarıda). Spring'in
    `AcceptHeaderLocaleResolver`'ını kullanmamamızın nedeni bu. Birim testi bunu göstermez:
    `MockHttpServletRequest`'in varsayılan dili `Locale.ENGLISH`'tir, JVM'in dili değil.
  * **401/403 MVC'den önce yazılır.** Spring Security bir servlet filtresi, DispatcherServlet'ten önce çalışır. Boot'un
    `RequestContextFilter`'ı `LocaleContextHolder`'ı container'ın `request.getLocale()` değeriyle doldurur, bizim
    çözücüyle değil. Güvenlik zincirinin yanıtları bu yüzden çözücüyü doğrudan çağırır.
  * **Mimari kuralımız kendi kodumuzu yakaladı.** İlk sürüm `IllegalArgumentException`, `IllegalStateException` ve
    `UnsupportedOperationException` atıyordu; `ONLY_RESERVATION_EXCEPTIONS_ARE_THROWN` üçünü de kırdı. Yanlış
    yapılandırma artık `SystemException("PLT-SYS-0003", ...)`.
  * **Error Prone'un `ImmutableEnumChecker`'ı** `ConstraintCode` enum'undaki `List` alanını reddetti; değer `List.of(...)`
    ile değiştirilemez, gerekçesiyle bastırıldı.
  * **Bozuk bir build cache kaydı formatter'ı düşürdü.** Kökten `buildAll` çalışırken palantir formatter'ı
    `NoClassDefFoundError: com/palantir/javaformat/java/JavaFormatterOptions$Style` ile düştü ve aynı hata sonraki her
    çalıştırmada geri geldi; dosyalarda biçim hatası yoktu. `--no-build-cache` ile geçti, `--rerun-tasks` ile görevler
    yeniden çalışıp önbelleğe sağlam kayıt yazınca normal çalıştırma da geçti. İlk bozulmanın nedeni büyük olasılıkla
    IDE'nin aynı anda build-logic'i derlemesiydi (build-logic.jar build sırasında yeniden yazıldı). Belirti görülürse:
    `./gradlew --rerun-tasks build`.
* **Bilerek ertelenenler:** katalogun DB ve önbellek katmanları (step-02, step-04); istek dışı mesajların dili
  (notification-service, step-05; `ErrorCatalog` dili parametre olarak alıyor); başarılı yanıtlardaki metinler (şu an
  çevrilecek metin yok); OpenAPI belgesinde `Accept-Language` ve `Content-Language` başlıkları.
* **İlgili kararlar:** ADR-0008 (Checkstyle), ADR-0009 (Error Prone, `-Werror`), ADR-0010 (ArchUnit), ADR-0012
  (Keycloak, kullanıcıların `locale` özniteliği), ADR-0016 (hata modeli, katalog).
* **Kaynaklar:**
  * [RFC 9110 §12.5.4: Accept-Language](https://www.rfc-editor.org/rfc/rfc9110.html#section-12.5.4),
    [§8.5: Content-Language](https://www.rfc-editor.org/rfc/rfc9110.html#section-8.5)
  * [RFC 4647 §3.4: Lookup](https://www.rfc-editor.org/rfc/rfc4647.html#section-3.4)
  * [RFC 9457 §3.1.3 (title) ve §4.2.1 (about:blank, Accept-Language ile çevrilebilir)](https://www.rfc-editor.org/rfc/rfc9457.html#section-3.1.3)
  * [Spring Framework: LocaleResolver](https://docs.spring.io/spring-framework/reference/web/webmvc/mvc-servlet/localeresolver.html)
  * [Spring Framework kaynağı: AcceptHeaderLocaleResolver](https://github.com/spring-projects/spring-framework/blob/main/spring-webmvc/src/main/java/org/springframework/web/servlet/i18n/AcceptHeaderLocaleResolver.java)
  * [Spring Framework kaynağı: RequestContextFilter](https://github.com/spring-projects/spring-framework/blob/main/spring-web/src/main/java/org/springframework/web/filter/RequestContextFilter.java)
  * [Spring Boot kaynağı: WebMvcAutoConfiguration (`localeResolver`)](https://github.com/spring-projects/spring-boot/blob/main/module/spring-boot-webmvc/src/main/java/org/springframework/boot/webmvc/autoconfigure/WebMvcAutoConfiguration.java)
  * [Jakarta Servlet: ServletRequest.getLocale](https://github.com/jakartaee/servlet/blob/master/api/src/main/java/jakarta/servlet/ServletRequest.java)
  * [Spring: LocalValidatorFactoryBean](https://docs.spring.io/spring-framework/docs/current/javadoc-api/org/springframework/validation/beanvalidation/LocalValidatorFactoryBean.html),
    [SpringValidatorAdapter (parametre sırası)](https://docs.spring.io/spring-framework/docs/current/javadoc-api/org/springframework/validation/beanvalidation/SpringValidatorAdapter.html),
    [ObjectError.unwrap](https://docs.spring.io/spring-framework/docs/current/javadoc-api/org/springframework/validation/ObjectError.html),
    [ParameterValidationResult.unwrap](https://docs.spring.io/spring-framework/docs/current/javadoc-api/org/springframework/validation/method/ParameterValidationResult.html)
  * [Hibernate Validator'ın dil dosyaları](https://github.com/hibernate/hibernate-validator/tree/main/engine/src/main/resources/org/hibernate/validator)
  * [Keycloak: Enabling internationalization](https://www.keycloak.org/docs/latest/server_admin/index.html#enabling-internationalization),
    [OIDCLoginProtocolFactory (`locale` eşleyicisi)](https://github.com/keycloak/keycloak/blob/main/services/src/main/java/org/keycloak/protocol/oidc/OIDCLoginProtocolFactory.java)
  * [Error Prone: DefaultLocale](https://errorprone.info/bugpattern/DefaultLocale),
    [StringCaseLocaleUsage](https://errorprone.info/bugpattern/StringCaseLocaleUsage)
  * [forbidden-apis: bundled signatures](https://github.com/policeman-tools/forbidden-apis/wiki/BundledSignatures)
  * [Java SE 25: String.toUpperCase (Türkçe örnek)](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/String.html#toUpperCase()),
    [MessageFormat (kesme işareti kuralı)](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/text/MessageFormat.html),
    [Locale.lookup](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/Locale.html#lookup(java.util.List,java.util.Collection))
  * [ICU4J MessageFormat (karşılaştırma için: plural/select)](https://unicode-org.github.io/icu/userguide/format_parse/messages/)
