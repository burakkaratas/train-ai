---
status: "accepted"
date: 2026-12-15
decision-makers: [proje ekibi]
---

# Bağımlılık güvenliği: Dependabot haftalık ve gruplu; OWASP dependency-check her gün, GitHub bağımlılık grafiği ve PR incelemesi; CVSS 7+ kırar

## Bağlam ve Problem

Yazdığımız kod birkaç bin satır; çalışan kodun büyük kısmı ise bağımlılıklardan geliyor. Bir servisin
`runtimeClasspath`'inde yaklaşık 100 jar var (ölçüldü: inventory-service 99, api-gateway 107), neredeyse hepsi geçişli,
sürümlerinin çoğu Spring Boot BOM'undan. Şimdiye kadar iki soru cevapsızdı:

1. **Kullandığımız bir sürümde bilinen bir açık var mı?** Açıklar kod değişmeden yayımlanır. Dün güvenli olan
   bağımlılık bugün olmayabilir.
2. **Sürümler kendiliğinden güncel kalıyor mu?** Hayır. Katalogdaki (`gradle/libs.versions.toml`) sürümler, sekiz
   Gradle wrapper'ı, CI'daki action SHA'ları (ADR-0020) ve `compose.yaml`'daki imajlar elle güncellenmedikçe yerinde
   kalıyor. Eskiyen sürüm, açığı geç alınan yama demektir.

Kural yine geçerli: her denetim yedi projenin hepsinde, ortak bir yerden (build-logic) uygulanır.

## Karar Etkenleri

* **Yerelde de çalışmalı.** Geliştirici aynı taramayı kendi makinesinde aynı sonuçla çalıştırabilmeli (ADR-0020).
* **Normal build'i kırılgan yapmamalı.** Her PR'ın ve `./gradlew build`'in dış bir veri kaynağına bağlı olması istenmez.
* **Yeni çıkan açığı yakalamalı.** Bunun için kod değişmeden düzenli tarama gerekir.
* **Gürültü az olmalı.** Her yeni sürüm için ayrı PR, düşük ağırlıklı her bulgu için kırmızı build bir süre sonra
  okunmaz.
* **Tedarik zinciri.** Yeni yayımlanan bir sürüm ele geçirilmiş olabilir; otomatik güncelleme onu hemen almamalı.
* **Gizli bilgi depoya girmemeli.** API anahtarları ortamdan gelmeli.

## Değerlendirilen Seçenekler

Açık tarama:

* OWASP dependency-check, build-logic'te (NVD)
* GitHub'ın kendi zinciri: Gradle bağımlılık grafiği + Dependabot uyarıları + dependency-review-action (GitHub
  Advisory Database)
* İkisi birden
* OSV-Scanner

Tarama zamanı ve eşik:

* Her gün ve elle; CVSS ≥ 7 kırar
* Her PR'da; CVSS ≥ 7 kırar
* Her gün; her ağırlık kırar

Sürüm güncelleme:

* Dependabot: haftalık, gruplu, bekleme süreli (cooldown)
* Dependabot: her bağımlılık ayrı, günlük
* Dependabot: aylık, gruplu
* Renovate

## Karar

**İkisi birden. dependency-check yedi projede her gün ve elle çalışır, PR'a giren açıklı bağımlılığı GitHub'ın
dependency review'ı durdurur; ikisi de CVSS 7 (yüksek) ve üstünde kırar. Sürümleri Dependabot haftada bir, gruplu
ve yayımlandıktan birkaç gün sonra önerir.**

İki tarayıcı iki farklı soruyu cevaplar ve iki farklı veri kaynağı kullanır:

