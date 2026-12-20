package com.reservation.platform.profiling;

import com.google.errorprone.annotations.FormatMethod;
import com.google.errorprone.annotations.FormatString;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.sdk.resources.Resource;
import io.pyroscope.http.Format;
import io.pyroscope.javaagent.EventType;
import io.pyroscope.javaagent.PyroscopeAgent;
import io.pyroscope.javaagent.api.Logger;
import io.pyroscope.javaagent.config.Config;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.slf4j.LoggerFactory;

/**
 * Pyroscope Java SDK'sının yaşam döngüsü (ADR-0063): {@link PyroscopeAgent#start} bean kurulurken, {@link PyroscopeAgent#stop}
 * bağlam kapanırken. {@code -javaagent} yok (ADR-0061'in "ajan yok" kararı sürer): SDK bir kütüphane çağrısıyla başlar,
 * bytecode'a dokunmaz; gömülü async-profiler'ı JVM'e bağlar (CPU örnekleri {@code itimer}, tahsis ve kilit örnekleri).
 *
 * <p>Yapılandırma OpenTelemetry kaynağından: uygulama adı {@code service.name}, etiketler {@code service_namespace},
 * {@code deployment_environment_name}, {@code service_instance_id} (Pyroscope etiket adları Prometheus biçiminde). Grafana'nın
 * Tempo veri kaynağı izdeki {@code service.name}'i Pyroscope'un {@code service_name} etiketine eşler (tracesToProfiles).
 *
 * <p>async-profiler yalnızca Linux (x64, arm64) ve macOS'ta; Windows'ta SDK başlatılmaz, uyarı loglanır ve servis profil
 * almadan çalışır (geliştirme makinesi). Konteyner imajları Linux.
 */
final class PyroscopeProfiler implements AutoCloseable {

    static final AttributeKey<String> SERVICE_NAME = AttributeKey.stringKey("service.name");
    static final AttributeKey<String> SERVICE_NAMESPACE = AttributeKey.stringKey("service.namespace");
    static final AttributeKey<String> SERVICE_INSTANCE_ID = AttributeKey.stringKey("service.instance.id");
    static final AttributeKey<String> DEPLOYMENT_ENVIRONMENT = AttributeKey.stringKey("deployment.environment.name");
    static final Duration UPLOAD_INTERVAL = Duration.ofSeconds(15);
    /** Tahsis örneği eşiği (her 512 KiB tahsiste bir örnek) ve kilit bekleme eşiği. */
    static final String ALLOC_THRESHOLD = "512k";

    static final String LOCK_THRESHOLD = "10ms";

    private static final Set<String> SUPPORTED_ARCHITECTURES = Set.of("amd64", "x86_64", "aarch64", "arm64");
    private static final org.slf4j.Logger LOG = LoggerFactory.getLogger(PyroscopeProfiler.class);

    private final Config config;

    PyroscopeProfiler(Config config) {
        this.config = config;
        PyroscopeAgent.start(new PyroscopeAgent.Options.Builder(config)
                .setLogger(new Slf4jLogger())
                .build());
        LOG.info(
                "Pyroscope profili açık: {} -> {} (event={}, alloc={}, lock={}, upload={}s)",
                config.applicationName,
                config.serverAddress,
                config.profilingEvent.id,
                config.profilingAlloc,
                config.profilingLock,
                config.uploadInterval.toSeconds());
    }

    Config config() {
        return config;
    }

    @Override
    public void close() {
        PyroscopeAgent.stop();
    }

    /** SDK'nın yapılandırması OpenTelemetry kaynağından; adres zorunlu, geri kalanı bu sınıfın varsayılanları. */
    static Config config(Resource resource, String serverAddress) {
        Map<String, String> labels = new LinkedHashMap<>();
        putLabel(labels, "service_namespace", resource.getAttribute(SERVICE_NAMESPACE));
        putLabel(labels, "deployment_environment_name", resource.getAttribute(DEPLOYMENT_ENVIRONMENT));
        putLabel(labels, "service_instance_id", resource.getAttribute(SERVICE_INSTANCE_ID));
        String serviceName = resource.getAttribute(SERVICE_NAME);
        return new Config.Builder()
                .setApplicationName(serviceName == null ? "unknown_service" : serviceName)
                .setServerAddress(serverAddress)
                .setFormat(Format.JFR)
                .setProfilingEvent(EventType.ITIMER)
                .setProfilingAlloc(ALLOC_THRESHOLD)
                .setProfilingLock(LOCK_THRESHOLD)
                .setUploadInterval(UPLOAD_INTERVAL)
                .setLabels(labels)
                .setLogLevel(Logger.Level.WARN)
                .build();
    }

    /** Gömülü async-profiler'ın çalıştığı yer: Linux ve macOS, x64 ve arm64. */
    static boolean supported(@Nullable String osName, @Nullable String architecture) {
        if (osName == null || architecture == null) {
            return false;
        }
        String os = osName.toLowerCase(Locale.ROOT);
        return (os.contains("linux") || os.contains("mac"))
                && SUPPORTED_ARCHITECTURES.contains(architecture.toLowerCase(Locale.ROOT));
    }

    private static void putLabel(Map<String, String> labels, String key, @Nullable String value) {
        if (value != null && !value.isBlank()) {
            labels.put(key, value);
        }
    }

    /** SDK'nın kendi logunu SLF4J'ye taşır (ADR-0060: tek log yolu); seviye eşlemesi birebir. */
    private static final class Slf4jLogger implements Logger {

        private static final org.slf4j.Logger SDK = LoggerFactory.getLogger("io.pyroscope");

        @Override
        @FormatMethod
        public void log(Level level, @FormatString String message, Object... arguments) {
            String line = arguments.length == 0 ? message : String.format(Locale.ROOT, message, arguments);
            switch (level) {
                case DEBUG -> SDK.debug("pyroscope: {}", line);
                case INFO -> SDK.info("pyroscope: {}", line);
                case WARN -> SDK.warn("pyroscope: {}", line);
                case ERROR -> SDK.error("pyroscope: {}", line);
            }
        }
    }
}
