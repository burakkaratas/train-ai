---
status: "accepted"
date: 2026-12-16
decision-makers: [proje ekibi]
---

# Redis: tek sunucu (Redis 8.12), servis başına ACL kullanıcısı ve anahtar öneki; Lettuce; bellek dolunca anahtar atılmaz, kalıcılık yok

## Bağlam ve Problem

step-04'te iki şey Redis'e taşınıyor:

* Hata kataloğunun servisler arası önbelleği (L2) ve değişikliğin her kopyaya duyurulması (pub/sub). step-04.2'de.
* Slot tutma: kullanıcı slotu seçince birkaç dakikalığına başkasına verilmez (`SET NX PX`). step-04.4'te.

Bu alt adım (step-04.1) yalnızca altyapıyı kuruyor; Redis'i henüz hiçbir iş kodu kullanmıyor. Bu yüzden step-04 beş alt
adıma bölündü: 04.1 altyapı, 04.2 katalog L2 ve pub/sub, 04.3 slot modeli, 04.4 slot tutma, 04.5 Gatling yük
testi.

Dört soru var:

1. **Hangi sunucu, hangi istemci?** Redis 2024'te açık kaynak lisansını bıraktı, 2025'te (Redis 8) AGPLv3'ü bir
   seçenek olarak geri ekledi. Bu arada Linux Foundation, Redis 7.2'den Valkey'i çatalladı.
2. **Dört servis tek Redis'te birbirinden nasıl ayrılır?** PostgreSQL'de servis başına rol ve şema seçmiştik
   (ADR-0022).
3. **Bellek dolunca ve Redis yeniden başlayınca ne olur?** Redis'te biri yeniden okunabilen (katalog), öbürü
   kaybolursa zarar veren (slot tutma) iki tür veri duracak.
4. **Redis hangi projelere girer?**

## Karar Etkenleri

* Bir servis başka servisin verisini okuyamamalı, silememeli; yanlışlıkla da (önek hatası, `FLUSHALL`).
* Slot tutması sessizce kaybolmamalı: kaybolan tutma, aynı slotun iki kişiye satılması demek.
* Testler yereldekiyle aynı Redis'e, aynı kullanıcılara ve aynı ayarlara karşı koşmalı (ADR-0022'deki gibi tek betik).
* Servis kod yazmamalı: bağlantı ayarları platform-starter'da, bağımlılık build-logic'te.
* Redis takılırsa istek uzun süre beklememeli.

## Değerlendirilen Seçenekler

Sunucu:

* **Redis 8.12** (AGPLv3, RSALv2 ya da SSPLv1, kullanıcı seçer)
* **Valkey 9.2** (BSD 3-Clause, Linux Foundation)

İstemci:

