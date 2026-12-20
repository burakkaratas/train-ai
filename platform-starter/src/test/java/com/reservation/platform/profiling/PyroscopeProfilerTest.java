package com.reservation.platform.profiling;

import static org.assertj.core.api.Assertions.assertThat;

import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.sdk.resources.Resource;
import io.pyroscope.http.Format;
import io.pyroscope.javaagent.EventType;
import io.pyroscope.javaagent.config.Config;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class PyroscopeProfilerTest {

    @Test
    void theConfigurationComesFromTheOpenTelemetryResource() {
        Resource resource = Resource.create(Attributes.builder()
                .put(PyroscopeProfiler.SERVICE_NAME, "payment-service")
                .put(PyroscopeProfiler.SERVICE_NAMESPACE, "reservation")
                .put(PyroscopeProfiler.DEPLOYMENT_ENVIRONMENT, "test")
                .put(PyroscopeProfiler.SERVICE_INSTANCE_ID, "payment-service-0")
                .build());

        Config config = PyroscopeProfiler.config(resource, "http://lgtm:4040");

        assertThat(config.applicationName).isEqualTo("payment-service");
        assertThat(config.serverAddress).isEqualTo("http://lgtm:4040");
        assertThat(config.format).isEqualTo(Format.JFR);
        assertThat(config.profilingEvent).isEqualTo(EventType.ITIMER);
        assertThat(config.profilingAlloc).isEqualTo(PyroscopeProfiler.ALLOC_THRESHOLD);
        assertThat(config.profilingLock).isEqualTo(PyroscopeProfiler.LOCK_THRESHOLD);
        assertThat(config.uploadInterval).isEqualTo(Duration.ofSeconds(15));
        assertThat(config.labels)
                .containsAllEntriesOf(Map.of(
                        "service_namespace", "reservation",
                        "deployment_environment_name", "test",
                        "service_instance_id", "payment-service-0"));
    }

    @Test
    void aResourceWithoutAServiceNameFallsBackToUnknownService() {
        Config config = PyroscopeProfiler.config(Resource.empty(), "http://localhost:4040");

        assertThat(config.applicationName).isEqualTo("unknown_service");
        assertThat(config.labels).doesNotContainKeys("service_namespace", "deployment_environment_name");
    }

    @ParameterizedTest
    @CsvSource({
        "Linux, amd64, true",
        "Linux, aarch64, true",
        "Mac OS X, aarch64, true",
        "Mac OS X, x86_64, true",
        "Windows 11, amd64, false",
        "Linux, riscv64, false",
        "FreeBSD, amd64, false"
    })
    void theEmbeddedProfilerRunsOnlyOnLinuxAndMacos(String os, String architecture, boolean expected) {
        assertThat(PyroscopeProfiler.supported(os, architecture)).isEqualTo(expected);
    }

    @Test
    void unknownPlatformIsUnsupported() {
        assertThat(PyroscopeProfiler.supported(null, "amd64")).isFalse();
        assertThat(PyroscopeProfiler.supported("Linux", null)).isFalse();
    }
}
