---
status: "accepted"
date: 2026-12-19
decision-makers: [proje ekibi]
---

# Kod kalitesi SonarQube Cloud'da tek projede analiz edilir; CI'da build'den önce, MAJOR ve üstü bir bulgu kapıyı ve build'i durdurur; kapı depoda kod olarak

## Bağlam ve Problem

Kod kalitesini bugün beş araç denetliyor, hepsi build'in içinde:

* Checkstyle ve Spotless (ADR-0008);
* Error Prone ve NullAway (ADR-0009);
* ArchUnit (ADR-0010);
* JaCoCo (ADR-0019);
* PIT (ADR-0028).

Her biri kendi kuralını uyguluyor, ama tek bir pano yok. Bir araç kuralı olmayan şeyi de görmüyor. Örnekler:

* `InterruptedException`'ı yutan bir `catch`;
* kullanıcının gönderdiği başlığı okuyan, geri izlemeye açık bir düzenli ifade;
* bir sabitle bir alanın yalnızca büyük-küçük harfle ayrılması.

Soru: kod kalitesi tek bir panoda, CI'da bir kapıyla nasıl denetlenir? Şu alt sorular da cevaplanmalı:

* Hangi platform?
* Sekiz bağımsız Gradle build'i (ADR-0005) bir projede mi, sekiz projede mi?
* Analiz pipeline'ın neresinde?
* Kapı neye bakar?
* Var olan araçlarla çakışan kurallar ne olur?

## Karar Etkenleri

