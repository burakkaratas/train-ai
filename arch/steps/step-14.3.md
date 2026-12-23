# step-14.3: ClickHouse şema göçleri: kendi çalıştırıcımız

**Konu:** okuma modelinin şeması sürümlü SQL dosyalarında durur ve açılışta uygulanır. ClickHouse'ta DDL işlemsel
değil: yarıda kalan göç geri alınamaz, baştan yeniden koşulabilmeli.
**ADR:** [ADR-0080](../adr/0080-clickhouse-sema-gocleri.md). **Issue:** #26. **Önceki:** [step-14.2](step-14.2.md).
**Sonraki:** [step-14.4](step-14.4.md).

## Bu adımda ne yaptık?

Önce tarama. PostgreSQL'in göçlerini Flyway koşuyor (ADR-0023), platformun kendi göçleri ayrı bir geçmişle
(ADR-0026), CI'da `migrations-immutable.sh` uygulanmış göçü karşılaştırıyor. Flyway'in ClickHouse modülü topluluğun
("Verified Versions: N/A"); ClickHouse'ta işlem olmadığı için yarıda kalan göç Flyway'de elle `repair` ister.

Platformda `com.reservation.platform.clickhouse`:

* `ClickHouseMigration`: bir dosya. `V<sürüm>__<açıklama>.sql`, satır sonundaki `;` ile biten ifadeler, LF'li
  içeriğin SHA-256 özeti. Okurken her ifadenin yeniden koşulabilir olduğunu denetler.
* `ClickHouseMigrations`: klasördeki dosyalar, sürüm sırasıyla; aynı sürüm iki kez olamaz.
* `ClickHouseMigrator`: açılışta, şemanın sahibiyle (`reporting_owner`, ADR-0079) veritabanını ve geçmiş tablosunu
  açar, uygulanmış göçleri denetler, bitmemişleri koşar.
* `ReservationClickHouseAutoConfiguration`: `reservation.clickhouse.url` verilmiş ve JDBC v2 sürücüsü classpath'teyse.
* Hata kodları: `PLT-SYS-0006` (göç geçersiz ya da uygulanmışla çelişiyor), `PLT-SYS-0007` (ClickHouse ifadeyi
  reddetti).
* Test fixture'ı `reservation.clickhouse.url`'i artık veritabanısız verir: veritabanını çalıştırıcı açar.

```text
açılış ──► CREATE DATABASE IF NOT EXISTS reporting          (veritabanısız bağlantı, sahip)
       ──► CREATE TABLE IF NOT EXISTS schema_migrations     (version, checksum, state, at)
       ──► denetim: bitmiş göç dosyada aynı mı, dosyası var mı, yeni göç eskiye mi düştü?   ✗ ► PLT-SYS-0006
       ──► her bitmemiş göç:  started ──► ifadeler ──► finished
                                            ✗ ► PLT-SYS-0007, started kalır; sonraki açılış baştan koşar
```

## Öğrenilecekler

### İşlemsiz DDL'de göç nasıl toparlanır?

PostgreSQL'de göç bir işlemdir: ikinci ifade düşerse ilki de geri alınır, göç hiç olmamış sayılır. ClickHouse'ta
`CREATE TABLE` hemen kalıcıdır. İki yol var: göçü bir ifadeye bölmek ya da her ifadeyi yeniden koşulabilir yazmak.
İkincisi seçildi: `IF NOT EXISTS`, `IF EXISTS`, `OR REPLACE`. Yarıda kalan göçün düzeltilmiş hali baştan koşar;
önceki koşunun bıraktığı tablo ikinci kez açılmaz, ifade hiçbir şey yapmadan geçer.

Kural yalnızca belgede olsaydı unutulurdu. Dosya okunurken denetleniyor: `CREATE TABLE a` ilk birim testinde düşer.

### Satır güncellemeden durum

Geçmiş tablosu `MergeTree`, her göç iki satır ekler: `started` ve `finished`. Durum en son satır:
`argMax(state, (at, state))`. ClickHouse'ta `UPDATE` bir mutasyondur (arka planda bütün parçayı yeniden yazar); ekleme
ucuz ve atomik. Aynı milisaniyedeki iki satırda `finished` kazanır, çünkü sıralama ölçütü `(at, state)`.

