---
status: "accepted"
date: 2026-12-23
decision-makers: [proje ekibi]
---

# Rapor önbelleği ve sorgu sınırları: raporlar Redis'te 30 saniye (anahtarda rapor, kapsam, parametreler; Redis yoksa doğrudan ClickHouse), okuma modelinin sorguları süreli ve devreli (ulaşılamama 502, devre açıkken 503 ve `Retry-After`), salt okur profile bellek sınırı

## Bağlam ve Problem

Rapor uç noktaları (ADR-0081, ADR-0083) her istekte ClickHouse'a gider. Aynı pano (14.11'in backoffice'i) aynı
raporu birkaç saniyede bir yeniler; okuma modeli zaten en çok bir dakika geride (refreshable MV'ler dakikada bir,
tazelik hedefi 60 s, ADR-0078). Okuyucunun dakikalık kotası (1200 sorgu, ADR-0079) kalabalık bir panoda dolar.

İkinci sorun okuyucunun yokluğu. 14.5 yazarın sürelerini sınırladı; okuyucunun havuzunda süre yoktu: donmuş bir
ClickHouse'ta istek sürücünün sınırsız beklemesine kalırdı, her istek bir thread ve bağlantıyı tutardı. Servisler arası
çağrıda (ADR-0069) ve Redis'te (ADR-0070) devre kesici var; ClickHouse'ta yok.

Sorular:

* Önbellek nerede ve neyle (Redis, servis belleği, ClickHouse'un kendi önbelleği)?
* Anahtar ne: başka sağlayıcının raporu önbellekten okunmasın.
* Süre ne kadar?
* ClickHouse donmuş ya da kapalıyken rapor ne döner, ne kadar sürede?
* Sunucu tarafında hangi sınırlar eksik?

## Karar Etkenleri

* Kapsam önbellekte de korunmalı: kabul kriteri "anahtardan kapsam çıkarılınca test düşer".
* İsabette ClickHouse'a gidilmemeli.
* Önbellek raporun doğruluğunu değiştirmemeli: Redis yoksa rapor yine gelir.
* Tazelik hedefini (60 s) aşmamalı; `asOf` verinin anını yine doğru söylemeli.
* Projenin var olan parçaları: servis başına Redis kullanıcısı (ADR-0029), devre kayıt defteri (ADR-0069).

## Değerlendirilen Seçenekler

1. **Redis'te cache-aside, uygulama katmanında port; okuyucuya süre ve devre platformda** (seçilen).
2. Spring Cache (`@Cacheable`, `RedisCacheManager`).
3. Servis belleğinde önbellek (Caffeine).
4. ClickHouse'un sorgu önbelleği (`use_query_cache`).
5. Önbellek yok, yalnızca sınırlar.

## Karar

Seçenek 1. **Sorulmadı, önerilen seçildi** (kullanıcının kuralı: soru sorma, önerileni uygula).

### Önbellek

* **Port** `ReportCache` (uygulama katmanı), adaptör `RedisReportCache` (`adapter.out.redis`; ArchUnit Redis'i
  dışarıda yasaklar). Portun ilk argümanı `ReportScope`: raporların ArchUnit kuralı (ADR-0081) önbelleği de kapsar,
  kapsamsız önbellek yazılamaz.
* **Anahtar** okunur biçimde: `reporting:report:<rapor>:<kapsam>:<parametreler>`. Kapsam `provider=<uuid>` ya da
  yöneticinin `all`'u; parametreler adlarına göre sıralı, `null` olan girmez, değerler ISO (`2026-12-24`,
  `2026-12-24T00:00:00Z`):

```text
reporting:report:revenue:provider=0193...:from=2026-12-24&to=2026-12-26
reporting:report:revenue:all:from=2026-12-24&to=2026-12-26
reporting:report:bookings:provider=0193...:after=MTc2...&from=...&size=20&status=CONFIRMED&to=...
reporting:report:occupancy-event:provider=0193...:event=0194...
```

