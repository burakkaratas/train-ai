# step-04.5: Yük testi: aynı koltuğa 500 istek (Gatling)

Karar: [ADR-0033](../adr/0033-yuk-testi-gatling.md)

## Bu adımda ne yaptık?

step-04.4'teki koltuk tutma, aynı koltuğa aynı anda 20 HTTP isteğiyle sınanıyordu. Bu adımda 500 istekle, gerçek
Keycloak, PostgreSQL, Redis ve Tomcat'e karşı ölçtük. Bir de Redis kapalıyken.

```text
build-logic/src/main/kotlin/ticketing.load-test.gradle.kts    Gatling eklentisi, Java 25, biçim ve stil denetimleri
load-tests/                                                    ayrı build: yalnızca HTTP ile konuşur
└── src/gatling/java/.../loadtest/event/SameSeatHoldSimulation hazırlık → ısınma → yarış + seyirci
.github/workflows/load-test.yml                                gece ve elle: Redis açık, sonra kapalı
```

1. **Ayrı build.** `load-tests` servislerin sınıflarını görmez; gerçek bir istemci gibi HTTP ile konuşur. step-13'teki
   tam sistem testi de buraya gelecek.
2. **Doğrulamalar build'i kırar.** Tek kazanan, sıfır hata, p95 eşiği. Rapor yanında:
   `load-tests/build/reports/gatling/<simülasyon>-<zaman>/index.html`.
3. **Gece ve elle.** PR'da simülasyon yalnızca derlenir ve denetlenir (`ci.yml`). Yük testi PR'ı yavaşlatmaz;
   gürültülü süre ölçümü PR'ı kırmaz.
4. **İlk koşular üç kusur buldu, üçü de düzeltildi:**
   * Yeni açılmış servise aynı anda 500 bağlantı gelince bağlantı kuyruğu taştı → platform-starter
     `server.tomcat.accept-count` 1000 (beş serviste).
   * Redis kapalıyken tutma, veritabanı bağlantısını tutarak 1 saniye bekliyordu; havuz park etti, servisin geri kalanı
     da takıldı → tutma işlemsiz, yedek yazma depoda kendi işleminde.
   * Redis kapalıyken servis hiç açılmıyordu → hata kataloğunun duyuru aboneliği arka planda yeniden denenir (dört
     serviste).

## Öğrenilecekler

* **Simülasyon bir program.** Gatling'de senaryo Java'dır: istek, denetim (`check`), oturuma yazma (`saveAs`), koşul
  (`doIf`). Enjeksiyon profili ayrıdır: `atOnceUsers(500)` hepsini aynı anda, `constantUsersPerSec(50).during(10)`
  saniyede 50. Bölümler `andThen` ile art arda; `andThen(a, b)` ikisini birlikte başlatır.
* **"Tam bir kazanan" nasıl sayılır?** Gatling "201 kaç kez geldi" diye bir doğrulama sunmaz. 201 alan kullanıcı ayrı
  adlı bir istek atar (`kazanan koltuğu HELD görür`); doğrulama o isteğin tam bir kez çalıştığını söyler. Hiç kazanan
  yoksa sıfır, iki kazanan varsa iki kez çalışır.
* **Isınma.** Yeni açılmış JVM'de kod önce yorumlanır, sonra derlenir (JIT). Soğuk serviste yarışın p95'i 1405 ms,
  ısınmış serviste 720-917 ms. Üretimde satış açıldığında servis ısınmıştır; ölçüm de öyle olmalı.
* **Seyirci: yan etkiyi ölçmek.** Yarış sürerken Redis'e hiç gitmeyen bir okuma yavaşlıyorsa, tutma istekleri paylaşılan
  bir kaynağı elinde tutuyordur. Bu adımın en önemli bulgusu böyle görüldü.
* **Bağlantı kuyruğu (listen backlog).** Tomcat bağlantıyı kabul edene kadar işletim sistemi onu bir kuyrukta tutar
  (`accept-count`, varsayılan 100). Sanal thread'lerle istek başına thread sınırı yok; sınır kabul hızı. Kuyruk taşınca
  Windows bağlantıyı reddeder, Linux SYN'i düşürür ve istemci yaklaşık bir saniye sonra yeniden dener.
