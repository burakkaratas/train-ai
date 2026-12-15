# step-02.2: Şema göçleri, Flyway

Karar: [ADR-0023](../adr/0023-sema-gocleri-flyway.md)

## Bu adımda ne yaptık?

step-02.1 veritabanını ve şemaları kurdu ama tablo açmadı. Bu adımda tabloları sürümlü SQL dosyaları (göçler)
açıyor. Uygulama açılırken Flyway bunları sırayla ve her biri bir kez olacak şekilde çalıştırıyor. Bir de yetki
ayrımı geldi: tabloları açan rol ile uygulamanın bağlandığı rol artık farklı.

```text
postgres/init/10-service-schemas.sh   her servise iki rol: event_owner (şemanın sahibi), event (yalnızca veri)
platform-starter/
├── .../persistence/PersistenceDefaultsEnvironmentPostProcessor    Flyway: kullanıcı, şema, yerler, ad denetimi
└── src/main/resources/com/ticketing/platform/persistence/flyway/
    └── afterMigrate.sql                                          göç geçmişi uygulamaya salt okunur
build-logic/.../ticketing.persistence.gradle.kts      + spring-boot-starter-flyway, flyway-database-postgresql
event-service/src/main/resources/db/migration/
└── V1__create_event.sql                              ilk tablo
.github/workflows/migrations.yml                      PR'da uygulanmış göç değişmez
```

1. **Göç = sürümlü SQL dosyası.** `V1__create_event.sql`: `V`, sürüm, iki alt çizgi, açıklama. Flyway, uyguladığı
   her dosyayı şemadaki `flyway_schema_history` tablosuna checksum'ıyla birlikte yazar. Bir sonraki açılışta yalnızca
   yeni dosyaları çalıştırır.
2. **İki rol.** Flyway `event_owner` ile bağlanır ve tabloları o açar. Uygulama `event` ile bağlanır: tabloda
   `SELECT, INSERT, UPDATE, DELETE` yapabilir, ama `CREATE`, `DROP`, `ALTER` ve `TRUNCATE` yapamaz. Yeni tablolar bu
   yetkileri `ALTER DEFAULT PRIVILEGES` ile kendiliğinden alır.
3. **Servis yalnızca SQL yazar.** Flyway'in bütün ayarları platform-starter'dan gelir. Dört servis de aynı ayarla
   çalışır; event-service dışındakilerin henüz göçü yok.
4. **Değişmezlik iki yerde denetlenir.** Uygulanmış bir dosya değişirse Flyway checksum uyuşmazlığını görür ve
   uygulama açılmaz. CI'daki `migrations.yml` ise aynı hatayı, PR birleşmeden önce, hedef dalla karşılaştırarak
   yakalar.

## Öğrenilecekler

* **Göçler yalnızca ileri gider.** Uygulanmış bir dosya bir daha değiştirilmez. Yanlışı düzeltmek için de yeni bir
  dosya yazılır (`V2__...`). Flyway Community'de `undo` yok; olsaydı bile üretimde veri kaybettirebilirdi.
* **Boş veritabanında her göç çalışır.** Testler her seferinde sıfırdan açılan bir veritabanı kullanır, bu yüzden
  değiştirilmiş bir V1 testte sorun çıkarmaz. Sorun üretimde, uygulama açılırken çıkar. CI kontrolü bu boşluğu
  kapatıyor.
* **Varsayılanlar her zaman güvenli değildir.** Flyway, adı kurala uymayan dosyayı (`V2_add_x.sql`: tek alt çizgi)
  varsayılan olarak **sessizce atlar**. Tablo açılmaz, uygulama da açılır. Hata ancak sorgu çalışınca görünür.
  `validate-migration-naming=true` ile uygulama hiç açılmaz.
* **Varsayılan yetkiler her tabloya uygulanır.** Flyway'in kendi geçmiş tablosu da buna dahil. Uygulama geçmişi
  silebilseydi Flyway bütün göçleri yeniden çalıştırmaya kalkardı. `afterMigrate.sql` bunu her migrate'ten sonra
  geri alıyor. Bunu testi yazarken fark ettik.
* **Veritabanı kısıtları ikinci savunma hattıdır.** `check (capacity > 0)` domain kuralının kopyası. Kullanıcıya
  dönen hata kodu yine domain'den gelir (`EVT-VAL-0003`); kısıt ise domain'i atlayan bir yazmayı, elle SQL ya da
  hatalı bir adapter'ı durdurur.
