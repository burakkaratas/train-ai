package com.reservation.platform.error.catalog;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.connection.SubscriptionListener;

/**
 * Değişiklik duyurusunu ({@link RedisErrorMessageSnapshot#channel}) dinler, servis belleğindeki kopyayı (L1) atar
 * (ADR-0030). Duyuruyu yapan kopyanın kendisi de alır; zararsızdır, kopyasını zaten atmıştır.
 *
 * <p>Pub/sub "en fazla bir kez" iletir: bağlantı koptuğu sırada yapılan duyuru kaybolur. Bu yüzden abonelik her
 * kurulduğunda (ilk açılış ve bağlantı yeniden kurulunca) kopya yine atılır; kaçan duyurunun yerini bu tutar.
 */
public final class RedisErrorMessageListener implements MessageListener, SubscriptionListener {

    private static final Logger LOG = LoggerFactory.getLogger(RedisErrorMessageListener.class);

    private final CachingErrorMessageStore store;

    public RedisErrorMessageListener(CachingErrorMessageStore store) {
        this.store = store;
    }

    @Override
    public void onMessage(Message message, byte @Nullable [] pattern) {
        LOG.debug("Error messages changed on another instance, dropping the local copy");
        store.invalidate();
    }

    @Override
    public void onChannelSubscribed(byte[] channel, long count) {
        LOG.debug("Subscribed to error message changes, dropping the local copy in case one was missed");
        store.invalidate();
    }
}
