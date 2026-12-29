/**
 * Ödeme komutları Kafka'dan, Avro ile: saga'nınki {@code payment.commands} (ADR-0076), membership'inki
 * {@code membership-payment.commands} (ADR-0104); şemalar üreticilerinde. Dinleyici komutu domain'in kavramına çevirir, giriş portunu çağırır.
 */
@NullMarked
package com.reservation.payment.adapter.in.messaging;

import org.jspecify.annotations.NullMarked;