* **Değer** raporun JSON'u (platformun `JsonMapper`'ı, ADR-0071), **süre** 30 s (`reporting.cache.ttl`). Yanıtın
  `asOf`'u değeriyle birlikte saklanır: rapor en çok 30 s daha eski, ne kadar eski olduğunu yine söyler. Süre tek
  başına tazelik hedefinin (60 s) altında (ADR-0078'in koşulu); ama refreshable MV'li raporlarda en kötü durumda
  yenileme ve önbellek toplanır (60 + 30 s). Hedef p95; ölçüsü 14.9'da, gerekirse süre kısalır.
* **Hata saklanmaz:** bulunamayan etkinlik (404) her istekte okuma modeline gider.
* **Redis'in hatası ıskalamadır:** ulaşılamıyor ya da devresi açık (ADR-0070) ise rapor okuma modelinden. Okunamayan
  değer (sürümler arası biçim değişikliği) de ıskalama, üstüne yazılır.
* **Kapsam dışı:** aynı anahtarın eşzamanlı ıskalamaları birleşmez (stampede); 30 s'de bir sağlayıcı başına birkaç
  sorgu. Olayla geçersiz kılma yok: süre dolar.
* Redis'te yeni kullanıcı `reporting` (`infra/redis/start.sh`, `~reporting:*`); kind'daki sırrı 14.13'te.

### Okuyucunun süresi ve devresi (platform)

* **Süre:** `reservation.clickhouse.reader.query-timeout` (15 s): her ödünç bağlantıya ağ süresi
  (`ClickHouseReaderPool`, yazarınki gibi, ADR-0082), bağlantının kurulması, alınması ve doğrulanması da bu kadar.
  Sunucunun kendi sınırından (`max_execution_time` 10 s) uzun: yavaş sorguyu sunucu keser, süre donmuş sunucu için.
* **Devre:** `ClickHouseReads`, adı `clickhouse`, ortak kayıtta (aynı log ve metrikler). Düşüş ulaşılamama ve süre
  (zincirde `IOException`, geçici SQL ya da Spring erişim hatası); sorgunun kendi hatası (sözdizimi, yetki, satır
  politikası) başarı. Varsayılanlar ADR-0069'unkiler (son 10 çağrının yarısı, 10 s açık).
* **Yanıt:** devre kapalıyken ulaşılamama `PLT-API-0001` (502), açıkken sorgu denenmez: `PLT-API-0004` (503) ve
  `Retry-After: 10`. Önbellekteki rapor ClickHouse kapalıyken de gelir.
* Okuma modelinin adaptörü her okumayı devreden geçirir; önbellek devrenin önünde.

### Sunucunun sınırları

Salt okur profilde süre, okunan satır, sonuç satırı ve dakikalık kota 14.2'den (ADR-0079). Eksik olan bellek:
`max_memory_usage` 1 GB (`MEMORY_LIMIT_EXCEEDED`); okuyucu yükseltemez (`readonly`).

### AWS'de

ElastiCache (Redis OSS 7+, ACL kullanıcıları) aynı kullanıcı ve önekle; parola Secrets Manager'dan. ClickHouse
Cloud'da profil sınırları SQL ile (`CREATE SETTINGS PROFILE`), aynı değerler.

### Doğrulama

* reporting `ReportCacheIT` 4: isabette ClickHouse'a gidilmez (ClickHouse dondurulmuşken rapor gelir, kalan süre en
  çok 30 s); başka kapsam (yönetici, başka sağlayıcı) önbelleği okumaz; beş raporun her biri önbellekten gittiği gibi
  döner; donmuş ClickHouse'ta yeni rapor 502, beş düşüşten sonra beklemeden 503 ve `Retry-After`.
* reporting `ReportsWithoutRedisIT` 1 (Redis'e ulaşılamıyor: on rapor 200, ClickHouse'tan), `RedisIsolationIT` 7
  (`reporting` kullanıcısı yalnızca kendi ön ekini görür), birim 70 (anahtar sınamaları, servislerin önbellek
  anahtarları), entegrasyon toplam 137, PIT %100 (36/36).
* Platform `ClickHouseReadsTest` 8 (ulaşılamamanın beş biçimi 502, sorgunun kendi hatası ve yanıt devreyi açmaz, açık
  devre sorgulamaz), `ClickHouseMigratorIT` 15 (yanıt vermeyen sorgu 1 s'de kesilir; ulaşılamayan ClickHouse'ta devre
  açılır, bozuk SQL açmaz), `ClickHouseIsolationIT` 10 (okur bellek sınırını kaldıramaz); PIT'e `ClickHouseReads`
  eklendi (9/9; modül 86/91, kalan beşi eski paketlerde).
