# step-09: Saga, koreografi: ödeme olaylarla, 202 ve sorgulama, telafi iade

**Konu:** Rezervasyonun ödemesi senkron HTTP zincirinden koreografi saga'ya geçer: her servis kendi olayını yayınlar,
başkalarınınkini dinler; merkezde yönetici yok. **ADR:** [ADR-0074](../adr/0074-saga-koreografi.md). **Issue:** #11.
**Önceki:** [step-08.3](step-08.3.md) (bağlantı ayarları). **Sonraki:** step-10 (Transactional Outbox).

## Bu adımda ne yaptık?

Önce tarama: ödeme step-05.5'ten (ADR-0047) beri senkron zincirdi (booking → payment HTTP → inventory HTTP, satılamazsa
aynı istekte iade). Olaylar (ADR-0072) yalnızca bildirim içindi: tek topic `booking.events`, tek tüketici notification.
Süre aşımı işi (ADR-0044) yarıda kalan isteği payment'a sorarak kapatıyordu; satış onayı (ADR-0042) zaten
tekrarlanabilirdi; payment'ın etkin ödeme indeksi bir rezervasyona tek ödeme bırakıyordu. Bunlar kaldı, üzerine kuruldu.

Kararlar (dört soru turu, hepsinde önerilen):

* **Yanıt:** `POST /bookings/{id}/payment` 202 ve `PAYING` döner, `Location` rezervasyon; sonuç sorgulanır.
* **Kayıp olay:** süre aşımı işi emniyet ağı (`PAYING`'i de kapatır); outbox step-10'da.
* **Senkron yol** kalkar; yalnızca koreografi. payment'ın `POST /payments` ucu kalır (servisler arası değil).
* **Topic:** servis başına bir topic (`payment.events`, `inventory.events` yeni), tür alanda.
* **Ret:** rezervasyon yeniden ödeme bekler, nedeni yanıtta (`paymentFailure`); issue metnindeki "ret → iptal"den
  bilinçli sapma. Telafi: para alınıp satılamayınca iade, `FAILED`.
* **Ölçüm:** kind + `BookingFlowSimulation` (ödeme 202, sonuç sorgulanır).

Akış ve tablo ADR-0074'te. Kod:

```
booking-service/src/main/avro/BookingEvent.avsc                 PAYMENT_REQUESTED sembolü, payment alanı (PaymentRequest)
payment-service/src/main/avro/PaymentEvent.avsc                 yeni: CAPTURED, DECLINED, FAILED, REFUNDED
inventory-service/src/main/avro/SaleEvent.avsc                  yeni: SOLD, REJECTED
booking .../domain/Booking, BookingStatus                       PAYING, paying(), paymentFailed(), isOpen(); paymentFailure
booking .../db/migration/V7__booking_paying.sql                 PAYING, payment_failure, kısıtlar üst tabloda ve her bölümde
booking .../application/port/in/PaymentOutcomes                 paymentFailed, sold, refunded
booking .../application/service/BookingService                  pay: PAYING + olay; sonuçlar PAYING'e koşullu; expire PAYING'i de kapatır
booking .../adapter/in/messaging/                               PaymentEventListener, SaleEventListener, DeadLetterConfiguration
booking .../adapter/in/web/BookingController, BookingResponse   202 + Location, paymentFailure
booking .../adapter/out/payment/                                charge kalktı; refund ve active kaldı (emniyet ağı)
payment .../db/migration/V5__payment_request_key.sql            request_key, kısmi tekil indeks
payment .../application/service/PaymentService                  request (anahtarla tek ödeme, tekrarı yeniden yayınlar); her sonuç yayınlanır
payment .../adapter/in/messaging/, adapter/out/messaging/       BookingEventListener, SaleEventListener (iade); KafkaPaymentEvents
inventory .../db/migration/V12__booking_allocation.sql          rezervasyonun ayırması (olaydan)
inventory .../application/service/BookingSaleService            ayırma olaydan, satış ödemeden; red REJECTED
inventory .../adapter/in/messaging/, adapter/out/messaging/     BookingEventListener, PaymentEventListener; KafkaSaleEvents
notification .../BookingEventMapper                             PAYMENT_REQUESTED bildirimsiz
platform-starter/src/contractTestFixtures/.../contract/         SentMessages, ProducerMessagingContract, ConsumerMessages (birleşimin dalı anahtarlarla)
platform-starter/src/testFixtures/.../ReservationKafkaContextCustomizerFactory   Testcontainers Kafka modülü yoksa bağlanmaz
infra/smoke/smoke.sh, infra/load-tests/.../BookingFlowSimulation    202, sonucu sorgulama; izde beş servis, tüketici span'leri
```

Testler: `BookingServiceTest` (`Pay` 7, `Outcome` 6, `Expire`'a iki emniyet ağı testi), `BookingTest` (yeni geçişler),
`OutcomeListenersTest`, `BookingEventMapperTest` (her iki serviste); `PaymentServiceTest` (istek, tekrar, eşzamanlı
tekrar, başka etkin ödeme, ulaşılamayan sağlayıcı, yayınlar), `PaymentEventMapperTest`; `BookingSaleServiceTest`
(inventory); sözleşmeler üç yönde (booking 15, payment 7, inventory 17, notification 2 test); IT'ler: `BookingPaymentIT`
(12; olayları test yayınlar, `SagaEvents`), `BookingEventsIT` (`CREATED`, `PAYMENT_REQUESTED`, `CONFIRMED`),
`BookingExpiryIT` (`PAYING` emniyet ağı), `PaymentEventsIT` (5), `BookingSaleIT` (3).

## Öğrenilecekler

### Koreografide herkes yalnızca kendi kararını verir

Senkron zincirde booking payment'ın hata kodlarını kendi kodlarına çeviriyor ve iade kararını veriyordu: payment'ın ve
inventory'nin iş kurallarını biliyordu. Koreografide booking'in kararı yalnızca kendi durumu: `PAYING` yaz, sonucu oku.
İadeyi payment verir (inventory'nin reddini gördüğü için), satışı inventory (ödemenin alındığını gördüğü için). Üç hata
kodu (`BKG-BUS-0005`, `BKG-BUS-0007`, `BKG-API-0001`) bu yüzden emekli oldu.

### Bedel: akış hiçbir yerde tek parça yazılı değil

"Ödeme nasıl işliyor?" sorusunun cevabı dört servisin dinleyicilerine dağıldı. Harita ADR-0074'teki şema ve izdir:
tek bir istek beş serviste tek trace (Kafka başlıklarında `traceparent`), smoke bunu denetler. step-11'deki orkestrasyon
aynı akışı tek bir yerde yazacak; karşılaştırma orada.

### Tekrarlanan olaya karşı durum makinesi

Kafka en az bir kez getirir. notification bunu `processed_event` tablosuyla çözüyordu (e-posta geri alınamaz). Saga
adımlarının yan etkisi ise zaten bir durum geçişi: `PAYING → CONFIRMED` bir kez olur, ikinci `SOLD` geçişi bulamaz.
Koşullu güncelleme (`where status = 'PAYING'`) yarışı, filtre tekrarı karşılar. Kır ve gör 1'de filtre kaldırıldı:
koşullu güncelleme veriyi yine korudu ama tekrar gelen olay `PLT-SYS-0001` fırlattı. Dinleyicide bunun anlamı yeniden
deneme ve DLT'dir. Korumanın iki katmanı ayrı işler görüyor.

### Topic'ler arası sıra yok

Her olayın anahtarı rezervasyonun kimliği: bir topic içinde sıra var. Topic'ler arasında yok. inventory ödemenin
alındığını (`payment.events`), rezervasyonun ayırmasını (`booking.events`) görmeden duyabilir. Bu yüzden ayırma bilinmezse
satış hata fırlatır (`INV-SYS-0002`) ve yeniden denenir; testte (`BookingSaleIT`) ödeme ayırma yazılınca gönderilir.

### Emniyet ağı ve bilinen boşluk

Yayın hâlâ yazmadan sonra, en çok bir kez. Olay kaybolursa rezervasyon `PAYING`'de kalır. Süre aşımı işi tutmanın
bitişinde payment'a HTTP ile sorar: ödeme yoksa `EXPIRED`, alınmışsa satışı HTTP ile tamamlar. Kır ve gör 2'de iş
`PAYING`'i görmeyecek biçimde bozuldu: iki test rezervasyonun sonsuza dek `PAYING` kaldığını gösterdi. Outbox (step-10)
olay kaybının penceresini kapatacak.

### Birleşimin dalı ve tür bilgisi

Avro birleşimi (`SlotAllocation | QuantityAllocation | RangeAllocation`) JSON'da tür adı taşımaz. Sözleşme testinin
tüketici tarafı gövdeyi kayda çevirirken bilinmeyen anahtarları yok sayıp ilk uyan dalı alıyordu: adet ayırması slot
ayırması olarak okundu (kır ve gör 4). `ConsumerMessages.strict` dalı anahtarlarla seçer: dalın alanları gövdenin bütün
anahtarlarını kapsamalı.

### Java özellikleri

Sonuç dinleyicileri `switch` ifadesinde enum'un her sembolünü sayar (`case CAPTURED, UNKNOWN ->`): yeni sembol
eklenince derleyici eksik dalı söyler. inventory'nin satışı mühürlü `Target`'ı desenle açar (`case Target.Slot slot ->`);
payment'ın sağlayıcı sonucu (`Captured`/`Declined`) aynı biçimde.

## Kendin dene

```bash
# 1. Birim ve sözleşme testleri (sırayla, platform-starter önce)
(cd booking-service && ./gradlew test contractTest)
(cd payment-service && ./gradlew test contractTest)
(cd inventory-service && ./gradlew test contractTest)

# 2. Saga'nın IT'leri (Docker)
(cd booking-service && ./gradlew integrationTest --tests '*BookingPaymentIT' --tests '*BookingExpiryIT' --tests '*BookingEventsIT')
(cd payment-service && ./gradlew integrationTest --tests '*PaymentEventsIT')
(cd inventory-service && ./gradlew integrationTest --tests '*BookingSaleIT')

# 3. Sistemde (compose ya da kind): öde ve sorgula
infra/smoke/smoke.sh
#   "ödeme istendi (202)" -> "yetersiz bakiye reddedildi, rezervasyon yeniden ödeme bekliyor" -> "ödendi ve satıldı"

# 4. Akışı Kafka'da izle (kind)
kubectl -n reservation exec deploy/kafka -- /opt/kafka/bin/kafka-console-consumer.sh --bootstrap-server localhost:9092 \
  --topic payment.events --from-beginning --property print.key=true --max-messages 5
#   değer Avro (ikili); anahtar rezervasyonun kimliği

# 5. Yük (kind ayakta)
cd infra/load-tests && ./gradlew gatlingRun --simulation com.reservation.loadtest.booking.BookingFlowSimulation \
  -Ploadtest.rate=15 -Ploadtest.seconds=60 -Ploadtest.rampSeconds=20
```

## Ölçüm

Tablo ADR-0074'te. Özet: kind, 15 rezervasyon/s, hata 0. Ödeme isteğinin p95'i senkron yolda 279 ms'ydi, şimdi
29-58 ms. Zincir 200 ms'lik ilk sorguya yetişiyor (ısınmış koşuda her ödeme ilk sorguda `CONFIRMED`). 25 ms aralıkla
sonuç 202'den ortalama 30-66 ms sonra görünüyor (ödeme başına 1,84 sorgu). Sorgu p95'i 13-16 ms.

Önceki adımın koşusu (step-08.3) aynı yük ve aynı test values ile; kind'a bu adımın dört servis imajı yüklendi
(gateway değişmedi). Koşular: `-Ploadtest.rate=15 -Ploadtest.seconds=60 -Ploadtest.rampSeconds=20`, son koşuda
`-Ploadtest.pollMillis=25`.

## Kır ve gör

1. **Tekrar gelen sonucun filtresi kalkarsa.** `BookingService.settle`'da `PAYING` filtresi silindi (yalnızca koşullu
   güncelleme kaldı): `BookingServiceTest` iki testte düştü. `aRepeatedOutcomeIsIgnored` ve
   `bookingsAreCountedByKindAndStatus`, ikisi de `SystemException: PLT-SYS-0001`: kapanmış rezervasyonda `confirmed()`
   bir programlama hatası sayılıyor. Dinleyicide bu, yeniden deneme ve sonunda `inventory.events.DLT` demek. Ödenmemiş
   rezervasyona gelen `SOLD` testi (`anOutcomeForABookingNotPayingIsIgnored`) düşmedi: koşullu güncelleme
   (`status = 'PAYING'`) satırı yine yazmadı. İki katman ayrı işler görüyor: filtre tekrarı sessiz kılar, koşul yarışı
   korur.
2. **Süre aşımı işi `PAYING`'i görmezse.** `expire`'ın filtresi `isOpen` yerine yalnızca `PENDING_PAYMENT` yapıldı:
   `aPayingBookingWithoutAPaymentExpires` (`expected: EXPIRED but was: PAYING`) ve
   `aPayingBookingWithACapturedPaymentIsSold` (`expected: CONFIRMED but was: PAYING`) düştü. Emniyet ağı olmadan kaybolan
   olay rezervasyonu ve tutmayı sonsuza dek kilitler.
3. **Kısıt `PAYING`'i bilmezse.** V7'de `booking_payment_check` eski hâliyle (`status in ('PENDING_PAYMENT', 'EXPIRED')
   = (payment_id is null)`) bırakıldı: `BookingPaymentIT`'in 11 testinden 9'u düştü, ödeme isteği 500
   (`Status expected:<202 ACCEPTED> but was:<500 INTERNAL_SERVER_ERROR>`; eşzamanlı testte `[500, 500, 500, 500, 500]`).
   `PAYING`'de ödeme kimliği henüz yok, eski kısıt onu reddediyor. Birim testleri (bellekteki depo) bunu göremez.
4. **Birleşimin yanlış dalı (bulgu).** inventory'nin tüketici sözleşme testi ilk koşuda düştü: `QuantityAllocation`
   gövdesi `SlotAllocation` olarak okundu. Platformun `AvroRecords.toRecord`'u bilinmeyen anahtarları yok sayıp birleşimin
   ilk uyan dalını alıyordu (`section` anahtarı slot dalında yok, yine de uydu). step-08.2'de biliniyordu, adet ayırması
   sözleşmenin dışında bırakılmıştı (ADR-0048 güncellemesi); inventory adet satışını da tükettiği için artık kaçınılmazdı.
   `ConsumerMessages.strict` dalı anahtarların kapsamıyla seçer; inventory'nin sözleşme testleri (17) geçti.
5. **Dilim testlerinde Kafka modülü yok (bulgu).** inventory'ye `reservation.kafka` eklenince 33 `@WebMvcTest` düştü:
   `NoClassDefFoundError: org/testcontainers/kafka/KafkaContainer`. `reservation.kafka.client-id` ortamda olduğu için
   platformun Kafka özelleştiricisi container'ı başlatmaya çalışıyordu; Testcontainers'ın Kafka modülü yalnızca
   `integrationTest`'in sınıf yolunda. Dilim dinleyicileri yüklemez: özelleştirici modül yoksa bağlanmaz
   (`ClassUtils.isPresent`). booking ve notification'da dilim testi olmadığı için step-08.2'de görünmemişti.
6. **Boş olabilen sütunda tekil indeks (bulgu).** payment'ın `SchemaIT`'i düştü:
   `unique_indexes_with_nullable_columns payment_request_key` (pg-index-health). HTTP ödemelerinde `request_key` boş;
   PostgreSQL boşları ayrı sayar (NULLS DISTINCT), indeks doğru çalışıyordu ama okuyana açık değildi. İndeks kısmi
   oldu (`where request_key is not null`), V5 henüz yayımlanmadığı için yerinde düzeltildi. CI'da bir kural daha düştü:
   `migrationsBuildIndexesWithoutLocking` (ArchUnit, ADR-0052), çünkü `payment` var olan, dolu bir tablo ve düz
   `create index` indeks bitene kadar yazmayı durdurur. Yerelde `architectureTest`'i (`check`'in parçası) koşmamıştım.
   V5 yalnızca sütunu ekliyor, indeksi V6 `concurrently` ile ve işlem dışında kuruyor (`.sql.conf`).
7. **Tekrar şimdiki hali döner (bulgu).** kind'da smoke'un tekrar adımı düştü: `aynı anahtarla tekrar aynı yanıtı
   döndü: .status = 'CONFIRMED', beklenen 'PAYING'`. Controller tekrarda kaydedilmiş yanıtı değil rezervasyonu yeniden
   okur (OpenAPI'de de yazılı); sonuç iki istek arasında gelmişti. IT görmemişti, çünkü orada sonuç olayı yoktu.
   `aRepeatAfterTheOutcomeShowsIt` eklendi, smoke iki durumu da kabul eder.
8. **`Location` iç adresi gösteriyor.** Aynı yanıtta `location: http://booking-service:8082/api/v1/bookings/...`:
   booking `X-Forwarded-*`'ı okumuyor, adres gateway'in arkasındaki adres. step-01.14'ten bilinen sorun, roadmap'te
   step-12'de (`trusted-proxies`). İstemci adresi kendisi kurar; smoke yalnızca yolu denetler.
9. **Emniyet ağının metrikleri denetlenmiyordu (bulgu).** PIT booking'de iki mutantı sağ buldu: `sell`'deki
   `metrics.confirmed` ve `metrics.failed` çağrıları silinince hiçbir test düşmedi. Metrik testi yalnızca olay yolunu
   (`sold`, `refunded`) sayıyordu; `sell`'i artık yalnızca süre aşımı işi çağırıyor. İki emniyet ağı testi sayacı da
   denetliyor, skor %94,7'den %97,4'e çıktı (kalan iki mutant `Contact.toString`'de, kapsanmıyor).

