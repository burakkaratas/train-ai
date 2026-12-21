// Convention plugin: mutasyon testi (ADR-0028).
// reservation.java-conventions bunu uygular; servisler doğrudan kullanmaz.
//
//   ./gradlew pitest                  -> mutasyon testi (check de çalıştırır)
//   build/reports/pitest/index.html   -> hangi mutasyon yaşadı, hangi satırda
//
// Kapsam (JaCoCo, ADR-0019) bir satırın testte ÇALIŞTIĞINI söyler, sınandığını değil. PIT kodu küçük küçük bozar
// (">" yerine ">=", "return x" yerine "return null", bir çağrıyı siler...) ve her bozuk sürümde testleri koşar.
// Testlerden biri kırılırsa mutasyon "öldürülmüş" olur; hiçbiri kırılmazsa "yaşar": o satır çalışıyor ama hiçbir test
// sonucuna bakmıyor demektir.

plugins {
    java
    id("info.solidsoft.pitest")
}

pitest {
    pitestVersion = versionOf("pitest")
    junit5PluginVersion = versionOf("pitest-junit5-plugin")

    // Yalnızca iş kuralları: domain ve application. Adaptörler (web, JPA) Spring ve veritabanı olmadan anlamlı
    // sınanamaz; IT'leri ise her mutasyon için yeniden koşmak dakikalar değil saatler sürer.
    // PIT'in glob'unda "*" noktayı da kapsar: com.reservation.inventory.domain.Event, com.reservation.inventory.application.service...
    targetClasses = setOf("com.reservation.*.domain.*", "com.reservation.*.application.*")
    // Aynı paketlerdeki birim testleri. PIT yalnızca "test" kaynak kümesini koşar, integrationTest'i değil.
    targetTests = setOf("com.reservation.*.domain.*", "com.reservation.*.application.*")

    // Henüz domain'i olmayan projeler (gateway, booking, payment, notification) mutasyon üretmez; bu hata değil.
    failWhenNoMutations = false
    // Ölçüldü (ADR-0028): inventory-service %100, platform-starter %96 (kalan ikisi eşdeğer: hiçbir testin göremeyeceği
    // değişiklik). Eşik bunların altında; yeni kural testsiz gelirse skor düşer ve build kırılır.
    mutationThreshold = 90

    threads = Runtime.getRuntime().availableProcessors().coerceAtMost(4)
    // XML: CI'da artefakt; HTML: insan için. Zaman damgasız: rapor hep aynı klasörde.
    outputFormats = setOf("HTML", "XML")
    timestampedReports = false
}

// ADR-0006: Mockito jar'ı testlerin JVM'ine -javaagent olarak verilir. PIT testleri kendi alt süreçlerinde
// (minion) koşar; onlara da aynı ajan gerekir.
// provider: "mockitoAgent" configuration'ı reservation.java-conventions bu eklentiden sonra oluşturur.
pitest {
    jvmArgs.add(provider { "-javaagent:${configurations.getByName("mockitoAgent").asPath}" })
    // ADR-0065: minion'lar önizlemeyle derlenmiş sınıfları yükler.
    jvmArgs.add("--enable-preview")
}

tasks.named("check") {
    dependsOn("pitest")
}
