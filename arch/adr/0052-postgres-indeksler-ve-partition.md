---
status: "accepted"
date: 2026-12-19
decision-makers: [proje ekibi]
---

# booking aylık partition'lara bölünür (anahtar UUIDv7 kimlik, ayları platform açar); indeksler kilitlemeden kurulur, şema pg-index-health ile denetlenir

## Bağlam ve Problem

Servislerin tabloları zamanla büyür ve hiçbiri eski satırı silmez (araştırma:
[postgres-indeks-ve-partition.md](../research/postgres-indeks-ve-partition.md), bölüm 1). En hızlı büyüyen,
rezervasyon başına bir satır yazan `booking`. Bugünkü indeksler ilk adımlarda, o günün sorgularıyla yazıldı. Envanter
şunları buldu:

* booking listesinin sorgusu `(cast(:after as uuid) is null or id > :after)` biçiminde. pgjdbc beş çalıştırmadan sonra
  sunucu tarafı hazırlanmış sorguya geçer. Sunucu generic planı seçerse imleç indeks koşulu olmaz, `Filter` olur: her
  sayfa müşterinin ilk satırından okunur, önceki sayfalar okunup atılır (500 bin satırla ölçüldü).
* inventory'de üç yabancı anahtarın indeksi yok, `pool_hold` temizliği aralık taraması yapamıyor ve bir bölümün
  slotları her çağrıda sıralanıyor.
* `resource_row`'un tekil kısıtı ayakta satırlarda (etiket null) işlemiyor: aynı bölüme ikinci bir ayakta satır
  girebiliyor.
* `event_provider_id_idx` kullanılmıyor.

Yeni bir indeks göçü bugün düz `CREATE INDEX` ile yazılır. Bu ifade indeks bitene kadar tabloya yazmayı durdurur;
dolu bir tabloda bu süre dakikalar olabilir. Bu tür yanlışları yakalayan bir denetim de yok.

Soru üç parçalı: Büyüyen tablo nasıl bölünür ve partition'ları kim açar? İndeks göçleri nasıl yazılır? Şemanın
indeks ve kısıt sorunları nasıl yakalanır?

## Karar Etkenleri

* Kural her serviste aynı ve platformdan gelir (ADR-0000). Gateway'in veritabanı yok.
* İş kuralları bozulmaz. "Tutma başına tek rezervasyon" bugün `unique (hold_id)` ile sağlanıyor.
* Yerel ortam, kind, CI ve yönetilen PostgreSQL aynı imajla çalışır: resmî `postgres:18.7`, ek eklenti kurulmaz.
* Uygulamanın rolü DDL yapamaz (ADR-0023); partition açmak şema sahibinin işidir.
* Göçler çalışan sisteme uygulanabilir: indeks kurulurken yazma durmaz.
* Her iddia ölçülür: plan testleri ve şema denetimi build'de çalışır.

## Değerlendirilen Seçenekler

Bölünecek tablolar:

* Yalnızca `booking`, anahtar UUIDv7 kimlik, aylık
* `booking` ve `payment`
* `booking`, anahtar `created_at`
* Şimdilik hiçbiri

Partition'ları açan:

* PostgreSQL'in kendi partition'ı ve platformda bir Quartz işi
* pg_partman 5.5.1
* Qonto postgresql-partition-manager
* TimescaleDB 2.32.3
* Default partition'la tek seferlik kurulum

Şema denetimi:

