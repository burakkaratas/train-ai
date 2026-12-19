package com.reservation.platform.error.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.reservation.platform.redis.RedisNamespace;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

/**
 * Paylaşılan kopyanın biçimi ve koşullu yazma (ADR-0030), Redis'in yerine sahte bir şablonla: hangi anahtarlar, hangi
 * alanlar, betiğe hangi sayaç gider. Lua betiklerinin gerçek Redis'teki davranışı servislerin
 * {@code SharedErrorMessageCopyIT}'sinde; Redis kapalıyken davranış {@link RedisErrorMessageSnapshotTest}'te.
 */
class RedisErrorMessageSharedCopyTest {

    private static final UUID ADA = UUID.fromString("0193f000-0000-7000-8000-00000000000a");

    private static final String MESSAGES = "inventory:errors:messages";

    private static final String GENERATION = "inventory:errors:generation";

    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final HashOperations<String, String, String> hash = mock();
    private final ValueOperations<String, String> values = mock();
    private final Table table = new Table();
    private final RedisErrorMessageSnapshot snapshot =
            new RedisErrorMessageSnapshot(table, redis, new RedisNamespace("inventory"), Duration.ofMinutes(5));

    @BeforeEach
    void redisAnswers() {
        when(redis.<String, String>opsForHash()).thenReturn(hash);
        when(redis.opsForValue()).thenReturn(values);
        when(hash.entries(MESSAGES)).thenReturn(Map.of());
    }

    /** Redis'te kopya varsa tablo okunmaz; yüklendi işareti ({@code #}) mesaj sayılmaz. */
    @Test
    void theSharedCopyIsUsedWithoutReadingTheTable() {
        when(hash.entries(MESSAGES))
                .thenReturn(Map.of(
                        RedisErrorMessageSnapshot.LOADED,
                        "1",
                        "PLT-SEC-0001|tr",
                        "Giriş yapın.",
                        "PLT-SEC-0002|en",
                        "Not allowed."));

        assertThat(snapshot.load())
                .containsExactlyInAnyOrderEntriesOf(Map.of(
                        new MessageKey("PLT-SEC-0001", "tr"), "Giriş yapın.",
                        new MessageKey("PLT-SEC-0002", "en"), "Not allowed."));
        assertThat(table.reads).isZero();
    }

    /**
     * Kopya yoksa tablo okunur ve Redis'e yazılır: okumadan önceki sayaçla, kopyanın süresiyle, işaretle. Yazılan
     * alanlar yeniden okunduğunda aynı mesajlar çıkar.
     */
    @Test
    void withoutASharedCopyTheTableIsReadAndWrittenBack() {
        table.rows.add(new ErrorMessageOverride("PLT-SEC-0001", "tr", "Giriş yapın.", Instant.EPOCH, ADA));
        when(values.get(GENERATION)).thenReturn("7");

        Map<MessageKey, String> loaded = snapshot.load();

        assertThat(loaded).containsExactlyEntriesOf(Map.of(new MessageKey("PLT-SEC-0001", "tr"), "Giriş yapın."));
        List<Object> written = written();
        assertThat(written)
                .containsExactly(
                        "7",
                        String.valueOf(Duration.ofMinutes(5).toMillis()),
                        RedisErrorMessageSnapshot.LOADED,
                        "1",
                        "PLT-SEC-0001|tr",
                        "Giriş yapın.");

        when(hash.entries(MESSAGES)).thenReturn(fields(written));
        assertThat(snapshot.load()).isEqualTo(loaded);
        assertThat(table.reads).isOne();
    }

    /** Değişikliği olmayan tablo da bir kopyadır: yalnızca işaret yazılır. Sayaç hiç yoksa sıfır sayılır. */
    @Test
    void anEmptyTableIsACopyToo() {
        assertThat(snapshot.load()).isEmpty();

        assertThat(written())
                .containsExactly(
                        "0", String.valueOf(Duration.ofMinutes(5).toMillis()), RedisErrorMessageSnapshot.LOADED, "1");
    }

    /** Kopya Redis'e yazılamazsa (zaman aşımı) çağıran yine tablodan okunan mesajları alır. */
    @Test
    void aCopyThatCannotBeWrittenStillAnswers() {
        table.rows.add(new ErrorMessageOverride("PLT-SEC-0001", "tr", "Giriş yapın.", Instant.EPOCH, ADA));
        when(redis.execute(any(), anyList(), any(Object[].class))).thenThrow(new QueryTimeoutException("slow"));

        assertThat(snapshot.load()).containsEntry(new MessageKey("PLT-SEC-0001", "tr"), "Giriş yapın.");
    }

    /** Değişiklik: sayacın süresiyle betiğe gider ve servisin kanalında duyurulur. */
    @Test
    void aChangeIsAnnouncedOnTheServiceChannel() {
        snapshot.changed();

        ArgumentCaptor<Object[]> arguments = ArgumentCaptor.forClass(Object[].class);
        verify(redis).execute(any(), eq(List.of(MESSAGES, GENERATION)), arguments.capture());
        assertThat(arguments.getValue())
                .containsExactly(
                        String.valueOf(RedisErrorMessageSnapshot.GENERATION_TTL.toMillis()),
                        RedisErrorMessageSnapshot.channel(new RedisNamespace("inventory")));
        assertThat(RedisErrorMessageSnapshot.channel(new RedisNamespace("inventory")))
                .isEqualTo("inventory:errors:changed");
        verify(redis, never()).opsForHash();
    }

    private List<Object> written() {
        ArgumentCaptor<Object[]> arguments = ArgumentCaptor.forClass(Object[].class);
        verify(redis).execute(any(), eq(List.of(MESSAGES, GENERATION)), arguments.capture());
        return List.of(arguments.getValue());
    }

    /** Betiğin argümanlarından (sayaç, süre, alan, değer, ...) Redis'teki hash. */
    private static Map<String, String> fields(List<Object> written) {
        Map<String, String> fields = new HashMap<>();
        for (int i = 2; i < written.size(); i += 2) {
            fields.put(String.valueOf(written.get(i)), String.valueOf(written.get(i + 1)));
        }
        return fields;
    }

    /** Tablonun yerine: kaç kez okunduğunu sayar. */
    private static final class Table implements ErrorMessageStore {

        final List<ErrorMessageOverride> rows = new ArrayList<>();
        int reads;

        @Override
        public List<ErrorMessageOverride> findAll() {
            reads++;
            return List.copyOf(rows);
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
