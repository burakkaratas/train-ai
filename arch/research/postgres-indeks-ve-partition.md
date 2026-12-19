# PostgreSQL indeksleri ve partition: envanter ve araç araştırması (step-05.11)

Tarih: 2026-12-19. Kapsam: #42. Sürüm yılı kaynakta yalnızca gün ve ay olarak görünüyorsa bağlamdan çıkarıldı;
doğrulanamayanlar **doğrulanmadı** diye işaretli.

## 1. Envanter: sorgular ve indeksler

### Zamanla büyüyen tablolar

| Tablo | Büyüme | Zaman sütunu | Eski satırı ne siler |
|---|---|---|---|
| `booking` | rezervasyon başına bir satır | `created_at`, `expires_at` | hiçbir şey |
| `payment` | rezervasyon başına bir ya da daha fazla | `created_at`, `updated_at` | hiçbir şey |
| `sale` (inventory) | satış başına bir satır | `sold_at` | hiçbir şey |
| `event_slot` | yayınlanan etkinlik başına 20 bine kadar | `held_until` (geçici) | hiçbir şey, iptal edilen etkinlikte de |
| `resource_occupancy` | etkinlik satırları, aralık tutmaları | `period`, `expires_at` | `ExpiredHoldPurgeJob` yalnızca süresi geçen tutmaları; etkinlik ve satılmış satırlar birikir |
| `idempotent_request` | anahtarlı istek başına | `created_at` | `IdempotentRequestPurgeJob`, saatte bir, 24 saatten eskiler |

### Partition anahtarı ve tekil kısıtlar

PostgreSQL'de bölümlü tablonun PK, UNIQUE ve EXCLUDE kısıtları partition anahtarının bütün sütunlarını içermeli;
EXCLUDE onları `=` ile karşılaştırmalı. Zaman sütunuyla bölmenin bozacağı kurallar:

| Tablo | Kural | Bugün nasıl sağlanıyor |
|---|---|---|
| `booking` | tutma başına tek rezervasyon | `unique (hold_id)`, `on conflict (hold_id) do nothing` |
| `payment` | rezervasyon başına tek etkin ödeme | `unique (booking_id) where status in ('PENDING','CAPTURED')`, `on conflict` |
| `sale` | tutma bir kez satılır | PK `(hold_id)`; `event_slot.sale_id` ona yabancı anahtar |
| `idempotent_request` | anahtar tekil | PK `(scope, idempotency_key)`, `on conflict do nothing` |
| `resource_occupancy` | aralıklar çakışmaz | `exclude using gist (resource_id with =, period with &&)` |

UUIDv7 PK'ler (`booking`, `payment`) zamanı kendi taşır: partition anahtarı `id` olursa PK `(id)` tek başına
geçerli kalır. İkinci tekil kural (`hold_id`, etkin ödeme) yine sorun.

### İndeks bulguları

* **booking listesi** (`JdbcBookingRepository.listByCustomer`): `(cast(:after as uuid) is null or id > :after)` biçimi.
  Ölçüldü (`postgres:18.7`, 500 bin satır, 2000 müşteri, `EXPLAIN (GENERIC_PLAN)`):

  ```text
  bugünkü sorgu    Index Cond: (customer_id = $1)
                   Filter: (($2 IS NULL) OR (id > $2))
  imleçli sorgu    Index Cond: ((customer_id = $1) AND (id > $2))
  ```

  pgjdbc beş çalıştırmadan sonra sunucu tarafı hazırlanmış sorguya geçer; sunucu generic planı seçerse her sayfa
  müşterinin ilk satırından okunur, önceki sayfalar atılır. inventory aynı sorunu iki ayrı sorgu ve
  `EventQueryPlanIT` ile çözmüştü (ADR-0025).
* **`pool_hold` temizliği** (`delete ... where held_until <= ?`): `held_until`, `pool_hold_pool`'un üçüncü sütunu;
  aralık taraması yok (tablo küçük: yalnızca Redis kapalıyken yazılır).
