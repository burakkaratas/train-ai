package com.reservation.platform.redis;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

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
    void namespaceBeanComesWithTheSetting() {
        var runner = new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(ReservationRedisAutoConfiguration.class));

        runner.withPropertyValues("reservation.redis.namespace=booking")
                .run(context -> assertThat(context.getBean(RedisNamespace.class).key("x"))
                        .isEqualTo("booking:x"));
        runner.run(context -> assertThat(context).doesNotHaveBean(RedisNamespace.class));
    }
}
