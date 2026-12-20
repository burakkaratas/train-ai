package com.reservation.platform.profiling;

import io.opentelemetry.sdk.resources.Resource;
import io.opentelemetry.sdk.trace.SpanProcessor;
import io.otel.pyroscope.PyroscopeOtelSpanProcessor;
import io.pyroscope.javaagent.PyroscopeAgent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.opentelemetry.autoconfigure.ConditionalOnEnabledOpenTelemetry;
import org.springframework.boot.opentelemetry.autoconfigure.OpenTelemetrySdkAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.Conditional;
import org.springframework.core.env.Environment;
import org.springframework.core.type.AnnotatedTypeMetadata;

/**
 * Sürekli profil (ADR-0063): adres verilmişse ({@code pyroscope.server.address}; ortamda {@code PYROSCOPE_SERVER_ADDRESS},
 * Pyroscope'un kendi değişken adı) Pyroscope Java SDK'sı başlatılır ve profiller doğrudan Pyroscope'a itilir. Adres yoksa
 * hiçbir şey kurulmaz: yerelde ve testlerde profil alınmaz.
 *
 * <ul>
 *   <li><b>Profil:</b> {@link PyroscopeProfiler}; CPU ({@code itimer}), tahsis ve kilit örnekleri, 15 saniyede bir yükleme;
 *       uygulama adı ve etiketler OpenTelemetry kaynağından.
 *   <li><b>İzden profile:</b> {@link PyroscopeOtelSpanProcessor} her kök span'in süresince profil örneklerini span kimliğiyle
 *       etiketler; platform her {@link SpanProcessor} bean'ini sağlayıcıya ekler (ADR-0061). Grafana'da span'den o anın
 *       alev grafiğine geçilir (Tempo veri kaynağı: tracesToProfiles).
 *   <li><b>Desteklenmeyen yer:</b> gömülü async-profiler Windows'ta yok; iki bean kurulmaz, bir uyarı loglanır
 *       ({@link SupportedPlatform}).
 * </ul>
 *
 * <p>Collector'dan geçmeyen tek sinyal: OpenTelemetry'nin profil sinyali hâlâ geliştirme aşamasında (Collector'da
 * feature gate), Pyroscope'un OTLP biçimi deneysel ve uygulama adını taşımıyor. Collector'ın profil pipeline'ı kararlı
 * olunca yol Collector'a alınır (ADR-0063, Sonuçlar).
 */
@AutoConfiguration(after = OpenTelemetrySdkAutoConfiguration.class)
@ConditionalOnClass(PyroscopeAgent.class)
@ConditionalOnEnabledOpenTelemetry
@ConditionalOnProperty(ReservationProfilingAutoConfiguration.SERVER_ADDRESS)
public final class ReservationProfilingAutoConfiguration {

    static final String SERVER_ADDRESS = "pyroscope.server.address";
    private static final Logger LOG = LoggerFactory.getLogger(ReservationProfilingAutoConfiguration.class);

    @Bean(destroyMethod = "close")
    @Conditional(SupportedPlatform.class)
    PyroscopeProfiler reservationProfiler(Resource resource, Environment environment) {
        return new PyroscopeProfiler(
                PyroscopeProfiler.config(resource, environment.getRequiredProperty(SERVER_ADDRESS)));
    }

    /**
     * Kök span'in profil örneklerini span kimliğiyle etiketler; span adı da profile etiket olur. Varsayılanlar tam bu
     * (yalnızca kök span, span adı eklenir); yapılandırmalı kurucu 2.2.0'da kullanımdan kalktı.
     */
    @Bean
    @Conditional(SupportedPlatform.class)
    SpanProcessor reservationProfilingSpanProcessor() {
        return new PyroscopeOtelSpanProcessor();
    }

    /** Desteklenmeyen platformda tek iş: adres verildiği hâlde profil alınmadığını bir kez söylemek. */
    @Bean
    @Conditional(UnsupportedPlatform.class)
    ProfilingUnavailable reservationProfilingUnavailable(Environment environment) {
        LOG.warn(
                "Pyroscope adresi verildi ({}) ama async-profiler bu platformda yok ({} {}): profil alınmıyor",
                environment.getProperty(SERVER_ADDRESS),
                System.getProperty("os.name"),
                System.getProperty("os.arch"));
        return new ProfilingUnavailable();
    }

    /** Yalnızca uyarının bir kez loglanmasını sağlayan işaret bean'i. */
    static final class ProfilingUnavailable {}

    /** Gömülü async-profiler'ın çalıştığı işletim sistemi ve mimari ({@link PyroscopeProfiler#supported}). */
    static final class SupportedPlatform implements Condition {

        @Override
        public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
            return PyroscopeProfiler.supported(System.getProperty("os.name"), System.getProperty("os.arch"));
        }
    }

    static final class UnsupportedPlatform implements Condition {

        @Override
        public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
            return !PyroscopeProfiler.supported(System.getProperty("os.name"), System.getProperty("os.arch"));
        }
    }
}
