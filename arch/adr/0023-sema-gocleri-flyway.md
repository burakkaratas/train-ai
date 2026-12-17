---
status: "accepted"
date: 2026-12-15
decision-makers: [proje ekibi]
---

# Şema göçleri: Flyway, uygulama açılırken, şemanın sahibi rolüyle; uygulamanın rolü yalnızca veri

## Bağlam ve Problem

step-02.1 (ADR-0022) her servise bir şema ve o şemanın sahibi olan bir rol verdi. Tabloları kim, ne zaman ve hangi
sırayla açacak? Elle çalıştırılan SQL bir ortamda unutulur, öbüründe iki kez çalışır. Hangi ortamın hangi sürümde
olduğu bilinmez.

İkinci bir soru da ADR-0022'den kaldı: uygulama şemanın sahibiyle bağlanıyordu. Yani `DROP TABLE` de yapabiliyordu.
Bir SQL injection açığı, veriyi okumakla kalmaz, şemayı da silebilirdi.

Dört servisin (inventory, booking, payment, notification) hepsine aynı biçimde uygulanmalı. Bugün yalnızca inventory-service'in
domain'i var; öbür üçünün tabloları kendi adımlarında gelecek.

## Karar Etkenleri

* Şemanın her ortamda (yerel, test, CI, üretim) aynı ve sürümlü olması; hangi değişikliğin uygulandığının
  veritabanında kayıtlı olması.
* Değişikliklerin düz SQL olması: PostgreSQL'e özgü her şey (check, `timestamptz`, kısmi indeks) yazılabilsin.
* Açık kaynak lisans; Spring Boot'un kendi desteği.
* En az yetki: uygulamanın rolü şemayı değiştiremesin.
* Yerelde ek bir adım olmasın; testler gerçek göçleri çalıştırsın.
* Uygulanmış bir göçün sonradan değiştirilmesi üretime ulaşmadan yakalansın.

## Değerlendirilen Seçenekler

Araç:

* **Flyway** (Community, Apache 2.0)
* **Liquibase 5**
* **Atlas** (deklaratif)
* **Hibernate `ddl-auto`** / `spring.sql.init` (göç aracı yok)

Ne zaman çalışır:

* **Uygulama açılırken** (Spring Boot)
* **Ayrı adım** (Gradle görevi ya da CI işi; uygulama yalnızca doğrular)

Kimle çalışır:

