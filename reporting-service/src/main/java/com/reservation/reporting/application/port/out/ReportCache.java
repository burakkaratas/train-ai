package com.reservation.reporting.application.port.out;

import com.reservation.reporting.domain.ReportScope;
import java.util.Map;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;

/**
 * Raporların önbelleği (ADR-0085). Anahtar rapor, kapsam ve parametreler: başka kapsamın raporu okunmaz. İsabette okuma
 * modeline gidilmez; ıskalamada {@code load} çalışır, sonucu kısa bir süre saklanır. Önbellek yoksa (Redis'e
 * ulaşılamıyor) rapor yine {@code load}'dan: önbellek hızlandırır, raporun doğruluğu ondan değil.
 */
public interface ReportCache {

    /**
     * Raporun önbellekteki kopyası, yoksa {@code load}'un sonucu (saklanır). {@code load}'un hatası saklanmaz, olduğu gibi
     * döner.
     *
     * @param report raporun adı; anahtarın ilk parçası
     * @param parameters raporu belirleyen parametreler; {@code null} değerli olan anahtara girmez
     * @param type sonucun türü
     */
    <T> T get(
            ReportScope scope,
            String report,
            Map<String, @Nullable Object> parameters,
            Class<T> type,
            Supplier<T> load);
}
