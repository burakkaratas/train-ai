/**
 * Giden adapter'lar (ADR-0010): çıkış portlarının gerçekleştirimleri.
 *
 * <p>Alt paketler teknolojiye göre ayrılır: {@code persistence} (JPA, ADR-0024), {@code redis} (ADR-0032), {@code client} (step-05), {@code messaging} (step-08).
 */
@NullMarked
package com.reservation.inventory.adapter.out;

import org.jspecify.annotations.NullMarked;
