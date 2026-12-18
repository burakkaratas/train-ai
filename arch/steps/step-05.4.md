# step-05.4: Rezervasyon

Karar: [ADR-0046](../adr/0046-rezervasyon.md) · Servisler arası çağrı: [ADR-0041](../adr/0041-servisler-arasi-cagri.md) ·
Satış onayı: [ADR-0042](../adr/0042-satis-onayi.md)

## Bu adımda ne yaptık?

booking-service ilk işini aldı: **rezervasyon**. Müşteri önce inventory'de tutar (slot, adet ya da aralık), sonra
tutmanın adresiyle booking'e gelir. booking tutmayı inventory'ye sorar, fiyatı ve bitişi oradan alır, ödeme bekleyen
bir rezervasyon yazar.

```text
inventory-service/.../domain/HoldQuote.java                    teklif: tutan, fiyat, bitiş
inventory-service/.../domain/SlotSale.java, QuantitySale.java  priceOf: satış ve teklif aynı hesap
inventory-service/.../adapter/in/web/*HoldController.java      GET .../holds/{holdId}?holderId=  (SERVICE)
booking-service/.../domain/Booking.java, HoldRef.java          rezervasyon, tutmanın adresi (üç tür)
booking-service/.../application/service/BookingService.java    önce var olan, sonra teklif, sonra insert
booking-service/.../adapter/out/inventory/                     HTTP Interface + hata çevirisi
booking-service/.../adapter/out/persistence/JdbcBookingRepository  on conflict (hold_id) do nothing
booking-service/.../adapter/in/web/BookingController.java      POST, GET /{id}, GET (sayfa)
booking-service/src/main/resources/db/migration/V1__booking.sql
platform-starter/src/testFixtures/.../AbstractErrorCatalogTest remotePrefixes(): başka servisin okunan kodu
api-gateway/src/main/resources/application.yaml                /api/v1/bookings, /api/v1/resources
```

1. **inventory'de teklif.** Üç türün her birine `SERVICE` rolüne açık bir okuma uç noktası eklendi. Onaydaki
   denetimler (ADR-0042) aynen uygulanıyor, yalnızca bir şey yazılmıyor. Fiyatı satışın kodu hesaplıyor.
2. **booking'de rezervasyon.** `POST /api/v1/bookings` gövdesi `kind`, `holdId` ve türün adresinden oluşur. booking
   önce bu tutmanın rezervasyonu var mı diye bakar. Varsa 200 döner, inventory'ye gitmez. Yoksa teklifi alır ve
   satırı yazar (201). Aynı anda iki istek gelirse tablodaki tekil kısıt birini yazar, öbürü kazananı okur.
3. **Hata çevirisi.** inventory'nin yalnızca bilinen kodları booking'in kararına çevrilir: tutma yok 404
   `BKG-BUS-0001`, etkinlik satışta değil 409 `BKG-BUS-0002`. Bilinmeyen bir hata ya da yanıt vermeyen inventory 502
   olarak kalır.
4. **`EXPIRED` okurken hesaplanır.** Tabloda yalnızca `PENDING_PAYMENT` yazılıdır. Tutmanın bitişi geçince yanıt
   `EXPIRED` der.
5. **Test: sahte inventory booking'in içinde.** `FakeInventory` inventory'nin üç yolunu açar, booking kendini
   çağırır. Token Keycloak'tan gerçekten alınır, hata platformun biçimiyle döner.

## Öğrenilecekler

* **Okuma ile komutu ayırmak.** Teklif ve onay aynı denetimleri yapar. Teklif bir şey yazmaz, bu yüzden tekrarı da
  yarışı da yoktur. Fiyatı hesaplayan kod tektir (`priceOf`).
* **Doğal idempotency anahtarı.** Tutmanın kimliği tek kullanımlıktır ve müşterinin elindedir. Bu yüzden ayrı bir
  `Idempotency-Key` gerekmez: `hold_id` tekil olur, `insert ... on conflict do nothing` tek cümlede "yazıldı mı?"
  sorusunu cevaplar.
