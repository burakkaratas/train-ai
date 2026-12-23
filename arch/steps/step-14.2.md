# step-14.2: ClickHouse: okuma modelinin kullanıcıları, compose ve test

**Konu:** okuma modelinin deposu yerelde ve testte ayağa kalkar. Herkes yalnızca işini yapabilir: şemanın sahibi,
yalnızca yazan tüketici, yalnızca okuyan raporlar ve paneller. Kural sunucuda, uygulamada değil.
**ADR:** [ADR-0079](../adr/0079-clickhouse-kullanicilari-ve-test.md). **Issue:** #25. **Önceki:**
[step-14.1](step-14.1.md). **Sonraki:** [step-14.3](step-14.3.md).

## Bu adımda ne yaptık?

Önce tarama. PostgreSQL'de sahip ile uygulama rolü ayrı (ADR-0022), Redis'te servis başına ACL kullanıcısı ve yalıtım
testi var (ADR-0029, `AbstractRedisIsolationIT`). Aynı kalıp ClickHouse'a taşındı:

* `infra/clickhouse/users.xml`: kullanıcılar, profiller ve kota bildirimsel. `default` silinir, parolalar ortamdan
  (`from_env`), imajın kendi kullanıcı kurulumu kapalı (`CLICKHOUSE_SKIP_USER_SETUP=1`).
* `infra/compose.yaml`: `clickhouse` servisi (26.8.73.10-alpine, HTTP 8123, sağlık `/ping`, kalıcılık yok).
* `ReservationClickHouse` (platform testFixtures): `GenericContainer`, aynı `users.xml` build'de classpath'e kopyalanır.
  `ReservationClickHouseContextCustomizerFactory` reporting-service'e (14.4) adresi ve parolaları verir.
* `AbstractClickHouseIsolationIT`: yalıtım testi, doğrudan JDBC v2 ile. Platform `ClickHouseIsolationIT` ondan türer.
* CI'da `infra-image` işi: imaj compose'dan okunur, testteki imajla aynı olmalı, Trivy raporu ve kapısı.

| Kullanıcı | Yapabilir | Yapamaz |
| --- | --- | --- |
| `reporting_owner` | `reporting`'de DDL, okuma, yazma | başka veritabanı, sistem tablolarındaki kullanıcılar |
| `reporting_ingest` | `INSERT` | okuma, DDL, silme |
| `reporting_ro`, `grafana_ro` | `SELECT` (10 s, 100 milyon satır, 100 000 sonuç, dakikada 1200 sorgu) | yazma, ayar değiştirme |

```text
reporting-service ──(reporting_owner)──► göçler (14.3)
                  ──(reporting_ingest)─► INSERT (14.5, olaylardan)
                  ──(reporting_ro)─────► SELECT (14.4, raporlar)
Grafana ──────────(grafana_ro)─────────► SELECT (14.12, ADMIN panoları)
```

## Öğrenilecekler

### Yetki dosyada, SQL'de değil

ClickHouse kullanıcıları iki yolla tanımlanır: SQL (`CREATE USER`, `GRANT`) ya da XML. SQL'le tanımlanan kullanıcı
sunucunun diskinde durur, bir başlatma betiği ister. XML dosyası okunur, gözden geçirilir; compose, test ve kind aynı
dosyayı kullanır. Bedeli: XML kullanıcısı SQL'le değiştirilemez, değişiklik dosyadan gelir.

### Salt okur profil sınırı korur

`readonly=1` yalnızca yazmayı değil, oturum ayarını değiştirmeyi de yasaklar. Okuyucu sorgusuna
`SETTINGS max_execution_time = 1000` ekleyip sınırı gevşetemez. Sınırlar sunucuda: uygulamanın hatası ya da kötü bir
rapor sorgusu kümeyi yoramaz.

### JDBC v2 kimliği ilk sorguda sorar

`DriverManager.getConnection` yanlış parolayla da döner; kimlik ilk sorguda doğrulanır. "Bağlantı açıldı" kimliğin
doğru olduğunu göstermez. Testler bu yüzden sorgu çalıştırır. Veritabanı yokken veritabanlı adres `UNKNOWN_DATABASE`
verir: veritabanını açan bağlantı (sahip, 14.3) veritabanısız adresle bağlanır.

### Kota kullanıcı başına

İki okuyucu aynı `reader` kotasını kullanıyor ama sayaçları ayrı: XML kotası kullanıcı adına göre tutulur
(`system.quotas.keys = ['user_name']`). Panelin yoğun saati raporları durdurmaz.

## Kendin dene

```bash
# 1. Yalıtım testi (Docker)
(cd platform-starter && ./gradlew integrationTest --tests '*ClickHouseIsolationIT')

# 2. Compose'da
docker compose -f infra/compose.yaml up -d --wait clickhouse
curl -s 'localhost:8123/?user=reporting_ro&password=reporting_ro' --data-binary 'select version()'
curl -s 'localhost:8123/?user=default' --data-binary 'select 1'            # Authentication failed
curl -s 'localhost:8123/?user=reporting_owner&password=reporting_owner' --data-binary 'create database if not exists reporting'
curl -s 'localhost:8123/?user=reporting_ro&password=reporting_ro' \
  --data-binary 'select 1 settings max_execution_time = 1000'              # readonly: ayar değiştirilemez

# 3. Kotalar
curl -s 'localhost:8123/?user=admin&password=admin' --data-binary \
  'select quota_name, quota_key, queries, max_queries from system.quotas_usage format PrettyCompact'
```

## Kır ve gör

Hepsi `ClickHouseIsolationIT` ile, değişiklik `infra/clickhouse/users.xml`'de (test aynı dosyayı kullanır).

1. **`default` kalırsa.** `<default remove="remove"/>` silindi. `theDefaultUserDoesNotExist` düştü: imajın
   `default`'u parolasız ve her adrese açık, sorgu geçti. `CLICKHOUSE_SKIP_USER_SETUP` yalnızca giriş betiğini durdurur,
   imajın kendi `users.xml`'indeki `default`'u silmez; silme bu dosyanın işi.
2. **Okuyucu salt okur değilse.** `readonly` 0 oldu. `aReaderCannotLiftItsLimits` düştü:
   `SETTINGS max_execution_time = 1000` kabul edildi. Yazma yine reddedildi (yetki `SELECT`), ama okuyucu kendi
   süre sınırını kaldırabildi.
3. **Yazar okuyabilirse.** `reporting_ingest`'e `SELECT` verildi. `theIngestUserOnlyInserts` düştü: `count()` döndü.
   Tüketicinin bir hatası raporları okuyabilir olurdu; idempotentliği okumaya bağlamak da bu yolu açardı (14.5).
4. **Sahibin yetkisi her veritabanındaysa.** `ON reporting.*` `ON *.*` oldu. `theOwnerDefinesOnlyTheReadModel` düştü:
   `CREATE DATABASE elsewhere` geçti.
5. **Okunan satır sınırı kalkarsa.** `max_rows_to_read` silindi. `aReaderCannotScanWithoutLimit` düştü:
   `numbers(200000000)` sonuna kadar tarandı. Süre sınırı (10 s) bunu yakalamadı, sayma hızlıydı; satır sınırı ayrı
   bir koruma.

Elle (kotayı 2'ye indirerek): `reporting_ro`'nun üçüncü sorgusu `QUOTA_EXCEEDED`, ardından `grafana_ro`'nunki geçti.
Tablosuz `SELECT 1` kotaya hiç sayılmadı; tablo ya da `numbers()` okuyan sorgu sayıldı. Kotayı sınayan sorgu bu yüzden
tablo okumalı.
