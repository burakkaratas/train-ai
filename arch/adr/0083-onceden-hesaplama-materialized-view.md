---
status: "proposed"
date: 2026-12-23
decision-makers: [proje ekibi]
---

# Önceden hesaplama: tekrara dayanıklı toplama artımlı MV'de (huni, `uniqExact`), toplam ve birleştirme refreshable MV'de (gelir, etkinlik doluluğu, dakikada bir), kaynak doluluğu ham sorguyla; doluluğun verisi inventory'den (`SaleEvent`'e satılan, `inventory.catalog`)

## Bağlam ve Problem

Okuma modeli 14.5'te booking ve payment olaylarıyla dolmaya başladı (ADR-0082). Olay tabloları `ReplacingMergeTree`:
tekrar gelen olay aynı anahtara düşer, arka plandaki birleştirme fazlasını siler; doğru okuma `FINAL` ister. Rapor
kataloğundaki (ADR-0078) üç rapor sırada: günlük gelir, doluluk, dönüşüm hunisi.

Sorular:

* Hangi rapor ham tablodan, hangisi önceden hesaplanmış bir tablodan okunur?
* Önceden hesaplama nasıl: artımlı MV (her INSERT'te), refreshable MV (zamanla, baştan), projection?
* Doluluğun payı (satılan birim) ve paydası (kapasite) nereden gelir? booking'in olayı birim taşımıyor, kapasite
  hiçbir olayda yok.

İki tuzak 14.2'nin araştırmasında yazılmıştı, 14.6'da ölçüldü:

* **Artımlı MV kaynağın tekilleştirmesini görmez.** MV, INSERT edilen bloğu işler, birleştirmeden önce. Yeniden
  yayınlanan tahsilat iki ayrı INSERT'tir; MV ikisini de toplar. Denemede aynı ödemenin iki INSERT'i hedefte 960
  verdi (doğrusu 480); `OPTIMIZE ... FINAL` kaynağı tek satıra indirdi, hedef 960 kaldı.
* **Birleştirmeli MV yalnızca soldaki tabloya eklemede tetiklenir.** Doluluk etkinlik, bölüm ve satış tablolarını
  birleştirir. Etkinlik iptal edilince (yeni sürüm) ya da satış gelince, artımlı MV'nin hedefi güncellenmez.

## Karar Etkenleri

* Rapor ham sorguya eşit olmalı: tekrar, sıra dışı olay ve iptal sonucu değiştirmemeli.
* Okuma ucuz olmalı: rapor isteği olay tablosunu baştan taramasın.
* Az parça: yeni altyapı yok (dbt, akış işleyici), ClickHouse'un kendi araçları.
* Raporun ne kadar eski olduğu söylenebilmeli (`asOf`, ADR-0082).
* Yetki ayrımı korunmalı: yazar kullanıcı yalnızca INSERT (ADR-0079).

## Değerlendirilen Seçenekler

1. **Rapora göre: tekrara dayanıklı toplama artımlı MV, toplam ve birleştirme refreshable MV, küçük hesap ham
   sorgu** (seçilen).
2. Her rapor ham sorgu (`FINAL` ile olay tablolarından).
3. Her rapor artımlı MV (`AggregatingMergeTree`/`SummingMergeTree` hedef).
4. Projection (olay tablosunun içinde ön toplama).
5. Dışarıda ön hesaplama (dbt, Kafka Streams).

## Karar

Seçenek 1. **Sorulmadı, önerilen seçildi** (kullanıcının kuralı: soru sorma, önerileni uygula).

### Raporlar ve kaynakları

```text
rapor                         nereden                                      neden
---------------------------   ------------------------------------------   ------------------------------------------
dönüşüm hunisi                funnel_daily (AggregatingMergeTree)          uniqExact tekrara dayanıklı: aynı rezervasyon
  GET /reports/funnel           ← funnel_daily_insert (artımlı MV)          kaç kez gelirse gelsin bir sayılır
günlük net gelir              revenue_daily (MergeTree)                    toplam tekrara dayanıklı değil: refreshable MV
  GET /reports/revenue          ← revenue_daily_refresh (REFRESH 1 dk)      FINAL'lı sorguyu baştan koşar, hedefi atomik değiştirir
etkinlik doluluğu             occupancy_event (MergeTree)                  üç tablo birleşir, iptal yeni sürüm:
  GET /reports/occupancy/       ← occupancy_event_refresh (REFRESH 1 dk)    artımlı MV ne iptali ne geç gelen satışı görür
      events/{id}
kaynak doluluğu (RANGE)       fact_sale FINAL, ham                         dönemi istek verir (dakika kesişimi);
  GET /reports/occupancy/                                                   önceden hesaplanacak sabit bir kova yok
      resources/{id}
```

* **Günler UTC.** `toDate(occurred_at)`; sağlayıcının saat dilimi kapsam dışı (kataloğa saat dilimi gelince).
* **Huni:** gün ve durum başına o duruma geçen ayrı rezervasyonlar. Aralık birden çok günse `uniqExactMerge` günleri
  birleştirir: iki gün aynı duruma geçen rezervasyon bir sayılır. MV kurulduktan sonraki INSERT'leri görür; göç tablo
  boşken kurulur.
* **Gelir:** alınan eksi iade, ödemenin günü ve para birimi başına; reddedilen ve başarısız ödeme toplanmaz.
* **Etkinlik doluluğu:** yalnızca yayınlanmış etkinlik (`dim_event FINAL`, son sürüm). Satış yoksa bölüm 0.
  Kapsamda yok, yayınlanmamış, iptal edilmiş ya da görünüm henüz yenilenmedi: hepsi 404 `RPT-BUS-0002`, ayırt
  edilmez (başka sağlayıcının etkinliğinin varlığı sızmaz).
* **Kaynak doluluğu:** satılan aralıkların döneme düşen dakikaları (`greatest`/`least` ile kesişim) / dönemin bütün
  dakikaları. Kaynağın açılış saatleri yok: payda gece dahil. Açılış saatleri kataloğa gelince payda o olur.
* **İade doluluktan düşmez:** inventory satılanı geri bırakan bir olay yayınlamıyor (kapsam dışı).

### MV'ler şemanın sahibinin yetkisiyle

Üç MV'de `DEFINER = CURRENT_USER SQL SECURITY DEFINER`. Yan tümce yazılmazsa ClickHouse 26.8 artımlı MV'yi ekleyenin
yetkisiyle çalıştırdı: booking olaylarının yazımı `reporting_ingest`'ten kaynak tabloya SELECT istedi ("while pushing
to view") ve durdu (14.6'nın bulgusu; sunucunun `default_materialized_view_sql_security` ayarı `DEFINER` gösterirken).
Ingest'e SELECT vermek yerine MV sahibin yetkisiyle: yazar yalnızca INSERT'le kalır (ADR-0079).

### `asOf`

* Refreshable MV'ler hedefe yenilemenin gördüğü su seviyesini yazar (`as_of`): gelir `PAYMENT`, etkinlik doluluğu
  `SALE` ve `CATALOG`'un eskisi. Rapor bunu döner: "veri şu ana kadarki olaylarla, dakikada bir".
* Huni ve kaynak doluluğu her istekte güncel: `asOf` tüketicinin su seviyesi (`BOOKING`, `SALE`).

### Doluluğun verisi inventory'den

* **Satılan:** `SaleEvent`'e (topic `inventory.events`) `providerId` ve `sold` (varsayılanı `null`, FULL_TRANSITIVE):
  `SlotsSold` (etkinlik, bölüm başına sayı), `QuantitySold` (etkinlik, bölüm, adet), `RangeSold` (kaynak, başlangıç,
  bitiş). inventory satışta etkinliğin ya da kaynağın sahibini ve satılanı (`SoldUnits`) çözer; slot'un bölümü yoksa ya
  da sahip bulunamazsa `INV-SYS-0003` (satış kaydı bozuk).
* **Katalog:** yeni topic `inventory.catalog`, `CatalogEvent` (anahtar kaynak ya da etkinlik): `RESOURCE_DEFINED`
  (bölümler, kapasite, numaralı mı), `EVENT_PUBLISHED`, `EVENT_RESCHEDULED`, `EVENT_CANCELLED` (etkinliğin son hali ve
  sürümü). Durum olayın türünden değil kayıttan okunur. Taslak etkinlik yayınlanmaz.
* reporting iki topic'i de toplu dinler (ADR-0082'nin yolu): `dim_resource_section`, `dim_event`
  (`ReplacingMergeTree(version)`), `fact_sale` (anahtar sağlayıcı, rezervasyon, bölüm; aralık bölümsüz tek satır).
  Satılamayan satış (`REJECTED`) yazılmaz. Sağlayıcısız satış (step-14.6'dan önceki olay) ve tanınmayan etkinlik durumu
  DLT'ye: atlansa etkinliğin son sürümü kaybolurdu.
* **Geçmiş yok:** 14.6'dan önce tanımlanmış kaynaklar ve etkinlikler için olay yok. Doluluk yeni tanımlananlarla
  başlar; geçmişi yayınlayan bir iş kapsam dışı.

### API

`GET /api/v1/reports/revenue?from&to`, `/funnel?from&to` (günler, `ISO.DATE`),
`/occupancy/events/{eventId}`, `/occupancy/resources/{resourceId}?from&to` (anlar). Kapsam rezervasyon listesindeki gibi
(ADR-0081): sağlayıcı kendini, yönetici seçtiğini ya da hepsini; müşteri 403. Günler `@DateTimeFormat(iso = ISO.DATE)`
ile: belirtilmezse Spring `LocalDate`'i sunucunun yereline göre çözüyordu (Türkçe yerelde `24.12.2026` kabul edildi;
14.6'nın bulgusu).

### Kapsam dışı

* Ret nedenleri ve süresi dolan rezervasyonların ayrıntı raporu (huni sayıları veriyor; ayrıntı backoffice'te, 14.11).
* Sağlayıcının saat dilimiyle günler; kaynağın açılış saatleri.
* Katalog geçmişinin yeniden yayını.

### Doğrulama

* Birim: reporting 66 (14.5'te 44): `SaleEventMapperTest` (slot bölüm başına, adet tek bölüm, aralık bölümsüz;
  satılamayan ve tanınmayan atlanır; sağlayıcısız ya da satılansız `RPT-SYS-0001`), `CatalogEventMapperTest` (durum
  kayıttan, tanınmayan durum `RPT-SYS-0001`), `DayRangeTest`, `OccupancyTest`, `AnalyticsReportServiceTest` (olmayan
  etkinlik 404), `ChangeIngestServiceTest` (katalog ve satış su seviyesi). inventory `BookingSaleServiceTest`
  (sağlayıcı ve satılan; slot'un bölümü yoksa ya da sahip bilinmiyorsa `INV-SYS-0003`), `EventServiceTest` (yayın,
  saat değişikliği ve iptal yeni sürümle yayınlanır), `SoldUnitsTest`. PIT reporting %100 (34/34), inventory 298/300
  (kalan ikisi 14.6'dan önce).
* Entegrasyon: reporting `AnalyticsReportIT` 7 (gelir alınan eksi iade, yeniden yazılan tahsilat bir kez; doluluk
  satılan / kapasite, aynı satış bir kez, iptal edilen etkinlik rapordan düşer; satışsız bölüm 0, taslak yok; kaynak
  dakikaları dönemle kesişir; huni her rezervasyonu durum başına bir kez; kapsam; sınırlar), `ReadModelIngestIT` 8
  (katalog ve satış tablolarına; sağlayıcısız satış DLT'ye; huninin MV'si ingest kullanıcısıyla çalışır). inventory
  287, saga 155 (değişmeden geçer).
* Sözleşme: inventory'nin reporting için dört sözleşmesi (`contracts/reporting`: iki bölümlük slot satışı, aralık
  satışı, kaynak tanımı, etkinlik yayını); reporting'in `ReadModelEventsContractTest`'i 8 (14.5'te 4).
* Kır ve gör (step-14.6): 12/12. Gelirde ve etkinlikte `FINAL`, yayın süzgeci, kapsam süzgeci, aralığın dönemle
  kesişimi, huni MV'sinin `DEFINER`'ı, satılamayan satış, tanınmayan durum, ISO gün, aralığın yazımı; doluluk ve gelir
  artımlı MV'ye çevrilince ikisi de yanlış sayar (satılan 0, gelir 1260 / 780). Üçü ilk koşuda yakalanmadı: arka plan
  birleştirmesi tekrarı test bakmadan siliyordu (test birleştirmeyi durdurur), dönemin başını aşan kiralama yoktu,
  bir kırma Error Prone'a takıldı. Artımlı MV'de `FINAL` yazılamıyor (göç düşer).

## Seçeneklerin Artı ve Eksileri

### Rapora göre (seçilen)

* İyi: her rapor ham sorguya eşit; okuma küçük hedef tablodan. Yeni altyapı yok.
* Kötü: refreshable MV dakikada bir baştan hesaplar; olay tablosu büyüdükçe yenileme pahalanır (o gün `APPEND` ya da
  güne göre bölümlü yenileme). Rapor en çok bir dakika geride.

### Her rapor ham sorgu

* İyi: en basit, her zaman güncel.
* Kötü: her istek olay tablosunu `FINAL` ile tarar; backoffice'in kalabalık panosunda (14.11) maliyet istek sayısıyla
  büyür.

### Her rapor artımlı MV

* İyi: hedef her INSERT'te güncel, yenileme maliyeti yok.
* Kötü: kaynak `ReplacingMergeTree` olunca toplam çift sayar (ölçüldü: 960 / 480), birleştirmeli rapor iptali ve geç
  gelen satışı görmez (Kır ve gör 11, 12). Düzeltmek için MV'nin kaynağı yalnızca-ekleme ve tekrarsız olmalı.

### Projection

* İyi: tablonun içinde, sorgu kendiliğinden kullanır.
* Kötü: `ReplacingMergeTree`'de projection birleştirmede ayrıca ayar ister (`deduplicate_merge_projection_mode`),
  birleştirme yapamaz; doluluğa yetmez.

### Dışarıda ön hesaplama

* İyi: hesap ClickHouse'tan bağımsız, sınanabilir.
* Kötü: yeni çalışma zamanı (dbt koşucusu ya da akış işleyici), ikinci bir durum deposu.

## Ek Bilgiler

* Araştırma: [Backoffice ve rapor için analitik veritabanı](../research/backoffice-ve-rapor-analitik-veritabani.md).
* ClickHouse: [artımlı MV](https://clickhouse.com/docs/materialized-view/incremental-materialized-view),
  [refreshable MV](https://clickhouse.com/docs/materialized-view/refreshable-materialized-view),
  [AggregatingMergeTree](https://clickhouse.com/docs/engines/table-engines/mergetree-family/aggregatingmergetree),
  [`SQL SECURITY`](https://clickhouse.com/docs/sql-reference/statements/create/view#sql_security),
  [projection](https://clickhouse.com/docs/sql-reference/statements/alter/projection).
* [Spring: `@DateTimeFormat`](https://docs.spring.io/spring-framework/reference/core/validation/format.html#format-CustomFormatAnnotations).
* Adım: [step-14.6](../steps/step-14.6.md). İlgili: ADR-0072, ADR-0078, ADR-0079, ADR-0080, ADR-0081, ADR-0082.
