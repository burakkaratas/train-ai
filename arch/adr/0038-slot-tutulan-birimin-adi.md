---
status: "accepted"
date: 2026-12-17
decision-makers: [proje ekibi]
---

# Slot: rezervasyonun tuttuğu birimin genel adı; koltuk yerine slot, tek mekanik değişiklik

## Bağlam ve Problem

Sistem genel bir rezervasyon sistemi (ADR-0034), ama tuttuğu birimin adı hâlâ bilet sisteminden kalma: **koltuk**
(`EventSeat`, `SeatHold`, `seatIds`, `/sections/{code}/seats`, `event_seat`). Koltuk bir örnek. Aynı birim bir sinemada
koltuk, bir spor salonunda istasyon, bir otoparkta park yeri olabilir. Kullanıcı kararı (2026-12-17): rezervasyon bir
**slot** tutar; kodda, belgede ve ADR başlıklarında koltuk yerine slot geçer.

Sorular: kapsam ne (kaynak da mı değişir)? Uygulanmış göçler, eski adım rehberleri, ADR dosya adları ne olur? step-04.9'da
kiralama koşulundaki zaman ızgarasına verilen "slot" adı ne olur?

## Karar Etkenleri

* Davranış değişmemeli: aynı testler yeni adlarla geçmeli.
* Uygulanmış göçler bayt bayt aynı kalmalı (ADR-0023).
* Bir sözcük tek bir şeyi adlandırmalı.
* İnceleme mümkün olmalı: git taşımaları görmeli.
* Henüz istemci ve üretim yok (ADR-0031, ADR-0035'teki gerekçe).

## Değerlendirilen Seçenekler

Kapsam:

* **Tutulan birim slot; kaynak adı kalır**
* **Kaynak da slot** (`Resource` → `Slot`)
* **Yalnızca API ve belge; kod adları kalır**

Yöntem:

* **Tek mekanik değişiklik** (ADR-0035'teki gibi)
* **Kademeli: eski adlar bir süre kabul edilir** (iki alan, iki uç nokta)

## Karar

Seçilen: **tutulan birim slot, kaynak adı kalır**; **tek mekanik değişiklik**. Oda, salon, stüdyo birer **kaynaktır**
(`Resource`); kaynağın içinde bölümler, sıralar ve slotlar vardır. Birim, adet ve aralık ayırma türleridir; üçü de slot
tutar.

| Eski | Yeni |
|---|---|
| `EventSeat`, `SeatId`, `SeatRow`, `SeatStatus`, `SeatHold` | `EventSlot`, `SlotId`, `SlotRow`, `SlotStatus`, `SlotHold` |
| `SeatHoldStore`, `SeatHoldService`, `SeatHoldController`, `EventSeatRepository`, ... | `Slot...` |
| `seatIds`, `seats` (istek ve yanıt alanları), `seatCount` | `slotIds`, `slots`, `slotCount` |
| `GET /api/v1/events/{id}/sections/{code}/seats` | `.../slots` |
| İşlem adları `holdSeats`, `listSectionSeats` | `holdSlots`, `listSectionSlots` |
| Tablo `event_seat`, sütun `resource_row.seats`, kısıt ve indeks adları | `event_slot`, `resource_row.slots`, `event_slot_*` (`V8`) |
| Redis anahtarı `inventory:hold:{etkinlik}:seat:{koltuk}`, hash alanı `seats` | `...:slot:{slot}`, `slots` |
| Hata mesajları "koltuk" | "slot" (kodlar aynı) |
| Yük testi `SameSeatHoldSimulation` | `SameSlotHoldSimulation` |
| ADR başlıkları ve metinleri, `arch/` belgeleri | "koltuk" → "slot" |

Adı değişmeyenler: `Resource`, `Section`, `Event`, `RangeHold`, hata kodları, ADR dosya adları
(`0031-salon-koltuk-...`, `0032-koltuk-tutma-...`; bağlantılar ve geçmiş kırılmasın diye), uygulanmış göçler,
`inventory.seat-hold.ttl`'ın geçmişini anlatan cümleler.

### Ayrıntılar

**Neden kaynak değişmedi?** Kaynak kiralanan ya da içinde etkinlik açılan şeydir; slot onun içindeki tutulabilir
birimdir. İkisine aynı ad verilseydi "slotun slotları" gibi cümleler çıkardı. Kullanıcının kararı da böyle: oda bir
kaynaktır.

**Neden "adım" (`increment`)?** step-04.9'da kiralama koşulundaki zaman ızgarası `slotMinutes` adını almıştı. Takvim
uygulamaları ızgaraya "slot" der; ama burada slot tutulan birim. Alan commit edilmeden önce `incrementMinutes` oldu
(ADR-0037); bu adımda ikinci bir kırılma gerekmedi.

**Nasıl yapıldı?** Önce `git mv` ile adında `Seat` geçen 30 dosya. Sonra metinde sıralı değiştirme: `seated` →
`slotted`, `SEAT` → `SLOT`, `Seat` → `Slot`, `seat` → `slot`; Türkçede `koltuğ` → `slot` ve `koltuk` → `slot`. Türkçe
ekler kendiliğinden uydu: koltuğa → slota, koltukta → slotta, koltukları → slotları, koltuksuz → slotsuz. Değişmeden
önce yer tutucuyla saklananlar: ADR dosya adları, `V3__venue_and_seats`, `V4__seat_hold`, `inventory.seat-hold.ttl`.
Kapsam dışı dosyalar: uygulanmış göçler (`V1`-`V7`), adım rehberleri (`arch/steps/`, her biri kendi tag'indeki kodu
anlatır), ADR-0035 (o adımın eşleme tablosu), `DataMigrationIT`'in eski şema sürümlerine bakan sorguları.

**Elle düzeltilenler.**

* Eşlemeyi anlatan cümleler ("koltuk → slot") değiştirmeden sonra "slot → slot" olmuştu (ADR-0034, ADR-0036,
  ADR-0037, yol haritası); elle yazıldı.
* ADR-0034'ün başlığındaki ayırma türleri "(koltuk, adet, zaman aralığı)" idi; mekanik değiştirme "(slot, adet, ...)"
  yaptı. Tür aslında **birim**: "(birim, adet, zaman aralığı)". Üç tür de slot tutar.
* Redis Cluster'ın kendi "hash slot" kavramı: `RedisSlotHoldStoreIT`'te Cluster yuvasını tutan `slot` değişkeni ile
  lambda'nın `slot` parametresi çakıştı (derleme hatası). Değişken `clusterSlot` oldu. Redis belgelerinde "slot" Cluster
  yuvası demektir; kodda yuva için `clusterSlot` ya da "yuva" kullanılır.

**Göç (`V8__seat_to_slot.sql`).** `event_seat` → `event_slot`, `resource_row.seats` → `slots`; adında `seat` geçen
kısıtlar bir döngüyle (V6'daki gibi), kısıta bağlı olmayan `event_seat_hold_id` indeksi ayrıca yeniden adlandırılır.
Yalnızca katalog değişir; tablo yeniden yazılmaz.

**Üretimde olsaydı.** ADR-0035'teki tablo burada da geçerli: tablo ve sütun için genişlet-taşı-daralt, API için v2 ya
da iki alan bir süre birlikte, Redis anahtarları için tutmaların süresi (10 dakika) dolana kadar iki önek.

## Sonuçlar

* İyi: alanın dili genel; sinema, spor salonu, otopark aynı adla anlatılır.
* İyi: tek ad; kodda ve güncel belgelerde "seat" ve "koltuk" yok (aranınca yalnızca uygulanmış göçler, adım
  rehberleri, ADR dosya adları ve ADR-0035).
* Kötü: v1 bir kez daha kırıldı (`seatIds`, `/seats`, `seats`); istemci yok.
* Kötü: ADR dosya adları eski sözcüğü taşır; başlıklar yeni.
* Kötü: "slot" Redis Cluster'da başka bir şey demek; kodda `clusterSlot` ile ayrıldı.

## Doğrulama

Ölçüldü (2026-12-17, PostgreSQL 18.7, Testcontainers):

| Ne | Sonuç |
|---|---|
| inventory-service testleri | 169 birim + 136 entegrasyon, hepsi geçti (`DataMigrationIT.seatsBecomeSlotsWithTheirData` yeni) |
| `V8` veriyle | 30 koltuklu salon → `event_slot` 30 satır, `sum(slots)` 30; `seat` geçen tablo, sütun, kısıt, indeks kalmadı |
| Mutasyon testi (PIT) | 171/171 öldürüldü, satır kapsamı %99 (435/438), step-04.9 ile aynı |
| Diğer projeler | architecture-rules, platform-starter, booking, payment, notification, api-gateway, load-tests: derleme ve testler yeşil (yük testi koşulmadı; sıcak yol değişmedi) |
| Uygulanmış migration'lar | `V1`–`V7` değişmedi (`migrations-immutable.sh`) |
| oasdiff (step-04.9'a göre) | 12 değişiklik (10 hata, 2 uyarı): `seatIds` → `slotIds`, `seats` → `slots`, `.../seats` yolu kalktı; beklenen, v1 bilerek kırıldı |
| Kalıntı taraması | `git grep -i 'seat\|koltu'`: yalnızca uygulanmış migration'lar, eski adım belgeleri, ADR dosya adları ve eşleme cümleleri |
| Kır ve gör: sınıf adını geri al | `SlotHold` → `SeatHold`: `compileJava` 37 hatayla kırıldı |
| Kır ve gör: `V8`'i sil | Servis açılmadı: `Schema validation: missing table [event_slot]` |

## Daha Fazla Bilgi

* ADR-0034 (genel model), ADR-0035 (önceki yeniden adlandırma ve yöntemi), ADR-0037 (adım: `increment`).
* PostgreSQL, `ALTER TABLE ... RENAME`: <https://www.postgresql.org/docs/18/sql-altertable.html>
* Redis Cluster hash slot'ları: <https://redis.io/docs/latest/operate/oss_and_stack/reference/cluster-spec/#key-distribution-model>
