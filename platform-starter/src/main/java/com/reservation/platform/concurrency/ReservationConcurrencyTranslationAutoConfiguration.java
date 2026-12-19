package com.reservation.platform.concurrency;

import org.springframework.aop.Advisor;
import org.springframework.aop.support.ComposablePointcut;
import org.springframework.aop.support.DefaultPointcutAdvisor;
import org.springframework.aop.support.annotation.AnnotationMatchingPointcut;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Role;
import org.springframework.core.Ordered;
import org.springframework.transaction.annotation.Transactional;

/**
 * Veritabanının eşzamanlılık hatasının çevirisi (ADR-0053), veritabanı olan her serviste: {@code @Transactional}
 * sınıf ya da metot {@link ConcurrencyTranslation} ile sarılır. Gateway'de ({@code spring-tx} yok) devreye girmez.
 *
 * <p>Sıra: transaction advisor'ı ({@code @EnableTransactionManagement}, Spring Boot'ta en düşük öncelik) içte, bu
 * dışta kalır. Böylece commit'te çıkan sürüm hatası da yakalanır. Advisor altyapı rolünde: Spring'in kendi
 * auto-proxy'si ({@code InfrastructureAdvisorAutoProxyCreator}) yalnızca altyapı advisor'larını uygular.
 */
@AutoConfiguration
@ConditionalOnClass(
        name = {
            "org.springframework.dao.ConcurrencyFailureException",
            "org.springframework.transaction.annotation.Transactional"
        })
public final class ReservationConcurrencyTranslationAutoConfiguration {

    /** Transaction advisor'ından ({@link Ordered#LOWEST_PRECEDENCE}) önce: dışta. */
    static final int ORDER = Ordered.LOWEST_PRECEDENCE - 100;

    @Bean
    @Role(BeanDefinition.ROLE_INFRASTRUCTURE)
    static Advisor reservationConcurrencyTranslation() {
        ComposablePointcut transactional = new ComposablePointcut(
                        new AnnotationMatchingPointcut(Transactional.class, true))
                .union(AnnotationMatchingPointcut.forMethodAnnotation(Transactional.class));
        DefaultPointcutAdvisor advisor = new DefaultPointcutAdvisor(transactional, new ConcurrencyTranslation());
        advisor.setOrder(ORDER);
        return advisor;
    }
}
