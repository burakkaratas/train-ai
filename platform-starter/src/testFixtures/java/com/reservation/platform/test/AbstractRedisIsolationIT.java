package com.reservation.platform.test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.platform.redis.RedisNamespace;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.lettuce.core.api.StatefulRedisConnection;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.data.redis.health.DataRedisHealthIndicator;
import org.springframework.boot.health.contributor.Status;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * Servisin Redis sınırı (ADR-0029). Redis kullanan her serviste tek satırlık bir alt sınıfla çalışır:
 *
 * <pre>{@code
 * class RedisIsolationIT extends AbstractRedisIsolationIT {}
 * }</pre>
 *
 * <ul>
 *   <li>Uygulama kendi kullanıcısıyla ({@code inventory}) bağlanır; kendi önekli anahtarlarını ve kanallarını kullanır.
 *   <li>Başka servisin anahtarına ve kanalına erişemez; tehlikeli komutları (FLUSHALL, KEYS, CONFIG, SELECT)
 *       çalıştıramaz.
 *   <li>Sunucu bellek dolunca anahtar atmaz ve diske yazmaz; parolasız bağlantı hiçbir şey yapamaz.
 * </ul>
 *
 * <p>Bağlantı uygulamanın kendi ayarlarıyla açılır (platform-starter varsayılanları); testteki tek fark adres ve
 * parola: {@link ReservationRedis}.
 */
@SpringBootTest
public abstract class AbstractRedisIsolationIT {

    /** Başlatma betiğindeki servisler: infra/redis/start.sh. */
    private static final List<String> SERVICES =
            List.of("inventory", "booking", "payment", "notification", "saga", "membership", "gateway", "reporting");

    @Autowired
    protected StringRedisTemplate redis;

    @Autowired
    protected RedisNamespace namespace;

    @Autowired
    protected RedisConnectionFactory connections;

    @Value("${spring.data.redis.host}")
    private String host;

    @Value("${spring.data.redis.port}")
    private int port;

    @Test
    void connectsAsItsOwnUserUnderItsOwnName() {
        // CLIENT INFO bir satır döner: "id=7 addr=... name=inventory ... user=inventory ...".
        String client = redis.execute(
                (RedisCallback<String>) connection -> String.valueOf(connection.execute("CLIENT", bytes("INFO"))));

        assertThat(client).contains(" user=" + namespace.name() + " ").contains(" name=" + namespace.name() + " ");
    }

    @Test
    void readsAndWritesItsOwnKeys() {
        String key = namespace.key("isolation-test", UUID.randomUUID().toString());

        redis.opsForValue().set(key, "value", Duration.ofMinutes(1));

        assertThat(redis.opsForValue().get(key)).isEqualTo("value");
        assertThat(redis.delete(key)).isTrue();
    }

    @Test
    void otherServicesKeysAndChannelsAreRefused() {
        for (String other : others()) {
            String key = other + ":isolation-test";
            assertRefused(() -> redis.opsForValue().get(key));
            assertRefused(() -> redis.opsForValue().set(key, "value", Duration.ofMinutes(1)));
            assertRefused(() -> redis.delete(key));
            assertRefused(() -> redis.convertAndSend(other + ":isolation-test", "message"));
        }
        // Önek "inventory:" ile başlar; "inventoryx:" başka bir önektir.
        assertRefused(() -> redis.opsForValue().get(namespace.name() + "x:isolation-test"));
        redis.convertAndSend(namespace.channel("isolation-test"), "message");
    }

    @Test
    void dangerousCommandsAreRefused() {
        assertRefused(() -> redis.execute((RedisCallback<Boolean>) connection -> {
            connection.serverCommands().flushAll();
            return true;
        }));
        assertRefused(() -> redis.keys("*"));
        assertRefused(() -> redis.execute((RedisCallback<Object>)
                connection -> connection.serverCommands().getConfig("*")));
        // Spring'in select(1)'i paylaşılan bağlantıda Redis'e gitmeden reddeder; ham komut ACL'e kadar ulaşır.
        assertRefused(() -> redis.execute(
                (RedisCallback<String>) connection -> String.valueOf(connection.execute("SELECT", bytes("1")))));
    }

    /** Sağlık denetimi INFO'yu çağırır; INFO tehlikeli komutlardan ayrıca açılmasa servis hep DOWN görünürdü. */
    @Test
    void healthCheckWorksWithTheServicesUser() {
        assertThat(new DataRedisHealthIndicator(connections).health().getStatus())
                .isEqualTo(Status.UP);
    }

    /** Sunucunun ayarları (infra/redis/start.sh): slot tutması sessizce kaybolmaz; yeniden başlayınca Redis boş açılır. */
    @Test
    void serverNeverEvictsNorPersists() {
        RedisClient client = RedisClient.create(RedisURI.builder()
                .withHost(host)
                .withPort(port)
                .withAuthentication(ReservationRedis.ADMIN, ReservationRedis.password(ReservationRedis.ADMIN))
                .build());
        try (StatefulRedisConnection<String, String> admin = client.connect()) {
            assertThat(admin.sync().configGet("maxmemory-policy")).containsEntry("maxmemory-policy", "noeviction");
            assertThat(admin.sync().configGet("save")).containsEntry("save", "");
            assertThat(admin.sync().configGet("appendonly")).containsEntry("appendonly", "no");
        } finally {
            client.shutdown();
        }
    }

    /** default kullanıcı kapalı. Lettuce reddi bağlanırken ya da ilk komutta görür. */
    @Test
    void connectionWithoutAPasswordCanDoNothing() {
        RedisClient client = RedisClient.create(
                RedisURI.builder().withHost(host).withPort(port).build());
        try {
            assertThatThrownBy(() -> {
                        try (StatefulRedisConnection<String, String> anonymous = client.connect()) {
                            anonymous.sync().ping();
                        }
                    })
                    .hasStackTraceContaining("NOAUTH");
        } finally {
            client.shutdown();
        }
    }

    private List<String> others() {
        return SERVICES.stream()
                .filter(service -> !service.equals(namespace.name()))
                .toList();
    }

    private static void assertRefused(ThrowingCallable command) {
        assertThatThrownBy(command)
                .isInstanceOf(DataAccessException.class)
                .rootCause()
                .hasMessageContaining("NOPERM");
    }

    private static byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }
}
