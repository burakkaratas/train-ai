---
status: "accepted"
date: 2026-12-18
decision-makers: [proje ekibi]
---

# Ödeme: booking yönetir, önce para sonra satış; tekrarlanabilir istek `Idempotency-Key` ile, anahtar platformun tablosunda

## Bağlam ve Problem

step-05.4'te rezervasyon açıldı: ödeme bekleyen bir kayıt, inventory'deki bir tutmaya bağlı (ADR-0046). Satışı
inventory yapar (ADR-0042). step-05.5 parayı alıyor: payment-service'te henüz bir şey yoktu.

Ödemenin rezervasyondan farkı, doğal bir anahtarının olmaması. Rezervasyonda tutmanın kimliği tekildi; aynı tutmayla
gelen ikinci istek aynı rezervasyonu buluyordu. "Bu rezervasyonu öde" isteği ise meşru olarak birden çok kez gelebilir:
ilk kart reddedilir, müşteri başka bir kartla dener. Ağ yanıtı kaybettiyse istemci yeniden dener; o zaman para ikinci
kez alınmamalı.

Sorular:

1. Ödemeyi kim yönetir: müşteri payment'a mı gider, yoksa booking mi?
2. Para ile satış hangi sırayla? Biri olup öbürü olmazsa ne olur?
3. Gerçek bir ödeme sağlayıcısı mı, sahte mi?
4. Tekrarlanan istek (yeniden deneme, çift tıklama) nasıl tanınır? Anahtar nerede saklanır?
5. Tekrarlanabilirlik bütün servislere nasıl gelir?

## Karar Etkenleri

* Para iki kez alınmamalı: ne yeniden denemede ne aynı anda gelen iki istekte.
* Satılamayan yerin parası tutulmamalı.
* Ağ hatasından sonra yeniden denemek güvenli olmalı; istemci "ödendi mi?" diye ayrıca sormak zorunda kalmamalı.
* Dış çağrı beklenirken veritabanı bağlantısı tutulmamalı (ADR-0033); çağrılar 2 saniyede kesilir (ADR-0041).
* Ortak yetenek bir kez yazılmalı, her servise platformdan gelmeli (ADR-0013).
* Öğretici proje: gerçek sağlayıcının hesabı, anahtarı ve web kancası bu adımın konusu değil.

## Değerlendirilen Seçenekler

Kim yönetir:

* booking yönetir: müşteri `POST /bookings/{id}/payment`; booking payment'ı, sonra inventory'yi çağırır
* Müşteri payment'a gider, payment booking'e haber verir (olay ya da geri çağrı)
* Koreografi: olaylarla, merkezsiz (step-08 ve sonrası)

Para ile satış:

* Önce para, sonra satış; satış reddedilirse para hemen iade edilir
* Önce satış, sonra para; para alınamazsa satış geri alınır
* Önce provizyon (yetkilendirme), sonra satış, sonra tahsilat

Sağlayıcı:

* Sahte sağlayıcı, payment'ın içinde, bir portun arkasında
* Gerçek sağlayıcının test ortamı (Stripe, iyzico)

Tekrarın tanınması ve anahtarın yeri:

* `Idempotency-Key` başlığı, anahtar ve sonucu PostgreSQL'de (servisin şemasında platformun tablosu)
* `Idempotency-Key`, anahtar Redis'te
* Yalnızca veritabanı kısıtı (ödeme tablosunda rezervasyon başına tek etkin ödeme), anahtar yok
* Spring'in hazır bir çözümü

## Karar

**booking yönetir.** Müşteri ödemeyi booking'e yapar:

```http
POST /api/v1/bookings/{id}/payment
Idempotency-Key: 5f0c9a2e-8f3b-4c4e-9a51-0b6f3d2a7c11

{ "paymentMethod": "card" }
```

Tutarı müşteri söylemez: rezervasyonun fiyatıdır, o da inventory'nin teklifidir (ADR-0046). booking sırayla:

1. Rezervasyonu okur; müşterinin değilse 404 `BKG-BUS-0003`. Ödeme beklemiyorsa (ödendi, başarısız, tutması düştü)
   409 `BKG-BUS-0004`. Para alınmaz.
2. payment'tan parayı alır (`POST /api/v1/payments`, servis token'ı). Reddedilirse 422 `BKG-BUS-0005`; rezervasyon
   ödeme bekler, müşteri başka bir yöntemle ve yeni bir anahtarla dener.
