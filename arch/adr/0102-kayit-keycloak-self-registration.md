---
status: "accepted"
date: 2026-12-29
decision-makers: [proje ekibi]
---

# Kayıt: Keycloak self-registration; e-posta kullanıcı adıdır ve doğrulanmadan girilmez, yeni kullanıcı `CUSTOMER` olur

## Bağlam ve Problem

[ADR-0101](0101-uyelik-modeli.md) kaydı Keycloak'a verdi. Kullanıcılar bugün realm dosyasında elle tanımlı. Bu adım kaydı açar
(#89). Açık kalanlar: kullanıcı adı ne olsun, yeni kullanıcı hangi rolü alsın, şifre politikası ne olsun ve bu politika
`test` şifreli tohum kullanıcılarla nasıl yaşasın.

## Karar Etkenleri

* Kayıt olan kullanıcı başka bir işlem olmadan rezervasyon yapabilsin.
* Doğrulanmamış e-postayla girilmesin: rezervasyon ve bildirim bu adrese gider.
* compose, Helm ve Testcontainers aynı realm dosyasını kullanmaya devam etsin ([ADR-0012](0012-kimlik-saglayici-keycloak-oidc.md)).
* Testlerin, smoke'un ve yük testlerinin `test` şifresi değişmesin.

## Değerlendirilen Seçenekler

* **Tohum şifreleri:** hash'li (seçilen) · bütün tohum şifrelerini politikaya uydurmak · politikayı import'tan sonra API ile eklemek
* **Kullanıcı adı:** e-posta (seçilen) · ayrı kullanıcı adı
* **Müşteri rolü:** realm'in varsayılan rolü (seçilen) · rolsüz kullanıcıyı servislerde müşteri saymak

## Karar

Kararlar kullanıcıya sorulmadı, önerilen seçildi.

* `infra/keycloak/reservation-realm.json`:
  * `registrationAllowed`, `verifyEmail`, `resetPasswordAllowed` açık; `registrationEmailAsUsername` açık.
  * `default-roles-reservation` bileşik rolü `CUSTOMER`'ı içerir. `PROVIDER` ve `ADMIN` kayıtla alınamaz.
  * `passwordPolicy`: en az 15 karakter, kullanıcı adı ya da e-posta olamaz. NIST SP 800-63B tek faktörlü girişte
    en az 15 karakter ister ve karakter türü kurallarını (büyük harf, simge) yasaklar; ikinci faktör gelirse sınır 8'e inebilir.
  * `smtpServer`: `mailpit:1025`. Ad compose ağında da Kubernetes'te de aynı.
* **Tohum kullanıcıların şifresi hash'li** (`pbkdf2-sha512`, 210 000 tur). Politika düz şifreyi import'ta denetler ve Keycloak'ı
  açtırmaz; hash'i denetleyemez. Şifre yine `test`.
* **Uygulamada "Kayıt ol" düğmesi yok.** Bütün sayfalar girişin arkasında ([ADR-0095](0095-web-on-yuzu-react-ve-bff.md)); girişsiz
  kullanıcı doğrudan Keycloak'ın giriş sayfasına gelir ve kayıt bağlantısı oradadır.

### AWS'de

SMTP Amazon SES olur, kimlik bilgisi Secrets Manager'dan. Realm dosyasındaki tohum kullanıcılar ve `reservation-dev-cli` üretimde yoktur.

### Sonuçlar

* İyi, çünkü şifre, doğrulama ve sıfırlama için kod yazılmadı.
* İyi, çünkü üç ortam ve testler aynı dosyayı kullanmaya devam ediyor.
* Kötü, çünkü tohum kullanıcının şifresi dosyada okunmuyor; değiştirmek için yeni hash üretmek gerekir (step-15.2'de komutu var).
* Kötü, çünkü giriş formunun etiketi "E-posta" oldu; tohum kullanıcılar adlarıyla girmeye devam ediyor ama form bunu söylemiyor.
* Kötü, çünkü botlara karşı koruma yok (reCAPTCHA). İnternete açılmadan önce gerekir.

### Doğrulama

Yerelde, Keycloak 26.8.2 ve Mailpit 1.35.1 container'larıyla (2026-12-29):

| Denetim | Sonuç |
|---|---|
| `SelfRegistrationIT` | 1 test geçti (41 s): doğrulanmadan token 400, kısa şifre reddedildi, sonunda `email_verified: true` ve `CUSTOMER`; `PROVIDER`, `ADMIN`, `SERVICE` yok |
| Aynı realm'i kullanan platform IT'leri (`LoginModeIT`, `RoleAuthorizationIT`, `JwtValidationIT`) | 18 test geçti: hash'li tohum şifreleriyle giriş ve roller değişmedi |
| Kır ve gör: varsayılan rolde `CUSTOMER` yok · doğrulama kapalı · düz tohum şifresi | 3/3 düştü (`arch/steps/step-15.2.md`) |
| Playwright `register.spec.ts` | CI'da geçti: compose'da ve kind'da, 21/21 |

CI: `2e54c26` (koşu 52477428245) yeşil; 32 işten 30 geçti, 2 atlandı (`göçler (değişmezlik)` ve `bağımlılık incelemesi`, yalnızca PR'da koşar). İlk koşu (`e1adcfe`) Sonar kapısında `java:S8786` ile düştü; testteki düzenli ifade düzeltildi.

## Seçeneklerin Artı ve Eksileri

### Tohum şifreleri

* **Hash'li (seçilen):** dosya tek kaynak kalır, hiçbir test değişmez. Şifre dosyadan okunmaz.
* **Politikaya uydurmak:** dosya okunur kalır. Şifre on kadar yerde yazılı (testler, smoke, sekiz Gatling simülasyonu, README).
* **Politikayı sonradan eklemek:** compose, Helm ve testlerin her birine ek bir adım; adım atlanırsa politika sessizce yok.

### Kullanıcı adı

* **E-posta (seçilen):** kullanıcı bir şey daha uydurmaz. E-posta değişince kullanıcı adı da değişir; servisler `sub` kullandığı için etkilenmez.
* **Ayrı ad:** e-postadan bağımsız. Form uzar, unutulan bir bilgi daha olur.

### Müşteri rolü

* **Varsayılan rol (seçilen):** yetki kuralları değişmez ([ADR-0014](0014-yetkilendirme-rol-ve-sahiplik.md)).
* **Rolsüzü müşteri saymak:** realm değişmez. Bütün servislerin yetki kuralı değişir, rolü unutulan her hesap müşteri olur.

## Ek Bilgiler

* [Keycloak 26.8.4, Server Administration Guide](https://www.keycloak.org/docs/26.8.4/server_admin/)
* [NIST SP 800-63B, Sec. 3.1.1](https://pages.nist.gov/800-63-4/sp800-63b.html): en az uzunluk ve karakter türü kuralı
* [ADR-0072](0072-kafka-avro-olaylar-bildirim.md): Mailpit
