package com.reservation.platform.test;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.platform.metrics.MetricAttributes;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.sdk.metrics.data.HistogramPointData;
import io.opentelemetry.sdk.metrics.data.MetricData;
import io.opentelemetry.sdk.metrics.data.MetricDataType;
import io.opentelemetry.sdk.metrics.data.PointData;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;

/**
 * Metrik standardı her serviste (ADR-0062). Servis şunu yazar:
 *
 * <pre>{@code
 * class MetricsIT extends AbstractMetricsIT {}
 * }</pre>
 *
 * <p>Denetlenen: HTTP sunucu histogramı yönlendirme kalıbıyla ve SLO kovalarıyla, kovada exemplar (iz kimliği; örnekleme
 * 1.0); JVM metrikleri; veritabanı olan serviste havuz ve sorgu süresi; hiçbir noktada kimlik ya da hassas ad anahtarı;
 * kaynakta servis, ad alanı, kopya kimliği ve ortam. Nokta sayısı loglanır: ADR-0062'nin Doğrulama tablosu için.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = "management.tracing.sampling.probability=1.0")
@AutoConfigureRestTestClient
@Import(MetricsTestConfiguration.class)
public abstract class AbstractMetricsIT {

    private static final Logger LOG = LoggerFactory.getLogger(AbstractMetricsIT.class);
    private static final String HTTP_SERVER_DURATION = "http.server.request.duration";
    private static final AttributeKey<String> HTTP_ROUTE = AttributeKey.stringKey("http.route");
    private static final List<String> JVM_METRICS =
            List.of("jvm.memory.used", "jvm.thread.count", "jvm.cpu.count", "jvm.class.count");

    @Autowired
    protected RestTestClient client;

    @Autowired
    protected Environment environment;

    @Autowired
    private MetricsTestConfiguration.RecordedMetrics recorded;

    @Autowired
    private ObjectProvider<DataSource> dataSource;

    @DynamicPropertySource
    static void keycloak(DynamicPropertyRegistry registry) {
        ReservationKeycloak.registerIssuer(registry);
    }

    /** Her istek histograma, yönlendirme kalıbıyla (yol değil); kovalar enstrümantasyonun SLO önerisi (5 ms ... 10 s). */
    @Test
    void httpRequestsAreHistogramsByRouteWithSloBuckets() {
        client.get().uri("/actuator/health").exchange().expectStatus().isOk();

        HistogramPointData point = httpServerPoints().stream()
                .filter(p -> "/actuator/health".equals(p.getAttributes().get(HTTP_ROUTE)))
                .findFirst()
                .orElseThrow();
        assertThat(point.getBoundaries()).contains(0.005, 0.25, 10.0);
        assertThat(point.getAttributes().get(AttributeKey.longKey("http.response.status_code")))
                .isEqualTo(200L);
    }

    /** Exemplar (ADR-0062): örneklenen bir isteğin ölçümü kovaya iz kimliğini yazar; Grafana'dan Tempo'ya. */
    @Test
    void histogramBucketsCarryExemplarsWithTheTraceId() {
        client.get()
                .uri("/api/v1/metrics-check")
                .headers(headers -> headers.setBearerAuth(ReservationKeycloak.accessToken("ada")))
                .exchange()
                .expectStatus()
                .isNotFound();

        assertThat(httpServerPoints())
                .filteredOn(p -> {
                    String route = p.getAttributes().get(HTTP_ROUTE);
                    return route == null || !route.startsWith("/actuator");
                })
                .flatExtracting(HistogramPointData::getExemplars)
                .isNotEmpty()
                .allSatisfy(exemplar ->
                        assertThat(exemplar.getSpanContext().isValid()).isTrue());
    }

    /**
     * Seri sayısı istek sayısıyla büyümez (#64): aynı yönlendirmeye farklı sorgu ve {@code User-Agent} ile gelen istekler tek
     * noktada toplanır. Süzgeç enstrümantasyonun öznitelik önerisini (advice) geçersiz kıldığı için {@code url.path},
     * {@code url.query}, {@code user_agent.original} ve {@code network.peer.address} noktaya giriyordu; yolda kimlik olan
     * uçta her kayıt yeni bir seri açıyordu.
     */
    @Test
    void httpSeriesDoNotGrowWithThePathQueryOrUserAgent() {
        for (int probe = 0; probe < 3; probe++) {
            String agent = "metrics-probe-" + probe;
            client.get()
                    .uri("/actuator/health?probe=" + probe)
                    .header("User-Agent", agent)
                    .exchange()
                    .expectStatus()
                    .isOk();
        }

        List<HistogramPointData> health = httpServerPoints().stream()
                .filter(p -> "/actuator/health".equals(p.getAttributes().get(HTTP_ROUTE)))
                .toList();
        assertThat(health).hasSize(1);
        assertThat(health.getFirst().getAttributes().asMap().keySet())
                .extracting(AttributeKey::getKey)
                .contains("http.route", "http.request.method", "http.response.status_code")
                .doesNotContain("url.path", "url.query", "user_agent.original", "network.peer.address", "client.port");
    }

    @Test
    void jvmMetricsArePresent() {
        assertThat(names()).containsAll(JVM_METRICS);
    }

    /**
     * Veritabanı olan serviste havuz (HikariCP) ve sorgu süresi (JDBC enstrümantasyonu, kararlı sözleşme); gateway'de yok.
     * Lettuce de aynı adla ({@code db.system.name=redis}) bir histogram verir: ad birden çok metrikte olabilir, PostgreSQL'inki
     * aranır. Gateway step-12'den beri Redis kullanır (ADR-0077): orada Redis'in süresi olabilir, havuz ve PostgreSQL yok.
     */
    @Test
    void servicesWithADatabaseExposeThePoolAndQueryDurations() throws SQLException {
        DataSource source = dataSource.getIfAvailable();
        if (source == null) {
            Collection<MetricData> metrics = recorded.collect();
            assertThat(metrics)
                    .extracting(MetricData::getName)
                    .noneMatch(name -> name.startsWith("db.client.connection."));
            assertThat(metrics.stream()
                            .filter(metric -> metric.getName().equals("db.client.operation.duration"))
                            .flatMap(metric -> metric.getHistogramData().getPoints().stream())
                            .map(point -> point.getAttributes().get(AttributeKey.stringKey("db.system.name"))))
                    .doesNotContain("postgresql");
            return;
        }
        try (Connection connection = source.getConnection();
                PreparedStatement statement = connection.prepareStatement("select 1");
                ResultSet result = statement.executeQuery()) {
            assertThat(result.next()).isTrue();
        }

        Collection<MetricData> metrics = recorded.collect();
        assertThat(metrics)
                .extracting(MetricData::getName)
                .contains("db.client.connection.count", "db.client.connection.limit", "db.client.operation.duration");
        assertThat(metrics)
                .filteredOn(metric -> metric.getName().equals("db.client.operation.duration"))
                .anySatisfy(metric -> assertThat(metric.getHistogramData().getPoints())
                        .isNotEmpty()
                        .allSatisfy(
                                point -> assertThat(point.getAttributes().get(AttributeKey.stringKey("db.system.name")))
                                        .isEqualTo(databaseSystem())));
    }

    /**
     * Servisin veritabanı ({@code db.system.name}): PostgreSQL; reporting-service'inki ClickHouse'un okuyucusu
     * (ADR-0081).
     */
    protected String databaseSystem() {
        return "postgresql";
    }

    /** Kardinalite ve kişisel veri (ADR-0062): hiçbir noktada kimlik ya da hassas ad anahtarı; kaynak dört özniteliği taşır. */
    @Test
    void noPointCarriesAForbiddenAttributeKeyAndTheResourceIsComplete() {
        client.get().uri("/actuator/health").exchange().expectStatus().isOk();
        Collection<MetricData> metrics = recorded.collect();

        List<String> offending = new ArrayList<>();
        int points = 0;
        for (MetricData metric : metrics) {
            assertThat(metric.getResource().getAttributes().asMap().keySet())
                    .extracting(AttributeKey::getKey)
                    .contains(
                            "service.name", "service.namespace", "service.instance.id", "deployment.environment.name");
            for (PointData point : metric.getData().getPoints()) {
                points++;
                point.getAttributes().forEach((key, value) -> {
                    if (MetricAttributes.isForbiddenKey(key.getKey())) {
                        offending.add(metric.getName() + " " + key.getKey());
                    }
                });
            }
        }
        assertThat(offending).isEmpty();
        assertThat(points).isGreaterThan(20);
        // Ölçüm, denetim değil: ADR-0062'nin Doğrulama tablosu için.
        LOG.info(
                "[metrics] {} metrics={} points={}",
                environment.getProperty("spring.application.name"),
                metrics.size(),
                points);
    }

    private List<HistogramPointData> httpServerPoints() {
        return recorded.collect().stream()
                .filter(metric ->
                        metric.getName().equals(HTTP_SERVER_DURATION) && metric.getType() == MetricDataType.HISTOGRAM)
                .flatMap(metric -> metric.getHistogramData().getPoints().stream())
                .toList();
    }

    private List<String> names() {
        return recorded.collect().stream().map(MetricData::getName).toList();
    }
}