### Özet neden LF'den?

Git Windows'ta dosyayı CRLF'le çıkarabilir. Özet ham bayttan olsaydı aynı göç Windows'ta "değişmiş" görünür, açılış
dururdu. Satır sonları LF'ye çevrilip özetlenir; yorum satırı ise içerik sayılır, değiştirilirse göç değişmiştir.

### Kilit yok, yarış zararsız

ClickHouse'ta PostgreSQL'in advisory lock'u gibi bir kilit yok. İki kopya aynı anda açılırsa ikisi de aynı göçü koşar;
ifadeler yeniden koşulabilir olduğu için sonuç aynı. `twoCopiesStartingTogetherBothSucceed` bunu sınar.

## Kendin dene

```bash
# 1. Birim ve entegrasyon testleri (Docker)
(cd platform-starter && ./gradlew test --tests '*ClickHouseMigration*' \
  integrationTest --tests '*ClickHouseMigratorIT')

# 2. CI'ın değişmezlik denetimi (yerelde, hedef dalın kopyasıyla)
git worktree add /tmp/base origin/main && .github/scripts/migrations-immutable.sh /tmp/base
```

## Kır ve gör

1. **Özet denetlenmezse.** Uygulanmış göçün özet karşılaştırması `if (false)` oldu.
   `anAppliedMigrationThatChangedStopsTheStart` düştü: başına yorum eklenmiş V1 ile açılış sürdü. Değişiklik hiçbir
   yere uygulanmazdı; şema ile dosya sessizce ayrışırdı.
2. **Başlamış göç bitmiş sayılırsa.** Durum denetimi `applied != null` oldu (`started` da yeterli).
   `aMigrationInterruptedHalfwayRunsAgainFromTheStart` düştü: düzeltilmiş V2 koşmadı (beklenen 1 göç, uygulanan 0),
   `provider_id` sütunu hiç açılmadı. Yarıda kalan göç sonsuza dek yarım kalırdı.
3. **Sıra denetlenmezse.** `aNewMigrationOlderThanAnAppliedOneStopsTheStart` düştü: V3'ten sonra eklenen V2 koştu.
   Başka bir dalda yazılmış göç, sonra gelenin üstüne uygulanırdı; ortamlar farklı sırayla aynı sürüme varırdı.
4. **`IF NOT EXISTS` istenmezse.** `CREATE` kalıbı `CREATE .*` oldu. `ClickHouseMigrationTest`'te iki test düştü:
   `CREATE TABLE a ...` ve `create materialized view v ...` kabul edildi. Böyle bir göç yarıda kalırsa ikinci koşusu
   `TABLE_ALREADY_EXISTS` ile düşer, elle temizlik ister. Sonar düzeltmesinden sonra (kalıp yerine sözcükler, S8786)
   aynı deney: her `CREATE` kabul edilince dört test düştü, ikisi yeni (`CREATE IF NOT EXISTS a`, yorumdaki
   `'IF NOT EXISTS'`).
5. **Satır ortasındaki `;` da bölünürse.** İfade sonu `;` oldu. Bölme testi düştü: `DEFAULT 'a;b'` iki parçaya
   ayrıldı. Kural bu yüzden satır sonundaki `;`.
6. **Satır sonları özete girerse.** CRLF'den LF'ye çevirme kalktı. `theChecksumDoesNotDependOnLineEndings` düştü: iki
   özet farklı. Windows'ta checkout edilen dosya "değişmiş" sayılır, açılış dururdu.
7. **CI uygulanmış göçün değiştiğini görür mü?** Geçici bir klasörde
   `reporting-service/src/main/resources/db/clickhouse/migration/V1__a.sql`, hedef dalın kopyasında da aynısı.
   `migrations-immutable.sh`: aynıyken çıkış 0; dosyaya yorum satırı eklenince "Uygulanmış migration değiştirilmiş",
   çıkış 1; dosya silinince "silinmiş", çıkış 1. Betik `src/main/resources` altındaki her `migration/V*.sql`'e
   baktığı için değişiklik gerekmedi; başlık yorumuna ClickHouse eklendi.
