package com.ticketing.notification;

import com.ticketing.platform.test.AbstractPostgresIsolationIT;

/** Veritabanı sınırı (ADR-0022): kendi rolü, kendi şeması; başka servisin şemasına erişim yok. */
class PostgresIsolationIT extends AbstractPostgresIsolationIT {}
