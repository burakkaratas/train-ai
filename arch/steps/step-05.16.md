# step-05.16: Bağımlılık kilitleme

Karar: [ADR-0058](../adr/0058-bagimlilik-kilitleme.md) · İlgili: [ADR-0004](../adr/0004-surum-yonetimi-version-catalog-ve-bom.md)
(katalog, BOM), [ADR-0021](../adr/0021-dependency-security.md) (Dependabot, OSV-Scanner),
[ADR-0055](../adr/0055-sonarqube-cloud-kalite-kapisi.md) (`text:S8569` istisnası)

## Bu adımda ne yaptık?

Her build'in çözdüğü bütün sürümler, geçişliler dahil, artık depoda bir dosyada duruyor.

* **Kilit her yapılandırmada.** Yeni convention plugin `reservation.dependency-locking` şunu yapıyor:
  `lockAllConfigurations()`, `LockMode.STRICT`. `java-conventions` ile beş servis, platform-starter ve
  architecture-rules; `load-test` ile load-tests bunu uyguluyor. build-logic de kendi sınıf yolunu kilitliyor.
* **Dokuz kilit dosyası.** Her build'in kökünde bir `gradle.lockfile` var, toplam 3 203 satır. Kök composite build'in
  yapılandırması yok ("No configurations"), Gradle ona kilit yazmaz. Yanında ayarların sınıf
  yolu için bir `settings-gradle.lockfile` duruyor; o boş.
* **Dependabot.** Lock dosyalarını Dependabot kendisi güncelliyor, dizin dizin. build-logic'in dizini
  `dependabot.yml`'a eklendi. Katalog ortak olduğu için tek dizinlik bir PR yetmiyor (Bulunanlar).
* **Kökten tek komut.** `./gradlew lockAll` dokuz kilidi birden yeniler.
* **Sonar istisnası daraldı.** `text:S8569` ("Gradle lock dosyası yok") artık yalnızca kök `build.gradle.kts` için
  susturuluyor; onun kilitlenecek bir şeyi yok (Bulunanlar).
* **Doğrulama metadata'sı yok.** `verification-metadata.xml` Dependabot PR'larını kırardı; gerekçesi ADR'de.

```text
infra/build-logic/src/main/kotlin/reservation.dependency-locking.gradle.kts   kilit: bütün yapılandırmalar, STRICT
infra/build-logic/src/main/kotlin/reservation.java-conventions.gradle.kts     uygular
infra/build-logic/src/main/kotlin/reservation.load-test.gradle.kts            uygular
infra/build-logic/build.gradle.kts                                            build-logic'in kendi kilidi
build.gradle.kts                                                              lockAll: dokuz kilit tek komutla
*/gradle.lockfile, */settings-gradle.lockfile                                 dokuz build
.github/dependabot.yml                                                        /infra/build-logic dizini
sonar-project.properties                                                      e1 (text:S8569) yalnızca kök build.gradle.kts
```

## Öğrenilecekler

### Katalog yetmiyor mu?

Katalog doğrudan bağımlılıkları sabitliyor, BOM'lar geçişlilerin çoğunu. Kalan boşluk şurada: bir eklentinin ya da
test aracının bağımlılığı BOM'da yoksa, Gradle onu her çözümde yeniden seçer. Maven Central'a yeni sürüm gelir ya da bir
aralık (`[1.0,2.0)`) yeni bir sürüme uzanırsa, aynı commit'ten farklı bir ağaç çıkar. Bu değişiklik hiçbir diff'te
görünmez. Kilit dosyası ağacı commit'e bağlıyor:

```text
# booking-service/gradle.lockfile (kesit)
com.google.errorprone:error_prone_core:2.53.0=annotationProcessor,contractTestAnnotationProcessor,...
org.pitest:pitest:1.31.0=pitest
```

Her satır bir modül, sürümü ve onu çözen yapılandırmalar. Bir sürüm değişince satır değişir ve PR'da görünür.

### Kilitleme ve doğrulama: iki ayrı koruma

| | Kilit (`gradle.lockfile`) | Doğrulama (`verification-metadata.xml`) |
|---|---|---|
| Ne sabitlenir | sürüm | dosyanın içeriği (SHA-256), isteğe bağlı yayıncı (PGP) |
| Neyi yakalar | geçişli sürümün kendiliğinden değişmesi | aynı sürüm adıyla değiştirilmiş jar |
| Dependabot | günceller | güncellemez, her sürüm PR'ı düşer |

