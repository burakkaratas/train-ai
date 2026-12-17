---
status: "accepted"
date: 2026-12-14
decision-makers: [proje ekibi]
---

# Bağımlılık sürümlerini ortak bir version catalog ve Spring Boot BOM (platform) ile yönet

## Bağlam ve Problem

Projede 5 servis ve bir ortak starter olacak, her biri ayrı bir Gradle build'i ([ADR-0002](0002-build-araci-gradle-kotlin-dsl.md)).
Her build onlarca bağımlılık kullanacak: Spring Boot starter'ları, ArchUnit, springdoc, Resilience4j, Testcontainers, Gatling...

step-01.3'te sürümler `build.gradle.kts` içine sabit yazıldı (`version "4.2.0"`). Bu yöntem 6 projeye
yayıldığında şu sorunlar çıkar:

* Bir yükseltme için 6 dosyayı ayrı ayrı değiştirmek gerekir. Biri unutulursa servisler farklı sürümlerle çalışır
  (*version drift*). Örneğin booking-service ile payment-service farklı Jackson sürümleriyle JSON üretir.
* Spring Boot'un zaten uyumlu hale getirdiği yüzlerce kütüphane sürümü (BOM) ile bizim yazdıklarımız çakışabilir.

Ayrıca bir deney yaptık: Spring Boot 4.2 Gradle eklentisi tek başına bağımlılık sürümlerini **yönetmez**.
BOM açıkça bağlanmazsa `spring-boot-starter-webmvc:` sürümsüz kalır ve build kırılır.

Sürümleri nerede tanımlamalı, Spring Boot BOM'unu nasıl içe aktarmalıyız?

## Karar Etkenleri

* **Tek doğruluk kaynağı:** Bir sürüm tek yerde değişmeli.
* **Bağımsız build'ler:** Her servis yine tek başına build edilebilmeli.
* **BOM uyumu:** Spring'in test edip uyumlu hale getirdiği sürüm kümesi bozulmamalı.
* **Otomatik güncelleme:** Dependabot veya Renovate sürümleri bulup PR açabilmeli (step-01.22).
* **Tip güvenliği ve IDE desteği:** Yanlış yazılan bağımlılık adı build öncesinde fark edilmeli.
* **Build hızı.**

## Değerlendirilen Seçenekler

Sürümlerin tanımlandığı yer:

* Build dosyalarına sabit yazmak (mevcut durum)
* `gradle.properties` değişkenleri
* `buildSrc` içinde Kotlin sabitleri
* Her projede ayrı version catalog
* Depo kökünde **tek bir ortak version catalog** dosyası
* Yayınlanmış (published) version catalog artifact'i

BOM'un içe aktarılması:

* `io.spring.dependency-management` eklentisi
* Gradle `platform()`
* Gradle `enforcedPlatform()`

## Karar

Seçilen seçenekler: depo kökünde **ortak version catalog** (`gradle/libs.versions.toml`) ve
Spring Boot BOM'unun **Gradle `platform()`** ile içe aktarılması.

Gerekçe:

* Catalog, Gradle'ın yerleşik ve önerilen merkezi bağımlılık tanımlama yöntemidir. Kotlin DSL'de tip güvenli
  erişim (`libs.spring.boot.starter.webmvc`) sağlar. Dependabot (2023'ten beri) ve Renovate tarafından desteklenir.
* Tüm projeler aynı depoda olduğu için ortak dosya, her build'in `settings.gradle.kts` dosyasında
  `from(files("../gradle/libs.versions.toml"))` ile içe aktarılabilir. Gradle dokümantasyonu aynı depodaki
  build'ler için bu yolu tarif eder. Yayınlama altyapısı gerekmez.
* `platform()`, Spring Boot dokümantasyonunun belirttiği iki yoldan biridir ve büyük olasılıkla daha hızlı build sağlar.
  Ayrıca kütüphane projelerinde (platform-starter, step-01.14 ile açıldı) de aynı şekilde çalışır. Spring Boot eklentisini
  uygulamayan bir kütüphane de BOM'u kullanabilir.

Uygulama kuralları:

* BOM'un yönettiği kütüphanelere catalog'da **sürüm yazılmaz**; sürümü BOM belirler.
* BOM dışındaki her kütüphanenin sürümü `[versions]` bölümünde tanımlanır.
* Eklentiler `[plugins]` bölümünde tanımlanır ve `alias(libs.plugins.xxx)` ile kullanılır.
* Depolar `settings.gradle.kts` içinde merkezi olarak tanımlanır (`RepositoriesMode.FAIL_ON_PROJECT_REPOS`).
* Bir BOM sürümü bilinçli olarak ezilecekse (ör. bir güvenlik yaması), catalog'a açık sürümle eklenir ve
  yorum satırında nedeni ve ilgili CVE yazılır.

### Sonuçlar

* İyi, çünkü Spring Boot yükseltmesi tek satırlık bir değişikliktir: `spring-boot = "4.2.x"`.
  Eklenti ve BOM aynı `version.ref`'i kullandığı için birlikte güncellenir.
* İyi, çünkü yanlış yazılan bir catalog erişimcisi IDE'de ve derleme sırasında hata verir.
* İyi, çünkü `bundles` ile sık birlikte kullanılan bağımlılıklar tek satırda eklenir.
* Kötü, çünkü servisler sürüm seviyesinde birbirine bağlanır. Bir servis farklı bir sürüm isterse,
  kendi build dosyasında catalog dışı bir istisna yazmak gerekir. Bunu bilinçli bir takas olarak kabul ediyoruz:
  sürüm uyumu, servis bağımsızlığından daha değerli.
* Kötü, çünkü servisler ileride ayrı depolara taşınırsa göreli yol (`../gradle/`) çalışmaz. O zaman
  yayınlanmış catalog seçeneğine geçilir (bkz. aşağıda).
* Kötü, çünkü `platform()` ile Spring Boot'un sürüm özellikleri (ör. `jackson.version`) kullanılamaz.
  Ezme işlemleri Gradle'ın kendi mekanizmalarıyla yapılır.
* Nötr, çünkü `platform()` sürümleri "öneri" olarak uygular. Grafikte başka bir bağımlılık daha yüksek bir sürüm
  isterse o kazanır. Bunu `dependencyInsight` ile izleyeceğiz.

### Doğrulama

* `build.gradle.kts` dosyalarında `version "..."` veya `"grup:ad:sürüm"` biçiminde sabit sürüm bulunmamalıdır.
  Code review'da kontrol edilir.
* `FAIL_ON_PROJECT_REPOS` sayesinde build dosyasına `repositories {}` eklenirse build kırılır.
* `.\gradlew.bat dependencyInsight --dependency <ad>` ile bir sürümün nereden geldiği görülebilir.

## Seçeneklerin Artı ve Eksileri

### Build dosyalarına sabit yazmak

* İyi, çünkü en basit yöntemdir; her şey tek dosyada görünür.
* Kötü, çünkü 6 projede tekrar eder, sürüm kayması kaçınılmazdır.

### `gradle.properties` değişkenleri

`springBootVersion=4.2.0` gibi özellikler tanımlayıp build dosyasında okumak.

* İyi, çünkü Gradle'ın eski ve bilinen bir yöntemidir.
* Kötü, çünkü tip güvenliği yoktur; bağımlılık koordinatları yine build dosyasında string olarak yazılır.
* Kötü, çünkü eklenti sürümleri için `pluginManagement` içinde ayrıca okunmaları gerekir.

### `buildSrc` içinde Kotlin sabitleri

`object Versions { const val springBoot = "4.2.0" }` gibi.

* İyi, çünkü tip güvenlidir ve IDE desteği vardır.
* Kötü, çünkü `buildSrc` içindeki her değişiklik tüm build'in yeniden derlenmesine yol açar (yavaş).
* Kötü, çünkü Dependabot ve Renovate bu sabitleri güvenilir biçimde güncelleyemez.
* Kötü, çünkü Gradle artık bu amaç için version catalog'u önerir.

### Her projede ayrı version catalog

Her servisin kendi `gradle/libs.versions.toml` dosyası (Gradle'ın varsayılan konumu).
([Gradle: Version Catalogs](https://docs.gradle.org/current/userguide/version_catalogs.html))

* İyi, çünkü servisler tamamen bağımsızdır; ayrı depolara taşınmaları kolaydır.
* Kötü, çünkü 6 dosya elle senkron tutulur. Aynı sürüm kayması sorunu yaşanır.
* Nötr, çünkü Dependabot her dosya için ayrı PR açar. Gürültülü ama yönetilebilir.

### Depo kökünde tek bir ortak version catalog

`from(files("../gradle/libs.versions.toml"))`. Gradle dokümantasyonu bu yöntemi aynı depodaki build'lerde
(ör. `buildSrc`, included build) catalog paylaşmak için tarif eder.
([Gradle: Version Catalogs](https://docs.gradle.org/current/userguide/version_catalogs.html),
[Gradle forum: catalog paylaşımı](https://discuss.gradle.org/t/share-version-catalogs-across-applications/45391))

* İyi, çünkü tek doğruluk kaynağıdır ve ek altyapı gerektirmez.
* İyi, çünkü Renovate `gradle/` klasöründeki `.toml` dosyalarını varsayılan olarak tanır.
  ([Renovate: Java/Gradle](https://docs.renovatebot.com/java))
* Kötü, çünkü yalnızca aynı depoda çalışır.
* Nötr, çünkü Dependabot'un bu dosyayı nasıl bulacağı step-01.22'de ayrıca doğrulanacaktır.
  ([GitHub changelog: Dependabot ve version catalog](https://github.blog/changelog/2023-03-13-dependabot-version-updates-keeps-gradle-version-catalogs-up-to-date/))

### Yayınlanmış version catalog artifact'i

`version-catalog` ve `maven-publish` eklentileri ile catalog bir Maven artifact'i olarak yayınlanır.
Diğer build'ler onu `from("com.reservation:catalog:1.0")` ile tüketir.
([Gradle: Version Catalog Plugin](https://docs.gradle.org/current/userguide/version_catalog_plugin.html),
[ProAndroidDev: ortak catalog](https://proandroiddev.com/scaling-dependency-management-the-shared-version-catalog-0ababee8f7d6))

* İyi, çünkü ayrı depolardaki build'lerde de çalışır. Catalog'un kendisi sürümlenir.
* Kötü, çünkü yayınlama altyapısı (Maven deposu) ve catalog'un kendi sürüm döngüsü gerekir.
* Nötr, çünkü servisler ayrı depolara taşınırsa bu seçeneğe geçilecektir.

### `io.spring.dependency-management` eklentisi

Maven'a benzer bağımlılık yönetimi sağlayan Spring eklentisi. Spring Boot BOM'unu otomatik içe aktarır.
([Spring Boot 4.2: Managing Dependencies](https://docs.spring.io/spring-boot/4.2/gradle-plugin/managing-dependencies.html),
[eklenti dokümantasyonu](https://docs.spring.io/dependency-management-plugin/docs/current/reference/html/))

* İyi, çünkü BOM sürüm özelliklerini ezmeye izin verir. Örneğin `ext["jackson.version"] = "..."` ile bir kütüphanenin tüm modülleri birlikte değişir.
* İyi, çünkü start.spring.io'nun ürettiği projelerde ve internetteki örneklerin çoğunda bu yöntem kullanılır.
* Kötü, çünkü Spring Boot dokümantasyonuna göre Gradle'ın yerleşik desteği büyük olasılıkla daha hızlı build sağlar.
* Kötü, çünkü Gradle'ın kendi çözümleme modelinin üzerine ek bir katman koyar. Aynı bağımlılığı birden fazla BOM
  yönetiyorsa son BOM kazanır; davranışı Gradle'ın `dependencyInsight` çıktısıyla her zaman örtüşmez.
* Nötr, çünkü topluluk forumlarında bu eklentinin Gradle'da yerleşik BOM desteği olmadığı dönemden kaldığı söylenir.
  Ancak resmi Spring dokümantasyonu hâlâ desteklenen bir seçenek olarak sunar.
  ([Gradle forum](https://discuss.gradle.org/t/migrate-maven-bom-to-gradle/46023))

### Gradle `platform()`

BOM sürümlerini **öneri** olarak uygular. Grafikte başka bir bağımlılık daha yüksek bir sürüm isterse o seçilir.
([Gradle: Platforms](https://docs.gradle.org/current/userguide/platforms.html))

* İyi, çünkü Gradle'ın yerleşik mekanizmasıdır. Ek eklenti yoktur, version catalog ile doğrudan çalışır.
* İyi, çünkü kütüphane projelerinde önerilen yöntemdir. Tüketicinin sürüm seçimini zorla ezmez.
* Kötü, çünkü bir geçişli bağımlılık daha yüksek bir sürüm isterse BOM'un sürümü sessizce aşılabilir.

### Gradle `enforcedPlatform()`

BOM'daki her sürümü `strictly` kısıtına çevirir. Grafikteki hiçbir bağımlılık bu sürümlerin ötesine geçemez.

* İyi, çünkü sürüm kümesi kesin biçimde sabitlenir.
* Kötü, çünkü bir güvenlik yaması için tek bir kütüphaneyi yükseltmek zorlaşır.
* Kötü, çünkü kütüphane projelerinde kullanılırsa tüketicilere de zorla yayılır. Topluluk "son çare" olarak görür.
  Gradle, tek bir modülü kontrol etmek için `enforcedPlatform` yerine o bağımlılıkta `strictly` kullanmayı önerir.

## Ek Bilgiler

* **Güvenlik notu:** Gradle 9.9.x yamaları, version catalog değerlerinin üretilen erişimcilerde kod olarak
  çalıştırılabildiği bir açığı kapattı. Bu, catalog dosyasının da kod gibi gözden geçirilmesi gerektiğini gösterir.
  ([Gradle sürüm notları](https://docs.gradle.org/current/release-notes.html))
* **İleride:** Bağımlılık doğrulama (`gradle/verification-metadata.xml`, checksum ve PGP imzası) ve
  dependency locking, tedarik zinciri güvenliği kapsamında step-01.22'de (ADR-0021) değerlendirilecektir.
  ([Gradle: Dependency Verification](https://docs.gradle.org/current/userguide/dependency_verification.html))
* İlgili ADR'ler: [ADR-0002](0002-build-araci-gradle-kotlin-dsl.md), [ADR-0003](0003-java-25-ve-spring-boot-4-2.md).
