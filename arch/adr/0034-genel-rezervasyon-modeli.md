---
status: "accepted"
date: 2026-12-17
decision-makers: [proje ekibi]
---

# Genel rezervasyon modeli: üç ayırma türü (koltuk, adet, zaman aralığı) tek envanter servisinde

## Bağlam ve Problem

Proje bir bilet sistemi olarak başladı: etkinlik, salon, koltuk, koltuk tutma (ADR-0031, ADR-0032). step-04.5'ten sonra
iki soru geldi:

1. "Salondaki filmlerin programları ne olacak?" Bir salonda aynı akşam birden çok seans var ve bunlar çakışmamalı.
   Etkinliğin bitiş saati yok, salonun takvimi yok.
2. Bu model yalnızca sinema ve konser için. Otel odası, toplantı odası, 20 kişilik yoga dersi, ayakta konser alanı da
   rezervasyondur ama koltuk numarasıyla satılmazlar.

step-05'te booking-service yazılmadan önce karar verilmeli: booking-service neyi rezerve eder, ve "aynı şey iki kişiye
verilmez" kuralı her türde nasıl korunur?

Rezervasyon sistemlerinde üç ayrı çakışma kuralı vardır:

| Tür | Müşteri ne alır? | Çakışma kuralı | Örnek |
|---|---|---|---|
| **Birim** | Adı olan belirli bir birim | Bir birime bir etkin ayırma | Konser koltuğu A-3-12, sinema koltuğu |
| **Adet** | Bir havuzdan N tane | Ayrılanların toplamı ≤ kapasite | Yoga dersinde 2 yer, ayakta alanda 4 bilet |
| **Zaman aralığı** | Bir kaynağı `[başlangıç, bitiş)` için | Aynı kaynakta aralıklar kesişmez | Otel odası 12-15 Mart, toplantı odası 14:00-15:30 |

Film programı üçüncünün özel hâlidir: seans salonu `[başlangıç, bitiş)` aralığı için kullanır, salonda iki seansın
aralığı kesişmez. Seansın içinde ise koltuklar birim türüyle satılır.

## Karar Etkenleri

* Her türde aynı şey iki kişiye verilmemeli, aynı anda gelen isteklerde de (ADR-0028, ADR-0032).
* Var olan koltuk tutma (Redis Lua, tablo yedeği, yük testi) bozulmamalı, kaybolmamalı.
* booking-service, ödeme ve saga türü bilmemeli; türe göre değişen tek şey envanter olmalı.
* Bir sınavın (yük testi, entegrasyon testi) her türün kuralını ayrı ayrı göstermesi mümkün olmalı.
* Öğretici bir proje: servis sayısı ve kavram sayısı gereğinden çok olmamalı.

## Değerlendirilen Seçenekler

Model:

* **Üç ayırma türü, tek envanter servisinde**
* **Tür başına ayrı servis** (koltuk, kontenjan, takvim)
* **Her şeyi zaman aralığına indirmek**
* **Yalnızca koltuk (bugünkü model), diğerleri yok**

Zaman aralığının veritabanındaki koruması:

* **`EXCLUDE USING gist` (`tstzrange`, `&&`), koşullu**
* **PostgreSQL 18 `UNIQUE (..., WITHOUT OVERLAPS)`**
* **Aralığı dilimlere bölüp birim gibi tutmak** (gece, 15 dakika)
* **Uygulamada denetim** (`SELECT` sonra `INSERT`)

Adlar:

* **Genel adlar, ayrı bir adımda** (`reservation`, `inventory-service`, `PROVIDER`)
* **Adlar kalır, yalnızca model genişler**

## Karar

Seçilen: **üç ayırma türü, tek envanter servisinde**. event-service envanter servisi olur
(**inventory-service**, step-04.7). Etkinlik ve salon kalır ama genelleşir; booking-service türden bağımsız bir
rezervasyonu yönetir.

### Kavramlar

```text
Kaynak (Resource)                Etkinlik (Event)                     Tutma (Hold)          Rezervasyon (Booking)
  sahibi: sağlayıcı                kaynakta [başlangıç, bitiş)          kimlik, süre          booking-service'te
  ad, saat dilimi                  bölüm başına fiyat                   tür ve ayırmalar ───► tek tutmadan oluşur
  düzen (isteğe bağlı):            yayınlanınca: koltuk satırları,      (hepsi ya da hiçbiri)  ödeme, saga, bildirim
    numaralı bölüm (sıra, koltuk)    adet sayaçları
    ayakta bölüm (kapasite)
  doğrudan kiralanır mı, ücret
```

