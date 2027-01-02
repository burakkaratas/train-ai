package com.reservation.membership.adapter.in.web;

import com.reservation.membership.domain.Account;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/** Kullanıcının kişisel verisi; yalnızca kendisine. */
record AccountResponse(
        @Nullable String email,
        @Nullable String firstName,
        @Nullable String lastName,

        @Schema(description = "Kullanıcının seçtiği dil", example = "tr") @Nullable
        String locale,

        @Nullable Instant registeredAt,

        @Schema(description = "Kayıtta koşulların kabul edildiği an; kabul istenmeden açılmış hesapta yok") @Nullable
        Instant termsAcceptedAt) {

    static AccountResponse from(Account account) {
        return new AccountResponse(
                account.email(),
                account.firstName(),
                account.lastName(),
                account.locale(),
                account.registeredAt(),
                account.termsAcceptedAt());
    }

    @Override
    public String toString() {
        return "AccountResponse[***]";
    }
}
