---
status: "accepted"
date: 2026-12-18
decision-makers: [proje ekibi]
---

# Satış onayı: tutmanın kimliğiyle, tekrarlanabilir, yalnızca servis; üç türde tek tablo

## Bağlam ve Problem

inventory-service üç türde tutma yapar (ADR-0034): slot (ADR-0032), havuzdan adet (ADR-0040), kaynağın zaman aralığı
(ADR-0037). Tutma birkaç dakikalıktır, süresi dolunca kalkar. Satış henüz yoktu: hiçbir yol tutmayı kalıcı yapmıyordu,
`event_slot.status = 'SOLD'` ve `event_pool.sold` yalnızca testlerde elle yazılıyordu.

step-05.4'te booking-service rezervasyonu tutmadan kuracak, step-05.5'te ödeme alınacak. Ödemeden sonra booking
inventory'ye "bu tutmayı sat" diyecek. Servisler arası çağrının altyapısı step-05.1'de geldi (ADR-0041): booking kendi
token'ıyla (`SERVICE` rolü) çağırır.

Sorular:

1. Uç nokta nasıl görünür: türden bağımsız tek adres mi, her türün tutmasının altında mı?
2. Aynı onay iki kez gelirse (ağ tekrarı, zaman aşımı sonrası yeniden deneme, ileride step-07'nin retry'ı) ne olur?
   İkinci satış olmamalı; booking ikinci yanıttan da işin bittiğini anlamalı.
3. Servis kimin adına satıyor? Booking'deki bir hata başkasının tutmasını satabilir mi?
4. Satış nereye ve nasıl yazılır? Slotun tutması çoğu zaman Redis'te, havuzun da öyle; aralığınki tabloda.
5. Fiyat ne zaman sabitlenir?

## Karar Etkenleri

* Aynı yer iki kişiye satılmamalı; aynı tutma iki kez satılmamalı, aynı anda gelen onaylarda da.
* Tekrarlanan onay hata vermemeli: çağıran "zaten satılmış" ile "satıldı"yı ayırmak zorunda kalmamalı.
* Redis kapalıyken de satış olmalı (tutma yedeği tabloda, ADR-0032); Redis ile tablo birbirini görmediği anda
  (ağ bölünmesi) iki yere tutulmuş yer çift satılmamalı.
* booking-service türü bir etiket olarak taşır (ADR-0034); ama tutmanın adresini zaten bilir (tutmayı o açar).
* Müşteri uç noktalarının kuralları (sahiplik, var olmayanla başkasınınkinin aynı yanıtı, ADR-0014) burada da geçerli.
* Öğretici proje: yeni kavram sayısı az olsun.

## Değerlendirilen Seçenekler

Uç nokta:

* **Her türün tutmasının altında bir komut: `POST .../holds/{holdId}/confirm`**
* **Türden bağımsız tek adres: `POST /api/v1/holds/{holdId}/confirm`**
* **Durum alanını değiştirmek: `PATCH .../holds/{holdId}` `{"status": "SOLD"}`**

Tekrarlanan onay:

* **Doğal anahtar: tutmanın kimliği satışın birincil anahtarı; tekrar aynı satışı döner**
* **`Idempotency-Key` başlığı** (IETF taslağı; step-05.5'te ödeme için)
* **İkinci onay 409**

Kimin adına:

* **Gövdede `holderId`; inventory tutanla karşılaştırır**
* **Servise güvenmek: tutma kimliği yeter**
* **Kullanıcının token'ını da iletmek** (token relay, ADR-0041'de reddedildi)

Satışın kaydı:

* **Ortak `sale` tablosu + türün kendi izi** (slot `SOLD`, havuzda `sold`, aralıkta süresiz satır)
* **Yalnızca türün izi** (satış satırı yok)
* **Ayrı bir satış servisi / booking'de**

## Karar

Seçilenler: **tutmanın altında komut**, **doğal anahtar**, **gövdede `holderId`**, **ortak `sale` tablosu + türün izi**.
Fiyat onay anında sabitlenir ve satışla saklanır.

