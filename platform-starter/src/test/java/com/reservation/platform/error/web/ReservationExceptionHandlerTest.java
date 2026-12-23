package com.reservation.platform.error.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.reservation.platform.error.ApiCallException;
import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.catalog.ClasspathErrorCatalog;
import com.reservation.platform.error.web.ReservationExceptionHandler.FieldProblem;
import com.reservation.platform.i18n.I18nProperties;
import com.reservation.platform.i18n.ReservationLocaleResolver;
import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;
import jakarta.validation.constraints.NotBlank;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.lang.reflect.Method;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.context.support.DefaultMessageSourceResolvable;
import org.springframework.core.DefaultParameterNameDiscoverer;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.validation.DirectFieldBindingResult;
import org.springframework.validation.FieldError;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;
import org.springframework.validation.method.MethodValidationResult;
import org.springframework.validation.method.ParameterErrors;
import org.springframework.validation.method.ParameterValidationResult;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.accept.InvalidApiVersionException;
import org.springframework.web.accept.MissingApiVersionException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.context.request.async.AsyncRequestTimeoutException;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * Spring MVC'nin hataları (ADR-0016, ADR-0017): durumu Spring belirler, kodu ve isteğin dilindeki mesajı handler
 * yazar. HTTP olmadan, handler'ın kendisiyle; uygulama içinde uçtan uca davranış {@code ProblemDetailIT}'te.
 */
class ReservationExceptionHandlerTest {

    private static final LocalValidatorFactoryBean VALIDATOR = validator();

    private final ReservationExceptionHandler handler = new ReservationExceptionHandler(
            new ProblemFactory(
                    new ClasspathErrorCatalog(I18nProperties.defaults().defaultLocale())),
            new ReservationLocaleResolver(I18nProperties.defaults()));

    @AfterEach
    void forgetTheLocale() {
        LocaleContextHolder.resetLocaleContext();
    }

    static Stream<Arguments> springErrors() {
        return Stream.of(
                Arguments.of(new InvalidApiVersionException("9"), 400, PlatformErrorCodes.API_VERSION_UNSUPPORTED),
                Arguments.of(new MissingApiVersionException(), 400, PlatformErrorCodes.API_VERSION_MISSING),
                Arguments.of(
                        new NoHandlerFoundException("GET", "/nowhere", new HttpHeaders()),
                        404,
                        PlatformErrorCodes.PATH_NOT_FOUND),
                Arguments.of(
                        new NoResourceFoundException(HttpMethod.GET, "/nowhere", "nowhere"),
                        404,
                        PlatformErrorCodes.PATH_NOT_FOUND),
                Arguments.of(
                        new HttpMediaTypeNotSupportedException(
                                MediaType.TEXT_PLAIN, List.of(MediaType.APPLICATION_JSON)),
                        415,
                        PlatformErrorCodes.MEDIA_TYPE_UNSUPPORTED),
                Arguments.of(
                        new HttpMediaTypeNotAcceptableException(List.of(MediaType.APPLICATION_JSON)),
                        406,
                        PlatformErrorCodes.MEDIA_TYPE_UNSUPPORTED),
                // Tanınmayan bir istemci hatası: genel "istek okunamadı".
                Arguments.of(
                        new MissingServletRequestParameterException("page", "int"),
                        400,
                        PlatformErrorCodes.REQUEST_UNREADABLE),
                // Tanınmayan bir sunucu hatası: genel 5xx kodu, Spring'in durumu (503) korunur.
                Arguments.of(new AsyncRequestTimeoutException(), 503, PlatformErrorCodes.UNEXPECTED));
    }

    @ParameterizedTest(name = "{0} -> {1} {2}")
    @MethodSource("springErrors")
    void springsStatusWithOurCodeInTheRequestLanguage(Exception error, int status, String code) throws Exception {
        ResponseEntity<Object> response = handle(error, english());

        assertThat(response.getStatusCode().value()).isEqualTo(status);
        assertThat(response.getHeaders().getContentLanguage()).isEqualTo(Locale.ENGLISH);
        ProblemDetail problem = problem(response);
        assertThat(problem.getProperties()).containsEntry(ProblemFactory.ERROR_CODE, code);
        assertThat(problem.getDetail()).isNotBlank().doesNotContain("nowhere");
        assertThat(problem.getProperties()).doesNotContainKey(ProblemFactory.ERRORS);
    }

