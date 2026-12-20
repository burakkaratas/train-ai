package com.reservation.platform.test;

import static org.assertj.core.api.Assertions.assertThat;

import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.context.Scope;
import io.opentelemetry.sdk.trace.data.SpanData;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.ServerSocket;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;

/**
 * İzler (ADR-0061). Her serviste tek satırlık bir alt sınıfla çalışır:
 *
 * <pre>{@code
 * class TracingIT extends AbstractTracingIT {}
 * }</pre>
 *
 * <p>Servis kendi kendini bir HTTP Interface ile çağırır ({@link ServiceCallTestConfiguration}): kullanıcının isteği,
 * servisin istemci çağrısı ve karşı tarafın sunucu span'i gerçekten ağdan geçer. İzler bellekte toplanır
 * ({@link TracingTestConfiguration}). Testlerde profil yok; örnekleme oranı platformun profilsiz değeri (yüzde 10)
 * olurdu: burada {@code 1.0} verilir ki sınanan şey rastlantı değil, kararın ebeveyne göre verilmesi olsun.
 *
 * <p>Sunucu span'i yanıt yazıldıktan sonra kapanır: test, span'leri kısa bir süre bekler.
 */
@SpringBootTest(
        webEnvironment = WebEnvironment.DEFINED_PORT,
        properties = "management.tracing.sampling.probability=1.0")
@AutoConfigureRestTestClient
@Import({ServiceCallTestConfiguration.class, TracingTestConfiguration.class})
public abstract class AbstractTracingIT {

    /** W3C traceparent: sürüm, iz, ebeveyn span, bayraklar (01 örneklenmiş, 00 örneklenmemiş). */
    private static final String TRACE_ID = "4bf92f3577b34da6a3ce929d0e0e4736";

