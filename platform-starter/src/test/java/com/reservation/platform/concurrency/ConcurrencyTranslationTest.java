package com.reservation.platform.concurrency;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.BusinessException.Reason;
import com.reservation.platform.error.PlatformErrorCodes;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.aop.Advisor;
import org.springframework.aop.support.AopUtils;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.transaction.autoconfigure.TransactionAutoConfiguration;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.SimpleTransactionStatus;

/**
 * Eşzamanlılık hatası transaction sınırında çevrilir (ADR-0053). Transaction yöneticisi sahte: commit'te sürüm hatası
 * atar, JPA'nın {@code @Version} kontrolünün metot döndükten sonra yaptığı gibi. Gerçek veritabanıyla
 * {@code ConditionalRequestIT} ve inventory'nin {@code EventConcurrencyIT}'i.
 */
class ConcurrencyTranslationTest {

    private final ApplicationContextRunner context = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    TransactionAutoConfiguration.class, ReservationConcurrencyTranslationAutoConfiguration.class))
            .withBean(PlatformTransactionManager.class, FailingCommit::new)
            .withBean(Holds.class)
            .withBean(Plain.class);

    /** Commit'te çıkan hata da yakalanır: advisor transaction'ın dışında. Sıra ters olsaydı 500 olurdu. */
    @Test
    void aVersionConflictAtCommitIsAConflict() {
        context.run(started -> assertConflict(() -> started.getBean(Holds.class).release()));
    }

    @Test
    void aLockThatCannotBeTakenIsAConflict() {
        context.run(started -> assertConflict(() -> started.getBean(Holds.class).lock()));
    }

    @Test
    void onlyTransactionalBeansAreWrapped() {
        context.run(started -> {
            assertThat(AopUtils.isAopProxy(started.getBean(Holds.class))).isTrue();
            assertThat(AopUtils.isAopProxy(started.getBean(Plain.class))).isFalse();
        });
    }

    /** Gateway'in veritabanı yok: {@code spring-tx} olmadan advisor da yok. */
    @Test
    void withoutTransactionsThereIsNothingToTranslate() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(ReservationConcurrencyTranslationAutoConfiguration.class))
                .withClassLoader(new FilteredClassLoader(Transactional.class))
                .run(started -> assertThat(started).doesNotHaveBean(Advisor.class));
    }

    private static void assertConflict(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BusinessException.class, conflict -> {
            assertThat(conflict.reason()).isEqualTo(Reason.CONFLICT);
            assertThat(conflict.code()).isEqualTo(PlatformErrorCodes.CONCURRENT_MODIFICATION);
        });
    }

    @Transactional
    static class Holds {

        /** Metot başarıyla döner; hata commit'te çıkar. */
        public void release() {}

        public void lock() {
            throw new CannotAcquireLockException("could not obtain lock on row");
        }
    }

    static class Plain {}

    /** Her commit'te sürüm hatası atan transaction yöneticisi; {@code lock()} commit'e varmadan geri alır. */
    static final class FailingCommit implements PlatformTransactionManager {

        @Override
        public TransactionStatus getTransaction(@Nullable TransactionDefinition definition) {
            return new SimpleTransactionStatus();
        }

        @Override
        public void commit(TransactionStatus status) {
            throw new OptimisticLockingFailureException("row was updated by another transaction");
        }

        @Override
        public void rollback(TransactionStatus status) {}
    }
}
