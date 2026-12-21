package com.reservation.inventory.adapter.out.redis;

import com.reservation.inventory.application.port.out.SlotHoldStore;
import com.reservation.platform.redis.RedisNamespace;
import com.reservation.platform.redis.ResilientStringRedisTemplate;
import com.reservation.platform.resilience.CircuitBreakerSettings;
import com.reservation.platform.resilience.ReservationCircuitBreakers;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;

/**
 * Yanıt vermeyen bir Redis (ADR-0070): bağlantıyı kabul eder, hiçbir şey yazmaz. Lettuce'un el sıkışması
 * ({@code HELLO}) komut süresini ({@value #COMMAND_TIMEOUT_MILLIS} ms) bekler ve ulaşılamama hatasıyla düşer: Redis'in
 * "takılı" hali, {@link UnreachableRedis}'in anında reddedilen bağlantısından farklı. Şablon platformun devre kesicili
 * şablonu; devre {@link #SETTINGS} ile küçük tutulur ki üç düşüşten sonra açılsın.
 */
public final class SilentRedis implements AutoCloseable {

    public static final int COMMAND_TIMEOUT_MILLIS = 500;
    /** Pencere 3, en az 3 çağrı, %50, 30 s açık, yarı açıkta 1 deneme. */
    public static final CircuitBreakerSettings SETTINGS =
            new CircuitBreakerSettings(3, 3, 50, Duration.ofSeconds(30), 1);

    private final ServerSocket server;
    private final List<Socket> accepted = new CopyOnWriteArrayList<>();
    private final LettuceConnectionFactory silent;
    private final ResilientStringRedisTemplate template;

    public SilentRedis() throws IOException {
        server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        Thread.ofVirtual().name("silent-redis").start(() -> {
            while (!server.isClosed()) {
                try {
                    accepted.add(server.accept());
                } catch (IOException closed) {
                    return;
                }
            }
        });
        silent = new LettuceConnectionFactory(
                new RedisStandaloneConfiguration("localhost", server.getLocalPort()),
                LettuceClientConfiguration.builder()
                        .commandTimeout(Duration.ofMillis(COMMAND_TIMEOUT_MILLIS))
                        .build());
        silent.afterPropertiesSet();
        silent.start();
        template = new ResilientStringRedisTemplate(silent, ReservationCircuitBreakers.noop(), SETTINGS);
    }

    /** Platformun devre kesicili şablonu, sessiz Redis'e bağlı. */
    public ResilientStringRedisTemplate template() {
        return template;
    }

    /** Gerçek {@code RedisSlotHoldStore}, sessiz Redis'e bağlı. */
    public SlotHoldStore slotHoldStore(RedisNamespace namespace, Clock clock) {
        return new RedisSlotHoldStore(template, namespace, clock);
    }

    @Override
    public void close() throws IOException {
        silent.destroy();
        server.close();
        for (Socket socket : accepted) {
            socket.close();
        }
    }
}
