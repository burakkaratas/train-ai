# step-05.11: Veritabanı indeksleri ve partition'lar

Karar: [ADR-0052](../adr/0052-postgres-indeksler-ve-partition.md) · Araştırma:
[postgres-indeks-ve-partition.md](../research/postgres-indeks-ve-partition.md) · Plan testleri:
[ADR-0025](../adr/0025-sorgular-plan-ve-sorgu-sayisi.md) · Roller: [ADR-0023](../adr/0023-sema-gocleri-flyway.md) ·
Quartz: [ADR-0044](../adr/0044-zamanlanmis-isler-quartz-cluster.md) · Issue: #42

## Bu adımda ne yaptık?

* `booking` tablosu aylık partition'lara bölündü.
* Gelecek ayların partition'larını artık platform açıyor.
* inventory'nin eksik ve yanlış indeksleri düzeltildi.
* Her servis şemasını pg-index-health ile denetliyor.
* İndeks göçlerinin tabloyu kilitlememesi bir mimari kuralla korunuyor.

```text
booking-service/.../db/migration/V4__booking_partitions.sql   booking'i böl: var olan tablo ilk partition, booking_hold
booking-service/.../JdbcBookingRepository.java                 tek ifadeyle iki tabloya yazma; liste iki sorgu
booking-service/.../BookingPartitionIT.java                    partition'lar, sınırlar, hold tekilliği, açılmamış ay
booking-service/.../BookingQueryPlanIT.java                    100 bin satırla generic plan ve çalışma anında budama
platform-starter/.../persistence/MonthlyPartitions.java        eksik ayların partition'ını açar (ATTACH)
platform-starter/.../persistence/PartitionMaintenanceJob.java  günlük Quartz işi
platform-starter/.../persistence/PartitionProperties.java      reservation.persistence.partitions.tables.<tablo>
platform-starter/.../persistence/MonthlyPartitionsIT.java      deneme tablosunda sınırlar, tekrar çalışma, kilitli üst tablo
platform-starter/.../test/AbstractSchemaIT.java                pg-index-health: 25 denetim, her serviste SchemaIT
inventory-service/.../db/migration/V11__indexes.sql (+ .conf)  CREATE INDEX CONCURRENTLY, kısıtlar USING INDEX ile
infra/architecture-rules/.../MigrationIndexes.java             kilitleyen indeks göçü build'i kırar
infra/compose.yaml, infra/helm/reservation-infra, ReservationPostgres   pg_stat_statements, auto_explain
```

## Öğrenilecekler

### Partition anahtarı ve tekil kısıtlar

PostgreSQL bölünmüş bir tablonun her PK, UNIQUE ve EXCLUDE kısıtının partition anahtarını içermesini ister.
Rezervasyonun kimliği UUIDv7: ilk 48 biti milisaniye cinsinden zaman. Kimlik partition anahtarı olunca:

* birincil anahtar `(id)` tek başına geçerli kalır;
* bir ayın kimlikleri iki UUID arasında kalır, örneğin `01a2ce8b-d400-7000-8000-000000000000` 2027-01-01'in en
  küçük UUIDv7'si.

`unique (hold_id)` ise yazılamaz. Partition başına tekillik yetmezdi: aynı tutma iki ayda iki rezervasyon olurdu.
Kural bölünmemiş küçük bir tabloya taşındı. Rezervasyon iki tabloya tek bir ifadeyle yazılır:

```sql
with claimed as (
    insert into booking_hold (hold_id, booking_id) values (:hold, :id)
    on conflict (hold_id) do nothing
    returning booking_id)
insert into booking (...) select booking_id, ... from claimed
```

Tutma alınmışsa `claimed` boş kalır ve ikisi de yazılmaz. booking'e yazma hata verirse ifadenin tamamı geri alınır,
koruma satırı da kalmaz (`BookingPartitionIT.aMonthWithoutAPartitionIsRejected`).

### Veri kopyalamadan bölmek

Var olan tablo, göçün çalıştığı ayın partition'ı olur. Göçün adımları:

1. `booking` adını `booking_2026_12` yap, indekslerini de yeniden adlandır.
2. Aynı sütunlarla yeni bir üst tablo aç: `partition by range (id)`.
3. Eski tabloya sınırı CHECK kısıtı olarak yaz: `id < sonraki ayın ilk UUID'si`.
4. `attach partition ... for values from (minvalue) to (...)`. PostgreSQL sınırı CHECK'ten çıkarır, tabloyu yeniden
   taramaz.
