# step-01.18: i18n: hata mesajlarının dili

Karar: [ADR-0017](../adr/0017-i18n-hata-mesajlari.md)

## Bu adımda ne yaptık?

step-01.17'de her hata kodlu bir ProblemDetail olarak dönüyordu, ama yalnızca Türkçe. Bean Validation'ın alan mesajları
ise Hibernate Validator'dan, `Accept-Language`'a göre geliyordu; tek yanıtta iki dil oluyordu. Bu adımda **yanıtın
tamamı kullanıcının dilinde**, beş projede:

```json
{"title":"Bad Request","status":400,"errorCode":"PLT-VAL-0001",
 "detail":"Some fields of the request are invalid. See the errors list for details.",
 "errors":[{"field":"capacity","code":"PLT-VAL-0110","message":"Must be greater than zero."}]}
```

1. **Dil üç adımda seçilir** (`TicketingLocaleResolver`, platform-starter `com.ticketing.platform.i18n`):

   | Sıra | Kaynak | Örnek |
   |---|---|---|
   | 1 | Token'daki `locale` claim'i (Keycloak profili) | john → `en`, orhan → `tr` |
   | 2 | `Accept-Language` (RFC 4647, `q` sırası) | `en-GB` → `en`; `de, en;q=0.5` → `en` |
   | 3 | `ticketing.i18n.default-locale` | `tr` |

   Desteklenmeyen dil hata değildir, bir sonraki adıma geçilir. Yanıt `Content-Language` başlığını taşır.
2. **Katalog her dil için ayrı dosya:** `errors/messages_tr.properties` ve `errors/messages_en.properties` (her
   projede), `errors/platform-messages_tr.properties` ve `_en` (platform-starter). Dilsiz dosya yok.
3. **Güvenli düşüş:** istenen dil → varsayılan dil → kodun kendisi; her düşüş bir uyarı loglar.
4. **Çevrilenler:** `title`, `detail`, `errors[].message`. **Çevrilmeyenler:** `errorCode`, `errors[].code`,
   `errors[].field`, `traceId`, log satırları.
5. **Bean Validation mesajları katalogdan** (`ConstraintCode`): 22 standart kısıtın her birinin bir kodu var
   (`@NotBlank` → `PLT-VAL-0103`, `@Positive` → `PLT-VAL-0110`). Servis gerekirse kendi kodunu verir:

   ```java
   @NotBlank @Size(max = 200, message = "{EVT-VAL-0005}") String name   // "Etkinlik adı en fazla 200 karakter olabilir."
   ```

   Bean Validation artık platform-starter'dan gelir; event-service kendi bağımlılığını sildi.
6. **401/403 de çevrilir.** Güvenlik zinciri MVC'den önce çalışır; dil çözücüsünü doğrudan çağırır.
7. **Build'de denetim** (`ErrorCatalogTest`, her projede): her dilin dosyası var, diller aynı anahtarları ve aynı
   parametre numaralarını taşıyor, dilsiz dosya yok.
8. **Türkçe locale tuzağı:** Error Prone `StringCaseLocaleUsage` ve `DefaultLocale` (build-logic) derlemeyi kırar;
   ArchUnit `CASE_CONVERSION_NAMES_A_LOCALE` (architecture-rules) method reference'ı (`String::toLowerCase`) yakalar.
9. **API belgesi:** `errors` elemanında `code` alanı; beş projenin `openapi.yaml`'ı yenilendi.

## Eski ve yeni

