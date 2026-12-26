---
status: "accepted"
date: 2026-12-17
decision-makers: [proje ekibi]
---

# Doğrudan aralık tutması: kiralama koşulları, aynı doluluk tablosu, süresi geçen tutmanın temizliği

## Bağlam ve Problem

ADR-0036 zaman aralığının ilk yarısını kurdu: kaynak, etkinliğin sonu, tek doluluk tablosu ve dışlama kısıtı. Bu adım
ikinci yarısını kurar: müşteri **kaynağın kendisini** bir aralık için tutar (toplantı odası 14:00-16:00, stüdyo, kort).
Etkinlik yok. Slot tutması gibi geçicidir (ADR-0032): birkaç dakika içinde satışa (step-05) dönmezse kendiliğinden
kalkar.

Sorular:

* Hangi kaynak doğrudan kiralanır, hangi aralıklar istenebilir, fiyat nasıl hesaplanır?
* Slotu olmayan kaynak (toplantı odası) tanımlanabilir mi?
* Tutma nerede durur: Redis'te mi (slot tutması gibi), doluluk tablosunda mı?
* Süresi geçen tutma aralığı nasıl boşaltır? Dışlama kısıtı `now()` kullanamaz.
* Süre ayarı slot tutmasından ayrı mı?

## Karar Etkenleri

* Tutma ile etkinlik de, iki tutma da kesişmemeli; aynı anda gelen isteklerde de (ADR-0036'daki kural).
* Süresi geçen tutma aralığı kapatmamalı: süre dolduğu anda başka biri tutabilmeli.
* Fiyat tutma anında sabitlenmeli: satış, kaynağın ücreti sonradan değişse de bu fiyatla yapılır.
* Takvim düzeni: 14:07-15:53 gibi aralıklar odayı kullanılamaz boşluklara böler.
* Platform kuralı: eklenen her yetenek bütün servislere platform üzerinden gelir (zamanlanmış işler dahil).
* Yük testi: 500 kişi aynı saate basınca tablo yeter mi?

## Değerlendirilen Seçenekler

Kiralama modeli:

* **Saatlik ücret ve adım** (kaynakta isteğe bağlı kiralama koşulları: saatlik ücret, adım, en kısa ve en uzun süre)
* **Sabit paketler** (kaynakta tanımlı "1 saat 400 TRY, yarım gün 1500 TRY")
* **Serbest aralık, sabit fiyat** (her aralık aynı ücret)

Slotsuz kaynak:

* **İzinli; bölüm ya da kiralama koşulundan en az biri şart**
* **Her kaynakta en az bir bölüm** (oda için uydurma bir "1 kişilik" bölüm)
* **Ayrı kaynak türü** (`Room`, `Hall`)

Süresi geçen tutmanın temizliği:

* **Yazarken sil ve zamanlanmış temizlik** (yazan işlem kesişen süresi geçmiş tutmayı önce siler, okuyan göstermez,
  zamanlanmış iş arada siler)
* **Yalnızca zamanlanmış temizlik** (her dakika süresi geçenleri sil)
* **Kısıtı süreye bağla** (`expires_at` kısıtın içinde)
* **Tutma Redis'te** (anahtarın süresi Redis'te dolar)

Süre ayarı:

* **Tek ayar: `inventory.hold.ttl`** (slot ve aralık tutması aynı süre)
* **İki ayar** (`inventory.seat-hold.ttl`, `inventory.range-hold.ttl`)

## Karar

Seçilenler: **saatlik ücret ve adım**; **slotsuz kaynak izinli, bölüm ya da kiralama koşulu şart**; **yazarken sil ve
zamanlanmış temizlik**; **tek ayar `inventory.hold.ttl`**.

```http
POST /api/v1/resources
{"name": "Toplantı odası", "turnoverMinutes": 15,
 "rental": {"hourlyPrice": {"amount": 400, "currency": "TRY"}, "incrementMinutes": 30, "minMinutes": 60, "maxMinutes": 480}}

POST /api/v1/resources/{id}/holds            {"from": "2027-01-15T14:00:00Z", "to": "2027-01-15T16:00:00Z"}
201 Location: /api/v1/resources/{id}/holds/{holdId}
{"id": "...", "resourceId": "...", "from": "...", "to": "...", "price": {"amount": 800.00, "currency": "TRY"},
 "expiresAt": "..."}

DELETE /api/v1/resources/{id}/holds/{holdId}  204 (tutan ya da ADMIN)
```

