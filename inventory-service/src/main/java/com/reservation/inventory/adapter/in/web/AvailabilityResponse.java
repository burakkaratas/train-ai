package com.reservation.inventory.adapter.in.web;

import com.reservation.inventory.application.port.in.QuantityHoldCommands.Availability;

/**
 * Ayakta bölümün kapasitesi ve şu anki boş yeri (ADR-0040).
 *
 * @param available kapasite − satılan − tutulan
 */
record AvailabilityResponse(String section, int capacity, int available) {

    static AvailabilityResponse from(Availability availability) {
        return new AvailabilityResponse(
                availability.section().value(), availability.capacity(), availability.available());
    }
}
