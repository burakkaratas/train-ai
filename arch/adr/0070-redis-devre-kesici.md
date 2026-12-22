---
status: "accepted"
date: 2026-12-21
decision-makers: [proje ekibi]
---

# Redis devre kesicisi: platformun `StringRedisTemplate`'i her komutu Resilience4j devresinden geçirir; ulaşılamama ve komut süresi düşüştür, devre açıkken komut denenmeden `RedisConnectionFailureException` fırlar ve çağıran yedek yoluna anında düşer

## Bağlam ve Problem

Tutma Redis'te yaşar, Redis kapalıyken tabloya yazılır (ADR-0032, ADR-0040). Lettuce'un komut süresi 1 s, bağlanma
süresi 2 s (ADR-0029): Redis kapalıyken her tutma isteği Redis'e gider, 1 s bekler, sonra yedek yola düşer. ADR-0033
bunun bedelini ölçtü: Redis kapalıyken tutma p95 990–1805 ms, koşu başına ~550 "Redis'e ulaşılamadı" uyarısı, Redis'i
beklerken veritabanı bağlantısı tutulduğu için havuz park etmişti (işlem sınırı daraltılarak çözüldü). "Redis'in kapalı
olduğu bilinirken 1 saniye beklememek" step-07'ye ertelendi; ADR-0069 servisler arası HTTP çağrılarına devre kesiciyi
getirdi ve Redis'i bu alt adıma ayırdı (issue #61).

