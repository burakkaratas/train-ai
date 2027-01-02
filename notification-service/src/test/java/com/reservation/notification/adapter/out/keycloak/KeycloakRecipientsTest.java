package com.reservation.notification.adapter.out.keycloak;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.notification.adapter.out.keycloak.KeycloakUsersClient.User;
import com.reservation.notification.domain.Recipient;
import com.reservation.platform.error.ApiCallException;
import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.RemoteError;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Keycloak'ın yanıtından alıcıya (ADR-0108): yalnızca 404 "hesap yok"tur; öbür hatalar yeniden denensin diye geçer. */
class KeycloakRecipientsTest {

    private static final UUID CUSTOMER = UUID.randomUUID();

    @Test
    void theRecipientCarriesTheAddressAndTheLanguage() {
        User user = new User("john@reservation.test", Map.of("locale", List.of("en")));

        assertThat(new KeycloakRecipients(_ -> user).find(CUSTOMER))
                .contains(new Recipient("john@reservation.test", Locale.ENGLISH));
        assertThat(user.toString()).doesNotContain("john");
    }

    @Test
    void aUserWithoutALanguageGetsTurkish() {
        Recipient turkish = new Recipient("ayse@reservation.test", Locale.forLanguageTag("tr"));

        assertThat(new KeycloakRecipients(_ -> new User("ayse@reservation.test", null)).find(CUSTOMER))
                .contains(turkish);
        assertThat(new KeycloakRecipients(_ -> new User("ayse@reservation.test", Map.of())).find(CUSTOMER))
                .contains(turkish);
    }

    @Test
    void aDeletedAccountOrAMissingAddressHasNoRecipient() {
        assertThat(new KeycloakRecipients(_ -> {
                            throw rejected(404);
                        })
                        .find(CUSTOMER))
                .isEmpty();
        assertThat(new KeycloakRecipients(_ -> new User(null, null)).find(CUSTOMER))
                .isEmpty();
    }

    @ParameterizedTest
    @ValueSource(ints = {401, 403, 500, 503})
    void anyOtherRejectionIsAnError(int status) {
        var recipients = new KeycloakRecipients(_ -> {
            throw rejected(status);
        });

        assertThatThrownBy(() -> recipients.find(CUSTOMER)).isInstanceOf(ApiCallException.class);
    }

    @Test
    void anUnreachableKeycloakIsAnError() {
        var recipients = new KeycloakRecipients(_ -> {
            throw new ApiCallException(PlatformErrorCodes.DOWNSTREAM_UNREACHABLE, new java.io.IOException("refused"));
        });

        assertThatThrownBy(() -> recipients.find(CUSTOMER)).isInstanceOf(ApiCallException.class);
    }

    private static ApiCallException rejected(int status) {
        return new ApiCallException(
                PlatformErrorCodes.DOWNSTREAM_REJECTED, new RemoteError("keycloak", status, null, null));
    }
}
