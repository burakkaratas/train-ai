# step-05.14: SonarQube Cloud ve kalite kapısı

Karar: [ADR-0055](../adr/0055-sonarqube-cloud-kalite-kapisi.md) · Kapsam eşiği:
[ADR-0019](../adr/0019-test-kapsami-jacoco.md) (bu adımda güncellendi) · Issue: #7

## Bu adımda ne yaptık?

* Depo SonarQube Cloud'da tek proje olarak analiz ediliyor (`burakkaratas_train-ai`). Ayarlar kökte,
  `sonar-project.properties`'te.
* CI'da yeni bir `sonar` işi var ve build'den önce çalışıyor. Kapı düşerse sekiz build'in hiçbiri başlamaz.
* Kapı depoda kod olarak duruyor ve analizden sonra CI'da çalışıyor: `infra/sonar/quality-gate.sh`. Açık bir Blocker,
  High ya da Medium bulgu (eski adlarıyla BLOCKER, CRITICAL, MAJOR) işi düşürür. Ana dalda bütün koda, PR'da yalnızca
  PR'ın koduna bakılır. Sonar'ın kendi kapısı Sonar way de çalışıyor.
* Otomatik analizin bulduğu 15 ve ilk CI analizinin bulduğu 12 bulgu temizlendi (biri gerekçeli istisna). İlk 15'ten biri gerçek bir hataydı, biri kullanıcı girdisinde geri izleme
  riskiydi (ADR-0055, bölüm 5).
* Kapsam eşiği satırda ve dalda %87 (önce satır %80, dal %70). Eşiğin altında kalan platform-starter'a eksik testler
  yazıldı.
* Build işinde her denetim kendi adımında: derleme, stil, mimari, sözleşme, testler, kapsam, mutasyon. Görevler
  build-logic'te (`compileAll`, `codeStyle`, `architectureTest`).
* İmaj, Trivy, smoke, kurulum kodu, kind ve PR denetimleri de CI iş akışında ve kapıdan sonra; imaj sekiz build'in testlerinden de sonra (`bootBuildImage` test çalıştırmaz). Push başına dört yerine
  üç koşu, PR başına yedi yerine dört.

```text
sonar-project.properties                         tek proje: kaynak, test, derlenmiş sınıflar, SQL dışarıda
infra/sonar/quality-gate.sh                      kapı: açık Medium, High, Blocker bulguları sayar, iş özetine yazar
infra/sonar/setup.sh                             bir kerelik: otomatik analizi kapatır
.github/workflows/ci.yml                         sonar işi (build'den önce); build işinde adım adım denetimler;
                                                 image, config, smoke, terraform, kind ve PR denetimleri de burada
.github/workflows/image.yml, migrations.yml,     silindi: işleri ci.yml'de
  dependency-review.yml
infra/build-logic/.../reservation.error-prone    compileAll: bütün kaynak kümeleri, test yok
infra/build-logic/.../reservation.code-style     codeStyle: spotlessCheck ve bütün Checkstyle görevleri
infra/build-logic/.../reservation.java-conventions architectureTest: ArchitectureTest test'ten ayrıldı
infra/build-logic/.../reservation.coverage       satır ve dal %87
build.gradle.kts                                 kökte compileAll: sekiz build birden
```

## Öğrenilecekler

### Build'in kuralları neyi görmüyor?

Build'de beş araç var: Checkstyle ve Spotless biçime, Error Prone ve NullAway derleme anındaki hatalara, ArchUnit
bağımlılık yönüne, JaCoCo kapsama, PIT testlerin gücüne bakıyor. Sonar'ın ilk analizi bunların hiçbirinin görmediği
iki sorun buldu.

**Yutulan kesme isteği** (`java:S2142`). `RetryingSubscriptionStarter` Redis aboneliğini tekrar denerken
`Thread.sleep`'ten gelen `InterruptedException`'ı yakalıyor ve döngüye devam ediyordu. Kesme isteği, thread'i durdurmak
isteyenin (container'ın executor'ı) tek sinyali. Yakalanınca thread'in kesilme durumu silinir; kapanışta bekleyen bir
executor thread'in durduğunu hiç görmez. Düzeltme iki satır: durumu yeniden işaretle ve çık.

