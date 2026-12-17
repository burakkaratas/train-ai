---
status: "accepted"
date: 2026-12-17
decision-makers: [proje ekibi]
---

# Koltuk modeli: salon ayrı aggregate, etkinliğin koltukları yayınlanınca satır olarak oluşur, kapasite koltuk sayısından, fiyat bölüm başına

## Bağlam ve Problem

step-04.4'te kullanıcı koltuğu seçip birkaç dakikalığına tutacak (Redis, `SET NX PX`); step-05'te booking-service
koltuğu satacak. Bunun için koltuğun bir kimliği, bir yeri (bölüm, sıra, numara) ve bir durumu olmalı. Şu an etkinlikte
yalnızca bir mekân metni (`venue`) ve bir sayı (`capacity`) var.

Sorular:

1. **Salon nasıl modellenir?** Aynı salon birçok etkinlikte kullanılır.
2. **Etkinliğin her koltuğu veritabanında bir satır mı?** 20.000 koltuklu bir salon 20.000 satır demek.
3. **Kapasite nereden gelir?**
4. **Fiyat nerede?** booking-service koltuğu "kimlik ve fiyat" olarak görecek (`arch/services.md`).
5. **Salonu kim tanımlar?**
6. **API ve var olan veri ne olur?** `POST /api/v1/events` gövdesi değişiyor; veritabanında salonsuz etkinlikler var.

## Karar Etkenleri

* Aynı koltuk iki kişiye satılmamalı; satış satır kilidiyle korunabilmeli (ADR-0028).
* Etkinlik komutları (yayınla, ertele, iptal) 20.000 koltuğu yüklememeli.
* 20.000 koltuk oluşturmak 20.000 SQL cümlesi olmamalı.
* Liste ve okuma sorgu sayısı sayfa boyutuyla artmamalı (N+1, ADR-0025).
* Para tam saklanmalı.
* Var olan veri kaybolmamalı.

## Değerlendirilen Seçenekler

Salon:

* **Ayrı `Venue` aggregate'i**
* **Koltuklar doğrudan etkinlikte**

Koltuk satırı:

* **Her (etkinlik, koltuk) bir satır: `event_seat`**
* **Yalnızca satılan koltuklar satır**

Kapasite:

* **Koltuk sayısından türer**
* **`capacity` kalır, koltuk sayısıyla denetlenir**

Fiyat:

* **Etkinlikte, bölüm başına**
* **Koltuk başına**
* **Şimdilik fiyat yok**

Salonu kim tanımlar:

* **Sağlayıcı; salonu sahibi yönetir**
* **Yalnızca yönetici**

API:

* **v1'i bilerek kır**
* **v2 uç noktası, v1 kullanımdan kalksın**

Var olan veri:

* **Her etkinliğe tek bölümlü salon, eski sütunlar aynı göçte silinir**
* **Genişlet, taşı, daralt: eski sütunlar sonraki bir göçte silinir**

## Karar

* **Salon ayrı aggregate.** Adı ve oturma düzeni: bölümler (`A`, `BALKON`), her bölümde sıralar (`1`, `2`), her sırada
  koltuk sayısı. Koltuklar 1'den numaralanır, tek tek saklanmaz. **Salon değişmez**; düzen değişirse yeni salon.
* **Koltuk satırı: `event_seat`.** Etkinlik yayınlanınca salonun düzeninden oluşur, hepsi `AVAILABLE`. Etkinlik
  aggregate'inin parçası değil: ayrı bir port (`EventSeatRepository`).
* **Kapasite koltuk sayısı.** `capacity` alanı kalktı.
* **Fiyat etkinlikte, bölüm başına** (`event_price`). Salonun her bölümüne bir fiyat; hepsi aynı para biriminde.
* **Salonu sağlayıcı tanımlar.** Salonda yalnızca sahibi ve yönetici etkinlik açar; oturma planını herkes görür.
* **v1 bilerek kırıldı.** Henüz istemci yok; booking-service step-05'te.
* **Var olan veri taşındı, eski sütunlar aynı göçte silindi.** Henüz üretim yok.

### Ayrıntılar

**Model.**

```text
Venue (aggregate)                     Event (aggregate)                  EventSeat (ayrı, çok sayıda)
  id, ownerId, name                     id, providerId, name             id (uuidv7, veritabanı üretir)
  sections: [Section]                   venueId ─────────► Venue          section, row, number
    code: SectionCode                   startsAt, status, version         status: AVAILABLE | SOLD
    rows: [SeatRow(label, seats)]       prices: {SectionCode → Money}
```

* `Money`: `BigDecimal` tutar ve `Currency`. Tutar ≥ 0 (ücretsiz etkinlik), kuruş hanesi para biriminin hanesi kadar
  (`10.5 TRY` → `10.50`, `10.001 TRY` geçersiz). Fowler'ın "Money" kalıbı.
