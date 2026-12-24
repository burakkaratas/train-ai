package com.reservation.platform.audit;

import org.jspecify.annotations.Nullable;

/**
 * Use case'in denetim kaydına kattıkları (ADR-0088): hedefin kimliği ve önce/sonra hâli. {@link Audited} bir metodun
 * çağrısı süresince {@link ScopedValue} ile bağlıdır (JEP 506); dışında (zamanlanmış iş, Kafka dinleyicisi, birim testi)
 * çağrı hiçbir şey yapmaz.
 *
 * <p>Neden {@code ThreadLocal} değil: değer yalnızca çağrının kapsamında yaşar, kapsam bitince kendiliğinden kalkar;
 * temizlemeyi unutmak ya da havuzdaki bir thread'de önceki isteğin değerini görmek olmaz.
 */
public final class AuditTrail {

    static final ScopedValue<Entry> CURRENT = ScopedValue.newInstance();

    private AuditTrail() {}

    /**
     * Hedefin kimliği. Kural reddetse de kayıtta görünsün diye use case onu ilk iş olarak söyler; oluşturan use case
     * kimliği yeni kaydı yazınca söyler.
     */
    public static void target(Object id) {
        if (CURRENT.isBound()) {
            CURRENT.get().targetId = String.valueOf(id);
        }
    }

    /**
     * Önce ve sonra: JSON'a yazılan küçük birer kayıt (record), yalnızca denetimde anlamı olan alanlar. Oluşturmada
     * {@code before}, silmede {@code after} boştur. Yalnızca başarılı işlemin kaydına girer: reddedilen denemede bir
     * şey değişmedi.
     */
    public static void changed(@Nullable Object before, @Nullable Object after) {
        if (CURRENT.isBound()) {
            Entry entry = CURRENT.get();
            entry.before = before;
            entry.after = after;
        }
    }

    /** Bir çağrının biriktirdikleri. Yalnızca çağrının thread'i yazar. */
    static final class Entry {

        @Nullable
        String targetId;

        @Nullable
        Object before;

        @Nullable
        Object after;
    }
}
