---
status: "accepted"
date: 2026-12-23
decision-makers: [proje ekibi]
---

# ClickHouse 26.8 LTS compose'da ve testte: kullanıcılar `users.xml`'de bildirimsel (sahip, tek yazar, iki salt okur), `default` yok, parolalar ortamdan; testte aynı dosya, Testcontainers modülü değil

## Bağlam ve Problem

ADR-0078 okuma modelinin deposunu ClickHouse 26.8 LTS seçti: tek yazar (`reporting_ingest`), salt okur okuyucular.
Bu adım ClickHouse'u yerelde (compose) ve testte kurar. Sorular: kullanıcılar ve yetkiler nerede tanımlanır, test
yereldekiyle nasıl aynı kalır, okuyucunun sınırları neler, imajı ne denetler?

Projede iki örnek var: PostgreSQL'de servis başına sahip ve uygulama rolü (ADR-0022, ADR-0023), Redis'te servis başına
ACL kullanıcısı (ADR-0029). İkisinde de compose ile test aynı hazırlık dosyasını kullanır ve yalıtımı bir IT sınar.

## Karar Etkenleri

* En az yetki: yazar okuyamaz, okuyucu yazamaz, kimse başka veritabanına dokunamaz. Satır politikasına (14.7) yalnızca
  salt okur kullanıcıda güvenilir (ClickHouse belgesi: yazma ve DDL politikayı atlatabilir).
* Parolasız bağlantı yok (Redis'te `default off`'un karşılığı).
* Test ile yerel aynı dosyadan; kind'da da aynı (14.13).
* Sırlar ortamdan, repoda değil (ADR-0045).
* İmajın sürümü sabit; Dependabot ve Trivy kapsar.

## Değerlendirilen Seçenekler

Kullanıcıların tanımı:

* `users.d/` altında bildirimsel XML, parola `from_env` (seçilen)
* SQL ile RBAC (`CREATE USER ... GRANT ...`), başlatma betiğinden
* İmajın ortam değişkenleri (`CLICKHOUSE_USER`, `CLICKHOUSE_PASSWORD`): tek kullanıcı

Test:

* `GenericContainer`, aynı `users.xml` (seçilen)
* Testcontainers'ın ClickHouse modülü (`ClickHouseContainer`)

## Karar

### Kullanıcılar

`infra/clickhouse/users.xml`, sunucuda `/etc/clickhouse-server/users.d/reservation.xml`:

| Kullanıcı | Yetki | Profil | İş |
| --- | --- | --- | --- |
| `default` | silinir (`remove="remove"`) | - | parolasız bağlantı yok |
| `admin` | her şey, `access_management` | `default` | elle bakım, testlerdeki denetim |
| `reporting_owner` | `reporting.*`: `CREATE DATABASE`, `CREATE TABLE/VIEW/DICTIONARY`, `ALTER`, `DROP`, `TRUNCATE`, `OPTIMIZE`, `SELECT`, `INSERT` | `writer` | şemanın sahibi: göçler (14.3) |
| `reporting_ingest` | `reporting.*`: yalnızca `INSERT` | `writer` | olayların tek yazarı (14.5) |
| `reporting_ro` | `reporting.*`: yalnızca `SELECT` | `reader`, kota `reader` | raporlar (14.4) |
| `grafana_ro` | `reporting.*`: yalnızca `SELECT` | `reader`, kota `reader` | ADMIN panoları (14.12) |

* **`reader` profili:** `readonly=1` (yazamaz, ayar değiştiremez: sınırı sorguda gevşetemez), `max_execution_time` 10 s,
  `max_rows_to_read` 100 milyon, `max_result_rows` 100 000 (`throw`). Kota: dakikada 1200 sorgu, kullanıcı başına
  (XML kotası kullanıcı adına göre tutulur: `reporting_ro` ile `grafana_ro` aynı kotayı paylaşmaz, ayrı sayılır).
* **`writer` profili:** `max_execution_time` 30 s.
* **Sahip ile yazar ayrı:** PostgreSQL'deki gibi. Uygulamanın çalışan kimliği tablo açamaz ve silemez; göçler ayrı
  kimlikle koşar.
* **Parolalar ortamdan** (`<password from_env="..."/>`): `CLICKHOUSE_ADMIN_PASSWORD`,
  `REPORTING_OWNER_CLICKHOUSE_PASSWORD`, `REPORTING_INGEST_CLICKHOUSE_PASSWORD`, `REPORTING_RO_CLICKHOUSE_PASSWORD`,
  `GRAFANA_RO_CLICKHOUSE_PASSWORD`. Compose ve test yerel varsayılanı verir: kullanıcının adı.