3. inventory'de tutmayı satar (ADR-0042'nin onay uç noktaları, müşteri adına). Satılırsa rezervasyon `CONFIRMED`.
4. Satış reddedilirse (tutma bu arada düştü, etkinlik iptal edildi, yer kalmadı) **para hemen iade edilir**,
   rezervasyon `FAILED` olur. Yanıt 200'dür, durum `FAILED`. İstek doğru işlendi, sonucu "satılamadı"dır.

Her adım kendi işleminde; payment ve inventory beklenirken bağlantı tutulmaz. Rezervasyonun yazılması koşulludur
(`update ... where status = 'PENDING_PAYMENT'`). Tabloya iki durum ve `payment_id` eklendi (`V2__booking_payment.sql`).

**Tekrarlanabilir istek: `Idempotency-Key`.** Para alan iki uç nokta başlığı zorunlu ister: booking'in
`/payment`'ı ve payment'ın `POST /payments`'ı. Başlık yoksa ya da 1-255 görünür ASCII değilse 400 `PLT-VAL-0011`.
Anahtar, çağıranla birlikte saklanır: booking'de `booking-payment:<müşteri>`, payment'ta `payments:<çağıran servis>`.
Böylece iki müşterinin ya da iki servisin aynı anahtarı birbirine karışmaz. Kurallar IETF taslağındaki gibi:

| Durum | Yanıt |
|---|---|
| İlk istek | iş yapılır; sonucu saklanır |
| Aynı anahtar, aynı gövde, iş bitmiş | iş yeniden yapılmaz; aynı kaynak döner, `Idempotent-Replayed: true` |
| Aynı anahtar, başka gövde | 422 `PLT-BUS-0004` |
| Aynı anahtar, ilk istek sürüyor | 409 `PLT-BUS-0005`; istemci biraz sonra aynı anahtarla dener |
| İlk istek hatayla bitti | anahtar silinir; aynı anahtarla yeniden denemek işi yeniden yapar |

Hata saklanmaz. Saklansaydı geçici bir 502 o anahtarın kalıcı cevabı olurdu. Saklanan sonuç küçük tutulur: oluşan
kaynağın kimliği (ödeme, rezervasyon). Tekrarlanan istek kaynağı o kimlikle güncel hâliyle okur. Gövdenin özeti
(SHA-256) anahtarla saklanır; booking'de özete yol da girer (`bookingId`), aynı anahtar başka bir rezervasyona
kullanılırsa 422 döner.

**Anahtar platformun tablosunda.** `idempotent_request`, platformun Flyway göçüyle (`V2`, ADR-0026) veritabanı olan
her servisin şemasında açılır:

```sql
create table idempotent_request (
    scope varchar(128), idempotency_key varchar(255), fingerprint char(64),
    state varchar(16) check (state in ('IN_PROGRESS', 'COMPLETED')), result text,
    created_at timestamptz default now(), primary key (scope, idempotency_key));
```

`IdempotentRequests.run(scope, key, request, type, work)` sırası şöyle:

1. Süresi geçmiş satırı siler (24 saat, `reservation.idempotency.retention`).
2. `insert ... on conflict do nothing` ile `IN_PROGRESS` yazar. Aynı anda gelen ikinci istek yazamaz, satırı okur.
3. İşi çalıştırır, sonucu JSON olarak yazar (`COMPLETED`). İş hatayla biterse satırı siler.

Kendisi işlem açmaz: anahtarın alınması iş başlamadan görünür olmalı. Controller metodu bir `IdempotencyKey`
parametresi alır. Başlığı platformun argument resolver'ı okur. OpenAPI belgesine zorunlu başlık, 409 ve 422
kendiliğinden girer (`IdempotentRequestOperationCustomizer`). Her serviste tek satırlık bir test
(`IdempotentRequestsIT extends AbstractIdempotentRequestsIT`) tablonun açıldığını ve kuralların çalıştığını sınar.

**payment'a giden anahtar türetilir.** booking müşterinin anahtarını payment'a olduğu gibi göndermez. Gönderdiği
`UUID.nameUUIDFromBytes(bookingId + ":" + anahtar)`. Müşterinin anahtarı doğrudan gitseydi iki müşterinin aynı anahtarı
payment'ta çakışırdı, çünkü payment anahtarı çağıran servisle saklar. Türetilmiş anahtarın uzunluğu da sabittir.
Aynı istek yeniden denenince aynı anahtar gider, payment aynı ödemeyi döner: **para ikinci kez alınmaz**.
inventory'nin onayı da tekrarlanabilir (ADR-0042). İki çağrının arasında 502 alan müşteri aynı anahtarla yeniden
dener ve akış kaldığı yerden sürer.