    /** Servlet dışı bir istekte dil, DispatcherServlet'in aynı çözücüyle doldurduğu {@link LocaleContextHolder}'dan. */
    @Test
    void withoutAServletRequestTheLanguageComesFromTheContext() throws Exception {
        LocaleContextHolder.setLocale(Locale.ENGLISH);

        ResponseEntity<Object> response =
                handle(new MissingServletRequestParameterException("page", "int"), mock(WebRequest.class));

        assertThat(response.getHeaders().getContentLanguage()).isEqualTo(Locale.ENGLISH);
        assertThat(problem(response).getDetail())
                .isEqualTo("The request could not be read. Check the format of the body and the parameters.");
    }

    /**
     * Kısıt ihlali olmayan alan hatası (tip dönüşümü) genel "değer geçersiz" kodunu alır; sınıf düzeyindeki kısıtın
     * hatası nesnenin adıyla listelenir.
     */
    @Test
    void aTypeMismatchAndAClassLevelConstraintAreListed() throws Exception {
        Period period = new Period(5, 1);
        DirectFieldBindingResult result = new DirectFieldBindingResult(period, "period");
        VALIDATOR.validate(period, result);
        result.addError(new FieldError(
                "period", "from", "beş", true, new String[] {"typeMismatch"}, null, "Failed to convert"));
        MethodArgumentNotValidException invalid =
                new MethodArgumentNotValidException(new MethodParameter(method("create"), 0), result);

        ResponseEntity<Object> response = handle(invalid, english());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(problem(response).getProperties()).containsEntry(ProblemFactory.ERROR_CODE, "PLT-VAL-0001");
        assertThat(errors(response))
                .containsExactly(
                        new FieldProblem("from", "PLT-VAL-0100", "The value is invalid."),
                        new FieldProblem("period", "PLT-VAL-0100", "The value is invalid."));
    }

    /**
     * Metot doğrulaması: liste elemanının alan hataları ({@link ParameterErrors}) ve kısıt ihlali olmayan bir parametre
     * hatası (ör. Spring {@code Validator}'ının eklediği) da listelenir.
     */
    @Test
    void methodValidationListsElementFieldsAndPlainParameterErrors() throws Exception {
        Method items = method("items");
        MethodParameter list = new MethodParameter(items, 0);
        MethodParameter page = new MethodParameter(items, 1);
        page.initParameterNameDiscovery(new DefaultParameterNameDiscoverer());
        Item blank = new Item(" ");
        DirectFieldBindingResult element = new DirectFieldBindingResult(blank, "item");
        VALIDATOR.validate(blank, element);
        ParameterValidationResult notAViolation = new ParameterValidationResult(
                page, 0, List.of(new DefaultMessageSourceResolvable("custom")), null, null, null, (error, type) -> {
                    throw new IllegalArgumentException("not a ConstraintViolation");
                });
        HandlerMethodValidationException invalid = new HandlerMethodValidationException(MethodValidationResult.create(
                new Controller(),
                items,
                List.of(new ParameterErrors(list, List.of(blank), element, List.of(blank), 0, null), notAViolation)));

        ResponseEntity<Object> response = handle(invalid, english());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(errors(response))
                .containsExactly(
                        new FieldProblem("name", "PLT-VAL-0103", "Must not be blank."),
                        new FieldProblem("page", "PLT-VAL-0100", "The value is invalid."));
    }

    private ResponseEntity<Object> handle(Exception error, WebRequest request) throws Exception {
        return Objects.requireNonNull(handler.handleException(error, request));
    }

