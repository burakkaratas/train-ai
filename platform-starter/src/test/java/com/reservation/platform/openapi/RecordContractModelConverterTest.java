package com.reservation.platform.openapi;

import static java.util.Objects.requireNonNull;
import static org.assertj.core.api.Assertions.assertThat;

import io.swagger.v3.core.converter.ModelConverters;
import io.swagger.v3.oas.models.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.jspecify.annotations.NullUnmarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class RecordContractModelConverterTest {

    /** Paket {@code @NullMarked} (package-info): {@code @Nullable} olmayan her bileşen zorunlu. */
    record Sample(
            @NotBlank @Size(max = 200) String name,
            int capacity,
            @Nullable String note) {}

    @NullUnmarked
    record Unmarked(String name) {}

    @Test
    void nonNullableComponentsAreRequired() {
        Schema<?> sample = read(Sample.class);

        assertThat(sample.getRequired()).containsExactlyInAnyOrder("name", "capacity");
    }

    @Test
    void notBlankMeansAtLeastOneCharacterEvenWithSize() {
        Schema<?> name =
                (Schema<?>) requireNonNull(read(Sample.class).getProperties().get("name"));

        assertThat(name.getMinLength()).isEqualTo(1);
        assertThat(name.getMaxLength()).isEqualTo(200);
    }

    @Test
    void nullUnmarkedCodeIsLeftAlone() {
        assertThat(read(Unmarked.class).getRequired()).isNull();
    }

    @Test
    void withoutTheConverterSwaggerCoreGetsBothWrong() {
        // Dönüştürücünün neden var olduğu: swagger-core yalnızca kısıt anotasyonu (@NotBlank, @NotNull) taşıyan alanı
        // zorunlu yazar; anotasyonsuz capacity isteğe bağlı görünür. @Size'ın min = 0 değeri de @NotBlank'ı ezer.
        Schema<?> sample =
                requireNonNull(new ModelConverters(true).read(Sample.class).get(name(Sample.class)));
        Schema<?> name = (Schema<?>) requireNonNull(sample.getProperties().get("name"));

        assertThat(sample.getRequired()).containsExactly("name");
        assertThat(name.getMinLength()).isZero();
    }

    private static Schema<?> read(Class<?> type) {
        var converters = new ModelConverters(true);
        converters.addConverter(new RecordContractModelConverter());
        return requireNonNull(converters.read(type).get(name(type)), type.getName());
    }

    private static String name(Class<?> type) {
        return type.getSimpleName();
    }
}
