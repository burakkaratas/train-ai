package com.reservation.platform.error.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.DefaultMessage;

/**
 * Başka bir kopyanın duyurusu ve aboneliğin (yeniden) kurulması servis belleğindeki kopyayı atar (ADR-0030): bir
 * sonraki hata yanıtı kopyayı yeniden yükler. Gerçek pub/sub ile servislerin {@code SharedErrorMessageCopyIT}'si.
 */
class RedisErrorMessageListenerTest {

    private static final byte[] CHANNEL = "inventory:errors:changed".getBytes(StandardCharsets.UTF_8);

    private final CountingSnapshot snapshot = new CountingSnapshot();
    private final CachingErrorMessageStore store =
            new CachingErrorMessageStore(new UnusedTable(), snapshot, Duration.ofHours(1));
    private final RedisErrorMessageListener listener = new RedisErrorMessageListener(store);

    @Test
    void anAnnouncementDropsTheLocalCopy() {
        store.find("PLT-SEC-0001", "tr");
        store.find("PLT-SEC-0001", "tr");
        assertThat(snapshot.loads).hasValue(1);

        listener.onMessage(new DefaultMessage(CHANNEL, "changed".getBytes(StandardCharsets.UTF_8)), null);
        store.find("PLT-SEC-0001", "tr");

        assertThat(snapshot.loads).hasValue(2);
    }

    /** Abonelik koptuğu sırada kaçan duyurunun yerini tutar: abone olununca da kopya atılır. */
    @Test
    void aNewSubscriptionDropsTheLocalCopyToo() {
        store.find("PLT-SEC-0001", "tr");

        listener.onChannelSubscribed(CHANNEL, 1);
        store.find("PLT-SEC-0001", "tr");

        assertThat(snapshot.loads).hasValue(2);
    }

    private static final class CountingSnapshot implements ErrorMessageSnapshot {

        final AtomicInteger loads = new AtomicInteger();

        @Override
        public Map<MessageKey, String> load() {
            loads.incrementAndGet();
            return Map.of(new MessageKey("PLT-SEC-0001", "tr"), "Giriş yapın.");
        }

        @Override
        public void changed() {}
    }

    /** Kopya tablodan değil snapshot'tan yüklenir; tabloya gidilmemeli. */
    private static final class UnusedTable implements ErrorMessageStore {

        @Override
        public Optional<String> find(String code, String locale) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<ErrorMessageOverride> findAll() {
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
