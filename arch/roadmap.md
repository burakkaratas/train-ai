# Yol Haritası

Her satır bir git tag'idir. ADR numaraları plandır; adım sırasında kesinleşir.
Sonraki büyük adımlar sırası geldiğinde step-01 gibi küçük alt adımlara bölünecektir.

## Hedef mimari

```
                 ┌──────────────┐
  istemci ──────▶│ api-gateway  │ :8080  (routing, rate limit, traceId)
                 └──────┬───────┘
        ┌───────────────┼──────────────────────┐
        ▼               ▼                      ▼
 ┌─────────────────┐ ┌───────────────┐ ┌───────────────┐
 │inventory-service│ │booking-service│ │payment-service│
 │ :8081           │ │ :8082 (saga)  │ │ :8083         │
 └────────┬────────┘ └───────┬───────┘ └───────┬───────┘
          │   HTTP Interface (@HttpExchange) + Resilience4j
          └──────────────────┼─────────────────┘
                             ▼
                        ┌─────────┐        ┌──────────────────────┐
                        │  Kafka  │──────▶ │ notification-service │ :8084
                        └─────────┘        └──────────────────────┘

 Postgres (servis başına şema) · Redis (cache, tutma, rate limit)
 grafana/otel-lgtm (Loki, Tempo, Prometheus, Grafana) · SonarQube
```

Proje bir bilet sistemi olarak başladı; step-04.6'dan beri hedef **genel bir rezervasyon sistemidir**
([ADR-0034](adr/0034-genel-rezervasyon-modeli.md)). Üç ayırma türü vardır:

| Tür | Müşteri ne alır? | Çakışma kuralı | Örnek |
|---|---|---|---|
| Birim | Belirli bir birim | Birime bir etkin ayırma | Konser ve sinema slotu |
| Adet | Havuzdan N tane | Toplam ≤ kapasite | Yoga dersinde yer, ayakta alan |
| Zaman aralığı | Kaynağı `[başlangıç, bitiş)` için | Aynı kaynakta aralıklar kesişmez | Otel odası, toplantı odası; salonda film seansları |

Adlar step-04.7'de genelleşti (ADR-0035): `ticketing` → `reservation`, event-service → inventory-service,
`ORGANIZER` → `PROVIDER`, `EVT-` → `INV-`. Bu belge ve ADR'ler yeni adlarla yazılıdır; adım rehberleri (`arch/steps/`)
kendi tag'lerindeki adlarla.

## step-01: Temeller

Her ADR bir adıma bağlıdır. `step-01.7` yeni bir karar getirmez, ADR-0005'i uygular.
Bu yüzden ondan sonraki adımlarda adım numarası ADR numarasından bir fazladır (`step-01.8` → ADR-0007).

