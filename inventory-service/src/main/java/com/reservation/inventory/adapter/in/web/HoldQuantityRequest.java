package com.reservation.inventory.adapter.in.web;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * Adet tutma isteği. Adet kuralı (1-10) domain'de ({@code QuantityHold}); burada yalnızca biçim.
 *
 * @param quantity ayakta bölümden kaç yer
 */
record HoldQuantityRequest(
        @Schema(description = "Kaç yer, en çok 10", example = "4")
        int quantity) {}
