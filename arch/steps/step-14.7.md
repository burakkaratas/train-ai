# step-14.7: satır politikası

**Konu:** ClickHouse satır politikası, raporun kapsamı için ikinci savunma hattı. Uygulama her sorguya sağlayıcı
süzgecini ekliyor (step-14.4); bu adımda sunucu da kapsamı biliyor: süzgeç unutulsa da salt okur kullanıcı başka
sağlayıcının satırını görmüyor.
**ADR:** [ADR-0084](../adr/0084-clickhouse-satir-politikasi.md). **Issue:** #30. **Önceki:**
[step-14.6](step-14.6.md). **Sonraki:** [step-14.8](step-14.8.md).

## Bu adımda ne yaptık?

Önce tarama. Kapsam uygulamada (`ReportScope`, ArchUnit kuralı, ADR-0081); ADR-0079 politikanın yalnızca salt okurda
güvenilir olduğunu, ADR-0081 "sağlayıcı başına kullanıcı ya da ayar" sorusunu bu adıma bırakmıştı. Satır politikası,
`config.d` dosyası ve özel ayar yoktu. Politika ihtiyacı olan dokuz tablo: olay tabloları, boyutlar, satış ve üç MV
hedefi (14.6).

Karar öncesi deney (yerel ClickHouse 26.8, bulgular ADR-0084'te):

```text
deney                                                         sonuç
-----------------------------------------------------------   ------------------------------------------------
RESTRICTIVE politika, getSetting('SQL_provider'), ayar yok      UNKNOWN_SETTING (115): sorgu düşer, kapalı kalır
readonly=1 profilde SETTINGS SQL_provider = '...'               READONLY (164): özel ayar da değişmez
  + <constraints><SQL_provider><changeable_in_readonly/>         değişir; max_execution_time yine değişmez (164)
profilde varsayılan SQL_provider (tırnaksız)                    sunucu açılmaz (exit 91)
yalnızca RESTRICTIVE politika                                   0 satır: kısıtlayan izin vereni daraltır
users_without_row_policies_can_read_rows=false                  politikada anılmayan kullanıcı 0 satır (sahip dahil)
serialize_query_plan=1                                          tek düğümde politikayı atlatmadı
```

**Sunucu ve kullanıcılar** (`infra/clickhouse/`):

* Yeni `config.xml` (`config.d/reservation.xml`): `users_without_row_policies_can_read_rows = false`. Compose ve
  testler (`ReservationClickHouse`) aynı dosyayı bağlar.
* `users.xml`: salt okur profile `SQL_provider` kısıtı (`changeable_in_readonly`); sahibe `CREATE`, `ALTER`, `DROP ROW
  POLICY ON reporting.*`.

**Göç V11** (`reporting-service`, sahip koşar): her politikalı tabloda iki politika.

```text
<tablo>_readers   PERMISSIVE   USING 1                                         TO admin, reporting_owner,
                                                                                  reporting_ro, grafana_ro
<tablo>_scope     RESTRICTIVE  USING getSetting('SQL_provider') = 'all'        TO reporting_ro
                               OR provider_id = toUUIDOrZero(getSetting(...))
```

**Sorgular** (`ScopeFilter`): her sorgu `SETTINGS SQL_provider = :scope` ile biter (sağlayıcının kimliği ya da
yöneticinin `all`'u, bağlı parametre). Uygulamanın süzgeci (`AND provider_id = toUUID(:provider)`) kalır; ikisi aynı
yerden kurulur. Rezervasyon listesi ve dört analitik rapor aynı yolu kullanır.

## Öğrenilecekler

### Kısıtlayan politika tek başına hiçbir şey göstermez

ClickHouse bir kullanıcının satırını izin veren politikaların (`PERMISSIVE`) OR'uyla açar, kısıtlayanların
(`RESTRICTIVE`) AND'iyle daraltır. Yalnızca kısıtlayan politikası olan kullanıcı 0 satır görür. Salt okura iki politika
gerekir: `USING 1` ile açan, kapsamla daraltan.

### Varsayılan: politikası olmayan herkesi görür

`users_without_row_policies_can_read_rows` varsayılanı `true`: bir tabloda politika olsa da politikada anılmayan
kullanıcı her satırı okur. Yeni bir kullanıcı ya da listeye eklenmeyi unutulan biri bütün sağlayıcıları görürdü. `false`
ile tersi: anılmayan kullanıcı 0 satır. Bedeli: şemanın sahibi de anılmalı. MV'ler sahibin yetkisiyle okur (ADR-0083);
sahip politikada yoksa refreshable MV boş hesaplar, hata vermez (Kır ve gör 4).

Ayar yalnızca politikası olan tabloya işler. Hiç politikası olmayan tablo herkese açık: yeni bir tablo göçte unutulursa
koruma yok. `RowPolicyIT` sistem tablolarından `provider_id` taşıyan her tabloyu bulur, iki politikası yoksa düşer.

### Salt okur, ama tek bir ayarı değiştirebilir

`readonly=1` her ayarı kilitler, özel ayarları (`SQL_` önekli) da. `readonly=2` bütün ayarları açardı: süre ve satır
sınırı da yükselirdi. Ayar kısıtı tek ayarı açar: `<constraints><SQL_provider><changeable_in_readonly/>`. Profilde
varsayılan değer yazılmadı: ayarsız sorgu `getSetting`'de düşer. Bu istenen: unutulan ayar boş sonuç değil hata.

### Bağlantıya değil sorguya

Ayar bağlantıya (`SET` ya da URL) konsaydı havuzdaki bağlantı onu taşırdı: bir sonraki istek önceki sağlayıcının
kapsamıyla koşabilirdi. `SETTINGS` yan tümcesi yalnızca o sorgu için. JDBC v2'de bağlı parametre `SETTINGS`'te de
çalışıyor (`:scope`), SQL'e değer birleştirilmiyor.

### Neye karşı

Politika, süzgecini unutan ya da yanlış yazan sorguya karşı. Ayarı uygulama koyar: başka sağlayıcının kimliğini
ayarlayan kod o sağlayıcıyı görür. Kapsamı JWT'den kuran kod (`ReportScope`) hâlâ tek kaynak.

## Kendin dene

```bash
# Altyapı (ClickHouse) ve reporting-service; sonra:
curl -s 'localhost:8123/?user=reporting_ro&password=reporting_ro' \
  --data-binary 'select count() from reporting.fact_payment'                          # UNKNOWN_SETTING
curl -s 'localhost:8123/?user=reporting_ro&password=reporting_ro' \
  --data-binary "select count() from reporting.fact_payment settings SQL_provider = 'all'"
curl -s 'localhost:8123/?user=reporting_ro&password=reporting_ro' \
  --data-binary "select count() from reporting.fact_payment settings max_execution_time = 600, SQL_provider = 'all'"
                                                                                        # READONLY: sınır değişmez
curl -s 'localhost:8123/?user=admin&password=admin' \
  --data-binary 'select table, short_name, is_restrictive, apply_to_list from system.row_policies'

# Testler (Docker)
(cd platform-starter && ./gradlew integrationTest --tests '*ClickHouse*')
(cd reporting-service && ./gradlew integrationTest)
```

## Kır ve gör

Her deney bir ya da iki dosyayı değiştirdi, hedef testleri (`RowPolicyIT`, `BookingReportIT`, `AnalyticsReportIT`;
10 ve 11'de platformun `ClickHouseIsolationIT`'i) koştu, dosyaları geri aldı.

1. **Uygulamanın süzgeci yok.** `ScopeFilter.where` sağlayıcı süzgecini eklemedi. Hepsi geçti (54/54): politika
   kapsamı tek başına tuttu. Kabul kriterinin deneyi: süzgeç kapalıyken kapsam testi geçer.
2. **Süzgeç yok ve `booking_current`'in kısıtlayan politikası `USING 1`.** İki hat birden gidince
   `aProviderSeesOnlyItsOwnBookings` ve `anAdminSeesEveryoneOrTheProviderItNames` düştü: başka sağlayıcının
   rezervasyonu listede. `RowPolicyIT`'te `booking_current` iki test.
3. **Yalnızca politika `USING 1`.** Rapor testleri geçti (uygulamanın süzgeci tuttu), `RowPolicyIT` düştü: politika
   uygulamadan bağımsız sınanıyor.
4. **Sahip `fact_payment`'ın izin veren politikasında yok.** Gelir raporu boş (beklenen TRY 780 ve EUR 25), hata
   yok: refreshable MV sahibin yetkisiyle 0 satır okudu. `RowPolicyIT`'te sahip `fact_payment`'ı ve
   `revenue_daily`'yi boş gördü. Adımın asıl tuzağı (Öğrenilecekler, "Varsayılan: politikası olmayan herkesi görür").
5. **`SETTINGS` eklenmiyor.** Rapor istekleri 500 (14/17; düşmeyenler sorguya varmadan dönen sınır ve yetki
   testleri): ayarsız sorgu `UNKNOWN_SETTING`. Kapalı kalır, sessizce boş dönmez.
6. **`toUUIDOrZero` yerine `toUUID`.** `OR` kısa devre yapmıyor: yöneticinin `all`'unda da `toUUID('all')`
   çözülmeye çalışıldı, `CANNOT_PARSE_UUID`; yönetici raporu 500, bozuk değer de hata.
7. **`all` dalı yok.** Yöneticinin listesi boş (`anAdminSeesEveryone...`: 2 beklenen, 0).
8. **`funnel_daily`'nin politikaları unutulmuş.** Salt okur kapsamla iki sağlayıcıyı gördü, ayarsız sorgu da geçti:
   politikasız tablo açık.
9. **Grafana izin veren politikada yok.** Grafana `booking_current`'ta 0 satır.
10. **`users_without_row_policies_can_read_rows=true`.** Politikanın anmadığı kullanıcı 2 satır gördü (beklenen 0).
11. **`changeable_in_readonly` kısıtı yok.** Salt okur kapsam ayarını koyamadı: `READONLY` (164).
12. **`provider_id` taşıyan yeni tablo, politikasız.** Göçe `fact_extra` eklendi. Yalnızca
    `everyTableThatCarriesAProviderHasBothPolicies` düştü: tablo sistem tablolarında var, listede ve politikada yok.

Taban: değişikliksiz `RowPolicyIT` 38/38, `BookingReportIT` 10/10, `AnalyticsReportIT` 7/7. Sonuç: on bir kırmanın
on biri yakalandı (11/11); 1. deney beklendiği gibi geçti (iki hattan biri yeter). İlk koşuda 8'i yalnızca tablo
listesindeki test yakalıyordu; listeye eklenmemiş yeni bir tabloyu yakalamak için kapsama testi eklendi (12).
