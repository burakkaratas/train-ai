# step-14.8: rapor önbelleği ve sorgu sınırları

**Konu:** raporlar Redis'te kısa süre saklanır (anahtarda kapsam); okuma modelinin sorguları süreli ve devreli,
ClickHouse donunca istek beklemez. Salt okur profile bellek sınırı.
**ADR:** [ADR-0085](../adr/0085-rapor-onbellegi-ve-sorgu-sinirlari.md). **Issue:** #31. **Önceki:**
[step-14.7](step-14.7.md). **Sonraki:** [step-14.13](step-14.13.md).

## Bu adımda ne yaptık?

Önce tarama:

* **Var olan:** servis başına Redis kullanıcısı ve önek (ADR-0029), devre kesici kaydı ve `ReservationCircuit`
  (ADR-0069, ADR-0077), Redis'in devresi (ADR-0070), salt okur profilin süre, satır ve kota sınırları (ADR-0079),
  yazarın süresi (ADR-0082). Hepsi uyarlandı.
* **Eksik olan:** reporting'in Redis'i ve önbelleği; okuyucunun havuzunda süre yoktu (donmuş ClickHouse'ta istek
  sürücünün sınırsız beklemesine kalırdı); ClickHouse'un devresi; bellek sınırı.

**Önbellek** (reporting-service):

```text
istek ─► AnalyticsReportService / BookingReportService
            │ cache.get(scope, "revenue", {from, to}, RevenueReport.class, () -> readModel.revenue(...))
            ▼
         ReportCache (port, ilk argüman ReportScope: ArchUnit)
            │ RedisReportCache: GET reporting:report:revenue:provider=<uuid>:from=...&to=...
            ├── isabet ─► JSON'dan rapor
            └── ıskalama ─► okuma modeli ─► SET ... EX 30
```

* Beş rapor da (rezervasyon listesi, gelir, huni, etkinlik ve kaynak doluluğu) önbellekten.
* Redis'in hatası ıskalama: rapor okuma modelinden. Hata (404) saklanmaz.
* `infra/redis/start.sh`'a yeni kullanıcı `reporting`; compose'a parolası.

**Okuyucu** (platform-starter):

* `reservation.clickhouse.reader.query-timeout` (15 s): `ClickHouseReaderPool` her ödünç bağlantıya ağ süresi;
  bağlantının kurulması, alınması ve doğrulanması da bu kadar.
* `ClickHouseReads`: `clickhouse` devresi. Okuma modelinin iki adaptörü her okumayı bundan geçirir. Ulaşılamama
  `PLT-API-0001` (502); beş düşüşte devre açılır: `PLT-API-0004` (503), `Retry-After: 10`, sorgu denenmez.

**Sunucu:** salt okur profile `max_memory_usage` 1 GB.

**Smoke:** iz, beklenen her tüketici span'i (zincirin altı adımı) gelene dek yeniden okunur. step-14.7'nin kind
koşusunda saga'nın `payment.events process` span'i onay span'inden sonraki pakette geldi; döngü yalnızca son adımı
beklediği için erken çıktı.

## Öğrenilecekler

### Kapsam anahtarda, kural derleyicide

Önbellek raporun kapsamını unutursa sağlayıcı başkasının raporunu alır: satır politikası (ADR-0084) bunu durduramaz,
rapor ClickHouse'a hiç gitmez. Bu yüzden portun ilk argümanı `ReportScope`; raporların ArchUnit kuralı (her rapor
portu kapsamla başlar) önbelleği de kapsar. Anahtar okunur: `redis-cli --scan --pattern 'reporting:report:*'` hangi
kapsamın hangi raporu sakladığını gösterir. Spring Cache'in SpEL anahtarında bu kural görünmezdi.

### Önbellek tazeliği değiştirir, `asOf` söyler

Rapor 30 s saklanır, `asOf` (verinin anı) da onunla. Refreshable MV'li raporlarda en kötü durumda dakikalık yenileme
ve önbellek toplanır: rapor 90 s eski olabilir, `asOf` bunu gösterir. Tazelik hedefi (60 s, p95) 14.9'da ölçülür.

### Sürücünün süresi havuzda kaybolur

Yazarın bulgusu (14.5) okuyucuda da geçerli: JDBC v2'nin `socket_timeout`'u yalnızca bağlantının kurulmasını sınırlar,
HikariCP sonra ağ süresini 0'a (sınırsız) döndürür. Süre her ödünç bağlantıya `setNetworkTimeout` ile verilir.
`ClickHouseMigratorIT` `SELECT sleep(2)`'nin 1 s'de düştüğünü sınar.

### Testin istemcisi de yeniden dener

İlk koşuda donmuş ClickHouse testi 503 yerine 502 gördü. Log devrenin açıldığını, altıncı isteğin 503 aldığını
gösteriyordu; 10 s sonra aynı istek bir daha gelmişti. Testin `RestTestClient`'ı platformun istemci yeniden denemesini
taşıyor (ADR-0069): 503'ü `Retry-After` kadar bekleyip yineledi, devre yarı açıktı, deneme 502 aldı. Servisin ilk
yanıtı ham `java.net.http.HttpClient` ile okunur.

### Önbellek kotayı da korur

Okuyucunun kotası dakikada 1200 sorgu; gelir raporu istek başına iki sorgu (rapor ve yenilemenin anı). Önbelleksiz
saniyede 10 pano isteği kotayı doldururdu; önbellekle sağlayıcı başına 30 s'de bir.

## Kendin dene

