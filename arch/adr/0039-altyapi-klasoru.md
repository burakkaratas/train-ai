---
status: "accepted"
date: 2026-12-17
decision-makers: [proje ekibi]
---

# Altyapı klasörü: build, test ve yerel ortam araçları `infra/` altında

## Bağlam ve Problem

Depo kökünde servislerle altyapı araçları yan yana duruyordu: beş servis ve `platform-starter`'ın yanında `build-logic/`,
`architecture-rules/`, `load-tests/`, `keycloak/`, `postgres/`, `redis/`, `compose.yaml` ve `gradle/` (sürüm kataloğu,
dependency-check bastırmaları, kökün wrapper'ı). Kök listesine bakan biri neyin servis, neyin araç olduğunu adlardan
çıkarmak zorunda. Kullanıcı kararı (2026-12-17): altyapı araçları `infra/` klasörüne taşınır.

Sorular: tam olarak ne taşınır? Gradle build'leri birbirini göreli yolla buluyor (`includeBuild("../build-logic")`,
`from(files("../gradle/libs.versions.toml"))`); bunlar nasıl değişir? Compose kökten nasıl çalıştırılır, yerel veriler
kaybolur mu? CI matrisi proje adını hem dizin hem artifact adı olarak kullanıyor; Dependabot dizinleri listeli.

## Karar Etkenleri