* **`timestamptz`, `timestamp` değil.** `timestamptz` anı UTC olarak saklar. Saat dilimsiz `timestamp`, onu okuyan
  sunucunun saat dilimine göre kayar.

## Kendin dene

Hazırlık betiği değişti (iki rol). Eski veri klasörü varsa silin:

```powershell
docker compose down -v postgres
docker compose up -d --wait postgres
cd event-service; ./gradlew bootRun
```

Logda Flyway:

```text
Migrating schema "event" to version "1 - create event"
Successfully applied 1 migration to schema "event", now at version v1
Executing SQL callback: afterMigrate
```

Uygulamanın rolüyle bağlanın (parola rolün adı):

```powershell
docker run --rm -it -e PGPASSWORD=event postgres:18.7 psql -h host.docker.internal -U event -d ticketing
```

```sql
\dt                                           -- event, flyway_schema_history; sahibi event_owner
select version, description, installed_by from flyway_schema_history;   -- 1 | create event | event_owner
insert into event values (gen_random_uuid(), gen_random_uuid(), 'Konser', 'Harbiye', now() + interval '1 day', 100, 'DRAFT');
                                              -- INSERT 0 1
insert into event values (gen_random_uuid(), gen_random_uuid(), 'Konser', 'Harbiye', now(), 0, 'DRAFT');
                                              -- ERROR: ... violates check constraint "event_capacity_check"
drop table event;                             -- ERROR: must be owner of table event
create table t (id int);                      -- ERROR: permission denied for schema event
delete from flyway_schema_history;            -- ERROR: permission denied for table flyway_schema_history
delete from event;
```

Uygulanmış bir göçü değiştirin ve uygulamayı yeniden açın:

```powershell
Add-Content event-service/src/main/resources/db/migration/V1__create_event.sql "-- değişti"
./gradlew bootRun     # Migration checksum mismatch for migration version 1 ... uygulama açılmaz
git checkout event-service/src/main/resources/db/migration/V1__create_event.sql
```

## Alıştırmalar

1. **İkinci göç.** event-service'e `V2__add_event_description.sql` ekleyin
   (`alter table event add column description varchar(2000);`). `bootRun` ile açın. `flyway_schema_history`'de kaç
   satır var? Uygulamanın rolü yeni sütunu okuyabiliyor mu, neden ayrı bir `GRANT` gerekmedi?
2. **Kötü ad.** Dosyayı `V2_add_event_description.sql` (tek alt çizgi) olarak yeniden adlandırın. Uygulama neden
   açılmıyor? `PersistenceDefaultsEnvironmentPostProcessor`'da `validate-migration-naming` satırını silseydiniz ne
   olurdu?
3. **Aynı sürüm iki dalda.** İki ayrı dalda `V2__a.sql` ve `V2__b.sql` açılıp ikisi de birleşirse ne olur? Tarih
   damgalı sürümler (`V20261215093000__...`) bu sorunu çözer mi, yerine hangi sorunu getirir?
4. **CI denetimi.** `.github/scripts/migrations-immutable.sh`'ı yerelde çalıştırın: bir klasöre eski `V1`'i
   koyun, depodakini değiştirin. `R__` ile başlayan bir dosya neden denetlenmiyor?
5. **Yetkiyi bozun.** Hazırlık betiğindeki `ALTER DEFAULT PRIVILEGES ... ON TABLES` satırını silin,
   `cd event-service && ./gradlew integrationTest` çalıştırın. Hangi testler kırılıyor? Üretimde bu hata ne zaman
   ortaya çıkardı?
6. **Sütun silmek.** `name` sütununu `title` diye yeniden adlandırmak istiyoruz, ama uygulamanın eski sürümü de yeni
   sürümüyle bir süre aynı anda çalışacak. Bunu tek bir göçle yapmak neden kesinti yaratır? "Genişlet, taşı, daralt"
   adımlarını göç dosyaları olarak yazın.

## Sonraki adım

`step-02.3`: kalıcılık teknolojisi (JPA/Hibernate 7, Spring Data JDBC ya da jOOQ). event-service'in bellek içi deposu
yerini `event` tablosunu kullanan bir adapter'a bırakır.
