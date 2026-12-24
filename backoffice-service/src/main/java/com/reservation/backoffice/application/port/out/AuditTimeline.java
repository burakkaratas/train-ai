package com.reservation.backoffice.application.port.out;

import com.reservation.backoffice.application.AuditEntry;
import java.util.List;
import java.util.UUID;

/** Bir hedefin denetim kaydı (ADR-0088), sahip serviste; en yeniden eskiye. */
public interface AuditTimeline {

    List<AuditEntry> ofEvent(UUID eventId);
}
