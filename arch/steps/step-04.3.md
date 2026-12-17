# step-04.3: Koltuk modeli: salon, koltuk satırı, bölüm fiyatı

Karar: [ADR-0031](../adr/0031-salon-koltuk-ve-fiyat-modeli.md)

## Bu adımda ne yaptık?

Etkinlikte bir mekân metni ve bir kapasite sayısı vardı; koltuk yoktu. step-04.4'te koltuk tutulacak, step-05'te
satılacak. Bu adımda event-service'te:

```text
event-service/src/main/java/.../event/
├── domain/
│   ├── Venue, Section, SeatRow, SectionCode     salon: bölümler, sıralar, sıradaki koltuk sayısı (değişmez)
│   ├── Money, SectionPrice                      fiyat: BigDecimal tutar ve para birimi, bölüm başına
│   └── EventSeat, SeatStatus                    etkinliğin bir koltuğu: bölüm, sıra, numara, durum
├── application/
│   ├── VenueCommands, VenueQueries, VenueService
│   └── port/out/EventSeatRepository             koltuklar etkinlik aggregate'inin dışında
├── adapter/out/persistence/
│   ├── VenueEntity, EventSeatEntity, PriceEmbeddable
│   └── EventSeatJpaRepository                   tek INSERT ... SELECT generate_series
└── adapter/in/web/VenueController               POST/GET /api/v1/venues
db/migration/V3__venue_and_seats.sql             tablolar ve eski verinin taşınması
```

1. **Salon ayrı.** Organizatör salonu bir kez tanımlar: bölümler (`A`, `BALKON`), sıralar (`1`, `2`), her sırada koltuk
   sayısı. Salon değişmez; koltuklar 1'den numaralanır.
2. **Etkinlik salona bağlanır.** `venue` ve `capacity` yerine `venueId` ve bölüm başına fiyat. Kapasite salonun koltuk
   sayısı. Salonda yalnızca sahibi (ve yönetici) etkinlik açar.
3. **Koltuklar yayınlanınca oluşur.** Etkinlik yayınlanınca salonun her koltuğu için bir `event_seat` satırı, hepsi
   `AVAILABLE`. 20.000 koltuk tek SQL cümlesi.
4. **Bölümün koltukları okunur.** `GET /api/v1/events/{id}/sections/{section}/seats`: fiyat ve koltuklar.
5. **v1 bilerek kırıldı.** İstemci yok; oasdiff 14 kırıcı değişiklik buldu.
6. **Eski etkinlikler taşındı.** Her birine kendi mekân adıyla tek bölümlü (`GENEL`) salon, kapasitesi kadar koltuk,
   fiyat 0 TRY.
7. **Tüm projeler.** Göç testi için Flyway, build-logic `ticketing.persistence` ile dört DB servisinin
   `integrationTest`'inde. Gateway'in veritabanı yok.

## Öğrenilecekler

* **Aggregate'ler kimlikle bağlanır.** `Event` salonu nesne olarak tutmaz, `VenueId` tutar. Etkinliği açarken iki
  aggregate'in kuralı (sahiplik, bölümler) uygulama katmanında birleşir: servis salonu okur, `Event.draft`'a verir.
* **Her şey aggregate'e girmez.** 20.000 koltuk etkinliğin içinde olsaydı her "ertele" komutu 20.000 satır yüklerdi.
  Koltuklar ayrı bir port; aynı işlemde yazılır (`Propagation.MANDATORY`).
* **Veriyi veritabanında üret.** `INSERT ... SELECT ... generate_series` Java'da 20.000 nesne kurmaz, 20.000 cümle
  göndermez; kimlikleri `uuidv7()` üretir. JPQL bunu bilmez, yerel SQL. Test tek cümle olduğunu sayar.
* **Para `double` değildir.** `Money`: `BigDecimal` ve `Currency`; kuruş hanesi para biriminden (`JPY` 0, `TRY` 2).
  `10.5` → `10.50`; `10.001 TRY` reddedilir, yuvarlanmaz.
* **Tembel koleksiyon, N+1 ve `@BatchSize`.** Fiyatlar etkinliğin tembel koleksiyonu. 101 etkinliklik sayfada her
  birinin fiyatı ayrı okunsaydı 102 sorgu. `@BatchSize(size = 128)` sayfanın tüm fiyatlarını tek `IN` sorgusuyla okur.
  `join fetch` sayfalamayla birlikte kullanılmaz: Hibernate sınırı bellekte uygular.
* **Tembel koleksiyon oturum ister.** Adapter domain nesnesini kurarken fiyatlara dokunur; oturum kapalıysa
  `LazyInitializationException`. Okumalar adapter'da `@Transactional(readOnly = true)`.
* **Göç testi eski veriyle.** `VenueMigrationIT` kendi PostgreSQL'inde Flyway'i `target("2")` ile durdurur, eski şemaya
  satır yazar, sonra V3'ü koşar. Uygulamanın şeması değil, taşınan veri test edilir.
