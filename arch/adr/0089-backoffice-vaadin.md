---
status: "accepted"
date: 2026-12-24
decision-makers: [proje ekibi]
---

# Backoffice: Vaadin Flow (sunucu tarafı), token sunucudaki oturumda (BFF), yalnızca ADMIN; listeler okuma modelinden, komut ve sonraki ekran sahip servisten, hepsi gateway üzerinden; doğrudan veri erişimini ArchUnit yasaklar

## Bağlam ve Problem

Yöneticinin (ADMIN) bugün elinde yalnızca API var: gelir raporu, günlük mutabakat, bir etkinliği yayınlamak ya da iptal
etmek, denetim kaydını okumak (ADR-0081, ADR-0087, ADR-0088) için curl ve token. step-14'ün planı (ADR-0078) bunlar için
bir backoffice arayüzü öngörüyor. Sağlayıcının ekranları React'e ayrıldı (step-17, #72): bu arayüz yalnızca yönetici
için. ADMIN olmayan rol 403 alır.

Beş soru var:

1. Arayüz hangi teknolojiyle yazılır?
2. Token tarayıcıda mı, sunucuda mı durur?
3. Veri nereden okunur ve tazeliği nasıl söylenir?
4. Komuttan sonra ekran neyi gösterir?
5. Arayüzün veritabanına ya da okuma modeline doğrudan bağlanması nasıl engellenir?

## Karar Etkenleri

* Token tarayıcıya inmez: XSS token çalamaz, yenileme sunucuda.
* Yetki tek yerde: rol API'de (`@PreAuthorize`) zaten denetleniyor, arayüz kendi yetki modelini kurmaz. Arayüzün kendi
  kapısı ikinci kat.
* CQRS'e uyum (ADR-0078):
  * Listeler okuma modelinden gelir ve "veri hh:mm:ss UTC itibarıyla" der (`asOf`).
  * Komut sahip servise gider.
  * Komuttan sonraki ekran sahibin yanıtını gösterir (read-your-writes). 60 saniye geride kalabilen okuma modelini
    göstermez.
* Tek giriş kapısı: arayüz de gateway'den geçer. İstek sınırı, devre kesici ve erişim logu oradadır (ADR-0077).
* Projenin dili Java: yönetici ekranı için ayrı bir ön yüz yığını (Node, npm, TypeScript) ve onun bağımlılık ve güvenlik
  bakımı istenmez.
* Spring Boot 4.2 ve Java 25 ile resmen uyumlu bir sürüm.
* Test: görünüm tarayıcısız, hızlı test edilir; giriş gerçek Keycloak'la.

## Değerlendirilen Seçenekler

Teknoloji:

* Vaadin Flow 25.4: sunucu tarafı Java bileşenleri, Spring Boot eklentisi (seçilen)
* React-admin ya da Refine ve token handler (ayrı BFF): müşteri ve sağlayıcı uygulamasıyla aynı yığın
* Hilla (Vaadin'in React + Java uç noktaları)

Token: sunucudaki HTTP oturumu, Spring Security OAuth2 Client (seçilen); tarayıcıda (SPA, PKCE).

Okuma: gateway üzerinden servislerin API'si (seçilen); okuma modeline doğrudan bağlantı (ClickHouse JDBC).

Soru kullanıcıya sorulmadı, önerilen seçildi (2026-12-24).

## Karar

### Uygulama

* **Yeni servis** `backoffice-service`:
  * Port 8087, bağlam yolu `/backoffice`.
  * Veritabanı, Redis ve Kafka yok.
  * Paketler hexagonal (ADR-0010):
    * `application`: görünümün kayıtları (`Revenue`, `Reconciliation`, `EventDetail`, `AuditEntry`).
    * `application/port/out`: `Reports`, `Events`, `AuditTimeline`.
    * `adapter/out/gateway`: HTTP Interface (`GatewayClient`) ve adaptör.
    * `adapter/in/ui`: Vaadin görünümleri.
* **Vaadin Flow 25.4.1** (`com.vaadin:vaadin-bom`, Spring Boot 4.2'yi resmen destekleyen ilk seri). Convention plugin
  `reservation.vaadin`:
  * Üretim kipi (`productionMode = true`).
  * Hazır ön yüz paketi kullanılır: yalnızca Vaadin'in kendi bileşenleri var, özel tema ya da npm paketi yok. Bu yüzden
    build ne Node çalıştırır ne npm indirir.
  * `vaadin-dev` çalışma zamanında yok.
  * Starter'ın bileşen kataloğu (`vaadin-core-components`: kırk modül ve `collaboration-engine`) dışarıda. Servis
    kullandığı bileşenleri ekler (katalogda `backoffice-vaadin-components`): AppLayout, SideNav, Button, Grid,
    TextField, DatePicker, düzenler, Notification. Vaadin modülleri 64'ten 31'e indi.
  * Tarayıcısız testin taban sınıfı bütün ücretsiz bileşenlerin sınıflarını imzasında taşır. Onlar yalnızca test sınıf
    yolunda.
  * Üretilen `src/main/bundles/` ve `src/main/frontend/generated/` git'e girmez.
* **Görünümler** (`MainLayout` içinde, Türkçe):
  * **Gelir** (`/`, gün aralığı): reporting'in `revenue` raporu.
  * **Mutabakat** (`/reconciliation`, gün): reporting'in elle mutabakatı (ADR-0087), kaynak başına fark.
  * **Etkinlik** (`/events`): kimlikle sahipten okunur; yayınla ve iptal; denetim kaydı (ADR-0088).
  * Hepsi `@RolesAllowed(ADMIN)`.

### Giriş ve token (BFF)

* **Platformda giriş kipi** (`reservation.security.mode=login`). Kaynak sunucu zinciri bu kipte kurulmaz. Otomatik
  yapılandırma (`ReservationLoginAutoConfiguration`) şunları verir:
  * Kayıt `reservation-user`: Authorization Code ve PKCE S256. Spring Security 7 PKCE'yi gizli istemciye de gönderir.
  * Keycloak adresleri:
    * Tarayıcının gittiği `authorization-uri`, `issuer-uri`'den.
    * `token-uri` ve `jwk-set-uri`, realm'in cluster içi adresinden (ADR-0050).
    * `issuer-uri` kayda yazılmaz: açılışta Keycloak'a gitmesin.
  * Kimlik token'ının `iss` denetimi (`JwtIssuerValidator`).
  * Roller access token'dan (`KeycloakRealmRoleConverter`), kimlik token'ından değil. API'nin gördüğü rolle arayüzün
    gördüğü aynı.
  * Token'lar HTTP oturumunda (`HttpSessionOAuth2AuthorizedClientRepository`). Yenileme `refresh_token`'la, sunucuda.
  * Çıkışta Keycloak oturumu da kapanır (RP-initiated logout, `id_token_hint`).
  * Log satırına kullanıcı (`user.id`, `UserLogContextFilter` artık `OAuth2AuthenticationToken`'ı da tanır).
* **Token relay:** `GatewayClient`'ın arayüzlerinde `@ClientRegistrationId("reservation-user")`. Spring'in HTTP servis
  istemcisi isteğe oturumdaki kullanıcının access token'ını koyar. Gateway ve servis onu doğrular (ADR-0013).
  Backoffice'in servis hesabı yok.
* **Keycloak istemcisi** `reservation-backoffice`:
  * Gizli istemci, yalnızca standard flow, PKCE S256.
  * Dönüş adresleri: compose ve `bootRun` için `localhost:8087`, kind için Envoy'un `localhost:8080`'i.
  * Audience mapper: `reservation-api`.
  * Gizli anahtar yerelde istemcinin adı. Test ve prod'da Secret'tan
    (`spring.security.oauth2.client.registration.reservation-user.client-secret`, ADR-0045).
* **Yalnızca ADMIN, iki kat:**
  * HTTP katmanı: platformun açık yolları (sağlık, hata) dışında her istek `ROLE_ADMIN` ister. Vaadin'in kendi
    istekleri ve dosyaları da bu kurala girer.
  * Kural Vaadin'in kurallarından (`VaadinSecurityConfigurer`) önce yazılır. Vaadin, kullanıcının açabileceğini
    düşündüğü rotaya ve kendi isteklerine HTTP katmanında izin verir, denetimi gezinmeye bırakır. Sayfa 200 döner, red
    sonradan gelirdi. Bu, testte yakalandı.
  * İkinci kat: görünümlerin `@RolesAllowed`'ı, Vaadin'in gezinme denetimi.
  * CSRF'i Vaadin kendi belirteciyle yönetir.

### Veri

* **Okuma:**
  * Gelir ve mutabakat gateway'den reporting'e gider. Yanıtın `asOf`'u ekranda "Veri hh:mm:ss UTC itibarıyla" olarak
    görünür (ADR-0078).
  * `asOf` yoksa "Okuma modeli henüz yenilenmedi" yazar.
* **Komut ve sonraki ekran:**
  * Yayınla ve iptal, gateway'den inventory'ye gider. `If-Match`, ekranda gösterilen sürümle gönderilir (ADR-0028).
  * Ekran sahibin yanıtını gösterir: "Sahip servisten, hh:mm:ss UTC". Ardından denetim kaydı yeniden okunur.
  * Başkası bu arada değiştirdiyse 409 `PLT-BUS-0003` bildirim olarak görünür.
* **Denetim kaydını okuyan API** (platform, ADR-0088'in kapsam dışında bıraktığı):
  * Uç: `GET /api/v1/admin/audit-events?targetType=&targetId=`, yalnızca ADMIN.
  * En yenisi önce, en çok 100 satır.
  * Önce/sonra JSON olarak döner.
  * Veritabanı olan her serviste açılır.
* **Gateway'in yönetici yolu:** `/api/v1/admin/inventory/**`, inventory'nin `/api/v1/admin/**`'una gider. Servisin
  yönetici API'si yolda servisin adıyla ayrılır.
* **Hata:** sahibin hata modeli (ADR-0016) bildirimde "kod: açıklama" olarak görünür. Ulaşılamama ve açık devre için
  "servise ulaşılamadı, biraz sonra yeniden deneyin" yazar. Arayüz çökmez (oturumun `ErrorHandler`'ı).
* **Doğrudan erişim yok:** `READS_ONLY_THROUGH_THE_GATEWAY` (backoffice'in mimari testi). Şunlara bağımlılık build'i
  kırar:
  * ClickHouse istemcisi.
  * Platformun ClickHouse ve kalıcılık paketleri.
  * `java.sql`, `javax.sql`, Spring JDBC, Redis, Kafka.

  `VAADIN_STAYS_IN_THE_UI_ADAPTER`: Vaadin yalnızca `adapter.in.ui`'da.

### Platformda bulunanlar

* `ONLY_RESERVATION_EXCEPTIONS_ARE_THROWN` derleyicinin `$deserializeLambda$` yöntemini de yakaladı. Vaadin dinleyicileri
  serileştirilebilir lambda; derleyici tanımadığı lambda için `IllegalArgumentException` yazar. `MatchException` gibi
  kural dışı.
* Hazırlık ısınması (ADR-0051):
  * Giriş kipinde servis token'ı istemez. Oradaki yönetici kullanıcının isteğine bağlı; ısınmanın iş parçasında istek
    yok ve sorulsa hata atardı.
  * Kendi sağlık ucunu bağlam yolunun altında çağırır. Actuator ayrı porttaysa o portun yolunu kullanır.
* HTTP Interface'in `LocalDate` sorgu parametresi `@DateTimeFormat(iso = DATE)` ister. Yoksa JVM'in yerel kısa biçimiyle
  (`12/23/26`) gider ve gateway 404 döner.
* Jackson'da JSON `null` bir `JsonNode` alanına `NullNode` olarak gelir. Ekranda "null" metni değil, boş hücre olur.

### Kurulum

* **compose** (`compose.apps.yaml`): 8087 dışarıya açık (tarayıcı açar). Gateway `http://api-gateway:8080`. Sağlık
  ucu `/backoffice/actuator/health`.
* **Helm** (`backoffice-service/helm`, umbrella'da; step-14.13'ten ertelenen chart):
  * Library chart'a iki seçimli değer eklendi:
    * `contextPath`: probe yollarının öneki.
    * `route.pathPrefix`: rotanın kuralı yalnızca o önekle eşleşir.
  * Backoffice Envoy'un `api` dinleyicisinde `/backoffice` önekiyle çalışır. Gateway API en uzun öneki seçer; gerisi
    gateway servisine gider.
  * Tek kopya. Secret `backoffice-service-secrets` (Terraform).
* **CI:** build, imaj, Trivy ve kind matrislerinde. Smoke, compose'da ve kind'da iki denetim yapar:
  * Girişsiz istek önce kendi giriş yoluna, oradan Keycloak'ın giriş sayfasına varır (PKCE, `reservation-backoffice`).
  * Gateway'in yönetici yolundan denetim kaydı okunur.

  Metrik gönderen servis sayısı sekiz.

### Sonuçlar

* İyi, çünkü token tarayıcıya inmiyor. Oturum çerezi `HttpOnly` ve `SameSite=Lax`, yenileme sunucuda.
* İyi, çünkü yetki API'de kalıyor. Arayüz yalnızca ADMIN'i içeri alıyor; komutun yetkisi sahibin `@PreAuthorize`'ında ve
  domain kuralında (ADR-0014: yönetici sahiplik kuralından muaf).
* İyi, çünkü okuma ve yazma CQRS'in iki yüzünü açıkça gösteriyor. Liste "itibarıyla", komut sonrası "sahip servisten".
* İyi, çünkü yığın Java: görünüm testleri JUnit'le, tarayıcısız; Node ve npm yok.
* Kötü, çünkü Vaadin'in arayüz durumu ve token'lar sunucu oturumunda. İkinci kopya yapışkan oturum ister: Gateway API'de
  session persistence, kind'daki Envoy Gateway'de `BackendTrafficPolicy`. Şimdilik tek kopya; kopya yeniden açılınca
  yönetici yeniden giriş yapar.
* Kötü, çünkü yalnızca üretim kipi var: yerelde sıcak yeniden yükleme (Vaadin'in dev sunucusu) yok. Görünüm değişince
  `bootRun` yeniden başlar.
* Kötü, çünkü gateway'le sözleşme WireMock'la (`GatewayAdapterIT`), sözleşme testiyle (ADR-0048) değil. Gerçek uçlar
  smoke'ta.
* Kötü, çünkü arayüz yalnızca Türkçe. Hata kodu yanında, açıklama sahibin dilinden (ADR-0017).
* Kapsam dışı:
  * Denetim kaydına gerekçe alanı ("neden", ADR-0088). Yayınlama ve iptal sahibin API'si; gövdeye alan eklemek sahibin
    sözleşmesini değiştirir. Bir yönetici komutu gerekçe istediğinde.
  * Diğer servislerin yönetici yolu (`/api/v1/admin/booking/**`, ...): ekranı geldiğinde.

### AWS'de

* Backoffice ECS ya da EKS'te. Tek kopya yerine ALB'nin yapışkan oturumu (`stickiness`, uygulama çerezi). Ya da oturum
  ElastiCache'te (Spring Session); o zaman yapışkan oturum gerekmez.
* Giriş Cognito'ya ya da yine Keycloak'a. `issuer-uri` ve Secrets Manager'daki gizli anahtar dışında değişen yok.
* Yalnızca yöneticinin ağından: ALB'nin dinleyici kuralı ya da WAF IP kümesi.

### Doğrulama

* backoffice:
  * `BackofficeViewsTest` 7/7, tarayıcısız (`SpringBrowserlessTest`, Vaadin 25.1'den beri ücretsiz):
    * Gelirin satırları ve "itibarıyla"; `asOf`'suz okuma modeli.
    * Mutabakatın farkları.
    * Yayınlamanın gösterilen sürümle gitmesi ve sahibin yanıtı.
    * İptal edilmiş etkinlikte komut yok.
    * Geçersiz kimlik.
    * Üst çubukta kullanıcı.
    * Oturum, giriş sonrasıyla aynı biçimde kurulur (`@WithOidcAdmin`: `OAuth2AuthenticationToken`, OIDC kullanıcısı).
  * `GatewayAdapterIT` 5/5 (WireMock): token, ISO tarih, `If-Match`, zaman çizelgesi, 409.
  * `AdminOnlyIT` 5/5, gerçek Keycloak:
    * Girişsiz istek giriş yoluna.
    * ada 200 alır, sayfanın JavaScript modülü de jar'dan 200 döner (hazır paket bileşen alt kümesiyle de yetiyor).
    * orhan ve ayse girişten sonra 403.
  * `ApiErrorHandlerTest` 4/4, `EventDetailTest` 3/3, mimari test 33/33. PIT %100 (4/4).
* platform:
  * `LoginModeIT` 4/4, gerçek Keycloak:
    * Girişsiz istek PKCE'yle Keycloak'a gider.
    * Kullanıcının token'ı aşağıya taşınır (`azp` `reservation-backoffice`, `aud` `reservation-api`).
    * Roller access token'dan.
    * Çıkış Keycloak'ın oturumunu da kapatır.
  * `ReadinessWarmupTest` 7/7.
* inventory `AuditTrailIT` 3/3: ada zaman çizelgesini en yenisi önce okur (önce/sonrayla); orhan 403; eksik parametre
  400.
* gateway `ProxyHeadersIT` 6/6: yönetici yolu inventory'nin yönetici API'sine, token'la.
* `check-charts.sh` (kubeconform 146 kaynak), `terraform test` 8/8.
* Kır ve gör 10/10 ([step-14.11](../steps/step-14.11.md)).
* Gatling yok: müşterinin sıcak yolunda değişiklik yok.

## Seçeneklerin Artı ve Eksileri

### Vaadin Flow (seçilen)

* İyi, çünkü arayüz Java'da, sunucuda. Token, durum ve yetki sunucuda; tarayıcıya yalnızca bileşenlerin görüntüsü iner.
* İyi, çünkü Spring Security ile tümleşik (`VaadinSecurityConfigurer`, `@RolesAllowed`). Tarayıcısız test kütüphanesi
  25.1'den beri ücretsiz.
* İyi, çünkü build'e Node ve npm girmiyor (hazır paket).
* Kötü, çünkü bağlantı başına sunucu belleği ve yapışkan oturum gerekiyor; çok kullanıcılı bir ön yüz için uygun değil.
  Yönetici sayısı küçük.
* Kötü, çünkü projenin React'iyle (step-17) iki ayrı ön yüz yığını var.

### React-admin ya da Refine ve token handler

* İyi, çünkü müşteri ve sağlayıcı uygulamasıyla aynı yığın (step-17), bileşen ve tasarım paylaşılır.
* İyi, çünkü sunucu durumsuz: kopya sayısı serbest.
* Kötü, çünkü token'ı tarayıcıdan uzak tutmak ayrı bir token handler (BFF proxy) ister: ikinci bir servis.
* Kötü, çünkü Node yığını, npm bağımlılıkları ve onların güvenlik taraması yönetici ekranı için de bakım ister.

### Hilla

* İyi, çünkü React görünümleri ve Java uç noktaları aynı uygulamada; tipler uç noktalardan üretilir.
* Kötü, çünkü build Node ve npm ister (Vite). React yazılacaksa step-17'nin yığını daha doğal.

### Tarayıcıda token (SPA, PKCE)

* İyi, çünkü sunucu durumsuz.
* Kötü, çünkü XSS'te token çalınır; yenileme token'ı tarayıcıda durur (OAuth 2.0 for Browser-Based Apps, BFF önerisi).

### Okuma modeline doğrudan bağlantı

* İyi, çünkü istediği sorguyu yazar, gateway'in istek sınırına girmez.
* Kötü, çünkü raporun tek sahibi reporting (ADR-0078). Satır politikası (ADR-0084), önbellek (ADR-0085) ve `asOf` atlanır.
  ArchUnit engeller.

## Ek Bilgiler

* [Vaadin 25.4 sürüm notları](https://github.com/vaadin/platform/releases),
  [Vaadin: Spring Security ile güvenlik](https://vaadin.com/docs/latest/flow/security/enabling-security),
  [Vaadin: Browserless testing](https://vaadin.com/docs/latest/flow/testing/browserless),
  [Spring Security: OAuth2 Login](https://docs.spring.io/spring-security/reference/servlet/oauth2/login/index.html),
  [Spring Security: HTTP Interface ve OAuth2 (`@ClientRegistrationId`)](https://docs.spring.io/spring-security/reference/servlet/oauth2/client/authorized-clients.html),
  [OAuth 2.0 for Browser-Based Applications (BFF)](https://datatracker.ietf.org/doc/draft-ietf-oauth-browser-based-apps/),
  [OpenID Connect RP-Initiated Logout](https://openid.net/specs/openid-connect-rpinitiated-1_0.html),
  [Gateway API: HTTPRoute eşleşme önceliği](https://gateway-api.sigs.k8s.io/reference/spec/#httprouterule)
* Araştırma: [Backoffice ve rapor için analitik veritabanı](../research/backoffice-ve-rapor-analitik-veritabani.md)
* İlgili: ADR-0010 (paketler), ADR-0012 (Keycloak), ADR-0013 (JWT ve gateway), ADR-0014 (rol ve sahiplik), ADR-0028
  (sürüm ve `If-Match`), ADR-0045 (sırlar), ADR-0050 (chart), ADR-0051 (ısınma), ADR-0077 (gateway), ADR-0078 (okuma
  modeli), ADR-0086 (raporlama Kubernetes'te), ADR-0087 (mutabakat), ADR-0088 (denetim kaydı)
