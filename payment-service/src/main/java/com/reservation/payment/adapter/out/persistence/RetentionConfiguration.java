package com.reservation.payment.adapter.out.persistence;

import com.reservation.platform.retention.RetentionPeriod;
import com.reservation.platform.retention.RetentionRule;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Saklama süresi dolan kayıtların silme kuralları (ADR-0109); süreyi ve zamanı platform yürütür. */
@Configuration(proxyBeanMethods = false)
class RetentionConfiguration {

    /** Sonucu belli ödemeler. */
    @Bean
    RetentionRule paymentRetention() {
        return new RetentionRule("payment", RetentionPeriod.BUSINESS_RECORD, """
                delete from payment where id in (
                    select id from payment
                     where id < :idBefore and updated_at < :before and status <> 'PENDING'
                     order by id limit :batch)""");
    }
}
