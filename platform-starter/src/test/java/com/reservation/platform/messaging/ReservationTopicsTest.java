package com.reservation.platform.messaging;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ReservationTopicsTest {

    @Test
    void anEventTopicHasRoomToScaleTheConsumers() {
        var topic = ReservationTopics.topic("booking.events");

        assertThat(topic.name()).isEqualTo("booking.events");
        assertThat(topic.numPartitions()).isEqualTo(ReservationTopics.PARTITIONS);
    }

    /** DLT'nin adı asıl topic'ten türer: hata işleyici aynı adı yazar, tüketici aynı adı açar. */
    @Test
    void theDeadLetterTopicIsNamedAfterTheTopic() {
        var deadLetter = ReservationTopics.deadLetter("booking.events");

        assertThat(deadLetter.name()).isEqualTo("booking.events.DLT");
        assertThat(deadLetter.numPartitions()).isEqualTo(1);
        assertThat(ReservationTopics.deadLetterOf("booking.events")).isEqualTo(deadLetter.name());
    }

    /** Üyeliğin son hâli silinmez: kopya topic baştan okunarak kurulur (ADR-0101). */
    @Test
    void aCompactedTopicKeepsTheLastStateOfEachKey() {
        var topic = ReservationTopics.compacted("membership.events");

        assertThat(topic.name()).isEqualTo("membership.events");
        assertThat(topic.numPartitions()).isEqualTo(ReservationTopics.PARTITIONS);
        assertThat(topic.configs())
                .containsEntry("cleanup.policy", "compact")
                .containsEntry("max.compaction.lag.ms", "604800000");
    }
}
