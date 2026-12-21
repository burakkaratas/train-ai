package com.reservation.platform.test;

import com.reservation.platform.client.ServiceClients;
import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.BusinessException.Reason;
import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.security.AuthenticatedService;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.client.annotation.ClientRegistrationId;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;
import org.springframework.web.service.registry.ImportHttpServices;

/**
 * {@link AbstractServiceCallIT}'in servisi kendi kendini çağırır: servis uç noktaları ve onları çağıran bir HTTP
 * Interface, aynı uygulamada. Gerçek bir servis çağrısıyla aynı yol: istemci platformun token'ını alır, istek ağdan
 * geçer, güvenlik zinciri token'ı doğrular.
 */
@TestConfiguration(proxyBeanMethods = false)
@ImportHttpServices(group = ServiceCallTestConfiguration.GROUP, types = ServiceCallTestConfiguration.SelfClient.class)
@Import(ServiceCallTestConfiguration.ServiceCallTestController.class)
public class ServiceCallTestConfiguration {

    /** HTTP Interface grubunun adı; adresi {@code spring.http.serviceclient.self.base-url}. */
    public static final String GROUP = "self";

    static final String PATH = "/api/v1/test-service-calls";

    /** Yavaş ve geciken gövdeli uç noktaların kaç kez çağrıldığı: yeniden deneme sayısı buradan okunur (ADR-0069). */
    static final AtomicInteger SLOW_CALLS = new AtomicInteger();

    static final AtomicInteger STALLED_CALLS = new AtomicInteger();

    /** Çağıranın kim olduğu ve hangi token'la geldiği. */
    public record Caller(String clientId, String tokenId) {}

    @HttpExchange(PATH)
    @ClientRegistrationId(ServiceClients.REGISTRATION_ID)
    public interface SelfClient {

        @GetExchange("/caller")
        Caller caller();

        @GetExchange("/customer-only")
        void customerOnly();

        @GetExchange("/conflict")
        void conflict();

        @GetExchange("/slow")
        void slow();

        @GetExchange("/stalled-body")
        Caller stalledBody();

        @GetExchange("/garbled")
        Caller garbled();
    }

    /**
     * Yol sürümü {@code {version}}: API sürümü açık serviste (inventory-service) eşleme sürümsüz olduğu için her sürüme,
     * açık olmayan serviste düz bir yol değişkenine uyar.
     */
    @RestController
    @RequestMapping("/api/v{version}/test-service-calls")
    public static class ServiceCallTestController {

        private final SelfClient self;

        public ServiceCallTestController(SelfClient self) {
            this.self = self;
        }

        @GetMapping("/caller")
        @PreAuthorize("hasRole('SERVICE')")
        public Caller caller(AuthenticatedService caller, @AuthenticationPrincipal Jwt token) {
            return new Caller(caller.clientId(), String.valueOf(token.getId()));
        }

        @GetMapping("/customer-only")
        @PreAuthorize("hasRole('CUSTOMER')")
        public void customerOnly() {}

        @GetMapping("/conflict")
        @PreAuthorize("hasRole('SERVICE')")
        public void conflict() {
            throw new BusinessException(Reason.CONFLICT, PlatformErrorCodes.CONCURRENT_MODIFICATION);
        }

        @GetMapping("/slow")
        @PreAuthorize("hasRole('SERVICE')")
        public void slow() throws InterruptedException {
            SLOW_CALLS.incrementAndGet();
            Thread.sleep(AbstractServiceCallIT.SLOW_MILLIS);
        }

        /**
         * Başlıklar ve gövdenin yarısı hemen, kalanı okuma süresinden sonra: ısınmamış bir kopyada görülen durum
         * (ADR-0051). İstemci gövdeyi okurken süre dolar; Spring bunu {@code ResourceAccessException} olarak değil,
         * gövdeyi çözemeyen bir {@code RestClientException} olarak atar, altında {@code IOException} vardır.
         */
        @GetMapping("/stalled-body")
        @PreAuthorize("hasRole('SERVICE')")
        public void stalledBody(HttpServletResponse response) throws IOException, InterruptedException {
            STALLED_CALLS.incrementAndGet();
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.getWriter().write("{\"clientId\":\"");
            response.flushBuffer();
            Thread.sleep(AbstractServiceCallIT.SLOW_MILLIS);
            response.getWriter().write("late\",\"tokenId\":\"late\"}");
        }

        /** Yanıt zamanında ve tam gelir ama JSON değildir: okunamayan yanıt, altında {@code IOException} yoktur. */
        @GetMapping("/garbled")
        @PreAuthorize("hasRole('SERVICE')")
        public void garbled(HttpServletResponse response) throws IOException {
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.getWriter().write("{\"clientId\": not-json}");
        }

        /** Kullanıcının isteği servisi çağırır; servisin hatası yakalanmaz, platforma kalır. */
        @GetMapping("/relay")
        @PreAuthorize("hasRole('CUSTOMER')")
        public void relay() {
            self.conflict();
        }

        /** Kullanıcının isteği gövdesi geciken servisi çağırır; hata platforma kalır. */
        @GetMapping("/relay-stalled-body")
        @PreAuthorize("hasRole('CUSTOMER')")
        public Caller relayStalledBody() {
            return self.stalledBody();
        }

        /** Kullanıcının isteği okunamayan yanıt veren servisi çağırır; hata platforma kalır. */
        @GetMapping("/relay-garbled")
        @PreAuthorize("hasRole('CUSTOMER')")
        public Caller relayGarbled() {
            return self.garbled();
        }
    }
}
