package com.reservation.platform.tracing;

import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationPredicate;

/**
 * Bir işin içinde olmayan JDBC gözlemleri iz değil (ADR-0056). İsteğin sorgusu isteğin izindedir; ama arka planda da
 * sorgu çalışır: Quartz'ın küme kaydı ve tetik sorguları, zamanlanmış işler, bağlantı havuzu. Ebeveynleri olmadığı için
 * her biri tek span'lik ayrı bir iz olurdu: Tempo'da her birkaç saniyede bir {@code connection} izi.
 *
 * <p>Micrometer ebeveyni süzgeçten önce bağlama yazar ({@code Observation.createNotStarted}): bir gözlemin içindeki
 * sorgu (istek, {@code @Scheduled} işi, testin {@code Observation}'ı) yine span olur. Gözlem adları datasource-micrometer'dan
 * ({@code jdbc.connection}, {@code jdbc.query}, {@code jdbc.result-set}, {@code jdbc.generated-keys}).
 *
 * <p>Açmak: {@code reservation.tracing.detached-queries=true}.
 */
final class DetachedQueryObservationPredicate implements ObservationPredicate {

    static final String JDBC = "jdbc.";

    @Override
    public boolean test(String name, Observation.Context context) {
        return !name.startsWith(JDBC) || hasParent(context);
    }

    /**
     * Süzülmüş bir gözlem ebeveyn sayılmaz. O an bir gözlem yoksa datasource-micrometer sorgunun ebeveynini kendisi verir: bağlantının gözlemi.
     * Bağlantı süzülünce o gözlem Noop'tur, ama {@code null} değil; yalnızca {@code null}'a bakılsaydı sorgu ebeveynsiz
     * bir kök span olurdu (ilk denemede görüldü).
     */
    private static boolean hasParent(Observation.Context context) {
        return context.getParentObservation() instanceof Observation parent && !parent.isNoop();
    }
}