* Kökte yalnızca servisler ve servislerin çalışma zamanında kullandığı kod kalmalı.
* Her build yine tek başına build edilebilmeli (ADR-0005); hiçbir yol mutlak olmamalı.
* Yerel ortamdaki veriler (volume'ler) taşımadan sonra yerinde kalmalı.
* CI iş adları değişmemeli (zorunlu denetimler adla bağlanır).
* Dependabot kataloğu ve wrapper'ları görmeye devam etmeli (ADR-0021).
* İnceleme mümkün olmalı: git taşımaları görmeli.

## Değerlendirilen Seçenekler

Yerleşim:

* **Düz kök** (olduğu gibi)
* **Hepsi `infra/` altında**: build araçları, test araçları ve yerel ortam tek klasörde
* **İki klasör**: yerel ortam `infra/` (compose, keycloak, postgres, redis), build ve test araçları `tools/`
  (build-logic, architecture-rules, load-tests, katalog)

Compose'u kökten çalıştırma:

* **`-f infra/compose.yaml`**
* **Kökte `.env` içinde `COMPOSE_FILE=infra/compose.yaml`**
* **Kökte `include:` ile `infra/compose.yaml`'ı içeren ince bir `compose.yaml`**

## Karar

Seçilen: **hepsi `infra/` altında**; compose kökten **`-f infra/compose.yaml`** ile çalışır.

| Eski | Yeni |
|---|---|
| `build-logic/` | `infra/build-logic/` |
| `architecture-rules/` | `infra/architecture-rules/` |
| `load-tests/` | `infra/load-tests/` |
| `keycloak/`, `postgres/`, `redis/` | `infra/keycloak/`, `infra/postgres/`, `infra/redis/` |
| `compose.yaml` | `infra/compose.yaml` |
| `gradle/libs.versions.toml`, `gradle/dependency-check-suppressions.xml` | `infra/gradle/...` |

Kökte kalanlar: servisler, `platform-starter/` (servislerin çalışma zamanı kodu, araç değil), kökün composite build'i
(`settings.gradle.kts`, `build.gradle.kts`) ve kökün wrapper'ı (`gradle/wrapper`). Her build'in wrapper'ı kendi kökünde
kalır: `infra/architecture-rules/gradle/wrapper`, `infra/load-tests/gradle/wrapper`.

### Ayrıntılar

**Gradle yolları.** Servislerin ve `platform-starter`'ın settings dosyalarında `../build-logic` →
`../infra/build-logic`, `../architecture-rules` → `../infra/architecture-rules`, `../gradle/libs.versions.toml` →
`../infra/gradle/libs.versions.toml`. Kataloğun `infra/gradle/` altında durmasının nedeni bu: `infra/` içindeki build'lerin
göreli yolları (`../build-logic`, `../gradle/libs.versions.toml`) hiç değişmedi. `platform-starter`, test container'larına
verdiği betikleri `../infra/keycloak`, `../infra/postgres`, `../infra/redis`'ten okur; classpath'teki adları
(`postgres/init/...`) aynı kaldı.

**dependency-check bastırmaları.** Eskiden her build `rootProject.file("../gradle/...")` okuyordu; bütün build'ler kökün
bir alt klasörüydü. Artık derinlikler farklı: servisler `kök/servis`, `architecture-rules` `kök/infra/architecture-rules`.
Convention plugin dosyayı build'in kökünden yukarı doğru `infra/gradle/dependency-check-suppressions.xml` olarak arar;
bulamazsa yapılandırma açık bir hatayla durur.

**Compose.** `name: reservation` sabit olduğu için proje adı klasörden türetilmez; volume'ler ve container adları
taşımadan sonra aynı, yerel veriler kalır. `-f` verilince proje dizini compose dosyasının dizini olur (`infra/`); bağlanan
dosyalar (`./keycloak/...`, `./postgres/init`, `./redis/start.sh`) bu yüzden göreli yollarıyla çalışır. `.env`: Compose
çalışma dizinindekini ve proje dizinindekini (daha düşük öncelikle) okur; belge `infra/.env` der. `-f` seçildi: komut
dosyanın yerini açıkça söyler, kökte ek bir dosya gerekmez. `COMPOSE_FILE` görünmez bir yönlendirme olurdu; ince
`include:` dosyası da kökte taşınmak istenen bir dosyayı geri getirirdi.

**CI.** Matris satırı artık iki değer taşır: `project` (iş adı, önbellek anahtarı, artifact adı; değişmedi) ve `dir`
(`infra/architecture-rules`, `infra/load-tests`). Artifact adında `/` olamaz, iş adları da zorunlu denetimlerin adı.
Önbellek anahtarındaki katalog yolu, yük testinin dizini ve compose komutu, dependency-check özetinin proje listesi
güncellendi.

**Dependabot.** Wrapper dizinleri `/infra/architecture-rules` ve `/infra/load-tests` oldu; compose imajları için dizin
`/infra`. Kataloğu Dependabot, listelenen dizinin `settings.gradle.kts` dosyasındaki `versionCatalogs { from(files(...)) }`
yolundan bulur (depo içinde kaldıkça göreli yol kabul edilir); kök dizinde artık katalog yok, servis dizinleri onu
`../infra/gradle/libs.versions.toml`'dan okur.

**Belgeler.** Kabul edilmiş ADR'ler ve adım rehberleri eski yolları anlatır; her biri kendi tag'indeki depoyu anlatır ve
değiştirilmedi (ADR-0001). Güncel belgeler (`README.md`, `arch/testing.md`), kod yorumları ve CI yeni yolları kullanır.
Uygulanmış göçlerdeki yorumlar da değişmedi (ADR-0023).

**Yerelde kalan klasör.** Taşıma sırasında açık bir IDE ya da Gradle daemon'ı `build-logic/` altındaki build çıktılarını
kilitli tutabilir; git yalnızca izlenen dosyaları taşır, kökte içinde `build/`, `.gradle/` olan boş bir `build-logic/`
kalabilir. Git onu görmez (`.gitignore`); IDE kapatılınca silinebilir.

## Sonuçlar

* İyi: kök listesi servisleri gösterir; araçlar tek yerde.
* İyi: `infra/` içindeki build'ler birbirini değişmemiş göreli yollarla bulur.
* İyi: yerel veriler kalır (sabit proje adı).
* Kötü: compose komutları uzadı (`-f infra/compose.yaml`) ya da `cd infra` gerekir.
* Kötü: eski ADR'ler ve adım rehberleri eski yolları anlatır; güncel yol bu ADR'nin tablosundadır.
* Kötü: bastırma dosyasının yolu artık bir arama; tek bir göreli yol değil.

### Seçeneklerin Artıları ve Eksileri

**Düz kök.** Artı: değişiklik yok, Gradle'ın alışılmış düzeni (katalog kökün `gradle/` klasöründe, kendiliğinden içe
aktarılır). Eksi: kök listesinde servis ve araç karışık; kullanıcının istediği bu değil.

