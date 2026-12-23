---
status: "accepted"
date: 2026-12-23
decision-makers: [proje ekibi]
---

# ClickHouse şema göçleri: platformda küçük bir çalıştırıcı (sürümlü SQL, özet, başladı ve bitti satırı, yeniden koşulabilir ifade), Flyway'in topluluk modülü değil

## Bağlam ve Problem

Okuma modelinin (ADR-0078) şeması `reporting-service`'te sürümlü dosyalar olarak durmalı: tablolar, materialized
view'lar, satır politikaları. PostgreSQL'de bunu Flyway yapıyor (ADR-0023); uygulanmış göç değişmez, CI denetler
(`migrations-immutable.sh`).

ClickHouse'ta iki fark var:

* **DDL işlemsel değil.** Üç ifadelik bir göçün ikincisi düşerse ilki kalır. Geri alınacak bir işlem yok; göç ya
  baştan yeniden koşulabilir olmalı ya da elle temizlenmeli.
* **Flyway'in ClickHouse desteği topluluğun.** `flyway-database-clickhouse` Redgate'in sayfasında "Verified Versions:
  N/A" ve bakımı topluluk; Flyway'in ClickHouse'ta yarıda kalan göç için bir yolu yok (işlem yok, `repair` elle).

Soru: göçleri ne koşar, yarıda kalan göç nasıl toparlanır?

## Karar Etkenleri

* Yarıda kalan göç elle müdahale olmadan bir sonraki açılışta tamamlanmalı.
* Uygulanmış göç değişmez kuralı PostgreSQL'dekiyle aynı: açılışta ve CI'da.
* Göçler şemanın sahibinin kimliğiyle koşar (ADR-0079); uygulamanın çalışan kimliği DDL yapamaz.
* Bakımı belirsiz bir bağımlılık eklememek; ClickHouse 26.8'e karşı denenmiş olmak.
* Küçük ve okunur olmak: öğrenme projesi, mekanizma görünmeli.

## Değerlendirilen Seçenekler

* Platformda kendi küçük çalıştırıcımız (seçilen)
* Flyway + `flyway-database-clickhouse` (topluluk modülü)
* Liquibase + `liquibase-clickhouse` eklentisi
* Uygulama dışında bir araç: `golang-migrate` (ClickHouse sürücüsü), `clickhouse-migrations` (Python)

## Karar

Platformda `com.reservation.platform.clickhouse`:

* **Dosyalar:** `db/clickhouse/migration/V<sürüm>__<açıklama>.sql` (`ClickHouseMigration`, `ClickHouseMigrations`).
  Sürüm 1'den başlar, başında sıfır yok, aynı sürüm iki kez olamaz. İfade satır sonundaki `;` ile biter; yalnızca `--`
  ile başlayan satırlar yorum. Özet SHA-256, satır sonları LF'ye çevrilerek: Windows'taki checkout özeti değiştirmez.
* **Her ifade yeniden koşulabilir** ve bu, dosya okunurken denetlenir: `CREATE` `IF NOT EXISTS` ya da `OR REPLACE`,
  `DROP` `IF EXISTS`, `ALTER`'ın `ADD`/`DROP` `COLUMN` (`INDEX`, `PROJECTION`, `CONSTRAINT`, `STATISTICS`) kısmı
  `IF [NOT] EXISTS`. `RENAME`, `EXCHANGE`, `INSERT` reddedilir: ikinci koşuda başka sonuç verirler. Kurala uymayan
  dosya açılışı durdurur (`PLT-SYS-0006`).
* **Geçmiş** `schema_migrations`'ta, `MergeTree`, satır güncellenmez: her göç iki satır yazar, `started` ve
  `finished`. Bir sürümün durumu en son satırı (`argMax(state, (at, state))`: aynı milisaniyede `finished` kazanır).
  ClickHouse'ta güncelleme bir mutasyon; ekleme ucuz ve atomik.
