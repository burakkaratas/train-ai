# step-14.5: okuma modelinin beslenmesi

**Konu:** alan olayları ClickHouse'a. `reporting-service` `booking.events` ve `payment.events`'i toplu dinler, tablo
başına tek toplu INSERT yazar. Tekrar gelen ve sıra dışı gelen olay raporda bir kez sayılır: anahtar aggregate ve
sürümü. Bozuk kayıt hemen DLT'ye; ClickHouse kesintisinde hiçbir şey kaybolmaz, DLT'ye de boşalmaz.
**ADR:** [ADR-0082](../adr/0082-okuma-modelinin-beslenmesi.md). **Issue:** #28. **Önceki:**
[step-14.4](step-14.4.md). **Sonraki:** step-14.6.

## Bu adımda ne yaptık?

Önce tarama. Olaylar outbox'tan çıkıyor (ADR-0075), Avro ve şema kayıt servisi hazır (ADR-0072), DLT kurtarıcısı
platformda (ADR-0071), `booking_current` 14.4'te. Eksikler taramada çıktı:

* Olayda sıra numarası yok: eski bir olay yenisini ezebilir.
* payment tekrar gelen ödeme isteğinde sonucu **yeni bir olay kimliğiyle ve yayın anıyla** yeniden yayınlıyor: olay
  kimliği aynı durum değişikliğini tanımıyor.
* `PaymentEvent` sağlayıcıyı ve tutarı taşımıyor; gelir raporu ikisini de ister.
* booking'in güncellemesi yalnızca durumla koşullu: PENDING_PAYMENT → PAYING → (ret) PENDING_PAYMENT arasında eski
  okumayla hesaplanmış süre aşımı yazılabiliyor (ABA).

**booking ve payment** (üreticiler):

```text
booking  V8__booking_version.sql   version bigint not null default 1, check (version > 0)
payment  V7__payment_version.sql   aynısı

Booking.open / Payment.pending              -> version 1
her geçiş (with, next, refundUndone)        -> version + 1
update ... where status = :beklenen and version = :önceki      (iyimser kilit)

BookingEvent.version, PaymentEvent.version     long, varsayılan 0 (alan eklenmeden önceki olay)
PaymentEvent.providerId, PaymentEvent.amount   ["null", ...], varsayılan null
```

* payment yeniden yayında `occurredAt = payment.updatedAt()` kullanır: aynı durum değişikliği aynı sürüm ve aynı anla
  gider, okuma modelinde aynı anahtara düşer.
* İadenin geri alınması (sağlayıcıya ulaşılamadı) eski satırı geri yazıyordu; artık yeni bir geçiş:
  `Payment.refundUndone` (REFUNDED → CAPTURED, yeni sürüm).
* reporting için dört mesaj sözleşmesi: `booking-service/src/contractTest/resources/contracts/reporting/` (açıldı,
  onaylandı) ve `payment-service/.../contracts/reporting/events/` (alındı, iade edildi).

**Platform:**

* `ClickHouseIngest`: yazar havuzu (`reporting_ingest`, yalnızca INSERT, HikariCP `clickhouse-ingest`),
  `reservation.clickhouse.ingest.enabled` ile. Donmuş sunucuda hiçbir adım sınırsız beklemez:
  `reservation.clickhouse.ingest.write-timeout` (varsayılan 30 sn; Öğrenilecekler, "Donmuş sunucu"). Bean bir `DataSource` değil, onu taşıyan sınıf: ikinci bir
  `DataSource` Boot'un `JdbcClient`'ını ve sağlık göstergesini belirsiz bırakırdı.
* DLT kurtarıcısı artık bir bean (`reservationKafkaDeadLetterRecoverer`): toplu dinleyici onu doğrudan kullanır.
* testFixtures `ReservationClickHouse.pause()` / `unpause()`: konteyner donar, bağlantı açık kalır, yanıt gelmez.

**reporting-service:**

