# step-05.2: Satış onayı

Karar: [ADR-0042](../adr/0042-satis-onayi.md) · Servis kimliği: [ADR-0041](../adr/0041-servisler-arasi-cagri.md) ·
Üç ayırma türü: [ADR-0034](../adr/0034-genel-rezervasyon-modeli.md)

## Bu adımda ne yaptık?

Tutma birkaç dakikalıktı ve hiçbir yol onu kalıcı yapmıyordu. Bu adımda inventory-service tutmayı satar. Çağıran
booking-service olacak (step-05.4), ödemeden sonra (step-05.5); şimdilik testler booking-service'in token'ıyla
çağırır.

```text
inventory-service/src/main/resources/db/migration/V10__sale.sql      sale tablosu; event_slot.sale_id; süresiz aralık
inventory-service/.../domain/Sale.java, SlotSale, QuantitySale, RangeSale      üç türün satışı, fiyatı
inventory-service/.../domain/Money.java (plus, times), Event.java (requireSellable, priceOf), Occupation (SOLD)
inventory-service/.../application/port/out/SaleOutcome.java          SOLD, ALREADY_SOLD, LOST
inventory-service/.../application/service/*HoldService.java          confirm: üç türde aynı sıra
inventory-service/.../adapter/out/persistence/SaleRows.java          ortak satır; türün izi kendi deposunda
inventory-service/.../adapter/in/web/*HoldController.java            POST .../holds/{holdId}/confirm, SERVICE
platform-starter/.../openapi/ReservationOpenApiAutoConfiguration.java AuthenticatedService belgede parametre değil
platform-starter/src/testFixtures/.../ReservationKeycloak.java       subject(token): kullanıcının sub'ı
```

| Tür | Adres | Satış |
|---|---|---|
| Slot | `POST /api/v1/events/{eventId}/holds/{holdId}/confirm` | Slotlar `SOLD`; fiyat bölüm fiyatlarının toplamı |
| Adet | `POST /api/v1/events/{eventId}/sections/{section}/holds/{holdId}/confirm` | Havuzda `sold + n`; fiyat bölüm fiyatı × adet |
| Aralık | `POST /api/v1/resources/{resourceId}/holds/{holdId}/confirm` | Aralığın süresi kalkar, programda `SOLD`; fiyat tutmanınki |

1. **Yalnızca servis:** `@PreAuthorize("hasRole('SERVICE')")`. Kullanıcı token'ı (yönetici de) 403 `PLT-SEC-0002`.
   Çağıran servis `AuthenticatedService`'ten okunur ve satışa yazılır (`soldBy`).
2. **Kimin adına:** gövdede `holderId`. Tutan başkasıysa 404 `INV-BUS-0012`: booking'in bir hatası başkasının tutmasını
   satamaz, başkasının tutmasının varlığı da sızmaz.
3. **Tekrarlanan onay aynı sonucu verir:** `sale` tablosunun birincil anahtarı tutmanın kimliği. Önce satışa bakılır;
   varsa aynı satış döner (200, aynı gövde), tutmanın süresi dolmuş olsa da.
4. **Aynı anda gelen onaylar:** slotta ve adette `insert ... on conflict (hold_id) do nothing` birincil anahtarın
   kilidinde sıraya girer; aralıkta tutma satırının kilidi. İkincisi hiçbir şey yazmaz, var olan satışı okur.
5. **Redis:** tutma önce Redis'te, yoksa tabloda aranır. Satış tabloda tek işlemde yazılır, sonra Redis'teki tutma
   bırakılır. Redis'e ulaşılamıyor ve tutma tabloda da yoksa 500 `INV-SYS-0001` (tutma Redis'te olabilir).
6. **Çift satış yok:** slotta satış yalnızca `AVAILABLE` ve tabloda başkasının geçerli tutması olmayan satırı yazar;
   biri yazılamazsa hepsi geri alınır (409 `INV-BUS-0011`). Havuzda satır kilitlenir, öbür tutmalar sayılır; yer
   yetmezse 409 `INV-BUS-0020`. İptal edilen etkinliğin tutması satılmaz (409 `INV-BUS-0019`).

## Öğrenilecekler

* **Doğal anahtar yeterse ayrı bir idempotency anahtarı gerekmez.** Satışın tekil kimliği zaten var: tutmanın kimliği.
  Ayrı bir `Idempotency-Key` aynı işi ikinci bir anahtar, depo ve saklama süresiyle yapardı. Anahtar, kimliği olmayan
  bir yaratma isteğinde gerekir: ödeme (step-05.5).
* **"Bulunamadı" demeden önce yeniden bak.** İlk sürüm satışa bir kez bakıyor, sonra tutmayı arıyordu. Aynı tutmanın
  iki onayı aynı anda geldiğinde ikincisi satışı bulamadı (birincisi henüz yazmamıştı); sonra tutmayı aradı, birincisi
  onu satıp kaldırmıştı. Redis açıkken 404, kapalıyken 500 aldı; doğrusu birincinin satışı. Tutma bulunamazsa satışa
  bir kez daha bakılır. Aynı eksik bırakmada da vardı: Redis kapalıyken satılmış tutmayı bırakan 404 yerine 500 aldı.
