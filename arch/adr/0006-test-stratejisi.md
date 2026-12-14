---
status: "accepted"
date: 2026-12-14
decision-makers: [proje ekibi]
---

# Integration ağırlıklı test stratejisi; JUnit 6, AssertJ, Mockito agent ve Gradle test suite'leri kullan

## Bağlam ve Problem

Her özellik testiyle birlikte gelecek ([roadmap](../roadmap.md)). Ama hangi testler, hangi oranda, hangi araçlarla?

* Mikroservislerde hataların önemli kısmı bileşenlerin birleştiği yerlerde çıkar: SQL eşlemesi, JSON biçimi,
  Kafka serileştirmesi, HTTP istemcisi, transaction sınırları. Bunlar mock'larla test edilirse
  testler geçer ama sistem çalışmaz.
* Öte yandan koltuk kuralları ve saga durum geçişleri gibi saf iş mantığı hızlı unit testlerle sınanmalıdır.
* Yavaş testler (Spring context, Testcontainers) hızlı testlerle aynı görevde çalışırsa geliştirici döngüsü yavaşlar.
* Spring Boot 4 test altyapısı değişti: modüler test starter'ları, `@MockBean` kaldırıldı, `TestRestTemplate` deprecated oldu.
  Boot 4.2 BOM'u JUnit 6.1.3 getiriyor.

Test şekli, araçlar ve testlerin build'deki organizasyonu ne olmalı?

## Karar Etkenleri

* **Güven/süre oranı:** Her test türü, harcadığı süreye göre en çok güveni vermeli.
* **Hızlı geri bildirim:** Unit testler saniyeler içinde bitmeli. Yavaş testler ayrı çalıştırılabilmeli.
* **Okunabilir hata mesajları:** Test kırıldığında neyin yanlış olduğu mesajdan anlaşılmalı.
* **Geleceğe uyum:** JDK'nın kısıtlamalarıyla (JEP 451) ve Boot 4 API'leriyle uyumlu olmalı.
* **Öğrenme değeri:** Her seviyenin neyi gösterip neyi gizlediği somut olarak görülebilmeli.

## Değerlendirilen Seçenekler

Test şekli:

* Klasik test piramidi (unit ağırlıklı)
* Testing trophy (integration ağırlıklı, statik analiz tabanlı)
* Test honeycomb / petek (Spotify, mikroservisler için)

Doğrulama (assertion) kütüphanesi:

* JUnit'in kendi `Assertions` sınıfı
* Hamcrest
* AssertJ
* Google Truth

Mockito'nun yüklenmesi:

* Varsayılan: çalışma anında kendini agent olarak ekleme (self-attach)
* `-XX:+EnableDynamicAgentLoading` ile uyarıyı bastırmak
* `-javaagent` ile JVM başlarken yüklemek

Test türlerinin build'de ayrılması:

* Hepsi tek `src/test` içinde
* JUnit `@Tag` ile etiketleyip filtrelemek
* Gradle JVM Test Suite'leri (`src/test` ve `src/integrationTest`)

## Karar

Seçilen seçenekler:

* **Şekil:** petek ağırlıklı bir piramit. Domain mantığı unit testlerle, bileşen birleşimleri geniş bir
  integration katmanıyla (slice, full context, Testcontainers) test edilir. Üstte contract, smoke ve az sayıda E2E testi bulunur.
* **Doğrulama:** AssertJ (web katmanında `MockMvcTester` ile birlikte).
* **Mockito:** `-javaagent` ile yükleme.
* **Organizasyon:** Gradle JVM Test Suite'leri. `test` (unit ve slice) ve `integrationTest` (`*IT`).
  `check` görevi ikisini de çalıştırır, hızlılar önce.
* **Çalıştırma:** unit test sınıfları JUnit 6 ile paralel, integration testleri sırayla çalışır.

Ayrıntılı kurallar ve test türleri tablosu: [arch/testing.md](../testing.md).

Gerekçe:

