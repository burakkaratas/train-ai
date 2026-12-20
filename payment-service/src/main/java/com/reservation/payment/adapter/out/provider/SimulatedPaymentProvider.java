package com.reservation.payment.adapter.out.provider;

import com.reservation.payment.application.port.out.PaymentProvider;
import com.reservation.payment.domain.Money;
import com.reservation.payment.domain.PaymentId;
import com.reservation.platform.error.ApiCallException;
import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.SystemException;
import com.reservation.platform.logging.EventOutcome;
import com.reservation.platform.logging.LogEvents;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Süreç içinde sahte bir ödeme sağlayıcısı (ADR-0047). Sonucu ödeme yöntemi seçer, sağlayıcıların test kartları gibi:
 *
 * <ul>
 *   <li>{@code card-declined}: reddedilir ({@code CARD_DECLINED});
 *   <li>{@code card-insufficient}: reddedilir ({@code INSUFFICIENT_FUNDS});
 *   <li>{@code card-unavailable}: sağlayıcıya ulaşılamaz, 502 ({@code PAY-API-0001});
 *   <li>başka her yöntem: para alınır.
 * </ul>
 *
 * <p>Gerçek sağlayıcı gibi ödeme kimliğini tekrarlanabilirlik anahtarı sayar: aynı kimlikle ikinci çağrı aynı işlemi
 * döner, ikinci kez para almaz. Gerçek bir sağlayıcı (HTTP Interface ile) aynı portun arkasına girer; use case değişmez.
 */
@Component
@EnableConfigurationProperties(SimulatedProviderProperties.class)
class SimulatedPaymentProvider implements PaymentProvider {

    private static final Logger LOG = LoggerFactory.getLogger(SimulatedPaymentProvider.class);

    static final String DECLINED = "card-declined";
    static final String INSUFFICIENT = "card-insufficient";
    static final String UNAVAILABLE = "card-unavailable";

    private final SimulatedProviderProperties properties;
    private final Map<PaymentId, Charge> charges = new ConcurrentHashMap<>();
    private final Set<String> refunds = ConcurrentHashMap.newKeySet();

    SimulatedPaymentProvider(SimulatedProviderProperties properties) {
        this.properties = properties;
    }

    @Override
    public Charge charge(PaymentId payment, Money amount, String method) {
        pause();
        if (UNAVAILABLE.equals(method)) {
            throw unreachable();
        }
        Charge charge = charges.computeIfAbsent(payment, id -> switch (method) {
            case DECLINED -> new Declined("CARD_DECLINED");
            case INSUFFICIENT -> new Declined("INSUFFICIENT_FUNDS");
            default -> new Captured("sim_" + id.value());
        });
        // İş olayı (ADR-0060): ad sabit, veri alanlarda. Kart ve sahibi hiçbir zaman loglanmaz; yalnızca kimlik ve
        // tutar.
        LogEvents.event(
                        LOG.atInfo(),
                        "payment.charge",
                        charge instanceof Captured ? EventOutcome.SUCCESS : EventOutcome.FAILURE)
                .addKeyValue("payment.id", payment.value())
                .addKeyValue("payment.amount", amount.amount())
                .addKeyValue("payment.currency", amount.currency())
                .addKeyValue("payment.provider.charge", charge)
                .log("Simulated provider charged");
        return charge;
    }

    @Override
    public void refund(String reference, Money amount) {
        pause();
        if (refunds.add(reference)) {
            LogEvents.event(LOG.atInfo(), "payment.refund", EventOutcome.SUCCESS)
                    .addKeyValue("payment.provider.reference", reference)
                    .addKeyValue("payment.amount", amount.amount())
                    .addKeyValue("payment.currency", amount.currency())
                    .log("Simulated provider refunded");
        }
    }

    /**
     * Sağlayıcıya ödemenin sonucunu sorar: bu kimlikle bir işlem gördüyse onun sonucu. Bellekte tutar; servis yeniden
     * başlayınca unutur (gerçek sağlayıcıda işlem kalıcıdır).
     */
    @Override
    public Optional<Charge> lookup(PaymentId payment) {
        pause();
        return Optional.ofNullable(charges.get(payment));
    }

    private void pause() {
        if (properties.latency().isZero()) {
            return;
        }
        try {
            Thread.sleep(properties.latency());
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new SystemException(PlatformErrorCodes.UNEXPECTED, interrupted);
        }
    }

    private static ApiCallException unreachable() {
        return new ApiCallException("PAY-API-0001", (Throwable) null);
    }
}