    private static final String PARENT_SPAN_ID = "00f067aa0ba902b7";
    private static final String URL_PATH = "url.path";
    private static final int PORT = freePort();
    private static final Duration EXPORTED = Duration.ofSeconds(5);

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        ReservationKeycloak.registerIssuer(registry);
        registry.add("server.port", () -> PORT);
        registry.add(
                "spring.http.serviceclient." + ServiceCallTestConfiguration.GROUP + ".base-url",
                () -> "http://localhost:" + PORT);
    }

    @Autowired
    private RestTestClient client;

    @Autowired
    private TracingTestConfiguration.RecordedSpans spans;

    @Autowired
    private OpenTelemetry openTelemetry;

    @Value("${spring.application.name}")
    private String application;

    @BeforeEach
    void clear() {
        spans.reset();
    }

    /**
     * Kullanıcının isteği servis çağrısıyla birlikte tek iz: sunucu span'i, onun altında HTTP Interface'in istemci
     * span'i, onun hemen altında karşı tarafın sunucu span'i. Bağı {@code traceparent} başlığı kurar; hata yanıtındaki
     * {@code traceId} aynı izdir (ADR-0016). İstemci span'i sunucu span'inin soyundan gelir; arada başka bir span
     * olup olmaması enstrümantasyona kalmış, test yalnızca soyu denetler.
     */
    @Test
    void aServiceCallIsOneTrace() {
        String traceId = relay(null);

        List<SpanData> trace = awaitTrace(
                traceId, spans -> count(spans, server("/conflict")) == 1 && count(spans, server("/relay")) == 1);

        SpanData incoming = only(trace, server("/relay"));
        SpanData call = only(trace, AbstractTracingIT::isHttpCall);
        SpanData callee = only(trace, server("/conflict"));
        String described = describe(trace);
        assertThat(incoming.getParentSpanContext().isValid()).as(described).isFalse();
        assertThat(ancestors(trace, call)).as(described).contains(incoming.getSpanId());
        assertThat(callee.getParentSpanId()).as(described).isEqualTo(call.getSpanId());
    }

    /** Span'ler servisin adını ve platformun kaynak özniteliklerini taşır: Grafana'da servis, ortam ve ad alanı. */
    @Test
    void spansNameTheService() {
        String traceId = relay(null);

        SpanData incoming = only(awaitTrace(traceId, spans -> count(spans, server("/relay")) == 1), server("/relay"));

        assertThat(attributes(incoming.getResource().getAttributes()))
                .containsEntry("service.name", application)
                .containsEntry("service.namespace", "reservation")
                .containsEntry("deployment.environment.name", "prod");
    }

    /** Çağıranın izi sürer: gateway'in başlattığı iz, servisin span'lerinin ebeveynidir. */
    @Test
    void theCallersTraceContinues() {
        String traceId = relay("00-" + TRACE_ID + "-" + PARENT_SPAN_ID + "-01");

        assertThat(traceId).isEqualTo(TRACE_ID);
        SpanData incoming = only(awaitTrace(TRACE_ID, spans -> count(spans, server("/relay")) == 1), server("/relay"));
        assertThat(incoming.getParentSpanId()).isEqualTo(PARENT_SPAN_ID);
    }

    /**
     * Örnekleme ebeveyne göre: çağıran izi örneklemediyse ({@code -00}) servis de örneklemez, oran 1.0 olsa da. Bir iz ya
     * bütün servislerde vardır ya hiçbirinde; yarım iz olmaz. traceId yine aynı: loglar ve hata yanıtı onu taşır.
     */
    @Test
    void anUnsampledCallerIsNotSampled() {
        String traceId = relay("00-" + TRACE_ID + "-" + PARENT_SPAN_ID + "-00");
        // Ardından örneklenen bir istek: onun span'leri geldiğinde öncekiler de gelmiş olurdu.
        String sampled = relay(null);

        awaitTrace(sampled, spans -> count(spans, server("/conflict")) == 1);
        assertThat(traceId).isEqualTo(TRACE_ID);
        assertThat(trace(TRACE_ID)).isEmpty();
    }

    /**
     * Sağlık yoklaması iz üretmez: ne sunucu span'i ne de aynı istekteki güvenlik, Redis ve JDBC span'leri. Ardından
     * gelen kullanıcı isteğinin izi tamamlanınca bütün kök span'ler o isteğindir; ebeveynsiz kalmış bir span yoktur.
     */
    @Test
    void probesAreNotTraced() {
        client.get().uri("/actuator/health/readiness").exchange().expectBody(String.class);
        String sampled = relay(null);

        awaitTrace(sampled, spans -> count(spans, server("/conflict")) == 1);
        List<SpanData> finished = spans.finished();
        assertThat(finished)
                .as(describe(finished))
                .noneMatch(
                        span -> String.valueOf(attributes(span.getAttributes()).get(URL_PATH))
                                .startsWith("/actuator"))
                .filteredOn(span -> !span.getParentSpanContext().isValid())
                .allMatch(server("/relay"));
    }

    /** Kullanıcı isteği: servis kendini çağırır, karşı taraf 409 döner, kullanıcı 502 alır. traceId yanıttan. */
    private String relay(@Nullable String traceparent) {
        Map<?, ?> problem = client.get()
                .uri(ServiceCallTestConfiguration.PATH + "/relay")
                .headers(headers -> {
                    headers.setBearerAuth(ReservationKeycloak.accessToken("ayse"));
                    if (traceparent != null) {
                        headers.set("traceparent", traceparent);
                    }
                })
                .exchange()
                .expectStatus()
                .isEqualTo(502)
                .returnResult(Map.class)
                .getResponseBody();
        assertThat(problem).isNotNull();
        return String.valueOf(problem.get("traceId"));
    }

    /**
     * İş bir span'in içinde, gerçek bir isteğin sunucu span'i gibi: JDBC ve Lettuce span'leri o anki bağlama bağlanır;
     * bağlam boş olsaydı sorgu kökte kalır, örnekleyici onu düşürürdü ({@code ReservationSampler}).
     */
    protected final String inSpan(Runnable work) {
        Span span = openTelemetry.getTracer("test").spanBuilder("test").startSpan();
        try (Scope _ = span.makeCurrent()) {
            work.run();
            return span.getSpanContext().getTraceId();
        } finally {
            span.end();
        }
    }

    protected final List<SpanData> awaitTrace(String traceId, Predicate<List<SpanData>> complete) {
        long deadline = System.nanoTime() + EXPORTED.toNanos();
        List<SpanData> trace = trace(traceId);
        while (!complete.test(trace) && System.nanoTime() < deadline) {
            Thread.onSpinWait();
            trace = trace(traceId);
        }
        assertThat(complete).as("iz tamamlanmadı:%n%s", describe(trace)).accepts(trace);
        return trace;
    }

    /** İzin kısa dökümü: tür, ad, span, ebeveyn ve öznitelikler; hata mesajında okunur kalır. */
    private static String describe(List<SpanData> trace) {
        return trace.stream()
                .map(span -> "%s %s span=%s parent=%s %s"
                        .formatted(
                                span.getKind(),
                                span.getName(),
                                span.getSpanId(),
                                span.getParentSpanId(),
                                attributes(span.getAttributes())))
                .collect(Collectors.joining("\n"));
    }

    private List<SpanData> trace(String traceId) {
        return spans.finished().stream()
                .filter(span -> span.getTraceId().equals(traceId))
                .toList();
    }

    private static Predicate<SpanData> server(String pathEnd) {
        return span -> span.getKind() == SpanKind.SERVER
                && String.valueOf(attributes(span.getAttributes()).get(URL_PATH))
                        .endsWith(pathEnd);
    }

    /** HTTP istemci span'i (OpenTelemetry'nin HTTP anlam sözleşmesi): tam adres yalnızca istemci tarafında yazılır. */
    private static boolean isHttpCall(SpanData span) {
        return span.getKind() == SpanKind.CLIENT
                && attributes(span.getAttributes()).containsKey("url.full");
    }

    /** Span'in atalarının kimlikleri, en yakından köke. */
    private static List<String> ancestors(List<SpanData> trace, SpanData span) {
        Map<String, String> parents = trace.stream()
                .collect(Collectors.toMap(SpanData::getSpanId, SpanData::getParentSpanId, (first, _) -> first));
        List<String> ancestors = new ArrayList<>();
        for (String parent = span.getParentSpanId(); parents.containsKey(parent); parent = parents.get(parent)) {
            ancestors.add(parent);
        }
        return ancestors;
    }

    protected static long count(List<SpanData> trace, Predicate<SpanData> matching) {
        return trace.stream().filter(matching).count();
    }

    private static SpanData only(List<SpanData> trace, Predicate<SpanData> matching) {
        List<SpanData> found = trace.stream().filter(matching).toList();
        assertThat(found).as("izde tek span:%n%s", describe(trace)).hasSize(1);
        return found.getFirst();
    }

    protected static Map<String, Object> attributes(Attributes attributes) {
        Map<String, Object> map = new LinkedHashMap<>();
        attributes.forEach((key, value) -> map.put(key.getKey(), value));
        return map;
    }

    private static int freePort() {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
