---
status: "accepted"
date: 2026-12-20
decision-makers: [proje ekibi]
---

# Bağımlılık kilitleme: her build'de gradle.lockfile, STRICT; doğrulama metadata'sı şimdilik yok

## Bağlam ve Problem

Doğrudan bağımlılıkların sürümleri katalogda sabit (`infra/gradle/libs.versions.toml`, ADR-0004), dinamik sürüm
yok. Geçişlilerin çoğunu Spring Boot ve diğer BOM'lar sabitliyor. Ama hepsini değil: bir Gradle eklentisinin, bir
test aracının (PIT, Error Prone, Gatling, sözleşme üreticisi) ya da BOM'un dışındaki bir kütüphanenin geçişlisi,
Maven Central'a yeni sürüm gelince ya da bir aralık (`[1.0,2.0)`) yeniden çözülünce kendiliğinden değişebilir. O zaman
iki gün arayla aynı commit'ten iki farklı build çıkar ve değişiklik hiçbir diff'te görünmez.

SonarQube Cloud bunu `text:S8569` ("Gradle lock dosyası yok") olarak bildiriyor. step-05.14 kuralı gerekçesiyle
susturdu, kararı bu adıma bıraktı (`sonar-project.properties`, `e1`). OSV-Scanner da (ADR-0021'de değerlendirildi)
Gradle'da bir kilit dosyası istediği için reddedilmişti.

Sorular:

1. **Kilitleme mi, doğrulama mı, ikisi mi?** Gradle'ın iki mekanizması farklı şeyleri korur.
2. **Dependabot ne olur?** Haftalık sürüm PR'ları (ADR-0021) kırılmamalı.
3. **Nerede?** Sekiz build ve build-logic; her özellik build-logic'ten gelir (ADR-0007).
4. **Eksik kilit:** yeni bir araç eklenip kilit unutulursa ne olur?

## Karar Etkenleri

* Aynı commit'ten her zaman aynı bağımlılık ağacı çıksın; sürüm değişikliği PR'da diff olarak görünsün.
* Dependabot PR'ları kendiliğinden geçerli olsun; elle "kilidi yenile" adımı istenmesin.
* Özellik bütün build'lere build-logic'ten gelsin.
* Bakımı küçük olsun: bir sürüm değişikliği tek komutla kilide yansısın.
* Bir sonraki adımlar için kapı açsın: OSV-Scanner'ın kilit dosyası okuması (ADR-0021), #45 (NVD 429).

## Değerlendirilen Seçenekler

* **Bağımlılık kilitleme** (`gradle.lockfile`, `lockAllConfigurations()`, `LockMode.STRICT`)
* Bağımlılık doğrulama (`gradle/verification-metadata.xml`, SHA-256 ve PGP)
* İkisi birlikte
* Hiçbiri: katalog ve BOM'lar yeter, Sonar istisnası kalır

## Karar

**Bağımlılık kilitleme** seçildi. Doğrulama metadata'sı Dependabot desteklemediği için şimdilik yok.

### 1. Her yapılandırma kilitli

Yeni convention plugin `reservation.dependency-locking` (`infra/build-logic`):

```kotlin
dependencyLocking {
    lockAllConfigurations()
    lockMode = LockMode.STRICT
}
```

`reservation.java-conventions` (beş servis, platform-starter, architecture-rules) ve `reservation.load-test`
(load-tests) bunu uygular. build-logic'in kendi sınıf yolu (Spring Boot, Spotless, Error Prone, PIT, Gatling ve
sözleşme eklentileri ile geçişlileri) da aynı blokla kilitli: servislerin build'leri bu sınıf yoluyla çalışır.

Her build'in kökünde iki dosya var. `gradle.lockfile` bütün yapılandırmaların çözdüğü sürümleri, geçişliler dahil,
yapılandırma adlarıyla birlikte tutar. `settings-gradle.lockfile` ise ayarların sınıf yolunu tutar; burada boş.
Dosyalar depoda durur.

### 2. STRICT

Varsayılan kipte (`DEFAULT`) kilidi olmayan bir yapılandırma kilitsiz çözülür. Yeni bir araç eklenip kilit
unutulursa o araç sessizce kilitsiz kalır. `STRICT`te ise build düşer: kilidi yazmadan yeni bir yapılandırma
çözülemez.

### 3. Güncelleme

```bash
./gradlew dependencies --write-locks          # bir build'in bütün yapılandırmaları
./gradlew lockAll               # depo kökünden dokuz build birden
```