* pg-index-health 0.60.0 (çekirdek kütüphane, testte)
* Squawk 2.55.0 (göç linter'ı)
* Elle yazılmış katalog sorguları

İndeks göçleri:

* `CREATE INDEX CONCURRENTLY`, kural ArchUnit'te
* Düz `CREATE INDEX`

## Karar

Seçilenler:

* Bölünecek tablo: "Yalnızca `booking`, anahtar UUIDv7 kimlik, aylık"
* Partition'ları açan: "PostgreSQL'in kendi partition'ı ve platformda bir Quartz işi"
* Şema denetimi: "pg-index-health"
* İndeks göçleri: "`CREATE INDEX CONCURRENTLY`, kural ArchUnit'te"

Gerekçe:

* Kimlik zaten zamanı taşır; birincil anahtar partition anahtarının kendisi olunca geçerli kalır.
* Ek eklenti ya da imaj gerekmez; Quartz kümesi zaten var (ADR-0044).
* Denetimler build'de çalışır.

### 1. booking'in bölünmesi (booking-service, `V4__booking_partitions.sql`)

* **Anahtar ve aralık.** Anahtar `id` (UUIDv7, ilk 48 bit milisaniye cinsinden zaman). Her partition bir ay: alt
  sınır ayın ilk milisaniyesinin en küçük UUIDv7'si (`zaman << 80 | sürüm 7 | varyant 10`), üst sınır bir sonraki
  ayınki. Birincil anahtar `(id)` tek başına geçerli kalır.
* **Hold tekilliği.** PostgreSQL bölünmüş tablonun her tekil kısıtının partition anahtarını içermesini ister.
  `unique (hold_id)` bu yüzden yazılamaz; partition başına tekillik de yetmez, aynı tutma iki ayda iki rezervasyon
  olurdu. Kural bölünmemiş, küçük bir koruma tablosuna taşınır: `booking_hold (hold_id primary key, booking_id)`.
  * Rezervasyon tek ifadeyle yazılır: `with claimed as (insert into booking_hold ... on conflict do nothing returning
    booking_id) insert into booking ... select ... from claimed`.
  * Tutma alınmışsa ikisi de yazılmaz. booking'e yazma hata verirse koruma satırı da geri alınır.
  * Yabancı anahtar yok. İki satır tek ifadede yazılır; ileride eski partition'ları ayırmak (retention) bir FK'yi
    önce koruma satırlarını silmeye zorlardı.
* **Okuma.** Tutmanın rezervasyonu kimlikten okunur: `where id = (select booking_id from booking_hold where hold_id
  = :hold)`. Kimlik sorgu çalışırken belli olur; PostgreSQL öbür partition'ları çalıştırmaz (çalışma anında budama).
* **Liste.** Liste iki ayrı sorgudur: ilk sayfa ve imleçli sayfa (ADR-0025'teki inventory çözümü). Her partition'ın
  `(customer_id, id)` indeksi sırayla okunur. Partition'lar kimlik sırasıyla dizildiği için sonuç ayrıca sıralanmaz.
* **Geçiş.** Veri kopyalanmaz. Var olan tablo, göçün çalıştığı ayın partition'ı olur (`booking_YYYY_MM`, alt sınırı
  `MINVALUE`).
  * Sınır önce bir CHECK kısıtı olarak yazılır; `ATTACH` tabloyu bu kısıt sayesinde yeniden taramaz.
  * Göç boyunca tablo kilitli: yeniden adlandırma `ACCESS EXCLUSIVE` alır, CHECK bir kez tarar.
* **Default partition yok.** Açılmamış bir aya yazma hata verir ("no partition of relation "booking" found for row").
  Default partition olsaydı satırı sessizce kabul ederdi. Sonraki ayın partition'ı açılırken default partition
  `ACCESS EXCLUSIVE` altında taranırdı; `DETACH CONCURRENTLY` de default partition varken çalışmaz.

### 2. Partition'ları açan (platform-starter)

* `reservation.persistence.partitions.tables.<tablo>.months-ahead` (varsayılan 3) bir tabloyu aylık bakıma alır.
  Ayar yoksa bean de iş de yok.
* `MonthlyPartitions.ensure()`, içinde bulunulan ay ve sonraki `months-ahead` ay için eksik partition'ı açar. Her biri
  ayrı bir transaction'da:
  * `create table if not exists p (like t including defaults including constraints)`
  * `alter table t attach partition p for values from (...) to (...)`
  * `lock_timeout` 5 saniye: uzun bir sorgunun arkasında kuyruk oluşturmaz, bir sonraki çalışmaya kalır.
  * `ATTACH`, üst tabloda `SHARE UPDATE EXCLUSIVE` alır: okuma ve yazma sürer (ölçüldü). `CREATE TABLE ...
    PARTITION OF` ise `ACCESS EXCLUSIVE` alırdı. İndeksler üst tablodan kendiliğinden gelir.
* **Kim çalıştırır.**
  * Göçlerden hemen sonra (`PlatformMigrations`): servis açıldığında önündeki aylar hazırdır.
  * Her gün `PartitionMaintenanceJob` (Quartz, kümede tek düğümde, `@DisallowConcurrentExecution`).
* **Hangi rolle.** Flyway'in DataSource'u, yani şema sahibi (ADR-0023). Uygulamanın rolü yeni partition'larda
  varsayılan yetkilerle okur ve yazar (`ALTER DEFAULT PRIVILEGES`).
* **Eski partition'lar.** Ayrılmaz ve silinmez. Rezervasyonun ne kadar saklanacağı bir iş kararı; bu adımın konusu
  değil.

### 3. Şema denetimi (pg-index-health, platform-starter testFixtures)

* `AbstractSchemaIT`: servisin şemasında 25 denetim, her biri ayrı bir dinamik test. Örnekler: geçersiz, yinelenen
  ve kesişen indeksler; indekssiz yabancı anahtar; nullable sütunlu tekil indeks; PK'siz tablo; partition'ı olmayan
  bölünmüş tablo; `serial`, `json`, `money`, `timestamp` (saat dilimsiz) sütunlar.
* Servis yalnızca `class SchemaIT extends AbstractSchemaIT {}` yazar.
* Bilerek kalan bulgu `accepted()` içinde, gerekçesiyle. Ayrı bir test kabul edilen bulgunun hâlâ var olduğunu
  denetler, böylece eski istisna birikmez.
* inventory'nin kabul ettiği iki bulgu: `resource_occupancy`'nin `event_id` ve `hold_id` tekil indeksleri nullable
  sütunlu. Bir satır etkinliğin ya da tutmanın; ikisi birden olmaz (ADR-0036, ADR-0037).
* Kullanılmayan indeks ve bloat denetimleri çalışan bir veritabanının istatistiğini ister; test veritabanında
  anlamsız oldukları için dışarıda.

### 4. İndeks göçleri

* Var olan bir tabloya indeks `CREATE INDEX CONCURRENTLY` ile kurulur. Tekil kısıt önce böyle kurulan indeksle
  bağlanır: `ADD CONSTRAINT ... UNIQUE USING INDEX`. Böylece eski kısıt yenisine tek bir `ALTER` ile devredilir.
* Yarıda kalan `CONCURRENTLY` geçersiz (INVALID) bir indeks bırakır. Bu yüzden her indeksten önce `drop index
  concurrently if exists` yazılır ve göç yeniden çalışabilir.
* Flyway `CONCURRENTLY`'yi tanır ve göçü transaction dışında çalıştırır. `ALTER` de içeren göç için
  `V11__indexes.sql.conf`: `executeInTransaction=false`.
* Platform varsayılanı `spring.flyway.postgresql.transactional-lock=false`. Flyway'in transaction'lı kilidi
  `CONCURRENTLY`'yi bekletebilir (flyway#3682); oturum düzeyi kilit bekletmez.
* Kural: `ReservationArchitectureRules.migrationsBuildIndexesWithoutLocking`. Aynı göçte açılmamış bir tabloya düz
  `CREATE INDEX` ya da `USING INDEX`'siz `ADD UNIQUE | PRIMARY KEY | EXCLUDE` build'i kırar.
  * Kuraldan önceki dört göç adıyla istisna (inventory V4, V7, V10, payment V2). Flyway uygulanmış göçün
    değişmesine izin vermez, bu yüzden liste büyümez.
* Partition'lı tabloda `CONCURRENTLY` yok. Yeni bir indeks önce `CREATE INDEX ... ON ONLY booking` ile üst tabloya
  kurulur. Sonra her partition'a `CONCURRENTLY` ile kurulur ve `ALTER INDEX ... ATTACH PARTITION` ile bağlanır.

### 5. inventory'nin indeksleri (`V11__indexes.sql`)

* `event (resource_id)`; `sale (event_id)` ve `sale (resource_id)`. `sale` indeksleri kısmi: `where ... is not
  null`.
* `pool_hold (held_until)`: süresi geçen tutmaların temizliği.
* `event_slot`'un tekil kısıtı `(event_id, section, row_position, number)` oldu. Kural aynı, satır etiketi yerine
  satır sırası; indeks bölümün sırasını da verir, sorgu ayrıca sıralamaz.
* `resource_row (resource_id, section, label) nulls not distinct`: ayakta bölümün ikinci satırı artık giremez.
* `event_provider_id_idx` silindi.

### 6. Gözlem

* Servislerin PostgreSQL'i `pg_stat_statements` ve `auto_explain` ile açılır: compose, Helm (`reservation-infra`) ve
  testler (`ReservationPostgres`).
* `pg_stat_statements` sorgu kalıplarının çağrı sayısını ve süresini tutar (`extensions` şeması, ADR-0036).
* `auto_explain` 250 ms'yi aşan sorgunun planını sunucu günlüğüne yazar. `log_analyze` kapalı: her sorguya ölçüm
  maliyeti eklerdi.

### Sonuçlar

* İyi: bir ayın rezervasyonları kendi partition'ında. Kimlikle okuma tek partition'a gider. Eski aylar ileride
  taramadan ayrılabilir (`DETACH CONCURRENTLY`).
* İyi: liste sorgusu generic planda da imleci indekste arar; bunu plan testi denetler.
* İyi: indekssiz yabancı anahtar, nullable tekil indeks ve kilitleyen indeks göçü build'de yakalanır.
* Kötü: rezervasyon iki tabloya yazılır. Tutmaya göre okuma iki indeks okur (koruma tablosu ve partition).
* Kötü: `created_at` koşulu budanmaz; zamana göre bir sorgu id aralığına çevrilmeli (`MonthlyPartitions.lowerBound`).
* Kötü: bakım işi uzun süre çalışmazsa (`months-ahead` aydan uzun), açılmamış aya yazma hata verir. Sessiz kalmaz,
  ama rezervasyon alınamaz. İş günde bir çalışır, önde üç ay var.
* Nötr: `payment` bölünmedi. "Rezervasyon başına tek etkin ödeme" kısmi tekil indeksi aynı koruma tablosunu
  isterdi; tablo `booking`'le aynı hızda büyümüyor. Gerekirse partition'ları aynı platform işi açar
  (`partitions.tables.payment`); koruma tablosu ayrı bir göç.

### Doğrulama

* `MonthlyPartitionsTest`: sınırın sürüm ve varyant bitleri, ayların sırası, adlar, geçersiz tanımlayıcı.
* `ReservationPersistenceAutoConfigurationTest`: ayar yokken bean ve iş yok; tablo bildirilince ikisi de var;
  geçersiz tablo adı açılışı durdurur (`SystemException`).
* `MonthlyPartitionsIT` (platform, gerçek PostgreSQL, deneme tablosu):
  * Sınırlar UUID'dir; satır kendi ayının partition'ına düşer.
  * İkinci çalışma yalnızca yeni ayı açar.
  * Üst tablo başka bir işlemde kilitliyken bakım 5 saniye bekler, vazgeçer, yarım tablo bırakmaz. Kilit kalkınca
    sonraki çalışma açar.
* `BookingPartitionIT`:
  * İçinde bulunulan ay ve sonraki üç ay partition ve sınırlar beklenen değerde.
  * Bakım işi ikinci kez hiçbir şey açmaz.
  * Aynı tutmayla iki farklı aya yazılan ikinci rezervasyon reddedilir.
  * Açılmamış aya yazma hata verir ve koruma satırı geri alınır.
* `BookingQueryPlanIT` (100 bin satır, generic plan):
  * İlk sayfa: `Index Cond: (customer_id = $1)`, `Sort` yok.
  * İmleçli sayfa: `Index Cond: ((customer_id = $1) AND (id > $2))`, `Filter` yok.
  * Tutmaya göre okuma: `booking_hold_pkey`, bir partition'ın indeksi; öbür partition'lar `never executed`.
* `SchemaIT`, dört serviste 26 test:

  | Servis | Önce | Sonra |
  |---|---|---|
  | inventory | 2 denetim kırmızı: 3 indekssiz FK, 3 nullable tekil indeks | yeşil, 2 kabul edilen bulgu |
  | booking, payment, notification | yeşil | yeşil (booking partition'lı) |

* `V4` geçici bir `postgres:18.7`'de 1000 satırla denendi:
  * Satırların hepsi ilk partition'da ve koruma tablosunda.
  * `ATTACH`'in kilidi `ShareUpdateExclusiveLock`. Açık tutulduğu sırada başka bir oturumun `select`, `insert` ve
    `update`'i `lock_timeout = 1s` ile beklemeden geçti.
  * İndeks adları `booking_YYYY_MM_pkey`, `booking_YYYY_MM_customer_id_id_idx`.
  * `id = sabit` sorgusu tek partition okur.
* Yazma maliyeti, `pgbench` (geçici `postgres:18.7`, 8 istemci, 15 saniye, sırayla üç tur). Eski tek tablo
  (`unique (hold_id)`) ile partition'lı tablo + koruma tablosu (CTE) karşılaştırıldı: 2019 / 1977, 2742 / 2668,
  2937 / 3058 tps. Fark turlar arasındaki oynamadan küçük; commit (WAL) maliyeti baskın.
* `DataMigrationIT` (kendi Flyway'ini kurar) önce kilitlendi: Flyway'in transaction'lı kilidi
  `idle in transaction`, `create index concurrently` `Lock:virtualxid` bekliyordu. Platformun ayarı teste de
  verilince 8/8 geçti.
* `migrationsBuildIndexesWithoutLocking`, beş serviste. Kır ve gör: düz `CREATE INDEX` ve `ADD CONSTRAINT ...
  UNIQUE` yazılan bir göç kuralı kırdı, ikisi de raporlandı.
* `pg_stat_statements` ve `auto_explain` geçici bir kapsayıcıda denendi: `select pg_sleep($1)` kalıbı sayıldı. 300
  ms'lik sorgunun planı günlükte (`duration: 300.404 ms plan: ...`).
* CI (`1cb1819`): build, imajlar, `kubernetes (kind)` ve smoke yeşil; kind'daki PostgreSQL yeni ayarlarla
  (`settings`) açıldı.

## Seçeneklerin Artıları ve Eksileri

### Yalnızca booking, anahtar UUIDv7 kimlik, aylık

* İyi: birincil anahtar ve kimlikle okuma değişmez; partition anahtarı için yeni sütun gerekmez.
* İyi: kimlik uygulamada üretilir (`BookingId`), zaman sırası dağıtık düğümlerde de korunur.
* Kötü: tarih koşulu budanmaz; sınırlar UUID olarak okunması zor (`01a2ce8b-d400-7000-8000-...`).
* Kötü: hold tekilliği için koruma tablosu.

### booking ve payment

* İyi: iki büyüyen tablo aynı modelde.
* Kötü: payment'ın kısmi tekil indeksi (`where status in ('PENDING','CAPTURED')`) koruma tablosunda durum
  geçişlerini de izlemeyi ister; ikinci, daha karmaşık bir koruma tablosu. payment rezervasyondan hızlı büyümüyor.

### booking, anahtar created_at

* İyi: tarih koşulu budanır; sınırlar okunur.
* Kötü: birincil anahtar `(id, created_at)` olmalı. Kimlikle okuma her partition'a gider; `id` tek başına tekil
  olmaz. Uygulamanın her `where id = ?`'si değişir.

### Şimdilik hiçbiri

* İyi: iş yok; tablo bugün küçük.
* Kötü: bölmek sonradan, dolu tabloda çok daha pahalı. Öğretici projenin amacı bu kararı göstermek.

### PostgreSQL'in kendi partition'ı ve platformda bir Quartz işi

* İyi: resmî imaj, kind, CI ve yönetilen servislerde aynı; eklenti yok.
* İyi: Quartz kümesi zaten var (ADR-0044), iş kümede tek düğümde çalışır. Yetki modeli korunur (sahip rol).
* Kötü: partition yönetimi kendi kodumuz: yaklaşık 200 satır ve testleri. Retention henüz yok.

### pg_partman 5.5.1

<https://github.com/pgpartman/pg_partman>

* İyi: olgun. Önden açma (premake), retention ve default partition'dan taşıma hazır; 5.5.1'den beri UUIDv7 destekli.
* Kötü: resmî imajda yok. Kendi imajımız (`postgresql-18-partman`), arka plan işçisi için `shared_preload_libraries`.
  Cloud SQL'de arka plan işçisi yok; RDS'te 5.5.0.
* Kötü: UUIDv7 kodlayıcıları 5.5.1'den önce IMMUTABLE değildi ve pruning yapılmıyordu: sürüm hassas.
* Kötü: varsayılan modeli default partition'a dayanıyor.

### Qonto postgresql-partition-manager

<https://github.com/qonto/postgresql-partition-manager>

* İyi: Kubernetes CronJob olarak hafif; UUIDv7 destekli, partition'ları denetler.
* Kötü: ayrı bir program ve imaj; compose ve testlerde de çalıştırılması gerekir. Sürüm geçmişi doğrulanmadı.

### TimescaleDB 2.32.3

<https://github.com/timescale/timescaledb>

* İyi: chunk'lar yazarken kendiliğinden açılır; sıkıştırma.
* Kötü: işlem tablosu için ağır. Tekil indeks zaman sütununu içermeli, hypertable'lar arası FK yok.
* Kötü: retention politikası yalnızca TSL lisanslı sürümde; PG19 desteği yok; ayrı imaj.

### Default partition'la tek seferlik kurulum

* İyi: hiçbir iş gerekmez, yazma asla hata vermez.
* Kötü: bütün yeni satırlar default partition'da birikir, bölmenin anlamı kalmaz. Yeni partition eklemek default'u
  `ACCESS EXCLUSIVE` altında tarar.

### pg-index-health

<https://github.com/mfvanek/pg-index-health>

* İyi: 54 hazır denetim, Apache-2.0. Testte gerçek şemaya karşı çalışır; partition'lı tabloları tanır.
* İyi: yalnızca çekirdek kütüphane. Spring Boot starter'ı 4.2 ile doğrulanmadı, gerekmedi.
* Kötü: bulgular ham nesne adıyla döner (şema öneki yok); istisna listesi bu adlarla yazılır.

### Squawk

<https://github.com/sbdchd/squawk>

* İyi: göç dosyasını çalıştırmadan okur; kilitleyen ifadeleri tanır.
* Kötü: yalnızca Linux ve macOS ikilisi; yerel ortam Windows. Şemanın son halini (indekssiz FK) görmez.
* ArchUnit kuralı bu projenin ihtiyacı olan tek kuralı (CONCURRENTLY) her platformda denetliyor.

### Elle yazılmış katalog sorguları

* İyi: bağımlılık yok.
* Kötü: pg-index-health'in yaptığını yeniden yazmak; her denetim için doğru katalog sorgusu kolay değil.

### CREATE INDEX CONCURRENTLY

* İyi: yazma sürer; büyük tabloda tek güvenli yol.
* Kötü: transaction dışında, daha yavaş; yarıda kalırsa geçersiz indeks bırakır (`drop ... if exists` ile çözülür).

### Düz CREATE INDEX

* İyi: transaction içinde, hızlı.
* Kötü: indeks bitene kadar tabloya yazma durur. Bugün tablolar küçük, ama kural bugün yazılmazsa ilk büyük tabloda
  fark edilir.

## Ek Bilgiler

* Araştırma: [postgres-indeks-ve-partition.md](../research/postgres-indeks-ve-partition.md)
* PostgreSQL 18, tablo bölme: <https://www.postgresql.org/docs/18/ddl-partitioning.html>
* PostgreSQL 18, `ALTER TABLE` (ATTACH, DETACH CONCURRENTLY):
  <https://www.postgresql.org/docs/18/sql-altertable.html>
* PostgreSQL 18, `CREATE INDEX` (CONCURRENTLY, ON ONLY): <https://www.postgresql.org/docs/18/sql-createindex.html>
* PostgreSQL 18, UUID fonksiyonları (`uuidv7`): <https://www.postgresql.org/docs/18/functions-uuid.html>
* PostgreSQL 18, `pg_stat_statements`: <https://www.postgresql.org/docs/18/pgstatstatements.html>; `auto_explain`:
  <https://www.postgresql.org/docs/18/auto-explain.html>
* UUIDv7 ve partition: <https://postgres.ai/docs/postgres-howtos/schema-design/data-types/uuid-v7-and-partitioning-timescaledb>
* pg-index-health, denetimler: <https://github.com/mfvanek/pg-index-health/blob/master/doc/available_checks.md>
* Flyway, betik yapılandırması (`executeInTransaction`):
  <https://documentation.red-gate.com/fd/reference/script-configuration>
* Flyway, PostgreSQL transaction'lı kilit: <https://github.com/flyway/flyway/issues/3682>
* İlgili: ADR-0022 (veritabanı düzeni), ADR-0023 (roller), ADR-0025 (plan testleri), ADR-0044 (Quartz kümesi),
  ADR-0036 (kaynak, aralık ve `extensions` şeması), ADR-0037 (aralık tutmaları).
* **Güncelleme (2026-12-21, [ADR-0067](0067-leyden-aot-cache-imajda-egitim.md)):** partition bakımı (`MonthlyPartitions`
  ve günlük Quartz işi) yalnızca Flyway açıkken kurulur: bağlantısı Flyway'inkidir. AOT cache eğitim koşusunda
  (`training`, Flyway kapalı) bakım yok; imaj alınırken booking bu bean yüzünden açılamamıştı.
* **Güncelleme (2026-12-25, [ADR-0092](0092-sure-asimi-tarama-isi.md)):** var olan bölünmüş tabloya indeks bir Java
  göçüyle (`JavaMigration` Spring bean'i, `canExecuteInTransaction() = false`): üst tabloda `ON ONLY`, her partition'da
  `CONCURRENTLY`, sonra `ATTACH PARTITION`. Partition adları aya göre ve `CONCURRENTLY` PL/pgSQL bloğunda çalışamaz:
  SQL göçü listeyi okuyamaz. Örnek booking'in `ExpiryDueIndexMigration`'ı (V9); düz `CREATE INDEX`'li ilk sürümünü
  ArchUnit'in `migrationsBuildIndexesWithoutLocking`'i CI'da düşürdü. Platformun ikinci Flyway'i artık servisin Java
  göçlerini kopyalamaz (`PlatformMigrations`).