* **`event_slot.findBySection`**: `order by row_position, number`, indeks `(event_id, section, row_label, number)`;
  her çağrı bir bölümün slotlarını sıralar.
* **`resource_occupancy.within`**: `order by lower(period)`; GiST sıra vermez, sonuç küçük.
* **İndekssiz yabancı anahtarlar**: `event.resource_id`, `sale.event_id`, `sale.resource_id`. Yalnızca üst satır silinince
  ya da anahtarı değişince maliyet; ana kodda silinmiyorlar.
* **Kullanılmayan**: `event_provider_id_idx` (görünürlük filtresi `event_pkey`'den okunuyor, `EventQueryPlanIT`);
  `event_slot.version` sütunu.
* **Yinelenen indeks**: yok. `payment_booking (booking_id, created_at)` ile `payment_active_booking_key (booking_id)`
  örtüşür, ama ikincisi kısmi tekil ve `on conflict` hedefi.

## 2. PostgreSQL 18 ve 19

* PG18.0 2025-09-25: <https://www.postgresql.org/docs/release/18.0/>. PG19 2026-11-19'da çıktı (`REPACK
  (CONCURRENTLY)`, `pg_plan_advice`): <https://www.postgresql.org/docs/19/release-19.html>
* PK ve UNIQUE partition anahtarını içermeli; anahtarda ifade olamaz:
  <https://www.postgresql.org/docs/18/ddl-partitioning.html>
* EXCLUDE bölümlü tabloda PG17'den beri, anahtar sütunları `=` ile:
  <https://www.postgresql.org/docs/17/release-17.html>. PG18: `WITHOUT OVERLAPS` (PK/UNIQUE), `PERIOD` (FK).
* Bölümlü tabloya yabancı anahtar PG12'den beri: <https://www.postgresql.org/docs/release/12.0/>
* `DETACH PARTITION ... CONCURRENTLY` (PG14): transaction içinde çalışmaz, **default partition varken kullanılamaz**;
  yarıda kalırsa `FINALIZE`: <https://www.postgresql.org/docs/18/sql-altertable.html>
* Default partition: yeni partition eklenince `ACCESS EXCLUSIVE` kilit altında taranır; default yoksa sınır dışı
  `INSERT` hata verir: <https://www.postgresql.org/docs/18/sql-createtable.html>
* Pruning plan aşamasında ve çalışırken; çalışırken budananlar yine kilitlenir.
* Bölümlü üst tabloda `CREATE INDEX CONCURRENTLY` yok: `CREATE INDEX ... ON ONLY`, her partition'da `CONCURRENTLY`,
  sonra `ALTER INDEX ... ATTACH PARTITION`.
* PG18: çok sütunlu B-tree'de skip scan, `uuidv7()`, `EXPLAIN ANALYZE`'da varsayılan `BUFFERS`, asenkron I/O.
* `MERGE`/`SPLIT PARTITION`: PG19 için yeniden commit edilip yine geri alındı; 18'de de 19'da da yok:
  <https://www.depesz.com/?p=4407>

## 3. UUIDv7 ile partition

* Sınır değişkensiz bir ifade olabilir, tablo yaratılırken bir kez hesaplanır: `FOR VALUES FROM (f('2026-12-01'))`.
* Yerleşik: `uuid_extract_timestamp(uuid)`, `uuidv7([shift])`. Bir zaman için "en küçük UUID" veren yerleşik fonksiyon
  yok: <https://www.postgresql.org/docs/18/functions-uuid.html>. Topluluk örneği `uuidv7_floor(ts)`:
  <https://www.postgresql.org/message-id/CAE_7N37Amq_G6bZDpv9tbxcZJNGVhSv8mt2MJgdZTqGO5Pdbnw%40mail.gmail.com>
* Bedel: `created_at` koşulu budanmaz; sorguya id aralığı eklenmeli:
  <https://postgres.ai/docs/postgres-howtos/schema-design/data-types/uuid-v7-and-partitioning-timescaledb>

## 4. Otomatik partition araçları

| Araç | Ne otomatik | Sınır dışı INSERT | Var olan tabloyu çevirir | Kurulum | Bu proje için |
|---|---|---|---|---|---|
| PostgreSQL'in kendi partition'ı + Quartz işi | iş ileri partition'ları açar, eskileri ayırır | hata (default yok) | elle `ATTACH` | yok | resmî imaj, kind, her yönetilen serviste çalışır |
| pg_partman 5.5.1 | premake, retention, default'tan taşıma; BGW, pg_cron ya da uygulama tetikler | default partition'a | var (`partition_data_proc`) | kendi imaj (`postgresql-18-partman`), BGW için preload | olgun; UUIDv7 için en az 5.5.1 |
| Qonto postgresql-partition-manager | CLI, Kubernetes CronJob; açar, temizler, denetler; UUIDv7 destekli | hata ya da default | yok | ayrı program | Kubernetes için hafif; sürüm tarihi doğrulanmadı |
| TimescaleDB 2.32.3 | chunk INSERT anında açılır; retention politikası yalnızca TSL lisanslı sürümde | otomatik chunk | var | preload, ayrı imaj; PG19 yok | işlem tabloları için ağır; hypertable'lar arası FK yok |
| Citus 14.1 | `create_time_partitions`, `drop_old_time_partitions` + pg_cron | hata ya da default | kısmen | preload; AGPL-3.0 | gereksiz |
| pgslice 0.7.2 | cron'dan `add_partitions` | hata | var, çalışırken | Ruby CLI | yalnızca zaman sütunu; UUID PK ile davranışı doğrulanmadı |
| pg_pathman | INSERT anında partition açardı | otomatik | var | PG ≤15, geliştirilmiyor | kullanılamaz |
| pg_cron 1.6.8, pg_timetable 7.1.0 | yalnızca zamanlama | — | — | preload / ayrı program | Quartz zaten var |

Kaynaklar:
* pg_partman: <https://github.com/pgpartman/pg_partman/releases>, <https://www.pgxn.org/dist/pg_partman/CHANGELOG.html>
  (5.5.1: UUIDv7 kodlayıcıları IMMUTABLE, öncesinde pruning olmuyordu; 5.5.0: BGW rolü `partman_maintainer`),
  belge: <https://github.com/pgpartman/pg_partman/blob/development/doc/pg_partman.md>
* pg_partman yönetilen servislerde: RDS (5.5.0): <https://docs.aws.amazon.com/AmazonRDS/latest/PostgreSQLReleaseNotes/postgresql-extensions.md>;
  Cloud SQL (BGW yok): <https://docs.cloud.google.com/sql/docs/postgres/extensions>; Azure:
  <https://learn.microsoft.com/en-us/azure/postgresql/flexible-server/how-to-use-pg-partman>; CloudNativePG:
  <https://cloudnative-pg.io/docs/1.30/imagevolume_extensions>
* Resmî imajda pg_partman yok, PGDG deposu tanımlı:
  <https://github.com/docker-library/postgres/blob/master/18/trixie/Dockerfile>
* Qonto: <https://github.com/qonto/postgresql-partition-manager>
* TimescaleDB: <https://github.com/timescale/timescaledb/releases>, sürümler:
  <https://www.tigerdata.com/docs/about/latest/timescaledb-editions>, tekil indeksler:
  <https://www.tigerdata.com/docs/use-timescale/latest/hypertables/hypertables-and-unique-indexes>
* Citus: <https://docs.citusdata.com/en/stable/use_cases/timeseries.html>
* pgslice: <https://github.com/ankane/pgslice>; pg_pathman: <https://github.com/postgrespro/pg_pathman>
* pg_cron: <https://github.com/citusdata/pg_cron>; pg_timetable: <https://github.com/cybertec-postgresql/pg_timetable>
* INSERT anında partition açmak PostgreSQL'in kendisinde yok; tetikleyiciyle denemeler "object in use" hatası verir:
  <https://cybertec-postgresql.com/en/?p=37724>
* Partition yöneten olgun bir Java/Spring kütüphanesi bulunamadı (doğrulanmadı: yokluk).

## 5. Şema denetimi

* **pg-index-health** 0.60.0 (2026-12-13), Apache-2.0, 54 denetim: geçersiz, yinelenen, kesişen, kullanılmayan
  indeks; indekssiz yabancı anahtar; PK'siz tablo; bloat; partition'ı olmayan bölümlü tablo; nullable sütunlu tekil
  indeks. 0.50.0'dan beri test starter'ı Spring Boot 4.0 için; Spring Boot 4.2 uyumu doğrulanmadı.
  <https://github.com/mfvanek/pg-index-health/releases>,
  <https://raw.githubusercontent.com/mfvanek/pg-index-health/master/doc/available_checks.md>
* Squawk 2.55.0 (göç linter'ı, yalnızca Linux ve macOS): <https://github.com/sbdchd/squawk>. pgTAP 1.3.4,
  schemacrawler-lint 18.0.4.

## 6. Flyway ve `CREATE INDEX CONCURRENTLY`

* Flyway 13.15.0 (2026-12-16): <https://github.com/flyway/flyway/releases>; Spring Boot 4.2'nin yönettiği sürüm
  doğrulanmadı.
* Flyway transaction dışında çalışması gereken cümleyi kendi tanır; PostgreSQL ayrıştırıcısı yalnızca
  `(CREATE|DROP)( UNIQUE)? INDEX CONCURRENTLY`, `VACUUM`, `REINDEX SCHEMA|DATABASE|SYSTEM` gibi cümleleri tanır.
  `DETACH PARTITION ... CONCURRENTLY` ve `REINDEX INDEX CONCURRENTLY` tanınmaz:
  <https://raw.githubusercontent.com/flyway/flyway/main/flyway-database/flyway-database-postgresql/src/main/java/org/flywaydb/database/postgresql/PostgreSQLParser.java>
* Tek göç için `V5__x.sql.conf` içinde `executeInTransaction=false`:
  <https://documentation.red-gate.com/fd/reference/script-configuration>. Aynı göçte karışık cümle için `mixed=true`.
* `postgresql.transactional.lock` varsayılan `true`; `CONCURRENTLY` ile takılma ve kilitlenme raporları var, `false`
  yapılınca oturum düzeyi kilide geçer:
  <https://documentation.red-gate.com/fd/reference/configuration/flyway-namespace/flyway-postgresql-namespace/flyway-postgresql-transactional-lock-setting>,
  <https://github.com/flyway/flyway/issues/3682>. Spring Boot: `spring.flyway.postgresql.transactional-lock`.

## 7. Gözlem

* `pg_stat_statements` ve `auto_explain`: `shared_preload_libraries`, resmî imajda `-c` ile; `pg_stat_statements` için
  ayrıca `CREATE EXTENSION`: <https://www.postgresql.org/docs/18/pgstatstatements.html>,
  <https://www.postgresql.org/docs/18/auto-explain.html>. `auto_explain.log_analyze` her sorguya maliyet ekler,
  `log_timing=off` hafifletir.
* Kullanılmayan indeks: `pg_stat_user_indexes.idx_scan = 0` ve `last_idx_scan` (PG16+).
* Testcontainers 2.0.5: `withCommand(...)` varsayılan `postgres -c fsync=off`'un yerine geçer, `fsync=off` elle
  eklenmeli: <https://java.testcontainers.org/modules/databases/postgres>

## 8. BRIN mi B-tree mi

BRIN değerler fiziksel sırayla uyumluysa işe yarar (`pages_per_range` 128, `autosummarize` kapalı); `minmax_multi`
aykırı değerlere dayanıklı; UUID için `uuid_minmax_ops` var: <https://www.postgresql.org/docs/18/brin.html>. Küçük
sonuçta B-tree önde, büyük aralıkta BRIN; güncellenen tabloda BRIN bozulur:
<https://crunchydata.com/blog/postgres-indexing-when-does-brin-win>. 2025–2026 tarihli bağımsız `minmax_multi` ölçümü
bulunamadı.
