---
status: "accepted"
date: 2026-12-14
decision-makers: [proje ekibi]
---

# Kimlik sağlayıcı olarak Keycloak (OIDC) kullan; yerelde Docker Compose ile, kendi PostgreSQL veritabanıyla ve repodaki realm dosyasından çalıştır

## Bağlam ve Problem

step-01.12'de açılan etkinlik API'si korumasız: herkes etkinlik oluşturabilir ve iptal edebilir. Sistemin üç tür
kullanıcısı var: bilet alan **müşteri**, etkinlik düzenleyen **sağlayıcı** ve **yönetici**. Ayrıca kullanıcının dil
tercihi, hata mesajlarının dilini belirleyecek (i18n tasarımı, step-01.18).

Kullanıcı kaydı, parola saklama, giriş ekranı, çok faktörlü doğrulama ve token üretimi, servislerin iş alanı değildir
ve hatası pahalıdır. Bu adımın sorusu: **Kullanıcıların kimliğini kim doğrulayacak ve servislere nasıl bildirecek?**

Token'ın servislerde doğrulanması step-01.14'ün, rol ve sahiplik kuralları step-01.15'in konusudur. Bu adım sadece
kimlik sağlayıcıyı kurar.

## Karar Etkenleri

* **Standart protokol:** Servisler ve gateway, sağlayıcıya özel bir SDK değil, OpenID Connect ve JWT bilmeli. Sağlayıcı
  değişirse servis kodu değişmemeli.
* **Hazır yetenekler:** Giriş ekranı, parola politikası, kaba kuvvet koruması, MFA, sosyal giriş, kullanıcı başına dil.
* **Yerelde tek komut:** `docker compose up` ile ayağa kalkmalı; roller, kullanıcılar ve client'lar elle tıklanarak
  değil, repodaki bir dosyadan gelmeli.
* **Öğreticilik ve yaygınlık:** Spring ekosisteminde yaygın kullanılmalı, iyi belgelenmiş olmalı.
* **Lisans ve maliyet:** Açık kaynak, kendi sunucumuzda çalışabilmeli.

## Değerlendirilen Seçenekler

Kimlik sağlayıcı:

* **Keycloak**
* Spring Authorization Server
* Authentik
* ZITADEL
* Ory Hydra (+ Kratos)
* Yönetilen servis (Auth0, Okta, Amazon Cognito, Microsoft Entra ID)
* Kendi kullanıcı tablomuz ve kendi JWT üretimimiz

Realm tanımı:

* **Realm JSON dosyası + `--import-realm`**
* keycloak-config-cli
* Terraform Keycloak provider
* Yönetim konsolunda elle

Token alma (henüz arayüz yok):

* **Gerçek client: Authorization Code + PKCE; ayrı, sadece yerel bir client: password grant**
* Sadece Authorization Code + PKCE
* Device Authorization Grant (RFC 8628)

Keycloak'ın veritabanı:

* Gömülü `dev-file` veritabanı
* **PostgreSQL (ayrı container)**

## Karar

Seçilen seçenekler: **Keycloak 26.8**, **realm JSON + `--import-realm`**, **PKCE'li web client ve ayrı bir yerel
geliştirme client'ı**, Keycloak verisi için **PostgreSQL 18**.

```
compose.yaml                        kökte, tüm yerel altyapı (step-02 ile Postgres, step-04 ile Redis... eklenecek)
keycloak/reservation-realm.json       realm: roller, client'lar, test kullanıcıları
```

```
host                        compose ağı
localhost:8180  ───────▶    keycloak:8080  ───────▶  keycloak-db:5432 (host'a açık değil)
                            keycloak:9000  (yönetim: /health/ready, host'a açık değil)
```

### Realm: `reservation`

| Öğe | Değer | Neden |
|---|---|---|
| Roller | `CUSTOMER`, `PROVIDER`, `ADMIN` (realm rolleri) | Üç kullanıcı türü; token'da `realm_access.roles` |
| Dil | `internationalizationEnabled`, `supportedLocales: [tr, en]`, `defaultLocale: tr` | Giriş ekranı dili ve token'daki `locale` claim'i |
| Kaba kuvvet koruması | açık | Yanlış parola denemelerinde hesap geçici kilitlenir |
| Access token ömrü | 300 sn | Kısa ömür; çalınan token'ın değeri az |
| Kayıt | kapalı | Kullanıcılar şimdilik sadece realm dosyasından |

