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
    // ADR-0060: SLF4J kalıpları (biçim dizgesi sabit, yer tutucu sayısı doğru, logger private static final).
    errorprone(library("errorprone-slf4j"))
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
        // ADR-0065 (Valhalla'ya hazırlık): değer nesneleri kimliksiz record'lardır; `==` ve `!=` kimlik karşılaştırmasıdır
        // (record'lar equals'ı geçersiz kılar, kontrol onları da kapsar). -Werror zaten düşürürdü; kural açıkça yazılı.
        check("ReferenceEquality", CheckSeverity.ERROR)
        check("StringCaseLocaleUsage", CheckSeverity.ERROR)
        // DefaultLocale: locale'siz String.format, MessageFormat, NumberFormat, DateTimeFormatter.ofPattern, Formatter...
        // Error Prone'da varsayılan olarak KAPALI; açıyoruz.
        check("DefaultLocale", CheckSeverity.ERROR)

        // ADR-0060, loglama standardı: log çağrısının biçim dizgesi sabittir; veri yer tutucuyla ya da addKeyValue ile
        // gider, mesaja gömülmez. String birleştirme ve String.format tek kuralla yakalanır. Yer tutucu sayısı argüman
        // sayısıyla uyuşmalı; exception'ın mesajı ayrıca yazılmaz (setCause ile error.message'a girer).
        check("Slf4jFormatShouldBeConst", CheckSeverity.ERROR)
        check("Slf4jPlaceholderMismatch", CheckSeverity.ERROR)
        check("Slf4jSignOnlyFormat", CheckSeverity.ERROR)
        check("Slf4jDoNotLogMessageOfExceptionExplicitly", CheckSeverity.ERROR)
        check("Slf4jLoggerShouldBePrivate", CheckSeverity.ERROR)
        check("Slf4jLoggerShouldBeFinal", CheckSeverity.ERROR)
        // Logger alanı static: beş projede de öyle (LoggerFactory.getLogger(X.class)); eklentinin tersini isteyen kuralı kapalı.
        disable("Slf4jLoggerShouldBeNonStatic")
        // Error Prone 2.53.0'ın StringConcatToTextBlock denetimi bazı dosyalarda çöküyor (NoSuchElementException,
        // Iterables.getLast; step-06.5'te iki testte görüldü) ve -Werror ile derlemeyi kırıyor. Öneri niteliğinde bir
        // denetim (dizge birleştirmesi yerine text block); sürüm düzeltene dek kapalı.
        disable("StringConcatToTextBlock")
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