* Sınırlar: salonda en çok 20.000 koltuk, bir sırada en çok 200; bölüm kodu büyük harf, rakam, tire (en çok 16).
  Kod koltuğun adının parçası ve step-04.4'te Redis anahtarına girecek; `:` ve boşluk içermez.
* Etkinlik açarken sıra: önce salonun sahipliği (403), sonra fiyatlar (400). Başkasının salonunu deneyen, fiyat
  hatasından salonun bölümlerini öğrenmez.
* Taslağın koltuğu yok: koltuk listesi 409 (`INV-BUS-0008`). Taslaklar hiç yayınlanmayabilir; 20.000 satır boşuna
  yazılmaz.

**Tablolar (`V3__venue_and_seats.sql`).**

| Tablo | Satır | Not |
|---|---|---|
| `venue` | salon | `owner_id` Keycloak kullanıcısı |
| `venue_row` | sıra | `(venue_id, position)` anahtar, `(venue_id, section, label)` tekil; koltuk sayısı 1-200 |
| `event_price` | etkinlik × bölüm | `numeric(12, 2)`, para birimi `varchar(3)` (`char` Hibernate doğrulamasını geçmez) |
| `event_seat` | etkinlik × koltuk | `id uuid default uuidv7()`, `(event_id, section, row_label, number)` tekil |

**Koltuklar tek cümle.** Yayınlarken:

```sql
insert into event_seat (event_id, section, row_position, row_label, number)
select :event, r.section, r.position, r.label, n
from venue_row r cross join generate_series(1, r.seats) as n
where r.venue_id = :venue
```

20.000 koltuk bir SQL cümlesi; Java'da nesne kurulmaz, kimlikleri PostgreSQL 18'in `uuidv7()`'si üretir. JPQL'de
`generate_series` olmadığı için yerel SQL. Yayınlamayla aynı işlemde (`MANDATORY`): biri olup öbürü olmaz.

**N+1 ve `@BatchSize`.** Fiyatlar etkinliğin tembel bir koleksiyonu (`@ElementCollection`). Liste 101 etkinlik okur;
her birinin fiyatı ayrı okunsaydı 1 + 101 sorgu. `@BatchSize(size = 128)`: ilk erişimde sayfadaki tüm etkinliklerin
fiyatları tek sorguda. `join fetch` sayfalamayla kullanılamaz: Hibernate sınırı bellekte uygular. Sonuç:

| İstek | SQL |
|---|---|
| Liste | 2: etkinlikler, fiyatları |
| Okuma | 2: etkinlik, fiyatları |
| Oluşturma | 5: salon, sıraları; etkinlik, 2 fiyat |
| Yayınlama | 4: kilitli okuma, fiyatlar, `UPDATE`, koltuklar (tek `INSERT`) |
| Bölümün koltukları | 3: etkinlik, fiyatları, koltuklar |
| Salon tanımlama | 1 + sıra sayısı |

Adapter'ın okumaları kendi salt-okunur işleminde: domain nesnesi kurulurken oturum açık olmalı. İşlemsiz çağrıda
(ör. bir testte) `LazyInitializationException` alındı; düzeltme bu.

