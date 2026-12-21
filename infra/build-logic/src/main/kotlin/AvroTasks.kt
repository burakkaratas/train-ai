import org.apache.avro.Schema
import org.apache.avro.SchemaCompatibility
import org.apache.avro.compiler.specific.SpecificCompiler
import org.apache.avro.generic.GenericData
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.SkipWhenEmpty
import org.gradle.api.tasks.TaskAction
import org.gradle.process.ExecOperations
import java.io.ByteArrayOutputStream
import java.io.File
import javax.inject.Inject

// Avro görevleri (ADR-0072): reservation.kafka uygular. Üçüncü taraf Gradle eklentisi yok; Avro'nun kendi kod üreticisi
// (SpecificCompiler) ve uyumluluk denetleyicisi (SchemaCompatibility) doğrudan çağrılır.

/**
 * Avro şemalarından ({@code .avsc}) Java sınıfları: üreticinin kendi şemaları ve tükettiği servislerin şemaları. Her şema
 * dosyası kendi içinde tamdır (başka dosyadaki türe başvurmaz).
 */
@CacheableTask
abstract class GenerateAvroJava : DefaultTask() {

    @get:InputFiles
    @get:SkipWhenEmpty
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val schemas: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun generate() {
        val output = outputDirectory.get().asFile
        output.deleteRecursively()
        output.mkdirs()
        // SpecificCompiler şablonlarını (Velocity) iş parçacığının sınıf yükleyicisinden okur; Gradle'ın görev iş
        // parçacığında o yükleyici Avro'yu görmez.
        val thread = Thread.currentThread()
        val previous = thread.contextClassLoader
        thread.contextClassLoader = SpecificCompiler::class.java.classLoader
        try {
            schemas.files.sortedBy { it.path }.forEach { file ->
                SpecificCompiler(Schema.Parser().parse(file)).apply {
                    // java.lang.String (Avro'nun varsayılanı CharSequence/Utf8): olay alanları doğrudan karşılaştırılır.
                    setStringType(GenericData.StringType.String)
                    setFieldVisibility(SpecificCompiler.FieldVisibility.PRIVATE)
                    // Olay değişmez: alanlar kurucu ya da builder ile verilir.
                    setCreateSetters(false)
                    // decimal mantıksal türü BigDecimal olur (para).
                    setEnableDecimalLogicalType(true)
                    setOutputCharacterEncoding("UTF-8")
                }.compileToDestination(file, output)
            }
        } finally {
            thread.contextClassLoader = previous
        }
        // Projenin derleyicisi her lint uyarısını hata sayar (-Xlint:all -Werror). Avro'nun record sınıfları Serializable
        // ama birleşim alanı Object: "serial" uyarısı. Şablon kopyalamak yerine sınıfın başına bastırma eklenir.
        output.walkTopDown().filter { it.isFile && it.extension == "java" }.forEach { source ->
            val text = source.readText(Charsets.UTF_8)
            source.writeText(text.replace(GENERATED, "@SuppressWarnings(\"serial\")\n$GENERATED"), Charsets.UTF_8)
        }
    }

    private companion object {
        const val GENERATED = "@org.apache.avro.specific.AvroGenerated\npublic "
    }
}

/**
 * Şema evrimi denetimi (ADR-0072): kuralı FULL_TRANSITIVE. Servisin her şeması git geçmişindeki BÜTÜN sürümleriyle iki
 * yönde karşılaştırılır: yeni şemayla okuyan eski olayı, eski şemayla okuyan yeni olayı okuyabilmeli. Böylece dağıtım
 * sırası serbest kalır (önce üretici ya da önce tüketici) ve topic'teki en eski olay da okunur.
 *
 * <p>Kayıt servisi gerekmez; aynı kural çalışırken Apicurio Registry'de de var (şemayı kaydederken uygular). Sığ klonda
 * geçmiş eksik olur ve denetim hiçbir şey görmeden geçerdi: görev o durumda düşer (CI'da {@code fetch-depth: 0}).
 */
abstract class CheckAvroCompatibility : DefaultTask() {

    @get:InputFiles
    @get:SkipWhenEmpty
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val schemas: ConfigurableFileCollection

    @get:Internal
    abstract val repositoryRoot: DirectoryProperty

    @get:Inject
    abstract val execOperations: ExecOperations

    @TaskAction
    fun check() {
        val root = repositoryRoot.get().asFile
        if (git(root, "rev-parse", "--is-shallow-repository").trim() == "true") {
            throw GradleException("Şema uyumluluğu git geçmişinden denetlenir (ADR-0072); sığ klonda geçmiş eksik. CI'da fetch-depth: 0")
        }
        val failures = mutableListOf<String>()
        schemas.files.sortedBy { it.path }.forEach { file ->
            val path = file.relativeTo(root).invariantSeparatorsPath
            val current = Schema.Parser().parse(file)
            val commits = git(root, "log", "--format=%H", "--", path).lines().map { it.trim() }.filter { it.isNotEmpty() }
            commits.forEach { commit ->
                val old = Schema.Parser().parse(git(root, "show", "$commit:$path"))
                failures += incompatibilities(path, commit.take(7), reader = current, writer = old, "yeni şema eski olayı okuyamaz")
                failures += incompatibilities(path, commit.take(7), reader = old, writer = current, "eski şema yeni olayı okuyamaz")
            }
            logger.info("{}: {} geçmiş sürümle iki yönde uyumlu", path, commits.size)
        }
        if (failures.isNotEmpty()) {
            throw GradleException(
                "Kırıcı şema değişikliği (FULL_TRANSITIVE, ADR-0072). Yeni alan varsayılanla eklenir, varsayılanı olan alan " +
                    "çıkarılır; başka değişiklik yeni bir şema ve topic ister:\n" + failures.joinToString("\n")
            )
        }
    }

    private fun incompatibilities(path: String, commit: String, reader: Schema, writer: Schema, direction: String): List<String> {
        val result = SchemaCompatibility.checkReaderWriterCompatibility(reader, writer).result
        return result.incompatibilities.map { "  $path ($commit sürümüne karşı, $direction): ${it.type} ${it.location} ${it.message}" }
    }

    private fun git(root: File, vararg arguments: String): String {
        val output = ByteArrayOutputStream()
        execOperations.exec {
            commandLine(listOf("git", "-C", root.path) + arguments)
            standardOutput = output
        }
        return output.toString(Charsets.UTF_8)
    }
}
