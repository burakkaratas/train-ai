# step-14.11: backoffice arayüzü

**Konu:** yöneticinin (ADMIN) ekranı: gelir, günlük mutabakat, bir etkinliği yayınlamak ya da iptal etmek, denetim
kaydı. Vaadin Flow; token tarayıcıda değil sunucudaki oturumda; veri yalnızca gateway üzerinden, kullanıcının
token'ıyla. ADMIN olmayan rol 403 alır.
**ADR:** [ADR-0089](../adr/0089-backoffice-vaadin.md). **Issue:** #34. **Önceki:** [step-14.10](step-14.10.md).
**Sonraki:** step-14.12.

## Bu adımda ne yaptık?

Önce tarama:

* **Var olan:**
  * Raporlar ve `asOf` (ADR-0078, ADR-0081), elle mutabakat (ADR-0087), denetim kaydı (ADR-0088).
  * Etkinliğin komutları ve `If-Match` (ADR-0028); yöneticinin sahiplik kuralından muaf olması (ADR-0014).
  * Platformun HTTP Interface istemcisi ve hata çevirisi (ADR-0041, ADR-0053).
  * Keycloak'un test kullanıcıları (`ada` yönetici).
  * Library chart (ADR-0050).

  Hepsi kullanıldı.
* **Eksik olan:**
  * Kullanıcı girişi: servisler yalnızca kaynak sunucuydu.
  * Kullanıcının token'ını taşıyan istemci.
  * Denetim kaydını okuyan API ve gateway'in yönetici yolu.
  * Arayüzün kendisi ve chart'ı (step-14.13'ten ertelenmişti).

```text
tarayıcı ──(oturum çerezi)──► backoffice-service (Vaadin, /backoffice)
   │                              │  token'lar HTTP oturumunda (BFF), yenileme sunucuda
   │ girişsiz: 302                │
   ▼                              │  @ClientRegistrationId("reservation-user"): kullanıcının access token'ı
Keycloak (PKCE)                   ▼
                              api-gateway ──► reporting   (gelir, mutabakat; asOf: "veri hh:mm:ss UTC itibarıyla")
                                          ──► inventory   (etkinlik, yayınla/iptal If-Match; "sahip servisten")
                                          ──► inventory   /api/v1/admin/inventory/** → /api/v1/admin/** (denetim kaydı)
```

* **Platform, giriş kipi** (`reservation.security.mode=login`):
  * Authorization Code ve PKCE.
  * Roller access token'dan.
  * Token'lar oturumda.
  * Kimlik token'ının `iss` denetimi.
  * Keycloak'ta da çıkış.
  * Log satırında kullanıcı.

  Kaynak sunucu zinciri bu kipte kurulmaz. Test yardımcısı: `BrowserSession` (Keycloak'un giriş formunu Java'dan
  doldurur).
* **Platform, denetim kaydının okuyucusu:** `GET /api/v1/admin/audit-events`, yalnızca ADMIN, en yenisi önce.
* **Gateway:** yönetici yolu `inventory-service-admin`.
* **backoffice-service:**
  * Görünümler: Gelir, Mutabakat, Etkinlik.
  * Adaptör `GatewayAdapter`; portlar `Reports`, `Events`, `AuditTimeline`.
  * Güvenlik zinciri: platformun girişi ve Vaadin'in kuralları, önce ADMIN kapısı.
  * Mimari kurallar: `READS_ONLY_THROUGH_THE_GATEWAY`, `VAADIN_STAYS_IN_THE_UI_ADAPTER`.
* **Build:** `reservation.vaadin` convention plugin'i: üretim kipi, hazır ön yüz paketi, Node yok; starter'ın bileşen
  kataloğu dışarıda, servis kullandığı sekiz bileşeni ekler.
* **Kurulum:**
  * Keycloak istemcisi `reservation-backoffice`.
  * compose (8087).
  * Helm chart: library chart'a `contextPath` ve `route.pathPrefix`.
  * Terraform Secret'ı.
  * CI matrisleri.
  * Smoke: girişsiz istek Keycloak'a varır, yönetici yolu denetim kaydını okur.

## Öğrenilecekler

### BFF: token neden sunucuda?

Tek sayfalık bir uygulama token'ı tarayıcıda tutar. Sayfaya sızan bir betik (XSS) onu okuyup başka yerde kullanabilir;
yenileme token'ı daha uzun yaşar. Backend for Frontend kalıbında token tarayıcıya hiç inmez:

* Spring Security'nin OAuth2 Client'ı kodu token'la değiştirir ve token'ları HTTP oturumunda tutar.
* Tarayıcıda yalnızca oturum çerezi (`HttpOnly`, `SameSite=Lax`) kalır.
* Arayüz bir API çağırırken istemci token'ı oturumdan alır, süresi dolmuşsa yeniler, isteğe koyar (token relay).

