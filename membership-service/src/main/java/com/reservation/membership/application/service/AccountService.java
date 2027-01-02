package com.reservation.membership.application.service;

import com.reservation.membership.application.port.in.AccountCommands;
import com.reservation.membership.application.port.in.AccountDeletions;
import com.reservation.membership.application.port.in.AccountQueries;
import com.reservation.membership.application.port.in.MembershipProgress;
import com.reservation.membership.application.port.out.AccountDeletionRepository;
import com.reservation.membership.application.port.out.Accounts;
import com.reservation.membership.domain.Account;
import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.BusinessException.Reason;
import com.reservation.platform.security.Roles;
import java.time.Clock;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;

/**
 * Hesap silme ve kişisel veri (ADR-0108). Silme üç yerde olur (üyelikler, Keycloak, isteğin kendisi) ve tek işlem olamaz;
 * her parçası tekrarlanabilir, yarıda kalan istek baştan yürütülür.
 */
@Service
@EnableConfigurationProperties(AccountDeletionProperties.class)
class AccountService implements AccountCommands, AccountQueries, AccountDeletions {

    static final int BATCH = 50;

    private static final Logger LOG = LoggerFactory.getLogger(AccountService.class);

    private final AccountDeletionRepository deletions;
    private final Accounts accounts;
    private final MembershipProgress memberships;
    private final AccountDeletionProperties properties;
    private final TransactionOperations transactions;
    private final Clock clock;

    AccountService(
            AccountDeletionRepository deletions,
            Accounts accounts,
            MembershipProgress memberships,
            AccountDeletionProperties properties,
            TransactionOperations transactions,
            Clock clock) {
        this.deletions = deletions;
        this.accounts = accounts;
        this.memberships = memberships;
        this.properties = properties;
        this.transactions = transactions;
        this.clock = clock;
    }

    @Override
    public void requestDeletion(UUID customerId, Set<String> roles) {
        if (roles.contains(Roles.PROVIDER) || roles.contains(Roles.ADMIN)) {
            throw new BusinessException(Reason.CONFLICT, "MBR-BUS-0010");
        }
        transactions.executeWithoutResult(_ -> {
            deletions.lock(customerId);
            deletions.request(customerId, clock.instant());
        });
    }

    @Override
    public Account get(UUID customerId) {
        return accounts.find(customerId).orElseThrow(() -> new BusinessException(Reason.NOT_FOUND, "MBR-BUS-0012"));
    }

    @Override
    public int processDue() {
        int completed = 0;
        for (UUID customerId : deletions.findDue(clock.instant(), BATCH)) {
            if (finished(customerId)) {
                completed++;
            }
        }
        return completed;
    }

    /** Biri düşerse öbürleri beklemez. */
    private boolean finished(UUID customerId) {
        Instant retryAt = clock.instant().plus(properties.retryAfter());
        try {
            if (!memberships.closeAll(customerId)) {
                deletions.postpone(customerId, retryAt);
                return false;
            }
            accounts.delete(customerId);
            deletions.complete(customerId, clock.instant());
            return true;
        } catch (RuntimeException failure) {
            LOG.atWarn()
                    .addKeyValue("user.id", customerId)
                    .setCause(failure)
                    .log("Account could not be deleted, will be retried");
            deletions.postpone(customerId, retryAt);
            return false;
        }
    }
}
