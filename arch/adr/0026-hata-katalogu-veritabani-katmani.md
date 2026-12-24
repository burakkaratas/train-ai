---
status: "accepted"
date: 2026-12-16
decision-makers: [proje ekibi]
---

# Hata kataloğu: veritabanı katmanı; platformun kendi migration'ı, yalnızca değişiklikler, yönetici API'si

## Bağlam ve Problem

Hata mesajları dosyalarda duruyor: servisin `errors/messages_tr.properties` ve `_en` dosyaları, platformun
`errors/platform-messages_*` dosyaları (ADR-0016, ADR-0017). Bir mesajı düzeltmek, örneğin destek ekibinin yanlış
anlaşılan bir cümleyi değiştirmesi, bugün build ve deploy gerektiriyor.

Katalog tasarımı baştan bir zincir öngördü: önbellek → veritabanı → dosya (roadmap, "Hata tasarımı"). Bu adım
veritabanı katmanını ekliyor; önbellek step-02.6'da.

Üç soru var:

1. **Tabloyu kim açar?** Tablo her servisin kendi şemasında olmalı (ADR-0022). Dört servis aynı tabloyu ister, gateway'in
   veritabanı yok. Migration'lar servisin `db/migration` klasöründe ve numaraları servise ait (ADR-0023).
2. **Tabloda ne durur?** Dosya build sırasında denetleniyor: her kodun her dilde mesajı var mı, parametreler aynı mı,
   `MessageFormat` geçerli mi (`ErrorCatalogTest`). Tabloya yazılan bu denetimden geçmez.
3. **Mesaj nasıl değiştirilir?**

## Karar Etkenleri

* Bir kez yazılmalı, dört servise birden gelmeli (platform-starter); servis bir şey yazmamalı.
* Servisin migration numaralarına dokunmamalı.
* Dosya asıl kaynak kalmalı; build sırasındaki denetim boşa çıkmamalı.
* Hata yanıtı hiçbir zaman başarısız olmamalı: veritabanı bozuk ya da kapalıysa kullanıcı yine bir mesaj görmeli.
* Yanlış bir değişiklik kaydedilmeden yakalanmalı; kimin değiştirdiği bilinmeli.

## Değerlendirilen Seçenekler

Migration:

* **Platform, ayrı geçmişle** (`platform_schema_history`)
* **Platform, aynı geçmişte** (`V0_1__...` gibi servisinkilerden küçük bir sürüm)
* **Her servis kendi kopyasını** (dört serviste aynı `V2__create_error_message.sql`)

Tablonun içeriği:

* **Yalnızca değişiklikler** (tablo boş başlar)
* **Tüm mesajlar** (açılışta dosyadan tabloya kopyalanır, tablo asıl kaynak olur)

Değiştirme:

* **Yönetici API'si** (ADMIN, kaydetmeden önce denetim)
* **Yalnızca SQL** (psql ile `INSERT`/`UPDATE`)

## Karar

* **Migration: platform, ayrı geçmişle.** platform-starter'ın `V1__create_error_message.sql`'i servisin şemasında,
  `platform_schema_history` geçmişiyle çalışır.
* **İçerik: yalnızca değişiklikler.** Satır, aynı kodun aynı dildeki dosya mesajının önüne geçer; silinince dosyadaki
  geri gelir.
* **Değiştirme: yönetici API'si.** `GET`, `PUT`, `DELETE /api/v1/admin/error-messages/{code}/{locale}`, yalnızca ADMIN,
  veritabanı olan her serviste.

### Ayrıntılar

**Platformun migration'ı (`PlatformMigrations`).**

* Spring Boot açılışta `flyway.migrate()` çağırır; `FlywayMigrationStrategy` bean'i bunun yerine geçer. Platformun
  stratejisi önce servisin migration'larını çalıştırır, sonra platformunkileri.
* Platformun Flyway'i servisinkinin ayarlarını kopyalar: aynı bağlantı (şemanın sahibi, ADR-0023), aynı şema, aynı
  placeholder'lar, aynı `afterMigrate.sql`. Farklı olan yalnızca geçmiş tablosu ve migration klasörü
  (`classpath:com/reservation/platform/persistence/migration`).
* `afterMigrate.sql` geçmiş tablosunu `${flyway:table}` ile adlandırır; uygulamanın rolünün yazma yetkisi her iki
  geçmişten de alınır.
