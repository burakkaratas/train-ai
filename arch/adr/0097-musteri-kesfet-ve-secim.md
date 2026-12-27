---
status: "accepted"
date: 2026-12-27
decision-makers: [proje ekibi]
---

# Müşteri keşfet ve seçim: inventory'ye kaynak listesi ucu, süzgeçler istemcide ve URL'de, yer haritası ve zaman ızgarası `table` + `aria-pressed` düğmeler, tutma sonrası sorgu tazeleme, 409'da sunucunun ayrıntısı

## Bağlam ve Problem

ADR-0095 müşteri uygulamasının ekranlarını saydı (keşfet, etkinlik, kaynak), ADR-0096 iskeleti kurdu. Bu adım
(step-17.3, #70) ilk gerçek ekranları yapar: yayımlanmış etkinlikler ve doğrudan kiralanabilen kaynaklar tek listede;
arama, tarih ve tür süzgeci; üç ayırma türünün (ADR-0040) seçimi — yer seçimli bölümde sıra × yer haritası, ayakta
bölümde adet, kiralık kaynakta adımlara hizalı zaman aralığı — ve inventory'nin tutma uçlarıyla tutma (ADR-0032,
ADR-0037, ADR-0040). Sorular:

* Kiralık kaynaklar nereden listelenir? Inventory'de `GET /api/v1/events` var ama kaynak listesi yok; `GET
  /resources/{id}` tek tek ister. Kiralık bir odanın etkinliği olmadığından etkinliklerden türetilemez.
* Süzgeçler nerede uygulanır: sunucuda yeni sorgu parametreleri mi, istemcide yüklenmiş sayfalar üzerinde mi?
* Bir etkinliğin "türü" nedir? `EventResponse` bölüm türünü taşımaz; tür kaynağın bölümlerinden (`standing`, `rows`)
  çıkar.
* Yer haritası ekran okuyucuyla nasıl kullanılır, klavyeyle nasıl gezilir? ARIA `grid` deseni mi, `table` mı, tek tek
  düğmeler mi?
* Zaman aralığı seçimi: hangi adımlar seçilebilir, dolu adım nasıl gösterilir, kurallar (en az, en çok, kesişme)
  istemcide de denetlenir mi?
* Tutma sonrası ne gösterilir, 409 (başkası aldı) nasıl anlatılır, harita nasıl tazelenir?
* Yarış testi: iki tarayıcı aynı yeri aynı anda isteyince biri kazanmalı, öbürü uyarı ve tazelenmiş harita görmeli.

## Karar Etkenleri

* ADR-0095 ve ADR-0096 bağlayıcı: aynı köken, `openapi-fetch` tipli istemci, TanStack Router ve Query, i18next, shadcn
  tarzı `packages/ui`, Vitest + msw, Playwright + axe; süzgeçler URL'de.
* Var olanı kullan (ADR-0000): inventory'nin sayfalama deseni (`limit`/`after`, ADR-0011), hata kataloğu (ADR-0016:
  `detail` kullanıcının dilinde), tutma uçları ve `Location`, `schedule` ucu (`occupiedUntil` hazırlık süresini içerir).
* Sözleşme kırılmaz (oasdiff); yeni uç eklemek serbest.
* Erişilebilirlik: her yerin adı, durumu ve fiyatı okunur; klavyeyle gezilir; axe ihlali yok; Biome'un a11y kuralları
  (`useSemanticElements`, `noNoninteractiveElementToInteractiveRole`, `useAriaPropsSupportedByRole`) geçer.
* Öğrenme: kır ve gör deneyleri gerçekten koşulur ve yazılır.

## Değerlendirilen Seçenekler

Kaynak listesi: **inventory'ye `GET /api/v1/resources?limit&after&rentable`** (anahtar kümeli, açık kaynaklar; seçildi);
etkinliklerin `resourceId`'lerinden türetmek (kiralık oda görünmez); reporting/arama servisi (bu adıma büyük); web-bff'te
toplama (BFF'e iş mantığı).

Süzgeçler: **istemcide, yüklenmiş sayfalar üzerinde; değerler URL'de** (`validateSearch` elle, şema kütüphanesi yok;
seçildi); sunucuda `q`/`date`/`kind` parametreleri (sözleşme ve indeks işi, liste küçük); zod/valibot ile şema (üç alan
için bağımlılık).

Etkinliğin türü: **kaynağından** (`useQueries` ile sayfadaki kaynaklar, aynı kaynak bir kez, 5 dk önbellek; seçildi);
`EventResponse`'a bölüm türü eklemek (sözleşme değişikliği); türü göstermemek.

Yer haritası: **`<table>`: satır başlığı `th scope="row"`, her yer `<button aria-pressed aria-disabled aria-label="Sıra
A, yer 1, boş, ₺750,00">`, ok tuşlarıyla dolaşan tek sekme durağı (roving tabindex)** (seçildi); `div role="grid"/
"row"/"gridcell"` (WAI-ARIA grid; Biome `useSemanticElements` 12 hata); `<table role="grid">` (Biome
`noNoninteractiveElementToInteractiveRole`, `td`'de `aria-selected` desteklenmez); her yer bir onay kutusu (checkbox
grubu; "en çok N" ve durum anlatımı zayıf); SVG/canvas plan (erişilebilirlik yok).

Zaman aralığı: **günün adımları (kaynağın `incrementMinutes`) tabloda, satırda dört saat; başlangıç ve bitiş adımı
tıklanır, `checkRange` istemcide en az/en çok/kesişme denetler, sunucu kuralları (INV-VAL-0024, INV-BUS-0013) yine
geçerli; gün URL'de `?day=`** (seçildi); iki saat alanı (`<input type="time">`; hizalama ve dolu aralık görünmez);
sürükleyerek seçme (klavye yok).

Tutma sonrası: **sayfada `HoldSummary`** (ne tutuldu, geri sayım `aria-live`, toplam, bırak `DELETE`, "ödemeye geç"
step-17.4'e kadar kapalı); sorgular `onSettled`'da tazelenir (harita/kontenjan/program) (seçildi); tutmayı
`sessionStorage`'da saklamak (step-17.4'te ödeme akışıyla birlikte karar); ayrı tutma sayfası.

409: **sunucunun `detail`'i** (Accept-Language ile kullanıcının dilinde) **"Seçimin tazelendi:" önekiyle `role="alert"`
içinde; harita yeniden çekilir, artık boş olmayan seçimler düşer** (seçildi); istemcide kendi metni (hangi yerin alındığını
sunucu bilir); anlık güncelleme (SSE/WebSocket; bu adıma değil).

Tarayıcı testinin verisi: **web-bff üzerinden, giriş yapmış sağlayıcının oturumu ve CSRF belirteciyle `page.request`**
(seçildi); gateway'e doğrudan bearer ile (Keycloak'tan ayrı token alma yolu); SQL ile ekme.

Sorulmadı, önerilen seçildi.

## Karar

### inventory-service

* `GET /api/v1/resources?limit=20&after=<uuid>&rentable=false` (`hasRole('CUSTOMER')`): `closedAt` boş kaynaklar `id`
  sırasıyla, `limit+1` okunur ve `next` imleci döner (`EventService.list` ile aynı desen, ADR-0011); `rentable=true`
  yalnızca `rental.hourlyAmount` dolu olanlar. `ResourcePageResponse {items: ResourceResponse[], next}`. `limit` 1..100
  (PLT-VAL-0001). JPQL `ResourceJpaRepository.findOpen/findOpenAfter`, port `ResourceRepository.findOpenAfter`,
  `ResourceQueries.list`. OpenAPI yeniden üretildi (+78 satır), `web/packages/api-client` tipleri güncel, oasdiff kırıcı
  değişiklik yok.

### Müşteri uygulaması (`web/apps/customer`)

* Rotalar: `/` Keşfet (`validateSearch: validateDiscoverSearch` → `{q?, kind?: slot|quantity|range, date?}`),
  `/events/$eventId` (`?section=`), `/resources/$resourceId` (`?day=`). Bozuk ya da bilinmeyen değer sessizce düşer.
  Selamlama ve roller keşfet sayfasının başında kalır (`home.greeting`).
* `inventory.ts`: tipler üretilen `InventoryPaths`'ten (`Ok<Path, Method, Status>` yardımcı tipi), `useEvents` ve
  `useRentableResources` (`useInfiniteQuery`, sayfa 20, "Daha fazla"), `useResources(ids)` (`useQueries`),
  `useEvent`, `useResource` (`enabled: id !== ""`), `useSectionSlots`, `useAvailability`, `useSchedule`,
  `useHoldSlots`/`useHoldQuantity`/`useHoldRange` (`onSettled` ilgili sorguyu tazeler), `useRelease` (üç türün
  `DELETE` ucu), `MAX_PER_HOLD = 10`, `sectionKind` (`standing` → adetli, yoksa yer seçimli), `resourceKinds`,
  `lowestPrice`.
* Keşfet: etkinlik kartı (ad, zaman, kaynağın bölüm türleri rozetle, "₺300,00'den", iptal rozeti; taslak listelenmez),
  kaynak kartı (saatlik fiyat, adım kuralları). Süzgeç: ad içinde metin, yerel gün (`startsAt`), tür (etkinlikler
  kaynağının bölümlerinden, `range` yalnızca kaynakları bırakır; tarih kaynakları süzmez).
* Etkinlik: bölüm düğmeleri (`aria-pressed`), yayımda değilse bilgi. Yer seçimli: `SeatMap` (`<table>`, `th`
  sıra, `button` yer; `data-status`, `data-slot-id`), seçim `aria-live` metni ("Seçilen yerler: 2 / 10"), `useRovingGrid`
  (ok tuşları, Home/End, tek `tabIndex=0`). Adetli: "Kalan yer: 17 / 20" (`availability`), `QuantityPicker` 1..min(kalan,
  10). Tutma → `HoldSummary`.
* Kaynak: gün alanı (`min` bugün), `TimeRangeGrid` (`cellsOf(day, increment)`, satır başlığı saat, `th`), dolu adım
  `schedule.entries[].startsAt..occupiedUntil` (yarı açık kesişim), geçmiş adım kapalı; durum satırı ("Başlangıç 10:00;
  bitişi seç.", "10:00 – 12:00 (120 dk), ₺800,00", "En az 60 dakika…", "Aralık dolu bir adımı kesiyor."); tutma gövdesi
  adımlara hizalı ISO anlar; özet fiyat sunucudan (`RangeHoldResponse.price`).
* Hatalar: `ProblemAlert` (`role="alert"`, `data-error-code`, `traceId`); 409'da `detail` önekle, sorgu tazelenir.
* `packages/ui`: `Alert` (`role="alert"`, `tone`), `Badge`, `Input`. `packages/i18n`: `discover.*`, `event.*`,
  `range.*`, `hold.*`, `problem.*` (tr/en, aynı anahtarlar).

### Testler

* Vitest (msw, uygulama düzeyinde): `range.test.ts` (adımlar, yarı açık kesişim, en az/en çok/kesişme, ters seçim),
  `search.test.ts`, `discover.test.tsx` (liste ve rozetler, metin/tarih/tür süzgeçleri, URL'den süzgeç, boş durum, iptal
  rozeti ve taslak), `event.test.tsx` (harita adları ve durumları, klavye gezinmesi, tutma özeti ve bırakma, 409 → uyarı +
  tazelenen harita + düşen seçim, adet ve kontenjan, yayımda değil), `resource.test.tsx` (48 adım, dolu/kesişme, en
  az/en çok, hizalı tutma ve 409 → tazelenen program). Ortak `test-utils.tsx` (`installServer`, sabit veriler,
  `discoverHandlers`, `problem`).
* Playwright: `discover.spec.ts` (ekilen etkinlik ve oda keşfette, süzgeç URL'de, harita 6 yer, ok tuşları ve boşluk,
  axe 0), `hold.spec.ts` (iki bağlam aynı yere aynı anda `Tut` → tam biri `hold-summary`, öbürü `INV-BUS-0011` uyarısı
  ve `tutulmuş` yer; kazanan bırakınca yer boşalır; adetli bölüm 3 adet ve kalan 17; zaman aralığı 10:00–12:00 tutma,
  ikinci müşteri 12:00–14:00, ilkinin eski programla 12:30–13:30 isteği `INV-BUS-0013` ve program tazelenir).
  `seed.ts`: `Seed.forLoggedIn(page)` XSRF çerezinden başlık, `hall`/`room`/`publishedEvent`.
* inventory: `ResourceServiceTest` (+2: imleçli sayfa, kapalı dışarıda, `rentable`), `ResourceControllerWebTest` (+2),
  `ResourceApiIT` (gerçek PostgreSQL ve Keycloak: sayfalar, kapalı yok, `rentable`, `limit=101` → 400).

### Sonuçlar

* İyi, çünkü üç ayırma türü tek akışta ve klavyeyle, ekran okuyucuyla kullanılabiliyor; 409 sunucunun sözüyle anlatılıyor
  ve harita hemen tazeleniyor (yarış Playwright'ta).
* İyi, çünkü sözleşme yalnızca genişledi (yeni uç), istemci tipleri üretildi, eski istemciler etkilenmedi.
* Kötü, çünkü keşfet sayfası her etkinliğin kaynağını ayrıca ister (sayfa başına en çok 20 istek, aynı kaynak bir kez,
  5 dk önbellek). Kabul: liste küçük; sözleşmeye bölüm türü eklemek ya da arama servisi gerekirse ayrı karar.
* Kötü, çünkü süzgeçler yalnızca yüklenmiş sayfalara uygulanır: "Daha fazla" tıklanmadan sonraki sayfadaki eşleşme
  görünmez. Kabul: öğretici veri küçük; sunucu süzgeci gerekirse ayrı karar.
* Kötü, çünkü tutma sayfa yenilenince ekrandan kaybolur (sunucuda sürer, süresi dolunca düşer). step-17.4 ödeme akışıyla
  birlikte saklama kararı verir.
* Kötü, çünkü müşteri JS'i 430 → 467 kB (147 kB gzip). Bütçe step-17.6.

### Doğrulama

Yerelde (2026-12-26, Node 26.15.0, pnpm 12.31.0, Gradle 9.9.4, JDK 25):

| Deney | Sonuç |
|---|---|
| inventory-service `./gradlew build` (Spotless, Checkstyle, Error Prone/NullAway, ArchUnit, birim, entegrasyon, kapsam, PIT) | 249 birim, 31 ArchUnit, 22 sözleşme testi yeşil; 295 entegrasyon testinin 294'ü geçti, `SecurityBaselineIT.warmupRunsBeforeReadiness` yerelde HEAD'de de düşüyor (kır ve gör 12; CI'da kind yok, geçer); Spotless/Checkstyle/Error Prone/NullAway temiz |
| `ResourceServiceTest` 6/6, `ResourceControllerWebTest` 10/10 (yeni liste testleri dahil), `ResourceApiIT` 2/2 (gerçek PostgreSQL ve Keycloak) | Geçti |
| `updateOpenApi` → `openapi.yaml` +78 satır (`listResources`, `ResourcePageResponse`); `pnpm generate` → `inventory.ts` +63; `openapi-breaking.sh` (oasdiff v1.45.0, eski sözleşmeler HEAD'den) | Hiçbir serviste kırıcı değişiklik yok |
| `web/`: `biome ci` 92 dosya, `tsc` 6 paket, Vitest müşteri 22 test / 6 dosya (13,8 s), workspace toplam 37, `vite build` | Hepsi yeşil; müşteri 467 kB JS (147,6 kB gzip) + 14,8 kB CSS; sağlayıcı 435 kB |
| Vitest: iki müşteri aynı yeri ister (msw: ilk `POST /holds` 409 `INV-BUS-0011`, sonraki `GET /slots` yer `HELD`) | Uyarı "Seçimin tazelendi: A sırası 1 numaralı yer az önce tutuldu.", `data-error-code=INV-BUS-0011`; yer `tutulmuş` ve `aria-disabled`; seçim "Henüz yer seçmedin." |
| Vitest: klavye — `ArrowRight`, `ArrowDown`, `End`, `Home`, `ArrowUp` | Odak A2 → B2 → B3 → B1 → A1; tabloda tek `tabIndex=0` |
| Vitest: zaman aralığı — 10:00–11:00 tutma `occupiedUntil` 11:30 | 10:00 ve 11:00 kapalı, 11:30 açık; 09:00→12:00 "Aralık dolu bir adımı kesiyor."; 13:00→13:30 "13:00 – 14:00 (60 dk), ₺400,00"; 8:00→17:00 "En çok 480 dakika" |
| Kır ve gör: `div role="grid"/"row"/"gridcell"` | Biome `useSemanticElements` + `useFocusableInteractive` 12 hata; `<table role="grid">` → `noNoninteractiveElementToInteractiveRole`, `td aria-selected` → `useAriaPropsSupportedByRole`; düz `table`/`th`/`td` + `button aria-pressed` ile temiz |
| Kır ve gör: msw'de özel işleyici ortak işleyicilerden sonra | İlk eşleşen kazanır: 409 testinde tazelenen harita gelmedi, program testinde `cell(14)` kapanmadı (5 s zaman aşımı); özel işleyiciler öne alındı |
| Kır ve gör: test yardımcısının adı `useServer` | Biome `useHookAtTopLevel` ("hook" sanıldı); `installServer` |
| Kır ve gör: 48 adım düğmesinde `getByRole("button", {name: /^10:00/})` | Her sorgu 48 erişilebilir ad hesaplar: test 5 s'de zaman aşımı; `button[data-index]` seçicisi ile 0,9 s |
| Kır ve gör: Testing Library varsayılan 1 s `findBy*` | Dosyanın ilk (soğuk) testi haritayı 1 s içinde bulamadı, düştü; `asyncUtilTimeout: 5000`, `testTimeout: 20 s` |
| Kır ve gör: `useResource(event.data?.resourceId ?? "")` | `enabled: id !== ""` kaldırılınca `event.test.tsx` 6/6 yine geçti: testler bunu yakalamıyor. Koruma, etkinlik yüklenmeden boş kimlikle istek atmamak için önlem olarak kalır |
| Kır ve gör: `Resource & { rental: NonNullable<…> }` daraltması | `rental?: … \| null` kesişimle daralmaz (`undefined` atanamaz); `rental` ayrı prop |
| Kır ve gör: `ResourceServiceTest` sayfa sırası | Sabit saatle UUID v7 aynı milisaniyede rastgele sıralı: test sıraya değil kümeye bakar |
| Kır ve gör: `ResourceApiIT` üç açık kaynak varsaydı | Taze veritabanında iki açık (biri kapalı): `limit=1` ile imleç doğrulanır |
| Kır ve gör: inventory entegrasyon testleri kind düğümleri `docker pause` ile dururken | `SecurityBaselineIT.warmupRunsBeforeReadiness` 0 istek: kind `127.0.0.1:8180`'i eşler, duraklatılmış düğüme giden ısınma token isteği (`localhost:8180`) 30 s asılı kalıp kesilir ("Warmup abandoned"); değişiklik olmadan (HEAD) da aynı; ortam bulgusu, CI'da yok |
| Kır ve gör: yeni web testleri bir Javadoc ile `@Test`'i arasına girdi | `-Werror` dangling doc comment; blok Javadoc'un üstüne alındı |
| Kır ve gör: Sonar S5845 (`assertThat(v).isEqualTo(String)` `hasPathSatisfying` içinde) | Kalite kapısı düştü, CI'ın kalan işleri atlandı; `extractingPath` |
| Kır ve gör: Playwright'ta rakamlardan oluşan `q` | TanStack Router `q=%22…%22` (JSON tırnak); testte harf önekli metin |
| Kır ve gör: yarış testinde `outcomes.sort()` sonra indeks | Yerinde sıralama kazananı kaybeden yaptı; ilk koşu düştü, retry geçti; sıralamadan önce okunur |
| Kır ve gör: iptal rozeti `text-destructive` 12 px `bg-secondary` üstünde | axe 4,37 < 4,5 (CI'da iptal edilmiş etkinlikler listede); `text-red-800`/`bg-red-50` |
| Kır ve gör: `Badge` metin rengi belirtmiyordu | Seçili bölüm düğmesinin içinde beyaz metin açık zeminde (axe 1,04); `text-secondary-foreground` |
| Playwright `discover.spec.ts` 1, `hold.spec.ts` 3 (compose, CI e2e işi) | 4/4 geçti (`b8b4db7`); yarış 7,0 s, adet 3,0 s, zaman aralığı 5,0 s, keşfet ve axe 6,8 s |
| CI `b8b4db7` (koşu 52066780913) | Tüm işler yeşil: inventory entegrasyon testleri (`warmupRunsBeforeReadiness` dahil), dokuz imaj, compose e2e (Java 53 s, Playwright 11/11 18,4 s), smoke, kind, Sonar kapısı; yeşile kadar 4 koşu düştü (kır ve gör 13-17 ve Biome biçimi) |
| Ekran okuyucu | Yerlerin adı, durumu, fiyatı erişilebilir adla (`getByRole`) ve axe ile doğrulandı; gerçek ekran okuyucuyla (NVDA, VoiceOver) denenmedi |

## Seçeneklerin Artı ve Eksileri

### Inventory'ye kaynak listesi ucu (seçilen)

* İyi, çünkü veri sahibinde kalır; sayfalama ve yetki var olan desenle (ADR-0011, `hasRole('CUSTOMER')`).
* İyi, çünkü sağlayıcı paneli (step-17.5) de aynı ucu kullanır (kendi kaynakları).
* Kötü, çünkü liste `closedAt` dışında süzgeç bilmez; `rentable` tek ek parametre.

### Etkinliklerden türetmek

* İyi, çünkü sözleşme değişmez.
* Kötü, çünkü etkinliği olmayan kiralık kaynak görünmez; keşfet eksik kalır.

### Süzgeçler istemcide ve URL'de (seçilen)

* İyi, çünkü paylaşılabilir ve geri tuşuyla geri alınır (ADR-0095), sözleşme değişmez, anında tepki.
* Kötü, çünkü yalnızca yüklenmiş sayfalara uygulanır.

### Süzgeçler sunucuda

* İyi, çünkü büyük katalogda doğru sonuç ve az veri.
* Kötü, çünkü metin araması için indeks ve sözleşme işi; bu adımın öğrenme hedefi ön yüz.

### `<table>` + `aria-pressed` düğmeler (seçilen)

* İyi, çünkü yerleşik anlam: satır başlığı, hücre, düğme; ekran okuyucu "Sıra A, yer 1, boş, ₺750,00, basılı değil"
  okur; axe ve Biome temiz.
* İyi, çünkü seçili durum `aria-pressed`, kapalı durum `aria-disabled` (odaklanabilir kalır, neden kapalı olduğu adda).
* Kötü, çünkü klavye gezinmesi elle (`useRovingGrid`); tarayıcı tabloda ok tuşlarını kendi yönetmez.

### `div role="grid"` (WAI-ARIA grid)

* İyi, çünkü grid deseni çok hücreli seçim için tasarlandı (`aria-selected`, `aria-multiselectable`).
* Kötü, çünkü Biome yerleşik öğeyi ister (`useSemanticElements`); `table role="grid"` ise etkileşimsiz öğeye etkileşimli
  rol sayılır. Aynı deneyim yerleşik öğelerle sağlanınca ARIA'nın birinci kuralı (ARIA kullanma) geçerli.

### Tutma özeti sayfada (seçilen)

* İyi, çünkü bağlam kaybolmaz; bırakma ve tazeleme aynı ekranda.
* Kötü, çünkü sayfa yenilenince kaybolur; step-17.4 saklamaya karar verir.

## Daha Fazla Bilgi

* [ADR-0095](0095-web-on-yuzu-react-ve-bff.md) ön yüz yığını ve BFF; [ADR-0096](0096-web-bff-ve-on-yuz-calisma-alani.md)
  iskelet; [ADR-0011](0011-rest-api-kurallari.md) cursor sayfalama (`limit`/`after`); [ADR-0032](0032-koltuk-tutma-redis-ve-tablo-yedegi.md)
  slot tutma ve `INV-BUS-0011`; [ADR-0034](0034-genel-rezervasyon-modeli.md) üç ayırma türü; [ADR-0036](0036-kaynak-zaman-araligi-ve-cakisma.md)
  kaynağın zaman aralığı ve hazırlık süresi; [ADR-0037](0037-dogrudan-aralik-tutmasi.md) doğrudan aralık tutması;
  [ADR-0040](0040-havuzdan-adet.md) ayakta bölüm ve adetli tutma; [ADR-0016](0016-hata-modeli-problemdetail.md) hata gövdesi;
  [ADR-0017](0017-i18n-hata-mesajlari.md) mesajlar kullanıcının dilinde.
* [WAI-ARIA APG: Grid pattern](https://www.w3.org/WAI/ARIA/apg/patterns/grid/) ve [Keyboard navigation inside
  components (roving tabindex)](https://www.w3.org/WAI/ARIA/apg/practices/keyboard-interface/#kbd_roving_tabindex);
  [Using ARIA: first rule](https://www.w3.org/TR/using-aria/#rule1); [`aria-pressed`](https://developer.mozilla.org/en-US/docs/Web/Accessibility/ARIA/Attributes/aria-pressed).
* Biome kuralları: [`useSemanticElements`](https://biomejs.dev/linter/rules/use-semantic-elements/),
  [`noNoninteractiveElementToInteractiveRole`](https://biomejs.dev/linter/rules/no-noninteractive-element-to-interactive-role/),
  [`useAriaPropsSupportedByRole`](https://biomejs.dev/linter/rules/use-aria-props-supported-by-role/),
  [`useHookAtTopLevel`](https://biomejs.dev/linter/rules/use-hook-at-top-level/).
* [TanStack Router: search params ve `validateSearch`](https://tanstack.com/router/latest/docs/framework/react/guide/search-params);
  [TanStack Query: `useInfiniteQuery`](https://tanstack.com/query/latest/docs/framework/react/reference/useInfiniteQuery),
  [`useQueries`](https://tanstack.com/query/latest/docs/framework/react/reference/useQueries),
  [query invalidation](https://tanstack.com/query/latest/docs/framework/react/guides/query-invalidation).
* [msw: request handler sırası](https://mswjs.io/docs/concepts/request-handler) (ilk eşleşen kazanır);
  [Testing Library `configure` ve `asyncUtilTimeout`](https://testing-library.com/docs/dom-testing-library/api-configuration/);
  [Playwright: `BrowserContext`](https://playwright.dev/docs/api/class-browsercontext), [`APIRequestContext`](https://playwright.dev/docs/api/class-apirequestcontext).
* İzlenen: sözleşmeye bölüm türü ya da arama servisi (keşfet büyürse); tutmanın saklanması (step-17.4); JS bütçesi
  (step-17.6).
