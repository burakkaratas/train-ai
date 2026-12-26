# step-16.1: Rezervasyon iptali ve iadesi

**Konu:** Onaylı rezervasyon iptal edilebiliyor: müşteri kendi ucundan, sağlayıcı etkinliği iptal ederek ya da kaynağı
kapatarak. Üç yol da aynı iptal saga'sından geçiyor: inventory satışı geri alıyor, payment tam iade ediyor, booking
`CANCELLED` yazıyor, notification haber veriyor, reporting satışı düşüyor. **ADR:**
[ADR-0094](../adr/0094-rezervasyon-iptali-ve-iadesi.md). **Issue:** #78. **Önceki:** [step-16](step-16.md).
**Sonraki:** step-17.4 (#71, iptal ekranı bu ucu kullanır).

## Bu adımda ne yaptık?

Önce tarama:

* **Var olan:**
  * Ödeme saga'sı (ADR-0076): `Saga` durum makinesi, outbox'tan komutlar, yanıtlar olaylardan, zaman aşımı işi. Telafi
    yolu zaten iade ediyor: satış reddedilince `Refund`, rezervasyon `FAILED`.
  * payment'ın `REFUND` komutu tekrarlanabilir (`payments.refund`).
  * inventory'nin etkinlik iptali: etkinlik `CANCELLED`, Redis tutmaları silinir (ADR-0043), `EVENT_CANCELLED`
    katalog olayı. Satış kaydı (`sale`, ADR-0042) türün izini taşır.
  * booking'de `If-Match` altyapısı (`ExpectedVersion`, ADR-0028) ve Idempotency-Key (`IdempotentRequests`, ADR-0047).
  * notification'ın `FAILED.RANGE` metni "kaynak kapandı" diyordu; işlem yoktu.
* **Eksik olan:** onaylı rezervasyonun iptali (üç yol), satışın geri alınması, kaynağın kapatılması, bunların
  olayları, sözleşmeleri, okuma modeli ve e-postaları, E2E senaryoları.

```text
müşteri ─POST /bookings/{id}/cancel─▶ booking ─CANCEL_REQUESTED─▶ saga ─RELEASE_SALE─▶ inventory
sağlayıcı ─POST /events/{id}/cancel ──▶ inventory ─EVENT_CANCELLED──▶ booking ┘   ◀─RELEASED / RELEASE_REJECTED─┘
sağlayıcı ─POST /resources/{id}/close▶ inventory ─RESOURCE_CLOSED──▶ booking ┘      ─REFUND─▶ payment ─REFUNDED─▶
                                                                             saga ─CANCEL | KEEP─▶ booking ─CANCELLED | CANCEL_REJECTED─▶ notification, reporting
```

Yeni ve değişen parçalar (ayrıntı ADR-0094'te):

* **booking:** `CANCELLING`, `CANCELLED`; `cancellation_reason` (V11), onaylı rezervasyonların etkinlik ve kaynak
  indeksleri (V12, Java göçü); `POST /{id}/cancel` (Idempotency-Key, `If-Match`, 202, `ETag`); `inventory.catalog`
  dinleyicisi; `CANCEL`/`KEEP` komutları; `CANCEL_REQUESTED`, `CANCELLED`, `CANCEL_REJECTED` olayları (`paymentId`
  ve `cancellation` alanları).
* **saga-service:** `RELEASING_SALE` → `REFUNDING_CANCELLATION` → `CANCELLED` | `CANCEL_REJECTED`; `ReleaseSale`,
  `CancelBooking`, `KeepBooking`; `Released`, `ReleaseRejected`; V2.
* **inventory:** `RELEASE_SALE` komutu, `RELEASED`/`RELEASE_REJECTED` olayları, iade kuralı (başlamış etkinlik ya da
  aralık müşteri tarafından geri alınamaz, `INV-BUS-0021`), `sale.released_at` ve `resource.closed_at` (V13),
  `POST /resources/{id}/close` (`INV-BUS-0023`), `RESOURCE_CLOSED` katalog olayı.
* **notification:** `CANCELLED`, `CANCEL_REJECTED` e-postaları, nedene göre cümle.
* **reporting:** yeni durumlar; `RELEASED` satış satırını birim 0 ile ezer.
* **Sözleşmeler:** booking→saga, booking→notification, booking→reporting, saga→booking, saga→inventory,
  inventory→saga, inventory→reporting, inventory→booking (katalog).
* **E2E:** `Allocation.Range.cancel` kaynağı kapatır (atlanan senaryo kalktı); onaylı rezervasyonda sağlayıcının
  iptali, müşterinin iptali (aynı anahtarla tekrar), kapatılan kaynakta yeni tutma 409.

## Öğrenilecekler

### İptal yeni bir saga değil, aynı saga'nın yeni adımları

Ödeme saga'sının tablosu, zaman aşımı işi, yeniden gönderimi ve günlüğü iptalde de iş görüyor. Saga'nın anahtarı
rezervasyonun sürümünden türüyor (`cancel:<id>:<version>`): aynı olay iki kez gelince ikinci `insert` sessizce düşüyor.

### Kural zamanı bilen serviste

"Başlamış etkinlik iade edilmez" kuralı inventory'de: etkinliğin saatini ve aralığın başlangıcını o biliyor. booking
yalnızca "iptal istendi, nedeni şu" diyor. Kısmi iade gelirse tutar da inventory'nin yanıtıyla saga'ya döner.

### Sağlayıcının iptali rezervasyonun sahibinden geçer

inventory etkinliği iptal ederken booking'in verisini bilmez. Katalog olayını booking dinler, kendi indeksinden
onaylı rezervasyonları bulur ve her biri için aynı iptal isteğini üretir. Saga tek biçimde başlar; kim başlattığı
nedende.

### Enum büyüyünce tüketiciler aynı commit'te

Avro enum'una yeni sembol eklemek FULL_TRANSITIVE'de geçerli (varsayılan `UNKNOWN`), ama tüketicinin `switch`'i
kapsayıcıysa derleme düşer. Şema ve tüm tüketiciler birlikte değişti; aksi halde eski tüketici yeni olayı `UNKNOWN`
okur ve sessizce yok sayar.

## Kendin dene

```bash
docker compose -f infra/compose.yaml -f infra/compose.apps.yaml up -d --wait

# Müşterinin iptali (TOKEN müşteri, BOOKING onaylı bir rezervasyon)
curl -i -X POST http://localhost:8080/api/v1/bookings/$BOOKING/cancel \
  -H "Authorization: Bearer $TOKEN" -H "Idempotency-Key: $(uuidgen)"
# 202, Location; sonra
curl -s http://localhost:8080/api/v1/bookings/$BOOKING -H "Authorization: Bearer $TOKEN" | jq '{status, cancellationReason, paymentId}'

# Kaynağı kapatma (sağlayıcı)
curl -i -X POST http://localhost:8080/api/v1/resources/$RESOURCE/close -H "Authorization: Bearer $PROVIDER_TOKEN"

# E2E iptal senaryoları
(cd infra/e2e-tests && ./gradlew e2eTest --tests '*Cancel*')
```

## Kır ve gör

Her deney bir kuralı bozdu, hedefli birim testini koştu, geri aldı. Ayrı worktree, `--offline`.

1. **inventory: iade kuralı ters çevrildi** (`started(sale, now)` → `!started(...)`: müşterinin iptali başlamamış
   satışta reddedilir, başlamışta geri alınır). `BookingSaleServiceTest` 9 testten 2'si düştü:
   `aCancelledSaleIsReleasedWithWhatWasSold` (geri alma yerine `RELEASE_REJECTED`) ve
   `aCustomerDoesNotReleaseAStartedSale` (başlamış satış geri alındı). Kuralın iki yönü de ayrı testle korunuyor.
   İlk deneme kuralı `if (false)` ile tamamen kaldırmaktı: test koşamadı, derleme düştü. Error Prone `UnusedMethod`
   (`started` artık çağrılmıyor) ve `-Werror`. Kullanılmayan kod burada hata; bir kuralı "sessizce" silmek mümkün
   değil.
2. **saga: `RELEASING_SALE` etkin sayılmaz** (`SagaStatus.isActive()` listesinden çıkarıldı: iptal saga'sı envanterin
   yanıtını beklemez, zaman aşımı taraması onu görmez). `SagaTest` 12 testten 2'si düştü:
   `onlyTheWaitingStepsAreActive` (beş etkin adım beklenirken dört) ve `theCancellationStepsIgnoreUnexpectedRepliesAndResend`
   (zaman aşımında `RELEASE_SALE` yeniden gönderilmedi). Etkin adım kümesi ile yeniden gönderim aynı listeye bağlı;
   liste eksilince ikisi birden düşüyor.
3. **booking: iptalin durum denetimi kalkar** (`Booking.cancelling()` içinden `requireStatus(CONFIRMED)` silindi: ödeme
   bekleyen rezervasyon da iptale girer). `BookingTest` 14 testten 1'i düştü: `onlyAConfirmedBookingIsCancellable`
   (`PENDING_PAYMENT` için `BKG-BUS-0008` beklenirken `CANCELLING`). Uçtaki 409 bu kuraldan geliyor
   (`BookingCancellationIT` aynı kodu uçtan doğrular); domain kuralı kalkınca uç da açılır.

Bulgu: 1. deneyin ilk biçimi. Kural kaldırma deneyi derleme aşamasında yakalandı; "test yakaladı" demek için kuralı
kaldırmak yerine ters çevirmek gerekti. Derleyici katmanı da bir emniyet ağı, ama yalnızca kodu yetim bırakan hatalara.
