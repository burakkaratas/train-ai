package com.reservation.platform.audit;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Sağlayıcı ya da yönetici uç noktası değiştirici bir HTTP yöntemiyle çağrılıyor ama hiçbir şeyi değiştirmiyor; denetim
 * kaydı bırakmaz (ADR-0088). Mimari kural ({@code MUTATING_ENDPOINTS_ARE_AUDITED}) bu uç noktaları ya {@link Audited}
 * bir use case'e bağlı ya da bu anotasyonla, gerekçesiyle ister: kural dışı kalan her uç nokta gözden geçirirken görünür.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface NotAudited {

    /** Neden kayıt yok: ör. "yalnızca okur ve karşılaştırır, hiçbir şey yazmaz". */
    String value();
}
