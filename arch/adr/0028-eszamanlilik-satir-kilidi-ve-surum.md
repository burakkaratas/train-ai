---
status: "accepted"
date: 2026-12-16
decision-makers: [proje ekibi]
---

# Eşzamanlılık: değişiklik satırı kilitleyerek (`SELECT ... FOR UPDATE`), sürüm `@Version` ile; isteğe bağlı `ETag`/`If-Match`, yeniden deneme yok; mutasyon testi PIT ile CI'da

## Bağlam ve Problem

inventory-service'te bir etkinliği değiştiren her komut (yayınla, ertele, iptal et) aynı yolu izliyor: satırı oku, domain
kuralını uygula, yeni hâli yaz (ADR-0024). Aynı etkinliğe aynı anda iki komut gelirse ikisi de aynı eski hâli okur,
ikisi de yazar; sonra yazan öncekini siler. Buna **kayıp güncelleme** (lost update) denir:

```text
A: oku (DRAFT, 20:00)                 B: oku (DRAFT, 20:00)
A: ertele → 21:00, yaz
                                      B: iptal et → CANCELLED, 20:00 yaz   ← A'nın ertelemesi kayboldu
```

Sorun yalnızca veritabanında değil. Kullanıcı etkinliği ekranda açar, birkaç dakika sonra "iptal et"e basar. Bu arada
başka biri tarihi değiştirmişse kullanıcı, görmediği bir etkinliği iptal etmiş olur. Bu da kayıp güncellemedir, ama
iki HTTP isteği arasında.

Dört soru var:

1. **Veritabanında aynı anda iki değişiklik nasıl sıraya girer?**
2. **İstemci, okuduğu hâlin hâlâ güncel olduğunu nasıl söyler?**
3. **Çakışmada sunucu kendisi yeniden denesin mi?**
4. **Testlerin gerçekten hata yakaladığı nasıl ölçülür?** Kapsam (ADR-0019) yalnızca satırın çalıştığını gösterir.

## Karar Etkenleri

* Aynı etkinliğe aynı anda gelen iki geçerli komutun ikisi de uygulanmalı, biri sessizce kaybolmamalı.
* Bekleme sınırlı olmalı: kilitli satır bir isteği sonsuza dek bekletmemeli.
* İstemcinin "okuduğum hâl" demesi HTTP'nin standart yoluyla olmalı; bilmeyen istemci bozulmamalı.
* Dört serviste aynı; servis kod yazmamalı (platform-starter, build-logic). Gateway'de veritabanı yok; ETag ve hata
  yanıtı yine platformdan.
* Mutasyon testi build'i saatlerce uzatmamalı.

## Değerlendirilen Seçenekler

Veritabanında sıraya sokma:

* **Satır kilidi** (`SELECT ... FOR UPDATE`, JPA `PESSIMISTIC_WRITE`)
* **Yalnızca iyimser kilit** (`@Version`; çakışan yazma reddedilir)
* **Koşullu tek UPDATE** (`update event set status='CANCELLED' where id=? and status='DRAFT'`)
* **SERIALIZABLE yalıtım düzeyi**

İstemcinin okuduğu hâl:

* **`ETag` ve `If-Match`, isteğe bağlı**
* **`If-Match` zorunlu** (yoksa `428 Precondition Required`, RFC 6585)
* **Sürüm gövdede** (`{"version": 3, ...}`)
* **Hiçbiri**

Çakışmada:

* **Yeniden deneme yok, 409**
* **Sunucu yeniden dener** (Spring Retry ya da elle döngü)

Mutasyon testi:

* **PIT, CI'da, eşikli** (`check`'e bağlı)
* **PIT, yalnızca elle** (rapor, eşik yok)
* **PIT, ayrı gece işi**

## Karar

* **Satır kilidi.** Değiştiren komut satırı `SELECT ... FOR NO KEY UPDATE` ile okur; ikinci komut birincinin işlemi
  bitene kadar bekler, sonra güncel hâli okur. İki komut da uygulanır, sırayla.
* **Sürüm `@Version` ile.** Satırda `version` sütunu var. Her değişiklik onu bir artırır, UPDATE `where version=?` ile
  yazar. Satır kilidi çakışmayı önler; sürüm hem ETag'in numarası hem ikinci savunma hattı: kilidi atlayan bir yol
  (yeni bir komut, elle SQL) eski sürümü yazmaya kalkarsa UPDATE reddedilir.
