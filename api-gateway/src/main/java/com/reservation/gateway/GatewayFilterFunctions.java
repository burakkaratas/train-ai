package com.reservation.gateway;

import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.ratelimit.RateLimitDecision;
import com.reservation.platform.ratelimit.RateLimiter;
import org.springframework.cloud.gateway.server.mvc.common.MvcUtils;
import org.springframework.cloud.gateway.server.mvc.common.Shortcut;
import org.springframework.cloud.gateway.server.mvc.filter.SimpleFilterSupplier;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.servlet.function.HandlerFilterFunction;
import org.springframework.web.servlet.function.ServerRequest;
import org.springframework.web.servlet.function.ServerResponse;

/**
 * Gateway'in kendi rota filtreleri (ADR-0077). Rotalar {@code application.yaml}'da kalır, filtre adıyla eklenir:
 *
 * <pre>{@code
 * filters:
 *   - RateLimit=api                  # reservation.rate-limit.policies.api
 *   - CircuitBreaker=booking-service # servisin devresi
 * }</pre>
 *
 * <p>Spring Cloud Gateway (WebMVC) filtreleri statik metotlardan bulur ({@link FilterSupplier} bean'i); metot açılışta,
 * rota kurulurken çağrılır. {@link Shortcut}: kısa yazımın ({@code RateLimit=api}) değeri metodun parametresine gider.
 * Bean'ler istek sırasında uygulamanın bağlamından alınır, Spring Cloud Gateway'in kendi filtreleri gibi
 * ({@link MvcUtils#getApplicationContext}).
 *
 * <p>Sıra: listede önce yazılan filtre dışta. İstek sınırı devre kesiciden önce: sınırı aşan istek servisin devresine
 * sayılmaz.
 */
public final class GatewayFilterFunctions {

    private GatewayFilterFunctions() {}

    /**
     * Çağıran başına istek sınırı ({@link RateLimiter}): sınır dolunca 429 {@code PLT-BUS-0006}, {@code Retry-After}
     * pencerenin bitişine kalan süre. Sayaç okunamazsa istek geçer.
     *
     * @param policy sınırın adı ({@code reservation.rate-limit.policies.<ad>})
     */
    @Shortcut
    public static HandlerFilterFunction<ServerResponse, ServerResponse> rateLimit(String policy) {
        return (request, next) -> {
            RateLimiter limiter = MvcUtils.getApplicationContext(request).getBean(RateLimiter.class);
            if (limiter.acquire(policy, caller(request)) instanceof RateLimitDecision.Limited limited) {
                throw BusinessException.tooManyRequests(PlatformErrorCodes.TOO_MANY_REQUESTS, limited.retryAfter());
            }
            return next.handle(request);
        };
    }

    /**
     * Servisin devre kesicisi ({@link ProxyCircuitBreakers}): devre açıkken 503 {@code PLT-API-0004} ve
     * {@code Retry-After}.
     *
     * @param service servisin adı; devrenin, logun ve metriğin {@code service}'i
     */
    @Shortcut
    public static HandlerFilterFunction<ServerResponse, ServerResponse> circuitBreaker(String service) {
        return (request, next) -> MvcUtils.getApplicationContext(request)
                .getBean(ProxyCircuitBreakers.class)
                .handle(service, request, next);
    }

    /**
     * Sınırın anahtarındaki çağıran: token'ın {@code sub}'ı (kullanıcı ya da servis hesabı), yoksa {@code azp}'si
     * (istemci), token yoksa istemcinin adresi. Adres tek başına yetmez: Envoy'un servisi {@code externalTrafficPolicy:
     * Cluster} ile açılır, istemcinin adresi düğümde kaybolur (SNAT); bütün anonim istekler aynı adresten görünebilir.
     */
    static String caller(ServerRequest request) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof Jwt jwt) {
            String subject = jwt.getSubject();
            if (subject != null) {
                return "user:" + subject;
            }
            String party = jwt.getClaimAsString("azp");
            if (party != null) {
                return "client:" + party;
            }
        }
        return "ip:" + request.servletRequest().getRemoteAddr();
    }

    /** Spring Cloud Gateway'in filtre arayıcısı bu sınıfın statik metotlarını rota filtresi olarak tanır. */
    public static final class FilterSupplier extends SimpleFilterSupplier {

        public FilterSupplier() {
            super(GatewayFilterFunctions.class);
        }
    }
}
