---
status: "accepted"
date: 2026-12-16
decision-makers: [proje ekibi]
---

# Kalıcılık: JPA (Hibernate 7) ve Spring Data JPA; domain'den ayrı entity, işlem sınırı use case

## Bağlam ve Problem

step-02.2 (ADR-0023) `event` tablosunu açtı, ama inventory-service etkinlikleri hâlâ bellekte tutuyordu
(`InMemoryEventRepository`). Servis yeniden başlayınca her şey kayboluyordu. Çıkış portu `EventRepository` hazır;
gerçekleştirimi PostgreSQL'e yazmalı.

Soru, hangi teknolojiyle olduğu. Seçim dört servisin hepsini bağlar: booking, payment ve notification da kendi
tablolarını aynı yoldan yazacak. Seçimi de build-logic (`reservation.persistence`), platform-starter (varsayılan ayarlar)
ve architecture-rules (sınır kuralı) taşımalı.

Bir kısıt da domain'den geliyor: `Event` değişmez bir Java record'u, her komut yeni bir `Event` döndürüyor
(ADR-0010). Domain hiçbir çerçeveyi bilmiyor; ArchUnit bunu denetliyor.

## Karar Etkenleri

* Domain değişmez ve çerçevesiz kalmalı: kalıcılık ayrıntısı adapter'da kalmalı.
* Sonraki adımların öğretim hedefleri: step-02.4'te sorgular ve N+1, step-03'te iyimser kilitleme (`@Version`),
  step-08'de transactional outbox.
* Spring Boot'un kendi desteği ve test dilimi; sürüm BOM'dan (ADR-0002).
* Açık kaynak lisans.
* Build'e ek adım (kod üretimi) gerekmemesi.
* Şemayı yalnızca Flyway değiştirmeli (ADR-0023); kalıcılık aracı şemayı yalnızca okumalı.

## Değerlendirilen Seçenekler

Teknoloji:

* **JPA / Hibernate 7 + Spring Data JPA**
* **Spring Data JDBC**
* **jOOQ** (Open Source Edition)
* **Düz `JdbcClient`** (Spring Framework 6.1+)

Domain ile tablo:

