# step-01.13: Kimlik sağlayıcı: Keycloak (OIDC)

Karar: [ADR-0012](../adr/0012-kimlik-saglayici-keycloak-oidc.md)

## Bu adımda ne yaptık?

Projeye ilk altyapı bileşeni geldi: kullanıcıların kimliğini doğrulayan ve token üreten **Keycloak**. Bu adımda Java
kodu değişmedi; servisler token'ı step-01.14'te doğrulamaya başlayacak.

1. **Kökte `compose.yaml`.** Bütün yerel altyapı bu dosyada olacak (step-02'de Postgres, step-04'te Redis...).
   Şimdilik iki container var:

   | Container | İmaj | Host portu | Görev |
   |---|---|---|---|
   | `keycloak` | `quay.io/keycloak/keycloak:26.8.2` | 8180 | Kimlik sağlayıcı (8080'i gateway kullanıyor) |
   | `keycloak-db` | `postgres:18.7` | yok | Keycloak'ın kendi verisi; sadece compose ağından erişilir |

2. **`keycloak/ticketing-realm.json`.** Realm, roller, client'lar ve test kullanıcıları elle tıklanarak değil, bu
   dosyadan gelir. Keycloak açılışta `--import-realm` ile realm henüz yoksa onu içe aktarır.

   * Roller: `CUSTOMER`, `ORGANIZER`, `ADMIN`
   * Kullanıcılar (parola hepsinde `test`): `ayse` (müşteri, tr), `john` (müşteri, en), `orhan` ve `zeynep`
     (organizatör), `ada` (yönetici)
   * Client'lar: `ticketing-web` (Authorization Code + PKCE) ve `ticketing-dev-cli` (password grant, **sadece yerel**)
   * Diller: `tr` (varsayılan) ve `en`; her kullanıcının `locale` özniteliği token'a `locale` claim'i olarak girer

3. **Sağlık denetimi.** `docker compose up -d --wait`, iki container da `healthy` olana kadar bekler.

Bir access token'ın içi (`ayse`):

```json
{
  "iss": "http://localhost:8180/realms/ticketing",
  "aud": "ticketing-api",
  "sub": "645511f1-0beb-415c-b577-44cc483fd345",
  "azp": "ticketing-dev-cli",
  "preferred_username": "ayse",
  "locale": "tr",
  "realm_access": { "roles": ["CUSTOMER"] },
  "scope": "openid email profile",
  "exp": 1797248585
}
```

| Claim | Kim kullanacak? |
|---|---|
| `iss` | step-01.14: token'ı bu issuer mı üretti? |
| `aud` | step-01.14: token bu API için mi verildi? |
| `realm_access.roles` | step-01.15: `@PreAuthorize("hasRole('ORGANIZER')")` |
| `sub` | step-01.15: etkinliğin sahibi (`organizerId`) |
| `locale` | step-01.18: hata mesajlarının dili |

## Eski ve yeni

| | Eski (step-01.12) | Yeni (step-01.13) |
|---|---|---|
| Kullanıcı ve rol | Yok | Keycloak'ta 3 rol, 5 test kullanıcısı |
| Altyapı | Yok, sadece JDK | `compose.yaml` (Docker gerekir; `gradlew buildAll` için gerekmez) |
| Token | — | JWT; `iss`, `aud`, `sub`, `realm_access.roles`, `locale` |
| API | Korumasız | **Hâlâ korumasız.** Doğrulama step-01.14'te |

## Öğrenilecekler

1. **OIDC = OAuth 2.0 + kimlik.** OAuth 2.0 "bu istemci ne yapabilir?" (yetki) sorusunu cevaplar, OpenID Connect
   üstüne "kullanıcı kim?" katmanını ekler: ID token, `userinfo` uç noktası ve `/.well-known/openid-configuration`
   keşif belgesi. Servisler step-01.14'te bu belgeden imza anahtarlarının adresini (`jwks_uri`) kendileri bulacak.

2. **Public client ve PKCE.** Tarayıcıdaki bir uygulama gizli anahtar (client secret) saklayamaz. PKCE'de istemci
   rastgele bir `code_verifier` üretir ve başta sadece onun özetini (`code_challenge = BASE64URL(SHA256(verifier))`)
   gönderir. Kodu token'a çevirirken `verifier`'ı gösterir. Kodu yolda çalan biri `verifier`'ı bilmediği için onu
   kullanamaz. Ayrıca yetkilendirme kodu **tek kullanımlıktır** ve kısa ömürlüdür (varsayılan 60 sn).

3. **Password grant neden kötü, neden yine de var?** Uygulama kullanıcının parolasını görür; giriş ekranı, MFA ve
   kaba kuvvet ekranları atlanır. OAuth 2.1 taslağı bu akışı kaldırır. Biz onu sadece adı açıkça "dev" olan ayrı bir
   client'ta, curl ve testler için tutuyoruz. `ticketing-web` ile denerseniz Keycloak reddeder.

4. **Issuer sabit olmalı.** Token'daki `iss`, varsayılan olarak isteğin geldiği adresten üretilir: host'tan
   `localhost:8180`, compose ağından `keycloak:8080`. Servis token'ı başka bir adresle doğrularsa "issuer uyuşmuyor"
   hatası alır. `KC_HOSTNAME=http://localhost:8180` ile issuer her zaman aynıdır.

5. **Altyapı sürümünü kullanan yazılım belirler.** PostgreSQL 19 bir ay önce çıktı, ama Keycloak 26.8 14–18'i destekliyor.
   Keycloak'ın veritabanı bu yüzden 18. Servislerin veritabanı sürümü step-02'de ayrıca seçilecek.

6. **postgres:18 imajında veri klasörü değişti.** Volume artık `/var/lib/postgresql`'e bağlanıyor; veri
   `/var/lib/postgresql/18/docker` altında. Eski örneklerdeki `/var/lib/postgresql/data` bağlaması 18'de çalışmaz.

7. **İçe aktarma sadece bir kez.** Realm varsa dosya yok sayılır (`Realm 'ticketing' already exists. Import skipped`).
   Dosyayı değiştirdiyseniz `docker compose down -v` ile veriyi silin. Yönetim konsolu deneme alanıdır; kalıcı
   değişiklik dosyaya yazılır.

8. **Gereksiz port açma.** `keycloak-db` ve Keycloak'ın yönetim portu (9000) host'a açık değil. Onlara sadece compose
   ağındaki container'lar erişir. Açık olmayan port, saldırı yüzeyi değildir.

## Kendin dene

```powershell
docker compose up -d --wait
docker compose ps
```

Beklenen (kısaltılmış):

```
NAME                      SERVICE       STATUS
ticketing-keycloak-1      keycloak      Up 40 seconds (healthy)
ticketing-keycloak-db-1   keycloak-db   Up 46 seconds (healthy)
```

Token alın ve içini okuyun (PowerShell):

```powershell
$t = Invoke-RestMethod -Method Post -Uri http://localhost:8180/realms/ticketing/protocol/openid-connect/token `
  -Body @{ grant_type = 'password'; client_id = 'ticketing-dev-cli'; username = 'ayse'; password = 'test' }

$p = $t.access_token.Split('.')[1].Replace('-', '+').Replace('_', '/')
$p = $p.PadRight($p.Length + (4 - $p.Length % 4) % 4, '=')
[Text.Encoding]::UTF8.GetString([Convert]::FromBase64String($p)) | ConvertFrom-Json
```

JWT'nin ortadaki parçası (payload) şifreli değildir, sadece Base64URL ile kodlanmıştır. Herkes okuyabilir; ama imza
(üçüncü parça) yüzünden kimse değiştiremez. Token'a gizli bilgi konmaz.

Yönetim konsolu: <http://localhost:8180/admin> (`admin` / `admin`). Sol üstten `ticketing` realm'ini seçin.

## Alıştırmalar

1. **Keşif belgesi.** <http://localhost:8180/realms/ticketing/.well-known/openid-configuration> adresini açın.
   `issuer`, `token_endpoint` ve `jwks_uri` nedir? `jwks_uri` adresinde ne var ve servisler onu neden isteyecek?
2. **Roller ve dil.** `john`, `orhan` ve `ada` için de token alın. `realm_access.roles` ve `locale` nasıl değişiyor?
   `sub` değeri neden kullanıcı adı değil de bir UUID?
3. **Yanlış client.** Aynı isteği `client_id = 'ticketing-web'` ile gönderin. Hata nedir
   (`unauthorized_client: Client not allowed for direct access grants`) ve neden iyi bir şey?
4. **PKCE, tarayıcıda.** RFC 7636'nın örnek değerlerini kullanacağız:
   `code_verifier = dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk`,
   `code_challenge = E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM`. Tarayıcıda şu adresi açın ve `orhan` / `test` ile girin:

   ```
   http://localhost:8180/realms/ticketing/protocol/openid-connect/auth?client_id=ticketing-web&response_type=code&scope=openid&redirect_uri=http://127.0.0.1:9999/callback&code_challenge=E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM&code_challenge_method=S256
   ```

   Tarayıcı `127.0.0.1:9999`'a yönlenir ve "bağlanılamadı" der; orada çalışan bir uygulama yok. Önemli olan adres
   çubuğundaki `code=...` değeridir. Onu 60 saniye içinde token'a çevirin:

   ```powershell
   Invoke-RestMethod -Method Post -Uri http://localhost:8180/realms/ticketing/protocol/openid-connect/token -Body @{
     grant_type = 'authorization_code'; client_id = 'ticketing-web'; redirect_uri = 'http://127.0.0.1:9999/callback'
     code = '<adres çubuğundaki kod>'; code_verifier = 'dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk' }
   ```

   Sonra **aynı kodla** tekrar deneyin: `Code not valid`. Yeni bir kod alıp `code_verifier` olmadan deneyin:
   `PKCE code verifier not specified`. Yanlış verifier ile: `PKCE verification failed: Code mismatch`.
5. **PKCE zorunlu mu?** Adresten `code_challenge` ve `code_challenge_method` parametrelerini silip tekrar açın.
   Keycloak sizi `error=invalid_request&error_description=Missing parameter: code_challenge_method` ile geri yönlendirir.
   Bu kuralı realm dosyasında hangi satır koyuyor?
6. **Redirect URI.** Adresteki `redirect_uri`'yi `http://evil.test/cb` yapın. Neden giriş ekranı bile açılmıyor
   (`Geçersiz parametre: redirect_uri`)? Redirect URI'ler neden joker karakterle değil, birebir yazılmalı?
7. **Giriş ekranının dili.** Alıştırma 4'teki adresin sonuna `&ui_locales=en` ekleyin. Ekran hangi dilde açılıyor?
   Hiç eklemezseniz neden Türkçe?
8. **Konsol ve dosya.** Yönetim konsolunda `ayse`'nin `locale` özniteliğini `en` yapın, yeni token alın: `locale: en`.
   Şimdi `docker compose restart keycloak` yapın: değişiklik duruyor mu? `docker compose down -v` ve
   `docker compose up -d --wait` sonrasında? (`docker compose logs keycloak | Select-String import` ile içe aktarma
   loglarına bakın.) Kalıcı bir değişiklik nereye yazılmalı?
9. **Token ömrü.** Token'daki `exp` ve `iat` farkı kaç saniye? Bu değeri realm dosyasında bulun. Kısa ömrün faydası ve
   maliyeti nedir? (İpucu: `refresh_token`.)

## Sonraki adım

`step-01.14`: JWT doğrulama: gateway ve her servis (ADR-0013). Servisler `issuer-uri` ile Keycloak'ı tanıyacak;
token'sız istek 401 dönecek.
