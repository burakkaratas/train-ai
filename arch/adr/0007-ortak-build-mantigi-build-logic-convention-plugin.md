---
status: "accepted"
date: 2026-12-14
decision-makers: [proje ekibi]
---

# Servislerin ortak build mantığını `build-logic` included build'indeki convention plugin'lerde topla

## Bağlam ve Problem

step-01.7 sonunda beş servisin her birinin kendi `build.gradle.kts` dosyası vardı ve dosyalar 65-88 satır
uzunluğundaydı. Dosyaların içeriği neredeyse aynıydı: Java 25 toolchain, Spring Boot BOM, Mockito agent, `integrationTest`
suite'i, derleyici argümanları ve `bootRun` JVM argümanı. Servisten servise yalnızca 1-2 satır değişiyordu.
Bu tekrar step-01.7'de bilerek bırakıldı ve maliyeti ölçüldü: tek bir JVM argümanını değiştirmek için beş dosya düzenlemek gerekiyordu.

Önümüzdeki adımlar bu tekrarı daha da büyütecek: Spotless, Checkstyle, Error Prone, ArchUnit, JaCoCo ve
bağımlılık taramaları, beş servise ve ileride platform-starter'a eklenecek.

Servisler **bağımsız Gradle build'leridir** ([ADR-0005](0005-mikroservisler-monorepo-bagimsiz-build.md)), aynı
build'in alt projeleri değildir. Ortak build mantığını, bu bağımsızlığı bozmadan nasıl paylaşabiliriz?

## Karar Etkenleri

* **Tek yer:** Ortak bir ayar tek bir dosyada değişmeli.
* **Bağımsız build'ler:** Her servis yine kendi klasöründen tek başına build edilebilmeli (`cd payment-service; gradlew build`).
* **Birden çok build arasında paylaşım:** Çözüm, alt projeler arasında değil, ayrı build'ler arasında çalışmalı.
* **Okunabilir servis build dosyası:** Servis dosyasında yalnızca o servise özgü şeyler görünmeli.
* **Gradle'ın önerdiği yol:** configuration cache ve build cache ile uyumlu olmalı ve uzun ömürlü olmalı.
* **Yayınlama altyapısı gerektirmemeli:** Ortada bir Maven deposu yok.

## Değerlendirilen Seçenekler

* Kopyala-yapıştır (mevcut durum)
* Script plugin: `apply(from = "../gradle/common.gradle.kts")`
* `buildSrc`
* **`build-logic` included build ve precompiled script plugin'ler** (convention plugin)
* Yayınlanmış binary plugin (Plugin Portal veya `mavenLocal`)
* Kök projede `allprojects {}` / `subprojects {}`

## Karar

Seçilen seçenek: "`build-logic` included build ve precompiled script plugin'ler". Ayrı build'ler arasında,
yayınlama yapmadan ve Gradle'ın 9.x en iyi uygulamalarına uygun biçimde paylaşım sağlayan tek seçenek budur.

Yapı:

```
build-logic/
├── settings.gradle.kts                  # ortak version catalog'u içe aktarır
├── build.gradle.kts                     # `kotlin-dsl` + spring-boot-gradle-plugin bağımlılığı
└── src/main/kotlin/
    ├── Catalog.kt                       # library("..."), bundle("...") yardımcıları
    ├── reservation.java-conventions.gradle.kts         # Java 25, BOM, test suite'leri, Mockito agent, javac
    └── reservation.spring-boot-service.gradle.kts      # java-conventions + Spring Boot, Actuator, bootRun
```

Her servis `settings.gradle.kts` içinde `pluginManagement { includeBuild("../build-logic") }` satırını içerir ve
build dosyasında yalnızca `plugins { id("reservation.spring-boot-service") }` ile kendine özgü bağımlılıkları yazar.

Uygulama kuralları:

* Eklentiler katmanlıdır. `reservation.java-conventions` her Java projesi içindir (servisler ve platform-starter).
  `reservation.spring-boot-service` ise onu uygular ve çalıştırılabilir servise özgü ayarları ekler.
