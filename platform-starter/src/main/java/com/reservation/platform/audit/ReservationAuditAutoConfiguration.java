package com.reservation.platform.audit;

import org.springframework.aop.Advisor;
import org.springframework.aop.support.DefaultPointcutAdvisor;
import org.springframework.aop.support.annotation.AnnotationMatchingPointcut;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Role;
import org.springframework.core.Ordered;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.util.function.SingletonSupplier;
import tools.jackson.databind.json.JsonMapper;

/**
 * Denetim kaydı (ADR-0088), veritabanı olan her serviste: {@link Audited} metot {@link AuditInterceptor} ile sarılır.
 * Tablo platformun göçüyle gelir ({@code V5__create_audit_event.sql}). Şeması olmayan projede (gateway, reporting)
 * devreye girmez; orada {@link Audited} bir use case de yoktur.
 *
 * <p>Sıra: eşzamanlılık çevirisi ({@code LOWEST_PRECEDENCE - 100}) dışta, transaction advisor'ı
 * ({@code LOWEST_PRECEDENCE}) içte, bu ikisinin arasında. Transaction'ı bu katman açtığı için use case'in kendi
 * transaction katmanı ona katılır; commit burada olur. Advisor altyapı rolünde, eşzamanlılık çevirisininki gibi.
 */
@AutoConfiguration
@ConditionalOnClass(
        name = {
            "org.springframework.jdbc.core.simple.JdbcClient",
            "org.springframework.transaction.annotation.Transactional"
        })
@ConditionalOnProperty("reservation.persistence.schema")
public final class ReservationAuditAutoConfiguration {

    /** Eşzamanlılık çevirisinden sonra, transaction advisor'ından önce. */
    static final int ORDER = Ordered.LOWEST_PRECEDENCE - 50;

    @Bean
    @Role(BeanDefinition.ROLE_INFRASTRUCTURE)
    static Advisor reservationAudit(
            ObjectProvider<PlatformTransactionManager> transactions,
            ObjectProvider<JdbcClient> jdbc,
            ObjectProvider<JsonMapper> json) {
        var interceptor = new AuditInterceptor(
                transactions::getObject, SingletonSupplier.of(() -> new AuditLog(jdbc.getObject())), json::getObject);
        var advisor =
                new DefaultPointcutAdvisor(new AnnotationMatchingPointcut(null, Audited.class, true), interceptor);
        advisor.setOrder(ORDER);
        return advisor;
    }

    /**
     * Kaydın okunması (ADR-0089): yöneticinin zaman çizelgesi. Yalnızca web uygulamasında; Spring MVC'yi servis getirir.
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    @ConditionalOnClass(name = "org.springframework.web.servlet.DispatcherServlet")
    static class AuditReadConfiguration {

        @Bean
        AuditEventController reservationAuditEventController(JdbcClient jdbc, JsonMapper json) {
            return new AuditEventController(new AuditEvents(jdbc), json);
        }
    }
}
