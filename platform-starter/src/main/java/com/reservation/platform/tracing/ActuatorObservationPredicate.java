package com.reservation.platform.tracing;

import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationPredicate;
import jakarta.servlet.http.HttpServletRequest;
import org.jspecify.annotations.Nullable;
import org.springframework.http.client.ClientHttpRequest;
import org.springframework.http.client.observation.ClientRequestObservationContext;
import org.springframework.http.server.observation.ServerRequestObservationContext;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * Actuator istekleri gözlenmez (ADR-0056): Kubernetes'in ve compose'un sağlık yoklamaları her birkaç saniyede bir iz
 * üretirdi. Yalnızca sunucu span'ini atmak yetmez: aynı istekte Spring Security'nin, Redis'in ve JDBC'nin (sağlık
 * denetimleri) gözlemleri de açılır, ebeveynsiz kalıp Tempo'da yarım iz olurlardı. Süzgeç bu yüzden isteğin bütün
 * ağacına uygulanır:
 *
 * <ul>
 *   <li>Sunucu gözlemi ({@code http.server.requests}) isteğin yolundan. Bu gözlem {@code RequestContextFilter}'dan önce
 *       açılır, yol gözlemin kendi bağlamındadır.
 *   <li>İsteğin içindeki öteki gözlemler (güvenlik, Redis, JDBC) iş parçacığının o anki isteğinden
 *       ({@link RequestContextHolder}).
 *   <li>İstemci gözlemi, çağrılan adres actuator ise: servisin açılışta kendi readiness ucunu çağırması (ADR-0051).
 * </ul>
 *
 * <p>Spring Boot'un {@code management.observations.enable.*} ayarı gözlemin adına bakar, yoluna değil; bu yüzden
 * platformda. Bir yoklamanın izine bakmak gerekirse: {@code reservation.tracing.actuator=true}.
 */
final class ActuatorObservationPredicate implements ObservationPredicate {

    private final String basePath;

    ActuatorObservationPredicate(String basePath) {
        this.basePath = basePath;
    }

    @Override
    public boolean test(String name, Observation.Context context) {
        return !isActuator(path(context));
    }

    private boolean isActuator(@Nullable String path) {
        return path != null && (path.equals(basePath) || path.startsWith(basePath + "/"));
    }

    private static @Nullable String path(Observation.Context context) {
        return switch (context) {
            case ServerRequestObservationContext server -> path(server.getCarrier());
            case ClientRequestObservationContext client -> path(client.getCarrier());
            default -> currentRequestPath();
        };
    }

    private static @Nullable String path(@Nullable HttpServletRequest request) {
        return request == null ? null : request.getRequestURI();
    }

    private static @Nullable String path(@Nullable ClientHttpRequest request) {
        return request == null ? null : request.getURI().getPath();
    }

    private static @Nullable String currentRequestPath() {
        return RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes
                ? attributes.getRequest().getRequestURI()
                : null;
    }
}