* **İşlem sınırı ve uzak çağrı.** `@Transactional` bir metot, işlem boyunca bir veritabanı bağlantısı tutar. İçinde
  uzak bir çağrı (Redis, HTTP) yavaşlarsa bağlantı boşta bekler. Havuz küçüktür (10); 10 yavaş istek bütün servisi
  durdurur. Havuzu büyütmek çözmez: büyüyen havuz da park eder (30 ile ölçüldü).
* **Tahmin değil ölçüm.** Gecikme için iki tahmin yanlış çıktı: veritabanı havuzu (30'a çıkınca değişmedi) ve her 409'da
  hata mesajının Redis'ten okunması (L1'de). Doğru cevabı bir sayı verdi: Redis'e giden istek sayısı havuz boyutuna
  eşitti.
* **Kütüphanenin dediği ile yaptığı.** Kodumuz "Redis kapalıyken açılış beklemez" diyordu; `RedisMessageListenerContainer`
  kopan aboneliği yeniden kurar ama ilkini kurmaz. Kaynak kodu okumak ve Redis'i gerçekten kapatıp denemek gerekti.

## Kendin dene

Altyapı ve servis:

```bash
docker compose up -d
cd event-service && ./gradlew bootRun          # ayrı bir terminalde, açık kalsın
```

Yük testi:

```bash
cd load-tests
./gradlew gatlingRun --simulation com.ticketing.loadtest.event.SameSeatHoldSimulation
```

Bu makinede (Windows, Gatling ve servis aynı makinede) beklenen çıktının sonu:

```text
Global: count of failed events is 0.0 : true (actual : 0.0)
koltuğu tut: count of all events is 500.0 : true (actual : 500.0)
kazanan koltuğu HELD görür: count of all events is 1.0 : true (actual : 1.0)
koltuğu tut: 95th percentile of response time is less than 1500.0 : true (actual : 873.0)
koltuğu tut: max of response time is less than 3000.0 : true (actual : 897.0)
seyirci etkinliği okur: 95th percentile of response time is less than 1500.0 : true (actual : 573.0)
```

### Redis kapalıyken

```bash
docker compose stop redis
./gradlew gatlingRun --simulation com.ticketing.loadtest.event.SameSeatHoldSimulation \
  -Ploadtest.p95Millis=3000 -Ploadtest.maxMillis=5000 -Ploadtest.bystanderP95Millis=700
```

Her tutma Redis'in komut süresini (1 saniye) bekler, sonra tabloya yazar. Yine tek kazanan:

```text
kazanan koltuğu HELD görür: count of all events is 1.0 : true (actual : 1.0)
koltuğu tut: 95th percentile of response time is less than 3000.0 : true (actual : 990.0)
seyirci etkinliği okur: 95th percentile of response time is less than 700.0 : true (actual : 394.0)
```

Servis logunda `Seat hold store unavailable, holding 1 seat(s) in the database` uyarıları görünür.

### Redis kapalıyken servisi yeniden başlat

`bootRun`'u durdurup Redis kapalıyken yeniden başlatın. Servis açılır, sağlık 503 döner:

```text
WARN  c.t.p.redis.RetryingSubscriptionStarter  : Redis subscription 'error-messages' not started, retrying every PT5S
INFO  c.t.event.EventServiceApplication        : Started EventServiceApplication ...
```

`docker compose start redis` ile Redis'i açın. 5 saniye içinde:

```text
INFO  c.t.p.redis.RetryingSubscriptionStarter  : Redis subscription 'error-messages' started
```

Sağlık 200'e döner. Bu adımdan önce aynı açılış
`Failed to start bean 'ticketingErrorMessageListenerContainer'` ile kırılıyordu.

### Ayarlar

