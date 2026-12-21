# step-07.1: Redis devre kesicisi: Redis kapalıyken komut süresini beklememek

**Konu:** Redis'in yokluğu bilinirken tutma isteği 1 saniyelik komut süresini beklemesin, yedek yola (tablo) anında
düşsün; Redis dönünce devre kapansın. **ADR:** [ADR-0070](../adr/0070-redis-devre-kesici.md). **Issue:** #61.
**Önceki:** [step-07](step-07.md) (servisler arası devre kesici). **Sonraki:** step-08.1 (Jackson 3).

## Bu adımda ne yaptık?

Önce tarama: adapter'lar `DataAccessException` yakalayıp `Unavailable` dönüyordu (ADR-0032), komut süresi 1 s
(ADR-0029), ADR-0033 Redis kapalıyken tutma p95'ini ve ~550 uyarıyı ölçmüştü; platformda Resilience4j devresi vardı
(ADR-0069) ama yalnızca HTTP Interface adaptöründe, metrik ve logu da orada; Redis şablonunu Boot kuruyordu.

Kararlar (dört soru, önerilenler; ADR-0070):

* **Yer: platformun `StringRedisTemplate`'i.** `ResilientStringRedisTemplate` çekirdek `execute(RedisCallback, boolean,
  boolean)` metodunu override eder; `opsFor*`, Lua betiği, pipeline hepsi oradan geçer. Bean'i
  `ReservationRedisAutoConfiguration` verir, Boot'unkinden önce.
* **Lettuce `disconnectedBehavior` varsayılan** (tamponla); devre tek mekanizma.
* **Düşüş: ulaşılamama ve komut süresi** (`RedisConnectionFailureException`, `QueryTimeoutException`); Redis'in hata
  yanıtı başarı.
* **Ölçüm: kind'da curl önce/sonra ve Gatling "Redis kapalı" koşusu** (ADR-0033'ün başlangıcıyla karşılaştırma).

Devre kesici çekirdeği ortaklaştı: `ReservationCircuitBreakers` (kayıt, log, OpenTelemetry sayaçları) ve
`CircuitBreakerSettings` `platform.resilience`'ta; `ServiceClientResilience` devresini oradan kurar, Redis şablonu da.
Devre açıkken `RedisCircuitOpenException` (`RedisConnectionFailureException`'ın alt tipi) fırlar: adapter'ların
`catch (DataAccessException)` yolu değişmeden çalışır.

Kod:

```
platform-starter/.../resilience/ReservationCircuitBreakers.java        tek CircuitBreakerRegistry, log, reservation.client.circuit_breaker.* sayaçları
platform-starter/.../resilience/CircuitBreakerSettings.java             ortak ayar kaydı (HTTP: reservation.client.circuit-breaker.*, Redis: reservation.redis.circuit-breaker.*)
platform-starter/.../resilience/ReservationResilienceAutoConfiguration.java  kaydın bean'i
platform-starter/.../redis/ResilientStringRedisTemplate.java            çekirdek execute override: tryAcquirePermission → komut → onSuccess/onError
platform-starter/.../redis/RedisCircuitOpenException.java               devre açık: RedisConnectionFailureException alt tipi, statik fabrika
platform-starter/.../redis/RedisResilienceProperties.java               reservation.redis.circuit-breaker.*
platform-starter/.../redis/ReservationRedisAutoConfiguration.java       stringRedisTemplate bean'i (before = DataRedisAutoConfiguration)
platform-starter/.../client/ServiceClientResilience.java                devreyi ortak kayıttan kurar; retry ve HTTP yüklemleri kaldı
inventory-service/src/integrationTest/.../adapter/out/redis/SilentRedis.java   bağlantıyı kabul eden, yanıt vermeyen Redis (takılı Redis)
inventory-service/src/integrationTest/.../SlotHoldCircuitBreakerIT.java        takılı Redis'te akış + devre açılınca beklememe
```

Testler: `ResilientStringRedisTemplateTest` (ağsız: ulaşılamama ve komut süresi devreyi açar, açıkken komut Redis'e
gitmez, Redis'in hata yanıtı devreyi açmaz, yarı açık deneme kapatır/yeniden açar), `RedisNamespaceTest` (ad alanı
ayarlıyken bağlamın şablonu devreli), `SlotHoldCircuitBreakerIT` (takılı Redis: her çağrı 500 ms bekler, üçüncüden sonra
devre açılır ve dördüncü çağrı 100 ms'nin altında; API'den tutma devre açıkken komut süresini beklemez ve tabloya
yazılır), `SlotHoldFallbackIT`/`QuantityHoldFallbackIT` (`UnreachableRedis` artık platformun devreli şablonunu
kullanır), `ArchitectureTest` (yeni paket `@NullMarked`, exception kuralı).

## Öğrenilecekler

### Dekoratör değil, alt sınıf: çekirdeğe in

HTTP'de dayanıklılık bir dekoratördü (ADR-0069: adaptörün üstüne adaptör). Redis'te şablonun arayüzü geniş
(`RedisOperations` onlarca metot) ama hepsi tek çekirdek metoda iner. Çekirdeği override etmek, her metodu saran bir
dekoratörden hem kısa hem güvenli: yeni eklenen bir `opsForX()` da kendiliğinden geçer. Bedeli, çerçevenin iç yapısına
dayanmak; bunu bir test korur.

### Yedek yolun dili: çerçevenin hatası

Devre açıkken ne fırlatılmalı? Çağıran `DataAccessException` bekliyor ve ona göre tabloya düşüyor. Yeni bir tip (ya da
`SystemException`) her adapter'a bir `catch` daha ekletirdi. `RedisConnectionFailureException`'ın alt tipi aynı anlamı
taşır ("Redis yok") ve hiçbir çağıranı değiştirmez. Mimari kural buna izin vermiyordu (yalnızca dört tipimiz kurulur);
kuralın bilinçli boşluğu (exception sınıfının kendi zinciri) kullanıldı ve ADR'de yazıldı.

### Takılı Redis ile kapalı Redis aynı şey değil

Dinlenmeyen porta bağlanmak anında reddedilir (`UnreachableRedis`): devre olmadan da hızlıdır. Asıl bedel, bağlantıyı
kabul edip yanıt vermeyen Redis'tir: Lettuce'un el sıkışması komut süresini bekler. `SilentRedis` bir `ServerSocket`:
kabul eder, susar. Testin ölçtüğü süre bu yüzden gerçek: 500 ms, 500 ms, 500 ms, sonra 100 ms'nin altı.

### Java özellikleri

* `Thread.ofVirtual().start(...)` ile sessiz Redis'in kabul döngüsü; `ServerSocket(0)` boş port seçer.
* `String.format(Locale.ROOT, ...)`: `formatted(...)` JVM'in varsayılan yerelini kullanır, Error Prone (`DefaultLocale`)
  yakalar.

## Kendin dene

```bash
# 1. Birim ve entegrasyon testleri
cd platform-starter && ./gradlew test --tests '*ResilientStringRedisTemplateTest'
cd inventory-service && ./gradlew integrationTest --tests '*SlotHoldCircuitBreakerIT' --tests '*FallbackIT'

