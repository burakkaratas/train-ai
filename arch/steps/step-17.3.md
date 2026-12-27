# step-17.3: Müşteri: keşfet ve seçim (üç ayırma türü, tutma)

**Konu:** Müşteri uygulamasının ilk gerçek ekranları: keşfet (yayımlanmış etkinlikler ve kiralık kaynaklar; arama, tarih,
tür süzgeci URL'de), etkinlik sayfası (yer seçimli bölümde sıra × yer haritası, ayakta bölümde adet), kaynak sayfası
(adımlara hizalı zaman aralığı), tutma ve 409'da tazelenen seçim; inventory'ye kaynak listesi ucu.
**ADR:** [ADR-0097](../adr/0097-musteri-kesfet-ve-secim.md). **Issue:** #70.
**Önceki:** [step-17.2](step-17.2.md). **Sonraki:** [step-17.5](step-17.5.md) (#72, sağlayıcı paneli; step-17.4'ten önce yapıldı).

## Bu adımda ne yaptık?

Önce tarama: inventory'de etkinlik listesi (`limit`/`after`, ADR-0011), bölüm yerleri (`/slots`), kontenjan
(`/availability`), kaynak programı (`/schedule`, `occupiedUntil` hazırlık süresini içerir) ve üç tutma ucu hazır; eksik
olan tek şey kaynak listesiydi. Ön yüzde iskelet (ADR-0096), `openapi-fetch` istemcisi, i18n, `Button`/`Card`/`AppShell`
vardı.

1. **inventory-service:** `GET /api/v1/resources?limit&after&rentable` (açık kaynaklar, `id` sırası, `next` imleci,
   `rentable=true` yalnızca kiralama koşulu olanlar). Port `ResourceRepository.findOpenAfter`, JPQL `findOpen`/
   `findOpenAfter`, `ResourceQueries.list`, `ResourceController.listResources`, `ResourcePageResponse`. Birim ve web
   testleri, `ResourceApiIT`; `openapi.yaml` yeniden üretildi, tipler üretildi, oasdiff kırıcı değişiklik yok.
2. **Müşteri uygulaması:** rotalar `/` (Keşfet), `/events/$eventId` (`?section=`), `/resources/$resourceId` (`?day=`);
   `inventory.ts` sorgu ve mutasyon kancaları; `search.ts` URL doğrulayıcıları; `lib/format.ts` (`Intl`), `lib/range.ts`
   (adımlar, yarı açık kesişim, `checkRange`).
3. **Bileşenler:** `DiscoverFilters`, `EventCard`, `ResourceCard`, `SeatMap` (+ `useRovingGrid`), `QuantityPicker`,
   `TimeRangeGrid`, `HoldSummary`, `ProblemAlert`; `packages/ui`'a `Alert`, `Badge`, `Input`; `packages/i18n`'e
   `discover`, `event`, `range`, `hold`, `problem` anahtarları (tr/en).
4. **Testler:** Vitest 22 (msw, uygulama düzeyinde: süzgeçler, harita, klavye, tutma, 409, adet, zaman aralığı; `range` ve
   `search` saf testleri); Playwright `discover.spec.ts` ve `hold.spec.ts` (iki tarayıcı yarışı, adet, zaman aralığı ve
   409), veri web-bff üzerinden `Seed` ile.

## Öğrenilecekler

### Tür nereden bilinir?

`EventResponse` bölüm türünü taşımaz. Tür, kaynağın bölümlerinden okunur: `standing` bölüm adetli, sıraları olan bölüm
yer seçimli; `rental` dolu kaynak zaman aralığı. Keşfet, sayfadaki etkinliklerin kaynaklarını `useQueries` ile bir kez
ister ve 5 dakika önbellekte tutar. Sözleşmeyi genişletmek yerine istemcide türetildi; katalog büyürse ayrı karar.

### Erişilebilir yer haritası

ARIA'nın birinci kuralı: yerleşik öğe aynı anlamı veriyorsa rol ekleme. `div role="grid"` Biome'da 12 hata verdi,
`table role="grid"` de reddedildi; düz `table` (satır başlığı `th scope="row"`) ve her yer için `button` ile
`aria-pressed` (seçili), `aria-disabled` (tutulmuş/satılmış ya da üst sınır doldu; odaklanabilir kalır, neden adda) ve
`aria-label="Sıra A, yer 1, boş, ₺750,00"` yeter. Klavye: tek sekme durağı, ok tuşları/Home/End hücreler arasında
(roving tabindex, `useRovingGrid`). Seçim sayısı `aria-live="polite"` satırında.

### Yarım açık aralıklar

Program kayıtları `[startsAt, occupiedUntil)`; adım `[start, end)`. Kesişim `a < d && c < b`: 10:00–11:00 tutma,
hazırlıkla 11:30'a kadar dolu → 10:00 ve 10:30 ve 11:00 adımları kapalı, 11:30 açık. Sunucu kuralları (en az/en çok,
INV-VAL-0024; kesişme INV-BUS-0013) istemcide `checkRange` ile önceden denetlenir, ama son söz sunucunun: eski programla
atılan istek 409 alır, program tazelenir.

### 409'u kim anlatır?

Sunucunun `detail`'i kullanıcının dilinde gelir (ADR-0016, `Accept-Language`). Ön yüz onu "Seçimin tazelendi:" önekiyle
`role="alert"` içinde gösterir, `onSettled` ile ilgili sorguyu tazeler; tazelenen haritada artık boş olmayan seçimler
düşer. Böylece "hangi yer alındı" bilgisi tek yerde (sunucuda) kalır.

## Kendin dene

Node 26 ve pnpm kurulu; Docker açık (inventory entegrasyon testi PostgreSQL ve Keycloak container'ı açar):

```bash
# inventory: yeni uç
cd inventory-service
./gradlew test --tests '*ResourceServiceTest' --tests '*ResourceControllerWebTest'
./gradlew integrationTest --tests '*ResourceApiIT'
./gradlew updateOpenApi && git diff --stat src/main/openapi/openapi.yaml      # sapma yoksa boş

# ön yüz
cd ../web
pnpm run generate && git status --short packages/api-client/src/generated     # sapma yoksa boş
pnpm exec biome ci . && pnpm -r typecheck
pnpm --filter @reservation/customer test                                      # 22 test, 6 dosya
pnpm -r build

# kırıcı değişiklik denetimi (oasdiff Docker imajı; eski sözleşmeler HEAD'den depo içine)
cd .. && for c in */src/main/openapi/openapi.yaml; do git cat-file -e "HEAD:$c" 2>/dev/null && mkdir -p ".oas-base/$(dirname "$c")" && git show "HEAD:$c" > ".oas-base/$c"; done
.github/scripts/openapi-breaking.sh .oas-base && rm -rf .oas-base

# compose ile tarayıcıda (imajlar: ./gradlew bootBuildImage inventory-service ve web-bff'te; ya da CI e2e işi)
cd infra && docker compose -f compose.yaml -f compose.apps.yaml up -d --wait
# http://localhost:8088/ → orhan / test → Keşfet; sağlayıcı olarak etkinlik ekmek için Playwright Seed ya da backoffice
cd ../web && WEB_URL=http://localhost:8088 pnpm run e2e -- discover hold
```

Geliştirme: `cd web && pnpm --filter @reservation/customer dev` (Vite 5173; `/api` ve giriş yolları 8088'deki web-bff'e).
Ekran okuyucuyla (NVDA/VoiceOver) etkinlik sayfasında Tab ile haritaya gel, ok tuşlarıyla dolaş: "Sıra 1, yer 2, boş,
₺750,00, düğme, basılı değil"; Boşluk ile seç → "basılı".

## Kır ve gör

Hepsi bu adımda gerçekten koşuldu (2026-12-26 ve 27); sonuçlar ADR-0097'nin Doğrulama tablosunda:

1. **`div role="grid"/"row"/"gridcell"` ile harita:** Biome `useSemanticElements` ve `useFocusableInteractive` 12
   hata ("`<table>`, `<tr>`, `<td>` kullan"). `<table role="grid">`: `noNoninteractiveElementToInteractiveRole`;
   `td aria-selected`: `useAriaPropsSupportedByRole`. Düz `table`/`th`/`td` ve `button aria-pressed` ile temiz; klavye
   gezinmesi aynı.
2. **msw işleyici sırası:** 409 testinde özel `GET /slots` işleyicisi ortak işleyicilerden *sonra* verildi; msw ilk
   eşleşeni çalıştırdığından harita hiç "tutulmuş" olmadı, program testinde `cell(14)` kapanmadı ve test 5 s'de zaman
   aşımına uğradı. Hata ayıklama testi (istek günlüğü dosyaya) sırayı gösterdi; özel işleyiciler öne alındı.
3. **`useServer` adlı test yardımcısı:** Biome `useHookAtTopLevel` ("use" ile başlayan her şey hook sayılır);
   `installServer`.
4. **48 adım düğmesinde rol sorgusu:** `getByRole("button", { name: /^10:00 – / })` her çağrıda 48 erişilebilir ad
   hesaplar; zaman aralığı testi 5 s'de düştü. `button[data-index="20"]` seçicisiyle test 0,9 s.
5. **Testing Library'nin 1 s `findBy*` süresi:** dosyanın ilk (soğuk) testi kimlik → etkinlik → kaynak → harita zincirini
   1 s içinde tamamlayamadı, `findByRole("table")` düştü; `configure({ asyncUtilTimeout: 5000 })` ve Vitest `testTimeout`
   20 s.
6. **`useResource`'tan `enabled: id !== ""` kaldırıldı:** `event.test.tsx` 6/6 yine geçti, yani testler bunu yakalamıyor.
   Koruma, etkinlik yüklenmeden boş kimlikle istek atmamak için önlem olarak kaldı.
7. **`Resource & { rental: NonNullable<Resource["rental"]> }`:** `rental?: … | null` kesişimle daralmıyor
   (`undefined` atanamaz, TS2322); `rental` ayrı prop olarak geçildi.
8. **`ResourceServiceTest` sayfa sırası:** sabit saatle üretilen UUID v7'ler aynı milisaniyede rastgele sıralı; "ilk
   sayfa birinci ve ikinci" varsayımı düştü. Test artık sayfa boyutlarına, `next == son öğe` ilişkisine ve kümeye bakar.
9. **`ResourceApiIT` üç açık kaynak varsaydı:** taze veritabanında iki açık kaynak (üçüncüsü kapatılmış) → `?limit=2`
   `next` null; `limit=1` ile imleç doğrulandı.
10. **Yeni web testleri bir Javadoc ile `@Test`'in arasına eklendi:** `-Werror` ile `dangling doc comment`; blok
    Javadoc'un üstüne taşındı.
11. **`lowestPrice` beklentisi 750:** kartta "₺300,00'den" (ayakta bölüm daha ucuz); test düzeltildi, kart doğru.
12. **Inventory entegrasyon testleri kind duraklatılmışken:** Keycloak testcontainer'ı 8180'i alabilsin diye kind düğümleri
    `docker pause` edilir; ama kind de `127.0.0.1:8180`'i eşlediğinden ısınmanın (`ReadinessWarmup`) `localhost:8180`'e
    attığı token isteği duraklatılmış düğüme gidip 30 s asılı kaldı, kesildi: `warmupRunsBeforeReadiness` 0 istek gördü.
    Değişiklik olmadan (HEAD) da aynı sonuç; 294/295 geçti. CI'da kind bu işte yok, test orada geçer.
13. **Sonar S5845:** `hasPathSatisfying("$.errorCode", v -> assertThat(v).isEqualTo("PLT-VAL-0001"))` "farklı türleri
    karşılaştırma" sayıldı (`v` bir assert nesnesi), kalite kapısı düştü ve Sonar zincirin başında olduğu için CI'ın
    kalan tüm işleri atlandı; `extractingPath("$.errorCode").isEqualTo(...)`.
14. **Rakamlardan oluşan arama metni URL'de:** `?q=1798346631163` beklenirken TanStack Router `q=%221798346631163%22`
    yazdı: değer JSON olarak serileştirilir, sayı gibi görünen metin tırnaklanır (türü korunsun diye). Uygulama doğru
    çalışır (geri okununca metin); Playwright testi harf önekli metin kullanır.
15. **`outcomes.sort()` yerinde sıralar:** yarış testinde kazanan/kaybeden sıralanmış diziden okundu, "kaybeden" hep ilk
    sayfa oldu; ilk koşuda ilk sayfa kazanınca test kazananın ekranında uyarı aradı (snapshot: "Tutuldu" özeti var,
    uyarı yok). Sonuç sıralamadan önce okunur; retry'da şans eseri geçmişti.
16. **axe renk kontrastı:** "İptal edildi" rozeti `text-destructive` (#e7000b) `bg-secondary` (#f5f5f5) üstünde 12 px:
    4,37 < 4,5 (CI'da Java e2e iptal edilmiş etkinlikler bıraktığı için keşfette göründü; yerelde iptal edilmiş etkinlik
    yoktu). Rozet koyu kırmızı metin ve açık zemin (`text-red-800`/`bg-red-50`, 12:1) oldu. oklch tema rengini elle
    sRGB'ye çevirince 4,83 çıkmıştı: tarayıcının gamut kırpması farklı, ölçüme axe'in hex değeriyle güvenilir.
17. **Rozet metin rengini miras alıyor:** seçili bölüm düğmesi (`bg-primary text-primary-foreground`) içindeki "Yer seçimli"
    rozeti `bg-secondary` zeminde beyaz metin: axe 1,04. `Badge` kendi `text-secondary-foreground`'ını taşır. Yerel
    Vitest'te renk yok, bu ancak tarayıcıda axe ile görülür (ADR-0095'in "axe CI'da" kararının gerekçesi).

**CI sonucu:** `b8b4db7` (koşu 52066780913) tümüyle yeşil: compose e2e'de Java (53 s) ve Playwright 11/11 (18,4 s; yarış,
adet, zaman aralığı, keşfet ve axe dahil), smoke, kind, Sonar kapısı. Yeşile kadar 4 koşu düştü: Sonar S5845, üç
Playwright hatası, Biome biçimi, rozet kontrastı. Gerçek ekran okuyucuyla deneme yapılmadı; erişilebilir adlar ve axe
doğrulandı.
