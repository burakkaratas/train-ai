package com.reservation.payment;

import com.reservation.platform.test.AbstractPostgresIsolationIT;

/** Veritabanı sınırı (ADR-0022): kendi rolü, kendi şeması; başka servisin şemasına erişim yok. */
class PostgresIsolationIT extends AbstractPostgresIsolationIT {}