* **İmajın kendi kurulumu kapalı:** `CLICKHOUSE_SKIP_USER_SETUP=1`. Yoksa giriş betiği `default`'u yeniden yazar.
* **Veritabanını sahip açar** (`CREATE DATABASE IF NOT EXISTS reporting`, göç çalıştırıcısı, 14.3); başlatma betiği yok.

### Compose

`clickhouse` servisi: imaj `clickhouse/clickhouse-server:26.8.73.10-alpine`, HTTP portu 8123 (JDBC v2 HTTP konuşur),
`nofile` 262144 (ClickHouse'un önerisi), sağlık `GET /ping` (kimlik istemez). Kalıcılık yok: okuma modeli olaylardan
yeniden kurulur.

### Test

* `ReservationClickHouse` (platform testFixtures): `GenericContainer`, aynı `users.xml` (build'de classpath'e,
  Redis'in betiği gibi), aynı ortam değişkenleri; JVM başına bir container. `connect(user)` Spring'siz JDBC bağlantısı
  (`reporting` veritabanıyla); `connectToServer(user)` veritabanısız: veritabanı yokken ilki `UNKNOWN_DATABASE` verir.
  JDBC v2 bağlanırken kimlik sormaz, kimlik ilk sorguda doğrulanır; kimlik testleri bu yüzden sorgu çalıştırır.
* `ReservationClickHouseContextCustomizerFactory`: ortamda `reservation.clickhouse.database` varsa (reporting-service)
  veritabanısız adresi ve parolaları (`reservation.clickhouse.url`, `...owner/ingest/reader.password`) en yüksek
  öncelikle verir; veritabanını göç çalıştırıcısı açar (ADR-0080).
* `AbstractClickHouseIsolationIT`: kullanıcıların yalıtımı, doğrudan JDBC ile; platform `ClickHouseIsolationIT` ve
  reporting-service (14.4) bundan türer.
* Sürücü: `com.clickhouse:clickhouse-jdbc` 0.11.3 (JDBC v2).

### İmaj

* Dependabot'un `docker-compose` ekosistemi `infra/compose.yaml`'ı zaten tarıyor: ClickHouse da girer.
* CI'da yeni `infra-image` işi: imajı compose'dan okur, `ReservationClickHouse.IMAGE`'in aynı olduğunu denetler (Dependabot
  yalnızca compose'u yükseltir; test geride kalırsa iş düşer), servis imajlarıyla aynı Trivy raporu ve kapısı.

### Sonuçlar

* İyi, çünkü yetkiler tek dosyada ve okunur: compose, test ve kind aynı dosyayı kullanır.
* İyi, çünkü okuyucunun sınırları sunucuda: uygulama hatası ya da kötü bir sorgu sınırı aşamaz.
* İyi, çünkü yazar okuyamaz: tüketicinin hatası veri sızdıramaz; idempotentlik okumaya değil motora dayanır (14.5).
* Kötü, çünkü XML kullanıcıları SQL'le değiştirilemez; yetki değişikliği dosya ve yeniden yükleme ister (ClickHouse
  dosyayı izleyip yeniden okur).
* Kötü, çünkü parolalar düz metin ortam değişkeni; üretimde `password_sha256_hex` ve sır deposu (14.13, AWS).
* Kötü, çünkü `readonly=1` istemcinin oturum ayarı göndermesini de yasaklar: sürücü ayar gönderseydi okuyucu düşerdi.
  JDBC v2 0.11.3 varsayılanıyla göndermiyor (`readersOnlyRead` geçer); havuz ya da sürücü ayarı eklenirse okuyucu
  testi düşer.

### Doğrulama

* `ClickHouseIsolationIT` (platform) 8 test: `default` yok, yanlış parola, yazar yalnızca INSERT, iki okuyucu yalnızca
  SELECT, okuyucu sınırı gevşetemez, 100 milyonu aşan tarama `TOO_MANY_ROWS`, sahip yalnızca `reporting`'de DDL.
* Kır ve gör (step-14.2): `default` kalınca, okuyucu `readonly=0` olunca, yazara `SELECT` verilince, sahibin yetkisi
  `*.*` olunca, okunan satır sınırı kalkınca; beşi de bir testi düşürdü.
* Elle, kotayı 2'ye indirerek: `reporting_ro`'nun üçüncü sorgusu `QUOTA_EXCEEDED`, `grafana_ro`'nunki geçti (kullanıcı
  başına). Tablosuz `SELECT 1` kotaya sayılmadı, tablo ya da `numbers()` okuyan sorgu sayıldı.
* Elle, compose'da: `reporting_ro` `select version()` 26.8.73.10; `default` `Authentication failed`.

## Seçeneklerin Artı ve Eksileri

### Bildirimsel XML (seçilen)