* **PostgreSQL'de DDL işlemsel.** Göç ortasında hata verirse yeni tablolar da geri alınır. Test bunu `capacity` 20.001
  olan etkinlikle gösterir.
* **Genişlet, taşı, daralt.** Sıfır kesintili dağıtımda eski sütun aynı göçte silinmez (ADR-0031). Burada üretim yok,
  tek adım.
* **Kırıcı değişiklik bilerek.** oasdiff kırıcı değişikliği bulur; karar insanındır (ADR-0020). İstemci olsaydı v2 ve
  `Deprecation` başlığı (RFC 9745).

## Kendin dene

Altyapıyı açın; step-04.2'deki veritabanı duruyorsa V3 eski etkinlikleri taşır:

```powershell
docker compose up -d --wait postgres keycloak redis
cd event-service; ./gradlew bootJar
java -jar build/libs/event-service-0.0.1-SNAPSHOT.jar --spring.profiles.active=local
```

```text
Migrating schema "event" to version "3 - venue and seats"
Successfully applied 1 migration to schema "event", now at version v3 (execution time 00:00.605s)
```

İkinci terminalde, deponun kökünde (orhan ve zeynep organizatör, ayse müşteri):

```powershell
function Get-Token($user) { (Invoke-RestMethod -Method Post -Uri http://localhost:8180/realms/ticketing/protocol/openid-connect/token `
  -Body @{ grant_type = 'password'; client_id = 'ticketing-dev-cli'; username = $user; password = 'test' }).access_token }
function Show($r) { [Text.Encoding]::UTF8.GetString($r.RawContentStream.ToArray()) }
function Auth($user) { @{ Authorization = "Bearer $(Get-Token $user)"; 'Content-Type' = 'application/json'; 'Accept-Language' = 'tr' } }
function Call($method, $path, $headers, $body) {
  $p = @{ Method = $method; Uri = "http://localhost:8081$path"; Headers = $headers; SkipHttpErrorCheck = $true }
  if ($body) { $p.Body = [Text.Encoding]::UTF8.GetBytes($body) }
  $r = Invoke-WebRequest @p; "$($r.StatusCode) $(Show $r)" }
$orhan = Auth 'orhan'; $zeynep = Auth 'zeynep'; $ayse = Auth 'ayse'
```

**1. Eski veri taşındı.**

```powershell
docker compose exec -T postgres psql -U event -d ticketing -c "select e.status, v.name, (select count(*) from event.event_seat s where s.event_id = e.id) as seats, p.amount, p.currency from event.event e join event.venue v on v.id = e.venue_id join event.event_price p on p.event_id = e.id"
```

```text
  status   |     name     | seats | amount | currency
-----------+--------------+-------+--------+----------
 PUBLISHED | Ankara Arena |   500 |   0.00 | TRY
 CANCELLED | Ankara Arena |   500 |   0.00 | TRY
```

Kapasitesi 500 olan iki etkinlik: her birine kendi salonu, 500 koltuk, fiyat 0 TRY.

**2. Salon.**

```powershell
$venue = Call Post /api/v1/venues $orhan '{"name":"Kadıköy Sahnesi","sections":[{"code":"A","rows":[{"label":"1","seats":10},{"label":"2","seats":10}]},{"code":"BALKON","rows":[{"label":"1","seats":5}]}]}'
$venue; $venueId = ($venue.Substring(4) | ConvertFrom-Json).id
```

```text
201 {"id":"01a281be-9d57-...","ownerId":"2fd36ce7-...","name":"Kadıköy Sahnesi","seats":25,"sections":[{"code":"A","seats":20,"rows":[...]},{"code":"BALKON","seats":5,"rows":[...]}]}
```

**3. Etkinlik, bölüm başına fiyat.**

```powershell
$start = (Get-Date).ToUniversalTime().AddDays(30).ToString('yyyy-MM-ddTHH:00:00Z')
$event = Call Post /api/v1/events $orhan "{`"name`":`"Caz Gecesi`",`"venueId`":`"$venueId`",`"startsAt`":`"$start`",`"prices`":[{`"section`":`"A`",`"amount`":750.5,`"currency`":`"TRY`"},{`"section`":`"BALKON`",`"amount`":400,`"currency`":`"TRY`"}]}"
$event; $eventId = ($event.Substring(4) | ConvertFrom-Json).id
```

```text
201 {...,"venueId":"01a281be-9d57-...","prices":[{"section":"A","price":{"amount":750.50,"currency":"TRY"}},{"section":"BALKON","price":{"amount":400.00,"currency":"TRY"}}],"status":"DRAFT","version":0}
```

`750.5` → `750.50`: tutar para biriminin hanesine göre.

**4. Taslağın koltuğu yok.**

```powershell
Call Get "/api/v1/events/$eventId/sections/BALKON/seats" $ayse
Call Get "/api/v1/events/$eventId/sections/BALKON/seats" $orhan
```

```text
404 {"detail":"Etkinlik bulunamadı: 01a281be-9d95-...","errorCode":"EVT-BUS-0001",...}
409 {"detail":"Taslak etkinliğin koltukları yok; koltuklar etkinlik yayınlanınca oluşur.","errorCode":"EVT-BUS-0008",...}
```

Müşteri taslağı hiç görmez (404, step-02.3); sahibi görür ama koltuk yok (409).

**5. Yayınla: koltuklar oluşur.**

```powershell
Call Post "/api/v1/events/$eventId/publish" $orhan
Call Get "/api/v1/events/$eventId/sections/BALKON/seats" $ayse
```

```text
200 {"section":"BALKON","price":{"amount":400.00,"currency":"TRY"},"seats":[{"id":"01a281be-9e03-74ce-...","row":"1","number":1,"status":"AVAILABLE"},
    {"id":"01a281be-9e03-74e8-...","row":"1","number":2,"status":"AVAILABLE"}, ... 5 koltuk]}