* **`ETag` ve `If-Match`, isteğe bağlı.** Tek etkinlik yanıtı `ETag: "3"` taşır. Komut `If-Match: "3"` ile gelirse
  sürüm 3 değilse `412 Precondition Failed`. `If-Match` yoksa komut her sürüme uygulanır (bugünkü davranış).
* **Yeniden deneme yok.** Kilit 5 saniyede alınamazsa `409 Conflict` (`PLT-BUS-0003`). Satır kilidi çakışmayı zaten
  sıraya soktuğu için 409 ancak çok uzun süren bir işlemin arkasında kalınca gelir.
* **Mutasyon testi: PIT, CI'da, eşikli.** `./gradlew check` PIT'i de koşar; mutasyon skoru eşiğin altındaysa build kırılır.

### Ayrıntılar

**Akış (inventory-service, `EventService.update`).** Sıra önemli:

```text
1. findForUpdate(id)       select ... for no key update      satır kilitlendi; başka komut burada bekler
2. visible(...)            yok ya da görünmüyorsa 404          ADR-0014: başkasının taslağı "yok"tur
3. expected.check(version) If-Match tutmuyorsa 412            görünmeyen etkinliğin sürümü sızmaz
4. change.apply(current)   domain kuralı: 403 / 409
5. update(...)             update ... where id=? and version=?  version + 1; işlem biter, kilit bırakılır
```

* Görünürlük sürümden önce: başkasının taslağına `If-Match: "0"` gönderen 412 değil 404 alır; sürüm 412'nin
  mesajında yer aldığı için aksi hâlde taslağın varlığı ve sürümü sızardı.
* Okuma (`GET`) kilitlemez; kilit yalnızca değiştiren komutta.

**Kilit (Hibernate 7.4, PostgreSQL).**

* `EventJpaRepository.findForUpdate`: `@Lock(LockModeType.PESSIMISTIC_WRITE)`. Hibernate PostgreSQL'de
  `for no key update` yazar: satırı değiştirmeye kilitler ama yabancı anahtar denetimlerini (`FOR KEY SHARE`)
  bekletmez; ileride bileti (booking) etkinliğe bağlayan yabancı anahtar, değişen etkinlik yüzünden beklemez.
* Kilit işlem bitince bırakılır. Bu yüzden `findForUpdate` işlem ister (`Propagation.MANDATORY`); işlemsiz çağrı
  hemen hata verir, kilit sessizce boşa gitmez.
* **Bekleme sınırı 5 saniye.** platform-starter `spring.jpa.properties.jakarta.persistence.lock.timeout=5000`.
  Hibernate bunu her kilitli sorgudan önce `set local lock_timeout = 5000` olarak gönderir; yalnızca o işlem için.
  Süre dolunca PostgreSQL `55P03 lock_not_available` verir, Spring bunu `CannotAcquireLockException`'a çevirir.
  Servis ayarı değiştirebilir.

**Sürüm.**

* `V2__add_event_version.sql`: `version bigint not null default 0 check (version >= 0)`. Var olan satırlar 0 ile başlar.
* Domain'de `Event.version` yalnızca taşınır: domain onu değiştirmez, artıran Hibernate'tir. Değişmeyen etkinlik
  (aynı tarihe ertele) yeni sürüm almaz: Hibernate değişiklik görmezse UPDATE yazmaz.
* `EventRepository.update` yazılan hâli döner (yeni sürümüyle); ETag bu sürümden. Bunun için JPA adaptörü yazmayı
  hemen gönderir (`flush`).
* Eski sürümü yazmaya kalkan UPDATE hiç satır güncellemez; Hibernate `StaleObjectStateException`, Spring
  `ObjectOptimisticLockingFailureException` verir. O da 409 `PLT-BUS-0003` olur.

**HTTP (RFC 9110).**

* ETag sürümün kendisi, güçlü (strong): `"3"`. Yanıt gövdesi de `version` alanını taşır.
* `If-Match` biçimleri: `"3"`, liste (`"2", "3"`), `*` (her sürüm). Zayıf etiket (`W/"3"`) hiçbir zaman tutmaz
  (RFC 9110 güçlü karşılaştırma ister). Bozuk başlık hiçbir sürümle tutmaz, yani 412.
* Ayrıştırma ve karşılaştırma platform-starter'da: `ExpectedVersion`. Controller parametre olarak alır
  (`ExpectedVersion expected`), Spring `If-Match`'ten doldurur. OpenAPI belgesine `If-Match` başlığı ve 412 yanıtı
  kendiliğinden eklenir.

