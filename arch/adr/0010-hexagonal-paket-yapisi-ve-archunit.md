---
status: "accepted"
date: 2026-12-14
decision-makers: [proje ekibi]
---

# Servislerin içini hexagonal (ports & adapters) paketlere ayır; kuralları ortak bir ArchUnit kütüphanesiyle her serviste test et

## Bağlam ve Problem

Servislerimiz şimdilik iskelet, ama önümüzdeki adımlarda her birine REST API (step-01.12), veritabanı (step-02), Redis (step-04),
başka servislere HTTP çağrıları (step-05) ve Kafka (step-08) eklenecek. Paket yapısı baştan belirlenmezse:

* İş kuralları controller'lara, JPA entity'lerine veya Kafka dinleyicilerine dağılır. Aynı kural iki yerde farklı yazılır.
* İş kuralını test etmek için veritabanı ve Spring context'i gerekir; testler yavaşlar (bkz. [ADR-0006](0006-test-stratejisi.md)).
* Saga (step-09, step-11) ve outbox (step-10) gibi desenlerde "neyin nereye bağımlı olduğu" belirsizleşir.

Ayrıca bir paket yapısı kararı, korunmadıkça zamanla aşınır. Yazılı bir kural, ancak bir test onu denetliyorsa kalıcı olur.

İki soru:

1. Bir servisin içi nasıl paketlenmeli?
2. Bu yapıyı ve diğer mimari kuralları (ör. [ADR-0009](0009-derleme-zamani-hata-analizi-error-prone-ve-nullaway.md)'daki
   "her paket `@NullMarked`") beş serviste nasıl **otomatik** denetleriz?

## Karar Etkenleri

* **İş kuralının yalıtılması:** Domain, Spring ve veritabanı olmadan test edilebilmeli.
* **Değiştirilebilirlik:** Teknoloji (veritabanı, mesajlaşma) değişince iş kodu değişmemeli.
* **Öğreticilik:** Yapı, bağımlılığın tersine çevrilmesi (DIP) gibi temel ilkeleri açıkça göstermeli.
* **Otomatik denetim:** Kural ihlali `gradlew build`'i kırmalı; code review'a kalmamalı.
* **Tek yerden yönetim:** Kurallar bir kez yazılmalı, beş servise birden uygulanmalı ([ADR-0007](0007-ortak-build-mantigi-build-logic-convention-plugin.md)).
* **Bağımsız build'ler:** Her servis yine tek başına build edilebilmeli ([ADR-0005](0005-mikroservisler-monorepo-bagimsiz-build.md)).

## Değerlendirilen Seçenekler

Paket yapısı:

* Katmana göre paketleme (`controller/`, `service/`, `repository/`)
* Feature'a göre düz paketleme (package-private sınıflar)
* Feature + iç katmanlar (`api/`, `application/`, `domain/`, `infrastructure/`)
* **Hexagonal (ports & adapters)**

Kuralların denetimi:

* Sadece code review
* **ArchUnit**
* Spring Modulith (`ApplicationModules.verify()`)
* jMolecules anotasyonları + ArchUnit
* Java modülleri (JPMS) veya katman başına ayrı Gradle modülleri

Kuralların paylaşımı:

* Her serviste kopya
* **Ayrı bir kütüphane (`architecture-rules`), composite build ile kaynak koddan**
* platform-starter (step-01.14 ile açıldı)

## Karar

Seçilen seçenekler: **hexagonal paket yapısı**, kurallar **ArchUnit** ile, ortak bir **`architecture-rules`** kütüphanesinde.

```
com.reservation.<servis>
├── domain/                 iş kuralları; Spring, JPA, Jackson yok
├── application/
│   ├── port/in/            use case arayüzleri: dış dünya uygulamaya ne yaptırabilir?
│   ├── port/out/           uygulamanın dış dünyadan ihtiyaçları (DB, başka servis), arayüz olarak
│   └── service/            use case'lerin gerçekleştirimi
└── adapter/
    ├── in/web/             REST controller'lar (ileride in/messaging: Kafka dinleyicileri)
    └── out/...             port/out gerçekleştirimleri: persistence, client, messaging
```

Gerekçe:

* Hexagonal mimari (Alistair Cockburn), uygulamayı dış dünyadan **portlar** (arayüzler) ile ayırır. Veritabanı, HTTP ve Kafka
  birer **adapter**'dır ve değiştirilebilir. Bağımlılıklar her zaman içeriye doğrudur: domain hiçbir şeyi tanımaz.
  ([Cockburn: Hexagonal Architecture](https://alistair.cockburn.us/hexagonal-architecture/))
* Önümüzdeki adımlar tam olarak bu yapının faydasını gösterecek: step-02'de `port/out` için bir JPA adapter'ı, step-04'te Redis,
  step-05'te HTTP Interface istemcisi gelecek. Uygulama ve domain kodu bunlardan etkilenmeyecek.
* ArchUnit kuralları düz JUnit testleridir: ek araç, sunucu veya yeni bir build aşaması yoktur. Hexagonal yapı için hazır
  `onionArchitecture()` kuralı vardır.
  ([ArchUnit User Guide: Architectures](https://www.archunit.org/userguide/html/000_Index.html#_architectures))
* Kurallar bir kez, `architecture-rules` adlı küçük bir kütüphanede yazılır. Her servis onu `includeBuild("../architecture-rules")`
  ile dahil eder ve `testImplementation("com.reservation:architecture-rules")` olarak kullanır. Gradle bu bağımlılığı bir Maven
  deposundan değil, kaynak koddan derleyerek karşılar (*dependency substitution*). Yayınlama gerekmez ve servisler bağımsız kalır.
  ([Gradle: Composite builds](https://docs.gradle.org/current/userguide/composite_builds.html))

İlk kural seti (`ReservationArchitectureRules`):

| Kural | Denetlediği |
|---|---|
| `HEXAGONAL_LAYERS` | `adapter → application → domain`; gelen ve giden adapter'lar birbirini tanımaz (`onionArchitecture`) |
| `DOMAIN_IS_FRAMEWORK_FREE` | domain; Spring, JPA ve Jackson'a bağımlı değildir |
| `CONTROLLERS_LIVE_IN_WEB_ADAPTER` | `@RestController` yalnızca `adapter.in.web` içinde |
| `CODE_IS_NULL_MARKED` | her sınıf `@NullMarked` bir pakette (ADR-0009'daki boşluğu kapatır) |
| `NO_FIELD_INJECTION` | `@Autowired` alanlar yok, constructor injection |
| `NO_JAVA_UTIL_LOGGING` | `java.util.logging` yok (SLF4J, ADR-0018) |

Uygulama kuralları:

* Her serviste tek bir `ArchitectureTest` sınıfı vardır; kuralları `ArchTests.in(ReservationArchitectureRules.class)` ile çalıştırır.
  Test sınıfları taranmaz (`ImportOption.DoNotIncludeTests`).
* Henüz kodu olmayan katmanlar boş olabilir (`withOptionalLayers(true)`). Sınıfı olmayan bir kuralın boş geçmesine sadece
  bilinçli olarak izin verilir (`allowEmptyShould(true)`). ArchUnit'in varsayılanı, hiçbir sınıfı denetlemeyen kuralı hata saymaktır;
  bu, yanlış yazılmış bir paket deseninin sessizce geçmesini önler.
* Kural mesajlarının `because(...)` kısmı Türkçedir ve ilgili ADR'yi gösterir.
* api-gateway'in iş mantığı yoktur. Kurallar ona da uygulanır, ama katmanları boş kalır.

### Sonuçlar

* İyi, çünkü paket yapısı artık bir test: domain'e bir Spring importu eklemek veya bir controller'ı yanlış pakete koymak build'i kırar.
  İlk çalıştırmada kural, `system` paketindeki `ThreadInfoController`'ı yakaladı; sınıf `adapter.in.web`'e taşındı.
* İyi, çünkü ADR-0009'daki boşluk kapandı: `package-info.java` dosyası unutulan yeni bir paket artık build'i kırıyor.
* İyi, çünkü kurallar tek yerde. Yeni bir kural (ör. step-01.17'deki exception kuralı) bir kez yazılır, beş serviste çalışır.
* İyi, çünkü Java'nın kendi görünürlük kuralları ilk savunma hattıdır. Package-private bir sınıfa başka paketten erişim, ArchUnit'e
  gelmeden derleyicide durur. ArchUnit, public sınıflar arasındaki istenmeyen bağımlılıkları yakalar.
* Kötü, çünkü hexagonal yapı daha fazla sınıf ve arayüz demektir. Her dış bağlantı için bir port arayüzü ve bir adapter sınıfı gerekir.
  Küçük servislerde (ör. notification-service) bu tören gibi gelebilir. Öğrenme amacıyla bunu bilerek kabul ediyoruz.
* Kötü, çünkü ArchUnit test aşamasında çalışır, derleme anında değil. İhlal IDE'de hemen değil, test çalışınca görünür.
* Kötü, çünkü her servise bir `includeBuild` satırı ve bir test sınıfı eklendi. Test sınıfı 5 satırdır ve sadece taranacak paketi söyler.
* Nötr, çünkü `@NullMarked` alt paketlere miras kalmadığı için her paket kendi `package-info.java` dosyasını taşır.
  inventory-service'te boş katmanlar için de oluşturuldu: her biri katmanın görevini anlatan bir belge.

### Doğrulama

* `gradlew buildAll`: her serviste `ArchitectureTest` 6 kuralla çalışır ve geçer.
* step-01.11 alıştırmaları (domain'den Spring'e, domain'den adapter'a, adapter'dan adapter'a bağımlılık; `package-info.java`
  olmayan paket; `@Autowired` alan) beklenen kuralla kırılır.

## Seçeneklerin Artı ve Eksileri

### Katmana göre paketleme

`controller/`, `service/`, `repository/`, `model/`. Spring örneklerinde en sık görülen yapı.

* İyi, çünkü herkes tanır; başlangıç için en kolay yapıdır.
* Kötü, çünkü bir özelliği değiştirmek dört pakete dokunmayı gerektirir. Paketler büyüdükçe her şey her şeyi görür;
  sınıfların çoğu `public` olmak zorunda kalır.
* Kötü, çünkü bağımlılık yönü belirsizdir: `service`, `repository`'nin JPA entity'lerini doğrudan kullanır; iş kuralı veritabanına bağlanır.

### Feature'a göre düz paketleme

Her feature tek paket; sınıfların çoğu package-private, sadece dışa açılan `public`.

* İyi, çünkü en az kodu gerektirir ve Java'nın görünürlük kurallarını en iyi kullanan yapıdır.
* Kötü, çünkü feature içindeki katman ayrımını hiçbir şey korumaz; controller'ın repository'yi doğrudan çağırması serbesttir.
* Nötr, çünkü bir servis zaten tek bir bounded context olduğu için ([ADR-0005](0005-mikroservisler-monorepo-bagimsiz-build.md)), servis
  içinde birden fazla feature olması sınırlıdır.

### Feature + iç katmanlar

Feature paketleri, her birinin içinde `api/`, `application/`, `domain/`, `infrastructure/`.

* İyi, çünkü hexagonal yapının faydasının çoğunu, daha az arayüzle verir.
* Kötü, çünkü `infrastructure` katmanı genellikle `application`'ın arayüzlerini değil, kendi sınıflarını dışa açar;
  bağımlılığın tersine çevrilmesi (DIP) açıkça gösterilmez.

### Hexagonal (ports & adapters)

([Cockburn](https://alistair.cockburn.us/hexagonal-architecture/),
[Hombergs: Get Your Hands Dirty on Clean Architecture](https://reflectoring.io/book/))

* İyi, çünkü DIP'i en açık biçimde öğretir: uygulama `port/out` arayüzünü tanımlar, adapter onu gerçekleştirir.
* İyi, çünkü adapter'lar değiştirilebilir ve testlerde sahteleriyle (in-memory adapter) değiştirilebilir.
* İyi, çünkü saga ve outbox gibi desenlerde neyin "iş kuralı", neyin "taşıma" olduğu net kalır.
* Kötü, çünkü sınıf ve arayüz sayısı artar (bkz. Sonuçlar).

### Sadece code review

* İyi, çünkü araç gerektirmez.
* Kötü, çünkü yorucu ve tutarsızdır; ince bağımlılıklar (bir importun içindeki import) gözden kaçar.

### ArchUnit

Java bytecode'unu içe aktarıp sınıflar, paketler ve bağımlılıklar üzerinde JUnit testleri olarak kural yazmayı sağlar.
1.4.1'den beri Java 25 class dosyalarını okur; 1.5'te ayrı bir JUnit 6 modülü (`archunit-junit6`) geldi.
([ArchUnit](https://www.archunit.org/), [GitHub](https://github.com/TNG/ArchUnit))

* İyi, çünkü kurallar düz Java'dır; özel kurallar (ör. `@NullMarked` denetimi) `ArchCondition` ile kolayca yazılır.
* İyi, çünkü hazır kurallar sunar: `onionArchitecture()`, `layeredArchitecture()`, `GeneralCodingRules`, döngü denetimi (`slices()`).
* İyi, çünkü hata mesajı ihlalin tam yerini (sınıf, metot, satır) gösterir.
* Kötü, çünkü test aşamasında çalışır; derleme anında değil.

### Spring Modulith

Bir uygulamanın içindeki modülleri (doğrudan alt paketler) tanır ve `ApplicationModules.verify()` ile modüller arası bağımlılıkları
denetler. Arka planda ArchUnit kullanır; jMolecules varsa onun kurallarını da çalıştırır.
([Spring Modulith: Verification](https://docs.spring.io/spring-modulith/reference/verification.html))

* İyi, çünkü modüller arası olayları, belgelendirmeyi (C4 diyagramları) ve modül testlerini de sunar.
* Kötü, çünkü bir monolitin içini modüllere bölmek için tasarlanmıştır. Bizde modül sınırları zaten servis sınırlarıdır
  ([ADR-0005](0005-mikroservisler-monorepo-bagimsiz-build.md)); servis içindeki katmanlar için düz ArchUnit daha doğrudandır.
* Nötr, çünkü bir servis büyüyüp içinde birden çok modül oluşursa yeniden değerlendirilebilir.

### jMolecules anotasyonları + ArchUnit

`@DomainLayer`, `@Port`, `@Adapter` gibi anotasyonlarla mimariyi kodda belirtir; `jmolecules-archunit` kuralları bunları denetler.
([jMolecules](https://github.com/xmolecules/jmolecules))

* İyi, çünkü mimari niyet paket adına değil, açık bir anotasyona dayanır.
* Kötü, çünkü her sınıfa veya pakete ek anotasyon gerekir; paket adlarıyla aynı bilgiyi iki kez yazmak olur.
* Nötr, çünkü DDD yapı taşları (`@AggregateRoot`, `@ValueObject`) step-02'de domain modeli kurulurken ayrıca değerlendirilebilir.

### Java modülleri (JPMS) veya katman başına ayrı Gradle modülleri

`module-info.java` ile paketleri dışa açmak (`exports`) veya `domain`, `application`, `adapter` için ayrı Gradle projeleri.

* İyi, çünkü kural ihlali derleme hatasıdır; en güçlü denetimdir.
* Kötü, çünkü Spring Boot ile JPMS kullanımı yaygın değildir ve yansıma (reflection) için çok sayıda `opens` gerektirir.
* Kötü, çünkü katman başına modül, her servisi 3-4 Gradle projesine böler; bağımsız build yapımızı ([ADR-0005](0005-mikroservisler-monorepo-bagimsiz-build.md)) karmaşıklaştırır.

### Kuralların paylaşımı: kopya, `architecture-rules`, platform-starter

* **Her serviste kopya:** basit, ama step-01.7'de yaşadığımız tekrar sorunu geri gelir.
* **`architecture-rules` kütüphanesi (seçilen):** yalnızca test bağımlılığıdır; composite build ile kaynak koddan derlenir.
* **platform-starter:** çalışma zamanı auto-config kütüphanesidir (step-01.14 ile açıldı). Test kurallarını oraya koymak, uygulamanın
  classpath'ine ArchUnit sokmak demektir.

## Ek Bilgiler

* Sürüm: ArchUnit 1.5.1 (`archunit-junit6`).
* İlgili ADR'ler: [ADR-0005](0005-mikroservisler-monorepo-bagimsiz-build.md), [ADR-0006](0006-test-stratejisi.md),
  [ADR-0007](0007-ortak-build-mantigi-build-logic-convention-plugin.md), [ADR-0009](0009-derleme-zamani-hata-analizi-error-prone-ve-nullaway.md).
* Sonraki kurallar: step-01.17'de hata yönetimi kuralı ("sadece dört exception tipi atılır"), step-02'de JPA entity'lerinin yalnızca
  `adapter.out.persistence` içinde bulunması.
* İleride: ArchUnit'in `FreezingArchRule` özelliği, mevcut ihlalleri dondurup sadece yenilerini engellemeye yarar. Yeni bir kural
  eskiden yazılmış kodu kırarsa kullanılabilir.
* **Güncelleme (2026-12-20, [ADR-0065](0065-onizleme-ozellikleri-ve-modern-java.md)):** `VALUE_OBJECTS_HAVE_NO_IDENTITY`: hiçbir sınıf `System.identityHashCode` çağırmaz,
  `IdentityHashMap` kullanmaz (değer nesneleri kimliksiz record'lar; JDK 28'de value class). ArchUnit 1.5.1 önizlemeyle
  derlenmiş sınıf dosyalarını (69.65535) okudu.
* **Güncelleme (2026-12-21, [ADR-0072](0072-kafka-avro-olaylar-bildirim.md)):** iki kural: `KAFKA_LISTENERS_ARE_INBOUND_ADAPTERS` (`@KafkaListener` yalnızca
  `adapter.in.messaging`'de; dinleyici zamanlayıcı ve uygulama olayı gibi bir giriş adapter'ı) ve
  `MESSAGING_STAYS_IN_ITS_ADAPTERS` (Spring Kafka, kafka-clients ve olay şemalarından üretilen sınıflar,
  `com.reservation.events`, yalnızca `adapter.in.messaging` ve `adapter.out.messaging`'de). Üretilen sınıflar servisin
  paketi dışında (`com.reservation.events.<üretici>`), `@AnalyzeClasses(packagesOf = ...)` onları içe almaz; kurallar 29.
