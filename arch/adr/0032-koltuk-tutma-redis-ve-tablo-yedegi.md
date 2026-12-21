---
status: "accepted"
date: 2026-12-17
decision-makers: [proje ekibi]
---

# Slot tutma: Redis'te tek Lua betiğiyle hepsi ya da hiçbiri, Redis kapalıyken tabloda

## Bağlam ve Problem

Kullanıcı slotu seçer, ödemeye geçer. Ödeme birkaç dakika sürer; o sırada başkası aynı slotu seçmemeli. Bu
"tutma" (hold) geçicidir: kullanıcı vazgeçerse ya da tarayıcıyı kapatırsa slot kendiliğinden boşa çıkmalı. Satış
step-05'te booking-service'ten gelecek; tutma inventory-service'te (`arch/services.md`).

Popüler bir etkinlikte satış açılınca yüzlerce kişi aynı slotlara aynı anda basar (step-04.5: aynı slota 500 istek).

Sorular:

1. Bir istekte kaç slot; birkaç slottan biri alınmışsa ne olur?
2. Tutmanın kimliği ne; bırakma ve satış neyle yapılır?
3. Slot listesinde tutulan slot görünür mü?
4. Redis kapalıyken ne olur?

## Karar Etkenleri

* Aynı slot iki kişiye tutulmamalı; aynı anda gelen istekler de dahil.
* Süresi dolan tutma kimse bir şey yapmadan kalkmalı.
* Yük veritabanına binmemeli: tutma çok yazılan, kısa ömürlü bir kayıttır.
* Redis'in kapanması satışı durdurmamalı (kullanıcının seçimi).
* Çift satış hiçbir durumda olmamalı.

## Değerlendirilen Seçenekler

Kapsam:

* **Çoklu slot, hepsi ya da hiçbiri (Lua betiği)**
* **Tek slot, düz `SET NX PX`**

Kimlik:

* **Tutmanın kendi kimliği (UUID v7)**
* **Kullanıcının kimliği**

Liste:

* **Tutulan slot `HELD` görünür (tek `MGET`)**
* **Liste yalnızca kalıcı durumu gösterir**

Redis kapalıyken:

* **503, tutma yok**
* **Tutma tabloya yazılır**

## Karar

* **Bir istekte 1-10 slot, hepsi ya da hiçbiri.** Tek bir Lua betiği önce bütün slot anahtarlarına bakar; biri
  varsa hiçbirini yazmaz, hangilerinin tutulduğunu döner. Yoksa hepsini süreyle yazar.
* **Tutmanın kimliği var.** `POST /api/v1/events/{id}/holds` kimliği ve bitişi döner; bırakma
  `DELETE /api/v1/events/{id}/holds/{holdId}`. Step-05'te booking-service rezervasyonu bu kimliğe bağlayacak. Yalnızca
  tutan ve yönetici bırakır; başkasının tutması 404 (varlığı sızmaz).
* **Listede `HELD`.** Slotlar tablodan okunur, boş görünenler için Redis'e tek `MGET`. Kimin tuttuğu yazılmaz.
* **Redis kapalıyken tabloda.** Aynı kural, koşullu bir `UPDATE` ile. Süre okunurken denetlenir; temizleyen zamanlayıcı
  yok.
* **Süre 10 dakika** (`inventory.seat-hold.ttl`). Uzatma yok.

### Ayrıntılar

**Redis'te.**

```text
inventory:hold:{etkinlik}:slot:{slot}   string: tutmanın kimliği          PX = süre
inventory:hold:{etkinlik}:{tutma}         hash: holder, expiresAt, slots    aynı süre
```

Tek slot için `SET key value NX PX 600000` yeterdi: "yoksa yaz, 10 dakika sonra sil", tek komut, atomik. Dört slot
dört komut olurdu; üçüncüde takılan istek ilk ikisini geri almak zorunda kalır, o arada o ikisini isteyen haksız yere
geri çevrilirdi. Lua betiği Redis'te bölünmeden çalışır: araya başka komut girmez. Betik, `SET NX PX`'in çok anahtarlı
hâlidir.

```lua
for i = 2, #KEYS do                          -- KEYS[1] tutmanın hash'i, gerisi slotlar
  if redis.call('EXISTS', KEYS[i]) == 1 then taken[#taken + 1] = tostring(i - 1) end
end
if #taken > 0 then return table.concat(taken, ',') end
for i = 2, #KEYS do redis.call('SET', KEYS[i], ARGV[1], 'PX', ARGV[2]) end
redis.call('HSET', KEYS[1], ...); redis.call('PEXPIRE', KEYS[1], ARGV[2])
```

