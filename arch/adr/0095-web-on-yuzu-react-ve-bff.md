---
status: "accepted"
date: 2026-12-26
decision-makers: [proje ekibi]
---

# Web ön yüzü: iki React uygulaması (müşteri, sağlayıcı) pnpm workspace'te; kimlik ince bir `web-bff` ile, token tarayıcıya inmez; API istemcisi OpenAPI'den üretilen tiplerle

## Bağlam ve Problem

Sistemin müşteri tarafında hiç arayüz yok: rezervasyon API ile (Swagger UI, `curl`, uçtan uca testler) kullanılıyor.
Sağlayıcı da etkinlik ve kaynaklarını API'den yönetiyor; yalnızca ADMIN'in Vaadin backoffice'i var (ADR-0089, #34).
2026-12-24'te kullanıcıyla alınan kararlar (step-17, #68): müşteri uygulaması ve sağlayıcı paneli **React** ile, iki
uygulama ve ortak paket (pnpm workspace), **shadcn/ui + Tailwind**, kimlik **BFF** ile (token sunucuda, tarayıcıda
HttpOnly çerez); SPA + PKCE seçilmedi. ADMIN ekranları Vaadin'de kalır.

Bu ADR o kararların açık bıraktıklarını kapatır (kod yok, step-17.1):

* BFF nerede durur: gateway'in kendisi mi, ayrı ince bir servis mi? Oturum nerede, CSRF nasıl, çıkış nasıl?
* Yığının kalanı: derleme aracı, yönlendirici, veri katmanı, OpenAPI'den tipler (üretici seçimi), i18n, test araçları.
* Statik dosyalar nereden sunulur; compose, Helm ve AWS'de ne değişir.
* API sözleşmesi ekranda nasıl görünür: `errorCode` + yerelleştirilmiş mesaj (ADR-0016, ADR-0017), 409, 202 + sorgu
  (ADR-0074), `Idempotency-Key` (ADR-0027), `ETag`/`If-Match` (ADR-0028).
* step-17.2…17.6'nın kapsamları.

