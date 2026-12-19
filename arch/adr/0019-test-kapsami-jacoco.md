---
status: "accepted"
date: 2026-12-15
decision-makers: [proje ekibi]
---

# Test kapsamını JaCoCo ile ölç: unit ve IT birlikte, her projede satır ve dal %87 alt eşiği

## Bağlam ve Problem

`arch/testing.md`'nin ilk kuralı "testi olmayan kod commit'lenmez". Bugüne kadar bunu yalnızca kod incelemesi
denetliyordu. Hangi satırın, hangi `if` dalının hiç çalışmadığını kimse görmüyordu. Beş proje ve platform-starter
büyüdükçe bu görünmezlik artacak. step-02'de Postgres, step-04'te Redis geliyor, hata yolları çoğalıyor.

İstenen iki şey:

1. **Görünürlük:** bir rapor, test edilmemiş satır ve dalları göstersin.
2. **Gerileme freni:** yeni kod testsiz gelirse build bunu söylesin.

Ama kapsam yanıltıcı bir sayıdır. Fowler'ın uyarısı: "yüksek kapsam düşük kaliteli testlerle kolayca elde edilir".
Doğrulama yapmayan bir test de satırı "kapsar". Bu yüzden sayı bir **hedef** olarak değil, bir **alt sınır** olarak
kullanılacak.

**Ölçüm** (JaCoCo 0.8.16, `Application.main` hariç; inventory-service bu adımda eklenen `EventTest` testiyle):

| Proje | Yalnızca unit | Yalnızca IT | Birlikte |
|---|---|---|---|
| platform-starter | satır %46.5, dal %49.7 | satır %92.4, dal %61.9 | **satır %95.5, dal %75.6** |
| inventory-service | satır %90.1, dal %86.7 | satır %92.2, dal %70.0 | **satır %99.3, dal %93.3** |
| gateway, booking, payment, notification | - | - | ölçülecek sınıf yok |

