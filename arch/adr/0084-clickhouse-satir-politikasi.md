---
status: "accepted"
date: 2026-12-23
decision-makers: [proje ekibi]
---

# ClickHouse satır politikası, ikinci savunma hattı: kapsam her sorguda `SQL_provider` ayarıyla, politikalı her tabloda izin veren politika (sahip, yönetici, okuyucular) ve salt okura kısıtlayan politika, ayarsız sorgu düşer; politikası olmayan kullanıcı satır görmez

## Bağlam ve Problem

Raporun kapsamı (sağlayıcı yalnızca kendi satırlarını görür) bugün uygulamada: depo her sorguya
`AND provider_id = toUUID(:provider)` ekler, ArchUnit ve mühürlü `ReportScope` bunu unutturmaz (ADR-0081). Sunucu
kapsamı bilmez: aynı `reporting_ro` kullanıcısı her sağlayıcının satırını okuyabilir. ADR-0081 satır politikasını
ikinci savunma olarak bu adıma bıraktı. 14.6 sekiz tablo daha ekledi (boyutlar, satış, üç MV hedefi); hepsi
`provider_id` taşır.

Sorular:

* Kapsam ClickHouse'a nasıl gider: sağlayıcı başına kullanıcı mı, oturum ayarı mı?
* Salt okur profil (`readonly=1`) ayar değiştirmeyi yasaklar; sınırlar (ADR-0079) korunarak kapsam nasıl değişir?
* Yöneticinin bütün sağlayıcıları görmesi, MV'lerin (sahibin yetkisiyle, ADR-0083) her satırı okuması nasıl sürer?
* Ayarı unutan sorgu ne görür?

## Karar Etkenleri

* Uygulamanın süzgeci unutulsa da başka sağlayıcının satırı görünmemeli (kabul kriteri: süzgeç kapalıyken kapsam
  testi).
* Kapalı kalmalı: ayarsız, bozuk ya da yeni bir kullanıcı veri görmemeli.
* Sınırlar (süre, satır, bellek) salt okurda değişmez kalmalı.
* Az parça: sağlayıcı başına kullanıcı ve parola yok; politika göçte, sürümlü (ADR-0080).
* MV'ler ve Grafana etkilenmemeli.

## Değerlendirilen Seçenekler

1. **Oturum ayarı (`SQL_provider`), her sorguda `SETTINGS` yan tümcesiyle; politika göçte** (seçilen).
2. Sağlayıcı başına ClickHouse kullanıcısı (`TO provider_x`).
3. Bağlantıya ayar (URL ya da `SET`), havuzda sağlayıcı başına bağlantı.
4. Satır politikası yok, yalnızca uygulamanın süzgeci (bugünkü durum).

## Karar

Seçenek 1. **Sorulmadı, önerilen seçildi** (kullanıcının kuralı: soru sorma, önerileni uygula).

### Politika (göç V11, şemanın sahibi yaratır)

Politikalı dokuz tablo: `booking_current`, `fact_booking_status_change`, `fact_payment`, `dim_resource_section`,
`dim_event`, `fact_sale`, `revenue_daily`, `occupancy_event`, `funnel_daily`. Her birinde iki politika:

```sql
CREATE ROW POLICY IF NOT EXISTS fact_payment_readers ON fact_payment
AS PERMISSIVE FOR SELECT USING 1
TO admin, reporting_owner, reporting_ro, grafana_ro;

CREATE ROW POLICY IF NOT EXISTS fact_payment_scope ON fact_payment
AS RESTRICTIVE FOR SELECT
USING getSetting('SQL_provider') = 'all' OR provider_id = toUUIDOrZero(getSetting('SQL_provider'))
TO reporting_ro;
```

* **Kısıtlayan politika yalnızca salt okura.** ClickHouse belgesi: politika yalnızca salt okur kullanıcıda güvenilir
  (yazma ve DDL atlatabilir). Sahip, yönetici ve Grafana kısıtlanmaz.
