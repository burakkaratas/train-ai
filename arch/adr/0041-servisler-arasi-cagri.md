---
status: "accepted"
date: 2026-12-17
decision-makers: [proje ekibi]
---

# Servisler arası çağrı: servisin kendi token'ı (client credentials), SERVICE rolü, platformda HTTP Interface

## Bağlam ve Problem

step-05'te servisler birbirini çağırmaya başlar. booking-service, ödeme bitince inventory-service'e "bu tutmayı sat"
der (step-05.2, 05.3); payment-service booking'e sonucu bildirir. Bu adım çağrının altyapısını kurar, iş mantığını
değil:

* Çağıran servis kim olduğunu nasıl kanıtlar? Her servis gelen token'ı kendisi doğrular (ADR-0013); servisten gelen
  istek de bir token taşımalı.
* Kullanıcının token'ı mı iletilir, servisin kendi token'ı mı?
* Bir kullanıcı servislerin kendi aralarındaki uç noktaları (satış onayı) çağırabilir mi? ADMIN?
* HTTP istemcisi ne olur? Zaman aşımı, karşı servisin hata yanıtı?
* Platform kuralı: eklenen her yetenek bütün servislere platform üzerinden gelir.

## Karar Etkenleri

* Zero trust (ADR-0013): servisler ağ içinde de birbirine token'sız güvenmez.
* Satış onayı kullanıcı isteğinin dışında da gelebilir: ödeme sağlayıcısının geri çağrısı, zamanlanmış iş, Kafka
  dinleyicisi (step-08). O anda geçerli bir kullanıcı token'ı olmayabilir.
* Müşteri, tutmasını ödemeden "satıldı" yapamamalı.
* Keycloak kapalıyken servis yine açılmalı (ADR-0013).
* Yanıt vermeyen bir servis çağıranı da kilitlememeli.
* Bir servisin hata kodu (`INV-BUS-0011`) çağıranda kaybolmamalı; çağıran onu kendi kararına çevirir.

## Değerlendirilen Seçenekler

Kimlik:

* **Servisin kendi token'ı** (OAuth 2.0 client credentials; her servise Keycloak'ta bir gizli istemci)
* **Kullanıcının token'ını iletmek** (token relay; gateway'in bugün yaptığı)
* **Token değişimi** (RFC 8693; kullanıcının token'ı, karşı servis için yeni bir token'la değiştirilir)
* **Ağa güven** (servisler arası istek token'sız; ağ ya da mTLS korur)
* **Ortak API anahtarı** (başlıkta paylaşılan bir sır)

Servis rolü:

* **Hiyerarşinin dışında `SERVICE`** (ADMIN onu kapsamaz, o da CUSTOMER'ı kapsamaz)
* **ADMIN'in altında** (`ADMIN > SERVICE`)
* **Rol yok, istemci adı** (`azp == booking-service` denetimi her uç noktada)

HTTP istemcisi:

* **HTTP Interface** (`@HttpExchange`, `RestClient`; Spring Framework 7'nin HTTP Service Client'ları)
* **OpenFeign** (Spring Cloud OpenFeign)
* **Elle `RestClient`** (her çağrı kendi kodunu yazar)

## Karar

Seçilenler: **servisin kendi token'ı**; **hiyerarşinin dışında `SERVICE`**; **HTTP Interface**.

```java
@HttpExchange("/api/v1/events")
@ClientRegistrationId(ServiceClients.REGISTRATION_ID)
interface InventoryClient {
    @PostExchange("/{eventId}/holds/{holdId}/confirm")
    ConfirmedHold confirm(@PathVariable UUID eventId, @PathVariable UUID holdId);
}

@ImportHttpServices(group = "inventory", types = InventoryClient.class)
```

```yaml
spring.http.serviceclient.inventory.base-url: http://localhost:8081
```

* **Keycloak:** her servise kendi adıyla bir gizli istemci (`inventory-service`, `booking-service`,
  `payment-service`, `notification-service`, `api-gateway`): yalnızca client credentials, servis hesabının rolü
  `SERVICE`, `aud` = `reservation-api`. Yerelde gizli anahtar istemcinin adı (veritabanı ve Redis parolaları gibi);
  üretimde ortamdan.
* **Platform (`com.reservation.platform.client`), bütün servislerde:**
  * İstemci kaydı `reservation-service`: istemci adı `spring.application.name`, token adresi token doğrulamanın
    issuer'ından türer (`.../protocol/openid-connect/token`).
  * `@ClientRegistrationId(ServiceClients.REGISTRATION_ID)` taşıyan her HTTP Interface servisin token'ıyla çağırır
    (Spring Security `OAuth2RestClientHttpServiceGroupConfigurer`). Token süresi dolana kadar saklanır.
  * Zaman aşımı: bağlantı 1 saniye, okuma 2 saniye (`spring.http.clients.*`); grup başına değişir.
  * Karşı servisin 4xx ve 5xx yanıtı `ApiCallException` (`PLT-API-0002`), karşı servisin grup adı, durumu ve
    `errorCode`'u `RemoteError`'da. Çağıran yakalamazsa kullanıcıya 502; ulaşılamayan servis zaten 502 `PLT-API-0001`.
* **Rol:** `SERVICE`, `Roles.ALL`'da ama hiyerarşide değil. Servis uç noktası `@PreAuthorize("hasRole('SERVICE')")`
  yazar ve çağıranı `AuthenticatedService` (`azp`) ile tanır.

### Ayrıntılar

**Neden kullanıcının token'ı değil?** Token relay kullanıcının yetkisini taşır: satış onayı uç noktası kullanıcı
token'ını kabul etseydi, müşteri de onu doğrudan çağırıp ödemeden "satıldı" diyebilirdi. Onay kullanıcı isteğinin
dışında da gelir (ödeme geri çağrısı, Kafka dinleyicisi); o anda kullanıcı token'ı yoktur ya da süresi dolmuştur
(5 dakika). Kullanıcının kim olduğu gerekirse gövdede bir veri olarak gider (tutmanın sahibi), yetki olarak değil.

**Neden token değişimi değil?** RFC 8693 kullanıcının token'ını karşı servis için daraltılmış yeni bir token'a çevirir;
Keycloak'ta varsayılan olarak açık ("standard token exchange"). Kullanıcı bağlamı korunur, ama yukarıdaki iki sorun
kalır: istek dışında token yoktur, ve token yine kullanıcının yetkisidir. Kullanıcı adına yapılan bir okuma (booking'in
"benim tutmalarım"ı inventory'den sorması) çıkarsa ayrıca değerlendirilir.

**Neden ağa güven ya da API anahtarı değil?** ADR-0013 zero trust'ı seçti: ağın içindeki bir istek de doğrulanır.
Ortak anahtar dönmez (rotation), sızınca bütün servisler birlikte açılır, kimin çağırdığını söylemez. mTLS service mesh
ister (ADR-0013'te reddedildi).

**Neden hiyerarşinin dışında?** `ADMIN > SERVICE` olsaydı yönetici de satış onayını elle verebilirdi; ödeme kaydı
olmayan bir satış olurdu. `SERVICE > CUSTOMER` olsaydı servis token'ı kullanıcı uç noktalarına girer, `sub`'ı
(servis hesabının kimliği) bir kullanıcı gibi görünürdü. Ayrı rol iki yönü de kapatır: kullanıcı servis uç noktasına,
servis kullanıcı uç noktasına giremez (`AbstractServiceCallIT`). Yalnızca rol yerine istemci adı denetimi her uç
noktaya bir liste yazdırırdı; rol "servis mi?" sorusunu, `AuthenticatedService` "hangi servis?" sorusunu yanıtlar.
`isAuthenticated()` ile açılmış uç noktalar servis token'ını da kabul eder; bugün yalnızca okuma uçları böyle.

**Neden HTTP Interface?** Spring Framework 7 ve Spring Boot 4 bunu doğrudan destekler: grup başına adres ve zaman
aşımı ayarı (`spring.http.serviceclient.<grup>.*`), Spring Security'nin token'ı ekleyen yapılandırıcısı. Spring Cloud
OpenFeign "özellikleri tamamlanmış" sayılıyor ve HTTP Service Client'lara geçmeyi öneriyor. Elle `RestClient` her
çağrıya aynı token, hata ve zaman aşımı kodunu yazdırırdı.

**Neden token yöneticisi isteğe bağlı değil?** Spring'in varsayılan yöneticisi (`DefaultOAuth2AuthorizedClientManager`)
token'ı HTTP isteğine bağlar. Servisin token'ı kullanıcıya bağlı değil; zamanlanmış işten çağrıldığında istek de yok.
`AuthorizedClientServiceOAuth2AuthorizedClientManager` token'ı uygulama boyunca saklar.

**Neden token adresi, issuer değil?** İstemci kaydına `issuer-uri` verilseydi Spring açılışta Keycloak'ın
`/.well-known/openid-configuration` belgesini okurdu: Keycloak kapalıyken servis açılmazdı. Token adresi doğrudan
yazılınca ilk çağrıda gidilir. Adres token doğrulamanın issuer'ından türediği için testte (Testcontainers) ikisi
birlikte değişir.

**Gateway'de grup başına zaman aşımı geçmez.** Spring Cloud Gateway (webmvc) bütün `RestClient`'lara, genel
ayardan (`spring.http.clients.*`) kurulan istek fabrikasını bir customizer'la koyar. Boot customizer'ları grup
ayarlarından sonra uygular; gateway'de `spring.http.serviceclient.<grup>.read-timeout` ezilir, platformun genel 1 / 2
saniyesi kalır. Diğer dört serviste grup ayarı geçer. Gateway'in bugün bir HTTP Interface istemcisi yok; yukarı akış
zaman aşımları step-12'de (routing, circuit breaker) ele alınır. `AbstractServiceCallIT` bu yüzden genel zaman aşımını
sınar: beş serviste de geçerli olan odur.

**Neden yeni bir exception değil?** İlk sürüm ayrı bir `RemoteServiceException` yazdı; ArchUnit kuralı (ADR-0016:
yalnızca `ReservationException` alt tipleri atılır) build'i kırdı. Hata modelinde zaten "bağımlı servis yanıt
vermedi ya da hatalı yanıt verdi" diye bir tip var: `ApiCallException` (502). Karşı servisin yanıtı ona eklendi
(`remote()`); exception tipleri dört kaldı.

**Neden 502, karşı servisin kodu değil?** `INV-BUS-0011` inventory'nin kodudur; booking'in müşterisine başka bir
servisin iç ayrıntısı gitmez. Çağıran onu kendi koduna çevirir (`BKG-BUS-...`, step-05.3); çevirmeyi unutursa 502 ve
log. Hata kodlarının "bir kez yayınlanınca anlamı değişmez" kuralı servisin kendi kataloğu için geçerli kalır.

## Sonuçlar

* İyi: servis uç noktaları kullanıcıya kapalı; servis token'ı da kullanıcı uç noktalarına kapalı.
* İyi: çağrı istek dışında da çalışır (zamanlanmış iş, Kafka dinleyicisi).
* İyi: bir servis başka birini bir arayüz ve bir adresle çağırır; token, zaman aşımı, hata çevirisi platformda.
* Kötü: her servis için Keycloak'ta bir istemci ve bir sır; üretimde sırların dağıtımı ve dönüşü gerekir.
* Kötü: çağrılan taraf yalnızca servisi tanır; kullanıcının kim olduğunu gövdeden alır, token'dan değil.
* Kötü: bir servisin token'ı, `SERVICE` isteyen bütün uç noktalara girer; servis başına daraltma (`azp`) uç
  noktanın işidir.

## Doğrulama

Ölçüldü (2026-12-18, Keycloak 26.8.2, Spring Boot 4.2.0, Spring Security 7.2.0; yerel ve Testcontainers):

| Ne | Sonuç |
|---|---|
| `ServiceCallIT` (`AbstractServiceCallIT`, 8 test) | beş serviste geçti: inventory, booking, payment, notification, api-gateway |
| platform-starter testleri | 154 birim (`RemoteProblemHandlerTest` dahil) + 73 IT, hepsi geçti |
| inventory-service testleri | 194 birim + 165 IT (step-04.12: 157 IT), hepsi geçti |
| booking, payment, notification | her biri 25 birim + 56 IT (step-04.12: 48 IT), hepsi geçti |
| api-gateway | 31 IT, hepsi geçti |
| PIT (inventory, domain ve use case) | 218 mutasyondan 217'si öldürüldü, satır kapsamı %99 (539/542); step-04.12 ile aynı |
| Uygulanmış göçler | değişmedi (`migrations-immutable.sh`, step-04.12'ye göre) |
| OpenAPI sözleşmeleri | beş `openapi.yaml` step-04.12 ile bayt bayt aynı; test uç noktaları yalnızca `testFixtures`'ta |
| Yerel Keycloak, realm `partialImport` (`ifResourceExists: SKIP`) | 11 kaynak eklendi, 10 atlandı; mevcut kullanıcılar ve client'lar değişmedi |
| Elle: `booking-service` token'ı (client credentials) | `azp` `booking-service`, `aud` `reservation-api`, `realm_access.roles` `[SERVICE]` |
| Elle: yanlış gizli anahtar | Keycloak 401 `unauthorized_client` |

Geliştirme sırasında bulunanlar:

| Sorun | Düzeltme |
|---|---|
| İlk tasarımda ayrı bir `RemoteServiceException` vardı; ArchUnit kuralı (yalnızca `ReservationException` alt tipleri, ADR-0016) build'i kırdı | karşı servisin bilgisi `ApiCallException`'a `RemoteError` olarak eklendi |
| Kullanıcı token'ıyla `SERVICE` uç noktası 403 yerine 500 döndü: `AuthenticatedService` rolü denetleyip exception atıyordu, Spring controller argümanlarını `@PreAuthorize`'dan önce çözer | `AuthenticatedService` yalnızca `azp`'yi okur; rol denetimi `@PreAuthorize`'da kalır |
| api-gateway'de grup düzeyindeki `read-timeout` etkisiz kaldı (Spring Cloud Gateway'in `gatewayRestClientCustomizer`'ı) | platform genel `spring.http.clients.*` değerini verir; test genel değere dayanır. Grup ayarı step-12'nin konusu |
| Bir tam build'de Testcontainers Keycloak "health/ready" adresine zamanında cevap vermedi (makine uykudan çıkmıştı) | tekrar çalıştırmada geçti; realm dosyası ve `infra/keycloak` yolu doğru |

Kır ve gör (booking-service `ServiceCallIT`):

| Bozma | Sonuç |
|---|---|
| `SERVICE` hiyerarşiye kondu (`.implies(Roles.PROVIDER, Roles.SERVICE)`) | `aUserCannotCallAServiceEndpoint` düştü: 403 yerine 200, yönetici servis uç noktasına girdi |
| `DefaultOAuth2AuthorizedClientManager` (isteğe bağlı yönetici) | istek dışından yapılan 5 çağrı `servletRequest cannot be null` ile düştü; istek içindeki çağrı (`/relay`) geçti |
| `spring.http.clients.read-timeout` kaldırıldı | `aSlowServiceIsNotWaitedFor` düştü: çağrı 3 saniye bekleyip başarıyla döndü |

## Daha Fazla Bilgi

* OAuth 2.0, client credentials: <https://www.rfc-editor.org/rfc/rfc6749#section-4.4>
* OAuth 2.0 Token Exchange (RFC 8693): <https://www.rfc-editor.org/rfc/rfc8693>
* Keycloak, token değişimi: <https://www.keycloak.org/securing-apps/token-exchange>
* Spring Security, HTTP Service Client'lar ve OAuth 2.0:
  <https://docs.spring.io/spring-security/reference/features/integrations/rest/http-service-client.html>
* Spring Security, yetkili istemciler (`OAuth2ClientHttpRequestInterceptor`, client credentials):
  <https://docs.spring.io/spring-security/reference/servlet/oauth2/client/authorized-clients.html>
* Spring Boot, HTTP Service Interface istemcileri ve zaman aşımları:
  <https://docs.spring.io/spring-boot/reference/io/rest-client.html>
* Spring Cloud OpenFeign (özellikleri tamamlanmış): <https://docs.spring.io/spring-cloud-openfeign/reference/>
* İlgili: ADR-0013 (her serviste token doğrulama, zero trust), ADR-0014 (rol ve sahiplik), ADR-0016 (hata modeli),
  ADR-0034 (satış onayı servisler arası).
* **Güncelleme (2026-12-21, [ADR-0069](0069-dayaniklilik-yeniden-deneme-devre-kesici.md)):** zaman aşımları (1 + 2 s)
  artık bir denemenin süresidir: platform ulaşılamamayı ve 503'ü iki kez yeniden dener (bütçe ≈ 9,3 s) ve grup başına bir devre
  kesici tutar; ikisi aynı adaptör zincirinde, `reservation.client.*` ile ayarlanır. Servisler arası her uç noktanın idempotent
  olması kuraldır.
* **Güncelleme (2026-12-23, [ADR-0077](0077-gateway-hiz-siniri-devre-kesici-sureler.md)):** gateway'de grup düzeyindeki `read-timeout` artık geçiyor: platformun
  `GroupRequestFactoryConfigurer`'ı grubun fabrikasını Spring Cloud Gateway'in customizer'ından sonra yeniden kurar.
  `AbstractServiceCallIT` genel değeri değil, grup değerini (1 s) sınar.
