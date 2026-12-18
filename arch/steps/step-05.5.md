# step-05.5: Ödeme ve Idempotency-Key

Karar: [ADR-0047](../adr/0047-odeme-ve-idempotency-key.md) · Rezervasyon: [ADR-0046](../adr/0046-rezervasyon.md) ·
Satış onayı: [ADR-0042](../adr/0042-satis-onayi.md) · Servisler arası çağrı: [ADR-0041](../adr/0041-servisler-arasi-cagri.md)

## Bu adımda ne yaptık?

Rezervasyon artık ödenebiliyor. Müşteri booking'e "öde" der. booking parayı payment'tan alır, sonra tutmayı
inventory'de satar. Satış reddedilirse para hemen iade edilir. Para alan her istek bir `Idempotency-Key` ister:
yeniden denenen istek parayı ikinci kez almaz.

```text
platform-starter/.../idempotency/IdempotencyKey.java            başlık: zorunlu, 1-255 görünür ASCII
platform-starter/.../idempotency/IdempotentRequests.java        anahtarı al, işi bir kez yap, sonucu sakla
platform-starter/.../idempotency/web/                           argument resolver
platform-starter/.../openapi/IdempotentRequestOperationCustomizer  belgede zorunlu başlık, 409, 422
platform-starter/.../persistence/migration/V2__create_idempotent_request.sql  her servisin şemasında
platform-starter/src/testFixtures/.../AbstractIdempotentRequestsIT  her serviste tek satırlık test
payment-service/.../domain/Payment.java                         PENDING → CAPTURED / DECLINED / FAILED → REFUNDED
payment-service/.../application/service/PaymentService.java     önce kayıt, sonra sağlayıcı
payment-service/.../adapter/out/provider/SimulatedPaymentProvider  sahte sağlayıcı: yöntem sonucu seçer
payment-service/.../adapter/in/web/PaymentController.java       POST /payments, GET /{id}, POST /{id}/refund
payment-service/src/main/resources/db/migration/V1__payment.sql rezervasyon başına tek etkin ödeme (kısmi indeks)
booking-service/.../application/service/BookingService.java     pay: para, satış, gerekirse iade
booking-service/.../adapter/out/payment/                        HTTP Interface + hata çevirisi
booking-service/.../adapter/out/inventory/                      satış onayının üç yolu
booking-service/.../adapter/in/web/BookingController.java       POST /bookings/{id}/payment
booking-service/src/main/resources/db/migration/V2__booking_payment.sql  CONFIRMED, FAILED, payment_id
```

1. **Platformda `Idempotency-Key`.** Controller metodu bir `IdempotencyKey` parametresi alırsa başlık zorunludur.
   `IdempotentRequests.run(...)` anahtarı `idempotent_request` tablosuna `IN_PROGRESS` olarak yazar, işi çalıştırır,
   sonucu saklar. Aynı anahtar ve aynı gövde gelirse saklanan sonucu döner. Gövde farklıysa 422 `PLT-BUS-0004`, ilk
   istek hâlâ sürüyorsa 409 `PLT-BUS-0005` döner. İş hatayla biterse anahtar silinir, yeniden denemek işi yeniden yapar.
2. **payment-service.** Ödeme sağlayıcıya gitmeden `PENDING` yazılır, yanıtla `CAPTURED` ya da `DECLINED` olur.
   Sağlayıcıya ulaşılamazsa `FAILED` olur ve 502 döner. Tabloda rezervasyon başına en çok bir etkin ödeme olur. İade
   durumla tekrarlanabilir.
3. **Sahte sağlayıcı.** `card-declined` ve `card-insufficient` reddedilir, `card-unavailable` sağlayıcıya ulaşamaz,
   gerisi alınır. `payment.simulator.latency` gecikme ekler.
4. **booking ödemeyi yönetir.** `POST /bookings/{id}/payment` sırayla: ödenebilir mi, para, satış. Satış reddedilirse
   iade yapılır ve rezervasyon `FAILED` olur. payment'a giden anahtar rezervasyondan ve müşterinin anahtarından
   türetilir; aynı istek aynı anahtarla gider.
5. **Test.** `FakePayment`, `FakeInventory` gibi booking'in içinde çalışır. Gerçek payment'ın kurallarını taklit eder:
   aynı anahtar aynı ödeme, alınmış ödeme varken yenisi 409. `card-slow` parayı alır ama geç yanıt verir. Böylece
   booking zaman aşımına uğrar ve yeniden denemenin parayı ikinci kez almadığı görülür.