```java
} catch (InterruptedException e) {
    Thread.currentThread().interrupt();
    return;
}
```

**Kullanıcı girdisinde geri izleme** (`java:S8786`). `If-Match` başlığını okuyan desen
`\s*(W/)?"([^"]*)"\s*(?:,|$)` idi ve `find()` ile aranıyordu. Başlık istemciden gelir. Boşluklarla dolu, tırnaksız bir
başlıkta `find()` her başlangıç noktasını dener; her denemede `\s*` sona kadar gidip geri döner. İş karesel büyür
(ölçüm aşağıda).

İki değişiklik:

* **Sahiplenici niceleyiciler** (`*+`, `?+`): yakaladığını geri vermez. `\s*+` bir boşluğu aldıysa, eşleşme sonra düşse
  bile o boşluğu başka bir parçaya denemek için geri dönmez.
* **Aramak yerine o noktada denemek:** her etiket bir öncekinin bittiği yerde başlamalı. `find()` yerine
  `region(end, length).lookingAt()` yalnızca o noktada dener.

Aynı kural mimari kurallarındaki (`ConfigurationSecrets`) üç deseni de buldu. Orada girdi depodaki yapılandırma
dosyası, yani risk yok; ama düzeltme aynı ucuzlukta: `.*(password|secret).*` ile `matches()` yerine
`password|secret` ile `find()`.

### Kapı kod olarak

Sonar'ın varsayılan kapısı Sonar way yalnızca yeni koda bakar. Bulguları da önem derecesine göre değil, nota (A-E)
göre değerlendirir. Burada istenen: Medium ve üstü hiçbir bulgu yok, bütün kodda.

İlk deneme Sonar'da özel bir kapıydı ("Reservation", altı koşul). Kapı API'yle oluştu, ama projeye bağlanırken 403
döndü: `Organization ... is not allowed to modify Quality gates`. Belgelere bakınca neden belli oldu: SonarQube Cloud'un
ücretsiz planında özel kapı da özel kural profili de yok. Bu plan yalnızca salt okunur Sonar way'i kullanabiliyor.

Bu yüzden kapı CI'da. Analizden sonra betik Sonar'a sorar: açık bulgulardan hangilerinin etkisi Medium, High ya da
Blocker?

```bash
SONAR_TOKEN=<token> infra/sonar/quality-gate.sh                          # ana dal
SONAR_TOKEN=<token> SONAR_PULL_REQUEST=42 infra/sonar/quality-gate.sh    # PR
```

Sayı sıfırdan büyükse betik 1 ile çıkar ve bulgular iş özetinde bir tablo olur. PR analizinde Sonar yalnızca PR'ın
değiştirdiği kodun bulgularını kaydeder; ana dalda ise bütün koda bakılır. PR'da tarayıcı değişmeyen Java dosyalarını
da hedef dalın analiz önbelleğiyle atlar (`sonar.java.skipUnchanged=true`); PR parametreleri (`sonar.pullrequest.*`)
CI'da açıkça verilir.

Sonar way de çalışmaya devam eder: tarayıcı sonucunu bekler (`sonar.qualitygate.wait=true`). Bu bekleme ayrıca gerekli,
çünkü betik bulguları ancak analiz işlendikten sonra okuyabilir.

### İstisna da kod

Bir bulgu bazen yanlış alarmdır ya da bilerek kabul edilir. Panoda "kabul" işaretlemek kapıyı geçirir, ama gerekçesi
depoda görünmez ve kod incelemesinden geçmez. Bu yüzden istisnalar depoda:

* koda ait olan, kodun yanında: `@SuppressWarnings("java:S4502")` ve üstünde nedeni. Örnek: güvenlik zincirinde CSRF
  kapalı, çünkü kimlik `Authorization` başlığındaki token; çerez yok, tarayıcı başlığı kendiliğinden eklemez;