İki sütun da canlı ölçüldü (step-01.17 ve step-01.18 tag'leri; gateway 8080, event-service 8081, gerçek Keycloak
token'ları). step-01.17'de hiçbir yanıtta `Content-Language` yoktu.

| İstek | step-01.17 | step-01.18 |
|---|---|---|
| Token yok, `Accept-Language: en-GB,en;q=0.9` | 401 "Kimlik doğrulanamadı" | 401 "Unauthorized", `Content-Language: en` |
| Token yok, `Accept-Language: de` | 401 Türkçe | 401 Türkçe, `Content-Language: tr` (desteklenmiyor) |
| Token yok, `Accept-Language: en;q=0` | 401 Türkçe | 401 Türkçe ("İngilizce istemiyorum") |
| john (en), boş ad ve kapasite 0 | Türkçe `detail`, alanlar "must not be blank", "must be greater than 0" | Hepsi İngilizce, alanlar `PLT-VAL-0103`, `PLT-VAL-0110` |
| orhan (tr), aynı gövde, `Accept-Language: en` | Türkçe `detail`, İngilizce alan mesajı | Hepsi Türkçe: profil başlıktan önce |
| orhan, `limit=0`, `Accept-Language: de` | "muss größer-gleich 1 sein" | "1 ya da daha büyük olmalı." |
| orhan, 201 karakterlik ad | "size must be between 0 and 200" | `EVT-VAL-0005` "Etkinlik adı en fazla 200 karakter olabilir." |
| john, olmayan etkinlik | "Etkinlik bulunamadı: ..." | "Event not found: ...", "Not Found" |
| john, gateway üzerinden geçersiz gövde | Türkçe `detail`, İngilizce alan mesajları | Hepsi İngilizce |

## Öğrenilecekler

* **Dil seçimi kimin işi?** Spring MVC dil çözücüyü tipiyle değil `localeResolver` **adıyla** arar. Boot'un kendi
  çözücüsü de bu adla ve "yoksa" koşuluyla tanımlı; bizimki önce kaydolur (`@AutoConfiguration(beforeName = ...)`).
* **Container'a güvenme.** Spring'in `AcceptHeaderLocaleResolver`'ı `request.getLocale()`'a dayanır. Tomcat, kabul
  edilen dil kalmayınca JVM'in diline döner: `Accept-Language: en;q=0` İngilizce bir sunucuda `en-US` olur. JDK'nın
  `Locale.lookup` (RFC 4647) bunu dışlar. Birim testi bunu göstermez: `MockHttpServletRequest`'in varsayılanı İngilizce.
* **Filtre sırası.** Spring Security bir servlet filtresidir; 401/403 yazılırken DispatcherServlet henüz çalışmadı ve
  `LocaleContextHolder` bizim çözücüyle doldurulmadı. Bu yüzden güvenlik yanıtları çözücüyü kendisi çağırır.
* **Dilsiz dosya tehlikesi.** `messages.properties` olsaydı `ResourceBundle` onu her dilin yedeği yapardı; eksik İngilizce
  mesaj sessizce Türkçe gelirdi. Test bu dosyayı reddeder; yedek kodda, loglanarak yapılır.
* **Sayılar dile göre biçimlenir:** `{0}` = 1500 Türkçede "1.500", İngilizcede "1,500" (`ClasspathErrorCatalogTest`).
* **Kısıt ihlalinden kod:** Spring'in `FieldError`'ı ve `ParameterValidationResult`'ı asıl `ConstraintViolation`'ı
  taşır (`unwrap`). Kısıtın tipi ve öznitelikleri oradan okunur; Hibernate'in hazır metni kullanılmaz.
* **Parametre sırası bizim:** Spring kısıt özniteliklerini alfabetik sırayla verir (`@Size`: max, min). Çevirmen için
  `ConstraintCode`'da açık sıra var: `{0}` = min, `{1}` = max.
* **Error Prone'un sınırı:** `s.toUpperCase()`, `String.format(...)`, `"%d".formatted(n)` derlemeyi kırdı;
  `map(String::toLowerCase)` geçti. Bytecode'a bakan ArchUnit kuralı bu boşluğu kapatıyor.
* **Kendi kuralımız kendi kodumuzu yakaladı:** ilk sürümdeki `IllegalArgumentException` ve diğer iki JDK exception'ı
  `ONLY_TICKETING_EXCEPTIONS_ARE_THROWN`'ı kırdı; yanlış yapılandırma artık `PLT-SYS-0003`.
* **Profil mi, başlık mı?** Profil kullanıcının açık tercihi, tarayıcı dili bir tahmin. İstek dışı mesajlarda (e-posta)
  başlık da yok; `ErrorCatalog` dili parametre olarak alır.

## Kendin dene

Keycloak, event-service (8081) ve gateway (8080) ayakta olsun. PowerShell 7:

```powershell
function Get-Token($u) {
  (Invoke-RestMethod -Method Post -Uri http://localhost:8180/realms/ticketing/protocol/openid-connect/token `
    -Body @{ grant_type = 'password'; client_id = 'ticketing-dev-cli'; username = $u; password = 'test' }).access_token
}
function Read-Body($r) { [Text.Encoding]::UTF8.GetString($r.RawContentStream.ToArray()) }
function Send-Api($method, $path, $user, $lang, $body, $base = 'http://localhost:8081') {
  $p = @{ Method = $method; Uri = "$base/api/v1$path"; SkipHttpErrorCheck = $true; Headers = @{} }
  if ($user) { $p.Headers.Authorization = "Bearer $(Get-Token $user)" }
  if ($lang) { $p.Headers['Accept-Language'] = $lang }
  if ($body) { $p.ContentType = 'application/json'; $p.Body = $body }
  $r = Invoke-WebRequest @p
  "$method $path [$user, $lang] -> $($r.StatusCode) Content-Language: $($r.Headers['Content-Language'])"
  Read-Body $r
}
$bad = '{"name":"","venue":"Arena","startsAt":"2027-03-01T19:00:00Z","capacity":0}'
$long = '{"name":"' + ('a' * 201) + '","venue":"Arena","startsAt":"2027-03-01T19:00:00Z","capacity":10}'

