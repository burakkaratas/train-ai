---
status: "accepted"
date: 2026-12-14
decision-makers: [proje ekibi]
---

# JWT'yi hem gateway'de hem her serviste yerel olarak doğrula; güvenlik kurallarını tek bir platform-starter kütüphanesinden beş servise uygula

## Bağlam ve Problem

step-01.13'te Keycloak token üretmeye başladı ama hiçbir servis token istemiyor: etkinlik API'si hâlâ herkese açık.
Sistemde bir gateway ve dört servis var; ileride hepsi container olarak aynı ağda çalışacak.

Bu adımın soruları:

1. **Token nerede doğrulanacak?** Sadece gateway'de mi, yoksa her serviste de mi?
2. **Nasıl doğrulanacak?** Servis her istekte Keycloak'a mı soracak, yoksa imzayı kendisi mi denetleyecek?
3. **Gateway, servise ne iletecek?** Kullanıcının token'ını mı, başka bir token'ı mı?
4. **Beş serviste aynı olan güvenlik kodu nerede duracak?** Proje kuralı: eklenen her özellik tüm servislerde olmalı.
5. **Nasıl test edilecek?** Sahte token ile mi, gerçek Keycloak ile mi?

Rol ve sahiplik kuralları (kim neyi yapabilir) step-01.15'in konusudur. Bu adım yalnızca **kimliği** doğrular: geçerli
bir token taşıyan herkes geçer.

## Karar Etkenleri

* **Zero trust:** Ağ içinde olmak güven sebebi değildir. Gateway atlanırsa (yanlış yapılandırma, iç ağdan erişim) servis
  yine korunmalı.
* **Tek kaynak:** Güvenlik kuralı beş yerde kopyalanmamalı. Bir servisin kuralı unutması build'i kırmalı.
* **Kullanılabilirlik:** Keycloak kısa süre kapalı olursa çalışan servisler hemen durmamalı; servis Keycloak'tan önce
  de açılabilmeli.
* **Standartlar:** RFC 9068 (JWT access token profili) ve RFC 8725 (JWT BCP): imza, `iss`, `exp` ve **`aud`** denetimi.
* **Test gerçekliği:** Testler, üretimdeki doğrulayıcıyı gerçek token ile çalıştırmalı; realm dosyasındaki bir hata
  testleri kırmalı.

## Değerlendirilen Seçenekler

Doğrulama yeri:

* Sadece gateway'de
* Sadece servislerde
* **Hem gateway'de hem her serviste**
* Service mesh sidecar'ında (Istio `RequestAuthentication`)

Doğrulama yöntemi:

* **JWT'yi yerel doğrulama (JWKS ile imza, `iss`, `exp`, `aud`)**
* Token introspection (RFC 7662), opak token
* Phantom token: dışarıda opak, içeride JWT

Gateway'den servise:

* **Kullanıcının token'ını aynen iletmek**
* Token exchange (RFC 8693): servis başına yeni token
* Gateway'in ürettiği iç başlıklar (`X-User-Id`, `X-Roles`)
* Spring Cloud Gateway `TokenRelay` filtresi

Ortak kodun yeri:

* Her servise kopyalamak
* **Ortak auto-configuration kütüphanesi (`platform-starter`), composite build ile**
* Ortak kütüphane, Maven deposuna (veya `mavenLocal`) yayınlanarak

Test:

* Sadece `spring-security-test` (`jwt()`)
* Sahte OAuth2 sunucusu (WireMock ile JWKS, `mock-oauth2-server`)
* **Slice testlerde `jwt()`; integration testlerde Testcontainers ile gerçek Keycloak ve aynı realm dosyası**

## Karar

**Seçilen seçenekler:**

* **Doğrulama yeri:** Token hem gateway'de hem her serviste doğrulanır.
* **Doğrulama yöntemi:** JWT yerel olarak doğrulanır. Kontrol edilenler: imza (JWKS), `iss`, `exp`/`nbf` ve `aud`.
* **Gateway'den servise:** Kullanıcının token'ı aynen iletilir.
* **Kodun yeri:** Kurallar tek bir `platform-starter` auto-configuration kütüphanesinde durur.
* **Test:** Slice testlerde `jwt()`, integration testlerde gerçek Keycloak (Testcontainers) kullanılır.