| Tag | ADR | İçerik |
|---|---|---|
| `step-01.1` | 0001 Mimari kararları MADR ile kaydet | `git init`, `arch/` yapısı, ADR şablonu ve indeksi |
| `step-01.2` | 0002 Build aracı: Gradle Kotlin DSL | inventory-service için boş Gradle projesi, wrapper (SHA-256 doğrulamalı), build cache |
| `step-01.3` | 0003 Java 25 ve Spring Boot 4.2 | Toolchain, inventory-service iskeleti, Actuator, virtual threads |
| `step-01.4` | 0004 Sürüm yönetimi: version catalog ve BOM | `libs.versions.toml`, Spring Boot BOM |
| `step-01.5` | 0005 Mikroservisler ve bağımsız projeler | Klasör yapısı, port haritası |
| `step-01.6` | 0006 Test stratejisi | Test suite'leri (unit/slice, integration), JUnit 6, AssertJ, Mockito agent |
| `step-01.7` | *(ADR-0005'i uygular)* | 4 servis iskeleti daha (gateway, booking, payment, notification), Spring Cloud 2026.0 |
| `step-01.8` | 0007 Convention plugin'ler (`build-logic`) | 5 servisteki build tekrarının tek yere toplanması |
| `step-01.9` | 0008 Kod stili: Spotless ve Checkstyle | Otomatik format, stil kuralları |
| `step-01.10` | 0009 Derleme zamanı hata analizi: Error Prone ve NullAway | JSpecify `@NullMarked` kurallarının derleyicide denetlenmesi |
| `step-01.11` | 0010 Hexagonal paket yapısı ve ArchUnit | Ports & adapters, ortak `architecture-rules` kütüphanesi, her paket `@NullMarked` olmalı |
| `step-01.12` | 0011 REST API kuralları | `/api/v1/events` komut uç noktaları (bellekte), UUID v7, cursor sayfalama, Spring 7 API versiyonlama, `@WebMvcTest`, `@MockitoBean` |
| `step-01.13` | 0012 Kimlik sağlayıcı: Keycloak (OIDC) | Kökte `compose.yaml`: Keycloak 26.8 ve onun PostgreSQL 18 veritabanı; realm dosyası, roller (CUSTOMER, PROVIDER, ADMIN), test kullanıcıları, `locale` claim |
| `step-01.14` | 0013 JWT doğrulama: gateway ve her servis | `platform-starter` açıldı (güvenlik auto-config), `oauth2-resource-server`, `aud` denetimi, gateway'de ilk route ve token relay, Testcontainers Keycloak, her serviste `SecurityBaselineIT` |
| `step-01.15` | 0014 Yetkilendirme: rol ve sahiplik | Keycloak rolleri ve hiyerarşi (platform-starter), `@PreAuthorize`, `AuthenticatedUser`, `Event.providerId`, sahiplik ve taslak görünürlüğü domain'de, ArchUnit: her uç nokta yetkisini yazar |
| `step-01.16` | 0015 OpenAPI / springdoc | Belge koddan (platform-starter), Swagger UI'dan Keycloak girişi (PKCE), roller ve `required` belgede, gateway'de toplu UI, sözleşme dosyası + `OpenApiContractIT` + `updateOpenApi`, ArchUnit: her uç nokta `@Operation(operationId, summary)` taşır, yol `/api/v{version}` |
| `step-01.17` | 0016 Hata modeli: ProblemDetail | platform-starter'da, beş projede: sealed 4 exception tipi (`BusinessException` bir `Reason` ile 422/404/403/409), `SERVİS-TİP-NUMARA` kodları ve classpath kataloğu, RFC 9457 ProblemDetail + `errorCode` + `traceId` (Micrometer Tracing, exporter'sız), 401/403 de aynı biçimde, belgede `ProblemDetail` şeması; build'de katalog testi, ArchUnit: başka exception atılmaz, serviste `@ControllerAdvice` yok |
| `step-01.18` | 0017 i18n: hata mesajlarının dili | platform-starter'da, beş projede: dil profil (JWT `locale`) → `Accept-Language` (RFC 4647) → varsayılan `tr`; katalog `_tr`/`_en` dosyaları, açık yedek; `title`, `detail`, `errors[].message` çevrilir, `Content-Language`; Bean Validation mesajları katalogdan, kısıt başına kod (`errors[].code`); build'de dil eşliği testi; Error Prone `DefaultLocale` + ArchUnit: locale'siz büyük/küçük harf yok |
| `step-01.19` | 0018 Yapılandırılmış JSON loglama | platform-starter'da, beş projede: Spring Boot'un yerleşik ECS JSON'u varsayılan, `bootRun` = `local` profili okunur satır; `trace.id`/`span.id` (Micrometer MDC, yeniden adlandırılmış), `user.id` yalnızca token'ın `sub`'ı (kullanıcı adı ve e-posta yok), `errorCode` ayrı alan (ECS `error.code` Boot'un `error` nesnesiyle çakışıp satırı düşürüyor); yığın izi kök nedenden, 8 KB; her projede `StructuredLoggingIT` |
| `step-01.20` | 0019 JaCoCo | build-logic `reservation.coverage`, beş projede ve platform-starter'da: JaCoCo 0.8.16, `test` + `integrationTest` birlikte (yalnız unit: platform-starter %46, birlikte %95), satır ≥ %80 ve dal ≥ %70 proje bütününde, `check` kırılır; kök paketteki `*Application` (main) ölçülmez; `updateOpenApi`'nin ajanı kapalı; HTML + XML rapor |
| `step-01.21` | 0020 CI: GitHub Actions | `.github/workflows/ci.yml`: yedi build matriste, her seferde hepsi (`./gradlew build`: derleme, statik analiz, testler, kapsam eşiği); action'lar tam SHA ile, `contents: read`, wrapper doğrulama, açık kaynak `basic` Gradle önbelleği (2026-12-15: proje başına `actions/cache`, ADR-0020 değişikliği); kapsam iş özetinde, raporlar artifact; `openapi.yml`: PR'da oasdiff (digest'i sabit imaj), kırıcı değişiklik PR'ı kırar, `breaking-change` etiketiyle geçer; `platform-starter/gradlew` çalıştırılabilir yapıldı |
| `step-01.22` | 0021 Bağımlılık güvenliği | build-logic `reservation.dependency-check` (OWASP dependency-check 13.1.0, yedi projede, `runtimeClasspath`, CVSS ≥ 7 kırar, `check`'e bağlı değil, NVD anahtarı `NVD_API_KEY`'den; kökte `dependencyCheckAll`); `dependency-check.yml` her gün + elle, NVD önbelleği; GitHub bağımlılık grafiği (`dependency-graph.yml` yetkisiz üretir, `dependency-submit.yml` `workflow_run` ile gönderir) ve `dependency-review.yml` (PR'a yüksek/kritik açıklı bağımlılık girerse kırılır); `dependabot.yml`: Gradle kataloğu + sekiz wrapper, Actions, compose; haftalık, gruplu, cooldown |

## step-02: Veritabanı

step-02, step-01 gibi alt adımlara bölündü (2026-12-15). Her alt adım bir tag ve bir ADR'dir; ADR numaraları
step-01'in bittiği yerden sürer (`step-02.1` → ADR-0022, `step-02.6` → ADR-0027). Test: Testcontainers PostgreSQL, kalıcılık
teknolojisine göre `@DataJpaTest` ya da eşdeğeri.

| Tag | ADR | İçerik |
|---|---|---|
| `step-02.1` | 0022 PostgreSQL: tek veritabanı, servis başına şema | PostgreSQL 18.7 (compose ve Testcontainers); `postgres/init/10-service-schemas.sh`: servis başına rol ve o role ait şema, başka şemaya ve public'e erişim yok; platform-starter bağlantı varsayılanları (`reservation.persistence.schema`), parola yalnızca `local` profilde; build-logic `reservation.persistence` dört serviste (gateway durumsuz); testFixtures `ReservationPostgres` her Spring testine kendiliğinden, `AbstractPostgresIsolationIT` her serviste |
| `step-02.2` | 0023 Şema göçleri: Flyway | Flyway 12.11 uygulama açılırken; servis başına iki rol: `<servis>_owner` şemanın sahibi (Flyway), `<servis>` yalnızca veri (varsayılan yetkiler); ayarlar platform-starter'da, ad denetimi açık, `afterMigrate.sql` geçmişi salt okunur yapar; inventory-service `V1__create_event.sql`; CI'da uygulanmış göç değişmez (`migrations.yml`) |
| `step-02.3` | 0024 Kalıcılık: JPA (Hibernate 7) | build-logic `reservation.persistence` dört serviste data-jpa starter'ı; platform-starter `ddl-auto=validate`, `open-in-view=false`, `@DataJpaTest` gerçek PostgreSQL'de; ArchUnit `PERSISTENCE_STAYS_IN_ITS_ADAPTER`; inventory-service `adapter/out/persistence`: domain'den ayrı entity, `Persistable` (tek `INSERT`), port `add` + `update`, güncelleme dirty checking ile (`MANDATORY`), işlem sınırı `EventService`; bellek içi depo test koduna (fake); `JpaEventRepositoryIT` |
| `step-02.4` | 0025 Sorgular: plan ve sorgu sayısı | platform-starter testFixtures `SqlStatements` (Hibernate istatistiği + `StatementInspector` kaydı) ve `QueryPlan` (`EXPLAIN (GENERIC_PLAN)`, `preferQueryMode=simple`), dört serviste `SqlInspectionIT`; platform varsayılanı `fail_on_pagination_over_collection_fetch`; inventory-service `EventQueryPlanIT` (100 bin satır + `ANALYZE`, `event_pkey`, `Seq Scan`/`Sort` yok), `EventQueryCountIT` (HTTP isteği başına SQL, N+1), `UuidOrderIT` (UUID v7 sırası Java ile PostgreSQL'de aynı, v4'te farklı); taslak çoğunluğu riski kabul edildi |
| `step-02.5` | 0026 Hata kataloğu: veritabanı katmanı | platform-starter: kendi migration'ı kendi geçmişiyle (`platform_schema_history`, `FlywayMigrationStrategy`, baseline 0), `error_message` tablosu yalnızca değişiklikler; zincir DB → dosya, dil başına (`DatabaseErrorCatalog`), bozuk ya da kapalı DB dosyaya düşer; ADMIN API `/api/v1/admin/error-messages` (anahtar, dil, MessageFormat, parametre sayısı denetlenir); dört serviste `ErrorMessageOverrideIT`; testlerde Hikari havuzu küçük |
| `step-02.6` | 0027 Hata kataloğu: L1 önbellek | platform-starter `CachingErrorMessageStore`: Caffeine, tablonun tamamı tek kopyada (değişikliği olmayan kod da önbellekten); `refreshAfterWrite` 30 saniye (`reservation.errors.cache.refresh`), arka planda, veritabanı kapalıysa eski kopya kalır; bu kopyadaki değişiklik kopyayı hemen atar; Micrometer `cache.gets{cache=error-messages}`; Caffeine build-logic `reservation.persistence` ile dört serviste; `ErrorMessageOverrideIT` hata yanıtının önbellekten geldiğini ölçer |

## step-03: Eşzamanlılık

Planda "optimistic locking" yazıyordu; karar satır kilidi oldu, sürüm (`@Version`) ETag ve ikinci savunma hattı olarak
kaldı (ADR-0028).

| Tag | ADR | İçerik |
|---|---|---|
| `step-03` | 0028 Eşzamanlılık: satır kilidi, sürüm, PIT | inventory-service: komut satırı `SELECT ... FOR NO KEY UPDATE` ile kilitler (`PESSIMISTIC_WRITE`), sıra kilit → görünürlük (404) → sürüm (412) → kural; `V2__add_event_version.sql`, `@Version`, yanıtta `ETag` ve `version`; platform-starter `ExpectedVersion` (`If-Match`: `*`, liste, zayıf etiket tutmaz), `PLT-BUS-0002` 412, `PLT-BUS-0003` 409 (`ConcurrencyFailureException`), kilit bekleme sınırı 5 saniye, OpenAPI'ye `If-Match` ve 412; yeniden deneme yok; `EventConcurrencyIT` (iki komut aynı anda, ikisi de uygulanır; kilit süresi aşılınca 409; eski ETag 412); build-logic `reservation.mutation-testing`: PIT 1.31, domain ve application, `check`'e bağlı, eşik %90 (inventory-service %100, platform-starter %96) |

## step-04: Redis

step-04 beş alt adıma bölündü (2026-12-16); genel rezervasyon modeli için dört alt adım eklendi (2026-12-17,
`step-04.6` ... `step-04.12`, step-05'ten önce; step-04.8 2026-12-17'de ikiye bölündü, slot adlandırması (step-04.10) ve altyapı klasörü (step-04.11) araya girdi). ADR numaraları step-03'ün bittiği yerden sürer (`step-04.1` → ADR-0029).

| Tag | ADR | İçerik |
|---|---|---|
| `step-04.1` | 0029 Redis: servis başına ACL | Redis 8.12.2 (compose ve Testcontainers), Lettuce; `redis/start.sh`: servis başına ACL kullanıcısı, anahtar ve kanal öneki (`~inventory:*`, `&inventory:*`), `-@dangerous +info -select`, `default` kapalı; `noeviction`, kalıcılık yok; platform-starter bağlantı varsayılanları (`reservation.redis.namespace`, komut süresi 1 saniye), `RedisNamespace`; build-logic `reservation.redis` dört serviste (gateway step-12'de); testFixtures `ReservationRedis` her Spring testine kendiliğinden, `AbstractRedisIsolationIT` her serviste; ArchUnit `REDIS_STAYS_IN_ITS_ADAPTER` |
| `step-04.2` | 0030 Hata kataloğu: Redis L2 ve pub/sub | Tablonun tamamı Redis hash'inde (`inventory:errors:messages`, 5 dakika); değişiklik tek Lua betiğiyle: sayaç artar, hash silinir, `inventory:errors:changed`'e yayın; her kopya dinler, L1'i atar (abonelik yeniden kurulunca da); koşullu yazma sayaçla (cache-aside yarışı); Redis kapalıyken tablo; L1 yenilemesi 30 saniyeden 5 dakikaya; `AbstractSharedErrorMessageCopyIT` dört serviste |
| `step-04.3` | 0031 Slot modeli: salon, slot satırı, bölüm fiyatı | Ayrı `Venue` aggregate'i (bölüm, sıra, slot sayısı; değişmez, sahibi sağlayıcı); etkinlik `venueId` ve bölüm başına `Money` fiyat; `capacity` kalktı, slot sayısından; yayınlanınca `event_slot` satırları tek `INSERT ... SELECT generate_series` ile, kimlik `uuidv7()`; `GET /api/v1/events/{id}/sections/{section}/slots`, `POST/GET /api/v1/venues`; fiyatlar `@BatchSize` ile (N+1 yok); v1 bilerek kırıldı; `V3` eski etkinliklere tek bölümlü salon kurar, `VenueMigrationIT`; Flyway `integrationTest`'te (build-logic, dört DB servisi) |
| `step-04.4` | 0032 Slot tutma: Redis Lua ve tablo yedeği | `POST /api/v1/events/{id}/holds` (1-10 slot, hepsi ya da hiçbiri), `DELETE .../holds/{holdId}` (tutan ya da ADMIN); tek Lua betiği: `SET NX PX`'in çok anahtarlı hâli, hash tag `{etkinlik}` (Cluster yuvası), koşullu bırakma; tutmanın kimliği UUID v7, süre 10 dakika (`inventory.seat-hold.ttl`); bölüm listesinde `HELD` (tek `MGET`); Redis kapalıyken `V4` sütunlarına koşullu `UPDATE`, süre okunurken denetlenir; `SlotHoldApiIT` ve `SlotHoldFallbackIT` aynı akış, aynı slota 20 HTTP / 50 Redis isteği bir kazanan, `JpaSlotHoldIT` iki işlem yarışı |
| `step-04.5` | 0033 Yük testi: Gatling | Ayrı `load-tests` build'i (build-logic `reservation.load-test`: Gatling 3.16.1 Java DSL, Java 25, Spotless/Checkstyle/Error Prone, `-Ploadtest.*`); `SameSlotHoldSimulation`: hazırlık (Keycloak token'ı, iki slotlu salon), ısınma (saniyede 50, 10 sn), aynı slota aynı anda 500 tutma (tek kazanan, sıfır hata, p95 1,5 sn), yarışla birlikte Redis'e gitmeyen 50 okuma (seyirci); `load-test.yml` gece ve elle, Redis açık ve kapalı; `ci.yml` simülasyonu derler. İlk koşuların bulduğu üç kusur düzeltildi: platform-starter `server.tomcat.accept-count` 1000 (soğuk servise 500 bağlantıda 124-165 ret); tutma ve bölüm listesi işlemsiz, yedek yazma depoda kendi işleminde (Redis kapalıyken havuz park ediyordu, seyirci p95 1225 → 394 ms; `SlotHoldStoreWatch`); `RetryingSubscriptionStarter` (Redis kapalıyken servis açılmıyordu; `StartsWithoutRedisIT` dört serviste) |
| `step-04.6` | 0034 Genel rezervasyon modeli | Yalnızca tasarım, kod yok: üç ayırma türü (birim, adet, zaman aralığı) ve çakışma kuralları; kaynak (`Venue`'nun genellemesi), etkinlik kaynakta bir aralık, tutma türlü, rezervasyon tek tutmadan; tek envanter servisi (tür başına servis reddedildi); aralık PostgreSQL `EXCLUDE USING gist` ile, koşullu (iptal edilen girmez; `WITHOUT OVERLAPS` koşul almıyor), Redis yok; adlar genelleşir; ADR-0005, 0014, 0031, 0032, 0033'e güncelleme notu; PostgreSQL 18.7 denemeleri ADR'de |
| `step-04.7` | 0035 Yeniden adlandırma | `com.ticketing` → `com.reservation`, `ticketing.*` eklenti ve ayarları → `reservation.*`, `Ticketing*` sınıfları → `Reservation*`, event-service → inventory-service (`com.reservation.inventory`), Keycloak realm ve istemciler, PostgreSQL veritabanı, şeması ve rolleri (`inventory`, `inventory_owner`), Redis ACL kullanıcısı ve öneki (`inventory:`), `EVT-` → `INV-`, `ORGANIZER` → `PROVIDER`; `V5` sütunu yeniden adlandırır (`provider_id`), uygulanmış göçler değişmez ve taşınan göçü CI tanır; yanıtta `providerId` (oasdiff 6 kırıcı değişiklik; taşınan servisin sözleşmesini CI "yeni servis" diye atlıyordu, düzeltildi); ADR'ler ve `arch/` belgeleri yeni adlarla (adım rehberleri kendi tag'lerinde kalır) |
| `step-04.8` | 0036 Kaynak, etkinliğin aralığı ve çakışma | `Venue` → `Resource` (`/api/v1/resources`, tablolar `V6` ile); etkinliğin bitişi (`endsAt`, zorunlu; var olanlara 2 saat); kaynağın hazırlık süresi (`turnoverMinutes`, 0-1440); tek doluluk tablosu `resource_occupancy`: `EXCLUDE USING gist (resource_id WITH =, period WITH &&)`, yayınlama `insert ... on conflict do nothing` ile kaplar (409 `INV-BUS-0013`), erteleme taşır, iptal bırakır; `[)` aralık, arka arkaya seanslar sığar; `btree_gist` yönetici tarafından `extensions` şemasına (göç denetler); program `GET /api/v1/resources/{id}/schedule` (en çok 31 gün); `ResourceOccupancyIT`: aynı anda iki yayınlama, birincisi onaylanınca ikincisi 409, geri alınınca 200 |
| `step-04.9` | 0037 Doğrudan aralık tutması | Kaynakta isteğe bağlı kiralama koşulları (`rental`: saatlik ücret, adım 5 dk-24 sa ve günü böler, en kısa / en uzun süre; `V7`), slotsuz kaynak (toplantı odası; etkinlik açılmaz `INV-BUS-0015`); `POST /api/v1/resources/{id}/holds` (`from`, `to`; UTC'de adıma hizalı, fiyat süre × saatlik ücret), `DELETE .../holds/{holdId}` (tutan ya da ADMIN); tutma etkinlikle aynı `resource_occupancy` tablosunda ve aynı dışlama kısıtında; süresi geçen tutma yazarken silinir (kimlik sırasıyla kilit, kilitlenme yok), program göstermez, zamanlanmış iş 5 dakikada bir temizler; platformda `@EnableScheduling` ve ArchUnit kuralı (`@Scheduled` yalnızca `adapter.in.scheduling`); `inventory.seat-hold.ttl` → `inventory.hold.ttl`; `RangeHoldApiIT` (20 eşzamanlı istek tek kazanan, eşzamanlı temizlikte kilitlenme yok); yük testi `SameRangeHoldSimulation`: aynı saate 500 istek → bir kazanan |
| `step-04.10` | 0038 Slot: tutulan birimin genel adı | Rezervasyon bir **slot** tutar: koltuk → slot, kodda ve belgede (`EventSeat` → `EventSlot`, `SeatHold` → `SlotHold`, `seatIds` → `slotIds`, uç noktalar, tablolar, hata mesajları, ADR başlıkları dahil); aralık tutması da bir slot tutar. Kaynak (`Resource`) adı kalır: oda ve salon birer kaynaktır. Kiralama koşulundaki zaman ızgarası `increment` (adım; step-04.9'da adlandırıldı). v1 bilerek kırılır |
| `step-04.11` | 0039 Altyapı klasörü | Altyapı araçları `infra/` altında: `redis/`, `postgres/`, `keycloak/`, `compose.yaml`, `load-tests/`, `gradle/` sürüm kataloğu (`gradle/wrapper` kökte kalır), `build-logic/`, `architecture-rules/`; build'ler, CI, Dependabot ve belgeler yeni yollara |
| `step-04.12` | 0040 Havuzdan adet | Ayakta bölüm (kapasite, numaralı bölümle aynı kaynakta); etkinlik yayınlanınca havuz (`event_pool`); adet tutması `/events/{id}/sections/{section}/holds` (1..10 adet), boş yer `/availability`: Redis Lua (sayaç ve sıralı küme, süresi geçenler betikte düşülür, toplam ≤ sınır), Redis kapalıyken `pool_hold` satırları ve havuz satırının kilidi; süresi geçen tutmaları tek zamanlanmış iş siler; yük testi `SameQuantityHoldSimulation`: 20 yere 500 istek → tam 20 kazanan, Redis açık ve kapalı |

## step-05: Servisler arası iş akışı

step-05 yedi alt adıma bölündü (2026-12-17): önce servisler arası çağrının altyapısı, sonra satış onayı, booking ve
payment, en son sözleşme, imaj ve kalite araçları. 2026-12-18'de üç adım araya girdi (on alt adım): booking'den önce
uygulama olayları, payment'tan sonra Quartz cluster, imajdan önce ortam profilleri; kararları önerilmiş ADR olarak
yazıldı (`proposed`), adımında ölçülüp kabul edilir. Aynı gün imajdan sonra Kubernetes deploy eklendi (on bir alt
adım). 2026-12-19'da Kubernetes'teki yapılandırma Helm chart'ına bağlandı ve ardından Terraform geldi (on iki alt adım;
SonarQube step-05.12'ye kaydı). Aynı gün raporlamanın sağlayıcı kapsamı için `provider_id`'nin booking ve payment'a
taşınması eklendi (on üç alt adım; Kafka'dan önce, ilk olay şeması alanı taşısın diye). Yine aynı gün ısınmanın
ardından veritabanı indeksleri ve partition'lar, onun ardından hata modelinin tek handler'a ve açık tiplere
toplanması eklendi (on beş alt adım; Terraform step-05.13'e, SonarQube step-05.14'e, `provider_id` step-05.15'e
kaydı). step-05.14'te Sonar'ın lock dosyası bulgusu bağımlılık kilitleme ve doğrulamayı step-05.16 olarak ekledi (on altı
alt adım). Aynı adımda JVM ayarları (eski step-06.4) her biri tek karar olan dört adıma bölündü ve ölçümler için önlerine
metrikler (06.4: Actuator, Micrometer, Prometheus, Grafana) ile ücretsiz bir APM aracı (06.5) girdi: kaynaklar ve bellek
06.6 (#40), Modern Java 06.7 (#41), GC ve ZGC 06.8 (#51), Leyden AOT cache ve Compact Object Headers 06.9, native
image ve CRaC 06.10. 2026-12-20'de metrik taslağı Micrometer üstünde çalışırken karar değişti: Micrometer projeden çıktı,
gözlemlenebilirlik tek API ile (OpenTelemetry). Geçiş kendi adımı oldu: step-06.4 OpenTelemetry SDK'ya geçiş (#56, ADR-0061),
metrikler 06.5 (#52, OpenTelemetry SDK'sından), APM 06.6 (#53), kaynaklar ve bellek 06.7 (#40), Modern Java 06.8 (#41), GC
ve ZGC 06.9 (#51), Leyden 06.10, native image ve CRaC 06.11. Kabul edilmiş ADR'lerde geçen "step-06.4" JVM adımıdır,
bugün 06.7 (#40); ADR-0056 ve ADR-0060'taki "step-06.4 (metrikler)" bugün 06.5, "step-06.5 (APM)" 06.6.

| Tag | ADR | İçerik |
|---|---|---|
| `step-05.1` | 0041 Servisler arası çağrı | Her servise Keycloak'ta kendi adıyla gizli istemci (client credentials) ve `SERVICE` rolü (hiyerarşi dışında: kullanıcı servis uç noktasına, servis kullanıcı uç noktasına giremez); platformda HTTP Interface: `@ClientRegistrationId(ServiceClients.REGISTRATION_ID)` servisin token'ıyla çağırır, token saklanır, istek dışında da çalışır; zaman aşımı 1 / 2 saniye; karşı servisin hatası `ApiCallException` (502 `PLT-API-0002`), kodu `RemoteError`'da korunur; `AuthenticatedService` (`azp`); `AbstractServiceCallIT` beş serviste |
| `step-05.2` | 0042 Satış onayı | inventory-service satış onayı, üç türde: `POST .../holds/{holdId}/confirm`, yalnızca `SERVICE`, gövdede `holderId`. Slot `SOLD`, havuzda `sold + n`, aralık süresiz (programda `SOLD`); ortak `sale` tablosu, birincil anahtar tutmanın kimliği: tekrarlanan onay aynı satışı döner, aynı anda gelen onaylar tek satış; fiyat onay anında sabitlenir. Redis kapalıyken tablodaki tutma satılır; platform `AuthenticatedService`'i API belgesinde gizler |
| `step-05.3` | 0043 Uygulama olayları | Spring `ApplicationEventPublisher` use case'te doğrudan, dinleyici `adapter.in.event`'te (ArchUnit), `@TransactionalEventListener(AFTER_COMMIT)`: iptal edilen etkinliğin Redis'teki tutmaları commit'ten sonra silinir (`SCAN` + `UNLINK`), geri alınan iptalde kalır; platform reddedilen istekleri Spring Security olaylarından loglar (method security için `AuthorizationEventPublisher`); satış, yayınlama, Quartz planı ve hata kataloğu bilerek olaysız |
| `step-05.4` | 0046 Rezervasyon | Müşteri inventory'de tutar, sonra `POST /api/v1/bookings` (tür + tutmanın adresi); booking teklifi inventory'nin yeni `SERVICE` uç noktalarından alır (`GET .../holds/{holdId}?holderId=`, üç türde; fiyat satışla aynı hesap), bilinen kodları kendi kararına çevirir (404 `BKG-BUS-0001`, 409 `BKG-BUS-0002`), gerisi 502; `hold_id` tekil, `insert ... on conflict do nothing`: tekrarlanan ve aynı anda gelen istek tek rezervasyon; `EXPIRED` okurken hesaplanır; testte sahte inventory booking'in içinde (gerçek token ve hata biçimi); katalog testinde `remotePrefixes()`; gateway `/api/v1/bookings`, `/api/v1/resources` |
| `step-05.5` | 0047 Ödeme ve Idempotency-Key | booking ödemeyi yönetir: `POST /bookings/{id}/payment` önce payment'tan parayı alır, sonra inventory'de satar; satış reddedilirse hemen iade, `FAILED`; para alan istekler `Idempotency-Key` ister (platform: argument resolver, `idempotent_request` tablosu her şemada, belge, ortak test); payment'ta önce `PENDING` kayıt, kısmi tekil indeksle rezervasyon başına tek etkin ödeme, iade durumla tekrarlanabilir; sahte sağlayıcı bir portun arkasında (yöntem sonucu seçer, gecikme ayarlanır); booking payment'a türetilmiş anahtar gönderir |
| `step-05.6` | 0044 Quartz cluster | Quartz her veritabanlı serviste platformdan: JDBC JobStore, `isClustered`, `qrtz_*` tabloları platformun Flyway göçüyle; iki iş türü (`ScheduledJobs`: tekrarlayan tek kopyada, misfire'da sonrakini bekler; varlığa bağlı tek seferlik tetik, misfire'da hemen, kurtarmalı); inventory temizliği Quartz'a taşındı, platform eski `idempotent_request` satırlarını siler; booking süre aşımı rezervasyon başına kalıcı tetik (`EXPIRED`, yarıda kalmış ödemeyi tamamlar ya da iade eder); payment takılı `PENDING` ödemeyi sağlayıcıya sorar, `GET /payments?bookingId=` |
| `step-05.7` | 0045 Ortam profilleri | `dev`, `test`, `prod` platformdan (`ReservationProfiles`); profilsiz çalışma `prod` kadar sıkı (JSON log, parolalar ve servisin gizli anahtarı ortamdan, API belgesi kapalı, actuator yalnızca `health`, `info`); `local` → `dev` bir kerede, `bootRun` `dev`; `dev`'de geliştirme actuator uçları token'la; sırlar `/run/secrets`'tan (`ConfigTreePropertySource`); bilinmeyen profil servisi açmaz; mimari kural: yapılandırmada sır yok; her serviste `ProdProfileIT`, `DevProfileIT` |
| `step-05.8` | 0048 Servisler arası HTTP sözleşmesi | Stubborn Contract 0.2.5 (Spring Cloud Contract Temmuz 2026'da Spring Cloud'dan çıktı; devamı), YAML; sözleşme üreticide, tüketicinin adıyla (`contracts/booking`): inventory 6 uç nokta 12 senaryo, payment 3 uç nokta 6 senaryo, hata kodları dahil; üreticide `@WebMvcTest` taban sınıf (`BookingBase`), tüketicide gerçek HTTP istemcisi WireMock stub'ına karşı (`@ServiceClientContractTest`); tüketici sözleşmeyi depo içinden alır (sınıf yoluna kopya, stub jar'ı yok); her serviste `contractTest`, CI'da ayrı ve Docker'sız aşama |
| `step-05.9` | 0049 Konteyner imajı, Trivy, smoke | `bootBuildImage` ve Paketo build-logic'ten (`reservation.container-image`): builder ve run image (Ubuntu 26.04, tiny: kabuksuz, 11 paket) sürümü sabit, root değil, health-checker buildpack'i; Trivy 0.77.0 trivy-action'ın commit SHA'sıyla (Mart 2026 olayı), kurallar `infra/trivy/`'de: imajda düzeltmesi olan CRITICAL açık ve sır, depoda K8s/Helm/Terraform/Dockerfile yanlış yapılandırması ve sır; `infra/compose.apps.yaml` beş servis (`test` profili, yalnızca gateway dışarıda), `infra/smoke/smoke.sh` gateway üzerinden token → rezervasyon → ödeme → tekrar; CI'da `image` iş akışı (5 imaj → smoke, config). Smoke'un bulduğu: gateway'in proxy'si platformun 2 saniyesini alıyordu, artık 10 saniye (servis istemcileri 2 saniyede kalır) |
| `step-05.10` | 0050 Kubernetes, Helm, kind | kind cluster (`infra/k8s/kind-cluster.yaml`, 1.36.4, iki işçi düğümü) ve tek komut `infra/k8s/up.sh`: dış imajlar host'tan yüklenir, Envoy Gateway (Gateway API), sırlar (`secrets.sh`), altyapı chart'ı, beş servis; Helm library chart + servis başına chart + umbrella (`values-dev.yaml`, `values-test.yaml`, `values-prod.yaml`); platformda probe'lar her serviste (readiness veritabanını bekler, Redis'i beklemez) ve Keycloak'un iç adresi tek ayardan; `check-charts.sh` (lint, render, kubeconform), Trivy render edilmiş manifestleri de tarar; `disruption.sh`: pod silme ve rollout'ta 338 istek, 0 hata. Bulunanlar: `externalTrafficPolicy: Local` kind'da dış trafiği düşürüyordu; Trivy `dev` klasörünü ve render edilemeyen chart'ı sessizce atlıyordu; Kubernetes 1.35+ cgroup v2 ister. ADR-0051: readiness ısınmadan sonra (platformda `ReadinessWarmup`: servisin token'ı ve kendi readiness ucuna üç istek, sanal thread'de, süre sınırlı); rollout sonrası smoke ısınmasız 3 turda 1, ısınmalı 3 turda 3 geçti |
| `step-05.11` | 0052 İndeksler ve partition | `booking` aylık partition'larda: anahtar UUIDv7 kimlik (PK tek başına geçerli), default partition yok, var olan tablo veri kopyalanmadan ilk partition (`ATTACH`, CHECK ile taramasız); hold tekilliği bölünmemiş `booking_hold` koruma tablosunda, rezervasyonla tek ifadede (CTE); partition'ları platform açar (`MonthlyPartitions`: göçlerden sonra ve günlük Quartz işi, şema sahibi rolüyle, `reservation.persistence.partitions`); liste iki sorgu (generic planda imleç indekste, `BookingQueryPlanIT`); inventory'de üç FK indeksi, `pool_hold (held_until)`, `event_slot` tekil kısıtı sırayla, `resource_row` `nulls not distinct`; indeks göçleri `CREATE INDEX CONCURRENTLY` (kural ArchUnit'te, Flyway transaction'lı kilit kapalı); şema denetimi pg-index-health 0.60.0 (`AbstractSchemaIT`, 25 denetim, her serviste); `pg_stat_statements` ve `auto_explain` compose, Helm ve testlerde |
| `step-05.12` | 0053 Hata modeli, tek handler, açık tipler | Servis istemcisinin hataları kaynağında `ApiCallException`: platform her HTTP Interface grubuna bir `HttpExchangeAdapter` dekoratörü koyar (`TranslatingExchangeAdapter`, guard'lı `switch`): bağlanamama, başlık ya da gövde süresi, kopan bağlantı `PLT-API-0001`; okunamayan yanıt yeni `PLT-API-0003` (502, zincirde `IOException` yok); gateway'in proxy'si `ProxyExchange` dekoratörüyle aynı çeviriyi kullanır; veritabanının eşzamanlılık hatası transaction'ın dışındaki altyapı advisor'ında 409 (`ConcurrencyTranslation`, commit'teki sürüm hatası da), `ConcurrencyExceptionHandler` silindi; `ReservationExceptionHandler` yalnızca açık tipler; üç ArchUnit kuralı. Bulunanlar: gövdesi geciken yanıt 500 dönüyordu (artık 502, 2,06 s); süresi dolan rezervasyonun işi inventory'ye ulaşılamayınca yeniden denenmiyordu (`catch (ApiCallException)` Spring'in tipini görmüyordu) |
| `step-05.13` | 0054 Terraform, kind | Kurulum kod olarak: Terraform 1.17.3 (`infra/terraform/kind`) cluster'ı (`tehcyx/kind` 0.13.0), imaj yüklemelerini, Envoy Gateway'i, altyapıyı ve servisleri kurar; `up.sh`, `down.sh`, `secrets.sh`, `kind-cluster.yaml` silindi, kind'ın Gateway'i chart oldu (`reservation-kind-gateway`); sekiz Secret write-only (`data_wo`): işaret değeri cluster'da, state'te 0 kez; `terraform test` yedi plan testi sahte sağlayıcılarla (portlar yalnızca `127.0.0.1`, node imajı digest'le, prod reddedilir); kilit dosyası `-lockfile=readonly`, tflint, Dependabot `terraform` ekosistemi (7 gün bekleme); CI'da `terraform` işi ve kind işinde plan özeti, apply, smoke, kesinti (376 istek, 0 hata), destroy. Bulunanlar: paralel `kind_load`'lar host diskini doldurdu (dış imajlar artık önce); altyapı release'i Gateway API CRD'lerinden önce kuruluyordu; Helm sağlayıcısı chart bağımlılıklarını plan anında paketliyor, umbrella CI'da library chart'sız kaldı (paketleme artık Terraform'dan önce, `build-dependencies.sh`; yerel chart değişikliği `chartDigest` ile görülür); Trivy'nin Terraform kuralları bu sağlayıcıları tanımıyor, sır taraması state'teki cluster anahtarını buluyor. GitHub'ın kendi ayarları (`integrations/github` 6.13.0) değerlendirildi, uygulanmadı |
| `step-05.14` | 0055 SonarQube Cloud, kalite kapısı; 0019 güncellendi | Kod kalitesi: SonarQube Cloud tek proje (`sonar-project.properties`, SonarScanner CLI 8.5, `sonarqube-scan-action` 8.5.1), CI'da `sonar` işi build'den önce (`./gradlew compileAll`, analiz, kapı); kapı CI'da (`infra/sonar/quality-gate.sh`): açık Medium, High ya da Blocker bulgu işi ve build matrisini durdurur, ana dalda bütün kod, PR'da PR'ın kodu; Sonar way de çalışır. Bulunanlar: ücretsiz planda özel kapı projeye bağlanamıyor (403), kural CI'a taşındı; otomatik analizin 15 bulgusu temizlendi: yutulan `InterruptedException` (gerçek hata), `If-Match` deseninde geri izleme (40 000 boşlukta 11.6 s, düzeltmeyle 1 ms), mimari kurallarındaki üç desen; SQL göçleri analiz dışı (Sonar'ın SQL çözümleyicisi PL/SQL); ilk CI analizi derlenmiş sınıflarla 12 bulgu daha buldu (CSRF gerekçesi, iki `@BeforeEach`, kabuk testleri, Gradle lock dosyası: istisna, kilitleme step-05.16). Kapsam eşiği satır ve dal %87 (önce %80 ve %70): platform-starter %82.9 / %80.0 iken on bir test dosyasıyla %96.8 / %90.6. Build işinde her denetim ayrı adım: derleme, stil, mimari (`architectureTest`), sözleşme, testler, kapsam, mutasyon. Tek CI iş akışı: image, smoke, terraform, kind, göçler ve bağımlılık incelemesi `ci.yml`'de ve kapıdan sonra, imaj sekiz build'den sonra; PR'da Sonar PR analizi, değişmeyen Java dosyaları atlanır (push başına 4 yerine 3, PR başına 7 yerine 4 koşu); grafik `workflow_run` yüzünden, OpenAPI etiket yüzünden ayrı |
| `step-05.15` | 0057 Sağlayıcı kimliği kaynakta | Raporlamanın güvenlik anahtarı (`provider_id = sub`) kaynakta: inventory'nin teklifi `providerId` taşır (slot ve adette etkinliğin sağlayıcısı, aralıkta kaynağın sahibi), booking rezervasyona yazar (V5) ve ödeme isteğiyle payment'a iletir (V3); yanıtlarda alan. Genişlet, doldur, daralt: sütunlar boş olabilir (rolling update'te eski kod da yazar), eski satırları booking'in tekrarlayan Quartz işi doldurur (`provider-backfill`, saatte bir): kapanmış rezervasyonun sağlayıcısını inventory'nin `GET /events/{id}`, `GET /resources/{id}` uçlarından (SERVICE'e açıldı) alır, önce ödemelerine (`POST /payments/provider-assignments`, geçiş uç noktası, `deprecated`) sonra rezervasyona yazar; tur ulaşılamayan serviste yarıda kalır. Teklifte alan yoksa (eski inventory) rezervasyon yine açılır, dağıtım sırası serbest. Sözleşmeler ve OpenAPI yalnızca ekleme; smoke rezervasyonun sağlayıcısını denetler. Bulunanlar: platformun OpenAPI yetki açıklayıcısı `hasAnyRole(...)`'u çözmüyordu (rolleri belgeden düşürüyordu); Error Prone 2.53.0'ın `StringConcatToTextBlock` denetimi iki test dosyasında çöktü. Daraltma (`NOT NULL`, iş ve uç noktanın kaldırılması) step-08.2'de |
| `step-05.16` | 0058 Bağımlılık kilitleme | Bağımlılık kilitleme: build-logic'te `reservation.dependency-locking` (`lockAllConfigurations()`, `LockMode.STRICT`), `reservation.java-conventions` ve `reservation.load-test` uygular, build-logic'in kendi sınıf yolu da kilitli; dokuz `gradle.lockfile` (ve boş `settings-gradle.lockfile`); güncelleme `./gradlew dependencies --write-locks`, kökten `lockAll` (dokuz kilit birden); Dependabot lock dosyalarını dizin dizin günceller (2025-06'dan beri GA), `/infra/build-logic` dizini eklendi; katalog ortak olduğu için tek dizinlik PR #48 api-gateway'in kilidini güncelledi ama build-logic'inki eski kaldı ve PR'da sekiz build düştü, grup PR'ı bir sonraki koşuda doğrulanır; smoke betiği izi bütün denetimler tutana dek okur (iz yarışı CI'da iki kez düşürdü); CI'ın build sırası bağımlılık sırasına alındı (architecture-rules → platform-starter → beş servis → load-tests, adımlar `gradle-build.yml`'de); doğrulama metadata'sı (`verification-metadata.xml`, SHA-256/PGP) Dependabot desteklemediği için şimdilik yok, kalan risk ADR'de; Sonar'ın `text:S8569` istisnası yalnızca kök `build.gradle.kts`'ye daraldı (kök composite build'in yapılandırması yok, Gradle ona kilit yazmaz; ilk CI koşusu bu yüzden Sonar kapısında düştü); OSV-Scanner'ın ret gerekçesi (ADR-0021) ortadan kalktı, #45 için seçenek |

## step-06: Gözlemlenebilirlik

step-06.1 step-05.15 ve step-05.16'dan önce yapıldı (2026-12-19): izler, sonraki adımların (metrikler, APM, JVM ölçümleri)
tabanı.

| Tag | ADR | İçerik |
|---|---|---|
| `step-06.1` | 0056 İzler, Collector, LGTM | İzler Spring Boot'un OpenTelemetry starter'ıyla (Micrometer Observation, OTel SDK'sı, OTLP), ajan yok; platform-starter'da `spring-boot-starter-opentelemetry` ve `TracingDefaultsEnvironmentPostProcessor`: adres `OTEL_EXPORTER_OTLP_ENDPOINT` (`dev`'de `localhost:4318`), örnekleme ebeveyne göre (`dev`/`test` 1.0, profilsiz ve `prod` 0.1, Helm values ezebilir), kaynak öznitelikleri (`service.namespace`, `deployment.environment.name`); aynı değişken metrik ve log adresini de doldurduğu için ikisinin dışa aktarımı kapalı (step-06.4, step-06.2). JDBC span'leri datasource-micrometer 2.3.1 (build-logic `reservation.persistence`; OTel modülü `optional`, eklenmeyince sorgu metni temizlenmeden yazılıyordu), Redis span'leri Lettuce'un gözleminden; sağlık yoklamaları ve ebeveynsiz sorgular (Quartz'ın küme kaydı) gözlenmez (platformun iki `ObservationPredicate`'i; Collector'da yoklamanın sunucu span'ini atmak yarım iz bırakıyordu). Servis → OpenTelemetry Collector (contrib 0.167.0, `infra/otel/collector.yaml`, CI'da `validate`) → Grafana LGTM 0.44.0 (Tempo); compose ve kind (`reservation-infra` chart'ı, Terraform `file()`). Testler: `AbstractTracingIT` (bellekte: servis çağrısı tek iz, ebeveyne göre örnekleme, kaynak, yoklama iz değil), `AbstractDataTracingIT` (sorgu ve Redis span'i); smoke ödemenin izini Tempo'nun API'sinden okur (dört servis, PostgreSQL, Redis). Yan bulgu: kesinti testindeki `\| head -1` iki kopyada SIGPIPE ile düşüyordu |
| `step-06.2` | 0059 Log taşıma: stdout, Collector, Loki; 0018 güncellendi | Servisler stdout'a ECS JSON yazmaya devam eder; compose her konteyneri Docker `json-file` sürücüsüyle açar (compose servis adı satırda, `x-logging`); step-06.1'in Collector'ı `file_log` alıcısıyla okur (root), `container` operatörü zarfı açar, etiketsiz konteynerler süzülür, `json_parser` ECS'yi, `trace_parser` iz kimliğini LogRecord'a koyar, `log.type` application/security/infra; `redaction` kart, IBAN, e-posta, Bearer maskeler (logs için alpha; CI'da `redaction-test.sh`: gerçek yapılandırma + katman); OTLP ile LGTM'e (Loki). Loki'de üç etiket (`service_name`, `deployment_environment_name`, `log_type`), gerisi structured metadata; saklama 14 gün, güvenlik 30 gün (`infra/lgtm/loki-config.yaml`, compose ve Helm). Grafana'ya Keycloak OIDC ile yalnızca ADMIN (anonim kapalı, `grafana` client'ı), logdan ize bağlantı, "Reservation: hatalar" panosu. smoke ödemenin satırını Loki'de bulur, etiket sayar; kind'da log toplayıcı yok (DaemonSet step-05.10 values). Kır ve gör: `trace.id` etiket olunca 15 istekte 19 örnek `stream_limit` ile atıldı; Docker `local` sürücüsü okunamaz; realm değişikliği `down -v` ister. ELK (OIDC ücretli), OpenSearch, VictoriaLogs, ClickStack (step-14'te yeniden), doğrudan OTLP elendi. AWS notu: EKS DaemonSet, Loki S3 ya da CloudWatch |
| `step-06.3` | 0060 Loglama standardı; 0018, 0043, 0059 güncellendi | Satırın içeriği: seviye tablosu OpenTelemetry kuralıyla (ERROR yalnızca ele alınmamış 5xx, sınırda bir kez, `setCause`; beklenen 4xx DEBUG), mesaj sabit İngilizce şablon ve veri alanda (10 Türkçe mesaj çevrildi, 16 `getMessage()` düzeltildi), iş olayları `event.action` noktalı (`LogEvents`: `payment.charge`, `hold.purge`), güvenlik olayları OWASP adıyla (`SecurityEvent`: `authz_fail`, `authn_login_fail`), log türü SLF4J Marker → ECS `tags` (Collector `log_type`'ı buradan: `security`, yeni `access`), hassas anahtara üç kat (`StructuredLoggingIT`, biçimleyicide `****`, Collector), gateway'de istek başına erişim satırı (`AccessLogFilter`: yöntem, rota, durum, süre, `errorCode`, `user.id`), denetim kaydı log değil (step-14.10); build: `errorprone-slf4j` 0.1.29 (Java 25 ve Error Prone 2.53 ile; fluent API'yi görmez), ArchUnit `NO_STANDARD_STREAMS` ve `LOGGING_GOES_THROUGH_SLF4J`, her servisin `StructuredLoggingIT`'i satırları JSON Schema 2020-12'ye karşı doğrular (`networknt/json-schema-validator` 3.0.9, Jackson 3) ve 500/404 üretir (`LoggingScenarioController`); prod'da `loggers` ucu açılmaz |
| `step-06.4` | 0061 OpenTelemetry SDK'ya geçiş, Micrometer kaldırma; 0056 superseded; 0016, 0018, 0027, 0060 güncellendi | Micrometer projeden çıktı: build-logic her yapılandırmadan `micrometer-core`, `-tracing*`, `-registry-*`, `-jakarta9`, `-java21` ve Boot'un `spring-boot-micrometer-*` modüllerini dışlar; `micrometer-observation` ve `micrometer-commons` kalır (Spring Framework 7.1'in `spring-web` ve `spring-context`'i zorunlu ister: `RestClient`, `@Scheduled`, `ResponseEntityExceptionHandler` sınıf yüklemede `ObservationRegistry.NOOP`'a dokunur; ilk denemede grup bütünüyle dışlanınca iki test `NoClassDefFoundError`); ArchUnit `NO_MICROMETER`. İzler OpenTelemetry SDK'sı (Boot'un `spring-boot-opentelemetry` modülü `OpenTelemetry` bean'ini ve kaynağı kurar) ve kütüphane enstrümantasyonuyla (BOM 2.34.0-alpha): platformda `ReservationTracingAutoConfiguration` W3C yayılımı, `SdkTracerProvider` (`BatchSpanProcessor` + OTLP/HTTP yalnızca adres varsa; adres `management.opentelemetry.tracing.export.otlp.endpoint`, Boot `OTEL_EXPORTER_OTLP_ENDPOINT`'ten `/v1/traces` ekleyerek üretir), Spring MVC filtresi (`HIGHEST_PRECEDENCE + 1`, erişim satırından önce), `RestClient` interceptor'ı, JDBC `DataSource` sarmalayıcısı (`BeanPostProcessor`; sorgu metni temizlenmiş, parametre yok, bağlantı span'i kapalı), Lettuce `ClientResources` tracing, Quartz iş dinleyicisi (işler artık izde). `ReservationSampler`: ebeveyne göre oran (`management.tracing.sampling.probability` adı Helm için korundu) + kök kuralları: actuator yolu ve ebeveynsiz `db.*` span'i düşer; iki `ObservationPredicate` ve `reservation.tracing.*` anahtarları kalktı. `trace.id`/`span.id` MDC'ye `TraceMdcContextStorage` (OpenTelemetry `ContextStorage.addWrapper`, `TraceMdcContextStorageInstaller` EPP'si; ServiceLoader sağlayıcısı denendi, `opentelemetry-sdk-testing`'in sağlayıcısı testte onu geçti), `logging.structured.json.rename` kalktı; `traceId` `Span.current()`'tan. Veritabanı sözleşmesi kararlı adlarla: `StableSemanticConventionsInstaller` EPP'si `otel.semconv-stability.opt-in=database` yazar (enstrümantasyon 2.x varsayılanı eski adlar; iki veri servisinin `TracingIT`'i `db.system.name` bulamayınca görüldü). Kır ve gör: işlemcisiz `SdkTracerProvider` noop tracer'a düşüyor (span'ler geçersiz kimlikli, beş IT'de `traceId` ve `trace.id` yok): `TraceIdOnlySpanProcessor` exporter'sız ortamı gerçek tutar. Fixture'lar OpenTelemetry adlarıyla (`url.path`, `url.full`, `db.system.name`); hata kataloğu önbelleğinin ölçümü `cache().stats()`; `dev`'de Actuator `metrics` ucu kalktı (06.5'e dek). Micrometer tabanlı metrik taslağı `wip/step-06.5-metrics-draft` dalında parke; panolar ve iş metrikleri 06.5'te OpenTelemetry adlarıyla |
| `step-06.5` | 0062 Metrikler: OpenTelemetry SDK'sı, OTLP ile Prometheus, Grafana; 0027 güncellendi | Metrikler step-06.4'ün SDK'sından: platformda `ReservationMetricsAutoConfiguration` `SdkMeterProvider` bean'ini verir, Boot'un `OpenTelemetrySdkAutoConfiguration`'ı bağlar; step-06.4'ün kütüphane enstrümantasyonları (Spring MVC, `RestClient`, JDBC, Lettuce) `MeterProvider` bulunca kendi metriklerini üretir (`http.server.request.duration{http.route}`, `http.client.request.duration`, `db.client.operation.duration` PostgreSQL ve Redis için; sonuncusu yalnızca kararlı veritabanı sözleşmesinde; noktalardaki `db.query.text` ve `network.peer.port` kardinalite süzgeciyle düşer). Yeni bağlamalar: JVM `RuntimeTelemetry` (JMX), HikariCP `HikariTelemetry` (`postProcessBeforeInitialization`: havuz açıldıktan sonra takılamaz), Quartz `JobMetricsListener` (`reservation.job.duration{job.name, job.outcome}`), Logback appender `LogEventMetrics` (`reservation.log.events{log.level}`; ArchUnit `LOGGING_GOES_THROUGH_SLF4J` appender istisnası), Caffeine `CacheMetrics` (ADR-0027'nin ölçümü geri geldi). Toplama yolu kullanıcı kararı: OTLP ile itme (`PeriodicMetricReader` 15 s, gzip), adres `OTEL_EXPORTER_OTLP_ENDPOINT` + `/v1/metrics` (Boot metrik için çevirmez, platformun EPP'si türetir); Collector `metrics` pipeline'ı → LGTM iç Collector → Prometheus OTLP alıcısı; scrape, `/actuator/prometheus`, ayrı yönetim portu yok. İki ağ: tek joker `View` yasak öznitelik anahtarını düşürür (`MetricAttributes`: kimlik gibi görünenler ve ADR-0060 sözlüğü), `CardinalityLimitSelector` enstrüman başına 2000; kovalar enstrümantasyonun tavsiyesinden (aynı enstrümana ikinci `View` ikinci akış açar); exemplar `traceBased`, Grafana noktayı Tempo'ya bağlar. Kaynakta `service.instance.id` (`HOSTNAME`, yoksa UUID): Prometheus `job` = `service.namespace/service.name`, `instance` buradan. İş sayaçları `Meter` API'siyle: `reservation.holds{hold.kind, hold.outcome}`, `reservation.bookings{hold.kind, booking.outcome}`, `reservation.payments{payment.result, payment.reason}`; tutar ve kimlik öznitelik değil. Prometheus ad çevirisi belgelendi (`http_server_request_duration_seconds_bucket`, `reservation_payments_total`, `jvm_memory_used_bytes`, `service_name` etiketi). `infra/lgtm/prometheus.yaml` (imajın dosyası + `rule_files`), beş kural (`InstanceSilent` `target_info` yaşından, `ServiceAbsent`, `HighServerErrorRate`, `JobFailed`, `ConnectionPoolSaturated`; `up` yok), CI'da `promtool check` (`infra/lgtm/validate.sh`), dört Grafana panosu (`servisler-red`, `jvm`, `veritabani`, `is-metrikleri`), compose volume ve 9090 yalnızca `127.0.0.1`, Helm `lgtm-prometheus` ConfigMap (`--set-file`), Terraform `file()`, smoke (`target_info` beş servis, ödeme sayacı, etiket adlarında kimlik yok). Testler: `AbstractMetricsIT` (bellekte okuyucu; her serviste `MetricsIT`), beş birim testi, servis testleri `InMemoryMetricReader` ile. Error Prone 2.53.0 `StringConcatToTextBlock` çöktüğü için kapatıldı. Micrometer taslağı dalı silindi |
| `step-06.6` | 0063 APM: Grafana yığını (servis grafiği, span metrikleri, Drilldown, Pyroscope); SigNoz kurulmadı; 0059, 0061, 0062 güncellendi | Tarama: LGTM imajı Tempo metrics-generator'ını açık getiriyordu (`service-graphs`, `span-metrics`, Prometheus'a remote write, exemplar'lı), Grafana 13.4'te Traces/Metrics/Logs Drilldown ve Pyroscope kurulu; "Application Observability" Grafana Cloud ürünü. SigNoz masa başı (açık çekirdek `ee/`, SSO orada; ClickHouse; eski compose kaldırılmış, Foundry/Helm) ve kurulmadı; yeniden değerlendirme kapısı ADR'de. Altyapı düğümleri (PostgreSQL, Redis) imajın Tempo'suyla zaten çıkıyor (`peer_attributes` kararlı adları kapsıyor, sanal düğüm etiketi açık); taslaktaki `tempo-config.yaml` override'ı yan yana denendi, kenar kümesi aynı, kaldırıldı. `servis-haritasi` panosu (Tempo `serviceMap` node graph, kenar tablosu istek/s-hata-p99, uç nokta RED span metriklerinden, altyapı p99, uyarılar; Traces Drilldown ve Pyroscope bağlantıları); `infra/lgtm/grafana-datasources.yaml` (Tempo → Pyroscope `tracesToProfiles`). İz tabanlı kurallar `DependencyErrorRate`, `SlowDependency` (kenar başına, sanal kenarlar dışarıda). Sürekli profil Pyroscope Java SDK'sı 2.10.0 ile programatik (`ReservationProfilingAutoConfiguration`: `PYROSCOPE_SERVER_ADDRESS` varsa `PyroscopeAgent.start`; JFR, itimer + alloc 512 KiB + lock 10 ms, 15 s; etiketler OTel kaynağından; `PyroscopeOtelSpanProcessor` kök span; `-javaagent` yok, ADR-0061 sürer; Linux/macOS dışında uyarı), adres compose.apps ve Helm `global.profiling.serverAddress`, LGTM 4040; profil Collector'dan geçmeyen tek sinyal (OTel profil sinyali kararlı olunca taşınır). Smoke: servis grafiği kenarı `api-gateway → booking-service`, Pyroscope'ta `payment-service` profili; CI kind'da 4040 port-forward |
| `step-06.7` | 0064 Kubernetes kaynakları ve JVM'in bellek dağılımı; 0022, 0049, 0050 güncellendi | Ölçüm kind'da (test ortamı, her servisten iki kopya), Gatling gateway üzerinden, kubelet `stats/summary` ve cgroup `cpu.stat` ile (metrics-server yok, kubelet 1.36'nın cAdvisor'ı cfs metriği vermiyor). Bulgular: Paketo memory calculator 768 MB'ta heap'e 124 MB bırakıyordu çünkü 250 platform thread sayıyordu (ölçülen en çok 35, sanal thread'ler), metaspace tahmini sınıra dayandı (inventory 28 304 sınıf / sayılan 24 749; 143 / 150 MB), 240 MB kod önbelleğinin en çok 29 MB'ı kullanıldı. Karar: hesaplayıcı kalır (kapatma değişkeni yok, `-Xmx` verince `MaxRAMPercentage` anlamsız), girdileri imajda (`BPE_DEFAULT_BPL_JVM_CLASS_ADJUSTMENT=120%`, `-XX:ReservedCodeCacheSize=96M`) ve chart ile compose'ta (`BPL_JVM_THREAD_COUNT=50`: Spring Boot buildpack'inin kendi `.default`'u imajdakini eziyor): heap 434 MB, metaspace 178 MB; çalışma zamanı `JAVA_TOOL_OPTIONS` imajın eklediklerine eklenir (ephemeral konteynerle doğrulandı). CPU sınırı yok: 500m'de JVM tek işlemci gördü (`jvm_cpu_count` 16 → 1), açılış 95-102 s'den 142-148 s'ye, cgroup 2 318 periyodun 2 075'i kısıldı, yük altında liveness probe'u zaman aşımına düşüp kopya yeniden başladı (exit 143), 1 057 isteğin 1 038'i 502/504. İstek 250m, bellek isteği = sınır 768Mi (`global.resources`, ortam başına), `startupProbe` 60 × 5 s (on JVM birlikte 170 s). Rolling update'te maxSurge'ün üçüncü kopyaları PostgreSQL'in 100 bağlantısını doldurdu (her kopya Hikari 10): `max_connections=200`, bütçe formülü ADR'de. JVM panosuna committed/sınır ve platform thread panelleri; el kitabına ölçüm bölümü; `global.env` ile JVM değişkenleri bütün servislere. |

| `step-06.8` | 0065 Önizleme özellikleri ve modern Java; 0003, 0009, 0010, 0018, 0051, 0057 güncellendi | Tarama: 197 record, 8 sealed, 44 pattern switch; `ThreadLocal`, `synchronized`, `ScopedValue`, `StructuredTaskScope`, `Gatherers`, `StableValue` yok; elle eşzamanlılık `ReadinessWarmup` ve `RetryingSubscriptionStarter`; bağımsız paralel çağrı yalnızca `ProviderBackfillService`. `--enable-preview` build-logic'ten her JVM'e (derleme `-Xlint:all,-preview`: `[preview]` uyarıları `-Werror`'ı düşürüyordu; test, bootRun, Gatling, PIT, imaj `JAVA_TOOL_OPTIONS`); araç zinciri ölçüldü (Error Prone, palantir, Checkstyle, JaCoCo, PIT, ArchUnit önizleme sınıf dosyasını taşıdı; palantir `import module`'ü ayrıştıramıyor). Structured Concurrency (JEP 505): ısınmanın süre sınırı `withTimeout` (elle join/interrupt kalktı), backfill sayfadaki yerleri 8'lik pencerelerle (`Gatherers.windowFixed`, JEP 485) paralel sorar, biri düşünce kardeşler iptal (test). Scoped Value `RequestScope.USER_ID` filtrede (MDC kalır; alt görevlere miras, test). Stable Value tembel JDBC enstrümantasyonu (JEP 502); ilkel pattern Redis betik sonucunda (JEP 507, `case int`). Valhalla'ya hazırlık: Error Prone `ReferenceEquality` ERROR (record `==` yakalandı), ArchUnit `VALUE_OBJECTS_HAVE_NO_IDENTITY`. Pinning: `VirtualThreadPinningIT` (JFR `jdk.VirtualThreadPinned`, 40 paralel tutma). JEP 513/511/512 uygulanmadı (aday yok). ADR-0003'ün önizleme yasağı kalktı |
| `step-06.9` | 0066 Çöp toplayıcı seçimi; 0064, 0065 güncellendi | Tarama: chart ve imajda GC bayrağı yok; Prometheus `jvm_gc_name` `Copy`/`MarkSweepCompact`: pod'lar 768Mi'de **Serial** ile koşuyordu (JVM "server-class" eşiği 2 işlemci ve 1792 MB; `-Xlog:gc -version` 768M `Using Serial`, 2g `Using G1`), 06.7/06.8 tabanı Serial. İlk tur dört toplayıcı hesaplayıcının 434 MB heap'iyle (kind, iki kopya, Gatling, kubelet, cgroup, Prometheus): G1 p99 3,32 s geçti; ZGC 1 033 KO (çalışma kümesi 762 MiB sınırda: heap shmem'de + anon 348), Shenandoah inventory OOMKilled (anon 672 MB). Karar ZGC (kullanıcı), karşılaştırma turları iptal; ikinci tur ZGC + `BPL_JVM_HEAD_ROOM=20` (heap 281 MB): p50/p95/p99 0,14/1,94/2,04 s, 502 yok, JFR 82 duraklama 13,6 ms toplam, en uzun 9,3 ms, stall 0, `memory.events` 0, boşta ws 586–626 MiB; 7 dk sonra shmem 240 → 236 (ZGC kapasiteyi büyük tutar). Helm `global.env.JAVA_TOOL_OPTIONS` ve `BPL_JVM_HEAD_ROOM`, compose aynı. Kır ve gör: `PrintNMTStatistics` `UnlockDiagnosticVMOptions`'sız JVM açılmadı (CrashLoopBackOff, eski kopyalar taşıdı); ölçüm aracının iki hatası (kubectl cp Windows yolu, eski ReplicaSet pod'u); Prometheus `jvm.gc.duration` ZGC döngülerini duraklama gibi sayar (4,96 s vs 9,3 ms) |

## Sonraki adımlar

AWS kurulumu planlı (2026-12-20): adımı ve ADR'si step-06'dan sonra eklenecek. O güne dek her altyapı ADR'si "AWS'de ne
değişir" notu taşır (ilk örnek ADR-0059); servis → Collector → exporter düzeni, Helm chart'ları ve Terraform modülleri
oraya taşınabilir tutulur.

| Adım | Konu | Kalite / test |
|---|---|---|
| step-06.7 | JVM ve Kubernetes kaynakları (#40): Helm values'ta ortam başına istek ve sınır (`global.resources`; bellek isteği = sınır, CPU sınırı yok), memory calculator kalır ve girdileri ölçümle (sanal thread'lere göre `BPL_JVM_THREAD_COUNT=50`, `BPL_JVM_CLASS_ADJUSTMENT=120%`, `-XX:ReservedCodeCacheSize=96M`; `MaxRAMPercentage` hesaplayıcıyla çelişir), `startupProbe` 60 × 5 s, PostgreSQL bağlantı bütçesi (`max_connections=200`); sonraki üç JVM adımının ölçüm tabanı | kind'da Gatling (açılış, çalışma kümesi, p99, GC), Grafana JVM panosunda committed/sınır ve thread paneli; kır ve gör: CPU sınırı 500m (kısılma, liveness), bellek sınırı daraltma (hesaplayıcı hatası, OOMKilled), rolling update'te bağlantı sınırı |
| step-06.8 | Modern Java, adıyla (#41): `--enable-preview` build-logic'ten her JVM'e; Structured Concurrency (JEP 505) ısınmanın süre sınırında ve backfill'in paralel sorgusunda (`Gatherers.windowFixed` JEP 485), Scoped Value (JEP 506) istek kullanıcısı için filtrede, Stable Value (JEP 502) tembel JDBC enstrümantasyonu, ilkel pattern (JEP 507) Redis betik sonucu; Valhalla'ya hazırlık: Error Prone `ReferenceEquality` ERROR ve ArchUnit kimlik kuralı (JEP 401 JDK 28'de önizleme); JEP 513/511/512 aday yok | önce/sonra testler (ısınma kesilmesi, backfill iptali, Scoped Value mirası), JFR'lı pinning IT, Gatling (Scoped Value bağlama maliyeti); kır ve gör: önizleme bayrağı yokken derleme, değer record'unda `==`, `import module` palantir'de, `[preview]` uyarıları `-Werror`'da |
| step-06.9 | GC seçimi ve ZGC (#51): G1 (varsayılan), Generational ZGC ve Generational Shenandoah aynı yük altında; ZGC'nin kullanımı: `-XX:+UseZGC` (kuşaklı ZGC JEP 439, JDK 23'te varsayılan mod JEP 474, kuşaksız mod JDK 24'te kaldırıldı JEP 490) Helm values'tan servis başına, `SoftMaxHeapSize` ve belleği geri verme (`ZUncommitDelay`), kapsayıcı sınırına göre heap payı (step-06.7'nin dağılımıyla); seçim servis başına mı, tek mi | kind'da Gatling G1 ve ZGC ile: duraklama süresi, p99, RSS, işlemci; JFR (GC duraklamaları, ZGC'nin allocation stall'ı), Grafana'da GC metrikleri; kır ve gör: küçük heap'te ZGC allocation stall, ZGC'de RSS'in heap'ten büyük görünmesi |
| step-06.10 | Açılış: Project Leyden AOT cache (#58; JEP 483, 514, 515): imaj alınırken buildpack'in eğitim koşusu (`BP_JVM_AOTCACHE_ENABLED`, `TRAINING_RUN_JAVA_TOOL_OPTIONS` çalışma zamanı bayraklarıyla ve `-XX:+UseZGC` ile), altyapısız `training` profili platformdan (Flyway, Hikari, Hibernate metadata, Quartz JDBC, ısınma kapalı; context yenilenince çıkış), Spring AOT yok, ADR-0051 ısınması kalır; açılışta cache durumu satırı; ZGC ile heap arşivi yok (ADR-0067) | birim testleri (eğitim ayarları, durum satırı); konteyner ölçümü gateway: G1 12–17 → 3,4–5,2 s, ZGC 8,9 → 5,2 s; kind ölçümü (açılış, ilk isteklerin p99, çalışma kümesi; cache'li / cache'siz) step-06.11 karşılaştırmasında; kır ve gör: `-XX:-UseCompactObjectHeaders` ile cache reddi, G1 cache'i ZGC'de, `-XX:AOTMode=on` |
| step-06.11 | Alternatifler: GraalVM native image ve CRaC değerlendirmesi (Spring Boot 4.2 desteği, kısıtlar: yansıma, ısınmasız JIT, kontrol noktasında sırlar), seçilmezse gerekçesiyle | bir servis native ve CRaC ile denenir: açılış, RSS, p99, build süresi; step-06.10'un AOT cache'iyle karşılaştırma |
| step-06.12 | Kesintisiz dağıtım (#59): graceful shutdown platform-starter'dan açıkça (`server.shutdown=graceful`, faz 30 s; `GracefulShutdownIT`), kapanış zaman çizelgesi (silme → Endpoints → preStop 5 s → SIGTERM → faz → SIGKILL) ve `terminationGracePeriodSeconds` formülü; sürüm geçişi canary: Gateway API HTTPRoute ağırlıkları, `reservation.io/track` izi, `canary.*` değerleriyle ikinci Deployment, Terraform `-var canary`; PDB kalır (ADR-0068) | `SteadyTrafficSimulation` + curl altında `rollout-measure.sh`: rolling, canary 90/10 → 50/50 → 100/0 → kapat; evre başına KO ve süre; CI `disruption.sh` canary evresi; kır ve gör: preStop 0, `server.shutdown=immediate`, kısa grace period (exit 137), seçici değişikliği (field is immutable) |
| step-07 | Dayanıklılık (#9): servisler arası her çağrı ulaşılamama ve 503'te Spring Framework 7 `RetryTemplate` ile yeniden denenir (2 yeniden deneme, bütçe ≈ 9,3 s), karşı servis başına Resilience4j çekirdek devre kesici; açıkken `PLT-API-0004` 503 + `Retry-After`; ikisi platformun HTTP Interface adaptöründe (`ResilientExchangeAdapter`), `reservation.client.*`; kural: servisler arası uç noktalar idempotent (ADR-0069) | `ResilientExchangeAdapterTest` (ağsız), `ServiceClientResilienceIT` (WireMock: 503, kopan bağlantı, gecikme, bozuk gövde; devre açık/yarı açık/kapalı), `ProblemDetailIT` (503, `Retry-After`), beş `ServiceCallIT` (üç deneme, bütçe), `BookingPaymentIT` (zaman aşımına uğrayan ödeme platformca yeniden denenir, para bir kez) |
| step-07.1 | Redis devre kesicisi (#61): platformun `StringRedisTemplate`'i (`ResilientStringRedisTemplate`, çekirdek `execute` override) Redis'e giden her komutu Resilience4j devresinden geçirir; düşüş ulaşılamama ve komut süresi, Redis'in hata yanıtı başarı; açıkken `RedisCircuitOpenException` (`RedisConnectionFailureException` alt tipi): adapter'ların yedek yolu değişmeden 1 s beklemez. Devre çekirdeği `platform.resilience`'a taşındı (HTTP ve Redis aynı kayıt, log, sayaçlar; `CircuitBreakerSettings`); `reservation.redis.circuit-breaker.*` (ADR-0070) | `ResilientStringRedisTemplateTest` (ağsız), `SlotHoldCircuitBreakerIT` (`SilentRedis`: bağlantıyı kabul eden, yanıt vermeyen Redis; 500 ms × 3 → devre açık → < 100 ms, tutma tabloda), `SlotHoldFallbackIT`/`QuantityHoldFallbackIT` devreli şablonla; kind: Redis kapalıyken tutma süresi önce/sonra, Gatling "Redis kapalı" koşusu |
| step-08.1 | Jackson 3 (#20): platformun JSON politikası `ReservationJson` (`JsonMapperBuilderCustomizer`, Boot'un `spring.jackson.*`'ından sonra): tür katı (ondalık tamsayıya, dize sayıya, sayı dizeye, sıra numarası enum'a girmez; yinelenen anahtar 400), alan esnek (bilinmeyen alan yok sayılır), `null` yazılır, `Instant` ISO-8601, `BigDecimal` düz; booking'in rezervasyon isteği ve yanıtı sealed arayüz + `@JsonTypeInfo(kind)`, OpenAPI `oneOf` + `discriminator` (bilinçli kırıcı değişiklik); eşleme elle; ArchUnit `WEB_MODELS_DO_NOT_CARRY_DOMAIN_TYPES` (enum'lar hariç) (ADR-0071) | `ReservationJsonTest` (her kural bir test), `ProblemDetailIT` (2.5 → 400), `BookingApiIT` (türün alanı eksik `PLT-VAL-0001`, `kind` yok `PLT-VAL-0002`, başka türün alanı yok sayılır), `OpenApiContractIT`, oasdiff; kind'da önce/sonra sondalar; kır ve gör: ayar kaldırılınca test, domain tipi DTO'da ArchUnit, `@JsonTypeInfo` yokken 500 |
| step-08.2 | Kafka ve notification-service, retry, DLT; şablonlar ayırma türüne göre (slot, adet, aralık); olaylar JSON (step-08.1); ilk göç ADR-0057'nin daraltması: booking ve payment'ta `provider_id` `NOT NULL` (doldurma bitmemişse göç düşer), booking'in doldurma işi ve payment'ın `POST /payments/provider-assignments` uç noktası kalkar; ilk olay şeması `providerId`'yi zorunlu taşır | Contract testing (Kafka mesajları) |
| step-08.3 | Apache Avro ve şema kayıt servisi: şema evrimi, uyumluluk kuralı, CI'da uyumluluk denetimi | Kırıcı şema değişikliği build'i düşürür; eski/yeni tüketici uyumu |
| step-08.4 | Bağlantı ve istemci ince ayarı (#44): HikariCP (havuz boyutu ölçümle, `max_connections` bütçesi kopya × havuz + sahip bağlantıları + rollout payı, zaman aşımları ADR-0049 sırasıyla, PgBouncer değerlendirmesi), Redis/Lettuce (zaman aşımı, yeniden bağlanma, keepalive), Kafka üretici ve tüketici; hepsi platformdan, ortam başına Helm values | Önce/sonra Gatling ve havuz/istemci metrikleri; kır ve gör: havuz tükenmesi, yavaş Redis, düşen broker |
| step-09 | Saga: Choreography | Saga senaryo ve telafi testleri |
| step-10 | Transactional Outbox | Tutarlılık testleri |
| step-11 | Saga: Orchestration | Saga senaryo testleri, step-09 ile karşılaştırma |
| step-12 | api-gateway: routing, rate limit, circuit breaker; `X-Forwarded-*` ve `trusted-proxies` (step-01.14'teki `Location` sorunu) | Rate limit testleri |
| step-13 | Uçtan uca testler | E2E, tam sistem Gatling (her ayırma türü için bir senaryo), CI'da smoke ve E2E aşamaları |

## step-14: Backoffice ve raporlama

Backoffice ekranları ve raporlar işlem veritabanlarından değil, alan olaylarıyla senkron tutulan sütun yönelimli bir
okuma modelinden (CQRS) gelir: ClickHouse, sahibi yeni `reporting-service`; olaylar outbox'tan (step-10) Kafka ve
Avro ile (step-08.2, 08.3). Araştırma ve alternatifler:
[Backoffice ve rapor için analitik veritabanı](research/backoffice-ve-rapor-analitik-veritabani.md).

| Adım | Konu | Kalite / test |
|---|---|---|
| step-14.1 | Okuma modeli tasarımı (yalnızca ADR): CQRS, rapor kataloğu, tazelik hedefi, kişisel veri kuralı | ADR |
| step-14.2 | ClickHouse (compose): yalnızca yazan `reporting_ingest`, salt okur `reporting_ro` ve `grafana_ro` | Yalıtım IT'si |
| step-14.3 | ClickHouse şema göçleri | Göç IT'si, değişmezlik |
| step-14.4 | `reporting-service`: zorunlu `ReportScope` (PROVIDER yalnızca kendi verisi), sınırlar, `asOf` | Erişim IT'leri, ArchUnit |
| step-14.5 | Senkron: olay tüketicisi, `ReplacingMergeTree(_version, _is_deleted)`, yalnızca ekleme fact tabloları | Boru hattı IT'si: PostgreSQL ile eşleşme |
| step-14.6 | Önceden hesaplama: artımlı ve refreshable materialized view'lar | MV = ham sorgu, çift sayım testi |
| step-14.7 | ClickHouse satır politikası (ikinci savunma hattı) | Uygulama süzgeci kapalıyken kapsam testi |
| step-14.8 | Rapor önbelleği (Redis ACL kullanıcısı) ve sorgu sınırları | Önbellek kapsam testi, Gatling (yeniyken) |
| step-14.9 | Tazelik ölçümü ve günlük mutabakat (Quartz) | Gecikme alarmı, uyuşmazlık metriği |
| step-14.10 | Denetim kaydı: müşteri dışı kullanıcıların değiştirici işlemleri, iş işlemiyle aynı transaction'da, yalnızca ekleme | Geri alınan işlem kayıt bırakmaz, reddedilen deneme `failure` |
| step-14.11 | Backoffice arayüzü: `backoffice-service` (Vaadin, BFF, token relay) | Rol bazlı görünürlük |
| step-14.12 | ADMIN panoları Grafana'da | Pano smoke testi |
| step-14.13 | ClickHouse ve raporlama Kubernetes'te (operatör, chart, Terraform) | `helm lint`, kubeconform, Trivy, kind |
| step-14.14 | Uçtan uca tazelik ve rapor yük testi | E2E, Gatling eşiği |

## step-15: Üyelik

Kullanıcı kendisi kayıt olur ve üyelik alır; üyelik fiyatı, erişim penceresini ve kotayı etkiler, üç ayırma türünde
aynı şekilde (#47). Alt adımlar ilk ADR'de kesinleşir.

| Adım | Konu | Kalite / test |
|---|---|---|
| step-15 | Üyelik sistemi (#47): üyeliğin sahibi (platform, sağlayıcı ya da ikisi), kayıt (Keycloak self-registration ya da kayıt API'si), `membership-service` ya da var olan servis, booking'in üyeliği öğrenmesi (token claim, servis çağrısı, olayla yerel kopya), plan kataloğu, ücret ve yenileme (payment, Quartz), olaylar (outbox), KVKK/GDPR | Keycloak kayıt IT'si, durum makinesi ve yenileme IT'leri, üç ayırma türünde fiyat ve kota; kır ve gör: süresi dolmuş üyeliğe indirim, dolan kota |

## Güvenlik tasarımı

Kararlar 2026-12-14'te alındı; ayrıntılar ve alternatifler ADR-0012, ADR-0013 ve ADR-0014'te yazılacak.

* **Kimlik sağlayıcı:** Keycloak (OIDC). Kullanıcı yönetimi, giriş ekranı ve token üretimi servislerin işi değildir.
  Yerelde Docker Compose ile çalışır; realm tanımı repoda dosya olarak durur ve açılışta içe aktarılır.
* **Roller:** `CUSTOMER` (rezervasyon yapar), `PROVIDER` (sağlayıcı: kaynak ve etkinlik tanımlar, yönetir), `ADMIN`
  (her şey). `PROVIDER`'ın eski adı `ORGANIZER`'dı (step-04.7, ADR-0035).
* **Doğrulama iki yerde:** Gateway token'ı doğrular ve servislere iletir (token relay). Her servis de token'ı
  kendisi doğrular (`oauth2-resource-server`). Gateway atlanırsa servis yine korunur (zero trust).
* **Yetki: rol ve sahiplik.** Rol, uç noktaya kimin gelebileceğini belirler (`@PreAuthorize`). Sahiplik, kaynağın
  kime ait olduğunu belirler: bir sağlayıcı yalnızca kendi etkinliğini yayınlayabilir veya iptal edebilir. Bu bir
  iş kuralıdır ve domain'de denetlenir (`Event.providerId`).
* step-01.12'deki REST API step-01.14'ten beri geçerli bir JWT ister (kimlik), step-01.15'ten beri rol ve sahiplik denetler.
* Ret yanıtları: rol yetmezse 403, görünmeyen kaynak (başkasının taslağı) 404, görünen ama başkasına ait kaynak 403 (ADR-0014).
* Her uç nokta metodu `@PreAuthorize` taşır; eksikse ArchUnit build'i kırar.
* API belgesi (Swagger UI) Keycloak'a public istemci `reservation-web` ve PKCE ile girer. Belge üretimde
  `SPRINGDOC_API_DOCS_ENABLED=false` ile kapatılır (ADR-0015).
* **Bilinen sorunlar:**
  * `@Valid` doğrulaması `@PreAuthorize`'dan önce çalışır. Yetkisiz kullanıcı geçersiz gövdeyle 403 yerine 400 alır
    ve doğrulama kurallarını öğrenir (step-01.16'da görüldü; kurallar zaten belgede açık).
  * ~~Belgeyi üretimde kapatmak dağıtımın işi~~: step-05.7'den beri profilsiz ve `prod`'da kapalı (ADR-0045).
  * palantir-java-format, build-logic değişikliğinden sonra arada bir `NoClassDefFoundError` ile çöküyor. Kök neden
    bilinmiyor (ADR-0015, Ek bilgiler). Görülürse `./gradlew --no-daemon` ile tekrar çalıştırın.
* Güvenlik kuralları `platform-starter`'da bir kez yazılır ve beş servise auto-configuration ile gelir (ADR-0013).

## Hata yönetimi tasarımı

Kararlar 2026-12-14'te alındı. HTTP eşlemesi, yeri ve traceId step-01.17'de kesinleşti; ayrıntılar ve alternatifler
ADR-0016'da.

* **Hata başına exception sınıfı yazılmaz.** `EventNotFoundException` gibi sınıflar yoktur. Sadece dört **tip** sınıfı vardır:
  `sealed` bir `ReservationException`, yalnızca `BusinessException`, `ValidationException`, `ApiCallException` ve
  `SystemException` alt tiplerine izin verir (`permits`). Handler bunları `default`'suz bir `switch` ile eksiksiz işler.
* **Tip, fırlatılan exception'dan gelir; katalog tip tutmaz.** Geliştirici dört sınıftan birini fırlatır, katalog sadece
  kodun mesajlarını sağlar:

  ```java
  throw new BusinessException(Reason.NOT_FOUND, "INV-BUS-0001", eventId);
  throw new ValidationException("INV-VAL-0004", startsAt);
  ```

* **HTTP durumu tipten ve iş kuralında sebepten gelir** (ADR-0016). Durumu domain değil, platform-starter'daki handler seçer:

  | Tip | HTTP |
  |---|---|
  | `ValidationException` | 400 |
  | `BusinessException(RULE_VIOLATION)` | 422 |
  | `BusinessException(NOT_FOUND)` | 404 |
  | `BusinessException(ACCESS_DENIED)` | 403 |
  | `BusinessException(CONFLICT)` | 409 |
  | `ApiCallException` | 502; devre açıkken (`isUnavailable()`, ADR-0069) 503 + `Retry-After` |
  | `SystemException` | 500 |

* **Yanıt:** RFC 9457 `application/problem+json`. `title` HTTP durumunun Türkçe ifadesi, `detail` kodun mesajı, ek alanlar
  `errorCode`, `traceId` ve Bean Validation'da `errors`. `type` (`about:blank`) ve `instance` yazılmaz.
* **Katalog yalnızca kod ve mesajları tutar**, kodda tanım yoktur:

  ```
  code         | locale | message
  INV-BUS-0001 | tr     | Etkinlik bulunamadı: {0}
  INV-BUS-0001 | en     | Event not found: {0}
  ```

  Kod biçimi `SERVİS-TİP-NUMARA`'dır. Koddaki tip parçası (`BUS`, `VAL`, `API`, `SYS`) destek ekibinin kodu okuyarak
  tipi anlaması içindir ve fırlatılan sınıfla tutarlı olmalıdır. Beşinci tip `SEC` (401/403) yalnızca platform'undur.
  Önekler: `PLT` (platform), `INV`, `GTW`, `BKG`, `PAY`, `NTF`.
  Katalogda bulunmayan bir kod, mesaj yerine kodun kendisiyle döner ve uyarı olarak loglanır.
* **Katalog zinciri:** `cache → DB → classpath dosyası`. Her katman kendi adımında eklenir:

  | Katman | Adım |
  |---|---|
  | Classpath dosyası, yalnızca TR | step-01.17 |
  | Dil seçimi ve EN: `errors/messages_tr.properties`, `_en`, `errors/platform-messages_tr.properties`, `_en` | step-01.18 |
  | DB: `error_message` tablosu, yalnızca değişiklikler; ADMIN API ile deploy etmeden değiştirme | step-02.5 |
  | L1 Caffeine (servis belleği): tablonun tamamı, arka planda yenileme (30 saniye) | step-02.6 |
  | L2 Redis (servis kopyaları arası, 5 dakika) ve pub/sub ile L1 temizleme; L1 yenilemesi 5 dakikaya | step-04.2 |

* **Build sırasında doğrulama** (`ErrorCatalogTest`, her projede): kaynak koddaki her kod katalogda var mı, koddaki tip
  parçası fırlatılan sınıfla uyumlu mu (`new BusinessException(..., "INV-VAL-...")` hatadır), her mesaj kullanılıyor mu,
  mesajlar geçerli `MessageFormat` mı; TR ve EN aynı anahtarlara ve parametrelere sahip mi, dilsiz dosya var mı (step-01.18).
* Başka exception atılmasını ve serviste `@ControllerAdvice` yazılmasını ArchUnit yasaklar.
* Model platform-starter'dadır ve beş projeye birden gelir (step-01.17).
* **Bilinen sorunlar:**
  * ArchUnit yalnızca `new ...Exception(...)`'ı görür. JDK'nın kendi attığı exception'lar (ör. argümansız
    `Optional.orElseThrow()`'un `NoSuchElementException`'ı) yakalanmaz ve `PLT-SYS-0001` (500) olur.
  * Kod bir sabitten geliyorsa (`PlatformErrorCodes`) katalog testi tipini denetleyemez.

## i18n tasarımı

Kararlar 2026-12-14'te alındı, step-01.18'de uygulandı; ayrıntılar ve alternatifler ADR-0017'de.

* **Fırlatma:** Hata başına ek tanım yoktur. Exception kodu ve parametreleri taşır:
  `throw new BusinessException(Reason.CONFLICT, "INV-BUS-0005", eventName, 3);`
* **Parametre biçimi:** Java `MessageFormat`, sıralı parametreler (`{0}`, `{1}`). Spring'in varsayılanıdır, ek kütüphane gerekmez.
  Sayı ve tarih parametreleri locale'e göre biçimlenir (`{1,number}`, `{2,date,long}`).

  ```properties
  # messages_tr.properties
  INV-BUS-0005={0} için sadece {1} slot kaldı
  # messages_en.properties
  INV-BUS-0005=Only {1} slot(s) left for {0}
  ```

* **Çevrilen alanlar:** ProblemDetail'de `title` (HTTP durumunun ifadesi, ör. "Çakışma"; ADR-0016) ve `detail` (kodun mesajı).
  `errorCode` ve `traceId` hiçbir zaman çevrilmez. Yanıt `Content-Language` başlığı taşır. Validation hatalarında
  alan başına çevrilmiş bir `errors` listesi döner.
* **Locale belirleme:** Öncelik sırası:
  1. Kullanıcının profilde seçtiği dil (Keycloak'taki `locale` özniteliği, JWT'de `locale` claim'i olarak gelir; istek dışı mesajlar, ör. notification-service e-postaları için de gerekli)
  2. `Accept-Language` başlığı, `q` değerlerine göre desteklenen dillerle en iyi eşleşme (`en-GB` → `en`)
  3. Varsayılan `tr`. Bu değer yapılandırmadan gelir, JVM'in `Locale.getDefault()` değerinden değil.

  Desteklenen diller açıkça listelenir: `tr`, `en`. Gateway `Accept-Language` başlığını servislere aynen iletir.
* **Loglar çevrilmez:** Log satırı kullanıcının dilinden bağımsız olarak hep aynıdır: kod ve İngilizce açıklama.
* **Kalite kuralları:**
  * Bir test, `messages_tr` ve `messages_en` dosyalarında aynı anahtarların ve aynı parametre numaralarının bulunduğunu denetler.
    Eksik çeviri build'i kırar.
  * Türkçe locale tuzağı: Türkçe locale'de `"title".toUpperCase()` `"TİTLE"` (noktalı İ) döner. Locale'siz
    `toUpperCase()`, `toLowerCase()` ve `String.format(...)` çağrıları derlemede Error Prone (`StringCaseLocaleUsage`,
    `DefaultLocale`), method reference'ları (`String::toLowerCase`) ArchUnit yasaklar; `Locale.ROOT` zorunludur (ADR-0017).
    İlk plan Checkstyle'dı; tipi bilmediği için Error Prone seçildi.
  * Bean Validation mesajları (`@NotNull`, `@Size`) ayrı bir `ValidationMessages.properties` dosyasından değil, aynı katalogdan
    ve aynı kod biçiminden okunur: her standart kısıtın bir platform kodu var (`@NotBlank` → `PLT-VAL-0103`), servis
    gerekirse kendi kodunu verir (`message = "{INV-VAL-0005}"`). `errors` elemanı `field`, `code`, `message` taşır.
  * Eksik anahtarda güvenli düşüş: istenen dil → `tr` → kodun kendisi, uyarı logu ile. Kullanıcı asla boş mesaj veya stack trace görmez.
