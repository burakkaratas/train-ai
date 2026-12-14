# step-01.16: API belgesi: OpenAPI / springdoc

Karar: [ADR-0015](../adr/0015-api-belgesi-openapi-springdoc.md)

## Bu adımda ne yaptık?

Şimdiye kadar API'yi tanımanın tek yolu controller kodunu okumaktı. Bu adımda API'nin belgesi **koddan üretiliyor**.
Swagger UI'dan Keycloak ile giriş yapılıp korumalı uç noktalar denenebiliyor. Belge ayrıca bir dosyaya yazılıyor ve
kodla arasındaki her fark build'i kırıyor.

1. **platform-starter, beş projeye OpenAPI getirdi** (springdoc-openapi 3.3.0, OpenAPI 3.1):

   | Parça | Görevi |
   |---|---|
   | `TicketingOpenApiAutoConfiguration` | Başlık, sürüm, sunucu `/`, iki güvenlik şeması: `keycloak` (OAuth2 authorization code) ve `bearer` (elle token) |
   | `ticketingApiDocsSecurityFilterChain` | `/v3/api-docs`, `.yaml` ve `/swagger-ui/**` için token istemeyen ayrı zincir |
   | `OpenApiDefaultsEnvironmentPostProcessor` | Swagger UI'ın istemcisi `ticketing-web`, PKCE açık, anahtarlar sıralı |
   | `AuthorizationOperationCustomizer` | `@PreAuthorize`'ı okur, hiyerarşiyle hesaplanan rolleri belgeye yazar: `**Yetki:** CUSTOMER, ORGANIZER, ADMIN` ve `x-required-roles`; her korumalı işleme 401 ve 403 ekler |
   | `RecordContractModelConverter` | `@NullMarked` record'da `@Nullable` olmayan her alan `required` olur; `@NotBlank` ise `minLength: 1` |
   | `ErrorResponseContentCustomizer` | Hata yanıtlarına yanlışlıkla kopyalanan başarı gövdesini siler |
   | `AbstractOpenApiContractIT` (testFixtures) | Her projede sözleşme testi: belge, `src/main/openapi/openapi.yaml` ile birebir aynı mı? |

2. **build-logic'e `updateOpenApi` görevi.** Sözleşme dosyasını koddan yeniden yazar. Değişikliği bilerek yapan
   geliştirici bu görevi çalıştırır ve fark PR'da görünür.

3. **architecture-rules'a yeni kural: `ENDPOINTS_ARE_DOCUMENTED`.** Her uç nokta `@Operation(operationId, summary)`
   taşımak zorunda. `operationId`, istemci kodu üreten araçların metot adıdır; boş kalırsa springdoc Java metot adını
   kullanır ve bir yeniden adlandırma sözleşmeyi sessizce kırar.

4. **Yol `/api/v{version}/...` oldu.** Eskiden `/api/{version}/...` idi ve belgede `/api/1/events` görünüyordu.
   springdoc, `{version}`'dan önceki sabit `v` önekini korur; belge artık gerçek adresi gösteriyor: `/api/v1/events`.
   İstemcinin gördüğü yol değişmedi; değişen, `/api/1/events`'in artık 404 olması.

5. **Gateway'de toplu Swagger UI.** <http://localhost:8080/swagger-ui.html> bütün servislerin belgesini bir açılır
   listede gösterir. Gateway, `/v3/api-docs/event-service` isteğini event-service'in `/v3/api-docs`'una yönlendirir.
   Sunucu adresi göreli (`/`) olduğu için "Try it out" isteği sayfanın açıldığı yere, yani gateway'e gider.

6. **Üretimde kapalı.** `springdoc.api-docs.enabled=false` (ortam değişkeni `SPRINGDOC_API_DOCS_ENABLED=false`)
   belgeyi, UI'ı ve açık güvenlik zincirini birlikte kapatır. Bu yollar o zaman diğer her yol gibi token ister.

7. **Keycloak'ta `ticketing-web` istemcisine dört yönlendirme adresi eklendi:**
   `http://localhost:808{1,2,3,4}/swagger-ui/oauth2-redirect.html`. Gateway'inki (8080) zaten vardı.

## Eski ve yeni

