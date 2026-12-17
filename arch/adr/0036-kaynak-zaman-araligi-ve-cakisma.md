---
status: "accepted"
date: 2026-12-17
decision-makers: [proje ekibi]
---

# Kaynak, etkinliğin aralığı ve çakışma: tek doluluk tablosu, dışlama kısıtı, hazırlık süresi

## Bağlam ve Problem

ADR-0034 genel rezervasyon modelini çizdi: üç ayırma türü (birim, adet, zaman aralığı) ve çakışma kuralları. Bu adım
zaman aralığının ilk yarısını kurar:

* salon (`Venue`) **kaynak** (`Resource`) olur: sinema salonu, toplantı odası, stüdyo, kort;
* etkinliğin bir **sonu** olur (`endsAt`); bugüne kadar yalnızca başlangıcı vardı;
* **aynı kaynakta iki yayınlanmış etkinliğin aralığı kesişmez** (film programı: aynı salonda aynı saatte iki seans
  olmaz);
* kaynağın **programı** okunur (`GET /api/v1/resources/{id}/schedule`).

Doğrudan aralık tutması (toplantı odasını 14:00-16:00 için tutmak) ve yük testi step-04.9'da (ADR-0037), havuzdan adet
step-04.12'de (ADR-0040); araya step-04.10 (koltuk yerine slot, ADR-0038) ve step-04.11 (altyapı klasörü, ADR-0039) girdi.

Kural birden çok satıra bakar ("bu aralıkla kesişen başka satır var mı?"). Tek satırın `check`'i ya da tek aggregate onu
koruyamaz. Aynı anda gelen iki yayınlamanın ikisi de "boş" görüp yazarsa kaynakta iki seans olur. Kural nerede, nasıl
korunur? Seanslar arası temizlik süresi nasıl hesaba katılır?

## Karar Etkenleri

* Aynı anda gelen iki istekte de doğru olmalı; "önce oku, sonra yaz" yarışı olmamalı.
* step-04.9'daki doğrudan aralık tutmaları aynı kurala tabi: etkinlik ile tutma da kesişmemeli. Kural iki türü birlikte
  görmeli.
* Taslak ve iptal edilmiş etkinlik kaynağı kaplamamalı.
* Arka arkaya seanslar (10:00-12:00 ve 12:00-14:00) çakışma sayılmamalı.
* Kaynak hazırlık süresi isteyebilir (salon temizliği, set değişimi, oda düzeni).
* Uygulamanın rolü şemayı değiştirememeli (ADR-0023); eklenti kurulumu yöneticide kalmalı.

## Değerlendirilen Seçenekler

Kuralın yeri:

* **Ayrı doluluk tablosu (`resource_occupancy`) ve dışlama kısıtı**
* **Kısıt doğrudan `event` tablosunda** (`EXCLUDE ... WHERE (status = 'PUBLISHED')`)
* **Uygulamada kilitle ve denetle** (kaynağın satırını `SELECT ... FOR UPDATE`, sonra kesişen var mı diye oku)
* **Redis'te** (kaynak başına sıralı küme, Lua ile denetle ve yaz)

Hazırlık süresi:

* **Etkinliğin sonu ve kaynağın hazırlık süresi** (kaplanan aralık `[başlangıç, bitiş + hazırlık)`)
* **Yalnızca etkinliğin sonu** (boşluğu sağlayıcı elle bırakır)
* **Sabit süre** (her etkinlik 2 saat)

## Karar

Seçilen: **ayrı doluluk tablosu ve dışlama kısıtı**; kaplanan aralık **etkinliğin sonu ve kaynağın hazırlık süresi**.

```sql
create table resource_occupancy (
    id          uuid      primary key default uuidv7(),
    event_id    uuid      unique references event (id),
    resource_id uuid      not null references resource (id),
    period      tstzrange not null check (not isempty(period) and lower_inc(period) and not upper_inc(period)),
    constraint resource_occupancy_no_overlap
        exclude using gist (resource_id extensions.gist_uuid_ops with =, period with &&)
);
```

* **Yayınlama** etkinliği kaplar: `insert ... on conflict do nothing`. Kesişen satır varsa 0 satır yazılır, use case
  409 (`INV-BUS-0013`) fırlatır, işlem geri alınır: etkinlik taslak kalır, slot oluşmaz.
