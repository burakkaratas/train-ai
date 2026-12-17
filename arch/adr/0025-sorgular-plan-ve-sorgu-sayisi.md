---
status: "accepted"
date: 2026-12-16
decision-makers: [proje ekibi]
---

# Sorgular: sorgu sayısı Hibernate istatistikleriyle, plan EXPLAIN (GENERIC_PLAN) ile testte sınanır

## Bağlam ve Problem

step-02.3 (ADR-0024) inventory-service'i PostgreSQL'e bağladı. Görünürlük ve imleçli sayfa sorguları JPQL ile yazıldı. Testler
sorguların doğru satırları döndürdüğünü gösteriyor, ama iki şeyi göstermiyor:

* **Kaç SQL gittiği.** ORM'lerin en bilinen performans hatası N+1'dir: liste tek sorguyla okunur, sonra her satır için bir
  sorgu daha atılır. Sonuç doğrudur, testler geçer; yavaşlık ancak veri büyüyünce görünür. Bugün etkinliğe bağlı veri
  (koltuk, kategori) yok, bu yüzden N+1 yok. İleride gelecek; geldiğinde yakalanmalı.
* **Veritabanının sorguyu nasıl çalıştırdığı.** Sayfa sorgusu indeksten okumalı. Tablo baştan sona taranıyorsa
  (`Seq Scan`) ya da sonuç ayrıca sıralanıyorsa (`Sort`), sorgu 100 satırda da 10 milyon satırda da doğru sonuç verir.
  Ama hızı tablonun boyuyla düşer.

Ayrıca ADR-0024 bir soruyu açık bıraktı. Bellek içi sahte depo UUID'leri Java'nın `compareTo`'suyla sıralıyor,
PostgreSQL bayt bayt. İkisi farklı sıralarsa birim testi ile gerçek uygulama farklı sayfalar döner.

Araçlar dört servisin hepsinde çalışmalı: booking, payment ve notification da tablo ve sorgu ekleyecek.

## Karar Etkenleri

* Testte otomatik çalışmalı, CI'da kırılmalı. Elle bakılan bir log zamanla unutulur.
* Sınanan SQL, Hibernate'in gerçekten gönderdiği olmalı; elle yazılmış bir kopya gerçek sorgudan uzaklaşır.
* Yeni bağımlılık ve Hibernate'in her yükseltmesinde değişen bir artifact istenmiyor (ADR-0002, sürümler BOM'dan).
* Ortak parça platform-starter'da durmalı, servis tek satırla kullanmalı.
* Planın doğrusu veri miktarına bağlı: test bunu hesaba katmalı.

## Değerlendirilen Seçenekler

SQL sayacı:

* **Hibernate Statistics** (Hibernate'in kendi sayacı, `hibernate.generate_statistics`)
* **datasource-proxy** (JDBC `DataSource`'u saran vekil, 1.11.2, MIT)
* **Hypersistence Utils** `SQLStatementCountValidator` (3.16.1, Apache 2.0)
* hibernate-query-asserts ve QuickPerf: elendi. hibernate-query-asserts yalnızca Hibernate 5 ve 6'da sınanmış; QuickPerf'in
  son sürümü 1.1.0 ve Jakarta/Spring Boot 3-4 desteği belirtilmemiş.

Sorgu planı:

* **Otomatik EXPLAIN testi** (Hibernate'in SQL'i yakalanır, `EXPLAIN (GENERIC_PLAN)`, gerçekçi veri)
* **Yalnızca belge** (EXPLAIN çıktıları ADR'ye yazılır)
* **auto_explain** (PostgreSQL yavaş sorguların planını loga yazar)

Başkasının taslakları çoğunluktaysa:

* **Kabul et, belgele**
* **Kısmi indeks** (`(id) WHERE status <> 'DRAFT'`, sorgu `UNION ALL`'a çevrilir)

## Karar

* **SQL sayacı: Hibernate Statistics.** Yeni bağımlılık yok, step-02.3'te zaten kullanıldı. Testte hangi SQL'lerin gittiğini
  görmek için Hibernate'in `StatementInspector`'ı SQL'i kaydeder; ikisi de Hibernate'in içinden gelir.
* **Plan: otomatik EXPLAIN testi.** Hibernate'in gönderdiği SQL'in planı `EXPLAIN (GENERIC_PLAN)` ile alınır. Tablo
  100 bin satırla doldurulur ve istatistikleri güncellenir (`ANALYZE`). Planda indeks yoksa, `Seq Scan` ya da `Sort`
  varsa build kırılır.
* **Taslak riski: kabul edildi, belgelendi.** Ölçüm aşağıda; gerçekte görülürse indeks eklenir.
* **Platform varsayılanı:** koleksiyon fetch join'i ile sayfalama bellekte yapılmaz, hata verir
  (`hibernate.query.fail_on_pagination_over_collection_fetch=true`).

### Ayrıntılar

**SQL sayacı (`SqlStatements`).**

```java
SqlStatements sql = SqlStatements.recording(entityManagerFactory);
repository.findAfter(null, 20, viewer);
assertThat(sql.count()).as("%s", sql.statements()).isEqualTo(1);
```

* Sayı `Statistics.getPrepareStatementCount()`'tur.
* `statements()` kaydedilen SQL'lerin listesidir; test kırılınca mesajda hangi SQL'lerin gittiği görünür.
* İstatistikler ve kayıt yalnızca testlerde açıktır. testFixtures'ın context customizer'ı onları veritabanı olan her
  servisin her Spring testine ekler. Hibernate'in oturum başına log özeti kapatılır (`hibernate.session.events.log=false`).
* Kayıt statiktir, JVM'de tektir. Entegrasyon testleri sırayla çalışır; HTTP isteğinin sunucu thread'inde çalışan SQL'i
  de sayılır.
* Sınır: yalnızca Hibernate'ten geçen SQL sayılır. `JdbcClient` ile yazılan ve Flyway'in çalıştırdığı SQL sayılmaz.

**Plan (`QueryPlan`).**

* `EXPLAIN (GENERIC_PLAN)` (PostgreSQL 16+) parametre değerlerini bilmeden plan çıkarır. Bu, hazırlanmış bir
  sorgunun birkaç çalıştırmadan sonra kullanabileceği plandır: PostgreSQL ilk beş çalıştırmayı değere özel planla yapar,
  sonra genel plana geçebilir. En kötü durumu gösterir.
* `GENERIC_PLAN` yalnızca `$1` biçimini tanır; Hibernate'in SQL'indeki `?`'ler çevrilir. Tek tırnak içindekilere
  dokunulmaz.
* Tuzak: PostgreSQL JDBC sürücüsü düz bir `Statement`'ı bile "extended" protokolle gönderir. O zaman sunucu `$1`'i
  değeri verilmemiş bir parametre sayar: "bind message supplies 0 parameters, but prepared statement requires 3".
  `QueryPlan` bu yüzden kendi bağlantısını `preferQueryMode=simple` ile açar.
* İstatistikleri şemanın sahibi günceller (`ReservationPostgres.analyze`); uygulamanın rolünün `ANALYZE` yetkisi yok
  (ADR-0023). Sahip ayrı bir bağlantıdır, yalnızca commit edilmiş satırları görür. Plan testi bu yüzden işlem açmaz ve
  bitince tabloyu boşaltır.

**Ölçüm** (PostgreSQL 18.7, 100 bin satır, `ANALYZE` sonrası; ilk sayfa ve imleçli sayfa):

```text
Limit
  ->  Index Scan using event_pkey on event e
        Filter: (((status)::text <> 'DRAFT'::text) OR (provider_id = $1) OR $2)

Limit
  ->  Index Scan using event_pkey on event e
        Index Cond: (id > $1)
        Filter: (((status)::text <> 'DRAFT'::text) OR (provider_id = $2) OR $3)
```

* PostgreSQL birincil anahtarı sırayla okur, görünmeyen satırları süzer ve `LIMIT`'e ulaşınca durur. Ayrı bir sıralama
  yok. İmleç (`id > $1`) indeksin içinde aranır: önceki sayfalar okunup atılmaz.
* Aynı sorgu, istatistikleri alınmış 5 satırlık bir tabloda `Seq Scan` ve `Sort` seçer. Küçük tabloda bu doğru seçimdir;
  plan testinin gerçekçi veriyle yapılmasının sebebi budur.
* En kötü durum: etkinliklerin %99,9'u başkasının taslağıysa, 20 satır bulmak için 19 980 satır süzülür ("Rows Removed by
  Filter: 19980"). Kabul edildi: taslaklar yayımlanmış etkinliklerin küçük bir kısmıdır. Gerçekte görülürse çözüm kısmi
  indekstir.

**UUID sırası (`UuidOrderIT`).**

* Java'nın `UUID.compareTo`'su iki 64 bitlik yarıyı işaretli (signed) `long` olarak karşılaştırır. PostgreSQL ise 16
  baytı işaretsiz, soldan sağa karşılaştırır. İşaret biti 1 olan bir yarı Java'da "küçük", PostgreSQL'de "büyük" sayılır.
* UUID v7'de iki yarının işaret biti de sabittir. Üst yarınınki zamanın en üst bitidir ve 6429 yılına kadar 0 kalır. Alt
  yarınınki variant bitidir, hep 1. Bu yüzden iki sıra birebir aynıdır, aynı milisaniyede üretilen kimliklerde bile.
  ADR-0024'teki "aynı milisaniyede farklı olabilir" uyarısı yanlıştı; ölçüm bunu gösterdi.
* Rastgele UUID v4'te (Keycloak'taki kullanıcı kimlikleri) işaret biti rastgeledir ve sıralar ayrılır. Sahte depo
  kullanıcı kimliğine göre sıralamamalı.
* Test tablo gerektirmez: kimlikler dizi parametresi olarak gider (`unnest(?) order by id`), PostgreSQL sıralayıp geri
  verir.

### Ne nerede?

| Yer | Ne |
|---|---|
| platform-starter `PersistenceDefaultsEnvironmentPostProcessor` | `fail_on_pagination_over_collection_fetch=true` |
| platform-starter testFixtures `SqlStatements`, `RecordingStatementInspector` | SQL sayısı ve kaydı |
| platform-starter testFixtures `QueryPlan`, `ReservationPostgres.analyze` | Genel plan; istatistik güncelleme |
| platform-starter testFixtures context customizer | Testlerde istatistik ve kayıt açık |
| platform-starter testFixtures `AbstractSqlInspectionIT` | Araçların ve varsayılanın her serviste çalıştığı |
| 4 servis `SqlInspectionIT` | Tek satırlık alt sınıf |
| inventory-service `EventQueryPlanIT` | Liste sorgularının planı |
| inventory-service `EventQueryCountIT` | HTTP isteği başına SQL sayısı |
| inventory-service `JpaEventRepositoryIT` | Ekleme ve güncelleme tek SQL |
| inventory-service `UuidOrderIT` | Java ve PostgreSQL'in UUID sırası |

### Sonuçlar

* İyi: N+1 ve indeks kullanmayan sorgu CI'da kırılır. Mesaj hangi SQL'lerin gittiğini ve planın kendisini gösterir.
* İyi: sınanan SQL Hibernate'in ürettiğidir. JPQL değişirse test de değişen SQL'i sınar.
* İyi: yeni bağımlılık yok; araçlar dört serviste aynı.
* Kötü: plan testi 100 bin satır yazar, inventory-service'in IT süresini birkaç saniye uzatır.
* Kötü: genel plan PostgreSQL'in istatistiklerine bağlıdır. Sürüm yükseltmesinde planlayıcı başka bir plan seçebilir;
  test kırılırsa sebep sorgu değil planlayıcı olabilir. O durumda plan yeniden okunur.
* Kötü: sayaç yalnızca Hibernate'i görür. `JdbcClient` ile yazılan bir sorgu sayılmaz.
* Kötü: `?` ile başlayan PostgreSQL operatörleri (jsonb `?|`) `QueryPlan`'de parametre sanılır.

### Doğrulama

* `SqlInspectionIT` dört serviste (4 test): istatistikler açık, sayı ile kayıt aynı, `?`'li sorgunun genel planı
  alınıyor (tırnaktaki `?` dokunulmadan), bellekte sayfalama ayarı açık.
* `QueryPlanTest`: `?` → `$n` çevirisi, tırnaklar.
* `PersistenceDefaultsEnvironmentPostProcessorTest.paginationIsNeverAppliedInMemory`.
* inventory-service:
  * `EventQueryPlanIT` (2 test): ilk sayfa ve imleçli sayfa `event_pkey`'den okunur; `Seq Scan` ve `Sort` yok.
  * `EventQueryCountIT` (2 test): liste `limit=1` ve `limit=5` için tek SQL. Oluşturma tek `insert`, yayınlama bir
    `select` ve bir `update`, okuma tek SQL.
  * `JpaEventRepositoryIT`: güncelleme yeniden okumadan tek `update`.
  * `UuidOrderIT` (2 test): 3000 UUID v7'yi (2000'i aynı milisaniyede) Java ile PostgreSQL aynı sıralar. 1000 UUID
    v4'ü farklı sıralar; PostgreSQL'in sırası işaretsiz karşılaştırmayla aynıdır.
* Bozarak denendi (kopya çalışma alanında, sonra geri alındı):
  * Liste sorgusu `order by e.name` yapıldı → `EventQueryPlanIT` kırıldı; plan:
    `Gather Merge → Sort (Sort Key: name) → Parallel Seq Scan on event`.
  * Liste önce kimlikleri, sonra her etkinliği `findById` ile okudu (N+1) → `EventQueryCountIT`: "limit=1:
    expected: 1L but was: 3L", mesajda üç SQL. Controller sonraki sayfa var mı diye bir fazla satır ister.
  * UUID v7'nin variant biti kaldırıldı → `UuidOrderIT.javaAndPostgresOrderUuidV7Alike` kırıldı.
  * Platformdan `fail_on_pagination_over_collection_fetch` silindi → `SqlInspectionIT.paginationIsNeverAppliedInMemory`
    kırıldı.
* Dört servis, platform-starter ve gateway ayrı ayrı `./gradlew build` ile geçti.

## Seçeneklerin Artı ve Eksileri

### Hibernate Statistics (seçilen)

* İyi: Hibernate'in içinde, ek bağımlılık yok; Hibernate 7'nin belgelenmiş API'si.
* İyi: SQL'in yanında entity yükleme, ekleme, sorgu sayıları da var.
* Kötü: yalnızca Hibernate'ten geçen SQL'i sayar.
* Kötü: sayaç SessionFactory başına ve globaldir; paralel testlerde karışır.

### datasource-proxy

* İyi: JDBC seviyesinde, her SQL'i görür (`JdbcClient`, Flyway dahil).
* Kötü: `DataSource` sarmalanmalı (bean post-processor); hazır bir assertion API'si yok. `datasource-assert` modülü
  9 yıldır güncellenmemiş.
* Kötü: yeni bağımlılık.

### Hypersistence Utils

* İyi: hazır `SQLStatementCountValidator.assertSelectCount(...)` API'si.
* Kötü: Hibernate'in minör sürümüne bağlı artifact (`hypersistence-utils-hibernate-73`, 7.3-7.4 için). Hibernate'in her
  minör yükseltmesinde artifact da değişir; Hibernate 7.0 artifact'ı yalnızca ticari destekli.

### Otomatik EXPLAIN testi (seçilen)

* İyi: CI'da kırılır; sınanan SQL gerçek SQL'dir.
* Kötü: veri hazırlığı gerekir; plan istatistiklere ve PostgreSQL sürümüne bağlıdır.

### Yalnızca belge

* İyi: hiçbir maliyet yok.
* Kötü: sorgu ya da indeks değişince kimse fark etmez.

### auto_explain

* İyi: gerçek çalışma sırasındaki planları loglar, gerçek değerlerle.
* Kötü: elle izlenir; CI'da bir şey yakalamaz. İleride gözlemlenebilirlik adımında (step-09) yerel ortam için
  düşünülebilir.

### Kabul et, belgele (seçilen)

* İyi: sorgu ve şema basit kalır; yazma maliyeti artmaz.
* Kötü: taslakların çoğunlukta olduğu olağandışı bir veride sayfa yavaşlar.

### Kısmi indeks

* İyi: en kötü durumda da yalnızca görünen satırlar okunur.
* Kötü: koşuldaki `OR` yüzünden sorgu `UNION ALL`'a bölünmeli: yayımlanmışlar kısmi indeksten, kendi taslakları
  `provider_id` indeksinden, ikisi de kimlik sırasıyla. Her yazma bir indeks daha günceller. Ölçülmemiş bir sorun için
  karmaşıklık.

## Ek Bilgiler

* **İlgili kararlar:** ADR-0011 (imleçli sayfalama), ADR-0014 (görünürlük), ADR-0022 (test PostgreSQL'i), ADR-0023
  (roller: `ANALYZE` yetkisi sahipte), ADR-0024 (JPA; UUID sırası uyarısı burada düzeltildi). Sonraki: step-02.5
  (`error_message` tablosu), step-03 (`@Version`).
* **Kaynaklar:**
  * [PostgreSQL 18: EXPLAIN (GENERIC_PLAN)](https://www.postgresql.org/docs/18/sql-explain.html) ·
    [PostgreSQL 16'da eklendi](https://www.postgresql.org/docs/16/sql-explain.html)
  * [PostgreSQL 18: PREPARE (custom ve generic plan, plan_cache_mode)](https://www.postgresql.org/docs/18/sql-prepare.html)
  * [PostgreSQL 18: auto_explain](https://www.postgresql.org/docs/18/auto-explain.html)
  * [PostgreSQL 18: UUID fonksiyonları (uuidv7)](https://www.postgresql.org/docs/18/functions-uuid.html)
  * [PostgreSQL JDBC: bağlantı parametreleri (preferQueryMode)](https://jdbc.postgresql.org/documentation/use/)
  * [Hibernate ORM 7: Statistics](https://docs.hibernate.org/orm/7.0/javadocs/org/hibernate/stat/Statistics.html)
  * [Hibernate ORM 7: QuerySettings (FAIL_ON_PAGINATION_OVER_COLLECTION_FETCH)](https://docs.hibernate.org/orm/7.0/javadocs/org/hibernate/cfg/QuerySettings.html)
  * [Hibernate ORM 7: StatementInspector](https://docs.hibernate.org/orm/7.0/javadocs/org/hibernate/resource/jdbc/spi/StatementInspector.html)
  * [RFC 9562: UUID sürüm 7, sıralama](https://www.rfc-editor.org/rfc/rfc9562.html)
  * [Java 25: UUID.compareTo](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/UUID.html)
  * [datasource-proxy (1.11.2)](https://github.com/jdbc-observations/datasource-proxy) ·
    [kullanım kılavuzu](https://jdbc-observations.github.io/datasource-proxy/docs/current/user-guide/)
  * [Hypersistence Utils (SQLStatementCountValidator, Hibernate 7 artifact'ları)](https://github.com/vladmihalcea/hypersistence-utils)
  * [Vlad Mihalcea: How to detect the Hibernate N+1 query problem during testing](https://vladmihalcea.com/how-to-detect-the-n-plus-one-query-problem-during-testing/)
  * [hibernate-query-asserts](https://github.com/Lemick/hibernate-query-asserts)
  * [QuickPerf sürümleri](https://github.com/quick-perf/quickperf/releases)