Kaynak: [RFC 10017, BCP 212: OAuth 2.0 for Browser-Based Applications](https://www.rfc-editor.org/rfc/rfc10017) (Ağustos
2026). Üç mimari desen tanımlar: **BFF** (token'lar arka uçta, tarayıcıda yalnızca oturum çerezi; önerilen),
**token-mediating backend** (arka uç token alır ama access token'ı tarayıcıya verir) ve **tarayıcıda OAuth istemcisi**
(SPA + PKCE; XSS'te token çalınır, yenileme token'ı tarayıcıda). Backoffice zaten BFF deseninde (ADR-0089).

## Karar Etkenleri

* Token tarayıcıya inmez (kullanıcı kararı; RFC 10017'nin önerisi).
* Var olanı kullan (ADR-0000): platformun giriş kipi (`reservation.security.mode=login`, ADR-0089), gateway (ADR-0077),
  Keycloak realm'i, OpenAPI belgeleri (ADR-0015, `oasdiff`), hata ve i18n sözleşmeleri.
* Öğrenme projesi: akışlar (202 + sorgu, `Idempotency-Key`, `If-Match`) ekranda görünür kalsın; üretilen kod onları
  gizlemesin.
* İki uygulama tek altyapı: compose'da tek yeni servis, kind'da tek yeni rota, AWS'de tek yeni görev.
* Gateway'in bugünkü sözleşmesi bozulmaz: oturumsuz, bearer token, CSRF kapalı (ADR-0013); mobil ve CLI istemcileri aynı
  kapıdan girmeye devam eder.

## Değerlendirilen Seçenekler

BFF'nin yeri:

1. **Ayrı ince `web-bff`** (Spring Boot, platformun giriş kipi, Spring Cloud Gateway Server WebMVC `TokenRelay`, statik
   dosyaları da sunar). Seçildi.
2. Gateway'in kendisi BFF (api-gateway'e `oauth2Login` + oturum + `TokenRelay`, iki güvenlik zinciri).
3. Token-mediating backend (BFF token alır, access token'ı SPA'ya verir).
4. SPA + PKCE, token tarayıcıda. 2026-12-24'te reddedildi.

Oturum: sunucu belleği (backoffice'teki gibi), **Spring Session Data Redis** (seçildi), JWT çerezi (durumsuz, ama
yenileme token'ı yine bir yerde durmalı).

Derleme ve çatı: **Vite 8 + React 19 + TypeScript 7** (seçildi), Next.js (SSR, framework; BFF'yi Node'a taşır),
TanStack Start (yeni), Remix/React Router framework kipi.

Yönlendirici: **TanStack Router** (seçildi), React Router 8.

Veri katmanı: **TanStack Query** (seçildi), SWR, RTK Query.

OpenAPI'den istemci: **openapi-typescript + openapi-fetch** (yalnızca tipler ve ince istemci; seçildi), Orval
(TanStack Query kancaları üretir), Hey API, Kubb.

Bileşen kütüphanesi: **shadcn/ui + Tailwind CSS 4** (kullanıcı seçti), MUI, Mantine.

i18n: **i18next + react-i18next** (seçildi), FormatJS (react-intl), Lingui.

Statik dosyaların sunumu: **`web-bff`'nin içinden** (derleme çıktısı jar'da; seçildi), nginx (ayrı konteyner), S3 +
CloudFront (AWS'de seçenek).

Test ve kalite: **Vitest + Testing Library, Playwright + axe, Biome** (seçildi); Jest, Cypress, ESLint + Prettier.

## Karar

### Yığın ve workspace

* `web/` pnpm workspace (pnpm 12, Node 24 LTS; `packageManager` alanı, Corepack):
  * `web/apps/customer`: müşteri uygulaması (keşfet, seç, tut, öde, rezervasyonlarım, iptal).
  * `web/apps/provider`: sağlayıcı paneli (raporlar, etkinlik ve kaynak yönetimi).
  * `web/packages/ui`: shadcn/ui bileşenleri, Tailwind 4 tema (tasarım belirteçleri CSS değişkenleriyle), ortak düzen.
    shadcn'in monorepo düzeni: iki uygulamanın `components.json`'ı aynı `style`, `baseColor`, `iconLibrary`; Tailwind 4'te
    `tailwind` alanı boş; bileşenler `@reservation/ui` takma adıyla.
  * `web/packages/api-client`: OpenAPI'den üretilen tipler (`openapi-typescript`), `openapi-fetch` istemcisi ve ortak ara
    katmanlar (CSRF başlığı, 401'de girişe yönlendirme, ProblemDetail ayrıştırma, 202 + sorgu yardımcısı).
  * `web/packages/i18n`: tr/en kataloğu ve testi.
* React 19 + TypeScript 7 (strict) + Vite 8 (Rolldown; `@vitejs/plugin-react` 6, Babel yok). Deney: iskelet, kurulum
  ve ilk derleme 13 s, çıktı 221 kB JS (69 kB gzip).
* Yönlendirme TanStack Router: rota ağacı dosyadan, `params` ve arama parametreleri (`?from&to&section`) şemayla
  doğrulanıp tiplenir; keşfet ekranının süzgeçleri URL'de durur, paylaşılabilir. React Router 8 seçilmedi: SSR ve
  framework kipi gerekmiyor, arama parametreleri dize.
* Veri TanStack Query 5: önbellek anahtarı istek yolu + parametre; `refetchInterval` ile 202 sonrası sorgu;
  `mutation`'larda `Idempotency-Key`.

### `web-bff`

* Yeni servis `web-bff` (8088), Spring Boot; platformun giriş kipi (`reservation.security.mode=login`,
  `ReservationLoginAutoConfiguration`, ADR-0089): Authorization Code + PKCE S256, roller access token'dan, çıkışta
  Keycloak oturumu da kapanır, `user.id` logda.
* Keycloak istemcisi `reservation-web-bff`: gizli, yalnızca standard flow, PKCE S256, audience `reservation-api`; dönüş
  adresleri compose/`bootRun` için `localhost:8088`, kind için Envoy'un `localhost:8080`'i. Gizli anahtar yerelde
  istemcinin adı, test ve prod'da Secret'tan (ADR-0045).
* **Token relay:** Spring Cloud Gateway Server WebMVC (api-gateway'deki kütüphane) ile `/api/**` → api-gateway;
  `TokenRelay` filtresi oturumdaki kullanıcının access token'ını `Authorization: Bearer` olarak koyar, yenilemesi
  sunucuda. Gateway ve servisler token'ı yine doğrular (ADR-0013); `Accept-Language` aynen geçer (ADR-0017).
  Gateway'in hız sınırı çağıranı `sub`'dan tanır (ADR-0077): kullanıcı başına sınır web'de de aynı.
* **Statik dosyalar** `web-bff`'ten: Gradle'ın Node eklentisi (`com.github.node-gradle.node`) `pnpm install
  --frozen-lockfile` ve `pnpm build` koşar, `apps/customer/dist` → `/`, `apps/provider/dist` → `/provider/`;
  SPA geri dönüşü (bilinmeyen yol → `index.html`). Tek imaj, tek Deployment, tek rota.
* **Giriş akışı:** XHR'ye yönlendirme yok: `/api/**` kimliksizse 401 (`HttpStatusEntryPoint`); SPA
  `/oauth2/authorization/reservation-user?continue=<yol>`'a gider, dönüşte kaldığı sayfaya. Sayfa yolları (`/`,
  `/provider/**`) kimliksizse girişe yönlendirilir. Kimlik bilgisi `GET /api/me` (BFF'nin kendi ucu: ad, roller, dil).
  Anonim keşif kapsam dışı: inventory API her isteğe token ister (ADR-0013); açık katalog ucu ayrı karar.
* **Çıkış:** `POST /logout` (CSRF'li) → RP-initiated logout (`id_token_hint`) → `/`.

### Oturum ve CSRF

* Oturum **Spring Session Data Redis**, platformun Redis'i (ADR-0070'in devre kesicisinin dışında: oturum kaybı
  kullanıcıyı girişe atar, hata vermez), ad alanı `web-bff:session`, 30 dk hareketsizlik. Serileştirme Spring Session'ın
  varsayılanı (JDK): `OAuth2AuthorizedClient` ve iç sınıfları değişmez ve Jackson için `mixin` ister
  ([spring-security#13778](https://github.com/spring-projects/spring-security/issues/13778)); aynı Redis'te aynı sınıfların
  farklı sürümleri tek uygulamadan (web-bff) gelir, JDK serileştirmenin bilinen riski burada yok. İkinci kopya yapışkan
  oturum istemez (ADR-0089'un "Kötü" maddesi web-bff'te çözülür; backoffice tek kopya kalır).
* Çerez `SESSION`: `HttpOnly`, `SameSite=Lax`, `Secure` (prod), yol `/`. Token tarayıcıya hiç inmez; `document.cookie`
  oturumu okuyamaz.
* **CSRF** Spring Security'nin SPA deseni: `CookieCsrfTokenRepository.withHttpOnlyFalse()` (`XSRF-TOKEN` çerezi) +
  `CsrfTokenRequestAttributeHandler`; istemci her yazan isteğe `X-XSRF-TOKEN` başlığını koyar (`openapi-fetch` ara
  katmanı). `SameSite=Lax` tek başına yetmez: GET'le yan etki yok, ama eski tarayıcılar ve alt alan adı senaryoları için
  belirteç kalır. Gateway ve servislerde CSRF kapalı kalır (bearer; ADR-0013).
* Aynı köken: SPA, BFF ve `/api` aynı adreste (compose `localhost:8088`, kind `localhost:8080`). CORS yok.

### API istemcisi ve sözleşme

* Tipler `openapi-typescript` 7 ile servislerin `src/main/openapi/openapi.yaml`'ından (booking, inventory, reporting;
  gateway üzerinden aynı yollar). Üretilen `.d.ts` dosyaları `web/packages/api-client/src/generated/` altında commit'li;
  CI yeniden üretir ve `git diff --exit-code` ile sapmayı yakalar (`oasdiff`'in yanına).
* İstemci `openapi-fetch`: yol ve parametreler tiplenir, çalışma zamanı ~3 kB. Kancalar elle, özellik başına
  (`useEvents`, `usePlaceBooking`): 202 + sorgu, `Idempotency-Key`, `If-Match` ekranda ve kodda görünür kalsın.
  Orval seçilmedi: deneyde booking'in 10 işlemi için 1990 satır ve 25 kanca üretti; akışları sarıyor, projenin
  öğrettiği şeyi gizliyor. Doğrulayıcısı ise işe yaradı (Doğrulama).
* **Hata sözleşmesi ekranda:** ProblemDetail (`application/problem+json`): `errorCode` UI'ın karar anahtarı (ör.
  `INV-BUS-0011` → yer başkasında, yerleşimi tazele; `PLT-BUS-0002` → sürüm eski, yeniden oku), `detail` doğrudan
  gösterilir: sunucu zaten kullanıcının dilinde yazar (token'daki `locale`, sonra `Accept-Language`; ADR-0017).
  `traceId` "hata bildir" kutusunda.
* **202 + sorgu** (ADR-0074): ödeme ve iptal 202 döner, `Location` sorgulanır (`refetchInterval` 1 s, 30 s'de vazgeç);
  durum `PAYING`/`CANCELLING` ekranda ara durum. **`Idempotency-Key`** her ödeme denemesi için `crypto.randomUUID()`,
  bileşen durumunda; ağ hatasında aynı anahtarla yeniden gönderilir (`Idempotent-Replayed: true` gösterilmez,
  sonuç aynı). **`ETag`/`If-Match`**: rezervasyon okunurken `ETag` saklanır, iptalde `If-Match`; 412'de yeniden oku.
* OpenAPI belgesinin kendisi de sözleşme: başlık nesneleri (`Location`, `ETag`, `Idempotent-Replayed`) `schema`
  taşımıyordu; OpenAPI 3.1'de başlık `schema` ya da `content` ister (Doğrulama'daki bulgu, bu adımda düzeltildi).

### i18n

* Arayüz metinleri `i18next` + `react-i18next`, `web/packages/i18n` kataloğu (`tr.json`, `en.json`); dil sırası
  sunucuyla aynı: kullanıcının Keycloak `locale`'i (`/api/me`), yoksa tarayıcı, yoksa `tr`. Test: iki dosyada aynı
  anahtarlar (sunucudaki `messages_tr/en` kuralı, ADR-0017). Sunucunun ürettiği `detail` çevrilmez, gösterilir.
* Sayı, para ve tarih `Intl` ile (`Intl.NumberFormat` TRY/EUR, `Intl.DateTimeFormat`); saat dilimi tarayıcının.

### Test ve kalite

* Birim/bileşen: Vitest 5 + Testing Library; API `msw` ile taklit (OpenAPI'den üretilen tiplerle).
* Uçtan uca: Playwright 1.66, compose ve kind'da (step-17.6); erişilebilirlik `@axe-core/playwright` (ihlal 0);
  iki tarayıcı aynı yere (409 ekranı), çift tıklama tek ödeme.
* Biçim ve lint Biome 2 (tek araç, Türkçe karakter sorunu yok); `tsc --noEmit` CI'da.
* CI `web` işi: `pnpm install --frozen-lockfile`, `biome ci`, `tsc`, `vitest run`, `vite build`, üretilen tiplerin
  sapması; JS bütçesi (gzip) `size-limit` ile (17.6). Dependabot `npm` ekosistemi `web/`.

### Dağıtım

* `web-bff` imajı diğer servisler gibi (`bootBuildImage`, Paketo; Node derlemesi Gradle içinde, imajda Node yok).
* compose: `web-bff` 8088, Keycloak dönüş adresi; kind: Envoy `HTTPRoute` `/` → `web-bff` (en düşük öncelik; `/api`
  api-gateway'e, `/backoffice` backoffice'e aynen), Helm chart `web-bff` (ADR-0046 düzeni).
* Smoke ve E2E: `infra/smoke` web-bff sağlığını, step-17.6 Playwright'ı ekler.

### AWS'de

* `web-bff` ECS/EKS'te, ALB arkasında; oturum ElastiCache'te (Spring Session, aynı kod); yapışkan oturum gerekmez.
  Statik dosyalar için seçenek: S3 + CloudFront (önbellek, uç), BFF yalnızca `/api` ve kimlik; `index.html` için
  CloudFront → BFF yönlendirmesi ya da SPA geri dönüşü CloudFront fonksiyonunda. İlk kurulumda jar içinden (basit).

### Alt adımlar (kesinleşti)

| Adım | Kapsam | Kalite / test |
|---|---|---|
| step-17.2 (#69) | `web/` workspace, `web-bff` (giriş kipi, Redis oturumu, `TokenRelay`, CSRF, `/api/me`, çıkış, statik sunum), Keycloak istemcisi, Gradle Node derlemesi, CI `web` işi, compose, Helm, kind rotası, `packages/api-client` tip üretimi ve sapma denetimi, `packages/i18n` | Token tarayıcıda yok (Playwright: `document.cookie`), CSRF kır ve gör (başlıksız POST 403), 401 → giriş |
| step-17.3 (#70) | Müşteri: keşfet (etkinlik ve kaynak listesi, süzgeçler URL'de), üç ayırma türü (yer haritası, adet, zaman aralığı), tutma ve 409 | Aynı yere iki tarayıcı, ekran okuyucu (axe) |
| | *Güncelleme (step-17.3, [ADR-0097](0097-musteri-kesfet-ve-secim.md)):* kaynak listesi için inventory'ye `GET /api/v1/resources` eklendi; süzgeçler istemcide (yüklenmiş sayfalarda) ve URL'de; etkinliğin türü kaynağının bölümlerinden; yer haritası ARIA `grid` değil düz `table` + `button aria-pressed` | |
| step-17.4 (#71) | Müşteri: ödeme (geri sayım, `Idempotency-Key`, 202 + sorgu), rezervasyonlarım (keyset sayfalama, ADR-0025), iptal (`If-Match`, 202 + sorgu, 409) | Çift tıklama tek ödeme; uçtan uca ödeme ve iptal |
| step-17.5 (#72) | Sağlayıcı paneli: raporlar (`asOf`, ipucu, tablo; ADR-0078), etkinlik ve kaynak taslağı, yayınla, ertele, iptal, kaynağı kapat | İki sağlayıcı birbirini görmez (404) |
| step-17.6 (#73) | Playwright compose ve kind'da (CI), axe, JS bütçesi, Web Vitals, Helm değerleri, AWS notu | axe 0, bütçe kır ve gör |

### Dışarıda bırakılanlar

* Anonim keşif (girişsiz katalog): API bugün token ister; açık uç ayrı karar.
* SSR/SEO: pazarlama sayfası yok; uygulama girişli.
* Mobil uygulama: API'nin bugünkü bearer sözleşmesi ona hazır; bu ADR web'e dair.
* Backoffice'in oturumunu Redis'e taşımak: ADR-0089'un tek kopya kararı sürer; web-bff'ten sonra değerlendirilir.
* Tasarım sistemi belgesi (Storybook): `packages/ui` büyüyünce.

### Sonuçlar

* İyi, çünkü token tarayıcıya inmiyor; BFF deseni RFC 10017'nin önerdiği; backoffice'le aynı giriş kipi, aynı Keycloak
  düzeni (yeni bir kimlik yolu öğrenilmiyor).
* İyi, çünkü gateway değişmiyor: oturumsuz, bearer, hız sınırı ve devre kesici aynen; mobil/CLI aynı kapıdan.
* İyi, çünkü üretilen tipler sözleşmeyi derlemede denetliyor: yanlış alan adı ve sözleşmeden kalkan enum değeri
  `tsc`'de düşüyor (Doğrulama); `oasdiff` ile birlikte iki yönlü güvence.
* İyi, çünkü tek yeni servis: compose'da bir satır, kind'da bir rota, AWS'de bir görev.
* Kötü, çünkü bir ağ atlaması daha (tarayıcı → web-bff → api-gateway → servis); her atlama ~1 ms yerelde, kind'da
  ölçülecek (17.6). Kabul: güvenlik modeli için bedel.
* Kötü, çünkü iki dil, iki araç zinciri (Gradle + pnpm); Node derlemesi imaj süresini uzatır (ölçülecek). Kabul: ön yüz
  için kaçınılmaz; Gradle içinden koşarak tek komut korunur.
* Kötü, çünkü oturum Redis'e bağımlı: Redis kapalıysa giriş yapılamaz (API'nin tablo yedeği gibi bir yedeği yok).
  Kabul: oturum kaybı veri kaybı değil; kullanıcı yeniden girer.
* Kötü, çünkü elle yazılan kancalar bakım ister (Orval üretirdi). Kabul: işlem sayısı az (booking 10, reporting 6,
  inventory 29'un müşteriye bakan kısmı), akışlar öğretici.

### Doğrulama

Deneyler yerelde (Node 26.15, pnpm 9.15; `arch/steps/step-17.1.md` "Kendin dene", 2026-12-26):

| Deney | Sonuç |
|---|---|
| `openapi-typescript` 7.13 ile üç servisin `openapi.yaml`'ından tipler | booking 1135, inventory 2796, reporting 727 satır (toplam 4658), her biri < 200 ms; `BookingResponse.status` yedi değer, `cancellationReason` üç değer + `null` |
| Üretilen tiple `tsc` 7.1 (`strict`): doğru kullanım; yanlış alan adı (`cancelReason`); sözleşmeden `CANCELLING` kaldırılıp tipler yeniden üretildi | 0 hata; `TS2339 Property 'cancelReason' does not exist`; `TS2678 Type '"CANCELLING"' is not comparable` (exhaustive `switch`) |
| Orval 8.55, booking, `react-query` istemcisi | Belgeyi reddetti: `Location`/`ETag`/`Idempotent-Replayed` başlıklarında `schema` yok ("if must match else schema", "style is not expected"); `openapi-typescript` sessizce geçmişti. Şema eklenmiş kopyadan 1990 satır, 25 kanca (10 işlem) |
| Bulgu düzeltmesi: `@Header(..., schema = @Schema(type = "string"))` booking (5), inventory (10), payment (2) | `openapi.yaml`'lar yeniden üretildi (başlıklara `schema: type: string` eklendi, 34 satır); Orval yeniden üretilen booking belgesini kabul etti; `oasdiff` kırıcı değil (CI) |
| Vite 8.4 `react-ts` iskeleti (React 19.3, TS 7.1, `@vitejs/plugin-react` 6) | kurulum 10 s, derleme 384 ms, toplam 13 s; 221 kB JS (69 kB gzip) |
| Kaynaklar | RFC 10017 BCP 212 (Ağustos 2026) BFF'yi önerir; Spring Cloud Gateway Server WebMVC `TokenRelay` filtresi `oauth2Login` ile (belge); Spring Session Redis varsayılan JDK serileştirme, `OAuth2AuthorizedClient` Jackson'da `mixin` ister (#13778) |

Sorulmadı, önerilen seçildi (2026-12-24'teki kullanıcı kararları dışında). Kodla doğrulama step-17.2'de: token
tarayıcıda yok, CSRF, 401 → giriş, Redis'te oturum, kind'da rota.

## Seçeneklerin Artı ve Eksileri

### Ayrı ince `web-bff` (seçilen)

* İyi, çünkü gateway'in oturumsuz sözleşmesi bozulmaz; iki güvenlik modeli ayrı süreçte.
* İyi, çünkü platformun giriş kipi hazır (ADR-0089): kod backoffice'inkiyle aynı, Vaadin'siz.
* İyi, çünkü statik dosyalar ve SPA geri dönüşü aynı yerde; aynı köken, CORS yok.
* Kötü, çünkü bir servis ve bir atlama daha.

### Gateway BFF olur

* İyi, çünkü bir atlama az; `TokenRelay` aynı kütüphane.
* Kötü, çünkü api-gateway oturumlu olur: Redis gateway'in kritik yoluna girer, her istemci (mobil, CLI, backoffice'in
  relay'i) aynı süreçte iki zincirle karşılaşır; statik dosya sunumu gateway'e taşınır; ADR-0077'nin hız sınırı ve devre
  kesici kuralları iki kipte sınanır.

### Token-mediating backend

* İyi, çünkü yenileme token'ı sunucuda.
* Kötü, çünkü access token yine tarayıcıda (XSS çalar); RFC 10017 BFF varken önermez.

### SPA + PKCE (tarayıcıda token)

* İyi, çünkü sunucu durumsuz, ek servis yok.
* Kötü, çünkü XSS'te token ve yenileme token'ı çalınır; kullanıcı 2026-12-24'te reddetti.

### Oturum Redis'te (seçilen) / sunucu belleğinde / JWT çerezi

* Redis: ikinci kopya yapışkan oturum istemez; Redis bağımlılığı. Bellek: basit, tek kopya (backoffice). JWT çerezi:
  durumsuz ama yenileme token'ı yine saklanmalı, çerez büyür, geri alma yok.

### openapi-typescript + openapi-fetch (seçilen) / Orval / Hey API / Kubb

* openapi-typescript: yalnızca tipler, ~3 kB istemci, kancalar elle (akışlar görünür). Orval: kancalar hazır, sıkı
  doğrulayıcı (bulgu çıkardı), üretilen kod çok (1990 satır / 10 işlem). Hey API ve Kubb: eklenti düzeni, daha genç.

### TanStack Router (seçilen) / React Router 8

* TanStack: `params` ve arama parametreleri tipli ve doğrulanır, SPA odaklı. React Router: ekosistem, SSR/framework;
  arama parametreleri dize.

### Vite 8 (seçilen) / Next.js / TanStack Start

* Vite: SPA için yeterli, Rolldown ile hızlı, Node sunucusu yok (BFF Spring). Next.js ve TanStack Start: SSR ve sunucu
  bileşenleri; BFF'yi Node'a taşır, iki kimlik yolu olur.

### Statik dosyalar jar'da (seçilen) / nginx / S3 + CloudFront

* Jar: tek imaj, tek rota, SPA geri dönüşü Spring'de. nginx: ayrı konteyner ve yapılandırma. S3 + CloudFront: AWS'de
  uç önbelleği; ilk kurulumda gereksiz.

## Ek Bilgiler

* RFC 10017, BCP 212, OAuth 2.0 for Browser-Based Applications: <https://www.rfc-editor.org/rfc/rfc10017>
* Spring Cloud Gateway Server WebMVC, TokenRelay:
  <https://docs.spring.io/spring-cloud-gateway/reference/spring-cloud-gateway-server-webmvc/filters/tokenrelay.html>;
  Spring Security ile: <https://docs.spring.io/spring-cloud-gateway/reference/spring-cloud-gateway-server-webmvc/spring-security.html>
* Spring Session, Redis: <https://docs.spring.io/spring-session/reference/configuration/redis.html>;
  `OAuth2AuthorizedClient` ve Jackson: <https://github.com/spring-projects/spring-security/issues/13778>
* Spring Security, CSRF ve SPA: <https://docs.spring.io/spring-security/reference/servlet/exploits/csrf.html>
* openapi-typescript: <https://openapi-ts.dev/>; openapi-fetch: <https://openapi-ts.dev/openapi-fetch/>; Orval:
  <https://orval.dev/>; karşılaştırma: <https://dev.to/nyaomaru/which-openapi-codegen-should-you-choose-openapi-typescript-vs-hey-api-vs-orval-vs-kubb-100p>
* TanStack Router karşılaştırma: <https://tanstack.com/router/latest/docs/framework/react/comparison>; React Router'dan
  göç: <https://tanstack.com/router/latest/docs/how-to/migrate-from-react-router>
* Vite 8: <https://vite.dev/blog/announcing-vite8>; Vitest 4 (tarayıcı kipi): <https://vitest.dev/blog/vitest-4>
* shadcn/ui monorepo: <https://ui.shadcn.com/docs/monorepo>; Tailwind v4: <https://ui.shadcn.com/docs/tailwind-v4>
* Gradle Node eklentisi: <https://github.com/node-gradle/gradle-node-plugin>
* İlgili: ADR-0013 (güvenlik zinciri), ADR-0016/0017 (hata, i18n), ADR-0027 (idempotency), ADR-0028 (ETag), ADR-0074
  (202 + sorgu), ADR-0077 (gateway), ADR-0089 (backoffice BFF), ADR-0093 (uçtan uca testler).
* **Güncelleme (2026-12-26, [ADR-0096](0096-web-bff-ve-on-yuz-calisma-alani.md), step-17.2):** uygulamada değişenler:
  Gradle Node eklentisi yerine düz `Exec` görevleri (eklenti 2024'ten beri yayınlanmıyor); Node 26 LTS (24 değil);
  Redis ad alanı `web_bff` (platform kuralında tire yok), Spring Session anahtarları `web_bff:session:*`; 401'de SPA
  sayfayı yeniler, dönüş saved request ile (`?continue=` yok); `TokenRelay`'in yanına `RemoveRequestHeader=Cookie`
  (çerezler gateway'e gitmesin); giriş noktası açık `DelegatingAuthenticationEntryPoint` (`HttpStatusEntryPoint` değil,
  platformun sorun gövdeli 401'i); rol kapısı web-bff'te yok, sağlayıcı paneli kendi 403 ekranını gösterir; çıkış HTML
  form POST'u; ilk derleme çıktısı uygulama başına 430 kB JS (137 kB gzip), bütçe step-17.6.
