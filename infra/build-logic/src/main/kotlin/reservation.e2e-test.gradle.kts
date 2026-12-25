// Convention plugin: uçtan uca testler (ADR-0093). Kullanım: plugins { id("reservation.e2e-test") }
//
// Testler src/e2eTest/java altında durur ve ÇALIŞAN bir sisteme gateway üzerinden istek atar: uygulamayı açmaz.
//   docker compose -f infra/compose.yaml -f infra/compose.apps.yaml up -d --wait
//   ./gradlew e2eTest
//   build/reports/tests/e2eTest/index.html
//
// "build" testleri yalnızca derler ve denetler (Spotless, Checkstyle, Error Prone): sistem olmadan çalışmazlar, check'e
// bağlı değiller. Ayarlar -P ile; "e2e." ile başlayan her Gradle özelliği aynı adla sistem özelliği olur:
//   ./gradlew e2eTest -Pe2e.baseUrl=http://localhost:8080 -Pe2e.mailpitUrl=
// Gradle sistemi göremez: koşu her seferinde baştan (önbellekten "UP-TO-DATE" sayılmaz).

plugins {
    java
    // ADR-0008: testler de üretim koduyla aynı biçim ve stil kurallarına uyar.
    id("reservation.code-style")
    // ADR-0009: derleme zamanı hata analizi ve NullAway.
    id("reservation.error-prone")
    // ADR-0021: kökteki dependencyCheckAll her included build'de bu görevi arar.
    id("reservation.dependency-check")
    // ADR-0058: testlerin bağımlılıkları da kilitli.
    id("reservation.dependency-locking")
}

group = "com.reservation"
version = "0.0.1-SNAPSHOT"

java {
    // ADR-0003: servislerle aynı JDK.
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

// ADR-0065: java-conventions bu projede yok (Spring yok, birim testi yok); derleyici bayrakları onunla aynı.
tasks.withType<JavaCompile>().configureEach {
    options.compilerArgs.addAll(listOf("-parameters", "-Xlint:all,-preview", "--enable-preview"))
}

testing {
    suites {
        register<JvmTestSuite>("e2eTest") {
            useJUnitJupiter()
            dependencies {
                // Sürümler Spring Boot BOM'undan (servislerle aynı JUnit, AssertJ, Awaitility, Jackson).
                implementation(project.dependencies.platform(library("spring-boot-bom")))
                implementation(library("jspecify"))
                implementation(library("assertj-core"))
                implementation(library("awaitility"))
                implementation(library("jackson-databind"))
            }
            targets.configureEach {
                testTask.configure {
                    description = "Çalışan sisteme uçtan uca testler (ADR-0093): gateway, Keycloak, Mailpit."
                    jvmArgs("--enable-preview", "-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8")
                    systemProperties(providers.gradlePropertiesPrefixedBy("e2e.").get())
                    // Sistem Gradle'ın girdisi değil: her koşu gerçekten koşar.
                    outputs.upToDateWhen { false }
                    testLogging {
                        events("passed", "skipped", "failed")
                        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
                    }
                }
            }
        }
    }
}

// Derleme build'in parçası (Error Prone ve NullAway her PR'da), koşu değil.
tasks.named("check") {
    dependsOn(tasks.named("e2eTestClasses"))
}
