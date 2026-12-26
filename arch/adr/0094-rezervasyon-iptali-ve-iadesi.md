---
status: "proposed"
date: 2026-12-26
decision-makers: [proje ekibi]
---

# Rezervasyon iptali ve iadesi: müşterinin iptali ile sağlayıcının iptali (etkinlik iptali, kaynağın kapatılması) aynı iptal saga'sından geçer; booking `CANCELLING` → `CANCELLED`, inventory satışı geri alır, payment tam iade eder

## Bağlam ve Problem

step-16'nın uçtan uca testleri (ADR-0093) iptal yollarını sınarken üç boşluk çıktı (#78):

* **Etkinlik iptali onaylı rezervasyonlara ulaşmıyor.** Sağlayıcı etkinliği iptal edince inventory etkinliği
  `CANCELLED` yazar, Redis'teki tutmaları siler (ADR-0043) ve `inventory.catalog`'a `EVENT_CANCELLED` yayınlar. Ödeme
  bekleyen rezervasyon ödenince satış reddedilir ve para iade edilir (`FAILED`, ADR-0076). Ama `CONFIRMED` rezervasyon
  onaylı kalır, para iade edilmez, müşteriye haber gitmez. booking, saga, payment ve notification etkinlik iptalini
  dinlemiyor.
