package com.reservation.platform.tracing;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.observation.Observation;
import java.net.URI;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.client.observation.ClientRequestObservationContext;
import org.springframework.http.server.observation.ServerRequestObservationContext;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

class ActuatorObservationPredicateTest {

    private final ActuatorObservationPredicate predicate = new ActuatorObservationPredicate("/actuator");

    @AfterEach
    void clear() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void anActuatorRequestIsNotObserved() {
        assertThat(predicate.test("http.server.requests", server("/actuator/health/readiness")))
                .isFalse();
        assertThat(predicate.test("http.server.requests", server("/actuator"))).isFalse();
    }

    @Test
    void anApplicationRequestIsObserved() {
        assertThat(predicate.test("http.server.requests", server("/api/v1/events")))
                .isTrue();
        assertThat(predicate.test("http.server.requests", server("/actuatorx"))).isTrue();
    }

    /** Güvenlik, Redis ve JDBC gözlemleri isteğin yolunu bilmez: o anki istekten okunur. */
    @Test
    void anotherObservationFollowsTheCurrentRequest() {
        RequestContextHolder.setRequestAttributes(
                new ServletRequestAttributes(new MockHttpServletRequest("GET", "/actuator/health")));
        assertThat(predicate.test("spring.security.filterchains", new Observation.Context()))
                .isFalse();

        RequestContextHolder.setRequestAttributes(
                new ServletRequestAttributes(new MockHttpServletRequest("GET", "/api/v1/events")));
        assertThat(predicate.test("spring.security.filterchains", new Observation.Context()))
                .isTrue();
    }

    /** İstek dışında (zamanlanmış iş, açılış) gözlem açılır. */
    @Test
    void anObservationOutsideARequestIsObserved() {
        assertThat(predicate.test("jdbc.query", new Observation.Context())).isTrue();
    }

    /** Servisin kendi readiness ucunu çağırması (ADR-0051) da yoklama. */
    @Test
    void aCallToAnActuatorIsNotObserved() {
        assertThat(predicate.test("http.client.requests", client("http://localhost:8080/actuator/health/readiness")))
                .isFalse();
        assertThat(predicate.test("http.client.requests", client("http://inventory:8080/api/v1/events")))
                .isTrue();
    }

    @Test
    void theBasePathComesFromTheManagementSettings() {
        ActuatorObservationPredicate management = new ActuatorObservationPredicate("/manage");

        assertThat(management.test("http.server.requests", server("/manage/health")))
                .isFalse();
        assertThat(management.test("http.server.requests", server("/actuator/health")))
                .isTrue();
    }

    private static ServerRequestObservationContext server(String path) {
        return new ServerRequestObservationContext(
                new MockHttpServletRequest("GET", path), new MockHttpServletResponse());
    }

    private static ClientRequestObservationContext client(String uri) {
        return new ClientRequestObservationContext(new MockClientHttpRequest(HttpMethod.GET, URI.create(uri)));
    }
}
