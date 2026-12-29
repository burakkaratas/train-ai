package com.reservation.inventory.application.port.in;

import com.reservation.inventory.domain.Event;
import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.Requester;
import com.reservation.inventory.domain.ResourceId;
import com.reservation.inventory.domain.SectionPrice;
import com.reservation.platform.audit.Audited;
import com.reservation.platform.concurrency.ExpectedVersion;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Giriş portu: etkinliği değiştiren use case'ler (komutlar).
 *
 * <p>Komutlar ve sorgular ayrı arayüzlerdedir (Command-Query Separation): bir adapter sadece okuyorsa
 * {@link EventQueries}'i tanır, değiştiremez.
 *
 * <p>Bulunamayan ya da kullanıcının göremediği kimlik: {@code BusinessException(NOT_FOUND, "INV-BUS-0001")} (404).
 *
 * <p>Sahiplik (ADR-0014): Kullanıcının göremediği bir etkinlik (başkasının taslağı) bulunamamış gibi davranır (404).
 * Görebildiği ama yönetemediği bir etkinlikte domain {@code BusinessException(ACCESS_DENIED)} atar (403).
 *
 * <p>Değiştiren komutlar istemcinin gördüğü sürümü alır ({@link ExpectedVersion}, HTTP'de {@code If-Match}, ADR-0028):
 * etkinlik bu arada değiştiyse komut uygulanmaz, {@code BusinessException(PRECONDITION_FAILED, "PLT-BUS-0002")}
 * (412). Sıra: önce görünürlük (404), sonra sürüm (412), sonra domain kuralları (403, 409). Görünmeyen etkinliğin
 * sürümü sızmaz. {@link ExpectedVersion#any()}: koşul yok, komut güncel hâle uygulanır.
 *
 * <p>Her komut denetim kaydı bırakır ({@link Audited}, ADR-0088): sağlayıcının ve yöneticinin işlemleri.
 */
public interface EventCommands {

    /**
     * Etkinliğin sahibi, isteği yapan kullanıcı olur. Kaynak yoksa 404 ({@code INV-BUS-0006}); başkasının kaynağıysa 403
     * ({@code INV-BUS-0007}).
     */
    @Audited(action = "event.create", target = "event")
    Event create(CreateEventCommand command, Requester requester);

    /**
     * Yayınlanan etkinliğin slotları kaynağından oluşur (ADR-0031). Etkinlik kaynağı kaplar (ADR-0036): aynı kaynakta
     * kesişen yayınlanmış etkinlik varsa 409 ({@code INV-BUS-0013}), etkinlik taslak kalır.
     */
    @Audited(action = "event.publish", target = "event")
    Event publish(EventId id, ExpectedVersion expected, Requester requester);

    /**
     * Başlangıç kayar, süre korunur. Yayınlanmış etkinliğin yeni aralığı kaynakta başka bir etkinlikle kesişirse 409
     * ({@code INV-BUS-0013}), etkinlik eski zamanında kalır.
     */
    @Audited(action = "event.reschedule", target = "event")
    Event reschedule(EventId id, Instant newStartsAt, ExpectedVersion expected, Requester requester);

    /** İptal edilen etkinlik kaynağı bırakır. */
    @Audited(action = "event.cancel", target = "event")
    Event cancel(EventId id, ExpectedVersion expected, Requester requester);

    /** Yeni etkinlik için gereken bilgiler. Kimlik ve durum burada yok: onları uygulama belirler. */
    record CreateEventCommand(
            String name,
            ResourceId resourceId,
            Instant startsAt,
            Instant endsAt,
            List<SectionPrice> prices,
            @Nullable Instant saleOpensAt) {

        /** Genel satış başlangıcı olmadan: yayınlanınca herkese açık. */
        public CreateEventCommand(
                String name, ResourceId resourceId, Instant startsAt, Instant endsAt, List<SectionPrice> prices) {
            this(name, resourceId, startsAt, endsAt, prices, null);
        }
    }
}
