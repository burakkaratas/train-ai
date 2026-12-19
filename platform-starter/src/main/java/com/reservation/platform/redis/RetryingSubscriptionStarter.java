package com.reservation.platform.redis;

import java.time.Duration;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

/**
 * Redis aboneliğini servisin açılışını kırmadan başlatır (ADR-0033). Container'ın kendi {@code autoStartup}'ı
 * kapatılır, onu bu sınıf başlatır.
 *
 * <p><b>Neden?</b> {@link RedisMessageListenerContainer} kopan aboneliği kendisi yeniden kurar, ama <i>ilk</i> abonelik
 * için yeniden denemez: açılışta Redis'e ulaşamazsa {@code start()} hata fırlatır ve Spring uygulamayı kapatır (Spring
 * Data Redis 4.2, {@code InitialBackoffExecution}). Redis kapalıyken satış ve hata yanıtları tabloyla çalışabildiği
 * hâlde (ADR-0030, ADR-0032) servis hiç açılmıyordu; yük testinde Redis'i durdurup servisi yeniden başlatınca görüldü.
 *
 * <p>İlk deneme açılışta, aynı thread'de: Redis açıksa abonelik uygulama istek almadan kurulur, davranış öncekiyle aynı.
 * Tutmazsa uyarı loglanır ve bir sanal thread {@code retryInterval} aralıkla yeniden dener. O süre boyunca duyurular
 * kaçar; dinleyici abone olunca kendi önbelleğini atar (ADR-0030), kaçan değişiklikler de böylece görünür.
 */
public final class RetryingSubscriptionStarter implements SmartLifecycle {

    private static final Logger LOG = LoggerFactory.getLogger(RetryingSubscriptionStarter.class);

    private final RedisMessageListenerContainer container;
    private final Duration retryInterval;
    private final String name;

    private volatile boolean running;
    private volatile @Nullable Thread retrying;

    /**
     * @param container {@code autoStartup}'ı bu yapıcıda kapatılır
     * @param name loglarda ve yeniden deneyen thread'in adında
     */
    public RetryingSubscriptionStarter(RedisMessageListenerContainer container, Duration retryInterval, String name) {
        this.container = container;
        this.retryInterval = retryInterval;
        this.name = name;
        container.setAutoStartup(false);
    }

    @Override
    public void start() {
        running = true;
        if (!subscribe()) {
            LOG.warn("Redis subscription '{}' not started, retrying every {}", name, retryInterval);
            retrying = Thread.ofVirtual().name("redis-subscription-" + name).start(this::retryUntilSubscribed);
        }
    }

    @Override
    public void stop() {
        running = false;
        Thread thread = retrying;
        if (thread != null) {
            thread.interrupt();
            try {
                thread.join(retryInterval.plusSeconds(5));
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }
        container.stop();
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    /** Abonelik kuruldu mu? Yeniden deneme sürerken {@code false}. */
    public boolean isSubscribed() {
        return container.isListening();
    }

    private void retryUntilSubscribed() {
        while (running) {
            try {
                Thread.sleep(retryInterval);
            } catch (InterruptedException interrupted) {
                // Kesme isteği thread'in durumunda kalır: thread'i durduran (container'ın executor'ı) onu görür.
                Thread.currentThread().interrupt();
                return;
            }
            if (running && subscribe()) {
                LOG.info("Redis subscription '{}' started", name);
                return;
            }
        }
    }

    /**
     * Container'ı başlatır. Redis'e ulaşılamazsa iki hata gelir: bağlantı hemen reddedilirse {@link DataAccessException},
     * bağlanma abonelik bekleme süresini (2 saniye) aşarsa {@link IllegalStateException}. Container durdurulur: başarısız
     * bir {@code start()} onu "başlamış" sayar, durdurulmadan yeniden başlatılamaz.
     */
    private boolean subscribe() {
        try {
            container.start();
            return true;
        } catch (DataAccessException | IllegalStateException redisDown) {
            LOG.debug("Redis subscription '{}' failed: {}", name, redisDown.getMessage());
            container.stop();
            return false;
        }
    }
}
