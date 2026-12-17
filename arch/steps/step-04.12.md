# step-04.12: Havuzdan adet

Karar: [ADR-0040](../adr/0040-havuzdan-adet.md) · Genel model: [ADR-0034](../adr/0034-genel-rezervasyon-modeli.md)

## Bu adımda ne yaptık?

Üçüncü ayırma türü: müşteri numarasız bir havuzdan N tane yer tutar. Ayakta konser alanında 4 bilet, yoga dersinde 2
yer. Kural "tutulanların toplamı ≤ kapasite". Slot tutması gibi Redis'te, 10 dakikada kendiliğinden kalkar; Redis
kapalıyken tabloya düşer.

```text
inventory-service/src/main/resources/db/migration/V9__standing_section_and_pool.sql   ayakta satır, event_pool, pool_hold
domain/Section.java (standing, capacity)                      bölüm ya sıralardan oluşur ya kapasitesi vardır
domain/QuantityHold.java, domain/Pool.java                    tutma (1-10 adet) ve havuzun durumu
application/service/QuantityHoldService.java                  tut, bırak, boş yer; işlemsiz
application/service/ExpiredHoldService.java                   süresi geçen aralık ve adet tutmalarını siler
adapter/out/redis/RedisQuantityHoldStore.java                 Lua: süresi geçenleri düş, toplamı denetle, yaz
adapter/out/persistence/JdbcEventPoolRepository.java          havuz satırını kilitle, say, yaz
adapter/in/web/QuantityHoldController.java                    /api/v1/events/{id}/sections/{section}/...
infra/load-tests/.../SameQuantityHoldSimulation.java          20 yere 500 istek
```

1. **Ayakta bölüm:** kaynağın bölümü ya sıralardan oluşur ya yalnızca kapasitesi vardır (1-50.000; `INV-VAL-0031`),
   ikisi birden olmaz (`INV-VAL-0033`). Tribün numaralı, saha ayakta: aynı kaynakta, aynı fiyat listesinde.
2. **Havuz:** etkinlik yayınlanınca her ayakta bölüm için bir `event_pool` satırı (kapasite, satılan) oluşur.
3. **Tutma:** `POST .../sections/SAHA/holds` (`quantity`, 1-10; `INV-VAL-0032`). Yer yetmezse 409 `INV-BUS-0017`,
   hiçbir şey tutulmaz. Numaralı bölümde 409 `INV-BUS-0016`; ayakta bölümün slot listesi 409 `INV-BUS-0018`.
4. **Bırakma:** `DELETE .../sections/SAHA/holds/{holdId}`, tutan ya da ADMIN; başkası için 404 (`INV-BUS-0012`).
5. **Boş yer:** `GET .../sections/SAHA/availability`: kapasite − satılan − tutulan.
6. **Redis:** bölüm başına sıralı küme (üye `tutma:adet`, skor bitiş), sayaç ve tutma başına hash. Betik önce süresi
   geçenleri sayaçtan düşer, sonra `sayaç + istenen ≤ sınır` ise yazar.
7. **Redis kapalıyken:** `pool_hold` satırları. İşlem havuz satırını `for update` ile kilitler, süresi geçmemiş
   tutmaları sayar, yer varsa yazar.
8. **Temizlik:** zamanlanmış iş (`ExpiredHoldPurgeJob`) artık süresi geçen aralık **ve** adet tutmalarını siler.

## Öğrenilecekler

* **Toplam bir anahtar değildir.** Slotta kural tek anahtara bakar (`SET NX`). Adette kural bir toplama bakar: önce
  say, sonra yaz. İkisi arasına başka istek girerse ikisi de aynı boşluğu görür. Redis'te betik tek adımdır; tabloda
  havuz satırının kilidi sayım ile yazmayı sıraya sokar.
* **Kilit beklendikten sonra alt sorgu yenilenmez.** İlk sürüm kilidi ve sayımı tek cümlede yaptı:
  `select capacity - sold - (select sum(quantity) ...) from event_pool ... for update`. READ COMMITTED'da cümle anlık
  görüntüsünü başta alır. Kilidi bekleyen cümle, kilit açılınca yalnızca kilitlediği satırı yeniden okur (PostgreSQL
  belgesinde "EvalPlanQual"); alt sorgunun toplamı eski kalır. 20 yere 30 istekte 23 kazanan çıktı. Kilit bir cümle,
  sayım ayrı bir cümle olunca sayım yeni görüntüyü görür.
* **Sayaç süreyi bilmez.** Bir sayaç (`taken = taken + n`) hızlıdır, ama süresi geçen tutmayı ancak biri düşerse
  unutur. Sıralı küme bitiş sırasını tutar: betik her istekte yalnızca süresi geçenleri okur, sayaçtan düşer. Sayaç
  toplamı sabit zamanda verir, küme doğruluğu.
