# step-14.4: reporting-service ve zorunlu ReportScope

**Konu:** okuma modelinin sahibi ve tek okuyucusu olan yeni servis. Sağlayıcı yalnızca kendi satırlarını görür; bu
kural kod incelemesine kalmaz, port imzasında ve ArchUnit'te durur. İlk rapor: keyset sayfalı rezervasyon listesi.
**ADR:** [ADR-0081](../adr/0081-reporting-service-ve-rapor-kapsami.md). **Issue:** #27. **Önceki:**
[step-14.3](step-14.3.md). **Sonraki:** [step-14.5](step-14.5.md).

## Bu adımda ne yaptık?

Önce tarama. Göç çalıştırıcısı ve ClickHouse test fixture'ı platformda (14.2, 14.3); okuyucunun `DataSource`'u,
servisin build eklentisi, servis yoktu. İşlemsel servislerde sahiplik kaynağın kendisinde (ADR-0014); raporda kümenin
süzgecinde olmalı.

**Platform ve build-logic** (bütün projeler için):

* `reservation.clickhouse` eklentisi: `spring-boot-starter-jdbc`, JDBC v2 sürücüsü yalnızca çalışma anında, JDBC ve
  HikariCP enstrümantasyonu; integrationTest'e sürücü.
* `ReservationClickHouseAutoConfiguration` servisin `DataSource`'unu kurar: HikariCP (`clickhouse-reader`),
  `reporting_ro`, göçlerden sonra. Spring Boot'un `DataSourceAutoConfiguration`'ından önce sıralanır.
* `ClickHouseDefaultsEnvironmentPostProcessor`: servis yalnızca `reservation.clickhouse.database`'i yazar; adres
  yerelin, parolalar yalnızca `dev` profilinde (ADR-0045).
* ArchUnit `CLICKHOUSE_STAYS_IN_ITS_ADAPTER`: ClickHouse ve Spring JDBC yalnızca `adapter.out.clickhouse` ve
  `adapter.out.persistence`'ta.
* `AbstractMetricsIT.databaseSystem()`: reporting `clickhouse` bekler.

**reporting-service** (port 8086):

```text
GET /api/v1/reports/bookings?from&to&status&providerId&cursor&size      (gateway: /api/v1/reports/**)
   │  hasRole('PROVIDER')  ── müşteri ──► 403 PLT-SEC-0002
   ▼
BookingReportController ── ReportScope.of(sub, admin, providerId) ── başka sağlayıcı ──► 403 RPT-BUS-0001
   │                       ReportPeriod(from, to)  ≤ 366 gün          ── ► 400 RPT-VAL-0001/0002
   │                       BookingCursor.decode(cursor)               ── ► 400 RPT-VAL-0003
   ▼
BookingReports.bookings(scope, query, after, size)          port.in: ilk argüman ReportScope (ArchUnit)
   │  size + 1 satır ister; fazlası varsa next = son satırın imleci
   ▼
BookingReadModel.bookings(scope, query, after, limit)       port.out: ilk argüman ReportScope
   ▼
ClickHouseBookingReadModel ── SELECT ... FROM booking_current FINAL
                              WHERE created_at ∈ [from, to) [AND provider_id = ?] [AND status = ?]
                                    [AND (created_at, booking_id) > (imleç)]
                              ORDER BY created_at, booking_id LIMIT ?
                           ── asOf: max(updated_at) bütün tabloda (boşsa null)
```

* `V1__booking_current.sql`: `ReplacingMergeTree(version)`, `ORDER BY (provider_id, booking_id)`; müşteri yok.
  Satırları 14.5'teki tüketici yazacak; bu adımın testleri şemanın sahibiyle doğrudan yazar.
