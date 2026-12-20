package com.reservation.platform.test;

import static org.assertj.core.api.Assertions.assertThat;

import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.sdk.trace.data.SpanData;
import java.util.Map;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Veritabanı ve Redis olan serviste izler (ADR-0061): {@link AbstractTracingIT}'in bütün testleri ve veri katmanının
 * span'leri. Gateway {@link AbstractTracingIT}'i kullanır: sınıf yolunda Redis ve JDBC yok, bu sınıfın imzalarındaki
 * tipler orada yüklenemezdi (JUnit testi bulurken sınıfın metotlarını okur; ilk denemede {@code NoClassDefFoundError}).
 *
 * <pre>{@code
 * class TracingIT extends AbstractDataTracingIT {}
 * }</pre>
 */
public abstract class AbstractDataTracingIT extends AbstractTracingIT {

    @Autowired
    private DataSource dataSource;

    @Autowired
    private RedisConnectionFactory redis;

    @Autowired
    private TracingTestConfiguration.RecordedSpans recorded;

    /**
     * Her sorgu bir span (OpenTelemetry JDBC enstrümantasyonu): veritabanı anlam sözleşmesiyle, metni temizlenmiş. Sorgudaki
     * değer ({@code 'secret'}) span'in hiçbir özniteliğinde yok.
     */
    @Test
    void aQueryIsASpan() {
        String traceId =
                inSpan(() -> new JdbcTemplate(dataSource).queryForObject("select 'secret' as value", String.class));

        SpanData query = awaitTrace(traceId, spans -> count(spans, AbstractDataTracingIT::isQuery) > 0).stream()
                .filter(AbstractDataTracingIT::isQuery)
                .findFirst()
                .orElseThrow();
        Map<String, Object> attributes = attributes(query.getAttributes());
        assertThat(attributes).containsEntry("db.system.name", "postgresql");
        assertThat(attributes.values()).noneMatch(value -> String.valueOf(value).contains("secret"));
    }

    /**
     * Bir span'in içinde olmayan sorgu iz değil ({@code ReservationSampler}): Quartz'ın küme kaydı ve tetik sorguları,
     * havuzun sağlık sorgusu her birkaç saniyede tek span'lik bir iz olurdu. Ardından span'in içinde çalışan sorgu yine
     * span.
     */
    @Test
    void aQueryOutsideASpanIsNotATrace() {
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        jdbc.queryForObject("select 'detached' as value", String.class);
        String traceId = inSpan(() -> jdbc.queryForObject("select 'observed' as value", String.class));

        awaitTrace(traceId, spans -> count(spans, AbstractDataTracingIT::isQuery) > 0);
        assertThat(recorded.finished())
                .filteredOn(span -> !span.getParentSpanContext().isValid())
                .noneMatch(AbstractDataTracingIT::isJdbc);
    }

    /** Her Redis komutu bir span (Lettuce'un izleme kancası, OpenTelemetry). */
    @Test
    void aRedisCommandIsASpan() {
        String traceId = inSpan(() -> {
            try (var connection = redis.getConnection()) {
                connection.ping();
            }
        });

        assertThat(awaitTrace(traceId, spans -> count(spans, AbstractDataTracingIT::isRedisCommand) > 0))
                .anyMatch(AbstractDataTracingIT::isRedisCommand);
    }

    private static boolean isQuery(SpanData span) {
        return span.getKind() == SpanKind.CLIENT
                && attributes(span.getAttributes()).containsKey("db.system.name");
    }

    /** Veritabanı span'i ({@code db.*} öznitelikli). */
    private static boolean isJdbc(SpanData span) {
        return attributes(span.getAttributes()).keySet().stream().anyMatch(key -> key.startsWith("db."));
    }

    private static boolean isRedisCommand(SpanData span) {
        return span.getKind() == SpanKind.CLIENT
                && attributes(span.getAttributes()).containsValue("redis");
    }
}
