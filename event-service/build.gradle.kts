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
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

// Depolar settings.gradle.kts'te merkezi olarak tanımlı (repositoriesMode = FAIL_ON_PROJECT_REPOS).

// Mockito'nun jar'ını test JVM'ine -javaagent olarak vermek için ayrı bir configuration (ADR-0006).
// YENİ (Gradle 9.6): "val x by configurations.creating" delegate kalıbı deprecated (Gradle 10'da kalkacak).
// Yerine açık API: configurations.create(...), getByName(...), named(...).
val mockitoAgent = configurations.create("mockitoAgent")

dependencies {
    // Spring Boot BOM, Gradle'ın yerleşik platform() desteğiyle içe aktarılır (ADR-0004).
    implementation(platform(libs.spring.boot.bom))
    testImplementation(platform(libs.spring.boot.bom))
    mockitoAgent(platform(libs.spring.boot.bom))

    // YENİ (Boot 4): Starter'lar modülerleşti. "starter-web" yerine teknolojiye özel "starter-webmvc".
    implementation(libs.spring.boot.starter.webmvc)
    implementation(libs.spring.boot.starter.actuator)

    // Unit ve slice testleri (src/test). webmvc-test: JUnit 6, AssertJ, Mockito, MockMvcTester getirir.
    testImplementation(libs.bundles.webmvc.test)

    // Sadece mockito-core jar'ı lazım, geçişli bağımlılıkları değil.
    mockitoAgent(libs.mockito.core) { isTransitive = false }
}

// Gradle JVM Test Suites (ADR-0006): test türleri ayrı kaynak setlerinde.
//   src/test/java            -> "test" görevi: unit ve slice testleri. Hızlı, Spring sunucusu yok.
//   src/integrationTest/java -> "integrationTest" görevi: uygulama gerçekten ayağa kalkar.
testing {
    suites {
        val test = getByName<JvmTestSuite>("test") {
            useJUnitJupiter()
        }

        register<JvmTestSuite>("integrationTest") {
            useJUnitJupiter()
            dependencies {
                // Varsayılan "test" suite'i dışındaki suite'ler üretim koduna otomatik erişemez.
                implementation(project())
                implementation(platform(libs.spring.boot.bom))
                // Suite'lerin dependencies bloğu farklı bir API'dir (DependencyCollector):
                // bundle'lar implementation(...) ile değil, implementation.bundle(...) ile eklenir.
                implementation.bundle(libs.bundles.webmvc.test)
            }
            targets.configureEach {
                testTask.configure {
                    // Hızlı testler önce: unit testler kırılırsa yavaş testleri beklemeyiz.
                    shouldRunAfter(test)
                }
            }
        }
    }
}

tasks.named("check") {
    dependsOn(testing.suites.named("integrationTest"))
}

tasks.withType<Test>().configureEach {
    // JEP 451 (JDK 21+): Mockito'nun çalışma anında kendini agent olarak eklemesi uyarı verir ve gelecekte
    // engellenecek. Doğrusu, agent'ı JVM başlarken -javaagent ile vermektir.
    jvmArgs("-javaagent:${mockitoAgent.asPath}")
}

tasks.withType<JavaCompile>().configureEach {
    // -parameters: Spring'in metot parametre adlarını yansıma (reflection) ile okuyabilmesi için.
    options.compilerArgs.addAll(listOf("-parameters", "-Xlint:all"))
}

tasks.named<org.springframework.boot.gradle.tasks.run.BootRun>("bootRun") {
    // YENİ (JDK 24'te deneysel, JDK 25'te ürün özelliği, JEP 519): Compact Object Headers.
    jvmArgs("-XX:+UseCompactObjectHeaders")
}