* Wiring: kök `settings.gradle.kts` ve `lockAll`, CI'ın build ve imaj matrisleri, bağımlılık grafiği, Dependabot,
  dependency-check özeti, compose (`reporting-service`, gateway'in adresi), gateway rotası ve Swagger UI listesi,
  Keycloak istemcisi `reporting-service` (ısınmanın token'ı).
* Kubernetes (Helm, kind, Terraform), smoke testindeki rapor adımı ve `ServiceAbsent` uyarısı 14.13'te: smoke kind'da
  da koşar, reporting oraya o adımda girer.

## Öğrenilecekler

### Kapsam imzada

Rapor bir kümedir: süzgeç unutulursa sağlayıcı başkasının satırını görür ve kimse fark etmez. Kural üç katta:

1. **Tür:** `ReportScope` mühürlü, `Provider(id)` ya da `Everyone`. Depo `switch` ile işler; yeni kapsam eklenince
   derlenmez.
2. **İmza:** port arayüzlerinin her metodu `ReportScope` ile başlar (`REPORT_PORTS_TAKE_THE_SCOPE_FIRST`). Kapsamsız
   bir rapor metodu build'i düşürür.
3. **Test:** imza kullanımı zorlamaz; depo kapsamı yok sayabilir. "Başka sağlayıcının satırı görünmez" IT'si bunu
   yakalar.

Sağlayıcı başka bir sağlayıcıyı isterse sessizce kendi verisi dönmez, 403 döner: istemci hatasını görür.

### Keyset sayfalama

`OFFSET 10000` ClickHouse'ta da atlanan 10 000 satırı okur ve sıralar; iki istek arasında yeni satır girerse sayfa kayar.
Keyset'te sonraki sayfa "son gördüğümden büyük" sorgusu: derin sayfa da ilk sayfa kadar ucuz. Sıra `(created_at,
booking_id)`: aynı milisaniyede açılan iki rezervasyon da kesin sıralı. İmleç istemciye opak (Base64URL), servis bir
fazla satır isteyerek son sayfayı `next = null` ile bitirir, boş bir sayfayla değil.

### `FINAL` ve süzgeç

ReplacingMergeTree'de bir rezervasyonun her olayı yeni bir satır; eskisi arka plandaki birleştirmede silinir. O zamana
kadar `FINAL` okuma anında birleştirir ve `WHERE` birleşmiş satıra uygulanır: `PENDING_PAYMENT` sürümü ile `CONFIRMED`
sürümü yan yanayken `status = 'PENDING_PAYMENT'` hiçbir şey bulmaz (Kendin dene 2).

### ClickHouse'ta takma ad sütunu gölgeler

İlk sürümde `SELECT toString(provider_id) AS provider_id ... WHERE provider_id = toUUID(?)` idi. ClickHouse takma adı
`WHERE`'de ve `ORDER BY`'da da kullanır: süzgeç metni UUID'le karşılaştırdı (`NO_COMMON_TYPE`, 500), `created_at`
takma adı milisaniye sayısıyla `DateTime64`'ü karşılaştırdı (yönetici boş liste gördü). PostgreSQL'de `WHERE` takma
adı görmez. Takma adlar artık sütun adlarından farklı (`provider`, `created_ms`); ayar
`prefer_column_name_to_alias=1` de olurdu, ama ayar kuralı görünmez kılardı (Kendin dene 3).

### Sorgu metni ne zaman temizlenir?

`TracingIT`'in ilk hali `JdbcClient` ile `SELECT 'secret'` koştu: span'in `db.query.text`'inde `'secret'` açıkça
vardı. `JdbcClient` her zaman `PreparedStatement` kullanır; OpenTelemetry JDBC enstrümantasyonu onun metnini
temizlemez (değerler zaten `?` ile bağlı varsayılır), `Statement`'ınkini temizler. Raporların sorgularında değerler
hep parametre; test `Statement` ile (`JdbcTemplate.queryForObject`) temizlemenin ClickHouse'ta da çalıştığını sınar.

### Eğitim koşusunda ClickHouse yok

CI'ın imaj işi (`image (reporting-service)`) düştü: buildpack AOT cache için uygulamayı `training` profiliyle bir kez
açar (ADR-0067), build konteynerinde ClickHouse yok, göç çalıştırıcısı açılışta şemanın sahibiyle bağlanıp
`PLT-SYS-0007` ile açılışı durdurdu. `TrainingDefaultsEnvironmentPostProcessor` artık
`reservation.clickhouse.migrations.enabled=false` yazar (anahtar 14.3'ten beri var); okuyucu havuzu zaten ilk
bağlantıda açılır, ona dokunulmadı. Yerelde aynı koşu (`java -Dspring.profiles.active=training
-Dspring.context.exit=onRefresh -jar ...`, ClickHouse'suz adres): düzeltmeden önce `PLT-SYS-0007` ve çıkış kodu 1,
sonra 0.

İmaj kurulunca CI'ın compose smoke'u da düştü: Prometheus'ta `target_info` yedi servis gösterdi, betik altı bekliyordu
(reporting-service de metrik itiyor). Sayı artık `METRIC_SERVICES` (compose'da 7); kind'da reporting'in chart'ı 14.13'te
geldiği için orada 6.

## Kendin dene

```bash
# Altyapı ve servis (dev profili: parolalar yerelin)
docker compose -f infra/compose.yaml up -d keycloak clickhouse
(cd reporting-service && ./gradlew bootRun)

# 1. Sağlayıcı, yönetici, müşteri
TOKEN() { curl -s -d client_id=reservation-dev-cli -d grant_type=password -d username=$1 -d password=$1 \
  http://localhost:8180/realms/reservation/protocol/openid-connect/token | jq -r .access_token; }
Q='from=2026-12-01T00:00:00Z&to=2026-12-31T00:00:00Z'
curl -s -H "Authorization: Bearer $(TOKEN orhan)" "localhost:8086/api/v1/reports/bookings?$Q" | jq
curl -s -H "Authorization: Bearer $(TOKEN ayse)" "localhost:8086/api/v1/reports/bookings?$Q" | jq .errorCode  # PLT-SEC-0002

# 2. FINAL: aynı rezervasyonun iki sürümü, iki ayrı INSERT (iki parça)
docker compose -f infra/compose.yaml exec clickhouse clickhouse-client -u reporting_owner --password reporting_owner -d reporting -q "
  INSERT INTO booking_current VALUES (generateUUIDv4(), toUUID('00000000-0000-0000-0000-000000000001'), 'PENDING_PAYMENT', 'SLOT', NULL, NULL, NULL, 750, 'TRY', now64(3), now64(3), now64(3), 1)"
#    ikinci satırı aynı booking_id ile, 'CONFIRMED' ve version 2 yazın; sonra:
#    SELECT count() FROM booking_current          -> 2
#    SELECT count() FROM booking_current FINAL    -> 1

# 3. Takma ad gölgesi
#    SELECT toString(booking_id) AS booking_id FROM booking_current WHERE booking_id = generateUUIDv4()  -> NO_COMMON_TYPE
#    SELECT toString(booking_id) AS b FROM booking_current WHERE booking_id = generateUUIDv4()          -> 0 satır

#    Denendi (clickhouse-local 26.8, SYSTEM STOP MERGES ile): FINAL'sız 2, FINAL'lı 1, FINAL + status='PENDING_PAYMENT' 0;
#    gölgeli takma ad NO_COMMON_TYPE, ayrı takma ad 0 satır.

# 4. Testler (Docker)
(cd reporting-service && ./gradlew test architectureTest integrationTest)
```

## Kır ve gör

Her deney `reporting-service`'te bir satırı değiştirdi, hedef testi koştu, dosyayı geri aldı.

1. **Kapsam süzgeci kalkarsa.** Depodaki `AND provider_id = ?` silindi. `BookingReportIT`'te iki test düştü:
   `aProviderSeesOnlyItsOwnBookings` (Orhan'ın listesinde Zeynep'in rezervasyonu, 3 satır, beklenen 2) ve
   `anAdminSeesEveryoneOrTheProviderItNames` (yönetici Zeynep'i seçince iki satır). Port imzası kapsamı zorlar,
   kullanımı zorlamaz; bunu IT yakalar.
2. **`FINAL` olmazsa.** `theLatestVersionWinsBeforeTheMerge` düştü: aynı rezervasyon iki satır (beklenen 1). Liste
   birleştirmeden önce her rezervasyonu sürümü kadar sayardı.
3. **İmleç uygulanmazsa.** `pagesFollowTheCursorInCreationOrder` düştü: on sayfa boyunca hep aynı iki satır
   (`[2, 2, 2, ...]`, beklenen `[2, 2, 1]`; test on sayfada durur, sonsuz döngüye girmez).
4. **Müşteri girebilirse.** `@PreAuthorize("hasRole('CUSTOMER')")`: `aCustomerIsForbidden` düştü, 200 döndü.
5. **Kapsamsız port metodu eklenirse.** `BookingReadModel`'e `default long total(BookingQuery query)`:
   `architectureTest`'te `REPORT_PORTS_TAKE_THE_SCOPE_FIRST` düştü ("ilk argüman ReportScope değil").
6. **Uygulama katmanı JDBC'ye bağlanırsa.** `BookingReportService`'e `JdbcClient.class` alanı:
   `CLICKHOUSE_STAYS_IN_ITS_ADAPTER` düştü.

Sonuç 6/6. İlk koşuda 5 ve 6 `test` görevinde arandı ve "test yok" dendi: mimari testleri kendi görevinde
(`architectureTest`, ADR-0055), `test` onları dışlar.