```text
POST /api/v1/events/{eventId}/holds/{holdId}/confirm                     slot
POST /api/v1/events/{eventId}/sections/{section}/holds/{holdId}/confirm  adet
POST /api/v1/resources/{resourceId}/holds/{holdId}/confirm               aralık

Authorization: Bearer <booking-service token'ı>     (SERVICE rolü; kullanıcı token'ı 403)
{"holderId": "<müşterinin sub'ı>"}

200  {"holdId": ..., "price": {"amount": 1500.00, "currency": "TRY"}, "soldBy": "booking-service", "soldAt": ..., ...}
```

Yanıt türe göre üç kayıt: slot `slotIds`, adet `section` ve `quantity`, aralık `from` ve `to` taşır. İlk onay da
tekrarı da 200 ve aynı gövde.

### Sıra (üç türde aynı)

1. **Satış var mı?** (`sale`, tutmanın kimliğiyle.) Varsa ve bu yerin, bu müşterinin satışıysa onu dön; değilse 404.
   Tutmanın süresi dolmuş olsa da tekrar aynı yanıtı alır.
2. Etkinlik ya da kaynak (404).
3. Tutma: Redis'te, yoksa tabloda. İkisinde de yoksa satışa **bir kez daha** bakılır: aynı tutmanın başka bir onayı
   1. adımdan sonra satıp tutmayı kaldırmış olabilir; satış varsa 1. adımdaki gibi döner, yoksa 404 `INV-BUS-0012`.
   Redis'e ulaşılamıyor, tabloda tutma da satış da yoksa 500 `INV-SYS-0001` (bırakmadaki gibi: tutma Redis'te olabilir,
   "yok" demek yalan olur).
4. Tutan `holderId` değilse 404 `INV-BUS-0012`: başkasının tutmasının varlığı sızmaz.
5. Etkinlik yayında değilse (iptal edildiyse) 409 `INV-BUS-0019`. Başlamış olması engel değil: tutma başlamadan alındı.
6. Fiyat: slotta her slotun bölüm fiyatının toplamı, adette bölüm fiyatı × adet, aralıkta tutmanın fiyatı.
7. **Tabloya tek işlemde yazılır** (aşağıda), sonra Redis'teki tutma bırakılır. Redis'e ulaşılamazsa tutma orada
   süresi dolunca kalkar; o arada yer satıldığı için yeniden tutulamaz (slot tutması önce tabloya bakar), havuzda boş
   yer bir an olduğundan az görünür, fazla değil.
8. Satış tablodan yeniden okunup dönülür: ilk yanıt ile tekrarın yanıtı aynı kaynaktan gelir.

### Tabloda

```sql
create table sale (
    hold_id uuid primary key,   -- tutmanın kimliği: bir tutma en çok bir kez satılır
    kind varchar(16),           -- SLOT, QUANTITY, RANGE
    holder_id uuid, event_id uuid, section varchar(16), quantity smallint, resource_id uuid,
    price_amount numeric(12, 2), price_currency varchar(3),
    sold_by varchar(255),       -- onayı yapan servis (azp)
    sold_at timestamptz);
```