* **Açılışta** (`ClickHouseMigrator`, `InitializingBean`): veritabanı yoksa açılır (veritabanısız bağlantı), geçmiş
  tablosu yoksa açılır. Bitmiş her göç dosyada aynı olmalı (özet), dosyası silinmemiş olmalı; yeni bir göç bitmiş bir
  göçten eski olamaz. Biri tutmazsa açılış durur (`PLT-SYS-0006`). Sonra bitmemiş göçler sırayla koşar.
* **Yarıda kalan göç** (`started` var, `finished` yok) bir sonraki açılışta baştan koşar; özeti değişmiş olabilir,
  çünkü düzeltme odur. İfadeler yeniden koşulabilir olduğu için önceki koşunun bıraktığı tablolar sorun olmaz.
  ClickHouse'un reddettiği ifade `PLT-SYS-0007` ile açılışı durdurur, `started` satırı kalır.
* **Kilit yok.** İki kopya aynı anda açılırsa ikisi de aynı göçü koşar; ifadeler yeniden koşulabilir, sonuç aynı.
  `reporting-service` bugün tek kopya; ClickHouse'ta PostgreSQL'in advisory lock'u gibi bir kilit yok.
* **Kimlik:** `reservation.clickhouse.url` (veritabanısız), `.database` (`reporting`), `.owner.user`
  (`reporting_owner`) ve `.owner.password`. Adres yoksa ya da JDBC v2 sürücüsü classpath'te değilse auto-configuration
  çalışmaz; `reservation.clickhouse.migrations.enabled=false` göçleri kapatır, `.migrations.location` klasörü değiştirir.
* **CI:** `migrations-immutable.sh` zaten `src/main/resources` altındaki her `migration/V*.sql`'i karşılaştırıyor;
  `db/clickhouse/migration` de girer.

### Sonuçlar

* İyi, çünkü yarıda kalan göç elle müdahale istemez: düzeltilmiş dosya bir sonraki açılışta baştan koşar.
* İyi, çünkü yeniden koşulabilirlik bir alışkanlık değil, kural: kurala uymayan dosya ilk testte düşer.
* İyi, çünkü PostgreSQL'le aynı değişmezlik kuralı, aynı CI denetimi, aynı yer (`src/main/resources/.../migration`).
* İyi, çünkü yeni bağımlılık yok: `java.sql` ve Spring'in kaynak çözücüsü; ~270 satır kod (Javadoc'suz), testleriyle
  okunur.
* Kötü, çünkü kendi kodumuz: Flyway'in `info`, `repair`, `baseline`, `undo`, placeholder'ları yok. İhtiyaç olursa
  eklenir; bugün okuma modeli olaylardan yeniden kurulabildiği için (ADR-0078) `repair`'ın yerine veritabanını silip
  yeniden kurmak var.
* Kötü, çünkü denetim kalıp eşlemeyle: SQL ayrıştırılmıyor. Kalıp dışında kalan ve yeniden koşulamayan bir ifade
  (ör. `ALTER TABLE ... UPDATE`) geçer; kural belgede ve incelemede de durur.
* Kötü, çünkü kilit yok: iki kopyanın yarışı sonucu bozmaz, ama geçmişte aynı sürümün satırları iki kez yazılır.

### Doğrulama

* Birim: `ClickHouseMigrationTest` 34 (ad, ifadelere bölme, LF'li özet, on üç reddedilen ve dokuz kabul edilen
  ifade, reddin ilk satırı), `ClickHouseMigrationsTest` 3 (sürüm sırası, aynı sürüm, boş klasör). `CREATE` ve `DROP`
  denetimi düzenli ifadeyle değil sözcüklerle: `[A-Z ]+? IF NOT EXISTS` geri izliyordu (Sonar S8786, CI'da kalite
  kapısı düştü); tür sözcükleri ile koşul arasında başka bir şey olamaz (`DROP TABLE a_1 IF EXISTS b`,
  `COMMENT 'IF NOT EXISTS'` reddedilir).
