package com.reservation.platform.management;

import com.reservation.platform.client.ServiceClients;
import com.reservation.platform.security.ReservationLogin;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.concurrent.StructuredTaskScope;
import java.util.concurrent.StructuredTaskScope.Joiner;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.security.oauth2.client.OAuth2AuthorizeRequest;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientManager;
import org.springframework.web.client.RestClient;

/**
 * Readiness'tan önce ısınma (ADR-0051). Spring Boot {@link ApplicationRunner}'ları web sunucusu açıldıktan sonra, ama
 * readiness "trafik alabilir" ({@code ACCEPTING_TRAFFIC}) olmadan önce çalıştırır: Kubernetes kopyaya istek göndermeye
 * ısınma bitince başlar.
 *
 * <p>Isınma, ilk isteğin yavaşlığının tembel başlangıçlardan gelen kısmını öne alır:
 *
 * <ol>
 *   <li><b>Servisin kendi token'ı</b> (client credentials): Keycloak'a ilk bağlantı, OAuth2 istemcisinin sınıfları.
 *   <li><b>Kendi readiness ucuna ({@code /actuator/health/readiness}) birkaç istek, o token'la:</b> Tomcat, filtre zinciri, token doğrulama
 *       (Keycloak'ın imza anahtarları ilk kez burada indirilir ve önbelleğe girer), JSON, veritabanı bağlantı havuzu
 *       (sağlık denetimi bir bağlantı açar).
 * </ol>
 *
 * <p>Isınma readiness'ı hiçbir zaman sonsuza kadar tutmaz ve açılışı düşürmez: süresi sınırlıdır
 * ({@code reservation.warmup.timeout}, varsayılan 30 saniye), adımlardaki hata yalnızca günlüğe yazılır. Keycloak
 * kapalıyken servis yine açılır (ADR-0013), yalnızca ısınmamış olur. JIT derlemesini ısıtmaz; o step-06.9'un konusu.
 *
 * <p>Giriş modunda (backoffice, ADR-0089) servis token'ı yoktur: oradaki istemci yöneticisi kullanıcının isteğine bağlı,
 * ısınmanın iş parçasında istek yok; uç token'sız çağrılır (sağlık uçları açık). Uygulama bir yol altındaysa
 * ({@code server.servlet.context-path}) uç o yolun altındadır; Actuator ayrı porttaysa onun yolu
 * ({@code management.server.base-path}).
 */
public final class ReadinessWarmup implements ApplicationRunner {

    private static final Logger LOG = LoggerFactory.getLogger(ReadinessWarmup.class);

    static final String TIMEOUT = "reservation.warmup.timeout";
    static final String REQUESTS = "reservation.warmup.requests";

    private final ObjectProvider<OAuth2AuthorizedClientManager> clients;
    private final Environment environment;
    private volatile Result result = new Result(false, 0, 0, 0, false);

    ReadinessWarmup(ObjectProvider<OAuth2AuthorizedClientManager> clients, Environment environment) {
        this.clients = clients;
        this.environment = environment;
    }

    /**
     * Son ısınmanın sonucu: token alındı mı, kaç istek atıldı, kaçı yanıt aldı, süre doldu mu.
     *
     * @param tokenObtained servisin kendi token'ı alındı
     * @param requests atılan istek sayısı
     * @param answered yanıt alan (durumu ne olursa olsun) istek sayısı
     * @param firstStatus ilk isteğin durum kodu (yanıt yoksa 0); ısınma readiness'tan önce çalıştığı için 503
     * @param timedOut süre doldu, ısınma yarıda bırakıldı
     */
    public record Result(boolean tokenObtained, int requests, int answered, int firstStatus, boolean timedOut) {}

    public Result result() {
        return result;
    }

