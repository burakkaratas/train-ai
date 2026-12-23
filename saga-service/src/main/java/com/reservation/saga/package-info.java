/**
 * saga-service: ödeme saga'sının orkestratörü (ADR-0076). Rezervasyonun ödeme isteğiyle bir saga açar, payment'a,
 * inventory'ye ve booking'e komut verir, yanıtlarını (olaylarını) dinler, takılan adımı yeniden gönderir ve telafiyi
 * (iade) yönetir. Saga'nın durumu kendi şemasında; katılımcılar birbirini bilmez.
 *
 * <p>Sorumluluklar ve veri sahipliği: arch/services.md
 */
@NullMarked
package com.reservation.saga;

import org.jspecify.annotations.NullMarked;
