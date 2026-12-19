# Test Stratejisi

Karar: [ADR-0006](adr/0006-test-stratejisi.md). Bu dosya yaşayan bir dokümandır; yeni test türleri eklendikçe güncellenir.

## Şekil: mikroservis için "petek" ağırlıklı piramit

```
                 ┌──────────┐
                 │   E2E    │  az: kritik kullanıcı akışları (step-13)
              ┌──┴──────────┴──┐
              │ Contract/Smoke │  servisler arası sözleşme, dağıtım sonrası kontrol (step-05)
          ┌───┴────────────────┴───┐
          │      Integration       │  ÇOK: gerçek Spring context, Testcontainers ile gerçek Postgres/Redis/Kafka
          │  (slice + full + TC)   │
      ┌───┴────────────────────────┴───┐
      │             Unit               │  domain mantığı: saf Java, milisaniyeler
      └────────────────────────────────┘
        + statik analiz: Spotless ve Checkstyle (step-01.9), Error Prone ve NullAway (step-01.10), ArchUnit (step-01.11)
        + kapsam alt eşiği: JaCoCo, unit + IT birlikte (step-01.20)
        + mutasyon skoru alt eşiği: PIT, domain ve application (step-03)
        + yük testi: Gatling (step-04)
```

Klasik piramitten farkı: mikroservislerde hataların çoğu bileşenlerin **birleştiği** yerde çıkar
(SQL, JSON, Kafka serileştirme, HTTP istemcisi). Bu yüzden integration katmanı geniş tutulur.
Domain mantığı (slot kuralları, saga durum geçişleri) yine unit testlerle kapsanır.

## Test türleri