**Hata yanıtları (platform-starter).**

| Durum | Kod | HTTP |
|---|---|---|
| `If-Match` güncel sürümü tutmuyor | `PLT-BUS-0002` | 412 |
| Kilit 5 saniyede alınamadı, ya da eski sürüm yazılmak istendi | `PLT-BUS-0003` | 409 |

* `BusinessException.Reason.PRECONDITION_FAILED` yeni (412). Mesaj iki sürümü de verir:
  "Kaynak siz okuduktan sonra değişti (If-Match: "1", güncel sürüm: "2")."
* `ConcurrencyExceptionHandler`: Spring'in `ConcurrencyFailureException`'ı (kilit ve iyimser kilit hatalarının ortak
  atası) 409'a çevrilir. Spring'in DAO sınıfı yoksa (gateway) bu işleyici yüklenmez.

**Mutasyon testi (PIT 1.31, build-logic `reservation.mutation-testing`).**

* Hedef: domain ve application paketleri (iş kuralları); testler: aynı paketlerdeki birim testleri. Adaptörler ve
  IT'ler dışarıda: her mutasyon için Testcontainers'la uygulama açmak build'i saatlere çıkarır.
* platform-starter'da domain yok: hedef `ExpectedVersion` ve hata kataloğu (`JdbcErrorMessageStore` hariç).
* Henüz domain'i olmayan projeler (gateway, booking, payment, notification) mutasyon üretmez; hata sayılmaz
  (`failWhenNoMutations = false`). Domain geldiğinde eşik kendiliğinden devreye girer.
* Eşik: mutasyon skoru en az %90. Ölçüldü: inventory-service %100 (39 mutasyon), platform-starter %96 (50 mutasyon).
  platform-starter'da yaşayan iki mutasyon eşdeğer, yani hiçbir test göremez: `.properties` dosyalarının UTF-8 okunması
  (Java 9'dan beri zaten varsayılan) ve varsayılan dilde iki kez aranan mesaj (iki arama da aynı sonucu verir).
* İlk ölçümde platform-starter %80'di. Yaşayan mutasyonlar gerçek boşlukları gösterdi ve testler eklendi: geçerli
  etiketten sonra gelen bozuk `If-Match` (`"3", x`), 18 haneli sürüm ve `0`, `9` rakamları; parametresiz mesajdaki
  kesme işareti (`token''ı`); yönetici listesinin önbellekten değil tablodan gelmesi. inventory-service'te: tam bir
  sayfa kadar etkinlikte sonraki sayfanın olmaması.
* Eşik %100 değil: eşdeğer mutasyon her zaman olabilir ve onu öldürmenin tek yolu kodu ya da testi zorlamaktır.
* Sınama yalnızca birim testleriyle; adaptörlerin (JPA, web) doğruluğu IT'lerde ve bozma denemelerinde.
* Rapor: `build/reports/pitest/index.html` (HTML) ve `mutations.xml`.

### Ne nerede?

| Yer | Ne |
|---|---|
| platform-starter `concurrency/ExpectedVersion` | `If-Match` ayrıştırma, karşılaştırma, 412 |
| platform-starter `concurrency/web/` | `ExpectedVersion` parametresi (argument resolver) |
| platform-starter `error/web/ConcurrencyExceptionHandler` | Kilit ve sürüm hatası → 409 |
| platform-starter `openapi/ConditionalRequestOperationCustomizer` | Belgeye `If-Match`, 412, 409 |
| platform-starter `persistence/PersistenceDefaultsEnvironmentPostProcessor` | Kilit bekleme sınırı 5 saniye |
| inventory-service `V2__add_event_version.sql`, `EventEntity.version` | Sürüm sütunu, `@Version` |
| inventory-service `EventJpaRepository.findForUpdate` | `PESSIMISTIC_WRITE` |
| inventory-service `EventService.update` | Kilit → görünürlük → sürüm → kural → yaz |
| build-logic `reservation.mutation-testing` | PIT, eşik, `check`'e bağlı |

### Sonuçlar

* İyi: aynı anda gelen iki komutun ikisi de uygulanır; kullanıcı 409 görmez, çünkü ikinci komut bekler.
* İyi: istemci isterse okuduğu hâli korur (`If-Match`); bilmeyen istemci eskisi gibi çalışır.
* İyi: sürüm her yanıtta; kilidi atlayan bir yol da eski hâli yazamaz.
* İyi: testlerin hata yakaladığı ölçülür; yaşayan mutasyon raporda satırıyla görünür.
* Kötü: kilit yük altında bekletir. Aynı etkinliğe saniyede çok sayıda değişiklik beklenmiyor; booking'deki koltuk
  stoğu gibi sıcak satırlar için step-04 ve sonrasında ayrı karar gerekir.
* Kötü: `If-Match` isteğe bağlı olduğu için istemci göndermezse ekrandaki eski hâl korunmaz. Zorunlu yapmak
  istemcileri kırar; ileride `428` ile zorunlu hâle getirilebilir.
* Kötü: PIT build'i uzatır (ölçüldü: PIT, inventory-service'te ve platform-starter'da yaklaşık 20 saniye; Gradle'ın
  başlatması ve derleme dahil build başına yarım dakika kadar).

