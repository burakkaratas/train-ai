package com.reservation.saga.adapter.out.persistence;

import com.reservation.platform.retention.RetentionPeriod;
import com.reservation.platform.retention.RetentionRule;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Saklama süresi dolan kayıtların silme kuralları (ADR-0109); süreyi ve zamanı platform yürütür. */
@Configuration(proxyBeanMethods = false)
class RetentionConfiguration {

    /** Yalnızca bitmiş saga ({@code deadline} boş); geçiş günlüğü onunla birlikte gider. */
    @Bean
    RetentionRule sagaRetention() {
        return new RetentionRule("saga", RetentionPeriod.BUSINESS_RECORD, """
                with expired as (
                    select id from saga
                     where id < :idBefore and updated_at < :before and deadline is null
                     order by id limit :batch),
                steps as (delete from saga_step where saga_id in (select id from expired))
                delete from saga where id in (select id from expired)""");
    }
}
