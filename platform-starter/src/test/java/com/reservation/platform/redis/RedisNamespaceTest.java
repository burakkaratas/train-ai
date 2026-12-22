package com.reservation.platform.redis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.reservation.platform.resilience.ReservationResilienceAutoConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.data.redis.autoconfigure.LettuceClientOptionsBuilderCustomizer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

class RedisNamespaceTest {

    private final RedisNamespace namespace = new RedisNamespace("inventory");

    @Test
    void keysAndChannelsStartWithTheNamespace() {
        assertThat(namespace.key("hold", "0193f000")).isEqualTo("inventory:hold:0193f000");
        assertThat(namespace.key("errors")).isEqualTo("inventory:errors");
        assertThat(namespace.channel("errors", "changed")).isEqualTo("inventory:errors:changed");
        assertThat(namespace.name()).isEqualTo("inventory");
        assertThat(namespace).hasToString("RedisNamespace[inventory]");
    }

    @Test
    void namespaceAndResilientTemplateComeWithTheSetting() {
        // Bağlantıyı gerçekte Boot kurar; burada sahte fabrika yeter (şablon kurulurken Redis'e gidilmez).
        var runner = new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        ReservationResilienceAutoConfiguration.class, ReservationRedisAutoConfiguration.class))
                .withBean(RedisConnectionFactory.class, () -> mock(RedisConnectionFactory.class));

        runner.withPropertyValues("reservation.redis.namespace=booking").run(context -> {
            assertThat(context.getBean(RedisNamespace.class).key("x")).isEqualTo("booking:x");
            assertThat(context.getBean(StringRedisTemplate.class)).isInstanceOf(ResilientStringRedisTemplate.class);
            // ADR-0073: Lettuce'un bağlantı davranışı (kopukken ret, keepalive) Boot'un istemci seçeneklerine eklenir.
            assertThat(context).hasSingleBean(LettuceClientOptionsBuilderCustomizer.class);
        });
        runner.run(context ->
                assertThat(context).doesNotHaveBean(RedisNamespace.class).doesNotHaveBean(StringRedisTemplate.class));
    }
}
