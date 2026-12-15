package com.ticketing.platform.error.web;

import com.ticketing.platform.error.PlatformErrorCodes;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.server.resource.web.BearerTokenAuthenticationEntryPoint;
import org.springframework.security.web.AuthenticationEntryPoint;

/**
 * 401: token yok, geçersiz ya da süresi dolmuş.
 *
 * <p>Önce Spring Security'nin kendi {@link BearerTokenAuthenticationEntryPoint}'i çalışır ve RFC 6750'nin istediği
 * {@code WWW-Authenticate: Bearer error="invalid_token", ...} başlığını yazar. Biz yalnızca gövdeyi ekleriz: başlık
 * standart istemciler (OAuth kütüphaneleri) için, gövde insanlar ve {@code errorCode} okuyan istemciler için.
 */
public final class ProblemAuthenticationEntryPoint implements AuthenticationEntryPoint {

    private final AuthenticationEntryPoint bearer = new BearerTokenAuthenticationEntryPoint();
    private final ProblemFactory problems;
    private final ProblemResponseWriter writer;

    ProblemAuthenticationEntryPoint(ProblemFactory problems, ProblemResponseWriter writer) {
        this.problems = problems;
        this.writer = writer;
    }

    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response, AuthenticationException ex)
            throws IOException, ServletException {
        bearer.commence(request, response, ex);
        writer.write(
                response,
                problems.create(HttpStatus.UNAUTHORIZED, PlatformErrorCodes.AUTHENTICATION_REQUIRED, List.of()));
    }
}
