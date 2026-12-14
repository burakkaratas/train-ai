---
status: "accepted"
date: 2026-12-14
decision-makers: [proje ekibi]
---

# Build aracı olarak Gradle Kotlin DSL ve Gradle Wrapper kullan

## Bağlam ve Problem

Projede 5 bağımsız Spring Boot servisi ve bir ortak starter kütüphanesi olacak
([roadmap](../roadmap.md)). Her servis tek başına derlenmeli, test edilmeli ve konteyner imajına dönüştürülmeli.
Build sürecinde kalite araçları (Checkstyle, Spotless, JaCoCo, ArchUnit, PIT, OWASP, Sonar, Gatling)
ve ortak build mantığı da çalışacak.

Hangi build aracını ve hangi build script dilini kullanmalıyız?

## Karar Etkenleri

* **Spring Boot desteği:** Resmi eklenti (çalıştırılabilir jar, `bootBuildImage`, AOT).
* **Ortak build mantığı:** 6 projede tekrarlanan ayarları (stil, test, kapsama) tek yerden yönetebilmek.
* **Hız:** Sık çalıştırılacak build'lerde artımlı (incremental) derleme ve cache.
* **Öğrenme değeri ve yaygınlık:** Okuyucunun gerçek projelerde karşılaşacağı bir araç olmalı.
* **IDE desteği:** Build script'inde otomatik tamamlama ve hata kontrolü.
* **Kurulum gerektirmemesi:** Depoyu klonlayan kişi ek bir kurulum yapmadan build alabilmeli.

## Değerlendirilen Seçenekler

* Apache Maven
* Gradle, Groovy DSL
* Gradle, Kotlin DSL
* Bazel
* Mill
* JetBrains Amper

## Karar

Seçilen seçenek: **"Gradle, Kotlin DSL"** ve her projede **Gradle Wrapper** (`gradlew`).
Kullanılan sürüm Gradle 9.9.4 (10 Aralık 2026 tarihli güncel yama).

Gerekçe: Spring Boot'un birinci sınıf desteklediği iki araçtan biridir. Build cache ve artımlı
derlemesi sayesinde sık build'lerde Maven'dan hızlıdır. Convention plugin'ler ile 6 proje arasında
ortak build mantığı paylaşılabilir. Kotlin DSL, Gradle'ın 8.2'den beri yeni projeler için varsayılan dilidir
ve derleme zamanı tip kontrolü ile IDE desteği sağlar.

Uygulama kuralları:

* Her proje kendi `gradlew` / `gradlew.bat` ve `gradle/wrapper/` dosyalarını depoda tutar.
* `gradle-wrapper.properties` içinde **`distributionSha256Sum`** zorunludur. Böylece indirilen Gradle
  dağıtımının değiştirilmediği doğrulanır (tedarik zinciri güvenliği).
* `gradle.properties` içinde build cache, configuration cache ve paralel çalıştırma açıktır.
* Bilgisayara global Gradle kurulumu gerekmez ve kullanılmaz.

### Sonuçlar

