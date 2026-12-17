package com.reservation.platform.error.web;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.hibernate.validator.constraints.Length;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/** Bean Validation kısıtı → hata kodu (ADR-0017). */
class ConstraintCodeTest {

    private static final ValidatorFactory FACTORY = Validation.buildDefaultValidatorFactory();
    private static final Validator VALIDATOR = FACTORY.getValidator();

    @AfterAll
    static void close() {
        FACTORY.close();
    }

    /**
     * Bean Validation'ın yeni bir sürümü yeni bir standart kısıt getirirse bu test kırılır: kısıt, genel "değer
     * geçersiz" mesajına sessizce düşmesin, kendi kodunu ve iki dilde mesajını alsın.
     */
    @Test
    void everyStandardConstraintHasACode() throws IOException, ClassNotFoundException {
        List<String> missing = new ArrayList<>();
        Resource[] classes = new PathMatchingResourcePatternResolver()
                .getResources("classpath*:jakarta/validation/constraints/*.class");
        for (Resource resource : classes) {
            String name = String.valueOf(resource.getFilename()).replace(".class", "");
            if (name.contains("$")) {
                continue; // @Size.List gibi iç tipler
            }
            Class<?> type = Class.forName("jakarta.validation.constraints." + name);
            if (type.isAnnotation()
                    && ConstraintCode.of(type.asSubclass(java.lang.annotation.Annotation.class))
                            .isEmpty()) {
                missing.add(name);
            }
        }
        assertThat(classes).isNotEmpty();
        assertThat(missing)
                .as("ConstraintCode'da kodu olmayan standart kısıtlar")
                .isEmpty();
    }

    @Test
    void attributesBecomeParametersInTheDocumentedOrder() {
        ConstraintCode.Resolved resolved = ConstraintCode.resolve(violation(new Sized("")));

        assertThat(resolved.code()).isEqualTo("PLT-VAL-0105");
        assertThat(resolved.args()).containsExactly(1, 200); // {0} = min, {1} = max
    }

    @Test
    void patternDoesNotLeakItsExpression() {
        ConstraintCode.Resolved resolved = ConstraintCode.resolve(violation(new Patterned("abc")));

        assertThat(resolved.code()).isEqualTo("PLT-VAL-0119");
        assertThat(resolved.args()).isEmpty();
    }

    @Test
    void serviceCanGiveItsOwnCode() {
        ConstraintCode.Resolved resolved = ConstraintCode.resolve(violation(new OwnCode(500)));

        assertThat(resolved.code()).isEqualTo("TST-VAL-0005");
        assertThat(resolved.args()).containsExactly(100L);
    }

    /** Standart olmayan kısıt (Hibernate'in @Length'i): genel kod. */
    @Test
    void unknownConstraintGetsTheGenericCode() {
        ConstraintCode.Resolved resolved = ConstraintCode.resolve(violation(new Lengthy("")));

        assertThat(resolved.code()).isEqualTo("PLT-VAL-0100");
        assertThat(resolved.args()).isEmpty();
    }

    private static ConstraintViolation<?> violation(Object bean) {
        Set<ConstraintViolation<Object>> violations = VALIDATOR.validate(bean);
        assertThat(violations).hasSize(1);
        return violations.iterator().next();
    }

    record Sized(@Size(min = 1, max = 200) String value) {}

    record Patterned(@Pattern(regexp = "[0-9]+") String value) {}

    record OwnCode(
            @Max(value = 100, message = "{TST-VAL-0005}") int value) {}

    record Lengthy(@Length(min = 1) String value) {}
}
