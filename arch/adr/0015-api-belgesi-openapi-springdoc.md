---
status: "accepted"
date: 2026-12-14
decision-makers: [proje ekibi]
---

# API belgesini koddan üret (springdoc), Swagger UI'dan Keycloak ile giriş yap, belgeyi repoda sözleşme olarak tut

## Bağlam ve Problem

inventory-service'in yedi uç noktası var. Ama istemci geliştiricinin bunlar hakkında bilgi alabileceği tek yer kaynak kod.
Hangi alanın zorunlu olduğu, hangi rolün gerektiği, `POST /events`'in 201 döndüğü, başkasının taslağının 404 verdiği
hiçbir yerde yazmıyor.

OWASP API Security Top 10'un dokuzuncu maddesi (API9:2023 Improper Inventory Management) iki şey öneriyor: belge otomatik
üretilsin ("Generate documentation automatically by adopting open standards") ve yalnızca API'yi kullanma yetkisi
olanlara açık olsun ("Make API documentation available only to those authorized to use the API").

Sorular:

1. **Belge nasıl üretilecek?** Koddan mı, elle yazılmış bir sözleşmeden mi, testlerden mi?
2. **Hangi arayüz?** Swagger UI, Scalar, Redoc?
3. **Arayüzden istek nasıl denenecek?** API JWT istiyor (ADR-0013); arayüz token'ı nereden alacak?
4. **Belge kime açık?** Geliştirmede, üretimde?
5. **Gateway** ne gösterecek? Kendi controller'ı yok.
6. **Belge kodla birlikte değişirken** API'deki bilinçsiz bir değişiklik nasıl fark edilecek?
7. **Kodun söylemediği şeyler** (roller, 201, iş kuralı hataları) belgeye nasıl girecek?