* **Tuzak 1:** servisin şeması bu noktada boş değildir, en azından servisin geçmiş tablosu vardır. Flyway, geçmiş tablosu
  olmayan dolu bir şemaya migration uygulamaz. Çözüm `baselineOnMigrate`: geçmiş tablosu açılır, bir başlangıç satırı
  yazılır.
* **Tuzak 2:** başlangıç sürümü varsayılan olarak `1`'dir. Öyle kalsaydı Flyway platformun `V1`'ini "başlangıçtan önce"
  sayar ve uygulamazdı. Başlangıç sürümü `0`.
* Platform migration'ı servisinkinden sonra çalıştığı için şema her zaman dolu, yol her zaman aynı: test container'ında
  da, yıllardır çalışan bir veritabanında da önce "baselined with version: 0", sonra `V1`.
* `@DataJpaTest` de aynı stratejiyi kullanır (`AutoConfigureDataJpa.imports`): dilim testindeki şema uygulamanınkiyle
  aynıdır.

**Tablo.** `error_message (code, locale, message, updated_at, updated_by)`, birincil anahtar `(code, locale)`.

* `locale` bölgesizdir (`en`, `en-GB` değil): dosyalar da dil başına.
* `message` en çok 1000 karakter, boş olamaz.
* `updated_by` değiştiren yöneticinin Keycloak kimliği (`sub`).

**Zincir (`DatabaseErrorCatalog`).** Her dil için önce tablo, sonra dosya:

1. İstenen dilin değişikliği
2. İstenen dilin dosyası
3. Varsayılan dilin değişikliği
4. Varsayılan dilin dosyası
5. Kodun kendisi

* Dil düşüşü ve uyarı logları iki katalogda ortak (`AbstractErrorCatalog`).
* Veritabanına ulaşılamazsa (`DataAccessException`) ya da satır geçerli bir `MessageFormat` değilse dosyadaki mesaj
  kullanılır ve uyarı loglanır. Elle SQL ile yazılmış bozuk bir satır hata yanıtını bozmaz.
* Gateway'de ve platform-starter'ın kendi testlerinde veritabanı yok: katalog yalnızca dosyadır
  (`reservation.persistence.schema` yoksa auto-configuration devreye girmez).

**API (`ErrorMessageController`, `ErrorMessageAdministration`).** Kaydetmeden önce dosyanın build sırasında geçtiği
denetimlerin en önemlileri:

| Denetim | Yanıt |
|---|---|
| Anahtar katalogda var (yeni bir kod uydurulamaz; kodu fırlatan kod da yoktur) | 404 `PLT-BUS-0001` |
| Dil desteklenen dillerden biri, bölgesiz | 400 `PLT-VAL-0008` |
| Mesaj geçerli bir `MessageFormat` | 400 `PLT-VAL-0009` |
| Parametre sayısı dosyadakiyle aynı (en büyük `{n}` + 1) | 400 `PLT-VAL-0010` |
| Mesaj boş değil, en çok 1000 karakter (Bean Validation) | 400 `PLT-VAL-0001` |

* Yol sabittir (`/api/v1/...`) ve eşlemede sürüm özniteliği yoktur. API sürümlemesini (ADR-0011) yalnızca inventory-service
  açmış. `version = "1"` yazılsaydı booking, payment ve notification açılmazdı: "API version specified, but no
  ApiVersionStrategy configured" (ilk build'de üç serviste böyle kırıldı). Özniteliksiz eşleme iki türde de çalışır.
* `PUT` ve `DELETE` idempotenttir: aynı istek iki kez gelse de sonuç aynı. Etkinlik API'sindeki "komut" kuralının
  (ADR-0011) istisnası: burada iş anlamı taşıyan bir komut yok, yerine konan bir değer var.
* Yazma tek SQL'dir: `insert ... on conflict (code, locale) do update ... returning`. Önce okuyup sonra yazmak, aynı anda
  gelen iki istekte çakışırdı.
* Değişiklik bir sonraki hatada geçerlidir: önbellek yok, her hata yanıtı tabloyu okur. step-02.6 önbelleği ekleyince
  "değişikliği önbellekten nasıl düşürürüz" sorusu gelecek.

**Test bağlantı havuzu.** Yeni IT sınıfı ayrı bir Spring test bağlamı açınca test PostgreSQL'i 100 bağlantı sınırını
aştı: "remaining connection slots are reserved for roles with the SUPERUSER attribute". Spring her test bağlamını
önbellekte açık tutar, Hikari'nin havuzu da varsayılan olarak 10 bağlantıyı boşta bekletir. Testlerde havuz en çok 4,
en az 1 bağlantı (testFixtures context customizer).