```text
booking.events ─┐                                 ┌─► fact_booking_status_change   (huni)
                ├─► @KafkaListener(batch = "true") ├─► booking_current              (son durum)
payment.events ─┘   en çok 500 kayıt               ├─► fact_payment                 (gelir)
                    EventBatch.read                └─► ingest_watermark             (asOf)
                      │ okunamayan, sağlayıcısız ─► <topic>.DLT (hemen, parti sürer)
                      ▼
                    ChangeIngest: önce veri (tablo başına tek executeBatch), sonra su seviyesi
                      │ yazılamadı ─► bitmeyen üstel bekleme 0,5 s → 30 s, offset ilerlemez
```

* Göçler V2–V4: `fact_booking_status_change` ve `fact_payment` `ReplacingMergeTree`, anahtar
  `(provider_id, occurred_at, booking_id | payment_id, version)`, ay başına bölüm; `ingest_watermark`
  `ReplacingMergeTree(occurred_at)`, anahtar `source`.
* `asOf` artık tüketicinin su seviyesi: `ingest_watermark`'ta `BOOKING`'in en yeni anı. API değişmedi.
* Hexagonal: `port.in.ChangeIngest`, `port.out.ReadModelWriter`; Kafka `adapter.in.messaging`'te, ClickHouse
  `adapter.out.clickhouse`'ta. Mimari kural `REPORT_PORTS_TAKE_THE_SCOPE_FIRST` yalnızca değer döndüren portlara
  bakar: yazma portu rapor değil.

## Öğrenilecekler

### Olay kimliği değil, aggregate sürümü

En az bir kez teslimde tekilleştirmenin anahtarı "bu olay" değil "bu durum değişikliği" olmalı. Olay kimliği her
yayında yeni olabilir (payment'ın yeniden yayını), sürüm ise durum değiştikçe artar ve aggregate'in kendi satırında
durur. `ReplacingMergeTree` anahtarı aynı iki satırdan birini bırakır: aynı rezervasyonun aynı sürümü kaç kez gelirse
gelsin bir satır. `booking_current` aynı fikrin öbür yüzü: `ReplacingMergeTree(version)` anahtar başına en yüksek
sürümü bırakır, geç gelen eski olay kazanamaz.

### İyimser kilit ABA'yı kapatır

`where status = :beklenen` yalnızca "durum hâlâ aynı mı" diye sorar. Durum A → B → A dönerse eski okuma da geçer. Sürüm
geri dönmez: `where status = :beklenen and version = :önceki` (`BookingVersionIT.aStaleReadCannotOverwriteAStatusThatCameBack`).

### Toplu dinleyicide hata iki türlü

* **Kayıt bozuk** (okunamadı, zorunlu alan yok): yeniden denemek aynı sonucu verir. Dinleyici o kaydı kurtarıcıyla
  hemen DLT'ye yazar, partinin gerisini yazar. `BatchListenerFailedException` da olurdu, ama ArchUnit yalnızca
  `ReservationException` oluşturmaya izin veriyor ve çeviri saf bir fonksiyon.
* **Yazma düştü** (ClickHouse yok, yanıt yok): kayıtlar sağlam, sorun geçici. Parti bitmeyen üstel beklemeyle
  yeniden denenir; offset ilerlemez, tüketici beklerken duraklatılır, gruptan atılmaz. Platformun dört denemesi birkaç
  saniyelik kesintide partiyi DLT'ye boşaltırdı.

`ErrorHandlingDeserializer` okunamayan kaydın hatasını başlığa koyar, değeri `null` bırakır. Başlığı
`SerializationUtils.getExceptionFromHeader` okur, ama yalnızca kendi başlık türünü (`DeserializationExceptionHeader`)
kabul eder: elle eklenmiş, dışarıdan gelmiş bir başlığı yok sayar (sahte başlıkla Java serileştirmesine kapı açılmasın
diye). Test başlığı aynı yoldan koyar: `SerializationUtils.deserializationException(...)`.

### Ham satır sayısını beklemek yarışa açık

`ReplacingMergeTree`'de `SELECT count()` (FINAL'sız) iki şey arasında yarışır: tüketicinin yazması ve ClickHouse'un
arka plan birleştirmesinin tekrarı silmesi. İlk koşuda "3 satır gelsin" bekleyen test 2'de takıldı. Testler artık
monoton bir şeyi bekler: aynı anahtar aynı bölümde sırayla okunur, en son gönderilen olay `FINAL`'da göründüyse
öncekiler de yazılmıştır. Huni son durumdan önce yazılır: son durum geldiyse huni de gelmiştir (tersi değil). Parça
saymak da aynı yarışa açık: birleştirme 60 parçayı saymadan önce birleştirir. O test birleştirmeyi durdurur
(`SYSTEM STOP MERGES`; yetki yönetici kullanıcısında, şemanın sahibinde yok).