Send-Api Get /events $null $null
Send-Api Get /events $null 'en-GB,en;q=0.9'
Send-Api Get /events $null 'en;q=0'
Send-Api Get /events $null 'de'
Send-Api Post /events john $null $bad
Send-Api Post /events orhan 'en' $bad
Send-Api Post /events orhan $null $long
Send-Api Post /events john $null $long
Send-Api Get '/events?limit=0' orhan 'de'
Send-Api Get /events/0190f0a0-0000-7000-8000-000000000000 john $null
Send-Api Post /events john $null $bad -base http://localhost:8080
```

Beklenen `Content-Language` sırasıyla: `tr`, `en`, `tr`, `tr`, `en`, `tr`, `tr`, `en`, `tr`, `en`, `en`. `errorCode`
hiçbir satırda dile göre değişmez.

## Alıştırmalar

1. **Varsayılan dili değiştirin.** event-service'i `--args='--ticketing.i18n.default-locale=en'` ile başlatın. Token'sız
   ve başlıksız istek hangi dilde döner? `ticketing.i18n.default-locale=de` deneyin: uygulama neden açılmıyor, logda
   hangi kod var?
2. **Eksik çeviri.** event-service'in `messages_en.properties` dosyasından `EVT-BUS-0003` satırını silin ve
   `./gradlew test --tests '*ErrorCatalogTest'` çalıştırın. Hangi iki test kırılıyor? Sonra satırı geri koyup
   `{0}`'ı `{2}` yapın: hangisi?
3. **Dilsiz dosya.** `messages_tr.properties`'i `messages.properties` adıyla kopyalayın. Test neden kırılıyor? Testi
   geçici olarak devre dışı bırakıp `EVT-BUS-0003`'ü yalnızca İngilizce dosyadan silerseniz john ne görür, logda uyarı
   çıkar mı?
4. **Kendi alan mesajınız.** `CreateEventRequest`'in `venue` alanına `message = "{EVT-VAL-0006}"` ekleyin ve iki dilde
   mesaj yazın. Yalnızca Türkçesini yazarsanız ne olur?
5. **Türkçe tuzağı.** Domain'e `name.toUpperCase()` yazın, derleyin; sonra `Locale.ROOT` ekleyin. Aynısını
   `names.stream().map(String::toLowerCase)` ile deneyin: hangi araç yakalıyor, hangi aşamada?
6. **JShell'de görün:** `"title".toUpperCase(Locale.forLanguageTag("tr"))` ve `"TITLE".toLowerCase(Locale.forLanguageTag("tr"))`.
   `"ID".toLowerCase(...).equals("id")` neden `false`?
7. **Sayı biçimi.** `PLT-VAL-0107`'yi `@Max(5000)` olan bir parametreyle tetikleyin (`ErrorScenarioController`'a benzer bir
   uç nokta). orhan ve john ne görür? Binlik ayracı istemiyorsanız mesajda `{0,number,#}` kullanın.
8. **Profil dilini değiştirin.** Keycloak yönetim konsolunda (`http://localhost:8180`) john'un `locale` özniteliğini
   `tr` yapın. Eski token ile ve yeni token ile istek atın. Fark neden var?
9. **Spring'in çözücüsüyle karşılaştırın.** `TicketingI18nAutoConfiguration`'daki bean'i geçici olarak
   `AcceptHeaderLocaleResolver` (supported `tr, en`, default `tr`) yapın ve `Accept-Language: en;q=0` gönderin. Sonuç
   JVM'i `-Duser.language=en` ve `-Duser.language=tr` ile başlatınca değişiyor mu?

## Sonraki adım

`step-01.19`: yapılandırılmış JSON loglama (ADR-0018). Loglar çevrilmeden kalır; `traceId` ve `errorCode` log satırına
alan olarak girer.