Katalog ortak (`infra/gradle/libs.versions.toml`): bir sürüm değişikliği dokuz kilidi birden değiştirir ve hepsi aynı
commit'te değişmeli. Kökteki `lockAll` her included build'de `dependencies`'i çalıştırır; `--write-locks` bütün
çağrıya uygulanır, build-logic'in kilidi de yazılır. Kilit tutmazsa build düşer ve hangi modülün hangi sürümünün
kilitte olmadığını söyler.

Dependabot Gradle lock dosyalarını Haziran 2025'ten beri kendisi günceller (GA), dizin dizin: her dizinin kilidini o
dizinin işi yazar. Bu yüzden build-logic `dependabot.yml`'ın dizinlerine eklendi ve bir sürüm değişikliği dokuz
dizinin tek bir grup PR'ında gelmeli. Tek dizinlik bir PR yetmez: step-05.16'da eski bir tek dizinlik PR (#48)
api-gateway'in kilidini güncelledi, build-logic'inki eski sürümü dayattı ve sekiz build de düştü (adım dokümanı,
Bulunanlar). Grup PR'ının dokuz kilidi birlikte güncellediği bir sonraki Dependabot koşusunda doğrulanır; yetmezse
Dependabot PR'ında `lockAll` çalıştırıp commit'leyen bir iş akışı eklenir. Bu, doğrulama
metadata'sındaki sakınca değildir (4. bölüm): kilit çözümün sonucudur, yeni sürümü zaten PR getirmiştir ve kilidin
diff'i PR'da görünür.

### 4. Doğrulama metadata'sı şimdilik yok

`verification-metadata.xml` başka bir şeyi korur: indirilen dosyanın kendisini. Depoda, aynı sürüm adıyla
değiştirilmiş bir jar'ı checksum'ı ya da imzası yakalar. Kilit bunu yakalamaz, yalnızca sürümü sabitler. Ama
Dependabot bu dosyayı güncellemiyor. Her sürüm PR'ında doğrulama düşer, birinin elle
`--write-verification-metadata sha256` çalıştırıp commit'lemesi gerekir. Bunu bir workflow'a otomatik yaptırmak,
yeni sürümün checksum'ını hiç bakmadan kabul etmek olur: korumanın tam da yeni sürümde değeri kalmaz.

Kalan risk kabul edildi. Bağımlılıklar yalnızca Maven Central'dan (ve build-logic'te Gradle Plugin Portal'dan) gelir,
HTTPS üzerinden. Dependabot'ta 3 ve 7 günlük bekleme var (`cooldown`, ADR-0021). Dependabot doğrulama metadata'sını
desteklediğinde ya da bir imzalı yayın zinciri (Sigstore) Maven Central'da yaygınlaştığında karar yeniden açılır.

### Sonuçlar

* İyi: aynı commit her zaman aynı ağacı çözer; her geçişli sürüm değişikliği kilidin diff'inde görünür.
* İyi: kilidi olmayan yapılandırma build'i düşürür; yeni bir aracın bağımlılıkları da PR'da görünür.
* İyi: Sonar'ın `text:S8569` istisnası yalnızca kök `build.gradle.kts`'ye daralır (`sonar-project.properties`): kök
  composite build'in yapılandırması yok, Gradle ona kilit yazmaz. OSV-Scanner kilit dosyasını okuyabilir;
  ADR-0021'deki ret gerekçesi ortadan kalktı. dependency-check'in NVD sorunu (#45) için seçenek oldu.
* Kötü: dokuz kilit dosyası yaklaşık 3 200 satır. Katalogda bir sürüm değişince birkaç dosya birlikte değişir.
* Kötü: elle sürüm değiştiren ya da bağımlılık ekleyen kişi `--write-locks`'u unutursa build düşer. Bu bilerek
  seçildi, ama ilk karşılaşmada şaşırtır. Gradle'ın mesajı kilitsiz yapılandırmada komutu söyler ("is locked but does
  not have lock state ... add '--write-locks'"), kilitte olmayan sürüm çözüldüğünde söylemez ("is not part of the
  dependency lock state"); orada belge söyler (`reservation.dependency-locking.gradle.kts`).
* Kötü: aynı jar'ın değiştirilmesine karşı koruma yok (4. bölüm).

### Doğrulama

Ölçümler [step-05.16](../steps/step-05.16.md)'da.

| Ölçüm | Sonuç |
|---|---|
| Kilit dosyaları | dokuz build, 3 203 satır; servis başına 477 modül ve 22 yapılandırma (api-gateway 417), build-logic 163 modül ve 21 yapılandırma |
| Kök composite build | `dependencies --write-locks`: "No configurations", kilit dosyası yazılmaz; Sonar'ın `text:S8569` istisnası yalnızca ona |
| Dependabot, tek dizinlik PR (#48) | `api-gateway/gradle.lockfile` güncellendi (+6/−6); build-logic'in kilidi eski (`jackson-bom:{strictly 3.1.8}`), PR'da sekiz build düştü |
| Dependabot, grup PR'ı (dokuz dizin) | ilk koşu Maven Central 429; ikincisi başarılı ama PR yok (#48 bağımlılıkları "ele alınmış"); bir sonraki sürüm güncellemesinde doğrulanacak (#55) |
| `./gradlew lockAll` (kökten) | dokuz build 81 s; hiçbir kilit dosyası değişmedi (idempotent); her build kendi dizininde, wrapper jar'ı doğrudan |
| CI (e60c31b) | yeşil: kalite kapısı, sekiz build kilitle, beş imaj, compose ve kind smoke'u; ilk koşu Sonar kapısında (kök build), sonraki ikisi smoke'un iz yarışında düştü, ikisi de kilitle ilgisiz (adım dokümanı, CI) |
| Yalnızca araç yapılandırmasında çözülen modül | serviste 29 (`pitest` 15, `checkstyle` 8, `jacocoAnt` 6): hiçbir BOM'un sabitlemediği, kilidin kapattığı boşluk |
| Kilit yeniden yazılınca | booking-service'te dosya bayt bayt aynı (`cmp`) |
| Kilitte olmayan bağımlılık (jsoup) | build düşer: "Resolved 'org.jsoup:jsoup:1.18.3' which is not part of the dependency lock state" |
| Kilitte var olan modül başka sürümle bildirilir (`commons-lang3:3.17.0`) | kilitteki `strictly 3.21.0` kazanır, build geçer |
| Kilitteki sürüm değiştirilir (`3.21.0X`) | build düşer: "Did not resolve ... which is part of the dependency lock state", depoda aranır, bulunamaz |
| Kilit silinir, STRICT | build düşer: "Configuration ':annotationProcessor' is locked but does not have lock state" |
| Kilit silinir, DEFAULT | build geçer, uyarı yok |
| booking-service `./gradlew build` kilitle | yeşil, 3 dk 31 s: 79 birim, 13 sözleşme, 164 entegrasyon; satır %97.4, dal %97.7; PIT 58/58 (`pitest`, `jacocoAnt`, `checkstyle` de kilitten çözüldü) |

## Seçeneklerin Artıları ve Eksileri

### Bağımlılık kilitleme (seçilen)

* İyi: Gradle'ın yerleşik özelliği, eklenti yok; Dependabot ve Renovate günceller.
* İyi: geçişli sürümleri de sabitler; yapılandırma adıyla, hangi sürüm nereden geliyor görünür.
* Kötü: dosyanın içeriği değil yalnızca sürümü sabitler.

### Bağımlılık doğrulama

* İyi: dosyanın kendisini (SHA-256) ve isteğe bağlı olarak yayıncıyı (PGP) doğrular; değiştirilmiş jar'ı yakalar.
* Kötü: Dependabot dosyayı güncellemiyor; her sürüm PR'ı elle müdahale ister.
* Kötü: PGP anahtarlarının yönetimi (`verification-keyring`, anahtar sunucuları) ayrı bir iş; birçok kütüphane imzasız
  ya da farklı anahtarlarla imzalı.

### İkisi birlikte

* İyi: en güçlü koruma: sürüm ve içerik sabit.
* Kötü: doğrulamanın Dependabot sorunu aynen kalır.

### Hiçbiri

* İyi: iş yok.
* Kötü: BOM dışındaki geçişliler görünmeden değişir; Sonar istisnası kalıcılaşır; OSV-Scanner kapalı kalır.

## Ek Bilgiler

* ADR-0004 (katalog ve BOM), ADR-0007 (build-logic), ADR-0021 (bağımlılık güvenliği, Dependabot, OSV-Scanner),
  ADR-0055 (SonarQube Cloud, `text:S8569` istisnası).
* [Gradle: Dependency Locking](https://docs.gradle.org/current/userguide/dependency_locking.html)
* [Gradle: Verifying dependencies](https://docs.gradle.org/current/userguide/dependency_verification.html)
* [GitHub Changelog: Dependabot support for Gradle lockfiles is now generally available (2025-06-24)](https://github.blog/changelog/2025-06-24-dependabot-support-for-gradle-lockfiles-is-now-generally-available/)
* [Renovate: Gradle manager, lock dosyaları](https://docs.renovatebot.com/modules/manager/gradle)
* [OSV-Scanner: desteklenen kilit dosyaları](https://google.github.io/osv-scanner/supported-languages-and-lockfiles/)

* **Güncelleme (2026-12-25, #55):** doğrulama olumsuz: Dependabot'un grup PR'ları (#57, #62, #66, #75) kataloğu ve
  yalnızca `api-gateway/gradle.lockfile`'ı güncelledi, öbür on bir kilit eski sürümü dayattı ve build'ler düştü. "Yetmezse"
  yolu uygulandı: `.github/workflows/dependabot-locks.yml` Dependabot'un PR'ında kilitleri yeniler. İki iş: Gradle salt
  okur token'la çalışır ve bir yama üretir; yazma yetkili iş Gradle'sız, yalnızca `gradle.lockfile`'lara dokunan yamayı
  commit'ler, sonra yeni commit'in CI'ını `workflow_dispatch` ile tetikler (GITHUB_TOKEN'la push yeni koşu başlatmaz).
  Kökteki `lockAll` görevi kalktı, yerine `infra/gradle/lock-all.sh`. Ölçülen (#75 üzerinde): kök build build-logic'i
  kendisi yapılandırdığı için build-logic'in kilidi eskiyse görev hiç açılmadı ("Dependency version enforced by Dependency
  Locking"); açıldığında paralel ve kökün süreciyle birlikte derleme build-logic'in `build/` dizinini bozdu ("Failed to
  create MD5 hash", ardından erişimcisiz derleme: `Unresolved reference 'implementation'`; bozuk çıktı yerel build
  önbelleğine de girdi). Betik önce build-logic'i, sonra on bir build'i sırayla yazar: 89 s, on iki kilit, yalnızca kilit
  dosyaları değişti. Aynı PR'ın gerçek hatası da göründü: Error Prone 2.54'ün `MixedMutabilityReturnType`'ı iki
  platform metodunda (düzeltildi, değiştirilemez dönüş).
  İş akışının ilk gerçek koşusu (#75) Maven Central'ın 429'una düştü: setup-gradle'ın önbelleği iş adına bağlı, main'de
  bu işin girdisi yoktu, her bağımlılık uzaktan istendi. İş artık CI'ın main'de kaydettiği Gradle önbelleğini salt okunur
  geri yükler (önce `sonar`, yoksa herhangi bir build'inki) ve betiği 429'a karşı üç kez artan beklemeyle dener.
* **Güncelleme (2026-12-25, #55, ikinci koşu):** iş #75'te çalıştı: on üç kilit ve katalog tek commit'te (b815efa),
  yalnızca `gradle.lockfile`'lar değişti. Tetiklenen CI ise `sonar`da düştü: dispatch koşusu sırları görür (Dependabot'un
  kendi PR koşusu görmez), analiz PR parametresiz dal analizi olarak gitti ve SonarQube Cloud'un ücretsiz planı reddetti
  ("Organization is not allowed to access data from non main branches"). `sonar` işi artık bağlamı kendisi bulur: PR
  olayında PR'ın parametreleri, dalda dispatch'te dalın açık PR'ı (GitHub API) ile PR analizi, PR'sız dalda analiz
  atlanır. Dispatch dalın kendi `ci.yml`'ini çalıştırdığından düzeltme PR'a yeniden tabanlanınca gelir (`@dependabot
  recreate`). Bot'un push'una GitHub'ın kendi açtığı `pull_request` koşuları "action_required"da bekler; sayılan kontrol
  dispatch'inki, commit'e bağlı (15 kontrol). Doğrulama (#75 yeniden yaratıldı, 1f74361 + kilit commit'i 93d1542):
  `sonar` PR analizi (`pullRequest=75`, kapı geçti), CI 27 iş yeşil (notification-service imajı ilk denemede Maven
  Central 429, yeniden koşuda geçti). ADR-0058'in kabul ölçütü böylece sağlandı: Dependabot'un grup PR'ı on üç kilidi
  birlikte günceller ve CI'ı geçer. #48 2026-12-20'de kapanmıştı (grup PR'ı onu kapsadı).
