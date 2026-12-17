/**
 * Hata modeli (ADR-0016): projede fırlatılabilen dört exception tipi.
 *
 * <p>Bu paket düz Java'dır; Spring'e bağlı değildir. Bu yüzden domain katmanı da bu tipleri fırlatabilir (ADR-0010'daki
 * "domain çerçeve bilmez" kuralı korunur). HTTP'ye çeviri {@code com.reservation.platform.error.web} paketindedir.
 */
@NullMarked
package com.reservation.platform.error;

import org.jspecify.annotations.NullMarked;
