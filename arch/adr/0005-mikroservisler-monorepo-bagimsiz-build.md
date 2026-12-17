---
status: "accepted"
date: 2026-12-14
decision-makers: [proje ekibi]
---

# Sistemi bounded context'lere göre mikroservislere böl; tek depoda bağımsız Gradle build'leri olarak tut

## Bağlam ve Problem

Bilet rezervasyon sistemi; etkinlik kataloğu, rezervasyon, ödeme ve bildirim gibi farklı sorumluluklar içerir.
Bu sorumlulukların farklı ölçeklenme ihtiyaçları ve farklı hata davranışları vardır. Örneğin satış açıldığında
koltuk sorgusu ve tutma işlemi patlar, ödeme sağlayıcısı ise yavaşlayabilir veya çökebilir.

Bu öğreticinin amacı; servisler arası iletişimi (HTTP Interface, Kafka), dağıtık tutarlılığı (saga, outbox),
dayanıklılığı (resilience) ve dağıtık gözlemlenebilirliği öğrenmektir. Bu konular ancak birden fazla süreç
(process) olduğunda gerçek anlamda ortaya çıkar.

İki soru var:

1. Sistem tek bir uygulama mı, modüler bir monolit mi, yoksa mikroservisler mi olmalı?
2. Kod tek bir depoda mı (monorepo) yoksa her servis ayrı depoda mı (polyrepo) tutulmalı? Build nasıl organize edilmeli?

## Karar Etkenleri

* **Öğrenme hedefi:** Dağıtık sistem problemleri gerçek olmalı, simüle edilmemeli.
* **Bağımsızlık:** Her servis tek başına build, test ve dağıtım yapabilmeli.
* **Okuyucu deneyimi:** `git checkout step-XX` ile sistemin tamamı tek seferde görülebilmeli; adımlar arası `git diff` tüm servisleri kapsamalı.
* **Sürüm uyumu:** Ortak catalog ([ADR-0004](0004-surum-yonetimi-version-catalog-ve-bom.md)) kullanılabilmeli.
* **Basitlik:** Tek kişilik bir öğretici projede gereksiz altyapı olmamalı.

## Değerlendirilen Seçenekler

Mimari tarz:

* Klasik monolit
* Modüler monolit (Spring Modulith)
* Mikroservisler

Depo ve build düzeni:

* Polyrepo: her servis ayrı git deposunda
* Monorepo, tek Gradle multi-project build
* Monorepo, bağımsız Gradle build'leri ve kökte bir composite build

## Karar

Seçilen seçenekler: **mikroservisler** (5 servis, [servis haritası](../services.md)) ve
**monorepo içinde bağımsız Gradle build'leri, kökte bir composite build**.

Gerekçe:

* Öğrenme hedeflerinin neredeyse tamamı (ağ hataları, kısmi başarısızlık, eventual consistency, saga, dağıtık trace)
  ancak gerçek süreç sınırlarıyla ortaya çıkar. Modüler monolitte bunlar simüle edilir.
* Servis sınırları DDD bounded context'lerine göre çizildi. Her servis kendi verisine sahip
  (*database per service*) ve tek bir iş yeteneğinden sorumlu.
* Tek depo, öğretici akışının (tag, diff) tüm sistemi kapsamasını ve ortak catalog'un göreli yolla paylaşılmasını sağlar.
* Bağımsız build'ler servis bağımsızlığını **build seviyesinde** zorlar. Bir servis diğerinin sınıflarını derleme
  zamanında göremez, çünkü ortak bir multi-project yapısı yoktur.
* Kökteki composite build bu bağımsızlığı bozmaz. Sadece IDE'de tek pencere ve `./gradlew buildAll` kolaylığı sağlar.

