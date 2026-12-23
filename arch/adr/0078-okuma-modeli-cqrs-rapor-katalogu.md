---
status: "accepted"
date: 2026-12-23
decision-makers: [proje ekibi]
---

# Backoffice ve raporlama için okuma modeli: CQRS, tek sahibi `reporting-service`, ClickHouse 26.8 LTS, alan olaylarıyla beslenir; altı adlı rapor, 60 saniyelik tazelik ve `asOf`, kişisel veri taşınmaz

## Bağlam ve Problem

step-14 backoffice ve raporlamayı getiriyor: sağlayıcı (PROVIDER) kendi gelirini, doluluğunu, reddedilen ödemelerini,
yönetici (ADMIN) bütün sistemi görmek istiyor. Veriler üç servise dağılmış:

* booking: rezervasyon, durumu, fiyatı, sağlayıcısı (`provider_id`, step-05.15), müşterisi.
* payment: ödeme, durumu, ret nedeni, tutarı.
* inventory: etkinlik, bölüm, kaynak, kapasite.

"Sağlayıcının günlük net geliri" üç şemayı birleştirmek demek; servis başına şema kuralı (ADR-0022) bunu yasaklıyor.
API birleştirmesi (her raporda üç servise çağrı) geniş zaman aralıklarında ve sayfalamada çalışmaz. Soru: raporlar
nereden okunur, model nasıl beslenir, ne kadar bayat olabilir, içine ne girer?

Bu ADR yalnızca tasarımdır (step-04.6 gibi); kod 14.2'den başlar. Araştırma:
[arch/research/backoffice-ve-rapor-analitik-veritabani.md](../research/backoffice-ve-rapor-analitik-veritabani.md).

## Karar Etkenleri

* Servis sınırları korunur: hiçbir servis başkasının tablosunu okumaz (ADR-0022), ClickHouse'un `postgresql()` tablo
  fonksiyonu da buna dahil.
* Sağlayıcı yalnızca kendi satırlarını görür; kapsam kodun yapısıyla zorunlu olmalı (ADR-0014, ADR-0057).
* Kişisel veri en aza (KVKK m.4, GDPR m.5/1-c; ADR-0060).
* Okuma modeli sözleşmeye bağlanır, iç şemaya değil: olaylar Avro ve FULL_TRANSITIVE (ADR-0072), outbox'tan en az bir
  kez (ADR-0075).
* Öğretim projesi: seçilen kalıplar (okuma modeli, idempotent yazma, sütunlu depo, ekleme anında toplama) ölçeğe
  değil, öğretilene göre değerlendirilir. Birkaç milyon satırda iyi indeksli PostgreSQL de hızlıdır.
* kind, compose, CI ve AWS'de işletme yükü; diskte yer dar.

## Değerlendirilen Seçenekler

Okuma modeli:

* CQRS okuma modeli, ayrı servis ve ayrı depo (seçilen)
* API birleştirmesi: rapor isteğinde üç servisin uç noktaları
* Her servis kendi raporunu verir, birleştirme istemcide

Depo:

* ClickHouse 26.8 LTS (seçilen)
* PostgreSQL (ayrı şema; materialized view ya da `pg_ivm`)
* StarRocks / Apache Doris
* RisingWave / Materialize (akış veritabanı)
* Apache Druid / Apache Pinot
* DuckDB (süreç içi)

Besleme:

* reporting-service'te Kafka tüketicisi, outbox olayları (seçilen)
* Debezium satır CDC'si ve ClickHouse Kafka Connect sink
* ClickHouse Kafka engine + MV
* PeerDB / ClickPipes, MaterializedPostgreSQL

## Karar

### CQRS: kim nereden okur

* **İşlemsel ekran sahibinden okur:** bir rezervasyonun detayı, iade sonrası durumu, etkinliğin düzenleme formu sahip
  servisin API'sinden (yazdığını hemen görmeli).