* **Lettuce** (Spring Boot'un varsayılanı)
* **Redisson**
* **Jedis**

Ayrım:

* **ACL: servis başına kullanıcı ve anahtar öneki**
* **Veritabanı numarası** (`SELECT 0-15`)
* **Ortak kullanıcı, önek yalnızca kodda**
* **Servis başına ayrı Redis**

Bellek ve kalıcılık:

* **`noeviction`, kalıcılık yok**
* **`noeviction` ve AOF** (her saniye diske)
* **`volatile-lru`, kalıcılık yok**

Kapsam:

* **Dört servis; gateway step-12'de**
* **Beş proje, gateway dahil**

## Karar

* **Sunucu: Redis 8.12.2.** Spring Data Redis'in hedeflediği sunucu; belgeler ve roadmap "Redis" diyor. AGPLv3'ün ağ
  maddesi yalnızca Redis'i değiştirip ağ üzerinden başkalarına sunana yükümlülük getirir; Redis'i değiştirmeden
  içeride kullanmak bunu etkilemez.
* **İstemci: Lettuce** (Spring Boot 4.2'de 7.7). Ek bağımlılık yok; tek bağlantı thread'ler arasında paylaşılır;
  pub/sub ve Lua betikleri var.
* **Ayrım: ACL.** Her servisin bir Redis kullanıcısı var (`inventory`, `booking`, ...). `inventory` yalnızca `inventory:` ile
  başlayan anahtarlara ve kanallara erişir. Tehlikeli komutlar yasak, `default` kullanıcı kapalı.
* **Bellek: `noeviction`, kalıcılık yok.** Bellek dolunca Redis anahtar atmaz, yeni yazmayı hatayla reddeder. Yeniden
  başlayınca boş açılır. Her anahtarın süresi (TTL) olmalı.
* **Kapsam: veritabanı olan dört servis.** Gateway'de hata kataloğu yalnızca dosyadan, rate limit step-12'de; Redis
  o zaman girecek.

### Ayrıntılar

**Kullanıcılar ve yetkiler (`redis/start.sh`).** Betik ACL dosyasını ortam değişkenlerinden yazar ve Redis'i
başlatır. docker compose ve testler (Testcontainers) aynı betiği çalıştırır.

```text
user default off
user admin on >... ~* &* +@all
user inventory on >... resetkeys ~inventory:* resetchannels &inventory:* +@all -@dangerous +info -select
```

* `~inventory:*`: anahtar kalıbı. `booking:x`'e her erişim `NOPERM`; `inventoryx:` başka bir önektir, o da reddedilir.
* `&inventory:*`: pub/sub kanal kalıbı. Redis 7'den beri kanallar varsayılan olarak kapalıdır (`acl-pubsub-default
  resetchannels`); açıkça yazılmalı.
* `-@dangerous`: `FLUSHALL`, `FLUSHDB`, `KEYS`, `CONFIG`, `DEBUG`, `SHUTDOWN`, `MONITOR`, `ACL` ve benzerleri yasak.
  Anahtar kalıbı `FLUSHALL`'ı durdurmaz (anahtar almaz); bu yüzden kategori de kapalı.
* `+info`: `INFO` de tehlikeli kategorisinde, ama Spring Boot'un sağlık denetimi (`/actuator/health`) onu çağırır.
  Kapalı kalsa servis hep `DOWN` görünürdü.
* `-select`: herkes 0 numaralı veritabanında. Ayrım önekle; numara ayrımı Redis Cluster'da yoktur.
* `admin` yalnızca elle bakım ve testlerdeki sunucu ayarı denetimi için; servisler kullanmaz.
* Parolalar ortamdan (`INVENTORY_REDIS_PASSWORD`, ...); yoksa yerel varsayılan kullanıcının adı. ACL dosyası yalnızca
  Redis'in kullanıcısına okunur (`600`), Redis root olmadan çalışır.

**Bellek ve kalıcılık.**

* `maxmemory 256mb`, `maxmemory-policy noeviction`. `volatile-lru` gibi bir politika bellek dolunca süresi olan
  anahtarlardan birini atar; bu bir slot tutması olabilir. `noeviction`'da yazma hata verir; hata görünür, slot
  iki kez satılmaz.
* `save ""`, `appendonly no`: diske hiç yazılmaz. Yeniden başlayınca tutmalar kaybolur. Bunun etkisi: o anda slotu
  tutan kullanıcı tutmayı kaybeder ve slotu yeniden seçmesi gerekir; slot satılmış olmaz (satış veritabanında,
  step-05). Katalog önbelleği veritabanından yeniden okunur.
* Bu yüzden her anahtar süreyle yazılır: süresiz bir anahtar `noeviction`'da belleği kalıcı olarak doldurur.

**Bağlantı (platform-starter `RedisDefaultsEnvironmentPostProcessor`).** Servis yalnızca önekini verir:

```yaml
reservation:
  redis:
    namespace: inventory
```

| Ayar | Değer | Neden |
|---|---|---|
| `spring.data.redis.host`, `port` | `localhost:6379` | docker compose |
| `spring.data.redis.username` | önek (`inventory`) | ACL kullanıcısı |
| `spring.data.redis.client-name` | önek | Redis'te `CLIENT LIST`'te ve yavaş komut kaydında görünür |
| `spring.data.redis.connect-timeout` | `2s` | |
| `spring.data.redis.timeout` | `1s` | Lettuce'un varsayılanı 60 saniye; Redis takılınca istek bir dakika beklerdi |
| `spring.data.redis.password` | önek, yalnızca `local` profilinde | Üretimde `SPRING_DATA_REDIS_PASSWORD` verilmezse bağlantı açılmaz |

* Önek aynı zamanda ACL kullanıcısının adı: küçük harf, rakam ve alt çizgi. `:` ya da `*` içeren bir önek ACL kalıbını
  bozardı; uygulama açılmaz (`PLT-SYS-0003`).
* Anahtar ve kanal adlarını `RedisNamespace` kurar: `namespace.key("hold", slotId)` → `inventory:hold:<id>`. Ad kodda elle
  yazılmaz.

**Mimari kural.** Spring Data Redis ve Lettuce yalnızca `adapter.out.redis` paketinde kullanılabilir
(`REDIS_STAYS_IN_ITS_ADAPTER`). JPA kuralı (`PERSISTENCE_STAYS_IN_ITS_ADAPTER`) `org.springframework.data` paketini
tümden yasaklıyordu; Spring Data Redis o paketin altında olduğu için JPA kuralından çıkarıldı.

**Testler.** platform-starter testFixtures `ReservationRedis`: aynı imaj, aynı başlatma betiği; JVM başına bir
container. `reservation.redis.namespace` ayarlı her Spring testine kendiliğinden bağlanır (`ContextCustomizerFactory`,
ADR-0022'deki PostgreSQL gibi).

### Ne nerede?

| Yer | Ne |
|---|---|
| `redis/start.sh` | Kullanıcılar, yetkiler, bellek ve kalıcılık ayarı; compose ve testler aynı betik |
| `compose.yaml` `redis` | Redis 8.12.2, port 6379, sağlık denetimi |
| build-logic `reservation.redis` | Spring Data Redis ve Lettuce, dört serviste |
| platform-starter `redis/` | Bağlantı varsayılanları, `RedisNamespace` |
| platform-starter testFixtures `ReservationRedis`, `AbstractRedisIsolationIT` | Testlerde Redis, dört serviste yalıtım testi |
| architecture-rules `REDIS_STAYS_IN_ITS_ADAPTER` | Redis yalnızca `adapter.out.redis`'te |

### Sonuçlar

* İyi: bir servisin hatası başka servisin anahtarlarını silemez; `FLUSHALL` da çalışmaz.
* İyi: slot tutması bellek baskısında sessizce kaybolmaz; hata görünür.
* İyi: test ve yerel ortam aynı kullanıcılar ve ayarlarla.
* İyi: Redis takılırsa istek en çok 1 saniye bekler.
* Kötü: Redis yeniden başlayınca o andaki tutmalar kaybolur; kullanıcı slotu yeniden seçer.
* Kötü: bellek dolarsa yazma hata verir; tutma alınamaz. Bunun ölçümü step-06'da (bellek kullanımı alarmı).
* Kötü: AGPLv3. Redis'i değiştirip dağıtmak gerekirse kaynak açılmalı; Valkey'e geçiş protokol aynı olduğu için kolay.
* Kötü: Spring Data Redis'in `select` ve paylaşılan bağlantı gibi kısıtları var; numara ayrımı zaten seçilmedi.

### Doğrulama

* `RedisDefaultsEnvironmentPostProcessorTest` (11): bağlantı ayarları, süreler, parola yalnızca `local`'de, servisin
  ayarı üstün, öneksiz projeye bir şey eklenmez, geçersiz önek (`Event`, `inventory:*`, `inventory-service`) uygulamayı
  durdurur.
* `RedisNamespaceTest` (2): anahtar ve kanal adları; bean yalnızca önek varsa.
* `RedisIsolationIT` dört serviste (7, gerçek Redis):
  * Kendi kullanıcısıyla ve kendi adıyla bağlanır (`CLIENT INFO`).
  * Kendi anahtarını yazar ve okur; başka servisin anahtarını okuyamaz, yazamaz, silemez, kanalına yayın yapamaz.
  * `FLUSHALL`, `KEYS`, `CONFIG GET`, `SELECT` reddedilir.
  * Sağlık denetimi servisin kullanıcısıyla çalışır (`INFO`).
  * Sunucu `noeviction`, `save ""`, `appendonly no`; parolasız bağlantı `NOAUTH`.
* Bozma denemeleri (betik ya da kod bozulup testler koşuldu, sonra geri alındı):
  * ACL gevşetildi (`~* &*`): başka servisin anahtarı ve kanalı testi kırıldı ("Expecting code to raise a throwable").
  * `+info` kaldırıldı: sağlık denetimi `DOWN`.
  * `maxmemory-policy volatile-lru`: sunucu ayarı testi kırıldı.
  * inventory-service `application` paketinde `StringRedisTemplate` kullanan bir sınıf: `REDIS_STAYS_IN_ITS_ADAPTER` kırıldı.

## Seçeneklerin Artı ve Eksileri

### Redis 8.12 (seçilen)

* İyi: Spring Data Redis'in resmi hedefi; Redis 8 ile JSON, arama ve zaman serisi modülleri imajda.
* Kötü: lisans üçlü; AGPLv3'ü kurum politikası yasaklayabilir.

### Valkey 9.2

* İyi: BSD; bulut sağlayıcıların yönetilen hizmeti; protokol aynı, Lettuce çalışır.
* Kötü: Spring Data Redis Valkey'i resmi olarak test etmiyor; resmi destek ayrı bir projede (Spring Data Valkey).
  Redis 7.2 sonrasındaki özellikler (ör. Redis 8 modülleri) yok.

### Lettuce (seçilen)

* İyi: Spring Boot'un varsayılanı; tek, thread-safe bağlantı; sanal thread'lerle (ADR-0003) uyumlu, havuz gerekmez.
* Kötü: dağıtık kilit gibi hazır yapılar yok; gerekirse elle (`SET NX PX`, Lua).

### Redisson

* İyi: hazır dağıtık kilit, semafor, near-cache.
* Kötü: ayrı starter ve API; bazı özellikler ücretli sürümde. Bu projede amaç `SET NX PX`'i görmek.

### Jedis

* İyi: basit, senkron.
* Kötü: bağlantı havuzu gerekir; Spring Boot'ta ikinci seçenek.

### ACL: servis başına kullanıcı ve önek (seçilen)

* İyi: sunucu zorlar; bir hata başka servisin verisine dokunamaz. PostgreSQL'deki rol ve şemanın karşılığı.
* Kötü: ACL dosyası ve servis başına parola yönetilmeli; önek kodda da doğru yazılmalı (`RedisNamespace`).

### Veritabanı numarası

* İyi: kurulum yok.
* Kötü: yalıtım değil: herkes `SELECT` ile başka numaraya geçer. Redis Cluster numaraları desteklemez; pub/sub
  numaradan bağımsızdır.

### Ortak kullanıcı, önek yalnızca kodda

* İyi: en basit.
* Kötü: bir önek hatası ya da `FLUSHALL` tüm servisleri etkiler.

### Servis başına ayrı Redis

* İyi: tam yalıtım, ayrı bellek.
* Kötü: yerelde ve testlerde dört kat kaynak; ADR-0022'deki tek veritabanı kararıyla çelişir.

### `noeviction`, kalıcılık yok (seçilen)

* İyi: tutma sessizce kaybolmaz; disk yok, en hızlısı.
* Kötü: yeniden başlayınca tutmalar kaybolur; bellek dolunca yazma hata verir.

### `noeviction` ve AOF

* İyi: yeniden başlayınca tutmalar geri gelir (en çok son 1 saniyelik yazı kaybolur).
* Kötü: volume ve disk yazma maliyeti; dakikalık tutmalar için kazanç küçük.

### `volatile-lru`

* İyi: önbellek için doğal: bellek dolunca eski kopya atılır.
* Kötü: bir slot tutması da atılabilir; slot iki kişiye verilir.

### Dört servis (seçilen)

* İyi: gateway Redis'i kullanana kadar ona bağlanmaz; açılışta boşuna Redis beklemez, sağlık denetimine girmez.
* Kötü: step-12'de gateway için ayrı bir adım.

### Beş proje

* İyi: hepsi aynı.
* Kötü: gateway kullanmadığı bir şeye bağımlı olur; Redis kapalıyken sağlığı `DOWN` görünür.

## Ek Bilgiler

* **İlgili kararlar:** ADR-0022 (PostgreSQL, servis başına rol ve şema: aynı yaklaşım), ADR-0027 (L1 önbellek; L2
  step-04.2'de), ADR-0010 (mimari kurallar), ADR-0003 (sanal thread'ler). Sonraki: step-04.2 (katalog L2 ve pub/sub),
  step-04.4 (slot tutma), step-12 (gateway rate limit).
* **Kaynaklar:**
  * [Redis: ACL](https://redis.io/docs/latest/operate/oss_and_stack/management/security/acl/)
  * [Redis: Key eviction (`maxmemory-policy`)](https://redis.io/docs/latest/develop/reference/eviction/)
  * [Redis: Persistence (RDB, AOF)](https://redis.io/docs/latest/operate/oss_and_stack/management/persistence/)
  * [Redis: `SELECT` (Cluster'da yok)](https://redis.io/docs/latest/commands/select/)
  * [Redis: Licenses](https://redis.io/legal/licenses/)
  * [Valkey](https://valkey.io/), [Spring Data Valkey duyurusu](https://valkey.io/blog/spring-data-valkey/)
  * [Spring Boot: Redis](https://docs.spring.io/spring-boot/reference/data/nosql.html#data.nosql.redis)
  * [Spring Data Redis: Drivers (Lettuce, Jedis)](https://docs.spring.io/spring-data/redis/reference/redis/drivers.html)
  * [Redisson](https://redisson.org/)
  * [Redis 8.12.2 sürümü](https://github.com/redis/redis/releases/tag/8.12.2), [Valkey 9.2.2 sürümü](https://github.com/valkey-io/valkey/releases/tag/9.2.2)

**Güncelleme (2026-12-21, [ADR-0070](0070-redis-devre-kesici.md)):** `stringRedisTemplate` bean'ini artık platform verir
(`ResilientStringRedisTemplate`): bağlantı ayarları yine buradan, komutlar step-07.1'in devre kesicisinden geçer. Komut
süresi (1 s) devrenin "düşüş" ölçüsü oldu: `QueryTimeoutException` Redis'in yokluğu sayılır.

**Güncelleme (2026-12-23, [ADR-0077](0077-gateway-hiz-siniri-devre-kesici-sureler.md)):** gateway de bir Redis kullanıcısı oldu (`~gateway:*`,
`GATEWAY_REDIS_PASSWORD`): yalnızca hız sınırının sayaçları. `infra/redis/start.sh`, compose ve kind'ın sırları
güncellendi.

**Güncelleme (2026-12-23, [ADR-0085](0085-rapor-onbellegi-ve-sorgu-sinirlari.md)):** reporting-service de bir Redis kullanıcısı oldu (`~reporting:*`,
`REPORTING_REDIS_PASSWORD`): raporların önbelleği, her anahtar 30 s süreli. `infra/redis/start.sh` ve compose
güncellendi; kind'ın sırrı reporting kind'a gelince (14.13).