platform-starter'ın yarısından çoğu (auto-configuration, güvenlik zinciri, hata işleyici) ancak uygulama ayağa
kalkınca çalışıyor. Yalnızca `test` görevini ölçen bir kurulum (Gradle'ın jacoco eklentisinin varsayılanı) bu projeyi
%46 gösterirdi.

## Karar Etkenleri

* **Beş projede aynı kural**, build-logic'ten. Servis kendi eşiğini seçmez.
* **Doğru ölçüm.** Uygulamanın gerçekten çalıştığı testler (IT) sayıya girmeli.
* **Az bakım.** Eşik her küçük değişiklikte elle güncellenmemeli.
* **Hedefe dönüşmemeli.** Eşik, test yazmayı teşvik etmeli; anlamsız test yazdırmamalı.
* **Java 25 desteği.** Araç Java 25 bytecode'unu okumalı.

## Değerlendirilen Seçenekler

**Araç:**

* JaCoCo (Gradle'ın yerleşik `jacoco` eklentisi)
* IntelliJ/Kover coverage agent
* OpenClover

**Kural:**

* Sabit alt eşik (satır %80, dal %70; step-05.14'ten beri ikisi de %87), proje bütünü
* Cırcır (ratchet): eşik bugünkü değere sabitlenir, yalnızca yükselir
* Yalnızca rapor, eşik yok
* Sınıf başına eşik

**Veri:**

* `test` ve `integrationTest` birlikte
* İkisi ayrı eşikle
* Yalnızca `test`

## Karar

**JaCoCo; `test` ve `integrationTest` birlikte; proje bütününde satır ve dal en az %87 (step-05.14'e kadar satır
%80, dal %70). `./gradlew check` eşiğin altında kırılır; CI'ın build işinde ayrı bir adımdır ("Kapsam").**

Yeni convention plugin `reservation.coverage` (build-logic), `reservation.java-conventions` tarafından uygulanır. Böylece
platform-starter, architecture-rules ve beş servisin hepsinde geçerlidir:

```kotlin
jacoco { toolVersion = versionOf("jacoco") }                  // gradle/libs.versions.toml: 0.8.16

val coveredSuites = listOf("test", "integrationTest")         // updateOpenApi bilerek dışarıda
val notMeasured = listOf("com/reservation/*/*Application.class") // kök paketteki main() sınıfı

jacocoTestCoverageVerification {
    rule {                                                    // BUNDLE: projenin tamamı
        limit { counter = "LINE";   minimum = 0.87 }
        limit { counter = "BRANCH"; minimum = 0.87 }
    }
}
check { dependsOn(jacocoTestReport, jacocoTestCoverageVerification) }
```

Ayrıntılar:

* **Neden önce %80 / %70?** Bugünkü değerlerin altında (platform-starter dalda %75.6 ile en yakın olan): eşik bugünkü kodu
  kırmaz, yeni kodda pay bırakır. Google'ın ölçeğinde %75 "takdire değer", %90 "örnek" düzeyi. Dal eşiği daha düşük:
  savunma amaçlı `null` denetimleri ve `switch`'in varsayılan kolu gibi dallar testle zor tetiklenir.
* **Neden step-05.14'ten beri satır ve dal %87?** Kod tabanı olgunlaştı: servisler satırda %97-99, dalda %94-99. Eski
  eşik onların gerilemesini çok geç görüyordu (%97'den %81'e düşmek build'i kırmazdı). Dal eşiğini satırla eşitlemek
  savunma dallarının da test edilmesini istiyor; Sonar'ın kalite kapısı (ADR-0055) aynı adımda geldi ve kapsamı oraya
  değil buraya bıraktı. Eşiğin altında kalan tek proje platform-starter'dı (satır %82.9, dal %80.0): eşiği düşürmek
  ya da sınıf dışlamak yerine eksik testler yazıldı (`IdempotentRequests`, hata mesajı kataloğu ve yönetim ucu,
  auto-configuration'ların koşullu dalları). Bu değişiklik kabul edilmiş bir ADR'yi bilerek değiştiriyor: kural aynı,
  yalnızca sayı yükseldi.
* **Neden satır ve dal, neden komut (instruction) değil?** Satır insanın okuduğu birim, dal da `if`/`switch`'in iki
  yüzü. Komut (bytecode instruction) sayısı derleyiciye bağlı; "%93 komut" okuyana hangi satırın eksik olduğunu
  söylemez.
* **`Application.main` ölçülmez.** Hiçbir test `main()`'i çağırmaz (testler `SpringApplication`'ı kendisi başlatır).
  İskelet servislerde ölçülecek tek sınıf buydu ve %33 gösteriyordu. Desen yalnızca kök paketi
  (`com/reservation/<servis>/`) kapsar: başka paketteki `...Application` sınıfı ölçülür.
* **Ölçülecek sınıf yoksa:** gateway, booking, payment ve notification'da şu an `main()` dışında kod yok. JaCoCo boş
  bir bütünde eşiği ihlal saymaz. İlk iş kodu geldiği anda eşik devreye girer. architecture-rules'un kendi testi
  yok (kuralları servislerin `ArchitectureTest`'i sınar). Exec dosyası olmayınca rapor ve denetim atlanır (`SKIPPED`).
* **`updateOpenApi` ölçülmez.** O da bir `Test` görevi ve sözleşme dosyasını yeniden yazıyor (ADR-0015). Rapor bütün
  `Test` görevlerine bağlanınca ilk denemede `integrationTest` ile aynı anda çalıştı ve ikisi de kırıldı. Bu
  görevin JaCoCo ajanı kapalı.
* **Rapor:** HTML (`build/reports/jacoco/test/html`) insan için, XML CI ve kapsam araçları (Codecov, Sonar) için.

### Ne nerede?

| Ne | Nerede |
|---|---|
| Kural, eşik, ölçülen görevler | build-logic `reservation.coverage.gradle.kts` |
| Uygulama (beş proje + platform-starter + architecture-rules) | build-logic `reservation.java-conventions.gradle.kts` |
| JaCoCo sürümü | `gradle/libs.versions.toml` (`jacoco`, Dependabot için `jacoco-agent`) |
| Kural metni | `arch/testing.md` kural 10 |

### Sonuçlar

* İyi: test edilmemiş satır ve dal raporda kırmızı. Kod incelemesinde "bu dalın testi nerede?" sorusu kanıta dayanır.
* İyi: testsiz büyük bir ekleme build'de yakalanır (denendi: 40 dallı testsiz bir sınıf inventory-service'i satırda
  %61, dalda %9'a düşürdü ve `check` kırıldı).
* İyi: tek yerde. Eşik ya da sürüm değişikliği beş projeye birden yansır.
* Kötü: proje bütününde ortalama. İyi test edilmiş büyük bir paket, testsiz küçük bir sınıfı gizleyebilir. Küçük
  testsiz eklemeler (bugünkü %95'ten %94'e) build'i kırmaz. Bunu şimdilik kod incelemesi yakalar; PR'da kapsam farkı CI adımında (step-01.21) değerlendirilecek.
* Kötü: kapsam testin doğruladığını göstermez. Doğrulamasız test de satırı kapsar. Testlerin gücünü mutasyon testi
  (PIT, step-03) ölçecek.
* Kötü: ajan her sınıfı yüklenirken enstrümante eder, testler biraz yavaşlar. Bu projede ayrıca ölçülmedi.

### Doğrulama

* Yedi projede `./gradlew build` geçti. Eşik denetimi platform-starter'da ve beş serviste çalıştı,
  architecture-rules'da `SKIPPED` oldu.
* XML raporu: platform-starter 528/553 satır, 149/197 dal; inventory-service 140/141 satır, 28/30 dal (yeni testten önce 138/141 ve 26/30). İskelet servislerde
  sınıf yok: `Application` hariç tutma çalışıyor.
* Negatif deneme: inventory-service'e testsiz `Discount` sınıfı eklendi. Sonuç: `Rule violated for bundle inventory-service:
  lines covered ratio is 0.61, but expected minimum is 0.80` ve `branches covered ratio is 0.09`, build kırıldı.
* `updateOpenApi` çalıştırıldı: `build/jacoco`'da yalnızca `test.exec` ve `integrationTest.exec` var, sözleşme dosyası
  değişmedi.
* step-05.14 (%87): platform-starter yeni testlerden önce satır 1181/1424 (%82.9), dal 323/404 (%80.0); yeni eşikte
  `lines covered ratio is 0.82, but expected minimum is 0.87` ve `branches covered ratio is 0.79`, build kırıldı. On bir
  yeni test dosyasıyla satır 1379/1424 (%96.8), dal 366/404 (%90.6), `./gradlew build` geçti; üretim kodu değişmedi.
  Servisler zaten üstündeydi: inventory %98.7 / %95.3, booking %97.3 / %98.6, payment %98.7 / %94.6 (satır / dal).
  Ayrıntılar `arch/steps/step-05.14.md`'de.

## Seçeneklerin Artı ve Eksileri

### JaCoCo (seçilen)

* İyi: Gradle'ın yerleşik eklentisi; rapor ve eşik görevleri hazır. Java'da fiili standart; Sonar, Codecov ve
  GitHub Actions eklentileri XML'ini okur.
* İyi: 0.8.14'ten beri Java 25'i resmi olarak destekler; 0.8.16 güncel sürüm.
* İyi: derleyicinin ürettiği kodu (record'un `equals`'ı, `enum`'un `values()`'u, Kotlin/Lombok'un ürettikleri) filtreler.
* Kötü: Gradle eklentisinin varsayılanı yalnızca `test` görevini ölçer. Ek test süitleri elle bağlanmalı.

### IntelliJ / Kover agent

* İyi: Kover Gradle eklentisi Kotlin projelerinde rahat; IntelliJ'in ajanı IDE ile aynı sonucu verir.
* Kötü: Java projelerinde yaygın değil. Kover'ın JaCoCo modu zaten JaCoCo kullanır.

### OpenClover

* İyi: test başına kapsam (hangi test hangi satırı çalıştırdı).
* Kötü: kaynak koduna enstrümantasyon, yavaş gelişim; Java 25 desteği belirsiz.

### Sabit alt eşik (seçilen)

* İyi: tek, açık bir sayı. Proje başına bakım yok.
* Kötü: bugünkü değerin çok altında kalan küçük gerilemeleri görmez.

### Cırcır (ratchet)

* İyi: her gerilemeyi yakalar.
* Kötü: proje başına ayrı sayı ve her iyileşmede güncelleme. Kod silmek (ölü kod temizliği) bile oranı düşürüp build'i
  kırabilir. Sayıyı yükseltmek için zayıf test yazma baskısı yaratır.

### Yalnızca rapor

* İyi: sayı hedef olmaz (Fowler).
* Kötü: rapora kimse bakmazsa yok hükmünde. Testsiz bir modül fark edilmeden gelir.

### Sınıf başına eşik

* Kötü: küçük sınıflarda (iki satırlık record, `enum`) oran 0 ya da 1. Yalancı ihlaller çok, istisna listesi büyür.

### Unit ve IT birlikte (seçilen)

* İyi: kodun gerçekten çalıştığı yer sayılır. Auto-configuration ve güvenlik zinciri ancak IT'de çalışır.
* Kötü: bir satırın hangi seviyede test edildiğini göstermez. `arch/testing.md` kural 2 (en alt uygun seviye) yine
  incelemeye kalır.

### İkisi ayrı eşikle

* Kötü: hangi kodun hangi seviyede test edileceğini sayıyla dayatır. platform-starter'da unit eşiği tutturmak için
  auto-configuration'a anlamsız unit testler yazmak gerekirdi.

### Yalnızca `test`

* Kötü: ölçüldü. platform-starter %46 görünür; gerçek durumu yansıtmaz.

## Ek Bilgiler

* **İlgili kararlar:** ADR-0006 (test stratejisi, süitler), ADR-0007 (build-logic), ADR-0015 (`updateOpenApi`),
  step-01.21 (CI), step-03 (PIT ile mutasyon testi).
* **Kaynaklar:**
  * [Gradle: The JaCoCo Plugin](https://docs.gradle.org/current/userguide/jacoco_plugin.html),
    [JacocoCoverageVerification](https://docs.gradle.org/current/dsl/org.gradle.testing.jacoco.tasks.JacocoCoverageVerification.html)
  * [JaCoCo: Coverage Counters](https://www.jacoco.org/jacoco/trunk/doc/counters.html),
    [Change History (0.8.14: Java 25)](https://www.jacoco.org/jacoco/trunk/doc/changes.html),
    [Sürümler (GitHub)](https://github.com/jacoco/jacoco/releases)
  * [Google Testing Blog: Code Coverage Best Practices (2020)](https://testing.googleblog.com/2020/08/code-coverage-best-practices.html)
  * [Google Testing Blog: Measuring Coverage at Google (2014)](https://testing.googleblog.com/2014/07/measuring-coverage-at-google.html)
  * [Martin Fowler: Test Coverage](https://martinfowler.com/bliki/TestCoverage.html)
  * [Kover](https://github.com/Kotlin/kotlinx-kover), [OpenClover](https://openclover.org/)