İkincisi daha güçlü bir koruma, ama bu projede Dependabot'la çalışmıyor. Otomatik yenileyen bir workflow ise yeni
sürümün checksum'ını bakmadan kabul ederdi; koruma tam da yeni sürümde boşa çıkardı. Ayrıntısı ADR-0058'in 4.
bölümünde.

### STRICT: unutulan kilit build'i düşürür

Varsayılan kipte, kilidi olmayan bir yapılandırma kilitsiz çözülür. Yeni bir araç eklenip `--write-locks` unutulursa
o araç sessizce kilitsiz kalır. `STRICT`te bunun yerine build düşer. Kır ve gör'de iki durum da deneniyor.

### Güncelleme

```bash
# Tek build
cd booking-service && ./gradlew dependencies --write-locks
# Hepsi birden, depo kökünden
./gradlew lockAll
```

`dependencies` görevi bütün yapılandırmaları çözer; `--write-locks` her birinin sonucunu yazar. Katalog ortak: bir
sürüm değişikliği dokuz kilidi birden değiştirir ve hepsi aynı commit'te değişmeli. Kökteki `lockAll` her included
build'de `dependencies`'i çalıştırır; `--write-locks` bütün çağrıya uygulanır, servislerin kaynaktan derlediği
build-logic'in kilidi de yazılır.

## Java özellikleri

Bu adımda Java kodu yok: değişiklik build-logic'in Kotlin DSL'inde ve kilit dosyalarında.

## Kendin dene

```bash
cd booking-service

# Kilitteki sürüm Maven Central'da yok: build düşer ("Did not resolve ... which is part of the dependency lock state")
sed -i 's/^org.apache.commons:commons-lang3:3.21.0=/org.apache.commons:commons-lang3:3.21.0X=/' gradle.lockfile
./gradlew compileJava; git checkout gradle.lockfile

# Kilit yok, STRICT: build düşer ("is locked but does not have lock state")
rm gradle.lockfile && ./gradlew compileJava; git checkout gradle.lockfile

# Kilidi yenile, diff'e bak: hiçbir sürüm değişmediyse dosya da değişmez
./gradlew dependencies --write-locks && git diff --stat
```

## Ölçüm

### Kilit dosyaları

| Build | Modül | Yapılandırma | Yalnızca araç yapılandırmasında |
|---|---|---|---|
| booking, inventory, notification, payment | 477 | 22 | 29 |
| platform-starter | 467 | 20 | 29 |
| api-gateway | 417 | 22 | 30 |
| build-logic | 163 | 21 | |
| load-tests | 124 | 11 | 12 |
| architecture-rules | 79 | 14 | 35 |

Dokuz dosya, 3 203 satır. Dört servisin kilidi birebir aynı: aynı convention plugin'ler, aynı katalog, aynı BOM.
api-gateway'inki daha kısa, veritabanı ve Redis yok.

Son sütun kilidin kapattığı boşluk. Bu modüller hiçbir sınıf yolunda yok; yalnızca `pitest` (15), `checkstyle` (8) ve
`jacocoAnt` (6) gibi araç yapılandırmalarında çözülüyor. Sınıf yollarını Spring Boot'un BOM'u sabitliyor; bu araçların
geçişlilerini sabitleyen bir BOM yok, kilitten önce aracın kendi POM'u karar veriyordu. build-logic'in 21 yapılandırması
Gradle ve Kotlin'in kendi sınıf yolları (`kotlinCompilerClasspath`, `precompiledScriptPluginAccessorsGenerationClasspath`
...): servislerin build'ini çalıştıran kod da kilitli.

### Kilit yeniden yazılınca değişmiyor

booking-service'te `./gradlew dependencies --write-locks` yeniden çalıştırıldı ve dosya öncekiyle `cmp` ile
karşılaştırıldı: bayt bayt aynı. Kilit çözümün çıktısıdır; aynı katalog ve aynı BOM'dan aynı dosya çıkar. Bir
Dependabot PR'ında yalnızca değişen sürümün satırları değişir, dosyanın kalanı gürültü üretmez. Kökten `./gradlew lockAll` de
(dokuz build, 81 s) hiçbir dosyayı değiştirmedi.

### Testler

Kilit, `dependencies` görevinin çözdüğü yapılandırmaları yazar. `pitest`, `jacocoAnt`, `checkstyle` ve `mockitoAgent`
ise ancak ilgili görev çalışınca çözülür; kilitte olup olmadıklarını yalnızca tam build gösterir. booking-service
`./gradlew build` ile (birim, sözleşme, entegrasyon, mimari, PIT, kapsam kapısı), hepsi STRICT kilit altında:

| Proje | Birim | Sözleşme | Entegrasyon | Satır | Dal | PIT | Süre |
|---|---|---|---|---|---|---|---|
| booking-service | 79 | 13 | 164 | 485/498 (%97.4) | 170/174 (%97.7) | 58/58 | 3 dk 31 s |

Sayılar step-05.15'tekilerle aynı: kilit davranış değiştirmiyor, yalnızca sürümleri sabitliyor. İlk koşu 49 saniyede
düştü; neden kilit değil, kapalı Docker Desktop'tı (Testcontainers `DockerClientProviderStrategy`). Diğer yedi build
CI'da.

### CI

CI (e60c31b) yeşil: kalite kapısı, sekiz build, beş imaj, compose ve kind smoke'u. Yeşile dört koşuda ulaşıldı:

1. 63d4474: SonarQube Cloud'un kapısı düştü; kök `build.gradle.kts`'nin kilidi yok (Bulunanlar). İstisna köke
   daraltıldı.
2. 53083a2 (26 dk): her şey geçti, kind smoke'u izde Redis span'ini bulamadı.
3. 74b9f5c: kind geçti, compose smoke'u dört sunucu span'ini bulamadı. İkisi de aynı yarış: smoke izi dört servis
   görünür görünmez okuyordu, son paket (servis 5 saniyede bir toplu gönderir) henüz gelmemişti. Kilitle ilgisi yok;
   step-06.1'den beri vardı, şansa bağlıydı.
4. e60c31b: `infra/smoke/smoke.sh` izi dört servis, iki veritabanı ve en az dört sunucu span'i birlikte görünene dek
   yeniden okuyor (en çok 60 saniye); yeşil.

Bu adımda CI'ın build sırası da değişti (53083a2): architecture-rules → platform-starter → beş servis (paralel) →
load-tests; adımlar `.github/workflows/gradle-build.yml`'de (`workflow_call`), dört iş aynı adımları çalıştırır.
Servisler ilk ikisini kaynaktan derler; ortak koddaki hata önce kendi testlerinde görünür ve sonrakiler boşuna
başlamaz. image beş servisin build'ini bekler.

## Kır ve gör

Her deney booking-service'te yapıldı; kilit dosyası yedekten geri yüklendi. Bağımlılık ve kip değişiklikleri build
betiğine değil, bir init betiğine (`-I`) yazıldı: build betiği değişince IDE'nin Gradle eşitlemesi başlıyor ve
build-logic'in çıktı dizinini bozuyor (Bulunanlar).

### 1. Kilitte olmayan bir bağımlılık eklenir

Init betiği booking-service'e `org.jsoup:jsoup:1.18.3` ekliyor; kilitte jsoup yok. "Bağımlılık eklendi,
`--write-locks` unutuldu" durumu.

```text
$ ./gradlew compileJava -I add-dep.init.gradle.kts
> Could not resolve all dependencies for configuration ':compileClasspath'.
   > Resolved 'org.jsoup:jsoup:1.18.3' which is not part of the dependency lock state
BUILD FAILED in 13s
```

İlk deneme başka bir şey öğretti. Eklenen `org.apache.commons:commons-lang3:3.17.0` olunca build geçti: modül kilitte
zaten vardı (Spring Boot'un BOM'undan geçişli, 3.21.0). Kilit her satırı `strictly` kısıtı olarak uygular ve
bildirilen sürümü kilitteki sürüme çeker:

```text
$ ./gradlew dependencies --configuration compileClasspath
+--- org.apache.commons:commons-lang3:3.17.0 -> 3.21.0
+--- org.apache.commons:commons-lang3:{strictly 3.21.0} -> 3.21.0 (c)
```

Kilit yeni modülü yakalar; bilinen modülde ise sürümü kendisi belirler, bildirilen sürüm ne olursa olsun.

### 2. Kilitteki sürüm değiştirilir

`gradle.lockfile`'da `commons-lang3:3.21.0` satırı `3.21.0X` yapıldı.

```text
$ ./gradlew compileJava
> Could not resolve all dependencies for configuration ':compileClasspath'.
   > Did not resolve 'org.apache.commons:commons-lang3:3.21.0X' which is part of the dependency lock state
   > Could not find org.apache.commons:commons-lang3:3.21.0X.
     Searched in the following locations:
       - https://repo.maven.apache.org/maven2/org/apache/commons/commons-lang3/3.21.0X/commons-lang3-3.21.0X.pom
```

Kilit karşılaştırılan bir liste değil: her satır çözüme kısıt olarak girer, olmayan sürüm depoda aranır ve bulunamaz.
Aynı deney `pitest` satırıyla ve `dependencies --configuration pitest` göreviyle de yapıldı: rapor
`org.pitest:pitest:1.31.0 -> 1.31.0X FAILED` yazdı ama build geçti. `dependencies` bir rapordur, çözümleme hatasını
gösterir, düşürmez. Kilidi sınayan şey gerçek bir görevdir.