* **İzin veren politika şart.** Kısıtlayan politika izin vereni daraltır; tek başına 0 satır (14.7'nin deneyi).
* **Politikası olmayan kullanıcı satır görmez:** `infra/clickhouse/config.xml`,
  `access_control_improvements.users_without_row_policies_can_read_rows = false`. Varsayılan (`true`) tersi: listeye
  eklenmeyi unutulan bir kullanıcı her sağlayıcıyı okurdu. Bedeli: sahip, yönetici ve Grafana her politikalı tabloda
  izin veren politikada anılır; sahip anılmazsa sahibin yetkisiyle çalışan MV'ler boş hesaplar (Kır ve gör 4).
* **MV hedefleri ayrı politika ister:** kaynaktan devralmaz.
* **Politikasız tek tablo `ingest_watermark`:** sağlayıcı taşımaz.
* Sahibe `CREATE`, `ALTER`, `DROP ROW POLICY ON reporting.*` (`users.xml`): politika göçle gelir, XML kullanıcılarına
  atanabilir.

### Kapsam sorguya nasıl gider

* Her sorgunun sonunda `SETTINGS SQL_provider = :scope` (`ScopeFilter.SETTINGS`); değer bağlı parametre: sağlayıcının
  kimliği ya da yöneticinin kapsamında `all`. SQL'e birleştirilmez.
* Uygulamanın süzgeci (`ScopeFilter.where`) kalır: asıl kontrol o, politika ikinci hat.
* Salt okur profil `readonly=1` kalır; yalnızca bu ayar değişebilir:
  `<constraints><SQL_provider><changeable_in_readonly/></SQL_provider></constraints>`. Süre ve satır sınırları yine
  yükseltilemez (`READONLY`, 164).
* **Ayarsız sorgu düşer:** `getSetting` tanımsız ayarda `UNKNOWN_SETTING` (115) verir; politikalı tabloyu ayarsız
  okuyan sorgu boş değil hata döner. Profilde varsayılan değer yok (yazılırsa tırnak ister, yoksa sunucu açılmaz:
  `CANNOT_RESTORE_FROM_FIELD_DUMP`, 14.7'nin bulgusu).
* **Bozuk değer hiçbir satıra uymaz:** `toUUIDOrZero` sıfır UUID'e çevirir; `toUUID` hata verirdi (Kır ve gör 6).

### Neye karşı, neye karşı değil

* **Karşı:** uygulamanın süzgecini unutan ya da yanlış yazan sorgu (yeni rapor, elle SQL).
* **Karşı değil:** ayarı başka sağlayıcıyla dolduran uygulama. Ayar uygulamadan gelir; kapsamı JWT'den kuran kod
  (`ReportScope`, ADR-0081) hâlâ tek kaynak.
* `serialize_query_plan=1` tek düğümde politikayı atlatmadı (14.7'nin denemesi).

### Kapsam dışı

* Sağlayıcı başına ClickHouse kullanıcısı (Seçenek 2) ve Grafana'nın sağlayıcı başına görünümü (14.11'in
  backoffice'i ile).
* Ingest kullanıcısına politika (yazar `SELECT` yetkisi almaz, ADR-0079).

### AWS'de

Politika ve ayarlar SQL ile XML'de; ClickHouse Cloud ve Altinity operatöründe (14.13) aynı dosya ve göç. Cloud'da
`config.d` yok: `users_without_row_policies_can_read_rows` destek talebiyle ya da hizmetin ayarıyla.

### Doğrulama

* Platform `ClickHouseIsolationIT` 10 (14.6'da 8): salt okur yalnızca kapsam ayarını değiştirebilir (sınır
  `READONLY`); politikanın anmadığı kullanıcı satır görmez, politikasız tablo görünür.
* reporting `RowPolicyIT` 38: politikalı dokuz tablonun her birinde, uygulamasız (sorguda sağlayıcı süzgeci yok)
  salt okur yalnızca ayarın sağlayıcısını görür, `all` ikisini; ayarsız sorgu `SQL_provider` hatasıyla düşer, bozuk
  değer boş; sahip ve Grafana ikisini görür (MV hedefleri yenilemeden sonra iki sağlayıcıyla dolu); su seviyesi
  ayarsız okunur; `provider_id` taşıyan her tablo (görünümler hariç) listede ve iki politikası var
  (`system.tables`, `system.row_policies`).
* `BookingReportIT` 10, `AnalyticsReportIT` 7, `ReadModelIngestIT` 8 değişmeden geçer (sorgular ayarla).
* Kır ve gör (step-14.7): uygulamanın süzgeci kapalıyken kapsam testleri geçer (kabul kriteri); politika, `all` dalı,
  `toUUIDOrZero` (`OR` kısa devre yapmaz: `toUUID('all')` yöneticide düşer), sahibin ve Grafana'nın izin veren
  politikası, sunucu ayarı, `changeable_in_readonly`, `SETTINGS`'in eklenmesi ve politikasız yeni tablo: 11/11.

## Seçeneklerin Artı ve Eksileri

### Oturum ayarı, sorguda (seçilen)

* İyi, çünkü tek okuyucu kullanıcı ve havuz kalır; ayar sorguyla birlikte, havuzdaki bağlantıda kalmaz.
* İyi, çünkü kapalı: ayarsız sorgu düşer, yeni kullanıcı satır görmez.
* Kötü, çünkü ayarı uygulama koyar: kötü niyetli ya da yanlış kapsamı kuran koda karşı değil.
* Kötü, çünkü her politikalı tabloda her okuyucu anılmalı; yeni tablo iki politika ister. Unutulursa tablo herkese
  açık: `users_without_row_policies_can_read_rows` yalnızca politikası olan tabloya işler. `RowPolicyIT` sistem
  tablolarından `provider_id` taşıyan her tabloyu bulur, iki politikası yoksa düşer (Kır ve gör 8).

### Sağlayıcı başına kullanıcı

* İyi, çünkü kapsam kimlikte: uygulama başka sağlayıcıyı isteyemez.
* Kötü, çünkü yüzlerce kullanıcı, parola ve havuz; sağlayıcı eklemek ClickHouse'ta kullanıcı yaratmak.

### Bağlantıya ayar

* İyi, çünkü sorgu metni değişmez.
* Kötü, çünkü havuzdaki bağlantı ayarı taşır: sonraki istek önceki sağlayıcının kapsamıyla koşabilir; sağlayıcı
  başına havuz yine çok parça.

### Yalnızca uygulamanın süzgeci

* İyi, çünkü en basit; ArchUnit ve mühürlü tür unutmayı build'de yakalar.
* Kötü, çünkü elle yazılan SQL ve yeni rapor tek hatta güvenir; kabul kriterini karşılamaz.

## Ek Bilgiler

* ClickHouse: [satır politikası](https://clickhouse.com/docs/sql-reference/statements/create/row-policy),
  [`access_control_improvements`](https://clickhouse.com/docs/operations/server-configuration-parameters/settings#access_control_improvements),
  [ayar kısıtları](https://clickhouse.com/docs/operations/settings/constraints-on-settings),
  [özel ayarlar](https://clickhouse.com/docs/operations/settings/query-level#custom_settings),
  [`getSetting`](https://clickhouse.com/docs/sql-reference/functions/other-functions#getsetting).
* Adım: [step-14.7](../steps/step-14.7.md). İlgili: ADR-0078, ADR-0079, ADR-0080, ADR-0081, ADR-0083. Issue #30.