    @Override
    public void run(ApplicationArguments args) throws InterruptedException {
        Duration timeout = Binder.get(environment).bind(TIMEOUT, Duration.class).orElse(Duration.ofSeconds(30));
        long start = System.nanoTime();
        var progress = new Progress();
        // Structured Concurrency (JEP 505, önizleme; ADR-0065): ısınma bu kapsamın alt görevi. Süre kapsamın ayarı
        // (withTimeout): dolunca kapsam iptal edilir, alt görev kesilir (interrupt), join TimeoutException atar; kapsam
        // kapanırken alt görevin bitmesini bekler. Eskiden elle: Thread.ofVirtual().start, join(timeout), interrupt.
        // awaitAll: alt görevin hatası kapsamı düşürmez; ısınmanın hatası yalnızca loga yazılır (ADR-0051).
        boolean finished = true;
        try (var scope = StructuredTaskScope.<Void, Void>open(
                Joiner.awaitAll(), config -> config.withName("readiness-warmup").withTimeout(timeout))) {
            scope.fork(() -> warm(progress));
            scope.join();
        } catch (StructuredTaskScope.TimeoutException expired) {
            finished = false;
        }
        result = new Result(
                progress.tokenObtained,
                progress.requests.get(),
                progress.answered.get(),
                progress.firstStatus.get(),
                !finished);
        long millis = Duration.ofNanos(System.nanoTime() - start).toMillis();
        if (finished) {
            LOG.atInfo()
                    .addKeyValue("warmup.millis", millis)
                    .addKeyValue("warmup.authenticated", progress.tokenObtained)
                    .addKeyValue("warmup.requests", progress.requests.get())
                    .addKeyValue("warmup.answered", progress.answered.get())
                    .log("Warmup finished");
        } else {
            LOG.atWarn()
                    .addKeyValue("warmup.timeout", timeout)
                    .log("Warmup abandoned, the replica is ready without it");
        }
    }

    private void warm(Progress progress) {
        @Nullable String token = serviceToken();
        progress.tokenObtained = token != null;
        RestClient self = selfClient();
        int count = Binder.get(environment).bind(REQUESTS, Integer.class).orElse(3);
        for (int i = 0; i < count && !Thread.currentThread().isInterrupted(); i++) {
            progress.requests.incrementAndGet();
            try {
                // Readiness grubu: hazır olmadan önce 503 (OUT_OF_SERVICE) döner; veritabanı olan serviste bağlantı da
                // açılır (ADR-0050). Durum önemli değil, yolun kendisi ısınır.
                var entity = self.get()
                        .uri(readinessPath())
                        .headers(headers -> {
                            if (token != null) {
                                headers.setBearerAuth(token);
                            }
                        })
                        .retrieve()
                        .onStatus(status -> true, (request, response) -> {})
                        .toBodilessEntity();
                progress.firstStatus.compareAndSet(0, entity.getStatusCode().value());
                progress.answered.incrementAndGet();
            } catch (RuntimeException e) {
                LOG.info("Warmup request failed", e);
            }
        }
    }

    private @Nullable String serviceToken() {
        OAuth2AuthorizedClientManager manager = clients.getIfAvailable();
        if (manager == null || ReservationLogin.MODE.equals(environment.getProperty(ReservationLogin.MODE_PROPERTY))) {
            return null;
        }
        try {
            OAuth2AuthorizedClient client =
                    manager.authorize(OAuth2AuthorizeRequest.withClientRegistrationId(ServiceClients.REGISTRATION_ID)
                            .principal(environment.getProperty("spring.application.name", "application"))
                            .build());
            return client == null ? null : client.getAccessToken().getTokenValue();
        } catch (RuntimeException e) {
            LOG.info("Warmup could not obtain the service token", e);
            return null;
        }
    }

    /** Kendi readiness ucunun yolu: bağlam yolu (ya da ayrı yönetim portunun yolu) + Actuator'ın yolu. */
    String readinessPath() {
        String prefix = environment.containsProperty("local.management.port")
                ? environment.getProperty("management.server.base-path", "")
                : environment.getProperty("server.servlet.context-path", "");
        return prefix + environment.getProperty("management.endpoints.web.base-path", "/actuator")
                + "/health/readiness";
    }

    private RestClient selfClient() {
        // Actuator ayrı bir portta da olabilir (management.server.port).
        String port =
                environment.getProperty("local.management.port", environment.getProperty("local.server.port", "8080"));
        var factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1)).build());
        factory.setReadTimeout(Duration.ofSeconds(10));
        return RestClient.builder()
                .requestFactory(factory)
                .baseUrl("http://localhost:" + port)
                .defaultHeader(HttpHeaders.USER_AGENT, "readiness-warmup")
                .build();
    }

    private static final class Progress {
        volatile boolean tokenObtained;
        final AtomicInteger requests = new AtomicInteger();
        final AtomicInteger answered = new AtomicInteger();
        final AtomicInteger firstStatus = new AtomicInteger();
    }
}
