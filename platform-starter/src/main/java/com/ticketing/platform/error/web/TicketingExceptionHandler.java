package com.ticketing.platform.error.web;

import com.ticketing.platform.error.ApiCallException;
import com.ticketing.platform.error.BusinessException;
import com.ticketing.platform.error.PlatformErrorCodes;
import com.ticketing.platform.error.SystemException;
import com.ticketing.platform.error.TicketingException;
import com.ticketing.platform.error.ValidationException;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.MessageSourceResolvable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.validation.Errors;
import org.springframework.validation.FieldError;
import org.springframework.validation.method.ParameterErrors;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.accept.InvalidApiVersionException;
import org.springframework.web.accept.MissingApiVersionException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * Controller'a ulaşan her hatanın tek çıkışı (ADR-0016). Servislerde {@code @ExceptionHandler} yazılmaz.
 *
 * <ul>
 *   <li><b>Bizim exception'larımız</b> ({@link TicketingException}): HTTP durumu tipten ve {@link BusinessException}'da
 *       sebepten gelir ({@link #statusOf}).
 *   <li><b>Spring MVC'nin hataları</b> (okunamayan gövde, Bean Validation, yanlış sürüm, olmayan adres):
 *       {@link ResponseEntityExceptionHandler} durumu belirler; biz kodu ve mesajı ekleriz.
 *   <li><b>Spring Security'nin hataları</b> handler'dan geçip güvenlik zincirine döner: {@code WWW-Authenticate}
 *       başlığını orada {@code BearerToken...} sınıfları yazar ({@link ProblemAuthenticationEntryPoint}).
 *   <li><b>Beklenmeyen her şey</b>: 500, genel bir mesaj ve traceId. Ayrıntı yalnızca loga gider.
 * </ul>
 *
 * <p>Log kuralı: istemcinin hatası (4xx) DEBUG, sistemin hatası (5xx) stack trace ile ERROR. 4xx'i ERROR loglamak,
 * kötü niyetli bir istemcinin log dosyasını doldurmasına izin verir.
 */
@RestControllerAdvice
public class TicketingExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger LOG = LoggerFactory.getLogger(TicketingExceptionHandler.class);

    private final ProblemFactory problems;

    public TicketingExceptionHandler(ProblemFactory problems) {
        this.problems = problems;
    }

    /** Tip → HTTP durumu. {@code sealed} sayesinde {@code default} yok: yeni tip eklenirse burası derlenmez. */
    static HttpStatus statusOf(TicketingException ex) {
        return switch (ex) {
            case ValidationException _ -> HttpStatus.BAD_REQUEST;
            case BusinessException business ->
                switch (business.reason()) {
                    case RULE_VIOLATION -> HttpStatus.UNPROCESSABLE_CONTENT;
                    case NOT_FOUND -> HttpStatus.NOT_FOUND;
                    case ACCESS_DENIED -> HttpStatus.FORBIDDEN;
                    case CONFLICT -> HttpStatus.CONFLICT;
                };
            case ApiCallException _ -> HttpStatus.BAD_GATEWAY;
            case SystemException _ -> HttpStatus.INTERNAL_SERVER_ERROR;
        };
    }

    @ExceptionHandler(TicketingException.class)
    ResponseEntity<ProblemDetail> handleTicketing(TicketingException ex) {
        HttpStatus status = statusOf(ex);
        logByStatus(ex, status);
        return ResponseEntity.status(status).body(problems.create(status, ex.code(), ex.args()));
    }

    /**
     * {@code @PreAuthorize} reddi controller çağrısında oluşur ve önce buraya gelir. Aynı exception'ı yeniden atınca
     * Spring onu loglamadan güvenlik zincirine bırakır; 403 yanıtını ve {@code WWW-Authenticate} başlığını orası yazar.
     * Bu metot olmasaydı aşağıdaki {@code Exception} handler'ı onu yakalar ve 403, 500'e dönüşürdü.
     */
    @ExceptionHandler({AccessDeniedException.class, AuthenticationException.class})
    void leaveToSecurityChain(RuntimeException ex) {
        throw ex;
    }

    /** Bağımlı servise bağlanılamadı (gateway'den servise ya da servisten servise HTTP çağrısı). */
    @ExceptionHandler(ResourceAccessException.class)
    ResponseEntity<ProblemDetail> handleUnreachable(ResourceAccessException ex) {
        LOG.error("Downstream call failed", ex);
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
                .body(problems.create(HttpStatus.BAD_GATEWAY, PlatformErrorCodes.DOWNSTREAM_UNREACHABLE, List.of()));
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ProblemDetail> handleUnexpected(Exception ex) {
        LOG.error("Unexpected error", ex);
        return ResponseEntity.internalServerError()
                .body(problems.create(HttpStatus.INTERNAL_SERVER_ERROR, PlatformErrorCodes.UNEXPECTED, List.of()));
    }

    /**
     * Spring MVC'nin kendi hataları. Durumu ve başlıkları (ör. 405'te {@code Allow}) Spring belirler; gövdeyi biz
     * yazarız. Spring'in İngilizce {@code detail} metni ("Invalid UUID string: xyz") kullanıcıya gitmez.
     */
    @Override
    protected @Nullable ResponseEntity<Object> handleExceptionInternal(
            Exception ex, @Nullable Object body, HttpHeaders headers, HttpStatusCode statusCode, WebRequest request) {
        List<@Nullable Object> args = ex instanceof HttpRequestMethodNotSupportedException unsupported
                ? List.of(unsupported.getMethod())
                : List.of();
        ProblemDetail problem = problems.create(statusCode, codeOf(ex, statusCode), args);
        List<FieldProblem> errors = fieldProblems(ex);
        if (!errors.isEmpty()) {
            problem.setProperty(ProblemFactory.ERRORS, errors);
        }
        logByStatus(ex, statusCode);
        return super.handleExceptionInternal(ex, problem, headers, statusCode, request);
    }

    private static String codeOf(Exception ex, HttpStatusCode status) {
        return switch (ex) {
            case MethodArgumentNotValidException _, HandlerMethodValidationException _ ->
                PlatformErrorCodes.FIELDS_INVALID;
            case InvalidApiVersionException _ -> PlatformErrorCodes.API_VERSION_UNSUPPORTED;
            case MissingApiVersionException _ -> PlatformErrorCodes.API_VERSION_MISSING;
            case NoResourceFoundException _, NoHandlerFoundException _ -> PlatformErrorCodes.PATH_NOT_FOUND;
            case HttpRequestMethodNotSupportedException _ -> PlatformErrorCodes.METHOD_NOT_ALLOWED;
            case HttpMediaTypeNotSupportedException _, HttpMediaTypeNotAcceptableException _ ->
                PlatformErrorCodes.MEDIA_TYPE_UNSUPPORTED;
            default ->
                status.is4xxClientError() ? PlatformErrorCodes.REQUEST_UNREADABLE : PlatformErrorCodes.UNEXPECTED;
        };
    }

    /** Alan başına hata: {@code {"field":"capacity","message":"..."}}. Mesajın dili step-01.18'de katalogdan gelecek. */
    private static List<FieldProblem> fieldProblems(Exception ex) {
        List<FieldProblem> problems = new ArrayList<>();
        if (ex instanceof MethodArgumentNotValidException invalid) {
            addAll(problems, invalid.getBindingResult());
        } else if (ex instanceof HandlerMethodValidationException invalid) {
            for (var result : invalid.getParameterValidationResults()) {
                if (result instanceof ParameterErrors errors) {
                    addAll(problems, errors);
                } else {
                    String parameter =
                            String.valueOf(result.getMethodParameter().getParameterName());
                    result.getResolvableErrors()
                            .forEach(error -> problems.add(new FieldProblem(parameter, messageOf(error))));
                }
            }
        }
        return problems;
    }

    private static void addAll(List<FieldProblem> problems, Errors result) {
        for (FieldError error : result.getFieldErrors()) {
            problems.add(new FieldProblem(error.getField(), messageOf(error)));
        }
        result.getGlobalErrors()
                .forEach(error -> problems.add(new FieldProblem(error.getObjectName(), messageOf(error))));
    }

    private static String messageOf(MessageSourceResolvable error) {
        return String.valueOf(error.getDefaultMessage());
    }

    private static void logByStatus(Exception ex, HttpStatusCode status) {
        if (status.is5xxServerError()) {
            LOG.error("Request failed: {}", ex.getMessage(), ex);
        } else {
            LOG.debug("Request rejected: {}", ex.getMessage());
        }
    }

    /** {@code errors} listesinin bir elemanı. Public: Jackson erişebilsin. */
    public record FieldProblem(String field, String message) {}
}
