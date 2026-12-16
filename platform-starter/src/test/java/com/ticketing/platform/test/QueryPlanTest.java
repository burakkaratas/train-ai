package com.ticketing.platform.test;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** {@code GENERIC_PLAN} yalnızca {@code $1} biçimini tanır; JDBC'nin {@code ?}'leri çevrilir (ADR-0025). */
class QueryPlanTest {

    @Test
    void numbersTheParametersInOrder() {
        assertThat(QueryPlan.numbered("select * from event where id > ? and organizer_id = ? fetch first ? rows only"))
                .isEqualTo("select * from event where id > $1 and organizer_id = $2 fetch first $3 rows only");
    }

    @Test
    void leavesQuestionMarksInLiteralsAlone() {
        assertThat(QueryPlan.numbered("select '?', 'it''s ?' where a = ?"))
                .isEqualTo("select '?', 'it''s ?' where a = $1");
    }
}