Bir isteğin yolu:

```
istemci ──Bearer JWT──▶ api-gateway ──(aynı) Bearer JWT──▶ inventory-service
                         │ doğrular                          │ yeniden doğrular
                         └──── JWKS (önbellekte) ◀── Keycloak ──▶ JWKS (önbellekte)
```

### platform-starter

`platform-starter`, roadmap'te step-01.23 için planlanmıştı (hata modeli). Güvenlik, beş servise aynı anda
gelen ilk *kod* olduğu için kütüphane bu adımda açıldı. `architecture-rules` ile aynı modeldir: bağımsız bir Gradle
build'i, servislere composite build ile kaynak koddan bağlanır, sürüm numarası yoktur. (Not, step-01.17: hata modeli
de doğrudan buraya yazıldı; step-01.23 roadmap'ten kalktı. Bkz. ADR-0016.)

| Dosya | Görevi |
|---|---|
| `ReservationSecurityAutoConfiguration` | `SecurityFilterChain`: her istek JWT ister; `/actuator/health/**`, `/actuator/info` ve `ERROR` dispatch açık; oturum yok (STATELESS); CSRF kapalı |
| `SecurityDefaultsEnvironmentPostProcessor` | `issuer-uri` ve `audiences` için varsayılanlar, **en düşük öncelikte**. Servis yaml'ı veya ortam değişkeni her zaman üstün gelir |
| `META-INF/spring/...AutoConfiguration.imports` | Auto-configuration kaydı: servis jar'ı classpath'e alınca kurallar devreye girer |
| `META-INF/spring/...WebMvcTest.imports` | Aynı zincir `@WebMvcTest` slice'ına da eklenir: slice testleri üretimle aynı kurallarla çalışır |
| `testFixtures`: `ReservationKeycloak` | Testcontainers Keycloak, `keycloak/reservation-realm.json`'ı içe aktarır; `accessToken("ayse")` |
| `testFixtures`: `AbstractSecurityBaselineIT` | Her servisin boş bir alt sınıfla çalıştırdığı ortak güvenlik testi |

Servislere bağlantı `build-logic`'teki `reservation.spring-boot-service` eklentisindedir. Servisin build dosyasında güvenlikle
ilgili tek satır yoktur:

```kotlin
implementation(library("platform-starter"))
testImplementation(library("spring-boot-starter-security-oauth2-resource-server-test"))   // jwt()
// integrationTest:
implementation(testFixtures(library("platform-starter")))                               // Keycloak, ortak test
```

Doğrulama ayarları Spring Boot'un kendi anahtarlarıdır; yeni anahtar icat edilmedi:

```yaml
spring.security.oauth2.resourceserver.jwt:
  issuer-uri: http://localhost:8180/realms/reservation   # varsayılan; SPRING_SECURITY_OAUTH2_RESOURCESERVER_JWT_ISSUER_URI ile değişir
  audiences: reservation-api
```

### Gateway

Gateway de bir resource server'dır (aynı starter). İlk route eklendi: `/api/v1/events/**` → `services.inventory-service.url`.
Spring Cloud Gateway (WebMVC), `Authorization` başlığını varsayılan olarak servise iletir; ayrıca bir filtre gerekmez.
Routing, rate limit ve circuit breaker step-12'nin konusudur.

### Sonuçlar

* İyi, çünkü gateway atlanırsa servis yine 401 döner (canlı denendi: `localhost:8081` doğrudan, token yok → 401).
* İyi, çünkü geçersiz istek gateway'de durur, servise hiç ulaşmaz (`TokenRelayIT` sahte backend ile ölçer).
* İyi, çünkü doğrulama yereldir: Keycloak'a her istekte gidilmez. İmza anahtarları (JWKS) önbellekte tutulur. Keycloak
  kapatıldığında çalışan servis geçerli token'ları kabul etmeye devam etti.