* **Liste, KPI ve rapor okuma modelinden:** `reporting-service`'in adı belli, parametreli, salt okur `GET`
  uç noktaları (`/api/v1/reports/**`, gateway üzerinden). Serbest SQL, serbest kırılım yok.
* **Okuma modelinin tek sahibi `reporting-service`:** ClickHouse şemasının ve göçlerinin sahibi, olayların tek
  yazarı (`reporting_ingest`), raporların tek okuyucusu (`reporting_ro`). Başka servis ClickHouse'a bağlanmaz; Grafana
  yalnızca ADMIN panoları için ayrı salt okur kullanıcıyla (14.12).

### Depo: ClickHouse 26.8 LTS

Sütunlu, Apache-2.0, 240 MB imaj; resmî Java sürücüsü (JDBC v2, client-v2) ve resmî Testcontainers modülü; SQL ile
yönetilen RBAC, satır politikası, profil ve kota. LTS hattı projenin sürüm sabitleme alışkanlığına uyar (imaj
`26.8.73.10-alpine`, 14.2'de digest'le). Bedelleri bilerek alınır ve sonraki adımlarda ele alınır:

* Güncelleme ReplacingMergeTree ile: yinelenen satır arka plandaki birleştirmede silinir, okuma `FINAL` ya da `argMax`
  ister (14.5). Bunu atlayan sayım çift sayar (Kendin dene 1).
* Artımlı MV yalnızca soldaki tabloya eklemede tetiklenir: birleştirmeli raporlar refreshable MV ile (14.6).
* Göç aracı zayıf: kendi çalıştırıcımız (14.3).

### Besleme: alan olayları, tablo satırları değil

`reporting-service`'te Spring Kafka tüketicisi, var olan olay topic'lerinden (`booking.events`, `payment.events`,
`inventory.events`) ve yeni `inventory.catalog`'dan; Avro, şema kayıt servisi; toplu INSERT. Satır CDC'si servisin iç
şemasını dışarı taşırdı: booking'de bir sütunun adı değişince rapor kırılır. Olay yayımlanmış bir sözleşme; uyumluluğu
CI'da denetleniyor.