* **Erteleme** (yayınlanmış): eski aralık silinir, yenisi yazılır; ikisi aynı işlemde. Yeni aralık başka bir etkinlikle
  kesişirse 409 ve geri alma: eski aralık geri gelir. Etkinliğin eski aralığı yenisiyle kesişebilir (bir saat ileri
  almak): önce silindiği için kendisiyle çakışmaz. Süre korunur, bitiş de kayar.
* **İptal** aralığı siler.
* **Taslak** kaplamaz; aynı saatte istenen kadar taslak olur, yayınlanan ilki kazanır.
* **Program:** `GET /api/v1/resources/{id}/schedule?from=&to=` (CUSTOMER), `[from, to)` ile kesişen satırlar,
  başlangıca göre; en çok 31 gün (`INV-VAL-0026`). Her satır etkinliği, aralığını ve `occupiedUntil`'i (kaynağın
  yeniden boşaldığı an) verir.
* **Hazırlık süresi** kaynağın özelliği: `turnoverMinutes`, 0 ile 1440 arası (`INV-VAL-0025`), verilmezse 0. Kaynak
  değişmez olduğundan (ADR-0031) yazılmış aralıklar eskimez.
* **`endsAt` zorunlu**, `startsAt`'tan sonra (`INV-VAL-0024`). Var olan etkinliklere göç 2 saat verir.
* **v1 bilerek kırıldı:** `/api/v1/venues` → `/api/v1/resources`, istekte `endsAt` zorunlu. Henüz istemci yok
  (ADR-0031'deki gerekçe).

### Ayrıntılar

**Neden dışlama kısıtı?** `EXCLUDE USING gist (resource_id WITH =, period WITH &&)` yeni satırı var olanlarla
karşılaştırır: kaynak eşit **ve** aralık kesişiyorsa ihlal. Aynı anda gelen iki `INSERT`'ten ikincisi ilkinin
onaylanmamış satırını görür ve onu **bekler**: ilki onaylanırsa ihlal, geri alınırsa yazılır. Uygulamada kilit yok,
yarış penceresi yok. Kural, elle yazılan SQL'e ve hatalı bir adapter'a karşı da durur.

**Neden `on conflict do nothing`?** Kısıt ihlali PostgreSQL'de işlemi bozar (`current transaction is aborted`);
sonraki her komut reddedilir. `on conflict do nothing` dışlama kısıtıyla da çalışır: ihlal hata değil "0 satır" olur,
işlem sağlam kalır, karar use case'te verilir. PostgreSQL 18.7'de denendi: eşzamanlı ikinci `insert` ~2 saniye bekledi
(birinci işlem açıkken); birinci onaylanınca `INSERT 0 0`, geri alınınca `INSERT 0 1`.

**Neden ayrı tablo, `event` üzerinde kısıt değil?** ADR-0034 kısıtı etkinlik tablosunda düşünmüştü. Ancak step-04.9'da
doğrudan aralık tutmaları da aynı kurala girecek: etkinlik ile tutma kesişmemeli. Dışlama kısıtı tek tabloda çalışır;
iki tablo arasında kesişmeyi PostgreSQL koruyamaz. Tek doluluk tablosunda her satır ya bir etkinlik ya (step-04.9'da) bir
tutmadır. Ayrıca kaplanan aralık (hazırlık süresi dahil) etkinliğin kendi aralığından farklıdır; `event` tablosunda
ikinci bir türetilmiş sütun gerekirdi. Ve koşullu kısıt (`WHERE status = 'PUBLISHED'`) yerine satırın varlığı yeter:
iptal satırı siler.

**Neden uygulamada kilit değil?** "Kaynağın satırını kilitle, kesişeni oku, yaz" doğru çalışır, ama kuralı yalnızca o
kod yolu korur; başka bir yol (toplu yükleme, step-04.9'daki tutma) kilidi unutursa kural delinir. Kısıt her yolu
korur ve kilit bir kaynaktaki bütün komutları sıraya koyardı (aynı salonda farklı günlere iki yayınlama da birbirini
beklerdi); dışlama kısıtı yalnızca kesişenleri bekletir.

**Neden Redis değil?** Etkinlik yayınlama seyrek bir komut; yük yok. Redis'teki kural tablodaki kuralla senkron
tutulmalıydı. step-04.9'daki tutmalar için de önce tablo denenir (ADR-0034); yetmezse ölçümle Redis eklenir.

**Yarım açık aralık `[)`.** Başlangıç dahil, bitiş hariç: 10:00-12:00 ile 12:00-14:00 kesişmez. Domain'deki
`TimeRange.overlaps` aynı kuralı uygular (`start < other.end && other.start < end`); tablo kısıtı `lower_inc`,
`not upper_inc` ile biçimi zorlar.

**`btree_gist` eklentisi nerede?** `uuid` için GiST operatör sınıfı çekirdekte yok, `btree_gist` eklentisinde.
PostgreSQL 18'de eklenti "trusted": veritabanında `CREATE` yetkisi olan rol kurabilir. Şema sahiplerinin bu yetkisi yok
(ADR-0023) ve olmamalı. Yönetici (`postgres/init/10-service-schemas.sh`) eklentiyi bir kez, ayrı bir `extensions`
şemasına kurar; şemayı herkesten kapatır, servis şemalarının sahiplerine yalnızca `USAGE` verir. Göç operatör sınıfını
şemayla yazar (`extensions.gist_uuid_ops`); `search_path`'e eklenmez. Göç eklentiyi kurmaz, varlığını denetler ve yoksa
ne yapılacağını söyleyerek durur. Uygulamanın rolüne `USAGE` gerekmez: kısıtın denetimi yetki istemez (denendi:
`USAGE`'sız `inventory` rolü yazdı, kesişeni `INSERT 0 0` ile reddetti, `&&` ile sorguladı). Eklenti servis şemalarına
kurulmadı: dört kopya olurdu ve göçler eklentinin sahibi olurdu.

**Göç (`V6`).**

* `venue` → `resource`, `venue_row` → `resource_row`, `venue_id` → `resource_id`. PostgreSQL 18 `NOT NULL`
  kısıtlarına da ad verir (`event_venue_id_not_null`); tablo adı değişince kısıt adları eskide kalır. Eski ad geçen her
  kısıt bir döngüyle yeniden adlandırılır (V5'ten kalan `event_organizer_id_not_null` dahil).
* `resource.turnover_minutes` (varsayılan 0), `event.ends_at` (var olanlara başlangıç + 2 saat, sonra `not null` ve
  `check (ends_at > starts_at)`).
* Yayınlanmış etkinlikler doluluk tablosuna taşınır. Var olan veride kesişme varsa kısıt göçü durdurur ve göç
  bütünüyle geri alınır; hangi etkinliğin taşınacağına bir insan karar verir.

**Neden hazırlık süresi kaynağın özelliği?** Temizlik ve set değişimi salona bağlı, filme değil. Etkinliğe yazılsaydı
her etkinlikte tekrarlanır ve unutulurdu; sabit süre (her etkinlik 2 saat) toplantı odası ile konser salonunu
ayıramazdı. Yalnızca bitiş (hazırlık yok) seçilseydi sağlayıcı boşluğu elle bırakır, unutursa iki seans arka arkaya
yayınlanırdı.

**Yayınlama sırası.** Önce durum (`DRAFT` → `PUBLISHED`), sonra doluluk, sonra slotlar; üçü aynı işlemde. Doluluk
slotlardan önce: çakışmada 20.000 slot boşuna yazılmaz.

## Sonuçlar

* İyi: kural her yazma yolunda geçerli, aynı anda gelen isteklerde de; kesişmeyen yayınlamalar birbirini beklemez.
* İyi: step-04.9'daki aralık tutmaları aynı tabloya girer, aynı kısıt etkinlik ile tutmayı birlikte korur.
* İyi: program sorgusu kısıtın GiST indeksini kullanabilir (`resource_id =` ve `&&`); ayrı indeks gerekmez.
* Kötü: yönetici eklentiyi kurmalı; yönetilen PostgreSQL'de (RDS, Cloud SQL) `btree_gist` izinli eklentiler
  listesinde, ama kurulum altyapı koduna yazılmalı (step-13).
* Kötü: etkinliğin aralığı iki yerde (etkinlik ve doluluk); tutarlılığı use case sağlar, aynı işlemde.
* Kötü: v1 kırıldı (`/api/v1/venues` → `/api/v1/resources`, `endsAt` zorunlu); istemci yok.
* Kötü: kesişen etkinlik 409 ile döner ama hangisiyle kesiştiği söylenmez; program uç noktası bunu gösterir.

## Doğrulama

Ölçüldü (2026-12-17, PostgreSQL 18.7, yerel ve Testcontainers):

| Ne | Sonuç |
|---|---|
| inventory-service testleri | 146 birim + 123 IT, hepsi geçti (step-04.7: 131 + 113) |
| PIT (domain ve use case) | 125/125 mutasyon öldürüldü, satır kapsamı %99 (343/346) |
| platform-starter, booking-service, load-tests | yeşil (init betiği ortak) |
| Uygulanmış göçler | değişmedi (`migrations-immutable.sh`, step-04.7'ye göre) |
| oasdiff (step-04.7'ye göre) | 10 kırıcı değişiklik, 1 uyarı: `venueId` → `resourceId`, `endsAt` zorunlu, `/venues` → `/resources` |
| Yerel `V6` | yayınlanmış 1 etkinlik doluluğa taşındı; `venue`/`organizer` geçen kısıt adı kalmadı |
| Elle: 14:00-16:00, 16:15-18:15, 16:30-18:30 (hazırlık 30 dk) | 200, 409 (`INV-BUS-0013`, 16:15-18:45), 200 |
| Elle: kısıt uygulamayı atlayan `INSERT`'te | `conflicting key value violates exclusion constraint "resource_occupancy_no_overlap"` |
| Program sorgusunun planı | `Index Scan using resource_occupancy_no_overlap` (`resource_id =` ve `&&` indeks koşulu; küçük tabloda planlayıcı sıralı taramayı seçer, plan `enable_seqscan = off` ile) |

Kır ve gör (`ResourceOccupancyIT`, 5 test):

| Bozma | Sonuç |
|---|---|
| `on conflict do nothing` kaldırıldı | 3 test düştü: kesişmede 409 yerine 500 (kısıt ihlali hata olarak yükseldi) |
| Dışlama kısıtı kaldırıldı | 4 test düştü: kesişen ikinci yayınlama 200; iki eşzamanlılık testi bekleyen bağlantı bulamadı (kimse kimseyi beklemedi) |
| `V6` eklentisiz | göç "btree_gist eklentisi extensions şemasında yok" diye durdu (`DataMigrationIT`) |
| Kesişen eski yayınlanmış etkinlikler | göç `resource_occupancy_no_overlap` ile durdu, `venue` tablosu yerinde (`DataMigrationIT`) |

## Daha Fazla Bilgi

* PostgreSQL, dışlama kısıtları: <https://www.postgresql.org/docs/18/ddl-constraints.html#DDL-CONSTRAINTS-EXCLUSION>
* PostgreSQL, aralık tipleri ve kısıtları: <https://www.postgresql.org/docs/18/rangetypes.html#RANGETYPES-CONSTRAINT>
* PostgreSQL, `INSERT ... ON CONFLICT` ve dışlama kısıtları:
  <https://www.postgresql.org/docs/18/sql-insert.html#SQL-ON-CONFLICT>
* `btree_gist`: <https://www.postgresql.org/docs/18/btree-gist.html>
* Güvenilir eklentiler: <https://www.postgresql.org/docs/18/sql-createextension.html>
* İlgili: ADR-0023 (şema ve roller), ADR-0028 (satır kilidi), ADR-0031 (slot modeli), ADR-0034 (genel model).

**Güncelleme (step-04.9, [ADR-0037](0037-dogrudan-aralik-tutmasi.md)):** doluluk tablosuna tutma satırları eklendi
(`V7`: tutan, kiralanan aralık, fiyat, bitiş; satır ya etkinliğin ya tutmanın). Yazan her işlem önce kesişen süresi geçmiş
tutmaları siler; program tutmaları `kind: HOLD` ile gösterir, `eventId` isteğe bağlı oldu.