**payment: önce kayıt, sonra sağlayıcı.** Ödeme sağlayıcıya gitmeden `PENDING` yazılır, yanıtla `CAPTURED` ya da
`DECLINED` olur. Sağlayıcıya ulaşılamazsa `FAILED` yazılır ve 502 `PAY-API-0001` döner; para alınmamıştır. Tabloda
rezervasyon başına en çok bir etkin ödeme olur (kısmi tekil indeks, `where status in ('PENDING', 'CAPTURED')`). Ayrı
anahtarlarla aynı anda gelen iki ödemeden biri yazılır, öbürü 409 `PAY-BUS-0001` alır. booking bunu 409
`BKG-BUS-0007`'ye çevirir. Reddedilen, başarısız ve iade edilen ödemeden sonra yenisi açılabilir. İade
(`POST /payments/{id}/refund`) durumla tekrarlanabilir: iade edilmiş ödeme olduğu gibi döner. Durum önce `REFUNDED`
yapılır, sonra sağlayıcıya gidilir; aynı anda gelen iki iadeden yalnızca biri sağlayıcıya gider.

**Sahte sağlayıcı.** `PaymentProvider` portunun arkasında süreç içinde bir sağlayıcı var (anti-corruption layer).
Sonucu ödeme yöntemi seçer, sağlayıcıların test kartları gibi:

| Yöntem | Sonuç |
|---|---|
| `card-declined` | reddedilir, `CARD_DECLINED` |
| `card-insufficient` | reddedilir, `INSUFFICIENT_FUNDS` |
| `card-unavailable` | sağlayıcıya ulaşılamaz, 502 `PAY-API-0001` |
| başka her yöntem | para alınır |

Ödeme kimliği sağlayıcının tekrarlanabilirlik anahtarıdır. `payment.simulator.latency` her çağrıya gecikme ekler.
Gerçek bir sağlayıcı HTTP Interface ile aynı portun arkasına girer; use case değişmez.

**Hata çevirisi** (ADR-0041), booking'de:

| Karşı servis | booking |
|---|---|
| payment 409 `PAY-BUS-0001`, `PLT-BUS-0005` | 409 `BKG-BUS-0007` (başka bir ödeme sürüyor ya da alınmış) |
| payment 502 `PAY-API-0001` (para alınırken) | 502 `BKG-API-0001` (para alınmadı, aynı anahtarla yeniden deneyin) |
| inventory 404 `INV-BUS-0001`, `INV-BUS-0006`, `INV-BUS-0012` (satışta) | iade, `FAILED` |
| inventory 409 `INV-BUS-0019`, `INV-BUS-0011`, `INV-BUS-0020` (satışta) | iade, `FAILED` |
| başka her hata, ulaşılamıyor | 502 `PLT-API-0002`, `PLT-API-0001`; yeniden deneme güvenli |

İadede payment'ın 502'si çevrilmez: para alınmıştır, "para alınmadı" demek yanlış olur.

### Neden

* booking yönetir: rezervasyonun durumu booking'de, akışın sırası da onda olmalı. Müşteri payment'a gitseydi payment'ın
  booking'e haber vermesi gerekirdi. Olay Kafka ve outbox ister (step-08). Geri çağrı ise payment'ı booking'e
  bağlardı. Senkron orkestrasyon, telafinin (iade) yerini de tek bir metotta gösterir. step-09–11'deki saga bunu
  olaylarla yeniden kuracak.
* Önce para: para alınamazsa satış olmaz, telafi gerekmez. En sık hata kart reddidir. Önce satış, her retten sonra
  satışı geri almak demekti; ADR-0042'de satışı geri alan bir uç nokta da yok. Provizyon ve tahsilat ayrımı gerçek
  sağlayıcıda anlamlı; sahte sağlayıcıda iki adım, aynı sonucu daha çok kodla verirdi.
* Hemen iade: para alınıp yer satılamazsa müşterinin parası tutulmamalı. Bekletmek (elle inceleme, sonra iade)
  müşteriyi bir kuyruğa bağlardı.