* Gatling `ReportCacheSimulation`: isabet p95 8 ms (3000 istek), ıskalama p95 29 ms (150 istek), hata 0; ClickHouse'a
  yalnızca ıskalamalar gitti (`system.query_log`).
* Kır ve gör 9/9: anahtarda sağlayıcı ya da parametre değeri yok, süre 1 saat, önbellek okunmuyor, Redis'in hatası
  yutulmuyor, ağ süresi sınırsız, devre yok, ulaşılamama tanınmıyor, bellek sınırı yok; her biri bir testi düşürdü.

## Seçeneklerin Artı ve Eksileri

### Redis, cache-aside, port (seçilen)

* İyi, çünkü servisin bütün kopyaları aynı önbelleği paylaşır; Redis zaten var, kullanıcı ve önek kuralı hazır.
* İyi, çünkü anahtarı kod kurar: kapsam portun zorunlu argümanı, ArchUnit kuralı kapsar, anahtar okunur.
* İyi, çünkü Redis yoksa rapor yine gelir; önbellek hızlandırır, doğruluk okuma modelinde.
* Kötü, çünkü eşzamanlı ıskalamalar birleşmez; JSON yazma ve okuma her istekte.

### Spring Cache

* İyi, çünkü bir annotation; `RedisCacheManager` süre ve önek verir.
* Kötü, çünkü anahtar SpEL'de, metot argümanlarından: kapsamın anahtarda olduğunu derleyici ve ArchUnit göremez;
  proxy'nin kendi çağrısı (aynı sınıf) önbelleği atlar. Hata ve `null` saklama kuralı ayarda gizli.

### Servis belleği (Caffeine)

* İyi, çünkü ağ yok, en hızlı.
* Kötü, çünkü kopya başına ayrı önbellek: üç kopyada aynı rapor üç kez hesaplanır ve kopyalar farklı yanıt verir.

### ClickHouse sorgu önbelleği

* İyi, çünkü kod yok; sonuç sunucuda.
* Kötü, çünkü satır politikalı tabloda kapsam ayarla gelir (ADR-0084): önbelleğin ayarı anahtara katıp katmadığı
  sürüme bağlı, sızıntı riski; isabet yine ağ ve kota harcar; ClickHouse kapalıyken bir şey dönmez.

### Önbellek yok

* İyi, çünkü en basit, her yanıt taze.
* Kötü, çünkü pano yüküyle kota dolar; kabul kriterini karşılamaz.

## Ek Bilgiler

* Redis: [`SET ... EX`](https://redis.io/docs/latest/commands/set/), [ACL](https://redis.io/docs/latest/operate/oss_and_stack/management/security/acl/).
* ClickHouse: [`max_memory_usage`](https://clickhouse.com/docs/operations/settings/settings#max_memory_usage),
  [sorgu karmaşıklığı sınırları](https://clickhouse.com/docs/operations/settings/query-complexity),
  [kotalar](https://clickhouse.com/docs/operations/quotas),
  [sorgu önbelleği](https://clickhouse.com/docs/operations/query-cache).
* [Spring Framework: cache abstraction](https://docs.spring.io/spring-framework/reference/integration/cache.html);
  [Resilience4j CircuitBreaker](https://resilience4j.readme.io/docs/circuitbreaker);
  [HikariCP](https://github.com/brettwooldridge/HikariCP#gear-configuration-knobs-baby).
* Adım: [step-14.8](../steps/step-14.8.md). İlgili: ADR-0029, ADR-0069, ADR-0070, ADR-0078, ADR-0079, ADR-0081,
  ADR-0082, ADR-0084. Issue #31.
* **Güncelleme (2026-12-24, [ADR-0091](0091-uctan-uca-tazelik-ve-rapor-yuk-testi.md)):** `ReportCacheSimulation` gecelik `load-test.yml`'da, gateway üzerinden koşuyor:
  isabet p95 16 ms, ıskalama p95 40 ms, 3351 istek, hata 0. Önbelleğin uçtan uca bedeli ölçüldü: onaydan sağlayıcının
  ekranında görünmeye p95 ~30 s (önbelleksiz okuma modeli ~4 s); 30 s'lik süre tazelik hedefinin (60 s) içinde.