Test kullanıcıları (parola hepsinde `test`, **sadece yerel**):

| Kullanıcı | Rol | `locale` | Kullanım |
|---|---|---|---|
| `ayse` | CUSTOMER | tr | Türkçe müşteri |
| `john` | CUSTOMER | en | İngilizce müşteri; i18n testleri |
| `orhan` | PROVIDER | tr | Etkinlik sahibi |
| `zeynep` | PROVIDER | tr | İkinci sağlayıcı; "başkasının etkinliğini iptal edemez" testi (step-01.15) |
| `ada` | ADMIN | tr | Yönetici |

Client'lar:

| Client | Tür | Akış | Not |
|---|---|---|---|
| `reservation-web` | public | Authorization Code + PKCE (S256 zorunlu) | Gerçek istemci. Redirect URI'leri birebir listelenir: gateway (`localhost:8080`, step-12) ve alıştırmalar için `127.0.0.1:9999/callback` |
| `reservation-dev-cli` | public | Password grant (Resource Owner Password Credentials) | **Sadece yerel geliştirme ve testler.** Üretim realm'inde bu client olmaz |

İki client da access token'a `aud: reservation-api` ekler (audience mapper). step-01.14'te servisler, token'ın gerçekten
bu API için verildiğini bu alanla denetleyecek.

Gerekçe:

