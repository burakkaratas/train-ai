// Convention plugin: test kapsamı (ADR-0019).
// reservation.java-conventions bunu uygular; servisler doğrudan kullanmaz.
//
//   ./gradlew check                 -> testler + kapsam raporu + eşik denetimi (altındaysa build kırılır)
//   build/reports/jacoco/test/html  -> hangi satır ve dal çalışmadı
//
// JaCoCo testlerin JVM'ine bir ajan (-javaagent) olarak takılır, çalışan bytecode'u sayar ve build/jacoco/<görev>.exec
// dosyasına yazar. Rapor ve denetim bu dosyaları okur.

plugins {
    java
    jacoco
}

jacoco {
    toolVersion = versionOf("jacoco")
}

// Unit ve IT birlikte: auto-configuration, güvenlik zinciri ve hata işleyicinin çoğu ancak uygulama ayağa kalkınca
// çalışır. Ölçüldü: platform-starter'da unit testler satırların %46'sını, ikisi birlikte %95'ini kapsıyor.
// Bütün Test görevleri değil: updateOpenApi de bir Test görevidir ve sözleşme dosyasını yeniden yazar (ADR-0015).
val coveredSuites = listOf("test", "integrationTest")

// Ölçülmeyen kod: Spring Boot uygulamasının main() metodu. Hiçbir test onu çağırmaz (testler SpringApplication'ı
// kendisi başlatır). Kök paketteki *Application sınıfı; başka paketteki aynı adlı sınıf ölçülür.
// Avro'nun ürettiği olay sınıfları da ölçülmez (com.reservation.events, ADR-0072): kodu araç yazar.
val notMeasured = listOf("com/reservation/*/*Application.class", "com/reservation/events/**")
val measuredClasses = sourceSets.named("main").map { main ->
    main.output.classesDirs.asFileTree.matching { exclude(notMeasured) }
}

tasks.withType<Test>().configureEach {
    if (name !in coveredSuites) {
        extensions.configure<JacocoTaskExtension> { isEnabled = false }
    }
}

fun JacocoReportBase.coverTheSuites() {
    val suites = coveredSuites.map { tasks.named<Test>(it).get() }
    executionData(*suites.toTypedArray<Task>())
    classDirectories.setFrom(measuredClasses)
}

tasks.named<JacocoReport>("jacocoTestReport") {
    dependsOn(coveredSuites)
    coverTheSuites()
    reports {
        // XML: CI (step-01.21) ve PR yorumu için; HTML: insan için.
        xml.required = true
        html.required = true
    }
}

tasks.named<JacocoCoverageVerification>("jacocoTestCoverageVerification") {
    dependsOn(coveredSuites)
    coverTheSuites()
    violationRules {
        rule {
            // BUNDLE: projenin tamamı. Sınıf başına eşik, küçük ve basit sınıflarda (record, enum) anlamsız sonuç verir.
            // step-05.14'ten beri satır ve dal %87 (önce %80 ve %70): servisler %95'in üstündeydi, eşik onları korur.
            limit {
                counter = "LINE"
                minimum = "0.87".toBigDecimal()
            }
            limit {
                counter = "BRANCH"
                minimum = "0.87".toBigDecimal()
            }
        }
    }
}

tasks.named("check") {
    dependsOn("jacocoTestReport", "jacocoTestCoverageVerification")
}
