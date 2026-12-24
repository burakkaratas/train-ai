package com.reservation.reporting.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;

/**
 * Bir kaynağın bir günlük mutabakatı (ADR-0087): sahibin toplamları ile okuma modelininkiler, durum ve para birimi
 * başına. Fark yoksa okuma modeli o gün için sahibiyle tutarlı. Tutarlar ölçekten bağımsız karşılaştırılır
 * ({@code 600.0} ile {@code 600.00} aynı).
 *
 * @param differences yalnızca uyuşmayan gruplar; bir taraf grubu hiç görmediyse onun sayısı ve tutarı sıfır
 */
public record Reconciliation(ChangeSource source, LocalDate day, List<Difference> differences) {

    public Reconciliation {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(day, "day");
        differences = List.copyOf(differences);
    }

    /** Uyuşmayan bir grup: sahibin ve okuma modelinin sayısı ve tutarı. */
    public record Difference(
            String status,
            String currency,
            long ownerCount,
            long readModelCount,
            BigDecimal ownerAmount,
            BigDecimal readModelAmount) {}

    /** İki tarafın toplamlarını karşılaştırır; gruplar durum, sonra para birimi sırasıyla. */
    public static Reconciliation compare(
            ChangeSource source, LocalDate day, List<DailyTotal> owner, List<DailyTotal> readModel) {
        Map<Key, DailyTotal> owners = byKey(owner);
        Map<Key, DailyTotal> readModels = byKey(readModel);
        TreeSet<Key> keys = new TreeSet<>(Key.ORDER);
        keys.addAll(owners.keySet());
        keys.addAll(readModels.keySet());
        List<Difference> differences = new ArrayList<>();
        for (Key key : keys) {
            DailyTotal ours = owners.getOrDefault(key, key.empty());
            DailyTotal theirs = readModels.getOrDefault(key, key.empty());
            if (ours.count() != theirs.count() || ours.amount().compareTo(theirs.amount()) != 0) {
                differences.add(new Difference(
                        key.status(), key.currency(), ours.count(), theirs.count(), ours.amount(), theirs.amount()));
            }
        }
        return new Reconciliation(source, day, differences);
    }

    /** Okuma modeli o gün sahibiyle tutarlı mı. */
    public boolean matches() {
        return differences.isEmpty();
    }

    private static Map<Key, DailyTotal> byKey(List<DailyTotal> totals) {
        Map<Key, DailyTotal> byKey = new LinkedHashMap<>();
        for (DailyTotal total : totals) {
            byKey.merge(
                    new Key(total.status(), total.currency()),
                    total,
                    (a, b) -> new DailyTotal(
                            a.status(),
                            a.currency(),
                            a.count() + b.count(),
                            a.amount().add(b.amount())));
        }
        return byKey;
    }

    private record Key(String status, String currency) {

        static final Comparator<Key> ORDER = Comparator.comparing(Key::status).thenComparing(Key::currency);

        DailyTotal empty() {
            return new DailyTotal(status, currency, 0, BigDecimal.ZERO);
        }
    }
}