| Tür | Nerede | Gradle görevi | Ad kalıbı | Araçlar | Ne zaman? |
|---|---|---|---|---|---|
| **Unit** | `src/test` | `test` | `*Test` | JUnit 6, AssertJ, Mockito | Saf mantık; Spring yok |
| **Slice** | `src/test` | `test` | `*WebTest`, `*RepositoryTest` | `@WebMvcTest` + `MockMvcTester`, `@DataJpaTest` | Bir katmanın çatıyla entegrasyonu |
| **Integration** | `src/integrationTest` | `integrationTest` | `*IT` | `@SpringBootTest`, `RestTestClient`, Testcontainers: Keycloak (step-01.14), PostgreSQL (step-02.1, veritabanı olan servisin her Spring testine kendiliğinden), Redis (step-04.1, aynı biçimde) | Uygulama gerçekten ayağa kalkar |
| **OpenAPI sözleşmesi** | `src/integrationTest` | `integrationTest` | `OpenApiContractIT` | `AbstractOpenApiContractIT` (platform-starter testFixtures) | Üretilen belge `src/main/openapi/openapi.yaml` ile aynı mı? Bilerek değişiklik: `updateOpenApi` (step-01.16) |
| **Hata kataloğu** | `src/test` | `test` | `ErrorCatalogTest` | `AbstractErrorCatalogTest` (platform-starter testFixtures) | Kaynaktaki her hata kodu katalogda mı, tipi fırlatılan sınıfla uyumlu mu, mesajlar geçerli `MessageFormat` mı (step-01.17); TR ve EN aynı anahtar ve parametrelerde mi, dilsiz dosya yok mu (step-01.18) |
| **Hata modeli** | `src/integrationTest` | `integrationTest` | `ErrorModelIT` | `AbstractErrorModelIT` (platform-starter testFixtures) | 401 ProblemDetail ve `WWW-Authenticate`, `traceparent` sürüyor, tek handler platform'unki (step-01.17); `Accept-Language` ve `Content-Language` (step-01.18) |
| **Log biçimi** | `src/integrationTest` | `integrationTest` | `StructuredLoggingIT` | `AbstractStructuredLoggingIT`, `LogLines` (platform-starter testFixtures) | Satır ECS JSON, `service.name` = `spring.application.name`, anahtar-değer ayrı alan; yığın izi kök nedenden ve en çok 8192 karakter (step-01.19) |
| **Veritabanı sınırı** | `src/integrationTest` | `integrationTest` | `PostgresIsolationIT` | `AbstractPostgresIsolationIT`, `ReservationPostgres` (platform-starter testFixtures) | Uygulama kendi rolüyle ve kendi şemasına bağlanıyor; başka servisin şemasına ve `public`'e erişemiyor (step-02.1). Tabloları Flyway şemanın sahibiyle açmış; uygulama yalnızca veri okuyup yazıyor, şemayı ve göç geçmişini değiştiremiyor (step-02.2). Veritabanı olan dört serviste |
| **Redis sınırı** | `src/integrationTest` | `integrationTest` | `RedisIsolationIT` | `AbstractRedisIsolationIT`, `ReservationRedis` (platform-starter testFixtures) | Uygulama kendi ACL kullanıcısıyla bağlanır, yalnızca kendi önekli anahtar ve kanallarını kullanır; başka servisinkine, `FLUSHALL`, `KEYS`, `CONFIG`, `SELECT`'e izin yok; sağlık denetimi çalışır; sunucu `noeviction` ve kalıcılıksız, parolasız bağlantı `NOAUTH` (step-04.1). Redis kullanan dört serviste |
| **Paylaşılan katalog kopyası** | `src/integrationTest` | `integrationTest` | `SharedErrorMessageCopyIT` | `AbstractSharedErrorMessageCopyIT` (platform-starter testFixtures), gerçek Redis ve PostgreSQL | Hata kataloğunun Redis'teki kopyası (L2) süresiyle yazılır; değişiklik duyurulur ve öbür kopyaların L1'i hemen atılır; tabloyu okuyup bekleyen yükleme araya giren değişiklikten sonra eski kopyayı yazamaz (step-04.2). Redis kullanan dört serviste |
| **Slot tutma** | `src/integrationTest` | `integrationTest` | `SlotHoldApiIT`, `SlotHoldFallbackIT` (ortak `AbstractSlotHoldApiIT`), `RedisSlotHoldStoreIT`, `JpaSlotHoldIT` | Keycloak, PostgreSQL, Redis; `UnreachableRedis` (kimsenin dinlemediği port) | Aynı uçtan uca akış Redis'le ve Redis'e ulaşılamazken tabloyla; aynı slota 20 HTTP ve 50 Redis isteğinden biri kazanır; Lua betiği hepsi ya da hiçbiri, koşullu bırakma, anahtarlar aynı Cluster yuvasında; tablodaki iki işlem yarışı `pg_stat_activity` ile sıraya konur (step-04.4); depo (Redis) çağrılırken açık işlem ve kullanımda bağlantı yok (`SlotHoldStoreWatch`), eksik yazılan tutma depoda geri alınır (step-04.5) |
| **Redis'siz açılış** | `src/integrationTest` | `integrationTest` | `StartsWithoutRedisIT` | `AbstractStartsWithoutRedisIT` (platform-starter testFixtures), `reservation.test.redis.container=false` ve kimsenin dinlemediği port | Redis'e ulaşılamazken servis açılır, sağlık 503, duyuru aboneliği arka planda yeniden denenir; Redis kullanan dört serviste (step-04.5) |
| **Yük testi** | `infra/load-tests/src/gatling` (ayrı build) | `gatlingRun` | `*Simulation` | Gatling 3.16 Java DSL; çalışan servis (compose ve `bootRun`), gerçek Keycloak token'ı | Aynı slota aynı anda 500 tutma: tek kazanan, sıfır hata, p95 eşiği; yarış sürerken Redis'e gitmeyen okuma yavaşlamaz. Gecelik ve elle, Redis açık ve kapalı (`load-test.yml`, step-04.5). Aynı odanın aynı saatine 500 tutma: tek kazanan (`SameRangeHoldSimulation`, step-04.9). 20 yerlik ayakta bölüme 500 tutma: tam 20 kazanan, Redis açık ve kapalı (`SameQuantityHoldSimulation`, step-04.12) |
| **Göç** | `src/integrationTest` | `integrationTest` | `DataMigrationIT` (step-04.3..04.7: `VenueMigrationIT`) | Kendi PostgreSQL container'ı, Flyway `target` | Eski şemada yazılmış veri yeni göçten sonra doğru biçimde: V2'ye kadar göç, eski etkinlikler, sonra V3; göçü durduran veri hiçbir şey bırakmaz (DDL işlemsel) (step-04.3). `V5` sütunu verisiyle (step-04.7); `V6` yayınlanmışları doluluk tablosuna taşır, kesişen eski veri ve eksik eklenti göçü durdurur (step-04.8). `V9` var olan satırları numaralı bırakır, satır hem sıra hem kapasite olamaz (step-04.12). Flyway dört DB servisinin `integrationTest`'inde |
| **Tablo kısıtları** | `src/integrationTest` | `integrationTest` | `EventTableIT` | `JdbcTemplate`, gerçek göçler | Göç edilmiş tablonun kısıtları domain kurallarıyla aynı (step-02.2); doluluk satırı ya etkinliğin ya tutmanın, kiralama koşulları (step-04.9) |
| **Kalıcılık adapter'ı** | `src/integrationTest` | `integrationTest` | `JpaEventRepositoryIT` | `@DataJpaTest`, `TestEntityManager`, Hibernate istatistiği | Yazılan geri okunur; ekleme tek SQL (`Persistable`); güncelleme `save` olmadan (dirty checking); işlem dışında güncelleme reddedilir; görünürlük, sıra ve imleç SQL'de doğru. Dilim testi de gerçek PostgreSQL'de, her test sonunda geri alınır (step-02.3) |
| **Sorgu sayısı** | `src/integrationTest` | `integrationTest` | `EventQueryCountIT`, `JpaEventRepositoryIT`, `SqlInspectionIT` | `SqlStatements` (platform-starter testFixtures, Hibernate istatistiği) | Bir HTTP isteği ya da adapter çağrısı kaç SQL gönderiyor; liste sayfa boyutundan bağımsız tek sorgu (N+1 yok). Mesajda giden SQL'ler görünür (step-02.4). Araçlar veritabanı olan dört serviste |
| **Sorgu planı** | `src/integrationTest` | `integrationTest` | `EventQueryPlanIT` | `QueryPlan` (`EXPLAIN (GENERIC_PLAN)`), `ReservationPostgres.analyze` | Sayfa sorguları birincil anahtar indeksinden okunuyor; `Seq Scan` ve `Sort` yok. 100 bin satır ve `ANALYZE` ile: küçük tabloda plan farklıdır (step-02.4) |
| **UUID sırası** | `src/integrationTest` | `integrationTest` | `UuidOrderIT` | `JdbcTemplate`, `unnest` | Sahte deponun (Java) ve PostgreSQL'in kimlik sırası aynı; UUID v4'te farklı (step-02.4) |
| **Hata mesajı değişikliği** | `src/integrationTest` | `integrationTest` | `ErrorMessageOverrideIT` | `AbstractErrorMessageOverrideIT` (platform-starter testFixtures), Keycloak, PostgreSQL | ADMIN bir mesajı deploy etmeden değiştirir, yanıt hemen değişir, silince dosyadaki geri gelir; ADMIN olmayan değiştiremez; bozuk mesaj ve bilinmeyen kod reddedilir; platformun migration'ı kendi geçmişinde (step-02.5); hata yanıtı önbellekten, API'yi atlayan satır önbellek atılana kadar görünmez, `cache.gets` isabeti artar (step-02.6). Veritabanı olan dört serviste |
| **Eşzamanlılık** | `src/integrationTest` | `integrationTest` | `EventConcurrencyIT` | Keycloak, PostgreSQL, `pg_stat_activity`, iki thread | Satırı tutan bir işlem varken aynı etkinliğe iki komut: ikisi de bekler, bırakılınca ikisi de uygulanır (kayıp güncelleme yok); kilit 5 saniyeden uzun tutulursa 409; eski ETag 412 (step-03) |
| **Kaynak doluluğu** | `src/integrationTest` | `integrationTest` | `ResourceOccupancyIT` | Keycloak, PostgreSQL, `pg_stat_activity`, ayrı bağlantı | Aynı kaynakta kesişen ikinci yayınlama 409 alır, taslak kalır, slot oluşmaz; arka arkaya seanslar sığar, iptal kaynağı bırakır; program sıralı ve yalnızca yayınlanmışlar; aralığı onaylanmamış bir işlemde kaplayan bağlantı varken yayınlama kısıtın kararını bekler: onay → 409, geri alma → 200 (step-04.8) |
| **Aralık tutması** | `src/integrationTest` | `integrationTest` | `RangeHoldApiIT` | Keycloak, PostgreSQL, zamanlanmış iş 200 ms aralıkla | Tutma 201 ve fiyat, programda `HOLD`; kesişen tutma ve yayınlanmış etkinlik 409; süresi geçen tutmanın yerine yazılır; tutan ya da ADMIN bırakır, başkası 404; slotsuz kaynakta etkinlik 409, kiralanmayan kaynakta tutma 409; aynı aralığa 20 eşzamanlı istek tek kazanan; kesişen süresi geçmiş tutmaları aynı anda silen 20 istekte kilitlenme yok; zamanlanmış iş süresi geçeni siler (step-04.9) |
| **Adet tutması** | `src/integrationTest` | `integrationTest` | `QuantityHoldApiIT`, `QuantityHoldFallbackIT`, `RedisQuantityHoldStoreIT` | Keycloak, PostgreSQL, Redis (yedek için ulaşılamayan Redis), elle ileri alınan saat | Tutma 201, boş yer düşer, bırakınca geri gelir; yer yetmezse 409 ve hiçbir şey tutulmaz; 20 yere 30 eşzamanlı istek tam 20 kazanan (Redis'te ve tabloda); Redis çağrısı sırasında açık bağlantı yok; süresi geçen tutma kimse silmeden sayaçtan düşer, süresi geçmiş tutmayı bırakmak sayacı ikinci kez düşmez (step-04.12) |
| **Servisler arası çağrı** | `src/integrationTest` | `integrationTest` | `ServiceCallIT` (beş serviste; `AbstractServiceCallIT`, platform-starter testFixtures) | Keycloak, sabit port, servis kendi kendini bir HTTP Interface ile çağırır | Servis kendi istemcisinin token'ıyla gelir, çağrılan taraf onu adıyla tanır (`azp`); token saklanır; kullanıcı ve yönetici servis uç noktasına 403, servis müşteri uç noktasına 403; karşı servisin kodu korunur, yakalanmazsa 502 `PLT-API-0002`; okuma zaman aşımı yavaş servisi beklemez (step-05.1) |
| **Satış onayı** | `inventory-service/src/integrationTest` | `integrationTest` | `AbstractSlotHoldApiIT`, `AbstractQuantityHoldApiIT` (Redis açık ve kapalı), `RangeHoldApiIT`, `JpaSlotHoldIT` | Keycloak (booking-service token), PostgreSQL, Redis | Üç türde satış: slot `SOLD`, havuzda `sold`, aralık programda `SOLD`; tekrarlanan onay aynı gövde; 10 eşzamanlı onay tek satış; kullanıcı 403, başkasının adına 404; başkasının tablo tutması satışı geri aldırır (step-05.2) |
| **Uygulama olayları** | `inventory-service/src/integrationTest`, `platform-starter/src/integrationTest` | `integrationTest` | `EventCancellationIT`, `SecurityEventsIT`; birim: `CancelledEventHoldServiceTest`, `EventServiceTest` | Keycloak, PostgreSQL, Redis | İptal commit edilince Redis'teki tutmalar silinir, geri alınınca kalır (testin `BEFORE_COMMIT` dinleyicisi); token'sız, geçersiz token ve yetmeyen rol birer olay ve birer WARN satırı; izin verilen istek olay yayınlamaz (ADR-0043) |
| **Rezervasyon** | `booking-service/src/integrationTest`, `inventory-service/src/integrationTest` | `integrationTest` | `BookingApiIT` (sahte inventory `FakeInventory`, booking'in içinde), inventory'de `theBookingServiceQuotes...`; birim: `BookingServiceTest`, `HttpInventoryHoldsTest`, `HoldRefTest`, `BookingTest`, üç tutma servisinde `Quote` | Keycloak, PostgreSQL, Redis | Teklif yazmadan doğrular, fiyat satışla aynı; başkasının tutması ve rezervasyonu 404; tekrarlanan ve aynı anda gelen 10 istek tek satır; bilinmeyen inventory hatası ve 2 saniyeyi aşan inventory 502; süresi dolan `EXPIRED` (ADR-0046) |
| **Ödeme ve Idempotency-Key** | `payment-service/src/integrationTest`, `booking-service/src/integrationTest`, her serviste `IdempotentRequestsIT`, platformda `IdempotencyKeyIT` | `integrationTest` | `PaymentApiIT`, `BookingPaymentIT` (sahte payment `FakePayment` ve sahte inventory booking'in içinde), `AbstractIdempotentRequestsIT`; birim: `PaymentServiceTest`, `PaymentTest`, `SimulatedPaymentProviderTest`, `HttpPaymentsTest`, `BookingServiceTest.Pay`, `IdempotencyKeyTest`, `IdempotentRequestOperationCustomizerTest` | Keycloak, PostgreSQL, Redis | Aynı anahtar ve gövde para almadan tekrarlar, başka gövde 422, sürerken 409, hata saklanmaz; aynı anda 10 istek tek ödeme; ret 422 ve rezervasyon bekler; satış reddedilince iade ve `FAILED`; payment yanıtı ya da satış zaman aşımına uğrasa da aynı anahtarla yeniden deneme parayı bir kez alır (ADR-0047) |
| **Zamanlanmış işler (Quartz cluster)** | her veritabanlı serviste `QuartzClusterIT`, `booking-service/src/integrationTest`, `payment-service/src/integrationTest` | `integrationTest` | `AbstractQuartzClusterIT` (platform-starter testFixtures; aynı veritabanında iki Spring bağlamı), `BookingExpiryIT`, `StalePaymentIT`, `RangeHoldApiIT` (temizlik işi 200 ms), `IdempotentRequestsIT` (temizlik); birim: `ScheduledJobsTest`, `SchedulingDefaultsEnvironmentPostProcessorTest`, `BookingServiceTest.Expire`, `PaymentServiceTest` | Keycloak, PostgreSQL, Redis; kısa "yaşıyorum" aralığı (500 ms) ve misfire eşiği (1 sn) | Tekrarlayan iş her turda bir kez ve iki düğüm birbirini tanır; düğüm durunca öbürü tek seferlik işi zamanında çalıştırır; ölen düğümün yarım işi öbüründe kurtarılır; kapalıyken kaçan tek seferlik tetik açılışta hemen, tekrarlayanın kaçan turları çalışmaz; ödenmeyen rezervasyon kendiliğinden `EXPIRED`, parası alınmış ama yazılamamış olan `CONFIRMED` ya da iade ve `FAILED`; takılı `PENDING` ödeme sağlayıcıya sorulup kapanır (ADR-0044) |
| **Ortam profilleri** | her serviste `ProdProfileIT`, `DevProfileIT`, `ArchitectureTest`; `platform-starter/src/test` | `integrationTest`, `test` | `AbstractProdProfileIT`, `AbstractDevProfileIT` (platform-starter testFixtures, `@ActiveProfiles`), mimari kural `configurationHoldsNoSecrets`; birim: `ProfileEnvironmentPostProcessorTest`, `ManagementDefaultsEnvironmentPostProcessorTest`, `ServiceClientDefaultsEnvironmentPostProcessorTest`, `OpenApiDefaultsEnvironmentPostProcessorTest` | Keycloak, PostgreSQL, Redis; geçici klasörde sır dosyaları | `prod`: belge token'sız 401, token'la 404, actuator'da yalnızca `health`, `info`; `dev`: belge açık, geliştirme uçları token'la 200, döküm uçları 404; bilinmeyen profil (`prd`, `local`) `PLT-SYS-0003`; sır dosyası ortam değişkeninden sonra, `application.yaml`'dan önce; yapılandırmada yazılı parola build'i kırar (step-05.7) |
| **Koşullu istek** | `src/integrationTest` | `integrationTest` | `ConditionalRequestIT` (platform-starter) | `RestTestClient`, deneme controller'ı | `If-Match` biçimleri (`*`, liste, zayıf, bozuk), 412 ve 409 ProblemDetail, OpenAPI'de `If-Match` ve 412 (step-03) |
| **HTTP sözleşmesi** | üretici: `src/contractTest/resources/contracts/<tüketici>/*.yml` (inventory, payment) ve taban sınıf `src/contractTest/java/.../adapter/in/web/<Tüketici>Base`; tüketici: `src/contractTest/java` (booking) | `contractTest` (CI'da ayrı aşama, Docker'sız; `check`'e bağlı) | üretilen `<Tüketici>Test`; tüketicide `*ContractTest` | Stubborn Contract 0.2.5 (Spring Cloud Contract'ın devamı), YAML; üreticide `@WebMvcTest` + `AbstractProducerContractBase`, tüketicide `@ServiceClientContractTest` + `@AutoConfigureStubRunner` (WireMock), platform-starter `contractTestFixtures` | Üretici sözleşmedeki alanı ya da hata kodunu değiştirirse kendi build'i düşer; sözleşme değişirse tüketicinin build'i düşer. Tüketicinin okuduğu alanlar ve çevirdiği her hata kodu (`errorCode`) sözleşmede; zaman aşımı ve çağrı sayısı IT'lerdeki sahte servislerde (step-05.8) |
| **Smoke** | `infra/smoke/smoke.sh` | CI `image` iş akışı, `smoke` işi | gateway üzerinden: token → kaynak → etkinlik → tutma → rezervasyon → reddedilen ve kabul edilen ödeme → aynı anahtarla tekrar → müsaitlik | bash, curl, jq; beş imaj `infra/compose.apps.yaml` ile ([ADR-0049](adr/0049-konteyner-imaji-trivy-smoke.md)) | İmaj açılıyor mu, servisler birbirini ve Keycloak'u compose ağında buluyor mu? (step-05.9) |
| **İmaj ve yapılandırma taraması** | `infra/trivy/` | CI `image` iş akışı (`image`, `config` işleri) | imaj: düzeltmesi olan CRITICAL açık ve sır; depo: K8s, Helm, Terraform, Dockerfile yanlış yapılandırması ve sır | Trivy 0.77.0, trivy-action commit SHA'sıyla | Kabuksuz, root olmayan imaj; altyapı kodu ilk satırından denetlenir (step-05.9) |
| **Yük** | step-04 | | | Gatling | Eşzamanlılık ve performans |
| **Mutasyon** | `src/test` | `pitest` (`check` çalıştırır) | | PIT 1.31 (build-logic `reservation.mutation-testing`) | Testler gerçekten hata yakalıyor mu? Kod küçük küçük bozulur, birim testleri her bozuk sürümde koşar; domain ve application paketleri, skor en az %90 (step-03) |
| **E2E** | step-13 | | | | Kritik kullanıcı akışları |

`./gradlew check` hem `test` hem `integrationTest` görevlerini çalıştırır. Önce hızlı testler çalışır.

## Kurallar

1. **Her özellik testiyle gelir.** Testi olmayan kod commit'lenmez.
2. **En alt uygun seviyede test et.** Bir davranış unit testle doğrulanabiliyorsa integration testi yazılmaz.
   Sadece üst seviyenin görebildiği davranış (ör. sanal thread'ler, gerçek veritabanı kısıtı) üst seviyede test edilir.
3. **Given / When / Then** yapısı kullanılır.
4. **Doğrulamalar AssertJ ile yazılır.** Hamcrest ve JUnit'in `assertEquals` metodu kullanılmaz.
5. **Spring Boot 4'te `@MockBean` yoktur.** `@MockitoBean` ve `@MockitoSpyBean` kullanılır.
6. **Mockito agent olarak yüklenir** (`-javaagent`). Çalışma anında kendini ekleme (self-attach) uyarısı kabul edilmez.
7. **Unit test sınıfları paralel çalışır** (`junit-platform.properties`). Integration testleri sırayla çalışır.
8. **Kendi port'larımız için mock yerine fake tercih edilir.** Uygulama servisi, gerçek bir bellek içi depo
   (`InMemoryEventRepository`) ile test edilir; sonuç doğrulanır, çağrı sırası değil. Mock, slice testlerinde
   (`@WebMvcTest` + `@MockitoBean`) katmanı yalıtmak için kullanılır (step-01.12).
9. **Zaman sabitlenir.** Kod `Instant.now()` çağırmaz, `Clock` bean'i kullanır; testler `Clock.fixed(...)` verir (step-01.12).
10. **Kapsam alt eşiği** ([ADR-0019](adr/0019-test-kapsami-jacoco.md), step-01.20): her projede `test` ve
    `integrationTest` birlikte ölçülür; satır en az %80, dal en az %70. Altında `./gradlew check` kırılır. Eşik bir
    alt sınırdır, hedef değil: kapsam testin bir satırı **çalıştırdığını** gösterir, sonucu **doğruladığını**
    göstermez (bunu PIT ölçer, kural 11). Rapor: `build/reports/jacoco/test/html/index.html`.
11. **Mutasyon skoru alt eşiği** ([ADR-0028](adr/0028-eszamanlilik-satir-kilidi-ve-surum.md), step-03): PIT domain ve
    application paketlerini bozar, birim testlerini koşar; testlerden biri kırılmazsa mutasyon "yaşar". Skor en az %90,
    altında `./gradlew check` kırılır. Yaşayan mutasyon ya eksik bir testi ya da eşdeğer (hiçbir testin göremeyeceği) bir
    değişikliği gösterir. Rapor: `build/reports/pitest/index.html`.

## inventory-service'te aynı bileşen, üç seviye

`ThreadInfoController` üç seviyede test edilir. Her seviye neyi görebildiğini ve göremediğini gösterir:

| Test | Seviye | Süre* | Ne görebilir? | Ne göremez? |
|---|---|---|---|---|
| `ThreadInfoControllerTest` | Unit | 0.16 sn | Metodun döndürdüğü değer; sanal thread'i kendisi başlatıp deneyebilir | URL, JSON, HTTP durum kodu |
| `ThreadInfoControllerWebTest` | Slice | 3.6 sn | URL eşleşmesi, JSON biçimi, 404 | Tomcat, sanal thread'ler (istek test thread'inde çalışır) |
| `InventoryServiceApplicationIT` | Integration | 4.2 sn | Gerçek sunucu, sanal thread'ler, Actuator | - (ama en yavaşı) |

\* Bu makinede ölçülmüştür; ilk Spring context yüklemesi dahildir.
