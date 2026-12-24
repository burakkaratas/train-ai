package com.reservation.platform.audit;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Bu use case denetim kaydı bırakır (ADR-0088). Giriş portunun metoduna (ör. {@code EventCommands.publish}) ya da
 * use case'i uygulayan sınıfın metoduna yazılır; uygulayan sınıf onu arayüzden alır.
 *
 * <p>Kayıt, use case'in kendi transaction'ında yazılır: işlem geri alınırsa kayıt da yoktur. Kural reddederse
 * ({@code BusinessException}, {@code ValidationException}, eşzamanlı değişiklik) kayıt ayrı bir transaction'da
 * {@code failure} olarak kalır. Teknik hata kayıt bırakmaz: iş olmadı, izi log ve trace'te.
 *
 * <p>Hedefin kimliğini ve önce/sonra hâlini use case kendisi verir: {@link AuditTrail#target} ve
 * {@link AuditTrail#changed}.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface Audited {

    /** Eylem, {@code <hedef>.<fiil>} biçiminde: {@code event.publish}, {@code error-message.put}. */
    String action();

    /** Hedefin türü: {@code event}, {@code resource}, {@code error-message}. */
    String target();
}
