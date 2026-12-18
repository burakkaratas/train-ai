package com.reservation.platform.security;

import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.SystemException;
import org.jspecify.annotations.Nullable;
import org.springframework.core.MethodParameter;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

/**
 * Controller metodundaki {@link AuthenticatedUser} ve {@link AuthenticatedService} parametrelerini doğrulanmış
 * token'dan doldurur.
 */
final class AuthenticatedUserArgumentResolver implements HandlerMethodArgumentResolver {

    @Override
    public boolean supportsParameter(MethodParameter parameter) {
        Class<?> type = parameter.getParameterType();
        return AuthenticatedUser.class.equals(type) || AuthenticatedService.class.equals(type);
    }

    @Override
    public Object resolveArgument(
            MethodParameter parameter,
            @Nullable ModelAndViewContainer mavContainer,
            NativeWebRequest webRequest,
            @Nullable WebDataBinderFactory binderFactory) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof Jwt jwt)) {
            // Güvenlik zinciri token'sız isteği buraya hiç getirmez; gelirse bir yapılandırma hatasıdır.
            throw new SystemException(
                    PlatformErrorCodes.IDENTITY_UNREADABLE,
                    null,
                    "no authenticated JWT for " + parameter.getExecutable());
        }
        return AuthenticatedService.class.equals(parameter.getParameterType())
                ? AuthenticatedService.from(jwt)
                : AuthenticatedUser.from(jwt);
    }
}
