# step-02.6: Hata kataloğu, servis belleğinde önbellek

Karar: [ADR-0027](../adr/0027-hata-katalogu-onbellek.md)

## Bu adımda ne yaptık?

step-02.5'te her hata yanıtı `error_message` tablosunu okuyordu. Artık tablonun tamamı servisin belleğinde, tek bir
kopyada (Caffeine). Kopya 30 saniyeden eskiyse okunduğunda arka planda yenileniyor; veritabanı kapalıysa son kopya
kalıyor.

```text
platform-starter/src/main/java/.../error/
├── catalog/CachingErrorMessageStore          tablonun bellekteki kopyası; yenileme, invalidate
└── admin/
    ├── ErrorMessageCacheProperties           ticketing.errors.cache.refresh (varsayılan 30s)
    └── TicketingErrorMessageAutoConfiguration önbellekli depo, Micrometer ölçümleri
platform-starter/src/test/.../catalog/CachingErrorMessageStoreTest   saat testin elinde, 7 test
platform-starter/src/testFixtures/.../AbstractErrorMessageOverrideIT yeni test: hata yanıtı önbellekten
build-logic/src/main/kotlin/ticketing.persistence.gradle.kts         Caffeine, veritabanı olan dört serviste
```

1. **Zincir:** katalog → önbellek → tablo; değişiklik yoksa dosya. Önbellek depoda (`ErrorMessageStore`), katalogdaki
   dil zinciri değişmedi.
2. **"Yok" da önbellekte.** Kopya tablonun tamamı olduğu için değişikliği olmayan kod da bellekten yanıtlanır. Hata
   yanıtlarının çoğu böyledir.
3. **Bu kopyadaki değişiklik hemen görünür.** API'den gelen `PUT` ve `DELETE` önce tabloya yazar, sonra kopyayı atar.
4. **Başka bir kopyadaki değişiklik en geç bir yenileme sonra görünür.** Başka bir servis kopyası ya da elle SQL
   böyledir. step-04'te Redis pub/sub ile anında görünecek.
5. **Ölçümler Actuator'da:** `cache.gets`, `cache.load`, `cache.size`; etiketi `cache=error-messages`.
6. **Gateway'de değişen bir şey yok.** Veritabanı yok, Caffeine de gelmiyor.

## Öğrenilecekler

* **Yenileme ile süre dolması farklı şeyler.** `expireAfterWrite` kopyayı atar; sonraki okuma tabloyu bekler.
  `refreshAfterWrite` kopyayı tutar; okuma eski kopyayı hemen alır, yenisi arka planda gelir. Veritabanı kapalıyken
  fark büyür: ilkinde her yanıt bağlantı havuzunun bekleme süresine (30 saniye) takılır, ikincisinde yanıt yine
  milisaniyeler içinde gelir.
* **Yenileme okunurken başlar.** Süre dolduktan sonraki ilk okuma eski kopyayı görür ve yenilemeyi başlatır. Kimse
  okumuyorsa tablo hiç sorgulanmaz. "Süreden eski" gerçekten eski demek: tam 30. saniyede yenileme yok, 31. saniyede
  var (birim testi ikisini de gösterir).
* **Yenileme başarısızsa eski kopya kalır.** Caffeine hatayı loglar ve yutar; ölçümde `cache.load{result=failure}` artar.
  Hatayı görmek için log ve ölçüm gerekir, kullanıcı fark etmez.
* **İlk yükleme beklenir.** Kopya yokken veritabanı kapalıysa hata çağırana gider. Katalog bu durumda da dosyaya düşer
  (step-02.5).
* **Yarış: yenileme ile değişiklik.** Yenileme tabloyu okumuş ama bitmemişken yönetici mesajı değiştirirse ne olur?
  Biten yenileme eski kopyayı geri koysaydı değişiklik kaybolurdu. Caffeine 3 bunu ayırt eder. Birim testi bu yarışı iki
  gerçek thread ve iki `CountDownLatch` ile kurar.
* **Test, kuralı yazmamalı.** İlk taslakta test, Caffeine builder'ını (`refreshAfterWrite`) kendisi veriyordu.
  Asıl kodda `expireAfterWrite` yazılsa testler yine geçerdi. Kural şimdi asıl kodda; test yalnızca saati (`Ticker`) ve
  yenilemeyi çalıştıran thread'i (`Executor`) verir. Bozma denemesinde `expireAfterWrite` üç testi kırıyor.
