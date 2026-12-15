# step-01.20: test kapsamı (JaCoCo)

Karar: [ADR-0019](../adr/0019-test-kapsami-jacoco.md)

## Bu adımda ne yaptık?

`arch/testing.md`'nin ilk kuralı "testi olmayan kod commit'lenmez" idi, ama bunu yalnızca göz denetliyordu. Bu adımda
**her projede kapsam ölçülüyor ve bir alt eşik build'i kırıyor**:

```text
./gradlew check
  > Task :jacocoTestCoverageVerification
  Rule violated for bundle event-service: lines covered ratio is 0.61, but expected minimum is 0.80
  Rule violated for bundle event-service: branches covered ratio is 0.09, but expected minimum is 0.70
BUILD FAILED
```

1. **Yeni convention plugin** `ticketing.coverage` (build-logic). `ticketing.java-conventions` uygular: platform-starter,
   architecture-rules ve beş servis. Sürüm `gradle/libs.versions.toml`'da (`jacoco = "0.8.16"`).
2. **Unit ve IT birlikte:** `test.exec` ve `integrationTest.exec` aynı raporda. Gradle'ın varsayılanı yalnızca `test`.
3. **Eşik:** proje bütününde satır en az %80, dal en az %70. `check` hem raporu hem denetimi çalıştırır.
4. **Ölçülmeyen:** kök paketteki `*Application` sınıfı (`main()`). Hiçbir test onu çağırmaz.
5. **`updateOpenApi`'nin ajanı kapalı:** o da bir `Test` görevi, kapsam verisi üretmesi gerekmiyor.
6. **Rapor:** `build/reports/jacoco/test/html/index.html` (insan), `.../jacocoTestReport.xml` (CI, step-01.21).
7. **İlk kullanım:** rapor event-service'te iki kırmızı dal gösterdi: domain'in boş ad ve boş mekân kuralı
   (`EVT-VAL-0001`, `0002`). `EventTest.nameAndVenueMustNotBeBlank` eklendi.

## Ölçüm

| Proje | Yalnızca unit | Yalnızca IT | Birlikte |
|---|---|---|---|
| platform-starter | satır %46.5, dal %49.7 | satır %92.4, dal %61.9 | satır %95.5, dal %75.6 |
| event-service | satır %90.1, dal %86.7 | satır %92.2, dal %70.0 | satır %99.3, dal %93.3 (yeni testten önce %97.9 ve %86.7) |
| gateway, booking, payment, notification | | | ölçülecek sınıf yok (yalnızca `main`) |
| architecture-rules | | | kendi testi yok: rapor ve denetim `SKIPPED` |

## Öğrenilecekler

* **Varsayılan yanıltır.** Gradle'ın `jacocoTestReport`'u yalnızca `test` görevini okur. platform-starter'ın
  auto-configuration'ı, güvenlik zinciri ve hata işleyicisi ancak uygulama ayağa kalkınca çalışıyor: unit testler
  satırların %46'sını, ikisi birlikte %95'ini kapsıyor.
* **Görev seçimi önemli.** İlk denemede rapor "bütün `Test` görevlerine" bağlandı. `updateOpenApi` de bir `Test` görevi:
  `integrationTest` ile aynı anda çalıştı, sözleşme dosyasını yazarken ikisi de kırıldı. Şimdi görevler adıyla seçiliyor.
* **Gradle API tuzağı:** `executionData(listOf(test, integrationTest))` bir **dosya kümesi** olarak yorumlandı ve
  `build/test-results/test/binary` okunmaya çalışıldı. Görev varyantı vararg ister: `executionData(*tasks)`.
* **Kapsam neyi söylemez?** Bir satırın **çalıştığını** söyler, sonucun **doğrulandığını** değil. `assertThat`'siz bir
  test de satırı kapsar. Testin gücünü mutasyon testi (PIT, step-03) ölçecek.