### Bir parti, tek istek

JDBC v2 sürücüsü `executeBatch`'i tek INSERT isteğinde gönderir: ClickHouse'ta bir parça. Durdurulup yeniden başlatılan
tüketici biriken 60 olayı tablo başına birkaç INSERT'le yazar (`aStoppedConsumerCatchesUpWithoutLossInAFewInserts`).
Olay başına INSERT olsaydı 60 parça.

### Donmuş sunucu: her adımın süresi

Kapanan sunucu bağlantıyı reddeder, hata hemen gelir. Donmuş sunucu (GC duraklaması, ağ bölünmesi; testte
`docker pause`) bağlantıyı açık tutar, yanıt vermez: süre yoksa istemci sonsuza kadar bekler. JDBC v2'nin varsayılanı
sınırsız. Yazar havuzunda üç süre, hepsi `reservation.clickhouse.ingest.write-timeout`'tan (varsayılan 30 sn, Kafka
tüketicisinin `max.poll.interval.ms`'inin altında):

* Bağlantının kurulması: sürücünün `socket_timeout`'u. Sürücü bağlanırken sunucuya ilk sorguyu atar; havuz tembel
  açılır, ilk bağlantı ilk olayla.
* Yazma: ödünç verilen her bağlantıya `Connection.setNetworkTimeout`. `socket_timeout` burada işe yaramaz: JDBC v2
  `getNetworkTimeout()`'ta 0 döner, HikariCP bağlantıyı kurduktan sonra o 0'ı (sınırsız) geri yazar. Küçük bir
  programla ölçüldü: `socket_timeout=1000` ile tek bağlantıda 2 sn'lik sorgu 1 sn'de düştü, `setNetworkTimeout(0)`
  sonrası bitti, `setNetworkTimeout(1000)` ile yine 1 sn'de düştü.
* Havuzdan bağlantı almak ve doğrulamak: HikariCP'nin `connectionTimeout` ve `validationTimeout`'u.

Havuzu açılışta kurmak da bir yoldu, ama `training` profilinde (imajda AOT eğitimi) ClickHouse yok (ADR-0067).

### Spring 7.1'de kalkan parçalar

