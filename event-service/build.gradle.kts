// Kotlin DSL: derleme zamanında tip kontrolü yapılır, IDE otomatik tamamlama sunar (bkz. ADR-0002).
plugins {
    java
    // Spring Boot Gradle eklentisi: bootRun, bootJar (çalıştırılabilir jar), bootBuildImage görevleri.
    // Sürüm version catalog'dan gelir (ADR-0004). "libs" tip güvenlidir: yanlış yazılırsa derleme hatası.
    alias(libs.plugins.spring.boot)
}

group = "com.ticketing"
version = "0.0.1-SNAPSHOT"

java {
    // Toolchain (ADR-0003): Gradle'ı hangi JDK çalıştırırsa çalıştırsın, kod Java 25 ile derlenir.
    // Makinede uygun JDK yoksa Gradle hata verir; JAVA_HOME'a bağımlılık ortadan kalkar.
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

// Depolar settings.gradle.kts'te merkezi olarak tanımlı (repositoriesMode = FAIL_ON_PROJECT_REPOS).

dependencies {
    // Spring Boot BOM, Gradle'ın yerleşik platform() desteğiyle içe aktarılır (ADR-0004).
    // BOM'daki sürümler "öneri"dir: grafikte daha yüksek bir sürüm istenirse o kazanır.
    implementation(platform(libs.spring.boot.bom))
    testImplementation(platform(libs.spring.boot.bom))

    // YENİ (Boot 4): Starter'lar modülerleşti. "starter-web" yerine teknolojiye özel "starter-webmvc".
    implementation(libs.spring.boot.starter.webmvc)
    implementation(libs.spring.boot.starter.actuator)

    // YENİ (Boot 4): Her starter'ın kendi test starter'ı var. RestTestClient (Framework 7) gerçek HTTP isteği atar.
    // bundle: catalog'da tanımlı bağımlılık grubu, tek satırda.
    testImplementation(libs.bundles.webmvc.test)
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.withType<JavaCompile>().configureEach {
    // -parameters: Spring'in metot parametre adlarını yansıma (reflection) ile okuyabilmesi için.
    options.compilerArgs.addAll(listOf("-parameters", "-Xlint:all"))
}

tasks.test {
    useJUnitPlatform()
}

tasks.named<org.springframework.boot.gradle.tasks.run.BootRun>("bootRun") {
    // YENİ (JDK 24'te deneysel, JDK 25'te ürün özelliği, JEP 519): Compact Object Headers.
    // Nesne başlığını 12 bayttan 8 bayta indirir, heap kullanımını azaltır.
    jvmArgs("-XX:+UseCompactObjectHeaders")
}
