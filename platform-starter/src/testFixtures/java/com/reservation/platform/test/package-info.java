/**
 * Servislerin testlerinde kullanılan ortak yardımcılar (ADR-0013). {@code java-test-fixtures} ile ayrı bir jar olur;
 * servisler {@code integrationTestImplementation(testFixtures(...))} ile alır, üretim koduna girmez.
 */
@NullMarked
package com.reservation.platform.test;

import org.jspecify.annotations.NullMarked;