* İyi, çünkü servis Keycloak'tan önce açılabilir: doğrulayıcı ilk token'lı istekte oluşturulur (lazy). Keycloak
  kapalıyken servis açıldı, health 200 döndü.
* İyi, çünkü güvenlik kuralı tek yerde. Bir servis `platform-starter`'ı kaybederse kendi `SecurityBaselineIT` testi kırılır.
* İyi, çünkü testlerdeki token, yerel ortamdaki realm dosyasından üretilir. Realm dosyası bozulursa build kırılır.
* İyi, çünkü yetkisiz istek bilinmeyen bir yol için de 401 döner, 404 değil: dışarıdan uç nokta taraması yapılamaz.
* Kötü, çünkü JWT iptal edilemez: kullanıcı devre dışı bırakılsa bile token'ı `exp`'e kadar (en fazla 5 dakika ve
  60 saniye saat toleransı) geçerlidir. Bu yüzden access token ömrü kısa tutuldu (ADR-0012: 300 sn).
* Kötü, çünkü Keycloak kapalıyken **yeni açılmış** bir servis, ilk token'lı istekte 500 döner
  (`JwtDecoderInitializationException`). Keycloak geri gelince kendiliğinden düzelir (canlı denendi). 500 yerine
  ProblemDetail biçimi step-01.17'de gelir.
* Kötü, çünkü build artık Docker ister: platform-starter, inventory-service ve api-gateway'in integration testleri
  Keycloak container'ı başlatır (JVM başına bir kez, ilk açılışta imaj indirmesiyle birlikte).
