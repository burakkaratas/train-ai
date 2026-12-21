---
status: "accepted"
date: 2026-12-14
decision-makers: [proje ekibi]
---

# Platform olarak Java 25 (LTS) ve Spring Boot 4.2 kullan, sanal thread'leri aç

## Bağlam ve Problem

Servislerin çalışacağı Java sürümünü ve uygulama çatısını (framework) seçmeliyiz.
Bu, sonraki her kararı etkiler: Hibernate, Kafka, Redis istemcileri, test araçları ve gözlemlenebilirlik
desteği büyük ölçüde çatıdan gelir. Projenin amacı **güncel teknolojileri öğrenmek** olduğundan
seçim yeni özellikleri kullanmaya izin vermeli, aynı zamanda en az 1 yıl desteklenmelidir.

Hangi Java sürümü ve hangi çatı/sürüm kullanılmalı? Eşzamanlılık modeli ne olmalı?

## Karar Etkenleri

* **Destek süresi:** Ücretsiz güvenlik güncellemeleri en az öğretici boyunca sürmeli.
* **Yeni özellikler:** Öğrenme değeri (Java 25 JEP'leri, Spring Framework 7 yenilikleri).
* **Ekosistem:** Kafka, Redis, JPA, Resilience4j, OpenTelemetry, Testcontainers ile olgun entegrasyon.
* **Sektörde yaygınlık:** Öğrenilenlerin işe aktarılabilirliği.
* **Eşzamanlılık:** Çok sayıda servis çağrısı ve I/O beklemesi (ödeme, Redis, Kafka) olacak.

## Değerlendirilen Seçenekler

Java sürümü:

* Java 21 (LTS)
* Java 25 (LTS)
* Java 27 (en güncel, LTS değil)

Çatı:

* Spring Boot 3.5
* Spring Boot 4.0 / 4.1
* Spring Boot 4.2
* Quarkus
* Micronaut

Eşzamanlılık:

* Platform thread havuzu (klasik)
* Sanal thread'ler (`spring.threads.virtual.enabled=true`)
* Reaktif programlama (WebFlux)

## Karar

Seçilen seçenekler: **Java 25 (LTS)**, **Spring Boot 4.2.0** ve **sanal thread'ler**.

Gerekçe:

* Java 25 en güncel LTS sürümdür. Temurin ile en az Eylül 2033'e kadar destek alır. Java 21'e göre
  Scoped Values, Flexible Constructor Bodies, Compact Source Files, Module Import Declarations gibi
  final özellikleri ve pinning'siz `synchronized` (JEP 491) sunar.
* Spring Boot 4.2, 4.x serisinin en güncel sürümüdür (GA: 19 Kasım 2026). Spring Framework 7.1 üzerine kuruludur.
  4.0 serisinin OSS desteği 31 Aralık 2026'da bitiyor, 3.5'inki ise 30 Haziran 2026'da bitti.
* Sanal thread'ler, reaktif programlamanın karmaşıklığı olmadan I/O ağırlıklı yükte yüksek eşzamanlılık sağlar.
  Karar öncesi yapılan geçici bir ölçümde (16 çekirdek), 1 saniye bekleyen 10.000 görev 200 thread'lik havuzda
  **50 sn**, sanal thread ile **1 sn** sürdü. `synchronized` içinde beklendiğinde de süre 1 sn'de kaldı (JEP 491).
  Gerçek servis üzerindeki ölçüm step-04'te Gatling yük testiyle yapılacaktır.

Uygulama kuralları:

* Gradle toolchain ile `JavaLanguageVersion.of(25)`. Derleme JAVA_HOME'a bağlı değildir.
* Boot 4'ün modüler starter'ları kullanılır (`spring-boot-starter-webmvc`, `spring-boot-starter-webmvc-test`).
  Eski toplu starter'lar (`spring-boot-starter-web`) kullanılmaz.
* `RestTemplate` ve `TestRestTemplate` kullanılmaz (Framework 7.1'de deprecated). Yerine `RestClient` ve `RestTestClient` kullanılır.
* Her pakette JSpecify `@NullMarked` bulunur. null olabilecek yerler `@Nullable` ile işaretlenir.
* JVM'de Compact Object Headers (`-XX:+UseCompactObjectHeaders`, JEP 519) açılır.

### Sonuçlar

* İyi, çünkü en uzun destek süresine sahip kombinasyondur (Java 25 LTS ve en yeni Boot serisi).
* İyi, çünkü sanal thread ile bloklayan, okunması kolay kod yazıp yüksek eşzamanlılık elde ederiz.
* İyi, çünkü HTTP Interface grupları, API versiyonlama, yerleşik `@Retryable` ve JSpecify gibi Framework 7
  yenilikleri doğrudan kullanılabilir (step-05 ve step-07).
* Kötü, çünkü Boot 4 yenidir. İnternetteki örneklerin çoğu Boot 3 içindir. Starter isimleri, Jackson 3 paket
  adı (`tools.jackson`) ve test yardımcıları farklıdır, eski örnekler doğrudan çalışmayabilir.
* Kötü, çünkü bazı üçüncü taraf kütüphaneler Boot 4 / Jackson 3 desteğini geç yayınlayabilir.
  Her yeni kütüphanede uyumluluk ayrıca kontrol edilecektir.
* Kötü, çünkü sanal thread'ler sihirli değildir. Bağlantı havuzu (HikariCP) ve ThreadLocal kullanımı darboğaz olabilir.
  Native (JNI/FFM) çağrılarda pinning hâlâ vardır. Yük testinde (step-04) gözlenecektir.
* Kötü, çünkü Quarkus ve Micronaut'a göre başlangıç süresi ve bellek kullanımı daha yüksektir. Bu proje için kabul edilebilir.

### Doğrulama

* `InventoryServiceApplicationTest.runsOnJava25` testi çalışma zamanının Java 25 olduğunu doğrular.
* `InventoryServiceApplicationTest.requestsAreHandledOnVirtualThreads` testi isteklerin sanal thread'de işlendiğini doğrular.
* Spring Boot 4.2.x yamaları step-01.22'de kurulacak Dependabot ile takip edilir.

## Seçeneklerin Artı ve Eksileri

### Java 21 (LTS)

Eylül 2023 LTS. Oracle Premier desteği Eylül 2028'e kadar sürer.
([Oracle Java SE Support Roadmap](https://www.oracle.com/java/technologies/java-se-support-roadmap.html))

* İyi, çünkü en yaygın kullanılan modern LTS sürümdür. Kütüphane uyumluluğu en yüksektir.
* İyi, çünkü sanal thread'ler (JEP 444) zaten final durumdadır.
* Kötü, çünkü `synchronized` içinde bloklanan sanal thread taşıyıcıya pinlenir. Bu sorun JDK 24'te (JEP 491) çözüldü.
* Kötü, çünkü Scoped Values, Flexible Constructor Bodies ve Compact Source Files bu sürümde yoktur veya preview'dır.
* Kötü, çünkü Oracle JDK 21 güncellemeleri Ekim 2026'dan itibaren OTN lisansına geçmiştir. Oracle, izin verici lisansta
  kalmak isteyenlere JDK 25'e geçmeyi önerir (OpenJDK dağıtımları için bu kısıt yoktur).

### Java 25 (LTS)

16 Eylül 2025'te 18 JEP ile yayınlandı. Oracle Premier desteği Eylül 2030'a, Extended desteği Eylül 2033'e kadar sürer.
Temurin 25 en az Eylül 2033'e kadar desteklenir.
([OpenJDK: JDK 21'den bu yana JEP'ler](https://openjdk.org/projects/jdk/25/jeps-since-jdk-21),
[InfoQ: Java 25 yayınlandı](https://www.infoq.com/news/2025/09/java25-released),
[Oracle JDK 25 değişiklikleri](https://docs.oracle.com/en/java/javase/25/migrate/significant-changes-jdk-25.html),
[Adoptium destek takvimi](https://adoptium.net/support),
[endoflife.date: Temurin](https://endoflife.date/eclipse-temurin))

* İyi, çünkü JEP 506 (Scoped Values), 511 (Module Import), 512 (Compact Source Files), 513 (Flexible Constructor Bodies)
  final, JEP 519 (Compact Object Headers) ürün özelliği durumundadır.
* İyi, çünkü JEP 491 ile `synchronized` kaynaklı pinning büyük ölçüde ortadan kalktı.
* İyi, çünkü Gradle 9.1+ ve Spring Boot 4 tarafından tam desteklenir.
* Kötü, çünkü bazı özellikler hâlâ preview'dır (Stable Values, Structured Concurrency). Öğreticide preview özellik kullanılmayacaktır.

### Java 27 (LTS değil)

Eylül 2026'da yayınlanan güncel sürüm. Bir sonraki LTS Java 29'dur (Eylül 2027).

* İyi, çünkü en yeni özellikleri içerir.
* Kötü, çünkü LTS değildir. Yalnızca 6 ay güncelleme alır, sonra 28'e geçmek gerekir.
* Kötü, çünkü kütüphane ve araç desteği (ör. bytecode işleyen araçlar, JaCoCo, PIT) gecikebilir.

### Spring Boot 3.5

* İyi, çünkü internetteki örneklerin ve kütüphane desteğinin büyük kısmı 3.x içindir.
* Kötü, çünkü OSS desteği 30 Haziran 2026'da bitti (son OSS sürümü 3.5.16). Yalnızca ticari destek var.
  ([endoflife.date](https://endoflife.date/spring-boot), [Spring destek politikası](https://spring.io/blog/2025/02/13/support-policy-updates))
* Kötü, çünkü Framework 7 yeniliklerini (HTTP Interface grupları, API versiyonlama, `@Retryable`, JSpecify) içermez.

### Spring Boot 4.0 / 4.1

Boot 4.0 (Kasım 2025) büyük kırılımları getirdi: modülerleşmiş auto-configuration, Jackson 3, JSpecify,
API versiyonlama, HTTP Service Client'lar. 4.1 Haziran 2026'da yayınlandı.
([Spring Boot 4.0 sürüm notları](https://github.com/spring-projects/spring-boot/wiki/Spring-Boot-4.0-Release-Notes),
[InfoQ: Spring 7 ve Boot 4](https://www.infoq.com/news/2025/11/spring-7-spring-boot-4),
[JetBrains: Spring Boot 4](https://blog.jetbrains.com/idea/2025/11/spring-boot-4/),
[Dan Vega: Boot 4.0 ve 4.1](https://www.danvega.dev/blog/2025/11/24/spring-boot-4-is-here))

* İyi, çünkü Boot 4'ün temel yeniliklerini içerir.
* Kötü, çünkü 4.0'ın OSS desteği 31 Aralık 2026'da, 4.1'inki Temmuz 2027'de biter.
  ([HeroDevs: Boot 4.0 EOL](https://www.herodevs.com/blog-posts/spring-boot-4-0-end-of-life))

### Spring Boot 4.2

GA 19 Kasım 2026. Spring Framework 7.1, Spring Security 7.2, Spring Data 2026.1 üzerine kuruludur.
Yenilikler arasında `RestTemplate`'in deprecated olması (Framework 8'de kaldırılacak), Spring MVC için
RFC 9457 hata yönetiminin kolay etkinleştirilmesi, AMQP 1.0 desteği, Kafka kapatma seçenekleri ve
çalıştırılabilir jar'da daha hızlı sınıf arama var.
([Boot 4.2 sürüm notları](https://github.com/spring-projects/spring-boot/wiki/Spring-Boot-4.2-Release-Notes),
[marmo.dev: Boot 4.2 ve Framework 7.1](https://www.marmo.dev/spring-boot-4-2/),
[4.1 → 4.2 yükseltme listesi](https://ankurm.com/spring-boot-4-2-spring-framework-7-1-upgrade-checklist/),
[tecadmin: Boot 4.2](https://tecadmin.net/software/spring-boot/4-2/))

* İyi, çünkü en güncel sürümdür ve en uzun OSS desteğine sahiptir (Aralık 2027).
* İyi, çünkü Framework 7.1'in hata yönetimi kolaylığı step-01.17 (ProblemDetail) için doğrudan işimize yarar.
* Kötü, çünkü bir aylık yeni bir sürümdür. 4.2.0'da hatalar çıkabilir, yamalar takip edilmelidir.

### Quarkus

Red Hat'in Kubernetes ve native-image odaklı çatısı.
([2026 karşılaştırma, dev.to](https://dev.to/johalputt/java-frameworks-2026-spring-boot-4-vs-quarkus-310-vs-micronaut-45-141j),
[HackerNoon 2026 karşılaştırması](https://hackernoon.com/micronaut-vs-quarkus-vs-spring-the-2026-java-framework-shootout),
[JavaCodeGeeks 2026](https://www.javacodegeeks.com/2025/12/spring-boot-vs-quarkus-vs-micronaut-the-ultimate-2026-showdown.html))

* İyi, çünkü başlangıç süresi ve bellek kullanımı düşüktür. Bir ölçümde native modda yaklaşık 70 MB RSS kullanmıştır (Spring Boot native için bu değer yaklaşık 149 MB).
* İyi, çünkü dev mode ve canlı yeniden yükleme deneyimi güçlüdür.
* Kötü, çünkü ekosistemi ve topluluğu Spring'den küçüktür. Sektörde Spring kadar yaygın değildir.
* Kötü, çünkü bu öğreticinin hedef kitlesi Spring ekosistemini öğrenmek istemektedir.

### Micronaut

Derleme zamanı bağımlılık enjeksiyonu yapan çatı.

* İyi, çünkü JVM modunda başlangıç süresi en düşük olan çatıdır (bir ölçümde Micronaut ~0.65 sn, Quarkus ~1.15 sn, Spring Boot ~1.9 sn).
* Kötü, çünkü ekosistemi ve üçüncü taraf eklentileri sınırlıdır.
* Kötü, çünkü Spring Boot ve Quarkus'taki gibi bir canlı yeniden yükleme yoktur.

Not: Karşılaştırmalardaki sayılar farklı sürümler ve farklı ortamlarda ölçülmüştür, yalnızca fikir vermek içindir.
Bir ölçümde Spring Boot 4'ün CRUD verimi (throughput) diğer ikisinden yüksek, bellek kullanımı ise daha fazla çıkmıştır.

### Platform thread havuzu

* İyi, çünkü en bilinen ve en öngörülebilir modeldir.
* Kötü, çünkü her bekleyen istek bir işletim sistemi thread'ini tutar. Ölçümde 200 thread ile 10.000 eşzamanlı bekleme 50 sn sürdü.

### Sanal thread'ler

`spring.threads.virtual.enabled=true` Spring Boot 3.2'den beri vardır. Boot dokümantasyonu Java 24+ kullanılmasını önerir.
([JEP 491](https://openjdk.org/jeps/491),
[InfoQ: JDK 24 sonrası sanal thread'ler](https://infoq.com/articles/virtual-threads-after-jdk24),
[Dan Vega: pinning'siz sanal thread'ler](https://www.danvega.dev/blog/jdk-24-virtual-threads-without-pinning),
[Spring Boot'ta güvenli kullanım](https://levelup.gitconnected.com/how-to-run-java-virtual-threads-safely-in-spring-boot-pinning-pool-limits-and-backpressure-268669a9e820))

* İyi, çünkü bloklayan kod yazılır, ama bekleme sırasında taşıyıcı thread serbest kalır.
* Kötü, çünkü bağlantı havuzu gibi sınırlı kaynaklar yeni darboğaz olur. Bir yük testinde HikariCP ağırlıklı
  senaryoda JEP 491'in belirgin kazanç sağlamadığı görülmüştür.
  ([G. Piazzolla: Java 24 ile ölçek testi](https://gaetanopiazzolla.github.io/java/2025/06/18/virtualthreads-java24.html))
* Kötü, çünkü özelliğin açılması, çatının her yerinin sanal thread ile doğru davranacağı anlamına gelmez.
  ([spring-boot#38883](https://github.com/spring-projects/spring-boot/issues/38883))

### Reaktif programlama (WebFlux)

* İyi, çünkü backpressure ve akış (streaming) senaryolarında güçlüdür.
* Kötü, çünkü öğrenme eğrisi diktir. Hata ayıklama ve stack trace okumak zordur. JPA/Hibernate bloklayan bir API'dir.
* Kötü, çünkü sanal thread'lerle bu projenin I/O ihtiyacı daha basit biçimde karşılanır.

## Ek Bilgiler

* Java 25 özelliklerinin projede hangi adımda kullanılacağı: [step-01.3](../steps/step-01.3.md#java-yenilikleri-projede-ileride-nerede-kullanılacak).
* Bir sonraki LTS olan Java 29 (Eylül 2027) çıktığında bu karar yeniden değerlendirilecektir.
* İlgili ADR'ler: [ADR-0002](0002-build-araci-gradle-kotlin-dsl.md) (Gradle toolchain), ADR-0004 (sürüm yönetimi).
* **Güncelleme (2026-12-20, [ADR-0065](0065-onizleme-ozellikleri-ve-modern-java.md)):** "öğreticide preview özellik kullanılmayacaktır" cümlesi değişti: ADR-0000'ın "Modern
  Java, adıyla" kuralıyla önizleme özellikleri bütün projelerde açıktır (`--enable-preview` build-logic'ten; Structured
  Concurrency JEP 505, Stable Values JEP 502, ilkel pattern'ler JEP 507 gerçek kodda). Önizleme API'si sürümle değişir;
  Java 25'te kaldıkça sabittir, JDK 29 (LTS) geçişinde önizleme kullanan dosyalar ADR-0065'te listelidir.
* **Güncelleme (2026-12-20, [ADR-0065](0065-onizleme-ozellikleri-ve-modern-java.md)):** "öğreticide preview özellik kullanılmayacaktır" cümlesi değişti: ADR-0000'ın "Modern
  Java, adıyla" kuralıyla önizleme özellikleri bütün projelerde açıktır (`--enable-preview` build-logic'ten; Structured
  Concurrency JEP 505, Stable Values JEP 502, ilkel pattern'ler JEP 507 gerçek kodda). Önizleme API'si sürümle değişir;
  Java 25'te kaldıkça sabittir, JDK 29 (LTS) geçişinde önizleme kullanan dosyalar ADR-0065'te listelidir.
