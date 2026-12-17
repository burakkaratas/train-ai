# step-04.4: Koltuk tutma: Redis'te tek Lua betiği, Redis kapalıyken tablo

Karar: [ADR-0032](../adr/0032-koltuk-tutma-redis-ve-tablo-yedegi.md)

## Bu adımda ne yaptık?

Kullanıcı koltuğu seçip ödemeye geçerken koltuk birkaç dakikalığına onun olmalı; vazgeçerse kendiliğinden boşa
çıkmalı. Bu adımda event-service'te:

```text
event-service/src/main/java/.../event/
├── domain/
│   ├── HoldId, SeatHold                    tutma: 1-10 koltuk, tekrarsız, bitiş; kim bırakabilir
│   ├── Event.requireHoldable               yalnızca yayınlanmış ve başlamamış etkinlikte
│   └── SeatStatus.HELD                     yazılmaz, okunurken hesaplanır
├── application/
│   ├── SeatHoldService                     sıra, Redis'e ulaşılamazsa tabloya düşme
│   └── port/out/SeatHoldStore              exception değil sonuç: Held, Taken, Unavailable
├── adapter/out/redis/RedisSeatHoldStore    iki Lua betiği (tut, bırak), HGETALL, MGET
├── adapter/out/persistence/                koşullu UPDATE; süreye göre HELD
└── adapter/in/web/SeatHoldController       POST/DELETE /api/v1/events/{id}/holds
db/migration/V4__seat_hold.sql              hold_id, hold_owner, held_until
```

1. **Hepsi ya da hiçbiri.** Bir istekte 1-10 koltuk. Biri tutulmuş ya da satılmışsa hiçbiri tutulmaz; 409 hangilerinin
   alındığını söyler.
2. **Tutmanın kimliği.** Yanıt kimliği ve bitişi döner; bırakma `DELETE .../holds/{id}`. Yalnızca tutan ve ADMIN
   bırakır; başkasının tutması 404.
3. **10 dakika.** `event.seat-hold.ttl`. Süre dolunca kimse bir şey yapmadan koltuk boşa çıkar.
4. **Listede `HELD`.** Bölümün koltuk listesi tutulan koltuğu gösterir, kimin tuttuğunu göstermez.
5. **Redis kapalıyken tabloda.** Aynı kural, koşullu bir `UPDATE` ile.
6. **Tüm projeler.** Redis adapter testleri için Spring Data Redis, build-logic `ticketing.redis` ile Redis kullanan dört
   servisin `integrationTest`'inde. Tutmanın kendisi event-service'te; booking-service onu step-05'te HTTP ile çağıracak.

## Öğrenilecekler

* **`SET NX PX`: yoksa yaz, süreyle.** Tek koltuk için tek komut yeter, atomiktir. Dört koltuk dört komut olurdu:
  üçüncüde takılan istek ilk ikisini geri almak zorunda kalır, o arada o ikisini isteyen haksız yere geri çevrilir.
* **Lua betiği bölünmez.** Redis betiği tek seferde çalıştırır, araya başka komut girmez. Betik önce bütün anahtarlara
  bakar, sonra hepsini yazar: `SET NX PX`'in çok anahtarlı hâli. Bozma denemesi: denetim kalkınca aynı koltuğa 50
  isteğin 50'si de "tuttu".
* **Hash tag.** `event:hold:{etkinlik}:...`: Redis Cluster yuvayı yalnızca süslü parantez içinden hesaplar. Bir
  etkinliğin bütün anahtarları aynı düğümde olur; çok anahtarlı betik ve `MGET` Cluster'da ancak böyle çalışır.
* **Değeri denetle, sonra sil.** Bırakma, anahtar hâlâ bu tutmanın kimliğini taşıyorsa siler. Süresi dolup başkasınca
  tutulmuş koltuğu eski sahibi bırakamaz. (Redis 8.4+ tek anahtar için `DELEX key IFEQ value`.)
* **Port exception değil sonuç döner.** Projede yalnızca platformun dört exception türü fırlatılır (ADR-0016) ve uygulama
  katmanı Redis'in türlerini bilmez (ADR-0029). Adapter `DataAccessException`'ı yakalar, `Unavailable` döner; use case
  `switch` ile karar verir. `sealed` arayüz derleyiciye bütün durumların ele alındığını denetletir.