Vaadin zaten sunucuda çalıştığı için bu kalıp kendiliğinden oluşur.

### Roller neden access token'dan?

Keycloak rolleri hem kimlik token'ına hem access token'a koyabilir. Spring'in varsayılanı kimlik token'ındaki
yetkilerdir (`OIDC_USER`, `SCOPE_openid`); realm rolleri orada yoktur. Platform rolleri API'nin de okuduğu access
token'dan çıkarır (`KeycloakRealmRoleConverter`): arayüzün "yönetici" dediğiyle servisin dediği aynı olur. Kır ve gör 6
bunu kırar.

### Vaadin'in güvenliği ve HTTP katmanı

`VaadinSecurityConfigurer` çok şey kurar:

* Kendi isteklerini (UIDL, dosyalar) tanır.
* CSRF'i kendi belirteciyle yönetir.
* Girişten sonra kullanıcıyı kendi isteğine değil sayfaya döndürür.

Ama yetkiyi gezinmeye bırakır: kullanıcının açabileceğini düşündüğü rotaya HTTP katmanında izin verir. Yönetici olmayan
kullanıcı da sayfayı 200'le alır, red sonra gezinmede gelir. `AdminOnlyIT` bunu yakaladı. Kural Vaadin'inkilerden önce
yazıldı: her istek `ROLE_ADMIN` ister, ilk sayfa da açılmaz. Görünümlerin `@RolesAllowed`'ı ikinci kat.

### Okuma modeli mi, sahip mi?

Liste okuma modelinden gelir; okuma modeli olaylarla beslenir ve geride kalabilir. Ekran bunu saklamaz: yanıtın
`asOf`'u "Veri 09:12:03 UTC itibarıyla" olarak yazılır.

Komut ise sahibe gider (inventory). Komuttan sonra ekran okuma modelini değil sahibin yanıtını gösterir ("Sahip
servisten"). Yoksa yönetici "yayınla"ya bastıktan sonra bir dakika boyunca "taslak" görebilirdi: kendi yazdığını
okuyamamak (read-your-writes).

### HTTP Interface'te tarih

`@RequestParam LocalDate day`, Spring'in dönüştürme servisiyle metne çevrilir. Biçim belirtilmezse JVM'in yerel kısa
biçimi kullanılır (`12/23/26`), sunucu da onu anlamaz. `@DateTimeFormat(iso = DATE)` biçimi sözleşmeye yazar
(`2026-12-23`). Bunu `GatewayAdapterIT` yakaladı (kır ve gör 3).

### Tarayıcısız görünüm testi

Vaadin'in browserless test kütüphanesi (25.1'den beri ücretsiz):

* Bileşen ağacını sunucuda kurar. `navigate`, `find(Button.class).withId("load")`, `test(button).click()` ile Java'dan
  sürer.
* Tarayıcı, web sunucusu ve Keycloak yok; Spring bağlamı var, portlar Mockito.
* Oturum giriş sonrasıyla aynı biçimde kurulur: `@WithOidcAdmin`, `OAuth2AuthenticationToken` içinde OIDC kullanıcısı.
  `@WithMockUser`'ın `User`'ı üst çubuğun okuduğu `preferred_username`'i taşımaz.

## Kendin dene

```bash
# Sistem (imajlar: her serviste ./gradlew bootBuildImage, backoffice-service dahil)
docker compose -f infra/compose.yaml -f infra/compose.apps.yaml up -d --wait

# Tarayıcıda: http://localhost:8087/backoffice/  →  Keycloak'ta ada / test
#   Gelir: "Getir" → günler ve "Veri hh:mm:ss UTC itibarıyla"
#   Mutabakat: dünün farkları
#   Etkinlik: bir etkinliğin kimliği (GET /api/v1/events) → "Yayınla" ya da "İptal et" → "Sahip servisten" ve
#     denetim kaydında yeni satır
# Aynı adreste orhan / test: 403. "Çıkış" Keycloak'ın oturumunu da kapatır.

# Girişsiz: 302 giriş yoluna, oradan Keycloak'a (PKCE)
curl -s -o /dev/null -w '%{http_code} %{redirect_url}\n' localhost:8087/backoffice/

# Denetim kaydı gateway'in yönetici yolundan
ADA=$(curl -s localhost:8180/realms/reservation/protocol/openid-connect/token \
  -d grant_type=password -d client_id=reservation-dev-cli -d username=ada -d password=test | jq -r .access_token)
curl -s -H "Authorization: Bearer $ADA" \
  "localhost:8080/api/v1/admin/inventory/audit-events?targetType=event&targetId=$EVENT" | jq '.[] | {occurredAt, actorName, action, outcome}'

# Yerelde altyapıyla: docker compose -f infra/compose.yaml up -d; (cd backoffice-service && ./gradlew bootRun)

# Testler
(cd backoffice-service && ./gradlew test architectureTest integrationTest)
(cd platform-starter && ./gradlew integrationTest --tests '*LoginModeIT' test --tests '*ReadinessWarmupTest')
(cd inventory-service && ./gradlew integrationTest --tests '*AuditTrailIT')
(cd api-gateway && ./gradlew integrationTest --tests '*ProxyHeadersIT')
infra/helm/build-dependencies.sh && infra/k8s/check-charts.sh
```