| Tür | İşlem |
|---|---|
| Slot | `insert into sale ... on conflict (hold_id) do nothing`; sonra `update event_slot set status = 'SOLD', sale_id = :hold, hold_* = null where ... status = 'AVAILABLE' and (hold_id = :hold or held_until is null or held_until <= :now)`. Yazılan satır slot sayısından azsa işlem geri alınır: 409 `INV-BUS-0011` |
| Adet | Satış satırı; havuzun satırı `for update`, öbür geçerli tablo tutmaları ayrı cümleyle sayılır (ADR-0040'taki ders); `capacity - sold - öbürleri >= adet` ise `sold + adet` ve bu tutmanın tablo satırı silinir. Değilse geri alınır: 409 `INV-BUS-0020` |
| Aralık | `update resource_occupancy set expires_at = null where hold_id = :hold and expires_at > :now`; satır yazıldıysa satış satırı. Süresiz satır kalıcıdır: süresi geçenleri silen cümleler (`expires_at <= now`) onu seçmez, programda `SOLD` görünür |

* **Aynı tutmanın iki onayı aynı anda:** slotta ve adette ikincisi birincil anahtarın kilidinde bekler; birincisi
  onaylanınca `on conflict do nothing` hiçbir şey yazmaz, use case var olan satışı okur. Aralıkta ikincisi satırın
  kilidinde bekler, kilitten sonra satırın süresi artık yoktur, yazmaz; satış satırını bulur.
* **Ağ bölünmesi:** Redis ile tablo birbirini görmediği anda bir slot iki yerde tutulmuş olabilir (ADR-0032'nin
  bilinen sınırı). Satış satırı `AVAILABLE` ve tabloda başkasının geçerli tutması yoksa yazar; ilk satış kazanır,
  ikincisi 409 alır. Havuzda iki yere tutulmuş yerler `sold <= capacity` kısıtını ve satıştaki sayımı aşamaz.
* **Satılmış satırın izi:** `event_slot.sale_id` satışa yabancı anahtar; `sale_id is null or status = 'SOLD'`.
  `resource_occupancy`'deki "etkinlik ya da tutma" kısıtı tutma satırında `expires_at`'i artık zorunlu tutmaz.

### Neden

* **Komut ve adres:** REST kuralları komut uç noktalarını zaten kabul etti (`/publish`, `/cancel`, ADR-0011). Tutmanın
  adresi türü ve yeri (etkinlik, bölüm, kaynak) taşır; booking onu tutmayı açarken aldı (`Location`). Türden bağımsız
  tek adresin arkasında, kimliği üç depoda (Redis'te etkinlik ve bölüm anahtarlı) aramak gerekirdi.
* **Doğal anahtar:** satışın zaten tekil bir kimliği var, tutmanın kimliği. Ayrı bir `Idempotency-Key` aynı işi ikinci
  bir anahtarla, ayrı bir depo ve saklama süresiyle yapardı. Anahtarın asıl gerektiği yer kimliği olmayan bir yaratma
  isteği: ödeme (step-05.5). İkinci onaya 409 vermek booking'i "satıldı mı, satılmadı mı" diye ikinci bir okumaya
  zorlardı; zaman aşımından sonraki tekrar en sık durumdur.
* **`holderId`:** servis kimliği (`SERVICE`) uç noktaya girişi denetler, hangi müşteri için satıldığını değil. Booking
  müşterinin kimliğini bilir (rezervasyonun sahibi); inventory tutanla karşılaştırınca booking'in bir hatası
  (yanlış tutma kimliği) başkasının tutmasını satamaz. Ek maliyeti gövdede bir alan.
* **Ortak tablo:** türün izi tek başına satışı söyler ama kimin, kaça, hangi servisin sattığını söylemez; havuzda iz yalnızca
  bir sayaç. Tekrarlanan onay da bir satış kaydına bakmak zorunda. Üç tür için tek tablo, `kind` ve türe göre dolu alanlar
  (`sale_kind_target` kısıtı).
* **Fiyat onay anında:** slot ve adet tutması fiyat taşımaz (bölüm fiyatı etkinlikte); aralık tutması taşır (müşteri
  onu gördü). Satış fiyatı saklamazsa etkinliğin fiyatı sonra değişince satılanın fiyatı da değişmiş görünürdü.

## Sonuçlar

* İyi: üç türde aynı akış ve aynı sözleşme biçimi; booking yalnızca adresi bilir.
* İyi: tekrarlanan onay güvenli; booking'in yeniden denemesi (step-07) ek kod istemez.
* İyi: Redis kapalıyken tablodaki tutma satılır; Redis'teki tutma için 500, yalan bir yanıt yok.
* Kötü: Redis'teki tutma satıştan sonra bırakılamazsa süresi dolana kadar (en çok 10 dakika) havuzda boş yer az görünür.
* Kötü: satışın iptali (iade) yok; etkinlik iptal edilince satılmış yerler `SOLD` kalır. Telafi saga'ların konusu
  (step-09–11).
* Kötü: `sale` tablosunda türe göre boş kalan alanlar var; türün kaydı tek bir kısıtla korunur.

## Doğrulama

Ölçüldü (2026-12-18, Spring Boot 4.2.0, PostgreSQL ve Redis Testcontainers, Keycloak 26.8.2):

| Ne | Sonuç |
|---|---|
| inventory-service testleri | 228 birim + 179 IT (step-05.1: 194 + 165), hepsi geçti |
| Onay testleri, birim | slot 11, adet 11, aralık 4, `SaleTest` 7 |
| Onay testleri, IT | üç türün API testi (Redis açık ve kapalı), eşzamanlı 10 onaydan tek satış satırı, tablo düzeyinde slot satışı |
| platform-starter testleri | 154 birim + 73 IT, hepsi geçti; `OpenApiDocumentationIT` `AuthenticatedService`'i de denetler |
| PIT (inventory, domain ve use case) | 251 mutasyondan 250'si öldürüldü, satır kapsamı %99 (652/658); platform 53'ten 51 |
| Uygulanmış göçler | değişmedi; yalnızca `V10__sale.sql` eklendi |
| OpenAPI sözleşmesi (inventory) | yalnızca ekleme (335 satır, silinen yok): üç `confirm` uç noktası, `ConfirmHoldRequest`, üç satış yanıtı, programda `SOLD` |

Geliştirme sırasında bulunanlar:

| Sorun | Düzeltme |
|---|---|
| Aynı tutmanın iki onayı aynı anda: ikincisi satışı henüz göremedi, tutmayı aradığında birincisi onu satıp kaldırmıştı. Redis açıkken 404, kapalıyken 500 | tutma bulunmazsa satışa bir kez daha bakılır (Sıra, 3. adım) |
| Redis kapalıyken satılmış tutmayı bırakmak 404 yerine 500 verdi | bırakmada da 500 yalnızca tutma tabloda yoksa ve satış da yoksa |
| Belgede zorunlu `service` sorgu parametresi: springdoc `AuthenticatedService`'i (ADR-0041) tanımıyordu | platform onu `AuthenticatedUser` gibi gizler |
| Tutanın denetimi kaldırılınca birim testi yine geçti: satış yazılıyor, yanıt yine 404 | testler hata kodunun yanında satışın yazılmadığını da denetler |

Kır ve gör:

| Bozma | Sonuç |
|---|---|
| Adet ve aralık onayında tutanın denetimi kaldırıldı | `onlyTheHoldersHoldIsSold`, `onlyTheHoldersLiveRangeHoldIsSoldUnderItsResource` düştü: başkasının satışı yazıldı |
| Tutma bulunmayınca satışa yeniden bakılmadı | `QuantityHoldFallbackIT.concurrentConfirmationsSellOnce` düştü: 200 yerine 404 |
| `on conflict (hold_id) do nothing` kaldırıldı | `QuantityHoldApiIT.concurrentConfirmationsSellOnce` düştü: 200 yerine 500 (birincil anahtar ihlali) |
| `AuthenticatedService` gizlemesi kaldırıldı | `OpenApiDocumentationIT` düştü: `service` zorunlu sorgu parametresi |

## Seçeneklerin Artı ve Eksileri

### Tutmanın altında komut

* İyi, çünkü tutmanın adresi zaten var (`DELETE` ile bırakma); onay aynı kaynağın komutu.
* İyi, çünkü depoyu adres seçer; tür başına bir controller ve servis yöntemi.
* Kötü, çünkü booking üç adres biçimi bilir (tutmayı açarken zaten biliyor).

### Türden bağımsız tek adres

* İyi, çünkü booking türü hiç bilmez.
* Kötü, çünkü Redis'teki anahtarlar etkinlik (ve bölüm) taşır: kimlikten türü ve yeri bulmak için ek bir dizin ya da
  üç yerde arama gerekirdi.

### Durum alanını değiştirmek (`PATCH`)

* Kötü, çünkü ADR-0011 iş anlamı olan durum değişikliklerini komutla yapar; `PATCH` gövdesinden hangi işin istendiğini
  çıkarmak gerekirdi.

### Doğal anahtar

[RFC 9110, idempotent yöntemler](https://www.rfc-editor.org/rfc/rfc9110#section-9.2.2);
[PostgreSQL, `INSERT ... ON CONFLICT`](https://www.postgresql.org/docs/current/sql-insert.html#SQL-ON-CONFLICT);
[Idempotent consumer](https://microservices.io/patterns/communication-style/idempotent-consumer.html).

* İyi, çünkü anahtar işin kendisinden gelir; ayrı depo, saklama süresi, temizlik yok.
* İyi, çünkü aynı anda gelen onaylar veritabanının birincil anahtarında sıraya girer.
* Kötü, çünkü aynı tutmanın farklı gövdeyle tekrarını (başka `holderId`) ayırt etmek kuralın işi: o 404 alır.

### `Idempotency-Key` başlığı

[IETF, The Idempotency-Key HTTP Header Field](https://datatracker.ietf.org/doc/draft-ietf-httpapi-idempotency-key-header/);
[Stripe, idempotent requests](https://docs.stripe.com/api/idempotent_requests).

* İyi, çünkü genel bir çözüm; yanıtın kendisi saklanır.
* Kötü, çünkü burada anahtar zaten var; ikinci bir anahtar ve onun deposu gereksiz. Ödemede (step-05.5) seçilecek.

### İkinci onay 409

* İyi, çünkü basit.
* Kötü, çünkü zaman aşımından sonra yeniden deneyen booking işin bittiğini öğrenmek için ayrıca okumak zorunda kalır.

### Gövdede `holderId`

* İyi, çünkü servisin hatası başkasının tutmasını satamaz; derinlemesine savunma.
* Kötü, çünkü booking müşterinin kimliğini taşımak zorunda (zaten taşıyor).

### Servise güvenmek

* İyi, çünkü gövde yok.
* Kötü, çünkü `SERVICE` rolü her servise her tutmayı satma yetkisi verir.

### Ortak `sale` tablosu + türün izi

* İyi, çünkü kim, kaça, hangi servis tek yerde; tekrarlanan onay tek bir okuma.
* Kötü, çünkü türe göre boş alanlar.

### Yalnızca türün izi

* Kötü, çünkü havuzda iz bir sayaç: hangi tutmanın satıldığı, tekrarı bilinemez.

### Satış booking'de

* Kötü, çünkü "aynı yer iki kişiye satılmaz" envanterin kuralı (ADR-0034); booking'de olsa iki servis arasında
  dağıtık işlem gerekirdi.

## Daha Fazla Bilgi

* İlgili: ADR-0011 (komut uç noktaları), ADR-0014 (yok ile başkasının aynı yanıtı), ADR-0032 (slot tutma, Redis ve
  tablo yedeği), ADR-0034 (üç ayırma türü, satış step-05'te), ADR-0037 (aralık tutması), ADR-0040 (havuz, kilit ve
  sayım ayrı cümlede), ADR-0041 (servis token'ı, `SERVICE`).
* Sonraki: booking-service bu uç noktaları HTTP Interface ile çağırır (step-05.4); ödeme ve `Idempotency-Key`
  (step-05.5); satışın iptali ve telafi (step-09–11).
* **Güncelleme (2026-12-21, [ADR-0069](0069-dayaniklilik-yeniden-deneme-devre-kesici.md)):** soru 2'nin öngördüğü yeniden
  deneme geldi: platform ulaşılamayan ya da 503 dönen onayı iki kez daha dener; tekrarlanan onayın güvenliği bu ADR'den,
  ek kod istemedi. Servisler arası her uç noktanın idempotent olması artık yazılı kural.
* **Güncelleme (2026-12-22, [ADR-0074](0074-saga-koreografi.md)):** satış onayını artık inventory kendisi çağırır: ödeme olayı (`payment.events`,
  `CAPTURED`) gelince `BookingSaleService` müşteri adına onaylar, satıcı yine `booking-service`. Ayırmayı rezervasyonun
  olayından öğrenir (`booking_allocation`). HTTP onayı kalır; booking'in süre aşımı işi (emniyet ağı) onu çağırır.
  Onayın tekrarlanabilirliği tekrarlanan ödeme olayını da karşılar: aynı satış döner, `SOLD` yeniden yayınlanır.