* **Kiralama koşulları** (`RentalTerms`) kaynağın isteğe bağlı özelliği. Kaynak değişmez (ADR-0031): koşul sonradan
  değişmez, yazılmış tutmalar eskimez.
  * **Adım** 5 dakika ile 24 saat arası, tam dakika, günü tam böler (5, 10, 15, 30, 60, ... dakika; `INV-VAL-0027`).
  * **En kısa ve en uzun süre** adımın katı, `adım ≤ en kısa ≤ en uzun ≤ 31 gün` (`INV-VAL-0028`).
  * **Aralık** adıma hizalı (`INV-VAL-0029`), süresi sınırların içinde (`INV-VAL-0030`), gelecekte (`INV-VAL-0004`).
  * **Fiyat** süre × saatlik ücret, para biriminin kuruşuna yarım yukarı yuvarlanır (`JPY` tam sayıya).
* **Slotsuz kaynak** izinli, kiralama koşulu varsa. İkisi de yoksa 400 (`INV-VAL-0007`). Slotsuz kaynakta etkinlik
  açılmaz: 409 (`INV-BUS-0015`). Kiralama koşulu olmayan kaynak tutulmaz: 409 (`INV-BUS-0014`). İkisi birden olan
  kaynak (stüdyo: slotlu atölye de olur, saatlik kiralama da) iki yolu da açar; etkinlik ile tutma aynı kısıtla
  birbirini dışlar.
* **Tutma doluluk tablosunda**, etkinlikle aynı tabloda ve aynı dışlama kısıtında. Satır ya etkinliğin ya tutmanındır
  (`resource_occupancy_event_or_hold`). Tutma satırı tutanı, kiralanan aralığı (`booked`), fiyatı ve bitişi taşır.
  Kaplanan aralık (`period`) kiralanana hazırlık süresi eklenmiş hâlidir (`resource_occupancy_booked_within`).
* **Kesişme** etkinlikteki gibi: `insert ... on conflict do nothing`, 0 satır 409 (`INV-BUS-0013`, kaplanan aralıkla).
* **Bırakma** tutan ya da ADMIN; başkası için tutma "yok" (404 `INV-BUS-0012`, slot tutmasıyla aynı).
* **Program** (`GET .../schedule`) tutmayı `kind: HOLD` ile gösterir; tutanın kim olduğu görünmez. Süresi geçen tutma
  görünmez.
* **Süre** `inventory.hold.ttl` (10 dakika), slot ve aralık tutması için tek ayar. `inventory.seat-hold.ttl` yeniden
  adlandırıldı (henüz dağıtım yok).

### Ayrıntılar

**Neden saatlik ücret ve adım?** Toplantı odası, stüdyo ve kort saatle kiralanır. Adım takvimi düzenli tutar: 30
dakikalık adımda her rezervasyon :00 ya da :30'da başlar ve biter; 14:07-15:53 gibi aralıklar odayı kullanılamaz
boşluklara bölmez. Sabit paketler (yarım gün, tam gün) bir fiyat tablosu ister; "en kısa / en uzun" ve saatlik ücret
yaygın durumu tek satırla karşılar, paket indirimleri step-05'teki fiyatlandırmaya kalır. Sabit fiyat süreden
bağımsızdır; 1 saatle 8 saati aynı fiyata satar.

