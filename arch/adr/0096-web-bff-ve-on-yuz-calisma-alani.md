---
status: "accepted"
date: 2026-12-26
decision-makers: [proje ekibi]
---

# `web-bff` ve ön yüz çalışma alanı: pnpm Gradle'dan `Exec` ile koşar (Node eklentisi yok), Node 26, Redis ad alanı `web_bff`, giriş noktası açıkça iki parçalı, çerezler gateway'e geçmez, 401'de sayfa yenilenir

## Bağlam ve Problem

ADR-0095 web ön yüzünün yığınını ve BFF desenini kararlaştırdı; bu adım (step-17.2, #69) iskeleti kurar: `web/` pnpm
workspace'i (iki uygulama, üç paket, Playwright), `web-bff` servisi (platformun giriş kipi, Spring Session Redis,
`TokenRelay`, CSRF, `/api/me`, çıkış, statik sunum), Keycloak istemcisi, Gradle içinden Node derlemesi, CI işleri,
compose, Helm, kind rotası, tip üretimi ve sapma denetimi. Kurarken ADR-0095'in birkaç satırı pratikte başka türlü
çıktı ya da açık kalmıştı:

* Gradle'ın Node eklentisi (`com.github.node-gradle.node`) seçilmişti; son sürümü 7.1.0 (2024-09-27), configuration
  cache ve Corepack/Gradle 9 sorunları açık ([#350](https://github.com/node-gradle/gradle-node-plugin/issues/350),
  [#351](https://github.com/node-gradle/gradle-node-plugin/issues/351)).
* Node 24 LTS yazılmıştı; Ekim 2026'dan beri Node 26 "Active LTS", yerelde 26.15.0.
* Redis ad alanı `web-bff:session` yazılmıştı; platformun ad alanı kuralı `[a-z][a-z0-9_]{0,62}` (ACL kullanıcısı aynı
  ad), tire yok.
* 401'de SPA'nın `?continue=<yol>` ile girişe gitmesi yazılmıştı; Spring Security'nin saved request'i zaten aynı işi yapar.
* Gateway Server WebMVC `TokenRelay` ile isteği aynen geçirir: tarayıcının çerezleri de (oturum, Keycloak) gateway'e
  gider; ADR-0095 bunu söylememişti.
* Boot 4 ve Spring Security 7'de taşınan API'ler: Spring Session özellikleri `spring.session.data.redis.*`,
  `AntPathRequestMatcher` kalktı, `DelegatingAuthenticationEntryPoint`'in kurucusu kullanımdan kalktı.
* Tedarik zinciri: pnpm 12 paket betiklerini ve "skills" kurulumunu onaysız koşturmaz; Dependabot'un 3 günlük bekleme
  süresi pnpm tarafında da gerekir.
* `openapi-typescript` 7, TypeScript 5'in derleyici API'sini ister; TypeScript 7 (Go'ya taşınan derleyici) bunu vermez.

## Karar Etkenleri

* ADR-0095'in kararları bağlayıcı: token tarayıcıya inmez, oturum Redis'te, CSRF SPA deseni, aynı köken, gateway değişmez.
* Var olanı kullan (ADR-0000): platformun giriş kipi, Redis ACL düzeni (ADR-0029), Helm kütüphane chart'ı (ADR-0046),
  CI işleri, Keycloak realm dosyası, `BrowserSession` test aracı (ADR-0089).
* Tek komut: `./gradlew build` web'i de derlesin; CI ve imaj aynı yoldan.
* Bakımı yapılan araçlar: terk edilmiş eklenti yerine Gradle'ın kendi `Exec`'i.
* Öğrenme: kır ve gör deneyleri gerçekten koşulur, bulgular ADR'ye yazılır.

## Değerlendirilen Seçenekler

Node derlemesi Gradle'da: **düz `Exec` görevleri, pnpm PATH'ten** (seçildi); `com.github.node-gradle.node` eklentisi
(Node indirir, Corepack çağırır); web'i Gradle dışında ayrı CI işiyle derleyip imaja kopyalamak.

Node sürümü: **26 LTS** (seçildi); 24 LTS (ADR-0095'teki).

Redis ad alanı: **`web_bff`** (alt çizgi; Spring Session anahtarları `web_bff:session:*`; seçildi); `web-bff` için
platform kuralını gevşetmek; `webbff`.

401 sonrası giriş: **SPA sayfayı yeniler, web-bff saved request ile aynı yola döndürür** (yalnızca sayfa istekleri
saklanır; seçildi); `?continue=` parametresi; SPA'nın `/oauth2/authorization/...`'a kendisi gitmesi.

Kimliksiz istekte giriş noktası: **açık `DelegatingAuthenticationEntryPoint.builder()`** (`/api/**` → sorun gövdesi 401,
kalanı → Keycloak; seçildi); `defaultAuthenticationEntryPointFor` eşlemeleri; yalnızca `HttpStatusEntryPoint`.

Rol kapısı: **web-bff'te yalnızca `authenticated()`**, sağlayıcı paneli rolü yoksa kendi 403 ekranını gösterir, asıl
koruma servislerde (seçildi); `/provider/**` için `hasRole('PROVIDER')` web-bff'te (ikinci bir yetki noktası).

Çıkış: **gizli `_csrf` alanlı HTML form POST'u** (seçildi); `fetch` ile POST (Keycloak'a çapraz kökenli yönlendirmeyi
izleyemez).

Üretici için TypeScript: **`web/packages/api-client`'ta TypeScript 5 devDependency, tip denetimi kökteki TypeScript
7 ile** (seçildi); pnpm `overrides` (işe yaramadı: üretici kendi paketinin `node_modules`'ünden okur); tüm workspace
TypeScript 5.

## Karar

### Çalışma alanı ve derleme

* `web/` pnpm workspace: `apps/customer`, `apps/provider`, `packages/ui`, `packages/api-client`, `packages/i18n`, `e2e`
  (Playwright). `packageManager: pnpm@12.31.0` (pnpm kendini bu sürüme çevirir), `engines.node >= 26`,
  `.node-version` 26.15.0, `engine-strict`.
* Tedarik zinciri `pnpm-workspace.yaml`'da: `minimumReleaseAge: 4320` (3 gün; Dependabot `cooldown` ile aynı),
  `strictDepBuilds: true`, `permissions` ile paket başına izin (`msw` postinstall kapalı, `@tanstack/react-router`
  skills kapalı). Sapma Dependabot `npm` ekosistemiyle (`/web`, haftalık, bekleme 3/7 gün).
* Gradle: `web-bff/build.gradle.kts`'te `webInstall` (`pnpm install --frozen-lockfile`) ve `webBuild` (`pnpm run build`)
  `Exec` görevleri; girdiler lock, workspace dosyası, `package.json`'lar ve `node_modules`/`dist` dışı kaynaklar;
  çıktılar `apps/*/dist`. `processResources` `webBuild`'e bağlı: `customer/dist` → `static/`, `provider/dist` →
  `static/provider/`. Windows'ta `pnpm.cmd`. CI `gradle-build.yml` `node: true` girdisiyle `pnpm/action-setup` ve
  `actions/setup-node` (pnpm önbelleği) kurar; imaj işi de aynı adımları alır.
* TypeScript 7 (`~7.1.2`) kökte ve uygulamalarda; `packages/api-client` üretici için TypeScript 5 (`^5.9.0`) taşır ve
  tip denetimini kökteki `tsc` ile yapar (`pnpm --workspace-root exec tsc -p ...`).
* Biome 2: `css.parser.tailwindDirectives` açık (Tailwind `@theme`, `@apply`), `biome ci` lint + biçim; üretilen tipler
  denetim dışı. CI `web` işi: install, `generate` + `git diff --exit-code` (sapma), lint, typecheck, test, build.

### `web-bff`

* Spring Boot servisi (8088), `reservation.security.mode=login`, `reservation.redis.namespace=web_bff`. Bağımlılıklar:
  Spring Cloud Gateway Server WebMVC, **`spring-boot-starter-session-data-redis`** (Boot 4'te otomatik yapılandırma bu
  başlangıç paketinde; yalnız `spring-session-data-redis` oturumu açmaz, `JSESSIONID` kalır).
* Spring Session: `spring.session.data.redis.namespace=web_bff:session`, `flush-mode=on_save`, varsayılan depo
  (`RedisSessionRepository`; keyspace bildirimi istemez, `CONFIG` yetkisi gerekmez), 30 dk. Anahtarlar
  `web_bff:session:sessions:<id>`, ACL kullanıcısı `web_bff` yalnızca `web_bff:*`'ı görür (`infra/redis/start.sh`).
* Güvenlik zinciri (`WebSecurityConfiguration`): platformun `ReservationLoginSecurity.apply(http)` + `anyRequest()
  .authenticated()`; giriş noktası açıkça `DelegatingAuthenticationEntryPoint.builder().addEntryPointFor(problem,
  /api/**).defaultEntryPoint(LoginUrlAuthenticationEntryPoint)`; saved request yalnızca `/api` dışı istekler için
  (`HttpSessionRequestCache` + `NegatedRequestMatcher`); CSRF `CookieCsrfTokenRepository.withHttpOnlyFalse()` +
  `CsrfTokenRequestAttributeHandler`, `CsrfCookieFilter` belirteci her istekte çözer (çerez yazılsın).
  `PathPatternRequestMatcher` (Security 7'de `AntPathRequestMatcher` yok).
* Rota: `/api/v1/**` → `${services.api-gateway.url}` filtreler `TokenRelay=` ve **`RemoveRequestHeader=Cookie`**:
  gateway yalnızca `Authorization: Bearer` görür, tarayıcının oturum ve Keycloak çerezleri web-bff'te kalır.
* `GET /api/me`: ad (`name`, yoksa `preferred_username`, yoksa özne), roller `RoleHierarchy` ile açılmış ve alfabetik
  (`["CUSTOMER","PROVIDER"]`), `locale`. Yalnızca `isAuthenticated()`.
* Statik sunum: `/assets/**`, `/provider/assets/**` 365 gün `immutable`; `/**` `no-cache` + `SpaFallbackResolver`:
  dosya varsa dosya, `api/...` ve uzantılı yollar 404, `provider/...` → `provider/index.html`, kalanı `index.html`.
* Çıkış: `POST /logout` CSRF'li (`_csrf` form alanı); platformun `KeycloakLogoutSuccessHandler`'ı Keycloak oturumunu da
  kapatır. SPA'da `LogoutForm` gizli alanı `XSRF-TOKEN` çerezinden doldurur.
* Keycloak istemcisi `reservation-web-bff`: gizli (yerelde anahtar istemcinin adı), standard flow, PKCE S256, audience
  `reservation-api`, dönüş adresleri `localhost:8088` ve `localhost:8080`, çıkış dönüşü `/`. Açıklama 255 karakterin
  altında (Keycloak'ın `DESCRIPTION` sütunu).
* Sağlık: `/actuator/health` `UP`; bileşen ayrıntısı dışa kapalı, Redis'teki oturum testte doğrudan Redis'ten okunur.

### Ön yüz

* `packages/api-client`: `createClients({baseUrl, onUnauthorized, cookies, fetch})` servis başına `openapi-fetch`
  istemcisi (`bff`, `inventory`, `booking`, `reporting`); ara katmanlar CSRF (`XSRF-TOKEN` → `X-XSRF-TOKEN`, yalnızca
  yazan istek) ve 401 (`onUnauthorized`). `browserClients()` tarayıcıda: aynı köken, 401'de `location.reload()`,
  `fetch` her çağrıda `globalThis`'ten (istemci yaratılırken saklanırsa msw yamalayamaz). `toProblem`, `pollUntil`
  (202 + sorgu; step-17.4'te kullanılır). Tipler `src/generated/{web-bff,inventory,booking,reporting}.ts` commit'li.
* `packages/i18n`: `tr.json`, `en.json`, `resolveLocale` (kullanıcının `locale`'i, tarayıcı, `tr`), aynı anahtar ve
  yer tutucu testi. `packages/ui`: Tailwind 4 tema, `Button`, `Card`, `AppShell`, `LogoutForm`, `LanguageSwitch`.
* Uygulamalar: `/api/me` önce yüklenir (TanStack Query, `retry: false`), dil ondan; TanStack Router kodla
  (`basepath: import.meta.env.BASE_URL`); sağlayıcı paneli rol yoksa 403 ekranı ve müşteri uygulamasına bağlantı.
  Vite dev sunucusu `/api`, `/oauth2`, `/login`, `/logout`'u 8088'e geçirir.
* Testler: Vitest + Testing Library + msw (dil, roller, 403 ekranı, sunucu hatası), api-client (CSRF başlığı yalnızca
  POST'ta, 401 geri çağrısı, ProblemDetail), i18n katalog testi; Playwright (`web/e2e`): token çerezi yok, `SESSION`
  `HttpOnly`, `document.cookie`'de yalnızca `XSRF-TOKEN`, başlıksız POST 403, giriş ve çıkış, sağlayıcı kapısı, axe.

### Dağıtım

* compose: `web-bff` 8088 (`WEB_BFF_CLIENT_SECRET`, `WEB_BFF_REDIS_PASSWORD`), Redis'e `web_bff` kullanıcısı; smoke
  betiği web-bff'in yönlendirme, 401 ve çerez davranışını denetler; metrik servisi sayısı 9.
* Helm: `web-bff/helm` (kütüphane chart; `route.pathPrefix: /`, kopya test 1 / prod 2, veritabanı yok, Redis var);
  kütüphane şablonuna `route.pathPrefixes` listesi eklendi, api-gateway rotası `/api`, `/v3/api-docs`, `/swagger-ui`
  önekleriyle açık (iki `/` rotası belirsiz olurdu; Gateway API'de en uzun önek kazanır). Terraform `web-bff-secrets`
  (istemci anahtarı, Redis parolası), imaj listesi, plan testi 14 Secret.
* CI: build ve imaj matrislerine `web-bff` (Node kurulumlu), yeni `web` işi, `e2e` işinde Java testlerinden sonra
  Playwright (chromium) ve raporu artefakt; kind smoke `WEB_URL` 8080.

### Sonuçlar

* İyi, çünkü ADR-0095'in doğrulanacakları kodda doğrulandı: token tarayıcıda yok, CSRF, 401 → giriş, oturum Redis'te,
  çıkış Keycloak'ı da kapatıyor (entegrasyon testi), Playwright CI'da.
* İyi, çünkü Gradle `Exec` ile tek komut korunur, eklenti bağımlılığı yok; pnpm sürümü `packageManager`'dan.
* İyi, çünkü Redis anahtarları ve ACL kullanıcısı aynı ad kuralında; başka servisin anahtarı okunamaz (NOPERM testle
  görüldü).
* Kötü, çünkü geliştiricide Node 26 ve pnpm kurulu olmalı (Gradle indirmiyor). Kabul: `.node-version` ve
  `packageManager` sürümü sabitler; CI kendi kurar.
* Kötü, çünkü iki TypeScript sürümü workspace'te (7 uygulamalarda, 5 üreticide). Kabul: üretici TypeScript 7'yi
  destekleyince kaldırılır (izlenir).
* Kötü, çünkü iki uygulamanın JS çıktısı 430 kB (137 kB gzip): yönlendirici, sorgu, i18next, React. Bütçe ve bölme
  step-17.6.

### Doğrulama

Yerelde (2026-12-26, Node 26.15.0, pnpm 12.31.0, Gradle 9.9.4, JDK 25):

| Deney | Sonuç |
|---|---|
| `web-bff` `./gradlew build` (Spotless, Checkstyle, Error Prone/NullAway, ArchUnit, birim, kapsam, PIT, `webBuild`) | 31 birim + 11 entegrasyon testi yeşil; kapsam satır %100, dal %96 (eşik 87); PIT mutasyon yok (domain katmanı yok, beklenen); 28 s (entegrasyon testleri güncel sayılınca), `LoginAndRelayIT` 7 test 119 s (Keycloak + Redis container'ları dahil); jar 65 MB (statik dosyalar içinde) |
| `LoginAndRelayIT`: kimliksiz `/` ve `/provider/reports` → `/oauth2/authorization/reservation-user` → Keycloak (`client_id=reservation-web-bff`, S256); kimliksiz `/api/me` 401 `application/problem+json`, `Location` yok, gateway'e istek yok | Geçti |
| Giriş (`orhan`): `/api/me` `{"Orhan Demir",["CUSTOMER","PROVIDER"],"tr"}`; `/api/v1/events` kayıt eden gateway'e `Authorization: Bearer` (payload `preferred_username=orhan`, `azp=reservation-web-bff`, `aud=reservation-api`), `Accept-Language` aynen, `Cookie` başlığı yok | Geçti |
| Tarayıcının elindeki uygulama çerezleri tam olarak `SESSION` (HttpOnly, SameSite=Lax) ve `XSRF-TOKEN` (HttpOnly değil); hiçbir çerez değeri `eyJ` ile başlamıyor | Geçti |
| Başlıksız `POST /api/v1/bookings` 403 ve gateway'e gitmedi; `X-XSRF-TOKEN` ile 200 ve relay | Geçti |
| Redis'te `web_bff:session:sessions:*` tek anahtar; silinince `/api/me` 401 | Geçti |
| `POST /logout` belirteçsiz 403; `_csrf` ile Keycloak çıkış adresi (`client_id`, `post_logout_redirect_uri=http://localhost:<port>/`, `id_token_hint`), ardından `/api/me` 401 | Geçti |
| `web/`: `pnpm install --frozen-lockfile` 1,3 s (sıcak depo), `generate` 8,4 s (4 belge, 4798 satır: web-bff 140, booking 1135, inventory 2796, reporting 727), `biome ci` 65 dosya 1,4 s, `tsc` 6 paket 4,9 s, Vitest 18 test 12,2 s, `vite build` iki uygulama 3,8 s | Hepsi yeşil; çıktı uygulama başına 430 kB JS (137 kB gzip) + 11,8 kB CSS; lock 3054 satır |
| `BrowserSession` genişletmesi sonrası eski kullanıcıları | `LoginModeIT` 4, `AdminOnlyIT` 5 yeşil |
| Helm `lint --strict` (test değerleriyle), `terraform fmt`, `terraform test` | lint temiz (yalnızca ikon önerisi); `fmt` hizalama düzeltti; 8 plan testi geçti (14 Secret) |
| Kır ve gör: `/api/**` CSRF'ten muaf tutuldu (`ignoringRequestMatchers`) | `postWithoutCsrfHeaderIsForbiddenAndNeverReachesTheGateway` düştü: 403 beklenirken 200, istek gateway'e gitti; diğer 6 test geçti. Düzeltme geri alındı |
| Kır ve gör: açık `authenticationEntryPoint` + `defaultAuthenticationEntryPointFor` eşlemesi birlikte | Açık nokta eşlemeyi ezdi: kimliksiz `/api/me` 302 `/oauth2/authorization/...` (üç test düştü). `DelegatingAuthenticationEntryPoint.builder()` ile 401 |
| Kır ve gör: `spring.session.redis.namespace` (Boot 3 adı) | Boot 4 bağlamadı; anahtarlar `spring:session:*` → Lettuce `NOPERM No permissions to access a key`, giriş 500. `spring.session.data.redis.namespace` ile düzeldi |
| Kır ve gör: yalnız `spring-session-data-redis` bağımlılığı | Oturum çerezi `JSESSIONID`, Redis'te anahtar yok (otomatik yapılandırma `spring-boot-starter-session-data-redis`'te) |
| Kır ve gör: `TokenRelay` tek başına | Gateway'e `Cookie: JSESSIONID=...; AUTH_SESSION_ID=...; KEYCLOAK_IDENTITY=eyJ...` gitti; `RemoveRequestHeader=Cookie` ile yok |
| Kır ve gör: Keycloak istemci açıklaması 326 karakter | Realm içe aktarımı düştü: `Value too long for column "DESCRIPTION CHARACTER VARYING(255)"` (H2); 271 ve 258 de düştü, 214 geçti |
| Kır ve gör: `@tanstack/react-router ^1.172.0` (1.172.0 yayın 2026-12-23) | `ERR_PNPM_NO_MATURE_MATCHING_VERSION` (3 günlük bekleme); `^1.165.0` → 1.171.0 çözüldü |
| Kır ve gör: `openapi-typescript` 7.13 TypeScript 7.1 ile | `TypeError: Cannot read properties of undefined (reading 'createKeywordTypeNode')` (`ts.factory` yok); pnpm `overrides` etkisiz; pakete TypeScript 5.9.3 devDependency ile 4 belge üretildi |
| Kır ve gör: `openapi-fetch`'e `fetch` verilmeden msw testi | `TypeError: fetch failed` (istemci `globalThis.fetch`'i yaratılırken sakladı, msw sonra yamaladı); `fetch: (i, init) => globalThis.fetch(i, init)` ile 18 test yeşil |
| Kır ve gör: TanStack Query `defaultQueries` (yanlış anahtar) | `tsc`: `'defaultQueries' does not exist in type 'QueryClientConfig'`; `defaultOptions.queries` |
| Kır ve gör: Biome'da Tailwind yönergeleri | `Tailwind-specific syntax is disabled` (12 hata); `css.parser.tailwindDirectives: true` |
| Kır ve gör: JDK `HttpRequest.Builder.headers()` boş diziyle | `IllegalArgumentException: wrong number, 0, of parameters`; `BrowserSession` başlık yoksa çağırmaz |
| Kır ve gör: Playwright `getByLabel(/^…$/i)` Keycloak formunda | CI'da 11/12 test 60 s zaman aşımı; etiketin ham metni `"\n Şifre\n "`, düzenli ifade kırpılmadan eşleniyor; `getByRole("textbox", { name })` ile düzeltildi |
| Kır ve gör: `/assets/**` işleyicisinin konumu `static/` | varlık 404 `PLT-VAL-0005` (işleyiciye `**` kısmı gider, `static/index-….js` aranır); konum `static/assets/`, IT kabuktaki `<script src>`'u ister: 200 | 
| Kır ve gör: Playwright çerez taraması Keycloak'ın `KEYCLOAK_IDENTITY`'sini yakaladı | compose'da iki sunucu aynı `localhost` kavanozunu paylaşır; test `context.cookies(uygulamaAdresi)` ile yol eşlemesine sınırlandı (`SESSION`, `XSRF-TOKEN`; Keycloak çerezleri `/realms/reservation/` yolunda) |
| CI `fcb0af7` (koşu 51982656637) | tüm işler yeşil: web (Biome, tsc, 18 Vitest, Vite), build web-bff 31 birim + 12 IT (gerçek Keycloak ve Redis), dokuz imaj, compose e2e: Java e2e 48 s + Playwright 7/7 (7,5 s), kind smoke (9 servis), Helm/Trivy, Terraform, Sonar kapısı; yeşile kadar 9 düşen koşu (kır ve gör 20-27) |

CI `fcb0af7` yeşil (koşu 51982656637): compose e2e'de Java e2e ve Playwright 7/7 (giriş, `document.cookie`, 401, 403, CSRF, çıkış, locale, axe), kind'da smoke web-bff dahil 9 servis. Yeşile kadar 9 koşu düştü; hepsi kır ve gör 20-27 olarak belgelendi. Sorulmadı, önerilen seçildi.

## Seçeneklerin Artı ve Eksileri

### Gradle `Exec` ile pnpm (seçilen)

* İyi, çünkü Gradle'ın kendi görev modeli: girdiler/çıktılar, güncellik, configuration cache; eklenti sürümü beklenmez.
* İyi, çünkü pnpm sürümü tek yerden (`packageManager`); CI `pnpm/action-setup` aynı dosyayı okur.
* Kötü, çünkü Node ve pnpm geliştiricinin makinesinde kurulu olmalı.

### `com.github.node-gradle.node`

* İyi, çünkü Node'u indirir; makinede kurulum istemez.
* Kötü, çünkü son yayın 2024-09; Gradle 9 ve Corepack sorunları açık; configuration cache ile indirme kipi bozuk.

### Node 26 LTS (seçilen) / Node 24

* 26: Active LTS, yerel sürüm, destek 2029'a. 24: Maintenance LTS'e geçti; ADR-0095 yazıldığında tutucu seçimdi.

### Ad alanı `web_bff` (seçilen) / kuralı gevşetmek

* Alt çizgi: platform kuralı ve ACL kullanıcısı değişmez; compose/Terraform parolası `WEB_BFF_REDIS_PASSWORD`. Kuralı
  gevşetmek: bir servis için düzenli ifade ve ACL betiği değişirdi.

### 401'de sayfa yenileme + saved request (seçilen) / `?continue=`

* Saved request: Spring Security'nin kendi mekanizması, `/api` istekleri saklanmaz (yalnızca sayfa yolları), parametre
  taşınmaz. `?continue=`: açık yönlendirme hedefi, doğrulanmazsa açık yönlendirme açığı (open redirect).

## Ek Bilgiler

* Gradle Node eklentisi sorunları: <https://github.com/node-gradle/gradle-node-plugin/issues/350>,
  <https://github.com/node-gradle/gradle-node-plugin/issues/351>
* pnpm ayarları: `minimumReleaseAge`, `strictDepBuilds`, `permissions`: <https://pnpm.io/settings>
* Spring Boot 4 oturum özellikleri (`spring.session.data.redis.*`) ve `spring-boot-starter-session-data-redis`:
  <https://docs.spring.io/spring-boot/reference/web/spring-session.html>
* Spring Security 7 `PathPatternRequestMatcher`, `DelegatingAuthenticationEntryPoint.Builder`:
  <https://docs.spring.io/spring-security/reference/servlet/authentication/architecture.html>
* Spring Cloud Gateway Server WebMVC `RemoveRequestHeader`:
  <https://docs.spring.io/spring-cloud-gateway/reference/spring-cloud-gateway-server-webmvc/filters/removerequestheader.html>
* openapi-typescript ve TypeScript 7: üretici `typescript` paketinin derleyici API'sini (`ts.factory`) kullanır;
  <https://openapi-ts.dev/introduction>
* İlgili: ADR-0095 (karar), ADR-0089 (giriş kipi, `BrowserSession`), ADR-0029 (Redis ACL), ADR-0046 (Helm), ADR-0093
  (uçtan uca testler), ADR-0077 (gateway rotası).
* Güncelleme (step-17.6, ADR-0100): kind'da web-bff artık Gateway'in kendi `web` dinleyicisinde (8088). 8080'i paylaşırken sayfanın
  `/api` istekleri api-gateway'e gidiyor ve 401 alıyordu.