5. CHECK'i kaldır.

### Partition'ı kim açar?

Default partition yok, bu yüzden açılmamış bir aya yazma hata verir. `MonthlyPartitions.ensure()` içinde bulunulan
ay ve sonraki üç ay için eksik partition'ı açar:

* Ne zaman: göçlerden hemen sonra ve her gün (Quartz, kümede tek düğümde).
* Hangi rolle: Flyway'in bağlantısıyla, yani şemanın sahibiyle. Uygulamanın rolü DDL yapamaz.
* Nasıl:
  * Önce tablo açılır, sonra `ATTACH` edilir. `ATTACH` üst tabloda `SHARE UPDATE EXCLUSIVE` alır: okuma ve yazma
    sürer. `CREATE TABLE ... PARTITION OF` ise `ACCESS EXCLUSIVE` alırdı.
  * `lock_timeout` 5 saniye: uzun bir sorgunun arkasında beklemek yerine iş bir sonraki çalışmaya kalır.

Bir servis bunu tek ayarla açar:

```yaml
reservation:
  persistence:
    partitions:
      tables:
        booking:
          months-ahead: 3
```

### Generic plan ve iki sorgu

pgjdbc aynı sorgu beş kez çalıştıktan sonra sunucu tarafında hazırlanmış sorguya geçer. Sunucu ardından
parametresiz bir plan (generic plan) seçebilir. Bu planda `(:after is null or id > :after)` indeks koşulu olamaz,
yalnızca filtre olur:

```text
tek sorgu      Index Cond: (customer_id = $1)
               Filter: (($2 IS NULL) OR (id > $2))
iki sorgu      Index Cond: ((customer_id = $1) AND (id > $2))
```

İlk sayfa ve imleçli sayfa artık iki ayrı sorgu (`LIST_FIRST`, `LIST_AFTER`). Plan testi deponun kendi SQL'ini
kullanır, bir kopyasını değil.

### Çalışma anında budama

Tutmanın rezervasyonu `where id = (select booking_id from booking_hold where hold_id = :hold)` ile okunur. Kimlik
sorgu çalışırken belli olur. PostgreSQL bütün partition'ları planlar, ama yalnızca kimliğin partition'ını çalıştırır:

```text
Append (actual rows=1.00 loops=1)
  InitPlan 1
    ->  Index Scan using booking_hold_pkey on booking_hold (actual rows=1.00 loops=1)
  ->  Index Scan using booking_2026_12_pkey on booking_2026_12 booking_1 (actual rows=1.00 loops=1)
  ->  Seq Scan on booking_2027_01 booking_2 (never executed)
  ->  Seq Scan on booking_2027_02 booking_3 (never executed)
  ->  Seq Scan on booking_2027_03 booking_4 (never executed)
```

Boş partition'larda istatistik yok, planlayıcı onlar için tarama seçer. Önemli olan `never executed`.

### İndeksi kilitlemeden kurmak

`CREATE INDEX` indeks bitene kadar tabloya yazmayı durdurur. Var olan bir tabloya indeks bu yüzden `CONCURRENTLY`
ile kurulur. Bir tekil kısıt da önce böyle kurulmuş bir indeksle bağlanır:

```sql
drop index concurrently if exists resource_row_section_label_key;   -- yarıda kalan, geçersiz kopya
create unique index concurrently resource_row_section_label_key
    on resource_row (resource_id, section, label) nulls not distinct;
alter table resource_row
    drop constraint resource_row_resource_id_section_label_key,
    add constraint resource_row_section_label_key unique using index resource_row_section_label_key;
```

* `CONCURRENTLY` transaction içinde çalışmaz. Flyway onu kendisi tanır. Aynı göçte `ALTER` de olduğu için
  `V11__indexes.sql.conf`: `executeInTransaction=false`.
* Flyway'in transaction'lı kilidi açık bir transaction bırakır, `CONCURRENTLY` de onun bitmesini bekler. Platformun
  varsayılanı bu yüzden `spring.flyway.postgresql.transactional-lock=false` (aşağıda "Kır ve gör").
* Partition'lı tabloda `CONCURRENTLY` yok. Yeni bir indeks önce `ON ONLY booking` ile üst tabloya kurulur. Sonra her
  partition'a `CONCURRENTLY` ile kurulur ve `ALTER INDEX ... ATTACH PARTITION` ile bağlanır.

