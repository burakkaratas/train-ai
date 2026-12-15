# step-01.14: JWT doğrulama: gateway ve her servis

Karar: [ADR-0013](../adr/0013-jwt-dogrulama-gateway-ve-her-servis.md)

## Bu adımda ne yaptık?

API artık korumalı: her istek Keycloak'ın ürettiği geçerli bir JWT ister. Kural **beş projede birden** geçerli
(gateway ve dört servis), ama hiçbir servisin kodunda güvenlik sınıfı yok.

1. **`platform-starter` açıldı.** Tüm servislerin paylaştığı Spring Boot auto-configuration kütüphanesi. Roadmap'te
   step-01.23 için (hata modeli) planlanmıştı; güvenlik, beş servise aynı anda gelen ilk kod olduğu için şimdi açıldı.
   (step-01.17'de hata modeli de doğrudan buraya yazıldı ve step-01.23 kalktı.)
   `architecture-rules` gibi bağımsız bir Gradle build'idir ve servislere composite build ile kaynak koddan bağlanır.

   | Dosya | Görevi |
   |---|---|
   | `TicketingSecurityAutoConfiguration` | Güvenlik zinciri: her istek JWT ister; sağlık uç noktaları açık; oturum ve CSRF yok |
   | `SecurityDefaultsEnvironmentPostProcessor` | `issuer-uri` ve `audiences` varsayılanları; servis isterse ezer |
   | `testFixtures`: `TicketingKeycloak` | Testlerde gerçek Keycloak (Testcontainers), compose ile **aynı realm dosyası** |
   | `testFixtures`: `AbstractSecurityBaselineIT` | Her servisin çalıştırdığı ortak güvenlik testi |

2. **`build-logic` starter'ı her servise ekler.** `ticketing.spring-boot-service` eklentisine üç satır girdi. Servisin
   build dosyasında güvenlikle ilgili bir satır yok; yeni bir servis eklentiyi uyguladığı anda korunur.

3. **Her servise 3 satırlık bir test:** `SecurityBaselineIT extends AbstractSecurityBaselineIT {}`. `ArchitectureTest`
   ile aynı fikir: kural bir kez yazılır, her serviste çalışır.

4. **Gateway'e ilk route.** `/api/v1/events/**` event-service'e gider. Gateway token'ı doğrular, `Authorization`
   başlığını servise aynen iletir; servis de token'ı yeniden doğrular.

5. **Testler:**

   | Test | Ne kanıtlıyor |
   |---|---|
   | `JwtValidationIT` (starter) | Gerçek token kabul; değiştirilmiş payload, başka audience, başka realm (master) 401 |
   | `SecurityBaselineIT` (6 projede) | health token'sız 200; token'sız istek 401 ve `WWW-Authenticate: Bearer`; Basic kimlik 401 |
   | `EventControllerWebTest` | Slice testinde de token'sız istek controller'a ulaşmadan 401 (diğer testler `with(jwt())`) |
   | `EventApiIT` | Etkinlik yaşam döngüsü, organizatör `orhan`'ın gerçek token'ıyla |
   | `TokenRelayIT` (gateway) | Geçerli token servise aynen ulaşır; token'sız ve sahte (`alg: none`) istek servise hiç ulaşmaz |

## Eski ve yeni

| | Eski (step-01.13) | Yeni (step-01.14) |
|---|---|---|
| API | Herkese açık | Geçerli JWT ister; yoksa 401 |
| Güvenlik kodu | — | `platform-starter`'da bir kez; servislerde sıfır satır |
| Gateway | Route yok | `/api/v1/events/**` → event-service, token aynen iletilir |
| Test token'ı | — | Slice: `jwt()` (Keycloak yok); IT: Testcontainers Keycloak, aynı realm dosyası |
| `buildAll` | Docker gerekmez | **Docker gerekir** (Keycloak container'ı) |

## Öğrenilecekler

1. **Doğrulama iki yerde (zero trust).** Gateway geçersiz isteği kapıda durdurur. Servis de token'ı yeniden doğrular,
   çünkü "iç ağdan geldi" bir güven sebebi değildir: yanlış açılmış bir port veya başka bir servis gateway'i atlayabilir.
   Gateway'in eklediği `X-User-Id` gibi başlıklara güvenmek bu yüzden tehlikelidir; sahtesi kolayca gönderilir.

2. **Doğrulama yereldir.** Servis her istekte Keycloak'a sormaz. İlk istekte
   `/.well-known/openid-configuration` belgesinden `jwks_uri`'yi bulur, imza anahtarlarını indirir ve önbellekte tutar.
   Sonra her token'ı kendisi denetler:

   | Denetim | Hata mesajı (`WWW-Authenticate` içinde) |
   |---|---|
   | İmza (JWKS) | `Invalid signature` veya `no matching key(s) found` |
   | `exp`, `nbf` (60 sn tolerans) | `Jwt expired at ...` |
   | `iss` = `issuer-uri` | `The iss claim is not valid` |
   | `aud` içinde `ticketing-api` | `The aud claim is not valid` |

3. **`aud` denetimi kendiliğinden gelmez.** Spring Boot, `audiences` ayarı verilmezse `aud`'u hiç denetlemez. Aynı
   Keycloak'tan başka bir uygulama için alınmış, imzası geçerli bir token o zaman bizim API'ye girerdi. RFC 9068 bu
   denetimi zorunlu tutar.

4. **JWT iptal edilemez.** Kullanıcıyı Keycloak'ta kapatmak, elindeki token'ı geçersiz yapmaz; token `exp`'e kadar
   (+60 sn) çalışır. Kısa token ömrünün (300 sn) sebebi budur.

5. **Lazy doğrulayıcı.** Servis Keycloak'tan önce açılabilir: doğrulayıcı ilk token'lı istekte oluşturulur. Bedeli:
   Keycloak kapalıyken yeni açılmış bir servis ilk istekte 500 döner. Keycloak gelince kendiliğinden düzelir.

6. **Auto-configuration nasıl "kendiliğinden" çalışır?** Spring Boot, classpath'teki her jar'da
   `META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports` dosyasını okur ve oradaki
   sınıfları yükler. Bizim `SecurityFilterChain` bean'imiz olduğu için Boot'un kendi varsayılan zinciri geri çekilir.
   Aynı sınıfı `...WebMvcTest.imports` dosyasına da yazdık: `@WebMvcTest` slice'ı da aynı kurallarla çalışır.

7. **Varsayılan ayar ama en düşük öncelikte.** `EnvironmentPostProcessor`, Spring Boot'un kendi ayar anahtarlarına
   varsayılan değer verir ve bunu listenin **sonuna** ekler (`addLast`). Servisin yaml'ı, ortam değişkeni veya komut
   satırı her zaman üstün gelir. Container'da issuer şöyle değişir:
   `SPRING_SECURITY_OAUTH2_RESOURCESERVER_JWT_ISSUER_URI=http://keycloak:8080/realms/ticketing`.

8. **`ERROR` dispatch tuzağı.** Spring Security hata sayfasına iç yönlendirmeyi de denetler. İzin verilmezse, açık bir
   yolda oluşan 404 veya 500, token'sız istekte 401'e dönüşür ve gerçek hata gizlenir. Bunu starter'ın kendi testi
   yakaladı: test uygulamasında Actuator yokken `/actuator/health` 404 yerine 401 döndü.

9. **Spring Security 7 yeniliği: RFC 9728.** 401 yanıtı `resource_metadata` adresini taşır. Bu adres token'sız açıktır
   ve istemciye kaynağın nasıl korunduğunu anlatır. İlk sürümde testimiz `WWW-Authenticate: Bearer` bekliyordu ve bu
   yüzden kırıldı.

10. **Test fixtures.** `java-test-fixtures` eklentisiyle starter, üretim jar'ından ayrı bir test jar'ı da üretir.
    Servisler onu sadece integration testlerinde alır. Keycloak container'ı JVM başına bir kez açılır ve aynı test
    çalıştırmasındaki sınıflar onu paylaşır.

## Bilinen sorun

Gateway üzerinden oluşturulan etkinliğin `Location` başlığı servisin iç adresini gösterir:
`http://localhost:8081/api/v1/events/...`. Servis adresi, gateway'in gönderdiği `Host` başlığından üretiyor. Çözüm
`X-Forwarded-*` başlıklarıdır. Ancak bu başlıklara herkesten güvenmek bir açıktır (CVE-2025-41235), bu yüzden gateway'in
güvenilir proxy listesiyle (`trusted-proxies`) birlikte step-12'de çözülecek.

## Kendin dene

Önce Keycloak ayakta olmalı (`docker compose up -d --wait`). Sonra iki ayrı terminalde:

```powershell
./gradlew -p event-service bootRun
./gradlew -p api-gateway bootRun
```

Token alın ve gateway üzerinden bir etkinlik oluşturun (PowerShell 7):

```powershell
$t = Invoke-RestMethod -Method Post -Uri http://localhost:8180/realms/ticketing/protocol/openid-connect/token `
  -Body @{ grant_type = 'password'; client_id = 'ticketing-dev-cli'; username = 'orhan'; password = 'test' }
$h = @{ Authorization = "Bearer $($t.access_token)" }

Invoke-RestMethod -Method Post http://localhost:8080/api/v1/events -Headers $h -ContentType 'application/json' `
  -Body '{"name":"Konser","venue":"Ankara Arena","startsAt":"2027-03-01T19:00:00Z","capacity":500}'
Invoke-RestMethod http://localhost:8080/api/v1/events -Headers $h
```

Token olmadan:

```powershell
$r = Invoke-WebRequest http://localhost:8080/api/v1/events -SkipHttpErrorCheck
$r.StatusCode
$r.Headers['WWW-Authenticate']
```

Beklenen:

```
401
Bearer resource_metadata="http://localhost:8080/.well-known/oauth-protected-resource"
```

Testler (Docker açık olmalı):

```powershell
./gradlew buildAll
```

## Alıştırmalar

1. **Gateway'i atlayın.** Aynı isteği token'sız olarak doğrudan `http://localhost:8081/api/v1/events`'e gönderin.
   Neden yine 401? Servis token'ı doğrulamasaydı ne olurdu?
2. **İmzayı bozun.** Token'ın son iki karakterini değiştirin:
   `"Bearer $($t.access_token.Substring(0, $t.access_token.Length - 2))xx"`. `WWW-Authenticate`'te hangi hata var?
   Sonra payload'daki `preferred_username`'i değiştirmeyi deneyin (`JwtValidationIT.tamperedTokenIsRejected`): neden
   payload okunabildiği hâlde değiştirilemez?
3. **Başka bir issuer.** Keycloak'ın yönetim realm'inden token alın:
   `-Uri http://localhost:8180/realms/master/protocol/openid-connect/token` ile
   `client_id = 'admin-cli'; username = 'admin'; password = 'admin'`. Servise gönderin. Hata neden `iss` değil de
   `no matching key(s) found`? (İpucu: imza, `iss`'ten önce denetlenir; her realm'in kendi anahtarı var.)
4. **Audience.** event-service'i ikinci kez, farklı bir audience bekleyecek şekilde açın:
   `./gradlew -p event-service bootRun --args='--server.port=8085 --spring.security.oauth2.resourceserver.jwt.audiences=another-api'`.
   Aynı token 8081'de 200, 8085'te `The aud claim is not valid`. Realm dosyasında `aud`'u hangi mapper ekliyor?
5. **Token ömrü ve saat toleransı.** Bir token alıp 5 dakika bekleyin ve kullanın. `exp`'ten 30 saniye sonra hâlâ 200
   alıyorsunuz; 60 saniye sonra `Jwt expired at ...`. Bu bir dakika nereden geliyor? Neden sıfır değil?
6. **Keycloak kapanırsa.** `docker compose stop keycloak`. Çalışan servise yeni bir istek gönderin: 200. Şimdi
   event-service'i yeniden başlatın ve aynı token'la deneyin: 500. `docker compose start keycloak` sonrasında: 200.
   Neden çalışan servis etkilenmedi, yeni açılan etkilendi?
7. **Kaynak metadata'sı (RFC 9728).** `Invoke-RestMethod http://localhost:8081/.well-known/oauth-protected-resource`.
   Bu adres neden token istemiyor? Bir istemci bu bilgiyle ne yapabilir?
8. **Bilinmeyen yol.** Token'sız `http://localhost:8081/api/v1/yok` → 401, token'lı → 404. Token'sız istekte neden
   404 değil? Bunun saldırgana karşı faydası ne?
9. **Slice testi.** `EventControllerWebTest`'te bir testten `.with(jwt())`'yi silin ve `./gradlew -p event-service test`
   çalıştırın. Hangi durum kodu geliyor? Slice testi Keycloak'a gitmeden nasıl "doğrulanmış" bir kullanıcı üretiyor?
10. **Location başlığı.** Gateway üzerinden oluşturduğunuz etkinliğin yanıtındaki `Location` başlığına bakın
    (`Invoke-WebRequest ... | Select-Object -ExpandProperty Headers`). Hangi port? İstemci bu adrese gidebilir mi?
    ("Bilinen sorun" bölümü.)

## Sonraki adım

`step-01.15`: Yetkilendirme: rol ve sahiplik (ADR-0014). Sadece `ORGANIZER` etkinlik oluşturabilecek; etkinliğin sahibi
token'daki `sub` olacak ve `zeynep`, `orhan`'ın etkinliğini iptal edemeyecek.