**Hepsi `infra/` altında.** Artı: tek kural ("servis değilse `infra/`"), `infra/` içindeki build'lerin göreli yolları
değişmez. Eksi: "infra" sözcüğü build araçları için biraz geniş.

**İki klasör (`infra/` + `tools/`).** Artı: yerel ortam ile build araçları ayrı. Eksi: sınır tartışmalı (load-tests bir
build ama compose'la açılan ortama istek atar; platform-starter'ın testleri `infra/`'daki betikleri okur), iki klasör
arasında göreli yollar artar.

## Doğrulama

Ölçüldü (2026-12-17):

| Ne | Sonuç |
|---|---|
| Sekiz build, her biri kendi klasöründe (`./gradlew build`) | Hepsi yeşil: `infra/architecture-rules`, `infra/load-tests` (yalnızca derleme ve denetim, yük testi koşulmadı), `platform-starter`, `api-gateway`, dört servis |
| Testler | step-04.10 ile aynı sayıda, hepsi geçti: platform-starter 151 + 73, inventory-service 169 + 136, gateway 25 + 23, booking, payment, notification 25 + 48 |
| Kök composite build | `./gradlew tasks` sekiz included build'i yeni yollarıyla buldu (`buildAll`, `formatAll`, `dependencyCheckAll`) |
| Test container betikleri | testFixtures jar'ında `keycloak/reservation-realm.json`, `postgres/init/`, `redis/start.sh` (`../infra/...`'dan) |
| Compose | `docker compose -f infra/compose.yaml ps`: proje `reservation`, dört container önceki volume'lerle çalışıyor |
| actionlint | Sekiz iş akışında hata yok (matris `include`, `matrix.dir`) |
| Kır ve gör: eski yol | Bir serviste `includeBuild("../build-logic")`: `Included build '.../build-logic' does not exist.` |
| Kır ve gör: bastırma dosyası yok | `infra/gradle/dependency-check-suppressions.xml bulunamadı (.../infra/architecture-rules üstünde)` |
| Ölçülemeyen | Dependabot'un yeni dizinleri ve kataloğu okuması yalnızca GitHub'da görülür (Insights → Dependency graph → Dependabot); push'tan sonra bakılır |

## Daha Fazla Bilgi

* ADR-0004 (sürüm kataloğu), ADR-0005 (bağımsız build'ler), ADR-0007 (build-logic), ADR-0020 (CI), ADR-0021
  (Dependabot), ADR-0033 (yük testi).
* Gradle, composite build'ler: <https://docs.gradle.org/current/userguide/composite_builds.html>
* Gradle, build mantığını paylaşmak (included build): <https://docs.gradle.org/current/userguide/sharing_build_logic_between_subprojects.html>
* Gradle, sürüm kataloğunun yeri ve `from(files(...))`: <https://docs.gradle.org/current/userguide/version_catalogs.html>
* Docker Compose, proje dizini, `.env` ve `COMPOSE_FILE`: <https://docs.docker.com/compose/how-tos/environment-variables/envvars/>
* Docker Compose, proje adı: <https://docs.docker.com/compose/how-tos/project-name/>
* Docker Compose, `include`: <https://docs.docker.com/compose/how-tos/multiple-compose-files/include/>
* GitHub Actions, matris ve `include`: <https://docs.github.com/en/actions/how-tos/write-workflows/choose-what-workflows-do/run-job-variations>
* Dependabot, Gradle dosyalarını bulma (katalog yolu settings dosyasından): <https://github.com/dependabot/dependabot-core/blob/main/gradle/lib/dependabot/gradle/file_fetcher.rb>