    private static ServletWebRequest english() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(HttpHeaders.ACCEPT_LANGUAGE, "en");
        return new ServletWebRequest(request);
    }

    private static ProblemDetail problem(ResponseEntity<Object> response) {
        assertThat(response.getBody()).isInstanceOf(ProblemDetail.class);
        return (ProblemDetail) Objects.requireNonNull(response.getBody());
    }

    private static List<Object> errors(ResponseEntity<Object> response) {
        Object errors =
                Objects.requireNonNull(problem(response).getProperties()).get(ProblemFactory.ERRORS);
        assertThat(errors).isInstanceOf(List.class);
        return List.copyOf((List<?>) Objects.requireNonNull(errors));
    }

    private static Method method(String name) {
        return Stream.of(Controller.class.getDeclaredMethods())
                .filter(method -> method.getName().equals(name))
                .findFirst()
                .orElseThrow();
    }

    private static LocalValidatorFactoryBean validator() {
        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        return validator;
    }

    /** Hataların geldiği controller metotları; çağrılmazlar, yalnızca parametreleri kullanılır. */
    static final class Controller {

        String create(Period period) {
            return period.toString();
        }

        String items(List<Item> items, int page) {
            return items.toString() + page;
        }
    }

    /** Devre açık (ADR-0069): 503, {@code Retry-After} saniye cinsinden, kod {@code PLT-API-0004}; öbür API hataları 502 kalır. */
    @Test
    void anUnavailableDownstreamIs503WithRetryAfter() {
        ApiCallException open =
                new ApiCallException(PlatformErrorCodes.DOWNSTREAM_UNAVAILABLE, null, Duration.ofSeconds(10));

        ResponseEntity<ProblemDetail> response = handler.handleReservation(open, new MockHttpServletRequest());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(response.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("10");
        assertThat(Objects.requireNonNull(response.getBody()).getProperties())
                .containsEntry(ReservationExceptionHandler.ERROR_CODE, PlatformErrorCodes.DOWNSTREAM_UNAVAILABLE);
        assertThat(ReservationExceptionHandler.statusOf(
                        new ApiCallException(PlatformErrorCodes.DOWNSTREAM_UNREACHABLE, (Throwable) null)))
                .isEqualTo(HttpStatus.BAD_GATEWAY);
    }

    /** İstek sınırı (ADR-0077): 429 ve {@code Retry-After}; geçici olmayan iş hatası başlık taşımaz. */
    @Test
    void aFullRateLimitIs429WithRetryAfter() {
        BusinessException limited =
                BusinessException.tooManyRequests(PlatformErrorCodes.TOO_MANY_REQUESTS, Duration.ofSeconds(30));

        ResponseEntity<ProblemDetail> response = handler.handleReservation(limited, new MockHttpServletRequest());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(response.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("30");
        assertThat(limited.reason()).isEqualTo(BusinessException.Reason.TOO_MANY_REQUESTS);
        assertThat(handler.handleReservation(
                                new BusinessException(
                                        BusinessException.Reason.CONFLICT, PlatformErrorCodes.CONCURRENT_MODIFICATION),
                                new MockHttpServletRequest())
                        .getHeaders()
                        .containsHeader(HttpHeaders.RETRY_AFTER))
                .isFalse();
    }

    /** {@code Retry-After} tam saniye: kesir yukarı yuvarlanır, en az 1 (erken gelen istek yine reddedilirdi). */
    @Test
    void retryAfterIsRoundedUpToWholeSeconds() {
        assertThat(ReservationExceptionHandler.retryAfterSeconds(Duration.ofMillis(4_200)))
                .isEqualTo(5);
        assertThat(ReservationExceptionHandler.retryAfterSeconds(Duration.ofSeconds(10)))
                .isEqualTo(10);
        assertThat(ReservationExceptionHandler.retryAfterSeconds(Duration.ofMillis(1)))
                .isEqualTo(1);
        assertThat(ReservationExceptionHandler.retryAfterSeconds(Duration.ZERO)).isEqualTo(1);
        assertThat(ReservationExceptionHandler.retryAfterSeconds(Duration.ofMillis(10_001)))
                .isEqualTo(11);
    }

    /** Sınıf düzeyinde kısıtı olan istek: başlangıç bitişten sonra olamaz. */
    @Ordered
    record Period(int from, int to) {}

    /** Alan kısıtı olan liste elemanı. */
    record Item(@NotBlank String name) {}

    @Target(ElementType.TYPE)
    @Retention(RetentionPolicy.RUNTIME)
    @Constraint(validatedBy = OrderedValidator.class)
    @interface Ordered {
        String message() default "from must not be after to";

        Class<?>[] groups() default {};

        Class<? extends Payload>[] payload() default {};
    }

    /** {@link Ordered} kısıtının denetimi. Hibernate Validator yansımayla açar: public. */
    public static final class OrderedValidator implements ConstraintValidator<Ordered, Period> {

        @Override
        public boolean isValid(Period period, ConstraintValidatorContext context) {
            return period.from() <= period.to();
        }
    }
}
