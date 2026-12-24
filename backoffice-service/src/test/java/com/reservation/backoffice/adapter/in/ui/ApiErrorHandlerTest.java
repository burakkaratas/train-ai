package com.reservation.backoffice.adapter.in.ui;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.platform.error.ApiCallException;
import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.RemoteError;
import org.junit.jupiter.api.Test;

/** Bildirimin metni: servisin reddi kendi koduyla, ulaşılamama kısa, başka hata ayrıntısız. */
class ApiErrorHandlerTest {

    @Test
    void aRejectionShowsTheServicesCodeAndDetail() {
        var rejected = new ApiCallException(
                PlatformErrorCodes.DOWNSTREAM_REJECTED,
                new RemoteError("gateway", 409, "PLT-BUS-0003", "Kayıt bu arada değişti"));

        assertThat(ApiErrorHandler.Handler.message(new IllegalStateException("sarılı", rejected)))
                .isEqualTo("PLT-BUS-0003: Kayıt bu arada değişti");
    }

    @Test
    void aRejectionWithoutDetailStillShowsTheCode() {
        var rejected = new ApiCallException(
                PlatformErrorCodes.DOWNSTREAM_REJECTED, new RemoteError("gateway", 403, "PLT-SEC-0002", null));

        assertThat(ApiErrorHandler.Handler.message(rejected)).isEqualTo("PLT-SEC-0002: ");
    }

    @Test
    void anUnreachableServiceSaysTryAgain() {
        var unreachable = new ApiCallException(PlatformErrorCodes.DOWNSTREAM_UNREACHABLE, new IllegalStateException());

        assertThat(ApiErrorHandler.Handler.message(unreachable))
                .startsWith(PlatformErrorCodes.DOWNSTREAM_UNREACHABLE + ":")
                .contains("yeniden deneyin");
    }

    @Test
    void anythingElseHidesItsDetail() {
        assertThat(ApiErrorHandler.Handler.message(new IllegalStateException("iç ayrıntı")))
                .isEqualTo("Beklenmeyen hata");
    }
}