* **Koşullu `UPDATE` yarışı veritabanına bırakır.** `WHERE status = 'AVAILABLE' and (held_until is null or held_until
  <= now)`. İkinci `UPDATE` satır kilidinde bekler, ilki bitince satırın yeni hâline bakar, yazmaz. Yazılan satır sayısı
  az ise 409; exception işlemi geri alır. Bozma denemesi: 409 yerine başarı dönülünce 20 eşzamanlı istekten ikisi aynı
  koltuğu "tuttu". Önceki okuma (koltuk boş mu?) yarışı önlemez; koşul `UPDATE`'in içinde olmalı.
* **Süreyi okurken denetle.** `HELD` tabloya yazılmaz, `held_until > now` ile hesaplanır. Temizleyen bir zamanlayıcı
  gerekmez; bir sonraki tutma eski değerin üstüne yazar.
* **Tutma bir kira, kilit değil.** Süresi dolabilir, Redis yeniden başlarsa kaybolabilir (kalıcılık yok). Ağ bölünmesinde
  aynı koltuk iki yerde tutulabilir. Son söz tablonun: satış (step-05) satırı kilitleyip `AVAILABLE`'dan `SOLD`'a geçirir.
* **Saniyenin altı.** Redis milisaniye saklar; bitiş baştan milisaniyeye kesilir. Kesilmeseydi Redis'ten okunan tutma
  yazılandan farklı olurdu (test bunu yakaladı).
* **Testte "Redis kapalı".** Paylaşılan Redis container'ı durdurulmaz, başka testler onu kullanıyor. `UnreachableRedis`
  gerçek adapter'ı kimsenin dinlemediği bir porta bağlar. Bağlantı fabrikası bean olarak verilmez: context'te ikinci
  bir `RedisConnectionFactory` olsaydı Spring Boot kendisininkini kurmaz, uygulamanın bütün Redis'i ölü porta bağlanırdı.
* **Enum'a değer eklemek kırıcıdır.** oasdiff yanıttaki `status`'e `HELD` eklenmesini kırıcı saydı
  (`response-property-enum-value-added`): eski sözleşmeyle yazılmış istemci bu değeri beklemez.
* **Dil profilden.** Demoda john'a gelen hatalar İngilizce, `Accept-Language: tr` gönderilse de: john'un Keycloak
  profilindeki dil `en`, profil başlıktan önce gelir (ADR-0017).

## Kendin dene

Altyapıyı açın, event-service'i çalıştırın:

```powershell
docker compose up -d --wait postgres keycloak redis
cd event-service; ./gradlew bootJar
java -jar build/libs/event-service-0.0.1-SNAPSHOT.jar --spring.profiles.active=local
```

```text
Migrating schema "event" to version "4 - seat hold"
```

İkinci terminalde, deponun kökünde (orhan organizatör; ayşe ve john müşteri):

```powershell
function Get-Token($user) { (Invoke-RestMethod -Method Post -Uri http://localhost:8180/realms/ticketing/protocol/openid-connect/token `
  -Body @{ grant_type = 'password'; client_id = 'ticketing-dev-cli'; username = $user; password = 'test' }).access_token }
function Show($r) { [Text.Encoding]::UTF8.GetString($r.RawContentStream.ToArray()) }
function Auth($user) { @{ Authorization = "Bearer $(Get-Token $user)"; 'Content-Type' = 'application/json'; 'Accept-Language' = 'tr' } }
function Call($method, $path, $headers, $body) {
  $p = @{ Method = $method; Uri = "http://localhost:8081$path"; Headers = $headers; SkipHttpErrorCheck = $true }
  if ($body) { $p.Body = [Text.Encoding]::UTF8.GetBytes($body) }
  $r = Invoke-WebRequest @p; "$($r.StatusCode) $(Show $r)" }
