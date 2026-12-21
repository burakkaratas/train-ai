package com.reservation.platform.json;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/** Platformun JSON politikası (ADR-0071): her kural bir test; bir ayar kaldırılınca onu sınayan test düşer. */
class ReservationJsonTest {

    enum Kind {
        SLOT,
        QUANTITY
    }

    record Sample(
            String name,
            int slots,
            BigDecimal amount,
            boolean paid,
            Kind kind,
            Instant at,
            @Nullable String note) {}

    private static final String VALID =
            "{\"name\":\"A\",\"slots\":2,\"amount\":250.00,\"paid\":true,\"kind\":\"SLOT\",\"at\":\"2027-03-01T19:00:00Z\","
                    + "\"note\":null}";

    private final JsonMapper json =
            ReservationJson.configure(JsonMapper.builder()).build();

    @Test
    void aValidBodyIsRead() {
        Sample sample = json.readValue(VALID, Sample.class);

        assertThat(sample.slots()).isEqualTo(2);
        assertThat(sample.amount()).isEqualByComparingTo("250.00");
        assertThat(sample.amount().scale()).isEqualTo(2);
        assertThat(sample.at()).isEqualTo(Instant.parse("2027-03-01T19:00:00Z"));
        assertThat(sample.note()).isNull();
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(
            strings = {
                "\"slots\":2.5", // ondalık tamsayıya kesilmez
                "\"slots\":2.0", // kesir sıfır olsa da
                "\"slots\":\"2\"", // dize sayıya çevrilmez
                "\"amount\":\"250.00\"", // BigDecimal de
                "\"name\":5", // sayı dizeye
                "\"name\":true", // mantıksal değer dizeye
                "\"paid\":1", // sayı mantıksal değere
                "\"paid\":\"true\"", // dize mantıksal değere
                "\"kind\":0", // sıra numarası enum'a
            })
    void aValueOfTheWrongTypeIsRejected(String field) {
        String body = VALID.replaceFirst("\"" + field.substring(1, field.indexOf('"', 1)) + "\":[^,}]+", field);

        assertThat(body).contains(field);
        assertThatThrownBy(() -> json.readValue(body, Sample.class)).isInstanceOf(JacksonException.class);
    }

    @Test
    void aDuplicateKeyIsRejected() {
        assertThatThrownBy(() -> json.readValue("{\"name\":\"A\"," + VALID.substring(1), Sample.class))
                .isInstanceOf(JacksonException.class)
                .hasMessageContaining("Duplicate Object property \"name\"");
    }

    @Test
    void trailingContentAndANullPrimitiveAreRejected() {
        assertThatThrownBy(() -> json.readValue(VALID + " {}", Sample.class)).isInstanceOf(JacksonException.class);
        assertThatThrownBy(() -> json.readValue(VALID.replace("\"slots\":2", "\"slots\":null"), Sample.class))
                .isInstanceOf(JacksonException.class);
    }

    @Test
    void anUnknownFieldIsIgnored() {
        Sample sample = json.readValue("{\"newField\":[1,2]," + VALID.substring(1), Sample.class);

        assertThat(sample.name()).isEqualTo("A");
    }

    @Test
    void nullsInstantsAndDecimalsAreWrittenPlainly() {
        Sample sample = new Sample(
                "A", 2, new BigDecimal("1E+2"), false, Kind.QUANTITY, Instant.parse("2027-03-01T19:00:00Z"), null);

        assertThat(json.writeValueAsString(sample))
                .isEqualTo("{\"name\":\"A\",\"slots\":2,\"amount\":100,\"paid\":false,\"kind\":\"QUANTITY\","
                        + "\"at\":\"2027-03-01T19:00:00Z\",\"note\":null}");
    }

    @Test
    void thePolicyIsAppliedToBootsMapperAfterSpringJacksonProperties() {
        new ApplicationContextRunner()
                .withConfiguration(
                        AutoConfigurations.of(JacksonAutoConfiguration.class, ReservationJsonAutoConfiguration.class))
                .withPropertyValues("spring.jackson.deserialization.accept-float-as-int=true")
                .run(context -> {
                    JsonMapper mapper = context.getBean(JsonMapper.class);
                    assertThatThrownBy(
                                    () -> mapper.readValue(VALID.replace("\"slots\":2", "\"slots\":2.5"), Sample.class))
                            .isInstanceOf(JacksonException.class);
                    assertThat(mapper.readValue("{\"x\":1," + VALID.substring(1), Sample.class)
                                    .name())
                            .isEqualTo("A");
                });
    }
}
