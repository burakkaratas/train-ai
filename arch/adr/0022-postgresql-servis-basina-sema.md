---
status: "accepted"
date: 2026-12-15
decision-makers: [proje ekibi]
---

# PostgreSQL: tek veritabanı, servis başına rol ve şema; bağlantı ayarları platform-starter'da, testlerde kendiliğinden Testcontainers

> **step-02.2 (ADR-0023) ile değişti:** servis başına tek rol yerine iki rol var. Şemanın sahibi `inventory_owner`
> (Flyway), uygulamanın rolü `inventory` ise yalnızca veri okuyup yazabiliyor. Aşağıdaki "servisin rolü şemanın sahibidir"
> ifadeleri step-02.1'in durumudur.

## Bağlam ve Problem

inventory-service etkinlikleri bellekte tutuyor (`InMemoryEventRepository`, step-01.12): servis yeniden başlayınca her
şey kayboluyor. Booking, payment ve notification da yakında kalıcı veri tutacak. step-02 kalıcılığı getiriyor; ilk
alt adım veritabanının kendisi: hangi sunucu, servislerin verisi nasıl ayrılır, servis nasıl bağlanır, testler hangi
veritabanına karşı çalışır.

Mikroservislerde temel kural: **bir servisin verisine yalnızca o servis erişir** (ADR-0005). Başka servisin
tablosunu doğrudan okuyan servis, o tablonun biçimine bağlanır; iki servis artık birlikte değişmek zorundadır.
Kuralın belgede yazması yetmez; veritabanı da zorlamalı.

Kural yine geçerli: ortak parçalar yedi projede ortak yerden (build-logic, platform-starter, testFixtures) gelir.
Gateway durumsuzdur, veritabanı almaz.

## Karar Etkenleri

* **Sınır veritabanında zorlanmalı.** Yanlışlıkla yazılmış bir `JOIN` ya da başka şemaya `SELECT` çalışmamalı.
* **Yerelde hafif olmalı.** Geliştirici makinesinde Keycloak, onun veritabanı ve servisler zaten çalışıyor.
* **Test ile yerel ortam aynı olmalı.** Testteki yetki modeli yereldekinden farklıysa testler yanlış güven verir.
* **Servis kodu bağlantıyla uğraşmamalı.** Dört serviste aynı ayarlar dört kez yazılmamalı.
* **Üretimde gizli bilgi kod ya da varsayılan olmamalı.** Parola ortamdan gelmeli; unutulursa servis açılmamalı.
* **Sürüm olgun olmalı.** Göç aracı (Flyway, step-02.2) ve sürücü resmi olarak desteklemeli.

## Değerlendirilen Seçenekler

Veri ayrımı:

* Tek veritabanı, servis başına rol ve şema
* Tek sunucu, servis başına veritabanı
* Servis başına ayrı PostgreSQL sunucusu

Hangi projeler:

* Dört servis şimdi, gateway yok
* Yalnızca inventory-service, diğerleri kendi adımında
* Beş proje, gateway dahil

Yerel ortam:

* `compose.yaml` + platform-starter varsayılanları
* Spring Boot Docker Compose desteği (`spring-boot-docker-compose`)
* Geliştirmede Testcontainers (`bootTestRun`)

Testlerdeki bağlantı:

* testFixtures'ta kendiliğinden bağlanan container (`ContextCustomizerFactory`)
* Spring Boot `@ServiceConnection`
* Her test sınıfında `@DynamicPropertySource`

Sürüm:

* PostgreSQL 18.7
* PostgreSQL 19.0

## Karar

**PostgreSQL 18.7'de tek veritabanı (`reservation`); her servisin kendi rolü ve o role ait, aynı adlı bir şeması
(`inventory`, `booking`, `payment`, `notification`). Rol yalnızca kendi şemasına erişir. Servis şemasının adını verir,
bağlantı ayarları platform-starter'dan gelir; testlerde aynı hazırlık betiğiyle açılan bir Testcontainers PostgreSQL'i
her Spring testine kendiliğinden bağlanır.**

