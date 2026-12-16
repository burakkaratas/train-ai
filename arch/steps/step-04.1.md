# step-04.1: Redis, servis başına ACL kullanıcısı ve anahtar öneki

Karar: [ADR-0029](../adr/0029-redis-servis-basina-acl.md)

## Bu adımda ne yaptık?

step-04 beş alt adıma bölündü: 04.1 Redis altyapısı, 04.2 hata kataloğunun Redis'teki önbelleği (L2) ve pub/sub,
04.3 koltuk modeli, 04.4 koltuk tutma (`SET NX PX`), 04.5 Gatling yük testi. Bu adım yalnızca altyapıyı kuruyor:
Redis 8.12 compose'da ve testlerde; veritabanı olan dört servis kendi ACL kullanıcısıyla bağlanıyor. Redis'i henüz
hiçbir iş kodu kullanmıyor.

```text
redis/start.sh                                             kullanıcılar, yetkiler, bellek ve kalıcılık ayarı
compose.yaml (redis)                                       Redis 8.12.2, localhost:6379
build-logic/src/main/kotlin/ticketing.redis.gradle.kts     Spring Data Redis ve Lettuce, dört serviste
platform-starter/src/main/java/.../redis/
├── RedisDefaultsEnvironmentPostProcessor                  bağlantı varsayılanları (ticketing.redis.namespace)
└── RedisNamespace                                         anahtar ve kanal adları: event:...
platform-starter/src/testFixtures/.../
├── TicketingRedis                                         testlerde Redis, aynı başlatma betiği
├── TicketingRedisContextCustomizerFactory                 her Spring testine kendiliğinden
└── AbstractRedisIsolationIT                               dört serviste: RedisIsolationIT
architecture-rules: REDIS_STAYS_IN_ITS_ADAPTER             Redis yalnızca adapter.out.redis'te
```

1. **Servis başına kullanıcı ve önek.** `event` kullanıcısı yalnızca `event:` ile başlayan anahtarlara ve kanallara
   erişir. Başka servisinkine her erişim `NOPERM`.
2. **Tehlikeli komutlar kapalı.** `FLUSHALL`, `KEYS`, `CONFIG`, `SELECT` ve benzerleri reddedilir. `default`
   kullanıcı kapalı: parolasız bağlantı hiçbir şey yapamaz.
3. **Bellek dolunca anahtar atılmaz** (`noeviction`); yazma hata verir. **Kalıcılık yok:** Redis yeniden başlayınca boş
   açılır. Her anahtarın süresi olmalı.
4. **Servis yalnızca önekini verir** (`ticketing.redis.namespace: event`). Kullanıcı, adres, süreler ve yerel parola
   platform-starter'dan.
5. **Testler gerçek Redis'e karşı.** Container yereldekiyle aynı imaj ve aynı başlatma betiğiyle açılır.
6. **Gateway'de değişen bir şey yok.** Redis'i step-12'de (rate limit) kullanacak; o zamana kadar bağlanmaz.

## Öğrenilecekler

* **Anahtar kalıbı `FLUSHALL`'ı durdurmaz.** ACL'in `~event:*` kuralı anahtar alan komutlara bakar. `FLUSHALL` anahtar
  almaz; kalıp onu engellemez. Bu yüzden tehlikeli kategorisi (`-@dangerous`) de kapatılır.
* **Kanallar ayrı.** Redis 7'den beri yeni kullanıcı hiçbir kanala erişemez (`resetchannels`). pub/sub için `&event:*`
  açıkça yazılmalı; step-04.2 bunu kullanacak.
* **Sağlık denetimi `INFO` ister.** `INFO` da tehlikeli kategorisinde. Kapalı kalsa `/actuator/health` hep `DOWN`
  olurdu; bozma denemesi bunu gösteriyor. Kural sırası önemli: önce `-@dangerous`, sonra `+info`.
* **Veritabanı numarası yalıtım değildir.** `SELECT 1` ile herkes başka numaraya geçer; Redis Cluster numaraları hiç
  desteklemez. Spring Data Redis de paylaşılan bağlantıda `select`'i Redis'e göndermeden reddeder; test bu yüzden ham
  komut gönderir, ACL'in reddettiği görülsün.
