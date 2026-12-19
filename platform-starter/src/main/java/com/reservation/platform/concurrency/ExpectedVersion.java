package com.reservation.platform.concurrency;

import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.BusinessException.Reason;
import com.reservation.platform.error.PlatformErrorCodes;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * İstemcinin değiştirmek istediği kaynağın hangi sürümünü gördüğü (ADR-0028). HTTP'de {@code If-Match} başlığından
 * gelir; use case onu kaynağın güncel sürümüyle karşılaştırır ({@link #check}). Tutmazsa 412, {@code PLT-BUS-0002}:
 * istemci kaynağı okuduktan sonra başkası değiştirmiş.
 *
 * <p>Sürüm, kaynağın kaç kez değiştiğidir; yanıtta {@code ETag: "3"} olarak gider ({@link #etag}). İstemci aynı değeri
 * geri gönderir: {@code If-Match: "3"}.
 *
 * <p>RFC 9110'a göre (13.1.1):
 *
 * <ul>
 *   <li>Başlık yoksa koşul yoktur: {@link #any()}. İstek her sürüme uygulanır (ADR-0028: If-Match isteğe bağlı).
 *   <li>{@code *}: kaynak varsa koşul tutar.
 *   <li>Liste olabilir: {@code "3", "4"}; biri tutması yeter.
 *   <li>Karşılaştırma güçlüdür: zayıf etiket ({@code W/"3"}) hiçbir zaman tutmaz.
 *   <li>Çözülemeyen başlık hiçbir sürümle tutmaz; sessizce koşulsuz sayılmaz.
 * </ul>
 */
public final class ExpectedVersion {

    private static final ExpectedVersion ANY = new ExpectedVersion(null, "*");

    /**
     * Bir etiket: isteğe bağlı {@code W/}, tırnak içinde çift tırnak olmayan karakterler. Niceleyiciler sahiplenici
     * ({@code *+}): boşluk ya da etiket karakteri geri verilmez, uzun ve bozuk bir başlıkta geri izleme olmaz.
     */
    private static final Pattern ENTITY_TAG = Pattern.compile("\\s*+(W/)?+\"([^\"]*+)\"\\s*+(?:,|$)");

    /** {@code null}: her sürüm tutar. */
    private final @Nullable Set<Long> versions;

    /** Hata mesajı için istemcinin gönderdiği değer. */
    private final String requested;

    private ExpectedVersion(@Nullable Set<Long> versions, String requested) {
        this.versions = versions == null ? null : Set.copyOf(versions);
        this.requested = requested;
    }

    /** Koşul yok: başlık gönderilmemiş ya da {@code *}. */
    public static ExpectedVersion any() {
        return ANY;
    }

    /** Yalnızca bu sürümler tutar. */
    public static ExpectedVersion oneOf(Set<Long> versions) {
        return new ExpectedVersion(
                versions,
                String.join(", ", versions.stream().map(ExpectedVersion::etag).toList()));
    }

    /** {@code If-Match} başlığının değeri; başlık yoksa {@code null}. */
    public static ExpectedVersion fromIfMatch(@Nullable String header) {
        if (header == null) {
            return ANY;
        }
        String value = header.strip();
        if ("*".equals(value)) {
            return ANY;
        }
        Set<Long> versions = new LinkedHashSet<>();
        Matcher matcher = ENTITY_TAG.matcher(value);
        int end = 0;
        // Her etiket bir öncekinin bittiği yerde başlamalı: aramak (find) yerine yalnızca o noktada denenir.
        while (end < value.length() && matcher.region(end, value.length()).lookingAt()) {
            end = matcher.end();
            if (matcher.group(1) == null) {
                version(matcher.group(2)).ifPresent(versions::add);
            }
        }
        if (end != value.length()) {
            // Sözdizimi bozuk: hiçbir sürümle tutmasın.
            versions.clear();
        }
        return new ExpectedVersion(versions, value);
    }

    /** Yanıttaki {@code ETag} değeri, tırnaklarıyla: {@code "3"}. */
    public static String etag(long version) {
        return "\"" + version + "\"";
    }

    public boolean matches(long current) {
        return versions == null || versions.contains(current);
    }

    /** Tutmazsa {@link BusinessException} ({@link Reason#PRECONDITION_FAILED}, 412). */
    public void check(long current) {
        if (!matches(current)) {
            throw new BusinessException(
                    Reason.PRECONDITION_FAILED, PlatformErrorCodes.VERSION_STALE, requested, etag(current));
        }
    }

    @Override
    public String toString() {
        return "ExpectedVersion[" + requested + "]";
    }

    private static Optional<Long> version(String opaque) {
        if (opaque.isEmpty() || opaque.length() > 18 || !opaque.chars().allMatch(c -> c >= '0' && c <= '9')) {
            return Optional.empty();
        }
        return Optional.of(Long.parseLong(opaque));
    }
}