* **Kaynak (Resource):** rezerve edilen fiziksel ya da mantıksal şey: salon, stüdyo, otel odası, toplantı odası.
  Bugünkü `Venue` budur. Düzeni varsa bölümleri **numaralı** (sıralar ve koltuklar, bugünkü model) ya da **ayakta**
  (yalnızca kapasite) olur. Bir salonda ikisi birlikte olabilir: tribün numaralı, saha ayakta.
* **Etkinlik (Event):** kaynağın bir zaman aralığını kullanan, bilet satan sunum: konser, film seansı, yoga dersi.
  Bitiş zamanı eklenir. Numaralı bölümde koltuk satar (birim), ayakta bölümde adet satar (adet).
* **Doğrudan aralık:** etkinliği olmayan kaynak, müşteriye doğrudan zaman aralığıyla kiralanır: otel odası,
  toplantı odası. Kaynak bunu açıkça izin verir ve ücretini taşır.
* **Tutma (Hold):** bugünkü gibi kısa süreli ve hepsi ya da hiçbiri. Türü ve ayırmaları vardır:
  * birim: etkinlik + koltuklar (bugün var);
  * adet: etkinlik + ayakta bölüm + sayı;
  * aralık: kaynak + `[başlangıç, bitiş)`.
* **Rezervasyon (Booking):** booking-service'te; tek bir tutmadan oluşur ve onun ayırmalarını taşır. Bir tutma tek
  türdür, bir rezervasyon da. Birden çok tutmayı birleştiren sepet bu planın dışında.

Ayrı bir "film" (aynı filmin birçok seansı) kavramı eklenmedi: bir rezervasyon kuralı getirmiyor. Program, bir kaynağın
etkinliklerinin zamana göre listesidir. Gerekirse sonra eklenir.

### Çakışma kuralları ve nerede korundukları

| Kural | Hızlı yol | Veritabanında son savunma | Adım |
|---|---|---|---|
| Birim: koltuğa bir etkin tutma | Redis, tek Lua betiğinde çok anahtarlı `SET NX PX` (bugün) | Tabloda koşullu `UPDATE`, tekil kısıt | step-04.4 (var) |
| Etkinliğin kaynakta aralığı kesişmez | Yok (seyrek komut) | `EXCLUDE USING gist (resource_id WITH =, period WITH &&) WHERE (status <> 'CANCELLED')` | step-04.8 |
| Doğrudan aralık kesişmez | Yok | Aynı kısıt, tutmalar ve satışlar aynı tabloda | step-04.8 |
| Adet: toplam ≤ kapasite | Redis Lua: süresi geçen tutmaları düşer, sonra toplamı denetler | `UPDATE ... SET taken = taken + :n WHERE taken + :n <= capacity` | step-04.9 |

* **Aralıklar yarı açıktır, `[başlangıç, bitiş)`:** 14:00-15:00 ile 15:00-16:00 kesişmez. iCalendar'da `DTEND` de
  aralığa dahil değildir (RFC 5545), PostgreSQL'in `tstzrange` varsayılanı da `[)`'dir.
* **Zaman aralığında Redis yok.** Kesişme anahtar üzerinde tek bir komutla denetlenemez. Aynı odaya yüzlerce kişinin
  aynı anda gelmesi de koltuk kadar olası değil. Kısıt veritabanında, işlemle birlikte kesindir. Yük testi bunu ölçer
  (step-04.8); yetmezse Redis sonra eklenir.
* **Süresi geçen aralık tutması:** kısıtın `WHERE`'i `now()` kullanamaz (değişmez ifade olmalı). Bu yüzden yeni aralık
  yazılmadan önce aynı işlemde aynı kaynakta kesişen ve süresi geçmiş tutmalar silinir. Ayrıntı ADR-0036'da.
* **Etkinlik de bir aralıktır:** etkinliği yayınlamak, kaynağın aralığını almak demektir. Doğrudan kiralanan bir
  kaynakta (ör. toplantı salonunda bir seminer) iki tür aynı kısıtla birbirini dışlar.

### Servis sınırları

| Servis | Değişiklik |
|---|---|
| event-service → **inventory-service** | Kaynak, etkinlik, düzen, müsaitlik, üç türün tutması. Satış (step-05): tutmayı onaylar ya da bırakır. |
| booking-service | Rezervasyon = bir tutma + müşteri + fiyat toplamı + durum. Türü bir etiket olarak taşır; kuralı bilmez. |
| payment-service | Değişmez. |
| notification-service | Şablon türe göre: koltuk, adet, aralık (step-08). |
| api-gateway | Değişmez; yollar `/api/v1/resources`, `/api/v1/events`. |

