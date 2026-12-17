---
status: "accepted"
date: 2026-12-14
decision-makers: [proje ekibi]
---

# Kod biçimini Spotless ve palantir-java-format ile otomatik uygula; formatlayıcının kapsamadığı kuralları küçük bir Checkstyle setiyle denetle

## Bağlam ve Problem

Beş servis ve ileride bir ortak kütüphane aynı depoda büyüyecek. Kodu farklı kişiler, farklı IDE'ler ve
otomatik araçlar yazacak. Her birinin kendi girinti, satır kırma ve import sırası tercihi var. Ortak bir stil olmazsa:

* Code review'da değişikliğin kendisi yerine biçim tartışılır ("burada boşluk eksik").
* Bir dosyayı farklı IDE ayarıyla kaydetmek, mantıksal değişikliği yüzlerce satırlık biçim farkının içinde gizler.
* Biçim dışındaki bazı hatalar (yıldızlı import, `System.out`, JDK iç API'leri, `equals` olmadan `hashCode`) gözden kaçar.

İki ayrı soru var:

1. Kodun **biçimini** (girinti, boşluk, satır kırma, import sırası) nasıl tek tip hale getiririz?
2. Formatlayıcının düzeltemeyeceği **kuralları** (isimlendirme, yasak importlar, hata kaynağı yapılar) nasıl denetleriz?

## Karar Etkenleri

* **Otomatik düzeltme:** Biçim hatası raporlanmakla kalmamalı, tek komutla düzeltilmeli. İnsanlar biçimle uğraşmamalı.
* **Deterministik çıktı:** Aynı girdi her makinede aynı çıktıyı vermeli, CI ile geliştirici makinesi aynı sonucu görmeli.
* **Java 25 sözdizimi:** Kayıtlar (record), desen eşleme, `static void main`, esnek yapıcılar ayrıştırılabilmeli.
* **Build'e entegrasyon:** `gradlew check` içinde çalışmalı; Gradle 9, configuration cache ve build cache ile uyumlu olmalı.
* **Tek yerden yönetim:** Kurallar beş servise `build-logic` üzerinden ([ADR-0007](0007-ortak-build-mantigi-build-logic-convention-plugin.md)) gelmeli.
* **Çakışmama:** Formatlayıcı ile kural denetleyicisi aynı kuralı farklı yorumlamamalı.
* **Okunabilirlik:** Spring kodunda yaygın olan uzun metot zincirleri ve lambda'lar okunaklı kalmalı.

## Değerlendirilen Seçenekler

Biçim (formatlayıcı):

* Sadece IDE formatlayıcısı ve `.editorconfig`
* Spotless + google-java-format
* **Spotless + palantir-java-format**
* Spotless + open-java-format
* Spotless + Eclipse JDT formatlayıcısı
* spring-javaformat

Kurallar (statik stil denetimi):

* **Checkstyle, projeye özel küçük kural seti**
* Checkstyle, hazır `google_checks.xml` / `sun_checks.xml`
* PMD
* Sadece SonarQube (sonraki adımlar)

## Karar

Seçilen seçenekler:

* **Biçim:** Spotless Gradle eklentisi ile **palantir-java-format**. 4 boşluk girinti, 120 sütun.
* **Kurallar:** **Checkstyle**, formatlayıcıyla çakışmayan küçük bir kural seti.

Gerekçe:

* Spotless, formatlayıcıyı Gradle'a bağlayan en yaygın araçtır. `spotlessCheck` görevi `check`'e kendiliğinden bağlanır,
  `spotlessApply` ise ihlali tek komutla düzeltir. Formatlayıcı değiştirmek tek satırlık bir iştir. Spotless 8.12'den beri
  `groupArtifact(...)` ile palantir yerine onun çatalı (fork) open-java-format da aynı adımla kullanılabilir.
* palantir-java-format, google-java-format'ın üzerine kuruludur. Onun deterministik ve yapılandırılamaz yaklaşımını
  korur, ama 4 boşluk ve 120 sütun kullanır ve lambda'ları ve metot zincirlerini daha okunaklı biçimlendirir. Spring kodunun
  (builder'lar, `RestTestClient` zincirleri, stream'ler) çoğu bu tür yapılardan oluşur. google-java-format'ın 2 boşluk girintisi
  Java ekosisteminde, Spring projeleri dahil, azınlıktadır.
* Checkstyle, Gradle'ın yerleşik eklentisi olarak gelir (`checkstyle`), Java 25'e kadar tüm dil özelliklerini ayrıştırır ve
  her kuralı tek tek seçilebilir. Hazır setler yerine **sadece biçim dışı kuralları** seçtik; biçim tamamen Spotless'ın işidir.

Uygulama kuralları:

* İkisi `build-logic/src/main/kotlin/reservation.code-style.gradle.kts` convention plugin'inde tanımlıdır.
  `reservation.java-conventions` bu eklentiyi uygular, dolayısıyla her Java projesi (servisler ve platform-starter) onu alır.
* Checkstyle kuralları `build-logic/src/main/resources/checkstyle/checkstyle.xml` dosyasındadır ve eklentiyle birlikte
  dağıtılır. Servislerde config dosyası ve göreli yol yoktur.
* Checkstyle config'ine **biçim kuralı eklenmez** (`Indentation`, `LineLength`, `WhitespaceAround`, `ImportOrder` vb.).
* Uyarı da hata sayılır (`maxWarnings = 0`, tüm kurallar `severity=error`).
* Bir kural tek bir yerde gerçekten uygulanamıyorsa `@SuppressWarnings("checkstyle:<kural>")` yazılır. Bu satır code review'da gerekçelendirilir.
* Sürümler (`spotless`, `palantir-java-format`, `checkstyle`) catalog'dadır. Dependabot'un görebilmesi için kütüphane olarak da tanımlıdırlar.
* Kök build'deki `formatAll` görevi tüm servislerde `spotlessApply` çalıştırır.

### Sonuçlar

* İyi, çünkü biçim tartışması bitti: `gradlew formatAll` her şeyi düzeltir, CI'da `spotlessCheck` farkı diff olarak gösterir.
* İyi, çünkü kural ihlalleri derleme anında ve anlaşılır bir mesajla raporlanır. Örnek:
  `System.out/err yerine logger kullanın (org.slf4j.Logger). [noSystemOut]`
* İyi, çünkü `AvoidStarImport`, palantir-java-format'ın bilinen bir hatasını da önler. Yıldızlı import varken açıkça yazılmış
  bir `java.lang` importu formatlayıcı tarafından silinebiliyor.
  ([Laforge: Comparing Java Formatters](https://glaforge.dev/posts/2026/11/09/comparing-java-formatters-why-open-java-format-is-my-new-favorite/))
* Kötü, çünkü mevcut kod ilk kez formatlandı: 8 dosyada 50 satır eklendi, 21 satır silindi. `git blame` bu commit'i gösterecek.
  Gerekirse `.git-blame-ignore-revs` ile gizlenebilir.
* Kötü, çünkü formatlayıcı yapılandırılamaz. Bazı biçim tercihleri (ör. metot zincirlerinde son nokta 80. sütundan sonra geliyorsa
  zincirin alt alta kırılması) ilk başta şaşırtıcı gelebilir. Bunu bilinçli bir takas olarak kabul ediyoruz: tutarlılık, kişisel tercihten
  daha değerli.
* Kötü, çünkü IDE'nin kendi formatlayıcısı farklı sonuç verir. IntelliJ için palantir-java-format eklentisi var; diğer
  editörlerde kaydetmeden sonra `spotlessApply` çalıştırılır.
* Nötr, çünkü JVM test görevlerinde görülen `Sharing is only supported for boot loader classes...` uyarısı bu adımdan
  değil, Mockito agent'ından gelir (step-01.8'de de vardı).

### Doğrulama

* `gradlew buildAll`, her serviste `spotlessCheck` ve `checkstyleMain/Test/IntegrationTest` görevlerini çalıştırır.
  İhlal varsa build kırılır.
* CI'da (step-01.21) aynı görevler çalışacak; yerelde geçen kod CI'da da geçer.

## Seçeneklerin Artı ve Eksileri

### Sadece IDE formatlayıcısı ve `.editorconfig`

Her geliştirici IDE'sinin formatlayıcısını kullanır; `.editorconfig` girinti ve satır sonu gibi temel ayarları paylaşır.
([EditorConfig](https://editorconfig.org/))

* İyi, çünkü ek araç yoktur ve kaydederken anında çalışır.
* Kötü, çünkü IDE'ler aynı ayarla farklı sonuç üretir (IntelliJ, Eclipse, VS Code). Build'de denetim yoktur.
* Kötü, çünkü `.editorconfig` satır kırma ve import sırası gibi Java'ya özgü kuralları ifade edemez.
* Nötr, çünkü bir formatlayıcının tamamlayıcısı olarak (YAML, Markdown gibi diğer dosyalar için) yine de yararlıdır.

### Spotless + google-java-format

Google'ın Java stil kılavuzunu uygulayan formatlayıcı. 2 boşluk girinti, 100 sütun; `--aosp` ile 4 boşluk.
([google-java-format](https://github.com/google/google-java-format))

* İyi, çünkü en yaygın ve en olgun deterministik Java formatlayıcısıdır. Javac'ın ayrıştırıcısını kullanır, yeni Java sözdizimini hızlı izler.
* İyi, çünkü Spotless 8.11'den beri `maxLineLength(...)` ile satır uzunluğu ayarlanabilir (2.0.0 ve sonrası).
  ([Spotless CHANGES](https://github.com/diffplug/spotless/blob/main/plugin-gradle/CHANGES.md))
* Kötü, çünkü lambda ve uzun zincirleri dikey olarak çok fazla kırar; Spring kodunda okunabilirlik düşer.
* Kötü, çünkü uzun metinleri sararken ilk geçişte idempotent değildir: `format(x) != format(format(x))`. İkinci geçişte durulur.
  ([Laforge](https://glaforge.dev/posts/2026/11/09/comparing-java-formatters-why-open-java-format-is-my-new-favorite/))

### Spotless + palantir-java-format

google-java-format'ın çatalı: 4 boşluk, 120 sütun, "lambda dostu".
([palantir-java-format](https://github.com/palantir/palantir-java-format))

* İyi, çünkü Spring kodunda yaygın olan zincir ve lambda yapılarını okunaklı tutar. README'deki "code review için optimize"
  kuralları (ör. zincirlerde 80 sütun sınırı) bu amaçla tasarlanmıştır.
* İyi, çünkü olgun ve yaygındır; Spotless'ta yerleşik desteği vardır, IntelliJ eklentisi bulunur.
* İyi, çünkü ilk geçişte idempotenttir.
* Kötü, çünkü bilinen hataları vardır ve upstream'e gelen düzeltmeler yavaş yayınlanır. Örnekler: yıldızlı import varken `java.lang`
  importunun silinmesi, `try (` başlığındaki yorumun girintisi.
  ([Laforge](https://glaforge.dev/posts/2026/11/09/comparing-java-formatters-why-open-java-format-is-my-new-favorite/))

### Spotless + open-java-format

palantir-java-format'ın yeni bir çatalı (fork). Aynı stili korur, palantir'in bilinen hatalarını düzeltir ve yeni JDK sürümlerini
izlemeyi hedefler. Paket adları aynı kaldığı için doğrudan yerine konabilir.
([openjavaformat.dev](https://openjavaformat.dev/))

* İyi, çünkü normal kodda palantir ile bayt bayt aynı çıktıyı üretir ve palantir'in hatalarını düzeltir.
* İyi, çünkü Spotless 8.12'deki `palantirJavaFormat(...).groupArtifact("dev.openjavaformat:open-java-format")` ile tek satırda geçilebilir.
* Kötü, çünkü çok genç bir projedir. Topluluğu ve bakım geçmişi henüz palantir kadar köklü değil.
  Bir sürümde `Style.PALANTIR` adı değiştirildi ve bu Spotless'ı kırdı; sonraki sürümde düzeltildi.
* Nötr, çünkü olgunlaştığında palantir yerine geçmek için ilk aday odur. Değerlendirmeyi yeniden yapacağız.

### Spotless + Eclipse JDT formatlayıcısı

Eclipse'in formatlayıcısı, bir XML profil dosyasıyla ayrıntılı biçimde yapılandırılır.

* İyi, çünkü yüzlerce ayarla neredeyse her stil elde edilebilir.
* Kötü, çünkü yapılandırılabilirlik tartışmayı geri getirir: profil dosyasının kendisi bir stil tartışmasıdır.
* Kötü, çünkü profil dosyası büyük ve okunması zordur; deterministik ama sürümler arası çıktı değişebilir.

### spring-javaformat

Spring ekibinin kendi projelerinde kullandığı formatlayıcı ve Checkstyle eklentisi. Sekmeyle girinti yapar.
([spring-javaformat](https://github.com/spring-io/spring-javaformat))

* İyi, çünkü Spring Framework ve Spring Boot'un kaynak kodunun stilidir; formatlayıcı ve Checkstyle kuralları birlikte gelir.
* Kötü, çünkü dokümantasyonu açıkça yapılandırılamayacağını söyler: "You can't configure the plugin conventions to match your style!"
  Spring'e özgü Checkstyle kuralları (ör. Javadoc ve `this.` kullanımı) bir öğretici proje için fazla katıdır.
* Kötü, çünkü Spotless ile değil kendi Gradle eklentisiyle gelir; README'deki Checkstyle sürümü (9.3) çok eskidir.
* Kötü, çünkü sekmeyle girinti, Java ekosisteminde azınlıktadır.

### Checkstyle, projeye özel küçük kural seti

Gradle'ın yerleşik `checkstyle` eklentisi. Kurallar tek tek seçilir.
([Checkstyle](https://checkstyle.org/), [Gradle: Checkstyle Plugin](https://docs.gradle.org/current/userguide/checkstyle_plugin.html))

* İyi, çünkü sadece istediğimiz kuralları denetler. Formatlayıcıyla çakışma olmaz.
* İyi, çünkü Java 25'e kadar tüm dil özelliklerini ayrıştırır (14.5.0, Kasım 2026).
* İyi, çünkü özel mesajlar (Türkçe) ve kurala `id` verme destekler; `RegexpSinglelineJava` ile projeye özgü yasaklar yazılabilir.
* Kötü, çünkü kural setinin bakımını biz yaparız. Yeni bir kural eklemek bilinçli bir karar gerektirir.

### Checkstyle, hazır `google_checks.xml` / `sun_checks.xml`

* İyi, çünkü sıfırdan kural seçmek gerekmez.
* Kötü, çünkü iki set de biçim kuralları içerir. `google_checks.xml` 2 boşluk girinti bekler, palantir ise 4 boşluk üretir, yani ikisi çakışır.
  `sun_checks.xml` her public öğe için Javadoc ve sabit sayılar için `MagicNumber` gibi kurallarla öğretici bir projede çok gürültülüdür.

### PMD

Kural tabanlı kaynak kodu analizcisi. Kopya kod (CPD), karmaşıklık ve olası hata kuralları içerir.
([PMD](https://pmd.github.io/))

* İyi, çünkü Checkstyle'dan daha çok olası hata ve tasarım kuralı içerir (ör. kullanılmayan özel alanlar, karmaşıklık).
* Kötü, çünkü bu tür kuralların çoğunu sonraki adımlarda Error Prone (step-01.10, derleyici seviyesinde) ve SonarQube (step-05) daha iyi kapsayacak.
  Üç aracın aynı şeyi denetlemesi gürültü yaratır.
* Nötr, çünkü kopya kod tespiti (CPD) ihtiyacı doğarsa yeniden değerlendirilebilir.

### Sadece SonarQube

* İyi, çünkü tek bir panelde stil, hata ve güvenlik kurallarını toplar.
* Kötü, çünkü bir sunucu gerektirir ve geri bildirim CI'dan sonra gelir. Yerel `gradlew check` hemen sonuç vermelidir.
* Nötr, çünkü step-05'te bu araçların tamamlayıcısı olarak eklenecek, yerlerine geçmeyecek.

## Ek Bilgiler

* Kaynaklar: [Spotless Gradle eklentisi](https://github.com/diffplug/spotless/tree/main/plugin-gradle),
  [palantir-java-format README: Optimised for code review](https://github.com/palantir/palantir-java-format#optimised-for-code-review),
  [Checkstyle kural listesi](https://checkstyle.org/checks.html).
* İlgili ADR'ler: [ADR-0004](0004-surum-yonetimi-version-catalog-ve-bom.md) (sürümler catalog'da),
  [ADR-0007](0007-ortak-build-mantigi-build-logic-convention-plugin.md) (convention plugin), ADR-0009 (Error Prone ve NullAway, step-01.10).
* İleride: Spotless'ın `kotlinGradle { ktlint() }` adımıyla `*.gradle.kts` dosyaları ve `yaml` dosyaları da formatlanabilir.
  Spotless 8 `spotlessInstallGitPrePushHook` ile git kancası da kurabilir. Bunlar ihtiyaç duyulduğunda eklenecek.
* Yeniden değerlendirme: open-java-format olgunlaştığında veya palantir-java-format'ın bakımı yavaşladığında.
