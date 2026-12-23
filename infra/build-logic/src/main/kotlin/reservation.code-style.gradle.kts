// Convention plugin: kod stili (ADR-0008).
// reservation.java-conventions bunu uygular; servisler doğrudan kullanmaz.
//
// İş bölümü:
//   Spotless   -> kodun BİÇİMİ (girinti, boşluk, satır kırma, import sırası). Otomatik düzeltir: spotlessApply.
//   Checkstyle -> formatlayıcının düzeltemeyeceği KURALLAR (isimlendirme, yıldızlı import, System.out...).
// İkisi aynı kuralı denetlemez: Checkstyle config'inde girinti/boşluk kuralı yoktur, yoksa ikisi çakışır.

plugins {
    java
    id("com.diffplug.spotless")
    checkstyle
}

spotless {
    java {
        // Hedef belirtilmezse tüm Java source set'leri (main, test, integrationTest) formatlanır.
        // build/ altında araçların ürettiği kod (ör. sözleşmeden üretilen testler, ADR-0048) formatlanmaz.
        targetExclude("build/**")
        // palantir-java-format: google-java-format tabanlı, 4 boşluk girinti, 120 sütun, lambda dostu.
        palantirJavaFormat(versionOf("palantir-java-format"))
        trimTrailingWhitespace()
        endWithNewline()
    }
}

checkstyle {
    toolVersion = versionOf("checkstyle")
    // Kurallar build-logic'in içinde (src/main/resources/checkstyle/checkstyle.xml) eklentiyle birlikte gelir:
    // servislerde config dosyası yok, göreli yol (../config/...) yok. Değişiklik tek yerde, bütün servislere birden.
    config = resources.text.fromString(
        // object {} build-logic içinde derlenir, kaynağı build-logic jar'ından okur (javaClass ise Project'in sınıfıdır).
        requireNotNull(object {}.javaClass.getResource("/checkstyle/checkstyle.xml")) {
            "checkstyle.xml build-logic kaynaklarında bulunamadı"
        }.readText()
    )
    // Uyarı da hata sayılır: "0 ihlal" kuralı.
    maxWarnings = 0
}

// Biçim ve stil tek görevde (CI'da ayrı adım, ADR-0055): Spotless'ın denetimi ve bütün kaynak kümelerinin Checkstyle'ı.
//   ./gradlew codeStyle
tasks.register("codeStyle") {
    group = "verification"
    description = "Spotless (biçim) ve Checkstyle (kurallar) denetimleri."
    dependsOn("spotlessCheck", tasks.withType<Checkstyle>())
}