* Entegrasyon: `ClickHouseMigratorIT` 10, gerçek ClickHouse 26.8 ve şemanın sahibi: boş sunucuda veritabanı ve
  göçler bir kez; yarıda kalan göç (ikinci ifade `UNKNOWN_TABLE`) düzeltilince baştan koşar, ilk ifadenin tablosu
  sorun olmaz; değişmiş, silinmiş ve eskiye düşen göç açılışı durdurur; iki kopya aynı anda açılır; sahibin yetkisi
  dışındaki ifade (`CREATE DATABASE elsewhere`) `ACCESS_DENIED`; auto-configuration klasörü okur, adres yoksa ve
  kapatılınca çalışmaz.
* Kır ve gör (step-14.3): özet denetlenmezse, başlamış göç bitmiş sayılırsa, sıra denetlenmezse, `IF NOT EXISTS`
  istenmezse, satır ortasındaki `;` da bölünürse, satır sonları özete girerse; altısı da bir testi düşürdü.
  `migrations-immutable.sh` `db/clickhouse/migration` altındaki değişmiş ve silinmiş dosyada çıkış kodu 1 verdi.

## Seçeneklerin Artı ve Eksileri

### Kendi çalıştırıcımız (seçilen)

* İyi, çünkü yarıda kalan göç kuralı (yeniden koşulabilir ifade, `started`/`finished`) ClickHouse'a göre kurulur.
* İyi, çünkü ClickHouse 26.8'e karşı bu projenin testleri dener.
* Kötü, çünkü bakımı bizde; Flyway'in araçları yok.

### Flyway + `flyway-database-clickhouse`

* İyi, çünkü PostgreSQL'deki araçla aynı: geçmiş tablosu, `validate`, Spring Boot'un auto-configuration'ı.
* Kötü, çünkü Redgate'in sayfasında "Verified Versions: N/A", bakım topluluğun; SSL "Not tested".
* Kötü, çünkü Flyway işlem varsayar: ClickHouse'ta düşen göç geçmişte başarısız kalır, `repair` elle; ifadelerin
  yeniden koşulabilirliğini denetlemez.
* Kötü, çünkü Spring Boot'un Flyway auto-configuration'ı tek veri kaynağına bağlı; serviste PostgreSQL de olursa iki
  Flyway'i elle kurmak gerekir.

### Liquibase + `liquibase-clickhouse`

* İyi, çünkü changelog, `rollback` (elle yazılan SQL ile), küme desteği (0.7.0'dan beri, Arenadata çatalı).
* Kötü, çünkü projede Liquibase yok; ikinci bir göç aracı ve kavram seti.
* Kötü, çünkü eklentinin belgelediği uyum Liquibase 4.6; güncel sürümle uyumu ve bakımı belirsiz.

### Uygulama dışında bir araç (`golang-migrate`, `clickhouse-migrations`)

* İyi, çünkü olgun ve küçük; `golang-migrate`'in `x-multi-statement` ve `x-cluster-name` seçenekleri var.
* Kötü, çünkü uygulamanın açılışında değil, ayrı bir iş ya da konteyner: compose, test ve kind'da ayrı bir adım.
* Kötü, çünkü `golang-migrate` çok ifadeli dosyayı `;`'den böler, işlem yok; yarıda kalan göçün temizliği yine
  kullanıcıda ("dirty" durumu elle düzeltilir).

## Ek Bilgiler

* Flyway ClickHouse: <https://documentation.red-gate.com/fd/clickhouse-database-277579307.html>; modül
  <https://central.sonatype.com/artifact/org.flywaydb/flyway-database-clickhouse>.
* Liquibase eklentisi: <https://github.com/arenadata/liquibase-clickhouse>,
  <https://contribute.liquibase.com/extensions-integrations/directory/database-support/>.
* `golang-migrate` ClickHouse sürücüsü: <https://pkg.go.dev/github.com/golang-migrate/migrate/v4/database/clickhouse>;
  `clickhouse-migrations`: <https://pypi.org/project/clickhouse-migrations/>.
* ClickHouse'un göç araçları listesi:
  <https://clickhouse.com/docs/resources/support-center/knowledge-base/tables-schema/schema-migration-tools>.
* İlgili: ADR-0023 (Flyway ve değişmez göç), ADR-0026 (platformun kendi Flyway göçleri, ayrı geçmiş), ADR-0078
  (okuma modeli), ADR-0079 (sahibin kimliği). Issue #26.