`-Werror` iki kullanımdan kalkmayı yakaladı: `SerializationUtils.VALUE_DESERIALIZER_EXCEPTION_HEADER` yerine
`KafkaUtils`'teki sabit; `ParameterizedPreparedStatementSetter` ve onu alan `batchUpdate` yerine
`BatchPreparedStatementSetter` ve sınıfın içinde küçük bir arayüz. Üretilen Avro sınıflarında setter yok (kendi
`SpecificCompiler`'ımız, ADR-0072): olayın bir alanı değişmiş kopyası testte fabrikadan.

## Kendin dene

```bash
# Altyapı (Kafka, şema kayıt servisi, ClickHouse) ve servisler
docker compose -f infra/compose.yaml -f infra/compose.apps.yaml up -d

# 1. Bir rezervasyon aç, öde (step-09'un akışı); sonra ClickHouse'ta:
#    SELECT status, version FROM reporting.booking_current FINAL ORDER BY updated_at DESC LIMIT 1
#    SELECT status, version FROM reporting.fact_booking_status_change FINAL ORDER BY occurred_at DESC LIMIT 5
#    SELECT outcome, signed_amount, version FROM reporting.fact_payment FINAL ORDER BY occurred_at DESC LIMIT 5

# 2. Parça sayısı: reporting'i durdur, birkaç rezervasyon aç, yeniden başlat
#    SELECT table, count() FROM system.parts WHERE database = 'reporting' AND active GROUP BY table

# 3. Testler (Docker)
(cd reporting-service && ./gradlew test contractTest integrationTest)
(cd booking-service && ./gradlew integrationTest --tests '*BookingVersionIT')
```

## Kır ve gör

Her deney bir satırı değiştirdi, hedef testi koştu, dosyayı geri aldı.

1. **booking'in güncellemesi sürümü sormazsa** (`and version = :previous` yerine `and :previous >= 0`).
   `BookingVersionIT.aStaleReadCannotOverwriteAStatusThatCameBack` düştü: sürüm 1'den hesaplanan yazma, sürümü 3 olan
   satıra yazıldı (PENDING_PAYMENT → PAYING → PENDING_PAYMENT arasında ABA).
2. **payment yeniden yayında yayın anını kullanırsa** (`payment.updatedAt()` yerine `clock.instant()`).
   `PaymentServiceTest.aRepublishedResultKeepsItsVersionAndItsMoment` düştü: iki yayının anı `10:00` ve `10:01`. Okuma
   modelinde anahtar `occurred_at`'ı içerdiği için aynı tahsilat iki satır olurdu.
3. **`fact_payment` olay kimliğiyle tekilleşirse** (anahtarın sonu `version` yerine `message_id`).
   `aRepublishedPaymentIsCountedOnceAndARefundIsNegative` düştü: `FINAL`'da `CAPTURED 480` iki kez; net gelir 0 yerine
   480 olurdu.
4. **Son durumda sürüm yazılmazsa** (`booking_current`'a hep 1). `duplicateAndOutOfOrderEventsLeaveOneRowPerChange`
   düştü: son durum `PENDING_PAYMENT 1` kaldı (beklenen `PAYING 2`); eşit sürümde son eklenen kazanır, geç gelen eski
   olay yeniyi ezdi.
5. **Platformun sınırlı yeniden denemesi** (reporting'in `DefaultErrorHandler` bean'i kaldırıldı). İlk koşuda test
   **geçti**: yazar havuzu tembel açılıyor, ilk bağlantı donma sırasında kuruluyordu; sürücü sunucudan yanıt bekleyip
   24 sn asılı kaldı, ClickHouse dönünce yazdı. Hiç hata olmadığı için yeniden deneme politikası sınanmamıştı; üretimde
   de donmuş bir sunucu dinleyici thread'ini sınırsız tutardı. Düzeltme: `write-timeout` (Öğrenilecekler, "Donmuş
   sunucu"), testte 2 sn ve donma 25 sn. Yeniden koşuda düştü: rezervasyon `booking.events.DLT`'de. Bizim bitmeyen
   beklememizle aynı test geçer.
6. **Bozuk kayıt partiyi durdurursa** (DLT'ye yazmak yerine `throw`).
   `aBadRecordGoesToTheDeadLetterTopicAndTheRestIsWritten` düştü: okunamayan kayıt DLT'ye hiç gitmedi, onun bölümü
   bitmeyen yeniden denemede takıldı. Sağlayıcısız olay başka bir bölümdeydi, o DLT'ye gitti.
7. **Olay başına INSERT** (huni satırları tek tek). `aStoppedConsumerCatchesUpWithoutLossInAFewInserts` önce **geçti**:
   arka plan birleştirmesi 60 parçayı saymadan önce birleştiriyordu. Test artık birleştirmeyi durdurur
   (`SYSTEM STOP MERGES`, yönetici kullanıcısıyla). Yeniden koşuda düştü: 33 parça (en çok 3 beklenir).

Sonuç 7/7. İki deney ilk koşuda yakalanmadı; ikisi de testteki bir boşluğu gösterdi, biri üretimdeki bir boşluğu da.
