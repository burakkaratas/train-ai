package com.reservation.inventory;

import com.reservation.inventory.application.port.out.QuantityHoldStore;
import com.reservation.inventory.application.port.out.SlotHoldStore;
import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.HoldId;
import com.reservation.inventory.domain.QuantityHold;
import com.reservation.inventory.domain.SectionCode;
import com.reservation.inventory.domain.SlotHold;
import com.reservation.inventory.domain.SlotId;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.SQLException;
import java.util.Collection;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Tutma depoları (Redis) çağrılırken veritabanı bağlantısı tutuluyor mu (ADR-0033)? Her {@link SlotHoldStore} ve
 * {@link QuantityHoldStore} bean'ini (ADR-0040) sarar; her çağrıda açık bir işlem olup olmadığını ve havuzdaki kullanımda
 * bağlantı sayısını kaydeder.
 *
 * <p>Redis kapalıyken her komut 1 saniye bekler. O sırada bağlantı tutulursa havuzun hepsi park eder, servisin veritabanına
 * giden her isteği takılır: yük testinde Redis'e giden istek sayısı havuz boyutuna eşitti.
 */
@TestConfiguration(proxyBeanMethods = false)
class SlotHoldStoreWatch {

    private static final AtomicInteger CALLS = new AtomicInteger();
    private static final AtomicInteger MAX_ACTIVE_CONNECTIONS = new AtomicInteger();
    private static final AtomicBoolean TRANSACTION_SEEN = new AtomicBoolean();

    static void reset() {
        CALLS.set(0);
        MAX_ACTIVE_CONNECTIONS.set(0);
        TRANSACTION_SEEN.set(false);
    }

    static int calls() {
        return CALLS.get();
    }

    static int maxActiveConnections() {
        return MAX_ACTIVE_CONNECTIONS.get();
    }

    static boolean transactionSeen() {
        return TRANSACTION_SEEN.get();
    }

    @Bean
    static BeanPostProcessor slotHoldStoreWatcher(ObjectProvider<DataSource> dataSource) {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String beanName) {
                if (bean instanceof SlotHoldStore store) {
                    return new WatchedSlots(store, new Observer(dataSource));
                }
                if (bean instanceof QuantityHoldStore store) {
                    return new WatchedQuantities(store, new Observer(dataSource));
                }
                return bean;
            }
        };
    }

    private record WatchedSlots(SlotHoldStore store, Observer observer) implements SlotHoldStore {

        @Override
        public SlotHoldStore.HoldAttempt hold(SlotHold hold) {
            return observer.observe(() -> store.hold(hold));
        }

        @Override
        public SlotHoldStore.Lookup find(EventId event, HoldId id) {
            return observer.observe(() -> store.find(event, id));
        }

        @Override
        public void release(SlotHold hold) {
            observer.observe(() -> {
                store.release(hold);
                return null;
            });
        }

        @Override
        public void releaseAll(EventId event) {
            observer.observe(() -> {
                store.releaseAll(event);
                return null;
            });
        }

        @Override
        public Optional<Set<SlotId>> heldAmong(EventId event, Collection<SlotId> slots) {
            return observer.observe(() -> store.heldAmong(event, slots));
        }
    }

    private record WatchedQuantities(QuantityHoldStore store, Observer observer) implements QuantityHoldStore {

        @Override
        public QuantityHoldStore.HoldAttempt hold(QuantityHold hold, int limit) {
            return observer.observe(() -> store.hold(hold, limit));
        }

        @Override
        public QuantityHoldStore.Lookup find(EventId event, SectionCode section, HoldId id) {
            return observer.observe(() -> store.find(event, section, id));
        }

        @Override
        public void release(QuantityHold hold) {
            observer.observe(() -> {
                store.release(hold);
                return null;
            });
        }

        @Override
        public void releaseAll(EventId event) {
            observer.observe(() -> {
                store.releaseAll(event);
                return null;
            });
        }

        @Override
        public OptionalInt held(EventId event, SectionCode section) {
            return observer.observe(() -> store.held(event, section));
        }
    }

    private record Observer(ObjectProvider<DataSource> dataSource) {

        <T> T observe(Supplier<T> call) {
            CALLS.incrementAndGet();
            if (TransactionSynchronizationManager.isActualTransactionActive()) {
                TRANSACTION_SEEN.set(true);
            }
            MAX_ACTIVE_CONNECTIONS.accumulateAndGet(activeConnections(), Math::max);
            return call.get();
        }

        private int activeConnections() {
            try {
                return dataSource
                        .getObject()
                        .unwrap(HikariDataSource.class)
                        .getHikariPoolMXBean()
                        .getActiveConnections();
            } catch (SQLException notHikari) {
                throw new IllegalStateException(notHikari);
            }
        }
    }
}