* Sahte sağlayıcı: gerçek sağlayıcının test ortamı hesap, gizli anahtar ve ağ ister; CI'da ve çevrimdışı çalışmaz. Port
  sayesinde gerçeği sonra takmak use case'i değiştirmez.
* Anahtar PostgreSQL'de: payment'ın kaydı ve anahtarın kaydı aynı veritabanında; Redis düşerse (ADR-0035) anahtar
  kaybolup para ikinci kez alınmaz. Satır 24 saat yaşar, sorgu birincil anahtarla; yük Redis'i gerektirmiyor.
* Yalnızca kısıt yetmez: kısıt aynı rezervasyona iki etkin ödemeyi engeller, ama "yanıtı kaybolan isteği tekrar
  et"i ayırt edemez. Tekrar 409 alır; istemci ödemenin olup olmadığını ayrıca sormak zorunda kalır. İkisi birlikte
  kullanılır: anahtar tekrarı tanır, kısıt yarışı ve anahtarı farklı çift tıklamayı keser.
* Spring Framework ve Spring Boot'ta HTTP için hazır bir `Idempotency-Key` desteği bulunmadı. Spring Integration'ın
  "idempotent receiver"ı mesajlaşma içindir. Topluluk starter'ları var ama sürüm 0.x. Platformda yazıldı:
  başlığı okuyan argument resolver, tablo, belge ve ortak test. ADR-0028'deki `If-Match` / `ExpectedVersion` ile aynı
  biçimde.

## Sonuçlar

* İyi: yeniden deneme, çift tıklama ve aynı anda gelen istek parayı bir kez alır; satılamayan yerin parası iade
  edilir.
* İyi: tekrarlanabilirlik her serviste hazır: controller'a bir parametre, use case'e bir sarmalayıcı.
* İyi: sağlayıcı bir port; gerçeği use case'i değiştirmeden takılır.
* Kötü: satış zaman aşımına uğrarsa para alınmış, rezervasyon `PENDING_PAYMENT` kalır. Müşteri yeniden denemezse
  tutma düşer, para ödemede kalır. Süresi dolan rezervasyonu kapatan iş (step-05.6) ödemesi alınmış olanı iade
  etmeli. Kesin çözüm olaylı saga (step-09–11).
* Kötü: payment `PENDING` yazdıktan sonra çökerse ödeme `PENDING`, anahtar `IN_PROGRESS` kalır. Aynı anahtarla gelen
  istek 24 saat boyunca 409 alır. Takılı ödemeyi sağlayıcıya sorup kapatan bir iş gerekir (step-05.6'da zamanlanmış
  işlerle).
* Kötü: anahtarın gövde özeti JSON'dan alınır: `750.00` ile `750.0` ayrı gövdedir.
* Kötü: sahte sağlayıcı ödemeleri bellekte tutar; yeniden başlatınca unutur.

## Doğrulama

Ölçüldü (2026-12-18, Spring Boot 4.2.0, PostgreSQL ve Redis Testcontainers, Keycloak 26.8.2):

| Ne | Sonuç |
|---|---|
| platform-starter testleri | 169 birim + 84 IT (step-05.4: 155 + 77), hepsi geçti; `IdempotencyKeyTest`, `IdempotentRequestOperationCustomizerTest`, `IdempotencyKeyIT`, belge testi |
| payment-service testleri | 59 birim + 78 IT (step-05.4: 27 + 56); `PaymentApiIT` 16 test, `IdempotentRequestsIT` 6 test |
| booking-service testleri | 68 birim + 85 IT (step-05.4: 49 + 66); `BookingPaymentIT` 13 test |
| inventory ve notification | 243 + 192, 27 + 62; ikisine de `IdempotentRequestsIT` eklendi |
| PIT | payment 19/19 (satır 76/77); booking 35/35 (95/96); platform 53/55 (119/122); inventory 264/265 (hayatta kalan eskisi) |
| OpenAPI sözleşmesi | payment yalnızca ekleme (289 satır: üç uç nokta); booking yalnızca ekleme (114 satır: `/payment`, `paymentId`) |
| Uygulanmış göçler | değişmedi; platforma `V2__create_idempotent_request.sql`, booking'e `V2__booking_payment.sql`, payment'a `V1__payment.sql` eklendi |
| Canlı deneme (yerel Keycloak, PostgreSQL, Redis; inventory, booking, payment) | adet tutması 2 × 300 TRY → rezervasyon; `card-insufficient` 422 `BKG-BUS-0005` (ödeme `DECLINED`, `INSUFFICIENT_FUNDS`); `card` 200 `CONFIRMED` (ödeme `CAPTURED`, `sim_…`); aynı anahtar 200 `Idempotent-Replayed: true`, aynı ödeme; aynı anahtar başka gövde 422 `PLT-BUS-0004`; yeni anahtar 409 `BKG-BUS-0004`; `card-unavailable` 502 `BKG-API-0001` (ödeme `FAILED`, rezervasyon `PENDING_PAYMENT`); inventory'de bölümün 2 adedi satıldı |
| Canlı zaman aşımı (`PAYMENT_SIMULATOR_LATENCY=3s`) | ilk istek 2 saniyede 502 `PLT-API-0001`, para alınmış; aynı anahtarla yeniden deneme 200 `CONFIRMED`, tabloda tek `CAPTURED` ödeme |