* Servise özgü olan her şey servisin dosyasında kalır, örneğin hangi web starter'ının kullanıldığı veya gateway'in Spring Cloud BOM'u.
  Convention plugin'e yalnızca **bütün** servislerde ortak olan şeyler girer.
* Convention plugin'lerde catalog'a `library("alias")` ve `bundle("alias")` ile erişilir. `libs.xxx` erişimcileri
  precompiled script plugin'lerde üretilmez (bkz. Sonuçlar).
* Üçüncü taraf eklentiler (şimdilik `org.springframework.boot`) catalog'da **kütüphane** olarak tanımlanır
  (`spring-boot-gradle-plugin`) ve `build-logic`'in `implementation` bağımlılığı olur. Convention plugin bunları
  **sürümsüz** `id("...")` ile uygular.
* Bu kural [ADR-0004](0004-surum-yonetimi-version-catalog-ve-bom.md)'teki "eklentiler `[plugins]` bölümünde tanımlanır"
  kuralını değiştirir. `[plugins]` bölümü kaldırıldı. ADR-0004'ün geri kalanı (ortak catalog, `platform()`) geçerlidir.

### Sonuçlar

* İyi, çünkü servis build dosyaları 65-88 satırdan 10-12 satıra indi. Bir JVM argümanı veya yeni bir statik analiz aracı
  artık tek dosyada değişiyor.
* İyi, çünkü servisler yine bağımsız. `cd payment-service; gradlew clean build` tek başına çalışır. Kökteki composite
  build (`buildAll`) da çalışır ve `build-logic` bir kez derlenip beş servis tarafından paylaşılır.
* İyi, çünkü convention plugin'ler gerçek Kotlin kodudur: IDE desteği vardır ve derlenirler. Hatalı bir alias,
  build başında anlaşılır bir mesajla durur (`gradle/libs.versions.toml içinde 'x' kütüphanesi yok`).
* İyi, çünkü step-01.9 ve sonrasındaki araçlar (Spotless, Checkstyle, Error Prone, ArchUnit, JaCoCo) birer convention
  plugin olarak eklenebilir.
