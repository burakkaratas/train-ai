// Convention plugin: servisler arası HTTP sözleşme testi (ADR-0048), Stubborn Contract ile.
// reservation.spring-boot-service uygular; her serviste "contractTest" suite'i olur.
//
//   src/contractTest/resources/contracts/<tüketici>/*.yml  -> üretici: sözleşmeden test üretilir (generateContractTests)
//   src/contractTest/java                                  -> üreticinin taban sınıfı, tüketicinin stub testleri
//
// Tüketici sözleşmeyi üreticinin projesinden, depo içinden alır: build onu contractTest sınıf yoluna kopyalar, stub runner
// YAML'ı çalışırken WireMock stub'ına çevirir. Stub jar'ı yayınlanmaz, build sırası yoktur. Docker gerekmez: üretici
// @WebMvcTest, tüketici yalnızca HTTP istemcisi; platform-starter'ın testFixtures'ı (Testcontainers) bu suite'e girmez,
// girerse contractTest düşer.

import org.gradle.api.plugins.jvm.JvmTestSuite

plugins {
    java
    id("sh.stubborn.contract")
}

// Servisin kısa adı: booking-service -> booking. Üreticide sözleşme klasörü, tüketicide aradığı klasör bu ad.
val shortName = project.name.removeSuffix("-service").replace("-", "")

contracts {
    // Üretilen testler JUnit 5 (Jupiter) ve MockMvc ile: uygulama ayağa kalkmaz, ağ yok.
    setTestFramework("JUNIT5")
    setTestMode("MOCKMVC")
    // Sözleşmesi olmayan servis (tüketici, gateway) için üretilen test yok.
    setFailOnNoContracts(false)
    // Taban sınıf sözleşme klasöründen (tüketicinin kısa adı) seçilir: contracts/booking -> BookingBase. Paket web
    // adaptörünün paketi: denetleyiciler paket içinde görünür, taban sınıf @WebMvcTest'te onları adıyla seçer.
    val webAdapter = "${project.group}.$shortName.adapter.in.web"
    setPackageWithBaseClasses(webAdapter)
    setBasePackageForTests(webAdapter)
}

// Stubborn contractTest'i test suite'inin üstüne kurar: bağımlılıkları (testImplementation) ve test sınıflarını da alır.
// O sınıf yolunda platform-starter'ın testFixtures'ı var; Testcontainers ve her Spring testine PostgreSQL bağlayan
// ContextCustomizerFactory gelir. Burada ayrılır: contractTest yalnızca kendi bağımlılıklarını görür.
listOf("contractTestCompileOnly", "contractTestImplementation", "contractTestRuntimeOnly").forEach { name ->
    configurations.named(name) { setExtendsFrom(emptySet()) }
}
sourceSets.named("contractTest") {
    compileClasspath = configurations["contractTestCompileClasspath"]
    runtimeClasspath = output + configurations["contractTestRuntimeClasspath"]
}

// Docker'sızlığı sınıf yolu kanıtlar. DOCKER_HOST'u bozmak yetmez: Testcontainers yapılandırılan yolu bulamazsa
// yerel soketi (Windows'ta npipe, Linux'ta /var/run/docker.sock) dener ve bağlanır. Testcontainers sınıf yolundaysa
// contractTest başlamadan düşer.
val contractRuntimeComponents = configurations.named("contractTestRuntimeClasspath")
    .flatMap { it.incoming.artifacts.resolvedArtifacts }
    .map { artifacts -> artifacts.map { it.id.componentIdentifier.displayName } }
tasks.named<Test>("contractTest") {
    // Yerel değişken: lambda betiğin kendisine başvurursa configuration cache onu saklayamaz.
    val components = contractRuntimeComponents
    doFirst {
        val containers = components.get().filter { it.startsWith("org.testcontainers:") }
        if (containers.isNotEmpty()) {
            throw GradleException("contractTest Docker'a bağlanmamalı (ADR-0048); sınıf yolunda: $containers")
        }
    }
}

// Sözleşmeden üretilen testler (build/generated-test-sources) Checkstyle'dan muaf: kodu araç yazar, adları
// (validate_quoteSlotHold) ve yıldızlı importları onundur. Elle yazılan taban sınıflar ve tüketici testleri denetlenir.
tasks.named<Checkstyle>("checkstyleContractTest") {
    // Yerel değişken: lambda betiğin kendisine başvurursa configuration cache onu saklayamaz.
    val generatedTests = layout.buildDirectory.dir("generated-test-sources").get().asFile
    exclude { element -> element.file.startsWith(generatedTests) }
}

dependencies {
    "contractTestImplementation"(platform(library("spring-boot-bom")))
    "contractTestImplementation"(platform(library("stubborn-contract-bom")))
    // WireMock'un getirdiği Guava'nın tabanı (catalog'daki "guava-contract-test" notu). Testlerin üretildiği sınıf yolu
    // (contractTestGeneratorRuntimeClasspath) da WireMock'u getirir ve orada hiçbir BOM yok.
    constraints {
        listOf("contractTestImplementation", "contractTestGeneratorRuntimeClasspath").forEach { configuration ->
            add(configuration, library("guava-contract-test")) { because("WireMock 3.13.2 açıklı Guava 33.5.0'ı getirir") }
        }
        // Mesaj sözleşmelerinin üreticisi Kafka istemcisini de getirir; tabanlar (catalog'daki "-floor" notu) burada da.
        add("contractTestGeneratorRuntimeClasspath", library("lz4-java-floor")) { because("lz4-java 1.11.3 ve öncesi açıklı") }
        add("contractTestGeneratorRuntimeClasspath", library("snappy-java-floor")) {
            because("snappy-java 1.1.10.8 ve öncesi açıklı")
        }
    }
    "contractTestImplementation"(project())
    // Üreticinin taban sınıfı ve tüketicinin dilimi; RestAssured, stub runner ve MockMvc'yi de getirir.
    "contractTestImplementation"(library("platform-starter")) {
        capabilities {
            requireFeature("contract-test-fixtures")
        }
    }
}

// Tüketici: üreticilerin bu servis için yazdığı sözleşmeler (../<üretici>/src/contractTest/resources/contracts/<kısa ad>),
// stub runner'ın sınıf yolunda aradığı yere: META-INF/<grup>/<üretici>/<sürüm>/contracts. Kopya olduğu için Gradle
// üreticinin sözleşmesindeki değişikliği görür, tüketicinin testi yeniden çalışır.
val producerContracts = layout.buildDirectory.dir("producer-contracts")
val copyProducerContracts = tasks.register<Sync>("copyProducerContracts") {
    description = "Üreticilerin bu servis için yazdığı sözleşmeleri contractTest sınıf yoluna kopyalar (ADR-0048)."
    val repositoryRoot = rootDir.parentFile
    repositoryRoot.listFiles { file -> file.isDirectory }.orEmpty().sortedBy { it.name }.forEach { producer ->
        from(producer.resolve("src/contractTest/resources/contracts/$shortName")) {
            into("META-INF/${project.group}/${producer.name}/${project.version}/contracts")
        }
    }
    into(producerContracts)
}

testing.suites.named<JvmTestSuite>("contractTest") {
    useJUnitJupiter()
    sources {
        output.dir(mapOf("builtBy" to copyProducerContracts), producerContracts)
    }
}
