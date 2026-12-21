// Convention plugin: olay yayınlayan ya da dinleyen servis (ADR-0072). Servis build.gradle.kts'ine id("reservation.kafka")
// ekler. Bugün booking-service (yayınlar) ve notification-service (dinler).
//
//   bağlantı, serializer, hata işleyici, DLT -> platform-starter (ReservationKafkaAutoConfiguration, KafkaDefaultsEnvironmentPostProcessor)
//   olay şemaları                            -> üreticinin src/main/avro/*.avsc; sınıflar com.reservation.events.<üretici>
//   tüketicinin şemaları                     -> üreticinin klasöründen, depo içinden: reservationEvents { consumes("booking-service") }
//   şema evrimi                              -> checkAvroCompatibility (check'e bağlı): FULL_TRANSITIVE, git geçmişine karşı
//   yayınlayan kod                           -> servisin adapter/out/messaging paketi, dinleyen kod adapter/in/messaging (ArchUnit)
//   testlerdeki Kafka ve kayıt servisi       -> platform-starter testFixtures (ReservationKafka, Testcontainers)

plugins {
    java
    checkstyle
}

/** Servisin tükettiği olayların üreticileri: onların şemalarından da sınıf üretilir. */
abstract class ReservationEventsExtension {
    abstract val producers: org.gradle.api.provider.ListProperty<String>

    fun consumes(vararg producer: String) = producers.addAll(*producer)
}

val events = extensions.create<ReservationEventsExtension>("reservationEvents")
val repositoryRoot = rootDir.parentFile
val ownSchemas = layout.projectDirectory.dir("src/main/avro").asFileTree.matching { include("**/*.avsc") }
val generatedAvro = layout.buildDirectory.dir("generated/sources/avro/main")

val generateAvroJava = tasks.register<GenerateAvroJava>("generateAvroJava") {
    description = "Avro şemalarından (servisin ve tükettiği üreticilerin) Java sınıflarını üretir (ADR-0072)."
    schemas.from(ownSchemas)
    schemas.from(events.producers.map { producers ->
        producers.map { fileTree(repositoryRoot.resolve("$it/src/main/avro")) { include("**/*.avsc") } }
    })
    outputDirectory = generatedAvro
}

sourceSets.named("main") {
    java.srcDir(generateAvroJava)
}

val checkAvroCompatibility = tasks.register<CheckAvroCompatibility>("checkAvroCompatibility") {
    description = "Servisin Avro şemalarını git geçmişindeki bütün sürümleriyle karşılaştırır (FULL_TRANSITIVE, ADR-0072)."
    group = "verification"
    schemas.from(ownSchemas)
    repositoryRoot = layout.projectDirectory.dir("..")
}

tasks.named("check") {
    dependsOn(checkAvroCompatibility)
}

// Üretilen sınıflar Checkstyle'dan muaf: kodu Avro yazar. Error Prone zaten build/generated'i atlar (reservation.error-prone).
tasks.withType<Checkstyle>().configureEach {
    // Yerel değişken: lambda betiğin kendisine başvurursa configuration cache onu saklayamaz.
    val generated = generatedAvro.get().asFile
    exclude { element -> element.file.startsWith(generated) }
}

dependencies {
    implementation(library("spring-boot-starter-kafka"))
    implementation(library("avro"))
    implementation(library("apicurio-registry-avro-serde-kafka")) {
        // Kayıt servisinin istemcisi JDK'nın HTTP istemcisiyle konuşur; Vert.x bağdaştırıcısı gerekmez. Groovy yalnızca
        // betikli şema kurallarında (kullanılmıyor).
        exclude(group = "io.apicurio", module = "apicurio-registry-java-sdk-adapter-vertx")
        exclude(group = "org.apache.groovy", module = "groovy")
    }
    // Kafka span'leri (ADR-0061, ADR-0072): platform-starter üreticiye ve dinleyiciye OpenTelemetry'yi takar.
    runtimeOnly(library("opentelemetry-kafka-clients"))
    runtimeOnly(library("opentelemetry-spring-kafka"))
}

testing.suites.named<JvmTestSuite>("integrationTest") {
    dependencies {
        implementation(library("spring-boot-starter-kafka"))
        // Olay sınıfları (SpecificRecordBase alt sınıfları) testte okunur: derleyici üst sınıfı görmeli.
        implementation(library("avro"))
        implementation(library("testcontainers-kafka"))
    }
}

// Mesaj sözleşmeleri (ADR-0048, ADR-0072), Docker'sız: üretici sözleşmeyi yayıncının çıktısına karşı, tüketici
// sözleşmenin gövdesini (Avro'ya çevrilmiş) dinleyicisine karşı sınar. Sözleşme şemayı sınıf yolundan okur
// (metadata.kafka.avro.schema: classpath:avro/<üretici>/<Kayıt>.avsc): servisin ve tükettiği üreticilerin şemaları oraya.
val contractSchemas = layout.buildDirectory.dir("contract-avro")
val copyContractSchemas = tasks.register<Sync>("copyContractSchemas") {
    description = "Olay şemalarını mesaj sözleşmelerinin okuduğu yere (contractTest sınıf yolu, avro/<üretici>) kopyalar (ADR-0072)."
    val own = project.name
    from(ownSchemas) { into("avro/${own.removeSuffix("-service")}") }
    // Tüketicide üreticinin şemaları üreticinin kısa adıyla (görev yapılandırılırken servisin reservationEvents'i okunmuş).
    events.producers.get().forEach { producer ->
        from(repositoryRoot.resolve("$producer/src/main/avro")) {
            include("**/*.avsc")
            into("avro/${producer.removeSuffix("-service")}")
        }
    }
    into(contractSchemas)
}

testing.suites.named<JvmTestSuite>("contractTest") {
    dependencies {
        implementation(library("spring-boot-starter-kafka"))
        implementation(library("avro"))
    }
    sources {
        output.dir(mapOf("builtBy" to copyContractSchemas), contractSchemas)
    }
}
