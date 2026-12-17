package com.reservation.platform.i18n;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.web.servlet.DispatcherServlet;
import org.springframework.web.servlet.LocaleResolver;

/**
 * Dil seçimi (ADR-0017), beş projeye birden.
 *
 * <p>Spring MVC dil çözücüyü tipiyle değil {@code localeResolver} <b>adıyla</b> arar. Spring Boot'un kendi çözücüsü de
 * bu adla ve "yoksa" koşuluyla tanımlıdır; bizimki ondan önce kaydolur ({@code before}), Boot'unki geri çekilir.
 * Boot'un {@code spring.web.locale} ayarı bu yüzden etkisizdir; yerine {@code reservation.i18n.*} kullanılır.
 */
@AutoConfiguration(beforeName = "org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@EnableConfigurationProperties(I18nProperties.class)
public final class ReservationI18nAutoConfiguration {

    @Bean(DispatcherServlet.LOCALE_RESOLVER_BEAN_NAME)
    @ConditionalOnMissingBean(name = DispatcherServlet.LOCALE_RESOLVER_BEAN_NAME)
    LocaleResolver localeResolver(I18nProperties properties) {
        return new ReservationLocaleResolver(properties);
    }
}