* koda bağlanamayan, `sonar-project.properties`'te (`sonar.issue.ignore.multicriteria`): kural, dosya deseni, gerekçe.
  Örnek: Gradle lock dosyası yok (`text:S8569`); kilitleme ayrı bir karar, step-05.16.

### Otomatik analiz neyi görmüyordu?

Otomatik analiz (Sonar'ın depoyu kendisinin okuması) 15 bulgu bulmuştu. Aynı kodun CI analizi 12 bulgu daha buldu.
Fark, CI'da tarayıcının elinde olanlar:

* **derlenmiş sınıflar ve kütüphaneler:** Spring'in güvenlik zinciri, JUnit'in `@BeforeEach`'i, AssertJ'nin tipleri
  ancak tip bilgisiyle tanınır (`java:S4502`, `java:S8745`, `java:S5845`, `java:S6856`);
* **kabuk betikleri ve Gradle dosyaları** (`shell:S7688`, `text:S8569`).

Ders: otomatik analizin "temiz" demesi CI analizinin de temiz diyeceği anlamına gelmiyor. İlk CI koşusu kırmızıydı.

### Analiz neden build'den önce?

Sonar Java'yı derlenmiş sınıflarla birlikte analiz eder (tip bilgisi, `sonar.java.binaries`). Bunun için testlerin
çalışması gerekmiyor, yalnızca derleme. `sonar` işi kökteki `./gradlew compileAll`'u çalıştırır: composite build sekiz
build'in bütün kaynak kümelerini derler. Sonra tarayıcı çalışır ve `sonar.qualitygate.wait=true` ile kapının sonucunu
bekler.

Bedeli: kapsam raporu yok, çünkü testler daha çalışmadı. Kapsamı her build'de JaCoCo denetliyor; Sonar'da kapsam
koşulu yok ve panoda yanıltıcı %0 görünmesin diye kapsam bütünüyle dışarıda (`sonar.coverage.exclusions=**/*`).

### Bir build, sekiz adım

Önceden build işi tek bir `./gradlew build` idi; bir şey düşünce hangisinin düştüğünü günlükten okumak gerekiyordu.
Şimdi her denetim kendi adımında:

| Adım | Görev |
|---|---|
| Derleme (Error Prone, NullAway) | `compileAll` |
| Biçim ve stil (Spotless, Checkstyle) | `codeStyle` |
| Mimari (ArchUnit) | `architectureTest` |
| Sözleşme testleri | `contractTest` |
| Testler (birim, entegrasyon) | `test integrationTest` |
| Kapsam (JaCoCo, satır ve dal %87) | `jacocoTestReport jacocoTestCoverageVerification` |
| Mutasyon (PIT) | `pitest` |
| Build | `build` |

`ArchitectureTest` bir JUnit sınıfı ve önceden `test` görevinde çalışıyordu. Ayrı adımda görünsün diye
`architectureTest` adlı kendi `Test` görevine taşındı; `test` görevi onu dışlıyor, iki kez koşmuyor. Sonraki adımlar
öncekinin çıktısını yeniden üretmez: Gradle görevi up-to-date görür.

### Bir push, tek CI koşusu

Önceden her push dört iş akışı başlatıyordu (CI, image, dependency-graph, dependency-submit), her PR yedi. image
ne kapıyı ne testleri bekliyordu: Sonar ya da bir test düşse de imajlar üretiliyor, kind cluster'ı kuruluyordu. Şimdi `ci.yml` hepsini topluyor:

```text
sonar ──┬── build (sekiz build, adım adım) ── image (beş servis) ──┬── smoke
        ├── config ────────────────────────────────────────────────┤
        └── terraform ─────────────────────────────────────────────┴── kubernetes (kind)
PR'da ayrıca: migrations, dependency-review
```

Üç iş akışı bilerek ayrı kaldı:

* **dependency-graph ve dependency-submit.** `workflow_run` bir iş akışı *bitince* tetiklenir, içindeki bir iş bitince
  değil. Grafik CI'ın içinde olsaydı gönderim bütün CI bitince olurdu. CI'ın içindeki `dependency-review` ise PR'ın
  grafiğini bekliyor; beklerken zaman aşımına düşerdi. Grafiği CI'ın kendi işinde göndermek mümkündü, ama o iş PR'ın
  Gradle betiklerini yazma token'ıyla çalıştırırdı (ADR-0021'in kaçındığı şey).