| | Eski (step-01.15) | Yeni (step-01.16) |
|---|---|---|
| API belgesi | Yok; kod okunur | `/v3/api-docs`, `/v3/api-docs.yaml`, Swagger UI |
| Korumalı uç noktayı denemek | curl + elle token | UI'da "Authorize" → Keycloak girişi (PKCE) |
| Hangi rol gerekli? | `@PreAuthorize`'ı oku | Belgede yazar, hiyerarşi dahil |
| Zorunlu alan | Belgede yok | `required`; `@Nullable` olan isteğe bağlı |
| API değişikliği | Fark edilmez | `OpenApiContractIT` kırılır; `updateOpenApi` ile bilerek güncellenir |
| Belgesiz uç nokta | — | ArchUnit build'i kırar |
| Yol | `/api/{version}/events` (`/api/1` de çalışır) | `/api/v{version}/events` (`/api/1` 404) |

## Öğrenilecekler

1. **Belge koddan, kod belgeden değil.** İki yol var: önce OpenAPI dosyasını yazıp kodu ondan üretmek (design-first)
   ya da kodu yazıp belgeyi ondan üretmek (code-first). Biz code-first seçtik ama sözleşme dosyasını da depoda
   tutuyoruz. Böylece design-first'ün asıl getirisi olan "API değişikliği PR'da görünür" bize de kalıyor.