* Fowler'ın test şekilleri yazısına göre piramit ile petek arasındaki tartışma, "unit" kelimesinin farklı tanımlarından
  (solitary veya sociable) kaynaklanır. Asıl soru hataların nerede çıktığıdır. Bu projede iki tür de var:
  saf domain mantığı (unit) ve yoğun altyapı birleşimi (integration). Hibrit şekil ikisini de karşılar.
* AssertJ, Spring Boot test starter'ına dahildir. `MockMvcTester` ile aynı akıcı API'yi paylaşır. Hata mesajları Hamcrest'ten okunaklıdır.
* JEP 451 ile JDK, dinamik agent yüklemeyi gelecekte varsayılan olarak engelleyecek. Mockito'nun kendisi de
  agent olarak eklenmesini istiyor. Bu projede iki durum da denendi (bkz. Doğrulama).
* Gradle JVM Test Suite'leri, ayrı kaynak seti, ayrı bağımlılıklar ve ayrı görev sağlar. Üçüncü taraf `gradle-testsets-plugin`
  bu özellik lehine bırakılmıştır.

### Sonuçlar

* İyi, çünkü `./gradlew test` saniyeler içinde biter. Yavaş testler `integrationTest` görevinde ayrı çalışır.
* İyi, çünkü her seviyenin sınırı somut olarak görülür. Sanal thread davranışı slice testinde görülemez, sadece integration testinde görülür.
* İyi, çünkü Mockito ileride JDK bir dinamik agent yasağı getirdiğinde de çalışacaktır.
* Kötü, çünkü integration testleri yavaştır. Testcontainers ile (step-02) daha da yavaşlayacak. Spring test context
  önbelleği ve container yeniden kullanımı ile azaltılacak.
* Kötü, çünkü Gradle JVM Test Suite API'si hâlâ *incubating* durumdadır, ileride değişebilir.
* Kötü, çünkü suite'lerin `dependencies` bloğu farklı bir API kullanır. Örneğin bundle'lar `implementation(...)` ile
  değil `implementation.bundle(...)` ile eklenir. Bu, ilk denemede derleme hatası olarak karşımıza çıktı.
* Nötr, çünkü paralel unit testler paylaşılan durum (static alan, sistem özelliği) kullanan testlerde sorun çıkarabilir.
  Başlangıçta sadece sınıflar paralel, metotlar sırayla çalışır.

### Doğrulama

* **Mockito agent:** Geçici bir mock testiyle denendi. Agent'lı çalıştırmada JVM komutunda
  `-javaagent:...mockito-core-5.24.0.jar` görünür ve uyarı yoktur. Agent olmadan iki uyarı çıkar:
  `Mockito is currently self-attaching ... This will no longer work in future releases of the JDK` ve
  `WARNING: A Java agent has been loaded dynamically`.
* **Süreler:** Unit 0.16 sn, slice 3.6 sn, integration 4.2 sn (bkz. [testing.md](../testing.md)).
* Code review: Her yeni özellik en az bir test içermeli. step-01.17'de JaCoCo kapsama eşiği bunu otomatik denetleyecek.

## Seçeneklerin Artı ve Eksileri

### Klasik test piramidi

