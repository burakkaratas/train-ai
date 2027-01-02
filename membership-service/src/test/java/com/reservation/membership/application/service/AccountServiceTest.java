package com.reservation.membership.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.reservation.membership.application.port.in.MembershipProgress;
import com.reservation.membership.application.port.out.AccountDeletionRepository;
import com.reservation.membership.application.port.out.Accounts;
import com.reservation.membership.domain.Account;
import com.reservation.platform.error.BusinessException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.transaction.support.TransactionOperations;

class AccountServiceTest {

    static final Instant NOW = Instant.parse("2027-01-02T10:00:00Z");
    static final Instant RETRY = NOW.plusSeconds(60);
    static final UUID AYSE = UUID.randomUUID();
    static final UUID MEHMET = UUID.randomUUID();

    final AccountDeletionRepository deletions = mock(AccountDeletionRepository.class);
    final Accounts accounts = mock(Accounts.class);
    final MembershipProgress memberships = mock(MembershipProgress.class);
    final AccountService service = new AccountService(
            deletions,
            accounts,
            memberships,
            new AccountDeletionProperties(Duration.ofMinutes(1)),
            TransactionOperations.withoutTransaction(),
            Clock.fixed(NOW, ZoneOffset.UTC));

    /** İstek kilidin içinde yazılır; silme o anda yapılmaz. */
    @Test
    void aRequestIsStoredUnderTheLock() {
        service.requestDeletion(AYSE, Set.of("CUSTOMER"));

        var order = inOrder(deletions);
        order.verify(deletions).lock(AYSE);
        order.verify(deletions).request(AYSE, NOW);
        verifyNoInteractions(accounts, memberships);
    }

    @ParameterizedTest
    @ValueSource(strings = {"PROVIDER", "ADMIN"})
    void aProviderOrAnAdministratorIsRefused(String role) {
        assertThatThrownBy(() -> service.requestDeletion(AYSE, Set.of("CUSTOMER", role)))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        refused -> assertThat(refused.code()).isEqualTo("MBR-BUS-0010"));
        verifyNoInteractions(deletions);
    }

    /** Önce üyelikler, sonra kullanıcı: tersinde yarıda kalan silme, sahibi olmayan açık üyelik bırakırdı. */
    @Test
    void membershipsCloseBeforeTheUserIsDeleted() {
        when(deletions.findDue(NOW, AccountService.BATCH)).thenReturn(List.of(AYSE));
        when(memberships.closeAll(AYSE)).thenReturn(true);

        assertThat(service.processDue()).isEqualTo(1);

        var order = inOrder(memberships, accounts, deletions);
        order.verify(memberships).closeAll(AYSE);
        order.verify(accounts).delete(AYSE);
        order.verify(deletions).complete(AYSE, NOW);
        verify(deletions, never()).postpone(any(), any());
    }

    @Test
    void anOpenMembershipPostponesTheDeletion() {
        when(deletions.findDue(NOW, AccountService.BATCH)).thenReturn(List.of(AYSE));

        assertThat(service.processDue()).isZero();

        verify(deletions).postpone(AYSE, RETRY);
        verifyNoInteractions(accounts);
    }

    /** Keycloak'a ulaşılamadı: istek bitmiş sayılmaz, sıradaki müşteri beklemez. */
    @Test
    void aFailureIsRetriedAndDoesNotStopTheOthers() {
        when(deletions.findDue(NOW, AccountService.BATCH)).thenReturn(List.of(AYSE, MEHMET));
        when(memberships.closeAll(any())).thenReturn(true);
        doThrow(new IllegalStateException("x")).when(accounts).delete(AYSE);

        assertThat(service.processDue()).isEqualTo(1);

        verify(deletions).postpone(AYSE, RETRY);
        verify(deletions, never()).complete(AYSE, NOW);
        verify(deletions).complete(MEHMET, NOW);
    }

    @Test
    void theAccountIsReadUntilItIsDeleted() {
        var account = new Account("ayse@example.test", "Ayşe", "Yılmaz", "tr", NOW, NOW);
        when(accounts.find(AYSE)).thenReturn(Optional.of(account));
        when(accounts.find(MEHMET)).thenReturn(Optional.empty());

        assertThat(service.get(AYSE)).isEqualTo(account);
        assertThat(account).hasToString("Account[***]");
        assertThatThrownBy(() -> service.get(MEHMET))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        missing -> assertThat(missing.code()).isEqualTo("MBR-BUS-0012"));
    }
}
