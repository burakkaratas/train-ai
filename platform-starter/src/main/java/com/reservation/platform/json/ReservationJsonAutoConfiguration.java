package com.reservation.platform.json;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import tools.jackson.databind.json.JsonMapper;

/**
 * Boot'un {@link JsonMapper}'ına platformun JSON politikasını ({@link ReservationJson}, ADR-0071) uygular. Boot'un
 * kendi özelleştiricisinden ({@code spring.jackson.*}, sıra 0) sonra çalışır: politika servisin ayarından üstündür;
 * bilerek ayrılmak isteyen servis daha sonra çalışan kendi {@link JsonMapperBuilderCustomizer}'ını verir.
 */
@AutoConfiguration(before = JacksonAutoConfiguration.class)
@ConditionalOnClass(JsonMapper.class)
public class ReservationJsonAutoConfiguration {

    /** Boot'un {@code StandardJsonMapperBuilderCustomizer}'ından (0) sonra. */
    static final int ORDER = Ordered.LOWEST_PRECEDENCE - 100;

    @Bean
    @Order(ORDER)
    JsonMapperBuilderCustomizer reservationJsonPolicy() {
        return ReservationJson::configure;
    }
}