### `NULLS NOT DISTINCT`

Tekil kısıtta null'lar varsayılan olarak birbirinden farklı sayılır. Ayakta bölümün satırında etiket yok (null),
bu yüzden aynı bölüme ikinci bir ayakta satır girebiliyordu. PostgreSQL 15'ten beri `nulls not distinct` null'ları
eşit sayar.

### Şema denetimi

pg-index-health, katalogdan (`pg_index`, `pg_constraint`, ...) okuyan hazır denetimler sunar. `AbstractSchemaIT`
servisin şemasında 25 denetimi ayrı dinamik testler olarak çalıştırır. Bilerek kalan bulgu gerekçesiyle
`accepted()`'a yazılır. Ayrı bir test bu bulgunun hâlâ var olduğunu denetler, böylece eski istisna birikmez.

### Sorgu gözlemi

`pg_stat_statements` her sorgu kalıbının çağrı sayısını ve süresini tutar. `auto_explain` 250 ms'yi aşan sorgunun
planını sunucu günlüğüne yazar. İkisi de sunucu açılırken yüklenir (`shared_preload_libraries`): compose, Helm ve
testlerde aynı ayar.

## Java özellikleri

| Özellik | Nerede | Neden |
|---|---|---|
| Record ([JEP 395](https://openjdk.org/jeps/395)) | `PartitionProperties`, `PartitionProperties.Table` | yapılandırma değiştirilemez bir değer; Spring Boot constructor'dan bağlar, `@DefaultValue` varsayılanı yazar |
| Text block ([JEP 378](https://openjdk.org/jeps/378)) | `MonthlyPartitions.IS_PARTITION_OF`, `JdbcBookingRepository` | SQL okunduğu biçimde durur; birleştirmede boşluk kaybolmaz |
| `instanceof` ile örüntü ([JEP 394](https://openjdk.org/jeps/394)) | `AbstractSchemaIT`: bulgu `TableNameAware` ise tablo adı | tür denetimi ve dönüşüm tek ifadede |

## Kendin dene

```bash
# Partition testleri, plan testi ve şema denetimi
cd booking-service && ./gradlew integrationTest --tests '*BookingPartitionIT' --tests '*BookingQueryPlanIT' --tests '*.SchemaIT'
cd inventory-service && ./gradlew integrationTest --tests '*.SchemaIT' --tests '*DataMigrationIT'
```

Yerel ortamda (`infra/compose.yaml`) partition'lar ve sorgu istatistikleri:

```bash
docker compose -f infra/compose.yaml up -d --force-recreate postgres
# Hazırlık betiği yalnızca boş veri klasöründe çalışır. Eski bir volume'de eklentiyi bir kez elle kurun:
docker compose -f infra/compose.yaml exec postgres psql -U postgres -d reservation \
  -c "create extension if not exists pg_stat_statements schema extensions"

# booking-service açıldıktan sonra:
docker compose -f infra/compose.yaml exec postgres psql -U postgres -d reservation -c "
  select c.relname, pg_get_expr(c.relpartbound, c.oid)
    from pg_inherits i join pg_class c on c.oid = i.inhrelid
   where i.inhparent = 'booking.booking'::regclass order by 1"

docker compose -f infra/compose.yaml exec postgres psql -U postgres -d reservation -c "
  select calls, round(mean_exec_time::numeric, 2) ms, left(query, 80)
    from extensions.pg_stat_statements order by total_exec_time desc limit 10"
```

## Ölçüm

**Şema denetimi (`SchemaIT`, 26 test).**

| Servis | Önce | Sonra |
|---|---|---|
| inventory | 2 denetim kırmızı: 3 indekssiz yabancı anahtar, 3 nullable sütunlu tekil indeks | yeşil, 2 kabul edilen bulgu |
| booking, payment, notification | yeşil | yeşil |

**Liste sorgusu (`BookingQueryPlanIT`, 100 bin satır, 2000 müşteri, generic plan).** İmleçli sayfa:
`Index Cond: ((customer_id = $1) AND (id > $2))`. `Filter` ve `Sort` yok.

**ATTACH'in kilidi.** Geçici bir `postgres:18.7`'de bir transaction `ATTACH`'i 8 saniye açık tuttu. `pg_locks`
üst tabloda `ShareUpdateExclusiveLock` gösterdi. Aynı sırada başka bir oturum `lock_timeout = 1s` ile `select`,
`insert` ve `update` çalıştırdı; üçü de beklemeden geçti (docker exec dahil 526 ms).

**Yazma maliyeti (pgbench).** Geçici bir `postgres:18.7`'de 8 istemci, 15 saniye, sırayla üç tur. Tek tablo ile
partition'lı tablo + koruma tablosu karşılaştırıldı:

| Tur | Önce (tek tablo) | Sonra (partition + `booking_hold`) |
|---|---|---|
| 1 | 2019 tps | 1977 tps |
| 2 | 2742 tps | 2668 tps |
| 3 | 2937 tps | 3058 tps |

Fark turlar arasındaki oynamadan küçük; her yazmada commit (WAL) maliyeti baskın. Gatling çalıştırılmadı: yük
testleri inventory'nin tutmalarını ölçüyor, booking'in yazma yolu için simülasyon yok.

## Kır ve gör

**Flyway'in transaction'lı kilidi.** `DataMigrationIT` kendi Flyway'ini kurar ve platformun varsayılanını almaz.
V11 eklenince test hiç bitmedi. `pg_stat_activity` iki oturum gösterdi:

```text
idle in transaction  Client:ClientRead   SELECT COUNT(*) FROM pg_namespace WHERE nspname=$1
active               Lock:virtualxid     create index concurrently event_resource_id_idx on event (resource_id)
```

Flyway'in kilit transaction'ı açık kaldı. `CONCURRENTLY` ise başlamadan önce açık bütün transaction'ların bitmesini
bekler, bu yüzden ikisi birbirini bekledi. Testin Flyway'ine de `flyway.postgresql.transactional.lock=false`
verilince 8/8 geçti.

**Kilitleyen indeks göçü.** booking'e geçici bir `V5__break.sql` eklendi:

```sql
create index booking_hold_booking_id_idx on booking_hold (booking_id);
alter table booking_hold add constraint booking_hold_booking_id_key unique (booking_id);
```

`ArchitectureTest` kırıldı:

```text
Göç var olan tabloya kilitleyerek indeks kuruyor; CONCURRENTLY kullanın (ADR-0052):
  V5__break.sql: create index booking_hold_booking_id_idx on booking_hold
  V5__break.sql: alter table booking_hold add constraint booking_hold_booking_id_key unique
```

**Partition'lı tabloda `unique (hold_id)`.**

```text
ERROR:  unique constraint on partitioned table must include all partitioning columns
DETAIL:  UNIQUE constraint on table "b" lacks column "id" which is part of the partition key.
```

**Kilitli üst tablo.** `MonthlyPartitionsIT.aLockedParentIsLeftForTheNextRun` başka bir işlemde
`lock table ... in access exclusive mode` tutar. Bakım `canceling statement due to lock timeout` ile vazgeçer; bu
5,1 saniye sürer (`lock_timeout`). Yarım açılmış tablo geri alınır. Kilit kalkınca sonraki çalışma ayı açar.
`lock_timeout` olmasaydı bakım kilidi sonsuza dek beklerdi. Arkasına giren her sorgu da onu beklerdi, çünkü
PostgreSQL'de bekleyen kilit isteği sıradakileri de durdurur.

**Açılmamış ay.** Altı ay sonrasının kimliğiyle bir rezervasyon: `no partition of relation "booking" found for row`.
Koruma satırı da geri alınır (`BookingPartitionIT`).

**İndekssiz yabancı anahtar.** V11'den önce inventory'nin `SchemaIT`'i:

```text
[foreign_keys_without_index] Expecting empty but was:
  ["foreign_keys_without_index event_resource_id_fkey",
   "foreign_keys_without_index sale_event_id_fkey",
   "foreign_keys_without_index sale_resource_id_fkey"]
```

**Tek sorgulu liste.** `LIST_AFTER`'ı `(cast(:after as uuid) is null or id > :after)` biçimine geri çevirin:
`theNextPageStartsAtTheCursorInTheIndex` kırılır. Her partition'ın planında indeks koşulu yalnızca müşteri, imleç
filtrede (`:after` iki kez geçtiği için iki parametre):

```text
Index Cond: (customer_id = $1)
Filter: (($2 IS NULL) OR (id > $3))
```
