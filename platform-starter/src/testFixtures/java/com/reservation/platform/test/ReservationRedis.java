package com.reservation.platform.test;

import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.MountableFile;

/**
 * Testler için gerçek bir Redis (Testcontainers), yereldekiyle aynı hazırlıkla: docker compose'un başlatma betiği
 * ({@code infra/redis/start.sh}) burada da çalışır. Testteki kullanıcılar, yetkiler ve bellek ayarları yereldekiyle birebir
 * aynıdır (ADR-0029).
 *
 * <p>Servis testlerinin bunu çağırması gerekmez: {@code reservation.redis.namespace} ayarlı her Spring Boot testine
 * {@link ReservationRedisContextCustomizerFactory} kendiliğinden bağlar.
 *
 * <p>Container JVM başına bir kez ve ilk kullanımda başlar (holder idiom); testler bitince Ryuk siler.
 */
public final class ReservationRedis {

    /** infra/compose.yaml'daki imajla aynı tutulmalı: test ile yerel ortam aynı Redis sürümünü kullanır. */
    public static final String IMAGE = "redis:8.12.2";

    static final int PORT = 6379;
    static final String SCRIPT = "/usr/local/etc/redis/start.sh";

    /** Bakım kullanıcısı: testlerde yalnızca sunucunun ayarlarını denetlemek için. Servisler kullanmaz. */
    public static final String ADMIN = "admin";

    private ReservationRedis() {}

    private static final class Holder {
        private static final GenericContainer<?> CONTAINER = start();

        private static GenericContainer<?> start() {
            // try-with-resources değil: container test JVM'i boyunca açık kalmalı, Ryuk kapatır.
            @SuppressWarnings("resource")
            GenericContainer<?> container = new GenericContainer<>(IMAGE)
                    .withExposedPorts(PORT)
                    .withCopyFileToContainer(MountableFile.forClasspathResource("redis/start.sh", 0755), SCRIPT)
                    .withCreateContainerCmdModifier(command -> command.withEntrypoint("sh", SCRIPT))
                    .waitingFor(Wait.forLogMessage(".*Ready to accept connections.*", 1));
            container.start();
            return container;
        }
    }

    public static String host() {
        return Holder.CONTAINER.getHost();
    }

    public static int port() {
        return Holder.CONTAINER.getMappedPort(PORT);
    }

    /** Kullanıcının parolası: başlatma betiğinin yerel varsayılanı, kullanıcının (önekin) adı. */
    public static String password(String user) {
        return user;
    }
}