```

Kimlikler UUID v7: aynı milisaniyede (`9e03`) üretildi, artan sırada.

```powershell
docker compose exec -T postgres psql -U event -d ticketing -c "select section, count(*) from event.event_seat where event_id = '$eventId' group by section order by section"
```

```text
 section | count
---------+-------
 A       |    20
 BALKON  |     5
```

**6. Başkasının salonu, geçersiz tutar.**

```powershell
Call Post /api/v1/events $zeynep "{`"name`":`"Başka`",`"venueId`":`"$venueId`",`"startsAt`":`"$start`",`"prices`":[{`"section`":`"A`",`"amount`":1,`"currency`":`"TRY`"},{`"section`":`"BALKON`",`"amount`":1,`"currency`":`"TRY`"}]}"
Call Post /api/v1/events $orhan "{`"name`":`"Eksik`",`"venueId`":`"$venueId`",`"startsAt`":`"$start`",`"prices`":[{`"section`":`"A`",`"amount`":10.001,`"currency`":`"TRY`"}]}"
```

```text
403 {"detail":"Bu salonda yalnızca sahibi etkinlik açabilir.","errorCode":"EVT-BUS-0007",...}
400 {"detail":"Geçersiz tutar: 10.001","errorCode":"EVT-VAL-0014",...}
```

`10.001 TRY` yuvarlanmaz, reddedilir. BALKON'un fiyatı da eksik, ama ilk hata tutar: `Money` istek okunurken kurulur.

**Bozma denemeleri.** Her biri ayrı ayrı yapıldı ve geri alındı:

| Bozulan | Kırılan test | Mesaj |
|---|---|---|
| `EventEntity`'den `@BatchSize` | `EventQueryCountIT.listingRunsTwoQueriesWhateverThePageSize` | `[limit=1]` 3 sorgu, beklenen 2: sayfa (limit + 1 satır) ve her etkinliğin fiyatı ayrı |
| `Event.draft`'tan `venue.requireUsableBy` | `EventTest$Pricing.onlyTheOwnerOfTheVenueOpensEventsInIt`, `EventServiceTest.theVenueMustExistAndBelongToTheOrganizer` | 403 yerine başka bir hata ya da hiç hata yok |
| `EventService.publish`'ten `eventSeats.createFor` | `EventServiceTest.publishingCreatesTheSeatsFromTheVenue` | Koltuk listesi `[]` |
| `V3`'teki `raise exception` | `VenueMigrationIT.anEventLargerThanTheLimitStopsTheMigration` | Göç durmadı |

## Alıştırmalar

1. **`@BatchSize` olmadan.** `EventEntity`'deki `@BatchSize`'ı kaldırın. Hangi test kırılır, kaç sorgu görüyor?
   `join fetch` ile yazın; Hibernate hangi uyarıyı loglar (`HHH90003004`)?
2. **Koltuk başına Java.** `createFor`'u her koltuk için `save` ile yazın. 20.000 koltukta kaç cümle, ne kadar sürer?
   `hibernate.jdbc.batch_size` neyi değiştirir; kimlik veritabanında üretilirken neden yetmez?
3. **Bölüm fiyatı yetmezse.** Kısıtlı görüşlü sıralar daha ucuz olsun. Fiyat nereye girer: sıraya mı, koltuğa mı,
   etkinliğe "fiyat kuralı" olarak mı? `event_seat`'e `price` sütunu eklemenin bedeli ne?
4. **Genişlet, taşı, daralt.** `V3`'ü iki göçe bölün: önce yeni tablolar ve boş olabilen `venue_id`, `venue` ve
   `capacity` kalsın; sonra daraltma. Arada çalışan eski sürüm etkinlik açarsa ne olur?
5. **Salon listesi.** Organizatör kendi salonlarını listelesin (`GET /api/v1/venues?mine`). step-02.3'teki imleçli
   sayfalama burada da gerekir mi?
