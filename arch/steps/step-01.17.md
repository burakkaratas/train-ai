# step-01.17: Hata modeli: ProblemDetail

Karar: [ADR-0016](../adr/0016-hata-modeli-problemdetail.md)

## Bu adımda ne yaptık?

step-01.16'ya kadar event-service hatalarını dört farklı biçimde dönüyordu:

* gövdesiz 401/403,
* Spring Boot'un `/error` JSON'u,
* kodsuz bir ProblemDetail,
* boş bir 404.

Bu adımda **her hata, beş projenin hepsinde, aynı biçimde** dönüyor: RFC 9457 `application/problem+json`. Ek olarak
her yanıtta bir hata kodu ve bir iz kimliği var:

```json
{"detail":"Sadece taslak etkinlik yayınlanabilir; etkinliğin durumu: PUBLISHED",
 "errorCode":"EVT-BUS-0002","status":409,"title":"Çakışma","traceId":"0a84f08d2d3b12d86e1a9d86922096eb"}
```

1. **Dört exception tipi** (platform-starter, `com.ticketing.platform.error`, Spring'siz). Hata başına sınıf yok;
   hatayı **kod** ayırır:

   | Tip | Kod | HTTP |
   |---|---|---|
   | `ValidationException` | `EVT-VAL-0004` | 400 |
   | `BusinessException(Reason.RULE_VIOLATION / NOT_FOUND / ACCESS_DENIED / CONFLICT, ...)` | `EVT-BUS-0002` | 422 / 404 / 403 / 409 |
   | `ApiCallException` | `...-API-...` | 502 |
   | `SystemException` | `...-SYS-...` | 500 |

   `TicketingException` bir `sealed` sınıf. Handler'daki eşleme `default`'suz bir `switch`, yani yeni bir tip ya da
   sebep eklenince handler derlenmez.

2. **Hata kataloğu.** Mesajlar kodda değil dosyada:

   * Servisin kendi kodları: `src/main/resources/errors/messages.properties`.
   * Ortak kodlar (`PLT-...`) ve yanıt başlıkları: platform-starter'daki `errors/platform-messages.properties`.

   `detail` kataloğun mesajıdır. Exception'ın kendi metni ya da Spring'in İngilizce metni artık yanıta girmez.

3. **Tek handler: `TicketingExceptionHandler`.** Spring'in `ResponseEntityExceptionHandler`'ından türer. Böylece
   Spring MVC'nin kendi hataları da bizim biçimimize girer: bozuk JSON, olmayan adres, yanlış sürüm, 405, 415 ve Bean
   Validation (`errors` listesiyle). Yakalanmayan her şey `PLT-SYS-0001` olur ve yanıta tek satır iç bilgi girmez.

4. **401/403 de aynı biçimde.** Bu iki yanıt güvenlik filtresinde, MVC'den önce oluşur.
   `ProblemAuthenticationEntryPoint` ve `ProblemAccessDeniedHandler`, Spring Security'nin `BearerToken...`
   sınıflarına başlığı yazdırır (`WWW-Authenticate`, RFC 6750), gövdeyi kendileri ekler.

5. **traceId.** Micrometer Tracing + OpenTelemetry köprüsü geldi, exporter yok:

   * Gelen W3C `traceparent` başlığı sürdürülür; yoksa yeni bir iz başlar.
   * Gateway izi servise taşır.
   * Aynı kimlik log satırlarında da var: `[traceId-spanId]`.

   İzleri bir yere göndermek step-06'nın işi.

6. **Kural build'de.**

   | Kontrol | Nerede? | Neyi yakalar? |
   |---|---|---|
   | `ErrorCatalogTest` | Her projede (testFixtures) | Kod biçimi, tip ile sınıf uyumu, mesajsız kod, kullanılmayan mesaj, yanlış önek, tek kesme işareti, tekrar eden anahtar |
   | `ErrorModelIT` | Her projede (testFixtures) | 401 ProblemDetail ve `WWW-Authenticate`; `traceparent` sürüyor; tek handler platform'unki |
   | `ONLY_TICKETING_EXCEPTIONS_ARE_THROWN` | ArchUnit | `new IllegalStateException(...)` ve benzerleri |
   | `ERRORS_ARE_HANDLED_BY_THE_PLATFORM` | ArchUnit | Serviste `@ControllerAdvice` ya da `@ExceptionHandler` |
   | `ProblemDetailIT` | platform-starter, gerçek Keycloak | Bütün yollar, iki biçimin aynılığı, iç bilginin sızmaması |

7. **Belgede hata şeması.** Her 4xx/5xx yanıtı artık `application/problem+json` ve `ProblemDetail` şemasını gösteriyor.
   Şemada `errorCode` ve `traceId` için desen de var. Beş projenin `openapi.yaml`'ı yeniden üretildi.

8. **event-service sadeleşti.**

   * `TemporaryErrorMapping` silindi. Domain artık `throw new BusinessException(Reason.CONFLICT, "EVT-BUS-0002", status)`
     yazıyor.
   * `EventQueries.find(...)` (Optional) yerine `get(...)` var. Bulunamayınca `EVT-BUS-0001` atar, controller'da
     `404` dalı kalmadı.

9. **step-01.23 kalktı.** Model önce event-service'e yazılıp sonra taşınacaktı; doğrudan platform-starter'a yazıldı.

## Eski ve yeni

event-service'e (8081) doğrudan atılan istekler, step-01.16 ve step-01.17'de canlı ölçüldü (`traceId`'ler kısaltıldı):

| İstek | Eski (step-01.16) | Yeni (step-01.17) |
|---|---|---|
| Token yok | 401, gövde yok | 401 `PLT-SEC-0001` "Bu istek geçerli bir erişim token'ı gerektirir." |
| `ayse` etkinlik oluşturur | 403, gövde yok | 403 `PLT-SEC-0002` "Bu işlem için yetkiniz yok." |
| Boş ad, sıfır kapasite | 400 `{"timestamp","status","error","path"}` | 400 `PLT-VAL-0001` + `errors: [name, capacity]` |
| Bozuk JSON | 400 `/error` JSON | 400 `PLT-VAL-0002` |
| `zeynep`, orhan'ın taslağını `GET` | 404, gövde yok | 404 `EVT-BUS-0001` |
| `zeynep`, orhan'ın etkinliğini iptal | 403 ProblemDetail, kodsuz | 403 `EVT-BUS-0004` |
| Yayınlanmışı yeniden yayınla | 409 ProblemDetail, kodsuz | 409 `EVT-BUS-0002` |
| Geçmişe ertele | 400 ProblemDetail, kodsuz | 400 `EVT-VAL-0004` |
| `/events/xyz` | 400 `"Invalid UUID string: xyz"` | 400 `PLT-VAL-0002` |
| `/api/v1/nope` | 404 `/error` JSON | 404 `PLT-VAL-0005` |
| `/api/v9/events` | 400 `/error` JSON | 400 `PLT-VAL-0003` |
| `?limit=0` | 400 `/error` JSON | 400 `PLT-VAL-0001` + `errors: [limit]` |
| `DELETE /events/{id}` | 405 `/error` JSON | 405 `PLT-VAL-0006` "Bu adres DELETE yöntemini desteklemiyor." |
| `Content-Type: text/plain` | 415 `/error` JSON | 415 `PLT-VAL-0007` |
| Gateway, servis kapalı | — | 502 `PLT-API-0001` |

| | Eski | Yeni |
|---|---|---|
| Hata kodu | Yok | Her yanıtta `errorCode` |
| Mesaj | Kodda, ya da exception'ın kendi metni | Katalogda (`errors/*.properties`) |
| Logda bulmak | Yok | `traceId` = log satırındaki `[traceId-...]` |
| Hata tipi | `IllegalArgumentException`, `IllegalStateException`, `EventNotFoundException`, ... | Dört tip; başkası ArchUnit'te kırılır |
| HTTP eşlemesi | Serviste (`TemporaryErrorMapping`) | platform-starter'da, beş projede aynı |
| Belge | 401/403 ve 4xx'te gövde yok | `ProblemDetail` şeması |

## Öğrenilecekler

1. **Kod makine için, mesaj insan için.** İstemci `errorCode == "EVT-BUS-0002"` diye karşılaştırır, `detail`'i ise
   kullanıcıya gösterir. RFC 9457 bunu açıkça söyler: "Consumers SHOULD NOT parse the "detail" member". Bu yüzden
   mesaj düzeltilebilir ama kodun anlamı, bir kez yayınlandıktan sonra değişmez.

2. **HTTP durumunu domain değil handler seçer.** Domain `Reason.CONFLICT` der: "kaynağın şu anki durumu izin vermiyor".
   409 olduğunu bilen, platform-starter'daki tek bir `switch`'tir. Domain hâlâ HTTP bilmiyor (ADR-0010); `error` paketi
   Spring'e de bağlı değil.

3. **`sealed` + `switch` = unutulmayan eşleme.** `Reason`'a yeni bir değer ekleyin: platform-starter derlenmez. Bir
   `Map<Reason, HttpStatus>` ya da `default` dalı olsaydı yeni sebep sessizce 500 ya da 422 dönerdi.

4. **`about:blank` ve başlık.** Bir sorunun `type`'ı yoksa RFC onu `about:blank` sayar. O durumda `title`, HTTP
   durumunun ifadesi olmalıdır; çevrilebilir, ama olaydan olaya değişmez. Bu yüzden `title` "Çakışma"dır, "Sadece taslak
   etkinlik yayınlanabilir" değil. Sorunun ayrıntısını `errorCode` ve `detail` taşır.

5. **Yanıta giren her şey bir saldırganın da okuyacağı şeydir.** Eskiden bozuk bir UUID `"Invalid UUID string: xyz"`
   dönüyordu; bu, kullandığımız kütüphaneyi ve kodu ele veriyordu. Bir veritabanı hatası adresi, kullanıcı adını hatta
   parolayı döndürebilirdi. Artık iç ayrıntı loga gider, yanıta yalnızca kod ve katalog mesajı gelir. `ProblemDetailIT`
   bunu `10.0.0.7`, `disk full` ve `hunter2` taşıyan exception'larla sınar.

6. **`@PreAuthorize` reddi önce MVC'ye gelir.** Rol yetmezse `AuthorizationDeniedException` controller çağrısında
   oluşur, yani önce bizim handler'ımızdan geçer. Genel `@ExceptionHandler(Exception.class)` onu yakalarsa 403, 500 olur.
   Handler'daki `leaveToSecurityChain` aynı exception'ı yeniden atar ve güvenlik zinciri 403'ü başlığıyla yazar.
   Bunu deneyerek bulduk (Alıştırma 7).

7. **Bir header iki işi görür.** 401'de `WWW-Authenticate: Bearer error="invalid_token"` yerinde duruyor; OAuth
   istemcileri ona bakar. Gövde ise insan ve genel istemci içindir. Başlığı Spring Security yazar, gövdeyi biz ekleriz;
   ikisini birden yeniden yazmadık.

8. **İz, gateway'den servise aynı kimlikle geçer.** Gateway izi başlatır, `RestClient` `traceparent` başlığını ekler,
   servis aynı izin altında yeni bir span açar. Kullanıcı ekran görüntüsündeki `traceId`'yi gönderdiğinde iki projenin
   logunda da aynı satırı bulursunuz. İzler henüz bir yere gönderilmiyor; kimlik yine de her yerde aynı.

9. **Derleyici de exception üretir.** `default`'suz `switch`, derleyicinin eklediği gizli bir
   `throw new MatchException(...)` içerir. ArchUnit kuralı onu bytecode'da gördü ve ilk çalıştığında kırıldı. Kural
   `MatchException`'ı bilerek dışarıda bırakıyor.

10. **Kod bir string; testi metin taraması.** Derleyici `"EVT-BUS-0005"`'in katalogda olup olmadığını bilmez.
    `ErrorCatalogTest` kaynak kodu metin olarak tarar, yorumları atlar ve her `new BusinessException(...,"EVT-...")`'i
    katalogla ve tipiyle karşılaştırır. Bedeli: kod bir sabitten geliyorsa (`PlatformErrorCodes.UNEXPECTED`) tipini
    denetleyemez.

11. **Kesme işareti tuzağı.** Katalog `MessageFormat` kullanır ve orada `'` kaçış karakteridir:
    `token'ı gerektirir` yazarsanız `'` ve sonrası kaybolur. Türkçede kesme işareti sık kullanılır, bu yüzden her mesajda
    `''` yazılır ve test tek `'`'yi yakalar.

12. **Bilinen sorun: tek yanıtta iki dil.** `title` ve `detail` Türkçe, ama `errors` listesindeki alan mesajları
    Hibernate Validator'dan gelir ve `Accept-Language`'a uyar (Alıştırma 3). Bunu step-01.18 (i18n) çözecek.

## Kendin dene

Keycloak ve event-service ayakta olsun (step-01.14'teki gibi). PowerShell 7:

```powershell
function Get-Token($u) {
  (Invoke-RestMethod -Method Post -Uri http://localhost:8180/realms/ticketing/protocol/openid-connect/token `
    -Body @{ grant_type = 'password'; client_id = 'ticketing-dev-cli'; username = $u; password = 'test' }).access_token
}
# PowerShell, application/problem+json'u metin saymaz ve Content'i bayt dizisi olarak verir; gövdeyi UTF-8 okuyun.
function Read-Body($r) { [Text.Encoding]::UTF8.GetString($r.RawContentStream.ToArray()) }
function Send-Api($method, $path, $user, $body, $type = 'application/json', $base = 'http://localhost:8081') {
  $p = @{ Method = $method; Uri = "$base/api/v1$path"; SkipHttpErrorCheck = $true; Headers = @{} }
  if ($user) { $p.Headers.Authorization = "Bearer $(Get-Token $user)" }
  if ($body) { $p.ContentType = $type; $p.Body = $body }
  $r = Invoke-WebRequest @p
  "$method $path -> $($r.StatusCode) $($r.Headers['Content-Type'])"
  Read-Body $r
}
$json = '{"name":"Konser","venue":"Ankara Arena","startsAt":"2027-03-01T19:00:00Z","capacity":500}'
$id = (Send-Api Post /events orhan $json)[1] | ConvertFrom-Json | ForEach-Object id

Send-Api Get /events $null $null
Send-Api Post /events ayse $json
Send-Api Post /events orhan '{"name":"","venue":"Arena","startsAt":"2027-03-01T19:00:00Z","capacity":0}'
Send-Api Post /events orhan '{"name":'
Send-Api Get "/events/$id" zeynep $null
Send-Api Post "/events/$id/publish" orhan $null
Send-Api Post "/events/$id/publish" orhan $null
Send-Api Post "/events/$id/cancel" zeynep $null
Send-Api Post "/events/$id/reschedule" orhan '{"startsAt":"2020-01-01T00:00:00Z"}'
Send-Api Get /events/xyz orhan $null
Send-Api Get /nope orhan $null
Send-Api Get '/events?limit=0' orhan $null
Send-Api Delete "/events/$id" orhan $null
Send-Api Post /events orhan 'merhaba' 'text/plain'
```

Her satır `application/problem+json` döner. Kodlar sırasıyla:

* `PLT-SEC-0001`, `PLT-SEC-0002`, `PLT-VAL-0001`, `PLT-VAL-0002`, `EVT-BUS-0001`
* (200), `EVT-BUS-0002`, `EVT-BUS-0004`, `EVT-VAL-0004`, `PLT-VAL-0002`
* `PLT-VAL-0005`, `PLT-VAL-0001`, `PLT-VAL-0006`, `PLT-VAL-0007`

Sürüm hatası için yol elle yazılır:
`Read-Body (Invoke-WebRequest http://localhost:8081/api/v9/events -SkipHttpErrorCheck -Headers @{ Authorization = "Bearer $(Get-Token orhan)" })`
→ `PLT-VAL-0003`.

## Alıştırmalar

1. **Kendi iz kimliğinizi verin.** W3C Trace Context biçiminde bir `traceparent` başlığıyla token'sız istek atın:

   ```powershell
   Read-Body (Invoke-WebRequest http://localhost:8081/api/v1/events -SkipHttpErrorCheck `
     -Headers @{ traceparent = '00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01' })
   ```

   Yanıttaki `traceId` hangisi? Başlıktaki dört parçadan hangisi iz, hangisi span? Başlığı bozun
   (`00-xyz-00f067aa0ba902b7-01`): istek reddediliyor mu, yoksa yeni bir iz mi başlıyor? Neden böyle olmalı?

2. **Gateway'den geçen iz.** Gateway'i de başlatın (`./gradlew -p api-gateway bootRun`). Aynı istekleri
   `-base http://localhost:8080` ile gönderin; yanıtlar aynı mı? Şimdi event-service'i durdurun ve bir
   token'la `Send-Api Get /events orhan -base http://localhost:8080` gönderin. Hangi kod geldi?
   Gateway'in konsolundaki `Downstream call failed` satırında hangi traceId var? (Beklenen: `502 PLT-API-0001`, aynı
   kimlik.) Gateway olmayan bir adres için ne döner (`/api/v1/nope`)?

