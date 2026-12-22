/**
 * Transactional Outbox (ADR-0075): olay, durumu değiştiren işlemle aynı işlemde {@code outbox_event} tablosuna yazılır
 * ({@link Outbox}); yayınlayıcı ({@link OutboxRelay}) commit'ten sonra Kafka'ya gönderir. İşlem geri alınırsa olay yoktur;
 * commit edildiyse broker kapalıyken de, uygulama gönderemeden çökerse de kaybolmaz. Teslim en az bir kez: tüketici
 * tekrarı olayın kimliğiyle ya da durum makinesiyle ayırır.
 */
@NullMarked
package com.reservation.platform.outbox;

import org.jspecify.annotations.NullMarked;