### Ne nerede?

| Yer | Ne |
|---|---|
| platform-starter `persistence/PlatformMigrations`, `ReservationPersistenceAutoConfiguration` | Platformun migration'ları, ayrı geçmiş |
| platform-starter `resources/.../persistence/migration/V1__create_error_message.sql` | Tablo |
| platform-starter `error/catalog/AbstractErrorCatalog`, `DatabaseErrorCatalog`, `JdbcErrorMessageStore` | Zincir ve tablo erişimi |
| platform-starter `error/admin/*` | API, kuralları, auto-configuration |
| platform-starter `errors/platform-messages_*` | `PLT-VAL-0008..0010`, `PLT-BUS-0001` |
| platform-starter testFixtures `AbstractErrorMessageOverrideIT` | Uçtan uca, dört serviste |
| platform-starter testFixtures `AbstractPostgresIsolationIT` | İki geçmiş tablosu da sahibin, uygulama değiştiremez |
| 4 servis `ErrorMessageOverrideIT`, `src/main/openapi/openapi.yaml` | Tek satırlık alt sınıf; sözleşmede yeni uç noktalar |

### Sonuçlar

* İyi: mesaj deploy etmeden değişir, dört serviste aynı yoldan; kim değiştirdi bilinir.
* İyi: dosya asıl kaynak kalır, build sırasındaki denetim aynen geçerli. Tabloyu silmek her şeyi dosyaya döndürür.
* İyi: platform yeni bir tablo eklediğinde servislerin migration numaraları etkilenmez.
* Kötü: her hata yanıtı bir SQL sorgusu. Veritabanı kapalıysa hata yanıtı bağlantı havuzunun bekleme süresi kadar
  gecikir (Hikari'de varsayılan 30 saniye), sonra dosyadaki mesaj gelir. step-02.6'nın önbelleği bunu çözer.
* Kötü: servisin iki geçmiş tablosu var; şemayı elle inceleyen birinin ikisini de bilmesi gerekir.
* Kötü: değişiklik yalnızca o servisin şemasında. Platform kodu `PLT-SEC-0001` dört serviste ayrı ayrı değiştirilmeli.
* Kötü: yönetici API'si gateway'den geçmiyor (gateway yalnızca `/api/v1/events/**`'u yönlendiriyor); şimdilik servise
  doğrudan çağrılır. Yönlendirme step-12'de.

### Doğrulama

* Birim testleri (platform-starter):
  * `DatabaseErrorCatalogTest` (6): değişiklik yalnızca kendi dilinde geçerli; varsayılan dilin değişikliği dosyasından
    önce; değişiklik de dile göre biçimlenir ("1,500"); bozuk satır ve kapalı veritabanı dosyaya düşer.
  * `ErrorMessageAdministrationTest` (5): geçerli mesaj kaydedilir; bilinmeyen anahtar, desteklenmeyen ya da bölgeli dil,
    bozuk `MessageFormat`, farklı parametre sayısı reddedilir ve hiçbir şey yazılmaz.
  * `ArchitectureTest`: uç nokta kuralları artık platform-starter'da da çalışıyor.
* `ErrorMessageOverrideIT` dört serviste (4 test, gerçek Keycloak ve PostgreSQL):
  * Platform geçmişinde başlangıç (0) ve `V1`.
  * ADMIN `PLT-SEC-0001`'in Türkçesini değiştirir; token'sız istek yeni mesajı alır, İngilizce istek dosyadakini.
    Silince dosyadaki geri gelir.
  * PROVIDER değiştiremez (403).
  * Bozuk mesaj 400 `PLT-VAL-0009`, bilinmeyen kod 404 `PLT-BUS-0001`.
* `PostgresIsolationIT` dört serviste: iki geçmiş tablosu da sahibin; uygulama ikisini de değiştiremez, `error_message`'a
  yazabilir.

## Seçeneklerin Artı ve Eksileri

### Platform, ayrı geçmişle (seçilen)

* İyi: platformun ve servisin numaraları bağımsız; platform tablosu dört servise kendiliğinden gelir.
* Kötü: Boot'un tek Flyway'inin yanına ikinci bir çalıştırma; baseline tuzağı (sürüm 0) bilinmeli.

### Platform, aynı geçmişte

* İyi: tek geçmiş tablosu, ek kod yok.
* Kötü: platform sonradan `V0_2` eklerse, `V5`'i uygulanmış serviste bu "eski" bir sürümdür. Flyway onu `outOfOrder`
  kapalıyken uygulamaz. `outOfOrder` açmak servisin kendi migration'larında da sırayı gevşetir.

### Her servis kendi kopyasını

* İyi: Flyway'e yeni bir şey gerekmez; servis tabloyu görür.
* Kötü: dört kopya zamanla ayrışır; bir sütun eklemek dört servise ayrı migration demek. Kopyaların aynılığını
  denetleyen bir test gerekir.

### Yalnızca değişiklikler (seçilen)

* İyi: dosya asıl kaynak, build denetimi geçerli; tablo küçük, neyin değiştirildiği bir bakışta görünür.
* Kötü: tablodan bakan biri dosyadaki mesajı görmez; ikisini birlikte gösteren bir görünüm yok.

### Tüm mesajlar

* İyi: tablo tek başına tam katalog; tüm değişiklikler tek yerde.
* Kötü: dosya ile tablo hangisi doğru sorusu: yeni deploy'da dosyadaki bir düzeltme tabloyu ezmeli mi?

### Yönetici API'si (seçilen)

* İyi: yanlış mesaj kaydedilmeden yakalanır; kim değiştirdi kaydedilir; ileride bir arayüz aynı API'yi kullanır.
* Kötü: kod, belge ve test; her serviste aynı adreste, gateway'den henüz geçmiyor.

### Yalnızca SQL

* İyi: kod yok.
* Kötü: bozuk mesaj ancak okunurken fark edilir (dosyaya düşer, uyarı loglanır); veritabanına yazma yetkisi gerekir;
  kim değiştirdi izlenmez.

## Ek Bilgiler

* **İlgili kararlar:** ADR-0016 (hata modeli), ADR-0017 (dil ve güvenli düşüş), ADR-0022 (servis başına şema), ADR-0023
  (Flyway, iki rol, `afterMigrate.sql`), ADR-0014 (ADMIN rolü). Sonraki: step-02.6 (Caffeine, L1 önbellek), step-04
  (Redis, servisler arası önbellek ve temizleme), step-12 (gateway yönlendirmesi).
* **Kaynaklar:**
  * [Spring Boot: Database Initialization (FlywayMigrationStrategy)](https://docs.spring.io/spring-boot/how-to/data-initialization.html)
  * [Flyway: yapılandırma ayarları](https://documentation.red-gate.com/fd/reference/configuration/flyway-namespace) ·
    [table](https://documentation.red-gate.com/fd/reference/configuration/flyway-namespace/flyway-table-setting) ·
    [outOfOrder](https://documentation.red-gate.com/fd/reference/configuration/flyway-namespace/flyway-out-of-order-setting) ·
    [yerleşik placeholder'lar (`${flyway:table}`)](https://documentation.red-gate.com/fd/reference/configuration/flyway-namespace/flyway-placeholders-namespace)
  * [Spring Framework: AbstractMessageSource (resolveCode, alwaysUseMessageFormat)](https://docs.spring.io/spring-framework/docs/current/javadoc-api/org/springframework/context/support/AbstractMessageSource.html)
  * [Java 25: MessageFormat (geçersiz kalıp, tırnak kuralı, getFormatsByArgumentIndex)](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/text/MessageFormat.html)
  * [PostgreSQL 18: INSERT ... ON CONFLICT](https://www.postgresql.org/docs/18/sql-insert.html)
  * [Spring Framework: JdbcClient](https://docs.spring.io/spring-framework/reference/data-access/jdbc/core.html)
  * [HikariCP: connectionTimeout (varsayılan 30 saniye)](https://github.com/brettwooldridge/HikariCP)
* **Güncelleme (2026-12-24, [ADR-0088](0088-denetim-kaydi.md)):** yönetici API'sinin değiştiren iki işlemi
  (`ErrorMessageAdministration.put` ve `delete`) denetim kaydı bırakır: eylem `error-message.put|delete`, hedef
  `<kod>/<dil>`, önce ve sonra mesajın kendisi; reddedilen deneme (`PLT-VAL-0008...0010`, `PLT-BUS-0001`) `failure`.
  Sınıf `final` değil (denetim katmanı CGLIB ile sarar). Platform göçlerinin geçmişi 0...5 (`V5__create_audit_event`).
