package com.ticketing.platform.redis;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class RedisNamespaceTest {

    private final RedisNamespace namespace = new RedisNamespace("event");

    @Test
    void keysAndChannelsStartWithTheNamespace() {
        assertThat(namespace.key("hold", "0193f000")).isEqualTo("event:hold:0193f000");
        assertThat(namespace.key("errors")).isEqualTo("event:errors");
        assertThat(namespace.channel("errors", "changed")).isEqualTo("event:errors:changed");
        assertThat(namespace.name()).isEqualTo("event");
        assertThat(namespace).hasToString("RedisNamespace[event]");
    }

    @Test
    void namespaceBeanComesWithTheSetting() {
        var runner = new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(TicketingRedisAutoConfiguration.class));

        runner.withPropertyValues("ticketing.redis.namespace=booking")
                .run(context -> assertThat(context.getBean(RedisNamespace.class).key("x"))
                        .isEqualTo("booking:x"));
        runner.run(context -> assertThat(context).doesNotHaveBean(RedisNamespace.class));
    }
}
