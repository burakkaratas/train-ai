package com.reservation.platform.redis;

/**
 * Servisin Redis'teki anahtar ve kanal adları (ADR-0029). Her ad servisin önekiyle başlar; ACL başka önekli bir ada
 * erişimi reddeder ({@code NOPERM}). Parçalar {@code :} ile ayrılır, Redis'teki yaygın biçim:
 *
 * <pre>{@code
 * namespace.key("hold", seatId)   // "inventory:hold:0193..."
 * namespace.channel("errors")     // "inventory:errors"
 * }</pre>
 *
 * <p>Ad kodda elle yazılmaz: önek değişirse (ya da başka bir servise kopyalanırsa) adlar da değişir.
 */
public final class RedisNamespace {

    private static final String SEPARATOR = ":";

    private final String name;

    public RedisNamespace(String name) {
        this.name = name;
    }

    /** Önek: ACL kullanıcısının adı ({@code inventory}). */
    public String name() {
        return name;
    }

    public String key(String first, String... rest) {
        return join(first, rest);
    }

    public String channel(String first, String... rest) {
        return join(first, rest);
    }

    private String join(String first, String... rest) {
        StringBuilder joined = new StringBuilder(name).append(SEPARATOR).append(first);
        for (String part : rest) {
            joined.append(SEPARATOR).append(part);
        }
        return joined.toString();
    }

    @Override
    public String toString() {
        return "RedisNamespace[" + name + "]";
    }
}
