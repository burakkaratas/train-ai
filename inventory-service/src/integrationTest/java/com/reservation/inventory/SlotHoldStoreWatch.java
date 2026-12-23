package com.reservation.inventory;

import com.reservation.inventory.application.port.out.QuantityHoldStore;
import com.reservation.inventory.application.port.out.SlotHoldStore;
import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.HoldId;
import com.reservation.inventory.domain.QuantityHold;
import com.reservation.inventory.domain.SectionCode;
import com.reservation.inventory.domain.SlotHold;
import com.reservation.inventory.domain.SlotId;
import java.util.Collection;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Tutma depoları (Redis) çağrılırken veritabanı bağlantısı tutuluyor mu (ADR-0033)? Her {@link SlotHoldStore} ve
 * {@link QuantityHoldStore} bean'ini (ADR-0040) sarar; her çağrıda açık bir işlem ve çağıran
 * thread'e bağlı bir kaynak (bağlantı, EntityManager) olup olmadığını kaydeder.
 *
 * <p>Redis kapalıyken her komut 1 saniye bekler. O sırada bağlantı tutulursa havuzun hepsi park eder, servisin veritabanına
 * giden her isteği takılır: yük testinde Redis'e giden istek sayısı havuz boyutuna eşitti.
 */
@TestConfiguration(proxyBeanMethods = false)
class SlotHoldStoreWatch {

    private static final AtomicInteger CALLS = new AtomicInteger();
    private static final AtomicBoolean RESOURCE_SEEN = new AtomicBoolean();
    private static final AtomicBoolean TRANSACTION_SEEN = new AtomicBoolean();

    static void reset() {
        CALLS.set(0);
        RESOURCE_SEEN.set(false);
        TRANSACTION_SEEN.set(false);
    }

    static int calls() {
        return CALLS.get();
    }

    static boolean resourceSeen() {
        return RESOURCE_SEEN.get();
    }

    static boolean transactionSeen() {
        return TRANSACTION_SEEN.get();
    }

    @Bean
    static BeanPostProcessor slotHoldStoreWatcher() {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String beanName) {
                if (bean instanceof SlotHoldStore store) {
                    return new WatchedSlots(store, new Observer());
                }
                if (bean instanceof QuantityHoldStore store) {
                    return new WatchedQuantities(store, new Observer());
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

    /**
     * Çağıran thread'e bağlı kaynak var mı: işlem, JDBC bağlantısı ({@code ConnectionHolder}) ya da açık bir
     * {@code EntityManager} (open-in-view). Havuzun tamamına bakılmaz: Quartz'ın küme yoklaması ve outbox'ın taraması
     * (ADR-0044, ADR-0075) aynı havuzdan aynı anda bağlantı alabilir, istekle ilgisiz.
     */
    private record Observer() {

        <T> T observe(Supplier<T> call) {
            CALLS.incrementAndGet();
            if (TransactionSynchronizationManager.isActualTransactionActive()) {
                TRANSACTION_SEEN.set(true);
            }
            if (!TransactionSynchronizationManager.getResourceMap().isEmpty()) {
                RESOURCE_SEEN.set(true);
            }
            return call.get();
        }
    }
}