**Neden "adım" (`increment`), "slot" değil?** Takvim uygulamaları zaman ızgarasına sık sık "slot" der. Ama bu
sistemde slot, rezervasyonun tuttuğu birimin adıdır (step-04.10'da koltuk → slot, ADR-0038). Aynı sözcük iki şeyi
adlandırmasın diye ızgara `incrementMinutes`.

**Hizalama UTC'ye göre.** Adım günü tam böldüğünden hizalama her gün aynıdır, gece yarısından (UTC) başlar. Tam saat
farkıyla çalışan saat dilimlerinde (Türkiye UTC+3) yerel saatler de hizalıdır. Yarım saatlik farkta (Hindistan UTC+5:30) 60
dakikalık adım yerelde :30'a düşer; kaynağın saat dilimi gerekince eklenir (şimdilik tek ülke).

**Neden slotsuz kaynağa izin?** Toplantı odasının slotu satılmaz; uydurma "1 kişilik" bölüm slot listesinde,
etkinlik açmada ve programda yanlış bir şey söylerdi. Ayrı kaynak türü (`Room`, `Hall`) ise aynı kaynağın iki yolu
birden açmasını (stüdyo) engellerdi. Kural, kaynağın ne yapabildiğini alanlarından söyler: bölüm varsa etkinlik,
kiralama koşulu varsa tutma.

**Neden tablo, Redis değil?** Slot tutması Redis'te (ADR-0032), çünkü kural tek anahtara bakar: "bu slot boş mu?"
Aralıkta kural "kesişen başka aralık var mı?"; Redis'te sıralı küme ve Lua ile kurulabilirdi, ama etkinlikler tabloda.
Kural iki yerde olsaydı tutma ile etkinlik arasındaki kesişmeyi ikisi birlikte korumalıydı; iki ayrı sistem arasında
atomik bir denetim yok. Tek tabloda kısıt ikisini birden görür. Yük testi tablonun yettiğini gösterdi: 500 eşzamanlı istekte p95 909 ms (Doğrulama).

**Süresi geçen tutma neden sorun?** Dışlama kısıtının `WHERE` koşulu değişmez (`immutable`) olmalı; `now()` olamaz.
Kısıt, süresi geçmiş satırı da canlı sayar. Üç yol:

* *Yalnızca zamanlanmış temizlik:* iş her dakika çalışsa da tutma süresi dolduktan sonra bir dakikaya kadar aralığı
  kapatır. Kural "süre dolunca hemen boşalır" der.
* *Kısıtı süreye bağlamak:* kısıt bir anda (`now()`) karar veremez.
* *Yazarken sil:* yazan işlem, aynı kaynakta yeni aralıkla **kesişen**, süresi geçmiş tutmaları önce siler, sonra
  yazar; ikisi aynı işlemde. Okuyan (program, `findHold`) süresi geçeni göstermez. Süre dolduğu anda aralık boştur.

Seçilen üçüncüsü; zamanlanmış iş yalnızca tabloyu ve GiST indeksini ölü satırlardan temizler. Doğruluk işe bağlı
değil: iş hiç çalışmasa da kural tutar, yalnızca tablo şişer.

**Kilitlenme (deadlock) ve sıra.** İki istek aynı süresi geçmiş tutmaları farklı sırayla silerse birbirini bekleyebilir
(`40P01`, 500). Silme, satırları kimlik sırasıyla kilitler: `delete ... where id in (select id ... order by id for
update)`. Herkes aynı sırayla kilitlediğinden döngü kurulmaz. Sırasız sorgu da
pratikte aynı planla aynı sırada kilitler (deney kilitlenme üretemedi, Doğrulama); `order by` bunu plana bırakmaz. Kimlik UUID v7: sıra zamanla da uyumlu.

**Zamanlanmış işler platformda.** `platform-starter` `@EnableScheduling`'i bütün servislere açar
(`ReservationSchedulingAutoConfiguration`, `reservation.scheduling.enabled=false` ile kapanır). ArchUnit kuralı
(`SCHEDULED_JOBS_ARE_INBOUND_ADAPTERS`): `@Scheduled` metotlar yalnızca `adapter.in.scheduling` paketinde. Zamanlanmış
iş web controller'ı gibi bir giriş noktasıdır: tetiği (saat) bir use case çağrısına çevirir. İş her kopyada çalışır;
çağrılan use case aynı anda birkaç kez çalışsa da doğru kalmalı. Temizlik öyle (`delete where expires_at <= now`:
ikinci çalışan 0 satır siler). Tek kopyada çalışması gereken bir iş çıkarsa ShedLock eklenir.

**Web modellerinin adları tekil.** Kiralama ücreti için iç içe bir `PriceRequest` yazıldı; etkinliğin de bir
`PriceRequest`'i var. springdoc şemayı kısa adla adlandırdığından ikisi tek şemaya düştü ve sözleşmede etkinlik
fiyatının `section` alanı kayboldu. Derleme ve testler bunu görmedi; oasdiff uyardı. Kayıt `MoneyRequest` oldu ve
ArchUnit kuralı (`WEB_MODELS_HAVE_UNIQUE_NAMES`) bütün servislerde `adapter.in.web` kayıtlarının kısa adlarını tekil
tutar. `springdoc.use-fqn` (tam adlı şemalar) de seçenekti, ama sözleşmeyi `com.reservation...` adlarıyla doldururdu.

**Neden tek süre ayarı?** İki tutma da aynı soruyu yanıtlar: müşteri ödemeye kaç dakika içinde geçer? Ayrı ayar
gerektiren bir fark yok; gerekirse ikinci ayar geriye uyumlu eklenir.

**Fiyat tutmada.** `price_amount`, `price_currency` tutma satırında: satış (step-05) bu fiyatla yapılır. Kaynağın
koşulu değişmez olsa da fiyatın kaynağı tutmadır; ileride fiyat kuralları (indirim, yoğun saat) gelince değişmez.

## Sonuçlar

* İyi: tutma ile etkinlik tek kısıtta; kural bütün yazma yollarında, aynı anda gelen isteklerde de.
* İyi: süre dolduğu anda aralık boş; temizlik doğruluğun parçası değil.
* İyi: zamanlanmış işler bütün servislere platformdan gelir, yeri bir ArchUnit kuralıyla sabit.
* Kötü: yazan her işlem önce bir silme sorgusu çalıştırır (çoğunlukla 0 satır; indeksli).
* Kötü: hizalama UTC'de; yarım saatlik farklı ülkelerde yerel saatle uyuşmaz.
* Kötü: kaynak değişmez; kiralama koşulunu değiştirmek yeni kaynak ister (ADR-0031'deki karar).
* Kötü: `/api/v1/resources` yanıtı ve programın satırları büyüdü (`rental`, `kind`); program satırında `eventId` artık
  isteğe bağlı.

## Doğrulama

Ölçüldü (2026-12-17, PostgreSQL 18.7, yerel ve Testcontainers):

| Ne | Sonuç |
|---|---|
| inventory-service testleri | 169 birim + 135 IT, hepsi geçti (step-04.8: 146 + 123) |
| PIT (domain ve use case) | 171/171 mutasyon öldürüldü, satır kapsamı %99 (435/438) |
| architecture-rules, platform-starter, booking, payment, notification, api-gateway, load-tests | yeşil (yeni ArchUnit kuralları ve zamanlama bütün servislerde) |
| Uygulanmış göçler | değişmedi (`migrations-immutable.sh`, step-04.8'e göre) |
| oasdiff (step-04.8'e göre) | 4 kırıcı değişiklik: program satırında `eventId` ve `name` isteğe bağlı ve `null` olabilir (tutma satırı) |
| Yerel `V7` | uygulandı; 15 dakika hazırlıklı oda, 30 dakikalık adım |
| Elle: 14:00-16:00, 15:00-17:00, 16:00-17:00, 16:30-17:30 | 201 (800 TRY), 409 (`INV-BUS-0013`, 15:00-17:15), 409 (16:00-17:15), 201 (400 TRY) |
| Elle: 18:10-19:10, 18:00-18:30 | 400 `INV-VAL-0029`, 400 `INV-VAL-0030` |
| Elle: tutmanın süresi elle geçirildi, aynı saat yeniden | 201: süresi geçen satır aynı işlemde silindi |
| Elle: slotsuz odada etkinlik | 409 `INV-BUS-0015` |
| Yük testi (yerel, `SameRangeHoldSimulation`) | 500 eşzamanlı istek: 1 kazanan, 499 × 409, 0 hata; p95 909 ms, en uzun 949 ms; seyirci p95 641 ms; ısınmada 500 ayrı saat 201 |

Kır ve gör:

| Bozma | Sonuç |
|---|---|
| Yazarken silme kaldırıldı (`hold` içinde `purgeOverlapping`) | `RangeHoldApiIT`'te 2 test düştü: süresi geçen tutmanın yerine 409; süresi geçmiş tutmaların üstüne gelen 20 istekten hiçbiri kazanmadı |
| Silmedeki `order by id` kaldırıldı | 3 koşuda (15 tur, 20 eşzamanlı istek) kilitlenme olmadı: aynı plan satırları zaten aynı sırayla kilitliyor. Sıra, planın isteğe göre değişebildiği durumlar (farklı aralıklar, farklı indeks yolu) için bir güvence; deney bunu üretemedi |
| `MoneyRequest` yeniden `PriceRequest` | `WEB_MODELS_HAVE_UNIQUE_NAMES` build'i kırdı |
| `@Scheduled` metodu `adapter.in.web`'de | `SCHEDULED_JOBS_ARE_INBOUND_ADAPTERS` build'i kırdı |

## Daha Fazla Bilgi

* PostgreSQL, dışlama kısıtları ve `immutable` koşul:
  <https://www.postgresql.org/docs/18/sql-createtable.html#SQL-CREATETABLE-EXCLUDE>
* PostgreSQL, kilitlenme ve kilit sırası: <https://www.postgresql.org/docs/18/explicit-locking.html#LOCKING-DEADLOCKS>
* PostgreSQL, `SELECT ... FOR UPDATE` ve `ORDER BY`:
  <https://www.postgresql.org/docs/18/sql-select.html#SQL-FOR-UPDATE-SHARE>
* Spring, zamanlanmış görevler: <https://docs.spring.io/spring-framework/reference/integration/scheduling.html>
* Spring Boot, görev yürütme ve zamanlama: <https://docs.spring.io/spring-boot/reference/features/task-execution-and-scheduling.html>
* ShedLock (tek kopyada çalışan zamanlanmış iş): <https://github.com/lukas-krecan/ShedLock>
* İlgili: ADR-0031 (kaynak değişmez), ADR-0032 (slot tutması), ADR-0034 (genel model), ADR-0036 (doluluk tablosu).
* **Güncelleme (2026-12-26, #79):** `SameRangeHoldSimulation` ısınmadan sonra yarışın provasını yapar
  (`loadtest.rehearsals`, ısınma odasında ayrı saatlere aynı anda 500 istek); gerekçe ve ölçüm ADR-0033'ün notunda.
