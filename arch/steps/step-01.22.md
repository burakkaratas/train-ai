# step-01.22: Bağımlılık güvenliği

Karar: [ADR-0021](../adr/0021-dependency-security.md)

## Bu adımda ne yaptık?

Bir servisin çalışma zamanında yaklaşık 100 jar var; çoğunu biz seçmedik, geçişli geliyorlar. Bu adımda iki soruya
otomatik cevap veriyoruz: **bu jar'larda bilinen bir açık var mı?** ve **sürümler güncel mi?**

```text
build-logic/.../ticketing.dependency-check.gradle.kts   OWASP dependency-check, yedi projede (java-conventions)
gradle/dependency-check-suppressions.xml                bastırılan bulgular: gerekçe + bitiş tarihi
build.gradle.kts (kök)                                  dependencyCheckAll: yedi build birden
.github/
├── dependabot.yml                                      sürüm güncellemeleri: Gradle, Actions, compose
├── workflows/
│   ├── dependency-check.yml                            her gün + elle: NVD'ye karşı tarama
│   ├── dependency-graph.yml                            bağımlılık grafiği üret (okuma yetkisi)
│   ├── dependency-submit.yml                           grafiği GitHub'a gönder (yazma yetkisi, workflow_run)
│   └── dependency-review.yml                           PR açıklı bağımlılık getiriyorsa kırılır
└── scripts/dependency-check-summary.sh                 rapordan iş özeti
```

1. **İki tarayıcı, iki veri kaynağı.** dependency-check NVD'yi kullanır, yerelde de çalışır, her gün bütün
   bağımlılıklara bakar. GitHub'ın dependency review'ı GitHub Advisory Database'i kullanır, yalnızca PR'da değişen
   bağımlılığa bakar.
2. **Eşik: CVSS 7.0** (yüksek, kritik). İkisinde de aynı.
3. **Yalnızca çalışma zamanı** (`runtimeClasspath`). Test ve derleme araçları uygulamayla gitmez.
4. **Tarama `check`'e bağlı değil.** Normal build ve PR'lar NVD'ye bağımlı değil.
5. **Dependabot haftada bir:** yamalar ve küçük sürümler tek PR, büyükler ayrı; Spring Boot ile Spring Cloud ve sekiz
   wrapper birlikte. Yeni sürüm 3 gün (büyük sürüm 7 gün) bekletilir.
6. **NVD anahtarı ortamdan:** `NVD_API_KEY`. Depoya hiçbir anahtar girmez.

**Bugünkü sonuç:** yedi projede tek bulgu, CVE-2026-54285 (OpenTelemetry 1.68.0, dokuz jar, CVSS 5.3, orta). Eşiğin
altında: build geçer, iş özetinde görünür.

## Öğrenilecekler

* **Varsayılanlar güvenli değil, denemeden bilinmez.** Bu adımda dört tanesi ancak çalıştırınca görüldü:
  * dependency-check'in eşiği varsayılan 11: build **hiç** kırılmaz.
  * "Test configuration'larını atla" kuralı Spring Boot servislerinde bütün `runtimeClasspath`'i atlıyordu. Spring
    Boot eklentisi `runtimeClasspath`'i `testAndDevelopmentOnly`'den türetir; adında "test" var. Rapor beş serviste
    **0 bağımlılık, 0 açık** diyordu. Sessiz yanlış güven: yeşil build, ama hiçbir şey taranmamış.
  * Gradle grafik eklentisi bağımlılıklara kapsam atamaz; dependency review ise varsayılan olarak yalnızca `runtime`
    kapsamında kırar. Ayarsız inceleme hiçbir açıkta PR'ı kırmazdı.
  * Gradle, girdileri değişmeyen görevi atlar (UP-TO-DATE). NVD her gün değişir ama Gradle'ın girdisi değildir;
    atlanan tarama dünkü sonucu gösterir.
* **"0 açık" bir sonuç değil, bir iddia.** Raporun kaç bağımlılık taradığına bakın (`dependencies` sayısı). 0 ise
  tarayıcı bir şey görmemiştir.
* **Yetki ayrımı.** PR'ın kodu (fork'tan gelebilir) yalnızca okuma yetkisiyle çalışır ve grafiği artifact olarak
  bırakır. Yazma yetkili iş (`workflow_run`) main'deki dosyayla çalışır ve PR'dan yalnızca veri alır.
