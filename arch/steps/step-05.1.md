# step-05.1: Servisler arası çağrı

Karar: [ADR-0041](../adr/0041-servisler-arasi-cagri.md) · Token doğrulama: [ADR-0013](../adr/0013-jwt-dogrulama-gateway-ve-her-servis.md)

## Bu adımda ne yaptık?

step-05'te servisler birbirini çağıracak: booking-service, ödeme bitince inventory-service'e "bu tutmayı sat" diyecek.
Bu adım çağrının altyapısını kurar. İş mantığı yok; kurulan altyapı beş serviste birden sınanır.

```text
infra/keycloak/reservation-realm.json                     SERVICE rolü, servis başına gizli istemci ve servis hesabı
platform-starter/.../client/ServiceClients.java           istemci kaydının adı: reservation-service
platform-starter/.../client/ServiceClientDefaultsEnvironmentPostProcessor.java   kimlik, token adresi, zaman aşımı
platform-starter/.../client/ReservationServiceClientAutoConfiguration.java       token ve hata çevirisi, her gruba
platform-starter/.../client/RemoteProblemHandler.java     karşı servisin ProblemDetail'ı → ApiCallException
platform-starter/.../error/RemoteError.java               karşı servisin grubu, durumu, kodu
platform-starter/.../security/Roles.java (SERVICE), AuthenticatedService.java
platform-starter/src/testFixtures/.../AbstractServiceCallIT.java, ServiceCallTestConfiguration.java
<servis>/src/integrationTest/.../ServiceCallIT.java       beş serviste tek satır
```

1. **Servisin kendi kimliği:** her servise Keycloak'ta kendi adıyla bir gizli istemci (`booking-service`, ...).
   Yalnızca client credentials; servis hesabının rolü `SERVICE`; token'ın `aud`'u `reservation-api`. Gizli anahtar
   yerelde istemcinin adı, üretimde ortamdan.
2. **`SERVICE` hiyerarşinin dışında:** `ADMIN > PROVIDER > CUSTOMER` aynı kalır. Kullanıcı (yönetici de) servis uç
   noktasına, servis kullanıcı uç noktasına giremez.
3. **HTTP Interface:** servis bir arayüz yazar, `@ClientRegistrationId(ServiceClients.REGISTRATION_ID)` ekler ve
   `@ImportHttpServices` ile bir grup açar. Adres `spring.http.serviceclient.<grup>.base-url`. Token, zaman aşımı
   (bağlantı 1, okuma 2 saniye) ve hata çevirisi platformdan gelir. OpenFeign yok.
4. **Token saklanır:** süresi dolana kadar aynı token. Yönetici HTTP isteğine bağlı değil: çağrı zamanlanmış bir işten
   ya da (step-08) bir Kafka dinleyicisinden de gelebilir.
5. **Karşı servisin hatası:** 4xx ve 5xx `ApiCallException` (`PLT-API-0002`) olur; karşı servisin grubu, durumu ve
   kodu (`INV-BUS-0011`) `remote()`'ta. Çağıran yakalayıp kendi kararına çevirir; yakalamazsa kullanıcı 502 alır,
   karşı servisin kodu kullanıcıya gitmez.
6. **Çağıran kim?** Servis uç noktası `AuthenticatedService` parametresini alır: istemcinin adı (`azp`).

## Öğrenilecekler

* **Kullanıcının token'ı her şeyi taşımaz.** Token relay kullanıcının yetkisini iletir: satış onayı kullanıcı
  token'ını kabul etseydi müşteri onu doğrudan çağırıp ödemeden "satıldı" diyebilirdi. Kullanıcı isteğinin dışında
  (ödeme geri çağrısı, Kafka) o token yoktur. Servis kendi kimliğiyle çağırır; kullanıcının kim olduğu gövdede bir veri
  olarak gider.
* **Rol hiyerarşisi bir izin zinciridir.** `ADMIN > SERVICE` deseydik yönetici de satışı elle onaylardı;
  `SERVICE > CUSTOMER` deseydik servis token'ı müşteri uç noktalarına girerdi. Hiyerarşinin dışındaki bir rol iki
  kapıyı da kapatır.
* **`issuer-uri` açılışta ağa çıkar.** İstemci kaydına issuer verilseydi Spring açılışta Keycloak'ın keşif belgesini
  okurdu; Keycloak kapalıyken servis açılmazdı. Token adresi doğrudan yazılınca ilk çağrıda gidilir.
