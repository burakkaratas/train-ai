package com.reservation.platform.error.web;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.constraints.AssertFalse;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Future;
import jakarta.validation.constraints.FutureOrPresent;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Negative;
import jakarta.validation.constraints.NegativeOrZero;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Null;
import jakarta.validation.constraints.Past;
import jakarta.validation.constraints.PastOrPresent;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.lang.annotation.Annotation;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import org.jspecify.annotations.Nullable;

/**
 * Bean Validation kısıtı → hata kodu (ADR-0017). Alan mesajları Hibernate Validator'ın kendi çevirilerinden değil,
 * hata kataloğundan ve isteğin dilinden gelir; tek yanıtta iki dil olmaz.
 *
 * <ul>
 *   <li><b>Varsayılan:</b> her standart kısıtın ({@code jakarta.validation.constraints}) bir platform kodu vardır
 *       ({@code @NotBlank} → {@code PLT-VAL-0103}). Servis DTO'suna bir şey yazmaz.
 *   <li><b>Servisin kendi kodu:</b> genel mesaj yetmezse anotasyon kodu verir:
 *       {@code @Size(max = 200, message = "{INV-VAL-0005}")}. Mesaj servisin kataloğundadır; parametreler aynıdır.
 *   <li><b>Bilinmeyen kısıt</b> (Hibernate'e özgü {@code @Length}, servisin kendi kısıtı): {@code PLT-VAL-0100},
 *       genel "değer geçersiz" mesajı. Kendi kısıtını yazan servis ona kendi kodunu verir.
 * </ul>
 *
 * <p>Parametreler kısıtın özniteliklerinden, burada yazılan sırayla gelir: {@code @Size} için {@code {0}} = min,
 * {@code {1}} = max. Spring'in kendi sırası (alfabetik, önünde alan adı) kullanılmaz: çevirmen {@code {0}}'ın ne
 * olduğunu bu sınıftan okuyabilmeli. {@code @Pattern}'in düzenli ifadesi mesaja girmez: kullanıcıya bir şey anlatmaz.
 */
enum ConstraintCode {
    INVALID(null, "PLT-VAL-0100"),
    NOT_NULL(NotNull.class, "PLT-VAL-0101"),
    NOT_EMPTY(NotEmpty.class, "PLT-VAL-0102"),
    NOT_BLANK(NotBlank.class, "PLT-VAL-0103"),
    NULL(Null.class, "PLT-VAL-0104"),
    SIZE(Size.class, "PLT-VAL-0105", "min", "max"),
    MIN(Min.class, "PLT-VAL-0106", "value"),
    MAX(Max.class, "PLT-VAL-0107", "value"),
    DECIMAL_MIN(DecimalMin.class, "PLT-VAL-0108", "value"),
    DECIMAL_MAX(DecimalMax.class, "PLT-VAL-0109", "value"),
    POSITIVE(Positive.class, "PLT-VAL-0110"),
    POSITIVE_OR_ZERO(PositiveOrZero.class, "PLT-VAL-0111"),
    NEGATIVE(Negative.class, "PLT-VAL-0112"),
    NEGATIVE_OR_ZERO(NegativeOrZero.class, "PLT-VAL-0113"),
    DIGITS(Digits.class, "PLT-VAL-0114", "integer", "fraction"),
    FUTURE(Future.class, "PLT-VAL-0115"),
    FUTURE_OR_PRESENT(FutureOrPresent.class, "PLT-VAL-0116"),
    PAST(Past.class, "PLT-VAL-0117"),
    PAST_OR_PRESENT(PastOrPresent.class, "PLT-VAL-0118"),
    PATTERN(Pattern.class, "PLT-VAL-0119"),
    EMAIL(Email.class, "PLT-VAL-0120"),
    ASSERT_TRUE(AssertTrue.class, "PLT-VAL-0121"),
    ASSERT_FALSE(AssertFalse.class, "PLT-VAL-0122");

    /** {@code message = "{INV-VAL-0005}"}: servisin kendi kodu. Tip parçası VAL olmalı. */
    private static final java.util.regex.Pattern OWN_CODE =
            java.util.regex.Pattern.compile("\\{([A-Z]{3}-VAL-\\d{4})\\}");

    private final @Nullable Class<? extends Annotation> constraint;
    private final String code;
    // List.of(...) zaten değiştirilemez; Error Prone bunu tipten anlayamaz.
    @SuppressWarnings("ImmutableEnumChecker")
    private final List<String> attributes;

    ConstraintCode(@Nullable Class<? extends Annotation> constraint, String code, String... attributes) {
        this.constraint = constraint;
        this.code = code;
        this.attributes = List.of(attributes);
    }

    String code() {
        return code;
    }

    /** Bir ihlalin kodu ve mesaj parametreleri. */
    static Resolved resolve(ConstraintViolation<?> violation) {
        var descriptor = violation.getConstraintDescriptor();
        Class<? extends Annotation> type = descriptor.getAnnotation().annotationType();
        ConstraintCode known = of(type).orElse(INVALID);
        Map<String, Object> values = descriptor.getAttributes();
        List<@Nullable Object> args = new ArrayList<>();
        known.attributes.forEach(attribute -> args.add(values.get(attribute)));
        Matcher own = OWN_CODE.matcher(violation.getMessageTemplate());
        return new Resolved(own.matches() ? own.group(1) : known.code, args);
    }

    static Optional<ConstraintCode> of(Class<? extends Annotation> type) {
        for (ConstraintCode candidate : values()) {
            if (type.equals(candidate.constraint)) {
                return Optional.of(candidate);
            }
        }
        return Optional.empty();
    }

    record Resolved(String code, List<@Nullable Object> args) {}
}
