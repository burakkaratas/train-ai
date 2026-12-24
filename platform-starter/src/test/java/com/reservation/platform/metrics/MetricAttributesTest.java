package com.reservation.platform.metrics;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Öznitelik anahtarı disiplini (ADR-0062): kimlik ve ADR-0060'ın yasak alanları düşer, sözleşmenin olağan anahtarları kalır. */
class MetricAttributesTest {

    @ParameterizedTest
    @ValueSource(
            strings = {
                "booking.id",
                "booking_id",
                "bookingId",
                "uuid",
                "holderUuid",
                "user.id",
                "userId",
                "email",
                "user.email",
                "customerEmail",
                "card.number",
                "token",
                "authorization",
                "password",
                "db.query.text",
                "network.peer.port",
                "network.peer.address",
                "client.port",
                "url.path",
                "url.full",
                "url.query",
                "user_agent.original"
            })
    void identifiersAndSensitiveNamesAreForbidden(String key) {
        assertThat(MetricAttributes.isForbiddenKey(key)).as(key).isTrue();
        assertThat(MetricAttributes.isAllowedKey(key)).as(key).isFalse();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "id",
                "http.route",
                "http.request.method",
                "http.response.status_code",
                "server.address",
                "url.scheme",
                "error.type",
                "network.protocol.version",
                "db.system.name",
                "db.operation.name",
                "db.query.summary",
                "server.port",
                "jvm.memory.pool.name",
                "hold.kind",
                "hold.outcome",
                "payment.result",
                "job.name",
                "log.level",
                "cache.result"
            })
    void conventionKeysAreAllowed(String key) {
        assertThat(MetricAttributes.isAllowedKey(key)).as(key).isTrue();
    }
}