* **Satış tutmanın sonu.** Satılan tutma bırakılamaz (404), slotu yeniden tutulamaz (tutma önce tabloya bakar),
  aralığı süresiz bir doluluk olur. Redis'teki tutma satıştan sonra bırakılır; bırakılamazsa süresi dolunca kalkar,
  o arada havuzda boş yer bir an olduğundan az görünür.
* **Fiyat ne zaman sabitlenir?** Slot ve adet tutması fiyat taşımaz, fiyat etkinliğin bölümünde. Satış fiyatı saklamazsa
  etkinliğin fiyatı sonra değişince satılanın fiyatı da değişmiş görünür.
* **Test kullanıcısının kimliği token'da.** Realm dosyasında kullanıcıların kimliği yok; container her açılışta üretir.
  Servisin "bu müşteri adına" diyebilmesi için testler müşterinin `sub`'ını token'dan okur
  (`ReservationKeycloak.subject`).
* **Belgeyi oku, yalnızca testin geçtiğine bakma.** `AuthenticatedService` (step-05.1) ilk kez bu adımda belgelenen bir
  uç noktada kullanıldı. springdoc onu tanımadı ve belgeye zorunlu bir `service` sorgu parametresi yazdı; sözleşme
  testi "belge değişti" dedi, farkı okuyunca görüldü. Platform artık `AuthenticatedUser` gibi onu da gizler
  (`ReservationOpenApiAutoConfiguration`), `OpenApiDocumentationIT` bunu denetler.

## Kendin dene

inventory-service açıkken (yerel Keycloak'ta servis istemcileri step-05.1'deki `partialImport` ile eklenmiş olmalı):

```bash
KC=http://localhost:8180/realms/reservation/protocol/openid-connect/token
AYSE=$(curl -s -d grant_type=password -d client_id=reservation-dev-cli -d username=ayse -d password=test $KC | jq -r .access_token)
SVC=$(curl -s -d grant_type=client_credentials -d client_id=booking-service -d client_secret=booking-service $KC |
  jq -r .access_token)
SUB=$(echo "$AYSE" | cut -d. -f2 | tr '_-' '/+' | base64 -d 2>/dev/null | jq -r .sub)

# EVENT: ayakta bölümü (SAHA) olan yayınlanmış bir etkinlik
HOLD=$(curl -s -X POST -H "Authorization: Bearer $AYSE" -H 'Content-Type: application/json' \
  http://localhost:8081/api/v1/events/$EVENT/sections/SAHA/holds -d '{"quantity":2}' | jq -r .id)

# Ayşe satamaz: 403
curl -s -X POST -H "Authorization: Bearer $AYSE" -H 'Content-Type: application/json' \
  http://localhost:8081/api/v1/events/$EVENT/sections/SAHA/holds/$HOLD/confirm -d "{\"holderId\":\"$SUB\"}" | jq .errorCode

# booking-service satar; ikinci kez aynı gövde
for i in 1 2; do
  curl -s -X POST -H "Authorization: Bearer $SVC" -H 'Content-Type: application/json' \
    http://localhost:8081/api/v1/events/$EVENT/sections/SAHA/holds/$HOLD/confirm -d "{\"holderId\":\"$SUB\"}" | jq -c .
done
```

Veritabanında:

```sql
select hold_id, kind, quantity, price_amount, sold_by from inventory.sale order by sold_at desc limit 3;
select section, capacity, sold from inventory.event_pool where event_id = '<EVENT>';
```

## Kır ve gör

Kodu bozup testin düştüğünü gör, sonra geri al:

| Bozma | Beklenen |
|---|---|
| `QuantityHoldService.confirm` ve `RangeHoldService.confirm`'da tutanın denetimi kaldırıldı | `onlyTheHoldersHoldIsSold` ve `onlyTheHoldersLiveRangeHoldIsSoldUnderItsResource` düşer: Zeynep'in onayı Ayşe'nin tutmasını satar, yanıt yine 404 |
| `confirm`'da tutma bulunmayınca satışa yeniden bakılmadı (`throw notFound(id)`) | `QuantityHoldFallbackIT.concurrentConfirmationsSellOnce` düşer: Redis kapalıyken eşzamanlı onaylardan biri 200 yerine 404 alır |
| `SaleRows.insert`'ten `on conflict (hold_id) do nothing` kaldırıldı | `QuantityHoldApiIT.concurrentConfirmationsSellOnce` düşer: ikinci onay birincinin commit'ini bekler, birincil anahtar ihlali, 200 yerine 500 |
| `ReservationOpenApiAutoConfiguration`'dan `AuthenticatedService` gizlemesi kaldırıldı | `OpenApiDocumentationIT` düşer: belgede zorunlu `service` sorgu parametresi |

İlk bozma bir şey öğretti: test önce yalnızca 404'e bakıyordu ve tutan denetimi olmadan da geçiyordu, çünkü satış
yazıldıktan sonra `soldTo` yine 404 döner. Hata kodu yetmez; testin "satış yazılmadı" demesi gerekir
(`findSale(...)` boş).

Ölçümler: [ADR-0042, Doğrulama](../adr/0042-satis-onayi.md#doğrulama).
