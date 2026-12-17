package com.reservation.platform.test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

/**
 * PostgreSQL'in bir sorgu için seçtiği plan (ADR-0025): indeks mi kullanıyor, tabloyu baştan sona mı tarıyor
 * ({@code Seq Scan}), sonucu ayrıca sıralıyor mu ({@code Sort})?
 *
 * <pre>{@code
 * QueryPlan plan = QueryPlan.generic("inventory", sql.single());
 * assertThat(plan.text()).contains("Index Scan using event_pkey").doesNotContain("Seq Scan", "Sort");
 * }</pre>
 *
 * <p>SQL, Hibernate'in gönderdiğinin aynısıdır ({@link SqlStatements}); elle yazılmış bir kopya zamanla gerçek sorgudan
 * uzaklaşır. Parametreler ({@code ?}) değersizdir: {@code EXPLAIN (GENERIC_PLAN)} (PostgreSQL 16+) planı parametrenin
 * değerini bilmeden çıkarır. Bu, hazırlanmış bir sorgunun (prepared statement) birkaç çalıştırmadan sonra
 * kullanabileceği plandır; belirli bir değere göre seçilen plandan iyi değildir, en kötü durumu gösterir.
 *
 * <p>Plan tablonun istatistiklerine bağlıdır: birkaç satırlık tabloda baştan sona taramak indeksten ucuzdur ve
 * PostgreSQL haklı olarak onu seçer. Plan testi gerçekçi miktarda veriyle ve {@link ReservationPostgres#analyze} ile
 * yapılır.
 */
public record QueryPlan(String text) {

    /**
     * {@code EXPLAIN (GENERIC_PLAN)}: sorgu çalıştırılmaz, yalnızca planı alınır. Uygulamanın rolüyle ve şemasıyla,
     * ayrı bir bağlantıdan.
     *
     * <p>Bağlantı "simple query" protokolüyle açılır ({@code preferQueryMode=simple}). PostgreSQL JDBC sürücüsü
     * varsayılan olarak düz bir {@code Statement}'ı bile "extended" protokolle gönderir; sunucu o zaman {@code $1}'i
     * değeri verilmemiş bir parametre sayar ve sorguyu reddeder ("bind message supplies 0 parameters").
     */
    public static QueryPlan generic(String schema, String sql) {
        String url = ReservationPostgres.jdbcUrl();
        url += (url.contains("?") ? "&" : "?") + "preferQueryMode=simple&currentSchema=" + schema;
        List<String> lines = new ArrayList<>();
        try (Connection connection = DriverManager.getConnection(url, schema, ReservationPostgres.password(schema));
                Statement statement = connection.createStatement();
                ResultSet plan = statement.executeQuery("explain (generic_plan) " + numbered(sql))) {
            while (plan.next()) {
                lines.add(plan.getString(1));
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("plan alınamadı: " + sql, exception);
        }
        return new QueryPlan(String.join("\n", lines));
    }

    /**
     * JDBC'nin {@code ?} parametrelerini PostgreSQL'in {@code $1, $2...} biçimine çevirir; {@code GENERIC_PLAN} yalnızca
     * onu tanır. Tek tırnak içindeki {@code ?} metindir, dokunulmaz. Sınır: PostgreSQL'in {@code ?} ile başlayan
     * operatörleri (jsonb {@code ?|}) parametre sanılır; böyle bir sorgunun planı bu yolla alınamaz.
     */
    static String numbered(String sql) {
        StringBuilder result = new StringBuilder(sql.length() + 8);
        boolean inLiteral = false;
        int parameter = 0;
        for (int i = 0; i < sql.length(); i++) {
            char c = sql.charAt(i);
            if (c == '\'') {
                inLiteral = !inLiteral;
            }
            if (c == '?' && !inLiteral) {
                result.append('$').append(++parameter);
            } else {
                result.append(c);
            }
        }
        return result.toString();
    }

    /** Hata mesajında planın kendisi görünsün. */
    @Override
    public String toString() {
        return text;
    }
}
