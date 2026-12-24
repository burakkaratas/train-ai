package com.reservation.inventory.application.port.in;

import com.reservation.inventory.domain.RentalTerms;
import com.reservation.inventory.domain.Requester;
import com.reservation.inventory.domain.Resource;
import com.reservation.inventory.domain.Section;
import com.reservation.platform.audit.Audited;
import java.time.Duration;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** Giriş portu: kaynak tanımlamak (ADR-0031, ADR-0036, ADR-0037). Kaynak tanımlandıktan sonra değişmez; değiştiren komut yok. */
public interface ResourceCommands {

    /** Kaynağın sahibi, isteği yapan kullanıcı olur. */
    @Audited(action = "resource.define", target = "resource")
    Resource define(DefineResourceCommand command, Requester requester);

    /**
     * {@code turnover}: bir etkinlik ya da kiralama bittikten sonra kaynağın hazırlanma süresi (ADR-0036), 0 ile 24 saat
     * arası. {@code rental}: doğrudan kiralama koşulları (ADR-0037); yoksa kaynak yalnızca etkinliklerle kullanılır.
     */
    record DefineResourceCommand(
            String name,
            List<Section> sections,
            Duration turnover,
            @Nullable RentalTerms rental) {}
}
