package com.reservation.membership.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.platform.retention.RetentionProperties;
import com.reservation.platform.retention.RetentionPurge;
import com.reservation.platform.retention.RetentionRule;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.ConsumerFactory;

/**
 * Servisin saklama kuralları (ADR-0109) gerçek şemada. Saat 2026'nın ortası, sınır 1 Ocak 2016: yalnızca testin eski
 * satırları silinir, öbür testlerinkine dokunulmaz.
 */
@SpringBootTest
class RetentionIT {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-06-01T00:00:00Z"), ZoneOffset.UTC);

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private List<RetentionRule> rules;

    @Autowired
    private ConsumerFactory<?, ?> consumers;

    @Test
    void onlyClosedMembershipsPastTheirPeriodAreDeleted() {
        insert("2015 bitti", "EXPIRED", "2015-12-01");
        insert("2016 değişti", "CANCELED", "2016-02-01");
        insert("2015 açık", "PENDING_PAYMENT", "2015-12-01");

        purge();

        assertThat(names("select payment_method from membership where created_at < '2016-01-01'"))
                .containsExactlyInAnyOrder("2016 değişti", "2015 açık");
        execute("delete from membership where created_at < '2016-01-01'");
    }

    /** Silinen üyeliğin olayı sıkıştırılmış topic'te kalmasın: yalnızca silinenin anahtarına boş değer gider. */
    @Test
    void aDeletedMembershipIsAlsoRemovedFromItsTopic() {
        insert("silinen", "EXPIRED", "2015-12-01");
        insert("kalan", "EXPIRED", "2016-02-01");
        String deleted = names("select id::text from membership where payment_method = 'silinen'")
                .getFirst();

        purge();

        assertThat(names(
                        "select message_key from outbox_event where event_type = 'tombstone' and topic = 'membership.events'"
                                + " and message_key = '" + deleted + "'"))
                .hasSize(1);
        assertThat(names("select o.message_key from outbox_event o join membership m on m.id::text = o.message_key"
                        + " where o.event_type = 'tombstone'"))
                .isEmpty();
        ConsumerRecord<?, ?> last = lastMessage(deleted);
        assertThat(last.value()).isNull();
        execute("delete from membership where created_at < '2016-01-01'");
    }

    /** Silme isteğinin süresi ayrı ve daha kısa: 2022'de biten 2026'da gider, 2023'te biten kalır. */
    @Test
    void completedDeletionRequestsAreDeletedAfterTheirOwnPeriod() {
        execute("""
                insert into account_deletion (customer_id, requested_at, next_attempt_at, completed_at) values
                    ('00000000-0000-4000-8000-000000002022', '2022-05-01', null, '2022-12-31 20:59:59+00'),
                    ('00000000-0000-4000-8000-000000002023', '2022-05-01', null, '2022-12-31 21:00:00+00'),
                    ('00000000-0000-4000-8000-000000002024', '2022-05-01', '2999-01-01', null)""");

        purge();

        assertThat(names("select customer_id::text from account_deletion where requested_at = '2022-05-01' order by 1"))
                .containsExactly("00000000-0000-4000-8000-000000002023", "00000000-0000-4000-8000-000000002024");
        execute("delete from account_deletion where requested_at = '2022-05-01'");
    }

    private ConsumerRecord<?, ?> lastMessage(String key) {
        try (Consumer<?, ?> consumer = consumers.createConsumer("it-" + UUID.randomUUID(), "it", null)) {
            consumer.subscribe(List.of("membership.events"));
            Instant deadline = Instant.now().plus(Duration.ofSeconds(30));
            while (Instant.now().isBefore(deadline)) {
                for (ConsumerRecord<?, ?> message : consumer.poll(Duration.ofMillis(500))) {
                    if (key.equals(message.key())) {
                        return message;
                    }
                }
            }
        }
        throw new AssertionError("Silme mesajı gelmedi: " + key);
    }

    private void insert(String name, String status, String updatedAt) {
        jdbc.sql("""
                        with p as (insert into plan (id, provider_id, name, created_at)
                                   values (gen_random_uuid(), gen_random_uuid(), :name, now()) returning id, provider_id),
                             v as (insert into plan_version (plan_id, number, price_amount, price_currency, period_months,
                                                             discount_percent, early_access_hours, published_at)
                                   select id, 1, 100, 'TRY', 1, 10, 0, now() from p)
                        insert into membership (id, customer_id, provider_id, plan_id, plan_version, status, period,
                                                payment_attempt, payment_method, pay_by, created_at, updated_at, revision)
                        select uuidv7('2015-06-01'::timestamptz - now()), gen_random_uuid(), provider_id, id, 1, :status, 1, 1, :name,
                               '2015-06-01', '2015-06-01', cast(:updated as timestamptz), 1 from p""")
                .param("name", name)
                .param("status", status)
                .param("updated", updatedAt)
                .update();
    }

    private void purge() {
        new RetentionPurge(jdbc, new RetentionProperties(true, 10, 3, LocalTime.NOON), rules, CLOCK).purge();
    }

    private void execute(String sql) {
        jdbc.sql(sql).update();
    }

    private List<String> names(String sql) {
        return jdbc.sql(sql)
                .query((rs, _) -> Objects.requireNonNull(rs.getString(1)))
                .list();
    }
}