2. **Sözleşme testi, kaza ile kararı ayırır.** `EventResponse.name` alanını `title` yapın: derlenir, birim testleri
   geçer, ama `OpenApiContractIT` kırılır ve `./gradlew updateOpenApi` komutunu önerir. Görev çalışınca fark
   `openapi.yaml`'da görünür. Kırıcı bir değişiklik artık kazara yapılamaz; ancak bilerek ve görünür biçimde yapılır.
   (Farkı "kırıcı / kırıcı değil" diye sınıflandırmak step-01.21'in işi: oasdiff.)

3. **Swagger UI gizli değer tutamaz.** Tarayıcıda çalışır; orada duran her şey herkesindir. Bu yüzden `ticketing-web`
   public istemcidir (secret yok) ve PKCE kullanır. Keycloak bunu zorunlu tutar: `code_challenge` olmadan giriş
   reddedilir. RFC 9700 (OAuth 2.0 Security BCP) public istemciler için PKCE'yi şart koşar.

4. **Neden `openIdConnect` değil de `oauth2` şeması?** OpenAPI'de `openIdConnect` şeması yalnızca discovery adresini
   verir ve en temiz yoldur. Ama Swagger UI 5.36'da Authorize penceresi ilk açılışta Keycloak bölümünü göstermiyor,
   ikinci açılışta gösteriyor; üstelik realm'deki bütün scope'ları listeliyor. Bunu tarayıcıda deneyerek bulduk.
   Adresleri elle veren `oauth2` şeması ilk açılışta çalışıyor ve yalnızca `openid`'i gösteriyor.

5. **Belgenin kendi güvenlik zinciri var.** Belge yolları ayrı bir `SecurityFilterChain`'de `permitAll`. İlk denemede
   `/v3/api-docs` açıldı ama `/v3/api-docs.yaml` 401 döndü: eşleştiriciye ayrıca yazılması gerekiyordu.
   `OpenApiDocumentationIT` dört yolu da deniyor. Belge kapatılınca zincir de kalkar; o yollar 401 (token yok) ya da
   404 (token var, sayfa yok) döner.

6. **Rol belgesi elle yazılmaz.** `AuthorizationOperationCustomizer`, `@PreAuthorize("hasRole('CUSTOMER')")`'ı okur ve
   `RoleHierarchy`'ye sorar: bu role kimler ulaşır? Cevap `CUSTOMER, ORGANIZER, ADMIN`. Kural değişince belge kendiliğinden
   değişir; elle yazılan bir "Yetki" satırı ise ilk değişiklikte yalan olurdu.

7. **`required` kendiliğinden gelmez.** swagger-core yalnızca `@NotNull` / `@NotBlank` alanları zorunlu sayar. Oysa
   projede null olmama varsayılan (`@NullMarked`, step-01.8). `RecordContractModelConverter` bu sözleşmeyi belgeye
   taşır: `@Nullable` yazmadığınız her alan `required`'dır. Belge ile NullAway aynı şeyi söyler.

8. **Görünmemesi gereken parametre.** Controller'lar `AuthenticatedUser`'ı parametre olarak alır. springdoc onu
   istemcinin göndermesi gereken bir sorgu parametresi sanır. `SpringDocUtils...addRequestWrapperToIgnore` satırı onu
   belgeden siler; kullanıcı istekten değil token'dan gelir.

9. **Hata yanıtının gövdesi.** `@ApiResponse(responseCode = "404")` yazıp içerik vermezseniz springdoc metodun dönüş
   tipini (`EventResponse`) 404'e de kopyalar. Bu yanlıştır; 404 bir etkinlik dönmez. `ErrorResponseContentCustomizer`
   bu kopyayı siler. Hata gövdesinin gerçek şeması (ProblemDetail) step-01.17'de eklenecek.

10. **Doğrulama yetkiden önce.** `ayse` (müşteri) geçersiz bir gövdeyle etkinlik oluşturmayı denerse 400 alır; geçerli
    gövdeyle 403. `@Valid` doğrulaması, metodu saran `@PreAuthorize`'dan önce çalışır. Yani yetkisi olmayan biri de
    doğrulama kurallarını öğrenebilir. Bu kurallar zaten belgede açık olduğu için şimdilik kabul edildi; roadmap'te
    bilinen sorunlar arasında.

## Kendin dene

Keycloak, event-service ve gateway ayakta olsun (step-01.14'teki gibi).

**Önce realm'i güncelleyin.** Keycloak `--import-realm` ile var olan realm'i yeniden yüklemez. İki seçenek var:

* Her şeyi sıfırlamak (kullanıcıların rol değişiklikleri de gider): `docker compose down -v` ve `docker compose up -d`
* Sadece `ticketing-web`'in yönlendirme adreslerini dosyadan kopyalamak (PowerShell 7, depo kökünde):

```powershell
$kc = 'http://localhost:8180'
$admin = (Invoke-RestMethod -Method Post -Uri "$kc/realms/master/protocol/openid-connect/token" `
  -Body @{ grant_type = 'password'; client_id = 'admin-cli'; username = 'admin'; password = 'admin' }).access_token
$h = @{ Authorization = "Bearer $admin" }
$client = (Invoke-RestMethod -Uri "$kc/admin/realms/ticketing/clients?clientId=ticketing-web" -Headers $h)[0]
$file = (Get-Content -Raw keycloak/ticketing-realm.json | ConvertFrom-Json).clients |
  Where-Object clientId -eq 'ticketing-web'
$client.redirectUris = $file.redirectUris
Invoke-RestMethod -Method Put -Uri "$kc/admin/realms/ticketing/clients/$($client.id)" -Headers $h `
  -ContentType 'application/json; charset=utf-8' -Body ($client | ConvertTo-Json -Depth 10)
```

**Sonra tarayıcıda:**

1. <http://localhost:8081/swagger-ui.html> adresini açın. `events` başlığı altında altı işlem var; her birinin
   açıklamasında gereken roller yazıyor.
2. **Authorize** → `keycloak (OAuth2, authorizationCode)` bölümünde `openid` seçili → **Authorize**. Keycloak giriş
   sayfası açılır: `orhan` / `test`. Pencere kapanır, kilit simgeleri kapalı görünür.
3. `POST /api/v1/events` → **Try it out** → örnek gövdeyi doldurun → **Execute**. Beklenen: `201`, `Location` başlığı.
4. Aynısını <http://localhost:8080/swagger-ui.html> (gateway) üzerinden yapın. Üstteki açılır listede `event-service`
   seçili. "Request URL" `http://localhost:8080/api/v1/events...` ile başlar: istek gateway'den geçer.

Belge dosyası olarak:

```powershell
Invoke-RestMethod http://localhost:8081/v3/api-docs.yaml
```

## Alıştırmalar

1. **PKCE'siz giriş.** Tarayıcıda şu adresi açın (Swagger UI'ın yaptığının `code_challenge`'sız hâli):
   `http://localhost:8180/realms/ticketing/protocol/openid-connect/auth?client_id=ticketing-web&response_type=code&scope=openid&redirect_uri=http://localhost:8081/swagger-ui/oauth2-redirect.html`
   Keycloak giriş sayfası bile göstermeden geri yönlendirir. Adres çubuğunda ne yazıyor? (`error=invalid_request`,
   `Missing parameter: code_challenge_method`.) Bu kural Keycloak'ta nerede tanımlı? (İpucu: `ticketing-realm.json`,
   `pkce.code.challenge.method`.)

2. **Yabancı yönlendirme.** Aynı adreste `redirect_uri`'yi `http://evil.example/cb` yapın. Keycloak bu sefer neden geri
   yönlendirmiyor da kendi hata sayfasını ("Geçersiz paremetre: redirect_uri") gösteriyor? Yönlendirseydi saldırgan
   neyi ele geçirirdi?

