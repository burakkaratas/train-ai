package com.reservation.platform.error.web;

import com.reservation.platform.error.ApiCallException;
import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.ReservationException;
import com.reservation.platform.error.SystemException;
import com.reservation.platform.error.ValidationException;
import com.reservation.platform.logging.ReservationRequestAttributes;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolation;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.MessageSourceResolvable;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.validation.Errors;
import org.springframework.validation.FieldError;
import org.springframework.validation.ObjectError;
import org.springframework.validation.method.ParameterErrors;
import org.springframework.validation.method.ParameterValidationResult;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.accept.InvalidApiVersionException;
import org.springframework.web.accept.MissingApiVersionException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.servlet.LocaleResolver;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * Controller'a ulaşan her hatanın tek çıkışı (ADR-0016). Servislerde {@code @ExceptionHandler} yazılmaz.
 *
 * <ul>
 *   <li><b>Bizim exception'larımız</b> ({@link ReservationException}): HTTP durumu tipten ve {@link BusinessException}'da
 *       sebepten gelir ({@link #statusOf}).
 *   <li><b>Spring MVC'nin hataları</b> (okunamayan gövde, Bean Validation, yanlış sürüm, olmayan adres):
 *       {@link ResponseEntityExceptionHandler} durumu belirler; biz kodu ve mesajı ekleriz.
 *   <li><b>Spring Security'nin hataları</b> handler'dan geçip güvenlik zincirine döner: {@code WWW-Authenticate}
 *       başlığını orada {@code BearerToken...} sınıfları yazar ({@link ProblemAuthenticationEntryPoint}).
 *   <li><b>Beklenmeyen her şey</b>: 500, genel bir mesaj ve traceId. Ayrıntı yalnızca loga gider.
 * </ul>
 *
 * <p>Tek handler (ADR-0053): dış kütüphanelerin hataları burada tanınmaz, çıktıkları yerde açık tipe çevrilir.
 * Servis istemcisinin hataları {@code TranslatingExchangeAdapter}'da, gateway'in proxy'sininkiler gateway'de,
 * veritabanının eşzamanlılık hataları transaction sınırında ({@code ConcurrencyTranslation}). Buraya çevrilmemiş bir
 * Spring tipi düşerse 500 olur: o bir çeviri eksiğidir.
 *
 * <p>Dil (ADR-0017): her yanıt {@link LocaleResolver}'ın seçtiği dilde yazılır ve {@code Content-Language} başlığını
 * taşır. Loglar çevrilmez: log satırı kod ve İngilizce açıklamadır, kullanıcının dilinden bağımsızdır.
 *
 * <p>Log kuralı: istemcinin hatası (4xx) DEBUG, sistemin hatası (5xx) stack trace ile ERROR. 4xx'i ERROR loglamak,
 * kötü niyetli bir istemcinin log dosyasını doldurmasına izin verir.
 */
@RestControllerAdvice
public class ReservationExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger LOG = LoggerFactory.getLogger(ReservationExceptionHandler.class);

    /**
     * Log satırındaki hata kodu alanı; yanıttaki ProblemDetail alanıyla aynı ad (ADR-0018). ECS'nin {@code error.code}
     * alanı kullanılamaz: Spring Boot'un ECS biçimleyicisi stack trace'i {@code error} nesnesine yazar, aynı adı ikinci
     * kez yazmaya kalkınca satırı hiç yazmaz.
     */
    static final String ERROR_CODE = "errorCode";

    private final ProblemFactory problems;
    private final LocaleResolver locales;

    public ReservationExceptionHandler(ProblemFactory problems, LocaleResolver locales) {
        this.problems = problems;
        this.locales = locales;
    }

    /** Tip → HTTP durumu. {@code sealed} sayesinde {@code default} yok: yeni tip eklenirse burası derlenmez. */
    static HttpStatus statusOf(ReservationException ex) {
        return switch (ex) {
            case ValidationException _ -> HttpStatus.BAD_REQUEST;
            case BusinessException business ->
                switch (business.reason()) {
                    case RULE_VIOLATION -> HttpStatus.UNPROCESSABLE_CONTENT;
                    case NOT_FOUND -> HttpStatus.NOT_FOUND;
                    case ACCESS_DENIED -> HttpStatus.FORBIDDEN;
                    case CONFLICT -> HttpStatus.CONFLICT;
                    case PRECONDITION_FAILED -> HttpStatus.PRECONDITION_FAILED;
                    case TOO_MANY_REQUESTS -> HttpStatus.TOO_MANY_REQUESTS;
                };
            case ApiCallException api -> api.isUnavailable() ? HttpStatus.SERVICE_UNAVAILABLE : HttpStatus.BAD_GATEWAY;
            case SystemException _ -> HttpStatus.INTERNAL_SERVER_ERROR;
        };
    }

    @ExceptionHandler(ReservationException.class)
    ResponseEntity<ProblemDetail> handleReservation(ReservationException ex, HttpServletRequest request) {
        HttpStatus status = statusOf(ex);
        logByStatus(ex, status, ex.code());
        request.setAttribute(ReservationRequestAttributes.ERROR_CODE, ex.code());
        ResponseEntity<ProblemDetail> response = respond(status, ex.code(), ex.args(), request);
        Duration retryAfter = ex.retryAfter();
        if (retryAfter != null) {
            // Geçici hata (açık devre ADR-0069, dolan istek sınırı ADR-0077): istemci bu kadar beklesin (RFC 9110
            // 10.2.3,
            // tam saniye, yukarı yuvarlanır: erken gelen istek yine reddedilir).
            return ResponseEntity.status(status)
                    .headers(response.getHeaders())
                    .header(HttpHeaders.RETRY_AFTER, String.valueOf(retryAfterSeconds(retryAfter)))
                    .body(response.getBody());
        }
        return response;
    }

    /** {@code Retry-After} saniyesi: en az 1, kesirli saniye yukarı yuvarlanır. */
    static long retryAfterSeconds(Duration retryAfter) {
        long seconds = retryAfter.toSeconds();
        return Math.max(1, retryAfter.toNanosPart() > 0 ? seconds + 1 : seconds);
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

    @ExceptionHandler(Exception.class)
    ResponseEntity<ProblemDetail> handleUnexpected(Exception ex, HttpServletRequest request) {
        logByStatus(ex, HttpStatus.INTERNAL_SERVER_ERROR, PlatformErrorCodes.UNEXPECTED);
        request.setAttribute(ReservationRequestAttributes.ERROR_CODE, PlatformErrorCodes.UNEXPECTED);
        return respond(HttpStatus.INTERNAL_SERVER_ERROR, PlatformErrorCodes.UNEXPECTED, List.of(), request);
    }

    /**
     * Spring MVC'nin kendi hataları. Durumu ve başlıkları (ör. 405'te {@code Allow}) Spring belirler; gövdeyi biz
     * yazarız. Spring'in İngilizce {@code detail} metni ("Invalid UUID string: xyz") kullanıcıya gitmez.
     */
    @Override
    protected @Nullable ResponseEntity<Object> handleExceptionInternal(
            Exception ex, @Nullable Object body, HttpHeaders headers, HttpStatusCode statusCode, WebRequest request) {
        Locale locale = localeOf(request);
        List<@Nullable Object> args = ex instanceof HttpRequestMethodNotSupportedException unsupported
                ? List.of(unsupported.getMethod())
                : List.of();
        String code = codeOf(ex, statusCode);
        ProblemDetail problem = problems.create(statusCode, code, args, locale);
        List<FieldProblem> errors = fieldProblems(ex, locale);
        if (!errors.isEmpty()) {
            problem.setProperty(ProblemFactory.ERRORS, errors);
        }
        logByStatus(ex, statusCode, code);
        request.setAttribute(ReservationRequestAttributes.ERROR_CODE, code, RequestAttributes.SCOPE_REQUEST);
        // Spring'in verdiği başlıklar salt okunur olabilir (ör. 405'in Allow'u): kopyalanır.
        HttpHeaders withLanguage = new HttpHeaders();
        withLanguage.putAll(headers);
        withLanguage.setContentLanguage(locale);
        return super.handleExceptionInternal(ex, problem, withLanguage, statusCode, request);
    }

    private ResponseEntity<ProblemDetail> respond(
            HttpStatusCode status, String code, List<@Nullable Object> args, HttpServletRequest request) {
        Locale locale = locales.resolveLocale(request);
        return ResponseEntity.status(status)
                .header(HttpHeaders.CONTENT_LANGUAGE, locale.toLanguageTag())
                .body(problems.create(status, code, args, locale));
    }

    private Locale localeOf(WebRequest request) {
        HttpServletRequest servlet = request instanceof NativeWebRequest nativeRequest
                ? nativeRequest.getNativeRequest(HttpServletRequest.class)
                : null;
        // Servlet uygulamasında hep vardır. Yoksa DispatcherServlet'in aynı çözücüyle doldurduğu değer.
        return servlet == null ? LocaleContextHolder.getLocale() : locales.resolveLocale(servlet);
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

    /**
     * Alan başına hata: {@code {"field":"capacity","code":"PLT-VAL-0110","message":"..."}}. Kod ve mesaj kısıttan,
     * katalogdan ve isteğin dilinden gelir ({@link ConstraintCode}); Hibernate Validator'ın kendi metni kullanılmaz.
     */
    private List<FieldProblem> fieldProblems(Exception ex, Locale locale) {
        List<FieldProblem> found = new ArrayList<>();
        if (ex instanceof MethodArgumentNotValidException invalid) {
            addAll(found, invalid.getBindingResult(), locale);
        } else if (ex instanceof HandlerMethodValidationException invalid) {
            for (ParameterValidationResult result : invalid.getParameterValidationResults()) {
                if (result instanceof ParameterErrors errors) {
                    addAll(found, errors, locale);
                } else {
                    String parameter =
                            String.valueOf(result.getMethodParameter().getParameterName());
                    for (MessageSourceResolvable error : result.getResolvableErrors()) {
                        found.add(fieldProblem(parameter, violationOf(result, error), locale));
                    }
                }
            }
        }
        return found;
    }

    private void addAll(List<FieldProblem> found, Errors result, Locale locale) {
        for (FieldError error : result.getFieldErrors()) {
            found.add(fieldProblem(error.getField(), violationOf(error), locale));
        }
        for (ObjectError error : result.getGlobalErrors()) {
            found.add(fieldProblem(error.getObjectName(), violationOf(error), locale));
        }
    }

    private FieldProblem fieldProblem(String field, @Nullable ConstraintViolation<?> violation, Locale locale) {
        // Kısıt ihlali değilse (ör. tip dönüşümü hatası) genel "değer geçersiz" kodu.
        ConstraintCode.Resolved resolved = violation == null
                ? new ConstraintCode.Resolved(ConstraintCode.INVALID.code(), List.of())
                : ConstraintCode.resolve(violation);
        return new FieldProblem(field, resolved.code(), problems.message(resolved.code(), resolved.args(), locale));
    }

    private static @Nullable ConstraintViolation<?> violationOf(ObjectError error) {
        return error.contains(ConstraintViolation.class) ? error.unwrap(ConstraintViolation.class) : null;
    }

    private static @Nullable ConstraintViolation<?> violationOf(
            ParameterValidationResult result, MessageSourceResolvable error) {
        try {
            return result.unwrap(error, ConstraintViolation.class);
        } catch (IllegalArgumentException notAViolation) {
            return null;
        }
    }

    /**
     * Yanıttaki kod log satırında ayrı bir alan olarak durur ({@value #ERROR_CODE}, ADR-0018): log aracında
     * {@code errorCode:"INV-BUS-0002"} ile aranır, mesaj metni ayrıştırılmaz. Mesaj İngilizcedir ve çevrilmez.
     */
    private static void logByStatus(Exception ex, HttpStatusCode status, String code) {
        if (status.is5xxServerError()) {
            LOG.atError()
                    .addKeyValue(ERROR_CODE, code)
                    .setCause(ex)
                    .log("Request failed with status {}", status.value());
        } else {
            // Beklenen 4xx DEBUG (ADR-0060): istemcinin hatası ERROR değildir. Mesaj sabit; exception'ın metni
            // error.message'ta, ayrıca yazılmaz.
            LOG.atDebug()
                    .addKeyValue(ERROR_CODE, code)
                    .setCause(ex)
                    .log("Request rejected with status {}", status.value());
        }
    }

    /**
     * {@code errors} listesinin bir elemanı. Public: Jackson erişebilsin.
     *
     * @param field JSON'daki alan ya da parametre adı; çevrilmez
     * @param code kısıtın hata kodu; istemci bunu karşılaştırır, çevrilmez
     * @param message isteğin dilinde mesaj
     */
    public record FieldProblem(String field, String code, String message) {}
}