* **Kural yeni sınıfı da görür.** İlk sürüm ayrı bir `RemoteServiceException` yazdı. ArchUnit kuralı ("yalnızca
  `ReservationException` alt tipleri atılır", ADR-0016) build'i kırdı. Hata modelinde zaten "bağımlı servis hatalı
  yanıt verdi" tipi vardı (`ApiCallException`, 502); karşı servisin yanıtı ona eklendi.
* **Parametre yetkiden önce çözülür.** `AuthenticatedService` ilk sürümde token'da `SERVICE` rolünü arıyor, yoksa
  exception atıyordu. Kullanıcı token'ıyla gelen istek 403 yerine 500 aldı: Spring controller parametrelerini
  `@PreAuthorize` denetiminden önce çözer. Rolü yalnızca `@PreAuthorize` denetler; parametre yalnızca `azp`'yi okur.
* **Bir kütüphane bütün istemcileri değiştirebilir.** Gateway'de grubun okuma zaman aşımı işlemedi: Spring Cloud
  Gateway her `RestClient`'a genel ayardan kurulan istek fabrikasını koyuyor, Boot da bunu grup ayarından sonra
  uyguluyor. Genel zaman aşımı yine geçerli; test beş serviste de geçerli olanı, platformun varsayılanını sınar.
* **Port önceden bilinmeli.** Test servisin kendisini çağırır. `RANDOM_PORT`'ta port sunucu açıldıktan sonra bilinir,
  istemcinin adresi ise uygulama açılırken; test boş bir portu önceden seçer (`DEFINED_PORT`).

## Kendin dene

Yerel Keycloak realm'i ilk açılışta içe aktarır; var olan realm'e yeni istemciler ve rol eklenmez. Var olanı silmeden
eklemek için (`SKIP`: var olan kullanıcı ve istemcilere dokunmaz):

```bash
ADMIN=$(curl -s -d grant_type=password -d client_id=admin-cli -d username=admin -d password=admin \
  http://localhost:8180/realms/master/protocol/openid-connect/token | jq -r .access_token)
jq '{ifResourceExists: "SKIP", roles, clients, users}' infra/keycloak/reservation-realm.json |
  curl -s -H "Authorization: Bearer $ADMIN" -H 'Content-Type: application/json' -d @- \
  http://localhost:8180/admin/realms/reservation/partialImport | jq '{added, skipped}'
```

booking-service'in token'ı ve içi:

```bash
SVC=$(curl -s -d grant_type=client_credentials -d client_id=booking-service -d client_secret=booking-service \
  http://localhost:8180/realms/reservation/protocol/openid-connect/token | jq -r .access_token)
echo "$SVC" | cut -d. -f2 | tr '_-' '/+' | base64 -d 2>/dev/null | jq '{azp, aud, roles: .realm_access.roles}'
```

Servis bir müşteri değildir (inventory-service açıkken):

```bash
curl -s -X POST -H "Authorization: Bearer $SVC" -H 'Content-Type: application/json' \
  http://localhost:8081/api/v1/events/00000000-0000-7000-8000-000000000000/sections/SAHA/holds -d '{"quantity":1}' |
  jq '{status, errorCode}'     # 403 PLT-SEC-0002
```

Yanlış gizli anahtar:

```bash
curl -s -d grant_type=client_credentials -d client_id=booking-service -d client_secret=yanlis \
  http://localhost:8180/realms/reservation/protocol/openid-connect/token | jq .error   # "unauthorized_client"
```

### Kır ve gör

* **`SERVICE`'i hiyerarşiye koy** (`ReservationSecurityAutoConfiguration`'da `.implies(Roles.PROVIDER, Roles.SERVICE)`):
  `ServiceCallIT.aUserCannotCallAServiceEndpoint` düşer ("expected 403 but was 200"); yönetici servis uç noktasına girer.
* **Token yöneticisini isteğe bağlı olanla değiştir** (`DefaultOAuth2AuthorizedClientManager`): testin kendi
  thread'inden yapılan beş çağrı `IllegalArgumentException: servletRequest cannot be null` ile düşer. Bir HTTP isteğinin
  içinden yapılan çağrı (`anUnhandledRemoteErrorIsABadGateway`, `/relay` üzerinden) geçer: sorun yalnızca istek dışında
  çıkar, zamanlanmış iş veya Kafka tüketicisi (step-08) olunca görülür.
* **Platformun okuma zaman aşımını kaldır** (`ServiceClientDefaultsEnvironmentPostProcessor`'dan
  `spring.http.clients.read-timeout`): `aSlowServiceIsNotWaitedFor` düşer ("Expecting code to raise a throwable");
  çağıran yavaş servisi 3 saniye sonuna kadar bekler.

Ölçümler: [ADR-0041, Doğrulama](../adr/0041-servisler-arasi-cagri.md#doğrulama).