Mike Cohn'un *Succeeding with Agile* (2009) kitabıyla yaygınlaşan model: testlerin çoğu unit testtir.
([Fowler: Test şekilleri](https://martinfowler.com/articles/2021-test-shapes.html),
[web.dev: Pyramid or Crab?](https://web.dev/articles/ta-strategies))

* İyi, çünkü unit testler hızlı, kararlı ve hatanın yerini tam gösterir.
* Kötü, çünkü mikroservislerde mock'lanan sınırlar (veritabanı, mesajlaşma) gerçek hataları gizler.
* Nötr, çünkü hataların çoğu izole mantıkta çıkıyorsa doğru modeldir.

### Testing trophy

Kent C. Dodds'un modeli: en geniş katman integration testleridir, tabanda statik analiz vardır.
Ön yüz (frontend) için önerilmiştir.
([Pyramid vs Trophy](https://camoa.github.io/dev-guides/development/testing-strategy/test-pyramid-vs-trophy/),
[Pyramid, Trophy, Honeycomb karşılaştırması](https://softwaretestpilot.com/blog/automation-testing/test-automation-pyramid-vs-trophy-vs-honeycomb))

* İyi, çünkü statik analizi (bizde Checkstyle, ArchUnit, JSpecify) stratejinin açık bir parçası yapar.
* Kötü, çünkü ön yüz odaklıdır. Arka uç domain mantığı için unit katmanı fazla incedir.

### Test honeycomb / petek

Spotify'ın 2018'de mikroservis mimarileri için önerdiği model. Unit katmanını bilerek küçültür
("implementation detail tests"), integration katmanını büyütür.
([Fowler: Test şekilleri](https://martinfowler.com/articles/2021-test-shapes.html),
[Ministry of Testing: Pyramid / Honeycomb / Trophy](https://www.ministryoftesting.com/moments/test-pyramid-honeycomb-trophy-or-custard-slice),
[The Testing Architect: Pyramid ve Honeycomb](https://thetestingarchitect.substack.com/p/test-pyramid-test-honeycomb-test))

* İyi, çünkü mikroservislerin gerçek hata kaynaklarını (entegrasyonları) hedefler.
* Kötü, çünkü saga durum makinesi gibi karmaşık domain mantığı da az unit testle kalabilir.
* Nötr, çünkü bazı kaynaklardaki "mikroservis için %55 integration" gibi oranlar bir kaynağa dayanmıyor; kullanılmadı.

### JUnit'in kendi `Assertions` sınıfı

* İyi, çünkü ek bağımlılık gerektirmez.
* Kötü, çünkü `assertEquals(beklenen, gerçek)` parametre sırası sık karıştırılır. Koleksiyon ve JSON için zengin doğrulama yoktur.

### Hamcrest

Eşleştirici (matcher) tabanlı, en eski kütüphane. `assertThat(x, is(equalTo(y)))`.
([DZone: Hamcrest vs AssertJ](https://dzone.com/articles/hamcrest-vs-assertj-assertion-frameworks-which-one),
[Java assertion karşılaştırması](https://github.com/jrh3k5/java-assertion-comparison))

* İyi, çünkü çok yaygındır ve klasik MockMvc `andExpect(jsonPath(..., is(...)))` ile kullanılır.
* Kötü, çünkü IDE otomatik tamamlaması zayıftır (statik importlar). Karmaşık generic'ler yüzünden hata mesajları okunaksız olabilir.

### AssertJ

FEST Assert'ten çatallanan akıcı (fluent) kütüphane: `assertThat(x).isEqualTo(y)`.
([heise: AssertJ vs Truth](https://heise.de/-11277683),
[AssertJ: doğru doğrulamayı seçmek](https://medium.com/@alxkm/assertj-choosing-the-right-assertion-in-java-testing-cc2d1fdf7cca))

* İyi, çünkü `assertThat(x).` yazınca IDE uygun doğrulamaları önerir. Hata mesajları ayrıntılıdır.
* İyi, çünkü Spring Boot test starter'ına dahildir. `MockMvcTester` ve `bodyJson()` aynı AssertJ API'sini kullanır.
* Kötü, çünkü API'si çok geniştir; aynı şeyi yapmanın birden fazla yolu vardır.

### Google Truth

Google'ın akıcı kütüphanesi, AssertJ'ye benzer ama API'si daha küçüktür.
([Truth: karşılaştırma](https://google.github.io/truth/comparison),
[Google Testing Blog: Truth](https://testing.googleblog.com/2014/12/testing-on-toilet-truth-fluent.html))

* İyi, çünkü daha küçük ve tutarlı bir API'si vardır.
* Kötü, çünkü Spring ekosistemiyle entegre değildir. `MockMvcTester` AssertJ kullanır. Topluluğu da AssertJ'den küçüktür.

### Mockito self-attach (varsayılan)

* İyi, çünkü ek yapılandırma gerektirmez.
* Kötü, çünkü JDK 21+ uyarı verir ve gelecekteki bir JDK sürümünde dinamik agent yükleme varsayılan olarak engellenecek.
  ([JEP 451](https://openjdk.org/jeps/451),
  [InfoQ: JEP 451](https://www.infoq.com/news/2023/07/jep-451-balancing-serviceability),
  [rieckpil: Mockito ve Java 21](https://rieckpil.de/?p=40252))

### `-XX:+EnableDynamicAgentLoading`

* İyi, çünkü tek satırla uyarıyı susturur.
* Kötü, çünkü sorunu çözmez, sadece gizler. Dinamik yükleme tamamen kaldırıldığında çalışmayacaktır.
  ([MockK: JEP 451](https://mockk.io/doc/md/jep451-dynamic-agent-loading.html))

### `-javaagent` ile yükleme

* İyi, çünkü JEP 451'in önerdiği doğru yoldur. Kafka gibi büyük projeler de bu yola geçmiştir.
  ([KAFKA-18356](https://apache.googlesource.com/kafka/+/527467d0538924cb4a5b99be890ef54c9063ee8a%5E%21))
* Kötü, çünkü build dosyasında ayrı bir configuration ve JVM argümanı gerekir.

### Hepsi tek `src/test` içinde

* İyi, çünkü en basit düzendir; Spring Boot projelerinin varsayılanıdır.
* Kötü, çünkü `./gradlew test` her zaman yavaş testleri de çalıştırır.

### JUnit `@Tag` ile filtreleme

* İyi, çünkü kaynak seti değiştirmeden `useJUnitPlatform { includeTags("unit") }` ile filtrelenebilir.
* Kötü, çünkü etiketi unutulan test yanlış görevde çalışır. Bağımlılıklar ayrılamaz.

### Gradle JVM Test Suite'leri

`java` eklentisiyle birlikte gelir. Her suite kendi kaynak setine, bağımlılıklarına ve görevine sahiptir.
([Gradle: JVM Test Suite Plugin](https://docs.gradle.org/current/userguide/jvm_test_suite_plugin.html),
[Introducing Test Suites](https://blog.gradle.org/introducing-test-suites),
[gradle-testsets-plugin (yerini bu özelliğe bıraktı)](https://github.com/unbroken-dome/gradle-testsets-plugin))

* İyi, çünkü yapı klasör seviyesinde nettir. Integration testi yanlışlıkla unit görevinde çalışmaz.
* İyi, çünkü ileride Testcontainers gibi ağır bağımlılıklar sadece `integrationTest` suite'ine eklenebilir.
* Kötü, çünkü varsayılan suite dışındakiler üretim koduna otomatik erişemez; `implementation(project())` gerekir.

## Ek Bilgiler

* **JUnit 6** (Ekim 2025): Java 17 tabanı, birleşik sürüm numarası (Platform ve Jupiter aynı sürüm),
  JSpecify null anotasyonları. **6.1**: `@DefaultLocale` ve `@DefaultTimeZone` eklentileri (i18n testlerinde step-01.15'te kullanılacak),
  paralel çalıştırma için yeni bir thread havuzu tabanlı yürütücü, `AssertionFailedError` stack trace'lerinin kırpılması.
  ([JUnit 6.0.0 sürüm notları](https://docs.junit.org/6.0.0/release-notes/),
  [JUnit 6.1.0 sürüm notları](https://docs.junit.org/6.1.0/release-notes.html),
  [InfoQ: JUnit 6](https://www.infoq.com/news/2025/10/junit6-java17-kotlin))
* **Boot 4 test değişiklikleri:** `@MockBean` ve `@SpyBean` kaldırıldı, yerlerine `@MockitoBean` ve `@MockitoSpyBean` geldi.
  `@WebMvcTest` yeni pakete taşındı. OpenRewrite'ın otomatik geçiş tarifi vardır.
  ([Stackademic: @MockBean kaldırıldı](https://blog.stackademic.com/mockbean-is-gone-fixing-your-tests-after-upgrading-to-spring-boot-4-05b503b5a72a),
  [OpenRewrite tarifi](https://docs.openrewrite.org/recipes/java/spring/boot4/replacemockbeanandspybean),
  [Spring Boot: testing how-to](https://docs.spring.io/spring-boot/3.4.0/how-to/testing.html))
* İlgili ADR'ler: ADR-0010 (ArchUnit), ADR-0016 (JaCoCo), step-02 (Testcontainers), step-03 (PIT), step-04 (Gatling), step-05 (Contract).