Olayların taşıması gerekenler (14.5'te şema evrimiyle, varsayılanlı alanlar):

* **Güvenlik anahtarı her olayda:** `BookingEvent` `providerId`'yi taşıyor. `PaymentEvent`'e `providerId`, tutar ve
  para birimi eklenir; sağlayıcıyı başka olaydan birleştirmek topic'ler arası sırayı beklemek demekti.
* **Aggregate sürümü:** booking ve payment'a `version` sütunu, olaylara `version` alanı. ReplacingMergeTree son durumu
  bununla seçer; sıra dışı gelen eski olay yenisini ezemez.
* **Katalog:** inventory etkinlik yayınlanınca ya da değişince ve kaynak tanımlanınca `inventory.catalog`'a olay yazar
  (outbox): bölümler ve kapasite, kaynağın açık saatleri. Doluluğun paydası bundan. Katalog yazması seyrek; tutma ve
  rezervasyonun sıcak yolu değişmez.

### Rapor kataloğu

| Rapor | Uç nokta | Kaynak | Hesap |
| --- | --- | --- | --- |
| Günlük net gelir | `GET /reports/revenue?from&to` | `fact_payment` (iade negatif), günlük artımlı MV | gün ve para birimi başına `sum(signed_amount)`; para birimleri toplanmaz |
| Doluluk | `GET /reports/occupancy?eventId` | `booking_current` ⋈ `dim_event`, refreshable MV | satılan / kapasite, etkinlik ve bölüm başına; RANGE için dolu dakika / açık dakika |
| Dönüşüm hunisi | `GET /reports/funnel?from&to` | `fact_booking_status_change` | açıldı → ödeme istendi → onaylandı; dallar: süresi doldu, reddedildi |
| Süre aşımı oranı | `GET /reports/expiry?from&to` | `booking_current` | `EXPIRED` / açılan |
| Ödeme reddi nedenleri | `GET /reports/payments/declines?from&to` | `fact_payment` | ret nedeni başına sayı |
| Rezervasyon listesi | `GET /reports/bookings?status&from&to&cursor&size` | `booking_current` | keyset sayfalama, `size ≤ 500` |

* **Huni rezervasyondan başlar.** inventory'nin tutmaları Redis'te süre dolunca sessizce kaybolur, tutma olayı yok.
  Tutma olayı inventory'nin sıcak yoluna yeni bir yazma eklerdi; huninin ilk adımı rezervasyonun açılması.
* **Ortak sınırlar:** aralık en çok 366 gün, Bean Validation, hata ProblemDetail ve katalog kodu (ADR-0016); kapsam
  her portun zorunlu ilk argümanı (`ReportScope`, 14.4).

### Tazelik: 60 saniye ve `asOf`

* **Hedef:** olayın oluşmasından rapora yansımasına 60 saniye (p95, normal yükte). Bu bir hedef, garanti değil; ölçüsü
  `reporting_ingest_lag_seconds` ve günlük mutabakat (14.9).
* **Her yanıt `asOf` taşır:** okuma modelinin o ana kadar işlediği en yeni olayın zamanı (tüketicinin su seviyesi).
  Arayüz "veri 12:03:10 UTC itibarıyla" yazar. Önbellek süresi (14.8) tazelik hedefini aşmaz.

### Kişisel veri

* Okuma modeline **`customer_id` girmez**; isim, e-posta, telefon, adres de (`BookingEvent.recipient` okunmaz).
  "Tekil müşteri" raporu gerekirse anahtarlı özet (`customer_pid`, HMAC) taşınır; bugün gerekmiyor.
* Ödeme sağlayıcısının referansları (payment'ın `provider_reference`'ı) dışarıda.
* `provider_id` kişisel veri değil, iş kimliği ve kapsamın anahtarı; fact tablolarında `ORDER BY`'ın başında.
* Silme yükümlülüğü (müşteri silindi olayı) bugün yok; gelirse `ALTER TABLE ... DELETE` (ağır mutation) ile.

### Adımlar

| Adım | Karar |
| --- | --- |
| 14.2 | ClickHouse compose'da ve testte; `reporting_ingest`, `reporting_ro`, `grafana_ro`; `default` kapalı |
| 14.3 | Şema göçleri: kendi çalıştırıcımız, değişmez göç denetimi |
| 14.4 | `reporting-service` iskeleti, zorunlu `ReportScope`, ilk rapor |
| 14.5 | Tüketici: güncel durum (ReplacingMergeTree) ve fact tabloları, olayların evrimi, katalog olayı |
| 14.6 | Materialized view'lar: artımlı yalnızca ekleme tablolarında, birleştirmeler refreshable |
| 14.7 | Satır politikası: ikinci savunma hattı |
| 14.8 | Rapor önbelleği ve sorgu sınırları |
| 14.9-14.14 | Tazelik ve mutabakat, denetim kaydı, Vaadin, Grafana panoları, Kubernetes, uçtan uca |

### Sonuçlar

* İyi, çünkü servis sınırı korunuyor: raporlar kimsenin tablosunu okumuyor, olay sözleşmesine bağlı.
* İyi, çünkü kapsam ve kişisel veri kuralları modelin girişinde: içeri girmeyen veri sızmaz.
* İyi, çünkü depo bir port arkasında: aynı raporu PostgreSQL adaptörüyle hesaplayıp karşılaştırmak mümkün.
* Kötü, çünkü nihai tutarlılık: rapor saniyeler bayat, yeni yazılan rezervasyon listede hemen görünmeyebilir
  (işlemsel ekran bu yüzden sahibinden okur).
* Kötü, çünkü yeni bir depo ve bir servis daha: imaj, göç, sırlar, kind, AWS (ClickHouse yönetilen hizmeti ya da
  operatör, 14.13).
* Kötü, çünkü olaylar büyüyor (sürüm, tutar, sağlayıcı) ve yeni bir topic geliyor: üç servisin şeması ve sözleşmesi
  değişir.
* Kötü, çünkü ClickHouse'un güncelleme modeli dikkat istiyor: `FINAL`'sız sorgu yanlış sayar.

### Doğrulama

* İnceleme: rapor kataloğunun her satırının kaynağı olaylarda var mı (14.5'te boru hattı IT'si sayılarla doğrular).
* Deney (step-14.1.md "Kendin dene", ClickHouse 26.8.73.10):

| Deney | Sonuç |
| --- | --- |
| 100 rezervasyon açıldı (sürüm 1), onaylandı (sürüm 2), 10'unun eski sürümü sonradan geldi | `FINAL`'sız `count()` 210, gelir 21 000; `FINAL` ve `argMax` 100, 10 000; `OPTIMIZE ... FINAL` sonrası `FINAL`'sız da 100 |
| Artımlı MV, satış ⋈ kapasite; satıştan sonra kapasite 100 → 200 | MV 30 / 100 (bayat), ham sorgu 30 / 200 |
| ReplacingMergeTree'ye bağlı artımlı gelir MV'si, aynı rezervasyonun iki sürümü | MV 200, `FINAL` 100: çift sayım (araştırmada çıkarımdı, ölçüldü) |
| Refreshable MV (`REFRESH EVERY 1 MINUTE`), aynı birleştirme | 30 / 200: doğru |

  Sonuç: güncel durum okumaları `FINAL` (ya da `argMax`) ile, artımlı MV yalnızca ekleme tablolarında, birleştirmeli
  raporlar refreshable MV ile (14.5, 14.6). İmaj sıkıştırılmamış 822 MB (Docker'da; araştırmadaki 240 MB sıkıştırılmış).

## Seçeneklerin Artı ve Eksileri

### CQRS okuma modeli (seçilen)

* İyi, çünkü raporun sorgusu tek depoda, rapora göre tasarlanmış tablolarda.
* Kötü, çünkü nihai tutarlılık ve ikinci bir kopya; beslemenin doğruluğu ayrıca test edilir.

### API birleştirmesi

* İyi, çünkü kopya yok, her zaman güncel.
* Kötü, çünkü her rapor üç servise çağrı; aralık ve sayfalama birleştirilemez, sahip servisler rapor yükünü taşır.

### Servis başına rapor

* İyi, çünkü yeni bileşen yok.
* Kötü, çünkü "sağlayıcının net geliri" hiçbir servisin tek başına verebileceği bir rapor değil.

### ClickHouse (seçilen)

* İyi, çünkü sütunlu, hafif, Java ve Testcontainers desteği resmî; RBAC, satır politikası ve kota SQL'de.
* Kötü, çünkü güncelleme ReplacingMergeTree ile, göç aracı zayıf, Spring Boot auto-configuration'ı yok.

### PostgreSQL

* İyi, çünkü bildik; işlem, kısıt ve Flyway hazır; bu ölçekte hızlı.
* Kötü, çünkü `REFRESH MATERIALIZED VIEW` her seferinde baştan hesaplar; `pg_ivm` her yazmada görünüm kilidi alır ve
  bölümlü tabloyu desteklemez. Sütunlu depo ve ekleme anında toplama öğretilmez.

### StarRocks / Doris

* İyi, çünkü yazarken birleştirmeli birincil anahtar tablosu: güncelleme kolay.
* Kötü, çünkü imaj 1,6-2,8 GB, Testcontainers modülü resmî değil; kind ve diskte ağır.

### RisingWave / Materialize

* İyi, çünkü servisler arası birleştirmeyi güncelleme ve silmeyle artımlı ve doğru tutar.
* Kötü, çünkü Materialize BSL ve lisans anahtarı; RisingWave'de CDC'nin şema değişikliği ücretli. Geniş geçmişte serbest
  tarama güçlü yanları değil.

### Druid / Pinot

* Kötü, çünkü satır güncellemesi yok ya da sabit bölüm sayılı upsert; durum değiştiren rezervasyona uymaz.

### DuckDB

* Kötü, çünkü süreç içi: sürekli beslenen, paylaşılan bir depo değil.

### Kafka tüketicisi (seçilen)

* İyi, çünkü mantık Java'da ve testli: idempotentlik, sıra, zenginleştirme açık yazılır.
* Kötü, çünkü ClickHouse'a yazan kodu proje yazar.

### Debezium + Kafka Connect sink

* İyi, çünkü WAL'dan, çift yazma yok.
* Kötü, çünkü iç şemaya bağlanır; sink silmeyi ve Avro'nun nullable union'ını, fixed decimal'ını desteklemez;
  replikasyon slotu işletme riski.

### Kafka engine + MV

* İyi, çünkü en az parça.
* Kötü, çünkü en az bir kez ve flush penceresi; idempotentlik SQL'de, test edilmesi zor.

### PeerDB / ClickPipes, MaterializedPostgreSQL

* Kötü, çünkü Kafka'yı ve olayları atlar; lisans belirsiz (PeerDB) ya da deneysel ve DDL'de kırılır
  (MaterializedPostgreSQL).

## Ek Bilgiler

* CQRS: <https://microservices.io/patterns/data/cqrs.html>; API Composition:
  <https://microservices.io/patterns/data/api-composition.html>.
* ClickHouse: sürümler <https://github.com/ClickHouse/ClickHouse/releases>; ReplacingMergeTree
  <https://clickhouse.com/docs/engines/table-engines/mergetree-family/replacingmergetree>; artımlı MV
  <https://clickhouse.com/docs/materialized-view/incremental-materialized-view>; refreshable MV
  <https://clickhouse.com/docs/materialized-view/refreshable-materialized-view>; erişim
  <https://clickhouse.com/docs/operations/access-rights>; Kafka engine
  <https://clickhouse.com/docs/engines/table-engines/integrations/kafka>; Kafka Connect sink
  <https://clickhouse.com/docs/integrations/kafka/clickhouse-kafka-connect-sink>.
* PostgreSQL `pg_ivm`: <https://github.com/sraoss/pg_ivm>; StarRocks PK tablosu
  <https://docs.starrocks.io/docs/table_design/table_types/primary_key_table/>; Materialize lisansı
  <https://materialize.com/docs/license/>; RisingWave premium <https://docs.risingwave.com/get-started/premium-features>.
* İlgili: ADR-0014 (sahiplik), ADR-0022 (servis başına şema), ADR-0057 (sağlayıcı kimliği kaynakta), ADR-0060 (kişisel
  veri), ADR-0072 (olaylar), ADR-0075 (outbox). Issue #24.

**Güncelleme (step-14.5, [ADR-0082](0082-okuma-modelinin-beslenmesi.md)):** besleme `booking.events` ve
`payment.events` ile başladı. `inventory.catalog` olayı doluluk raporuyla birlikte 14.6'ya kaydı: tüketeni o rapor,
14.5'te tüketicisiz bir olay olurdu. `inventory.events` okunmuyor: satış booking'in `CONFIRMED`'ında görünüyor. Olay
tablolarının anahtarı olay kimliği değil aggregate ve sürüm (`(provider_id, occurred_at, booking_id | payment_id,
version)`): payment yeniden yayında yeni kimlik veriyordu; `message_id` yalnızca iz için sütunda.

**Güncelleme (step-14.6, [ADR-0083](0083-onceden-hesaplama-materialized-view.md)):** `inventory.events` artık
okunuyor: doluluğun payı (satılan birim, bölüm ya da aralık) yalnızca inventory'nin satış olayında; booking'in olayı birim
taşımaz. `SaleEvent`'e sağlayıcı ve satılan eklendi, katalog yeni `inventory.catalog` topic'inden. Önceden hesaplama
rapora göre: huni artımlı MV, gelir ve etkinlik doluluğu refreshable MV (dakikada bir), kaynak doluluğu ham sorgu.
RANGE doluluğunun paydası açık dakika değil dönemin bütün dakikaları: kaynağın açılış saatleri yok.