Kod paylaşımı yok (`services.md`, kural 2): booking-service tutmayı kendi modeline çevirir. Envanterde ayırma tipi
`sealed` bir arayüz olur, üç kaydı vardır; booking-service'teki karşılığı ayrı yazılır.

### Sözleşme taslağı

Kesin sözleşme kendi adımında yazılır; bu taslak yönü gösterir.

| Uç nokta | Rol | Gövde | Adım |
|---|---|---|---|
| `POST /api/v1/events/{id}/holds` | CUSTOMER | `{"seats": [...]}` | var |
| `POST /api/v1/events/{id}/holds` | CUSTOMER | `{"section": "SAHA", "quantity": 4}` | step-04.9 |
| `POST /api/v1/resources/{id}/holds` | CUSTOMER | `{"from": "...", "to": "..."}` | step-04.8 |
| `GET /api/v1/resources/{id}/schedule?from=&to=` | CUSTOMER | Kaynağın etkinlikleri ve dolu aralıkları (film programı) | step-04.8 |
| `DELETE .../holds/{holdId}` | tutan ya da ADMIN | | var |
| `POST .../holds/{holdId}/confirm` | servis (booking) | Satış | step-05 |

Yanıtta tutmanın `kind` alanı (`SEAT`, `QUANTITY`, `RANGE`), `expiresAt` ve ayırmaları olur. Gövdede iki tür birden
olursa 400.

### Adlar (step-04.7)

Proje artık bilet değil, rezervasyon sistemi:

| Eski | Yeni |
|---|---|
| `com.ticketing`, `ticketing.*` eklentileri ve ayarları | `com.reservation`, `reservation.*` |
| `event-service`, `com.ticketing.event` | `inventory-service`, `com.reservation.inventory` |
| Keycloak realm `ticketing`, istemciler `ticketing-*` | `reservation`, `reservation-*` |
| PostgreSQL şeması ve rolleri `event`, `event_owner` | `inventory`, `inventory_owner` |
| Redis ACL kullanıcısı ve öneki `event:` | `inventory:` |
| Hata kodları `EVT-` | `INV-` |
| Rol `ORGANIZER`, `OrganizerId` | `PROVIDER`, `ProviderId` |