3. **İki dil.** `?limit=0` isteğini üç dille gönderin:

   ```powershell
   foreach ($l in '', 'tr', 'de') {
     $h = @{ Authorization = "Bearer $(Get-Token orhan)" }
     if ($l) { $h['Accept-Language'] = $l }
     Read-Body (Invoke-WebRequest 'http://localhost:8081/api/v1/events?limit=0' -SkipHttpErrorCheck -Headers $h)
   }
   ```

   `detail` değişiyor mu? `errors[0].message` değişiyor mu? Neden? (İpucu: ikisi farklı yerlerden geliyor; bkz.
   Öğrenilecekler 12.)

4. **Tek kesme işareti.** event-service'in `errors/messages.properties`'ine `EVT-BUS-0003=İptal edilmiş etkinlik'i değiştiremezsiniz.`
   yazın ve `./gradlew -p event-service test --tests '*ErrorCatalogTest'` çalıştırın. Hangi test kırıldı? Mesaj
   `MessageFormat` ile biçimlenseydi kullanıcı ne görürdü? Geri alın.

5. **Yanlış tip.** `Event.java`'daki kapasite kontrolünde `new ValidationException("EVT-VAL-0003", ...)` yerine
   `new BusinessException(Reason.RULE_VIOLATION, "EVT-VAL-0003", ...)` yazın ve aynı testi çalıştırın. Test hangi dosyayı
   ve satırı gösteriyor? İki tipin HTTP durumu ne olurdu? Geri alın.