Kural (ADR-0013'ten beri): her özellik beş projeye de platform-starter, build-logic ve architecture-rules üzerinden gelir.

## Karar Etkenleri

* **Belge koddan sapmamalı.** Elle güncellenen belge eskir. OWASP API9 da eski belgeyi açık olarak sayıyor.
* **Tek yerde, beş projede.** Güvenlik şeması, giriş ayarı ve kurallar her serviste kopyalanmamalı.
* **Gerçekten çalışmalı.** "Try it out" düğmesi gerçek bir Keycloak token'ıyla gerçek isteği göndermeli.
* **Tarayıcı için güvenli giriş.** Swagger UI tarayıcıda çalışır, gizli anahtar saklayamaz.
* **Doğru olmalı.** Belgedeki yanlış bilgi, belgenin olmamasından kötüdür. Üretilen istemci yanlış tiplerle derlenir.
* **Değişiklik görünür olmalı.** Bir DTO alanının adını değiştirmek istemcileri kırar; bu değişiklik kod incelemesinde
  görülmeli.

## Değerlendirilen Seçenekler

Belge üretimi:

* **Koddan, çalışma anında (springdoc-openapi 3.x)**
* Sözleşmeden koda (API-first: elle yazılmış OpenAPI YAML + openapi-generator)
* Testlerden (Spring REST Docs + restdocs-api-spec)
* Springfox

Arayüz:

* **Swagger UI**
* Scalar
* Redoc

Arayüzde giriş:

* **`oauth2` şeması, Authorization Code + PKCE, adresler açıkça yazılı**
* `openIdConnect` şeması (adresler discovery belgesinden)
* Yalnızca `bearer` (token elle yapıştırılır)
* Implicit grant

Belgeye erişim:

* **Geliştirmede açık, üretimde kapalı (ayarla)**
* Her ortamda açık
* Her ortamda kapalı, açmak isteğe bağlı

Gateway:

* **Servislerin belgeleri gateway'deki tek Swagger UI'da**
* Her servis yalnızca kendi arayüzünde

Sözleşmenin izlenmesi:

* **Belge repoda (`src/main/openapi/openapi.yaml`) ve fark testi**
* Belge yalnızca çalışma anında
* Build'de dosyaya yazmak (springdoc-openapi-gradle-plugin), karşılaştırmadan

## Karar

Seçilen seçenekler:

* **Üretim:** Belge koddan üretilir: springdoc-openapi 3.3.0 (Spring Boot 4.2 hattı), OpenAPI 3.1.
* **Arayüz:** Swagger UI.
* **Giriş:** `keycloak` adında bir `oauth2` şeması: Authorization Code + PKCE (S256), public istemci `reservation-web`,
  kapsam `openid`. Yanında, başka yoldan alınmış token'ı yapıştırmak için bir `bearer` şeması var; ikisinden biri yeter.
* **Erişim:** Belge ve arayüz varsayılan olarak açık ve token istemez. Üretimde `springdoc.api-docs.enabled=false` ile
  kapanır; o zaman belge yolları da token ister (401). Hangi ortamın bunu ayarlayacağı dağıtım adımında yazılır.
* **Gateway:** `http://localhost:8080/swagger-ui.html` servislerin belgelerini açılır menüde listeler. Belgedeki sunucu
  adresi göreli (`/`) olduğu için "Try it out" istekleri de gateway'den geçer.
* **Sözleşme:** Her projede `src/main/openapi/openapi.yaml`. `OpenApiContractIT`, koddan üretilen belgeyle bu dosyayı
  karşılaştırır. Bilinçli bir değişiklikten sonra `./gradlew updateOpenApi` dosyayı yeniden yazar.
* **Kodun söylemediği:** Roller, 401/403 yanıtları ve zorunlu alanlar platform-starter'da koddan türetilir. İşlem adı,
  özet ve iş kuralı yanıtları (`201`, `404`, `409`) controller'da `@Operation` ve `@ApiResponse` ile yazılır. Bir ArchUnit
  kuralı her uç noktada `@Operation(operationId, summary)` ister.

### Ne nerede?

| Parça | Yer | Görevi |
|---|---|---|
| `springdoc-openapi-starter-webmvc-ui` | platform-starter (`api`) | Belge ve Swagger UI beş projeye gelir |
| `ReservationOpenApiAutoConfiguration` | platform-starter | Başlık (`spring.application.name`), göreli sunucu `/`, `keycloak` ve `bearer` şemaları; belge yolları için ayrı güvenlik zinciri; `AuthenticatedUser` parametresini belgeden gizler |
| `OpenApiDefaultsEnvironmentPostProcessor` | platform-starter | `client-id=reservation-web`, PKCE açık, `openid` seçili, alfabetik sıra, `application/json`, `@Nullable` → `"null"` tipi |
| `AuthorizationOperationCustomizer` | platform-starter | `@PreAuthorize`'dan "Yetki: PROVIDER, ADMIN" satırı ve `x-required-roles`; 401 ve 403 yanıtları. Roller hiyerarşiden hesaplanır |
| `RecordContractModelConverter` | platform-starter | `@NullMarked` record'da `@Nullable` olmayan her alan `required`; `@NotBlank` → `minLength: 1` |
| `ErrorResponseContentCustomizer` | platform-starter | springdoc'un hata yanıtlarına kopyaladığı başarılı yanıt gövdesini siler |
| `AbstractOpenApiContractIT` | platform-starter testFixtures | Belge ve arayüz token'sız açılır; Swagger UI PKCE ile, gizli anahtarsız; belge = repodaki dosya |
| `updateOpenApi` görevi, sözleşme dosyası yolu | build-logic | Her serviste aynı yol ve aynı görev |
| `ENDPOINTS_ARE_DOCUMENTED` | architecture-rules | Her `@RestController` uç noktası `@Operation(operationId, summary)` taşır |
| Belge route'u ve `springdoc.swagger-ui.urls` | api-gateway | `/v3/api-docs/inventory-service` → inventory-service'in `/v3/api-docs` |
| Swagger UI redirect adresleri | `keycloak/reservation-realm.json` | `http://localhost:808{1..4}/swagger-ui/oauth2-redirect.html` (birebir; 8080 zaten vardı) |

### Giriş akışı

```
Swagger UI (tarayıcı, localhost:8081)          Keycloak (localhost:8180)
  "Authorize" → keycloak (OAuth2, PKCE)
  code_verifier üretir, S256 ile code_challenge
  ── yeni pencere ─────────────────────────────▶ /protocol/openid-connect/auth
                                                  ?client_id=reservation-web&code_challenge=...&code_challenge_method=S256
                                                  kullanıcı adı + şifre
  ◀── /swagger-ui/oauth2-redirect.html?code=... ─
  POST /token (code + code_verifier), CORS ────▶ webOrigins "+" → Origin redirect adreslerinden biriyse izin
  ◀── access_token (aud: reservation-api, azp: reservation-web)
  "Execute" → GET /api/v1/events
              Authorization: Bearer <token>   (servis token'ı kendisi doğrular, ADR-0013)
```

### Sonuçlar

* İyi, çünkü belge koddan çıkıyor. Controller, DTO ve Bean Validation kısıtları (`@Max(100)`, `@Size(max = 200)`)
  belgeye kendiliğinden giriyor; ayrıca bakımı yapılacak bir YAML yok.
* İyi, çünkü belge bizim tutarsızlıklarımızı da gösterdi:
  * **Sürüm yolu.** `@RequestMapping("/api/{version}/events")` belgede `/api/1/events` olarak çıktı. Denendiğinde
    `/api/1`, `/api/V1` ve `/api/v1.0` adreslerinin hepsinin aynı kaynağa ulaştığı görüldü. Eşleme
    `/api/v{version}/events` yapıldı (ADR-0011'e not düşüldü): artık `/api/1` ve `/api/V1` 404 dönüyor ve belge yolu
    doğru yazıyor. `/api/v1.0` hâlâ çalışıyor, çünkü sürüm ayrıştırıcısı `1.0`'ı `1` ile aynı sayıyor.
  * **Hata gövdeleri üç ayrı biçimde.** Doğrulama ve sürüm hataları Boot'un `/error` JSON'unu, domain hataları
    ProblemDetail'i döndürüyor; `GET` 404'ü ve rol 403'ü ise gövdesiz. Bu yüzden belge şimdilik hata gövdesinin şemasını
    yazmıyor (yanlış şema yazmaktansa hiç yazmamak). Tek biçim ve ProblemDetail şeması step-01.17'de (ADR-0016).
* İyi, çünkü roller ikinci kez yazılmıyor, `@PreAuthorize`'dan okunuyor. Kod ile belge ayrışamaz.
* İyi, çünkü belge repoda. API değişikliği PR diff'inde görünüyor; bilinçsiz değişiklik build'i kırıyor (denendi:
  `EventResponse.name` → `title` yapılınca `OpenApiContractIT` kırıldı). Kırıcı değişiklik denetimi (oasdiff) bu dosya
  üzerinden CI'da eklenebilir (step-01.21).
* İyi, çünkü Swagger UI gizli anahtar taşımıyor. PKCE açık, `client_secret` alanı boş (test denetliyor).
* Kötü, çünkü belge açıkken API envanteri token'sız okunabiliyor. Bu, geliştirme kolaylığı için bilerek verilmiş bir
  ödün; üretimde kapatma ayarı var ama henüz bir üretim ortamı yok.
* Kötü, çünkü giriş adresleri Keycloak'a özgü (`/protocol/openid-connect/auth`). `openIdConnect` şeması bu adresleri
  discovery'den okurdu, ama Swagger UI 5.36'da sorunluydu (aşağıda). Kimlik sağlayıcı değişirse tek bir metot değişir.
* Kötü, çünkü controller'lar anotasyonla kalabalıklaşıyor. `@Operation` ve `@ApiResponse` satırları iş kodunun
  yanında duruyor. İş kuralı yanıtlarını (404, 409) koddan çıkarmanın güvenilir bir yolu yok.
* Kötü, çünkü `@Valid` doğrulaması `@PreAuthorize`'dan önce çalışıyor. Müşteri, geçersiz bir gövdeyle `POST /events`
  isteği atınca 403 değil 400 alıyor. Sırası şöyle: argüman çözümleme, sonra metot güvenliği proxy'si. Bu durum
  doğrulama kurallarını rolü olmayan birine gösteriyor; ama aynı kurallar belgede de yazıyor. Yetkiyi URL düzeyine almak
  ADR-0014'ün kararını değiştirir, şimdilik bilinen sorun.
* Nötr, çünkü springdoc OpenAPI 3.2 üretemiyor (swagger-core desteklemiyor). 3.1 yeterli.

### Doğrulama

Otomatik:

| Test | Ne kanıtlıyor |
|---|---|
| `OpenApiContractIT` (her projede) | Belge ve arayüz token'sız açılır (`.yaml` dahil); Swagger UI `reservation-web` + PKCE, gizli anahtarsız; belge = repodaki dosya |
| `OpenApiDocumentationIT` (platform-starter) | OpenAPI 3.1, sunucu `/`, `keycloak` adresleri issuer'dan, iki şema; roller hiyerarşiden; `AuthenticatedUser` parametre değil |
| `OpenApiDisabledIT` (platform-starter) | Belge kapalıyken `/v3/api-docs`, `.yaml`, `/swagger-ui/index.html`, `/swagger-ui.html` → 401 |
| `AuthorizationOperationCustomizerTest` | Hiyerarşi, sınıf düzeyi kural, `isAuthenticated()`, karmaşık ifade, uç noktada yazılan yanıt korunur |
| `RecordContractModelConverterTest` | `required`, `minLength: 1`, `@NullUnmarked` dokunulmaz; dönüştürücüsüz swagger-core'un eksikleri |
| `ErrorResponseContentCustomizerTest` | Kopyalanan gövde silinir, bilerek yazılan hata gövdesi kalır |
| `ApiDocsAggregationIT` (api-gateway) | Gateway belgeyi token'sız ve doğru yola çevirerek getirir; Swagger UI servisleri listeler |
| `ArchitectureTest` (her projede) | `ENDPOINTS_ARE_DOCUMENTED` (denendi: `@Operation` silinince kırıldı) |
| `EventControllerWebTest` | `/api/1/...` ve `/api/V1/...` 404 |

Canlı, gerçek Chrome'da (headless, DevTools protokolüyle sürüldü):

* `localhost:8081/swagger-ui/index.html` adresinde "Authorize" penceresinde `client_id=reservation-web` dolu, gizli anahtar
  boş ve `openid` seçili geldi.
* Giriş penceresinde Keycloak adresinde `code_challenge_method=S256` vardı. orhan ile giriş yapıldı. Token'da
  `aud=reservation-api`, `azp=reservation-web` vardı.
* "Try it out → Execute" isteği `http://localhost:8081/api/v1/events?limit=20` adresine gitti; curl satırında
  `Authorization: Bearer` vardı ve yanıt 200 döndü.
* Aynısı gateway'de (`localhost:8080`) da denendi: istek `http://localhost:8080/api/v1/events` adresine gitti ve 200
  döndü.
* Keycloak CORS: token isteğinde `Origin: http://localhost:8081` izinli. `Origin: http://evil.test` ile istek 403 aldı.
  Preflight (OPTIONS) her origin'e izin veriyor; denetim asıl istekte yapılıyor.

## Seçeneklerin Artı ve Eksileri

### springdoc-openapi 3.x (seçilen)

* İyi, çünkü Spring MVC'nin kendi eşleme bilgisini okur: yol, parametre, gövde, Bean Validation, Spring Security
  (`@AuthenticationPrincipal` gizlenir). Spring Framework 7'nin API versiyonlamasını da tanır (yol önekli eşlemede).
* İyi, çünkü 3.x hattı Spring Boot 4 için; 3.3.0, Boot 4.2.0 üzerine kurulu. Türkçe locale hatası (#3462) bu sürümde
  düzeltilmiş.
* İyi, çünkü özelleştirme noktaları var (`GlobalOperationCustomizer`, `ModelConverter`); kuralları bir kez yazıp beş
  projeye vermek mümkün.
* Kötü, çünkü bir topluluk projesidir, Spring ekibi bakmaz.
* Kötü, çünkü bazı yanlışları sessizce üretir: `@ApiResponse(404)` yanıtına başarılı yanıtın gövdesini kopyalar,
  `@Size(max)` ile `@NotBlank`'ın `minLength`'ini sıfırlar, anotasyonsuz alanları ve tüm yanıt alanlarını isteğe bağlı
  yazar. Üçü de platform-starter'da düzeltildi ve testleri var.

### API-first: elle yazılmış OpenAPI + openapi-generator

* İyi, çünkü sözleşme önce yazılır. İstemci ve sunucu paralel geliştirilebilir. Sözleşme lint'lenip karşılaştırılabilir.
* Kötü, çünkü YAML elle bakılır. Üretilen arayüzler ve modeller kodun içine girer.
* Kötü, çünkü Spring Boot 4 desteği isteğe bağlıdır: `spring` üretecinde `useSpringBoot4` varsayılan olarak `false`,
  `useSpringBoot3` ise `true`. Jackson 3 desteği de ayrı bir seçenek (`useJackson3`).
* Kötü, çünkü kodumuzun bazı kurallarını (hexagonal paketler, `@PreAuthorize` zorunluluğu, record DTO) üretecin
  şablonlarına uydurmak gerekir. API'yi tek ekip yazıp kullandığı için önce sözleşme yazmanın getirisi küçük.

### Spring REST Docs + restdocs-api-spec

* İyi, çünkü belge yalnızca geçen testlerden üretilir. Belgelenen her şey test edilmiş olur.
* Kötü, çünkü restdocs-api-spec yalnızca OpenAPI 3.0.1 üretir ve "maintenance" aşamasındadır. Tek bakımcısı vardır;
  Spring Boot 4 desteği 0.20.0'da geldi ve sonraki sürüm notu Boot 4 ile sorunlar olabileceğini söylüyor.
* Kötü, çünkü her uç nokta için ayrıca belge testi yazılır; Swagger UI gibi bir arayüz kendiliğinden gelmez.

### Springfox

* Kötü, çünkü son sürümü 3.0.0, 2020'de çıktı. Jakarta EE ve Spring Boot 3/4 desteği yok.

### Swagger UI (seçilen)

* İyi, çünkü springdoc'un varsayılanı. OAuth2 Authorization Code + PKCE'yi destekler, "Try it out" ile isteği gönderir.
* Kötü, çünkü arayüzü eski görünür; `openIdConnect` şemasında sorun çıktı (aşağıda).

### Scalar

* İyi, çünkü modern bir arayüzü var. springdoc'un kendi starter'ı var. PKCE'yi destekliyor (`x-usePkce`).
* Kötü, çünkü sürümleri çok sık çıkıyor (haftada birkaç kez); Scalar 0.6 güncellemesinde model bağlantılarının biçimi değişti. Ayrıca
  GHSA-c925-vm88-mpp9 açığı, Scalar starter'larının istemcinin gönderdiği forwarded başlıklara güvendiğini gösterdi.

### Redoc

* İyi, çünkü okunabilir, üç panelli bir belge üretir; OpenAPI 3.2'yi de destekler.
* Kötü, çünkü açık kaynak sürümde istek deneme yoktur; bu adımda istenen buydu.

### `oauth2` şeması, adresler açıkça yazılı (seçilen)

* İyi, çünkü "Authorize" penceresi ilk açılışta Keycloak bölümünü gösteriyor ve yalnızca belgede yazan `openid`
  kapsamını listeliyor.
* İyi, çünkü RFC 9700 §2.1.1 (OAuth 2.0 Security BCP) public istemcilerin PKCE kullanmasını ZORUNLU tutuyor; springdoc'ta
  PKCE varsayılan olarak kapalı, açıkça açıldı.
* Kötü, çünkü adres düzeni Keycloak'a özgü.

### `openIdConnect` şeması (discovery)

* İyi, çünkü standart: adresler `/.well-known/openid-configuration`'dan okunur, kimlik sağlayıcıya özgü yol yazılmaz.
* Kötü, çünkü Swagger UI 5.36'da (OpenAPI 3.1) denendi ve iki sorun çıktı. Birincisi, "Authorize" penceresi ilk
  açıldığında yalnızca `bearer` görünüyor; Keycloak bölümü pencere kapatılıp yeniden açılınca çıkıyor, çünkü discovery
  belgesi pencereden sonra yükleniyor. İkincisi, Keycloak'ın bütün kapsamları listeleniyor (`kc-admin-api`,
  `service_account`, `phone` ...). Bu davranışı anlatan bir kaynak bulunamadı; gözlem bizim.

### Yalnızca `bearer`

* İyi, çünkü en basiti: token elle yapıştırılır. CLI ile alınan token'larla çalışır; ikinci şema olarak korunuyor.
* Kötü, çünkü token'ı başka yoldan almak gerekir. Tarayıcıda gerçek giriş deneyimi yok.

### Implicit grant

* Kötü, çünkü RFC 9700 §2.1.2'ye göre istemciler implicit grant'i KULLANMAMALI (SHOULD NOT); token adres çubuğunda döner.
  `reservation-web` istemcisinde zaten kapalı (`implicitFlowEnabled: false`).

### Geliştirmede açık, üretimde kapalı (seçilen)

* İyi, çünkü geliştirici servisi açınca belgeyi hemen görüyor. Üretimde tek bir ayar belgeyi kapatıyor ve yollar 401'e
  düşüyor: yolun var olup olmadığı token'sız istemciye söylenmiyor.
* Kötü, çünkü "üretimde kapat" ayarını dağıtımın yapması gerekiyor. Unutulursa belge açık kalır.

### Her ortamda açık

* İyi, çünkü belge herkese açık bir sözleşme olur.
* Kötü, çünkü OWASP API9'un önerisine aykırı; API envanteri dışarıdan görünür.

### Her ortamda kapalı, açmak isteğe bağlı

* İyi, çünkü varsayılan güvenli.
* Kötü, çünkü belgeyi her serviste ayrıca açmak gerekir. Belgeyi bilmeyen geliştirici onu hiç görmez.

### Gateway'de toplu arayüz (seçilen)

* İyi, çünkü istemci geliştirici tek bir adres bilir. springdoc'un resmi microservices demosu da böyle yapıyor.
* İyi, çünkü göreli sunucu adresi sayesinde servis kendi adresini bilmek zorunda değil. Bu, step-12'ye ertelenen
  `X-Forwarded-*` sorununa (ADR-0013, `Location` başlığı) bu adımda bağlanmamayı sağlıyor.
* Kötü, çünkü yeni bir servisin API'si gelince gateway'de iki satır (route ve `urls`) eklemek gerekiyor. Yalnızca
  gateway'de route'u olan yollar gateway üzerinden denenebilir; thread-info oradan 404 döner.

### Her servis kendi arayüzünde

* İyi, çünkü gateway'de yapılandırma gerekmez.
* Kötü, çünkü belge için servisin portunu bilmek gerekir.

### Belge repoda ve fark testi (seçilen)

* İyi, çünkü API değişikliği kod incelemesinde görünür. Bilinçsiz değişiklik build'i kırar; bilinçli değişiklik tek bir
  görevle (`updateOpenApi`) dosyaya yazılır.
* İyi, çünkü dosya istemci üretimi ve kırıcı değişiklik denetimi (oasdiff) için hazır bir girdi.
* Kötü, çünkü her API değişikliğinde iki dosya değişir. Dosyanın elle düzenlenmemesi gerekir (test yakalar).

### Belge yalnızca çalışma anında

* Kötü, çünkü bir alan adının değişmesi incelemede fark edilmeyebilir; istemciler kırıldığında öğrenilir.

### Build'de dosyaya yazmak (springdoc-openapi-gradle-plugin)

* İyi, çünkü belgeyi build çıktısı olarak üretir.
* Kötü, çünkü uygulamayı ayrı bir süreçte başlatıp adres üzerinden indirir; karşılaştırmayı ayrıca yazmak gerekir.
  Testimiz aynı işi Spring test context'inde ve Docker'sız yapıyor.

## Ek Bilgiler

* **Neden belge yolları için ayrı bir güvenlik zinciri:** Ana zincir (ADR-0013) değişmeden kalır. Belge kapatılınca
  bu zincirin bean'i hiç oluşmaz ve yollar ana zincirdeki "her istek token ister" kuralına düşer.
  `/v3/api-docs.yaml` yolu `/v3/api-docs/**` desenine girmez (uzantı yeni bir yol segmenti değildir); ilk denemede YAML
  belgesi 401 döndü, bu yüzden ayrıca yazıldı.
* **Göreli sunucu adresi:** OpenAPI'de Server Object'in `url` alanı göreli olabilir ve belgenin sunulduğu yere göre
  çözülür. Belge `localhost:8080/v3/api-docs/inventory-service` adresinden okununca sunucu `localhost:8080` olur.
* **`x-required-roles`:** OpenAPI'de rol için standart bir alan yoktur. `x-` ile başlayan alanlar spesifikasyonun izin
  verdiği uzantılardır (Specification Extensions).
* **`operationId` neden zorunlu:** Üretilen istemcide metot adı olur. Java metodunun adına bırakılırsa (`create`)
  metodu yeniden adlandırmak istemcileri sessizce kırar.
* **Keycloak redirect adresleri:** Her servis için birebir yazıldı (`.../swagger-ui/oauth2-redirect.html`). Joker
  karakter kullanılmadı (ADR-0012). `webOrigins: "+"`, token isteğinin CORS iznini bu adreslerden türetiyor. Çalışan
  bir Keycloak'ta realm dosyası yeniden içe aktarılmaz (`--import-realm` yalnızca realm yoksa çalışır); adım dokümanı iki
  yolu gösteriyor.
* **Biçimlendirici çökmesi:** palantir-java-format, architecture-rules'ı biçimlendirirken iki kez çöktü
  (`NoClassDefFoundError: DiscreteDomain$BigIntegerDomain`, ardından `InvocationTargetException`). İlk çökmeyi satır
  sınırını aşan, kaçışlı tırnak içeren bir metin birleştirmesi tetikledi; metin kısaltıldı. İkincisi build-logic'teki
  eklenti dosyasının içeriğine bağlı görünüyordu: aynı dosyada ilgisiz bir satırın biçimi değişince
  (`upToDateWhen { false }` → `{ _ -> false }`) kayboldu. Kök neden bulunamadı; CI'da (step-01.21) yeniden çıkarsa
  araştırılacak.
* **İlgili kararlar:** ADR-0011 (REST kuralları, sürüm yolu notu), ADR-0012 (Keycloak istemcileri), ADR-0013 (JWT
  doğrulama, platform-starter), ADR-0014 (roller), step-01.17 / ADR-0016 (hata gövdesi şeması), step-01.21 (CI'da
  oasdiff), step-12 (gateway routing).
* Kaynaklar:
  * [springdoc-openapi: belgeler](https://springdoc.org/)
  * [springdoc-openapi: Swagger UI ayarları (OAuth, PKCE)](https://springdoc.org/#swagger-ui-properties)
  * [springdoc-openapi: Spring Security desteği](https://springdoc.org/#spring-security-support)
  * [springdoc-openapi: dış belgeleri tek arayüzde toplamak](https://springdoc.org/#how-can-i-aggregate-external-endpoints-exposing-openapi-3-spec-inside-one-single-application)
  * [springdoc-openapi v3.3.0 sürüm notları](https://github.com/springdoc/springdoc-openapi/releases/tag/v3.3.0)
  * [springdoc-openapi: uyumluluk tablosu](https://github.com/springdoc/springdoc-openapi#-compatibility)
  * [springdoc-openapi demoları: microservices (gateway)](https://github.com/springdoc/springdoc-openapi-demos/tree/master/demo-microservices)
  * [springdoc-openapi: OpenAPI 3.2 desteği isteği (#3324)](https://github.com/springdoc/springdoc-openapi/issues/3324)
  * [OpenAPI Specification 3.1.0: Server Object](https://spec.openapis.org/oas/v3.1.0#server-object)
  * [OpenAPI Specification 3.1.0: Specification Extensions](https://spec.openapis.org/oas/v3.1.0#specification-extensions)
  * [OpenAPI Specification 3.2.0](https://spec.openapis.org/oas/v3.2.0.html)
  * [OWASP API Security Top 10 2023: API9 Improper Inventory Management](https://api-security.owasp.org/editions/2023/en/0xa9-improper-inventory-management)
  * [RFC 9700: OAuth 2.0 Security Best Current Practice, §2.1.1 PKCE](https://www.rfc-editor.org/rfc/rfc9700.html#section-2.1.1)
  * [RFC 9700 §2.1.2: Implicit Grant](https://www.rfc-editor.org/rfc/rfc9700.html#section-2.1.2)
  * [OpenAPI Generator: spring üreteci seçenekleri](https://github.com/OpenAPITools/openapi-generator/blob/master/docs/generators/spring.md)
  * [Spring REST Docs sürümleri](https://github.com/spring-projects/spring-restdocs/releases)
  * [restdocs-api-spec](https://github.com/ePages-de/restdocs-api-spec)
  * [Springfox 3.0.0](https://github.com/springfox/springfox/releases/tag/3.0.0)
  * [Swagger UI sürümleri](https://github.com/swagger-api/swagger-ui/releases)
  * [Swagger: OAuth 2.0 (OpenAPI 3)](https://swagger.io/docs/specification/v3_0/authentication/oauth2/)
  * [Swagger: OpenID Connect Discovery](https://swagger.io/docs/specification/v3_0/authentication/openid-connect-discovery/)
  * [Scalar: yapılandırma (PKCE)](https://scalar.com/products/api-references/configuration)
  * [Redoc](https://github.com/Redocly/redoc)
  * [oasdiff](https://github.com/oasdiff/oasdiff)
  * [Spring Framework: API Versioning](https://docs.spring.io/spring-framework/reference/web/webmvc-versioning.html)