Uygulama kuralları [servis haritasında](../services.md#kurallar) tanımlıdır: veri sahipliği, kod paylaşımı yasağı
(platform-starter hariç), bağımsız build ve bağımsız dağıtım.

### Sonuçlar

* İyi, çünkü servisler arası iletişim, hata ve tutarlılık konuları gerçek koşullarda öğrenilir.
* İyi, çünkü her servis farklı hızda geliştirilebilir. Örneğin payment-service'i hata üretecek şekilde değiştirmek diğerlerini etkilemez.
* İyi, çünkü composite build sayesinde hem `cd inventory-service && ./gradlew build` hem de kökten `./gradlew buildAll` çalışır.
* Kötü, çünkü Fowler'ın "microservice premium" dediği ek maliyetleri öderiz: dağıtık hata ayıklama, eventual consistency,
  daha karmaşık test ve dağıtım. Gerçek bir projede bu boyutta bir sistem için önce modüler monolit önerilirdi.
  Bu maliyeti öğrenme hedefi nedeniyle bilerek kabul ediyoruz.
* Kötü, çünkü Fowler'ın listelediği önkoşulları (hızlı ortam kurulumu, temel izleme, hızlı dağıtım) da kurmamız gerekir.
  Bunları step-02 (Docker Compose), step-06 (gözlemlenebilirlik) ve step-01.21 (CI) karşılayacak.
* Kötü, çünkü her serviste wrapper ve settings gibi tekrarlanan dosyalar olur. Ortak build mantığı ileride
  convention plugin'lerle azaltılabilir.
* Nötr, çünkü monorepo'da servislerin birbirine sıkı bağlanma riski vardır. Kod paylaşımı yasağı ve bağımsız build'ler bunu sınırlar.

### Doğrulama

* Her servis klasörü kendi `settings.gradle.kts` ve `gradlew` dosyasına sahip olmalı ve tek başına build edilebilmeli.
  step-01.21'de CI her servisi ayrı bir job'da, kendi klasöründen build edecek.
* Bir servisin `build.gradle.kts` dosyası başka bir servise bağımlılık (`com.reservation:booking-service` vb.) içermemeli. Code review'da kontrol edilir.
* Bir servisin veritabanı kullanıcısı yalnızca kendi veritabanına yetkili olmalı (step-02).

## Seçeneklerin Artı ve Eksileri

### Klasik monolit

Tek uygulama, tek veritabanı, katmanlara göre paketleme.

* İyi, çünkü en basit modeldir. Yerel transaction ile tutarlılık bedavadır.
* Kötü, çünkü modüller arasında sınır zorlanmaz; zamanla "büyük çamur topu"na (big ball of mud) dönüşme riski vardır.
* Kötü, çünkü bu öğreticinin dağıtık sistem hedeflerinin hiçbirini karşılamaz.

### Modüler monolit (Spring Modulith)

Tek dağıtım birimi, ama her üst seviye paket API'si zorlanan bir modüldür. Spring Modulith 2.0 (Kasım 2025)
Spring Boot 4 üzerine kuruludur. Modüller arası olayları, modül testlerini ve dokümantasyon üretimini destekler.
2026'da birçok ekibin mikroservislerden modüler monolite geri döndüğü yönünde bir eğilim bildirilmektedir.
([JetBrains: Kotlin ve Spring ile modüler monolit](https://blog.jetbrains.com/kotlin/2026/02/building-modular-monoliths-with-kotlin-and-spring/),
[Modular Monolith: A Field Guide](https://medium.com/viascom/the-modular-monolith-a-field-guide-36dcf21a477b),
[DZone: Monolith vs Modulith vs Microservices](https://dzone.com/articles/monolith-vs-modulith-vs-microservices),
[DZone: Spring Modulith olgunluğu](https://dzone.com/articles/spring-modulith-have-we-reached-modularity-maturit),
[dev.to: 2026'da mikroservis ve modüler monolit](https://dev.to/codewithamrendra/microservices-vs-modular-monolith-in-2026-which-architecture-actually-scales-1iie))

* İyi, çünkü güçlü modül sınırlarını dağıtık sistem maliyeti olmadan verir. Gerçek projelerde çoğu zaman en doğru başlangıçtır.
* İyi, çünkü modüller ileride servis olarak çıkarılmaya uygun tasarlanır.
* Kötü, çünkü ağ hatası, kısmi başarısızlık, servisler arası retry, circuit breaker ve dağıtık trace gerçek olarak yaşanmaz.
* Nötr, çünkü bir modülü bağımsız ölçekleme ihtiyacı doğduğunda o modülü servis olarak çıkarmak yaygın bir yoldur.
  Bu öğreticide bu yol bilinçli olarak atlanmıştır.

Not: "Mikroservislerden geri dönüş" eğilimini destekleyen istatistiklerin bir kısmı (ör. sosyal medyada paylaşılan
anket yüzdeleri) birincil kaynaktan doğrulanamamıştır. Kaynaklar çoğunlukla uygulayıcı görüşleridir.

### Mikroservisler

Her biri bağımsız dağıtılan, kendi verisine sahip küçük servisler.
([Fowler: Microservice Premium](https://martinfowler.com/bliki/MicroservicePremium.html),
[Fowler: Microservice Prerequisites](https://martinfowler.com/bliki/MicroservicePrerequisites.html),
[Fowler: MonolithFirst](https://www.martinfowler.com/bliki/MonolithFirst.html),
[Tilkov: Don't start with a monolith](https://www.martinfowler.com/articles/dont-start-monolith.html),
[microservices.io: Database per service](https://microservices.io/patterns/data/database-per-service),
[Microsoft: Data sovereignty per microservice](https://learn.microsoft.com/en-us/dotnet/architecture/microservices/architect-microservice-container-applications/data-sovereignty-per-microservice))

* İyi, çünkü bağımsız dağıtım, bağımsız ölçekleme ve hata izolasyonu sağlar.
* İyi, çünkü her bounded context kendi teknolojisini ve veri modelini seçebilir.
* Kötü, çünkü servisleri kapsayan iş işlemleri zordur. Dağıtık transaction'dan kaçınılır; saga ve outbox gerekir.
* Kötü, çünkü servisler arası sorgular için API composition veya CQRS gerekir.
* Kötü, çünkü izleme, otomatik dağıtım ve hızlı ortam kurulumu önkoşuldur. Bu yetkinlikler yoksa mikroservis
  önerilmez (Fowler). Fowler'a göre başarılı mikroservis hikâyelerinin neredeyse tamamı, çok büyüyüp bölünen bir monolitle başlamıştır.
* Nötr, çünkü Microsoft rehberine göre bir bounded context bir veya birkaç servise karşılık gelebilir. Bounded context
  dağıtık olmak zorunda değildir, monolit içinde mantıksal bir sınır da olabilir.

### Polyrepo

Her servis ayrı bir git deposunda.
([Sourcegraph: Monorepo vs Polyrepo](https://sourcegraph.com/blog/monorepo-vs-polyrepo),
[GitHub Well-Architected: depo stratejisi](https://wellarchitected.github.com/library/architecture/recommendations/scaling-git-repositories/repository-architecture-strategy),
[Buildkite: monorepo veya polyrepo](https://buildkite.com/blog/monorepo-polyrepo-choosing))

* İyi, çünkü sahiplik ve erişim yetkileri nettir. Bağımsız dağıtım doğal olarak zorlanır.
* Kötü, çünkü servisleri kapsayan bir değişiklik birden fazla depoda koordineli PR gerektirir.
* Kötü, çünkü bu öğreticinin "tek tag ile tüm sistem" akışı bozulur. Ortak catalog için yayınlama altyapısı gerekir.
* Kötü, çünkü servis sayısı arttıkça keşfedilebilirlik azalır, hangi kodun nerede olduğunu bulmak zorlaşır.

### Monorepo, tek Gradle multi-project build

Kökte tek `settings.gradle.kts`, servisler `include("inventory-service")` ile alt proje.

* İyi, çünkü ortak yapılandırma kolaydır ve tek wrapper vardır.
* Kötü, çünkü bir servis başka bir servise `implementation(project(":booking-service"))` ile kolayca bağımlı olabilir.
  Sıkı bağlanmayı build zorlamaz, sadece disiplin engeller.
* Kötü, çünkü servisler tek başına build edilemez. Bir servis ileride ayrı bir depoya taşınmak istenirse ayrıştırmak gerekir.

### Monorepo, bağımsız build'ler ve composite build

Her servis tam bağımsız bir Gradle build'i. Kökte `includeBuild(...)` ile bir composite build.
Gradle'a göre composite build, başka build'leri içeren bir build'dir. Included build'ler birbirinden yalıtılmıştır,
ama composite build onların görevlerine bağımlılık tanımlayabilir.
([Gradle: Composite Builds](https://docs.gradle.org/current/userguide/composite_builds.html),
[Gradle: composite build örneği](https://docs.gradle.org/current/samples/sample_composite_builds_basics.html),
[Introducing Composite Builds](https://blog.gradle.org/introducing-composite-builds))

* İyi, çünkü bağımsızlık build seviyesinde zorlanır. Her servis ayrı bir depoya kopyalanınca da çalışır
  (ortak catalog yolu hariç, bkz. ADR-0004).
* İyi, çünkü IDE'de tek pencere ve kökten toplu görevler (`buildAll`, `cleanAll`) sağlar.
* Kötü, çünkü wrapper ve settings dosyaları her serviste tekrar eder.
* Nötr, çünkü included build'lerin `rootProject.name` değerleri benzersiz olmalıdır; servis adları bunu doğal olarak sağlar.

## Ek Bilgiler

* Servis sınırları, sorumluluklar, context map ve port haritası: [arch/services.md](../services.md).
* Kaynaklara göre monorepo bir **depolama** kararıdır, dağıtım kararı değildir. Monorepo'daki servisler yine bağımsız dağıtılabilir.
* İlgili ADR'ler: [ADR-0002](0002-build-araci-gradle-kotlin-dsl.md), [ADR-0004](0004-surum-yonetimi-version-catalog-ve-bom.md),
  ADR-0022 (PostgreSQL ve servis başına veritabanı, step-02), [ADR-0013](0013-jwt-dogrulama-gateway-ve-her-servis.md) (platform-starter).
* **Güncelleme (step-04.6, [ADR-0034](0034-genel-rezervasyon-modeli.md)):** proje genel bir rezervasyon sistemine
  dönüştü. Eski event-service step-04.7'de **inventory-service** oldu (kaynak, etkinlik, üç ayırma türünün tutması;
  ADR-0035); servis sayısı değişmedi.
