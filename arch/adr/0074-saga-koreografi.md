---
status: "accepted"
date: 2026-12-22
decision-makers: [proje ekibi]
---

# Ödeme koreografi saga ile: istek 202 ve `PAYING`, sonuç olaylarla (servis başına topic), telafi iade; emniyet ağı süre aşımı işi, outbox step-10'da

## Bağlam ve Problem

step-05.5'ten (ADR-0047) beri ödeme senkron bir zincirdi: müşterinin `POST /bookings/{id}/payment` isteği booking'de
bekler, booking payment'a HTTP ile parayı aldırır, sonra inventory'ye HTTP ile satışı onaylatır; satış reddedilirse
aynı istekte iade eder. Zincirin bilinen sınırları (issue #11):

* İstek, en yavaş iki servisin toplamı kadar sürer; ikisinin de yeniden denemesi (ADR-0069, bütçe ≈ 9,3 s) müşterinin
  bağlantısında beklenir. step-07'de "zaman aşımına uğrayan satış" ve "geç yanıt veren sağlayıcı" senaryoları bu yüzden
  502 dönüyordu, müşteri yeniden deniyordu.
* booking, payment'ın ve inventory'nin durumunu bilmek zorunda: payment'ın hata kodlarını kendi kodlarına çevirir
  (`BKG-BUS-0005`, `BKG-BUS-0007`, `BKG-API-0001`), inventory'nin reddini iade kararına bağlar.
* İstek yarıda kalırsa (booking pod'u öldü) para alınmış ama rezervasyon yazılmamış olabilir: süre aşımı işi (ADR-0044)
  bunu sonradan bulur.
* Olaylar (ADR-0072) yalnızca bildirim içindi; servisler arası iş HTTP'deydi.

Soru: ödeme, servislerin birbirine komut vermeden, yalnızca kendi olaylarını yayınlayıp başkalarınınkini dinleyerek
nasıl ilerler? Kayıp ya da tekrarlanan olay, ret, satılamayan tutma ve gecikmeli olay nasıl telafi edilir?

## Karar Etkenleri

* Saga'nın her adımı yerel bir işlem ve bir olay; servisler arası dağıtık işlem yok (2PC yok).
* Her tüketici tekrarlanan olaya dayanıklı olmalı: Kafka en az bir kez getirir (ADR-0072), yayın da en çok bir kez
  (outbox step-10'a kadar). Kayıp olayı bir emniyet ağı yakalamalı.
* Müşterinin bekleme süresi servislerin süresinden bağımsız olmalı.
* Var olan kurallar kalır: Idempotency-Key (ADR-0047), etkin ödeme tekilliği (payment'ın kısmi tekil indeksi), satış
  onayının tekrarlanabilirliği (ADR-0042), süre aşımı işi (ADR-0044), sözleşme testleri (ADR-0048, ADR-0072).
* Olay şemaları FULL_TRANSITIVE evrilir (ADR-0072): yalnızca varsayılanlı alan ve enum sembolü eklenir.
* Orkestrasyon step-11'de aynı akışla karşılaştırılacak: koreografinin sınırları burada yazılmalı.

## Değerlendirilen Seçenekler

1. Yanıt: 202 + `PAYING`, sonuç rezervasyon sorgulanarak (seçildi) / istek sonucu bekler (uzun yoklama, `DeferredResult`)
   / Server-Sent Events.
2. Topic: servis başına bir olay topic'i, tür alanıyla (seçildi) / olay türü başına topic / tek `saga.events` topic'i.
3. Kayıp olay: süre aşımı işi emniyet ağı, outbox step-10'da (seçildi) / bu adımda outbox / emniyet ağı yok.
4. Senkron yol: kalkar, yalnızca koreografi (seçildi) / iki yol yan yana (özellik bayrağı).
5. Ret: rezervasyon yeniden ödeme bekler, nedeni yanıtta (seçildi) / ret → iptal ve tutma bırakılır (issue metni) /
   belirli sayıda denemeden sonra iptal.
6. Tekrarlanan olay: durum makinesi ve koşullu yazma (seçildi) / `processed_event` tablosu (notification'daki gibi).

## Karar

### Akış

```
müşteri ──POST /payment──▶ booking: PENDING_PAYMENT → PAYING (koşullu), 202 + Location
                           booking.events  PAYMENT_REQUESTED {method, requestKey}
                                │
              ┌─────────────────┴──────────────────┐
              ▼                                    ▼
payment: request_key ile tek ödeme;      inventory: booking_allocation'a ayırmayı yazar
sağlayıcıya gider                         (CREATED ya da PAYMENT_REQUESTED'dan)
payment.events  CAPTURED | DECLINED | FAILED
     │                 │
     ▼                 ▼
inventory (CAPTURED): müşteri adına satış onayı       booking (DECLINED, FAILED): PAYING → PENDING_PAYMENT
inventory.events  SOLD | REJECTED                       + paymentFailure (ör. INSUFFICIENT_FUNDS,
     │               │                                    provider-unreachable); yeni anahtarla yeniden ödenir
     ▼               ▼
booking (SOLD):   payment (REJECTED): iade (telafi)
PAYING → CONFIRMED  payment.events  REFUNDED
                         │
                         ▼
                    booking (REFUNDED): PAYING → FAILED
```

Her olayın anahtarı rezervasyonun kimliği: bir rezervasyonun olayları her topic'te aynı bölümde, sırayla. Topic'ler
arasında sıra yok (aşağıda).

### Yanıt: 202 ve sorgulama

`POST /api/v1/bookings/{id}/payment` beklemez: rezervasyonu `PAYING` yazar (koşullu güncelleme, `status =
'PENDING_PAYMENT'`), olayı yayınlar ve `202 Accepted` döner; gövde rezervasyon, `Location` onun adresi. Müşteri
`GET /api/v1/bookings/{id}` ile sonucu sorgular: `CONFIRMED`, `FAILED` ya da ret nedeniyle yeniden `PENDING_PAYMENT`.
Aynı Idempotency-Key ile tekrarlanan istek yeniden yayınlamaz; rezervasyonun şimdiki halini döner (ADR-0047),
sonuç bu arada geldiyse `CONFIRMED`. `Location` gateway arkasında henüz iç adresi taşır (`X-Forwarded-*`, step-12).
Başka bir anahtarla gelen ikinci istek `PAYING`'i görür: `409 BKG-BUS-0004`. Aynı anda gelen beş istekten biri yazar,
öbürleri 409.

Yeni durum `PAYING` booking'in tablosunda (V7): durum kısıtı onu da kabul eder, `payment_check` `PAYING`'de ödeme
kimliğini boş ister, `payment_failure` yalnızca `PENDING_PAYMENT`'ta dolu olabilir. booking bölünmüş tablo (ADR-0052):
kısıtlar üst tabloda ve her bölümde (`pg_inherits`) değişir.

OpenAPI'de `200` → `202` bilinçli kırıcı değişiklik; `422`/`502`/`503` yanıtları kalktı (para bu istekte alınmıyor,
servis çağrısı yok). oasdiff yalnızca PR'da çalışır; main'e doğrudan gidildiği için değişiklik burada belgelenir.

### Topic'ler ve olaylar

Servis başına bir topic, olayın türü alanda (ADR-0072'deki `booking.events` gibi):

| Topic | Üretici | Türler | Dinleyenler |
| --- | --- | --- | --- |
| `booking.events` | booking | `CREATED`, `PAYMENT_REQUESTED` (yeni), `CONFIRMED`, `FAILED`, `EXPIRED` | payment (`PAYMENT_REQUESTED`), inventory (`CREATED`, `PAYMENT_REQUESTED`), notification |
| `payment.events` (yeni) | payment | `CAPTURED`, `DECLINED`, `FAILED`, `REFUNDED` | inventory (`CAPTURED`), booking (`DECLINED`, `FAILED`, `REFUNDED`) |
| `inventory.events` (yeni) | inventory | `SOLD`, `REJECTED` | booking (`SOLD`), payment (`REJECTED`) |

Şema evrimi FULL_TRANSITIVE içinde: `BookingEvent`'e `PAYMENT_REQUESTED` sembolü (enum'un varsayılanı `UNKNOWN`, eski
tüketici yeni türü `UNKNOWN` okur ve atlar) ve varsayılanı `null` olan `payment` alanı (`PaymentRequest{method,
requestKey}`) eklendi. Yeni şemalar `PaymentEvent` ve `SaleEvent` aynı kuralla: tür enum'unun varsayılanı `UNKNOWN`,
isteğe bağlı alanlar `["null", ...]`. Her dinleyici tanımadığı türü atlar; notification `PAYMENT_REQUESTED`'ı da
(bildirim sonuçta, onay ya da başarısızlıkta).

Topic'i üreticisi açar (`ReservationTopics.topic`, ADR-0072); tüketici yalnızca kendi `<topic>.DLT`'sini açar. Bir
servis topic'i henüz yokken dinlemeye başlarsa istemci meta veriyi yeniden ister, topic açılınca bölümleri alır ve
`earliest` (ADR-0072) baştan okur: step-08.2'den beri compose'ta notification booking'den önce açılıyor, smoke iki
e-postayı da buluyor. Kafka kendiliğinden topic açmaz (ADR-0072); payment ve inventory booking'den önce açılır, booking
onların topic'ini hazır bulur. Testte üreticinin yerine test açar (`SagaEvents`,
`PaymentEventsIT.Topics`, `BookingSaleIT.Topics`).

DLT topic başına bir tane: `booking.events.DLT`'ye payment, inventory ve notification'ın grupları yazar. Spring Kafka'nın
`DeadLetterPublishingRecoverer`'ı her kayda `kafka_dlt-original-consumer-group` başlığını ekler; inceleyen ya da
yeniden oynatan bu başlıkla ayırır. Grup başına DLT (`<topic>.<grup>.DLT`) gerekirse platformdaki tek bir isimle gelir.

### Payment: olayla gelen istek

payment `PAYMENT_REQUESTED`'ı `PaymentRequests.request` olarak işler:

* Anahtar booking'den gelir: rezervasyonun kimliği ve müşterinin Idempotency-Key'inden UUID v3 (`paymentKey`, ADR-0047
  ile aynı). payment onu ödemenin satırında saklar (`request_key`, V5; tekil indeks yalnızca dolu satırlarda).
* Aynı anahtar ikinci kez gelirse yeni ödeme açılmaz. Ödeme sonuçlanmışsa sonuç yeniden yayınlanır (ilk yayın kaybolmuş
  olabilir); sürüyorsa beklenir (sonucu isteğin kendisi ya da takılı ödeme işi yayınlar).
* Yazma hedefsiz `on conflict do nothing`: hem etkin ödeme indeksi hem anahtar indeksi satırı yazdırmaz. Aynı istek aynı
  anda iki kez gelirse kazananın sonucu yeniden yayınlanır. Rezervasyonun başka bir anahtarla etkin ödemesi varsa istek
  uyarıyla atlanır (booking'in koşullu güncellemesi bunu zaten önler).
* Sağlayıcıya ulaşılamazsa ödeme `FAILED` yazılır ve yayınlanır; hata dinleyiciye dönmez. Dönseydi yeniden deneme aynı
  anahtarı bulur, `FAILED`'i yeniden yayınlardı; bekleyen bir şey yok.
* Her sonuç (yakalama, ret, başarısızlık, iade, takılı ödeme işinin kapattığı ödeme) koşullu güncellemenin ardından
  yayınlanır. Yazamayan yayınlamaz.

HTTP ucu (`POST /api/v1/payments`) kalır: servisler arası yol değil, doğrudan istemci ve step-11 orkestrasyonu için.
Kendi Idempotency-Key'i ve sonucu yanıtta; o yol da sonucu yayınlar.

### Inventory: ayırma olaydan, satış ödemeden

Ödeme olayı tutmanın ne olduğunu taşımaz; inventory onu rezervasyonun olayından öğrenir: `CREATED` ve
`PAYMENT_REQUESTED` ayırmayı (tür, tutma, tutan, etkinlik ve bölüm ya da kaynak) `booking_allocation`'a yazar (V12;
`on conflict do nothing`, ilk yazılan kalır). `CAPTURED` gelince satış onayı müşteri adına yapılır (`SlotHoldCommands`,
`QuantityHoldCommands`, `RangeHoldCommands.confirm`, satıcı `booking-service`; ADR-0042'nin tekrarlanabilir onayı). İş
kuralı reddederse (tutma düştü, yer kalmadı) `REJECTED` nedeniyle yayınlanır, hata dinleyiciye dönmez. Ayırma henüz
yoksa (ödeme rezervasyonun olayından önce geldi) `INV-SYS-0002` fırlar: bloklayan yeniden deneme, sonra DLT. Gerçekte
rezervasyon ödemeden çok önce açılır; tekrar gelen `CAPTURED` aynı satışı döner, `SOLD` yeniden yayınlanır.

### Booking: sonuç olaylardan

`PaymentOutcomes` (booking'in giriş portu): `paymentFailed` (`DECLINED` ve `FAILED`), `sold`, `refunded`. Üçü de yalnızca
`PAYING` rezervasyona yazar ve `status = 'PAYING'` koşuluyla günceller. Rezervasyon `PAYING` değilse (olay ikinci kez
geldi, süre aşımı işi kapattı, rezervasyon bu serviste yok) olay info logla atlanır. Kapanan rezervasyonun olayı
yayınlanır, süre aşımı tetiği kaldırılır.

### Telafi ve ret

* **Para alındı, satış reddedildi:** telafi iade. inventory `REJECTED` yayınlar, payment parayı iade eder ve `REFUNDED`
  yayınlar, booking `FAILED` yazar. Bildirim "başarısız" e-postasıdır (ADR-0072).
* **Ret (sağlayıcı reddetti ya da ona ulaşılamadı):** para alınmadı, geri alınacak bir şey yok. Rezervasyon yeniden
  `PENDING_PAYMENT`, nedeni yanıtta (`paymentFailure`: sağlayıcının ret nedeni ya da `provider-unreachable`); müşteri
  başka bir yöntemle ve yeni bir anahtarla yeniden öder. Yeni istek nedeni siler. Tutmanın süresi sınırı korur: süre
  dolunca rezervasyon `EXPIRED`, inventory'nin temizliği tutmayı bırakır (ADR-0044). Issue #11 "ret → tutma bırakılır,
  rezervasyon iptal" diyordu; ret geçici bir durum (yetersiz bakiye, başka kart) sayıldı, ADR-0047'nin davranışı kaldı
  (kullanıcı kararı, seçenek 5).

### Emniyet ağı: süre aşımı işi

Yayın hâlâ yazmadan sonra, en çok bir kez (ADR-0072): booking `PAYING` yazıp olayı yayınlamadan ölürse, ya da bir olay
DLT'ye düşerse sonuç hiç gelmez. Süre aşımı işi (ADR-0044) artık `PAYING` rezervasyonu da kapatır. Tutmanın bitişinde
(+ `grace`) payment'a HTTP ile etkin ödemeyi sorar:

* Ödeme yok: para alınmadı, `EXPIRED`.
* Para alınmış: satış HTTP ile yapılır (inventory'nin onayı tekrarlanabilir); reddedilirse iade, `FAILED`.
* Ödeme sürüyor ya da bir servise ulaşılamıyor: tetik `retry` sonraya.

Bilinen boşluk (step-10'da kapanır): booking olayı yayınlayamadan öldüyse payment hiç istemedi, iş `EXPIRED` yazar;
doğru sonuç. Ama payment parayı aldıktan sonra kendi sonucunu yayınlayamadan ölürse ödeme `CAPTURED` kalır, inventory
satmaz. İş ödemeyi bulur ve HTTP ile satar; tutma bu arada düştüyse iade eder. Gecikmeli olay da zararsız: süre aşımı
işi `EXPIRED` yazdıktan sonra gelen istek parayı alır, inventory süresi dolan tutmayı satamaz (`REJECTED`), payment iade
eder, booking `REFUNDED`'ı atlar (rezervasyon `PAYING` değil). Para tutulmaz; ama müşteri bir kez çekilip iade edilmiş
olur. Outbox bu pencereyi kapatır.

### Tekrarlanan olay

Tüketicilerin yan etkisi durumla korunur, `processed_event` gerekmez (notification e-postada kullanır, çünkü gönderim
geri alınamaz):

| Tüketici | Koruma |
| --- | --- |
| booking: sonuç | `PAYING` filtresi ve `status = 'PAYING'` koşullu güncelleme |
| payment: istek | `request_key` tekil indeksi; sonuç yeniden yayınlanır |
| payment: iade | durum önce `REFUNDED` (koşullu); tekrar gelen iade sonucu yeniden yayınlar |
| inventory: ayırma | birincil anahtar, `on conflict do nothing` |
| inventory: satış | ADR-0042: aynı satış onayı aynı satışı döner; `SOLD` yeniden yayınlanır |

### Emekli hata kodları

`BKG-BUS-0005` (ödeme reddedildi), `BKG-BUS-0007` (başka bir ödeme sürüyor) ve `BKG-API-0001` (sağlayıcıya ulaşılamıyor)
booking'in kataloğundan kalktı; mesaj dosyasında emekli oldukları ve yeniden kullanılmayacakları yazılı.
`INV-SYS-0002` (ödenen rezervasyonun ayırması bilinmiyor) inventory'ye eklendi.

### Sözleşmeler

Stubborn mesaj sözleşmeleri (ADR-0048, ADR-0072) üç yönde: booking → payment, inventory, notification
(`PAYMENT_REQUESTED`, `CREATED`); payment → booking, inventory (`DECLINED`, `REFUNDED`, `CAPTURED`); inventory → booking,
payment (`SOLD`, `REJECTED`). Üretici tarafı platformun `ProducerMessagingContract`'ıyla (yakalanan `KafkaTemplate`,
`SentMessages`), tüketici tarafı `ConsumerMessages`'la. payment'ın `createPayment` HTTP sözleşmesi kalktı (booking
çağırmıyor).

### Ölçüm

kind, 2026-12-22, test values (dört veritabanı servisi × 2 kopya), iz oranı 0,1; `BookingFlowSimulation` 15
rezervasyon/s, 20 s rampa + 60 s sabit (her koşuda 1060 rezervasyon). Ödeme isteği 202 döner; istemci `pollMillis`
arayla rezervasyonu sorgular, `CONFIRMED` görünce akış biter. Karşılaştırma ADR-0073'ün aynı yükteki senkron koşusu.

| Koşu | Hata | p95 tut / rez / öde (ms) | Sorgu / ödeme | Sorgu p95 (ms) | Not |
| --- | --- | --- | --- | --- | --- |
| step-08.3, senkron, havuz 10 | 0 | 61 / 149 / 279 | - | - | ADR-0073; öde = para + satış |
| koreografi, sorgu 200 ms, ilk koşu | 0 | 51 / 101 / 58 | 1,02 (1080) | 32 | yeni pod'lar soğuk |
| koreografi, sorgu 200 ms | 0 | 21 / 39 / 29 | 1,00 (1060) | 13 | |
| koreografi, sorgu 25 ms | 0 | 29 / 53 / 35 | 1,84 (1947) | 16 | |

Okuma:

* Ödeme isteğinin p95'i 279 ms'den 29-58 ms'ye indi: istek yalnızca booking'in satırını yazar ve yayınlar.
* Zincir (booking → payment → inventory → booking, üç Kafka adımı, her üreticide `linger.ms` 5) 200 ms'lik ilk sorguya
  yetişiyor: ısınmış koşuda her ödeme ilk sorguda `CONFIRMED`, soğuk koşuda %2'si ikinci sorguda. 25 ms aralıkla ödeme
  başına ortalama 1,84 sorgu, sorgu aralığı ve süresi 36 ms: sonuç 202'den ortalama 30-66 ms sonra görünüyor.
* Sorgu ucuz (p95 13-16 ms, tek satır okuma); ama aralık daraldıkça sayısı artar. İstemciye önerilen aralık 200-500 ms.
* Hata sıfır, hiçbir rezervasyon 30 s içinde sonuçsuz kalmadı (`PAYING`'de takılan yok). Tüketici gecikmesi ölçülmedi;
  sorgu sayısı onun dolaylı ölçüsü.

### Sonuçlar

* İyi, çünkü ödeme isteği servislerin süresinden bağımsız: booking yalnızca kendi satırını yazar ve yayınlar.
* İyi, çünkü booking payment'ın ve inventory'nin hata kodlarını bilmiyor; çeviri ve iade kararı kalktı. Her servis
  yalnızca kendi kararını verir.
* İyi, çünkü tekrarlanan olay her tüketicide durumla zararsız; ek tablo yok.
* Kötü, çünkü akış hiçbir yerde tek parça yazılı değil: dört servisin dinleyicilerine dağılmış. Bu ADR'deki şema ve
  izler (tek trace, beş servis) okuyanın haritası; step-11'deki orkestrasyon bunun karşılaştırmasıdır.
* Kötü, çünkü istemci sorgulamak zorunda; sonuç birkaç yüz milisaniye sonra gelir.
* Kötü, çünkü topic'ler arası sıra yok: inventory ödemeyi ayırmadan önce görebilir (yeniden deneme), booking bir sonucu
  geç görebilir. Durum makinesi bunu zararsız kılar ama okuyanın aklında tutması gerekir.
* Kötü, çünkü yayın hâlâ en çok bir kez: emniyet ağı tutmanın süresi kadar geç çalışır (outbox step-10'da).

### Doğrulama

* Birim: booking `BookingServiceTest` (`Pay` 7, `Outcome` 6, emniyet ağı `PAYING` ile; booking 84 test),
  `OutcomeListenersTest`, `BookingEventMapperTest` (`PAYMENT_REQUESTED`); payment `PaymentServiceTest` (istek,
  ret nedeni, ulaşılamayan sağlayıcı `FAILED`, tekrar yeniden yayımlanır, eşzamanlı tekrar kazananın sonucu; 62 test),
  `PaymentEventMapperTest`; inventory `BookingSaleServiceTest` (234 test); notification `BookingEventMapperTest`
  (ödeme isteğinin bildirimi yok; 40 test).
* PIT (eşik 90): booking %97,4, payment %100, inventory %99,3.
* Sözleşme: üretici ve tüketici mesaj sözleşmeleri üç topic için (booking 15, payment 7, inventory 17, notification 2);
  birleşimin dalı `ConsumerMessages.strict` ile.
* Entegrasyon (Testcontainers Kafka, Postgres, Apicurio): booking `BookingPaymentIT` 12 (202, satış, ret ve yeniden
  ödeme, ulaşılamayan sağlayıcı, iade → `FAILED`, tekrar, sonuçtan sonra tekrar, başka anahtar 409, eşzamanlı tek
  istek), `BookingEventsIT`, `BookingExpiryIT` (sonuçsuz `PAYING` biter, kaybolan sonuç tamamlanır; booking 175);
  payment `PaymentEventsIT` 5 (tekrar ikinci kez çekmez: iki olay, tek satır) ve `SchemaIT` (kısmi indeks); inventory
  `BookingSaleIT` 3 (276); notification 137.
* Kır ve gör (step-09.md 1-9): `PAYING` filtresi silinince tekrarlanan sonuç `PLT-SYS-0001`; süre aşımı yalnızca
  `PENDING_PAYMENT`'ı görünce iki emniyet ağı testi düşer; V7'de eski kısıtla ödeme 500; bulgular: birleşimin dalı,
  dilim testlerinde Kafka modülü, boş olabilen sütunda tekil indeks, tekrarın şimdiki hali döndürmesi, emniyet ağı
  metrikleri.
* kind: yeni imajlarla smoke geçti (ret → `PENDING_PAYMENT` ve `paymentFailure`, 202 ve `Location`, sonuç
  `CONFIRMED`); ölçüm tablosu yukarıda. İz, e-posta ve Prometheus denetimleri CI'ın compose smoke'unda.
* `check-charts.sh` geçti (bütçe dev 103, test 143, prod 163 / 200).

## Seçeneklerin Artı ve Eksileri

### 202 + sorgulama (seçilen)

* İyi, çünkü HTTP'nin kendi kalıbı (RFC 9110 §15.3.3): kabul edildi, sonuç sonra; `Location` sonucun adresi. İstemci
  ve gateway (proxy süresi 10 s, ADR-0049) uzun bağlantı tutmaz.
* Kötü, çünkü sorgu trafiği; sonucun kaç sorgu sonra geldiği ölçülür (yukarıda).

### İstek sonucu bekler (uzun yoklama, `DeferredResult`)

* İyi, çünkü istemci değişmez.
* Kötü, çünkü sonucu dinleyen kopya isteği tutan kopya olmayabilir (iki kopya, bölüme göre dağıtım); kopyalar arası
  yayın (Redis pub/sub) gerekir. Bekleme süresi yine gateway'in süresine bağlı.

### Server-Sent Events

* Kötü, çünkü aynı kopya sorunu ve gateway'de akış yönlendirmesi; tek bir sonuç için ağır.

### Servis başına topic (seçilen)

* İyi, çünkü sahiplik açık (topic'i ve şemasını üreticisi yönetir, ADR-0072); bir rezervasyonun bir servisteki olayları
  tek bölümde sırayla. Yeni tür şema evrimiyle gelir, yeni topic gerektirmez.
* Kötü, çünkü tüketici ilgilenmediği türleri de okur ve atlar (az ve ucuz).

### Olay türü başına topic

* İyi, çünkü tüketici yalnızca ilgilendiğini okur.
* Kötü, çünkü bir rezervasyonun aynı servisteki olayları arasında sıra kalmaz (`CREATED` `CONFIRMED`'dan sonra
  gelebilir); topic sayısı türle büyür, şema da türe bölünür.

### Tek `saga.events` topic'i

* Kötü, çünkü sahiplik ve şema tek yerde toplanır; her servis her olayı okur. Orkestrasyonun komut topic'ine benzer,
  koreografinin ruhuna aykırı.

### Emniyet ağı süre aşımı işi, outbox step-10'da (seçilen)

* İyi, çünkü iş zaten vardı (ADR-0044) ve yarıda kalan senkron isteği kapatıyordu; `PAYING`'i de kapatması küçük bir
  değişiklik. Adımlar ayrı kalır: koreografi burada, yayın güvencesi step-10'da.
* Kötü, çünkü kayıp olay tutmanın süresi kadar (dakikalar) geç fark edilir.

### Bu adımda outbox

* İyi, çünkü kayıp olay penceresi hiç açılmaz.
* Kötü, çünkü iki büyük değişiklik tek adımda; step-10'un konusu (Debezium ya da yoklayan yayıncı) ayrı bir karar.

### Senkron yol kalkar (seçilen)

* İyi, çünkü iki yol iki kat test ve iki kat hata kodu demek; davranış tek.
* Kötü, çünkü istemci API'si kırılır (200 → 202).

### İki yol yan yana

* Kötü, çünkü aynı rezervasyon için iki yolun yarışı (biri `PAYING`, öbürü senkron ödeme) ve bayrağın her iki hâli
  test edilmeli.

### Ret → yeniden ödeme (seçilen)

* İyi, çünkü ret çoğu zaman geçici (bakiye, kart); müşteri tutmasını kaybetmez. ADR-0047'nin davranışı ve testleri
  korunur; yeni durum ya da olay gerekmez.
* Kötü, çünkü issue metninden sapma; tutma ret sonrası süresi dolana kadar başkasına kapalı kalır.

### Ret → iptal, tutma bırakılır

* İyi, çünkü yer hemen başkasına açılır.
* Kötü, çünkü yeni durum (`CANCELLED`), yeni olay türü, inventory'de bırakma dinleyicisi; müşteri yeniden tutmak zorunda.

### Belirli sayıda denemeden sonra iptal

* Kötü, çünkü sayaç, eşik ayarı ve iki yolun da testleri; bugün ihtiyaç yok.

### Durum makinesi ile tekrarlanan olay (seçilen)

* İyi, çünkü yan etki zaten durumun bir geçişi: geçiş bir kez olur, ikinci olay geçişi bulamaz. Ek yazma yok.
* Kötü, çünkü her tüketicinin kendi koruması var; tek bir kural ArchUnit'le denetlenemez, testlerle denetlenir.

### `processed_event` tablosu

* İyi, çünkü tek, genel bir kural (ADR-0072).
* Kötü, çünkü işlemle aynı işlemde yazılmalı (aksi hâlde yine en az bir kez); durum zaten aynı garantiyi veriyor.

## Ek Bilgiler

**Güncelleme (2026-12-22, [ADR-0075](0075-transactional-outbox.md)):** kayıp olay penceresi kapandı: üç servisin olayları
durumu yazan işlemle aynı işlemde `outbox_event`'e yazılır (inventory'de satış onayından sonra ayrı işlemde; pencereyi
Kafka'nın yeniden teslimi kapatır), platformun yayınlayıcısı commit'ten sonra gönderir. Teslim en az bir kez; buradaki
tekrar tablosu (durum makinesi) değişmeden geçerli. Süre aşımı işinin emniyet ağı kalır: DLT'ye düşen ya da tüketicinin
işleyemediği olay için.

**Güncelleme (2026-12-22, [ADR-0076](0076-saga-orkestrasyon.md)):** koreografinin yerini orkestrasyon aldı (step-11). Ödemeyi
ayrı bir servis, `saga-service`, yürütür: `PAYMENT_REQUESTED`'ı okuyup saga'yı açar, katılımcılara Kafka komutu verir
(`payment.commands`, `inventory.commands`, `booking.commands`, outbox'tan), sonuçları onların olaylarından okur. payment
artık `booking.events`'i, inventory `booking.events` ve `payment.events`'i, booking `payment.events` ve `inventory.events`'i
okumaz; inventory'nin `booking_allocation` tablosu kullanılmıyor (ayırma komutta gelir), booking'in emniyet ağındaki
ödeme ve satış HTTP çağrıları kalktı (`BKG-BUS-0006`, `INV-SYS-0002` emekli), süre aşımı işi `PAYING` rezervasyonu
saga'ya bırakır. Buradaki 202 ve sorgulama, servis başına olay topic'i, durum geçişiyle tekrar koruması ve telafi
sırası (iade, sonra `FAILED`) geçerli kalır.

* Saga kalıbı, koreografi ve orkestrasyon: <https://microservices.io/patterns/data/saga.html>; Garcia-Molina ve Salem,
  "Sagas" (1987): <https://www.cs.cornell.edu/andru/cs711/2002fa/reading/sagas.pdf>
* Telafi işlemi: <https://learn.microsoft.com/en-us/azure/architecture/patterns/compensating-transaction>;
  Saga tasarım kalıbı: <https://learn.microsoft.com/en-us/azure/architecture/patterns/saga>
* 202 Accepted: RFC 9110 §15.3.3 <https://www.rfc-editor.org/rfc/rfc9110#section-15.3.3>; asenkron istek-yanıt kalıbı:
  <https://learn.microsoft.com/en-us/azure/architecture/patterns/async-request-reply>
* Kafka bölüm ve sıra: <https://kafka.apache.org/documentation/#intro_concepts_and_terms>; Spring Kafka DLT başlıkları:
  <https://docs.spring.io/spring-kafka/reference/kafka/annotation-error-handling.html#dead-letters>
* Idempotent tüketici: <https://microservices.io/patterns/communication-style/idempotent-consumer.html>
* İlgili: ADR-0042 (satış onayı), ADR-0044 (süre aşımı işi), ADR-0047 (ödeme ve Idempotency-Key), ADR-0048 (sözleşme
  testi), ADR-0052 (bölünmüş tablo), ADR-0069 (yeniden deneme), ADR-0072 (Kafka ve Avro). Issue #11. Yeniden
  değerlendirme: step-10 (outbox, kayıp olay penceresi), step-11 (orkestrasyonla karşılaştırma; payment'ın HTTP ucu),
  grup başına DLT ihtiyacı.
* **Güncelleme (2026-12-23, [ADR-0077](0077-gateway-hiz-siniri-devre-kesici-sureler.md)):** `Location` gateway arkasında istemcinin gördüğü adresi taşır.
