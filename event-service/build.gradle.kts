// Kotlin DSL: derleme zamanında tip kontrolü yapılır, IDE otomatik tamamlama sunar (bkz. ADR-0002).
import org.springframework.boot.gradle.plugin.SpringBootPlugin

plugins {
    java
    // Spring Boot Gradle eklentisi: bootRun, bootJar (çalıştırılabilir jar), bootBuildImage görevleri.
    // NOT: Sürüm şimdilik burada yazılı. step-01.4'te version catalog'a taşınacak (ADR-0004).
    id("org.springframework.boot") version "4.2.0"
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

repositories {
    mavenCentral()
}

dependencies {
    // Spring Boot BOM: aşağıdaki bağımlılıkların sürümlerini belirler, biz sürüm yazmayız.
    // Gradle'ın yerleşik platform() desteği kullanılıyor. Alternatifleri step-01.4'te (ADR-0004) tartışılacak.
    implementation(platform(SpringBootPlugin.BOM_COORDINATES))
    testImplementation(platform(SpringBootPlugin.BOM_COORDINATES))

    // YENİ (Boot 4): Starter'lar modülerleşti. "starter-web" yerine teknolojiye özel "starter-webmvc".
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-actuator")

    // YENİ (Boot 4): Her starter'ın kendi test starter'ı var; sadece ihtiyaç duyulan test altyapısı gelir.
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    // YENİ (Framework 7): RestTestClient, çalışan sunucuya gerçek HTTP isteği atan test istemcisi.
    testImplementation("org.springframework.boot:spring-boot-resttestclient")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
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