* Bir bulgu build'e geçmeden yakalanır: kalite kapısı build'den önce (istek).
* MAJOR ve üstü (MQR'de Medium, High, Blocker) bulgu build'i kırar (istek).
* Kapının kuralı depoda yazılı ve tekrar uygulanabilir; panoda elle tıklanmış bir ayar değil.
* PR'da yalnızca PR'ın getirdiği kod değerlendirilir ve sonuç PR'da görünür.
* Aynı şeyi iki araç denetlemez (#7). Kapsamı JaCoCo denetler (ADR-0019), mutasyonu PIT.
* Sır en az yerde. Dependabot'un ve fork'ların PR'ları sırları görmez; onların build'i bekletilmez.

## Değerlendirilen Seçenekler

Platform:

* SonarQube Cloud (açık depo için ücretsiz)
* SonarQube Community Build 26.12.0.136340: yerelde compose, CI'da her işte geçici bir sunucu
* Qodana Community for JVM
* Yalnızca var olan araçlar, gerekirse SpotBugs ya da PMD

Projenin biçimi:

* Tek proje: depo kökünden tek SonarScanner CLI koşusu
* Monorepo: her Gradle build'i ayrı proje, her biri kendi Gradle eklentisiyle (`org.sonarqube` 7.6.0.18749)

Pipeline'daki yer:

* Build'den önce: yalnızca derlenir, test çalışmaz
* Build'den sonra: kapsam raporlarıyla birlikte

Kapı:

* Sonar'da özel kapı: MAJOR, CRITICAL ve BLOCKER bulgu sayısı sıfır (ana dalda bütün kod, PR'da yeni kod)
* Sonar way (varsayılan): yeni kodda bulgu yok, kapsam en az %80, tekrar en çok %3, güvenlik noktaları gözden geçirilmiş
* Sonar way ve CI'da bulgu sayımı: analizden sonra açık Medium, High ve Blocker bulgular API'den sayılır

İş akışları:

* Bugünkü gibi ayrı (CI, image, PR denetimleri ayrı dosyalarda)
* Tek CI, bağımlılık grafiği ve OpenAPI ayrı
* Tam tek koşu: grafik CI'ın kendi işinde, yazma yetkisiyle gönderilir

## Karar

Seçilenler:

* platform **SonarQube Cloud**: proje `burakkaratas_train-ai`, organizasyon `burakkaratas`;
* **tek proje**, depo kökünden SonarScanner CLI ile;
* analiz **build'den önce**;
* kapı **CI'da**: analizden sonra `infra/sonar/quality-gate.sh` açık Medium, High ve Blocker bulguları sayar, biri bile
  varsa iş düşer; Sonar'ın kendi kapısı Sonar way de çalışır;
* kapsam Sonar'a **gönderilmez**;
* imaj, Trivy, smoke, kurulum kodu, kind ve PR denetimleri de **tek CI iş akışında** ve kapıdan sonra (bölüm 7).

### 1. CI: `sonar` işi, build'den önce

`.github/workflows/ci.yml`'da yeni `sonar` işi. `build` matrisi ona bağlı (`needs: sonar`): kapı düşerse sekiz build'in
hiçbiri başlamaz.

1. Bütün geçmişle checkout (`fetch-depth: 0`): Sonar yeni kodu ve satırın yazarını git'ten bulur.
2. `./gradlew compileAll`: kökteki composite build sekiz build'in bütün kaynak kümelerini derler, test çalışmaz.
   Her build'deki `compileAll` görevi build-logic'te (`reservation.error-prone`); build işinin derleme adımı da onu
   kullanır (bölüm 6).
3. `SonarSource/sonarqube-scan-action` v8.5.1 (commit SHA'sıyla). Tarayıcı CLI'ın imzası GPG ile doğrulanır.
   Kütüphaneler Gradle'ın önbelleğinden (`sonar.java.libraries`). `sonar.qualitygate.wait=true`: tarayıcı analizin
   işlenmesini ve Sonar way'in sonucunu bekler, Sonar way düşerse iş düşer.
4. `infra/sonar/quality-gate.sh`: projenin kapısı (bölüm 3). Bulgular iş özetinde bir tablo.

PR'da analiz PR analizidir: tarayıcıya `sonar.pullrequest.key`, `branch` ve `base` açıkça verilir. Sonar yalnızca
PR'ın değiştirdiği kodun bulgularını kaydeder; Java çözümleyicisi değişmeyen dosyaları hedef dalın analiz
önbelleğiyle atlar ya da kısaltır (`sonar.java.skipUnchanged=true`; belge varsayılanı yazmadığı için açıkça). Derleme
yine bütün build'lerdir: değişen dosyanın tip bilgisi bağımlı olduğu kodun sınıflarından gelir.

v9.0.0 bu adımdan üç gün önce çıktı; projenin yedi günlük bekleme kuralı (Dependabot `cooldown`) nedeniyle v8.5.1.

Token yoksa (Dependabot'un ve fork'ların PR'ları) analiz atlanır, iş geçer, build bekletilmez. Ana daldaki analiz
birleştirmeden sonra yine çalışır.

### 2. Tek proje

Ayarlar depo kökünde `sonar-project.properties`'te:

* kaynak ve test bütün depo; test kodu kaynak kümesinin adından ayrılır (`src/test`, `src/integrationTest`,
  `src/contractTest`, fixture'lar, Gatling);
* `sonar.java.binaries` ve `sonar.java.test.binaries` derlenmiş sınıflar;
* `sonar.java.source=25`.

Sekiz build tek panoda (#7). Monorepo düzeni her build için ayrı proje, ayrı kapı ve sekiz ayrı analiz demekti. Gradle
eklentisi composite build'in included build'lerini tek projede toplamıyor.

### 3. Kapı kod olarak

İlk tasarım Sonar'da özel bir kapıydı ("Reservation", altı koşul: `blocker_violations`, `critical_violations`,
`major_violations` ve `new_*` karşılıkları > 0). Kapı ve koşulları API'yle oluştu, ama projeye bağlanamadı:
`api/qualitygates/select` 403 döndü ("Organization ... is not allowed to modify Quality gates"). SonarQube Cloud'un
ücretsiz (Free) planında özel kapı ve özel kural profili yok; yalnızca salt okunur Sonar way var. Özel kapı Team,
Enterprise ve açık kaynak (OSS) planlarında. Plan değiştirilmedi, kapı silindi; kural CI'a taşındı.

`infra/sonar/quality-gate.sh` analizden sonra `api/issues/search`'e sorar:

| Ne | Değer |
|---|---|
| Etki (`impactSeverities`) | `BLOCKER`, `HIGH`, `MEDIUM`; güvenlik, güvenilirlik ve bakım niteliklerinin hepsinde |
| Durum (`issueStatuses`) | `OPEN`, `CONFIRMED`: kabul edilen ya da yanlış alarm işaretlenen bulgu sayılmaz |
| Ana dal | bütün kod |
| PR (`pullRequest`) | yalnızca PR'ın bulguları: Sonar PR analizinde yalnızca değişen kodu kaydeder |

Sayı sıfırdan büyükse betik 1 ile çıkar, bulgular iş özetinde bir tabloda. MQR'deki etkiler eski önem derecelerinin
karşılığı: Medium MAJOR, High CRITICAL, Blocker BLOCKER.

Sonar way de çalışmaya devam eder: tarayıcı sonucunu bekler (`sonar.qualitygate.wait`). Bu bekleme ayrıca gerekli:
betik bulguları ancak analiz işlendikten sonra okuyabilir. Sonar way yeni kodda tekrar ve gözden geçirilmemiş güvenlik
noktası da sorar; bunlar da işi düşürür. Kapsam koşulu kapsam gönderilmediği için değerlendirilmez (bölüm 4).

Otomatik analizi bir kerelik `infra/sonar/setup.sh` kapatır (`api/autoscan/activation`): CI analiziyle aynı projede
çalışamaz.

Taban sıfır: ilk analizden önce otomatik analizin bulduğu 15 bulgu temizlendi (bölüm 5). Bu yüzden ana daldaki
"bütün kod" kuralı da "yeni bulgu yok" demek.

### 4. Kapsam ve mutasyon Sonar'da değil

Analiz testlerden önce çalıştığı için kapsam raporu yok. `sonar.coverage.exclusions=**/*`: panoda %0 görünmez,
kapsam koşulu yok. Kapsamı her build'de JaCoCo denetliyor (ADR-0019, bu adımdan beri satır ve dal %87).

PIT sonuçlarını Sonar'a taşıyan eklentiler (sonar-pitest, mutation-analysis) yıllardır güncellenmiyor. Mutasyon
skoru PIT'te kalır (ADR-0028).

### 5. İlk bulgular

Otomatik analiz 15 bulgu buldu; hepsi MAJOR ya da BLOCKER.

| Kural | Nerede | Ne yapıldı |
|---|---|---|
| `java:S2142` | `RetryingSubscriptionStarter` | gerçek hata: `InterruptedException` yutuluyordu, thread'in kesilme durumu kayboluyordu. Yeniden işaretlenir |
| `java:S8786` | `ExpectedVersion` (`If-Match` başlığı) | kullanıcı girdisi: niceleyiciler sahiplenici, arama yerine o noktada eşleştirme (`lookingAt`) |
| `java:S8786` ×3 | `ConfigurationSecrets` (mimari kuralı) | `.*` ile sarmalı desen yerine `find()`, sahiplenici niceleyiciler |
| `java:S1845` | `HoldRef.Quantity` | `SECTION` sabiti `section` alanından yalnızca harf büyüklüğüyle ayrılıyordu: `SECTION_CODE` |
| `java:S2077` ×2 | `MonthlyPartitions` | DDL'de tablo adı parametre olamaz; adlar kurucuda `IDENTIFIER`'a karşı doğrulanıyor. Gerekçesiyle `@SuppressWarnings("java:S2077")` |
| `plsql:*` ×7 | Flyway göçleri | Sonar'ın SQL çözümleyicisi Oracle'ın PL/SQL'i, göçler PostgreSQL (CHAR yerine VARCHAR2 önerisi). `**/*.sql` analiz dışı; göçler zaten değiştirilmez |

İlk CI analizi 12 bulgu daha buldu. Otomatik analiz derlenmiş sınıfları, test kodunu, kabuk betiklerini ve Gradle
dosyalarını görmüyordu. Sonar way de yeni kodun güvenlik notu C olduğu için düştü.

| Kural | Nerede | Ne yapıldı |
|---|---|---|
| `java:S4502` ×2 | ana güvenlik zinciri, belge zinciri | CSRF kapalı: kimlik `Authorization` başlığındaki token, oturum ve çerez yok (`STATELESS`). Gerekçesiyle `@SuppressWarnings("java:S4502")` |
| `java:S8745` ×2 | iki sözleşme taban sınıfı (`BookingBase`) | iki `@BeforeEach`: JUnit sıralarını garanti etmez. Tek `@BeforeEach`, hazırlık sırayla |
| `java:S6856` | `ThreadInfoController` | `{version}` metot düzeyindeydi; diğer controller'lar gibi sınıf düzeyinde (`@RequestMapping`) |
| `java:S5845` | `ThreadInfoControllerWebTest` | JSON değeri `false` ile `isEqualTo`: `asBoolean().isFalse()` |
| `shell:S7688` ×5 | `infra/sonar/quality-gate.sh` | `[` yerine `[[` |
| `text:S8569` | `build.gradle.kts` | Gradle lock dosyası yok. Sürümler katalogda sabit, dinamik sürüm yok, geçişliler BOM'larda (ADR-0004). Kilitleme ve doğrulama ayrı karar (step-05.16); o zamana kadar `sonar-project.properties`'te gerekçeli istisna |

İstisnalar iki yerde ve ikisi de depoda: koda ait olan `@SuppressWarnings("java:...")` ile kodun yanında, koda
bağlanamayan (Gradle dosyası) `sonar.issue.ignore.multicriteria` ile `sonar-project.properties`'te. Panoda "kabul"
işaretlemek kapıyı geçirir ama gerekçesi depoda görünmez; bu yüzden kullanılmaz.

### 6. Build işinde her denetim ayrı adım

Build işi tek bir `./gradlew build` değil; her denetim kendi adımında, CI'da adıyla görünür. Hangi denetimin
düştüğü günlük okunmadan anlaşılır.

| Adım | Görev | Karar |
|---|---|---|
| Derleme (Error Prone, NullAway) | `compileAll` | ADR-0009 |
| Biçim ve stil (Spotless, Checkstyle) | `codeStyle` | ADR-0008 |
| Mimari (ArchUnit) | `architectureTest` | ADR-0010 |
| Sözleşme testleri | `contractTest` | ADR-0048 |
| Testler (birim, entegrasyon) | `test integrationTest` | ADR-0006 |
| Kapsam (JaCoCo, satır ve dal %87) | `jacocoTestReport jacocoTestCoverageVerification` | ADR-0019 |
| Mutasyon (PIT) | `pitest` | ADR-0028 |
| Build | `build` (geri kalanı) | |

Görevler build-logic'te; yerelde `./gradlew build` hepsini birlikte çalıştırır, kural aynı. `ArchitectureTest`
artık `test`'te değil, kendi görevinde çalışır: iki kez koşmaz. Sonraki adım öncekinin çıktısını yeniden üretmez
(up-to-date).

### 7. Tek CI iş akışı

Bu adıma kadar her push dört, her PR yedi ayrı iş akışı başlatıyordu (CI, image, dependency-graph, dependency-submit;
PR'da ayrıca dependency-review, Migrations, OpenAPI). image kalite kapısını beklemiyordu: kapı düşse de imajlar
üretiliyor, kind cluster'ı kuruluyordu. Artık:

| İş akışı | İşler | Neden |
|---|---|---|
| `ci.yml` | `sonar`; ondan sonra `build` (sekiz), `config`, `terraform`; build'lerden sonra `image` (beş); `smoke`, `kubernetes`; PR'da `migrations`, `dependency-review` | bir push'un sonucu tek koşuda; imaj yalnızca kapıdan ve testlerden geçmiş koddan (`bootBuildImage` test çalıştırmaz) |
| `dependency-graph.yml` | grafik, salt okuma | ayrı kalmalı: `dependency-review` PR'ın grafiğini bekler ve `workflow_run` bir iş akışı **bitince** tetiklenir. Grafik CI'ın içinde olsaydı gönderim bütün CI bitince olurdu; CI'ın içindeki inceleme onu beklerken zaman aşımına düşerdi |
| `dependency-submit.yml` | grafiği gönderir, yazma yetkisi | ADR-0021'in güvenlik ayrımı: yazma token'ı PR'ın kodunu çalıştırmayan işte. Grafiği CI'ın kendi işinde göndermek tek koşu yapardı ama PR'ın Gradle betiklerini yazma token'ıyla çalıştırırdı; değerlendirildi, seçilmedi |
| `openapi.yml` | kırıcı değişiklik (PR) | `breaking-change` etiketi eklenince yalnızca bu denetim yeniden çalışır, sekiz build ve kind değil |
| `dependency-check.yml`, `load-test.yml` | zamanlanmış | push'a bağlı değil |

Sonuç: push'ta üç koşu (CI ve grafiğin iki yarısı), PR'da dört (artı OpenAPI). İş adları değişmedi (dal koruması yok,
zorunlu denetim adı yok).

### Sonuçlar

* İyi, çünkü build'in kurallarının görmediği hatalar yakalanıyor. İlk analizde biri gerçek bir hata, biri kullanıcı
  girdisinde geri izleme riskiydi.
* İyi, çünkü kapı build'den önce: kalite sorunu olan bir commit dakikalarca test çalıştırmaz, imaj üretmez, cluster
  kurmaz.
* İyi, çünkü bir push'un sonucu tek CI koşusunda; iş akışları listesinde push başına üç satır (önce dört, PR'da yedi).
* Kötü, çünkü imaj ve kind işleri artık Sonar'ı ve sekiz build'i bekler: push'tan kind'ın bitişine kadar süre analiz ve en uzun
  build kadar uzar (step-05.14'te 2 ve 6 dk).
* İyi, çünkü kapının kuralı depoda; panoda değiştirilemez, değişikliği PR'da görünür.
* Kötü, çünkü iki kapı var: projenin kuralı ve Sonar way. Sonar way yeni koddaki tekrar ya da gözden geçirilmemiş bir
  güvenlik noktası için de işi düşürür.
* Kötü, çünkü Sonar'ın PR yorumu ve panodaki kapı rozeti Sonar way'i gösterir; projenin kapısının sonucu CI'da.
* İyi, çünkü PR'da Sonar yalnızca PR'ın kodunu değerlendirir ve sonucu PR'a yazar.
* Kötü, çünkü dış bir servise ve kişisel bir token'a bağlı. Ücretsiz planda organizasyon token'ı yok; token sahibinin
  hesabına bağlı.
* Kötü, çünkü build'den önceki iş bütün build'leri bir kez derler: CI'ın toplam süresi uzar.
* Kötü, çünkü build işinde her adım ayrı bir Gradle çağrısı. Yapılandırma önbelleği açık, ama her çağrı görev
  grafiğini yeniden kurar; adım başına birkaç saniye eklenir.
* Kötü, çünkü Dependabot ve fork PR'ları analiz edilmez; bir sorun birleştirmeden sonra ana dalda görünür.
* Kötü, çünkü kapsam Sonar'da yok; iki yerde aranır (Sonar ve JaCoCo'nun iş özeti).
* Nötr: SQL analiz dışı; PostgreSQL için Sonar'ın bir çözümleyicisi yok.

### Doğrulama

Ölçümler step-05.14'ün belgesinde (`arch/steps/step-05.14.md`).

CI (e52c7e8, [koşu 50515192788](https://github.com/burakkaratas/train-ai/actions/runs/50515192788)): 18 iş yeşil,
2 iş atlandı (`migrations` ve `dependency-review` yalnızca PR'da çalışır). `sonar` (Sonar way ve "Medium ve üstü bulgu
yok" kapısı), `build` (her denetim ayrı adım, JaCoCo satır ve dal %87), `image`, `config`, `terraform`, `smoke` ve
`kubernetes` yeşil.

## Seçeneklerin Artıları ve Eksileri

### SonarQube Cloud

[SonarQube Cloud](https://www.sonarsource.com/open-source-editions/),
[Monorepo](https://docs.sonarsource.com/sonarqube-cloud/analyzing-source-code/monorepo-support),
[Plan karşılaştırması](https://docs.sonarsource.com/sonarqube-cloud/administering-sonarcloud/managing-subscription/subscription-plans)

* İyi, çünkü açık depo için ücretsiz.
* Kötü, çünkü ücretsiz planda özel kapı ve özel kural profili yok (yalnızca Sonar way); onlar Team, Enterprise ve OSS
  planlarında. Bu organizasyon ücretsiz planda: kapı CI'da (bölüm 3).
* İyi, çünkü PR analizi ve PR yorumu var; yeni kod PR'ın kendisi.
* Kötü, çünkü dış servis; yerelde aynı pano yok.

### SonarQube Community Build 26.12

[Sürüm duyurusu](https://community.sonarsource.com/t/sonarqube-community-build-26-12-0-136340-released/192653),
[Yeni kod](https://docs.sonarsource.com/sonarqube-community-build/user-guide/about-new-code)

* İyi, çünkü hesap ve sır yok; sürümü ve digest'i sabit bir imajdan.
* Kötü, çünkü PR ve dal analizi yok. CI'daki geçici sunucunun geçmişi yok; "yeni kod" anlamsız kalır.

### Qodana Community for JVM

[Qodana](https://www.jetbrains.com/help/qodana/qodana-jvm-community.html)

* İyi, çünkü IntelliJ'in denetimleri; açık kaynak için ücretsiz.
* Kötü, çünkü token ve hesap yine gerekir; kapı ve kapsam panosu daha zayıf.

### Yalnızca var olan araçlar

* İyi, çünkü yeni araç yok.
* Kötü, çünkü ilk analizdeki altı Java bulgusunun hiçbirini bugünkü araçlar yakalamadı.

### Tek proje, SonarScanner CLI

[SonarScanner CLI](https://docs.sonarsource.com/sonarqube-cloud/analyzing-source-code/scanners/sonarscanner-cli),
[sonarqube-scan-action](https://github.com/SonarSource/sonarqube-scan-action)

* İyi, çünkü tek pano, tek kapı, tek analiz.
* Kötü, çünkü Gradle eklentisi değil: derlenmiş sınıfların ve kütüphanelerin yolu elle verilir.

### Monorepo, Gradle eklentisi

[SonarScanner for Gradle](https://docs.sonarsource.com/sonarqube-cloud/analyzing-source-code/scanners/sonarscanner-for-gradle)

* İyi, çünkü sınıf yolu Gradle'dan, kesin; build başına kapı.
* Kötü, çünkü sekiz proje, sekiz analiz. Kurulumu panoda sekiz kez.

### Build'den önce

* İyi, çünkü hızlı geri bildirim; kalite sorunu olan kod test çalıştırmaz.
* Kötü, çünkü kapsam yok.

### Build'den sonra

* İyi, çünkü kapsam raporları da Sonar'a gider.
* Kötü, çünkü build'in sonucunu bekler; kapı build'i durduramaz.

### Sonar'da özel kapı

[Kalite kapıları](https://docs.sonarsource.com/sonarqube-cloud/standards/managing-quality-gates/introduction-to-quality-gates/)

* İyi, çünkü sonuç panoda, kapı rozetinde ve PR yorumunda; tek kapı.
* Kötü, çünkü ücretsiz planda yok: kapı oluştu, projeye bağlanırken 403.

### Sonar way

* İyi, çünkü varsayılan; ayar yok.
* Kötü, çünkü yalnızca yeni koda bakar ve bulguları önem derecesine göre değil, notla (A-E) değerlendirir; ana dalda
  eski koddaki bir MAJOR bulgu kapıyı düşürmez. Salt okunur, koşulları değiştirilemez.

### Sonar way ve CI'da bulgu sayımı (seçilen)

[Issues API](https://sonarcloud.io/web_api/api/issues/search)

* İyi, çünkü ücretsiz planda çalışır; kural istendiği gibi: Medium ve üstü bir bulgu, ana dalda bütün kodda.
* İyi, çünkü kural depoda, kırk satırlık bir betik; bulgular iş özetinde.
* Kötü, çünkü iki kapı; panodaki rozet projenin kuralını göstermez.

### Ayrı iş akışları

* İyi, çünkü her dosya küçük ve tek konulu.
* Kötü, çünkü push başına dört, PR başına yedi koşu; imaj ve kind kalite kapısını beklemez.

### Tek CI, grafik ve OpenAPI ayrı (seçilen)

[workflow_run](https://docs.github.com/actions/reference/workflows-and-actions/events-that-trigger-workflows#workflow_run)

* İyi, çünkü push'un sonucu tek koşuda ve her şey kapıdan sonra.
* İyi, çünkü yazma token'ı yine PR kodunu çalıştırmayan işte (ADR-0021).
* Kötü, çünkü hâlâ üç satır: `workflow_run` iş akışı bitince tetiklenir, grafik ayrı kalmak zorunda.

### Tam tek koşu

* İyi, çünkü push başına bir koşu.
* Kötü, çünkü grafiği gönderen iş PR'ın Gradle betiklerini yazma token'ıyla çalıştırır; fork PR'ında token salt okur
  olduğundan gönderim ve inceleme hiç çalışmaz.

## Ek Bilgiler

* İlgili: ADR-0005 (bağımsız build'ler), ADR-0008, ADR-0009, ADR-0010, ADR-0019 (kapsam, bu adımda %87), ADR-0020
  (Actions SHA'ları), ADR-0021 (Dependabot), ADR-0028 (PIT).
* İş: #7.
