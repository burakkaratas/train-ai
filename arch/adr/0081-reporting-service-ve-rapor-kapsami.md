---
status: "accepted"
date: 2026-12-23
decision-makers: [proje ekibi]
---

# `reporting-service`: hexagonal rapor servisi, her rapor portunun ilk argümanı zorunlu `ReportScope` (ArchUnit denetler), salt okur `DataSource` platformdan, ilk rapor keyset sayfalı rezervasyon listesi ve `asOf`

## Bağlam ve Problem

Okuma modelinin (ADR-0078) tek sahibi `reporting-service` olacak: şemanın ve göçlerinin sahibi (ADR-0080), raporların
tek okuyucusu (`reporting_ro`, ADR-0079). Raporlar sağlayıcıya ve yöneticiye açık. Sağlayıcı yalnızca kendi satırlarını
görmeli (ADR-0014'ün sahiplik kuralı); okuma modelinin tablolarında her sağlayıcının satırı yan yana durur
(`provider_id`, `ORDER BY`'ın başında).

Bir raporun süzgeci unutulursa sağlayıcı başkasının gelirini görür. İşlemsel servislerde sahiplik kaynağın kendisinde
(etkinliğin sahibi, rezervasyonun müşterisi); rapor ise bir kümedir, sahiplik sorguya yazılmak zorunda. Altı rapor
(ADR-0078'in kataloğu) her biri ayrı SQL: kural bir alışkanlıkla değil yapıyla korunmalı.

Sorular:

* Kapsam nerede ve nasıl zorunlu olur?
* Servisin ClickHouse bağlantısı (okuyucu) kimin, nasıl açılır?
* İlk rapor (rezervasyon listesi) nasıl sayfalanır, `asOf` neyi söyler?

## Karar Etkenleri

* Kapsamı unutan bir rapor yazılamamalı ya da build'de düşmeli; incelemeye kalmamalı.
* Sağlayıcının başka bir sağlayıcıyı istemesi açık bir hata olmalı (403), sessizce kendi verisi değil.
* Servis yalnızca okur: bağlantı salt okur kullanıcıyla, göçlerden sonra.
* Sayfalama derin sayfada da ucuz olmalı ve araya yeni satır girince kaymamalı.
* Özellik platformdan ve build-logic'ten gelmeli (proje kuralı); servis yalnızca kendi raporlarını yazmalı.

## Değerlendirilen Seçenekler

Kapsam:

* Her rapor portunun ilk argümanı `ReportScope`, depo onu süzgece çevirir; ArchUnit kuralı (seçilen)
* ClickHouse satır politikası (`ROW POLICY`), sağlayıcı başına kullanıcı ya da ayar
* Web katmanında ortak bir süzgeç (aspect, `HandlerInterceptor`) sorguya kapsamı ekler
* Her raporun kendi süzgeci, yalnızca kod incelemesiyle

Sayfalama:

* Keyset (`(created_at, booking_id) > imleç`) (seçilen)
* `LIMIT ... OFFSET ...`

## Karar

### Servis

Yeni hexagonal servis `reporting-service` (port 8086), saga'nın iskeletinden: `domain`, `application.port.in/out`,
`application.service`, `adapter.in.web`, `adapter.out.clickhouse`. PostgreSQL'i, Redis'i, Kafka'sı yok (besleme
14.5'te). Build-logic'te `reservation.clickhouse` eklentisi: `spring-boot-starter-jdbc`, JDBC v2 sürücüsü yalnızca
çalışma anında, OpenTelemetry JDBC ve HikariCP enstrümantasyonu; integrationTest'e sürücü. Gateway rotası
`/api/v1/reports/**` (istek sınırı, devre kesici), API belgesi Swagger UI'da. Keycloak'ta `reporting-service` istemcisi
(servis hesabı; ısınmanın kendi token'ı, ADR-0051).

### Kapsam: `ReportScope`

* **Domain'de mühürlü bir tür:** `Provider(providerId)` (süzgeç `provider_id = ?`) ya da `Everyone` (süzgeç yok,
  yalnızca yönetici).
* **İstekten kapsam** (`ReportScope.of(sub, admin, providerId)`): sağlayıcı kendini görür, kendi kimliğini verebilir;
  başka bir sağlayıcıyı isterse `RPT-BUS-0001` (403, `ACCESS_DENIED`). Yönetici bir sağlayıcı seçebilir, seçmezse
  hepsini görür. Uç nokta `hasRole('PROVIDER')`: hiyerarşi yöneticiyi kapsar, müşteri `PLT-SEC-0002` (403).
* **Her rapor portu kapsamla başlar:** `application.port.in` ve `port.out`'taki arayüzlerin her metodunun ilk
  argümanı `ReportScope` (servisin `ArchitectureTest`'inde `REPORT_PORTS_TAKE_THE_SCOPE_FIRST`). Depo kapsamı
  `switch` ile süzgece çevirir: mühürlü tür yeni bir kapsam eklenince derlenmez.
* **ClickHouse adapter'da kalır:** ortak kural `CLICKHOUSE_STAYS_IN_ITS_ADAPTER` (`com.clickhouse`, platformun
  ClickHouse paketi ve `org.springframework.jdbc` yalnızca `adapter.out.clickhouse` ve `adapter.out.persistence`'ta).

### Okuyucu: platformun `DataSource`'u

* `ReservationClickHouseAutoConfiguration` servisin `DataSource`'unu kurar: HikariCP, `reporting_ro`,
  veritabanlı adres, havuz 4 (`reservation.clickhouse.reader.*`). Göçlerden sonra açılır (`ClickHouseMigrator`'a
  bağlı): şema hazır olmadan sorgu yok. Spring Boot'un `DataSourceAutoConfiguration`'ından önce sıralanır, onunki
  geri çekilir; `JdbcClient`, sağlık bileşeni, OpenTelemetry sarmalayıcısı ve havuz metrikleri bunun üstüne.
* Salt okurluk sunucuda (yetki yalnızca `SELECT`, profil `readonly=1`); havuzun `readOnly`'si bir şey eklemez
  (denendi: açıkken de sorgular geçiyor, yazma yine `ACCESS_DENIED`).
* `ClickHouseDefaultsEnvironmentPostProcessor`: servis yalnızca `reservation.clickhouse.database`'i yazar; adres
  `jdbc:clickhouse:http://localhost:8123`, parolalar **yalnızca `dev` profilinde** kullanıcının adı (ADR-0045).

### İlk rapor: rezervasyon listesi

`GET /api/v1/reports/bookings?from&to&status&providerId&cursor&size`:

* **Kaynak** `booking_current` (göç `V1__booking_current.sql`): `ReplacingMergeTree(version)`,
  `ORDER BY (provider_id, booking_id)`; müşteri yok. Okuma `FINAL` ile: birleşmemiş eski sürüm tek satıra iner,
  durum süzgeci son sürüme uygulanır.
* **Aralık** açılış anı `[from, to)`, en çok 366 gün (`ReportPeriod`, domain: `RPT-VAL-0001` başı sonundan önce
  değil, `RPT-VAL-0002` fazla uzun). `size` 1-500, varsayılan 100 (Bean Validation, `PLT-VAL-0001`).
* **Keyset sayfalama:** sıra `(created_at, booking_id)`; servis bir fazla satır ister, fazlası varsa `next` son
  satırın anahtarı. İmleç istemciye opak (Base64URL `epochMillis~uuid`), okunamazsa `RPT-VAL-0003`.
* **`asOf`:** tablonun en yeni olayının anı (`max(updated_at)`), kapsamdan bağımsız (kullanıcı seçti); tablo boşsa
  `null`. 14.5'te tüketicinin su seviyesine geçer, API değişmez.
* Zamanlar milisaniye olarak taşınır (`fromUnixTimestamp64Milli`, `toUnixTimestamp64Milli`): sürücünün saat dilimi
  yorumuna kalmaz.

### Sonuçlar

* İyi, çünkü kapsamı unutan rapor build'de düşer: ArchUnit kuralı portta, mühürlü tür depoda (Kır ve gör 1 ve 5).
* İyi, çünkü sağlayıcının başka sağlayıcıyı istemesi 403: istemci hatasını görür, boş liste sanmaz.
* İyi, çünkü servis kendi DataSource'unu yazmaz: okuyucu, göçten sonra açılış ve dev-only parolalar platformda.
* İyi, çünkü keyset derin sayfada da ilk sayfa kadar ucuz ve araya giren yeni satır sayfayı kaydırmaz.
* Kötü, çünkü kapsam sunucuda değil uygulamada: aynı `reporting_ro` kullanıcısı her sağlayıcının satırını okuyabilir.
  Satır politikası (sağlayıcı başına kullanıcı ya da ayar) bir ikinci savunma olarak 14.7'nin konusu.
* Kötü, çünkü `FINAL` okumada birleştirme yapar: büyük tabloda pahalı. Refreshable MV'ler (14.6) ve önbellek (14.8)
  rapor başına ayrı ele alınır; liste `provider_id` ile daralır.
* Kötü, çünkü `asOf` bugün tablonun en yeni olayı: tüketici geride kalırsa (olay geldi, yazılmadı) bunu söylemez.
  14.5'te su seviyesine geçer.

### Doğrulama

* Birim (`test`): 30. `ReportScopeTest` 5 (sağlayıcı kendini görür, kendini adlandırabilir, başkasını isteyemez,
  yönetici herkesi ya da seçtiğini görür), `ReportPeriodTest` 4 (366 gün sınırı, 1 ms fazlası, baş sondan önce),
  `BookingCursorTest` 6, `BookingReportServiceTest` 4 (bir fazla satır, kısa ve tam son sayfa, imleç son satırdan),
  `ErrorCatalogTest` 11. `ArchitectureTest` 31 (ortak kurallar ve kapsam kuralı).
* Entegrasyon: `BookingReportIT` 10, gerçek sunucu, Keycloak ve ClickHouse 26.8: sağlayıcı yalnızca kendi satırını
  görür, başkasını isteyince `RPT-BUS-0001`; yönetici hepsini ya da seçtiğini; müşteri `PLT-SEC-0002`; birleşmemiş iki
  sürümde son sürüm (durum süzgeci eski durumu bulmaz); imleçle 2+2+1 sayfa, açılış sırasıyla; aralığın başı dahil
  sonu hariç; `asOf` boşken `null`, doluyken bütün tablonun en yenisi; satırın alanları; sınırlar (`size` 501, imleç,
  367 gün, ters aralık, eksik `from`). Ortak IT'ler (`MetricsIT`'te `db.system.name` `clickhouse`, `TracingIT`'te
  ClickHouse sorgusu span ve metni temizlenmiş), `ClickHouseIsolationIT`. Platform: `ClickHouseMigratorIT` 11
  (okuyucu göçlerden sonra açılır, `currentUser()` `reporting_ro`, INSERT `ACCESS_DENIED`),
  `ClickHouseDefaultsEnvironmentPostProcessorTest` 4.
* PIT (domain ve uygulama): 12/12 öldü; ilk koşuda kalan tek mutant eşdeğerdi (imleçte ayırıcının yeri `< 0`
  ile `<= 0`: başta `~` da okunamaz), denetim kaldırıldı, sınır dışı hatası da okunamayan imleç sayılıyor.
* Kır ve gör (step-14.4): kapsam süzgeci kalkınca, `FINAL` olmayınca, imleç uygulanmayınca, müşteri girebilince,
  kapsamsız port metodu eklenince, uygulama katmanı JDBC'ye bağlanınca ilgili test düştü (6/6).
* İmaj: ilk CI'da eğitim koşusu (ADR-0067, ClickHouse'suz) göçte düştü; `training` profili ClickHouse göçlerini de
  kapatır (`TrainingDefaultsEnvironmentPostProcessorTest`), yerelde aynı koşu önce 1, sonra 0 ile çıktı.

## Seçeneklerin Artı ve Eksileri

### Zorunlu `ReportScope` ve ArchUnit (seçilen)

* İyi, çünkü kural yapıda: imza kapsamsız yazılamaz, depo kapsamı `switch` ile işler.
* İyi, çünkü test edilebilir: kapsam saf bir fonksiyon (`ReportScope.of`), birim testte.
* Kötü, çünkü depo kapsamı yok sayabilir (imza zorlar, kullanım zorlamaz): bunu IT yakalar ("başka sağlayıcının
  satırı görünmez", Kır ve gör 1).

### ClickHouse satır politikası

* İyi, çünkü kural sunucuda: uygulamanın hatası veriyi açmaz.
* Kötü, çünkü sağlayıcı başına kullanıcı (yüzlerce kullanıcı ve parola) ya da oturum ayarı (`SET` ile
  `provider_id`; salt okur profil `readonly=1` ayar değiştirmeyi yasaklar, `readonly=2` gerekir) ister. İkinci savunma
  olarak 14.7'de gelir.

### Web katmanında ortak süzgeç

* İyi, çünkü tek yerde.
* Kötü, çünkü SQL'i yeniden yazmak ya da her sorguya görünmez bir parametre eklemek: kapsamın nerede işlendiği
  koddan okunmaz, birleştirmeli raporlarda (14.6) hangi tablonun süzüldüğü belirsizleşir.

### Yalnızca kod incelemesi

* Kötü, çünkü altı rapor, her biri ayrı SQL: unutulan bir süzgeç sessizce veri açar.

### `LIMIT ... OFFSET`

* İyi, çünkü sayfa numarasıyla atlamak kolay.
* Kötü, çünkü ClickHouse atlanan satırları da okur ve sıralar: derin sayfa pahalı; iki istek arasında yeni satır
  gelirse sayfa kayar (aynı satır iki kez ya da hiç).

## Ek Bilgiler

* ClickHouse `FINAL`: <https://clickhouse.com/docs/sql-reference/statements/select/from#final-modifier>.
* Takma adın sütunu gölgelemesi ve `prefer_column_name_to_alias`:
  <https://clickhouse.com/docs/operations/settings/settings#prefer_column_name_to_alias>.
* Keyset sayfalama: <https://use-the-index-luke.com/no-offset>; ClickHouse `LIMIT ... OFFSET`:
  <https://clickhouse.com/docs/sql-reference/statements/select/limit>.
* Satır politikası: <https://clickhouse.com/docs/sql-reference/statements/create/row-policy>.
* OpenTelemetry JDBC enstrümantasyonu:
  <https://github.com/open-telemetry/opentelemetry-java-instrumentation/tree/main/instrumentation/jdbc>.
* İlgili: ADR-0014 (sahiplik), ADR-0045 (dev-only parolalar), ADR-0051 (ısınma), ADR-0078 (okuma modeli ve rapor
  kataloğu), ADR-0079 (kullanıcılar), ADR-0080 (göçler). Issue #27.

**Güncelleme (step-14.7, [ADR-0084](0084-clickhouse-satir-politikasi.md)):** kapsam artık sunucuda da: her sorgu
`SETTINGS SQL_provider = :scope` ile biter (sağlayıcının kimliği ya da `all`), salt okur kullanıcı politikalı
tablolarda yalnızca o sağlayıcının satırlarını görür. Uygulamanın süzgeci (`ScopeFilter.where`) asıl kontrol olarak
kalır; ArchUnit kuralı ve mühürlü `ReportScope` değişmedi.

**Güncelleme (step-14.8, [ADR-0085](0085-rapor-onbellegi-ve-sorgu-sinirlari.md)):** raporlar Redis'te 30 s saklanır; önbelleğin portu (`ReportCache`) da kapsamı ilk
argüman alır, ArchUnit kuralı onu da kapsar; anahtarda kapsam (`provider=<uuid>` ya da `all`). Okuma modelinin
sorguları süreli ve devreli.