# 2. kind'da: Redis'i kapat, tutma isteklerini ölç (ilk beş ~1 s, sonra ms), devrenin logunu gör
kubectl scale deploy -n reservation redis --replicas=0
TOKEN=$(curl -s -d grant_type=password -d client_id=reservation-dev-cli -d username=ayse -d password=test \
  http://localhost:8180/realms/reservation/protocol/openid-connect/token | jq -r .access_token)
for i in $(seq 1 8); do curl -s -o /dev/null -w '%{http_code} %{time_total}s\n' -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' -d '{"slotIds":["<slot-id>"]}' http://localhost:8080/api/v1/events/<event-id>/holds; done
kubectl logs -n reservation deploy/inventory-service --all-pods=true | grep "redis devresi"
kubectl scale deploy -n reservation redis --replicas=1   # 10 s sonra yarı açık → kapalı

# 3. Metrikler (LGTM, Prometheus): reservation_client_circuit_breaker_transitions_total{service="redis"}
```

## Ölçüm

Ayrıntı ve tablolar [ADR-0070 Ölçüm](../adr/0070-redis-devre-kesici.md#ölçüm)'de. Özet:

* **kind, curl:** Redis kapalıyken devresiz kodda her tutma 1,05–1,13 s bekledi. Devreli kodda ilk beş tutma 1 s, sonra
  tutmalar 37–66 ms'de tabloya yazıldı. Her kopyanın kendi devresi var: on tutmadan biri, devresi henüz açılmamış öbür
  kopyaya düşüp 1 s bekledi. Redis dönünce devre yarı açıktan kapalıya geçti, ilk tutma 45 ms.
* **Gatling, Redis kapalı:** aynı slota 500 tutmada p95 3547 ms'den 1028 ms'ye, en çok 3580 ms'den 1082 ms'ye indi.
  Seyirci p95'i 565 / 634 ms (eşik 700). `Slot hold not written to Redis` uyarısı 553'ten 97'ye düştü.
* Metrikler LGTM'de: `reservation_client_circuit_breaker_transitions_total{service="redis"}` ve
  `reservation_client_circuit_breaker_rejected_total{service="redis"}`, HTTP devresiyle aynı adlarda.

CI (d4180f2) yeşil: kind işi smoke'u geçti. İlk koşu booking'in sözleşme testlerinde düştü (aşağıda 6).

## Kır ve gör

1. **İlk dalga yine bekler.** Gatling'de p95 sıfıra değil 1 s'ye indi. 500 istek aynı anda gelir; devre beş düşüşü
   görmeden yola çıkan her istek komut süresini bir kez bekler. Devre bilinen yokluğu keser, yokluğun ilk saniyesini
   değil. Daha kısa bir komut süresi bu bedeli küçültür, ama yavaş bir Redis'i de "yok" sayar (ADR-0029).
2. **Devre %60 ile açıldı.** Pencere kapalı durumdaki başarıları da sayar: Redis açıkken yapılan tutmalar pencerede
   kaldı, 3 düşüş + 2 başarı = %60 ≥ %50. Pencere 10, en az 5 çağrı: eşik "son çağrıların yarısı" demek, "beş düşüş"
   değil.
3. **İki kopya, iki devre.** kind'da onuncu tutma 1 s sürdü: gateway onu devresi henüz açılmamış kopyaya verdi. En kötü
   durumda her kopya kendi beş çağrısını bekler. Paylaşılan bir devre (Redis'te durum) Redis'in kendisine bağlı olurdu.
4. **Gatling kind üzerinden ölçülemedi.** Docker Desktop'ın host port eşlemesinden 500 eşzamanlı kullanıcı: 273 KO
   `Connection refused`, seyirci p95 2445 ms; ölçülen şey servis değil port yönlendirmesiydi. Ölçüm ADR-0033'ün düzenine
   (compose + yerel servis) alındı. Yerelde de Redis açık referans koşuları `Connection refused` verdi (önce 152, sonra 5 KO) (aynı
   bilgisayarda 500 bağlantı birden açılıyor); karşılaştırılan Redis kapalı koşularında hata yok.
5. **`jq` çıktısı `\r` taşıyor.** Git Bash'te `jq -r` satır sonuna `\r` ekledi; slot kimliği bozuk gitti, ilk koşu
   400 `PLT-VAL-0002` aldı. `| tr -d '\r'` ile düzeldi.
6. **Dar bağlamlar yeni bean'i bilmez.** Devre kaydı (`ReservationCircuitBreakers`) ayrı bir otomatik yapılandırmaya
   taşınınca, otomatik yapılandırmaları elle seçen iki bağlam kırıldı: `RedisNamespaceTest`
   (`ApplicationContextRunner`) ve booking'in sözleşme testlerinin dilimi (`@ServiceClientContractTest`, CI'da
   `UnsatisfiedDependencyException`). İkisine de `ReservationResilienceAutoConfiguration` eklendi. Ders: otomatik
   yapılandırma bölününce `@ImportAutoConfiguration` ve `AutoConfigurations.of` kullanan yerleri tara; hedefli testler
   bunu göstermez, modülün tam `test` ve `contractTest` görevi gösterir.