6. **Mesajsız kod.** Bir kontrolde kodu `EVT-BUS-0005` yapın. Hangi test kırılıyor? Test olmasaydı kullanıcı `detail`'de
   ne görürdü? (İpucu: `ClasspathErrorCatalog`, kodu döner ve uyarı loglar.) Geri alın.

7. **Güvenlik zincirine bırakmamak.** `TicketingExceptionHandler`'dan `leaveToSecurityChain` metodunu silin ve
   `./gradlew -p platform-starter integrationTest --tests '*ProblemDetailIT'` çalıştırın. Hangi test, hangi durum koduyla
   kırıldı? Neden? Geri alın.

8. **Yeni bir sebep.** `BusinessException.Reason`'a `GONE` ekleyin ve `./gradlew -p platform-starter compileJava`
   çalıştırın. Derleyici ne diyor, hangi satırı gösteriyor? Bu hata bir `Map` ile neden yakalanmazdı? Geri alın.

9. **JDK exception'ı.** `Event.java`'da bir kontrolde `throw new IllegalStateException("...")` yazın ve
   `./gradlew -p event-service test --tests '*ArchitectureTest'` çalıştırın. Hangi kural kırıldı? Bu exception
   yakalanmasaydı istemci ne alırdı? Geri alın.

10. **Servisin kendi handler'ı.** event-service'e `@RestControllerAdvice` taşıyan, içinde bir `@ExceptionHandler` metodu
    olan bir sınıf ekleyin ve aynı testi çalıştırın. Kural kaç ihlal buldu, neden iki? İki handler olsaydı hangisinin
    çalışacağı neye bağlı olurdu? Sınıfı silin.

11. **Belgedeki fark.** `git diff step-01.16 -- event-service/src/main/openapi/openapi.yaml` çalıştırın. 404 yanıtının
    içeriği nasıl değişti? `ProblemDetail` şemasındaki `required` listesinde hangi alanlar var, `traceId` neden yok?

## Sonraki adım

`step-01.18`: i18n (ADR-0017). Hata mesajları, yanıt başlıkları ve Bean Validation'ın alan mesajları kullanıcının dilini
(`Accept-Language`) izleyecek; bu adımın "tek yanıtta iki dil" sorunu kapanacak.
