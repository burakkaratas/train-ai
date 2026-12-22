package com.reservation.platform.redis;

import io.lettuce.core.ClientOptions;
import io.lettuce.core.SocketOptions;
import java.time.Duration;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.data.redis.autoconfigure.LettuceClientOptionsBuilderCustomizer;

/**
 * Lettuce bağlantısının davranışı (ADR-0073). Boot'un kurduğu seçeneklerin üstüne:
 *
 * <ul>
 *   <li><b>Bağlantı kopukken komut tamponlanmaz</b> ({@code REJECT_COMMANDS}). Lettuce'un varsayılanı komutu kuyruğa
 *       koyup bağlantı gelince göndermektir: Redis kapalıyken her komut komut süresini (1 s) bekleyip zaman aşımına
 *       düşüyordu, devre (ADR-0070) ancak öyle açılıyordu. Şimdi komut hemen düşer, devre ilk isteklerde açılır,
 *       çağıran yedek yoluna (tablo) beklemeden geçer. Yeniden bağlanma Lettuce'un kendisinde kalır (üstel bekleme).
 *   <li><b>TCP keepalive</b>: boşta bağlantı 30 s sonra 10 s arayla üç kez yoklanır; sessizce ölen bağlantı (düğüm
 *       değişimi, NAT, yük dengeleyici) bir dakika içinde fark edilir ve yeniden açılır, ilk istek onu beklemez.
 *       Çekirdeğin varsayılanı 2 saat. Aralıklar Linux'ta (epoll, io_uring) ve Java 11+ NIO'da uygulanır.
 *   <li><b>Nagle kapalı</b> ({@code TCP_NODELAY}): küçük komutlar beklemeden gider (Lettuce'un varsayılanı da bu;
 *       açık yazılır).
 * </ul>
 *
 * <p>Boot bağlantı süresini ({@code spring.data.redis.connect-timeout}) soket seçeneklerine yazar; seçenekler bütün
 * olarak değiştirildiği için süre burada yeniden verilir. Havuz yok: Lettuce tek bağlantıyı paylaşır, servisler
 * bloklayan komut ve {@code MULTI} kullanmaz (ADR-0029).
 */
final class LettuceClientOptions implements LettuceClientOptionsBuilderCustomizer {

    static final Duration KEEPALIVE_IDLE = Duration.ofSeconds(30);
    static final Duration KEEPALIVE_INTERVAL = Duration.ofSeconds(10);
    static final int KEEPALIVE_COUNT = 3;

    private final @Nullable Duration connectTimeout;

    /** @param connectTimeout Boot'un bağlantı süresi ({@code spring.data.redis.connect-timeout}); null ise Lettuce'un varsayılanı (10 s) */
    LettuceClientOptions(@Nullable Duration connectTimeout) {
        this.connectTimeout = connectTimeout;
    }

    @Override
    public void customize(ClientOptions.Builder builder) {
        SocketOptions.Builder sockets = SocketOptions.builder()
                .keepAlive(SocketOptions.KeepAliveOptions.builder()
                        .enable()
                        .idle(KEEPALIVE_IDLE)
                        .interval(KEEPALIVE_INTERVAL)
                        .count(KEEPALIVE_COUNT)
                        .build())
                .tcpNoDelay(true);
        if (connectTimeout != null) {
            sockets.connectTimeout(connectTimeout);
        }
        builder.socketOptions(sockets.build())
                .autoReconnect(true)
                .disconnectedBehavior(ClientOptions.DisconnectedBehavior.REJECT_COMMANDS);
    }
}