**Var olan veri.** Göç her etkinliğe kendi `venue` metniyle bir salon kurar: `GENEL` bölümü, `capacity` kadar koltuk
(100'lük sıralar), fiyat 0 TRY. Yayınlanmış ve iptal edilmişlerin koltukları da oluşur. `capacity > 20000` olan
etkinlik varsa göç durur: uygulama o salonu okuyamazdı (domain sınırı). PostgreSQL'de DDL işlemseldir: duran göç yarım
kalmaz.

**Genişlet, taşı, daralt (expand/contract).** Sıfır kesintili dağıtımda eski sütunlar aynı göçte silinmez: yeni sürüm
açılırken eski sürüm hâlâ `venue` ve `capacity` yazar. Doğru sıra:

1. Genişlet: yeni tablolar ve `venue_id` (boş olabilir); eski sütunlar kalır.
2. Taşı: yeni sürüm iki yere de yazar; eski satırlar taşınır.
3. Daralt: eski sürüm kapandıktan sonraki bir dağıtımda eski sütunlar silinir, `venue_id` `not null` olur.

Henüz üretim yok, tek adım seçildi. ADR-0023 bunu "ilk kez gerektiğinde" diye bırakmıştı; kalıp burada yazılı.

**API.**

| Uç nokta | Rol | Ne |
|---|---|---|
| `POST /api/v1/venues` | PROVIDER | Salon tanımlar, 201 |
| `GET /api/v1/venues/{id}` | CUSTOMER | Oturma planı, toplam koltuk |
| `POST /api/v1/events` | PROVIDER | Gövde: `name`, `venueId`, `startsAt`, `prices: [{section, amount, currency}]` |
| `GET /api/v1/events/{id}/sections/{section}/seats` | CUSTOMER | Bölümün fiyatı ve koltukları |

Etkinlik yanıtında `venue` ve `capacity` yerine `venueId` ve `prices`. oasdiff 14 kırıcı değişiklik buldu (yanıttan
iki zorunlu alan kalktı, istekte iki zorunlu alan eklendi). PR açılsaydı `breaking-change` etiketi gerekirdi
(ADR-0020).

**Hata kodları.** Yeni: `INV-BUS-0006` (salon yok, 404), `INV-BUS-0007` (başkasının salonu, 403), `INV-BUS-0008`
(taslağın koltuğu yok, 409), `INV-VAL-0006` ... `INV-VAL-0020`. `INV-VAL-0002` (mekân boş) ve `INV-VAL-0003`
(kapasite) kalktı; numaraları yeniden kullanılmaz. `INV-BUS-0005` koltuk satışına ayrılmıştı (roadmap), atlandı.

### Ne nerede?

| Yer | Ne |
|---|---|
| inventory-service `domain/` | `Venue`, `Section`, `SeatRow`, `SectionCode`, `Money`, `SectionPrice`, `EventSeat`, `SeatStatus` |
| `application/` | `VenueCommands`, `VenueQueries`, `VenueService`; `EventSeatRepository` portu; yayınlarken koltuklar |
| `adapter/out/persistence/` | `VenueEntity`, `EventSeatEntity`, `PriceEmbeddable`; `INSERT ... SELECT`; `@BatchSize` |
| `adapter/in/web/` | `VenueController`, koltuk uç noktası |
| `db/migration/V3__venue_and_seats.sql` | Tablolar, eski verinin taşınması |
| build-logic `reservation.persistence` | Göç testleri için Flyway `integrationTest`'te (dört DB servisi) |

### Sonuçlar

* İyi: koltuğun kimliği, yeri ve durumu var; step-04.4 (tutma) ve step-05 (satış) bunun üstüne kurulur.
* İyi: satış koltuk satırını kilitleyebilir; aynı koltuk iki kez satılamaz (tekil kısıt ikinci savunma).
* İyi: 20.000 koltuk tek cümle; etkinlik komutları koltukları yüklemez.
* İyi: salon bir kez tanımlanır, fiyat her etkinlikte ayrı.
* Kötü: yayınlama artık 20.000 satır yazabilir; büyük salonda yayınlama süresi ölçülmeli (step-04.5 Gatling).
* Kötü: salon değişmez; tek koltuk eklemek için yeni salon tanımlanır.
* Kötü: v1 kırıldı. İstemci olsaydı v2 ve kullanımdan kaldırma başlıkları gerekirdi (RFC 9745).
* Kötü: salon listesi uç noktası yok; sağlayıcı salonun kimliğini tanımlarken alır. Gerekirse eklenir.

### Doğrulama

* Domain (birim): `VenueTest` (8), `MoneyTest` (3), `EventTest` fiyat ve salon sahipliği (6 yeni).
* Use case: `EventServiceTest` (koltuklar yayınlanınca, taslakta 409, bilinmeyen bölüm 400, salon yok 404, başkasının
  salonu 403), `VenueServiceTest`.
* Web: `VenueControllerWebTest`, `EventControllerWebTest` (tutar kayıpsız `750.5` → `750.50`; fiyat bölümde bir kez).
* Gerçek PostgreSQL:
  * `JpaVenueAndSeatRepositoryIT`: salon düzeni sırasıyla geri gelir; 20.000 koltuk tek cümle; koltuklar sıranın yerine
    göre (`10`, `2`'den sonra).
  * `EventQueryCountIT`: yukarıdaki SQL sayıları.
  * `EventTableIT`: kısıtlar (sıra 0 ve 201, küçük harf bölüm, negatif tutar, bilinmeyen durum, salon yabancı anahtarı).
  * `VenueMigrationIT`: kendi PostgreSQL'inde V2'ye kadar göç, eski etkinlikler, V3: salon, sıralar (100, 100, 50),
    fiyat, yayınlanmışın 30 koltuğu, taslağın 0; 20.001 kapasiteli etkinlik göçü durdurur ve hiçbir tablo kalmaz.
  * `EventApiIT`, `OwnershipIT`: uçtan uca.
* PIT: inventory-service %100 (ilk koşuda `SectionCode.compareTo` hayatta kaldı; sıralama testi eklendi).
* Bozma denemeleri: Doğrulama sonuçları adım belgesinde (`arch/steps/step-04.3.md`).

## Seçeneklerin Artı ve Eksileri

### Ayrı `Venue` aggregate'i (seçilen)

* İyi: salon bir kez; gerçek dünyaya yakın. İki aggregate kimlikle bağlanır, nesneyle değil (Vernon, "Effective
  Aggregate Design").
* Kötü: iki aggregate arası kural (sahiplik, bölümler) uygulama katmanında birleşir.

### Koltuklar doğrudan etkinlikte

* İyi: az kod.
* Kötü: aynı salon her etkinlikte yeniden tanımlanır.

### `event_seat` satırı (seçilen)

* İyi: satış satır kilidiyle; "bölümün tüm koltukları" düz bir sorgu.
* Kötü: koltuk sayısı kadar satır; yayınlama yazması büyük.

### Yalnızca satılan koltuklar

* İyi: az satır.
* Kötü: kilitlenecek satır yok; boş koltuk listesi salonun düzeniyle birleştirme ister.

### Kapasite koltuk sayısından (seçilen)

* İyi: iki kaynak çelişemez.
* Kötü: yanıtta kapasite yok; istemci salonu okur.

### `capacity` kalır

* İyi: geriye uyumlu.
* Kötü: aynı bilgi iki yerde, eşitlik kuralı gerekir.

### Fiyat bölüm başına (seçilen)

* İyi: pratik; aynı salon farklı etkinlikte farklı fiyat.
* Kötü: koltuk başına özel fiyat (ör. kısıtlı görüş) yok.

### Koltuk başına fiyat

* İyi: en esnek.
* Kötü: 20.000 fiyat girmek pratik değil.

### Sağlayıcı tanımlar (seçilen)

* İyi: sağlayıcı beklemeden salonunu kurar; sahiplik kuralı etkinliktekinin aynısı (ADR-0014).
* Kötü: aynı fiziksel salon iki sağlayıcıda iki kez tanımlanır.

### Yalnızca yönetici

* İyi: salonlar tek kayıt.
* Kötü: yöneticiye bağımlılık.

### v1'i bilerek kır (seçilen)

* İyi: tek yol; en az kod.
* Kötü: istemci olsaydı bozulurdu.

### v2, v1 kullanımdan kalksın

* İyi: Spring 7 sürümlemenin gerçek kullanımı; `Deprecation` ve `Sunset` başlıkları.
* Kötü: istemci yokken iki yolun bakımı.

### Tek göç, eski sütunlar silinir (seçilen)

* İyi: şema hemen temiz.
* Kötü: sıfır kesintili dağıtımda eski sürüm bozulur.

### Genişlet, taşı, daralt

* İyi: sıfır kesinti.
* Kötü: eski sütunlar bir süre ölü durur; iki dağıtım gerekir.

## Daha Fazla Bilgi

* PostgreSQL `uuidv7()`: <https://www.postgresql.org/docs/18/functions-uuid.html>
* PostgreSQL `generate_series`: <https://www.postgresql.org/docs/current/functions-srf.html>
* Hibernate, toplu yükleme (`@BatchSize`):
  <https://docs.jboss.org/hibernate/orm/7.0/userguide/html_single/Hibernate_User_Guide.html#fetching-batch>
* N+1 sorgu sorunu: <https://vladmihalcea.com/n-plus-1-query-problem/>
* Money kalıbı: <https://martinfowler.com/eaaCatalog/money.html>
* Genişlet, taşı, daralt (Parallel Change): <https://martinfowler.com/bliki/ParallelChange.html>
* Vaughn Vernon, Effective Aggregate Design: <https://www.dddcommunity.org/library/vernon_2011/>
* oasdiff, kırıcı değişiklikler: <https://github.com/oasdiff/oasdiff>
* RFC 9745, `Deprecation` başlığı: <https://www.rfc-editor.org/rfc/rfc9745>
* ADR-0014 (sahiplik), ADR-0023 (göçler), ADR-0025 (sorgu sayısı), ADR-0028 (kilit)

**Güncelleme (step-04.6, [ADR-0034](0034-genel-rezervasyon-modeli.md)):** bu model genel rezervasyon modelinin
**birim** türü olarak kalır. step-04.8'de salon (`Venue`) kaynağa (`Resource`) genelleşir ve etkinlik bitiş zamanı
alır (kaynakta aralıklar kesişmez: film programı); step-04.9'da bölüm numaralı ya da ayakta (kapasite) olur.

**Güncelleme (step-04.8, [ADR-0036](0036-kaynak-zaman-araligi-ve-cakisma.md)):** salon artık kaynak (`Resource`,
`/api/v1/resources`, tablolar `resource` ve `resource_row`); kaynağın hazırlık süresi var, etkinliğin bitişi var.
Yayınlama koltuklardan önce kaynağı kaplar. Ayakta bölüm (adet) step-04.11'de (ADR-0039).