* İyi, çünkü değişmeyen görevler tekrar çalışmaz. Bu projede ikinci build 4 dakikadan 7 saniyeye indi
  (ilk build Gradle dağıtımını indirdi, ikincisi configuration cache'i yeniden kullandı).
* İyi, çünkü Kotlin DSL sayesinde IDE, build script'indeki hataları yazarken gösterir.
* İyi, çünkü wrapper sayesinde herkes (ve CI) birebir aynı Gradle sürümünü kullanır.
* Kötü, çünkü Gradle'ın öğrenme eğrisi Maven'dan diktir (yaşam döngüsü yerine görev grafiği, yapılandırma ve çalışma aşamaları).
* Kötü, çünkü Kotlin DSL script'lerinin derlenmesi Groovy'den yavaştır.
  Gradle 9.9 ile gelen artımlı script derlemesi bu farkı azaltmıştır.
* Kötü, çünkü configuration cache bazı eski eklentilerle uyumsuz olabilir. Sorun çıkarsa ilgili ADR'de not edilir.

### Doğrulama

* Depoda `build.gradle` (Groovy) veya `pom.xml` bulunmamalı. Code review'da kontrol edilir.
* step-01.21 (CI) ile CI, `gradle/actions/wrapper-validation` ile wrapper jar'ının resmi olduğunu doğrular.

## Seçeneklerin Artı ve Eksileri

### Apache Maven

Bildirimsel (declarative) XML yapılandırması ve sabit yaşam döngüsü (`validate → compile → test → package → ...`).
([maven.apache.org](https://maven.apache.org/))

* İyi, çünkü Java ekosisteminde en yaygın araçtır. Spring öğreticilerinin büyük kısmı Maven kullanır.
* İyi, çünkü sabit yaşam döngüsü ve konvansiyonlar sayesinde öğrenmesi kolay ve öngörülebilirdir.
* İyi, çünkü Spring Boot'u birinci sınıf destekler (`spring-boot-maven-plugin`, `spring-boot-starter-parent`).
* Kötü, çünkü çekirdekte Gradle'ınki gibi bir görev çıktısı cache'i yoktur; bu boşluk eklentilerle doldurulur.
  Uzak build cache için ticari Develocity gerekir.
* Kötü, çünkü özel build mantığı yazmak için eklenti geliştirmek gerekir. XML daha uzundur.
* Nötr, çünkü kaynaklar genel olarak, tutarlılık ve sadelik öncelikliyse Maven'ı, özelleştirme ve
  performans kritikse Gradle'ı önerir.

Performans karşılaştırması: Gradle'ın kendi ölçümlerine göre build cache ile 3–30 kat, küçük çok
modüllü projede artımlı değişikliklerde 7–85 kat hız farkı vardır. Bu ölçümler üretici kaynaklıdır.
Bağımsız bir göç raporunda 120 bin satırlık bir projede temiz build 12 dakikadan 6 dakikaya,
artımlı build 4 dakikadan 42 saniyeye inmiştir. Bu da tek bir projenin deneyimidir.
([gradle.org/maven-vs-gradle](https://gradle.org/maven-vs-gradle),
[gradle.org performans](https://gradle.org/gradle-and-maven-performance/),
[buildkite karşılaştırması](https://buildkite.com/resources/comparison/maven-vs-gradle),
[dev.to göç raporu](https://dev.to/johalputt/war-story-we-migrated-from-maven-3-to-gradle-85-and-cut-java-24-build-times-by-50-26d0))

### Gradle, Groovy DSL

Gradle'ın orijinal script dili (`build.gradle`).

* İyi, çünkü internetteki eski örneklerin çoğu Groovy ile yazılmıştır.
* İyi, çünkü script derlemesi Kotlin DSL'den hızlıdır.
* Kötü, çünkü dinamik tiplidir. Hatalar ancak build çalışırken ortaya çıkar, IDE desteği zayıftır.
* Kötü, çünkü Gradle artık yeni projeler için varsayılan olarak Kotlin DSL üretir. Groovy desteği sürse de ana yön Kotlin'dir.

### Gradle, Kotlin DSL

`build.gradle.kts`. Gradle 8.2'den itibaren `gradle init`'in varsayılanıdır.
Thoughtworks Technology Radar da yeni projeler için Kotlin DSL'i varsayılan olarak önerir.
([blog.gradle.org](https://blog.gradle.org/kotlin-dsl-is-now-the-default-for-new-gradle-builds),
[JetBrains duyurusu](https://blog.jetbrains.com/kotlin/2023/04/kotlin-dsl-is-the-default-for-new-gradle-builds/),
[Thoughtworks Radar](https://www.thoughtworks.com/en-in/radar/languages-and-frameworks/gradle-kotlin-dsl))

* İyi, çünkü statik tiplidir. Otomatik tamamlama, yeniden adlandırma ve derleme zamanı hata kontrolü vardır.
* İyi, çünkü version catalog için tip güvenli erişim (`libs.spring.boot.starter.web`) sağlar.
* İyi, çünkü Gradle 9.9 ile script'ler artımlı derlenir. Büyük bir test projesinde yeniden derleme %65 hızlanmıştır.
  ([Gradle 9.9.0 sürüm notları](https://docs.gradle.org/9.9.0/release-notes.html))
* Kötü, çünkü Kotlin sözdizimine aşina olmayan Java geliştiricisi için ek bir öğrenme yüküdür.
* Kötü, çünkü ilk script derlemesi Groovy'den yavaştır.

### Bazel

Google kaynaklı, çok dilli, hermetik ve tekrar üretilebilir build sistemi. Maven bağımlılıkları
`rules_jvm_external` ile, çalıştırılabilir Spring Boot jar'ı ise `rules_spring` ile üretilir.
([Gradle vs Bazel](https://blog.gradle.org/gradle-vs-bazel-jvm),
[salesforce/rules_spring](https://github.com/salesforce/rules_spring),
[Baeldung: Bazel](https://www.baeldung.com/bazel-build-tool))

* İyi, çünkü çok büyük monorepo'larda uzak cache ve uzak çalıştırma ile çok iyi ölçeklenir.
* Kötü, çünkü Spring Boot desteği resmi değildir, topluluk kurallarına bağlıdır.
* Kötü, çünkü 6 projelik bir öğretici için kurulum ve öğrenme maliyeti çok yüksektir.

### Mill

Bazel'in fikirlerinden esinlenen, Scala ile yapılandırılan JVM build aracı. Java ve Kotlin ile
Spring Boot projelerini, AOT ve GraalVM native-image dahil destekler.
([mill-build.org](https://mill-build.org/mill/index.html),
[Java için Mill](https://mill-build.org/mill/Java_Intro_to_Mill.html),
[CERN sunumu: Spring Boot ve Mill](https://indico.cern.ch/event/1613262/contributions/6798331))

* İyi, çünkü basit ve hızlıdır, cache'leme modeli güçlüdür.
* Kötü, çünkü ekosistemi küçüktür. Kalite araçları (Checkstyle, PIT, OWASP, Sonar, Gatling) için hazır entegrasyon azdır.
* Kötü, çünkü sektörde yaygın değildir; öğrenilen bilgi işe aktarılabilirlik açısından sınırlıdır.

### JetBrains Amper

JetBrains'in deneysel, bağımsız build aracı. Kısa ve bildirimsel YAML yapılandırması kullanır.
0.10 sürümüyle Maven projelerini dönüştürme desteği gelmiştir.
([Amper duyurusu](https://blog.jetbrains.com/blog/2023/11/09/amper-improving-the-build-tooling-user-experience/),
[Amper 0.10](https://blog.jetbrains.com/amper/2026/03/amper-0-10/),
[github.com/JetBrains/amper](https://github.com/JetBrains/amper))

* İyi, çünkü yapılandırma çok kısa ve hata yapmaya daha az açıktır.
* Kötü, çünkü hâlâ deneyseldir; üretim projeleri için kararlılık garantisi yoktur.
* Kötü, çünkü kalite aracı eklentileri ve topluluk desteği sınırlıdır.

## Ek Bilgiler

* **Java 25 uyumu:** Gradle, Java 25'i 9.1.0'dan (Eylül 2025) itibaren destekler. Gradle 8.x Java 25 üzerinde çalışamaz.
  ([Gradle uyumluluk matrisi](https://docs.gradle.org/current/userguide/compatibility.html))
* **Güvenlik:** Gradle 9.9.x yamaları, Kotlin DSL eklenti erişimcilerinde kod enjeksiyonu dahil güvenlik açıklarını kapatmıştır.
  Bu yüzden en son yama (9.9.4) seçilmiştir. Güncellemeler step-01.22'deki Dependabot ile takip edilecektir.
  ([Gradle 9.9.4 sürüm notları](https://docs.gradle.org/current/release-notes.html), [Gradle sürümleri](https://gradle.org/releases/))
* İlgili ADR'ler: ADR-0004 (version catalog ile sürüm yönetimi). Convention plugin'ler ortak build mantığı gerektiğinde (step-01.8 civarı) ayrı bir ADR ile değerlendirilecektir.
