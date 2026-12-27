# step-17.5: Sağlayıcı paneli: raporlar, etkinlik ve kaynak yönetimi

**Konu:** Sağlayıcının gelir, huni ve doluluk raporları (dönem, `asOf`, ipucu, tablo); etkinlik (taslak, yayınla, ertele,
iptal) ve kaynak (üç ayırma türü, kapat) ekranları; inventory'de `mine=true` ile kendi listesi.
**ADR:** [ADR-0098](../adr/0098-saglayici-paneli.md). **Issue:** #72.
**Önceki:** [step-17.3](step-17.3.md); step-17.4 (#71, müşteri ödemesi) sonraya kaldı, bu adım ona bağlı değil.
**Sonraki:** [step-17.4](step-17.4.md) (#71).

## Bu adımda ne yaptık?

Önce tarama: rapor uçları (`revenue`, `funnel`, `occupancy`; kapsam token'dan, `asOf`), etkinlik ve kaynak komutları
(`If-Match`) hazırdı. Eksik olan, sağlayıcının yalnızca kendi kayıtlarını (taslak, iptal, kapatılmış dahil) listelemesiydi.

1. **inventory-service:** `GET /events?mine=true` ve `GET /resources?mine=true` (sahip token'dan, yeniden eskiye),
   `listOwned`, `findOwnedBefore`; V14: `event (provider_id, id)` ve `resource (owner_id, id)` indeksleri.
2. **Sağlayıcı uygulaması:** yedi rota, `inventory.ts` ve `reporting.ts` kancaları, `RevenueChart`, `BarTable`, `AsOf`,
   formlar (`lib/drafts.ts` metin durumunu gövdeye çevirir), rol kapısı düzende.
3. **Ortak paketler:** biçimleyiciler `i18n`'e, `ProblemAlert` `ui`'a taşındı; `ConfirmDialog`, `Field`, `NativeSelect`;
   `Problem.errors` tipi düzeltildi.
4. **Testler:** Vitest 21 (sağlayıcı), Playwright `provider-manage.spec.ts` 3, inventory birim, web, plan ve sahiplik.

## Öğrenilecekler

### Kapsam nereden gelir?

`mine=true` "benimkiler" der, "benim" kim olduğunu söylemez: onu token söyler. `providerId=...` göndermek hiçbir şeyi
değiştirmez (inventory okumaz) ya da 403 alır (reporting, `RPT-BUS-0001`). Tarayıcıdaki rol kapısı yalnızca yol gösterir.

### Silinen indeksin dönüşü

V11 `event_provider_id_idx`'i kullanan sorgu olmadığı için silmişti. V14 onu `(provider_id, id)` olarak getirir: ikinci
sütun sıralamayı da verir. PostgreSQL sahibin satırlarını sondan okur (`Index Scan Backward`) ve `LIMIT`'te durur.

### Yazdığını görme

Rapor okuma modeli geriden gelir (ADR-0078). Komutun yanıtı sahip servisten gelen yeni hâldir; `setQueryData` ile
detay önbelleğine yazılır, ekran rapora bakmaz. `If-Match` ekranda görülen sürümü taşır: araya giren değişiklikte 412
gelir, etkinlik yeniden okunur ve karar yeniden kullanıcınındır.

### Erişilebilir grafik

Sütunların her biri bir `button`: ipucu fareyle de odakla da açılır, adında gün ve sayılar var, tek sekme durağı ve ok
tuşları. Yatay çubuklar bir `table`'ın içinde: sayı metin, çubuk süs. İki para birimi iki grafiktir; tek eksende iki
ölçek yanlış karşılaştırma yaptırır.

## Kendin dene

```bash
cd inventory-service
./gradlew test --tests '*EventServiceTest' --tests '*ResourceServiceTest' --tests '*ControllerWebTest'
./gradlew integrationTest --tests '*OwnershipIT' --tests '*EventQueryPlanIT'     # Docker gerekir

cd ../web
pnpm install && pnpm exec biome ci . && pnpm -r typecheck
pnpm --filter @reservation/provider test                                          # 21 test, 4 dosya

# compose açıkken tarayıcıda: http://localhost:8088/provider/ → orhan / test
WEB_URL=http://localhost:8088 pnpm run e2e -- provider
```

İki pencerede `orhan` ve `zeynep` ile gir: listeler ve raporlar ayrı. Raporda sekmeyle grafiğe gel, ok tuşlarıyla günleri
gez.

## Kır ve gör

Hepsi bu adımda koşuldu (2026-12-27):

1. **`mine` sahibini istekteki `providerId`'den alsın** (`EventController`): `OwnershipIT.mineListsOnlyTheRequestersOwn…`
   düştü: zeynep, orhan'ın kimliğini yazınca onun taslağını gördü.
2. **Rapor kapsamı istemciden** (`ReportScope.of` isteneni kabul etsin): `AnalyticsReportIT.theScopeIsTheBookingReportsScope`:
   403 beklenirken 200.
3. **V14'te etkinlik indeksi yok:** `EventQueryPlanIT`: `Index Scan Backward using event_pkey … Filter: (provider_id = $1)`;
   PostgreSQL herkesin etkinliklerini gezip süzer (maliyet 1758).
4. **Raporda `providerId` gönderilsin** (`reporting.ts`): "istek dönemi taşır, sağlayıcı kimliğini taşımaz" düştü.
5. **`If-Match` yok:** "yayınlama görülen sürümle gider": `expected null to be '"0"'`.
6. **Komutun yanıtı önbelleğe yazılmasın:** 4 test düştü; kaydedilen taslak ve yeni durum ekranda yok.
7. **Hatada yeniden okuma yok:** 412 testinde durum eski ("Taslak") kaldı.
8. **Rol kapısı yok:** müşteri sayfayı açtı, istekler gitti (msw "without a matching request handler").
9. **`mine` gönderilmesin:** liste testi düştü (`'?limit=20'`).

Deneyin kendisi de yanıltabilir: arka uç betiği ilk koşuda `gradlew.bat`'ı bulamadı, üç deney de "çıkış 1" verdi ama hiçbir
test koşmamıştı. Yalnızca çıkış koduna değil, düşen testin adına ve iletisine bakılır.

**CI'da bulunan:** Sonar S2871: `[...currencies].sort()` karşılaştırma fonksiyonu olmadan; kalite kapısı düştü, kalan işler
atlandı. `localeCompare` ile.

İkinci koşuda (`53191e8`) Playwright iki hata buldu; Vitest ve yerel axe görmemişti:

* **Kırmızı düğmenin fare üzerindeki rengi:** "Yayınla"ya basınca yerine "Etkinliği iptal et" geldi, fare üstünde kaldı;
  `bg-destructive/90` açık zeminle karışınca kontrast 4,3 (axe, sınır 4,5). `hover:bg-red-700`: koyulaşır.
* **İki dönem birden seçili:** TanStack `Link` etkin bağlantıya `aria-current="page"`'i kendisi yazar (elle verilen `"true"`
  ezildi) ve aramayı alt küme olarak karşılaştırır: "Son 30 gün"ün boş araması `?days=7`'nin de alt kümesi. Vitest'e
  eklenen denetim önce `['page', 'page', null]` ile düştü; `activeOptions={{ exact: true }}` ile yalnızca seçilen işaretli.

**CI sonucu:** `2294ae5` (koşu 52125307933) yeşil: Playwright 14/14, smoke, kind, Sonar kapısı.