* Uygulanmış Flyway göçleri değişmez (`migrations.yml`). Şema adı göçlerde değil, ayarlarda ve init betiğinde.
* Yerel veriler (Keycloak, PostgreSQL, Redis volume'leri) yeniden oluşturulur; henüz üretim yok.
* Davranış değişmez; aynı testler yeni adlarla geçer.
* **ADR'ler de düzeltilir.** Bütün ADR'lerde ve `arch/` belgelerinde adlar yeni adlarla değişir; okuyan bugünkü
  koda bakar. ADR geleneği kabul edilmiş kaydı değiştirmemektir; eski metin her adımın git tag'inde durur ve
  `arch/adr/README.md` bunu bir kez söyler. Adım rehberleri (`arch/steps/`) değişmez: her biri kendi tag'indeki koda
  göre yazılmıştır, o tag'e geçen eski adları görür.

### Sonraki adımlar

| Tag | ADR | İçerik |
|---|---|---|
| `step-04.7` | 0035 | Yeniden adlandırma, yukarıdaki tablo; ADR'ler ve belgeler |
| `step-04.8` | 0036 | `Venue` → `Resource` (saat dilimi, doğrudan kiralama, ücret); etkinliğin bitişi; `EXCLUDE` kısıtı; kaynak programı; aralık tutması; yük testi "aynı odaya kesişen 500 istek → bir kazanan" |
| `step-04.9` | 0037 | Ayakta bölüm (kapasite), adet tutması: Redis Lua ve tablo yedeği; yük testi "20 kişilik yere 500 istek → tam 20 kazanan" |
| `step-05` | | booking-service tutmadan rezervasyon; satış onayı üç türde aynı akış |

### Sonuçlar

* İyi: üç tür, bilinen üç çakışma kuralı; her birinin kendi testi ve yük testi olur.
* İyi: var olan koltuk modeli ve tutma aynen kalır, birim türü olur.
* İyi: film programı ayrı bir özellik değil, aralık kuralının sonucu.
* İyi: booking-service, ödeme ve saga tek akış; tür yalnızca envanterde.
* Kötü: inventory-service büyür (üç tutma yolu). Bir gün ayrılması gerekirse sınır hazır: tür başına adapter.
* Kötü: zaman aralığında hızlı yol yok; aynı kaynağa çok yoğun istek veritabanını bekletir (ölçülecek).
* Kötü: yeniden adlandırma büyük ve mekanik bir değişiklik; geçmiş tag'lerdeki rehberler eski adları kullanır.

### Doğrulama

* Veritabanı varsayımları yerel PostgreSQL 18.7'de denendi (geçici şemada, sonra silindi):

  | Deneme | Sonuç |
  |---|---|
  | `EXCLUDE ... WHERE (status <> 'CANCELLED')`, 14:00-15:00 varken 15:00-16:00 | Kabul (yarı açık, bitişik aralıklar kesişmez) |
  | Aynı kaynakta 14:30-15:30 | `conflicting key value violates exclusion constraint` |
  | Aynı aralık, `CANCELLED` | Kabul (koşul kısıttan çıkarıyor) |
  | İki işlem aynı anda, ilki 3 saniye açık | İkincisi ilkini bekler; ilki `commit` → kısıt hatası, `rollback` → kabul |
  | `UNIQUE (resource_id, period WITHOUT OVERLAPS)` | Kesişmeyi yakalıyor |
  | Aynı kısıt `WHERE` ile | Sözdizimi hatası: koşul alamıyor |
  | `EXCLUDE ... WHERE (expires_at > now())` | `functions in index predicate must be marked IMMUTABLE` |
  | `tstzrange(a, b)` sınırları | `lower_inc` true, `upper_inc` false: `[)` |
  | `btree_gist` | `trusted = t` |

* Kodda değişiklik yok. Karar, sonraki adımların testleriyle doğrulanır:
  * step-04.7: build'ler ve yük testi yeni adlarla yeşil; `ticketing`, `EVT-`, `ORGANIZER` aranınca kodda ve
    belgelerde (rehberler ve göçler hariç) sonuç yok.
  * step-04.8: kesişen iki etkinlik ve kesişen iki aralık tutması aynı anda gelir, biri kazanır (veritabanı kısıtı,
    uygulama denetimi kapatılınca da).
  * step-04.9: kapasite hiçbir zaman aşılmaz, Redis açıkken ve kapalıyken.

## Seçeneklerin Artı ve Eksileri

### Üç ayırma türü, tek envanter servisinde

* İyi, çünkü tür yalnızca çakışma kuralını değiştirir; tutma, süre, satış ve iptal aynıdır.
* İyi, çünkü etkinlik ile kaynak aynı serviste: "etkinlik kaynağın aralığını alır" tek işlemde, tek kısıtla korunur.
* Kötü, çünkü servis büyür.

### Tür başına ayrı servis

Koltuk servisi, kontenjan servisi, takvim servisi.

* İyi, çünkü her servis küçük ve tek kuralı bilir.
* Kötü, çünkü film seansı hem takvime (salonun aralığı) hem koltuğa dokunur: iki servis arasında dağıtık işlem ya da
  saga gerekir, üstelik tek bir yayınlama komutu için.
* Kötü, çünkü servis sayısı beşten yediye çıkar; öğrenilecek yeni bir şey getirmez.

### Her şeyi zaman aralığına indirmek

Koltuk = koltuk kaynağında etkinlik süresince aralık; adet = N tane eşdeğer kaynak.

* İyi, çünkü tek kural, tek kısıt.
* Kötü, çünkü 20.000 kişilik ayakta alan 20.000 kaynak satırı olur; adet istemek, boş N kaynak aramak olur.
* Kötü, çünkü koltuk tutmanın Redis yolu (ADR-0032) ve yük testi ölçümleri kaybolur.

### Yalnızca koltuk

* İyi, çünkü iş yok.
* Kötü, çünkü otel, toplantı odası, ders ve ayakta alan yok; film programındaki çakışma da yok.

### `EXCLUDE USING gist`, koşullu

[PostgreSQL: exclusion constraints](https://www.postgresql.org/docs/current/ddl-constraints.html#DDL-CONSTRAINTS-EXCLUSION),
[range types](https://www.postgresql.org/docs/current/rangetypes.html),
[btree_gist](https://www.postgresql.org/docs/current/btree-gist.html).

* İyi, çünkü aynı anda gelen iki işlemde de kesişme veritabanında yakalanır; uygulama denetimi unutulsa bile.
* İyi, çünkü `WHERE` ile iptal edilenler kısıta girmez.
* Nötr, çünkü `btree_gist` eklentisi gerekir (`uuid` için eşitlik). PostgreSQL ile gelir ve "trusted" işaretlidir:
  süper kullanıcı gerekmez, veritabanında `CREATE` yetkisi olan rol kurar. Hangi rolün kuracağı ADR-0036'da.
* Kötü, çünkü `WHERE` zamana bağlı olamaz; süresi geçen tutmaların temizliği uygulamanın işi.

### PostgreSQL 18 `WITHOUT OVERLAPS`

[PostgreSQL 18: CREATE TABLE](https://www.postgresql.org/docs/18/sql-createtable.html) (`PRIMARY KEY` ve `UNIQUE`
için `WITHOUT OVERLAPS`).

* İyi, çünkü standart SQL'e yakın ve okunur; yabancı anahtarda `PERIOD` da var.
* Kötü, çünkü koşul (`WHERE`) alamaz: iptal edilen etkinlik ya da tutma aralığı kapatmaya devam eder, satır silinmek
  zorunda kalır.

### Aralığı dilimlere bölmek

Otel gecesi ya da 15 dakikalık dilim bir birim olur; birim türünün Redis Lua'sı aynen kullanılır.

* İyi, çünkü hızlı yol hazır.
* Kötü, çünkü film seansı gibi dakikalı aralıklar dilime uymaz; dilim boyu kaynağın kuralı olur, değiştirmek veriyi
  taşımak demek.
* Kötü, çünkü uzun aralık çok anahtar (bir ay toplantı odası = 2.880 dilim).

### Uygulamada denetim

* Kötü, çünkü `SELECT` ile `INSERT` arasında başka işlem aynı aralığı yazabilir; `SERIALIZABLE` ya da kilit gerekir,
  ve unutulduğunda sessizce bozulur. Veritabanı kısıtının yanında ikinci bir denetim olarak (anlaşılır hata mesajı
  için) kalabilir.

### Genel adlar, ayrı adımda

* İyi, çünkü booking-service ve sonraki adımlar doğru adlarla başlar; adlar sonradan değişmez.
* İyi, çünkü ayrı adım: biri karar (bu ADR), öbürü davranış değiştirmeyen mekanik değişiklik. İnceleme kolay.
* Kötü, çünkü realm, şema ve Redis kullanıcısı değişir; yerel ortam yeniden kurulur.

### Adlar kalır

* İyi, çünkü değişiklik yok.
* Kötü, çünkü "ticketing" ve "organizatör" otel odası için yanlış; her yeni okur bunu bir kez daha sorar.

## Ek Bilgiler

* Rezervasyon türlerinin genel bir sınıflaması: [schema.org Reservation](https://schema.org/Reservation)
  (`EventReservation`, `LodgingReservation`, `FoodEstablishmentReservation`, ...). Bizim türlerimiz bunun altında
  yatan çakışma kurallarıdır, rezervasyon konusu değil.
* Yarı açık aralık: [RFC 5545, 3.6.1](https://www.rfc-editor.org/rfc/rfc5545#section-3.6.1) (`DTEND` dahil değil).
* Bounded context: [Martin Fowler](https://martinfowler.com/bliki/BoundedContext.html).
* İlgili ADR'ler: ADR-0005 (servisler), ADR-0014 (roller), ADR-0031 (salon ve koltuk), ADR-0032 (koltuk tutma),
  ADR-0033 (yük testi). Her birine bu ADR'ye işaret eden bir güncelleme notu eklendi.
* Karar 2026-12-17'de alındı; step-04.6'da yalnızca tasarım ve belgeler değişti.

**Güncelleme (step-04.8, [ADR-0036](0036-kaynak-zaman-araligi-ve-cakisma.md)):** dışlama kısıtı `event` tablosunda
koşullu değil, ayrı bir doluluk tablosunda (`resource_occupancy`) kuruldu: step-04.9'daki doğrudan aralık tutmaları
aynı kısıta girecek. `btree_gist`'i yönetici `extensions` şemasına kurar. step-04.8 ikiye bölündü: doğrudan aralık
tutması step-04.9 (ADR-0037), havuzdan adet step-04.11 (ADR-0039); araya step-04.10 girdi: koltuk yerine slot (ADR-0038).

**Güncelleme (step-04.9, [ADR-0037](0037-dogrudan-aralik-tutmasi.md)):** doğrudan aralık tutması kuruldu. Kaynakta
isteğe bağlı kiralama koşulları (saatlik ücret, dilim, en kısa ve en uzun süre); koltuksuz kaynak izinli. Süresi geçen
tutma yazarken silinir, okurken gösterilmez; platformdaki zamanlanmış iş arada temizler.
