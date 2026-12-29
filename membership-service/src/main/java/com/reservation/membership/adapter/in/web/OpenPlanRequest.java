package com.reservation.membership.adapter.in.web;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** {@code POST /api/v1/plans} gövdesi: planın adı ve 1. sürümünün koşulları. Ad sonradan değişmez. */
record OpenPlanRequest(
        @NotBlank @Size(max = 100) String name,
        @NotNull @Valid PlanTermsRequest terms) {}
