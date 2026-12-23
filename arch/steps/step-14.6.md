# step-14.6: önceden hesaplama

**Konu:** gelir, doluluk ve huni raporları. Hangi rapor ham tablodan, hangisi materialized view'dan okunur: tekrara
dayanıklı toplama artımlı MV'de, toplam ve birleştirme dakikada bir yenilenen MV'de, dönemi istek veren hesap ham
sorguyla. Doluluğun verisi inventory'den: satış olayına satılan, yeni katalog topic'i.
**ADR:** [ADR-0083](../adr/0083-onceden-hesaplama-materialized-view.md). **Issue:** #29. **Önceki:**
[step-14.5](step-14.5.md). **Sonraki:** [step-14.7](step-14.7.md).

## Bu adımda ne yaptık?

Önce tarama. Olay tabloları ve tüketici 14.5'te hazır (ADR-0082); doluluk için ne pay ne payda var:

* booking'in olayı bölümü ve tutarı taşır, satılan birimi taşımaz: slot rezervasyonunda kaç slot, hangi bölümde
  bilinmiyor. Birim inventory'nin satışında (`Sale`).
* Kapasite hiçbir olayda yok: kaynak tanımı ve etkinliğin yayını inventory'nin kendi tablolarında.
* 14.5'in ADR'si `inventory.catalog`'u bu adıma bırakmıştı (tüketeni doluluk raporu).

**inventory-service** (üretici):

```text
SaleEvent (inventory.events)          + providerId  ["null", string]     etkinliğin ya da kaynağın sahibi
                                      + sold        ["null", SlotsSold | QuantitySold | RangeSold]
CatalogEvent (inventory.catalog)      RESOURCE_DEFINED   bölümler, kapasite, numaralı mı
  anahtar: kaynak ya da etkinlik       EVENT_PUBLISHED    etkinliğin son hali ve sürümü
                                       EVENT_RESCHEDULED
                                       EVENT_CANCELLED
```

* `BookingSaleService.confirm` satışın sahibini ve satılanı çözer (`SoldUnits`): slot'ları bölümlerine göre sayar,
  bulunamayan slot ya da sahip `INV-SYS-0003` (satış kaydı bozuk).
* `EventService` yayında, yayınlanmış etkinliğin saat değişikliğinde ve iptalde; `ResourceService` tanımda katalog
  olayı yazar (outbox, ADR-0075). Taslak yayınlanmaz.
* reporting için dört mesaj sözleşmesi: `inventory-service/src/contractTest/resources/contracts/reporting/`.

**reporting-service:**

```text
inventory.catalog ─► dim_resource_section (ReplacingMergeTree)  ─┐
                  ─► dim_event (ReplacingMergeTree(version))     ├─► occupancy_event_refresh ─► occupancy_event
inventory.events  ─► fact_sale (ReplacingMergeTree)             ─┘    REFRESH EVERY 1 MINUTE
                          │ aralık ─────────────────────────────────► kaynak doluluğu: ham sorgu, dakika kesişimi
payment.events    ─► fact_payment ─────────────────────────────────► revenue_daily_refresh ─► revenue_daily
booking.events    ─► fact_booking_status_change ── her INSERT'te ──► funnel_daily_insert ─► funnel_daily
                                                                       uniqExactState     (AggregatingMergeTree)
```