* **Keycloak**, CNCF'in incubating projesidir (2023'ten beri); Apache 2.0 lisanslıdır ve OIDC, OAuth 2.0 ve SAML'i tam destekler.
  Giriş ekranı, MFA, kaba kuvvet koruması, kullanıcı başına dil ve sosyal giriş hazırdır. Spring Security
  belgelerinde ve örneklerinde en sık görülen kendi sunucumuzda çalışan sağlayıcıdır.
  ([Keycloak](https://www.keycloak.org/), [CNCF: Keycloak](https://www.cncf.io/projects/keycloak/))
* Servisler Keycloak'a özel hiçbir şey kullanmayacak. step-01.14'te sadece standart `issuer-uri` ve JWT doğrulaması
  olacak. Sağlayıcı değişirse yapılandırma değişir, kod değişmez.
* **Password grant'i neden tutuyoruz?** OAuth 2.1 taslağı password grant'i kaldırır, OAuth güvenlik BCP'si (RFC 9700)
  kullanılmamasını söyler: uygulama kullanıcının parolasını görür, MFA ve giriş ekranı atlanır. Ama arayüz yokken her
  `curl` denemesi için tarayıcıdan kod kopyalamak öğrenmeyi yavaşlatır. Uzlaşma: gerçek client (`reservation-web`)
  doğru akışı kullanır, password grant ayrı ve adı açıkça "dev" olan bir client'ta durur. Böylece hangi client'ın
  silineceği bellidir. ([RFC 9700, Bölüm 2.4](https://www.rfc-editor.org/rfc/rfc9700.html#section-2.4),
  [OAuth 2.1 taslağı](https://datatracker.ietf.org/doc/draft-ietf-oauth-v2-1/))
* **PKCE (RFC 7636):** Public client'ın gizli anahtarı olamaz (tarayıcıda saklanamaz). PKCE, yetkilendirme kodunu
  ele geçiren birinin onu token'a çevirmesini engeller: istemci önce `code_challenge = BASE64URL(SHA256(verifier))`
  gönderir, kodu token'a çevirirken `verifier`'ı gösterir. ([RFC 7636](https://www.rfc-editor.org/rfc/rfc7636))
* **Realm dosyası** Keycloak'ın yerleşik özelliğidir; ek araç gerekmez. Realm henüz yoksa açılışta içe aktarılır.
  ([Keycloak: Importing and exporting realms](https://www.keycloak.org/server/importExport),
  [Keycloak: Running in a container](https://www.keycloak.org/server/containers))
* **PostgreSQL 18, 19 değil:** PostgreSQL 19, 2026-11-19'da çıktı. Ama Keycloak 26.x'in desteklediği sürümler 14–18
  arasıdır. Altyapı sürümünü en yeni olana göre değil, onu kullanan yazılımın desteklediğine göre seçiyoruz.
  Servislerin veritabanı sürümü step-02'de (ADR-0022) ayrıca seçilecek.
  ([Keycloak: Supported configurations](https://www.keycloak.org/server/supported-configurations),
  [PostgreSQL 19 sürüm notları](https://www.postgresql.org/docs/release/19.0/))

### Sonuçlar

* İyi, çünkü kimlik doğrulama, parola saklama ve giriş ekranı tek, olgun ve standart bir bileşende.
* İyi, çünkü roller, kullanıcılar ve client'lar repoda, gözden geçirilebilir bir dosyada. Herkes aynı realm ile çalışır.
* İyi, çünkü token, step-01.14 ve step-01.15'in ihtiyacı olan her şeyi taşıyor: `iss`, `aud`, `sub` (sahiplik için
  kullanıcı kimliği), `realm_access.roles` ve `locale`.
* İyi, çünkü `KC_HOSTNAME` sabit olduğu için issuer her zaman `http://localhost:8180/realms/reservation`'dir. Keycloak'a
  hangi adresten gelinirse gelinsin token'daki `iss` aynıdır. Bu, gateway ve servisler container'a taşındığında
  (step-05) "issuer uyuşmuyor" hatasını önler.
* Kötü, çünkü realm dosyası **sadece realm yokken** içe aktarılır (`IGNORE_EXISTING`). Dosya değişince
  `docker compose down -v` ile veri silinmelidir. Yönetim konsolunda yapılan değişiklikler de dosyaya kendiliğinden
  yansımaz; konsol "deneme alanı", dosya "gerçek"tir.
* Kötü, çünkü yerel geliştirme artık Docker gerektiriyor. `gradlew buildAll` gerektirmiyor; testler step-01.14'te
  Testcontainers ile aynı realm dosyasını kullanacak.
* Kötü, çünkü Keycloak ağır bir bileşendir (yaklaşık 500 MB imaj, açılış 20–40 sn).
* Nötr, çünkü `start-dev` modu HTTP'ye izin verir ve tema önbelleğini kapatır. Üretimde `start`, TLS ve önceden
  derlenmiş (`kc.sh build`) bir imaj kullanılır; bu, dağıtım adımının konusudur.

### Doğrulama

Bu adımda Java kodu değişmedi. Kurulum elle şöyle doğrulandı (alıştırmalarda adım adım):

* `docker compose up -d --wait`: iki container da `healthy`. Keycloak'ın sağlık denetimi yönetim portundaki
  (9000) `/health/ready` uç noktasını çağırır.
* `/.well-known/openid-configuration` issuer olarak `http://localhost:8180/realms/reservation` döner.
* Beş kullanıcının token'ında doğru rol ve `locale` var; `aud` `reservation-api`.
* `reservation-web` ile password grant reddedilir: `unauthorized_client`.
* PKCE: `code_challenge` olmadan istek reddedilir; yanlış `code_verifier` ile `PKCE verification failed`; kayıtlı olmayan
  redirect URI ile `Geçersiz parametre: redirect_uri`.
* Yeniden başlatmada `Realm 'reservation' already exists. Import skipped` logu görülür.

Otomatik doğrulama step-01.14'te gelir: integration testleri Testcontainers ile aynı `reservation-realm.json` dosyasını
yükleyen bir Keycloak başlatacak. Realm dosyasındaki bir hata o testleri kıracak.

## Seçeneklerin Artı ve Eksileri

### Keycloak

* İyi, çünkü tam bir kimlik sağlayıcıdır: giriş ekranı, MFA, kullanıcı federasyonu (LDAP), sosyal giriş, ince ayarlı
  token içeriği (mapper'lar).
* İyi, çünkü Apache 2.0 lisanslı, CNCF projesi ve Red Hat desteklidir; topluluğu ve belgeleri geniştir.
* Kötü, çünkü ağırdır ve yapılandırma yüzeyi büyüktür; yeni başlayan için yönetim konsolu karmaşık görünür.
* Kötü, çünkü sürüm yükseltmeleri dikkat ister (sık sık özellik kaldırılır veya varsayılan değişir).

### Spring Authorization Server

* İyi, çünkü Spring projesidir; Java ile tamamen özelleştirilebilir ve hafiftir. Spring Security 7 ile ayrı proje olmaktan
  çıktı ve Spring Security'nin bir modülü oldu (`spring-security-oauth2-authorization-server`).
* Kötü, çünkü bir **çerçevedir**, ürün değil: kullanıcı yönetimi, giriş ekranı, parola sıfırlama ve MFA'yı kendimiz
  yazarız. Bu, öğreticinin konusu olmayan büyük bir iştir.
  ([Spring Blog: Spring Authorization Server moving to Spring Security 7.0](https://spring.io/blog/2025/09/11/spring-authorization-server-moving-to-spring-security-7-0))

### Authentik

* İyi, çünkü modern bir arayüzü ve akış (flow) tasarımcısı vardır; kendi sunucusunda çalıştıranlar arasında popülerdir.
* Kötü, çünkü Spring ekosistemindeki örnek ve belge sayısı Keycloak'a göre azdır.
  ([Cerbos: Authentik vs Keycloak](https://www.cerbos.dev/blog/authentik-vs-keycloak-selfhosted-idp-comparison))

### ZITADEL

* İyi, çünkü bulut odaklıdır, çok kiracılı (multi-tenant) yapısı güçlüdür.
* Kötü, çünkü AGPL lisanslıdır; bazı kurumlar bu lisansı kabul etmez.
  ([Authgear: Keycloak vs Zitadel](https://www.authgear.com/post/keycloak-vs-zitadel))

### Ory Hydra (+ Kratos)

* İyi, çünkü sadece OAuth 2.0/OIDC token sunucusudur; küçük, hızlı ve Apache 2.0 lisanslıdır.
* Kötü, çünkü giriş ve onay ekranını kendimiz yazarız; kullanıcı yönetimi için Kratos gibi ikinci bir bileşen gerekir.
  ([Cerbos: Best Keycloak alternatives](https://cerbos.dev/blog/best-keycloak-alternatives))

### Yönetilen servis (Auth0, Okta, Cognito, Entra ID)

* İyi, çünkü işletme yükü yoktur; güvenlik yamaları sağlayıcının sorumluluğundadır.
* Kötü, çünkü yerelde ve CI'da çalışmaz (internet ve hesap gerekir), testler dış servise bağımlı olur; ücretlidir.

### Kendi kullanıcı tablomuz ve JWT üretimimiz

* İyi, çünkü ek bileşen gerektirmez.
* Kötü, çünkü parola saklama, token imzalama, anahtar döndürme ve giriş güvenliği gibi en hassas işleri kendimiz
  yazarız. Bu alanda hata, veri sızıntısı demektir.

### Realm JSON + `--import-realm`

* İyi, çünkü yerleşiktir, ek container ve araç gerektirmez; dosya Testcontainers'ta da aynen kullanılır.
* Kötü, çünkü sadece ilk açılışta içe aktarır; mevcut realm'i güncellemez.

### keycloak-config-cli

* İyi, çünkü her açılışta realm'i dosyaya göre günceller (idempotent); veri silmeden değişiklik uygulanır.
* Kötü, çünkü ek bir container ve araçtır; Keycloak sürümüyle uyumlu sürümünü seçmek gerekir.
  ([keycloak-config-cli](https://github.com/adorsys/keycloak-config-cli))

### Terraform Keycloak provider

* İyi, çünkü üretimde altyapıyı kod olarak yönetmenin yaygın yoludur; plan ve fark gösterir.
* Kötü, çünkü bu aşamada ek bir araç ve durum (state) dosyası yönetimi öğrenmek gerekir.

### Yönetim konsolunda elle

* İyi, çünkü öğrenmek ve denemek için en hızlı yoldur.
* Kötü, çünkü tekrarlanamaz; başka bir makinede aynı realm yoktur.

### Sadece Authorization Code + PKCE

* İyi, çünkü en doğru akıştır, parola uygulamaya hiç gelmez.
* Kötü, çünkü arayüz yokken her token için tarayıcıda giriş yapıp kodu kopyalamak gerekir.

### Device Authorization Grant (RFC 8628)

* İyi, çünkü terminal uygulamaları için standart ve güvenli akıştır.
* Kötü, çünkü yine her token için tarayıcıda onay gerekir; otomatik testlerde kullanılamaz.
  ([RFC 8628](https://www.rfc-editor.org/rfc/rfc8628))

### Gömülü `dev-file` veritabanı

* İyi, çünkü ek container gerektirmez; `start-dev`'in varsayılanıdır.
* Kötü, çünkü üretim için desteklenmez; container silinince veri gider ve üretimdeki yapılandırmadan uzaklaşırız.

### PostgreSQL (ayrı container)

* İyi, çünkü üretimdeki yapılandırmaya yakındır; Keycloak'ın verisi volume'de kalıcıdır.
* İyi, çünkü servislerin veritabanlarından ayrıdır: kimlik verisi ile iş verisi aynı veritabanını paylaşmaz.
* Kötü, çünkü bir container daha çalışır.

## Ek Bilgiler

* **postgres:18 imajında veri klasörü değişti:** `PGDATA` artık sürüme özeldir (`/var/lib/postgresql/18/docker`) ve
  volume `/var/lib/postgresql`'e bağlanır. Eski `/var/lib/postgresql/data` bağlaması 18'de çalışmaz. Böylece ileride
  `pg_upgrade --link` aynı volume içinde yapılabilir.
  ([docker-library/postgres #1259](https://github.com/docker-library/postgres/pull/1259))
* **Sağlık denetimi:** Keycloak imajında `curl` yoktur. Compose sağlık denetimi, bash'in `/dev/tcp` özelliğiyle yönetim
  portuna (9000) düz bir HTTP isteği gönderir. Yönetim portu host'a açılmaz.
  ([Keycloak: Health checks](https://www.keycloak.org/observability/health))
* **Kullanıcı kimliği:** Token'daki `sub`, Keycloak'ın kullanıcıya verdiği UUID'dir; kullanıcı adı değişse de değişmez.
  step-01.15'te etkinliğin sahibi (`providerId`) bu değer olacak.
* **İlgili kararlar:** step-01.14 (ADR-0013) token'ı gateway'de ve her serviste doğrular; step-01.15 (ADR-0014) rol ve
  sahiplik kurallarını ekler; step-01.18 (ADR-0017) `locale` claim'ini dil seçiminde kullanır.
* Kaynaklar:
  * [Keycloak: Running Keycloak in a container](https://www.keycloak.org/server/containers)
  * [Keycloak: Importing and exporting realms](https://www.keycloak.org/server/importExport)
  * [Keycloak: Configuring the hostname](https://www.keycloak.org/server/hostname)
  * [Keycloak: Health checks](https://www.keycloak.org/observability/health)
  * [Keycloak: Supported configurations](https://www.keycloak.org/server/supported-configurations)
  * [Keycloak 26.8.0 sürümü](https://github.com/keycloak/keycloak/releases/tag/26.8.0)
  * [RFC 7636: PKCE](https://www.rfc-editor.org/rfc/rfc7636)
  * [RFC 9700: OAuth 2.0 Security Best Current Practice](https://www.rfc-editor.org/rfc/rfc9700.html)
  * [OAuth 2.1 taslağı](https://datatracker.ietf.org/doc/draft-ietf-oauth-v2-1/)
  * [RFC 8252: OAuth 2.0 for Native Apps (loopback redirect)](https://www.rfc-editor.org/rfc/rfc8252)
  * [RFC 8628: Device Authorization Grant](https://www.rfc-editor.org/rfc/rfc8628)
  * [Spring Blog: Spring Authorization Server moving to Spring Security 7.0](https://spring.io/blog/2025/09/11/spring-authorization-server-moving-to-spring-security-7-0)
  * [Spring Security: Authorization Server](https://docs.spring.io/spring-security/reference/servlet/oauth2/authorization-server/index.html)
  * [Cerbos: Best Keycloak alternatives](https://cerbos.dev/blog/best-keycloak-alternatives)
  * [Cerbos: Authentik vs Keycloak](https://www.cerbos.dev/blog/authentik-vs-keycloak-selfhosted-idp-comparison)
  * [Authgear: Keycloak vs Zitadel](https://www.authgear.com/post/keycloak-vs-zitadel)
  * [keycloak-config-cli](https://github.com/adorsys/keycloak-config-cli)
  * [docker-library/postgres #1259: PGDATA değişikliği](https://github.com/docker-library/postgres/pull/1259)
  * [PostgreSQL 19 sürüm notları](https://www.postgresql.org/docs/release/19.0/)