Bu, PostgreSQL belgesindeki "kullanıcıya özel şema" desenidir: her rol için aynı adlı bir şema açılır
(`CREATE SCHEMA inventory AUTHORIZATION inventory`), kimse public şemasına yazamaz. Varsayılan `search_path` `$user` ile
başladığı için rol kendi şemasında çalışır. microservices.io'nun sınıflamasında "schema-per-service".

### Ayrıntılar

* **Hazırlık betiği** (`postgres/init/10-service-schemas.sh`): compose'da `/docker-entrypoint-initdb.d`'ye bağlanır,
  veri klasörü boşken bir kez çalışır. Her servis için:
  * `CREATE ROLE <servis> LOGIN PASSWORD ...`, `GRANT CONNECT ON DATABASE reservation`,
  * `CREATE SCHEMA <servis> AUTHORIZATION <servis>`, `ALTER ROLE <servis> SET search_path = <servis>`.
  * Herkesten: public şemasındaki her yetki, `reservation` veritabanında CONNECT ve TEMP, bakım veritabanı
    `postgres`'te CONNECT. Ölçüldü: bu satır yokken servis rolü `postgres` veritabanına bağlanabiliyordu.
  * Parolalar ortamdan (`INVENTORY_DB_PASSWORD`, ...), yerel varsayılan servisin adı. psql değişkenleriyle tırnaklanır,
    SQL'e elle eklenmez.
* **platform-starter `PersistenceDefaultsEnvironmentPostProcessor`:** servis `reservation.persistence.schema: inventory`
  yazar; gerisi en düşük öncelikle eklenir: `spring.datasource.url` (`localhost:5432/reservation`), kullanıcı (şemanın
  adı), HikariCP `schema` ve havuz adı. Ortam değişkenleri (`SPRING_DATASOURCE_URL`, ...) her zaman üstün gelir.
  * **Parola yalnızca `local` profilinde** (bootRun, ADR-0018) varsayılanlı. Üretimde verilmezse bağlantı açılmaz.
  * Şema adı rol adı ve SQL tanımlayıcısıdır: küçük harf, rakam, alt çizgi. Başka bir ad uygulamayı açmaz
    (`PLT-SYS-0003`). Ayar yoksa (gateway) hiçbir şey eklenmez.
* **build-logic `reservation.persistence`:** `spring-boot-starter-jdbc` (HikariCP, `/actuator/health`'te `db` bileşeni)
  ve çalışma anında PostgreSQL sürücüsü. Dört servis uygular. Kalıcılık teknolojisi (JPA, Spring Data JDBC, jOOQ)
  step-02.3'te; şimdilik düz JDBC.
* **Testler (platform-starter testFixtures):**
  * `ReservationPostgres`: `postgres:18.7`, aynı hazırlık betiği container'ın ilk açılışında çalışır (betik kopyalanmaz,
    build sırasında testFixtures jar'ına eklenir; Keycloak'ın realm dosyası gibi). JVM başına bir container.
  * `ReservationPostgresContextCustomizerFactory` (`META-INF/spring.factories`): ortamda
    `reservation.persistence.schema` varsa container'ı başlatır ve yalnızca adresi ve parolayı çevirir. Kullanıcı ve
    şema uygulamanın kendi ayarlarından gelir: test servisin kendi rolüyle bağlanır. Servis testleri hiçbir şey
    yazmaz; gateway'de ayar olmadığı için container hiç başlamaz.
  * `AbstractPostgresIsolationIT`: servis kendi rolüyle ve kendi şemasına bağlanıyor, orada tablo açabiliyor;
    public'e ve diğer üç servisin şemasına yazamıyor ve okuyamıyor (SQLSTATE `42501`). Dört serviste beş satırlık
    alt sınıf.
  * JDBC testFixtures'ta yalnızca derleme için (`compileOnly`): gateway'in testlerine DataSource auto-configuration'ı
    girmez.
* **Keycloak'ın veritabanı ayrı kalır** (`keycloak-db`, ADR-0012): kimlik sağlayıcı ayrı bir sistemdir; sürümü
  Keycloak'a bağlıdır.

