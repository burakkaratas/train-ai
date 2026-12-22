package com.reservation.platform.redis;

import static org.assertj.core.api.Assertions.assertThat;

import io.lettuce.core.ClientOptions;
import io.lettuce.core.SocketOptions;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/** Lettuce bağlantısının davranışı (ADR-0073). */
class LettuceClientOptionsTest {

    @Test
    void commandsAreRejectedWhileDisconnectedAndTheConnectionIsKeptAlive() {
        ClientOptions.Builder builder = ClientOptions.builder()
                .socketOptions(SocketOptions.builder()
                        .connectTimeout(Duration.ofSeconds(2))
                        .build());

        new LettuceClientOptions(Duration.ofSeconds(2)).customize(builder);
        ClientOptions options = builder.build();

        assertThat(options.getDisconnectedBehavior()).isEqualTo(ClientOptions.DisconnectedBehavior.REJECT_COMMANDS);
        assertThat(options.isAutoReconnect()).isTrue();
        SocketOptions sockets = options.getSocketOptions();
        assertThat(sockets.getConnectTimeout()).isEqualTo(Duration.ofSeconds(2));
        assertThat(sockets.isTcpNoDelay()).isTrue();
        assertThat(sockets.getKeepAlive().isEnabled()).isTrue();
        assertThat(sockets.getKeepAlive().getIdle()).isEqualTo(Duration.ofSeconds(30));
        assertThat(sockets.getKeepAlive().getInterval()).isEqualTo(Duration.ofSeconds(10));
        assertThat(sockets.getKeepAlive().getCount()).isEqualTo(3);
    }

    /** Boot süre vermediyse Lettuce'un varsayılanı (10 s) kalır. */
    @Test
    void withoutAConnectTimeoutLettuceKeepsItsDefault() {
        ClientOptions.Builder builder = ClientOptions.builder();

        new LettuceClientOptions(null).customize(builder);

        assertThat(builder.build().getSocketOptions().getConnectTimeout())
                .isEqualTo(SocketOptions.DEFAULT_CONNECT_TIMEOUT_DURATION);
    }
}