### 3. Kilit dosyası silinir: STRICT ve DEFAULT

```text
$ rm gradle.lockfile && ./gradlew compileJava
> Could not resolve all dependencies for configuration ':annotationProcessor'.
   > Locking strict mode: Configuration ':annotationProcessor' is locked but does not have lock state.
> To create the lock state, run a task that performs dependency resolution and add '--write-locks' to the command line.
BUILD FAILED in 12s
```

İlk çözülen yapılandırma `annotationProcessor`; `compileClasspath`'e sıra gelmeden düşüyor. Aynı durum
`LockMode.DEFAULT` ile (init betiği `lockMode.set(LockMode.DEFAULT)`):

```text
$ rm gradle.lockfile && ./gradlew compileJava -I lock-default.init.gradle.kts
> Task :compileJava
BUILD SUCCESSFUL in 24s
```

Uyarı bile yok. DEFAULT kipte kilitsiz yapılandırma o anki sürümlerle çözülür ve kimse fark etmez; STRICT'in nedeni bu.

### Bulunanlar

* Gradle'ın mesajı iki durumda farklı. Kilitsiz yapılandırmada `--write-locks`'u söylüyor (deney 3); kilitte olmayan
  sürüm çözüldüğünde ("not part of the dependency lock state", deney 1) söylemiyor. Komut plugin'in başındaki
  açıklamada ve ADR'de.
* `dependencies` raporu çözümleme hatasını `FAILED` ile gösterir ama sıfırla çıkar (deney 2).
* VS Code'un Gradle eklentisi kendi Gradle'ıyla (9.7.1; wrapper 9.9.4) aynı `infra/build-logic/build` dizinine
  yazıyor, build betiği her değişince. İki Gradle çakışınca `compilePluginsBlocks` önbellekten geliyor ama boş
  `compiled` dizini geri gelmiyor ve bir sonraki build "Input file does not exist ... plugins-blocks/compiled" ile
  düşüyor; bir kez de `reservation.spring-boot-service` plugin'i bulunamadı. Çözüm dizini silmek ya da
  `--rerun-tasks`. Bu adımın değil, iki Gradle'ın aynı çıktı dizinini paylaşmasının sorunu; deneyler bu yüzden init
  betiğiyle yapıldı.
* İlk CI koşusu (63d4474) SonarQube Cloud'un kapısında düştü: genel istisna kalkınca `text:S8569` kök
  `build.gradle.kts`'yi buldu, yeni kodda güvenlik notu C. Kök composite build'e kilit bloğu eklenip
  `dependencies --write-locks` çalıştırıldı: "No configurations", dosya yazılmadı; kökün bağımlılığı yok, yalnızca
  included build'lerin görevlerini toplar. Kural metinsel: build betiğinin yanında dosya arıyor. İstisna yalnızca kök
  `build.gradle.kts` için geri geldi, gerekçesi `sonar-project.properties`'te.
* Dependabot kilidi güncelliyor, ama dizin dizin. Adım push edilince `dependabot.yml` değişikliği bütün Dependabot
  işlerini tetikledi. Tek dizinlik eski PR (#48, `/api-gateway`: jackson-bom 3.1.8 → 3.3.1, error_prone_core)
  yenilendi ve `api-gateway/gradle.lockfile`'ı güncelledi (+6/−6): Dependabot'un kilit desteği çalışıyor. Ama katalog
  ortak. build-logic'in kilidi hâlâ `jackson-bom:{strictly 3.1.8}` diyordu ("Dependency version enforced by Dependency
  Locking") ve PR'ın CI'ında sekiz build de build-logic'i derlerken düştü. Kilit işini yaptı: eski sürümü dayatan bir
  dosya varken build geçmedi. Dokuz dizini birlikte işleyen grup işi aynı anda Maven Central'dan 429 aldı ve bu tür
  koşu yeniden çalıştırılamıyor; `dependabot.yml`'ın ikinci değişikliğiyle yeniden koştu, başarılı bitti ama PR açmadı: iki
  bağımlılığı #48 "ele alınmış" sayıyor. Beklenen: grup PR'ı her dizinin kilidini birlikte günceller; bir sonraki
  gerçek sürüm güncellemesinde doğrulanacak (#55). Elle yol `./gradlew lockAll`; grup PR'ı da yetmezse Dependabot PR'ında
  kilitleri yenileyip commit'leyen bir iş akışı eklenir (ADR-0058, Sonuçlar).