* **Ayrı kalıcılık modeli** (adapter'da entity + çeviri)
* **Domain'i doğrudan eşle** (domain sınıfında JPA anotasyonları)

Bellek içi depo:

* **Teste taşı** (fake olarak)
* **Tamamen sil** (birim testlerinde Mockito)
* **Profil ile ikisi birden**

## Karar

**JPA (Hibernate 7.4) ve Spring Data JPA. Entity domain'den ayrı bir sınıftır ve adapter'da durur; domain'deki
`Event` record'u değişmez. İşlem sınırı use case'tir (`@Transactional` uygulama servisinde). Bellek içi depo test
koduna taşındı, `EventServiceTest`'in fake'i olarak kaldı. Ayarlar platform-starter'dan, bağımlılıklar
build-logic'ten, sınır kuralı architecture-rules'tan gelir: dört servis de aynı biçimde.**

Sürümler Spring Boot 4.2'nin BOM'undan gelir: Hibernate ORM 7.4.15.Final, Jakarta Persistence 3.2.

### Ayrıntılar

* **Bağımlılıklar** (build-logic `reservation.persistence`, dört servis):
  * `spring-boot-starter-data-jpa` (JDBC starter'ını da getirir); `spring-boot-starter-jdbc` artık doğrudan değil.
  * integrationTest: `spring-boot-starter-data-jpa-test` (`@DataJpaTest`, `TestEntityManager`).
* **Platform varsayılanları** (`PersistenceDefaultsEnvironmentPostProcessor`, şeması olan her servis):
  * `spring.jpa.hibernate.ddl-auto=validate`: Hibernate şemayı değiştirmez. Açılırken entity'lerin tabloya uyduğunu
    denetler, uymazsa uygulama açılmaz. `update` ya da `create`, Flyway'in bilmediği bir şema değişikliği olurdu;
    uygulama rolünün buna yetkisi de yok (ADR-0023).
  * `spring.jpa.open-in-view=false`: Boot'un varsayılanı açıktır (`OpenEntityManagerInViewInterceptor`). Açıkken
    bağlantı ve persistence context, HTTP yanıtı yazılana kadar tutulur. Controller'daki bir getter sessizce sorgu
    atar. Kapalıyken veri işlem içinde, use case'te okunur.
* **Test altyapısı** (platform-starter testFixtures): `ReservationPostgresContextCustomizerFactory`
  `spring.test.database.replace=none` ekler. `@DataJpaTest` DataSource'u gömülü bir veritabanıyla değiştirmez; dilim
  testleri de aynı PostgreSQL container'ına, aynı rollerle ve aynı göçlerle bağlanır.
* **Sınır kuralı** (architecture-rules): `PERSISTENCE_STAYS_IN_ITS_ADAPTER`. `jakarta.persistence`, `org.hibernate`
  ve `org.springframework.data`, `..adapter.out.persistence..` dışında kullanılamaz. `DOMAIN_IS_FRAMEWORK_FREE`
  listesine `org.hibernate..` eklendi. `@Transactional` (`org.springframework.transaction`) kurala girmez: işlem
  sınırı use case'tir.
* **inventory-service adapter'ı** (`adapter/out/persistence`):
  * `EventEntity`: `@Entity`, alan erişimi, `protected` argümansız kurucu. Sütun adları Boot'un adlandırma
    kuralından gelir (`providerId` → `provider_id`). Ek ayarlar:
    * `providerId` `updatable = false`;
    * `status` `@Enumerated(STRING)`: varsayılan `ORDINAL`, sıra numarası yazar ve enum'a ekleme veriyi bozar.
  * `Persistable<UUID>`: kimliği uygulama atar (UUID v7). Spring Data, kimliği dolu bir entity'yi var olan sayar ve
    `save` ile `merge` çağırır: önce `SELECT`, sonra `INSERT`. Geçici (`@Transient`) bir `isNew` alanı bunu söyler.
    Yeni nesnede `true`, `@PostPersist`/`@PostLoad` ile `false` olur. Sonuçta `persist` çağrılır ve tek bir `INSERT`
    gider.
  * `EventJpaRepository`: Spring Data arayüzü. İki JPQL sorgusu (`findVisible`, `findVisibleAfter`) görünürlük
    koşulunu taşır: `status <> DRAFT or providerId = :viewer or :admin = true`. Sıra `order by e.id`, sınır
    Spring Data `Limit` (SQL'de `LIMIT ?`).
  * `JpaEventRepository`: portu gerçekleştirir, domain ↔ entity çevirir. `update` `Propagation.MANDATORY`: işlem
    yoksa hata verir. `save` çağrılmaz: `getReferenceById` aynı işlemde okunmuş entity'yi persistence context'ten
    verir, alanlar değişir, Hibernate işlem biterken `UPDATE` yazar (dirty checking). İşlem dışında bu değişiklik
    sessizce kaybolurdu.
* **Port değişti:** `save(Event)` yerine `add(Event)` ve `update(Event)`. Tek bir `save`, atanmış kimlikli bir
  nesnenin yeni mi var olan mı olduğunu bilemez; JPA'da öğrenmenin bedeli bir `SELECT`. Uygulama farkı zaten bilir.
* **İşlem sınırı:** `EventService` sınıf düzeyinde `@Transactional`, sorgu metotları `@Transactional(readOnly =
  true)`. Komutlar "oku, domain kuralını uygula, yaz"dır ve tek işlemdedir. Komut içindeki `get` çağrısı aynı
  nesneden yapılır, Spring'in proxy'sinden geçmez; `readOnly` orada uygulanmaz ve komutun yazan işlemi sürer.
* **booking, payment, notification:** JPA kurulu, entity yok. Hibernate açılır, denetleyecek bir şey bulmaz. İlk
  entity'leri kendi adımlarında aynı kurallarla gelir.

### Ne nerede?

| Dosya | Ne yapar |
|---|---|
| `build-logic/.../reservation.persistence.gradle.kts` | data-jpa starter'ı, IT'de data-jpa-test |
| `platform-starter/.../persistence/PersistenceDefaultsEnvironmentPostProcessor` | `ddl-auto=validate`, `open-in-view=false` |
| `platform-starter/src/testFixtures/.../ReservationPostgresContextCustomizerFactory` | `@DataJpaTest` gerçek PostgreSQL'de |
| `architecture-rules/.../ReservationArchitectureRules` | `PERSISTENCE_STAYS_IN_ITS_ADAPTER` |
| `inventory-service/.../application/port/out/EventRepository` | `add`, `update`, `findById`, `findAfter` |
| `inventory-service/.../application/service/EventService` | İşlem sınırı |
| `inventory-service/.../adapter/out/persistence/*` | Entity, Spring Data deposu, port gerçekleştirimi |
| `inventory-service/src/test/.../application/service/InMemoryEventRepository` | Birim testlerinin fake'i |
| `inventory-service/src/integrationTest/.../adapter/out/persistence/JpaEventRepositoryIT` | Adapter, `@DataJpaTest` ile |

### Sonuçlar

* İyi: etkinlikler artık kalıcı. Domain ve uygulama kodu, port dışında değişmedi; hexagonal yapının vaadi tuttu.
* İyi: entity ile tablo arasındaki uyuşmazlık uygulama açılırken yakalanır (`validate`), ilk sorguda değil.
* İyi: JPA'nın sızması (controller'da entity, use case'te getter ile sorgu) build'i kırar.
* İyi: step-02.4 (N+1, sorgu sayısı), step-03 (`@Version`) ve step-08 (outbox, aynı işlemde iki yazma) JPA'nın kendi
  araçlarıyla anlatılabilir.
* Kötü: iki model (record ve entity) ve aralarında elle yazılmış bir çeviri. Her yeni alan iki yerde eklenir.
* Kötü: JPA'nın gizli davranışları var: dirty checking, flush zamanı, persistence context, tembel yükleme. Bu yüzden
  `MANDATORY`, `Persistable` ve `open-in-view=false` gibi koruyucular gerekti; her biri bir testle duruyor.
* Kötü: Hibernate her servisin açılışını uzatır, entity'si olmayan üç serviste de.
* Kötü: `InMemoryEventRepository` (fake) UUID'leri JDK'nın `compareTo`'suyla, PostgreSQL ise bayt bayt sıralar. Aynı
  milisaniyedeki kimliklerin sırası farklı olabilir. Doğru sıra veritabanınınkidir; step-02.4 onu sınar.
  **Düzeltme (ADR-0025):** ölçüm bu uyarının yanlış olduğunu gösterdi. UUID v7'de iki yarının işaret biti sabit
  olduğundan iki sıra aynı milisaniyede bile birebir aynıdır; fark yalnızca rastgele UUID v4'te çıkar.

### Doğrulama

* `JpaEventRepositoryIT` (5 test, `@DataJpaTest`, gerçek PostgreSQL):
  * Yazılan etkinlik geri okunur.
  * Ekleme tek bir SQL'dir: Hibernate istatistiği, `prepareStatementCount = 1`.
  * Okunan entity değişince `save` olmadan güncellenir.
  * İşlem dışında `update` `IllegalTransactionStateException` verir.
  * Görünürlük doğru: ORHAN kendi taslağını görür, ZEYNEP'inkini görmez; yönetici hepsini görür. Sıra kimliğe
    göredir, imleç ve `limit` doğru çalışır.
* `EventApiIT`, `OwnershipIT`, `ErrorModelIT`: uçtan uca, artık PostgreSQL'e yazarak. Yaşam döngüsü, sahiplik ve hata
  modeli aynı sonucu verir.
* `PersistenceDefaultsEnvironmentPostProcessorTest.hibernateOnlyValidatesTheSchema`.
* Bozarak denendi (kopya çalışma alanında, sonra geri alındı):
  * `EventService`'e Spring Data'nın `Limit`'i eklendi → `PERSISTENCE_STAYS_IN_ITS_ADAPTER` kırıldı.
  * Entity'de `venue` alanı `place` yapıldı → "Schema validation: missing column [place] in table [event]",
    uygulama açılmadı.
  * Yeni entity'de `isNew = false` yapıldı → ekleme testi "expected: 1L but was: 2L" (önce `SELECT`).
* Dört servis ve platform-starter, gateway ve architecture-rules ayrı ayrı `./gradlew build` ile geçti.

## Seçeneklerin Artı ve Eksileri

### JPA / Hibernate 7 + Spring Data JPA (seçilen)

* İyi: Java'da en yaygın kalıcılık yolu; Spring Boot'un en olgun desteği, `@DataJpaTest` dilimi.
* İyi: iyimser kilitleme (`@Version`), birinci düzey önbellek, toplu yazma (batching) hazır.
* İyi: projenin başından beri planlanan teknoloji (Hibernate 7); sonraki adımların konuları onun üzerine kurulu.
* Kötü: record entity olamaz. JPA, `final` olmayan bir sınıf, argümansız kurucu ve `final` olmayan alanlar ister;
  dirty checking değişken nesne ister. Ayrı entity zorunlu.
* Kötü: gizli davranışlar (yukarıda) öğrenilmeden yanlış kullanılır.

### Spring Data JDBC

* İyi: ORM değil. Tembel yükleme, önbellek, dirty tracking ve oturum yok: "kaydedersen kaydedilir, kaydetmezsen
  kaydedilmez". Değişmez nesneleri kurucuyla okur.
* İyi: aggregate odaklı tasarım, DDD ile uyumlu.
* Kötü: atanmış UUID için yine `Persistable` ya da `@Version` gerekir. `EventId` ve `ProviderId` için converter
  yazılır.
* Kötü: N+1 ve `@Version` derslerinin JPA'daki karşılığı yok; Java ekosisteminde daha az yaygın.

### jOOQ (Open Source Edition)

* İyi: tip güvenli SQL; PostgreSQL'e özgü her şey yazılabilir. Şemadan kod üretir; `DDLDatabase` Flyway
  göçlerinden, canlı veritabanı olmadan da üretebilir.
* Kötü: build'e kod üretimi adımı girer (dört serviste). `DDLDatabase`, SQL'i H2 içinde çalıştırır; PostgreSQL'e özgü
  söz dizimi takılabilir.
* Kötü: açık kaynak sürüm yalnızca veritabanlarının en yeni sürümlerini destekler; eski sürümler ticari sürümde.
* Kötü: eşlemenin tamamı elle; iyimser kilitleme ve işlem yönetimi kendimizin.

### Düz `JdbcClient`

* İyi: yeni bağımlılık yok, en şeffafı; her SQL göz önünde.
* Kötü: her sorgu, her eşleme ve her `UPDATE` elle yazılır; tip güvenliği yok. Dört servis büyüdükçe tekrar birikir.

### Ayrı kalıcılık modeli (seçilen)

* İyi: domain değişmez, çerçevesiz ve hızlı test edilir; ArchUnit sınırı korur.
* Kötü: iki model ve çeviri kodu.

### Domain'i doğrudan eşle

* İyi: tek model, daha az kod.
* Kötü: domain JPA'ya bağımlı olur, `DOMAIN_IS_FRAMEWORK_FREE` gevşer. Record bırakılmak zorunda kalınır; değişmezlik
  ve kurucudaki kurallar gider.

### Teste taşı (seçilen)

* İyi: use case testleri veritabanısız, milisaniyede çalışır; çağrıyı değil sonucu sınar (`arch/testing.md` madde 8).
* Kötü: fake ile gerçek depo ayrı davranabilir (UUID sırası). Davranışın doğrusunu IT'ler sınar.

### Tamamen sil

* İyi: tek gerçekleştirim.
* Kötü: birim testleri Mockito'ya geçer ve çağrıları sınar; testler gerçekleştirime bağlanır.

### Profil ile ikisi birden

* İyi: veritabanısız çalıştırma.
* Kötü: iki üretim gerçekleştirimi aynı davranışta tutulmalı (ortak sözleşme testi); compose zaten tek komut.

## Ek Bilgiler

* **İlgili kararlar:** ADR-0002 (sürümler BOM'dan), ADR-0010 (hexagonal, ArchUnit), ADR-0011 (imleçli sayfalama),
  ADR-0014 (sahiplik ve görünürlük), ADR-0022 (tek veritabanı, servis başına şema), ADR-0023 (Flyway, iki rol).
  Sonraki: step-02.4 (sorgular: SQL'in planı, sorgu sayısı, N+1, UUID sırası), step-03 (`@Version`).
* **Kaynaklar:**
  * [Spring Boot: Dependency Versions (Hibernate 7.4.15.Final, jOOQ 3.21.9)](https://docs.spring.io/spring-boot/appendix/dependency-versions/coordinates.html)
  * [Hibernate ORM 7: A Short Guide to Hibernate 7 (persistence context)](https://docs.hibernate.org/orm/7.0/introduction/html_single/)
  * [Spring Data JPA: Persisting Entities (yeni mi, var olan mı; Persistable)](https://docs.spring.io/spring-data/jpa/reference/jpa/entity-persistence.html)
  * [Spring Boot: SQL Databases (open-in-view, gömülü veritabanında şema)](https://docs.spring.io/spring-boot/reference/data/sql.html)
  * [Spring Boot: Auto-configured Data JPA Tests](https://docs.spring.io/spring-boot/reference/testing/spring-boot-applications.html)
  * [Spring Framework: Using @Transactional (proxy, self-invocation)](https://docs.spring.io/spring-framework/reference/data-access/transaction/declarative/annotations.html)
  * [Spring Framework: Propagation.MANDATORY](https://docs.spring.io/spring-framework/docs/7.1.x/javadoc-api/org/springframework/transaction/annotation/Propagation.html)
  * [Vlad Mihalcea: The Open Session In View Anti-Pattern](https://vladmihalcea.com/the-open-session-in-view-anti-pattern/)
  * [Vlad Mihalcea: Java Records with JPA and Hibernate](https://vladmihalcea.com/java-records-jpa-hibernate/)
  * [Spring Data JDBC: Why Spring Data JDBC?](https://docs.spring.io/spring-data/relational/reference/jdbc/why.html)
  * [jOOQ: sürümler ve lisans (Open Source Edition: Apache 2.0, en yeni veritabanı sürümleri)](https://www.jooq.org/download/)
  * [jOOQ: DDLDatabase (Flyway betiklerinden kod üretimi)](https://www.jooq.org/doc/latest/manual/code-generation/codegen-ddl/)
  * [Spring Framework: JdbcClient](https://docs.spring.io/spring-framework/reference/data-access/jdbc/core.html)
