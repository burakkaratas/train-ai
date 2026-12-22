// Convention plugin: tüm Java projelerinin (servisler ve ileride platform-starter) ortak ayarları.
// Kullanım: plugins { id("reservation.java-conventions") }

plugins {
    java
    // ADR-0008: format (Spotless) ve stil kuralları (Checkstyle).
    id("reservation.code-style")
    // ADR-0009: derleme zamanı hata analizi (Error Prone) ve null güvenliği (NullAway).
    id("reservation.error-prone")
    // ADR-0019: test kapsamı raporu ve alt eşik (JaCoCo).
    id("reservation.coverage")
    // ADR-0021: bağımlılıklardaki bilinen açıklar (OWASP dependency-check). "check"e bağlı değil.
    id("reservation.dependency-check")
    // ADR-0028: mutasyon testi (PIT): testler kodun yalnızca çalıştığını değil, sonucunun doğru olduğunu da sınıyor mu.
    id("reservation.mutation-testing")
    // ADR-0058: çözülen sürümler, geçişliler dahil, gradle.lockfile'da kilitli.
    id("reservation.dependency-locking")
}

group = "com.reservation"
version = "0.0.1-SNAPSHOT"

java {
    // ADR-0003: Gradle'ı hangi JDK çalıştırırsa çalıştırsın, kod Java 25 ile derlenir.
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

// ADR-0006: Mockito jar'ı test JVM'ine -javaagent olarak verilir (JEP 451).
val mockitoAgent = configurations.create("mockitoAgent")

dependencies {
    // ADR-0004: Spring Boot BOM, Gradle'ın yerleşik platform() desteğiyle.
    implementation(platform(library("spring-boot-bom")))
    testImplementation(platform(library("spring-boot-bom")))
    mockitoAgent(platform(library("spring-boot-bom")))
    // ADR-0061: OpenTelemetry enstrümantasyon BOM'u (2.34.0-alpha); SDK sürümü Spring Boot BOM'uyla aynı (1.68.0).
    implementation(platform(library("opentelemetry-instrumentation-bom-alpha")))
    testImplementation(platform(library("opentelemetry-instrumentation-bom-alpha")))
    // Sadece mockito-core jar'ı lazım, geçişli bağımlılıkları değil.
    mockitoAgent(library("mockito-core")) { isTransitive = false }
    // ADR-0009: @NullMarked ve @Nullable. Spring de geçişli getiriyor; platform-starter gibi Spring'siz projeler için açıkça.
    implementation(library("jspecify"))
    // Açıklı geçişlilerin tabanı (catalog'daki "-floor" notu): Kafka'nın sıkıştırma kütüphaneleri ve Jackson 2. Kısıt
    // implementation'da: test, integrationTest ve contractTest (project() ile) çalışma zamanında alır; kütüphane gelmeyen
    // modülde etkisiz. Jackson 2 derleme sınıf yollarına da girer: aşağıda her *Implementation kovasında.
    constraints {
        implementation(library("lz4-java-floor")) { because("lz4-java 1.11.3 ve öncesi açıklı (kafka-clients 1.11.2 getirir)") }
        implementation(library("snappy-java-floor")) {
            because("snappy-java 1.1.10.8 ve öncesi açıklı (kafka-clients 1.1.10.7 getirir)")
        }
    }
}

// Jackson 2'nin tabanı her *Implementation kovasında (main, test, integrationTest, contractTest): project() bağımlılığı
// implementation'daki platformu yalnızca çalışma zamanına taşır, integrationTest ve contractTest'in derleme sınıf yolu
// onu görmez (orada 2.22.1 kalıyordu).
val jackson2Floor = library("jackson2-bom-floor")
// Gömülü Tomcat'in tabanı da aynı kovalarda (catalog'daki "tomcat-floor" notu): servisler ve testleri aynı Tomcat'le koşar.
val tomcatFloors = listOf("tomcat-embed-core-floor", "tomcat-embed-el-floor", "tomcat-embed-websocket-floor")
    .map { library(it).get() }
    .map { "${it.module}:${it.versionConstraint.requiredVersion}" }
// WireMock'un handlebars'ı (catalog'daki "handlebars-floor" notu) integrationTest ve contractTest kovalarında.
val handlebarsFloor = library("handlebars-floor").get().let { "${it.module}:${it.versionConstraint.requiredVersion}" }
configurations.matching { it.name == "implementation" || it.name.endsWith("Implementation") }.configureEach {
    project.dependencies.add(name, project.dependencies.platform(jackson2Floor))
    tomcatFloors.forEach { floor ->
        project.dependencies.constraints.add(name, floor) { because("tomcat-embed 11.0.28 ve öncesi açıklı (CVE-2026-118028)") }
    }
    project.dependencies.constraints.add(name, handlebarsFloor) {
        because("handlebars 4.5.1 ve öncesi açıklı (CVE-2026-55760)")
    }
}

// ADR-0061: Micrometer projede yok. Spring Boot'un starter'ları (actuator, opentelemetry) Micrometer'ın metrik, iz ve registry
// modüllerini geçişli getirir; hepsi her yapılandırmadan dışlanır. Tek istisna micrometer-observation (ve bağımlısı
// micrometer-commons): Spring Framework 7'nin spring-web ve spring-context'i onu zorunlu bağımlılık olarak ister
// (ObservationRegistry.NOOP; RestClient, zamanlama, ResponseEntityExceptionHandler sınıf yüklemede ona dokunur). Jar
// sınıf yolunda kalır, kayıt yapan bir registry bean'i yoktur, kod ona dokunmaz: ArchUnit kuralı (NO_MICROMETER) kodda,
// bu dışlama sınıf yolunda korur; kilit dosyalarında io.micrometer'dan yalnızca bu iki satır kalır (ADR-0058).
configurations.configureEach {
    listOf(
        "micrometer-core",
        "micrometer-jakarta9",
        "micrometer-java21",
        "micrometer-tracing",
        "micrometer-tracing-bridge-otel",
        "micrometer-registry-otlp",
        "micrometer-registry-prometheus",
        "context-propagation",
    ).forEach { exclude(group = "io.micrometer", module = it) }
    listOf(
        "spring-boot-micrometer-metrics",
        "spring-boot-micrometer-observation",
        "spring-boot-micrometer-tracing",
        "spring-boot-micrometer-tracing-opentelemetry",
        "spring-boot-starter-micrometer-metrics",
    ).forEach { exclude(group = "org.springframework.boot", module = it) }
}

// ADR-0006: Gradle JVM Test Suites.
//   src/test/java            -> "test": unit ve slice testleri
//   src/integrationTest/java -> "integrationTest": uygulama gerçekten ayağa kalkar (*IT)
testing {
    suites {
        val test = getByName<JvmTestSuite>("test") {
            useJUnitJupiter()
        }

        register<JvmTestSuite>("integrationTest") {
            useJUnitJupiter()
            dependencies {
                implementation(project())
                implementation(platform(library("spring-boot-bom")))
                implementation(platform(library("opentelemetry-instrumentation-bom-alpha")))
            }
            targets.configureEach {
                testTask.configure {
                    shouldRunAfter(test)
                }
            }
        }
    }
}

tasks.named("check") {
    dependsOn(testing.suites.named("integrationTest"))
}

// ADR-0010: mimari kurallar (ArchUnit) kendi görevinde, CI'da ayrı adım (ADR-0055). ArchitectureTest test kaynak
// kümesinde durur; "test" onu çalıştırmaz, iki kez koşmaz. Mimari testi olmayan projede (architecture-rules) görev boş geçer.
//   ./gradlew architectureTest
val architectureTest = tasks.register<Test>("architectureTest") {
    group = "verification"
    description = "Mimari kuralları (ArchUnit, *ArchitectureTest) çalıştırır."
    val test = sourceSets.named("test")
    testClassesDirs = test.get().output.classesDirs
    classpath = test.get().runtimeClasspath
    useJUnitPlatform()
    filter {
        includeTestsMatching("*.ArchitectureTest")
        isFailOnNoMatchingTests = false
    }
    failOnNoDiscoveredTests = false
}

tasks.named<Test>("test") {
    filter {
        excludeTestsMatching("*.ArchitectureTest")
    }
}

tasks.named("check") {
    dependsOn(architectureTest)
}

// ADR-0065: önizleme özellikleri bütün projelerde açık. Derleyen bayrak çalıştıran JVM'de de olmak zorunda (sınıf dosyası
// 69.65535); test JVM'leri burada, bootRun spring-boot-service'te, Gatling load-test'te, PIT mutation-testing'de, imaj
// container-image'da (JAVA_TOOL_OPTIONS).
tasks.withType<Test>().configureEach {
    jvmArgs("-javaagent:${mockitoAgent.asPath}", "--enable-preview")
}

tasks.withType<JavaCompile>().configureEach {
    // -parameters: Spring'in metot parametre adlarını yansıma (reflection) ile okuyabilmesi için.
    // ADR-0065: --enable-preview; javac'ın her önizleme kullanımına verdiği [preview] uyarısı -Werror'ı düşürürdü, o
    // kategori kapalı (karar ADR'de, uyarı dosya başına bilgi vermez). Not satırı ("uses preview features") kalır.
    options.compilerArgs.addAll(listOf("-parameters", "-Xlint:all,-preview", "--enable-preview"))
}
