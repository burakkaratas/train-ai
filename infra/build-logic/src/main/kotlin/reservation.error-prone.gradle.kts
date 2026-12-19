// Convention plugin: derleme zamanı hata analizi (ADR-0009).
// reservation.java-conventions bunu uygular; servisler doğrudan kullanmaz.
//
// Error Prone, javac'a bir eklenti olarak takılır: kod derlenirken (ayrı bir analiz adımı olmadan) yüzlerce hata
// kalıbını arar. NullAway, Error Prone'un üzerinde çalışan bir kontroldür: @NullMarked paketlerde null hatalarını
// derleme hatasına çevirir. Ayrı bir görev yoktur: compileJava'nın kendisi kırılır.

import net.ltgt.gradle.errorprone.CheckSeverity
import net.ltgt.gradle.errorprone.errorprone

plugins {
    java
    id("net.ltgt.errorprone")
}

dependencies {
    // "errorprone" configuration'ı sadece derleyicinin classpath'idir; uygulama jar'ına girmez.
    errorprone(library("errorprone-core"))
    errorprone(library("nullaway"))
}

tasks.withType<JavaCompile>().configureEach {
    options.errorprone {
        // Üretilen kod (ör. annotation processor çıktısı) bizim değil, denetlenmez.
        disableWarningsInGeneratedCode = true
        excludedPaths = ".*/build/generated/.*"

        // NullAway varsayılan olarak uyarı verir; biz hata yapıyoruz.
        check("NullAway", CheckSeverity.ERROR)
        // Sadece @NullMarked ile işaretli kod denetlenir (paketlerimizin package-info.java'sında var).
        // Spring Boot 4 / Spring Framework 7 API'leri de @NullMarked: Spring'in @Nullable dönüşleri de denetlenir.
        option("NullAway:OnlyNullMarked", "true")
        // JSpecify kurallarının tamamı: generic tipler (List<@Nullable String>) ve diziler dahil.
        option("NullAway:JSpecifyMode", "true")
        // Testlerde assertThat(x).isNotNull() sonrası x'in null olmadığını anlar (AssertJ, JUnit assert'leri).
        option("NullAway:HandleTestAssertionLibraries", "true")

        // ADR-0017, Türkçe locale tuzağı: JVM'in dili Türkçeyse "title".toUpperCase() "TİTLE" döner (noktalı İ),
        // "id".equals(x.toLowerCase()) beklenmedik yerde false olur. Locale açıkça verilir: Locale.ROOT (makine
        // için metin) ya da kullanıcının dili (kullanıcıya gösterilen metin).
        // StringCaseLocaleUsage: locale'siz toUpperCase()/toLowerCase(). Error Prone'da zaten açık (WARNING) ve
        // -Werror ile build'i kırıyordu; burada açıkça yazılır ki kapatılmasın.
        check("StringCaseLocaleUsage", CheckSeverity.ERROR)
        // DefaultLocale: locale'siz String.format, MessageFormat, NumberFormat, DateTimeFormatter.ofPattern, Formatter...
        // Error Prone'da varsayılan olarak KAPALI; açıyoruz.
        check("DefaultLocale", CheckSeverity.ERROR)
    }
}

tasks.withType<JavaCompile>().configureEach {
    // Uyarı da hata sayılır ("0 ihlal" kuralı, Checkstyle'daki maxWarnings = 0 ile aynı): hem javac'ın -Xlint
    // uyarıları hem de Error Prone'un WARNING seviyesindeki kontrolleri build'i kırar.
    options.compilerArgs.add("-Werror")
}

// Bütün kaynak kümelerinin derlenmesi, yani Error Prone ve NullAway'in tamamı (ADR-0009): main, testler, fixture'lar,
// simülasyonlar. CI'da ayrı adım (ADR-0055); SonarQube Cloud'un analizi de derlenmiş sınıfları buradan okur.
//   ./gradlew compileAll
tasks.register("compileAll") {
    group = "verification"
    description = "Bütün kaynak kümelerini derler: Error Prone ve NullAway (test çalışmaz)."
    dependsOn(provider { sourceSets.map { it.classesTaskName } })
}
