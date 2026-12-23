# step-14.1: Okuma modeli tasarımı: CQRS, rapor kataloğu, tazelik

**Konu:** backoffice ve raporlama nereden okur? Bu adım yalnızca karar: raporlar ayrı bir okuma modelinden (ClickHouse,
sahibi `reporting-service`) gelir, model alan olaylarıyla beslenir; altı rapor adıyla belli, tazelik hedefi 60 saniye,
kişisel veri modele girmez. Kod 14.2'den başlar.
**ADR:** [ADR-0078](../adr/0078-okuma-modeli-cqrs-rapor-katalogu.md). **Issue:** #24. **Önceki:** [step-12](step-12.md).
**Sonraki:** [step-14.2](step-14.2.md). **Araştırma:**
[backoffice ve rapor için analitik veritabanı](../research/backoffice-ve-rapor-analitik-veritabani.md).

## Bu adımda ne yaptık?

Önce tarama. Araştırma belgesi var, sağlayıcı kimliği kaynakta (ADR-0057, step-05.15), olaylar outbox'tan Avro ile
(ADR-0072, ADR-0075). Olay şemaları rapor kataloğuna karşı tek tek okundu:

| Olay | Raporun istediği | Eksik |
| --- | --- | --- |
| `BookingEvent` (`booking.events`) | durum, `providerId`, fiyat, ayırma | sürüm; `recipient` (e-posta) okunmamalı |
| `PaymentEvent` (`payment.events`) | durum, ret nedeni | `providerId`, tutar, para birimi, sürüm |
| `SaleEvent` (`inventory.events`) | satış ve ret | - |
| (yok) | kapasite, bölümler, açık saatler | katalog olayı: `inventory.catalog` |
| (yok) | tutma (huninin ilk adımı) | bilerek yok: huni rezervasyondan başlar |

Kararlar (ADR-0078):

* CQRS: işlemsel ekran sahibinden, liste, KPI ve rapor okuma modelinden.
* Depo ClickHouse 26.8 LTS; tek yazar, salt okur okuyucular.
* Besleme reporting-service'teki Kafka tüketicisiyle, satır CDC'si değil.
* Altı rapor, 60 s tazelik hedefi ve `asOf`; kişisel veri kuralı.
* Olayların evrimi 14.5'te: aggregate sürümü, `PaymentEvent`'e sağlayıcı ve tutar, katalog olayı.

## Öğrenilecekler

### CQRS'in çıkış sorusu

"Birden çok servisin verisini birleştiren sorgu nasıl yazılır?" Servis başına şema bunu yasaklar. İki çözüm var: her
istekte servisleri çağırıp birleştirmek (API birleştirmesi) ya da olaylarla güncel tutulan, sorguya göre tasarlanmış bir
kopya (okuma modeli). Kopyanın bedeli nihai tutarlılık: rapor saniyeler bayat. Bu yüzden yazdığını hemen görmesi gereken
ekran (iade sonrası rezervasyon detayı) sahibinden okur.

### Satır değil olay

Satır CDC'si (Debezium, MaterializedPostgreSQL) tabloyu kopyalar: booking'de bir sütunun adı değişince rapor kırılır.
Olay yayımlanmış bir sözleşme; uyumluluğu CI'da denetleniyor (ADR-0072). Olayın taşımadığı şey modele giremez, bu yüzden
kataloğu olaylara karşı okumak tasarımın yarısı.

### ClickHouse'ta güncelleme

ClickHouse satırı yerinde güncellemez. ReplacingMergeTree aynı anahtarın sürümlerini arka plandaki birleştirmede tek
satıra indirir; birleştirme ne zaman olacağı belli değil. Okuma ya `FINAL` ile (sorgu anında birleştirir) ya
`argMax(alan, sürüm)` ile yapılır. Artımlı materialized view ise yalnızca INSERT'ü görür: güncellemeyi yeni bir satır
sanar, birleştirdiği tablonun değişikliğini hiç görmez.

## Kendin dene

ClickHouse 26.8 tek konteynerde (kullanıcı ayarı yok; yalnızca deney için):

