# step-04.11: Altyapı klasörü

Karar: [ADR-0039](../adr/0039-altyapi-klasoru.md)

## Bu adımda ne yaptık?

Servis olmayan her şey `infra/` altına taşındı. Kökte servisler, `platform-starter` ve kökün composite build'i kaldı.

```text
infra/
├── build-logic/          convention plugin'ler (ADR-0007)
├── architecture-rules/   ortak ArchUnit kuralları (ADR-0010)
├── load-tests/           Gatling (ADR-0033)
├── gradle/               libs.versions.toml, dependency-check-suppressions.xml
├── keycloak/             realm dosyası
├── postgres/             servislerin şema hazırlığı
├── redis/                ACL ve başlatma betiği
└── compose.yaml          yerel ortam
```

1. **Taşıma:** `git mv`; dosyaların içeriği değişmedi, git taşıma olarak görür.
2. **Gradle:** servislerin settings dosyalarında `../build-logic` → `../infra/build-logic`, `../architecture-rules` →
   `../infra/architecture-rules`, katalog `../infra/gradle/libs.versions.toml`. `infra/` içindeki build'lerin yolları
   değişmedi: katalog yine bir üst klasörün `gradle/`'ında.
3. **dependency-check:** bastırma dosyası build'in kökünden yukarı doğru aranır (build'lerin derinliği artık farklı).
4. **Compose:** `docker compose -f infra/compose.yaml ...`. Proje adı (`reservation`) sabit, volume'ler aynı: veriler kalır.
5. **CI:** matris satırı `project` (iş adı, artifact) ve `dir` (dizin) taşır; Dependabot dizinleri `/infra/...`.

## Öğrenilecekler

* **Göreli yol, taşınan şeyin yanındakiyle birlikte taşınır.** Katalog `infra/gradle/`'a gidince `infra/` içindeki üç
  build hiç değişmedi; yalnızca kökte kalanların yolu uzadı.
* **Ad ile dizin ayrı değerler.** CI matrisinde proje adı hem iş adı hem artifact adı hem dizindi. Dizin `infra/...`
  olunca artifact adına `/` girerdi; iş adı değişse zorunlu denetimler kırılırdı. İki alana ayırmak ikisini de korur.
* **Compose proje adı.** Ad verilmeseydi klasörün adından (`infra`) türeyecekti: yeni volume'ler, boş veritabanı.
  `name:` sabit olduğu için taşıma yerel veriyi etkilemedi.
* **Kilitli dosya.** IDE ya da Gradle daemon'ı açıkken `git mv build-logic` "Permission denied" verebilir. İzlenen
  dosyalar tek tek taşınır; geride kalan boş klasörde yalnızca build çıktıları vardır.

## Kendin dene

Kök artık neyi gösteriyor?

```bash
git ls-tree -d --name-only HEAD
git ls-tree -d --name-only HEAD infra/
```

Altyapı (veriler önceki adımdan kalır):

```bash
docker compose -f infra/compose.yaml up -d --wait
docker volume ls | grep reservation
```

Tek bir build yine tek başına:

```bash
cd infra/architecture-rules && ./gradlew build
cd inventory-service && ./gradlew build
```

### Kır ve gör

* **Bir servisin settings dosyasında eski yolu geri yaz** (`includeBuild("../build-logic")`): Gradle yapılandırmada durur,
  included build'in klasörü yok.
* **Bastırma dosyasının adını değiştir:** dependency-check'i uygulayan yedi build de yapılandırmada
  `infra/gradle/dependency-check-suppressions.xml bulunamadı` hatasıyla durur.

Ölçümler: [ADR-0039, Doğrulama](../adr/0039-altyapi-klasoru.md#doğrulama).