### Neden `@ServiceConnection` değil?

Spring Boot'un `@ServiceConnection`'ı bağlantıyı container'ın kendi kullanıcısıyla kurar; o kullanıcı veritabanının
sahibidir. Testler her yere yazabilen bir kullanıcıyla çalışırdı: yetki hatası testte görünmez, üretimde patlar.
Burada test, uygulamanın üretimdeki gibi kendi rolüyle bağlanır. Ayrıca `@ServiceConnection` her test sınıfına ya da
bir test yapılandırmasına eklenmeli; customizer hiçbir şey istemez.

### Neden 18.7, 19.0 değil?

PostgreSQL 19.0, 19 Kasım 2026'da çıktı. Spring Boot 4.2'nin yönettiği Flyway 12.11; Redgate'in desteklenen sürümler
sayfası PostgreSQL'i 18'e kadar listeliyor (19'da "doğrulanmamış sürüm" uyarısı bildiriliyor). Keycloak 26.8 de 18'e
kadar destekliyor; iki veritabanı aynı sürümde kalır. 19'a geçiş Flyway'in desteğiyle birlikte, Dependabot'un büyük
sürüm PR'ı yerine elle (ADR-0021'de postgres'in büyük sürümü Dependabot'ta hariç).

### Ne nerede?

| Dosya                                                                   | Ne yapar                                           |
| ----------------------------------------------------------------------- | -------------------------------------------------- |
| `compose.yaml` (`postgres`)                                             | Yerelde PostgreSQL 18.7, `localhost:5432`          |
| `postgres/init/10-service-schemas.sh`                                   | Roller, şemalar, yetkiler (compose ve testler)     |
| `platform-starter/.../persistence/PersistenceDefaultsEnvironmentPostProcessor` | Bağlantı varsayılanları                     |
| `build-logic/.../reservation.persistence.gradle.kts`                      | JDBC ve sürücü; dört servis uygular                |
| `platform-starter/src/testFixtures/.../ReservationPostgres`, `...ContextCustomizerFactory` | Testlerde PostgreSQL, kendiliğinden |
| `platform-starter/src/testFixtures/.../AbstractPostgresIsolationIT`     | Veritabanı sınırının testi                         |
| `<servis>/src/main/resources/application.yaml`                          | `reservation.persistence.schema`                     |

### Sonuçlar

* İyi: servisler birbirinin tablosunu okuyamaz; deneme `permission denied for schema` ile kırılır.
* İyi: yerelde tek container; dört servis aynı sunucuyu ve aynı yedekleme ve bakım düzenini paylaşır.
* İyi: test ile yerel ortam aynı betikle hazırlanır; testteki yetki hatası yereldekiyle aynıdır.
* İyi: servis kodunda bağlantı ayarı yok; tek satır: şemanın adı.
* Kötü: dört servis tek sunucuyu paylaşır; biri sunucuyu yorarsa (uzun sorgu, kilit) diğerleri etkilenir. Üretimde
  servisler aynı betik ve aynı ayarlarla ayrı sunuculara taşınabilir: yalnızca `SPRING_DATASOURCE_URL` değişir.
* Kötü: rol ve şema yeni bir servis için iki yere eklenir: hazırlık betiği ve `AbstractPostgresIsolationIT`'in
  listesi.
* Kötü: yönetici kullanıcısı (`postgres`) yine her yere erişir; yalnızca hazırlık ve bakım içindir, servisler
  kullanmaz.
* Bilinen: aynı rol hem tablo açar hem veri yazar. Göçleri ayrı bir rolle çalıştırmak (DDL yetkisi yalnızca göç
  rolünde) step-02.2'de Flyway'le birlikte değerlendirilecek.

### Doğrulama

* Compose'da elle (`psql`, host'tan port üzerinden): `inventory` olarak `current_user`, `current_schema()` = `inventory`;
  kendi şemasında `CREATE TABLE` çalışıyor; `public.t` ve `booking.t` için `permission denied for schema`;
  `booking`'in tablosunu okuma da reddediliyor; yanlış parola reddediliyor; `postgres` veritabanına bağlanma
  "User does not have CONNECT privilege".
