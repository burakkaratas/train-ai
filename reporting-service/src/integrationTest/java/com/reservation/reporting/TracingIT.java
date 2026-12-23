package com.reservation.reporting;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.platform.test.AbstractTracingIT;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.sdk.trace.data.SpanData;
import java.util.Map;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * İzler (ADR-0061): servis çağrısı tek iz, ebeveyne göre örnekleme, kaynak öznitelikleri; ClickHouse sorgusu da JDBC
 * span'i (ADR-0081). Redis yok: {@code AbstractDataTracingIT} değil.
 */
class TracingIT extends AbstractTracingIT {

    @Autowired
    private DataSource dataSource;

    /**
     * Okuyucunun sorgusu bir span: ClickHouse olarak, metni temizlenmiş. Parametresiz {@code Statement} ile:
     * {@code PreparedStatement}'ın metni temizlenmez (değerler zaten {@code ?}), {@code JdbcClient} hep onu kullanır.
     */
    @Test
    void aClickHouseQueryIsASpan() {
        String traceId =
                inSpan(() -> new JdbcTemplate(dataSource).queryForObject("SELECT 'secret' AS value", String.class));

        SpanData query = awaitTrace(traceId, spans -> count(spans, TracingIT::isQuery) > 0).stream()
                .filter(TracingIT::isQuery)
                .findFirst()
                .orElseThrow();
        Map<String, Object> attributes = attributes(query.getAttributes());
        assertThat(attributes).containsEntry("db.system.name", "clickhouse");
        assertThat(attributes.values()).noneMatch(value -> String.valueOf(value).contains("secret"));
    }

    private static boolean isQuery(SpanData span) {
        return span.getKind() == SpanKind.CLIENT
                && attributes(span.getAttributes()).containsKey("db.system.name");
    }
}
