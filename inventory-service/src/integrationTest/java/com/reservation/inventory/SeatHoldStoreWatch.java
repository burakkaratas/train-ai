package com.reservation.inventory;

import com.reservation.inventory.application.port.out.SeatHoldStore;
import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.HoldId;
import com.reservation.inventory.domain.SeatHold;
import com.reservation.inventory.domain.SeatId;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.SQLException;
import java.util.Collection;
import java.util.Optional;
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
 * Koltuk deposu (Redis) çağrılırken veritabanı bağlantısı tutuluyor mu (ADR-0033)? Her {@link SeatHoldStore} bean'ini
 * sarar; her çağrıda açık bir işlem olup olmadığını ve havuzdaki kullanımda bağlantı sayısını kaydeder.
 *
 * <p>Redis kapalıyken her komut 1 saniye bekler. O sırada bağlantı tutulursa havuzun hepsi park eder, servisin veritabanına
 * giden her isteği takılır: yük testinde Redis'e giden istek sayısı havuz boyutuna eşitti.
 */
@TestConfiguration(proxyBeanMethods = false)
class SeatHoldStoreWatch {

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
    static BeanPostProcessor seatHoldStoreWatcher(ObjectProvider<DataSource> dataSource) {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String beanName) {
                return bean instanceof SeatHoldStore store ? new Watched(store, dataSource) : bean;
            }
        };
    }

    private record Watched(SeatHoldStore store, ObjectProvider<DataSource> dataSource) implements SeatHoldStore {

        @Override
        public HoldAttempt hold(SeatHold hold) {
            return observe(() -> store.hold(hold));
        }

        @Override
        public Lookup find(EventId event, HoldId id) {
            return observe(() -> store.find(event, id));
        }

        @Override
        public void release(SeatHold hold) {
            observe(() -> {
                store.release(hold);
                return null;
            });
        }

        @Override
        public Optional<Set<SeatId>> heldAmong(EventId event, Collection<SeatId> seats) {
            return observe(() -> store.heldAmong(event, seats));
        }

        private <T> T observe(Supplier<T> call) {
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
