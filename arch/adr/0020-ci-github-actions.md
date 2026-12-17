---
status: "accepted"
date: 2026-12-15
decision-makers: [proje ekibi]
---

# CI: GitHub Actions'ta yedi build'in hepsi matrisle, action'lar SHA ile sabit; API sözleşmesinde kırıcı değişiklik PR'ı kırar

> **Değişti (2026-12-15, step-02.2'den sonra):** Gradle önbelleği `basic` sağlayıcıdan proje başına `actions/cache`'e
> geçti. Bkz. aşağıdaki "Değişiklik: proje başına Gradle önbelleği".

## Bağlam ve Problem

Şu ana kadar bütün denetimler yalnızca geliştiricinin makinesinde çalışıyordu: derleme, Error Prone ve NullAway
(ADR-0009), Spotless ve Checkstyle (ADR-0008), unit ve IT testleri (ADR-0006), ArchUnit (ADR-0010), OpenAPI sözleşme
testi (ADR-0015), kapsam eşiği (ADR-0019). Biri `./gradlew build` çalıştırmayı unutursa kırık kod main'e girer.

Ayrıca bazı hatalar yalnızca başka bir makinede görünür. Bu adımda bir tane bulundu:
`platform-starter/gradlew` git'te `100644` (çalıştırılamaz) olarak kayıtlıydı. Windows'ta dosya izni olmadığı için
step-01.14'ten beri kimse fark etmedi. Linux runner'da `./gradlew` "Permission denied" verip işi kırardı.

İstenenler:

1. Her push'ta ve her PR'da, temiz bir makinede, yerelde çalışan denetimlerin **aynısı**.
2. API sözleşmesinde **kırıcı değişikliğin** (ADR-0015'in dosyası) PR'da yakalanması. OpenAPI sözleşme testi kodun
   dosyayla aynı olduğunu garanti eder; ama dosyanın kendisinin istemciyi bozacak şekilde değişip değişmediğine bakmaz.
3. Bunları yaparken CI'ın kendisinin bir saldırı yüzeyi olmaması (tedarik zinciri, token yetkisi).

Kararlar: hangi CI platformu, işler nasıl bölünür, action'lar nasıl sabitlenir, sözleşme farkı hangi araçla ve ne
sonuçla denetlenir, kapsam CI'da nasıl görünür, Gradle önbelleği nasıl tutulur.

## Karar Etkenleri

* **Yerel ve CI aynı komut.** CI'a özgü kural yok: `./gradlew build` ne yapıyorsa CI da onu yapar.
* **Hiçbir proje atlanmaz.** Servisler build-logic'i ve platform-starter'ı kaynaktan derler (ADR-0005). Ortak koddaki
  bir değişiklik her servisi etkiler.
* **Kırılan yer hemen belli.** Yedi build'den hangisinin kırıldığı loglarda aranmamalı.
* **En az yetki, sabit bağımlılık.** İşler depoya yazmaz. Üçüncü taraf kod sürümü değişince sessizce farklı kod çalışmaz.
* **Veri dışarı çıkmaz.** Sözleşme dosyaları ve raporlar üçüncü taraf bir servise yüklenmez.
* **Yerelde de doğrulanabilir.** CI'daki betikler geliştiricinin makinesinde de aynı sonucu verir.

## Değerlendirilen Seçenekler

**Platform:** GitHub Actions · GitLab CI · Jenkins

**İşlerin yapısı:**

* Matris: yedi build, her seferde hepsi
* Matris + yol filtresi (yalnızca değişen projeler)
* Tek iş: kök composite build'in `buildAll`'u

**Action'ların sürümü:** tam commit SHA'sı · sürüm etiketi (`@v7`)

**Sözleşme farkı:**

* oasdiff CLI, imaj özetiyle (digest) sabitlenmiş Docker imajı
* oasdiff'in GitHub action'ı
* OpenAPITools `openapi-diff`

**Kırıcı değişiklik bulunursa:** PR kırılır (bilinçliyse etiketle geçer) · yalnızca uyarı

**Kapsam:** iş özeti + rapor artifact'ı · üçüncü taraf action'la PR yorumu · yalnızca artifact

**Gradle önbelleği:** `basic` (açık kaynak) · `enhanced` (varsayılan, ticari bileşen) · önbelleksiz

## Karar

**GitHub Actions. Yedi build matriste paralel, her seferde hepsi. Action'lar tam SHA ile sabit. Sözleşme farkını
digest'i sabit oasdiff imajı denetler; kırıcı değişiklik PR'ı kırar, `breaking-change` etiketi bilinçli kabulü
işaretler. Kapsam iş özetine yazılır, raporlar artifact olur. Gradle önbelleği açık kaynak `basic` sağlayıcı.**

**`.github/workflows/ci.yml`** (push → main, her PR, elle):

```yaml
permissions:
  contents: read                     # hiçbir iş depoya, PR'a, pakete yazmaz
jobs:
  build:
    strategy:
      fail-fast: false               # bir proje kırılınca diğerleri sürer
      matrix:
        project: [architecture-rules, platform-starter, api-gateway, inventory-service,
                  booking-service, payment-service, notification-service]
    steps:
      - actions/checkout (persist-credentials: false)
      - actions/setup-java (temurin 25)
      - gradle/actions/setup-gradle (validate-wrappers, cache-provider: basic, PR'da salt okunur önbellek)
      - ./gradlew build                                   # yereldeki komutun aynısı
      - .github/scripts/coverage-summary.sh >> $GITHUB_STEP_SUMMARY
      - actions/upload-artifact: <proje>/build/reports/   # test, kapsam, Checkstyle; 7 gün
```

**`.github/workflows/openapi.yml`** (yalnızca PR; etiket eklenip çıkarılınca da):

1. PR'ın kodu ve PR'ın **hedef dalındaki** sözleşmeler (`base.sha`, yalnızca `*/src/main/openapi/openapi.yaml`, sparse
   checkout) ayrı klasörlere alınır.
2. `.github/scripts/openapi-breaking.sh` her servisin iki sürümünü `oasdiff breaking --fail-on ERR` ile karşılaştırır.
   Hatalar GitHub işareti (annotation) olarak dosyaya, liste iş özetine yazılır.
3. Kırıcı değişiklik varsa iş kırılır. PR'da `breaking-change` etiketi varsa liste yine yazılır ama iş geçer.
   Doğru yol çoğunlukla yeni bir API sürümüdür (`/api/v2`, ADR-0011).

Ayrıntılar:

* **Matris, filtresiz.** Duvar saati en yavaş işin süresi kadar. Yol filtresinin kazandıracağı dakika, yanlış bir
  filtrenin kırık bir servisi yeşil göstermesi riskine değmez.
* **SHA sabitleme.** Etiket taşınabilir, commit SHA'sı taşınamaz. Mart 2025'te `tj-actions/changed-files`'ın bütün
  sürüm etiketleri, CI'daki gizli bilgileri iş loguna yazdıran bir commit'e taşındı; action'ı 23.000'den fazla depo
  kullanıyordu (CVE-2025-30066). SHA'nın yanındaki yorum (`# v7.0.1`) insan içindir. Sürüm yükseltmeyi Dependabot
  önerecek (step-01.22).
* **Neden oasdiff'in action'ı değil?** Action'ın varsayılanı `review: true`: iki sözleşmeyi her PR'da oasdiff.com'a
  yüklüyor. Action zaten aynı imajın (`tufin/oasdiff:v1.45.0`) üstüne bir betik. İmajı digest'le doğrudan çalıştırmak
  yüklemeyi, token ihtiyacını ve bir ara katmanı kaldırıyor. Aynı komut yerelde de çalışıyor.
* **Neden `basic` önbellek?** `setup-gradle` v6'nın varsayılanı `enhanced`: kullanım koşulları kabul edilerek yüklenen
  kapalı kaynaklı bir kütüphane (`gradle-actions-caching`). `basic`, `actions/cache` üstünde açık kaynak bir katman.
  Önbelleği yalnızca main yazar; PR'lar okur, böylece bir PR önbelleği zehirleyemez.
* **Wrapper doğrulama.** `setup-gradle` depodaki sekiz `gradle-wrapper.jar`'ın SHA-256'sını Gradle'ın yayınladığı
  listeyle karşılaştırır. Dağıtımın kendisini `distributionSha256Sum` doğrular (ADR-0002).
* **Token.** `persist-credentials: false`: checkout'un token'ı `.git/config`'e yazılmaz, Gradle ve testler onu
  okuyamaz. Tetikleyici `pull_request`, `pull_request_target` değil: fork'tan gelen PR'ın kodu gizli bilgilere ve
  yazma yetkisine erişemez.
* **Keycloak.** IT'ler Testcontainers'la gerçek Keycloak başlatır (ADR-0013). Ubuntu runner'da Docker hazır; ek ayar yok.

### Ne nerede?

| Ne | Nerede |
|---|---|
| Build matrisi | `.github/workflows/ci.yml` |
| Sözleşme farkı | `.github/workflows/openapi.yml`, `.github/scripts/openapi-breaking.sh` |
| Kapsam özeti | `.github/scripts/coverage-summary.sh` |
| Kurallar | Değişmedi: build-logic, platform-starter, architecture-rules (CI yalnızca çalıştırır) |

### Sonuçlar

* İyi: main'e giren her commit temiz bir Linux makinesinde yedi build'den geçer. Kırılan proje matris satırında görünür.
* İyi: API'yi bozan değişiklik incelemeden önce görünür; hangi uç noktada, hangi alanda olduğu dosyada işaretlidir.
* İyi: CI'ın yetkisi okuma; üçüncü taraf kod sabit; hiçbir veri dışarı yüklenmez.
* İyi: betikler yerelde de çalışır. Bir hata CI'da beklemeden ayıklanır.
* Kötü: her koşuda yedi iş. Altı iş Keycloak imajını (473 MB) çeker. Public depolarda dakika ücretsiz; özel depoda
  maliyet olur.
* Kötü: SHA'lar elle okunmaz. Sürümü yorumdan öğreniriz; yükseltme Dependabot'a kalır (step-01.22).
* Kötü: etiketle kabul edilen kırıcı değişiklik yine de istemcileri bozar. Etiket bir kayıttır, çözüm değil.
* Bilinen: workflow henüz GitHub'da çalışmadı (depo henüz push edilmedi). Yerel doğrulama aşağıda.

### Doğrulama

Workflow GitHub'da koşmadı; şunlar yerelde yapıldı:

* `actionlint` (1.7.12, Docker): iki workflow'da hata yok. `shellcheck`: iki betikte uyarı yok (ilk sürümdeki iki stil
  uyarısı düzeltildi).
* Sözleşme betiği, CI'daki klasör düzeniyle (`.base/` + PR kodu), gerçek sözleşmelerle:
  * değişiklik yok → beş servis "kırıcı değişiklik yok", çıkış 0, özet boş;
  * inventory-service yanıtından `venue` silindi → 6 hata (her uç nokta), çıkış 1;
  * `name`'in `maxLength`'i 200'den 100'e → `request-property-max-length-decreased`, çıkış 1;
  * aynı değişiklik ve `ALLOW_BREAKING=true` → liste yazıldı, çıkış 0;
  * yanıta isteğe bağlı alan → kırıcı değil, çıkış 0;
  * eski sürümde olmayan servis → "yeni servis; atlandı".
* Kapsam betiği gerçek raporlarla: platform-starter `%95.5 (528/553)` ve `%75.6 (149/197)`; gateway "ölçülecek sınıf
  yok"; architecture-rules "rapor yok".
* `git ls-tree`: sekiz `gradlew` ve iki betik `100755`.
* Temiz bir klonda, Linux container'ında (`eclipse-temurin:25-jdk`), yedi proje için
  `./gradlew build -x integrationTest -x jacocoTestReport -x jacocoTestCoverageVerification`: hepsi geçti (derleme,
  218 birim testi, Checkstyle). `gradlew` izin hatası olsaydı burada görülürdü.
* **Doğrulanamayan:** Keycloak kullanan IT'ler (dolayısıyla kapsam eşiği) container'ın içinden çalışmadı. Testcontainers
  Docker soketiyle konteyner başlattı ama iç içe Docker ağı onlara ulaşamadı (önce Keycloak'ın `health/ready`
  ucu, sonra Ryuk `172.17.0.1`). Bu yerel kurulumun sınırı; GitHub runner'ında Testcontainers doğrudan runner'ın
  Docker'ını kullanır. IT'ler ve eşik Windows'ta her adımda geçiyor; Linux'ta ilk kez ilk push'ta koşacak.

## Seçeneklerin Artı ve Eksileri

### GitHub Actions (seçilen)

* İyi: depo GitHub'da; PR durumu, işaretler ve iş özeti aynı yerde. Public depoda ücretsiz.
* Kötü: YAML ve üçüncü taraf action'lar; tedarik zinciri riski SHA sabitlemeyle yönetilmeli.

### GitLab CI

* İyi: olgun, kendi runner'ını barındırmak kolay.
* Kötü: depoyu ya da aynasını GitLab'a taşımak gerekir.

### Jenkins

* Kötü: sunucuyu biz işletiriz (güncelleme, eklenti güvenliği). Bu ölçekte gereksiz.

### Matris, her seferde hepsi (seçilen)

* İyi: hiçbir proje atlanmaz; kırılan proje adıyla görünür; paralel.
* Kötü: değişmeyen projeler de derlenir.

### Matris + yol filtresi

* İyi: daha az iş dakikası.
* Kötü: filtre bağımlılık grafiğinin elle yazılmış bir kopyası. build-logic, platform-starter, `gradle/`, `keycloak/`
  realm dosyası... biri unutulursa kırık servis yeşil görünür.

### Tek iş: `buildAll`

* İyi: en basit.
* Kötü: sırayla çalışır (yerelde ölçülen ~10 dk); kırılan proje logda aranır; bir kırılma diğerlerini durdurabilir.

### Tam commit SHA'sı (seçilen)

* İyi: değişmez; GitHub'ın güvenlik rehberinin önerisi; depo politikasıyla zorunlu kılınabilir.
* Kötü: okunmaz, yorum gerekir; elle yükseltmek zahmetli (Dependabot çözer).

### Sürüm etiketi

* Kötü: etiketin işaret ettiği kod değişebilir (tj-actions olayı).

### oasdiff CLI, digest'le sabit imaj (seçilen)

* İyi: 100'ü aşkın kırıcı değişiklik kuralı, OpenAPI 3.1; GitHub işaret biçimi (`--format githubactions`) hazır.
* İyi: hiçbir veri yüklenmez; yerelde aynı komut.
* Kötü: Docker gerekir (runner'da var).

### oasdiff'in action'ı

* Kötü: varsayılan olarak sözleşmeleri oasdiff.com'a yükler (`review: true`) ve PR'a yorum yazmak için token ister.
  Kapatılabilir, ama yanlış bir varsayılanı her workflow'da hatırlamak gerekir.

### OpenAPITools `openapi-diff`

* İyi: Java kütüphanesi; Gradle görevi olarak bağlanabilir.
* Kötü: kırıcı değişiklik kuralları oasdiff kadar kapsamlı belgelenmemiş; GitHub işaret biçimi yok.

### Kırıcı değişiklik PR'ı kırar (seçilen)

* İyi: API'yi bozmak bilinçli bir karar olur ve PR'da kaydı kalır (etiket).
* Kötü: bilinçli değişiklikte bir adım daha (etiket).

### Yalnızca uyarı

* Kötü: yeşil bir PR'daki uyarı gözden kaçar.

### İş özeti + artifact (seçilen)

* İyi: üçüncü taraf action'a PR yazma izni verilmez; betik 40 satır ve yerelde çalışır.
* Kötü: PR'ın hedef dala göre kapsam farkı yok; değişen dosyaların kapsamı ayrıca gösterilmez.

### PR yorumu (üçüncü taraf action)

* İyi: değişen dosyaların kapsamı PR'da görünür.
* Kötü: `pull-requests: write` izni; fork PR'larında çalışmaz ya da `pull_request_target` gerektirir (fork'un koduna
  yazma yetkili token vermek).

### `basic` önbellek (seçilen)

* İyi: açık kaynak; ek koşul yok.
* Kötü: yalnızca Gradle kullanıcı klasörünü saklar; `enhanced`'in ince ayarları (klasör dahil/hariç) yok.

### `enhanced` önbellek

* Kötü: kapalı kaynaklı bileşen, kullanım koşulları kabul edilerek; Gradle koşulların bu bileşene nasıl uygulandığının
  açık olmadığını kendisi kabul etti.

## Değişiklik: proje başına Gradle önbelleği (2026-12-15)

**Problem.** İlk push'lardan beri her push'ta birkaç iş Maven Central'dan `429 Too Many Requests` alıp kırılıyordu;
işi yeniden çalıştırmak bazen bir, bazen iki denemede geçiyordu. Neden önbellekti, ağ değil:

* `basic` sağlayıcının anahtarı `setup-java-<işletim sistemi>-<mimari>-gradle-<build dosyalarının hash'i>`. İş adı ve
  matris değeri anahtarda yok: CI'ın yedi işi ve dependency-graph'ın yedi işi **aynı anahtarı** kullanıyordu. Anahtarı
  bir iş ayırıp yalnızca kendi projesinin bağımlılıklarını kaydediyor, öbürleri "Unable to reserve cache ... another
  job may be creating this cache" uyarısıyla hiçbir şey kaydedemiyordu.
* `basic` yedek anahtar (restore-keys) kullanmıyor: build dosyalarından biri (ör. `libs.versions.toml`) değişince anahtar
  tutmuyor, önbellek boş başlıyordu ("Basic caching did not find an entry to restore").
* Sonuç: on dört iş aynı anda bütün bağımlılıkları Maven Central'dan indiriyordu. Depodaki önbelleklerde CI'ın hiçbir
  proje önbelleği yoktu (`gh cache list`).

**Karar.** `setup-gradle`'da `cache-provider: external`; Gradle kullanıcı klasörünü (`~/.gradle/caches`,
`~/.gradle/wrapper`) doğrudan `actions/cache/restore` ve `actions/cache/save` saklar:

* **Anahtar proje başına:** `gradle-home-v1-<işletim sistemi>-<proje>-<build dosyalarının hash'i>`. Yedek anahtar
  `gradle-home-v1-<işletim sistemi>-<proje>-`: build dosyaları değişince aynı projenin en yeni önbelleği gelir, yalnızca
  değişen bağımlılıklar iner.
* **Yalnızca main yazar** (PR'lar okur, önbellek zehirlenmez), **yalnızca build geçtiyse.** Anahtarlar
  değiştirilemez: ilk sürümde kırılan koşular da kaydediyordu ve 429 ile yarıda kalan booking-service koşusu tam
  anahtara 129 MB'lık yarım bir önbellek bıraktı (öbürleri ~520 MB). Sonraki koşular onu "tam isabet" sayıp hiç
  tamamlamayacaktı. Kırılan koşu kaydetmez; sonraki koşu yedek anahtardan eski ama tam önbelleği alır. Tam anahtar geri
  yüklendiyse de kaydedilmez.
* **dependency-graph** aynı anahtarı **yalnızca okur**. CI ile aynı anda başlar; o da kaydetseydi iki iş aynı anahtar
  için yarışırdı.
* **dependency-check** (tek iş, yedi build) kendi anahtarını tutar: `gradle-home-v1-<işletim sistemi>-dependency-check-`.
* **dependency-submit** Gradle çalıştırmaz; `cache-provider` hiç verilmediği için varsayılan `enhanced` sağlayıcı
  çalışıp boş önbellekler kaydediyordu (`gradle-home-v2|...|submit`, 0 MB). Ona da `external` verildi.

**Değerlendirilip seçilmeyenler.**

* **Yeniden deneme** (Gradle'ın iç ayarı `org.gradle.internal.repository.*`): belgelenmemiş iç ayar; Sonatype
  429 için yeniden denemenin sorunu çoğu zaman büyüttüğünü, trafiği azaltmak gerektiğini söylüyor.
* **Ayna** (Google'ın Maven Central aynası ya da bir depo yöneticisi): trafiği Maven Central'dan alır ama güvenilen
  kaynağa bir taraf daha ekler. Önbellek düzeldikten sonra 429 sürerse yeniden değerlendirilir.
* **dependency-graph'ı CI'dan sonra çalıştırmak** (`workflow_run`): tam anahtar tutardı ama PR'larda grafiği
  geciktirir; yedek anahtarla önceki önbellek zaten geliyor.

**Bedel.** Depo başına önbellek sınırı 10 GB; dolunca GitHub en az kullanılanı siler. Proje başına bir önbellek
(yüzlerce MB) ve build dosyası değiştikçe yeni bir anahtar: eski anahtarlar kendiliğinden düşer. Değişiklikten sonraki
ilk push'ta yeni anahtarların hiçbiri yok; o koşu bir kez daha soğuk başlar.

* **İlgili kararlar:** ADR-0002 (wrapper, `distributionSha256Sum`), ADR-0005 (bağımsız build'ler), ADR-0011 (API
  sürümü), ADR-0015 (sözleşme dosyası), ADR-0019 (kapsam), step-01.22 (Dependabot: action'lar ve Gradle bağımlılıkları).
* **Kaynaklar:**
  * [GitHub Docs: Secure use reference (SHA sabitleme, GITHUB_TOKEN yetkileri)](https://docs.github.com/en/actions/reference/security/secure-use)
  * [GitHub changelog: SHA sabitlemeyi zorunlu kılan politika (2025-08)](https://github.blog/changelog/2025-08-15-github-actions-policy-now-supports-blocking-and-sha-pinning-actions/)
  * [CISA: tj-actions/changed-files tedarik zinciri saldırısı (CVE-2025-30066)](https://www.cisa.gov/news-events/alerts/2025/03/18/supply-chain-compromise-third-party-github-action-cve-2025-30066),
    [Unit 42 analizi](https://unit42.paloaltonetworks.com/github-actions-supply-chain-attack/)
  * [Gradle: Building with GitHub Actions](https://docs.gradle.org/current/userguide/github-actions.html),
    [setup-gradle](https://github.com/gradle/actions/blob/main/docs/setup-gradle.md),
    [Gradle blog: Choice, Clarity, and the Future of Caching in Gradle Actions](https://blog.gradle.org/choice-clarity-future-caching-gradle-actions)
  * [oasdiff](https://github.com/oasdiff/oasdiff), [oasdiff-action](https://github.com/oasdiff/oasdiff-action)
  * [OpenAPITools openapi-diff](https://github.com/OpenAPITools/openapi-diff)
  * [actionlint](https://github.com/rhysd/actionlint), [ShellCheck](https://www.shellcheck.net/)
  * [Sonatype: 429 Too Many Requests ve Maven Central kullanım sınırları](https://central.sonatype.org/faq/429-error/)
  * [Gradle blog: Maven Central trafiğini azaltmak](https://blog.gradle.org/maven-central-mirror)
  * [GitHub Docs: Dependency caching (anahtarlar, restore-keys, 10 GB sınırı)](https://docs.github.com/en/actions/reference/workflows-and-actions/dependency-caching)
  * [actions/cache](https://github.com/actions/cache)
