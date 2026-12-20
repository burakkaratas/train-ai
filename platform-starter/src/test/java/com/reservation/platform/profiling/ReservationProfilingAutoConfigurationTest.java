package com.reservation.platform.profiling;

import static org.assertj.core.api.Assertions.assertThat;

import io.opentelemetry.sdk.resources.Resource;
import io.opentelemetry.sdk.trace.SpanProcessor;
import io.otel.pyroscope.PyroscopeOtelSpanProcessor;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/**
 * Adres yoksa hiçbir şey kurulmaz. Adres varsa kurulan bean'ler platforma bağlıdır: Linux ve macOS'ta profil ve span
 * işlemcisi (test makinesi Linux CI ya da macOS ise SDK gerçekten başlar ve 4040'a ulaşamadığı için yeniden dener; test
 * bunu bir kez tetikleyip kapatır), Windows'ta yalnızca uyarı bean'i.
 */
class ReservationProfilingAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withBean(Resource.class, () -> Resource.getDefault())
            .withConfiguration(AutoConfigurations.of(ReservationProfilingAutoConfiguration.class));

    @Test
    void nothingIsConfiguredWithoutAServerAddress() {
        runner.run(context -> {
            assertThat(context).doesNotHaveBean(PyroscopeProfiler.class);
            assertThat(context).doesNotHaveBean(SpanProcessor.class);
            assertThat(context).doesNotHaveBean(ReservationProfilingAutoConfiguration.ProfilingUnavailable.class);
        });
    }

    @Test
    void theServerAddressSelectsTheProfilerOrTheWarningByPlatform() {
        boolean supported = PyroscopeProfiler.supported(System.getProperty("os.name"), System.getProperty("os.arch"));
        runner.withPropertyValues("pyroscope.server.address=http://127.0.0.1:1").run(context -> {
            if (supported) {
                assertThat(context).hasSingleBean(PyroscopeProfiler.class);
                assertThat(context.getBean(PyroscopeProfiler.class).config().serverAddress)
                        .isEqualTo("http://127.0.0.1:1");
                assertThat(context.getBean(SpanProcessor.class)).isInstanceOf(PyroscopeOtelSpanProcessor.class);
                assertThat(context).doesNotHaveBean(ReservationProfilingAutoConfiguration.ProfilingUnavailable.class);
            } else {
                assertThat(context).doesNotHaveBean(PyroscopeProfiler.class);
                assertThat(context).doesNotHaveBean(SpanProcessor.class);
                assertThat(context).hasSingleBean(ReservationProfilingAutoConfiguration.ProfilingUnavailable.class);
            }
        });
    }
}
