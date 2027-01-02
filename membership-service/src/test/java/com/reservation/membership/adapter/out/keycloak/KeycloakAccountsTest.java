package com.reservation.membership.adapter.out.keycloak;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.reservation.membership.adapter.out.keycloak.KeycloakUsersClient.User;
import com.reservation.membership.domain.Account;
import com.reservation.platform.error.ApiCallException;
import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.RemoteError;
import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Keycloak'ın yanıtından hesaba (ADR-0108): yalnızca 404 "hesap yok"tur; öbür hatada silme bitmiş sayılmaz. */
class KeycloakAccountsTest {

    private static final UUID CUSTOMER = UUID.randomUUID();

    final KeycloakUsersClient users = mock(KeycloakUsersClient.class);
    final KeycloakAccounts accounts = new KeycloakAccounts(users);

    @Test
    void theAccountCarriesTheUsersData() {
        User user = new User(
                "ayse@reservation.test",
                "Ayşe",
                "Yılmaz",
                1_000L,
                Map.of("locale", List.of("tr"), "terms_and_conditions", List.of("2")));
        when(users.user(CUSTOMER)).thenReturn(user);

        assertThat(accounts.find(CUSTOMER))
                .contains(new Account(
                        "ayse@reservation.test",
                        "Ayşe",
                        "Yılmaz",
                        "tr",
                        Instant.ofEpochSecond(1),
                        Instant.ofEpochSecond(2)));
        assertThat(user).hasToString("User[***]");
    }

    @Test
    void missingFieldsStayEmpty() {
        when(users.user(CUSTOMER)).thenReturn(new User(null, null, null, null, null));
        assertThat(accounts.find(CUSTOMER)).contains(new Account(null, null, null, null, null, null));

        when(users.user(CUSTOMER)).thenReturn(new User(null, null, null, null, Map.of("locale", List.of())));
        assertThat(accounts.find(CUSTOMER)).contains(new Account(null, null, null, null, null, null));
    }

    @Test
    void aMissingUserIsAlreadyDeleted() {
        when(users.user(CUSTOMER)).thenThrow(rejected(404));
        doThrow(rejected(404)).when(users).delete(CUSTOMER);

        assertThat(accounts.find(CUSTOMER)).isEmpty();
        assertThatCode(() -> accounts.delete(CUSTOMER)).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(ints = {401, 403, 500, 503})
    void anyOtherRejectionIsAnError(int status) {
        when(users.user(CUSTOMER)).thenThrow(rejected(status));
        doThrow(rejected(status)).when(users).delete(CUSTOMER);

        assertThatThrownBy(() -> accounts.find(CUSTOMER)).isInstanceOf(ApiCallException.class);
        assertThatThrownBy(() -> accounts.delete(CUSTOMER)).isInstanceOf(ApiCallException.class);
    }

    @Test
    void anUnreachableKeycloakIsAnError() {
        doThrow(new ApiCallException(PlatformErrorCodes.DOWNSTREAM_UNREACHABLE, new IOException("refused")))
                .when(users)
                .delete(CUSTOMER);

        assertThatThrownBy(() -> accounts.delete(CUSTOMER)).isInstanceOf(ApiCallException.class);
    }

    private static ApiCallException rejected(int status) {
        return new ApiCallException(
                PlatformErrorCodes.DOWNSTREAM_REJECTED, new RemoteError("keycloak", status, null, null));
    }
}