```bash
docker run -d --rm --name ch-exp -e CLICKHOUSE_SKIP_USER_SETUP=1 clickhouse/clickhouse-server:26.8.73.10-alpine
docker exec -i ch-exp clickhouse-client --multiquery <<'SQL'
CREATE DATABASE demo;
CREATE TABLE demo.booking_current (booking_id UInt32, provider_id UInt8, status LowCardinality(String), amount Decimal(18,2), _version UInt64)
ENGINE = ReplacingMergeTree(_version) ORDER BY (provider_id, booking_id);
-- 100 rezervasyon açıldı (sürüm 1), sonra hepsi onaylandı (sürüm 2): ayrı INSERT, ayrı parça
INSERT INTO demo.booking_current SELECT number, 1, 'PENDING_PAYMENT', 100, 1 FROM numbers(100);
INSERT INTO demo.booking_current SELECT number, 1, 'CONFIRMED', 100, 2 FROM numbers(100);
-- sıra dışı: eski sürüm sonradan geldi
INSERT INTO demo.booking_current SELECT number, 1, 'PENDING_PAYMENT', 100, 1 FROM numbers(10);
SELECT 'FINAL yok', count(), countIf(status='CONFIRMED'), sum(amount) FROM demo.booking_current;
SELECT 'FINAL', count(), countIf(status='CONFIRMED'), sum(amount) FROM demo.booking_current FINAL;
SELECT 'argMax', count(), countIf(s='CONFIRMED') FROM (SELECT booking_id, argMax(status, _version) s FROM demo.booking_current GROUP BY booking_id);
OPTIMIZE TABLE demo.booking_current FINAL;
SELECT 'OPTIMIZE sonrası FINAL yok', count(), countIf(status='CONFIRMED') FROM demo.booking_current;
SQL

# Beklenen: FINAL yok 210 100 21000 · FINAL 100 100 10000 · argMax 100 100 · OPTIMIZE sonrası 100 100

docker exec -i ch-exp clickhouse-client --multiquery <<'SQL'
-- (a) Birleştirmeli artımlı MV: sağ tablo (kapasite) değişince MV güncellenmez
CREATE TABLE demo.dim_event (event_id UInt8, capacity UInt32, _version UInt64) ENGINE = ReplacingMergeTree(_version) ORDER BY event_id;
CREATE TABLE demo.sales (event_id UInt8, units UInt32) ENGINE = MergeTree ORDER BY event_id;
CREATE TABLE demo.occupancy_inc (event_id UInt8, units UInt64, capacity UInt32) ENGINE = SummingMergeTree ORDER BY (event_id, capacity);
CREATE MATERIALIZED VIEW demo.occupancy_inc_mv TO demo.occupancy_inc AS
  SELECT s.event_id, sum(s.units) AS units, any(d.capacity) AS capacity FROM demo.sales s JOIN demo.dim_event d ON s.event_id = d.event_id GROUP BY s.event_id;
INSERT INTO demo.dim_event VALUES (1, 100, 1);
INSERT INTO demo.sales VALUES (1, 30);
INSERT INTO demo.dim_event VALUES (1, 200, 2);   -- kapasite 200'e çıktı
SELECT 'artımlı MV', event_id, sum(units), any(capacity) FROM demo.occupancy_inc GROUP BY event_id;
SELECT 'ham sorgu', s.event_id, sum(s.units), any(d.capacity) FROM demo.sales s JOIN (SELECT * FROM demo.dim_event FINAL) d ON s.event_id = d.event_id GROUP BY s.event_id;
-- (b) ReplacingMergeTree'ye bağlı artımlı MV: her sürüm ayrı ekleme, gelir çift sayılır
CREATE TABLE demo.revenue_inc (provider_id UInt8, revenue Decimal(18,2)) ENGINE = SummingMergeTree ORDER BY provider_id;
CREATE MATERIALIZED VIEW demo.revenue_inc_mv TO demo.revenue_inc AS
  SELECT provider_id, sum(amount) AS revenue FROM demo.booking_current WHERE status = 'CONFIRMED' GROUP BY provider_id;
INSERT INTO demo.booking_current VALUES (500, 2, 'CONFIRMED', 100, 2);
INSERT INTO demo.booking_current VALUES (500, 2, 'CONFIRMED', 100, 3);   -- aynı rezervasyon, yeni sürüm (ör. tekrar teslim)
SELECT 'MV geliri', sum(revenue) FROM demo.revenue_inc WHERE provider_id = 2;
SELECT 'FINAL geliri', sum(amount) FROM demo.booking_current FINAL WHERE provider_id = 2 AND status = 'CONFIRMED';
-- (c) Refreshable MV: her yenilemede baştan, sağ tablonun değişikliğini görür
CREATE TABLE demo.occupancy_ref (event_id UInt8, units UInt64, capacity UInt32) ENGINE = MergeTree ORDER BY event_id;
CREATE MATERIALIZED VIEW demo.occupancy_ref_mv REFRESH EVERY 1 MINUTE TO demo.occupancy_ref AS
  SELECT s.event_id, sum(s.units) AS units, any(d.capacity) AS capacity FROM demo.sales s JOIN (SELECT * FROM demo.dim_event FINAL) d ON s.event_id = d.event_id GROUP BY s.event_id;
SYSTEM REFRESH VIEW demo.occupancy_ref_mv;
SYSTEM WAIT VIEW demo.occupancy_ref_mv;
SELECT 'refreshable MV', * FROM demo.occupancy_ref;
SQL
# Beklenen: artımlı MV 1 30 100 · ham sorgu 1 30 200 · MV geliri 200 · FINAL geliri 100 · refreshable MV 1 30 200
docker stop ch-exp
```

## Kır ve gör

Tasarım adımında kırılan kod yok; deneyler tasarımın üç kuralını kırarak gösteriyor (2026-12-23, ClickHouse
26.8.73.10):

1. **`FINAL`'sız sayım.** 100 rezervasyon açıldı ve onaylandı, 10'unun eski sürümü sonradan geldi. `count()` 210,
   gelir 21 000 döndü; `FINAL` ve `argMax` 100 ve 10 000. `OPTIMIZE TABLE ... FINAL`'dan sonra `FINAL`'sız sorgu da
   100 verdi: doğru sonuç birleştirmenin zamanlamasına bağlı, test ortamında "tesadüfen doğru" görünebilir.
2. **Birleştirmeli artımlı MV.** Satıştan sonra kapasite 100'den 200'e çıktı; MV eski kapasiteyi (100) tuttu, ham
   sorgu 200. Aynı birleştirme refreshable MV'de 200 verdi.
3. **ReplacingMergeTree üzerinde artımlı MV.** Aynı rezervasyonun iki sürümü geldi (ör. olayın yeniden teslimi); gelir
   MV'si 200, doğru değer 100. Araştırma bunu çıkarım olarak yazmıştı, ölçüldü. Kural: artımlı MV yalnızca yalnızca-ekleme
   olay tablolarında, olay kimliğiyle tekilleştirilmiş girdiyle (14.5, 14.6).