3. **Başka bir origin token alamaz.** Token uç noktasına iki farklı `Origin` ile istek atın:

   ```powershell
   foreach ($o in 'http://localhost:8081', 'http://evil.example') {
     $r = Invoke-WebRequest -Method Post -SkipHttpErrorCheck -Headers @{ Origin = $o } `
       -Uri http://localhost:8180/realms/ticketing/protocol/openid-connect/token `
       -Body @{ grant_type = 'authorization_code'; client_id = 'ticketing-web'; code = 'x'; code_verifier = 'abc'
                redirect_uri = 'http://localhost:8081/swagger-ui/oauth2-redirect.html' }
     "$o -> $($r.StatusCode)"
   }
   ```

   Beklenen: `8081 -> 400` (kod geçersiz, ama origin kabul), `evil.example -> 403`. Keycloak izinli origin'leri nereden
   biliyor? (İpucu: `webOrigins: ["+"]`.)

4. **Rol değişince belge değişir.** `EventController.list` metodunun `@PreAuthorize`'ını `hasRole('ORGANIZER')` yapın ve
   `./gradlew -p event-service updateOpenApi` çalıştırın. `git diff event-service/src/main/openapi` ne gösteriyor?
   (`listEvents`'in açıklamasından ve `x-required-roles`'tan `CUSTOMER` düşer.) Geri alın: `git checkout` ve görevi
   tekrar çalıştırın.

5. **İsteğe bağlı alan.** `EventResponse.venue`'yu `@Nullable String venue` yapıp `updateOpenApi` çalıştırın. Farkta iki
   değişiklik var: `venue`'nun tipi ve `required` listesi. Hangisi istemci için kırıcı? Geri alın.

6. **Sözleşme kırılınca.** `EventResponse.name`'i `title` yapın (bütün kullanımlarıyla) ve
   `./gradlew -p event-service integrationTest` çalıştırın. Hangi test, hangi mesajla kırılıyor? Mesaj size ne yapmanızı
   söylüyor? Geri alın.

7. **Gizlenen parametre.** `TicketingOpenApiAutoConfiguration`'daki `SpringDocUtils...addRequestWrapperToIgnore` satırını
   silip `updateOpenApi` çalıştırın. Her işleme hangi parametre ekleniyor? İstemci bu parametreyi gönderseydi ne olurdu?
   Geri alın.

8. **Hata gövdesi.** Aynı sınıftaki `ErrorResponseContentCustomizer` bean'ini silip `updateOpenApi` çalıştırın. `404`
   yanıtları hangi şemayı kazandı? Neden yanlış? Geri alın.

9. **Belgesiz uç nokta.** `EventController.cancel`'ın `@Operation`'ından yalnızca `operationId`'yi silin ve
   `./gradlew -p event-service test --tests '*ArchitectureTest'` çalıştırın. Hangi kural kırılıyor? Kural olmasaydı
   belgede `operationId` ne olurdu? Geri alın.

10. **Sürüm öneki.** Bir token'la `GET /api/v1/events`, `/api/1/events`, `/api/V1/events`, `/api/v1.0/events` ve
    `/api/v9/events` isteyin (doğrudan 8081'e). Hangileri 200, 404, 400? `v1.0` neden çalışıyor? (İpucu: Spring sürümü
    sayı olarak karşılaştırır, step-01.12.)

11. **Doğrulama mı yetki mi?** `ayse` ile `POST /api/v1/events`'e önce boş gövde (`{}`), sonra geçerli gövde gönderin.
    Neden ilki 400, ikincisi 403? Swagger UI'da `ayse` ile giriş yapıp aynısını deneyin.

12. **Gateway ve iç uç noktalar.** Gateway UI'ında `GET /api/v1/internal/thread-info`'yu `ada` ile deneyin: 404. Aynı
    istek doğrudan 8081'de 200. Belge bu uç noktayı gösterdiği hâlde gateway neden geçirmiyor? (İpucu: step-01.10, rota
    kuralları.)

13. **Üretim ayarı.** event-service'i belge kapalı olarak ikinci bir portta başlatın:

    ```powershell
    $env:SERVER_PORT = '8085'; $env:SPRINGDOC_API_DOCS_ENABLED = 'false'; ./gradlew -p event-service bootRun
    ```

    `http://localhost:8085/v3/api-docs`'u token'sız ve token'lı isteyin. Neden biri 401, diğeri 404? Hangisi saldırgana
    daha az bilgi verir? İşiniz bitince uygulamayı durdurup iki ortam değişkenini silin
    (`Remove-Item Env:SERVER_PORT, Env:SPRINGDOC_API_DOCS_ENABLED`).

## Sonraki adım

`step-01.17`: Hata modeli: ProblemDetail (ADR-0016). Bugün üç farklı biçimde dönen hatalar (gövdesiz 401/403,
ProblemDetail, boş 404) tek biçime gelecek ve hata şeması belgeye girecek.