## Öğrenilecekler

* **Doğal anahtar yoksa `Idempotency-Key`.** Rezervasyonda tutmanın kimliği yetiyordu (ADR-0046). Ödemede meşru tekrar
  var: başka bir kartla ikinci deneme. Tekrarı ayırt eden şey istemcinin anahtarıdır.
* **Anahtar + kısıt, birlikte.** Anahtar yanıtı kaybolan isteğin tekrarını tanır. Kısmi tekil indeks ise farklı
  anahtarlarla gelen çift tıklamayı keser.
* **Hata saklanmaz.** Geçici bir 502 anahtarın kalıcı cevabı olmamalı.
* **Önce kayıt, sonra dış çağrı.** Yanıt kaybolsa bile elde bir kayıt ve sağlayıcıya verilmiş bir anahtar kalır.
* **Orkestrasyon ve telafi.** Para alındı ama satış reddedildi: iade. Saga'nın en küçük hâli tek bir metotta görünür.
  Olaylı saga step-09–11'de gelir.
* **Türetilmiş anahtar.** Bir istemcinin anahtarı bir alt servise olduğu gibi gitmez. Kapsamı (kim, hangi kaynak)
  anahtarın içine girer.
* **Anti-corruption layer.** Sağlayıcının modeli adapter'da kalır, use case yalnızca portu bilir.

## Kendin dene

inventory (8081), booking (8082) ve payment (8083) açıkken, step-05.4'teki gibi Ayşe bir tutma yapıp rezervasyon
açtıktan sonra (`BOOKING` rezervasyonun kimliği):

```bash
KEY=$(uuidgen)
PAY() { curl -s -w ' %{http_code}\n' -X POST -H "Authorization: Bearer $AYSE" -H "Idempotency-Key: $1" \
  -H 'Content-Type: application/json' http://localhost:8082/api/v1/bookings/$BOOKING/payment \
  -d "{\"paymentMethod\":\"$2\"}"; }

# Ret: 422 BKG-BUS-0005, rezervasyon ödeme bekler
PAY $(uuidgen) card-insufficient

# Ödeme: 200, CONFIRMED. Aynı anahtarla tekrar: 200, Idempotent-Replayed: true, para bir kez alındı
PAY $KEY card
PAY $KEY card

# Aynı anahtar başka gövdeyle: 422 PLT-BUS-0004. Yeni anahtarla: 409 BKG-BUS-0004 (zaten ödendi)
PAY $KEY card-other
PAY $(uuidgen) card
```

Zaman aşımını görmek için payment'ı `PAYMENT_SIMULATOR_LATENCY=3s` ile başlatın. İlk istek 502 alır, para yine de
alınmıştır. Aynı anahtarla yeniden denemek ödemeyi tekrar almaz, rezervasyonu `CONFIRMED` yapar.

Veritabanında:

```sql
select status, decline_reason, provider_reference from payment.payment order by id desc limit 5;
select status, payment_id from booking.booking order by id desc limit 3;
select scope, state, created_at from booking.idempotent_request order by created_at desc limit 5;
```

## Kır ve gör

Kodu bozup testin düştüğünü gör, sonra geri al:

| Bozma | Beklenen |
|---|---|
| Satış reddedilince `payments.refund(...)` kaldırıldı | `BookingServiceTest.Pay.aRejectedSaleIsRefunded` düşer: rezervasyon `FAILED` olur ama para iade edilmez |
| payment'a türetilmiş anahtar yerine müşterinin anahtarı gönderildi | `BookingServiceTest.Pay.thePaymentKeyIsDerivedFromTheBookingAndTheRequest` ve `anUnreachableInventoryLeavesItForARetry` düşer |
| İş hatayla bitince anahtar silinmedi | `IdempotentRequestsIT.aFailedRequestCanBeRetried` düşer: geçici bir hatadan sonra aynı anahtar 24 saat 409 alır |
| Gövde özeti karşılaştırılmadı | `IdempotentRequestsIT` ve `PaymentApiIT`'de `theSameKeyWithAnotherBodyIsRejected` düşer: başka tutarla gelen istek ilk ödemeyi alır |
| payment'ta `insert` sonucuna bakılmadı (etkin ödeme varken de sağlayıcıya gidildi) | `PaymentServiceTest.aBookingWithAnActivePaymentIsNotChargedAgain` düşer: para ikinci kez alınır |