function Rcli { docker compose exec -T redis redis-cli --no-auth-warning --user event --pass event @args }
function Seats { ((Call Get "/api/v1/events/$eventId/sections/A/seats" $ayse).Substring(4) | ConvertFrom-Json).seats }
function Statuses { (Seats | ForEach-Object { "$($_.number):$($_.status)" }) -join ' ' }
function Hold($who, $ids) { Call Post "/api/v1/events/$eventId/holds" $who (@{ seatIds = @($ids) } | ConvertTo-Json) }
$orhan = Auth 'orhan'; $ayse = Auth 'ayse'; $john = Auth 'john'
```

**1. Dört koltuklu bir etkinlik.**

```powershell
$venue = Call Post /api/v1/venues $orhan '{"name":"Küçük Sahne","sections":[{"code":"A","rows":[{"label":"1","seats":4}]}]}'
$venueId = ($venue.Substring(4) | ConvertFrom-Json).id
$start = (Get-Date).ToUniversalTime().AddDays(30).ToString('yyyy-MM-ddTHH:00:00Z')
$event = Call Post /api/v1/events $orhan "{`"name`":`"Oda Konseri`",`"venueId`":`"$venueId`",`"startsAt`":`"$start`",`"prices`":[{`"section`":`"A`",`"amount`":200,`"currency`":`"TRY`"}]}"
$eventId = ($event.Substring(4) | ConvertFrom-Json).id
Call Post "/api/v1/events/$eventId/publish" $orhan | Out-Null
$s = Seats | ForEach-Object { $_.id }
```

**2. Ayşe 1. ve 2. koltuğu tutar; Redis'te ne var?**

```powershell
$hold = Hold $ayse @($s[0], $s[1]); $hold
$holdId = ($hold.Substring(4) | ConvertFrom-Json).id
Rcli get "event:hold:{$eventId}:seat:$($s[0])"
Rcli pttl "event:hold:{$eventId}:seat:$($s[0])"
Rcli hgetall "event:hold:{$eventId}:$holdId"
Statuses
```

```text
201 {"id":"01a28293-0b91-...","eventId":"01a28293-09bd-...","seatIds":["01a28293-0afc-...","01a28293-0afe-..."],"expiresAt":"2026-12-17T06:06:44.561Z"}
01a28293-0b91-7858-aaed-5d2a907edab5
598961
holder
48981331-7420-4e49-b165-4a75e3b5047d
seats
01a28293-0afc-...,01a28293-0afe-...
expiresAt
1797487604561
1:HELD 2:HELD 3:AVAILABLE 4:AVAILABLE
```

Koltuğun anahtarı tutmanın kimliğini taşıyor, 10 dakikadan (600.000 ms) geri sayıyor. Tabloya bir şey yazılmadı.

**3. John 2. ve 3. koltuğu ister.**

```powershell
Hold $john @($s[1], $s[2]); Statuses
```

```text
409 {"detail":"Seat already held or sold: 01a28293-0afe-...","errorCode":"EVT-BUS-0011",...}
1:HELD 2:HELD 3:AVAILABLE 4:AVAILABLE
```

Hepsi ya da hiçbiri: 3. koltuk da tutulmadı. Mesaj İngilizce: john'un profil dili `en`, başlıktan önce gelir.

**4. Bırakma: başkası bırakamaz.**

```powershell
Call Delete "/api/v1/events/$eventId/holds/$holdId" $john
Call Delete "/api/v1/events/$eventId/holds/$holdId" $ayse
Statuses
```

```text
404 {"detail":"Hold not found: 01a28293-0b91-...","errorCode":"EVT-BUS-0012",...}
204
1:AVAILABLE 2:AVAILABLE 3:AVAILABLE 4:AVAILABLE
```

**5. Aynı koltuğa 20 istek aynı anda.**

```powershell
$token = $ayse.Authorization; $seat4 = $s[3]; $ev = $eventId
1..20 | ForEach-Object -Parallel {
  (Invoke-WebRequest -Method Post -Uri "http://localhost:8081/api/v1/events/$using:ev/holds" -SkipHttpErrorCheck `
    -Headers @{ Authorization = $using:token; 'Content-Type' = 'application/json' } -Body "{`"seatIds`":[`"$using:seat4`"]}").StatusCode
} -ThrottleLimit 20 | Group-Object | ForEach-Object { "$($_.Name) x $($_.Count)" }
```

```text
201 x 1
409 x 19
```

**6. Redis kapalı: tutma tabloya.**

```powershell
docker compose stop redis
$sw = [Diagnostics.Stopwatch]::StartNew(); $hold = Hold $ayse @($s[0]); $hold; "süre: $($sw.ElapsedMilliseconds) ms"
$holdId = ($hold.Substring(4) | ConvertFrom-Json).id
docker compose exec -T postgres psql -U event -d ticketing -c "select number, hold_id is not null as held, held_until > now() as valid from event.event_seat where event_id = '$eventId' order by number"
Statuses
Hold $john @($s[0])
```

```text
201 {"id":"01a28293-1b21-...","seatIds":["01a28293-0afc-..."],"expiresAt":"2026-12-17T06:06:48.545Z"}
süre: 1057 ms
 number | held | valid
--------+------+-------
      1 | t    | t
      2 | f    |
      3 | f    |
      4 | f    |
1:HELD 2:AVAILABLE 3:AVAILABLE 4:AVAILABLE
409 {"detail":"Seat already held or sold: 01a28293-0afc-...","errorCode":"EVT-BUS-0011",...}
```

İstek 1 saniye sürdü: Redis'in komut süresi (ADR-0029) doldu, sonra tablo. Uygulamanın logu:

```text
WARN ... RedisSeatHoldStore : Seat hold not written to Redis: Redis command timed out
WARN ... SeatHoldService    : Seat hold store unavailable, holding 1 seat(s) in the database
WARN ... EventService       : Seat hold store unavailable, listing seats without their holds
```

Liste Redis'e ulaşamadı ama tablodaki tutmayı gösterdi.

**7. Redis döndü: tablodaki tutma hâlâ geçerli.**

```powershell
docker compose start redis; Start-Sleep -Seconds 5
Hold $john @($s[0])
Call Delete "/api/v1/events/$eventId/holds/$holdId" $ayse
Statuses
```

```text
409 {"detail":"Seat already held or sold: 01a28293-0afc-...","errorCode":"EVT-BUS-0011",...}
204
1:AVAILABLE 2:AVAILABLE 3:AVAILABLE 4:AVAILABLE
```

Redis tablodaki tutmayı bilmez; tutmadan önce tablo okunur, john yine 409 alır. Bırakma Redis'te bulamayınca tabloya
bakar.

**Bozma denemeleri.** Her biri ayrı ayrı yapıldı ve geri alındı:

| Bozulan | Kırılan test | Mesaj |
|---|---|---|
| Tutma betiğinde `EXISTS` denetimi (`if false then`) | `RedisSeatHoldStoreIT.fiftyRequestsForOneSeatOneWins`, `oneTakenSeatWritesNothing` | 50 isteğin 50'si tuttu; tutulmuş koltuk varken `Held` |
| Bırakma betiğinde değer denetimi (`if true then`) | `RedisSeatHoldStoreIT.releasingAnOldHoldLeavesTheNewHolderAlone` | Eski tutmanın sahibi yeni sahibin koltuğunu sildi (`null`) |
| `UPDATE`'in süre koşulu (`... or true`) | `JpaSeatHoldIT.aHeldSeatIsNotHeldAgainUntilItExpires`, `twoHoldsOfTheSameSeatAtOnceOneWins` | Tutulmuş koltuk yeniden tutuldu; iki işlem de kazandı |
| Eksik yazılan tutmada 409 yerine başarı | `SeatHoldFallbackIT.twentyRequestsForOneSeatOneWins` | `[201, 201]`: 20 istekten ikisi aynı koltuğu tuttu |

## Alıştırmalar

1. **Tek koltuk, düz komut.** `RedisSeatHoldStore.hold`'u yalnızca tek koltuk için `opsForValue().setIfAbsent(key,
   value, ttl)` ile yazın. Gönderilen Redis komutu ne (`MONITOR` admin kullanıcısıyla)? Dört koltuk için bunu
   döngüde yaparsanız hangi test kırılır?
2. **Uzatma.** Ödeme sayfasında kullanıcı "5 dakika daha" isteyebilsin: `POST .../holds/{id}/extend`. Betik hangi
   anahtarların `PEXPIRE`'ını değiştirir; süresi dolmuş bir tutma uzatılabilir mi? Tabloda ne değişir?
3. **Kullanıcı başına sınır.** Bir kullanıcı aynı etkinlikte en çok 10 koltuk tutabilsin (toplamda, birkaç tutmayla).
   Sayacı nerede tutarsınız; betiğe hangi anahtarı eklersiniz; hash tag yeter mi?
4. **Devre kesici.** Redis kapalıyken her istek 1 saniye bekledi. Resilience4j `CircuitBreaker` ile ilk birkaç hatadan
   sonra Redis'i hiç denemeyin. Hangi süre sonra yeniden denenir; liste ve bırakma da aynı devreyi mi kullanmalı?
5. **`x-extensible-enum`.** `SeatStatus`'ü OpenAPI'de genişleyebilir enum olarak işaretleyin. oasdiff ne der? Üretilen
   bir istemci (ör. openapi-generator) bilinmeyen değerle ne yapar?