Lettuce'un davranışı sorunun kaynağı: bağlantı koptuğunda komutları **tamponlar** (`disconnectedBehavior =
DEFAULT`/`ACCEPT_COMMANDS`), arka planda yeniden bağlanmayı dener, yanıt gelmezse komut süresi dolunca
`RedisCommandTimeoutException` atar; Spring Data Redis bunu `QueryTimeoutException`'a çevirir. İlk bağlantı hiç
kurulamazsa `RedisConnectionException` → `RedisConnectionFailureException`. İkisi de `DataAccessException`; adapter'lar
(`RedisSlotHoldStore`, `RedisQuantityHoldStore`, platformun `RedisErrorMessageSnapshot`'ı) onu yakalayıp `Unavailable`
döner ya da tabloya düşer. Yani yedek yol var, eksik olan **beklememek**.

Issue #61'in kapsamı: Lettuce komut süresiyle ilişki, hangi hataların düşüş sayılacağı, devre açıkken yedek yol; platformda
tek yer; ölçüm önce/sonra; devre durumlarının log ve metrikte görünmesi.

## Karar Etkenleri

* Tek yer: Redis'e giden her komut (tutma depoları, hata mesajı kopyası, gelecekteki kullanımlar) aynı devreden geçsin;
  adapter kodu değişmesin, yeni bir Redis çağrısı yazan sarmalamayı unutamasın.
* Yedek yol aynı kalsın: adapter'ların `catch (DataAccessException)` blokları ve `Unavailable` sonucu değişmesin; devre
  açıkken fark yalnızca süre olsun.
* Doğru şey düşüş sayılsın: Redis ayakta ama komut hatalıysa (WRONGTYPE, NOSCRIPT, betik hatası) devre açılmasın;
  yoksa hatalı bir betik tutmaları tabloya iter.
* Kısa kopmalar hata olmasın: ms'lik ağ titremesinde komut tamamlansın; sürekli kesintiyi eşik ayırsın.
* Aynı çekirdek, aynı gözlem: ADR-0069'un Resilience4j devresi, logu ve OpenTelemetry sayaçları (`service=redis`).
* Pub/sub (hata mesajı duyurusu, ADR-0033 kusur 3) kendi yeniden bağlanmasıyla kalsın; devre komutlar içindir.

## Değerlendirilen Seçenekler

1. Yer: **platformun `StringRedisTemplate`'i (çekirdek `execute` override)** / adapter'larda açık sarmalama
   (`RedisCircuit.call(...)`) / `RedisConnectionFactory`–`RedisConnection` dekoratörü
2. Lettuce `disconnectedBehavior`: **varsayılan (`ACCEPT_COMMANDS`) kalsın** / `REJECT_COMMANDS` de açılsın
3. Düşüş sayılan hata: **ulaşılamama ve komut süresi** / her `DataAccessException`
4. Ölçüm: **kind'da curl önce/sonra + ADR-0033'ün "Redis kapalı" Gatling koşusu** / yalnızca curl

## Karar

**Platform `stringRedisTemplate` bean'ini kendisi verir: `ResilientStringRedisTemplate`, `StringRedisTemplate`'in alt
sınıfı.** Spring Data Redis'te şablonun bütün yolları (`opsForValue()`, `execute(RedisScript)`, `executePipelined`,
`SessionCallback`) tek çekirdek metotta buluşur: `execute(RedisCallback<T>, boolean exposeConnection, boolean pipeline)`
(kaynak: `RedisTemplate` 4.2.0, `DefaultScriptExecutor` da `template.execute(RedisCallback)` çağırır). Bu metot
override edilir: devre izin vermiyorsa komut denenmez, `RedisCircuitOpenException` fırlar; izin veriyorsa komut çalışır,
sonucu devreye yazılır. Adapter'lar değişmez: `RedisSlotHoldStore`, `RedisQuantityHoldStore`, `RedisErrorMessageSnapshot`
aynı `StringRedisTemplate` tipini enjekte eder, çalışma zamanında devreli olanı alır.
`ReservationRedisAutoConfiguration` Boot'un `DataRedisAutoConfiguration`'ından önce çalışır
(`@AutoConfiguration(before = ...)`): Boot kendi `stringRedisTemplate`'ini yalnızca yoksa kurar. Servis kendi
`StringRedisTemplate` bean'ini verirse platformunki kurulmaz (bilerek: devresiz Redis isteyen servis bunu açıkça yapar).

**Devre Resilience4j'nin çekirdeği, ADR-0069 ile aynı kayıtta.** Devre kesici kaydı, logu ve OpenTelemetry sayaçları
`ServiceClientResilience`'tan `platform.resilience.ReservationCircuitBreakers`'a taşındı: HTTP grupları ve Redis aynı
`CircuitBreakerRegistry`'de, aynı log biçimiyle ("redis devresi açıldı: son 10 çağrının %100'ü düştü, 10000 ms
reddedilecek"), aynı sayaçlarla (`reservation.client.circuit_breaker.transitions{service=redis,state}`,
`reservation.client.circuit_breaker.rejected{service=redis}`). Ayar kaydı ortak (`CircuitBreakerSettings`):
`reservation.redis.circuit-breaker.*`, varsayılanlar HTTP ile aynı (pencere 10, en az 5 çağrı, %50, 10 s açık, yarı
açıkta 2 deneme). Redis başına tek devre: servisin tek Redis'i var (ADR-0029).

**Düşüş sayılan hata: `RedisConnectionFailureException` ve `QueryTimeoutException`** (`isRedisDown`). Bağlantı reddi,
kopan bağlantı, el sıkışmanın ya da komutun süresi dolması Redis'in yokluğudur. `RedisSystemException` (Redis'in hata
yanıtı: WRONGTYPE, NOSCRIPT, Lua hatası) başarıdır: Redis ayakta ve karar veriyor; devre Redis'in yokluğunu ölçer,
komutların doğruluğunu değil (ADR-0069'un 4xx ilkesi).

**Devre açıkken `RedisCircuitOpenException`**, `RedisConnectionFailureException`'ın alt tipi. Çağıran için anlamı aynı:
"Redis şu an yok"; `catch (DataAccessException)` blokları değişmeden onu yakalar ve yedek yola düşer. Fark süre: komut
süresi (1 s) beklenmez, red mikrosaniyelerdedir. Mesaj ne zaman yeniden deneneceğini söyler. Nesne exception sınıfının
statik fabrikasında kurulur: mimari kural (`ONLY_RESERVATION_EXCEPTIONS_ARE_THROWN`) üretim kodunun yalnızca hata
modelinin dört tipini kurmasını ister; bu tip ise çerçevenin dilinde konuşmak zorundadır, çünkü yakalayan yer Spring
Data Redis'in hatasını bekler. Kural exception sınıflarının kendi zincirini dışarıda bırakır; istisna orada, görünür.

**Lettuce'un `disconnectedBehavior`'ı varsayılan kalır.** `REJECT_COMMANDS` bağlantının koptuğu bilinirken komutu anında
reddederdi, devre daha erken açılırdı; ama ms'lik bir kopmada da komutu düşürürdü. Tamponlama kısa kopmayı örter; sürekli
kesintiyi eşik (%50, en az 5 çağrı) ayırır. İki mekanizma yerine bir: devre.

**Yarı açık.** 10 s sonra devre 2 komutu gerçekten dener; Lettuce bu arada yeniden bağlanmıştır (varsayılan üstel
geri çekilme, en çok 30 s). Deneme başarılıysa devre kapanır, Redis yolu geri gelir; düşerse yeniden açılır.

**Kapsam dışı.** `RedisMessageListenerContainer` (hata mesajı duyurusu) şablondan geçmez; kopan aboneliği kendisi
yeniden kurar, ilk abonelik için `RetryingSubscriptionStarter` var (ADR-0033). Actuator'ın Redis sağlık denetimi de
devreden geçmez: sağlık Redis'in gerçek durumunu söylemeli.

### Ölçüm

**kind** (step-06.12'nin düzeni: iki inventory kopyası, ZGC; `kir-071.sh`). Redis 0 kopyaya çekildi. Tutma istekleri
gateway üzerinden gitti, her biri ayrı bir slota:

| | Redis kapalıyken | Redis dönünce (12 s sonra) |
|---|---|---|
| Önce (devresiz) | dokuz tutmanın hepsi 1,05–1,13 s (201, tabloda); log `Redis command timed out` 9 kez | ilk tutma 1,07 s |
| Sonra (devreli) | ilk beş tutma 1,04–1,06 s; sonraki on tutmanın dokuzu 37–66 ms, biri 1,05 s (öbür kopyanın devresi henüz açılmamıştı) | ilk tutma 45 ms; devre `half_open` → `closed` |

Loglar: `redis devresi açıldı: son 5 çağrının %60'i düştü, 10000 ms reddedilecek`, ardından `Redis devresi açık,
komut denenmedi; 10000 ms sonra yeniden denenecek` 10 kez; Redis dönünce `half_open`, `closed`. Prometheus (LGTM),
kopya başına: `reservation_client_circuit_breaker_rejected_total{service="redis"}` 3 ve 7,
`reservation_client_circuit_breaker_transitions_total{service="redis"}` `open`, `half_open`, `closed`. HTTP devresinin
sayaçları (`service="inventory"`) aynı metrik adlarında kaldı.

**Gatling** (ADR-0033'ün yöntemi: compose'ta PostgreSQL ve Redis, inventory yerelde `bootRun`, `SameSlotHoldSimulation`;
Redis kapalı koşusu CI eşikleriyle 3000 / 5000 / 700 ms). Aynı slota 500 tutma, tek kazanan; dört koşunun Redis kapalı
olanlarında 0 KO:

| Redis kapalı | Tutma p50 | Tutma p95 | Tutma en çok | Seyirci p95 | `Slot hold not written to Redis` uyarısı |
|---|---|---|---|---|---|
| Önce (devresiz) | 3360 ms | 3547 ms | 3580 ms | 565 ms | 553 |
| Sonra (devreli) | 752 ms | 1028 ms | 1082 ms | 634 ms | 97 |

Tutma p95'i bir komut süresine indi. Kalan 1 s ilk dalganın bedeli: 500 istek aynı anda gelir, devre beş düşüşü görene
kadar yola çıkmış olanlar komut süresini bekler. Önce her istek Redis'i birden çok kez bekliyordu (p50 3,4 s). Uyarı
sayısı da düştü: kazanan tabloya daha erken yazıldı, sonraki istekler tablodaki denetimde 409 ile kesildi (ADR-0033
kusur 2'deki akış). Seyirci p95'i iki koşuda da 700 ms eşiğinin altında; fark ölçüm gürültüsü içinde.

### Sonuçlar

* Adapter kodu değişmedi; inventory'nin iki deposu ve platformun hata mesajı kopyası devreyi kendiliğinden aldı.
* Redis kapalıyken tutma isteği ilk 5 çağrıdan sonra komut süresini beklemez; `Unavailable` ve tablo yolu aynı.
* Devre bilinen yokluğu keser, ilk dalgayı değil: Redis kapandığı anda yolda olan istekler (ve her kopyada devre
  açılana kadarki beş çağrı) komut süresini bir kez bekler. Yük altında p95 3,5 s'den 1 s'ye indi, sıfıra değil.
* Devre kesici çekirdeği (kayıt, log, sayaçlar, ayar kaydı) `platform.resilience`'ta; `ServiceClientResilience`
  yalnızca yeniden deneme politikasını ve HTTP'ye özgü yüklemleri tutar.
* Testlerde Redis'in iki "yok" hali var: `UnreachableRedis` (dinlenmeyen port, anında red) ve `SilentRedis` (bağlantıyı
  kabul eder, yanıt vermez: komut süresini bekleten takılı Redis).

### Doğrulama

* Birim (`platform-starter`, ağsız): `ResilientStringRedisTemplateTest` (6: ulaşılamama ve komut süresi devreyi açar ve
  açık devre komutu Redis'e göndermeden `RedisCircuitOpenException` fırlatır, `RedisSystemException` devreyi açmaz,
  yarı açık deneme kapatır / yeniden açar, başarılı komut geçer); `ResilientExchangeAdapterTest` (12) ortak kayıtla
  değişmeden geçer.
* `RedisNamespaceTest`: ad alanı ayarlıyken bağlamdaki `StringRedisTemplate` devreli şablondur, ayar yokken ikisi de
  kurulmaz. platform birim testleri tam (`test`, 418) yeşil.
* inventory `SlotHoldCircuitBreakerIT` (9): `SilentRedis` (bağlantıyı kabul eder, yanıt vermez; komut süresi 500 ms,
  devre 3 çağrı) ile `AbstractSlotHoldApiIT`'in yedi akışı tabloda; depo düzeyinde üç çağrı ≥ 450 ms ve `Unavailable`,
  devre `OPEN`, dördüncü çağrı < 100 ms; API'den üç tutma sonrası devre açık, dördüncü tutma 500 ms'nin altında ve
  tabloda.
* `SlotHoldFallbackIT` (7), `QuantityHoldFallbackIT` (10): `UnreachableRedis` platformun devreli şablonunu kullanır;
  beş düşüşten sonra devre açılır, akış değişmez. inventory birim testleri tam (`test`) yeşil.
* `ServiceClientResilienceIT` (9, WireMock) ve `ProblemDetailIT` (26): HTTP devresi ortak kayıttan kurulunca da aynı;
  test dilimi `ReservationResilienceAutoConfiguration`'ı içerir.
* ArchUnit: platform 13, inventory 26 (yeni paket `@NullMarked`; `RedisCircuitOpenException` statik fabrikada kurulur).
* kind ve Gatling ölçümleri yukarıda.
* CI (d4180f2) yeşil: build (platform, beş servis, mimari kurallar, load-tests), imajlar, config, terraform, kind
  (smoke), sonar. İlk koşu (a477546) booking'in sözleşme testlerinde düştü: dilim devre kaydını içermiyordu
  (step-07.1 "Kır ve gör" 6).

## Seçeneklerin Artı ve Eksileri

### Platformun `StringRedisTemplate`'i (seçilen)

* İyi, çünkü tek nokta: şablonun her yolu çekirdek `execute`'tan geçer; adapter'lar ve gelecekteki Redis kullanıcıları
  hiçbir şey yapmaz.
* İyi, çünkü devre açıkken fırlayan tip zaten yakalanan tiptir; yedek yol kodu değişmez.
* Kötü, çünkü Spring Data Redis'in iç yapısına (hangi metodun çekirdek olduğu) dayanır; sürüm yükseltmede testler
  (`ResilientStringRedisTemplateTest`, `SlotHoldCircuitBreakerIT`) bunu yakalar. Pub/sub dışarıda kalır.

### Adapter'larda açık sarmalama

* İyi, çünkü görünür: hangi çağrının devreden geçtiği kodda yazar.
* Kötü, çünkü üç sınıfta on beş çağrı tek tek sarılır, yeni Redis çağrısı yazan unutabilir; ADR-0069'un "tek yerde"
  etkenine ters.

### `RedisConnectionFactory` dekoratörü

* İyi, çünkü pub/sub dahil her şeyi kapsar.
* Kötü, çünkü Lettuce'ta `getConnection()` Redis kapalıyken başarısız olmaz (paylaşılan bağlantı tembeldir), hata
  komutta çıkar; komutlar `RedisConnection`'ın alt arayüzlerinden (`keyCommands()`, `scriptingCommands()`) gider,
  proxy zinciri her alt arayüzü de sarmak zorunda kalır.

### Lettuce `REJECT_COMMANDS`

* İyi, çünkü bağlantı koptuğu bilinirken bekleme sıfır, kod yok (`LettuceClientConfigurationBuilderCustomizer` ile tek
  satır).
* Kötü, çünkü kısa kopmada da komut düşer; "takılı" Redis'i (bağlı ama yanıt vermiyor) görmez; log ve metrik vermez.
  Devre ikisini de kapsar; ikinci mekanizma eklenmedi.

### Her `DataAccessException` düşüş

* İyi, çünkü kural tek satır.
* Kötü, çünkü hatalı bir Lua betiği ya da yanlış tipte anahtar Redis'i herkes için devre dışı bırakır, tutmalar
  gereksiz yere tabloya gider.

## Ek Bilgiler

* Lettuce istemci seçenekleri, `disconnectedBehavior` ve yeniden bağlanma:
  <https://redis.github.io/lettuce/advanced-usage/#client-options>
* Spring Data Redis şablon ve hata çevirisi (`LettuceExceptionConverter`: `RedisConnectionException` →
  `RedisConnectionFailureException`, `RedisCommandTimeoutException` → `QueryTimeoutException`):
  <https://docs.spring.io/spring-data/redis/reference/redis/template.html>
* Resilience4j devre kesici (`recordException`, yarı açık, `tryAcquirePermission`/`onSuccess`/`onError`):
  <https://resilience4j.readme.io/docs/circuitbreaker>
* Issue #61; ilgili ADR'ler: 0029 (süreler), 0032/0040 (yedek yol), 0033 (ölçüm ve havuz), 0062 (metrikler), 0069
  (HTTP devresi).

**Güncelleme (2026-12-21, [ADR-0072](0072-kafka-avro-olaylar-bildirim.md)):** step-08.2 aynı kayda üçüncü devreyi
ekledi: olay yayınının devresi `kafka` (`platform.messaging.KafkaPublishCircuit`, `reservation.kafka.circuit-breaker.*`,
varsayılanlar `CircuitBreakerSettings`'inkiler). Ölçüm Redis'tekiyle aynı biçimdeydi: broker kapalıyken her rezervasyon
`max.block.ms` (2 s) bekledi, devreyle ilk üç istekten sonra 50–63 ms. Düşüş yalnızca ulaşılamama (Kafka'nın yeniden
denenebilir hataları, kayıt servisine G/Ç hatası); şemanın reddi başarı.

**Güncelleme (2026-12-22, [ADR-0073](0073-baglanti-ve-istemci-ayarlari.md)):** Lettuce bağlantı kopukken komutu artık
tamponlamaz, reddeder (`disconnectedBehavior=REJECT_COMMANDS`, `LettuceClientOptions`): "Lettuce `REJECT_COMMANDS`"
seçeneği bu ADR'de devrenin yerine geçemediği için elenmişti, step-08.3'te devrenin **yanına** geldi. Reddedilen komut
Spring'de `RedisSystemException` (sebebi Lettuce `RedisException`) olur; `isRedisDown` sunucudan gelmeyen her Lettuce
hatasını (sebep `RedisCommandExecutionException` değilse) yokluk sayar. Deneyde (Testcontainers Redis, bağlantı
açıkken kapsayıcı öldürüldü) komut başına 1000 ms bekleme 0 ms'ye indi (ADR-0073).