* **Dış çağrı işlemin dışında.** inventory beklenirken veritabanı bağlantısı tutulmaz. Yazma tek cümledir.
* **Başka servisin kodunu okumak, fırlatmamak.** `RemoteError.errorCode()` yalnızca bir girdidir. booking kendi
  kodunu fırlatır. Katalog testi bu ayrımı denetler (`remotePrefixes()`).
* **Bilinmeyen 404 "yok" değildir.** Yanlış bir yol da 404 döner; müşteriye "tutmanız yok" denmemeli.
* **Hesaplanan durum.** Zamana bağlı bir durum için iş yazmak yerine okurken hesaplamak: durum asla gecikmez.

## Kendin dene

inventory-service (8081) ve booking-service (8082) açıkken:

```bash
KC=http://localhost:8180/realms/reservation/protocol/openid-connect/token
AYSE=$(curl -s -d grant_type=password -d client_id=reservation-dev-cli -d username=ayse -d password=test $KC | jq -r .access_token)
JOHN=$(curl -s -d grant_type=password -d client_id=reservation-dev-cli -d username=john -d password=test $KC | jq -r .access_token)

# EVENT: ayakta bölümü (SAHA) olan yayınlanmış bir etkinlik. Ayşe 2 adet tutar.
HOLD=$(curl -s -X POST -H "Authorization: Bearer $AYSE" -H 'Content-Type: application/json' \
  http://localhost:8081/api/v1/events/$EVENT/sections/SAHA/holds -d '{"quantity":2}' | jq -r .id)

BODY="{\"kind\":\"QUANTITY\",\"holdId\":\"$HOLD\",\"eventId\":\"$EVENT\",\"section\":\"SAHA\"}"

# Rezervasyon: 201, fiyat inventory'den. İkinci istek 200 ve aynı kimlik.
for i in 1 2; do
  curl -s -o /dev/stderr -w '%{http_code}\n' -X POST -H "Authorization: Bearer $AYSE" \
    -H 'Content-Type: application/json' http://localhost:8082/api/v1/bookings -d "$BODY"
done

# John aynı tutmayla: 404 BKG-BUS-0001
curl -s -X POST -H "Authorization: Bearer $JOHN" -H 'Content-Type: application/json' \
  http://localhost:8082/api/v1/bookings -d "$BODY" | jq .errorCode

# Ayşe'nin rezervasyonları
curl -s -H "Authorization: Bearer $AYSE" http://localhost:8082/api/v1/bookings | jq -c '.items[] | {kind, price, status}'
```

inventory kapalıyken aynı istek 502 `PLT-API-0001` alır.

Veritabanında:

```sql
select kind, hold_id, price_amount, status, expires_at from booking.booking order by id desc limit 3;
```

## Kır ve gör

Kodu bozup testin düştüğünü gör, sonra geri al:

| Bozma | Beklenen |
|---|---|
| `insert`'ten `on conflict (hold_id) do nothing` kaldırıldı | `concurrentRequestsForOneHoldMakeOneBooking` düşer: eşzamanlı istekler `booking_hold_id_key` ihlaliyle 500 alır |
| Var olan rezervasyonda müşteri denetimi kaldırıldı (yalnızca adres karşılaştırıldı) | `someoneElsesHoldIsNotFound` düşer: John, Ayşe'nin rezervasyonunu 200 ile alır |
| inventory'nin her 404'ü "tutma yok" sayıldı | `HttpInventoryHoldsTest.anythingElseStaysABadGateway` düşer: `PLT-API-0404` 502 yerine `BKG-BUS-0001` olur |
| inventory teklifinde tutanın denetimi kaldırıldı | `SlotHoldServiceTest.Quote.someoneElsesExpiredOrSoldHoldIsNotFound` düşer: Zeynep, Ayşe'nin tutmasının teklifini alır |