|                  | dependency-check                         | GitHub zinciri                                         |
| ---------------- | ---------------------------------------- | ------------------------------------------------------ |
| Soru             | Şu anki bağımlılıklarda açık var mı?     | Bu PR açıklı bir bağımlılık getiriyor mu? (+ main'de uyarı) |
| Veri             | NVD (CPE eşleştirme) + CISA KEV          | GitHub Advisory Database (paket adı ve sürüm)          |
| Nerede           | Yerelde ve CI'da (`dependencyCheckAll`)  | Yalnızca GitHub'da                                     |
| Ne zaman         | Her gün 04:23 UTC ve elle                | Her PR'da; main'e her push'ta grafik güncellenir       |
| Gizli bilgi      | `NVD_API_KEY` (isteğe bağlı, önerilir)   | Yok (public depo)                                      |

NVD, CPE (ürün adı) eşleştirmesiyle çalışır: geniş kapsar ama yanlış eşleşme (false positive) üretebilir. GitHub
Advisory Database paket koordinatıyla (Maven `groupId:artifactId`) eşleşir: daha az yanlış alarm, ama yalnızca
GitHub'ın gözden geçirdiği danışmalar. Biri ötekinin kaçırdığını yakalayabilir.

### Ayrıntılar

* **build-logic `reservation.dependency-check`** (dependency-check 13.1.0), `java-conventions` uygular; yedi projede
  `dependencyCheckAnalyze`, kökte `dependencyCheckAll`.
  * **Yalnızca `runtimeClasspath`.** Test ve derleme araçları (Testcontainers, Checkstyle, Error Prone, JaCoCo)
    uygulamayla gitmez. Ölçüldü: kısıt olmadan inventory-service'te 159 jar taranıyor ve Checkstyle'ın bağımlılıkları
    build'i kırıyor; kısıtla 99 jar. Araçları Dependabot güncel tutar.
  * **`skipTestGroups = false`.** Eklentinin varsayılan kuralı adında "test" geçen configuration'ları ve onlardan
    türeyenleri atlar. Spring Boot eklentisi servislerin `runtimeClasspath`'ini `testAndDevelopmentOnly`'den türetir.
    Ölçüldü: kural açıkken beş serviste rapor **0 bağımlılık, 0 açık** dedi; platform-starter (Spring Boot eklentisi
    yok) 82 jar. Sessiz bir yanlış güvendi; taranacak configuration zaten açıkça seçili.
  * **`failBuildOnCVSS = 7.0`.** Eklentinin varsayılanı 11: build hiç kırılmaz.
  * **Her çağrıda çalışır** (`upToDateWhen { false }`). Gradle bağımlılıklar değişmedi diye görevi atlar; ama NVD her
    gün değişir. Ölçüldü: süresi geçmiş bir bastırma, görev atlandığı için build'i kırmadı.
  * **NVD anahtarı ortamdan:** `NVD_API_KEY`. CI'da depo secret'ı. Anahtarsız da çalışır, ama NVD istek sınırı
    yüzünden yavaştır. Ölçüldü (anahtarsız, boş veritabanı): ilk indirme ~25 dk, veritabanı ~245 MB.
  * **CISA KEV listesi CISA'nın GitHub yansısından.** KEV, bir CVE'nin gerçekte saldırıda kullanıldığını gösterir.
    `cisa.gov` bu makineden tarayıcı kimliğiyle de 403 döndü; aynı dosya `cisagov/kev-data`'dan okunur.
  * **Ağa çıkan, işimize yaramayan analizörler kapalı:** OSS Index (artık token istiyor), RetireJS, Node, .NET.
  * **Bastırma dosyası:** `gradle/dependency-check-suppressions.xml`, yedi build'in ortak dosyası. Her kayıt
    gerekçeli ve bitiş tarihli (`until`); tarih geçince açık yeniden kırar.
* **`dependency-check.yml`:** her gün ve elle; NVD veritabanı `actions/cache`'in ayrı `restore` ve `save` adımlarıyla
  taşınır. Birleşik `actions/cache` önbelleği yalnızca iş başarılıysa kaydeder; açık bulunup iş kırılınca güncellenen
  veritabanı kaybolur, ertesi gün baştan iner. Ayrı bir `dependencyCheckUpdate` adımı yok: 13.1.0'da o görev
  analizör ayarlarını (KEV adresi) uygulamıyor (ölçüldü: yansı adresine rağmen `cisa.gov`'a gitti); tarama
  veritabanını kendisi günceller. İş özetinde açık başına bir satır, raporlar 14 gün artifact.
* **GitHub zinciri:**
  * `dependency-graph.yml` (PR ve main): yedi build'in grafiği, matrisle, `contents: read`. Grafik yalnızca
    üretilir ve artifact olarak saklanır.
  * `dependency-submit.yml` (`workflow_run`): grafikleri gönderir, `contents: write`. `workflow_run` main'deki dosyayla
    çalışır, PR kodu çalıştırmaz; fork'tan gelen PR'ın kodu yazma yetkisine hiç dokunmaz. Gradle'ın önerdiği desen.
  * Grafikler matris değeriyle ayrılır (iş adı + matris), biri ötekini ezmez; gönderen iş tetikleyen koşunun bütün
    grafik artifact'lerini indirir (action'ın kaynağında görüldü).
  * **Kapsam (scope) açıkça:** `DEPENDENCY_GRAPH_RUNTIME_INCLUDE_CONFIGURATIONS: ^runtimeClasspath$`. Ayar yoksa
    eklenti hiçbir bağımlılığa kapsam atamaz; dependency review ise varsayılan olarak yalnızca `runtime` kapsamında
    kırar. Ayarsız inceleme hiçbir açıkta PR'ı kırmazdı.
  * `dependency-review.yml` (PR): `fail-on-severity: high`, `fail-on-scopes: runtime`. PR'ın grafiği build'den
    geldiği için 10 dakikaya kadar bekler (`retry-on-snapshot-warnings`).
* **`dependabot.yml`:**
  * Gradle: kök (katalog) ve yedi proje dizini (wrapper'lar). Sekiz wrapper tek PR'da (`group-by: dependency-name`);
    Dependabot `distributionSha256Sum`'ı da Gradle'ın `.sha256` dosyasından günceller (dependabot-core kaynağında
    görüldü). Spring Boot ve Spring Cloud aynı grupta: uyumsuz ikili çalışma anında kırılır.
  * GitHub Actions: SHA ve sürüm yorumu birlikte (ADR-0020).
  * Docker Compose: Keycloak hariç (sürümü üç yerde birlikte değişir: `compose.yaml`, `ReservationKeycloak.IMAGE`,
    `testcontainers-keycloak`); PostgreSQL'in büyük sürümü hariç (Keycloak 26.8: PostgreSQL 14-18). 2026-12-25'ten
    beri ClickHouse da hariç: üç yerde birlikte (`compose.yaml`, Helm values, `ReservationClickHouse.IMAGE`), CI'ın
    `infra-image` işi uyumsuzlukta düşer (#76) ve sürüm LTS'te kalır (26.8, ADR-0078/0079); aylık sürüm önerisi istenmez.
  * Haftalık, pazartesi 06:00 (İstanbul). Küçük sürüm ve yamalar tek PR, büyük sürüm ayrı.
  * **Cooldown:** yeni sürüm 3 gün (büyük sürüm 7 gün) bekletilir. Ele geçirilmiş bir paket sürümü çoğu zaman ilk
    günlerde fark edilip geri çekilir. Güvenlik güncellemeleri beklemez.
* **13.1.0 neden iki günlük?** Kendi cooldown kuralımızla çelişiyor; bilinçli: 13.1.0, NVD anahtarı olmadan kullanımı
  düzeltiyor (dependency-check#8716). Sonraki yükseltmeler Dependabot'tan, bekleme süresiyle gelir.

### Ne nerede?

| Dosya                                                     | Ne yapar                                                         |
| --------------------------------------------------------- | ---------------------------------------------------------------- |
| `build-logic/.../reservation.dependency-check.gradle.kts`   | Tarama ayarları; yedi projeye `java-conventions` ile              |
| `gradle/dependency-check-suppressions.xml`                | Bastırılan bulgular, gerekçe ve bitiş tarihiyle                  |
| `build.gradle.kts` (kök)                                  | `dependencyCheckAll`                                             |
| `.github/workflows/dependency-check.yml`                  | Günlük tarama, NVD önbelleği, iş özeti                           |
| `.github/scripts/dependency-check-summary.sh`             | JSON raporlarından özet tablosu                                  |
| `.github/workflows/dependency-graph.yml`, `dependency-submit.yml` | Bağımlılık grafiği: üret (okuma yetkisi), gönder (yazma)  |
| `.github/workflows/dependency-review.yml`                 | PR'a açıklı bağımlılık girerse kırılır                           |
| `.github/dependabot.yml`                                  | Sürüm güncellemeleri                                             |

### Sonuçlar

* İyi: yeni yayımlanan bir açık ertesi gün görülür, kod değişmese de.
* İyi: açıklı bir bağımlılığı getiren PR, main'e girmeden durur.
* İyi: sürümler haftada bir, toplu PR'larla güncel kalır; her PR yedi build'den geçer (ADR-0020).
* İyi: tarama yerelde CI'daki gibi çalışır: `./gradlew --continue dependencyCheckAll`.
* Kötü: iki tarayıcı, iki veri kaynağı; aynı açık iki yerde görünebilir, bastırma yalnızca dependency-check'te.
  GitHub tarafında bir uyarı arayüzden kapatılır ya da `allow-ghsas` ile geçilir.
* Kötü: dependency-check'in görevleri configuration cache'le uyumsuz (çalışma anında `Task.project`); Gradle her
  çağrıda uyarı listeler, build kırılmaz.
* Kötü: GitHub'da bir kerelik elle ayar gerekir (aşağıda); workflow dosyası bunları açamaz.
* Bilinen: bugünkü tek bulgu CVE-2026-54285, OpenTelemetry 1.68.0 (9 jar, Micrometer Tracing üzerinden, ADR-0016),
  CVSS 5.3 (orta): eşiğin altında, build geçer, özet tablosunda görünür.
* Bilinen: workflow'lar henüz GitHub'da çalışmadı (depo push edilmedi).

### GitHub'da bir kerelik ayar (push'tan sonra)

* Settings → Secrets and variables → Actions: `NVD_API_KEY` (anahtar: nvd.nist.gov).
* Settings → güvenlik bölümü (Advanced Security; eski adı Code security): Dependency graph, Dependabot alerts,
  Dependabot security updates açık.

### Doğrulama

Workflow'lar GitHub'da koşmadı; şunlar yerelde yapıldı:

* `actionlint` (1.7.12): altı workflow'da hata yok. `shellcheck`: üç betikte uyarı yok. `dependabot.yml`
  SchemaStore'un güncel şemasıyla geçerli (`check-jsonschema` 0.40.0; eski sürümün şeması Şubat 2026'da gelen
  `group-by`'ı tanımıyor).
* `./gradlew --continue dependencyCheckAll`, yedi build, güncel veritabanıyla: 2 dk 46 sn. architecture-rules 10,
  platform-starter 82, servisler 99-107 bağımlılık; CVE-2026-54285 (5.3) altı projede, build geçti.
* Eşik 5.0'a indirildi → build kırıldı. Aynı bulgu bitiş tarihi gelecekte olan bir kayıtla bastırıldı → geçti
  (9 bastırılmış açık). Bitiş tarihi geçmiş kayıtla → kırıldı. Aynı girdiyle ikinci çağrı da taramayı çalıştırdı.
* Özet betiği gerçek raporlarla, Ubuntu 24.04'ün `mawk`'ıyla da: açık başına tek satır.
* Normal build etkilenmedi: `./gradlew buildAll` geçti (tarama `check`'e bağlı değil).

## Seçeneklerin Artı ve Eksileri

### OWASP dependency-check (seçilen, GitHub zinciriyle birlikte)

* İyi: build-logic'te, yedi projede, yerelde de çalışır. HTML raporu her bulgunun neden eşleştiğini gösterir.
* İyi: bastırma dosyası depoda, gerekçeli ve süreli; kod incelemesinden geçer.
* Kötü: NVD'ye bağlı; ilk indirme uzun, CI'da önbellek şart. CPE eşleştirmesi yanlış alarm üretebilir.
* Kötü: varsayılanları tuzaklı (eşik 11, test configuration kuralı); ancak denenerek görüldü.

### GitHub'ın kendi zinciri (seçilen, dependency-check'le birlikte)

* İyi: public depoda ücretsiz, anahtar yok. PR'da yalnızca değişen bağımlılığa bakar: gürültüsüz.
* İyi: Dependabot uyarıları ve güvenlik PR'ları aynı grafikten.
* Kötü: yalnızca GitHub'da; yerelde yeniden üretilemez. Gradle için grafiği build göndermeli; fork'tan gelen PR'lar
  için iki ayrı workflow gerekir.
* Kötü: Gradle'da Dependabot, geçişli bir bağımlılıktaki açık için güvenlik PR'ı açamaz (GitHub belgesi); uyarı
  gelir, düzeltme elle (BOM ya da katalog).

### Yalnızca birisi

* dependency-check tek başına: PR'da açıklı bağımlılığı main'e girmeden durduracak bir şey yok (tarama günlük).
* GitHub zinciri tek başına: yerelde tarama yok; tek veri kaynağı.

### OSV-Scanner

* İyi: hızlı, açık kaynak, OSV veritabanı (GitHub danışmaları dahil).
* Kötü: Gradle'da `gradle.lockfile` (ya da `verification-metadata.xml`) ister. Yedi projede dependency locking'i
  açmak, her bağımlılık değişikliğinde kilit dosyalarını güncellemek demek; ayrı bir karar.

### Her gün ve elle, CVSS ≥ 7 (seçilen)

* İyi: normal PR'lar NVD'ye bağlı değil. Yeni açık ertesi gün görülür.
* Kötü: açık bir gün geç görülebilir. PR'a giren yeni bağımlılığı dependency review kapatır.

### Her PR'da

* Kötü: her PR NVD'nin erişilebilirliğine ve hızına bağlı olur; NVD yavaşken PR'lar takılır.

### Her ağırlık kırar

* Kötü: düşük ve orta ağırlıklı, çoğu zaman bizi etkilemeyen bulgular sürekli bastırma ister; kırmızı build alışkanlık
  olur. Bugünkü tek bulgu (orta) bile her gün kırardı.

### Dependabot haftalık, gruplu, cooldown (seçilen)

* İyi: haftada birkaç PR; her biri yedi build'den geçer. Spring Boot ile Spring Cloud ve sekiz wrapper birlikte.
* İyi: cooldown, yeni yayımlanmış ve ele geçirilmiş bir sürümü otomatik almayı önler.
* Kötü: sürüm bir hafta (ve cooldown kadar) geride kalabilir. Güvenlik güncellemeleri bundan etkilenmez.

### Dependabot günlük, ayrı ayrı

* Kötü: çok PR; her biri yedi build. Spring Boot ile Spring Cloud ayrı PR'larda gelir, tek başına uyumsuz olabilir.

### Dependabot aylık

* Kötü: sürümler bir ay geride kalabilir; toplu PR büyür, kırılınca hangi güncellemenin kırdığını bulmak zorlaşır.

### Renovate

* İyi: daha esnek yapılandırma (ör. birlikte yükselmesi gereken sürümleri birlikte güncelleme), birçok ekosistem.
* Kötü: ayrı bir GitHub uygulaması ya da self-hosted çalıştırma; depo zaten GitHub'da ve Dependabot yerleşik.
  İhtiyaçlarımızı (katalog, wrapper, Actions, compose, gruplama, cooldown) Dependabot karşılıyor.

## Ek Bilgiler

* **İlgili kararlar:** ADR-0002 (wrapper, `distributionSha256Sum`), ADR-0004 (Spring Boot BOM), ADR-0007 (build-logic),
  ADR-0012 ve ADR-0013 (Keycloak sürümü), ADR-0016 (Micrometer Tracing, OpenTelemetry), ADR-0020 (CI, SHA sabitleme).
* **Kaynaklar:**
  * [OWASP dependency-check](https://github.com/dependency-check/DependencyCheck),
    [Gradle eklentisi ayarları](https://dependency-check.github.io/DependencyCheck/dependency-check-gradle/configuration.html),
    [13.1.0 sürüm notları](https://github.com/dependency-check/DependencyCheck/releases/tag/v13.1.0)
  * [NVD API anahtarı](https://nvd.nist.gov/developers/request-an-api-key)
  * [CISA KEV verisi, GitHub yansısı](https://github.com/cisagov/kev-data)
  * [GitHub Docs: Dependabot options reference](https://docs.github.com/en/code-security/dependabot/working-with-dependabot/dependabot-options-reference),
    [Supported ecosystems and repositories](https://docs.github.com/en/code-security/dependabot/ecosystems-supported-by-dependabot/supported-ecosystems-and-repositories),
    [Changelog: group-by ile dizinler arası gruplama (2026-02)](https://github.blog/changelog/2026-02-24-dependabot-can-group-updates-by-dependency-name-across-multiple-directories/)
  * [dependabot-core: Gradle wrapper ayrıştırıcısı](https://github.com/dependabot/dependabot-core/blob/main/gradle/lib/dependabot/gradle/file_parser/distributions_finder.rb)
  * [Gradle: dependency-submission](https://github.com/gradle/actions/blob/main/docs/dependency-submission.md),
    [GitHub Dependency Graph Gradle Plugin (kapsamlar)](https://github.com/gradle/github-dependency-graph-gradle-plugin)
  * [actions/dependency-review-action](https://github.com/actions/dependency-review-action),
    [GitHub Docs: Dependency review](https://docs.github.com/en/code-security/concepts/supply-chain-security/dependency-review)
  * [OSV-Scanner: desteklenen kilit dosyaları](https://google.github.io/osv-scanner/supported-languages-and-lockfiles/)
  * [Renovate](https://docs.renovatebot.com/)

**Güncelleme (2026-12-17):** step-04.5'te sekizinci build `load-tests` geldi (ADR-0033). `ci.yml` ve
`dependency-check.yml` onu kapsıyordu, ama bağımlılık grafiği matrisi (`dependency-graph.yml`) ve Dependabot'un Gradle
dizinleri kapsamıyordu: Gatling'in bağımlılıkları grafikte yoktu, wrapper'ı güncellenmiyordu. İkisine de eklendi.
Ayrıca `dependency-submit` ilk günden beri her koşuda kırılıyordu: "The Dependency graph is disabled for this
repository". Bu bir depo ayarıydı, kod değil. Dependabot uyarıları açıldı (`PUT /repos/{owner}/{repo}/vulnerability-alerts`,
bağımlılık grafiğini de açar); grafik o günden beri gönderiliyor, açık uyarı yok.

**Güncelleme (2026-12-25, #45):** zamanlanmış `dependency-check` 2026-12-16'dan beri her gün düştü: altı gün NVD 429
(API anahtarı yok, veritabanı hiç inmedi), iki gün Maven Central 429 (işin Gradle önbelleği yalnızca başarıda kaydediliyor,
hiç kaydedilmemişti; sekiz build sıfırdan çözülüyordu). Değişiklikler: anahtar (`NVD_API_KEY`, depo secret'ı) yoksa iş
taramaya girmeden açık bir hatayla düşer; Gradle önbelleği kendi anahtarı yoksa CI'ın bir build'ininkinden geri yüklenir;
zamanlanmış koşu düşünce `dependency-check` etiketli açık issue'ya yorum yazılır (yoksa açılır), ayrı ve yalnızca
`issues: write` yetkili bir işte. Alternatif değerlendirildi: anahtarsız da günlük çalışan Dependabot uyarıları (GitHub
Advisory Database, bağımlılık grafiği her push'ta) ve her push'ta imajların Trivy kapısı var; dependency-check NVD'nin CVSS
eşiğini (7.0) ve KEV'i ekliyor, kalır. Soru kullanıcıya sorulmadı, önerilen seçildi (2026-12-25). Anahtarı depo sahibi
alır ve secret olarak ekler.

**Güncelleme (2027-01-02, #45):** NVD anahtarı artık gerekmiyor. Veri API'den değil, NVD'nin yayımladığı toplu dosyalardan
iner (`nvd.datafeedUrl`, dependency-check'in belgelediği yol). Ölçüldü (yerel, derleme dahil): boş veritabanıyla bütün
projeler 7 dk 47 sn, dolu veritabanıyla 1 dk 44 sn. Sorulmadı, önerilen seçildi.

* **Neden API ve anahtar değil:** dışarıdan alınacak, saklanacak ve yenilenecek bir gizli bilgi gerekmez; yerelde de
  ayarsız çalışır. NVD dosyaları bırakırsa anahtarlı API'ye dönülür.
* **Bedeli 1, dosyalar bazen bir iki hafta yenilenmiyor** (dependency-check belgesi). Tarama o sırada yeşil kalır ama yeni
  açığı görmez; `nvd-feed-age.sh` son dosya yedi günden eskiyse işi düşürür.
* **Bedeli 2, sunucu yavaşlayabiliyor.** İlk denemede tek bir dosyanın zaman aşımı bir projeyi taranmamış bıraktı, eklenti
  yeniden denemedi. `dependency-check.sh` yalnızca veri indirme hatasında en çok üç kez dener.
* **İlk tam taramanın bulgusu:** CVE-2026-52746 (7.5, `com.dashjoin:jsonata`, yedi serviste), yanlış eşleşme. Açık npm
  paketinin düzenli ifadesinde; Java uyarlaması kötü girdiyi (40.000 tekrar) 2 ms'de reddetti. 2027-06-30'a kadar bastırıldı.
* **Kaynak:** [dependency-check: NVD yansıları ve toplu dosyalar](https://dependency-check.github.io/DependencyCheck/data/mirrornvd.html)
