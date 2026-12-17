package com.reservation.inventory.application.port.in;

import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.HoldId;
import com.reservation.inventory.domain.QuantityHold;
import com.reservation.inventory.domain.Requester;
import com.reservation.inventory.domain.SectionCode;

/** Giriş portu: ayakta bölümden adet tutma, bırakma ve boş yer (ADR-0040). */
public interface QuantityHoldCommands {

    /**
     * Bölümün havuzundan {@code quantity} yeri birkaç dakikalığına tutar ya da hiçbirini.
     *
     * <ul>
     *   <li>Etkinlik görünmüyorsa 404 ({@code INV-BUS-0001}); yayında değilse ({@code INV-BUS-0009}) ya da başladıysa
     *       ({@code INV-BUS-0010}) 409.
     *   <li>Adet 1 ile 10 arasında değilse 400 ({@code INV-VAL-0032}); etkinlikte böyle bir bölüm yoksa 400
     *       ({@code INV-VAL-0013}); bölüm numaralıysa 409 ({@code INV-BUS-0016}: slot seçilerek tutulur).
     *   <li>Yeterli boş yer yoksa 409 ({@code INV-BUS-0017}), hiçbiri tutulmaz.
     * </ul>
     */
    QuantityHold hold(EventId event, SectionCode section, int quantity, Requester requester);

    /**
     * Tutmayı bırakır. Tutma yoksa, süresi dolduysa ya da başkasınınsa 404 ({@code INV-BUS-0012}). Redis'e
     * ulaşılamıyor ve tabloda da yoksa 500 ({@code INV-SYS-0001}).
     */
    void release(EventId event, SectionCode section, HoldId id, Requester requester);

    /**
     * Bölümün kapasitesi ve şu anki boş yeri. Redis'e ulaşılamazsa Redis'teki tutmalar sayılmaz: boş yer olduğundan
     * fazla görünebilir; tutmaya çalışan yine 409 alır. Hatalar {@link #hold} ile aynı (etkinlik, bölüm).
     */
    Availability availability(EventId event, SectionCode section, Requester requester);

    record Availability(SectionCode section, int capacity, int available) {}
}
