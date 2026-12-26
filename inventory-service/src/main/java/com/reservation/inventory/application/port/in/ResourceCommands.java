package com.reservation.inventory.application.port.in;

import com.reservation.inventory.domain.RentalTerms;
import com.reservation.inventory.domain.Requester;
import com.reservation.inventory.domain.Resource;
import com.reservation.inventory.domain.ResourceId;
import com.reservation.inventory.domain.Section;
import com.reservation.platform.audit.Audited;
import java.time.Duration;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** Giriş portu: kaynak tanımlamak (ADR-0031, ADR-0036, ADR-0037). Kaynak tanımlandıktan sonra değişmez; tek komut kapatmak (ADR-0094). */
public interface ResourceCommands {

    /** Kaynağın sahibi, isteği yapan kullanıcı olur. */
    @Audited(action = "resource.define", target = "resource")
    Resource define(DefineResourceCommand command, Requester requester);

    /**
     * Kaynağı kapatır (ADR-0094): kapalı kaynakta yeni aralık tutması ve yeni etkinlik açılmaz ({@code INV-BUS-0023}),
     * açık aralık tutmaları silinir, {@code RESOURCE_CLOSED} katalog olayı yayınlanır (booking onaylı aralık
     * rezervasyonlarını iptale sokar). Yayındaki etkinliklerine dokunulmaz. Yalnızca sahibi ya da yönetici (403,
     * {@code INV-BUS-0007}); yoksa 404 ({@code INV-BUS-0006}); zaten kapalıysa 409.
     */
    @Audited(action = "resource.close", target = "resource")
    Resource close(ResourceId id, Requester requester);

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
