package com.reservation.membership.adapter.out.persistence;

import com.reservation.platform.retention.RetentionPeriod;
import com.reservation.platform.retention.RetentionRule;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Saklama süresi dolan kayıtların silme kuralları (ADR-0109); süreyi ve zamanı platform yürütür. */
@Configuration(proxyBeanMethods = false)
class RetentionConfiguration {

    /** Yalnızca kapanmış üyelik. Olayı sıkıştırılmış topic'te {@code customerId} ile durur: silme mesajı onu da götürür. */
    @Bean
    RetentionRule membershipRetention() {
        return RetentionRule.withTombstones("membership", RetentionPeriod.BUSINESS_RECORD, """
                delete from membership where id in (
                    select id from membership
                     where id < :idBefore and updated_at < :before and status in ('EXPIRED', 'CANCELED')
                     order by id limit :batch)""", "membership.events");
    }

    /** Tamamlanmış silme isteği. Anahtarı Keycloak'ın kimliği, zamana göre sıralı değil; tablo küçük, taranır. */
    @Bean
    RetentionRule accountDeletionRetention() {
        return new RetentionRule("account_deletion", RetentionPeriod.DELETION_REQUEST, """
                delete from account_deletion where customer_id in (
                    select customer_id from account_deletion where completed_at < :before limit :batch)""");
    }
}
