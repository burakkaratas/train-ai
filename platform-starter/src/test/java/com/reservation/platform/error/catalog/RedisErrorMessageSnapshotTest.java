package com.reservation.platform.error.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;

import com.reservation.platform.redis.RedisNamespace;
import java.io.IOException;
import java.net.ServerSocket;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * Redis kapalıyken (ADR-0030): hata yanıtı tabloyu okur, değişiklik duyurulamazsa çağıran hata almaz. Gerçek Redis ile
 * davranış: servislerin {@code SharedErrorMessageCopyIT}'si.
 */
class RedisErrorMessageSnapshotTest {

    private static final UUID ADA = UUID.fromString("0193f000-0000-7000-8000-00000000000a");

    private LettuceConnectionFactory connections;
    private RedisErrorMessageSnapshot snapshot;

    @BeforeEach
    void redisIsDown() throws IOException {
        int closedPort;
        try (ServerSocket socket = new ServerSocket(0)) {
            closedPort = socket.getLocalPort();
        }
        connections = new LettuceConnectionFactory(
                new RedisStandaloneConfiguration("localhost", closedPort),
                LettuceClientConfiguration.builder()
                        .commandTimeout(Duration.ofSeconds(1))
                        .build());
        connections.afterPropertiesSet();
        connections.start();
        snapshot = new RedisErrorMessageSnapshot(
                new OneRowTable(),
                new StringRedisTemplate(connections),
                new RedisNamespace("inventory"),
                Duration.ofMinutes(5));
    }

    @AfterEach
    void close() {
        connections.destroy();
    }

    @Test
    void theTableIsReadWhenRedisIsDown() {
        assertThat(snapshot.load())
                .containsExactlyEntriesOf(Map.of(new MessageKey("PLT-SEC-0001", "tr"), "Giriş yapın."));
    }

    @Test
    void aChangeThatCannotBeAnnouncedDoesNotFail() {
        assertThatNoException().isThrownBy(snapshot::changed);
    }

    private static final class OneRowTable implements ErrorMessageStore {

        @Override
        public List<ErrorMessageOverride> findAll() {
            return List.of(new ErrorMessageOverride("PLT-SEC-0001", "tr", "Giriş yapın.", Instant.EPOCH, ADA));
        }

        @Override
        public Optional<String> find(String code, String locale) {
            throw new UnsupportedOperationException();
        }

        @Override
        public ErrorMessageOverride save(String code, String locale, String message, UUID updatedBy) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void delete(String code, String locale) {
            throw new UnsupportedOperationException();
        }
    }
}