### Doğrulama

* `ExpectedVersionTest` (20): `*`, liste, zayıf etiket, bozuk başlık (geçerli etiketten sonra bozukluk dahil), 18 ve
  20 haneli sayı, 412'nin kodu ve parametreleri.
* `ConditionalRequestIT` (platform-starter, 13): gerçek HTTP ile `If-Match`'in her biçimi, 412 ve 409 ProblemDetail,
  OpenAPI belgesinde `If-Match` ve 412.
* `JpaEventRepositoryIT`: kilitli okuma `for no key update`; UPDATE `where id=? and version=?`; değişmeyen etkinlik
  sürüm almaz; araya giren sürüm eski yazmayı reddeder; kilitli okuma işlem ister.
* `EventConcurrencyIT` (gerçek uygulama, Keycloak, PostgreSQL):
  * Satırı tutan bir işlem varken erteleme ve iptal aynı anda gelir; ikisi de bekler (`pg_stat_activity`), bırakılınca
    ikisi de uygulanır: sürüm 1 ve 2, son hâl ertelenmiş ve iptal.
  * Satır 5 saniyeden uzun tutulursa 409 `PLT-BUS-0003`; etkinlik değişmez.
  * Eski ETag'le iptal 412 ve Türkçe mesaj; güncel ETag'le iptal geçer, yeni ETag `"2"`.
* Bozma denemeleri (kod bozulup testler koşuldu, sonra geri alındı):
  * `@Lock` kaldırıldı: 4 test kırıldı. Eşzamanlılık testinde ikinci komut beklemedi, eski hâli yazmaya kalktı ve
    `@Version`'a takıldı (`ObjectOptimisticLockingFailureException`, "expected row count 1 but was 0"): ikinci
    savunma hattı çalışıyor. Kilit bekleme testi ve iki SQL testi (`for no key update`) de kırıldı.
  * `@Version` kaldırıldı: 5 test kırıldı. Sürüm artmıyor (ETag `"0"` kalıyor), UPDATE `where version=?` içermiyor,
    araya giren sürüm eski yazmayı durdurmuyor.
  * `expected.check(...)` silindi: derleme kırıldı (Error Prone `UnusedVariable`: `expected` hiç okunmuyor). PIT
    aynı satırı kendi siler ("removed call to ExpectedVersion::check"); `staleVersionIsRejectedAndNothingChanges` öldürür.
  * Sürüm denetimi görünürlükten önceye alındı: `invisibleEventIsNotFoundWhateverTheVersion` kırıldı (404 yerine 412).

## Seçeneklerin Artı ve Eksileri

### Satır kilidi (seçilen)

* İyi: çakışma olmaz, sıraya girer; iki geçerli komut da uygulanır, istemci yeniden denemez.
* İyi: domain kuralı her zaman güncel hâl üzerinde çalışır ("taslak değil" kararı eski hâle göre verilmez).
* Kötü: bekleyen istek bağlantı ve thread tutar; bekleme sınırı şart. Kilit sırası karışırsa (iki satır) kilitlenme
  (deadlock) olabilir; tek satırda olmaz.

### Yalnızca iyimser kilit

* İyi: kilit yok, okuma ve yazma hiç beklemez; çakışma seyrekse en ucuzu.
* Kötü: çakışan ikinci komut reddedilir; istemci ya da sunucu yeniden denemeli. Kullanıcı, kimsenin kuralını ihlal
  etmediği hâlde 409 görür.

### Koşullu tek UPDATE

* İyi: tek sorgu, kilit beklemesi çok kısa.
* Kötü: domain kuralı SQL'e taşınır (`where status='DRAFT'`); kural iki yerde yaşar ve ertelemenin "geçmişte değil"
  kuralı gibi hesaplar SQL'de zorlaşır. Hexagonal yapıya (ADR-0024) aykırı.

