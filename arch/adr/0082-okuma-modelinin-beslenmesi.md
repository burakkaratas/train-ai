---
status: "proposed"
date: 2026-12-23
decision-makers: [proje ekibi]
---

# Okuma modelinin beslenmesi: `reporting-service`'te alan olaylarının toplu Kafka dinleyicisi, tablo başına tek toplu INSERT (`reporting_ingest`), tekilleştirme aggregate sürümüyle (`ReplacingMergeTree`), bozuk kayıt hemen DLT'ye, yazma hatası bitmeyen beklemeyle; `asOf` tüketicinin su seviyesi

## Bağlam ve Problem

Okuma modeli (ADR-0078) alan olaylarıyla beslenecek: `booking.events` ve `payment.events`, Avro ve şema kayıt servisi
(ADR-0072), olaylar outbox'tan (ADR-0075), en az bir kez. 14.4'te `booking_current` tablosu ve ilk rapor hazır
(ADR-0081), satırları testler elle yazıyordu.

Olayların teslim biçimi üç sorun doğurur:

* **Tekrar:** aynı olay ikinci kez gelir (outbox yeniden gönderir, tüketici yeniden dener). payment tekrar gelen ödeme
  isteğinde sonucu **yeni bir olay kimliğiyle** yeniden yayınlıyordu (14.5'in taraması): olay kimliği aynı durum
  değişikliğini tanımıyor.
* **Sıra:** bölüm içinde sıra var, ama yeniden deneme ve yeniden yayın eski bir olayı yenisinin arkasına düşürebilir.
  Olayda sıra numarası yoktu (`version` alanı yok).
* **Yazma:** ClickHouse'ta her INSERT diskte bir parça; olay başına INSERT parçaları ve arka plandaki birleştirmeyi
  boğar. ClickHouse kapalıyken olaylar ne kaybolmalı ne DLT'ye boşalmalı.

Ayrıca gelir raporu ödemenin sağlayıcısını ve tutarını ister; `PaymentEvent` ikisini de taşımıyordu.

Sorular:

* Olay hangi sürümle ve hangi anahtarla tekilleşir?
* Tüketici nasıl yazar, hatada ne olur?
* `asOf` neyi söyler?

## Karar Etkenleri

* Aynı durum değişikliği kaç kez gelirse gelsin raporda bir kez sayılmalı; eski olay yenisini ezmemeli.
* Okuma modeli bir sözleşmeyle beslenmeli (olay), servislerin iç şemasıyla değil (ADR-0078).
* Bir bozuk kayıt tüketiciyi durdurmamalı; ClickHouse'un kesintisi veri kaybı ya da DLT'ye boşalma olmamalı.
* Az parça: parti tek INSERT.
* Şema evrimi FULL_TRANSITIVE kalmalı: yeni alanlar varsayılanla (ADR-0072).

## Değerlendirilen Seçenekler

Besleme:

* `reporting-service`'te Spring Kafka toplu dinleyicisi, tablo başına toplu INSERT (seçilen)
* Debezium + ClickHouse Kafka Connect sink (CDC)
* ClickHouse Kafka motoru (`ENGINE = Kafka`) ve materialized view
* PeerDB (PostgreSQL'den ClickHouse'a çoğaltma)
* `MaterializedPostgreSQL` veritabanı motoru

Tekilleştirme anahtarı:

* Aggregate ve sürüm: `(…, booking_id | payment_id, version)` (seçilen)
* Olay kimliği (`event_id`) anahtarın sonunda
* Olay kimliği, payment yeniden yayında ilk kimliği saklayıp yeniden kullanır

Yazma hatası:

* Bozuk kayıt hemen DLT'ye, yazma hatası bitmeyen üstel bekleme (seçilen)
* Platformun hata işleyicisi olduğu gibi (birkaç deneme, sonra parti DLT'ye)

## Karar

### Olayların evrimi: aggregate sürümü

* **booking ve payment'a `version` sütunu** (Flyway V8 ve V7; `bigint not null default 1`, PostgreSQL 11'den beri
  tabloyu yeniden yazmaz). Açılış 1, her durum değişikliği bir artırır. Domain kaydının bir alanı
  (`Booking.version`, `Payment.version`); geçişler sürümü artırır.
* **Güncelleme beklenen sürümle koşullu** (iyimser kilit): `update … where status = :beklenen and version = :önceki`.
  Durum koşulu tek başına ABA'yı kaçırıyordu: PENDING_PAYMENT → PAYING → (ret) PENDING_PAYMENT arasında eski okumayla
  hesaplanan süre aşımı yazılırdı (`BookingVersionIT`). payment'ta iadenin geri alınması (sağlayıcıya ulaşılamadı)
  eski satırı geri yazıyordu; artık yeni bir geçiş: `Payment.refundUndone`, yeni sürüm.
* **Olaylara `version` alanı** (`long`, varsayılan 0: alan eklenmeden önceki olay). `PaymentEvent`'e ayrıca
  `providerId` ve `amount` (`Money`; ikisi de varsayılanı `null` birleşimler). Sağlayıcıyı booking'in olayından
  birleştirmek topic'ler arası sırayı beklemek demekti (ADR-0078). FULL_TRANSITIVE denetimi (`checkAvroCompatibility`)
  geçer.
* **Yeniden yayın aynı anla:** payment tekrar gelen istekte ve tekrar gelen iadede sonucu `occurredAt = updatedAt`
  ile yayınlar (yayın anı değil, durumun değiştiği an). Aynı durum değişikliği aynı sürüm ve aynı anla gider.

### Tablolar

| Tablo | Motor | Anahtar | Ne |
| --- | --- | --- | --- |
| `booking_current` (V1, 14.4) | `ReplacingMergeTree(version)` | `(provider_id, booking_id)` | rezervasyonun son durumu |
| `fact_booking_status_change` | `ReplacingMergeTree` | `(provider_id, occurred_at, booking_id, version)` | her durum değişikliği; huni |
| `fact_payment` | `ReplacingMergeTree` | `(provider_id, occurred_at, payment_id, version)` | ödemenin her sonucu; `signed_amount` alındı +, iade −, ret 0 |
| `ingest_watermark` | `ReplacingMergeTree(occurred_at)` | `source` | kaynak başına yazılmış en yeni olayın anı |

* Olay tabloları ay başına bölünür (`PARTITION BY toYYYYMM(occurred_at)`): bir satırın kopyaları aynı aya düşer,
  `FINAL` bölüm içinde birleştirir. Okuma `FINAL` ya da `uniqExact` ister (ADR-0078).
* `message_id` (olayın kimliği) sütun olarak durur, anahtarda değil: yalnızca iz için. `booking_current`'ın
  `event_id`'si etkinlik (katalog), olayın kimliği değil.
* Açılış anı (`created_at`) rezervasyon kimliğinden: UUIDv7'nin ilk 48 biti milisaniye. Olay onu taşımıyor, kimlik her
  olayda aynı.
* `_is_deleted` yok: silme olayı yok. Gelirse `ReplacingMergeTree(version, is_deleted)` göçüyle.
* Okuma modeline müşteri ve alıcı (e-posta, dil) girmez (ADR-0078).

### Tüketici

* **Toplu dinleyici** (`@KafkaListener(batch = "true")`, bir `poll` en çok 500 kayıt). Parti alan değişikliğine
  çevrilir (`BookingChange`, `PaymentChange`), uygulama servisi (`ChangeIngest`) yazdırır: önce olay tablosu ve son
  durum, sonra su seviyesi. Offset parti yazılınca ilerler (`AckMode.BATCH`); arada düşülürse parti yeniden gelir,
  tekrar zararsız.
* **Tablo başına tek toplu INSERT**, platformun yazar havuzuyla (`ClickHouseIngest`, `reporting_ingest`, yalnızca
  `INSERT`; `reservation.clickhouse.ingest.enabled`). Bean bir `DataSource` değil, onu taşıyan sınıf: ikinci bir
  `DataSource` Boot'un `JdbcClient`'ını ve sağlık göstergesini belirsiz bırakırdı. JDBC v2 `executeBatch`'i tek istekte
  gönderir: 60 olay 3 dinleyici thread'inde en çok 3 parça (Kendin dene 2).
* **Bozuk kayıt partiyi durdurmaz:** okunamayan (`ErrorHandlingDeserializer` hatayı başlığa koydu) ya da yazılamayan
  (sağlayıcısız, tutarsız ödeme; `RPT-SYS-0001`) kayıt platformun DLT kurtarıcısıyla hemen `<topic>.DLT`'ye yazılır,
  partinin gerisi yazılır. Kurtarıcı artık bir bean (`reservationKafkaDeadLetterRecoverer`). `BatchListenerFailedException`
  yerine dinleyici kendisi yazar: ArchUnit yalnızca `ReservationException` oluşturmaya izin veriyor ve çeviri saf bir
  fonksiyon, yeniden denemek aynı sonucu verir. Tanınmayan tür (`UNKNOWN`) atlanır.
* **Donmuş sunucu sınırsız bekletmez:** `reservation.clickhouse.ingest.write-timeout` (varsayılan 30 s, tüketicinin
  `max.poll.interval.ms`'inin altında) bağlantının kurulmasını (sürücünün `socket_timeout`'u), yazmayı (ödünç verilen
  bağlantıya `setNetworkTimeout`; HikariCP kurulumdan sonra sürücünün süresini 0'a döndürür) ve havuzdan bağlantı
  almayı sınırlar. Süre olmadan yazma hiç düşmez, hata işleyicisi hiç devreye girmezdi (kır ve gör 5).
* **Yazma hatası bitmeyen üstel beklemeyle** (0,5 s'den 30 s'ye): servisin `DefaultErrorHandler`'ı platformunkinin
  yerine (`@ConditionalOnMissingBean`), aynı kurtarıcıyla. Platformun dört denemesi ClickHouse'un birkaç saniyelik
  kesintisinde partiyi DLT'ye boşaltırdı. Beklerken tüketici duraklatılır, `poll` sürer, gruptan atılmaz.
* DLT'leri tüketici tanımlar (`booking.events.DLT` notification ile ortak).

### `asOf`: tüketicinin su seviyesi

Her toplu yazma kaynağın (`BOOKING`, `PAYMENT`) satırını `ingest_watermark`'a ekler: partinin en yeni olayının anı.
Rapor kendi kaynağınınkini okur (`max(occurred_at)`, birleşmeden önce de doğru); rezervasyon listesi `BOOKING`. API
değişmedi (ADR-0081). Su seviyesi yazılmış verinin ilerisine geçemez (önce veri); bölümler arası en yenisidir, geride
kalan bir bölümün gecikmesini söylemez: onu `reporting_ingest_lag_seconds` söyleyecek (14.9). Olay gelmeyen saatte
`asOf` son olayda kalır.

### Kapsam dışı

* `inventory.catalog` olayı (bölümler, kapasite, açık saatler) doluluk raporuyla birlikte 14.6'ya kaydı: tüketeni o
  rapor, bu adımda tüketicisiz bir olay olurdu (ADR-0078'e güncelleme notu).
* `inventory.events` (`SaleEvent`) okunmuyor: satış booking'in `CONFIRMED`'ında görünüyor.

### Doğrulama

* Birim: booking `BookingTest` (sürüm açılışta 1, her geçişte +1, ret sonrası yeniden açılış yeni sürüm, 0 reddedilir),
  `BookingEventMapperTest` (olay sürümü taşır); payment `PaymentServiceTest` (yeniden yayın aynı sürüm ve anla, iade
  geri alınınca yeni sürüm), `PaymentEventMapperTest` (sağlayıcı, iki haneli tutar, sürüm). reporting 44 (14.4'te 30): `EventBatchTest`
  (okunamayan, değersiz ve yazılamayan kayıt DLT'ye, tanınmayan tür atlanır, gerisi okunur), olay eşleyicileri (tür →
  durum, UUIDv7'den açılış anı, eksik alan `RPT-SYS-0001`), `ChangeIngestServiceTest` (boş parti yazılmaz, önce veri
  sonra su seviyesi), `PaymentChangeTest` (işaretli tutar). PIT reporting %100 (18/18), platform %94.
* Entegrasyon: booking `BookingVersionIT` 2 (sürüm yazılır ve okunur; eski okuma durum geri dönse de yazamaz);
  platform `ClickHouseMigratorIT` 13 (yazar havuzu yazar, okuyamaz, yalnızca açan serviste; yanıt gelmeyen sorgu
  `write-timeout`'ta düşer); reporting `ReadModelIngestIT` 6: yaşam döngüsü (son durum ve huni, rapor aynı satırlar),
  tekrar ve sıra dışı olay, yeniden yayınlanan ödeme bir kez ve iade eksi, bozuk kayıt DLT'ye ve gerisi yazılır,
  ClickHouse 25 sn donukken kayıp ve DLT yok, durdurulan tüketici 60 olayı en çok 3 parçayla yazar (birleştirme
  durdurulmuş); `BookingReportIT` 10 (`asOf` su seviyesi).
* Sözleşme: booking ve payment'ın reporting için yazdığı dört mesaj sözleşmesi (`contracts/reporting`), reporting'in
  `ReadModelEventsContractTest`'i onlara karşı.
* Kır ve gör (step-14.5): 7/7. Sürüm koşulu (booking), yeniden yayının anı (payment), olay kimliğiyle tekilleşme,
  son durumda sürüm, platformun sınırlı denemesi, partiyi durduran bozuk kayıt, olay başına INSERT. İkisi ilk koşuda
  yakalanmadı: donmuş sunucuda yazma hiç düşmüyordu (`write-timeout` eklendi), birleştirme parçaları saymadan önce
  birleştiriyordu (test birleştirmeyi durdurur).

## Seçeneklerin Artı ve Eksileri

### Toplu dinleyici ve toplu INSERT

* İyi, çünkü okuma modeli yayımlanmış bir sözleşmeyle beslenir; şema evrimi CI'da denetleniyor.
* İyi, çünkü parti tek INSERT: az parça; tekrar ve sıra motorun işi.
* İyi, çünkü hata davranışı kodda ve testte: bozuk kayıt DLT'ye, kesinti bekler.
* Kötü, çünkü bir servis daha Kafka tüketiyor; gecikme dinleyicinin `poll`'u kadar (saniyeler, 60 s hedefinin altında).

### Debezium + Kafka Connect sink

* İyi, çünkü kod yazılmaz.
* Kötü, çünkü tablo satırlarını taşır: servislerin iç şeması rapora sızar (ADR-0078); sink silmeyi ve
  `ReplacingMergeTree` sürümünü kendi kurallarıyla ister; Connect kümesi ayrı bir işletme yükü.

### ClickHouse Kafka motoru

* İyi, çünkü ClickHouse kendisi okur, servis gerekmez.
* Kötü, çünkü en az bir kez ve hata davranışı ClickHouse'un içinde (`kafka_handle_error_mode`); Apicurio'nun Avro
  biçimini (kayıt kimliği başlığı) doğrudan okumaz; kapsam ve kişisel veri süzgeci SQL'e düşer.

### PeerDB, MaterializedPostgreSQL

* Kötü, çünkü ikisi de PostgreSQL'in satırlarını çoğaltır (CDC'nin sorunu); PeerDB'nin lisansı ve işletmesi,
  `MaterializedPostgreSQL` deneysel.

### Olay kimliği anahtarda

* İyi, çünkü taşımanın tekrarını (aynı olay ikinci kez) ayıklar.
* Kötü, çünkü payment'ın yeniden yayını yeni kimlik alıyor: aynı tahsilat iki kez sayılırdı. Kimliği saklamak
  payment'a sütun ve ek yazma getirirdi; sürüm zaten durum değişikliğinin kimliği.

### Platformun hata işleyicisi olduğu gibi

* İyi, çünkü servis kod yazmaz.
* Kötü, çünkü toplu dinleyicide denemeler bitince bütün parti DLT'ye gider: ClickHouse'un kısa bir kesintisi okuma
  modelinden olay düşürür, DLT'den geri yükleme elle.

## Ek Bilgiler

* Araştırma: [Backoffice ve rapor için analitik veritabanı](../research/backoffice-ve-rapor-analitik-veritabani.md).
* [Spring Kafka: batch listeners ve hata işleme](https://docs.spring.io/spring-kafka/reference/kafka/annotation-error-handling.html).
* [ClickHouse: ReplacingMergeTree](https://clickhouse.com/docs/engines/table-engines/mergetree-family/replacingmergetree),
  [Kafka motoru](https://clickhouse.com/docs/engines/table-engines/integrations/kafka),
  [Kafka Connect sink](https://clickhouse.com/docs/integrations/kafka/clickhouse-kafka-connect-sink).
* Adım: [step-14.5](../steps/step-14.5.md). İlgili: ADR-0072, ADR-0075, ADR-0078, ADR-0079, ADR-0081.