* İyi, çünkü durum dosyada: kurulum sırası, başlatma betiği, "kullanıcı zaten var" durumu yok.
* İyi, çünkü `default`'u silmek tek satır.
* Kötü, çünkü XML; SQL RBAC'ın rol ve satır politikası yönetimi dosyada daha dağınık (14.7'de politika SQL'le, sahip
  kullanıcıyla).

### SQL RBAC, başlatma betiği

* İyi, çünkü ClickHouse'un önerdiği yol; rol, politika, kota aynı dilde.
* Kötü, çünkü betiği bir yönetici çalıştırmalı; imajın `docker-entrypoint-initdb.d`'si `default` ile çalışır, ve
  `default` kapalı. Erişim deposu kalıcı değilse her açılışta yeniden.

### İmajın ortam değişkenleri

* İyi, çünkü sıfır dosya.
* Kötü, çünkü tek kullanıcı: yazar ile okuyucu ayrılamaz.

### `GenericContainer` (seçilen)

* İyi, çünkü yereldeki dosyanın aynısı; Redis'le aynı düzen.
* Kötü, çünkü bekleme ve port elle.

### Testcontainers ClickHouse modülü

* İyi, çünkü hazır `JdbcDatabaseContainer`.
* Kötü, çünkü kendi kullanıcısını ortam değişkeniyle kurar ve varsayılan imajı eski (`24.x`); bu projenin kullanıcı
  modeliyle çatışır.

## Ek Bilgiler

* Ayar dosyaları ve `from_env`: <https://clickhouse.com/docs/operations/configuration-files>.
* Kullanıcılar ve profiller: <https://clickhouse.com/docs/operations/settings/settings-users>,
  <https://clickhouse.com/docs/operations/settings/settings-profiles>; sorgu sınırları
  <https://clickhouse.com/docs/operations/settings/query-complexity>; kotalar <https://clickhouse.com/docs/operations/quotas>;
  `readonly` <https://clickhouse.com/docs/operations/settings/permissions-for-queries>.
* Satır politikası ve salt okur kullanıcı: <https://clickhouse.com/docs/sql-reference/statements/create/row-policy>.
* İmaj: <https://hub.docker.com/r/clickhouse/clickhouse-server>; JDBC v2: <https://github.com/ClickHouse/clickhouse-java>.
* İlgili: ADR-0022, ADR-0023 (PostgreSQL'de sahip ve uygulama rolü), ADR-0029 (Redis ACL), ADR-0045 (profiller ve sırlar), ADR-0049
  (Trivy), ADR-0078 (okuma modeli). Issue #25.

**Güncelleme (step-14.6, [ADR-0083](0083-onceden-hesaplama-materialized-view.md)):** materialized view'lar şemanın
sahibinin yetkisiyle çalışır (`DEFINER = CURRENT_USER SQL SECURITY DEFINER`). Yan tümce yazılmayınca artımlı MV
ekleyenin yetkisini istedi: `reporting_ingest`'in INSERT'i kaynak tabloya SELECT yetkisi olmadığı için düştü. Yazar
yalnızca INSERT'le kalır; MV'ye yetki sahipten gelir.

**Güncelleme (step-14.7, [ADR-0084](0084-clickhouse-satir-politikasi.md)):** salt okur profil `readonly=1` kalır,
yalnızca kapsam ayarı `SQL_provider` değişebilir (`changeable_in_readonly`); sınırlar yine yükseltilemez. Sahip satır
politikası yaratır, değiştirir, siler (`CREATE`, `ALTER`, `DROP ROW POLICY ON reporting.*`). Sunucu ayarı yeni dosyada,
`infra/clickhouse/config.xml` (`config.d`): politikası olmayan kullanıcı politikalı tabloda satır görmez. Compose ve
testler aynı dosyayı kullanır.

**Güncelleme (step-14.8, [ADR-0085](0085-rapor-onbellegi-ve-sorgu-sinirlari.md)):** salt okur profile bellek sınırı (`max_memory_usage` 1 GB). Okuyucunun havuzu
sorgu süresiyle (`reservation.clickhouse.reader.query-timeout`, 15 s) sınırlı; sunucunun `max_execution_time`'ı
(10 s) yavaş sorguyu keser, havuzun süresi donmuş sunucuyu.

**Güncelleme (step-14.13, [ADR-0086](0086-clickhouse-ve-raporlama-kubernetes.md)):** kind'da da aynı dosya: Altinity
operatörünün ClickHouseInstallation'ı users.xml'i `users.d/reservation.xml` olarak bağlar. Operatör kendi
`default` kuralını yazar; users.xml'deki silme onu da kaldırır (silme olmadan parolasız `default` açık kalıyordu).