* **İki kez düşme.** Süresi geçip sayaçtan düşülmüş tutmayı sahibi sonradan bırakırsa sayaç ikinci kez düşmemeli; yoksa
  başkasının tuttuğu yer boş görünür. Bırakma betiği yalnızca üyeyi kümeden silebildiyse düşer.
* **Bildirim garanti değildir.** "Anahtarın süresi dolunca haber ver" (keyspace notification) bir kez gönderilir,
  dinleyen yoksa kaybolur. Doğruluğu bir bildirime bağlamak yeri sonsuza dek tutabilirdi.
* **Kesin sözleşme kendi adımında.** ADR-0034'teki taslak tek bir `/holds` ucunda iki tür öneriyordu. Tutmanın anahtarı
  etkinlik ve bölüm olunca yol da öyle oldu: bırakma doğru havuza gider, gövde tek tür taşır.

## Kendin dene

Servis (`V9` uygulanır):

```bash
cd inventory-service && ./gradlew bootRun
```

Token'lar, numaralı A ve 20 kişilik ayakta SAHA bölümlü bir kaynak, yayınlanmış bir etkinlik:

```bash
token() { curl -s -d grant_type=password -d client_id=reservation-dev-cli -d username=$1 -d password=test \
  http://localhost:8180/realms/reservation/protocol/openid-connect/token | jq -r .access_token; }
ORHAN=$(token orhan); AYSE=$(token ayse); JOHN=$(token john)
API=http://localhost:8081/api/v1
RES=$(curl -s -H "Authorization: Bearer $ORHAN" -H 'Content-Type: application/json' $API/resources -d '{
  "name":"Arena","sections":[{"code":"A","rows":[{"label":"1","slots":10}]},{"code":"SAHA","capacity":20}]}' | jq -r .id)
FROM=$(date -u -d '+30 days' +%FT18:00:00Z); TO=$(date -u -d '+30 days' +%FT20:00:00Z)
EVENT=$(curl -s -H "Authorization: Bearer $ORHAN" -H 'Content-Type: application/json' $API/events -d "{
  \"name\":\"Konser\",\"resourceId\":\"$RES\",\"startsAt\":\"$FROM\",\"endsAt\":\"$TO\",
  \"prices\":[{\"section\":\"A\",\"amount\":750,\"currency\":\"TRY\"},{\"section\":\"SAHA\",\"amount\":300,\"currency\":\"TRY\"}]}" | jq -r .id)
curl -s -o /dev/null -w '%{http_code}\n' -X POST -H "Authorization: Bearer $ORHAN" $API/events/$EVENT/publish
```

Ayşe 10, John 8 yer tutar; John 3 daha ister, 2 kaldığı söylenir:

```bash
hold() { curl -s -w ' %{http_code}\n' -H "Authorization: Bearer $1" -H 'Content-Type: application/json' \
  -H 'Accept-Language: tr' $API/events/$EVENT/sections/SAHA/holds -d "{\"quantity\":$2}"; }
hold $AYSE 10    # 201
hold $JOHN 8     # 201
hold $JOHN 3     # 409 INV-BUS-0017: "3 requested, 2 free" (John'un token'ındaki dil İngilizce)
curl -s -H "Authorization: Bearer $AYSE" $API/events/$EVENT/sections/SAHA/availability   # available 2
```

Redis'te ne var?

```bash
docker compose -f infra/compose.yaml exec redis redis-cli --no-auth-warning --user inventory --pass inventory \
  --scan --pattern "inventory:hold:{$EVENT}:pool:*"
```

### Kır ve gör

* **Betikteki süre temizliğini kaldır** (`EXPIRE` parçasının `ZREMRANGEBYSCORE` ve `DECRBY` satırları):
  `RedisQuantityHoldStoreIT`'te iki test düşer: süresi geçen tutma yeri bırakmaz (sayaç 10'da kalır).
* **Bırakma betiğinde `ZREM` koşulunu kaldır** (her zaman `DECRBY`): `releasingAnExpiredHoldDoesNotSubtractTwice`
  düşer; sayaç 2'ye iner, 5 yer fazla satılabilir.
* **Tablo yolunda kilit ve sayımı tek cümleye koy** (`select capacity - sold - (select sum ...) ... for update`):
  `QuantityHoldFallbackIT.thirtyRequestsForTwentyPlacesTwentyWin` 20 yere 23 kazanan görür. Bu adımın ilk sürümü
  böyleydi; IT yakaladı.

Ölçümler: [ADR-0040, Doğrulama](../adr/0040-havuzdan-adet.md#doğrulama).
