# step-04.10: Slot

Karar: [ADR-0038](../adr/0038-slot-tutulan-birimin-adi.md) · Önceki yeniden adlandırma: [ADR-0035](../adr/0035-yeniden-adlandirma.md)

## Bu adımda ne yaptık?

Rezervasyon bir **slot** tutar. Koltuk yalnızca bir örnekti; kodda, API'de, tablolarda, hata mesajlarında ve ADR
başlıklarında artık slot geçiyor. Davranış aynı.

```text
domain/EventSlot.java, SlotId.java, SlotRow.java, SlotStatus.java, SlotHold.java     (git mv, eskiden Seat*)
adapter/in/web/SlotHoldController.java, HoldSlotsRequest.java, SectionSlotsResponse.java
adapter/out/redis/RedisSlotHoldStore.java                                            inventory:hold:{etkinlik}:slot:{slot}
db/migration/V8__seat_to_slot.sql                                                    event_seat -> event_slot, seats -> slots
load-tests/.../SameSlotHoldSimulation.java
```

1. **Kod:** adında `Seat` geçen 30 dosya `git mv` ile taşındı; metinde `seat` → `slot`, `koltuk` → `slot`.
2. **API:** `seatIds` → `slotIds`, `seats` → `slots`, `.../sections/{code}/seats` → `.../slots`. v1 bilerek kırıldı.
3. **Tablolar:** `V8` yeniden adlandırır; kısıt ve indeks adları da (`event_slot_*`).
4. **Kaynak aynı:** oda, salon, stüdyo birer kaynak (`Resource`); slot onun içindeki tutulabilir birim.
5. **Belgeler:** ADR başlıkları ve metinleri, `arch/` belgeleri. Adım rehberleri ve ADR dosya adları değişmedi.

## Öğrenilecekler

* **Mekanik değişiklik, sonra okuma.** Betik "koltuk → slot" cümlesini "slot → slot" yaptı; ADR-0034'ün başlığındaki
  ayırma türü "birim" iken "slot" oldu. Betiğin ne yaptığını diff söyler, ne demek istendiğini insan.
* **Korunacak ifadeyi önce ayır.** Dosya adları (`0032-koltuk-tutma-...md`), uygulanmış göçlerin adları
  (`V4__seat_hold`), eski ayar adının geçmişi: yer tutucuya alınır, değiştirmeden sonra geri konur.
* **Aynı sözcük, iki anlam.** Redis Cluster'da "slot" anahtarın düştüğü yuvadır. Testteki `int slot` ile lambda'nın
  `slot` parametresi çakıştı; derleyici yakaladı. Yuva artık `clusterSlot`.
* **Türkçe ekler.** "koltuğ" ve "koltuk" kökü "slot" olunca ekler kendiliğinden uydu: slota, slotta, slotları,
  slotsuz, slotun.

## Kendin dene

Eski ad kalmadı mı?

```bash
git grep -n -i -E "seat|koltu" -- ':!arch/steps' ':!*/db/migration/V[1-7]__*' ':!arch/adr/0035-*' ':!*DataMigrationIT.java'
```

Beklenen: yalnızca bilerek kalanlar (ADR dosya adları, `V3__venue_and_seats`, `V4__seat_hold`,
`inventory.seat-hold.ttl`'ın geçmişi, ADR-0038'in eşleme tablosu).

Servis (`V8` uygulanır) ve yeni adlar:

```bash
cd inventory-service && ./gradlew bootRun
```

```bash
token() { curl -s -d grant_type=password -d client_id=reservation-dev-cli -d username=$1 -d password=test \
  http://localhost:8180/realms/reservation/protocol/openid-connect/token | jq -r .access_token; }
ORHAN=$(token orhan); AYSE=$(token ayse); API=http://localhost:8081/api/v1
HALL=$(curl -s -H "Authorization: Bearer $ORHAN" -H 'Content-Type: application/json' $API/resources -d '{
  "name":"Salon","sections":[{"code":"A","rows":[{"label":"1","slots":3}]}]}' | jq -r .id)
DAY=$(date -u -d '+10 days' +%F)
EVENT=$(curl -s -H "Authorization: Bearer $ORHAN" -H 'Content-Type: application/json' $API/events -d "{
  \"name\":\"Seans\",\"resourceId\":\"$HALL\",\"startsAt\":\"${DAY}T18:00:00Z\",\"endsAt\":\"${DAY}T20:00:00Z\",
  \"prices\":[{\"section\":\"A\",\"amount\":100,\"currency\":\"TRY\"}]}" | jq -r .id)
curl -s -o /dev/null -w '%{http_code}\n' -X POST -H "Authorization: Bearer $ORHAN" $API/events/$EVENT/publish
SLOT=$(curl -s -H "Authorization: Bearer $AYSE" $API/events/$EVENT/sections/A/slots | jq -r '.slots[0].id')
curl -s -H "Authorization: Bearer $AYSE" -H 'Content-Type: application/json' $API/events/$EVENT/holds \
  -d "{\"slotIds\":[\"$SLOT\"]}" | jq .
```

Tablo:

```bash
docker compose exec postgres psql -U postgres -d reservation -c '\d inventory.event_slot'
```

### Kır ve gör

* **Bir sınıfın adını geri al** (`SlotHold` → `SeatHold`, yalnızca dosyada): derleme her kullanım yerinde kırılır.
* **`V8`'i sil:** Hibernate (`ddl-auto=validate`) açılışta `event_slot` tablosunu bulamaz, servis açılmaz.

Ölçümler: [ADR-0038, Doğrulama](../adr/0038-slot-tutulan-birimin-adi.md#doğrulama).