## Kır ve gör

Her deney bir dosyayı değiştirdi, hedef testleri koştu, dosyayı geri aldı. Hepsi kırdı.

1. **Backoffice'e okuma modeline doğrudan bağlantı** (`GatewayAdapter`'a `DriverManager.getConnection("jdbc:clickhouse:...")`).
   backoffice `architectureTest` düştü: `READS_ONLY_THROUGH_THE_GATEWAY`, `java.sql.Connection` ve `DriverManager`.
2. **HTTP katmanındaki ADMIN kapısı kalktı** (yalnızca Vaadin'in kuralları ve `@RolesAllowed`). `AdminOnlyIT` 2 düştü:
   orhan ve ayse girişten sonra sayfayı 200'le aldı (red gezinmede, sayfa açıldıktan sonra gelirdi).
3. **Mutabakatın gününde `@DateTimeFormat(iso = DATE)` yok.** `GatewayAdapterIT` düştü: gün `12/23/26` gitti, gateway
   404.
4. **`NullNode` ayırt edilmedi** (`node == null`). `GatewayAdapterIT` düştü: reddedilen denemenin önce/sonrası boş yerine
   `"null"` metni.
5. **`If-Match` tırnaksız** (`3`, ETag değil). `GatewayAdapterIT` düştü: stub eşleşmedi, 404.
6. **Roller kimlik token'ından** (`KeycloakOidcUserService` access token yerine kimlik token'ını çözer). `LoginModeIT` 3
   düştü: kimlik token'ının kitlesi `reservation-api` değil, API'nin çözücüsü reddetti, giriş 500.
7. **Isınma bağlam yolunu bilmiyor.** `ReadinessWarmupTest` düştü: `/backoffice/actuator/health/readiness` yerine
   `/actuator/health/readiness`.
8. **Mimari kuraldan `$deserializeLambda$` istisnası kalktı.** backoffice `architectureTest` düştü: beş görünümün
   derleyicinin yazdığı yöntemi `IllegalArgumentException` atıyor.
9. **Denetim kaydını okuyan uçta `@PreAuthorize` yok.** inventory `AuditTrailIT` düştü: orhan zaman çizelgesini 200'le
   okudu.
10. **Çıkışta `id_token_hint` yok.** `LoginModeIT` düştü: Keycloak'ın çıkış adresinde ipucu yok (Keycloak onay sayfası
    gösterir, oturum kapanmaz).

Taban: değişikliksiz backoffice `test` 14/14, `architectureTest` 33/33, `integrationTest` 10/10; platform `LoginModeIT`
4/4, `ReadinessWarmupTest` 7/7; inventory `AuditTrailIT` 3/3. Sonuç 10/10.

Testler yazılırken dört şey de çıktı; dördü de düzeltildi:

* `AdminOnlyIT` HTTP kapısının eksikliğini (deney 2'nin ilk hâli).
* `GatewayAdapterIT` tarih biçimini ve `NullNode`'u (deney 3 ve 4).
* Mimari test `$deserializeLambda$`'ı (deney 8).
* Görünüm testi, `@WithMockUser`'ın OIDC kullanıcısı olmadığını: üst çubuk `OidcUser` ister, test `@WithOidcAdmin`'e
  geçti.

Bir şey de kilit dosyasında göründü. Vaadin'in starter'ı bütün bileşen kataloğunu getiriyordu: kırk modül,
`collaboration-engine` ve kullanmadığımız modüller. Katalog `reservation.vaadin`'de dışarıda bırakıldı; servis kullandığı
sekiz bileşeni ekler. Vaadin modülleri 64'ten 31'e indi. Tarayıcısız testin taban sınıfı bütün ücretsiz bileşenlerin
sınıflarını imzasında taşır; onlar yalnızca test sınıf yolunda. Hazır paketin bu alt kümeyle de yettiğini
`theAdminGetsTheUisBundleFromTheJar` sınar: sayfanın yüklediği modül jar'dan 200 döner.
