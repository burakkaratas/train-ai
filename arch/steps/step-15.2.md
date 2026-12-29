# step-15.2: Kayıt

**Konu:** Kullanıcı kendisi kayıt olur, e-postasını doğrular, şifresini belirler ve `CUSTOMER` olarak girer.
**ADR:** [ADR-0102](../adr/0102-kayit-keycloak-self-registration.md). **Issue:** #89. **Önceki:** [step-15.1](step-15.1.md).
**Sonraki:** step-15.3 (#90, `membership-service` ve planlar).

## Bu adımda ne yaptık?

Önce tarama: Mailpit compose'da ve Helm'de zaten var, iki yerde de adı `mailpit`; üç ortam aynı realm dosyasını okuyor. Bu yüzden
iş büyük ölçüde o dosyada.

1. **Realm:** kayıt, e-posta doğrulama, şifre sıfırlama, varsayılan rol `CUSTOMER`, şifre politikası (en az 15 karakter), SMTP.
2. **Tohum kullanıcılar:** şifre yine `test`, dosyada hash'li.
3. **`SelfRegistrationIT`** (platform-starter): Keycloak ve Mailpit ile bütün akış.
4. **`register.spec.ts`** (Playwright): aynı akış tarayıcıda, sonunda müşteri uygulaması. CI'da compose'da ve kind'da.
5. **Kapsamdan düşen:** uygulamada "Kayıt ol" düğmesi. Bütün sayfalar girişin arkasında; bağlantı Keycloak'ın giriş sayfasında.

## Öğrenilecekler

### Varsayılan rol neden ayrıca yazılır?

Keycloak her realm'e `default-roles-<realm>` adında bileşik bir rol açar ve yeni kullanıcıya onu verir. İçinde yalnızca Keycloak'ın
kendi rolleri var. Uygulamanın rolü (`CUSTOMER`) oraya eklenmezse kayıt başarılı görünür, ilk istek 403 alır.

### Hash politikayı neden geçer?

Politika şifrenin kendisini denetler: uzunluğu, kullanıcı adına eşitliği. Hash'ten bunlar okunamaz, bu yüzden hash'li kayıt denetimsiz
yüklenir. Tohum verisi için istenen bu; gerçek kullanıcı taşırken ise zayıf şifreler de böyle içeri girer.

## Kendin dene

```bash
docker compose -f infra/compose.yaml -f infra/compose.apps.yaml up -d --wait
```

Realm yalnızca ilk açılışta içe aktarılır. Eski bir Keycloak veritabanın varsa yeni ayarlar gelmez; önce `keycloak-db`'nin volume'unu
silmek gerekir (yerelde kaydettiğin kullanıcılar da silinir).

1. <http://localhost:8088/> → giriş sayfasındaki kayıt bağlantısı → e-posta, ad, soyad.
2. <http://localhost:8025/> (Mailpit) → doğrulama bağlantısı → şifre (en az 15 karakter).
3. Müşteri uygulaması adınla açılır.

Yalnızca akışın testi:

```bash
./gradlew -p platform-starter integrationTest --tests '*SelfRegistrationIT'
cd web && pnpm e2e register
```

Tohum kullanıcıya yeni bir şifre hash'i üretmek:

```bash
node -e 'const c=require("crypto"),s=c.randomBytes(16),i=210000;console.log(JSON.stringify({type:"password",
secretData:JSON.stringify({value:c.pbkdf2Sync(process.argv[1],s,i,64,"sha512").toString("base64"),salt:s.toString("base64"),additionalParameters:{}}),
credentialData:JSON.stringify({hashIterations:i,algorithm:"pbkdf2-sha512",additionalParameters:{}})}))' yeni-sifre
```

## Kır ve gör

Her deney realm dosyasında tek değişiklik, sonra `SelfRegistrationIT` (2026-12-29); üçü de düştü:

1. **Varsayılan rolden `CUSTOMER`'ı çıkar.** Kayıt, doğrulama ve giriş sorunsuz; test rolde düştü:
   `["default-roles-reservation", "offline_access", "uma_authorization"] to contain ["CUSTOMER"]`.
2. **E-posta doğrulamayı kapat** (`verifyEmail: false`). Test 20 s e-posta bekleyip düştü. Doğrulama kapalıyken kayıt formu şifreyi de
   ister; testin şifresiz formu kabul edilmedi ve e-posta hiç gönderilmedi. Test "doğrulama atlandı" demez, akışın değiştiğini yakalar.
3. **Bir tohum kullanıcının şifresini düz yaz.** Keycloak açılmadı: `ERROR: invalidPasswordMinLengthMessage`.

**CI sonucu:** `e1adcfe` Sonar kapısında düştü (testte geri izleyen düzenli ifade); `2e54c26` (koşu 52477428245) yeşil. `register.spec.ts` compose'da ve kind'da geçti.