* **Müşterinin rezervasyonu iptal edeceği bir uç yok.** step-17.4 (#71) "iptal ve iade" ekranı arka uçta bir use case
  bekliyor: iptal kuralı, saga'da telafi ve inventory'de satışın geri alınması.
* **Aralık türünde kaynağı kapatan bir uç yok.** notification'ın `FAILED.RANGE` metni "kaynak kapandı" diyor, ama
  böyle bir işlem yok; E2E'nin etkinlik iptali senaryosu aralık türünü atlıyor (`assumeTrue`).

Sorular:

1. İptal akışı nerede koşar: yeni bir saga mı, booking'in senkron çağrıları mı, koreografi mi?
2. İade kuralı nedir, nerede durur?
3. Sağlayıcının iptali onaylı rezervasyonlara nasıl ulaşır?
4. Kaynağın kapatılması nedir?
5. Okuma modeli (ADR-0083) geri alınan satışı nasıl düşer?

## Karar Etkenleri

* Ödeme zaten bir orkestrasyon saga'sı (ADR-0076): komutlar outbox'tan (ADR-0075), yanıtlar katılımcıların
  olaylarından, her adım yerel bir işlem, teslim en az bir kez. İptal aynı kalıba oturmalı; yeni bir mekanizma
  getirmemeli.
* Katılımcılar birbirini bilmemeli: inventory payment'ı, payment inventory'yi tanımaz.
* Her adım tekrarlanabilir olmalı: iptal isteği iki kez gelince tek iade (#78 kabul kriteri).
* Müşteri başlamış bir etkinliği ya da kullanılmış bir aralığı iptal edememeli; sağlayıcının iptali her zaman iade
  etmeli.
* Kısmi iade (son tarihe göre kesinti) ileride gelebilir; bugün tam iade yeter. Tasarım kısmi iadeyi kapatmamalı.
* Üç ayırma türü (ADR-0039) aynı yoldan geçmeli; E2E üç türde koşmalı (ADR-0093).
* Şemalar FULL_TRANSITIVE evrilir (ADR-0072): yeni enum değeri ve varsayılanlı yeni alan.

## Değerlendirilen Seçenekler

1. Akışın yeri: iptal saga'sı saga-service'te (seçildi) / booking inventory'yi ve payment'ı HTTP ile çağırır /
   koreografi (booking `CANCEL_REQUESTED` yayınlar, inventory ve payment dinler).
2. İade kuralı: tam iade, "başlamış olanı müşteri geri alamaz" kuralı inventory'de (seçildi) / booking etkinliğin
   saatini öğrenir ve kuralı kendi uygular / kısmi iade çizelgesi (ertelendi).
3. Sağlayıcının iptalinin onaylı rezervasyonlara ulaşması: booking `inventory.catalog`'u dinler, etkinliğin ya da
   kaynağın onaylı rezervasyonlarını tek tek iptale sokar (seçildi) / saga `CONFIRMED` saga'larını hedefe göre bulur ve
   booking'e komut verir / inventory booking'e HTTP ile söyler.
4. İptal reddedilince: yeni olay `CANCEL_REJECTED`, rezervasyon `CONFIRMED`'e döner (seçildi) / `CONFIRMED` yeniden
   yayınlanır.
5. Okuma modelinde geri alınan satış: aynı anahtara birim 0 ve aralıksız satır (seçildi) / `released` sütunu ve
   sorgulara süzgeç / satırı silmek (ClickHouse'ta `DELETE` ağır).
6. Kaynağın kapatılması: kaynağa `closed_at`, kapalı kaynakta yeni tutma ve etkinlik 409, açık aralık tutmaları
   silinir, onaylı rezervasyonlar katalog olayıyla iptale girer (seçildi) / bakım aralıkları (kaynağın takvimine dolu
   aralık yazmak) / kaynağı silmek.

Seçenekler sorulmadı, önerilen seçildi.

## Karar

### Akış

```
müşteri ──POST /bookings/{id}/cancel (Idempotency-Key, If-Match)──▶ booking: CONFIRMED → CANCELLING, 202 + Location
                                                                       booking.events CANCEL_REQUESTED {paymentId, cancellation=CUSTOMER, version}
sağlayıcı ──POST /events/{id}/cancel ──▶ inventory: EVENT_CANCELLED ─┐
sağlayıcı ──POST /resources/{id}/close ──▶ inventory: RESOURCE_CLOSED ┴─▶ inventory.catalog ──▶ booking: etkinliğin / kaynağın
                                                                       CONFIRMED rezervasyonları → CANCELLING, CANCEL_REQUESTED {cancellation=EVENT_CANCELLED | RESOURCE_CLOSED}
                                │
                                ▼
saga-service: iptal saga'sı (request_key = cancel:<bookingId>:<version>), RELEASING_SALE
   ──inventory.commands RELEASE_SALE {ayırma, paymentId, reason}──▶ inventory: satışı geri al
   ◀── inventory.events RELEASED | RELEASE_REJECTED ───────────────────┘
   RELEASED         → REFUNDING_CANCELLATION ──payment.commands REFUND──▶ payment ──payment.events REFUNDED──▶
                    → CANCELLED ──booking.commands CANCEL {paymentId}──▶ booking: CANCELLING → CANCELLED, booking.events CANCELLED
   RELEASE_REJECTED → CANCEL_REJECTED ──booking.commands KEEP {reason}──▶ booking: CANCELLING → CONFIRMED, booking.events CANCEL_REJECTED
notification: CANCELLED ve CANCEL_REJECTED e-postaları (nedene göre metin)      reporting: durumlar, satış satırı birim 0
```

### booking

* Yeni durumlar `CANCELLING` (iptal istendi; satış geri alınıyor, para iade ediliyor) ve `CANCELLED` (para iade edildi).
  Yalnızca `CONFIRMED` rezervasyon iptale girer; ödeme bekleyen rezervasyonun yolu tutmayı bırakmaktır (ADR-0032), ödemesi
  süren rezervasyonun sonucunu saga yazar. Başka durumda 409 (`BKG-BUS-0008`).
* `cancellation_reason` sütunu (V11): `CUSTOMER`, `EVENT_CANCELLED`, `RESOURCE_CLOSED`; yalnızca iptal eden ve iptal
  edilmiş rezervasyonda dolu. Durum kısıtları yeni durumları alır; ödeme kısıtı değişmez (iptalde ödeme kalır: iade
  edilen odur).
* `POST /api/v1/bookings/{id}/cancel`: `CUSTOMER`, Idempotency-Key zorunlu (ADR-0047 ile aynı: aynı anahtar yeniden
  iptal istemez, rezervasyonun şimdiki halini `Idempotent-Replayed: true` ile döner), `If-Match` isteğe bağlı (ADR-0028:
  `GET /{id}` yanıtı artık `ETag` taşır, sürüm tutmazsa 412 `PLT-BUS-0002`). 202, `Location` ve `ETag`; sonuç sorgulanır.
  Başkasının rezervasyonu 404 (`BKG-BUS-0003`).
* `CANCEL_REQUESTED` olayı rezervasyonun ödemesini (`paymentId`, yeni alan; `CONFIRMED` ve `FAILED` olaylarında da dolu),
  nedenini (`cancellation`, yeni alan) ve sürümünü taşır. Saga'nın anahtarı sürümden türer: aynı geçişin olayı iki kez
  gelirse tek saga.
* booking `inventory.catalog`'u dinler: `EVENT_CANCELLED` etkinliğin, `RESOURCE_CLOSED` kaynağın `CONFIRMED`
  rezervasyonlarını kısmi indekslerden (V12, Java göçü; ADR-0092'nin yolu: bölünmüş tabloda `CONCURRENTLY`; yüklem
  `status = 'CONFIRMED' and <sütun> is not null`: hedef sütun türe göre boş, şema denetimi `indexes_with_null_values`
  boş değerli indeksi reddeder, `= $1` boş olmamayı ima ettiğinden plan aynı) sayfa sayfa `CANCELLING` yapar (200'lük sayfalar, her sayfa kendi işleminde) ve her biri için `CANCEL_REQUESTED` yayınlar. Veritabanı
  hatası fırlar: platformun hata işleyicisi yeniden dener, denemeler biterse `inventory.catalog.DLT`. `PAYING` rezervasyona
  dokunmaz: satış onayı inventory'de
  reddedilir, saga iade eder (`FAILED`). Ödeme bekleyen rezervasyonun tutması inventory'de kalktı, süre aşımı kapatır.
* Saga'nın komutları: `CANCEL` (`CANCELLING` → `CANCELLED`, `CANCELLED` olayı), `KEEP` (`CANCELLING` → `CONFIRMED`,
  `CANCEL_REJECTED` olayı; neden inventory'nin hata kodu). İkisi de tekrarlanabilir: yalnızca `CANCELLING` rezervasyon
  değişir.

### saga-service

* Aynı `Saga` kaydı ve tablo, yeni adımlar: `RELEASING_SALE` → `REFUNDING_CANCELLATION` → `CANCELLED`; ret
  `CANCEL_REJECTED`. Saga `cancellation` (neden) taşır; iptal saga'sında ödeme yöntemi yoktur (`method` boş olabilir, V2).
  Zaman aşımı işi, yeniden gönderim, sürümle koşullu güncelleme, geçiş günlüğü ve metrikler aynı (`reservation.sagas`
  yeni sonuçlarla: `cancelled`, `cancel_rejected`).
* Yeni komutlar `ReleaseSale` (inventory: `RELEASE_SALE`, nedenle), `CancelBooking`, `KeepBooking`; yeni yanıtlar
  `Released`, `ReleaseRejected` (inventory'nin `RELEASED`, `RELEASE_REJECTED` olayları). `Refund` ve `Refunded` ödeme
  saga'sındakilerle aynı: payment'a iptal ile telafi aynı komut.
* Rezervasyon başına tek etkin saga kuralı (kısmi tekil indeks) iptal adımlarını da kapsar: ödeme saga'sı bitmeden iptal
  saga'sı açılmaz; booking zaten `CONFIRMED` olmadan iptale izin vermez.

### inventory

* `RELEASE_SALE`: satış satırı `released_at` ile işaretlenir (V13; satır silinmez), türün izi geri alınır: slotlar
  `AVAILABLE` ve `sale_id` boş; havuzun `sold`'u düşer; aralığın doluluk satırı silinir. Sonuç `RELEASED` sağlayıcıyı ve
  geri alınanı (`sold` ile aynı yapı) taşır: okuma modeli ne düşeceğini bilir. Tekrar gelen komut (`released_at` dolu)
  satışı yeniden geri almaz, `RELEASED`'i geri alınan birim olmadan (`sold` boş; türün izi silinmişti) yeniden yayınlar:
  saga ilerler, okuma modeli birimsiz `RELEASED`'i yok sayar (ilk olayla düşmüştü).
* **İade kuralı inventory'de.** Müşterinin iptali (`CUSTOMER`) etkinlik başladıysa ya da aralık başladıysa reddedilir
  (`INV-BUS-0021`, `RELEASE_REJECTED`); sağlayıcının iptali (`EVENT_CANCELLED`, `RESOURCE_CLOSED`) her zaman geri alır.
  Zamanı inventory bilir (etkinliğin `startsAt`'ı, aralığın başlangıcı); booking bilmez ve öğrenmesi gerekmez. Kısmi iade
  gelirse kural yine burada hesaplanır ve iade tutarı yanıtla saga'ya döner.
* Satışı olmayan rezervasyonun geri alınması `INV-BUS-0022` ile reddedilir (tutarsızlık: booking onaylıydı).
* **Kaynağın kapatılması:** `POST /api/v1/resources/{id}/close` (`PROVIDER`, sahibi ya da yönetici). Kaynak `closed_at`
  alır (V13); kapalı kaynakta yeni aralık tutması ve yeni etkinlik 409 (`INV-BUS-0023`), ikinci kapatma da. Açık aralık
  tutmaları silinir; satılmış aralıklar iptal saga'sıyla kalkar. `RESOURCE_CLOSED` katalog olayı yayınlanır. Kaynağın
  yayındaki etkinliklerine dokunulmaz: sağlayıcı onları ayrıca iptal eder (etkinliğin iptali kendi yolundan müşterilere
  ulaşır). Denetim kaydı `resource.close` (ADR-0088).

### notification ve reporting

* notification: `CANCELLED` ve `CANCEL_REJECTED` bildirimleri; gövde nedene göre cümle alır ("siz iptal ettiniz",
  "etkinlik iptal edildi", "kaynak kapatıldı"), üç türde, iki dilde.
* reporting: `CANCELLING` ve `CANCELLED` durumları (huni onları da sayar; `CANCEL_REJECTED` `CONFIRMED` yazar).
  `RELEASED` olayı `fact_sale`'e aynı anahtarla (sağlayıcı, rezervasyon, bölüm) birim 0 ve aralıksız satır yazar;
  `ReplacingMergeTree` satılan satırı onunla değiştirir, doluluk ve kaynak doluluğu sorguları değişmez (aralık
  `NULL` olunca kesişmez). `RESOURCE_CLOSED` okuma modelinde yok sayılır: boyut tablosunda kaynağın durumu yok, kapasite
  değişmez.

### Dışarıda bırakılanlar

* Kısmi iade ve iptal son tarihi: tam iade. Kural inventory'de tek yerde; tutar ileride yanıtla saga'ya döner.
* Sağlayıcının tek bir rezervasyonu iptal etmesi (müşteri adına): yok; etkinlik ya da kaynak düzeyinde.
* Kapatılan kaynağın yeniden açılması: yok; yeni kaynak tanımlanır (kaynak değişmezdir, ADR-0031).

### Sonuçlar

* İyi, çünkü üç iptal yolu tek saga'dan geçer: adımlar, telafi, zaman aşımı ve günlük bir yerde; payment için iptal ile
  satılamayan tutmanın iadesi aynı komut.
* İyi, çünkü katılımcılar yine yalnızca kendi komutlarını ve olaylarını bilir; booking katalog olayını dinler ama
  inventory'yi çağırmaz.
* İyi, çünkü iade kuralı zamanı bilen serviste; kısmi iade geldiğinde booking ve saga değişmez.
* İyi, çünkü tekrar her katmanda zararsız: Idempotency-Key, saga anahtarı sürümden, `released_at`, payment'ın
  tekrarlanabilir iadesi.
* Kötü, çünkü iptal eden müşteri sonucu beklemek zorunda (202 ve sorgu); senkron 200 yok. Ödeme ile aynı (ADR-0074).
* Kötü, çünkü sağlayıcının iptali `CONFIRMED` rezervasyon sayısı kadar saga açar; büyük bir etkinlikte binlerce komut.
  Outbox ve saga bunu zaten taşır (ADR-0075); sayfa sayfa yazılır.
* Kötü, çünkü booking yeni bir topic tüketir (`inventory.catalog`) ve bunun DLT'si, sözleşmeleri gelir.
* Nötr, çünkü geri alınan satış okuma modelinde silinmez, birim 0 satırla ezilir; geçmiş satış raporu için satırın
  tarihi geri alma anıdır.

### Doğrulama

* booking: `BookingTest` (geçişler), `BookingServiceTest` (iptal, sürüm, sahip, saga sonuçları, katalog olayı, sayfalama),
  `BookingEventMapperTest` ve `BookingCommandListenerTest`, `BookingCancellationIT` (uç: 202, tekrar, 409/404/412,
  `ETag`; saga komutları; katalog olayı), `DataMigrationIT` (V11 kısıtları), `BookingQueryPlanIT` (V12 indeksleri ve
  planlar), sözleşmeler (saga, notification, reporting; inventory'nin katalog sözleşmesine karşı
  `CatalogEventContractTest`).
* saga: `SagaTest` (iptal adımları, ret, beklenmeyen yanıt, yeniden gönderim), `SagaServiceTest`, `ReplyListenersTest`,
  `JdbcSagaRepositoryIT` (V2: yöntemsiz saga, etkin tekilliği), `SagaFlowIT` (iptal uçtan uca, ret), sözleşmeler.
* inventory: `BookingSaleServiceTest` (geri alma, iade kuralı, satış yok, tekrar), `ResourceServiceTest` ve
  `ResourceControllerWebTest` (kapatma), `BookingSaleIT` (RELEASE_SALE: geri alma, tekrar, satış yok), sözleşmeler.
  V13 yalnızca iki boş sütun ekler: göç testi yok.
* notification ve reporting: eşleme ve e-posta testleri, sözleşme testleri, `ReadModelIngestIT` (birim 0 ve aralıksız
  satır).
* E2E (ADR-0093): `BookingJourneyE2eTest`'te iki yeni senaryo × üç tür: onaylı rezervasyonda sağlayıcının iptali
  (etkinlik iptali; aralıkta kaynağın kapatılması) ve müşterinin iptali (aynı anahtarla tekrar, birim yeniden tutulur,
  ikinci iptal 409). Ödemeden önceki iptal senaryosu artık aralık türünde de koşar (kaynak kapatılır, yeni tutma 409
  `INV-BUS-0023`); `assumeTrue` kalktı.
* CI yeşil; smoke değişmez.

## Seçeneklerin Artı ve Eksileri

### Akışın yeri: iptal saga'sı saga-service'te

* İyi, çünkü ADR-0076'nın kalıbı: durum makinesi, outbox, zaman aşımı, günlük hazır; iptal yalnızca yeni adımlar.
* İyi, çünkü "bu rezervasyonun iptali nerede kaldı" tek sorgu (`saga`, `saga_step`).
* Kötü, çünkü saga'nın tablosu ve kısıtları genişler (V2).

### Akışın yeri: booking HTTP ile inventory ve payment'ı çağırır

* İyi, çünkü müşteri sonucu aynı istekte alır.
* Kötü, çünkü iki uzak çağrı arasında düşen süreç yarım iptal bırakır; telafi ve yeniden deneme booking'e yazılır
  (ADR-0076'nın kaldırdığı yol geri gelir). payment'ın HTTP iadesi için servis çağrısı ve devre gerekir.

### Akışın yeri: koreografi

* Kötü, çünkü ADR-0074'ün sınırları aynen: akış dört servise dağılır, inventory payment'ın olayını yeniden tanır.

### İade kuralı inventory'de, tam iade

* İyi, çünkü zamanı (etkinlik, aralık) bilen servis karar verir; booking etkinliğin saatini saklamaz.
* İyi, çünkü sağlayıcının iptali ile müşterinin iptali aynı komutta nedenle ayrılır.
* Kötü, çünkü iptal kuralı "iş kuralı" olarak inventory'de görünür; kısmi iade gelirse tutar da oradan döner (saga'nın
  `Refund` komutu tutar alır). Kabul edilebilir: satışın fiyatı da inventory'de.

### İade kuralı booking'de

* Kötü, çünkü booking etkinliğin saatini bilmez; öğrenmek için inventory'ye sorar ya da katalog olayını izdüşüm olarak
  tutar (`booking_allocation`'ın tersi; ADR-0076'da kaldırılmıştı).

### Sağlayıcının iptali: booking katalog olayını dinler

* İyi, çünkü rezervasyonların sahibi booking; etkinliğe ve kaynağa göre bulmak onun sorgusu (kısmi indeks).
* İyi, çünkü iptal isteği her zaman booking'den çıkar: saga tek biçimde başlar.
* Kötü, çünkü booking yeni bir topic tüketir ve iki kısmi indeks alır.

### Sağlayıcının iptali: saga `CONFIRMED` saga'larını bulur

* Kötü, çünkü orkestrasyondan önce açılmış rezervasyonların saga'sı yok; saga booking'in verisinin izdüşümü olur.
  Booking'in durumu saga'nın komutuyla `CANCELLING` olurdu: istek yönü tersine döner.

### Okuma modelinde birim 0 satır

* İyi, çünkü şema ve sorgular değişmez; `FINAL` zaten okunur.
* Kötü, çünkü "geri alındı" bilgisi ayrı tutulmaz; gerekirse `fact_booking_status_change`'ten (CANCELLED) okunur.

### Kaynağın kapatılması: `closed_at`

* İyi, çünkü kaynak değişmez kalır (tek yazılan sütun); kapalı kaynak sorgulanabilir, planı görünür.
* Kötü, çünkü yeniden açma yok; bakım için yeni kaynak tanımlanır. Bakım aralıkları (takvime dolu aralık) ayrı bir iş.

## Ek Bilgiler

* Issue: #78. Adım: step-16.1. Önceki: ADR-0093 (uçtan uca testler), ADR-0076 (orkestrasyon), ADR-0074 (koreografi),
  ADR-0043 (etkinlik iptali ve tutmalar), ADR-0042 (satış onayı), ADR-0083 (okuma modeli), ADR-0028 (`If-Match`),
  ADR-0047 (Idempotency-Key), ADR-0092 (bölünmüş tabloda indeks).
* step-17.4 (#71) bu ucu kullanır.
