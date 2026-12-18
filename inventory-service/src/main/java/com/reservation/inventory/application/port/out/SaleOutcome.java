package com.reservation.inventory.application.port.out;

/** Bir satış yazmasının sonucu (ADR-0042). Depo exception fırlatmaz; use case sonuca göre karar verir. */
public enum SaleOutcome {
    /** Satış yazıldı. */
    SOLD,
    /**
     * Bu tutma zaten satılmış: aynı tutmanın başka bir onayı önce bitti. Hiçbir şey yazılmadı; use case var olan satışı
     * okur ve onu döner (tekrarlanan onay aynı sonucu verir).
     */
    ALREADY_SOLD,
    /**
     * Tutmanın yerleri artık satılamıyor: slot başkasına satıldı, havuzda yer kalmadı ya da aralık tutmasının süresi
     * doldu. Hiçbir şey yazılmadı (yazılanlar geri alındı).
     */
    LOST
}
