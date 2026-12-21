---
status: "accepted"
date: 2026-12-14
decision-makers: [proje ekibi]
---

# Derleme sırasında Error Prone ile hata kalıplarını, NullAway ile JSpecify null güvenliğini denetle; uyarıları hata say

## Bağlam ve Problem

Paketlerimiz step-01.3'ten beri `@NullMarked` (JSpecify): "bu paketteki her tip, aksi `@Nullable` ile yazılmadıkça null olamaz".
Ama bu bir **belgeleme** sözü. Hiçbir araç onu denetlemediği için `return null;` yazan bir metot sorunsuz derleniyor ve hata ancak
çalışma anında `NullPointerException` olarak ortaya çıkıyor.

Spring Boot 4 ve Spring Framework 7'nin API'leri de JSpecify ile işaretli. Örneğin `Environment.getProperty(...)` `@Nullable` döner.
Bu bilgiyi derleyicide kullanmazsak Spring'in bize verdiği null güvenliği boşa gider.
([Spring: Null-safe applications with Spring Boot 4](https://spring.io/blog/2025/11/12/null-safe-applications-with-spring-boot-4/))

Ayrıca bazı hata kalıpları ne formatlayıcının ne de Checkstyle'ın alanına girer: dönüş değeri kullanılmayan `trim()`, `==` ile
string karşılaştırma, `hashCode` olmadan `equals`. Bunlar sözdizimi değil, anlam hatalarıdır.

`@NullMarked` sözünü ve bu tür anlam hatalarını, kod çalışmadan önce nasıl yakalarız?

## Karar Etkenleri

* **Erken geri bildirim:** Hata derleme anında, IDE'de ve `gradlew build`'de aynı şekilde görünmeli.
* **JSpecify uyumu:** Spring'in de kullandığı standart anotasyonlar (`@NullMarked`, `@Nullable`) anlaşılmalı.
* **Düşük gürültü:** Yanlış alarm az olmalı; aksi hâlde geliştiriciler kuralları susturmaya başlar.
* **Build maliyeti:** Derleme belirgin biçimde yavaşlamamalı.
* **Java 25 desteği.**
* **Tek yerden yönetim:** `build-logic` convention plugin'i ([ADR-0007](0007-ortak-build-mantigi-build-logic-convention-plugin.md)).

## Değerlendirilen Seçenekler

* Hiçbir araç; sadece IDE uyarıları
* **Error Prone + NullAway**
* Checker Framework (Nullness Checker)
* SpotBugs
* Infer (Nullsafe)
* JSpecify reference checker

NullAway'in kapsamı için:

* `AnnotatedPackages=com.reservation`
* **`OnlyNullMarked=true`**

## Karar

Seçilen seçenek: **Error Prone + NullAway**, `OnlyNullMarked` ve `JSpecifyMode` ile. Uyarılar `-Werror` ile hata sayılır.

Gerekçe:

* Error Prone, javac'a takılan bir eklentidir. Ayrı bir analiz görevi yoktur; `compileJava` kendisi kırılır. Google'ın kendi kod
  tabanında kullanılır ve yüzlerce kalıbı (`ReturnValueIgnored`, `ReferenceEquality`...) varsayılan olarak denetler.
  ([errorprone.info](https://errorprone.info/))
* NullAway, Error Prone üzerinde çalışan bir null kontrolüdür. Spring Framework 7 ve Spring Boot 4 de kendi kodlarını
  NullAway ile denetliyor ve uygulamalara aynı yolu öneriyor.
  ([Spring Framework: Null-safety](https://docs.spring.io/spring-framework/reference/core/null-safety.html),
  [Spring: Null Safety with JSpecify and NullAway](https://spring.io/blog/2025/03/10/null-safety-in-spring-apps-with-jspecify-and-null-away/))
* NullAway, bilinçli olarak *sound* değil, *pratik* bir araçtır: daha az anotasyon ister ve yanlış alarm üretmemeye odaklanır.
  Yazarlarının ölçümüne göre build süresine etkisi yaklaşık 1,15 kattır; karşılaştırdıkları diğer araçlarda bu oran 2,8-5,1 kattı.
  ([NullAway makalesi, arXiv:1907.02127](https://arxiv.org/abs/1907.02127))
* `OnlyNullMarked`, kapsamı yapılandırmadan değil koddan alır: bir paket `@NullMarked` ise denetlenir. Bu, IDE'nin ve Spring'in
  anladığı standart işarettir; `AnnotatedPackages` ise sadece NullAway'in bildiği bir ayardır.

Uygulama kuralları:

* `build-logic/src/main/kotlin/reservation.error-prone.gradle.kts` convention plugin'inde tanımlıdır; `reservation.java-conventions`
  onu uygular. Böylece beş servis ve ileride platform-starter bunu alır.
* `NullAway` hata seviyesindedir (varsayılanı uyarıdır).
* `JSpecifyMode` açıktır: generic tiplerdeki (`List<@Nullable String>`) ve dizilerdeki nullability de denetlenir.
* Testler de denetlenir. `HandleTestAssertionLibraries` sayesinde `assertThat(x).isNotNull()` sonrasında `x` null değil kabul edilir.
* `-Werror`: javac'ın `-Xlint:all` uyarıları ve Error Prone'un WARNING seviyesindeki kontrolleri build'i kırar. Checkstyle'daki
  `maxWarnings = 0` ile aynı ilke.
* Derleyicinin zaten yakaladığı kurallar Checkstyle'dan çıkarıldı: `EqualsHashCode` (javac `[overrides]`),
  `FallThrough` (javac `[fallthrough]`) ve `StringLiteralEquality` (Error Prone `[ReferenceEquality]`). Bu, ADR-0008'deki "aynı kuralı iki araç denetlemez" ilkesinin uygulanmasıdır.
* JSpecify, `reservation.java-conventions` içinde açıkça bağımlılık olarak eklendi (sürüm Spring Boot BOM'undan). Spring
  geçişli olarak getiriyor, ama platform-starter gibi Spring'e bağlı olmayan projelerde de bulunması gerekiyor.

### Sonuçlar

* İyi, çünkü `@NullMarked` artık bir sözleşme: `return null;` ve `@Nullable` bir değerin kontrolsüz kullanımı derleme hatası.
* İyi, çünkü Spring'in `@Nullable` API'leri de denetleniyor. Örneğin `env.getProperty("server.port").length()` derlenmez.
* İyi, çünkü anlam hataları (`trim()` sonucunu kullanmamak, `==` ile string karşılaştırmak) da derleme anında yakalanıyor.
* Kötü, çünkü derleme yavaşladı. inventory-service'in üç derleme görevi Error Prone olmadan ~1,5 sn, Error Prone ile
  ~4,4-4,9 sn sürdü. Fark, kod miktarından bağımsız ve her derleme görevinin başında ödenen sabit bir maliyet (Error Prone'un yüklenmesi).
  Kod büyüdükçe oranın düşmesini bekliyoruz; servislere iş mantığı eklendikçe yeniden ölçeceğiz.
* Kötü, çünkü `OnlyNullMarked`'ta `package-info.java` dosyası unutulan bir paket **sessizce** denetim dışı kalır. Bunu
  step-01.11'de bir ArchUnit kuralıyla kapatacağız: `com.reservation` altındaki her paket `@NullMarked` olmalı.
* Kötü, çünkü Error Prone javac'ın iç API'lerini kullanır ve her JDK sürümüyle uyumlu olmayabilir. Error Prone 2.43'ten beri
  en az JDK 21 gerekiyor; JDK yükseltmelerinde Error Prone sürümü de birlikte yükseltilmeli.
  ([gradle-errorprone-plugin README](https://github.com/tbroyer/gradle-errorprone-plugin))
* Nötr, çünkü NullAway *sound* değil: bazı null hataları (ör. reflection, başlatılmamış alanlar üzerinden) kaçabilir. Bu takası
  düşük gürültü için bilerek kabul ediyoruz.

### Doğrulama

* `gradlew buildAll` başarılı olmalı. NullAway veya Error Prone ihlali, `compileJava` görevini kırar.
* step-01.10 alıştırmaları (`return null`, `@Nullable` erişimi, `trim()`, `getProperty(...)`) beklenen hatayı vermeli.

## Seçeneklerin Artı ve Eksileri

### Hiçbir araç; sadece IDE uyarıları

IntelliJ IDEA JSpecify anotasyonlarını anlar ve editörde uyarı gösterir.

* İyi, çünkü kurulum gerektirmez ve Spring'in önerdiği ilk adımdır ("JSpecify'ı anlayan bir IDE kullanın").
* Kötü, çünkü build'de denetim yoktur. Uyarıyı görmezden gelen bir değişiklik CI'dan geçer.
* Kötü, çünkü IDE'den IDE'ye farklıdır.

### Error Prone + NullAway

([NullAway](https://github.com/uber/NullAway), [JSpecify desteği](https://github.com/uber/NullAway/wiki/JSpecify-Support),
[gradle-errorprone-plugin](https://github.com/tbroyer/gradle-errorprone-plugin))

* İyi, çünkü derleyicinin içinde çalışır; ayrı bir görev ve ayrı bir rapor yoktur.
* İyi, çünkü Spring ekibinin kendi seçimidir; Spring Framework ve Spring Boot kendi kodlarını NullAway ile denetler.
* İyi, çünkü Error Prone ile null denetimine ek olarak yüzlerce hata kalıbı bedavaya gelir.
* Kötü, çünkü javac iç API'lerine bağlıdır (bkz. Sonuçlar); `JSpecifyMode` hâlâ gelişmekte olan bir moddur.

### Checker Framework (Nullness Checker)

Tip sistemi tabanlı, *sound* bir null denetleyicisi. Annotation processor olarak çalışır.
([Checker Framework Manual: Nullness Checker](https://checkerframework.org/manual/#nullness-checker))

* İyi, çünkü *sound*'dur: denetimden geçen kodda (belgelenmiş istisnalar dışında) null hatası olmadığını garanti eder.
* İyi, çünkü nullness dışında başka denetleyicileri de vardır (ör. kilitler, birimler).
* Kötü, çünkü çok daha fazla anotasyon ister (ör. başlatma durumları için `@UnderInitialization`) ve yanlış alarm oranı yüksektir.
* Kötü, çünkü build maliyeti yüksektir. NullAway makalesindeki ölçümde karşılaştırılan araçlar 2,8-5,1 kat yavaşlatıyordu.

### SpotBugs

Derlenmiş bytecode üzerinde çalışan, FindBugs'ın devamı olan statik analiz aracı.
([SpotBugs](https://spotbugs.github.io/))

* İyi, çünkü null dışında birçok hata kalıbını (eşzamanlılık, kaynak sızıntısı) tanır ve olgun bir araçtır.
* Kötü, çünkü derlemeden sonra ayrı bir görev olarak çalışır; geri bildirim daha geç gelir.
* Kötü, çünkü null analizi sezgiseldir ve JSpecify'ın `@NullMarked` kapsamını tam olarak modellemez.
* Nötr, çünkü kapsadığı ek kalıplar için SonarQube (step-05) değerlendirilecek.

### Infer (Nullsafe)

Meta'nın statik analiz aracı; Nullsafe, onun null denetleyicisidir.
([Infer: Nullsafe](https://fbinfer.com/docs/checker-nullsafe))

* İyi, çünkü prosedürler arası (interprocedural) analiz yapar ve büyük kod tabanlarında denenmiştir.
* Kötü, çünkü ayrı bir araç zinciri gerektirir (OCaml tabanlı); Gradle ile entegrasyonu zayıftır.
* Kötü, çünkü Java topluluğundaki ve Spring ekosistemindeki kullanımı sınırlıdır.

### JSpecify reference checker

JSpecify spesifikasyonunun referans uygulaması.
([jspecify.dev](https://jspecify.dev/))

* İyi, çünkü spesifikasyona en sadık uygulamadır.
* Kötü, çünkü üretim kullanımı için değil, spesifikasyonu test etmek için tasarlanmıştır.

### NullAway kapsamı: `AnnotatedPackages` ile `OnlyNullMarked`

* `AnnotatedPackages=com.reservation`: `package-info.java` dosyası olmayan paketler de denetlenir. Ama bu bilgi sadece NullAway'in
  yapılandırmasında durur; IDE ve diğer araçlar onu göremez.
* `OnlyNullMarked=true`: kapsam koddaki standart `@NullMarked` işaretinden gelir; IDE ile build aynı şeyi görür. Eksik
  `package-info.java` riskini ArchUnit kuralıyla kapatıyoruz. **Seçilen budur.**

## Ek Bilgiler

* Sürümler: Error Prone 2.53.0, NullAway 0.14.4, `net.ltgt.errorprone` Gradle eklentisi 5.2.0 (catalog'da).
* İlgili ADR'ler: [ADR-0003](0003-java-25-ve-spring-boot-4-2.md) (JSpecify `@NullMarked`),
  [ADR-0007](0007-ortak-build-mantigi-build-logic-convention-plugin.md),
  [ADR-0008](0008-kod-stili-spotless-ve-checkstyle.md) (çakışan Checkstyle kuralları çıkarıldı), ADR-0010 (ArchUnit, step-01.11).
* İleride: Error Prone'un `-XepPatchChecks` özelliğiyle bazı hatalar otomatik düzeltilebilir. Ayrıca kendi kontrollerimizi
  (ör. step-01.17'deki exception kuralları) Error Prone kontrolü olarak yazmak, ArchUnit'e bir alternatif olabilir.
* Yeniden değerlendirme: JDK yükseltmelerinde (Error Prone uyumu) ve NullAway'in `JSpecifyMode`'u kararlı hale geldiğinde.
* **Güncelleme (2026-12-20, [ADR-0065](0065-onizleme-ozellikleri-ve-modern-java.md)):** `ReferenceEquality` açıkça `ERROR` (Valhalla'ya hazırlık: değer record'ları `==`
  ile karşılaştırılmaz; kontrol record'ların örtük `equals`'ını tanır, ölçüldü). Derleme `--enable-preview` ve
  `-Xlint:all,-preview` ile; Error Prone 2.53.0 önizleme sözdizimini ve API'lerini sorunsuz işledi.
