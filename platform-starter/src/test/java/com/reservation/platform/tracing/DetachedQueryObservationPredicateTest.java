package com.reservation.platform.tracing;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import org.junit.jupiter.api.Test;

class DetachedQueryObservationPredicateTest {

    private final DetachedQueryObservationPredicate predicate = new DetachedQueryObservationPredicate();

    /** Quartz'ın, havuzun, zamanlanmış işin gözlemsiz sorgusu. */
    @Test
    void aQueryWithoutAParentIsNotObserved() {
        assertThat(predicate.test("jdbc.connection", new Observation.Context())).isFalse();
        assertThat(predicate.test("jdbc.query", new Observation.Context())).isFalse();
    }

    @Test
    void aQueryInsideAnObservationIsObserved() {
        // Handler'sız bir kayıt Noop gözlem döner; gerçek bir ebeveyn için bir handler gerekir.
        ObservationRegistry registry = ObservationRegistry.create();
        registry.observationConfig().observationHandler(_ -> true);
        Observation.Context context = new Observation.Context();
        context.setParentObservation(Observation.start("http.server.requests", registry));

        assertThat(predicate.test("jdbc.query", context)).isTrue();
    }

    /** Gözlem yokken datasource-micrometer sorgunun ebeveynini bağlantının gözlemi yapar; bağlantı süzüldüyse o Noop. */
    @Test
    void aQueryUnderAFilteredConnectionIsNotObserved() {
        Observation.Context context = new Observation.Context();
        context.setParentObservation(Observation.NOOP);

        assertThat(predicate.test("jdbc.query", context)).isFalse();
    }

    /** Kök gözlemler (istek, zamanlanmış iş) süzülmez: izi onlar başlatır. */
    @Test
    void anotherRootObservationIsObserved() {
        assertThat(predicate.test("http.server.requests", new Observation.Context()))
                .isTrue();
        assertThat(predicate.test("tasks.scheduled.execution", new Observation.Context()))
                .isTrue();
    }
}
