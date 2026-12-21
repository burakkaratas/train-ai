// Convention plugin: yük testi (ADR-0033). Kullanım: plugins { id("reservation.load-test") }
//
// Gatling simülasyonları src/gatling/java altında durur ve ÇALIŞAN bir sisteme istek atar: uygulamayı açmaz.
//   docker compose up -d && (cd inventory-service && ./gradlew bootRun)
//   ./gradlew gatlingRun --simulation com.reservation.loadtest.inventory.SameSlotHoldSimulation
//   ./gradlew gatlingRun --simulation com.reservation.loadtest.inventory.SameRangeHoldSimulation   (ADR-0037)
//   build/reports/gatling/<simülasyon>-<zaman>/index.html
//
// "build" simülasyonları yalnızca derler, denetler (Spotless, Checkstyle, Error Prone): yük testi çalıştırmaz.
// Bir doğrulama (assertion) tutmazsa gatlingRun kırılır.
//
// Simülasyona ayar -P ile verilir; "loadtest." ile başlayan her Gradle özelliği aynı adla sistem özelliği olur:
//   ./gradlew gatlingRun -Ploadtest.baseUrl=http://localhost:8081 -Ploadtest.p95Millis=800

plugins {
    java
    // ADR-0008: simülasyonlar da üretim koduyla aynı biçim ve stil kurallarına uyar.
    id("reservation.code-style")
    // ADR-0009: derleme zamanı hata analizi ve NullAway.
    id("reservation.error-prone")
    // ADR-0021: kökteki dependencyCheckAll her included build'de bu görevi arar.
    id("reservation.dependency-check")
    // ADR-0058: Gatling ve simülasyonların bağımlılıkları da kilitli.
    id("reservation.dependency-locking")
    id("io.gatling.gradle")
}

group = "com.reservation"
version = "0.0.1-SNAPSHOT"

java {
    // ADR-0003: servislerle aynı JDK.
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

dependencies {
    // @NullMarked ve @Nullable (ADR-0009). Gatling kendi BOM'unu getirmez; sürüm Spring Boot BOM'undan.
    gatlingImplementation(platform(library("spring-boot-bom")))
    gatlingImplementation(library("jspecify"))
}

// ADR-0065: java-conventions bu projede yok (Spring BOM'u, test süitleri); derleyici bayrakları onunla aynı.
tasks.withType<JavaCompile>().configureEach {
    options.compilerArgs.addAll(listOf("-parameters", "-Xlint:all,-preview", "--enable-preview"))
}

gatling {
    // Eklentinin varsayılanları (yazılınca yerine geçer) ve konsolun kodlaması: Windows konsolunda istek adlarındaki Türkçe
    // harfler "?" olarak çıkıyordu (Java 18+ dosyalar için UTF-8 kullanır, konsol için sistemin kod sayfasını).
    jvmArgs = listOf(
        "-server",
        "-Xmx1G",
        "-XX:+HeapDumpOnOutOfMemoryError",
        "-XX:MaxInlineLevel=20",
        "-XX:MaxTrivialSize=12",
        "--add-opens=java.base/java.lang=ALL-UNNAMED",
        "--add-opens=java.base/jdk.internal.misc=ALL-UNNAMED",
        "-Dstdout.encoding=UTF-8",
        "-Dstderr.encoding=UTF-8",
        // ADR-0065: simülasyonlar da önizlemeyle derlenir (aşağıda), çalıştıran JVM'de de bayrak gerekir.
        "--enable-preview",
    )
    systemProperties = providers.gradlePropertiesPrefixedBy("loadtest.").get()
}
