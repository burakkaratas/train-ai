package com.reservation.reporting.application.service;

import com.reservation.reporting.application.port.out.ReportCache;
import com.reservation.reporting.domain.ReportScope;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;

/** Her istekte okuma modeline giden önbellek: servisin anahtara ne koyduğunu kaydeder (ADR-0085). */
final class RecordingReportCache implements ReportCache {

    /** Önbelleğe sorulan anahtar: rapor, kapsam ve sıralı parametreler. */
    record Request(ReportScope scope, String report, Map<String, @Nullable Object> parameters) {}

    final List<Request> requests = new ArrayList<>();

    @Override
    public <T> T get(
            ReportScope scope,
            String report,
            Map<String, @Nullable Object> parameters,
            Class<T> type,
            Supplier<T> load) {
        requests.add(new Request(scope, report, new TreeMap<>(parameters)));
        return type.cast(load.get());
    }
}
