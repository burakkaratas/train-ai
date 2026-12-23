package com.reservation.saga.application.port.out;

import com.reservation.saga.domain.Command;
import com.reservation.saga.domain.Saga;
import java.time.Instant;

/** Komutların yayını (ADR-0076): saga'yı yazan işlemin içinde, outbox üzerinden (ADR-0075). */
public interface SagaCommands {

    void send(Saga saga, Command command, Instant issuedAt);
}
