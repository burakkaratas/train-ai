package com.reservation.payment.adapter.out.provider;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Sahte sağlayıcının ayarı ({@code payment.simulator.*}, ADR-0047).
 *
 * @param latency her çağrının beklemesi: gerçek sağlayıcının ağ ve işlem süresi. Çağıranın zaman aşımını denemek için
 *     büyütülür (ör. booking'in 2 saniyelik okuma süresinden uzun).
 */
@ConfigurationProperties("payment.simulator")
record SimulatedProviderProperties(@DefaultValue("0ms") Duration latency) {}