* **Spring Boot'un cache ölçümleri yalnızca `CacheManager` içindir.** Bu önbellek `@Cacheable` değil, doğrudan
  Caffeine. Ölçümler `CaffeineCacheMetrics.monitor(...)` ile elle bağlanır, istatistik de açılmalıdır (`recordStats`).
  Açılmazsa yalnızca `cache.size` görünür.
* **Bir hata yanıtı iki okuma.** `cache.gets` her yanıtta iki artar: başlık (`problem.title.404`) ve açıklama.

## Kendin dene

PostgreSQL ve Keycloak'ı açın. event-service'i ölçüm uç noktası açık çalıştırın; servislerde şimdilik yalnızca
`health` ve `info` açık:

```powershell
docker compose up -d --wait postgres keycloak
cd event-service; ./gradlew bootRun --args='--management.endpoints.web.exposure.include=health,info,metrics'
```

Başka bir terminalde yardımcılar (step-02.5'tekilerin üstüne iki tane):

```powershell
function Get-Token($user) { (Invoke-RestMethod -Method Post -Uri http://localhost:8180/realms/ticketing/protocol/openid-connect/token `
  -Body @{ grant_type = 'password'; client_id = 'ticketing-dev-cli'; username = $user; password = 'test' }).access_token }
function Show($r) { [Text.Encoding]::UTF8.GetString($r.RawContentStream.ToArray()) }
$admin = @{ Authorization = "Bearer $(Get-Token 'ada')" }
$orhan = @{ Authorization = "Bearer $(Get-Token 'orhan')" }
$missing = "http://localhost:8081/api/v1/events/0193f000-0000-7000-8000-000000000000"
function Detail { ((Show (Invoke-WebRequest -Uri $missing -Headers $orhan -SkipHttpErrorCheck)) | ConvertFrom-Json).detail }
function Anonymous { ((Show (Invoke-WebRequest -Uri http://localhost:8081/api/v1/admin/error-messages `
  -Headers @{ 'Accept-Language' = 'tr' } -SkipHttpErrorCheck)) | ConvertFrom-Json).detail }
