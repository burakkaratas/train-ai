package com.reservation.reporting.application.service;

import com.reservation.platform.error.ApiCallException;
import com.reservation.platform.logging.EventOutcome;
import com.reservation.platform.logging.LogEvents;
import com.reservation.reporting.application.port.in.Reconciliations;
import com.reservation.reporting.application.port.out.OwnerTotals;
import com.reservation.reporting.application.port.out.ReconciliationLock;
import com.reservation.reporting.application.port.out.ReconciliationReadModel;
import com.reservation.reporting.domain.ChangeSource;
import com.reservation.reporting.domain.DailyTotal;
import com.reservation.reporting.domain.Reconciliation;
import com.reservation.reporting.domain.ReportScope;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.function.BiFunction;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Okuma modelinin günlük mutabakatı (ADR-0087). Sahip servis kendi toplamını verir ({@link OwnerTotals}), okuma modeli
 * aynı tanımla kendininkini ({@link ReconciliationReadModel}); fark durum ve para birimi başına. Uyuşmazlık metriğe
 * ({@link ReconciliationMetrics}) ve WARN satırına yazılır; onarım elle (otomatik onarım yok).
 *
 * <p>Zamanlanmış turda uyuşmayan kaynak {@code reporting.reconciliation.recheck-delay} (varsayılan bir dakika) sonra bir
 * kez daha karşılaştırılır: o an yolda olan bir olay (sahipte yazıldı, okuma modeline henüz varmadı) geçici fark yapar.
 * İkinci karşılaştırma da uyuşmazsa fark gerçektir.
 */
@Service
class ReconciliationService implements Reconciliations {

    private static final Logger LOG = LoggerFactory.getLogger(ReconciliationService.class);

    /** Mutabakat sahibin bütün satırlarını sayar: kapsam her zaman bütün sağlayıcılar. */
    private static final ReportScope EVERYONE = new ReportScope.Everyone();

    /** Yeniden karşılaştırmadan önceki bekleme; testte sıfır. */
    interface Pause {
        void pause(Duration duration) throws InterruptedException;
    }

    private final OwnerTotals owner;
    private final ReconciliationReadModel readModel;
    private final ReconciliationLock lock;
    private final ReconciliationMetrics metrics;
    private final Clock clock;
    private final Duration recheckDelay;
    private final Pause pause;

    @Autowired
    ReconciliationService(
            OwnerTotals owner,
            ReconciliationReadModel readModel,
            ReconciliationLock lock,
            ReconciliationMetrics metrics,
            Clock clock,
            @Value("${reporting.reconciliation.recheck-delay:1m}") Duration recheckDelay) {
        this(owner, readModel, lock, metrics, clock, recheckDelay, duration -> Thread.sleep(duration));
    }

    ReconciliationService(
            OwnerTotals owner,
            ReconciliationReadModel readModel,
            ReconciliationLock lock,
            ReconciliationMetrics metrics,
            Clock clock,
            Duration recheckDelay,
            Pause pause) {
        this.owner = owner;
        this.readModel = readModel;
        this.lock = lock;
        this.metrics = metrics;
        this.clock = clock;
        this.recheckDelay = recheckDelay;
        this.pause = pause;
    }

    @Override
    public List<Reconciliation> reconcile(LocalDate day) {
        return List.of(recorded(compare(ChangeSource.BOOKING, day)), recorded(compare(ChangeSource.PAYMENT, day)));
    }

    @Override
    public void reconcileYesterday() {
        LocalDate yesterday = LocalDate.now(clock.withZone(ZoneOffset.UTC)).minusDays(1);
        if (!lock.acquire(yesterday)) {
            LOG.atInfo()
                    .addKeyValue("reporting.reconciliation.day", yesterday)
                    .log("Reconciliation skipped: another instance holds the day");
            return;
        }
        for (ChangeSource source : List.of(ChangeSource.BOOKING, ChangeSource.PAYMENT)) {
            Reconciliation result = rechecked(source, yesterday);
            if (result != null) {
                recorded(result);
            }
        }
    }

    /** Karşılaştırma; uyuşmazsa beklenip bir kez daha. Sahibe ulaşılamazsa {@code null} (metrikte "unavailable"). */
    private @Nullable Reconciliation rechecked(ChangeSource source, LocalDate day) {
        try {
            Reconciliation first = compare(source, day);
            if (first.matches()) {
                return first;
            }
            pause.pause(recheckDelay);
            return compare(source, day);
        } catch (ApiCallException unavailable) {
            metrics.unavailable(source);
            LogEvents.event(LOG.atWarn(), "reporting.reconciliation", EventOutcome.UNKNOWN)
                    .setCause(unavailable)
                    .addKeyValue("reporting.source", source)
                    .addKeyValue("reporting.reconciliation.day", day)
                    .log("Reconciliation skipped: the owner is unavailable");
            return null;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return null;
        }
    }

    private Reconciliation compare(ChangeSource source, LocalDate day) {
        Function<LocalDate, List<DailyTotal>> owners =
                source == ChangeSource.BOOKING ? owner::bookings : owner::payments;
        BiFunction<ReportScope, LocalDate, List<DailyTotal>> readModels =
                source == ChangeSource.BOOKING ? readModel::bookings : readModel::payments;
        return Reconciliation.compare(source, day, owners.apply(day), readModels.apply(EVERYONE, day));
    }

    private Reconciliation recorded(Reconciliation result) {
        metrics.reconciled(result);
        if (result.matches()) {
            LogEvents.event(LOG.atInfo(), "reporting.reconciliation", EventOutcome.SUCCESS)
                    .addKeyValue("reporting.source", result.source())
                    .addKeyValue("reporting.reconciliation.day", result.day())
                    .log("Read model matches its owner");
        } else {
            LogEvents.event(LOG.atWarn(), "reporting.reconciliation", EventOutcome.FAILURE)
                    .addKeyValue("reporting.source", result.source())
                    .addKeyValue("reporting.reconciliation.day", result.day())
                    .addKeyValue("reporting.reconciliation.differences", result.differences())
                    .log("Read model differs from its owner");
        }
        return result;
    }
}