Geliştirme sırasında bulunanlar:

| Sorun | Düzeltme |
|---|---|
| booking'in testleri aynı anahtarı (`k1`) paylaşıyordu: ikinci test 422 `PLT-BUS-0004` aldı (anahtar doğru çalışıyordu) | her test kendi anahtar önekini üretir; sahte payment'ın kayıtları rezervasyona göre süzülür |
| Platformun göç geçmişi testi `0, 1` bekliyordu | `0, 1, 2`: tekrarlanabilir istek tablosu platformun ikinci göçü |
| payment'a giden anahtar müşterinin anahtarı + rezervasyon olsaydı 255 karakteri aşabilirdi (36 + 1 + 255) | anahtar UUID v3 ile türetilir, hep 36 karakter |
| İadede payment'ın 502'si `BKG-API-0001`'e çevriliyordu: "para alınmadı" yanlış olurdu | iadede çevrilmez, 502 kalır |
| booking PIT'te bir mutant yaşadı: yarışta kazananı döndüren dal, kazanan aynı sonucu yazınca ayırt edilmiyordu | test kazananın başka bir sonuç (`FAILED`) yazdığı hâle çevrildi |

Kır ve gör:

| Bozma | Sonuç |
|---|---|
| Satış reddedilince iade kaldırıldı | `BookingServiceTest.Pay.aRejectedSaleIsRefunded` düştü |
| payment'a müşterinin anahtarı olduğu gibi gönderildi | `thePaymentKeyIsDerivedFromTheBookingAndTheRequest`, `anUnreachableInventoryLeavesItForARetry` düştü |
| Hatayla biten istekte anahtar silinmedi | `IdempotentRequestsIT.aFailedRequestCanBeRetried` düştü |
| Gövde özeti karşılaştırılmadı | `IdempotentRequestsIT` ve `PaymentApiIT`'de `theSameKeyWithAnotherBodyIsRejected` düştü |
| payment etkin ödeme varken de sağlayıcıya gitti | `PaymentServiceTest.aBookingWithAnActivePaymentIsNotChargedAgain` düştü |

## Seçeneklerin Artı ve Eksileri

### booking yönetir

* İyi, çünkü akış ve telafi tek yerde; durum rezervasyonun sahibinde.
* İyi, çünkü olay altyapısı gerekmez.
* Kötü, çünkü booking iki servisi senkron bekler; biri yavaşsa müşteri de bekler (2 saniye sınırı).

### Müşteri payment'a gider

* İyi, çünkü ödeme servisi müşteriyle doğrudan konuşur; 3-D Secure gibi yönlendirmeler doğal.
* Kötü, çünkü booking'e haber gerekir: olay (step-08) ya da geri çağrı (payment booking'i bilir).

### Koreografi

* İyi, çünkü servisler birbirini bilmez.
* Kötü, çünkü Kafka, outbox ve telafi olayları gerekir; bu adımın konusu değil (step-08, step-09–11).

### Önce para, sonra satış

* İyi, çünkü en sık hata (ret) telafi gerektirmez.
* Kötü, çünkü satış reddedilirse iade gerekir; iade de başarısız olabilir.

### Önce satış, sonra para

* İyi, çünkü para yalnızca satılan yer için alınır.
* Kötü, çünkü her kart reddinde satış geri alınmalı; inventory'de satışı geri alan uç nokta yok.

### Provizyon, satış, tahsilat