* **openapi.** `breaking-change` etiketi eklenince yalnızca kırıcı değişiklik denetimi yeniden çalışsın; sekiz build
  ve kind değil.

Sonuç: push'ta üç koşu, PR'da dört.

## Java özellikleri

Bu adımda yeni bir Java dili özelliği kullanılmadı. Sahiplenici niceleyiciler (`*+`, `++`, `?+`) ve
`Matcher.region(...)`, `lookingAt()` `java.util.regex`'te Java 1.4'ten beri var; bir JEP değil. Kesme isteğinin
yeniden işaretlenmesi (`Thread.currentThread().interrupt()`) de eski bir kural; sanal thread'lerde (JEP 444) de aynı
şekilde geçerli.

## Kendin dene

```bash
# Sonar'ın girdisi: bütün build'lerin bütün kaynak kümeleri, test çalışmaz
./gradlew compileAll

# Bir build'in denetimleri, CI'daki sırayla
cd booking-service
./gradlew compileAll codeStyle architectureTest
./gradlew test integrationTest
./gradlew jacocoTestReport jacocoTestCoverageVerification
open build/reports/jacoco/test/html/index.html

# Kapı: ana daldaki açık Medium, High, Blocker bulgular (proje açık, okumak için token yeter)
SONAR_TOKEN=<token> infra/sonar/quality-gate.sh

# Bir kerelik: otomatik analizi kapat (organizasyon yöneticisinin token'ıyla)
SONAR_TOKEN=<token> infra/sonar/setup.sh
```

Pano: <https://sonarcloud.io/project/overview?id=burakkaratas_train-ai>. CI'da `sonar` işinin adımında kapının sonucu ve
panonun bağlantısı var.

## Ölçüm

### Geri izleme: eski ve yeni `If-Match` deseni

Kötü girdi: `n` boşluk ve bir `x` (tırnak yok, hiçbir etiket eşleşmez). jshell'de, aynı döngüyle (JDK 25):

| `n` | eski (`find()`, açgözlü) | yeni (`lookingAt()`, sahiplenici) |
|---|---|---|
| 10 000 | 730 ms | 1 ms |
| 20 000 | 2 833 ms | 0 ms |
| 40 000 | 11 629 ms | 1 ms |

Girdi iki katına çıkınca eski desen dört kat yavaşlıyor: karesel. Tomcat'in başlık sınırı (Spring Boot'ta varsayılan
8 KB) saldırıyı sınırlıyordu, ama 8 000 boşluklu tek bir istek yine de yarım saniye işlemci yakardı.

### Kapsam

`test` ve `integrationTest` birlikte, JaCoCo'nun XML raporundan. Servislerin değerleri bu adımdan önceki CI koşusunun
raporlarından; bu adımda servis kodu yalnızca bir sabitin adıyla değişti.

| Proje | Satır | Dal |
|---|---|---|
| platform-starter, yeni testlerden önce | 1181/1424 (%82.9) | 323/404 (%80.0) |
| platform-starter, yeni testlerle | 1379/1424 (%96.8) | 366/404 (%90.6) |
| inventory-service | %98.7 | %95.3 |
| booking-service | %97.3 | %98.6 |
| payment-service | %98.7 | %94.6 |
| api-gateway | 13/13 | dal yok |
| notification-service, architecture-rules | ölçülecek sınıf yok | |

platform-starter'a on bir test dosyası geldi, üretim kodu değişmedi:

* `IdempotentRequestsIT`, `JdbcErrorMessageStoreIT`: Spring'siz, gerçek PostgreSQL'de. Tablo platformun kendi göç
  dosyasıyla açılır, sınıf servisteki gibi uygulamanın rolüyle yazar.
* Hata işleyici ve problem üretimi (`ReservationExceptionHandlerTest`, `ProblemFactoryTest`): Spring MVC'nin her hata
  türü kendi koduyla ve dilinde.
* Auto-configuration'ların koşullu dalları (`ApplicationContextRunner`): şema varken ve yokken, Redis varken ve
  kapalıyken.
* Hata mesajı kataloğunun Redis kopyası ve dinleyicisi, yönetim ucu, kimliği doğrulanmış kullanıcı çözümleyicisi.

PIT yeni testlerle 58 mutasyondan 53'ünü öldürdü (%91).

Hâlâ kapsanmayanlar: `RecordContractModelConverter`'ın 13 dalı, `PlatformMigrations` (Flyway'i integrationTest sınıf
yoluna eklemek gerekirdi), `IdempotentRequests`'te satırın talep ile okuma arasında kaybolduğu yarış yolu.

## Kır ve gör

### Kapı, düzeltmelerden önceki koda karşı

Bu adımın commit'inden önce ana dalda otomatik analizin bulguları duruyordu. Betik onlara karşı:

```text
$ SONAR_TOKEN=... infra/sonar/quality-gate.sh
### SonarQube Cloud: 15 bulgu (ana dal, bütün kod)
| SECURITY MEDIUM, MAINTAINABILITY LOW | `java:S2077` | `platform-starter/.../MonthlyPartitions.java:126` | ...
| RELIABILITY MEDIUM | `java:S2142` | `platform-starter/.../RetryingSubscriptionStarter.java:84` | Either re-interrupt ...
| MAINTAINABILITY BLOCKER | `java:S1845` | `booking-service/.../HoldRef.java:37` | Rename field "SECTION" ...
...
::error title=SonarQube Cloud::15 Blocker, High ya da Medium bulgu (ana dal, bütün kod)
$ echo $?
1
```

CI'da bu çıkış kodu `sonar` işini, o da build matrisini durdurur. Düzeltmeler push edilince aynı sorgu 0 döner.

### Özel kapıyı projeye bağlamak

```text
$ curl -u "$SONAR_TOKEN:" -X POST https://sonarcloud.io/api/qualitygates/select -d gateId=... -d projectKey=...
{"errors":[{"msg":"Organization '...' is not allowed to modify Quality gates"}]}   403
```

Kapının kendisi ve altı koşulu oluşmuştu (`api/qualitygates/list`'te görünüyordu). Bağlanamadığı için silindi.

### Kapsam eşiğinin altı

Yeni testler geçici olarak kaldırıldı, platform-starter'da:

```text
$ ./gradlew test integrationTest jacocoTestReport jacocoTestCoverageVerification
> Task :jacocoTestCoverageVerification FAILED
Rule violated for bundle platform-starter: lines covered ratio is 0.82, but expected minimum is 0.87
Rule violated for bundle platform-starter: branches covered ratio is 0.79, but expected minimum is 0.87
BUILD FAILED
```

Eski eşikte (satır %80, dal %70) aynı kod geçiyordu. Testler geri gelince `BUILD SUCCESSFUL`.

### Geri izleme

Ölçüm bölümündeki tablo: eski `If-Match` deseni 40 000 boşluklu bir başlıkta 11.6 saniye, yenisi 1 ms.

### İptal edilen kind işi

Birleşik CI'ın ilk koşusu `apply` sırasında elle iptal edildi. Her durumda çalışan `Destroy` adımı hemen düştü:
`Error acquiring the state lock: resource temporarily unavailable`. Kesilen `apply` yerel state'in kilidini hâlâ
tutuyordu. Makine geçici olduğu için bir şey sızmadı, ama adım kırmızıydı. `destroy` artık kilidi iki dakika bekliyor
(`-lock-timeout=2m`).
