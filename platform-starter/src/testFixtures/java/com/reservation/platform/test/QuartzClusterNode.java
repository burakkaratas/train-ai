package com.reservation.platform.test;

import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceTransactionManagerAutoConfiguration;
import org.springframework.boot.quartz.autoconfigure.QuartzAutoConfiguration;
import org.springframework.boot.test.context.TestConfiguration;

/**
 * {@link AbstractQuartzClusterIT}'in bir düğümü: yalnızca veritabanı ve Quartz, platformun ayarlarıyla. Tabloları
 * servisin kendi test bağlamı açmıştır (Flyway, ADR-0023). {@code @TestConfiguration}: bileşen taramasına girmez.
 */
@TestConfiguration(proxyBeanMethods = false)
@ImportAutoConfiguration({
    DataSourceAutoConfiguration.class,
    DataSourceTransactionManagerAutoConfiguration.class,
    QuartzAutoConfiguration.class
})
public class QuartzClusterNode {}