### SERIALIZABLE

* İyi: tüm anomalileri veritabanı yakalar, kod yazılmaz.
* Kötü: çakışmada işlem `40001` ile düşer, yeniden deneme şart; tüm işlemleri yavaşlatır. PostgreSQL'de işlem
  başına seçilmeli, tek uç nokta için ağır.

### `ETag` ve `If-Match`, isteğe bağlı (seçilen)

* İyi: HTTP standardı (RFC 9110); önbellekler, istemci kütüphaneleri ve API araçları tanır.
* İyi: göndermeyen istemci bozulmaz.
* Kötü: korumayı istemci seçer.

### `If-Match` zorunlu

* İyi: ekrandaki eski hâl her zaman korunur.
* Kötü: var olan istemciler (testler, Swagger UI, başka servisler) kırılır; her komuttan önce `GET` gerekir.

### Sürüm gövdede

* İyi: istemci için en kolayı; JSON'da durur.
* Kötü: standart dışı; `DELETE` gibi gövdesiz isteklerde yer yok. Yine de sürüm gövdede de taşınıyor (yalnızca
  okuma için).

### Hiçbiri

* Kötü: iki HTTP isteği arasındaki kayıp güncelleme açık kalır.

### Yeniden deneme yok (seçilen)

* İyi: davranış basit ve görünür; satır kilidiyle çakışma zaten sıraya girer.
* Kötü: 5 saniyeden uzun tutulan kilitte istemci kendisi yeniden denemeli.

### Sunucu yeniden dener

* İyi: kısa süreli çakışma istemciye yansımaz.
* Kötü: satır kilidiyle gereksiz; iyimser kilitte işlemin baştan alınması gerekir (aynı işlem içinde yeniden denemek
  işe yaramaz). Yük altında yeniden denemeler yükü artırır.

### PIT, CI'da, eşikli (seçilen)

* İyi: testsiz gelen kural build'i kırar; skor her PR'da görünür.
* Kötü: build uzar; eşik ölçülerek ve hedef dar tutularak sınırlanır.

### PIT, yalnızca elle

* İyi: build hızlı.
* Kötü: kimse koşmaz; skor sessizce düşer.

### PIT, ayrı gece işi

* İyi: PR'ları yavaşlatmaz.
* Kötü: sorun ertesi gün ve PR'dan bağımsız görünür; sorumlusu belirsiz.

## Ek Bilgiler

* **İlgili kararlar:** ADR-0024 (kalıcılık, işlem sınırı use case), ADR-0014 (görünürlük), ADR-0016 (hata modeli),
  ADR-0015 (API sözleşmesi), ADR-0019 (kapsam). Sonraki: step-04 (Redis; koltuk stoğu gibi sıcak satırlar).
* **Kaynaklar:**
  * [PostgreSQL: Explicit Locking (row-level locks, `FOR NO KEY UPDATE`)](https://www.postgresql.org/docs/current/explicit-locking.html#LOCKING-ROWS)
  * [PostgreSQL: `lock_timeout`](https://www.postgresql.org/docs/current/runtime-config-client.html#GUC-LOCK-TIMEOUT)
  * [PostgreSQL: Transaction Isolation (Serializable)](https://www.postgresql.org/docs/current/transaction-iso.html#XACT-SERIALIZABLE)
  * [RFC 9110: If-Match](https://www.rfc-editor.org/rfc/rfc9110#section-13.1.1), [412 Precondition Failed](https://www.rfc-editor.org/rfc/rfc9110#section-15.5.13), [ETag ve güçlü karşılaştırma](https://www.rfc-editor.org/rfc/rfc9110#section-8.8.3)
  * [RFC 6585: 428 Precondition Required](https://www.rfc-editor.org/rfc/rfc6585#section-3)
  * [MDN: If-Match (kayıp güncelleme)](https://developer.mozilla.org/en-US/docs/Web/HTTP/Reference/Headers/If-Match)
  * [Spring Data JPA: Locking](https://docs.spring.io/spring-data/jpa/reference/jpa/locking.html)
  * [Hibernate ORM 7 User Guide: Locking](https://docs.hibernate.org/orm/7.0/userguide/html_single/#locking)
  * [PIT: Quickstart ve mutasyon operatörleri](https://pitest.org/quickstart/mutators/)
  * [gradle-pitest-plugin](https://gradle-pitest-plugin.solidsoft.info/)