* Göçler V5–V10. Üç MV'de `DEFINER = CURRENT_USER SQL SECURITY DEFINER` (Öğrenilecekler, "MV kimin yetkisiyle").
* Refreshable MV'nin hedefi `as_of` taşır: yenilemenin gördüğü su seviyesi. Rapor bunu `asOf` olarak döner.
* Uç noktalar (`AnalyticsReportController`, OpenAPI'de):

```text
GET /api/v1/reports/revenue?from=2026-12-24&to=2026-12-26            gün, para birimi: net, alınan, iade
GET /api/v1/reports/funnel?from=2026-12-24&to=2026-12-26             durum başına rezervasyon
GET /api/v1/reports/occupancy/events/{eventId}                       bölüm: kapasite, satılan, oran
GET /api/v1/reports/occupancy/resources/{resourceId}?from=..Z&to=..Z  dolu dakika / dönemin dakikaları
```

* Kapsam rezervasyon listesindeki gibi (ADR-0081). Olmayan, yayınlanmamış, iptal edilmiş ya da başka sağlayıcının
  etkinliği 404 `RPT-BUS-0002`, ayırt edilmez.
* `infra/smoke/smoke.sh`: izin bekleme döngüsü zincirin son span'ini de bekler (Öğrenilecekler, "Sayı dolunca bitti
  sanmak").

## Öğrenilecekler

### Artımlı MV birleştirmeyi görmez

Artımlı MV INSERT edilen bloğu işler; kaynağın `ReplacingMergeTree` olması ona bir şey ifade etmez. Aynı tahsilatın iki
INSERT'i (yeniden yayın) hedefte iki kez toplanır: denemede 960, doğrusu 480. Sonra `OPTIMIZE TABLE fact_payment FINAL`
kaynağı tek satıra indirdi; hedef 960 kaldı. Hedefe yazılmış toplam geri alınamaz. Artımlı MV'ye `FINAL` de
yazılamaz: `MATERIALIZED VIEW cannot have PREWHERE, SAMPLE or FINAL` (Kır ve gör 11).

İki çıkış var: toplama tekrara dayanıklıysa artımlı MV doğru (huni: `uniqExactState` aynı rezervasyonu kaç kez görürse
görsün bir sayar; denemede tekrarlı veride MV = ham), değilse MV kaynağı baştan okumalı (refreshable MV, `FINAL` ile).

### Birleştirmeli MV yalnızca soldaki tabloyu dinler

Doluluk `dim_event ⋈ dim_resource_section ⟕ fact_sale`. Artımlı MV yalnızca `dim_event`'e eklemede tetiklenir:
etkinlik yayınlandığı an henüz satış yoksa hedefte 0 kalır, sonraki satışlar hedefi güncellemez; iptal (yeni sürüm) yeni
bir satır ekler ama eskisini silmez. Refreshable MV her dakika baştan hesaplar, hedefin içeriğini atomik olarak değiştirir.
Bedeli: rapor en çok bir dakika geride, yenileme tablo büyüdükçe pahalanır.

### MV kimin yetkisiyle

Huninin MV'si ilk koşuda booking olaylarının yazımını durdurdu: `reporting_ingest` kaynak tabloya SELECT yetkisi
istedi (`ACCESS_DENIED ... while pushing to view reporting.funnel_daily_insert`). Sunucunun
`default_materialized_view_sql_security` ayarı `DEFINER` gösteriyordu; yan tümcesiz MV yine de ekleyenin yetkisiyle
çalıştı. Çözüm yazarı genişletmek değil: MV sahibin yetkisiyle (`DEFINER = CURRENT_USER SQL SECURITY DEFINER`). Tüketici
hatayı bitmeyen beklemeyle yeniden denediği için (ADR-0082) olay kaybolmadı; ama sessizce bekledi, log WARN bile değil.
Gecikme metriği (14.9) bunu görünür kılacak.

### Tarih parametresi sunucunun dilinde

`@RequestParam LocalDate from` Türkçe yerelde `24.12.2026`'yı kabul etti: Spring biçim belirtilmeyen `LocalDate`'i
sunucunun yereline göre çözer. API'nin biçimi sunucunun diline bağlı olmamalı: `@DateTimeFormat(iso = ISO.DATE)`.
`Instant` her zaman ISO 8601; sorun yalnızca yerel tarih ve saat türlerinde.

### Sayı dolunca bitti sanmak

14.5'in CI'ında smoke iki kez düştü: "onay komutu aynı izde işlendi (booking)". İzin bekleme döngüsü "en az yedi
tüketici span'i" görünce çıkıyordu. İzde `booking.events process` dört kez var (saga ve notification, birden çok olay):
sayı, zincirin son adımı (booking'in onay komutu) Tempo'ya gelmeden yediyi geçiyordu. Döngü artık son span'i de bekler.
Sayıyla beklemek, sayının kimden geldiğini bilmeyi ister.

### RANGE doluluğunun paydası

Kaynağın açılış saatleri yok; payda dönemin bütün dakikaları. 24 Aralık'ın doluluğunda 18:00–20:00 kiralama 120, 23:00'te
başlayıp ertesi gün 01:30'da biten kiralama 60 dakika sayılır (yalnızca dönemdeki parçası): 180 / 1440 = %12,5. Gün başına
kırılım istenince `arrayJoin` ile günlere bölmek denendi (24'ü 180, 25'i 90), uç noktaya alınmadı: dönem tek sayı.

## Kendin dene

```bash
# Altyapı (Kafka, şema kayıt servisi, ClickHouse) ve servisler
docker compose -f infra/compose.yaml up -d --wait

# 1. Bir kaynak tanımla, etkinlik yayınla, rezervasyon aç ve öde (step-09'un akışı); sonra:
#    SELECT * FROM reporting.dim_event FINAL
#    SELECT section, units FROM reporting.fact_sale FINAL
#    SYSTEM REFRESH VIEW reporting.occupancy_event_refresh      -- admin ile; yoksa bir dakika bekle
#    SELECT section, capacity, sold FROM reporting.occupancy_event
TOKEN=$(curl -s -d grant_type=password -d client_id=reservation-dev-cli -d username=orhan -d password=orhan \
  http://localhost:8180/realms/reservation/protocol/openid-connect/token | jq -r .access_token)
curl -s -H "Authorization: Bearer $TOKEN" "localhost:8080/api/v1/reports/occupancy/events/<etkinlik>" | jq
curl -s -H "Authorization: Bearer $TOKEN" "localhost:8080/api/v1/reports/revenue?from=2026-12-01&to=2026-12-31" | jq

# 2. Artımlı MV'nin çift sayımı (admin ile, boş bir veritabanında)
#    CREATE TABLE src (k UInt8, v UInt32) ENGINE = ReplacingMergeTree ORDER BY k;
#    CREATE TABLE dst (s UInt64) ENGINE = SummingMergeTree ORDER BY tuple();
#    CREATE MATERIALIZED VIEW mv TO dst AS SELECT sum(v) AS s FROM src;
#    INSERT INTO src VALUES (1, 480); INSERT INTO src VALUES (1, 480);
#    OPTIMIZE TABLE src FINAL; SELECT sum(v) FROM src FINAL; SELECT sum(s) FROM dst;   -- 480, 960

# 3. Artımlı MV'de FINAL yazılamaz
#    CREATE MATERIALIZED VIEW mv2 TO dst AS SELECT sum(v) AS s FROM src FINAL;   -- Code: 397

# 4. Testler (Docker)
(cd reporting-service && ./gradlew test contractTest integrationTest)
(cd inventory-service && ./gradlew test contractTest)
```

## Kır ve gör

Her deney bir satırı değiştirdi, hedef testi koştu, dosyayı geri aldı.

1. **Gelir `FINAL`'sız.** Refreshable MV'nin sorgusu `FROM fact_payment` oldu.
   `revenueIsCapturedMinusRefundedAndARepublishedPaymentCountsOnce` düştü: 24 Aralık TRY 1260 (beklenen 780), alınan 3.
   İlk koşuda **yakalanmadı**: arka plan birleştirmesi iki parçayı yenilemeden önce birleştirip tekrarı silmişti. Test
   artık birleştirmeyi durdurur (`SYSTEM STOP MERGES`); ikinci koşuda düştü. Sınanan şey tekrarın sayılmaması,
   sunucunun ne zaman birleştirdiği değil.
2. **Doluluk yayın süzgeçsiz.** `WHERE status = 'PUBLISHED'` kalktı. İki test düştü: iptal edilen etkinlik 200 (beklenen
   404), taslak etkinlik 200.
3. **Etkinlik `FINAL`'sız.** `dim_event` sürümleri birleşmeden okundu. İptal testi düştü: eski sürüm (`PUBLISHED`, v1)
   hâlâ satır, etkinlik raporda kaldı (200).
4. **Gelirde kapsam süzgeci yok.** `theScopeIsTheBookingReportsScope` düştü: Orhan'ın geliri 1000 (Zeynep'in 900'ü
   dahil, beklenen 100).
5. **Aralık dönemin başıyla kesişmez.** `greatest(range_start, from)` kalktı. İlk koşuda **yakalanmadı**: testte dönemin
   başını aşan kiralama yoktu. Gece yarısını aşan bir kiralama eklendi; ikinci koşuda düştü: 300 dakika (beklenen 240,
   önceki günün 60 dakikası da sayıldı).
6. **Huni MV'si `DEFINER`'sız.** `everyBookingEndsInItsLatestStatusAndEveryStepIsCountedOnce` düştü: booking yazımı
   durdu, 60 sn'de tek değişiklik. Bu, adımın asıl bulgusunun kaydı (Öğrenilecekler, "MV kimin yetkisiyle").
7. **Satılamayan satış yazılır.** `REJECTED` satışa çevrildi. `onlySalesAreWritten` düştü: `RPT-SYS-0001`
   (sağlayıcı yok); sağlayıcı olsaydı satılmayan bir satış doluluğa girerdi.
8. **Tanınmayan durum taslak sayılır.** `anUnknownStatusCannotBeWritten` düştü: hata yok, etkinlik sessizce taslak.
9. **Gün ISO'suz.** Gelirin `from`'undan `@DateTimeFormat` kalktı. `limitsAreChecked` düştü: `24.12.2026` okundu
   (beklenen `PLT-VAL-0002`, gelen `RPT-VAL-0001`).
10. **Aralığın başı yazılmaz.** Yazarda `range_start` `null` oldu. `theCatalogAndTheSalesReachTheirTables` düştü:
    süre `null` (beklenen 120). İlk denemedeki kırma (`continue`) Error Prone'a takıldı, deney başka satırla yapıldı.
11. **Doluluk artımlı MV.** `REFRESH` kalktı; artımlı MV'de `FINAL` yazılamadığı için (`MATERIALIZED VIEW cannot have
    PREWHERE, SAMPLE or FINAL`; ilk denemede göç düştü) üç `FINAL` de. `occupancyIsSoldOverCapacity...` düştü: A ve
    FLOOR'da satılan 0 (beklenen 2 ve 120). MV etkinliğin INSERT'inde bir kez hesapladı; sonra gelen satışlar hedefi
    güncellemedi. Kabul kriterinin deneyi: birleştirmeli rapor artımlı MV'de güncelleme sonrası yanlış sayar.
12. **Gelir artımlı MV.** Aynısı `revenue_daily`'de. Gelir testi düştü: TRY 1260 (beklenen 780): yeniden yazılan
    tahsilat iki kez toplandı.

Taban: değişikliksiz `AnalyticsReportIT` 7/7. Sonuç 12/12; üçü ilk koşuda yakalanmadı (1, 5, 10), test ya da deney
düzeltilip yeniden koşuldu.
