// NOT: Bu dosya event-service'in build dosyasının neredeyse aynısıdır.
// Bu tekrar bilinçli olarak bırakıldı; step-01.8'de convention plugin ile tek yere toplanacak.
plugins {
    java
    alias(libs.plugins.spring.boot)
}

group = "com.ticketing"
version = "0.0.1-SNAPSHOT"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

val mockitoAgent = configurations.create("mockitoAgent")

dependencies {
    implementation(platform(libs.spring.boot.bom))
    // Spring Cloud release train BOM'u: Spring Boot 4.2 ile uyumlu sürüm 2026.0 (Paddington).
    implementation(platform(libs.spring.cloud.bom))
    testImplementation(platform(libs.spring.boot.bom))
    mockitoAgent(platform(libs.spring.boot.bom))

    implementation(libs.spring.cloud.starter.gateway.server.webmvc)
    implementation(libs.spring.boot.starter.actuator)

    testImplementation(libs.bundles.webmvc.test)
    mockitoAgent(libs.mockito.core) { isTransitive = false }
}

testing {
    suites {
        val test = getByName<JvmTestSuite>("test") {
            useJUnitJupiter()
        }

        register<JvmTestSuite>("integrationTest") {
            useJUnitJupiter()
            dependencies {
                implementation(project())
                implementation(platform(libs.spring.boot.bom))
                implementation(platform(libs.spring.cloud.bom))
                implementation.bundle(libs.bundles.webmvc.test)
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

tasks.withType<Test>().configureEach {
    jvmArgs("-javaagent:${mockitoAgent.asPath}")
}

tasks.withType<JavaCompile>().configureEach {
    options.compilerArgs.addAll(listOf("-parameters", "-Xlint:all"))
}

tasks.named<org.springframework.boot.gradle.tasks.run.BootRun>("bootRun") {
    jvmArgs("-XX:+UseCompactObjectHeaders")
}