| Özellik | Varsayılan | Ne |
|---|---|---|
| `loadtest.baseUrl` | `http://localhost:8081` | event-service |
| `loadtest.tokenUrl` | Keycloak `ticketing` realm'i | token uç noktası |
| `loadtest.users` | 500 | yarışa aynı anda katılan istek |
| `loadtest.warmupRate`, `loadtest.warmupSeconds` | 50, 10 | ısınma |
| `loadtest.p95Millis`, `loadtest.maxMillis` | 1500, 3000 | tutma isteğinin eşikleri |
| `loadtest.bystanders`, `loadtest.bystanderP95Millis` | 50, 1500 | seyirci |

Hepsi `-Ploadtest.xxx=...` ile verilir; build-logic onları simülasyonun sistem özelliğine çevirir.

### Ölçümler

| Durum | Tutma p95 | Seyirci p95 | Not |
|---|---|---|---|
| Soğuk servis, kuyruk 100, ısınma yok | 1144-1228 ms | - | 124-165 bağlantı reddedildi |
| Soğuk servis, kuyruk 1000, ısınma yok | 1405 ms | - | ret yok |
| Isınmış, Redis açık | 720-917 ms | 573 ms | havuz 30 ile de aynı |
| Redis kapalı, eski işlem sınırı | 1459-1637 ms | 1186-1225 ms | Redis'e giden istek = havuz boyutu |
| Redis kapalı, yeni işlem sınırı | 990-1805 ms | 192-394 ms | isteklerin hemen hepsi Redis'i bekler |

Son iki satırın bedeli: Redis kapalıyken tutma isteğinin kendisi çoğu zaman daha yavaş. Önceden havuz yalnızca 10
isteği bekletiyor, geri kalanını tablodaki denetim hemen 409'la kesiyordu. Seçilen bu: Redis'in kapanması yalnızca
tutmayı yavaşlatsın, servisin geri kalanını değil.

### Bozma denemeleri

Her biri bozuldu, ilgili test ya da simülasyon kırıldı, sonra geri alındı:

| Bozulan | Kırılan | Mesaj |
|---|---|---|
| Lua betiğinde `EXISTS` denetimi (`if false then`) | Yük testi, Redis açık | `kazanan koltuğu HELD görür ... false (actual : 500.0)`: 500 isteğin 500'ü kazandı |
| `SeatHoldService` yeniden `@Transactional` | Yük testi, Redis kapalı | `seyirci etkinliği okur: 95th percentile ... less than 700.0 : false (actual : 1225.0)` |
| Aynı | `SeatHoldApiIT`, `SeatHoldFallbackIT`: `noDatabaseConnectionIsHeldWhileTheStoreIsCalled` | `Expecting value to be false but was true`: depo çağrılırken işlem açık |
| Depoda `setRollbackOnly()` | `JpaSeatHoldIT.aPartlyWrittenHoldIsRolledBack` | `[HELD, HELD, AVAILABLE]`: yarım tutma tabloda kaldı |
| `RetryingSubscriptionStarter` container'ın `autoStartup`'ını kapatmıyor | `StartsWithoutRedisIT` (iki test) | `Failed to load ApplicationContext` |
| `accept-count` 100 (ısınma eklenmeden önce) | Yük testi | `Connection refused: getsockopt` 165 kez |

## Alıştırmalar

1. `loadtest.users`'ı 2000 yapın. Hangi doğrulama önce kırılıyor? Bağlantı reddi var mı?
2. `loadtest.warmupSeconds=1` ile koşturun ve p95'i ısınmalı koşuyla karşılaştırın.
3. Seyirciyi bölüm listesine (`/sections/A/seats`) çevirin. Redis kapalıyken ne değişti, neden? İpucu: liste Redis'ten
   `MGET` ister.
4. `spring.data.redis.timeout`'u 200 ms yapın (servisin `application.yaml`'ı). Redis kapalıyken tutma p95'i ne oldu?
   Bunun bedeli Redis açıkken ne olabilir?
5. İki salon ve iki etkinlikle, iki koltuğa aynı anda 250'şer istek atan bir simülasyon yazın. Doğrulama: her koltukta
   tam bir kazanan.
