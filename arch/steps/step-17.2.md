# step-17.2: Ön yüz iskeleti ve BFF

**Konu:** `web/` pnpm workspace'i (müşteri ve sağlayıcı uygulamaları, `ui`, `api-client`, `i18n`, Playwright) ve yeni
`web-bff` servisi: Keycloak girişi, oturum Redis'te, `TokenRelay`, CSRF, `/api/me`, çıkış, statik sunum; Gradle içinden
pnpm; CI, compose, Helm, kind rotası, tip üretimi ve sapma denetimi.
**ADR:** [ADR-0096](../adr/0096-web-bff-ve-on-yuz-calisma-alani.md) (ADR-0095'e güncelleme notu). **Issue:** #69.
**Önceki:** [step-17.1](step-17.1.md). **Sonraki:** [step-17.3](step-17.3.md) (#70, müşteri: keşfet ve tutma).

## Bu adımda ne yaptık?

Önce tarama: platformun giriş kipi ve `BrowserSession` test aracı backoffice'ten hazır (ADR-0089); Redis ACL düzeni ve
`start.sh` (ADR-0029); Helm kütüphane chart'ı ve `check-charts.sh` (ADR-0046); CI'nın build/imaj matrisleri ve e2e işi
(ADR-0093). Yeni olan: Node derlemesi, Spring Session, gateway kütüphanesinin web-bff'te kullanımı, Playwright.

1. **`web/` workspace:** `apps/customer` (`/`), `apps/provider` (`/provider/`), `packages/ui` (Tailwind 4 tema, `Button`,
   `Card`, `AppShell`, `LogoutForm`, `LanguageSwitch`), `packages/api-client` (`openapi-fetch` istemcileri, CSRF ve 401
   ara katmanları, `toProblem`, `pollUntil`, üretilen tipler), `packages/i18n` (tr/en, `resolveLocale`), `e2e`
   (Playwright + axe). pnpm 12.31 (`packageManager`), Node 26, Biome 2, Vitest 5, TypeScript 7 (üretici için 5).
2. **`web-bff`:** Spring Boot 4.2 servisi, `reservation.security.mode=login`; Spring Session Data Redis
   (`web_bff:session:*`), Spring Cloud Gateway Server WebMVC rotası `/api/v1/**` → api-gateway (`TokenRelay`,
   `RemoveRequestHeader=Cookie`), `GET /api/me`, SPA geri dönüşü, CSRF `XSRF-TOKEN`/`X-XSRF-TOKEN`, `POST /logout`.
3. **Gradle içinden pnpm:** `webInstall` ve `webBuild` `Exec` görevleri; `processResources` iki uygulamanın `dist`'ini
   `static/` ve `static/provider/` altına koyar. Tek jar, tek imaj.
4. **Keycloak** `reservation-web-bff` istemcisi (gizli, PKCE, audience `reservation-api`); **compose** `web-bff` 8088 ve
   Redis kullanıcısı `web_bff`; **Helm** chart `web-bff/helm`, kütüphane şablonuna `route.pathPrefixes`, api-gateway
   rotası `/api`, `/v3/api-docs`, `/swagger-ui`; **Terraform** `web-bff-secrets`; **smoke** web-bff denetimleri.
5. **CI:** build ve imaj matrislerinde `web-bff` (Node kurulumlu `gradle-build.yml`), yeni `web` işi (install,
   `generate` + sapma, lint, typecheck, test, build), e2e işinde Playwright; Dependabot `npm` ekosistemi.
6. **Testler:** web-bff 31 birim (güvenlik yapılandırması, SPA çözücü, `/api/me`, CSRF filtresi, ArchUnit, hata
   kataloğu) + 11 entegrasyon (`LoginAndRelayIT` gerçek Keycloak ve Redis ile: yönlendirme, 401, token relay, çerezler,
   CSRF, Redis'teki oturum, çıkış); web 18 Vitest; Playwright 3 dosya (giriş, CSRF, sağlayıcı kapısı, axe).
7. **Platform:** `BrowserSession`'a gövdeli `POST`, ek başlıklar, uygulamanın koyduğu çerezler (`appCookies`,
   `appSetCookieHeaders`) eklendi; JDK istemcisine boş başlık dizisi verilmiyor.

## Öğrenilecekler

### Oturum nerede, çerezde ne var?

Backoffice'te oturum sunucu belleğindeydi; web-bff'te Spring Session Data Redis: oturum bir Redis hash'i
(`web_bff:session:sessions:<id>`), içinde `SecurityContext`, `OAuth2AuthorizedClient` (access ve refresh token) ve
saved request. Tarayıcıya yalnızca `SESSION=<id>` gider (`HttpOnly`, `SameSite=Lax`); JavaScript `document.cookie`'de
yalnızca `XSRF-TOKEN`'ı görür. Entegrasyon testi bunu üç yerden doğrular: tarayıcının elindeki uygulama çerezleri tam
olarak iki tane, hiçbir değer `eyJ` ile başlamıyor (JWT), Redis'te tek oturum anahtarı ve silinince 401.

Boot 4'te Spring Session'ın otomatik yapılandırması `spring-boot-starter-session-data-redis` başlangıç paketinde ve
özellikler `spring.session.data.redis.*` altında. Yalnız `spring-session-data-redis` bağımlılığıyla çerez `JSESSIONID`
kalır; eski özellik adıyla ad alanı bağlanmaz, anahtarlar `spring:session:*`'a düşer ve ACL `NOPERM` der (Kır ve gör).

### Kimliksiz istekte ne olur?

Aynı zincirde iki tür istek var: sayfa (`/`, `/provider/reports`) Keycloak'a yönlendirilmeli; XHR (`/api/me`) 401 ve
sorun gövdesi almalı, yönlendirme değil (tarayıcı XHR'de yönlendirmeyi izler, Keycloak'ın HTML'ini JSON diye okur).
Spring Security'de bu `AuthenticationEntryPoint` seçimi. `defaultAuthenticationEntryPointFor` eşlemeleri `oauth2Login`'in
kendi eşlemesiyle yarışır; açık bir `authenticationEntryPoint` verilirse eşlemelerin hepsi yok sayılır (üç test düştü).
Çözüm: `DelegatingAuthenticationEntryPoint.builder()` ile sıralı tek nokta: `/api/**` → platformun sorun gövdeli 401'i,
kalanı → `LoginUrlAuthenticationEntryPoint`. SPA 401 alınca `location.reload()` der; saved request yalnızca sayfa
istekleri için tutulduğundan (`/api` hariç) kullanıcı girişten aynı yola döner.

### Token relay'de neyi geçirmemeli?

Gateway kütüphanesi isteği başlıklarıyla aynen geçirir; `TokenRelay` `Authorization: Bearer` ekler. Tarayıcının
çerezleri de gider: web-bff'in `SESSION`'ı ve aynı `localhost`'taki Keycloak çerezleri (`KEYCLOAK_IDENTITY` bir JWT).
Gateway'in bunları görmesi için bir neden yok; `RemoveRequestHeader=Cookie` ile yalnızca token geçer. Test, kayıt eden
sahte gateway'le `Cookie` başlığının yokluğunu doğrular.

### Paket tedarik zinciri

pnpm 12 kurulumda paket betiklerini (`postinstall`) ve "skills" kurulumunu izinsiz koşturmaz (`strictDepBuilds`,
`permissions`); `minimumReleaseAge: 4320` üç günden yeni sürümleri reddeder (Dependabot'un `cooldown`'u ile aynı):
yeni yayınlanan `@tanstack/react-router` 1.172.0 kurulmadı. CI `--frozen-lockfile` ile lock'tan sapmaz. Üretilen tipler
commit'li; CI yeniden üretip `git diff --exit-code` ile sapmayı yakalar.

## Kendin dene

Node 26 ve pnpm kurulu (pnpm 12.31'e `packageManager` çevirir); Docker açık:

```bash
# Ön yüz: kur, tipleri üret, denetle, test et, derle
cd web
pnpm install --frozen-lockfile
pnpm run generate && git status --short packages/api-client/src/generated   # sapma yoksa boş
pnpm run lint && pnpm run typecheck && pnpm test && pnpm run build
ls -la apps/customer/dist/assets apps/provider/dist/assets                  # ~430 kB JS, ~12 kB CSS

# web-bff: birim testleri (webBuild de koşar), sonra entegrasyon testleri (Keycloak + Redis container'ları, ~2 dk)
cd ../web-bff
./gradlew test
./gradlew integrationTest --tests '*LoginAndRelayIT'

# compose ile uçtan uca (imajlar: ./gradlew bootBuildImage her serviste; ya da CI e2e işi)
cd ../infra && docker compose -f compose.yaml -f compose.apps.yaml up -d
curl -si http://localhost:8088/api/me | head -3                 # 401, application/problem+json, Location yok
curl -si http://localhost:8088/ | grep -i location              # /oauth2/authorization/reservation-user
curl -si http://localhost:8088/oauth2/authorization/reservation-user | grep -io "client_id=[a-z-]*"   # reservation-web-bff
# Tarayıcıda http://localhost:8088/ → Keycloak → ayse / test → "Merhaba, Ayşe Yılmaz"; DevTools > Application > Cookies:
# SESSION (HttpOnly) ve XSRF-TOKEN; Console: document.cookie → yalnızca XSRF-TOKEN
cd ../web && pnpm --filter @reservation/e2e run e2e:install && WEB_URL=http://localhost:8088 pnpm run e2e
```

Geliştirme: `cd web && pnpm --filter @reservation/customer dev` (Vite 5173, `/api` ve giriş yolları 8088'e geçer;
web-bff `./gradlew bootRun` ile açık olmalı).

## Kır ve gör

Hepsi bu adımda gerçekten koşuldu (2026-12-26); sonuçlar ADR-0096'nın Doğrulama tablosunda:

1. **`/api/**` CSRF'ten muaf** (`csrf.ignoringRequestMatchers(/api/**)`, bearer API alışkanlığı): başlıksız
   `POST /api/v1/bookings` 403 yerine **200** döndü ve gateway'e gitti; `postWithoutCsrfHeaderIsForbiddenAndNeverReachesTheGateway`
   düştü. Oturum çerezi otomatik gittiği için CSRF burada zorunlu (ADR-0013'teki bearer API'nin tersi).
2. **Açık `authenticationEntryPoint` + eşleme:** kimliksiz `/api/me` 302 `/oauth2/authorization/reservation-user`;
   anonim API, Redis silme ve çıkış testleri düştü (401 beklerken 302). Builder'la tek sıralı nokta.
3. **Boot 3 özellik adı `spring.session.redis.namespace`:** bağlanmadı; anahtar `spring:session:...` → Lettuce
   `NOPERM No permissions to access a key`, giriş 500. `spring.session.data.redis.namespace`.
4. **Yalnız `spring-session-data-redis`:** oturum açılmadı, çerez `JSESSIONID`, Redis boş. Boot 4'te otomatik
   yapılandırma `spring-boot-starter-session-data-redis`'te.
5. **`TokenRelay` tek başına:** sahte gateway `Cookie: JSESSIONID=...; AUTH_SESSION_ID=...; KEYCLOAK_IDENTITY=eyJ...`
   aldı. `RemoveRequestHeader=Cookie`.
6. **Keycloak istemci açıklaması 326 karakter:** realm içe aktarımı `Value too long for column "DESCRIPTION CHARACTER
   VARYING(255)"` ile düştü (H2; Keycloak container açılmadı, 8 test düştü). 271 ve 258 de düştü; 214 geçti.
7. **`@tanstack/react-router ^1.172.0`** (1.172.0 üç günden yeni): `ERR_PNPM_NO_MATURE_MATCHING_VERSION`; `^1.165.0`
   ile 1.171.0.
8. **`openapi-typescript` 7.13 + TypeScript 7.1:** `TypeError: Cannot read properties of undefined (reading
   'createKeywordTypeNode')`; pnpm `overrides` üreticinin kendi `node_modules`'ünü değiştirmedi; pakete TypeScript 5.9.3
   devDependency.
9. **`openapi-fetch`'e `fetch` verilmeden msw:** `TypeError: fetch failed` (istemci `globalThis.fetch`'i yaratılırken
   saklıyor, msw sonra yamalıyor); `fetch: (i, init) => globalThis.fetch(i, init)`.
10. **TanStack Query `defaultQueries`:** `tsc` `'defaultQueries' does not exist in type 'QueryClientConfig'`;
    `defaultOptions.queries`.
11. **Biome'da `@theme`/`@apply`:** `Tailwind-specific syntax is disabled` (12 hata); `css.parser.tailwindDirectives`.
12. **`AntPathRequestMatcher`:** Spring Security 7'de yok (`cannot find symbol`); `PathPatternRequestMatcher.withDefaults()`.
13. **`new DelegatingAuthenticationEntryPoint(map)`:** kullanımdan kalkma uyarısı `-Werror` ile hata; builder.
14. **JDK `HttpRequest.Builder.headers()` boş dizi:** `IllegalArgumentException: wrong number, 0, of parameters`;
    `BrowserSession` başlık yoksa çağırmaz.
15. **Rollerin sırası:** `RoleHierarchy` küme döndürür, test `[PROVIDER, CUSTOMER]` beklerken `[CUSTOMER, PROVIDER]` geldi;
    yanıt alfabetik sıralanır, sözleşme belgesinde öyle yazar.
16. **Vitest'te Testing Library temizliği:** `globals` kapalıyken otomatik `cleanup` yok, ikinci test önceki DOM'u gördü;
    `afterEach(cleanup)`.
17. **Sağlayıcı testinde `/provider/`:** Vitest'te `BASE_URL` `/`, rota bulunamadı (`notFoundError`); test tabanı
    `import.meta.env.BASE_URL`'den.
18. **`AppShell` `title` prop'u `ReactNode`:** `HTMLAttributes.title: string` ile çakıştı (`TS2430`); `Omit<..., "title">`.
19. **Dal kapsamı:** ilk build %73 (eşik 87): `SpaFallbackResolver.getResource`, `CsrfCookieFilter`, ad geri dönüşleri
    testsizdi; üç test eklendi, %96.

20. **İş akışı dosyasında iki nokta:** `gradle-build.yml` girdisinin açıklaması tırnaksız ve içinde `: ` vardı; GitHub
    çalıştırmayı iş açmadan düşürdü ("workflow file issue"), yerelde `js-yaml` aynı satırı gösterdi (`bad indentation of a
    mapping entry`). Tırnaklandı; CI YAML doğrulaması için `actionlint` adayı (step-17.6).

21. **Sonar işi kökten `compileAll` koşar:** `web-bff:webInstall` pnpm bulamadı (`FAILED`), kalite kapısı düştü ve
    diğer işler atlandı. Node ve pnpm kurulumu o işe de eklendi; Gradle içinden pnpm çağıran her iş bunu ister.

22. **Sonar kalite kapısı (yeni kodda güvenlik notu B):** `CookieCsrfTokenRepository.withHttpOnlyFalse()` S3330 ("HttpOnly
    olmayan çerez"): tasarım gereği, `@SuppressWarnings("java:S3330")` ve gerekçe yorumu; `CardTitle` S6850 (başlık içeriği
    görünmüyor): `children` zorunlu prop oldu.

23. **Umbrella chart'ın `Chart.lock`'u:** `Chart.yaml`'a `web-bff` bağımlılığı eklendi ama kilit güncellenmedi; `check-charts.sh`
    "lock file is out of sync" ile düştü (yerelde yalnızca servis chart'ı lint edilmişti). `helm dependency update
    infra/helm/reservation`; betik baştan sona yerelde koşuldu (163 kaynak geçerli). Biome: 123 karakterlik test satırı
    (`lineWidth` 120) CI'da yakalandı; yerelde `biome ci`'ın çıkış kodu okunmamıştı.

24. **`web-bff/gradlew` çalıştırma iziniyle gelmedi:** sarmalayıcı Windows'ta `gradle wrapper` ile üretilince git'e `100644` olarak
    girdi; CI'da `./gradlew compileAll` "Permission denied" (çıkış kodu 126) ile düştü. Yerelde Git Bash dosyayı çalıştırabildiği
    için fark edilmedi. `git update-index --chmod=+x web-bff/gradlew`; diğer sarmalayıcılar `100755` idi (`git ls-files -s`).

25. **Playwright `getByLabel` ve çapalı düzenli ifade:** CI'da 12 tarayıcı testinin 11'i Keycloak formunda `getByLabel(/^(parola|şifre|password)$/i)`
    beklerken 60 s'de düştü; sayfa anlık görüntüsünde alan `textbox "Şifre"` olarak duruyordu. İz dosyasından etiketin ham metni
    `"\n Şifre\n "` çıktı: `getByLabel` düzenli ifadeyi kırpılmamış metinle eşler (`/^ Şifre $/` bile tutmaz, `/^\s*Şifre\s*$/` tutar;
    düz dize `exact: true` kırpar). Yerel yeniden üretim: form parçası bir HTML'e kopyalandı, `getByRole("textbox", { name })` 1,
    çapalı `getByLabel` 0 eşleşme. Yardımcı `getByRole("textbox")`a geçti (erişilebilir ad ARIA algoritmasıyla kırpılır).
    Playwright yerelde compose'a karşı koşulmamıştı; ilk gerçek koşu CI'daydı.

26. **Varlıklar 404, kabuk 200:** Playwright girişi geçince sayfa boş kaldı; izde `/?continue` 200 ama `/assets/index-CmPPKpQJ.js`
    404 (`PLT-VAL-0005`). Jar'da dosya vardı (`jar tf runner.jar`), `ClassPathResource.exists()` imajın JVM'inde de true idi
    (AOT önbelleğiyle de denendi). Sebep eşleme: `addResourceHandler("/assets/**").addResourceLocations("classpath:/static/")`
    işleyiciye kalıbın `**` kısmını (`index-….js`) verir, `static/index-….js` aranır. `/**` kalıbı tam yolu verdiği için
    kabuk ve birim testi (resolver tam yolla çağrılmıştı) geçiyordu. Konumlar `static/assets/` ve `static/provider/assets/`
    oldu; `LoginAndRelayIT` artık kabuğun `<script src>`'unu okuyup varlığı ister (200, javascript, immutable). Yerelde
    aynı 404 IT ile üretildi, düzeltme sonrası 8/8.

27. **`KEYCLOAK_IDENTITY` "JWT gibi görünüyor":** varlıklar düzelince 8 tarayıcı testinin 7'si geçti; "token tarayıcıya inmez"
    testi `context.cookies()`'teki her çerezi `eyJ` ile tarıyordu. Çerezler host başına tutulur, port bakılmaz: compose'da
    Keycloak (`localhost:8180`) ile uygulama (`localhost:8088`) aynı kavanozu paylaşır ve Keycloak'ın SSO çerezi imzalı bir
    token'dır. Test artık yalnızca uygulama kökeninin `Set-Cookie` ile verdiği çerezleri inceler (`SESSION`, `XSRF-TOKEN`),
    `BrowserSession.appCookies()` ile aynı yaklaşım. Üretimde iki ayrı host olduğundan bu paylaşım yoktur. İlk deneme
    `page.on("response")` + `response.headers()["set-cookie"]` idi: hiçbir ad toplanmadı (küme boş; Chromium'un temel
    başlıklarında Set-Cookie yok), bunun yerine `context.cookies(uygulamaAdresi)`: Keycloak çerezleri `/realms/reservation/`
    yolunda olduğundan yol eşlemesi onları dışarıda bırakır.

**CI sonucu:** `fcb0af7` (koşu 51982656637) tümüyle yeşil. Compose e2e'de Java e2e (48 s) ve Playwright 7/7 (7,5 s: giriş,
`document.cookie`'de yalnızca `XSRF-TOKEN`, girişsiz `/api/me` 401, başlıksız POST 403, müşteri sağlayıcı panelinde 403
ecranı, çıkış Keycloak oturumunu kapatır, locale, axe); kind'da smoke web-bff dahil 9 servis; Helm/Trivy, Terraform, Sonar
kapısı geçti. Yeşile kadar 9 koşu düştü (kır ve gör 20-27): workflow YAML, sonar işinde pnpm, Sonar kuralları, Biome ve
`Chart.lock`, `gradlew` izni, `getByLabel`, varlık 404, Keycloak çerezi.
