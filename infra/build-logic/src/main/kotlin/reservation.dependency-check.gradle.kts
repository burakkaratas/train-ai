// Convention plugin: bağımlılıklardaki bilinen açıklar (ADR-0021).
// reservation.java-conventions bunu uygular; servisler doğrudan kullanmaz.
//
//   ./gradlew dependencyCheckAnalyze         -> bu projenin çalışma zamanı bağımlılıkları NVD'deki CVE'lerle karşılaştırılır
//   build/reports/dependency-check-report.html
//   ./gradlew dependencyCheckAll (kökte)      -> yedi build birden
//
// "check"e bağlı değil: tarama NVD veritabanına (ilk indirme uzun) ve ağa bağlıdır. Normal build bunlara bağlı
// kalmasın diye CI'da ayrı bir iş her gün çalıştırır (.github/workflows/dependency-check.yml).
//
// Anahtar gerekmez: veri NVD'nin API'sinden değil, yayımladığı toplu dosyalardan iner (#45).

plugins {
    java
    id("org.owasp.dependencycheck")
}

dependencyCheck {
    // CVSS 7.0 ve üstü (yüksek, kritik) build'i kırar. Varsayılan 11: build hiç kırılmaz, rapor okunmazsa açık görülmez.
    failBuildOnCVSS = 7.0f
    // Yalnızca üretimde çalışan kod. Test ve derleme araçları (Testcontainers, Error Prone, JaCoCo) uygulamayla
    // birlikte gitmez; onları Dependabot güncel tutar. GitHub'ın dependency review'ı da varsayılan olarak "runtime"a bakar.
    scanConfigurations = listOf("runtimeClasspath")
    // Eklentinin "test configuration'larını atla" kuralı (varsayılan açık) adında "test" geçen configuration'ları VE
    // onlardan miras alanları atlar. Spring Boot eklentisi runtimeClasspath'i testAndDevelopmentOnly'den türetir:
    // kural açıkken servislerde hiçbir bağımlılık taranmıyor, rapor "0 açık" diyordu (ölçüldü). Hangi configuration'ın
    // taranacağı yukarıda zaten açık.
    skipTestGroups = false
    formats = listOf("HTML", "JSON")
    // Yanlış alarmlar (yanlış eşleşen CPE) ve bilinçli kabul edilen açıklar tek dosyada, gerekçesi ve bitiş tarihiyle.
    // Yedi build de aynı dosyayı okur (infra/gradle, ADR-0039). Build'lerin derinliği farklı: servisler depo kökünün,
    // architecture-rules infra/'nın alt klasörü. Dosya build'in kökünden yukarı doğru aranır.
    suppressionFile =
        generateSequence(rootDir) { it.parentFile }
            .map { it.resolve("infra/gradle/dependency-check-suppressions.xml") }
            .firstOrNull { it.isFile }
            ?.path
            ?: throw GradleException("infra/gradle/dependency-check-suppressions.xml bulunamadı ($rootDir üstünde)")

    nvd {
        // NVD'nin yıllık dosyaları ve son sekiz günün değişiklikleri ("modified"). API anahtarsız istemciye 429 dönüyor,
        // veritabanı hiç inmiyordu (#45). Boş veritabanında bütün yıllar iner, sonra çoğu gün yalnızca "modified".
        datafeedUrl = "https://nvd.nist.gov/feeds/json/cve/2.0/nvdcve-2.0-{0}.json.gz"
    }

    analyzers {
        // CISA'nın "bilinen istismar edilen açıklar" listesi (KEV): raporda hangi CVE'nin gerçekte saldırıda kullanıldığı
        // görünür. cisa.gov bazı istemcilere 403 dönüyor (ölçüldü: tarayıcı kimliğiyle de); aynı dosya CISA'nın kendi
        // GitHub yansısından okunur.
        kev {
            url = "https://raw.githubusercontent.com/cisagov/kev-data/main/known_exploited_vulnerabilities.json"
        }
        // Sonatype OSS Index artık hesap ve token istiyor; token yoksa analizör kendiliğinden kapanır. Açıkça kapalı.
        ossIndex {
            enabled = false
        }
        // Projede JavaScript ve .NET yok. Bu analizörler ağa çıkar ya da dış araç arar; boşuna çalışmasınlar.
        retirejs {
            enabled = false
        }
        nodeAudit {
            enabled = false
        }
        nodePackage {
            enabled = false
        }
        assemblyEnabled = false
        nuspecEnabled = false
        nugetconfEnabled = false
        msbuildEnabled = false
    }
}

// Tarama her çağrıda çalışır. Gradle'ın gözünde girdiler (bağımlılıklar, bastırma dosyası) değişmediyse görev
// "UP-TO-DATE" sayılıp atlanır; ama NVD her gün değişir ve bastırmaların bitiş tarihi geçer. Atlanan tarama eski
// sonucu gösterirdi (ölçüldü: süresi geçmiş bastırma, görev atlandığı için build'i kırmadı).
tasks.named("dependencyCheckAnalyze") {
    outputs.upToDateWhen { false }
}