function Gets($result) { (Invoke-RestMethod -Headers $admin `
  -Uri "http://localhost:8081/actuator/metrics/cache.gets?tag=cache:error-messages&tag=result:$result").measurements[0].value }
```

**1. İlk hata tabloyu okur, sonrakiler okumaz.**

```powershell
Detail; "hit=$(Gets hit) miss=$(Gets miss)"
```

```text
Etkinlik bulunamadı: 0193f000-0000-7000-8000-000000000000
hit=1 miss=1
```

Tek yanıtta bir kaçırma (kopya yoktu, tablo okundu) ve bir isabet var: başlık ve açıklama.

**2. Başka bir kopyanın değişikliği.** API'yi atlayıp SQL ile yazın, hemen isteyin:

```powershell
docker compose exec postgres psql -U event -d ticketing -c "insert into error_message (code, locale, message, updated_by) values ('EVT-BUS-0001', 'tr', '{0} kimlikli etkinlik yok (SQL).', gen_random_uuid())"
Detail; Detail; "hit=$(Gets hit) miss=$(Gets miss)"
```

```text
Etkinlik bulunamadı: 0193f000-0000-7000-8000-000000000000
Etkinlik bulunamadı: 0193f000-0000-7000-8000-000000000000
hit=5 miss=1
```

Yeni satır görünmüyor, kaçırma artmadı: yanıtlar bellekten.

**3. 30 saniye sonra.**

```powershell
Start-Sleep -Seconds 31; Detail; Start-Sleep -Milliseconds 500; Detail
```

```text
Etkinlik bulunamadı: 0193f000-0000-7000-8000-000000000000
0193f000-0000-7000-8000-000000000000 kimlikli etkinlik yok (SQL).
```

İlk okuma eski kopyayı aldı ve yenilemeyi başlattı, ikincisi yenisini gördü.

**4. Bu kopyadaki değişiklik beklemez.**

```powershell
Invoke-RestMethod -Method Put -Uri http://localhost:8081/api/v1/admin/error-messages/EVT-BUS-0001/tr -Headers $admin `
  -ContentType application/json -Body '{"message":"{0} kimlikli etkinlik yok (API)."}' | Out-Null
Invoke-RestMethod -Method Put -Uri http://localhost:8081/api/v1/admin/error-messages/PLT-SEC-0001/tr -Headers $admin `
  -ContentType application/json -Body '{"message":"Önce giriş yapın (API)."}' | Out-Null
Detail; Anonymous; "hit=$(Gets hit) miss=$(Gets miss)"
```

```text
0193f000-0000-7000-8000-000000000000 kimlikli etkinlik yok (API).
Önce giriş yapın (API).
hit=12 miss=2
```

İkinci kaçırma: `PUT` kopyayı attı, sonraki hata tabloyu yeniden okudu.

**5. Veritabanı kapalı.** Bu adımda token'sız istek kullanılıyor (`PLT-SEC-0001`): etkinlik isteğinin kendisi de
veritabanını bekler, hata mesajının değil isteğin yavaşlığını ölçerdik.

```powershell
docker compose stop postgres
Start-Sleep -Seconds 31
foreach ($i in 1..2) { $t = Measure-Command { $script:d = Anonymous }; "$($script:d)  ($([int]$t.TotalMilliseconds) ms)"; Start-Sleep -Milliseconds 500 }
```

```text
Önce giriş yapın (API).  (15 ms)
Önce giriş yapın (API).  (7 ms)
```

Kopya eski, yenileme başarısız olacak, ama yanıt beklemedi ve son bilinen mesajı verdi. Uygulamanın logunda, yaklaşık 30
saniye sonra:

```text
WARN ... [onPool-worker-2] c.g.b.caffeine.cache.BoundedLocalCache : Exception thrown during refresh
...
Caused by: java.sql.SQLTransientConnectionException: event - Connection is not available, request timed out after 30003ms
```

Ölçümde de görünür:

```powershell
foreach ($r in 'success','failure') { "$r " + (Invoke-RestMethod -Headers $admin `
  -Uri "http://localhost:8081/actuator/metrics/cache.load?tag=cache:error-messages&tag=result:$r").measurements[0].value }
```

```text
success 3
failure 1
```

Temizleyin:

```powershell
docker compose start postgres
docker compose exec postgres psql -U event -d ticketing -c "delete from error_message"
```

Satırları sildikten sonra mesajların dosyaya dönmesi de en geç bir yenileme sürer. Neden?

## Alıştırmalar

1. **Süre dolunca atma.** `CachingErrorMessageStore`'da `refreshAfterWrite`'ı `expireAfterWrite` yapın.
   `CachingErrorMessageStoreTest`'te hangi testler, neden kırılıyor? 5. adımı yeniden deneyin: yanıt ne kadar sürüyor?
2. **İkisi birden.** Caffeine'de `refreshAfterWrite(30s)` ile `expireAfterWrite(5m)` birlikte kullanılabilir. Bu,
   veritabanı uzun süre kapalıyken neyi değiştirir? Hangisi daha iyi: 5 dakika sonra dosyaya dönmek mi, son kopyayı
   tutmak mı?
3. **İki kopya.** event-service'i ikinci kez `--server.port=8091` ile çalıştırın. 8081'de bir mesajı API ile
   değiştirin; 8091 ne zaman görüyor? step-04'te bunu ne çözecek?
4. **İlk yükleme.** Veritabanı kapalıyken event-service'i yeniden başlatamazsınız (Flyway). Peki servis açık, kopya
   atılmış (`PUT`'tan hemen sonra) ve veritabanı tam o anda kapandıysa ilk hata yanıtı ne kadar sürer? Açılışta kopyayı
   önceden yüklemek (`ApplicationReadyEvent`) bunu çözer mi?
5. **Ölçümsüz.** `.recordStats()` satırını silin. `/actuator/metrics/cache.gets` ne döner? Micrometer logda ne diyor?
6. **Anahtar başına.** Tablo on bin satır olsaydı tek kopya neden kötü olurdu? `LoadingCache<Key, Optional<String>>` ile
   yazın: "yok" cevabını nasıl önbelleğe alırsınız, veritabanı kapalıyken daha önce istenmemiş bir anahtar ne olur?

## Sonraki adım

step-02 burada bitiyor. `step-03`: optimistic locking (`@Version`). İki organizatör aynı etkinliği aynı anda
güncellerse ne olur? Eşzamanlılık testi ve PIT ile mutation testing.
