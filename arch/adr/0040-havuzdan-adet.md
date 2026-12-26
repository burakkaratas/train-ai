---
status: "accepted"
date: 2026-12-17
decision-makers: [proje ekibi]
---

# Havuzdan adet: ayakta bölüm, Redis'te sayaç ve sıralı küme, tabloda satır kilitli yedek

## Bağlam ve Problem

ADR-0034 üç ayırma türü tanımladı: birim (slot), zaman aralığı ve **adet**. Birim step-04.4'te, aralık step-04.9'da
(ADR-0037) kuruldu. Bu adım üçüncüsünü kurar: müşteri bir havuzdan N tane eşdeğer yer tutar. Ayakta konser alanında 4
bilet, 20 kişilik yoga dersinde 2 yer. Yerlerin numarası yoktur; kural "tutulanların toplamı ≤ kapasite"dir.

Sorular:

* Havuz kaynakta nasıl tanımlanır? Numaralı bölümle aynı kaynakta olabilir mi?
* Tutma nerede durur? Kural tek anahtara bakmaz (slottaki gibi), bir toplama bakar.
* Süresi geçen tutmanın adedi toplamdan nasıl düşer? Kimse silmese de yer geri gelmeli.
* Redis kapalıyken (ADR-0032'deki yedek) toplam nasıl korunur? Redis'te ve tabloda ikiye bölünen tutmalar kapasiteyi
  geçmemeli.
* Uç nokta: ADR-0034'teki taslak (`POST /events/{id}/holds`, gövdede `section` ve `quantity`) mi, ayrı bir yol mu?

## Karar Etkenleri

* Fazla satış olmamalı: 500 kişi aynı 20 yere basarsa tam 20'si tutar, 21. değil.
* Eksik satış da olmamalı: süresi geçen tutmanın yeri süre dolduğu anda geri gelmeli, bir iş beklenmeden.
* Hızlı yol Redis (ADR-0032): tutma isteği veritabanı bağlantısı tutmaz (ADR-0033).
* Redis kapalıyken satış durmaz, kural aynı kalır.
* Havuz 50.000 kişilik olabilir: her istekte bütün tutmaları gezmek yavaş.
* Genel model (ADR-0034): numaralı ve ayakta bölüm aynı kaynakta (tribün numaralı, saha ayakta).

## Değerlendirilen Seçenekler

Ayakta bölüm:

* **Bölümün kapasitesi** (bölüm ya sıralardan oluşur ya da yalnızca kapasitesi vardır)
* **Ayrı havuz listesi** (kaynakta `sections` yanında `pools`)
* **Kapasite kadar slot** (20.000 kişilik alan 20.000 slot)

Redis'te toplam:

* **Sayaç ve sıralı küme** (sayaç toplamı tutar; sıralı küme bitiş sırasıyla süresi geçenleri bulur, betik onları
  sayaçtan düşer)
* **Yalnızca sıralı küme** (her istekte bütün tutmaların adetlerini topla)
* **Tutma başına anahtar ve süre dolum bildirimi** (keyspace notification gelince sayaçtan düş)
* **Hazır jeton listesi** (havuz kadar jeton, tutma N tanesini çeker, süresi geçen geri konur)

Redis kapalıyken tablo:

* **Tutma satırları ve havuz satırının kilidi** (`pool_hold` satırları; sayım havuz satırı `FOR UPDATE` ile
  kilitlenip yapılır)
* **Koşullu sayaç** (ADR-0034'teki taslak: `UPDATE ... SET taken = taken + :n WHERE taken + :n <= capacity`)
* **Danışma kilidi** (`pg_advisory_xact_lock`)

Uç nokta:

* **Bölümün yolu** (`/api/v1/events/{id}/sections/{section}/holds`)
* **Ortak yol, gövdede tür** (taslak: `/api/v1/events/{id}/holds`, gövde slot ya da adet)

## Karar

Seçilenler: **bölümün kapasitesi**; **sayaç ve sıralı küme**; **tutma satırları ve havuz satırının kilidi**;
**bölümün yolu**.

```http
POST /api/v1/resources
{"name": "Arena", "sections": [
  {"code": "A", "rows": [{"label": "1", "slots": 20}]},
  {"code": "SAHA", "capacity": 5000}]}

POST   /api/v1/events/{id}/sections/SAHA/holds          {"quantity": 4}
201 Location: .../sections/SAHA/holds/{holdId}
{"id": "...", "eventId": "...", "section": "SAHA", "quantity": 4, "expiresAt": "..."}

DELETE /api/v1/events/{id}/sections/SAHA/holds/{holdId}  204 (tutan ya da ADMIN)
GET    /api/v1/events/{id}/sections/SAHA/availability    {"section": "SAHA", "capacity": 5000, "available": 4996}
```

* **Ayakta bölüm** yalnızca kapasite taşır, 1 ile 50.000 arası (`INV-VAL-0031`). Bölüm ya sıralardan oluşur ya
  kapasitesi vardır, ikisi birden olmaz (`INV-VAL-0033`); ikisi de yoksa `INV-VAL-0017` (metni "en az bir sıra ya da
  bir kapasite" oldu, kodun anlamı aynı: boş bölüm). Kaynağın yanıtında bölümün `capacity` ve `standing` alanları,
  kaynağın toplam `capacity`'si var.
* **Havuz** etkinlik yayınlanınca kaynaktan oluşur (`event_pool`), numaralı bölümün slotları gibi. `sold` satışta
  (step-05) artar; `sold <= capacity` kısıtı son savunma.
* **Tutma** 1 ile 10 adet (`INV-VAL-0032`; slot tutmasındaki sınırla aynı, `SlotHold.MAX_SLOTS`). Yer yetmezse 409
  `INV-BUS-0017` ("4 istendi, 2 boş"); hiçbir şey tutulmaz. Havuzu olmayan bölüm: numaralıysa 409 `INV-BUS-0016`,
  etkinlikte yoksa 400 `INV-VAL-0013`. Ayakta bölümün slot listesi istenirse 409 `INV-BUS-0018`.
* **Bırakma** slot tutmasıyla aynı: tutan ya da ADMIN; başkası için 404 `INV-BUS-0012`.
* **Boş yer** `capacity - sold - tablodaki tutmalar - Redis'teki tutmalar`. Redis'e ulaşılamazsa Redis'teki tutmalar
  sayılmaz (yanıt boş yeri fazla gösterebilir; tutma yine kuralı korur) ve uyarı loglanır.
* **Süre** `inventory.hold.ttl`, üç tutma için tek ayar (ADR-0037).

### Ayrıntılar

**Neden bölümün kapasitesi?** ADR-0034 "bölüm ya numaralı ya ayakta" dedi. Bölüm kodu fiyatın, tutmanın ve
listelerin anahtarı; ayakta alan da bir bölüm olunca fiyat (`prices[].section`) ve yol (`/sections/SAHA/...`) değişmez.
Ayrı havuz listesi aynı kodları iki yerde tutardı. Kapasite kadar slot ise 20.000 satır demek; "4 tane" istemek boş 4
slot aramaya döner ve müşteri numarasız bir yerin numarasını görür.

**Redis'te nasıl?** Bir etkinlik bölümü için üç anahtar (hash tag `{etkinlik}`, slotlardaki gibi):

```text
inventory:hold:{etkinlik}:pool:SAHA:holds    sıralı küme: üye "tutma:adet", skor = bitiş (ms)
inventory:hold:{etkinlik}:pool:SAHA:held     sayaç: şu an tutulan toplam
inventory:hold:{etkinlik}:pool:SAHA:{tutma}  hash: tutan, adet, bitiş; tutmanın süresi kadar yaşar
```

Tutma betiği tek adım (Redis betiği bölmeden çalıştırır): önce skoru "şimdi"den küçük üyeleri bulur, adetlerini
sayaçtan düşer, onları kümeden siler; sonra `sayaç + istenen ≤ sınır` ise yazar. Sınırı servis verir: `capacity - sold
- tablodaki tutmalar`. 500 istek aynı anda gelse de betik 500 kez sırayla çalışır.

* *Yalnızca sıralı küme:* toplamı her istekte bütün üyeleri gezip bulur; 5.000 tutmalı bir havuzda her istek 5.000
  üye okur. Sayaçla her istek yalnızca süresi geçenleri okur.
* *Süre dolum bildirimi:* Redis bildirimi bir kez gönderir, dinleyen yoksa kaybolur (garanti yok). Kaybolan bildirim
  yeri sonsuza dek tutar.
* *Jeton listesi:* 50.000 jeton bellekte durur; süresi geçen jetonu listeye geri koyacak bir iş gerekir, iş gecikirse
  yer gecikir.

Adet üyenin içinde (`tutma:adet`): süresi geçeni düşerken başka anahtara bakılmaz. Bırakma betiği üyeyi kümeden
silebildiyse sayacı düşer; üye zaten süresi geçip düşülmüşse sayaca dokunmaz (ikinci kez düşseydi başkasının tuttuğu
yer boş görünür, fazla satılırdı). Küme ve sayaç her yeni tutmayla tutmanın süresi kadar uzar (yalnızca uzar); son
tutmanın süresi dolunca anahtarlar kalkar.

**Neden tutma satırları, koşullu sayaç değil?** Taslaktaki `taken = taken + :n` sayacı süresi geçen tutmayı bilmez:
yer ancak bir iş sayacı düşünce geri gelir. Satırlar `held_until` taşır; sayım `held_until > now()` olanları toplar,
süre dolduğu anda yer boştur (aralık tutmasındaki kural, ADR-0037). Toplam birden çok satıra bakar; tek satırın
`check`'i onu tutamaz. Aynı anda gelen iki istek aynı boşluğu saymasın diye işlem önce havuz satırını kilitler
(`select ... for update`), sonra sayar ve yazar; ikinci istek kilidi bekler, birincinin satırını görür. Kilit ve
sayım **ayrı cümleler**: READ COMMITTED'da kilidi bekleyen cümle kilit açılınca yalnızca kilitlediği satırı yeniden
okur, alt sorgusunu cümlenin başındaki görüntüyle bırakır. İkisi tek cümledeyken IT 20 yere 23 kazanan buldu
(Doğrulama). Danışma kilidi
de olurdu, ama kilidin anahtarını (etkinlik + bölüm) bir sayıya çevirmek gerekirdi; satır kilidi zaten orada.
Süresi geçen satırları aralık tutmalarını silen zamanlanmış iş siler (`ExpiredHoldService`); doğruluk işe bağlı değil.

**Redis ve tablo birlikte.** Redis kapalıyken yazılan tutma tabloda, açılınca yazılan Redis'te. Kuralı ikisi birlikte
korur: Redis'e verilen sınır tablodaki tutmaları düşer. Tersi yok: Redis kapalıyken Redis'teki tutmalar okunamaz,
tablodaki sayım onları göremez. Kesinti sırasında, kesintiden önce Redis'e yazılmış ve süresi dolmamış
tutmalar kadar fazla tutma mümkün; ADR-0032'deki slot yedeğinde de aynı pencere var. Son savunma satış: `sold <=
capacity` (step-05 satarken artırır, kısıt fazlasını reddeder). Pencere en çok bir tutma süresi (10 dakika) kadar
sürer.

**Neden bölümün yolu?** Tutmanın anahtarı etkinlik ve bölüm: Redis anahtarı, tablodaki havuz satırı, kilit. Bırakma
da bölümü bilmeli; ortak yolda (`DELETE /events/{id}/holds/{holdId}`) servis tutmayı önce slotlarda, sonra her havuzda
arardı. Ortak gövde de iki türü birden kabul edip "ikisi birden olursa 400" kuralını sözleşmeye taşırdı (`oneOf`).
Taslak (ADR-0034) "kesin sözleşme kendi adımında" diyordu; slot tutmasının yolu değişmez. Yanıttaki `kind` alanı da
eklenmedi: tür, yoldan belli. Booking-service (step-05) türü etiket olarak taşıyınca gerekirse eklenir.

**Neden işlemsiz?** `QuantityHoldService` slot tutması gibi işlem açmaz (ADR-0033): Redis'i beklerken veritabanı
bağlantısı tutulmaz. Tablo yolu (`holdInDatabase`) kendi kısa işleminde. `SlotHoldStoreWatch` iki depoyu birlikte
izler; IT'ler Redis çağrısı sırasında açık bağlantı olmadığını denetler.

## Sonuçlar

* İyi: üç ayırma türü tamam; numaralı ve ayakta bölüm aynı kaynakta, aynı fiyat listesinde.
* İyi: süresi geçen tutmanın yeri süre dolduğu anda geri gelir; Redis'te de tabloda da iş beklenmez.
* İyi: Redis'teki betik toplamı sabit zamanda bulur (yalnızca süresi geçenleri okur).
* Kötü: Redis kesintisi sırasında, kesintiden önce Redis'te tutulmuş yerler kadar fazla tutma mümkün; satıştaki
  kısıt (step-05) son savunma.
* Kötü: boş yer sayısı Redis kapalıyken fazla görünebilir.
* Kötü: her tutma isteği önce veritabanından havuzu okur (sınır için); Redis'e gitmeden önce bir sorgu.
* Kötü: `resource_row` iki biçimli bir tablo oldu (sıra ya da kapasite); kısıtla korunuyor.

## Doğrulama

Ölçüldü (2026-12-17, PostgreSQL 18.7, Redis 8.12.2, yerel ve Testcontainers):

| Ne | Sonuç |
|---|---|
| inventory-service testleri | 192 birim + 157 IT, hepsi geçti (step-04.11: 169 + 136) |
| PIT (domain ve use case) | 218 mutasyondan 217'si öldürüldü, satır kapsamı %99 (539/542); kalan, yalnızca log yazan bir koşul |
| load-tests | yeşil; öteki build'ler bu adımda değişmedi |
| Uygulanmış göçler | değişmedi (`migrations-immutable.sh`, step-04.11'e göre) |
| oasdiff (step-04.11'e göre) | 0 kırıcı, 13 bilgi: 3 yeni uç nokta, kaynak isteğinde isteğe bağlı `capacity`, `rows` isteğe bağlı, yanıtta yeni alanlar |
| Yerel `V8`, `V9` | uygulandı (73 ms) |
| Elle: 20 kişilik SAHA, Ayşe 10, John 8, John 3 | 201, 201, 409 `INV-BUS-0017` ("3 requested, 2 free"; John'un dili İngilizce); boş yer 2 |
| Elle: 11 adet, numaralı A'dan adet, SAHA'nın slot listesi | 400 `INV-VAL-0032`, 409 `INV-BUS-0016`, 409 `INV-BUS-0018` |
| Elle: Ayşe John'un tutmasını bırakır, John bırakır | 404, 204; boş yer 10 |
| Yük testi, Redis açık (`SameQuantityHoldSimulation`) | 20 yere 500 eşzamanlı istek: tam 20 kazanan, 480 × 409, 0 hata; p95 1026 ms, en uzun 1056 ms; seyirci p95 561 ms |
| Yük testi, Redis kapalı | tam 20 kazanan, 0 hata; p95 3094 ms, en uzun 3199 ms; seyirci p95 290 ms. Eşik 3000 ms'yi aştı; `load-test.yml`'de bu koşunun eşiği 4000 / 6000 ms (bütün istekler aynı havuz satırının kilidinde sıraya girer) |

Kır ve gör:

| Bozma | Sonuç |
|---|---|
| İlk sürüm: kilit ve sayım tek cümlede (`select capacity - sold - (select sum ...) ... for update`) | `QuantityHoldFallbackIT`: 20 yere 30 istekte 23 kazanan. Düzeltme: iki cümle |
| Betikte süresi geçenleri düşen `ZREMRANGEBYSCORE` ve `DECRBY` kaldırıldı | `RedisQuantityHoldStoreIT`'te 2 test düştü: süresi geçen 10 adet sayaçta kaldı |
| Bırakmada `ZREM` koşulu kaldırıldı (her zaman `DECRBY`) | `releasingAnExpiredHoldDoesNotSubtractTwice` düştü: sayaç 7 yerine 2 |
| Yeni tabloları bilmeyen IT temizliği (`JpaEventRepositoryIT`) | `event_pool` yabancı anahtarı `delete from event`'i reddetti; temizlik listesine eklendi |

## Daha Fazla Bilgi

* Redis, Lua betikleri ve atomiklik: <https://redis.io/docs/latest/develop/programmability/eval-intro/>
* Redis, sıralı kümeler: <https://redis.io/docs/latest/develop/data-types/sorted-sets/>
* Redis, `ZRANGEBYSCORE`: <https://redis.io/docs/latest/commands/zrangebyscore/>
* Redis, keyspace bildirimleri ve teslim garantisi:
  <https://redis.io/docs/latest/develop/pubsub/keyspace-notifications/>
* Redis Cluster, hash tag'ler: <https://redis.io/docs/latest/operate/oss_and_stack/reference/cluster-spec/#hash-tags>
* PostgreSQL, satır kilitleri: <https://www.postgresql.org/docs/18/explicit-locking.html#LOCKING-ROWS>
* PostgreSQL, READ COMMITTED ve kilit bekleyen cümlenin yeniden değerlendirilmesi:
  <https://www.postgresql.org/docs/18/transaction-iso.html#XACT-READ-COMMITTED>
* PostgreSQL, danışma kilitleri: <https://www.postgresql.org/docs/18/explicit-locking.html#ADVISORY-LOCKS>
* İlgili: ADR-0032 (slot tutması, Redis ve yedek), ADR-0033 (işlemsiz tutma), ADR-0034 (genel model), ADR-0037
  (aralık tutması, süresi geçen tutma).
* **Güncelleme (2026-12-26, #79):** `SameQuantityHoldSimulation` ısınmadan sonra yarışın provasını yapar
  (`loadtest.rehearsals`, ISINMA bölümüne aynı anda 500 istek); gecelik işte Redis kapalı adımın seyirci eşiği 700 ms'den
  1000 ms'ye (runner'da 509-788 ms ölçüldü; gerekçe ADR-0033'ün notunda).
