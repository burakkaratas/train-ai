package com.reservation.inventory.adapter.out.persistence;

import com.reservation.platform.retention.RetentionPeriod;
import com.reservation.platform.retention.RetentionRule;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Saklama süresi dolan kayıtların silme kuralları (ADR-0109); süreyi ve zamanı platform yürütür. */
@Configuration(proxyBeanMethods = false)
class RetentionConfiguration {

    /** Satış; geri alındıysa süre o andan. Slotun satışa bağı boşalır, slot satılmış kalır. */
    @Bean
    RetentionRule saleRetention() {
        return new RetentionRule("sale", RetentionPeriod.BUSINESS_RECORD, """
                with expired as (
                    select hold_id from sale
                     where hold_id < :idBefore and greatest(sold_at, released_at) < :before
                     order by hold_id limit :batch),
                slots as (update event_slot set sale_id = null where sale_id in (select hold_id from expired))
                delete from sale where hold_id in (select hold_id from expired)""");
    }

    /** Satılmış ve dönemi bitmiş kiralama aralığı. Etkinliğin aralığı ve süresi olan tutma kalır. */
    @Bean
    RetentionRule rentalRetention() {
        return new RetentionRule("resource_occupancy", RetentionPeriod.BUSINESS_RECORD, """
                delete from resource_occupancy where id in (
                    select id from resource_occupancy
                     where id < :idBefore and hold_id is not null and expires_at is null and upper(booked) < :before
                     order by id limit :batch)""");
    }

    /** Rezervasyonun yerel kopyası (ADR-0074); artık yazılmıyor, eski satırları müşteri kimliği taşır. */
    @Bean
    RetentionRule bookingAllocationRetention() {
        return new RetentionRule("booking_allocation", RetentionPeriod.BUSINESS_RECORD, """
                delete from booking_allocation where booking_id in (
                    select booking_id from booking_allocation
                     where booking_id < :idBefore and recorded_at < :before
                     order by booking_id limit :batch)""");
    }

    /** Üyeliğin yerel kopyası (ADR-0105). */
    @Bean
    RetentionRule membershipCopyRetention() {
        return new RetentionRule("membership", RetentionPeriod.BUSINESS_RECORD, """
                delete from membership where id in (
                    select id from membership
                     where id < :idBefore and valid_until < :before
                     order by id limit :batch)""");
    }
}