* Kötü, çünkü Keycloak imaj sürümü iki yerde yazılı: `compose.yaml` ve `ReservationKeycloak.IMAGE`. Birlikte
  yükseltilmeli (step-01.22'de Dependabot ikisini de izleyecek).
* Nötr, çünkü 401 yanıtının gövdesi boştur; bilgi `WWW-Authenticate` başlığındadır
  (`error="invalid_token", error_description="...Invalid signature"`). ProblemDetail gövdesi step-01.17'de gelir.

### Bilinen sorun: gateway arkasında `Location` başlığı

Gateway üzerinden etkinlik oluşturulduğunda `Location` başlığı servisin iç adresini gösterir:
`http://localhost:8081/api/v1/events/...`. Servis, adresi kendi gördüğü `Host` başlığından üretir. Doğru çözüm, gateway'in
`X-Forwarded-*` başlıklarını göndermesi ve servisin bunlara güvenmesidir (`server.forward-headers-strategy`). Ancak bu
başlıklara herkesten güvenmek bir güvenlik açığıdır (CVE-2025-41235). Gateway'in güvenilir proxy listesiyle
(`trusted-proxies`) birlikte step-12'de çözülecek.

### Doğrulama

Otomatik (her `buildAll`'da):

| Test | Ne kanıtlıyor |
|---|---|
| `JwtValidationIT` (platform-starter) | Gerçek Keycloak token'ı kabul; payload'u değiştirilmiş token, başka audience bekleyen uygulama ve başka realm'in (master) token'ı 401 |
| `SecurityBaselineIT` (6 projede: starter ve 5 servis) | health token'sız 200; token'sız istek 401 ve `WWW-Authenticate: Bearer`; Basic kimlik 401; `issuer-uri` ve `audiences` ayarlı |
| `EventControllerWebTest` | Slice testinde de token'sız istek controller'a ulaşmadan 401 |
| `EventApiIT`, `InventoryServiceApplicationIT` | Etkinlik yaşam döngüsü gerçek Keycloak token'ıyla |
| `TokenRelayIT` (gateway) | Geçerli token servise aynen ulaşır; token'sız ve imzasız (`alg: none`) istek servise hiç ulaşmaz |

Canlı (compose'daki Keycloak ile, alıştırmalarda adım adım): gateway token'sız 401, token'lı 201; servis doğrudan
token'sız 401; bozuk imza `Invalid signature`; master realm token'ı `no matching key(s) found`; Keycloak kapalıyken
çalışan servis 200, yeni açılan servis 500, Keycloak dönünce 200; yanıtlarda `Set-Cookie` yok.

## Seçeneklerin Artı ve Eksileri

### Sadece gateway'de

* İyi, çünkü servisler basit kalır, tek doğrulama noktası vardır.
* Kötü, çünkü ağ konumuna güvenir. Gateway'i atlayan her istek (iç ağdan, yanlış açılmış bir port, başka bir servis)
  korumasızdır. NIST SP 800-207 tam olarak bunu reddeder: "ağ konumuna dayalı örtük güven yoktur".
* Kötü, çünkü servis, kullanıcının kim olduğunu ancak gateway'in gönderdiği başlığa güvenerek bilir.

### Sadece servislerde

* İyi, çünkü zero trust sağlanır.
* Kötü, çünkü geçersiz istekler servis kaynaklarını tüketir; rate limit ve kimliğe göre routing gateway'de yapılamaz.

### Service mesh sidecar'ında (Istio `RequestAuthentication`)

* İyi, çünkü uygulama kodu değişmez, dil bağımsızdır; mTLS ile birlikte gelir.
* Kötü, çünkü Kubernetes ve service mesh gerektirir; yerel geliştirmede ve testlerde yoktur.
* Kötü, çünkü servis yine token'ın içindeki bilgiye (sahiplik için `sub`) ihtiyaç duyar.

### Token introspection (RFC 7662), opak token

* İyi, çünkü token anında iptal edilebilir; token'ın içeriği istemciye görünmez.
* Kötü, çünkü her istek (veya önbellek süresi dolan her token) Keycloak'a bir ağ çağrısıdır. Keycloak darboğaz ve tek
  hata noktası olur.

### Phantom token

* İyi, çünkü dışarıya opak token (iptal edilebilir, içerik gizli), içeride JWT (yerel doğrulama) verir.
* Kötü, çünkü gateway'de introspection ve önbellek gerektirir; Keycloak bunu hazır sunmaz. Şimdilik gereksiz karmaşıklık.

### Token exchange (RFC 8693)

* İyi, çünkü her servis yalnızca kendisi için üretilmiş, dar kapsamlı bir token alır (`aud` = o servis).
* Kötü, çünkü her istekte Keycloak'a ek çağrı yapılır. Tek bir `reservation-api` audience'ı olan bu sistem için fazla.
  Servisler arası çağrılar (step-05) ve dış sistemler için yeniden değerlendirilebilir.

### Gateway'in ürettiği iç başlıklar (`X-User-Id`, `X-Roles`)

* İyi, çünkü servis JWT bilmez.
* Kötü, çünkü başlık sahtelenebilir: gateway'i atlayan biri `X-Roles: ADMIN` gönderir. Zero trust'a aykırıdır.

### Spring Cloud Gateway `TokenRelay` filtresi

* İyi, çünkü gateway'in kendisi OAuth2 client olduğunda (BFF: kullanıcı gateway'de oturum açar, tarayıcı cookie taşır)
  oturumdaki token'ı servise taşır.
* Kötü, çünkü bizim mimaride token'ı istemci taşır; gateway'de oturum yoktur. `spring-boot-starter-oauth2-client`
  gerektirir ve burada çözdüğü bir sorun yoktur. `Authorization` başlığı zaten aynen iletiliyor.

### Her servise kopyalamak

* İyi, çünkü en basitidir; servis kendi kuralını görebilir.
* Kötü, çünkü beş kopya zamanla ayrışır. Bir serviste health yolunu açmayı unutmak, o servisin Docker sağlık
  denetimini kırar.

### Ortak kütüphane, composite build ile (seçilen)

* İyi, çünkü kod tek yerde, değişiklik bir sonraki build'de beş servise birden gelir. `architecture-rules` ile aynı model.
* İyi, çünkü Spring Boot auto-configuration ile servisin kodunda tek satır gerekmez.
* Kötü, çünkü kütüphane sürümlenmez: servisler her zaman aynı (güncel) kodu kullanır. Bağımsız dağıtımda servis başına
  farklı sürüm gerekirse yayınlama modeline geçilir (bağımsız dağıtım gerektiğinde değerlendirilecek).

### Ortak kütüphane, Maven deposuna yayınlayarak

* İyi, çünkü her servis istediği sürümü seçer.
* Kötü, çünkü her değişiklikte yayınla-güncelle döngüsü gerekir; `mavenLocal` ise CI'da ve başka makinede tekrarlanabilir
  değildir.

### Sadece `spring-security-test` (`jwt()`)

* İyi, çünkü hızlıdır, Docker gerektirmez.
* Kötü, çünkü doğrulayıcıyı (imza, issuer, audience) hiç çalıştırmaz. Yanlış bir `issuer-uri` veya realm dosyasındaki
  audience mapper hatası testlerde görünmez.

### Sahte OAuth2 sunucusu (WireMock JWKS, `mock-oauth2-server`)

* İyi, çünkü hafiftir, istenen claim'lerle (süresi dolmuş, yanlış audience) token üretmek kolaydır.
* Kötü, çünkü token'ı bizim realm dosyamız değil, test kodu üretir; Keycloak'ın gerçek davranışı (mapper'lar, roller,
  `locale`) test edilmez.

### Slice testte `jwt()`, integration testte gerçek Keycloak (seçilen)

* İyi, çünkü hızlı testler hızlı kalır; doğrulayıcının gerçekten çalıştığı birkaç IT gerçek Keycloak kullanır.
* İyi, çünkü testteki kullanıcılar ve roller yereldekiyle aynı dosyadan gelir.
* Kötü, çünkü Keycloak container'ı açılışta 10–20 saniye ekler ve Docker ister.

## Ek Bilgiler

* **`aud` neden önemli:** Keycloak aynı realm'de başka uygulamalar için de token üretir. İmzası geçerli ama başka bir
  API için üretilmiş bir token, audience denetimi olmadan bizim API'ye girerdi. RFC 9068 §4 ve RFC 8725 §3.9 bu denetimi
  zorunlu (MUST) tutar. Spring Boot `audiences` ayarı verilmezse `aud`'u **denetlemez**.
* **Saat toleransı:** Spring'in `JwtTimestampValidator`'ı `exp` ve `nbf` için varsayılan olarak 60 saniye tolerans tanır.
  Süresi dolmuş bir token en fazla bir dakika daha kabul edilir.
* **RFC 9728 (Protected Resource Metadata):** Spring Security 7, 401 yanıtına
  `WWW-Authenticate: Bearer resource_metadata=".../.well-known/oauth-protected-resource"` ekler ve bu adresi token'sız
  sunar. İstemci, hangi yetkilendirme sunucusundan token alacağını buradan keşfedebilir.
* **`ERROR` dispatch:** Spring Security her dispatch türünü denetler. Hata sayfasına iç yönlendirme (ERROR) açılmazsa
  token'sız bir istekte oluşan 404 veya 500, 401'e dönüşür ve gerçek hata gizlenir. Spring Security belgeleri de
  `ERROR` dispatch'ine izin vermeyi önerir.
* **CSRF:** Spring Security belgelerine göre yalnızca tarayıcı dışı istemcilerin kullandığı bir serviste CSRF koruması
  kapatılabilir. Bearer token'ı tarayıcı kendiliğinden göndermez, cookie de yoktur.
* **Boot 4 adları:** Starter'ın yeni adı `spring-boot-starter-security-oauth2-resource-server`; eski
  `spring-boot-starter-oauth2-resource-server` geçiş için duruyor. `EnvironmentPostProcessor` arayüzü Boot 4'te
  `org.springframework.boot` paketine taşındı.
* **İlgili kararlar:** ADR-0012 (Keycloak, realm, `aud` mapper), step-01.15 / ADR-0014 (rol ve sahiplik, `sub`),
  step-01.17 / ADR-0016 (401 ve 500 için ProblemDetail), step-12 (gateway routing ve forwarded başlıkları).
* Kaynaklar:
  * [Spring Security: OAuth 2.0 Resource Server JWT](https://docs.spring.io/spring-security/reference/servlet/oauth2/resource-server/jwt.html)
  * [Spring Security: Opaque Token](https://docs.spring.io/spring-security/reference/servlet/oauth2/resource-server/opaque-token.html)
  * [Spring Security: OAuth 2.0 Protected Resource Metadata](https://docs.spring.io/spring-security/reference/servlet/oauth2/resource-server/protected-resource-metadata.html)
  * [Spring Security: Authorize HttpServletRequests (dispatcher türleri)](https://docs.spring.io/spring-security/reference/servlet/authorization/authorize-http-requests.html)
  * [Spring Security: CSRF](https://docs.spring.io/spring-security/reference/features/exploits/csrf.html)
  * [Spring Security: Testing OAuth 2.0 (MockMvc `jwt()`)](https://docs.spring.io/spring-security/reference/servlet/test/mockmvc/oauth2.html)
  * [Spring Boot: Creating Your Own Auto-configuration](https://docs.spring.io/spring-boot/reference/features/developing-auto-configuration.html)
  * [Spring Boot: Customize the Environment (EnvironmentPostProcessor)](https://docs.spring.io/spring-boot/how-to/application.html)
  * [Spring Cloud Gateway (WebMVC): TokenRelay filtresi](https://docs.spring.io/spring-cloud-gateway/reference/spring-cloud-gateway-server-webmvc/filters/tokenrelay.html)
  * [CVE-2025-41235: Spring Cloud Gateway, güvenilmeyen proxy başlıkları](https://spring.io/security/cve-2025-41235)
  * [Gradle: Using test fixtures](https://docs.gradle.org/current/userguide/java_testing.html)
  * [testcontainers-keycloak](https://github.com/dasniko/testcontainers-keycloak)
  * [mock-oauth2-server](https://github.com/navikt/mock-oauth2-server)
  * [RFC 6750: Bearer Token Usage](https://www.rfc-editor.org/rfc/rfc6750)
  * [RFC 7662: Token Introspection](https://www.rfc-editor.org/rfc/rfc7662)
  * [RFC 8693: Token Exchange](https://www.rfc-editor.org/rfc/rfc8693)
  * [RFC 8725: JWT Best Current Practices](https://www.rfc-editor.org/rfc/rfc8725)
  * [RFC 9068: JWT Profile for OAuth 2.0 Access Tokens](https://www.rfc-editor.org/rfc/rfc9068)
  * [RFC 9728: OAuth 2.0 Protected Resource Metadata](https://www.rfc-editor.org/rfc/rfc9728)
  * [NIST SP 800-207: Zero Trust Architecture](https://csrc.nist.gov/pubs/sp/800/207/final)
  * [Curity: The Phantom Token Approach](https://curity.io/resources/learn/phantom-token-pattern/)
  * [Istio: RequestAuthentication](https://istio.io/latest/docs/reference/config/security/request_authentication/)

**Güncelleme (2026-12-23, [ADR-0077](0077-gateway-hiz-siniri-devre-kesici-sureler.md)):** "Bilinen sorun: gateway arkasında `Location` başlığı" çözüldü. Gateway
`X-Forwarded-*`'ı yalnızca iç ağdan gelen istekte taşır (`trusted-proxies`; proto, host ve port eklenmez, yazılır),
servisler `server.request.header.forwarded.strategy=web-server` ile başlıklara yalnızca iç ağdan güvenir. `Location`
istemcinin gördüğü adresi gösterir (`ForwardedHeadersIT`, `ProxyHeadersIT`). Hız sınırı ve devre kesici de geldi.

* **Güncelleme (2026-12-24, [ADR-0089](0089-backoffice-vaadin.md)):** platformun ikinci kipi, giriş (`reservation.security.mode=login`): kullanıcı
  Keycloak'ta Authorization Code ve PKCE ile girer, token'lar sunucudaki oturumda kalır (BFF), API'ye kullanıcının access
  token'ı taşınır (`@ClientRegistrationId("reservation-user")`). Bu kipte kaynak sunucu zinciri kurulmaz; gateway ve
  servisler token'ı yine bu ADR'deki gibi doğrular. Yalnızca backoffice kullanır.