* **Bellek politikası veriye göre seçilir.** Önbellekte bellek dolunca eskiyi atmak doğaldır (`allkeys-lru`). Koltuk
  tutmasında değil: atılan tutma, aynı koltuğun iki kişiye satılması demek. `noeviction` hatayı görünür yapar.
* **Süre şart.** `noeviction`'da süresiz bir anahtar belleği kalıcı olarak doldurur. Her yazma bir süreyle
  (`SET ... EX`) yapılmalı.
* **Varsayılan süreler tehlikeli.** Lettuce bir komutu 60 saniye bekler. Redis takılırsa her istek bir dakika
  takılırdı. Platform 1 saniye veriyor; Redis kapalıyken sağlık denetimi yaklaşık 1 saniyede `DOWN` döner.
* **Tek betik.** Kullanıcılar, yetkiler ve bellek ayarları `redis/start.sh`'ta; compose ve Testcontainers aynı betiği
  çalıştırır (PostgreSQL'deki `postgres/init` gibi, ADR-0022).

## Kendin dene

Altyapıyı açın, event-service'i çalıştırın:

```powershell
docker compose up -d --wait postgres keycloak redis
cd event-service; ./gradlew bootRun
```

Başka bir terminalde, deponun kökünde:

```powershell
function Rcli { docker compose exec -T redis redis-cli --no-auth-warning @args }
```

**1. Servis kendi adıyla bağlı.**

```powershell
Rcli --user admin --pass admin client list
```

```text
id=8 addr=172.18.0.1:52210 ... name=event ... user=event ...
```

**2. Kendi öneki serbest, gerisi yasak.**

```powershell
Rcli --user event --pass event set event:demo merhaba EX 60
Rcli --user event --pass event get event:demo
Rcli --user event --pass event get booking:demo
Rcli --user event --pass event flushall
Rcli --user event --pass event keys '*'
```

```text
OK
merhaba
NOPERM No permissions to access a key
NOPERM User event has no permissions to run the 'flushall' command
NOPERM User event has no permissions to run the 'keys' command
```

**3. Redis kapalıyken sağlık denetimi.**

```powershell
docker compose stop redis
Measure-Command { curl.exe -s http://localhost:8081/actuator/health } | Select-Object TotalMilliseconds
curl.exe -s http://localhost:8081/actuator/health
docker compose start redis; Start-Sleep -Seconds 3
curl.exe -s http://localhost:8081/actuator/health
```

```text
TotalMilliseconds : 1191
{"groups":["liveness","readiness"],"status":"DOWN"}
{"groups":["liveness","readiness"],"status":"UP"}
```

Servis bir saniyede vazgeçti (yanıt kodu 503). Redis açılınca Lettuce kendiliğinden yeniden bağlanır.

**4. Kalıcılık yok.**

```powershell
Rcli --user event --pass event get event:demo
```

Boş: yeniden başlayan Redis boş açıldı. Koltuk tutmaları için bunun anlamı ADR-0029'da.

## Alıştırmalar

1. **Önek hatası.** `RedisNamespace` yerine elle `"events:x"` yazan bir kod düşünün. Redis ne der? Hata ne zaman
   görülür: derlerken mi, testte mi, üretimde mi?
2. **Veritabanı numarası.** `redis/start.sh`'ta `-select`'i kaldırın. `RedisIsolationIT` hangi testte kırılır? Bir
   servis `SELECT 1`'e geçebilseydi başka servisin anahtarlarını okuyabilir miydi? (İpucu: ACL numaraya bakmaz.)
3. **`volatile-lru`.** Bellek politikasını değiştirin ve `REDIS_MAXMEMORY=1mb` ile Redis'i başlatın. Süreli anahtarlarla
   belleği doldurun: ne kaybolur? `noeviction`'da ne olur?
4. **AOF.** `--appendonly yes --appendfsync everysec` ile başlatın ve bir volume bağlayın. 4. adımı yeniden deneyin.
   Hangi durumda son yazılar yine de kaybolur?
5. **Süre.** `spring.data.redis.timeout`'u kaldırın, Redis'i durdurun ve bir Redis komutu çalıştıran isteği ölçün.
   Neden sağlık denetimi değil de iş isteği daha uzun bekler? (İpucu: bağlanma süresi ile komut süresi farklı.)