* Kötü, çünkü precompiled script plugin'lerde tip güvenli `libs.xxx` erişimcileri yoktur. Bunun nedeni, Gradle'ın
  eklentinin hangi catalog'a sahip bir projeye uygulanacağını derleme anında bilememesidir
  ([gradle/gradle#15383](https://github.com/gradle/gradle/issues/15383)). Yazım hatası derleme anında değil,
  yapılandırma anında yakalanır.
* Kötü, çünkü ilk build yavaştır: `kotlin-dsl` derlemesiyle birlikte temiz `buildAll` 4 dk 4 sn sürdü. Değişiklik
  olmadığında sonraki `buildAll` 2 sn sürdü (48 görevin 46'sı `UP-TO-DATE`). `build-logic`'teki her değişiklik, onu kullanan tüm
  build'lerin yapılandırmasını geçersiz kılar.
* Kötü, çünkü bir ayarın nereden geldiği artık servis dosyasında görünmüyor; okuyucu convention plugin'e bakmalı.
  Bunu, servis dosyasının başındaki bir yorumla ve eklenti dosyalarındaki ADR referanslarıyla telafi ediyoruz.
* Nötr, çünkü bir servis eklentiye kendi sürümünü yazarsa (`id("org.springframework.boot") version "4.1.0"`) build
  kırılmaz. Gradle çakışmayı en yüksek sürümle çözer ve `4.1.0 -> 4.2.0` olarak sessizce yükseltir
  (`gradlew buildEnvironment`). Bu yüzden servis dosyalarında eklenti sürümü yazılmaz; bu kural code review'da kontrol edilir.

### Doğrulama

* Servis `build.gradle.kts` dosyalarında `java {}`, `testing {}`, `tasks.withType<...>` gibi ortak bloklar bulunmamalı.
  Code review'da kontrol edilir; ileride CI'da (step-01.21) grep ile denetlenebilir.
* Her servis tek başına `gradlew build` ile ve kökten `gradlew buildAll` ile başarılı olmalı.
* `gradlew buildAll --warning-mode all` hiçbir deprecation uyarısı vermemeli.

## Seçeneklerin Artı ve Eksileri

### Kopyala-yapıştır

step-01.7'deki durum.

* İyi, çünkü her şey tek dosyada görünür; dolaylılık yoktur.
* Kötü, çünkü her değişiklik beş (platform-starter ile altı) dosyada tekrarlanır. Biri unutulursa servisler
  sessizce farklılaşır. Bu, ADR-0004'te sürümler için çözdüğümüz sorunun build mantığındaki karşılığıdır.

### Script plugin: `apply(from = ...)`

Ortak ayarlar bir `.gradle.kts` dosyasına yazılır ve her build'de `apply(from = "../gradle/common.gradle.kts")` ile uygulanır.
([Gradle: Plugins, script plugins](https://docs.gradle.org/current/userguide/plugins.html))

* İyi, çünkü kurulumu en kolay seçenektir. Ayrı bir build ya da derleme adımı yoktur.
* Kötü, çünkü Gradle script plugin'leri açıkça önermez. Bu dosyalarda Kotlin DSL tip güvenli erişimcileri
  (`testing {}`, `java {}`) yoktur; IDE desteği zayıftır ve test edilemezler.
* Kötü, çünkü bir script plugin dosyasının içinden başka eklentileri `plugins {}` bloğuyla uygulayamaz.

### `buildSrc`

Kök klasördeki `buildSrc/`, Gradle tarafından otomatik olarak derlenir ve build'in classpath'ine eklenir.
([Gradle: Sharing build logic between subprojects](https://docs.gradle.org/current/userguide/sharing_build_logic_between_subprojects.html),
[Gradle: Organizing build logic](https://docs.gradle.org/current/userguide/organizing_gradle_projects.html))

* İyi, çünkü kurulumu kolaydır: `settings.gradle.kts`'te bir satır bile gerekmez.
* İyi, çünkü precompiled script plugin'leri `build-logic` ile aynı şekilde destekler.
* Kötü, ve bu belirleyicidir: `buildSrc` **tek bir build'e** aittir. Bizim beş bağımsız build'imiz var; her birinin
  kendi `buildSrc`'si olursa kopyala-yapıştır sorunu geri döner.
* Kötü, çünkü `buildSrc`'deki her değişiklik tüm build'i geçersiz kılar. Ayrıca gerçek bir included build'den
  farklı, kendine özgü kuralları vardır.
  ([Gradle forum: buildSrc vs build-logic](https://discuss.gradle.org/t/buildsrc-vs-build-logic/46708))

### `build-logic` included build ve precompiled script plugin'ler

`build-logic/` kendi `settings.gradle.kts` dosyası olan ayrı bir build'dir. Her tüketici build onu
`pluginManagement { includeBuild(...) }` ile dahil eder. `src/main/kotlin/*.gradle.kts` dosyaları `kotlin-dsl`
eklentisiyle derlenir ve dosya adı eklenti id'si olur.
([Gradle: Implementing convention plugins](https://docs.gradle.org/current/userguide/implementing_gradle_plugins_convention.html),
[Gradle: Composite builds](https://docs.gradle.org/current/userguide/composite_builds.html))

* İyi, çünkü Gradle 9 en iyi uygulamaları bunu açıkça önerir: "Favor `build-logic` Composite Builds for Build Logic"
  ve "Use Convention Plugins for Common Build Logic".
  ([Gradle: Best practices index](https://docs.gradle.org/current/userguide/best_practices_index.html))
* İyi, çünkü ayrı build'ler arasında paylaşılabilir. Gradle'ın dokümantasyonuna göre composite build'ler tam olarak
  "build'ler (alt projeler değil) arasında mantık paylaşmak" için en uygun yoldur.
  ([Gradle: Multi-project builds](https://docs.gradle.org/current/userguide/multi_project_builds_intermediate.html))
* İyi, çünkü büyük açık kaynak projeler aynı yapıyı kullanır. Google'ın Now in Android örneği ve Android'in
  büyük projeler kılavuzu bunlara örnektir.
  ([nowinandroid build-logic](https://github.com/android/nowinandroid/tree/main/build-logic),
  [Android: Best practices for very large projects](https://developer.android.com/build/large-projects))
  Square da yaklaşık 3.500 modüllük build'ini bakımı kolaylaştırmak için convention plugin'lerle yeniden düzenledi.
  ([Square: Herding Elephants](https://developer.squareup.com/blog/herding-elephants/))
* Kötü, çünkü catalog erişimcileri precompiled script plugin'lerde üretilmez
  ([gradle/gradle#15383](https://github.com/gradle/gradle/issues/15383)). Topluluğun önerdiği resmi yol,
  string tabanlı `VersionCatalogsExtension` API'sidir; biz de bunu küçük bir yardımcıyla (`Catalog.kt`) sarmalıyoruz.
  ([Gradle forum: Version catalogs with precompiled script plugins](https://discuss.gradle.org/t/using-version-catalogs-with-precompiled-script-plugins/45417))
* Kötü, çünkü `kotlin-dsl` ilk derlemesi yavaştır (bkz. Sonuçlar).

### Yayınlanmış binary plugin

Convention plugin'ler ayrı bir projede geliştirilir, sürümlenir ve Plugin Portal'a, şirket içi bir depoya veya
`mavenLocal`'a yayınlanır. Servisler eklentiyi sürümüyle uygular.
([Gradle: Publishing plugins](https://docs.gradle.org/current/userguide/publishing_gradle_plugins.html))

* İyi, çünkü servisler ayrı depolara taşınsa da çalışır. Eklentinin kendi sürümü olur, servisler kendi hızlarında yükseltir.
* Kötü, çünkü yayınlama altyapısı ve sürüm döngüsü gerekir. `mavenLocal` ise CI'da ve başka makinelerde güvenilir değildir.
* Kötü, çünkü her değişiklik "değiştir, yayınla, tüketici build'de sürümü artır" döngüsünden geçer. Tek depolu
  bir öğrenme projesi için fazla ağırdır.
* Nötr, çünkü servisler ayrı depolara taşınırsa `build-logic` olduğu gibi yayınlanabilir hale getirilebilir.
  ADR-0004'teki yayınlanmış catalog notuyla aynı yol izlenir.

### Kök projede `allprojects {}` / `subprojects {}`

Kök build, alt projelerin hepsine ortak ayarları dışarıdan uygular.

* Kötü, ve uygulanamaz: servislerimiz alt proje değil, included build. Kök build, included build'lerin
  yapılandırmasına bu yolla erişemez.
* Kötü, çünkü Gradle bu yöntemi alt projeler için de önermez. Projeler arası yapılandırma (*cross-project configuration*), configuration cache ve
  izole projelerle (*isolated projects*) çelişir. Gradle'ın kendi önerisi convention plugin'dir.
  ([Gradle: Sharing build logic between subprojects](https://docs.gradle.org/current/userguide/sharing_build_logic_between_subprojects.html))

## Ek Bilgiler

* İlgili ADR'ler: [ADR-0002](0002-build-araci-gradle-kotlin-dsl.md), [ADR-0004](0004-surum-yonetimi-version-catalog-ve-bom.md)
  (eklenti kuralı bu ADR ile değişti), [ADR-0005](0005-mikroservisler-monorepo-bagimsiz-build.md),
  [ADR-0006](0006-test-stratejisi.md) (test suite'leri ve Mockito agent artık convention plugin'de).
* platform-starter (step-01.14 ile açıldı) bir kütüphane olacağı için yalnızca `reservation.java-conventions`'ı uygulayacak ve
  gerekirse ayrı bir `reservation.java-library` eklentisi eklenecek.
* Yeniden değerlendirme: servisler ayrı depolara taşınırsa veya `build-logic`'in yapılandırma maliyeti
  (her değişiklikte tüm build'lerin geçersiz kalması) sorun olmaya başlarsa.