* **Süslü parantez bir hash tag'dir.** Redis Cluster anahtarın yuvasını yalnızca `{...}` içinden hesaplar; bir
  etkinliğin bütün anahtarları aynı yuvada olur. Çok anahtarlı betik ve `MGET` Cluster'da ancak böyle çalışır. Bugün
  tek düğüm; Cluster'a geçilirse anahtar değişmez.
* **Bırakma koşullu.** Slotun anahtarı hâlâ bu tutmanın kimliğini taşıyorsa silinir. Süresi dolup başkasınca tutulmuş
  slotu eski tutmanın sahibi bırakamaz (Redis'in kilit kalıbındaki "değeri denetle, sonra sil"). Redis 8.4+ bunu tek
  anahtar için bir komutla yapar (`DELEX key IFEQ value`); burada bir tutmanın birkaç anahtarı var, betik onları tek
  adımda bırakır.
* **Süre bitişten.** `PX` uygulamanın saatiyle hesaplanan bitişe göre; yanıttaki `expiresAt` ve tablodaki `held_until`
  aynı anı gösterir.

**Use case sırası.** Etkinlik (görünmüyorsa 404; yayında değilse ya da başladıysa 409), istek (1-10, tekrarsız: 400),
slotların tablodaki durumu (etkinlikte yoksa 400; satılmış ya da tabloda tutulmuşsa 409), sonra Redis. Tablo bir kez,
istenen slotlar için okunur.

**Redis'e ulaşılamazsa.** Adapter Redis'in exception'ını yakalar ve sonuçla söyler (`Unavailable`): projede yalnızca
platformun dört exception türü fırlatılır (ADR-0016) ve uygulama katmanı Redis'in türlerini bilmez (ADR-0029). Use case
o zaman tabloya yazar:

```sql
update event_slot set hold_id = :hold, hold_owner = :owner, held_until = :until
where event_id = :event and id in (:slots)
  and status = 'AVAILABLE' and (held_until is null or held_until <= :now)
```

Yazılan satır sayısı slot sayısından azsa biri araya girmiştir: use case 409 fırlatır, işlem geri alınır, yazılan
satırlar da. **Güncelleme (step-04.5, ADR-0033):** geri alma artık depoda: use case işlemsiz, yedek yazma kendi
işleminde. Use case işlem açıkken Redis kapalıyken her istek bağlantıyı tutarak 1 saniye bekliyor, havuzun hepsi park
ediyordu. Aynı slota aynı anda iki `UPDATE` gelirse ikincisi satır kilidinde bekler; ilki bitince PostgreSQL
satırın yeni hâline bakar (READ COMMITTED), koşul tutmaz, yazmaz.

Liste Redis'e ulaşamazsa tutmaları göstermeden döner (uyarı logu); tutulmuş bir slotu seçen tutarken 409 alır.
Bırakma Redis'e ulaşamaz ve tutma tabloda da yoksa 500 (`INV-SYS-0001`): tutma Redis'te olabilir, "bırakıldı" demek
yalan olurdu. Platformda 503 yok (dört tür, ADR-0016); 500 ve kod.

**İki yerin bedeli.** Redis'teki tutmayı tablo görmez. Ağ bölünmesinde bir kopya Redis'e ulaşır, öbürü ulaşamazsa
aynı slot iki yerde tutulabilir. Redis yeniden başlarsa (kalıcılık yok, ADR-0029) içindeki tutmalar kaybolur.
**Çift satış yine olmaz:** satış (step-05) slot satırını kilitleyip `AVAILABLE`'dan `SOLD`'a geçirir; ikinci satış
satırı `SOLD` bulur. Tutma bir kilit değil, bir "kira"dır (lease): süresi dolabilir, kaybolabilir; son söz tablonundur.
Kleppmann'ın dağıtık kilit yazısındaki "fencing" burada satır kilidi ve durum geçişidir.

**Bekleme.** Redis kapalıyken her istek bağlantı denemesini bekler (komut süresi 1 saniye, ADR-0029). Devre kesici
(circuit breaker) bunu kısaltırdı; step-07'de (Resilience4j). Bu bekleme sırasında veritabanı bağlantısı tutulmaz (ADR-0033).

**Neden tabloda `HELD` durumu yok?** `status` kalıcı durumdur (`AVAILABLE`, `SOLD`). `HELD` okunurken hesaplanır:
`held_until > now`. Yazılsaydı süresi dolan tutmayı birinin silmesi gerekirdi (zamanlayıcı). Kısıt `status`'e `HELD`
yazılmasını reddeder; tutma sütunları üçü birlikte dolu ya da boş.

**Sözleşme.** İki uç nokta eklendi (kırıcı değil). Ama slot yanıtındaki `status` enum'una `HELD` eklemek oasdiff'e
göre kırıcıdır (`response-property-enum-value-added`): eski sözleşmeyle yazılmış bir istemci bu değeri beklemez,
`switch`'i patlayabilir. Henüz istemci yok; PR açılsaydı `breaking-change` etiketi gerekirdi (ADR-0020). Değer kümesi
büyüyecekse enum `x-extensible-enum` ile işaretlenir ve istemci bilinmeyen değere hazırlıklı yazılır ("tolerant
reader").

**Hata kodları.** `INV-BUS-0009` (etkinlik yayında değil), `INV-BUS-0010` (başladı), `INV-BUS-0011` (slot tutulmuş ya
da satılmış; hangileri), `INV-BUS-0012` (tutma yok), `INV-VAL-0021` (1-10), `INV-VAL-0022` (tekrar), `INV-VAL-0023`
(etkinlikte böyle slot yok), `INV-SYS-0001` (tutmalara ulaşılamıyor).

### Ne nerede?

| Yer | Ne |
|---|---|
| inventory-service `domain/` | `HoldId`, `SlotHold` (1-10, tekrarsız, kim bırakır), `Event.requireHoldable`, `SlotStatus.HELD` |
| `application/` | `SlotHoldCommands`, `SlotHoldService` (sıra, tabloya düşme); `SlotHoldStore` portu; liste `HELD` |
| `adapter/out/redis/` | `RedisSlotHoldStore`: iki Lua betiği, `HGETALL`, `MGET` |
| `adapter/out/persistence/` | Koşullu `UPDATE`, süreye göre `HELD` |
| `adapter/in/web/` | `SlotHoldController` |
| `db/migration/V4__seat_hold.sql` | `hold_id`, `hold_owner`, `held_until`, kısıt, kısmi indeks |
| build-logic `reservation.redis` | Spring Data Redis `integrationTest`'te de: Redis adapter testleri (dört serviste) |

Platformda değişiklik yok: Redis bağlantısı step-04.1'den. Booking, payment ve notification'da tutma yok; onlar step-05'te
inventory-service'i HTTP ile çağıracak.

### Sonuçlar

* İyi: aynı slota 50 istek, biri tutar (Redis'te ve tabloda ayrı ayrı test edildi).
* İyi: tutma veritabanına yazılmaz; okuma bir sorgu (istenen slotlar).
* İyi: süresi dolan tutma kendiliğinden kalkar; temizlik işi yok.
* İyi: Redis kapalıyken satış sürer.
* Kötü: iki yol, iki kod; ikisi de test edilmeli (aynı uçtan uca test iki kez koşar).
* Kötü: ağ bölünmesinde aynı slot iki yerde tutulabilir; biri satışta 409 alır.
* Kötü: Redis kapalıyken her istek bağlantı süresini bekler (devre kesici yok).
* Kötü: uzatma yok; ödeme 10 dakikayı aşarsa slot kaybedilebilir.
* Kötü: yanıttaki enum'a `HELD` eklemek eski sözleşmeye göre kırıcı (oasdiff); istemci olsaydı duyurulmalıydı.

### Doğrulama

* Domain: `SlotHoldTest` (6: kurallar, kimliğin yazılışı, bitiş milisaniyede), `EventTest$Holding` (3).
* Use case: `SlotHoldServiceTest` (18): hepsi ya da hiçbiri, satılmış (Redis ne derse desin SOLD listelenir), başka
  etkinliğin slotu, taslak, iptal, başlamış, süre dolumu, bırakma (tutan, başkası, yönetici, bilinmeyen, süresi dolmuş); Redis kapalıyken tabloda aynı
  kurallar, Redis dönünce tablodaki tutma geçerli, bırakılamayan tutma 500, liste Redis'siz.
* Redis: `RedisSlotHoldStoreIT`: anahtarlar ve süreleri, ortadaki slot tutulmuşsa hiçbiri yazılmaz, bulma ve bırakma,
  eski tutma yenisini silmez, `MGET`, tüm anahtarlar aynı Cluster yuvasında, 50 istek bir kazanan, ulaşılamayan Redis.
* Tablo: `JpaSlotHoldIT`: tek koşullu `UPDATE`, süre dolumu, satılmış slot, bulma ve bırakma, iki işlem aynı slota
  (ikincisinin kilit beklediği `pg_stat_activity`'den görülür).
* Uçtan uca: `SlotHoldApiIT` ve `SlotHoldFallbackIT` aynı akış: tut, listede `HELD`, başkası 409, başkası bırakamaz,
  bırak; 11 slot 400; 20 HTTP isteği bir kazanan. Biri tutmanın Redis'te, öbürü tabloda olduğunu denetler.
* `EventQueryCountIT`: tutma 3 SQL (etkinlik, fiyatlar, slotlar), bırakma 2.

## Seçeneklerin Artı ve Eksileri

### Çoklu, hepsi ya da hiçbiri (seçilen)

* İyi: gerçek kullanım (yan yana 4 slot) tek istek; yarım tutma yok.
* Kötü: Lua betiği; Cluster'da hash tag şart.

### Tek slot, `SET NX PX`

* İyi: en basit, tek komut.
* Kötü: 4 slot 4 istek; yarıda kalanı istemci geri almalı, o arada başkası haksız yere geri çevrilir.

### Tutmanın kimliği (seçilen)

* İyi: bir kullanıcının iki tutması ayrı; booking-service rezervasyonu tutmaya bağlar.
* Kötü: istemci kimliği saklamalı.

### Kullanıcının kimliği

* İyi: saklanacak bir şey yok.
* Kötü: iki sekme ayırt edilmez; birini bırakmak öbürünü de bırakır.

### `HELD` görünür (seçilen)

* İyi: kullanıcı tutulmuş slotu seçmeye çalışmaz.
* Kötü: liste Redis'e bir gidiş daha.

### Yalnızca kalıcı durum

* İyi: liste Redis'e bağlı değil.
* Kötü: kullanıcı seçer, tutarken 409 alır.

### 503, tutma yok

* İyi: tek yol, çift tutma riski yok.
* Kötü: Redis kapanınca satış durur.

### Tabloya yaz (seçilen)

* İyi: Redis kapalıyken satış sürer; aynı kural.
* Kötü: iki yol; ağ bölünmesinde çift tutma (satışta yakalanır); Redis kapalıyken her istek bekler.

## Daha Fazla Bilgi

* Redis `SET` (`NX`, `PX`): <https://redis.io/docs/latest/commands/set/>
* Redis Lua betikleri, atomik çalışma: <https://redis.io/docs/latest/develop/programmability/eval-intro/>
* Redis Cluster, hash tag: <https://redis.io/docs/latest/operate/oss_and_stack/reference/cluster-spec/#hash-tags>
* Redis, dağıtık kilit kalıbı (değeri denetle, sonra sil): <https://redis.io/docs/latest/develop/clients/patterns/distributed-locks/>
* Martin Kleppmann, How to do distributed locking (fencing):
  <https://martin.kleppmann.com/2016/02/08/how-to-do-distributed-locking.html>
* PostgreSQL, READ COMMITTED ve eşzamanlı `UPDATE`:
  <https://www.postgresql.org/docs/current/transaction-iso.html#XACT-READ-COMMITTED>
* Resilience4j, devre kesici: <https://resilience4j.readme.io/docs/circuitbreaker>
* oasdiff, kırıcı değişiklikler: <https://github.com/oasdiff/oasdiff>
* ADR-0016 (dört exception türü), ADR-0028 (satır kilidi), ADR-0029 (Redis ACL, kalıcılık yok), ADR-0031 (slot modeli)

**Güncelleme (step-04.6, [ADR-0034](0034-genel-rezervasyon-modeli.md)):** tutma üç türden biri olur; bu ADR'deki
slot tutma **birim** türüdür ve değişmez. Yanıta `kind` (`SLOT`) eklenecek. Aralık tutması (step-04.8) Redis
kullanmaz, veritabanı kısıtıyla korunur; adet tutması (step-04.9) Redis Lua ve tablo yedeğiyle.

**Güncelleme (step-04.9, [ADR-0037](0037-dogrudan-aralik-tutmasi.md)):** süre ayarı `inventory.seat-hold.ttl` →
`inventory.hold.ttl`; slot ve aralık tutması aynı süreyi kullanır. Aralık tutması Redis'e gitmez, doluluk tablosunda.

**Güncelleme (2026-12-21, [ADR-0069](0069-dayaniklilik-yeniden-deneme-devre-kesici.md)):** step-07 devre kesiciyi servisler
arası HTTP çağrılarına getirdi (Resilience4j çekirdeği platformda); Redis'in "kapalıyken 1 saniye beklememek" devre kesicisi
ayrı alt adım step-07.1 (#61), aynı çekirdekle.

**Güncelleme (2026-12-21, [ADR-0070](0070-redis-devre-kesici.md)):** step-07.1 bu beklemeyi kaldırdı: platformun
`StringRedisTemplate`'i her komutu devreden geçirir; Redis'in yokluğu bilinirken (son 10 komutun yarısı ulaşılamama ya da
komut süresi) `hold`/`find` komut denenmeden `RedisConnectionFailureException` alır ve bu ADR'nin `Unavailable` yolu
1 s beklemeden tabloya düşer. Adapter kodu değişmedi.