```bash
# Altyapı ve reporting-service
docker compose -f infra/compose.yaml up -d keycloak redis kafka registry clickhouse
(cd reporting-service && ./gradlew bootRun)

TOKEN=$(curl -s localhost:8180/realms/reservation/protocol/openid-connect/token \
  -d grant_type=password -d client_id=reservation-dev-cli -d username=orhan -d password=test | jq -r .access_token)
curl -s -H "Authorization: Bearer $TOKEN" 'localhost:8086/api/v1/reports/revenue?from=2026-12-24&to=2026-12-25'

# Anahtar ve süresi
docker compose -f infra/compose.yaml exec redis redis-cli --user reporting --pass reporting --scan --pattern 'reporting:report:*'
docker compose -f infra/compose.yaml exec redis redis-cli --user reporting --pass reporting ttl '<anahtar>'

# ClickHouse donunca: önbellekteki rapor gelir, yenisi 15 s sonra 502, beşinci düşüşten sonra hemen 503
docker compose -f infra/compose.yaml pause clickhouse
curl -si -H "Authorization: Bearer $TOKEN" 'localhost:8086/api/v1/reports/revenue?from=2026-12-01&to=2026-12-02'
docker compose -f infra/compose.yaml unpause clickhouse

# Testler ve yük testi
(cd reporting-service && ./gradlew test integrationTest)
(cd infra/load-tests && ./gradlew gatlingRun --simulation com.reservation.loadtest.reporting.ReportCacheSimulation)
```

## Yük testi

`ReportCacheSimulation` (yeni simülasyon; yerelde compose altyapısı, Keycloak kind'dakinden, reporting `bootRun`): 10 s
ısınma, sonra 30 s boyunca saniyede 100 isabet (aynı gün, aynı kapsam) ile saniyede 5 ıskalama (her istek başka gün)
yan yana.

```text
istek                        sayı    p50   p95   p99   en çok   ortalama (ms)
--------------------------   ----    ---   ---   ---   ------   ---------
gelir raporu, önbellekte     3000      6     8    11       23          6
gelir raporu, başka gün       150     22    29    48      119         23
```

* Hata 0; kapılar (isabet p95 < 100 ms, ıskalama p95 < 1000 ms) geçti.
* `system.query_log`: 15 dakikada `reporting_ro`'nun gelir sorgusu 310 (her ıskalama iki sorgu: rapor ve yenilemenin
  anı). 3351 isteğin yalnızca ıskalamaları ClickHouse'a gitti; 3200 isabet ve ısınma tek bir hesaptan.
* Iskalama burada hızlı çünkü yerel tablo neredeyse boş; fark tablo büyüdükçe açılır. Ölçülen asıl şey ClickHouse'a
  giden sorgu sayısı: kota (dakikada 1200) isabetle dolmaz.

## Kır ve gör

Her deney bir dosyayı değiştirdi, hedef testleri koştu, dosyayı geri aldı. Beşi ilk denemede Error Prone'a takıldı
(kullanılmayan değişken ya da yöntem, `==` karşılaştırması); kırma derleyiciden geçecek biçimde yeniden yazıldı (1, 3,
4, 6, 8).

1. **Sağlayıcının kimliği anahtarda yok** (bütün sağlayıcılar `provider`). `anotherScopeNeverReadsTheCache` düştü:
   yönetici seçtiği sağlayıcının gelirini (7) değil, önce isteyen sağlayıcınınkini (100) aldı. Kabul kriterinin deneyi.
   Aynı koşuda anahtar sınamaları da düştü.
2. **Parametrelerin değeri anahtarda yok** (`from&to`). `RedisReportCacheKeyTest`'in ikisi de düştü: başka günün
   raporu aynı anahtara düşerdi.
3. **Süre 1 saat.** `aHitDoesNotGoToClickHouse` düştü: kalan süre 3600 (beklenen en çok 30).
4. **Önbellek okunmuyor** (yazılan anahtardan başkası okunur). Donmuş ClickHouse'ta ikinci istek 502: isabet yok.
5. **Redis'in hatası yutulmuyor.** `ReportsWithoutRedisIT` düştü: Redis yokken rapor 500.
6. **Okuyucunun ağ süresi sınırsız** (`setNetworkTimeout(0)`). `theReaderPoolGivesUpOnAnAnswerThatDoesNotCome` düştü:
   `sleep(2)` 1 s'de kesilmedi.
7. **Devre yok** (`ClickHouseReads.read` sorguyu doğrudan çağırır). `aFrozenClickHouseOpensTheCircuit` düştü: beş
   düşüşten sonra devre kapalı, her istek sorgu süresini bekliyor.
8. **Ulaşılamama tanınmıyor.** `ClickHouseReadsTest`'te 6 düştü: düşüşler 500'e gider, devre hiç açılmaz.
9. **Okur profilinde bellek sınırı yok.** `aReaderCannotLiftItsLimits` düştü: `max_memory_usage` 0 (sınırsız).

Taban: değişikliksiz `ReportCacheIT` 4/4, `ReportsWithoutRedisIT` 1/1, `ClickHouseReadsTest` 8/8,
`ClickHouseMigratorIT` 15/15, `ClickHouseIsolationIT` 10/10. Sonuç 9/9.

PIT: reporting %100 (36/36). Platformda `ClickHouseReads` PIT kapsamına girdi; ilk koşuda `result -> false` (yanıt
hata sayılmaz) mutantı yaşadı, `anAnswerIsReturnedAndKeepsTheCircuitClosed` (on yanıt, devre kapalı) eklendi: 9/9.