* **Kırmızı dal bir soru.** Boş ad kuralı test edilmemişti, çünkü web katmanının `@NotBlank`'i önce davranıyordu. Ama
  ileride Kafka'dan ya da toplu yüklemeden gelen bir istek web katmanından geçmez. Domain kuralının kendi testi olmalı.
* **Eşik bir alt sınır, hedef değil.** Bugünkü değerlerin altında: kodu kırmaz, testsiz büyük eklemeyi yakalar.
  Sayıyı yükseltmek için test yazılmaz; kırmızı satırın gerçekten test edilmesi gereken bir davranış olup olmadığına
  bakılır.
* **Ortalamanın zaafı.** Eşik proje bütününde. İyi test edilmiş büyük bir paket, testsiz küçük bir sınıfı gizler.
  Bu boşluğu şimdilik kod incelemesi kapatıyor; PR'da kapsam farkının gösterilmesi CI adımında (step-01.21) değerlendirilecek.
* **Boş bütün ihlal değildir.** Ölçülecek sınıfı olmayan gateway geçer. İlk iş kodu geldiği anda eşik devreye girer.

## Kendin dene

```powershell
cd event-service
./gradlew check
start build/reports/jacoco/test/html/index.html
```

Raporda `com.ticketing.event.domain` → `Event` → `Event.java`'ya girin. Yeşil satır çalıştı, kırmızı çalışmadı, sarı
satırda dallardan bazısı çalışmadı (fareyle üzerine gelince kaç daldan kaçı). Sonra yalnızca unit testlerin
kapsamını görün:

```powershell
./gradlew test jacocoTestReport -x integrationTest
```

Rapor değişmedi: `jacocoTestReport UP-TO-DATE` ve satır hâlâ 140/141. Neden? `build/jacoco/integrationTest.exec`
bir önceki çalıştırmadan duruyor ve rapor onu da okuyor. Temizleyip tekrar deneyin:

```powershell
./gradlew clean test jacocoTestReport -x integrationTest
```

Şimdi `build/jacoco`'da yalnızca `test.exec` var ve satır 127/141 (%90). Kırmızıya dönen 13 satır hangi sınıflarda?
Neden onları ancak IT çalıştırıyor?

## Alıştırmalar

1. **Eşiği kırın.** `domain`'e testi olmayan, birkaç `if` içeren bir sınıf ekleyin ve `./gradlew check` çalıştırın.
   Kaç satırlık kod event-service'i %80'in altına düşürüyor? Sınıfa bir test yazıp tekrar deneyin.
2. **Doğrulamasız test.** `nameAndVenueMustNotBeBlank`'teki `assertInvalid` çağrılarını
   `try { ... } catch (ValidationException ignored) {}` ile değiştirin. Kapsam değişiyor mu? Test hâlâ bir şey
   kanıtlıyor mu? (step-03'teki PIT bunu yakalayacak.)
3. **`main()`'i ölçün.** `ticketing.coverage.gradle.kts`'teki `notMeasured` listesini boşaltın. Hangi projeler kırılıyor,
   neden?
4. **Yalnızca unit.** `coveredSuites`'i `listOf("test")` yapın. platform-starter'ın kapsamı ne oluyor? Hangi paketler
   kırmızıya dönüyor ve neden unit testle test edilmiyorlar?
5. **Sınıf başına kural.** `rule { element = "CLASS" ... }` ile sınıf başına %80 isteyin. Hangi sınıflar ihlal ediyor?
   Bu ihlallerden kaçı gerçek bir test eksikliği?
6. **Raporu okuyun.** platform-starter'da en çok kırmızı dalı olan sınıf hangisi? Kırmızı dallardan birini seçin: test
   edilmeli mi, yoksa savunma amaçlı bir kontrol mü?

## Sonraki adım

`step-01.21`: sürekli entegrasyon (GitHub Actions, ADR-0020). Her proje her push'ta derlenir ve test edilir; kapsam eşiği CI'da da build'i kırar.
