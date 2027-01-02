package com.reservation.booking.adapter.out.persistence;

import com.reservation.platform.retention.RetentionPeriod;
import com.reservation.platform.retention.RetentionRule;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Saklama süresi dolan kayıtların silme kuralları (ADR-0109); süreyi ve zamanı platform yürütür. */
@Configuration(proxyBeanMethods = false)
class RetentionConfiguration {

    /** Yalnızca sonuçlanmış rezervasyon; koruma satırı ({@code booking_hold}) onunla birlikte gider. */
    @Bean
    RetentionRule bookingRetention() {
        return new RetentionRule("booking", RetentionPeriod.BUSINESS_RECORD, """
                with expired as (
                    select id, hold_id from booking
                     where id < :idBefore and updated_at < :before
                       and status in ('CONFIRMED', 'FAILED', 'EXPIRED', 'CANCELLED')
                     order by id limit :batch),
                holds as (delete from booking_hold where hold_id in (select hold_id from expired))
                delete from booking where id < :idBefore and id in (select id from expired)""");
    }
}
