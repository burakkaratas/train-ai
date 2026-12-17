package com.reservation.inventory.adapter.in.web;

import jakarta.validation.constraints.NotNull;
import java.time.Instant;

/** {@code POST /api/v1/events/{id}/reschedule} gövdesi. */
record RescheduleEventRequest(@NotNull Instant startsAt) {}
