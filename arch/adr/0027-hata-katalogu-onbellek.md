---
status: "accepted"
date: 2026-12-16
decision-makers: [proje ekibi]
---

# Hata kataloğu: servis belleğinde önbellek; tablonun tamamı tek kopyada, arka planda yenileme, ölçümler

> **step-04.2 (ADR-0030):** değişiklik artık Redis pub/sub ile her kopyaya duyuruluyor; Redis'te paylaşılan bir kopya
> (L2) var; yenileme süresinin varsayılanı 30 saniyeden 5 dakikaya çıktı. Aşağısı step-02.6'daki karar.

## Bağlam ve Problem

ADR-0026'dan beri hata yanıtı `error_message` tablosunu okuyor: her hata yanıtı bir SQL sorgusu. Tablo neredeyse hep
boş olsa da sorgu her seferinde gidiyor. Bunun iki sonucu var:

* Yük altında, örneğin geçersiz token'larla gelen binlerce istekte, veritabanı hata mesajı için meşgul ediliyor.
* Veritabanı kapalıysa her hata yanıtı bağlantı havuzunun bekleme süresi kadar (Hikari'de varsayılan 30 saniye)
  gecikiyor, sonra dosyadaki mesaj geliyor. Veritabanının çöktüğü anda servisin bütün hata yanıtları da yavaşlıyor.

Katalog zincirinin planı baştan şuydu: önbellek → veritabanı → dosya (roadmap, "Hata tasarımı"). Bu adım servis
belleğindeki ilk katmanı (L1) ekliyor. Servisler arası önbellek (L2, Redis) ve temizleme mesajı step-04'te.

Üç soru var:

1. **Ne önbelleğe alınır?** Hata yanıtlarının çoğunda değişiklik yok; "bu kodun değişikliği yok" cevabı da önbellekte
   olmalı, yoksa önbellek en sık durumda işe yaramaz.
2. **Önbellek ne zaman tazelenir?** Değişikliği yapan servis kopyası kendi önbelleğini hemen güncelleyebilir. Soru öbür
   kopyalar ve elle SQL ile yapılan değişiklikler için.
3. **Önbelleğin çalıştığı nasıl görülür?**

## Karar Etkenleri

* Hata yanıtı veritabanını beklememeli; veritabanı kapalıysa da.
* Yöneticinin değişikliği, yaptığı servis kopyasında hemen görünmeli (ADR-0026'daki API davranışı değişmemeli).
* Başka bir kopyadaki değişikliğin ne kadar geç görüneceği bilinmeli ve ayarlanabilmeli.
* Dört serviste aynı; servis bir şey yazmamalı (platform-starter). Gateway'de veritabanı yok, önbellek de yok.
* step-04'teki iki katmanlı önbelleğe (L1 + Redis, pub/sub ile temizleme) engel olmamalı.

## Değerlendirilen Seçenekler

Ne tutulur:

* **Tablonun tamamı tek kopyada** (Caffeine, tek giriş; tüm satırlar bir haritada)
* **Anahtar başına, Caffeine** (`(code, locale)` başına bir giriş, boş sonuç da)
* **Spring `@Cacheable`** (depoya, `CaffeineCacheManager` ile)

Tazelik:

* **Arka planda yenileme** (`refreshAfterWrite`, 30 saniye)
* **Süre dolunca atma** (`expireAfterWrite`, 30 saniye)
* **Yalnızca elle temizleme** (süre yok)

Ölçüm:

* **Micrometer cache ölçümleri** (`CaffeineCacheMetrics`, Actuator)
* **Yalnızca log**

## Karar

* **Ne tutulur: tablonun tamamı tek kopyada.** `CachingErrorMessageStore`, depo arayüzünün (`ErrorMessageStore`)
  önbellekli gerçekleştirimi. Tablonun tüm satırları tek sorguyla bir haritaya okunur; değişikliği olmayan kod haritada
  yoktur ve bu da önbellekten yanıtlanır.
* **Tazelik: arka planda yenileme, 30 saniye.** Kopya 30 saniyeden eskiyse okunduğunda arka planda yenilenir; o sırada
  eski kopya döner. Bu servis kopyasındaki değişiklik (`PUT`, `DELETE`) kopyayı hemen atar.
* **Ölçüm: Micrometer.** `cache.gets{cache="error-messages", result="hit"|"miss"}` ve Caffeine'in diğer ölçümleri
  Actuator'da.

### Ayrıntılar

**Zincir.** Önbellek katalogda değil depoda:

```text
DatabaseErrorCatalog  →  CachingErrorMessageStore (Caffeine)  →  JdbcErrorMessageStore (error_message)
         ↓ (değişiklik yok, bozuk ya da veritabanı yok)
ClasspathErrorCatalog (dosyalar)
```

* Katalogdaki dil zinciri (ADR-0026) değişmedi: her dil için önce değişiklik, sonra dosya. Değişiklikler artık bellekteki
  haritadan geliyor.
* Haritada ham kalıp (`{0} kimlikli etkinlik yok.`) durur, biçimlenmiş mesaj değil: parametreler ve dil her yanıtta
  farklı. Biçimleme ve bozuk kalıbın dosyaya düşmesi katalogda kaldı.
* Yönetici listesi (`GET /api/v1/admin/error-messages`) önbellekten değil tablodan: kim, ne zaman değiştirdi.

**Tazelik ayrıntıları (Caffeine 3.3, `refreshAfterWrite`).**

* Yenileme okunurken başlar; kimse okumuyorsa tablo hiç sorgulanmaz. Kopya "süreden eski" olunca yenilenir: tam 30.
  saniyede değil, sonrasında (birim testi tam 30 saniyede eski kopyayı görür).
* Yenileme arka planda çalışır (`ForkJoinPool.commonPool()`). Hata yanıtı yenilemeyi beklemez.
* **Yenileme başarısızsa eski kopya kalır.** Caffeine hatayı loglar (`WARN`) ve yutar. Kopya eski sayılmaya devam eder,
  bir sonraki okuma yeniden dener; aynı anda tek yenileme çalışır. Veritabanı kapalıyken servis son bildiği mesajları
  göstermeye devam eder. ADR-0026'daki 30 saniyelik gecikme tuzağı yalnızca ilk yüklemede kalır.
* **İlk yükleme beklenir.** Servis açıldıktan sonraki ilk hata yanıtı tabloyu okur. O anda veritabanı kapalıysa hata
  `DatabaseErrorCatalog`'a gider ve dosyaya düşülür (ADR-0026'daki gibi); bir sonraki hata yeniden dener.
* **Bu kopyadaki değişiklik hemen görünür.** `save` ve `delete` önce tabloya yazar, sonra kopyayı atar
  (`invalidate`); bir sonraki hata yanıtı tabloyu yeniden okur.
* **Yarış.** Bir yenileme tabloyu okumuş ama henüz bitmemişken yönetici bir değişiklik yaparsa, biten yenilemenin eski
  kopyası kullanılmaz; Caffeine 3 bunu ayırt eder. Bunu bir birim testi iki gerçek thread'le doğruluyor.
* **Başka bir kopyadaki değişiklik en geç bir yenileme sonra görünür.** Örneğin iki inventory-service kopyası çalışırken
  birindeki değişiklik öbüründe 30 saniyeden kısa bir süre eski kalabilir. Elle SQL ile yapılan değişiklik de öyle.
  step-04'te Redis pub/sub ile her kopyaya temizleme mesajı gidecek; mesaj `invalidate()`'i çağıracak.
* Süre ayarlanabilir: `reservation.errors.cache.refresh` (varsayılan `30s`).

**Ölçümler.** Kopyanın istatistikleri açık (`recordStats`) ve Micrometer'a bağlı (`CaffeineCacheMetrics`):

| Ölçüm | Ne |
|---|---|
| `cache.gets{result=hit}` | Önbellekten yanıtlanan okuma |
| `cache.gets{result=miss}` | Kopya yoktu, tablo beklendi (ilk yükleme ya da `invalidate` sonrası) |
| `cache.load{result=success\|failure}` | Yükleme ve yenilemeler; `failure` artıyorsa veritabanına ulaşılamıyor |
| `cache.size` | Giriş sayısı (her zaman en çok 1: tek kopya) |

* Adres: `/actuator/metrics/cache.gets?tag=cache:error-messages`. Servislerde şimdilik yalnızca `health` ve `info` açık
  (step-06'da genişleyecek); `metrics` uç noktası elle açılır
  (`--management.endpoints.web.exposure.include=health,info,metrics`) ve token ister. Testler `MeterRegistry`'yi
  doğrudan okur.
* Spring Boot'un cache ölçümleri yalnızca `CacheManager`'daki önbellekler içindir. Bu önbellek orada değil; bağlama
  auto-configuration'da elle yapılıyor.

**Bağımlılıklar.** Caffeine Spring Boot BOM'unda (3.3.1), sürüm yazılmadı.

* Caffeine'i veritabanı olan servis getirir: build-logic `reservation.persistence`. platform-starter yalnızca derler
  (`compileOnly`), JDBC ve Flyway gibi (ADR-0026). Gateway'e girmez.
* Micrometer her serviste Actuator ile gelir; platform-starter yalnızca derler.
* Auto-configuration'ın koşuluna Caffeine eklendi (`@ConditionalOnClass`).

### Ne nerede?

| Yer | Ne |
|---|---|
| platform-starter `error/catalog/CachingErrorMessageStore` | Önbellek, yenileme, `invalidate` |
| platform-starter `error/admin/ErrorMessageCacheProperties` | `reservation.errors.cache.refresh` |
| platform-starter `error/admin/ReservationErrorMessageAutoConfiguration` | Önbellekli depo, ölçümlerin bağlanması |
| build-logic `reservation.persistence` | Caffeine, dört serviste |
| platform-starter testFixtures `AbstractErrorMessageOverrideIT` | Hata yanıtı önbellekten, dört serviste |

### Sonuçlar

* İyi: hata yanıtı tabloya gitmez; veritabanı kapalıyken de hızlıdır ve son bilinen mesajları gösterir.
* İyi: yöneticinin değişikliği yaptığı kopyada hemen görünür; API'nin davranışı değişmedi.
* İyi: önbelleğin çalıştığı ölçülerek görülür; step-06'da (LGTM) grafiğe döner.
* Kötü: başka bir servis kopyasında değişiklik 30 saniyeye kadar gecikir (step-04'e kadar). Bir kopya yeni, öbürü eski
  mesajı gösterebilir.
* Kötü: tablo büyürse her yenileme tümünü okur. Tablo yalnızca değişiklikleri tuttuğu için (ADR-0026) bu beklenmez;
  binlerce satıra çıkarsa anahtar başına önbelleğe geçilir.
* Kötü: kimse okumasa da kopya bellekte durur; tek bir küçük harita, önemsiz.

### Doğrulama

* `CachingErrorMessageStoreTest` (7, saat testin elinde):
  * Üç farklı okuma, biri değişiklik ikisi "yok", tek sorgu.
  * Bu kopyadaki kaydetme ve silme hemen görünür.
  * Başka yerdeki değişiklik tam 30. saniyede görünmez, 31. saniyede görünür.
  * Veritabanı kapalıyken yenileme başarısız, eski kopya döner; veritabanı açılınca bir sonraki okuma yeniler.
  * Kopya yokken veritabanı kapalıysa hata çağırana gider.
  * Yarış: yenileme okumuşken yapılan değişiklik kaybolmaz.
  * Ölçüm: bir kaçırma, iki isabet.
* `ErrorMessageOverrideIT` dört serviste (5 test): ADR-0026'nın dört testi değişmeden geçiyor, yeni test: API'yi atlayıp
  tabloya yazılan satır önbellek atılana kadar görünmez; iki hata yanıtı isabet, kaçırma artmaz.

## Seçeneklerin Artı ve Eksileri

### Tablonun tamamı tek kopyada (seçilen)

* İyi: "yok" cevabı kendiliğinden önbellekte; tablo tek sorguyla, en az 30 saniyede bir okunur.
* İyi: veritabanı kapalıyken tüm katalog son haliyle durur, anahtarların bir kısmı değil.
* Kötü: tablo büyükse uygun değil; her yenileme tablonun tamamını okur.

### Anahtar başına, Caffeine

* İyi: büyük tablolarda yalnızca kullanılan anahtarlar bellekte.
* Kötü: ilk kez istenen her (kod, dil) için bir sorgu; veritabanı kapalıyken daha önce istenmemiş anahtarlar beklenir.
  "Yok" cevabını `Optional` olarak önbelleğe almak gerekir.

### Spring `@Cacheable`

* İyi: Spring'in soyutlaması; sağlayıcı yapılandırmayla değişir, kod Caffeine'e bağlanmaz.
* Kötü: boş `Optional` `null` olarak saklanır, `allowNullValues` gerekir. Yenileme (`refreshAfterWrite`) Spring'in
  arayüzünde yok, ancak `CaffeineCacheManager`'a özel ayarla gelir. İki katmanlı önbellek (step-04) Spring Cache'te
  hazır değil.
* Kötü: `@Cacheable` proxy üzerinden çalışır; sınıf içinden çağrıda devreye girmez.

### Arka planda yenileme (seçilen)

* İyi: hata yanıtı veritabanını hiç beklemez (ilk yükleme dışında); veritabanı kapalıyken eski kopya kalır.
* Kötü: kopya süre dolduktan sonra da bir okuma boyunca eski olabilir; yenilemenin hatası arka planda, yalnızca logda
  ve ölçümde görünür.

### Süre dolunca atma

* İyi: kopya hiçbir zaman süreden eski değildir; davranışı basit.
* Kötü: her 30 saniyede bir hata yanıtı veritabanını bekler. Veritabanı kapalıyken kopya atılır, her yanıt yeniden
  havuzun bekleme süresine takılır: ADR-0026'daki sorun geri gelir.

### Yalnızca elle temizleme

* İyi: tablo yalnızca değişiklik olunca okunur.
* Kötü: başka bir kopyanın ya da elle SQL'in değişikliği, step-04'e kadar servis yeniden başlatılana dek görünmez.

### Micrometer cache ölçümleri (seçilen)

* İyi: isabet oranı ve yükleme hataları ölçülür; testte önbelleğin gerçekten kullanıldığı doğrulanır.
* Kötü: Caffeine'in istatistik tutması çok küçük bir maliyet.

### Yalnızca log

* İyi: kod yok.
* Kötü: önbelleğin çalıştığı ancak SQL loglarına bakarak anlaşılır.

## Ek Bilgiler

* **Güncelleme (2026-12-20, [ADR-0061](0061-opentelemetry-sdk-micrometer-kaldirma.md)):** Micrometer projeden çıktı;
  `CaffeineCacheMetrics` ve `cache.gets{cache="error-messages"}` ölçümü kalktı. İstatistikler açık kalır (`recordStats`),
  testler `cache().stats()`'ten okur; metrik olarak dışa açılması step-06.5'te OpenTelemetry `Meter` API'siyle (ADR-0062).
* **Güncelleme (2026-12-20, [ADR-0062](0062-metrikler-opentelemetry-otlp-prometheus.md)):** ölçüm geri geldi, OpenTelemetry
  `Meter` API'siyle: `reservation.cache.requests{cache.name="error-messages", cache.result=hit|miss}` gözlemlenen sayaç ve
  `reservation.cache.size` gauge (`CacheMetrics`, `recordStats` istatistiklerinden); Prometheus'ta `reservation_cache_requests_total`,
  Grafana "iş metrikleri" panosunda isabet oranı. Actuator ucu yok.
* **İlgili kararlar:** ADR-0026 (veritabanı katmanı, yönetici API'si), ADR-0017 (güvenli düşüş), ADR-0018 (JSON loglama: yenileme hatasının uyarısı).
  Sonraki: step-04 (Redis, L2 ve pub/sub ile L1 temizleme), step-06 (ölçümlerin grafiği).
* **Kaynaklar:**
  * [Caffeine wiki: Refresh](https://github.com/ben-manes/caffeine/wiki/Refresh)
  * [Caffeine wiki: Eviction (expireAfterWrite)](https://github.com/ben-manes/caffeine/wiki/Eviction)
  * [Caffeine wiki: Statistics](https://github.com/ben-manes/caffeine/wiki/Statistics)
  * [Caffeine #282: süren yenileme ve değişiklik](https://github.com/ben-manes/caffeine/issues/282)
  * [Spring Framework: Declarative Annotation-based Caching (`Optional`, `sync`)](https://docs.spring.io/spring-framework/reference/integration/cache/annotations.html)
  * [Micrometer: Cache instrumentation](https://docs.micrometer.io/micrometer/reference/reference/cache.html)
  * [Spring Boot: Cache metrics (yalnızca `CacheManager`'dakiler)](https://docs.spring.io/spring-boot/reference/actuator/metrics.html#actuator.metrics.supported.cache)