* platform-starter: varsayılanların birim testleri (adres, kullanıcı, şema, havuz; parola yalnızca `local`'de;
  ortam değişkeni üstün; şemasız proje; geçersiz ad).
* Dört servis: `PostgresIsolationIT` (4 test) ve sağlık testi (`/actuator/health` UP, `db` bileşeni dahil) gerçek
  PostgreSQL'e karşı geçti.
* Testin kendisi denendi: hazırlık betiğine geçici olarak `GRANT ALL ON SCHEMA public TO PUBLIC` eklenince
  `cannotWriteToPublic` kırıldı.
* Yerelde `bootRun` (booking-service, compose'daki PostgreSQL): `/actuator/health` UP; PostgreSQL durdurulunca DOWN,
  açılınca yeniden UP. `pg_stat_activity`: 10 bağlantı (HikariCP varsayılanı), kullanıcı `booking`.
* Yedi proje tek tek build edildi, hepsi geçti; gateway'in testleri PostgreSQL container'ı başlatmadı.
* Bilinen: bu makinede paralel `buildAll` bir kez bellek yetmediği için kırıldı ("paging file is too small";
  payment-service'te Testcontainers o anda Docker'a ulaşamadı). Aynı anda beş JVM, Keycloak ve PostgreSQL
  container'ları açılıyor. Kırılan iki proje tek başına geçti. CI'da her proje ayrı makinede (ADR-0020).

## Seçeneklerin Artı ve Eksileri

### Tek veritabanı, servis başına rol ve şema (seçilen)

* İyi: PostgreSQL'in belgelenmiş güvenli şema deseni; en hafif ayrım (microservices.io: en düşük ek yük).
* İyi: tek bağlantı adresi; yerelde tek container.
* Kötü: yetkiler tek bir veritabanında; yanlış bir `GRANT` iki servisi gizlice bağlayabilir. Bu yüzden sınırın kendisi
  testli (`AbstractPostgresIsolationIT`).

### Tek sunucu, servis başına veritabanı

* İyi: PostgreSQL veritabanları arasında sorgu yazılamaz; sınırı yetki değil yapı zorlar.
* Kötü: servis başına ayrı bağlantı adresi ve ayrı veritabanı bakımı. Yetki hatasına karşı koruma güçlü, ama aynı
  sunucu paylaşımı (kaynak, sürüm) yine ortak.

### Servis başına ayrı PostgreSQL sunucusu

* İyi: en güçlü ayrım; kaynak, sürüm ve bakım bağımsız. Üretimde çoğu zaman hedef budur.
* Kötü: yerelde dört container ve dört kat bellek. Bu karar üretimde buna geçişi engellemez: yalnızca adres değişir.

### Dört servis şimdi, gateway yok (seçilen)

* İyi: ortak parçalar dört serviste birden denenir; booking ve payment iş mantığı gelince (step-05) hazırdır.
* Kötü: üç serviste henüz tablo yok; bağlantı havuzu boşuna açılır (havuz tembel; sağlık denetimi bağlanır).

### Yalnızca inventory-service

* Kötü: ortak parçalar tek serviste denenmiş olur; "her özellik her projede" kuralına aykırı.

### Beş proje, gateway dahil

* Kötü: gateway'i durumlu yapar; sağlam bir gerekçe yok. Hata kataloğunun veritabanı katmanı (step-02.5) gateway'de
  classpath'le sınırlı kalabilir; orada ayrıca karar verilecek.

### `compose.yaml` + platform-starter varsayılanları (seçilen)

* İyi: ek bağımlılık yok; Keycloak'la aynı düzen (`docker compose up -d`).
* Kötü: geliştirici compose'u kendisi başlatır; başlatmazsa servis bağlanamaz (sağlık DOWN).

### Spring Boot Docker Compose desteği

* İyi: `bootRun` compose'u kendisi başlatır ve bağlantı bilgisini okur.
* Kötü: bağlantıyı container'ın yönetici kullanıcısıyla kurar (`@ServiceConnection` gibi), servis rolüyle değil;
  `bootRun` Docker'a bağlı olur; beş servis tek compose dosyasını yönetmeye çalışır.

### Geliştirmede Testcontainers

* Kötü: veri her açılışta kaybolur; compose'daki Keycloak'tan ayrı çalışır.

### Kendiliğinden bağlanan container (seçilen) / `@ServiceConnection` / `@DynamicPropertySource`

* Seçilen: test hiçbir şey yazmaz, servisin kendi rolüyle bağlanır, bağlam önbelleği korunur.
* `@ServiceConnection`: yönetici kullanıcısıyla bağlanır (yukarıda).
* `@DynamicPropertySource` her sınıfta: tekrar; unutulan bir sınıf yerel veritabanına bağlanmaya çalışır.

### PostgreSQL 18.7 (seçilen) / 19.0

* 18.7: Flyway, sürücü ve Keycloak resmi olarak destekliyor; olgun bir küçük sürüm.
* 19.0: en yeni özellikler, ama bir aylık x.0 sürümü ve Flyway desteği henüz resmi değil.

## Ek Bilgiler

* **İlgili kararlar:** ADR-0005 (bağımsız servisler), ADR-0012 (Keycloak'ın veritabanı), ADR-0013 (testFixtures'ta
  Testcontainers deseni), ADR-0016 (`PLT-SYS-0003`), ADR-0018 (`local` profili), ADR-0021 (Dependabot'ta postgres'in
  büyük sürümü hariç). Sonraki: step-02.2 (Flyway), step-02.3 (kalıcılık teknolojisi).
* **Kaynaklar:**
  * [PostgreSQL 18: Schemas, usage patterns](https://www.postgresql.org/docs/18/ddl-schemas.html)
  * [PostgreSQL 15 sürüm notları (public şemasında CREATE kaldırıldı)](https://www.postgresql.org/docs/release/15.0/)
  * [PostgreSQL 19 yayımlandı (2026-11-19)](https://www.postgresql.org/about/news/postgresql-19-released-3449/)
  * [Docker Hub: postgres (initialization scripts)](https://hub.docker.com/_/postgres)
  * [microservices.io: Database per service](https://microservices.io/patterns/data/database-per-service.html)
  * [Redgate Flyway: desteklenen veritabanları ve sürümler](https://documentation.red-gate.com/fd/supported-databases-and-versions-143754067.html)
  * [Spring Boot: Testcontainers](https://docs.spring.io/spring-boot/reference/testing/testcontainers.html)
  * [Spring Framework: Context customizers](https://docs.spring.io/spring-framework/reference/testing/testcontext-framework/ctx-management/context-customizers.html)
* **Güncelleme (2026-12-20, [ADR-0064](0064-kubernetes-kaynaklari-jvm-bellek-dagilimi.md)):** her kopya Hikari ile 10 bağlantı
  tutar (`maximumPoolSize` varsayılanı, `minimumIdle` ona eşit); Kubernetes'te dört veritabanı servisi × 2 kopya × 10 = 80, rolling
  update'in geçici kopyalarıyla 100'ü aştı ve yeni kopyalar `remaining connection slots are reserved` ile açılamadı. PostgreSQL
  `max_connections=200` (compose ve Helm); bütçe: `max_connections ≥ Σ servis (kopya + surge) × havuz + superuser_reserved + yedek`.
  AWS'de RDS parametre grubu (sınır örnek belleğinden türer) ya da RDS Proxy.
* **Güncelleme (2026-12-21, [ADR-0072](0072-kafka-avro-olaylar-bildirim.md)):** şema kayıt servisi (Apicurio Registry 3) aynı veritabanında kendi rolü ve
  şemasıyla: `registry` (hazırlık betiği `10-service-schemas.sh`, parola `REGISTRY_DB_PASSWORD`). Betik yalnızca boş veri
  klasöründe çalışır: var olan compose ve kind veritabanında rol bir kez elle açılır (step-08.2 "Kendin dene").
