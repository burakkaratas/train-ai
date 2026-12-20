package com.reservation.platform.tracing;

import io.opentelemetry.context.Context;
import io.opentelemetry.instrumentation.api.semconv.http.HttpServerRoute;
import io.opentelemetry.instrumentation.api.semconv.http.HttpServerRouteSource;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.function.RouterFunctions;

/**
 * {@code RouterFunction} ile eşleşen isteğe {@code http.route} verir.
 *
 * <p>OpenTelemetry'nin WebMVC filtresi rotayı yalnızca controller eşlemelerinden okur ({@code
 * RequestMappingInfoHandlerMapping}: {@code @RequestMapping} ve actuator); {@code RouterFunction} eşlemelerine bakmaz.
 * Spring Cloud Gateway'in rotaları RouterFunction'dır: gateway'in vekil ettiği isteğin span adı yalnızca "POST" kalıyor,
 * {@code http.server.request.duration} ölçümünde {@code http.route} yoktu ve RED panosunda gateway'in uç noktaları
 * görünmüyordu (step-06.5'in smoke testi yakaladı).
 *
 * <p>Spring'in {@code RouterFunctionMapping}'i eşleşen kalıbı isteğe {@link HandlerMapping#BEST_MATCHING_PATTERN_ATTRIBUTE}
 * olarak yazar ({@code /api/v1/bookings/**} gibi; düşük kardinalite, ADR-0062). Bu filtre istek dağıtıldıktan sonra o
 * kalıbı OpenTelemetry'nin rota kaydına geçirir: span adı ve ölçümün etiketi ondan türer. Controller eşlemelerinde bir şey
 * yapmaz, rota zaten oradadır. İzleme filtresinin içinde koşmalıdır (sıra: en son filtre).
 */
final class RouterFunctionRouteFilter extends OncePerRequestFilter {

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        try {
            chain.doFilter(request, response);
        } finally {
            if (request.getAttribute(RouterFunctions.REQUEST_ATTRIBUTE) != null
                    && request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE) instanceof String route) {
                HttpServerRoute.update(Context.current(), HttpServerRouteSource.CONTROLLER, route);
            }
        }
    }
}