* **Bekleme süresi bir güvenlik önlemi.** Ele geçirilmiş paket sürümleri çoğu zaman ilk günlerde fark edilip geri
  çekilir. Otomatik güncelleme onları hemen almasın; güvenlik güncellemeleri ise beklemez.
* **Bastırma, unutma değildir.** Her kayıt gerekçeli ve bitiş tarihli; tarih geçince açık yeniden build'i kırar.

## Kendin dene

İlk tarama NVD veritabanını indirir: anahtarsız ~25 dk, ~245 MB (`~/.gradle/dependency-check-data`). Anahtarınız
varsa önce ortam değişkenine koyun (PowerShell: `$env:NVD_API_KEY = "..."`).

```bash
./gradlew --continue dependencyCheckAll                      # yedi build; ikinci çalıştırmadan itibaren ~3 dk
.github/scripts/dependency-check-summary.sh                  # özet tablosu
```

Rapor: `event-service/build/reports/dependency-check/dependency-check-report.html`. Raporun kaç bağımlılık
taradığını görün:

```bash
jq '.dependencies | length' event-service/build/reports/dependency-check/dependency-check-report.json   # 99
```

Eşiği deneyin: `ticketing.dependency-check.gradle.kts`'de `failBuildOnCVSS`'i `5.0f` yapın ve
`cd platform-starter && ./gradlew dependencyCheckAnalyze` çalıştırın: build kırılır (CVE-2026-54285, 5.3). Şimdi
raporda bulgunun yanındaki **suppress** düğmesine basın, çıkan XML'i `gradle/dependency-check-suppressions.xml`'e
ekleyin, `until="2027-01-31Z"` ve bir `<notes>` yazın: build geçer. `until`'i geçmiş bir tarih yapın: yine kırılır.
Bitince iki dosyayı da geri alın.

Workflow'lar ve Dependabot dosyası:

```powershell
docker run --rm -v "${PWD}:/repo" -w /repo rhysd/actionlint:1.7.12
docker run --rm -v "${PWD}:/w" -w /w python:3.13-slim sh -c "pip install -q check-jsonschema && check-jsonschema --schemafile https://json.schemastore.org/dependabot-2.0.json .github/dependabot.yml"
```

**Push'tan sonra, GitHub'da bir kez:** Settings → Secrets and variables → Actions: `NVD_API_KEY`. Güvenlik
bölümünde (Advanced Security): Dependency graph, Dependabot alerts, Dependabot security updates açık. Workflow'lar
henüz GitHub'da çalışmadı.

## Alıştırmalar

1. **Test kuralını görün.** `skipTestGroups = false` satırını geçici olarak silin ve event-service'i tarayın.
   Raporda kaç bağımlılık var? `./gradlew dependencies --configuration runtimeClasspath`'in çıktısıyla karşılaştırın.
2. **Kısıtı kaldırın.** `scanConfigurations` satırını silin: kaç jar taranıyor, hangi yeni bulgular çıkıyor? Bunlar
   uygulamayla birlikte üretime gider mi?
3. **İki kaynağı karşılaştırın.** CVE-2026-54285'i [GitHub Advisory Database](https://github.com/advisories)'de arayın.
   Hangi paketler ve hangi sürüm aralığı için? dependency-check'in eşleştirdiği CPE ile aynı mı?
4. **Düzeltme nereden gelir?** OpenTelemetry'yi kim getiriyor (`./gradlew dependencyInsight --dependency
   opentelemetry-api --configuration runtimeClasspath`)? Sürümü kendiniz yükseltmek yerine neden Spring Boot BOM'unun
   yükseltmesini beklemek daha güvenli olabilir?
5. **Dependabot gruplarını okuyun.** Spring Boot 4.2.1 ve Spring Cloud 2026.0.1 aynı hafta çıkarsa kaç PR açılır?
   Gradle 9.10 çıkarsa? Keycloak 26.9 çıkarsa?
6. **Yetkiyi düşünün.** `dependency-graph.yml`'ye `contents: write` verseydik fork'tan gelen bir PR neler yapabilirdi?
   `dependency-submit.yml` PR'ın koduyla çalışsaydı?

## Sonraki adım

step-01 burada bitiyor: kalite ve güvenlik zemini hazır. `step-02`: PostgreSQL, Flyway ve Hibernate 7; taslak
görünürlüğünün SQL karşılığı ve hata kataloğu için veritabanı katmanı.