* İyi, çünkü gerçek sağlayıcılarda en temiz yol: satış reddedilirse provizyon bırakılır, iade yok.
* Kötü, çünkü sahte sağlayıcıda iki adım aynı sonucu verir; durum makinesi büyür.

### Sahte sağlayıcı

* İyi, çünkü CI'da ve çevrimdışı çalışır; ret, ulaşılamama ve gecikme yöntemle seçilir.
* Kötü, çünkü gerçek sağlayıcının kuralları (3-D Secure, kısmi iade, web kancası) yok.

### Gerçek sağlayıcının test ortamı

* İyi, çünkü gerçek API ve hata kodları.
* Kötü, çünkü hesap ve gizli anahtar gerekir; testler ağa ve üçüncü tarafa bağlanır.

### Anahtar PostgreSQL'de

* İyi, çünkü işin kaydıyla aynı veritabanında; Redis'e bağımlı değil.
* İyi, çünkü platformun göçüyle her şemada açılır; yeni altyapı yok.
* Kötü, çünkü her istek bir `delete`, bir `insert` ve bir `update`; süresi geçenler istek anında silinir.

### Anahtar Redis'te

* İyi, çünkü hızlı; süre (`EXPIRE`) Redis'te.
* Kötü, çünkü Redis düşerse (ADR-0035) anahtar kaybolur; para ödemesinde bu kabul edilmez.

### Yalnızca veritabanı kısıtı

* İyi, çünkü yeni tablo yok.
* Kötü, çünkü tekrarlanan istek 409 alır; istemci sonucu ayrıca sormalı.

### Spring'in hazır çözümü

* Bulunmadı: Spring Framework ve Spring Boot'ta HTTP `Idempotency-Key` desteği yok; Spring Integration'ın idempotent
  receiver'ı mesaj kanalları için.
* Topluluk starter'ları (ör. `idempotency-spring-boot-starter` 0.1) erken sürüm; çoğu anahtarı Redis'te tutar.

## Daha Fazla Bilgi

* İlgili: ADR-0013 (platform-starter), ADR-0026 (platformun göçleri), ADR-0028 (`If-Match`, aynı biçim), ADR-0033
  (işlem içinde dış çağrı yok), ADR-0035 (Redis düşerse), ADR-0041 (servis çağrısı, hata çevirisi), ADR-0042 (satış
  onayı, tekrarlanabilir), ADR-0046 (rezervasyon).
* IETF, The Idempotency-Key HTTP Header Field:
  <https://datatracker.ietf.org/doc/draft-ietf-httpapi-idempotency-key-header/>
* Stripe, tekrarlanabilir istekler: <https://docs.stripe.com/api/idempotent_requests>
* Spring Integration, idempotent receiver:
  <https://docs.spring.io/spring-integration/reference/7.0/handler-advice/idempotent-receiver.html>
* Brandur Leach, Implementing Stripe-like Idempotency Keys in Postgres: <https://brandur.org/idempotency-keys>
* PostgreSQL, kısmi indeks: <https://www.postgresql.org/docs/current/indexes-partial.html>
* PostgreSQL, `INSERT ... ON CONFLICT` (kısmi indeksle çıkarım):
  <https://www.postgresql.org/docs/current/sql-insert.html#SQL-ON-CONFLICT>
* Microsoft, Saga deseni (orkestrasyon ve koreografi):
  <https://learn.microsoft.com/en-us/azure/architecture/patterns/saga>
* Sonraki: süresi dolan rezervasyon ve takılı ödeme için işler (step-05.6), sözleşme testleri (step-05.8), olaylar
  (step-08), saga (step-09–11).
* **Güncelleme (2026-12-22, [ADR-0074](0074-saga-koreografi.md)):** ödeme koreografiyle: istek `PAYING` yazar ve `PAYMENT_REQUESTED` yayınlar, 202
  döner; para payment'ın dinleyicisinde alınır. payment'a giden anahtar aynı (`paymentKey`, UUID v3), artık olayda ve
  payment'ın `request_key` sütununda. Ret yine yeniden ödeme bekletir; nedeni `BKG-BUS-0005` yerine yanıtta
  (`paymentFailure`). `BKG-BUS-0005`, `BKG-BUS-0007` ve `BKG-API-0001` emekli. Satılamayan ödemenin iadesini payment yapar
  (inventory'nin `REJECTED` olayı). Idempotency-Key ve payment'ın etkin ödeme indeksi değişmedi.