* **İki rol: şemanın sahibi (Flyway) + uygulama (yalnızca veri)**
* **Tek rol** (ADR-0022'deki gibi: uygulama şemanın sahibi)

İlk göç:

* **event tablosu şimdi**, adapter step-02.3'te
* **Yalnızca altyapı**, ilk tablo adapter'la birlikte

## Karar

**Flyway; Spring Boot onu uygulama açılırken, uygulama trafiğe açılmadan önce çalıştırır. Flyway şemanın sahibi
rolüyle (`inventory_owner`), uygulama yalnızca veri okuyup yazabilen kendi rolüyle (`inventory`) bağlanır. Ayarların hepsi
platform-starter'dan gelir; servis yalnızca göç dosyalarını yazar. inventory-service'in ilk göçü `event` tablosudur.**

Spring Boot 4.2'nin yönettiği Flyway 12.11.0 kullanılır. Flyway 13 çıktı (2026-11); BOM'un önüne geçilmez (ADR-0002),
Spring Boot yükseltince gelir.

### Ayrıntılar

* **Roller** (`postgres/init/10-service-schemas.sh`, her servis için iki rol):
  * `inventory_owner` şemanın sahibidir; Flyway yalnızca bununla bağlanır.
  * `inventory` şemada yalnızca `USAGE` yetkisine sahiptir (nesneleri bulabilir), `CREATE` yetkisi yoktur.
    `ALTER DEFAULT PRIVILEGES FOR ROLE inventory_owner` ile sahibin ileride açacağı her tabloda
    `SELECT, INSERT, UPDATE, DELETE` (`TRUNCATE` yok), her sequence'te `USAGE, SELECT` alır. Göçlerde `GRANT` yazmak
    gerekmez; unutulan bir `GRANT` üretimde uygulamayı kırmaz.
  * Parolalar ortamdan (`INVENTORY_OWNER_DB_PASSWORD`); yerel varsayılan rolün adı.
* **Spring Boot ayarları** (`PersistenceDefaultsEnvironmentPostProcessor`, ADR-0022'deki sınıf genişledi):
  * `spring.flyway.user=inventory_owner`: Boot, Flyway için ayrı bir bağlantı açar; adres verilmediği için
    `spring.datasource.url` kullanılır. Parola yalnızca `local` profilinde varsayılanlı (`spring.flyway.password`).
  * `spring.flyway.default-schema=inventory`, `create-schemas=false`: şemayı hazırlık betiği açar.
  * `spring.flyway.locations=classpath:db/migration,classpath:com/reservation/platform/persistence/flyway`.
  * `spring.flyway.validate-migration-naming=true`: Flyway'in varsayılanı `false`, yani adı kurala uymayan dosya
    (`V1_create.sql`: tek alt çizgi) **sessizce atlanır**. Açıkken uygulama açılmaz.
  * `spring.flyway.placeholders[application_role]=inventory`: göçlerde `${application_role}`. Köşeli parantez gerekli:
    Spring Boot, Map anahtarındaki alt çizgiyi parantezsiz yazılınca siler.
  * `clean` Flyway 10'dan beri varsayılan olarak kapalı (`cleanDisabled=true`); dokunulmadı.
* **Göç geçmişini uygulama değiştiremez:** varsayılan yetkiler Flyway'in kendi `flyway_schema_history` tablosuna da
  uygulanır. platform-starter'daki `afterMigrate.sql` callback'i her migrate'ten sonra bu tablodan
  `INSERT, UPDATE, DELETE, TRUNCATE` yetkilerini geri alır. Uygulama geçmişi okuyabilir, silemez. Geçmiş silinirse Flyway
  göçleri yeniden çalıştırmaya kalkar.
* **Adlandırma:** `V<sürüm>__<açıklama>.sql` (iki alt çizgi), sürüm tam sayı (`V1`, `V2`). Tarih damgası (`V20261215...`)
  yerine sıra numarası: göçler servis başına ayrı ve az; iki dalda aynı numara çakışırsa Flyway açılışta yakalar.
  Tekrarlanabilir göç (`R__`) şimdilik yok.
* **Değişmezlik CI'da:** `.github/workflows/migrations.yml` + `.github/scripts/migrations-immutable.sh`. PR'ın hedef
  dalındaki her `V*.sql`, PR'da aynen durmalı: değişmiş ya da silinmişse PR kırılır. Flyway bunu yalnızca dosyayı daha
  önce uygulamış bir veritabanında (checksum) yakalar. Testlerin veritabanı her seferinde boş açılır, orada değişmiş
  V1 sorunsuz çalışır. Etiketle geçme yolu yok; düzeltme her zaman yeni bir göçtür.
* **Geri alma:** Flyway Community'de `undo` yok (Teams sürümünde). Geri almak da ileriye doğru yeni bir göçtür.
* **event tablosu** (`inventory-service/src/main/resources/db/migration/V1__create_event.sql`):
  * `uuid` birincil anahtar (UUID v7, zamana göre sıralı).
  * `provider_id uuid` + indeks; yabancı anahtar yok (kullanıcı Keycloak'ta).
  * `varchar(200)` (API'deki `@Size` ile aynı), `timestamptz`, `status` için metin + `check` (PostgreSQL `ENUM` değil:
    yeni değer `ALTER TYPE` istemez).
  * `check` kısıtları domain kurallarının kopyasıdır, ikinci savunma hattıdır. Kullanıcıya dönen hata kodu yine
    domain'den gelir.
* **booking, payment, notification:** Flyway kurulu, göç yok. Flyway geçmiş tablosunu açar, açılışta
  "No migrations found" uyarısı yazar; ilk tabloları gelince kaybolur.

### Ne nerede?

| Dosya                                                                    | Ne yapar                                                |
| ------------------------------------------------------------------------ | ------------------------------------------------------- |
| `postgres/init/10-service-schemas.sh`                                    | İki rol, şema, varsayılan yetkiler                      |
| `platform-starter/.../persistence/PersistenceDefaultsEnvironmentPostProcessor` | Flyway'in kullanıcısı, şeması, yerleri, ad denetimi |
| `platform-starter/src/main/resources/com/reservation/platform/persistence/flyway/afterMigrate.sql` | Geçmiş tablosu uygulamaya salt okunur |
| `build-logic/.../reservation.persistence.gradle.kts`                       | `spring-boot-starter-flyway`, `flyway-database-postgresql` |
| `<servis>/src/main/resources/db/migration/V<n>__*.sql`                   | Servisin göçleri                                        |
| `platform-starter/src/testFixtures/.../AbstractPostgresIsolationIT`      | Rol modelinin testi, dört serviste                      |
| `inventory-service/src/integrationTest/.../EventTableIT`                     | `event` tablosunun kısıtları                            |
| `.github/workflows/migrations.yml`, `.github/scripts/migrations-immutable.sh` | Uygulanmış göç değişmez                            |

### Sonuçlar

* İyi: şema her ortamda aynı yoldan kurulur. Testler gerçek göçleri, gerçek rollerle çalıştırır.
* İyi: uygulamanın rolü tablo açamaz, silemez, değiştiremez, boşaltamaz (`TRUNCATE`); göç geçmişini değiştiremez.
* İyi: servis yalnızca SQL dosyası yazar; Flyway ayarı yok.
* Kötü: servis başına iki parola. Üretimde ikisi de bir sır yöneticisinden gelmeli (step-11).
* Kötü: uygulama açılırken göç, birden çok kopya aynı anda açılırsa Flyway'in kilidiyle (PostgreSQL advisory lock)
  sıraya girer; uzun bir göç açılışı geciktirir ve sağlık denetimini zaman aşımına uğratabilir. Kubernetes adımında
  (step-11) ayrı bir göç işi yeniden değerlendirilir.
* Kötü: geri dönüşü olmayan değişiklik (sütun silmek) için "genişlet, taşı, daralt" (expand/contract) gerekir;
  sıfır kesintili dağıtım bunu ister. İlk kez gerektiğinde ele alınır.
* Kötü: migration'ı olmayan servislerde açılışta "No migrations found" uyarısı.

### Doğrulama

* Elle (compose PostgreSQL, sıfırdan): `inventory_owner` tablo açtı; `inventory` satır ekledi ve okudu; `inventory`'nin
  `CREATE TABLE`'ı "permission denied for schema inventory", `DROP` ve `ALTER`'ı "must be owner of table" ile reddedildi;
  iki rol de `booking` şemasına erişemedi.
* `AbstractPostgresIsolationIT` (7 test) dört serviste: uygulamanın rolü ve şeması; tabloların ve geçmiş tablosunun
  sahibi `<servis>_owner`; her göç edilmiş tabloda veri yetkileri var, `TRUNCATE` yok; `CREATE` yok; geçmiş tablosunda
  `DELETE` ve `UPDATE` reddedilir; public ve başka şemalar kapalı.
* `EventTableIT` (4 test): satır yazılır, `timestamptz` UTC olarak geri gelir; kapasite 0, boş ad/mekân ve bilinmeyen
  durum `23514` (check ihlali) ile reddedilir.
* `PersistenceDefaultsEnvironmentPostProcessorTest`: Flyway ayarları, parolalar yalnızca `local`'de, şema adı en çok 57
  karakter (`_owner` ekiyle 63).
* `migrations-immutable.sh` dört durumla denendi: aynı (0), değişmiş (1), silinmiş (1), değişmiş `R__` (0).

## Seçeneklerin Artı ve Eksileri

### Flyway (seçilen)

* İyi: göç düz SQL; öğrenilecek ayrı bir dil yok. Spring Boot otomatik yapılandırır.
* İyi: Community sürümü Apache 2.0.
* Kötü: `undo`, dry-run ve bazı denetimler ücretli sürümde (Teams/Enterprise).
* Kötü: PostgreSQL desteği ayrı modül (`flyway-database-postgresql`); unutulursa uygulama açılmaz.

### Liquibase 5

* İyi: rollback ücretsiz; XML/YAML/SQL changelog; veritabanından bağımsız değişiklik tipleri.
* Kötü: 5.0'dan beri FSL-1.1-ALv2 lisansı: OSI anlamında açık kaynak değil (her sürüm iki yıl sonra Apache 2.0'a
  döner). Uzantılar ve bazı sürücüler artık ayrı kuruluyor; katkı için CLA gerekiyor.
* Kötü: changelog biçimi, düz SQL'e göre öğrenilecek bir katman daha.

### Atlas (deklaratif)

* İyi: istenen şema yazılır, fark hesaplanır; göç denetimi (lint) güçlü.
* Kötü: Go CLI; Spring Boot entegrasyonu yok, uygulama açılırken çalışmaz. Java dünyasında az kullanılıyor.

### Hibernate `ddl-auto` / `spring.sql.init`

* İyi: kurulum yok.
* Kötü: sürüm ve geçmiş yok. `ddl-auto=update` sütun silmez, tipi değiştirmez; üretimde güvenilmez. Kalıcılık
  teknolojisi (step-02.3) henüz seçilmedi; şema ona bağlanmamalı.

### Uygulama açılırken (seçilen)

* İyi: yerelde, testlerde ve üretimde tek yol; ek adım yok. Uygulama, şeması hazır olmadan trafik almaz.
* Kötü: uzun göç açılışı geciktirir; uygulamanın göç rolünün parolasını da bilmesi gerekir.

### Ayrı adım (Gradle görevi ya da CI işi)

* İyi: göç ile dağıtım ayrı izlenir; uygulama göç rolünün parolasını bilmez.
* Kötü: yerelde unutulabilecek bir adım daha; uygulama açılırken yalnızca doğrular. Kubernetes'te (step-11) init
  container ya da Job olarak yeniden değerlendirilir.

### İki rol (seçilen)

* İyi: en az yetki; SQL injection şemayı bozamaz.
* Kötü: iki parola, hazırlık betiğinde varsayılan yetkiler.

### Tek rol

* İyi: daha basit.
* Kötü: uygulama `DROP TABLE` yapabilir.

### event tablosu şimdi (seçilen)

* İyi: göç, kalıcılık teknolojisinden bağımsız ve gerçek bir örnekle öğrenilir; jOOQ seçilirse kod üretimi bu
  göçlerden yapılabilir.
* Kötü: tablo bir adım boyunca kullanılmaz (bellek içi depo sürüyor).

### Yalnızca altyapı

* İyi: tablo ile adapter birlikte gelir.
* Kötü: bu adımın testleri yalnızca boş bir geçmiş tablosunu görür.

## Ek Bilgiler

* **İlgili kararlar:** ADR-0002 (sürümler BOM'dan), ADR-0016 (`PLT-SYS-0003`), ADR-0018 (`local` profili), ADR-0020
  (CI), ADR-0022 (tek veritabanı, servis başına şema). Sonraki: step-02.3 (kalıcılık teknolojisi ve inventory-service
  adapter'ı), step-11 (sırlar, Kubernetes'te göç).
* **Kaynaklar:**
  * [Spring Boot: Database Initialization (Flyway, ayrı kullanıcı)](https://docs.spring.io/spring-boot/how-to/data-initialization.html)
  * [Spring Boot 4.2: Flyway auto-configuration](https://docs.spring.io/spring-boot/4.2/appendix/auto-configuration-classes/spring-boot-flyway.html)
  * [Maven Central: spring-boot-starter-flyway](https://central.sonatype.com/artifact/org.springframework.boot/spring-boot-starter-flyway)
  * [Redgate Flyway: Validate Migration Naming](https://documentation.red-gate.com/fd/flyway-validate-migration-naming-setting-277579047.html)
  * [Redgate Flyway: Undo migrations (Teams)](https://documentation.red-gate.com/fd/undo-migrations-273973334.html)
  * [Redgate Flyway: komutlar ve sürümleri](https://documentation.red-gate.com/fd/reference/commands)
  * [Redgate Flyway: v12'ye yükseltme](https://documentation.red-gate.com/fd/flyway-v12-updating-from-v11-329777771.html)
  * [Redgate Flyway: Engine sürüm notları](https://documentation.red-gate.com/flyway/release-notes-and-older-versions/release-notes-for-flyway-engine)
  * [PostgreSQL 18: ALTER DEFAULT PRIVILEGES](https://www.postgresql.org/docs/18/sql-alterdefaultprivileges.html)
  * [PostgreSQL 18: Privileges](https://www.postgresql.org/docs/18/ddl-priv.html)
  * [Liquibase: Community için FSL](https://www.liquibase.com/blog/liquibase-community-for-the-future-fsl)
  * [Liquibase Community 5.0 sürüm notları](https://docs.liquibase.com/community/release-notes/5-0)
  * [Liquibase forumu: lisans değişikliği ve 4.x'in sonu](https://forum.liquibase.org/t/license-change-and-liquibase-4-x-end-of-life/10685)
  * [Atlas: Flyway undo alternatifi](https://www.atlasgo.io/guides/flyway-undo-alternative)
  * [Gist: Flyway/Liquibase için sahip ve uygulama kullanıcısı](https://gist.github.com/zaenk/2e9c1936663caae71b212f056b5dfb5f)
