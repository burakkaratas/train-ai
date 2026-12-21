package com.reservation.booking.adapter.in.web;

import com.reservation.booking.application.port.in.BookingCommands;
import com.reservation.booking.application.port.in.BookingCommands.Placement;
import com.reservation.booking.application.port.in.BookingQueries;
import com.reservation.booking.domain.BookingId;
import com.reservation.booking.domain.Contact;
import com.reservation.platform.idempotency.IdempotencyKey;
import com.reservation.platform.idempotency.IdempotentRequests;
import com.reservation.platform.idempotency.IdempotentRequests.Outcome;
import com.reservation.platform.security.AuthenticatedUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.net.URI;
import java.time.Clock;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

/**
 * Rezervasyon REST API'si, sürüm 1 (ADR-0046, ödeme ADR-0047). Müşteri yalnızca kendi rezervasyonlarını görür; başkasınınki "yok".
 */
@Tag(name = "bookings", description = "Rezervasyon: inventory'deki bir tutmaya bağlı, ödeme bekleyen kayıt")
@RestController
@RequestMapping("/api/v{version}/bookings")
class BookingController {

    private final BookingCommands commands;
    /** Yanıt tekrarlanan bir isteğin: iş yeniden yapılmadı. */
    static final String REPLAYED = "Idempotent-Replayed";

    private final BookingQueries queries;
    private final IdempotentRequests idempotent;
    private final Clock clock;

    BookingController(BookingCommands commands, BookingQueries queries, IdempotentRequests idempotent, Clock clock) {
        this.commands = commands;
        this.queries = queries;
        this.idempotent = idempotent;
        this.clock = clock;
    }

    /** Ödeme isteğinin özeti: yol ve gövde birlikte; aynı anahtar başka bir rezervasyona kullanılırsa 422. */
    record PaymentAttempt(UUID bookingId, String paymentMethod) {}

    @PostMapping(version = "1")
    @PreAuthorize("hasRole('CUSTOMER')")
    @Operation(
            operationId = "placeBooking",
            summary = "Bir tutmaya rezervasyon açar",
            description = "Müşteri önce inventory'de slot, adet ya da aralık tutar, sonra tutmanın adresiyle gelir."
                    + " Fiyat ve bitiş inventory'nin teklifinden. Aynı tutma için tekrarlanan istek aynı"
                    + " rezervasyonu alır (200).")
    @ApiResponse(
            responseCode = "201",
            description = "Açıldı",
            headers = @Header(name = "Location", description = "Rezervasyonun adresi"))
    @ApiResponse(responseCode = "200", description = "Bu tutmanın rezervasyonu zaten vardı (aynı gövde)")
    @ApiResponse(
            responseCode = "400",
            description = "Gövde geçersiz, ör. türün bir alanı eksik (`PLT-VAL-0001`) ya da okunamadı, ör. bilinmeyen"
                    + " ya da eksik tür (`PLT-VAL-0002`); bölüm kodu geçersiz (`BKG-VAL-0002`)")
    @ApiResponse(
            responseCode = "404",
            description = "Tutma yok, süresi doldu, satıldı ya da sizin değil (`BKG-BUS-0001`)")
    @ApiResponse(responseCode = "409", description = "Etkinlik satışta değil (`BKG-BUS-0002`)")
    @ApiResponse(
            responseCode = "502",
            description =
                    "inventory'ye ulaşılamıyor (`PLT-API-0001`), beklenmeyen bir hata döndü (`PLT-API-0002`) ya da"
                            + " yanıtı okunamadı (`PLT-API-0003`)")
    @ApiResponse(
            responseCode = "503",
            description = "inventory'nin devresi açık (`PLT-API-0004`): `Retry-After` kadar sonra yeniden deneyin")
    ResponseEntity<BookingResponse> place(@Valid @RequestBody PlaceBookingRequest request, AuthenticatedUser user) {
        Placement placement = commands.place(request.hold(), user.id(), new Contact(user.email(), user.locale()));
        BookingResponse body = BookingResponse.from(placement.booking(), clock.instant());
        if (!placement.created()) {
            return ResponseEntity.ok(body);
        }
        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}")
                .buildAndExpand(body.id())
                .toUri();
        return ResponseEntity.created(location).body(body);
    }

    @PostMapping(path = "/{id}/payment", version = "1")
    @PreAuthorize("hasRole('CUSTOMER')")
    @Operation(
            operationId = "payBooking",
            summary = "Rezervasyonu öder",
            description = "Önce para alınır (payment), sonra tutma satılır (inventory). Para alınıp satış reddedilirse"
                    + " (tutma bu arada düştü, etkinlik iptal edildi) para hemen iade edilir; rezervasyon FAILED döner."
                    + " Aynı Idempotency-Key ile tekrarlanan istek parayı yeniden almaz, aynı sonucu döner"
                    + " (`Idempotent-Replayed: true`). 502 alan istemci aynı anahtarla yeniden dener.")
    @ApiResponse(responseCode = "200", description = "Ödendi (CONFIRMED) ya da para iade edildi (FAILED)")
    @ApiResponse(
            responseCode = "400",
            description = "Gövde geçersiz (`PLT-VAL-0001`), Idempotency-Key yok ya da geçersiz (`PLT-VAL-0011`)")
    @ApiResponse(responseCode = "404", description = "Rezervasyon yok ya da başkasının (`BKG-BUS-0003`)")
    @ApiResponse(
            responseCode = "409",
            description = "Rezervasyon ödeme beklemiyor: ödendi, düştü (`BKG-BUS-0004`); başka bir ödemesi sürüyor"
                    + " (`BKG-BUS-0007`)")
    @ApiResponse(
            responseCode = "422",
            description = "Ödeme reddedildi (`BKG-BUS-0005`); rezervasyon ödeme bekler, başka bir yöntemle ve yeni bir"
                    + " anahtarla denenebilir")
    @ApiResponse(
            responseCode = "502",
            description = "Ödeme sağlayıcısına ulaşılamıyor (`BKG-API-0001`); payment ya da inventory'ye ulaşılamıyor"
                    + " (`PLT-API-0001`), beklenmeyen bir hata döndü (`PLT-API-0002`) ya da yanıtı okunamadı"
                    + " (`PLT-API-0003`). Aynı anahtarla yeniden"
                    + " denemek güvenli.")
    @ApiResponse(
            responseCode = "503",
            description = "payment ya da inventory'nin devresi açık (`PLT-API-0004`): `Retry-After` kadar sonra aynı"
                    + " anahtarla yeniden deneyin")
    ResponseEntity<BookingResponse> pay(
            @PathVariable UUID id,
            @Valid @RequestBody PayBookingRequest request,
            IdempotencyKey key,
            AuthenticatedUser user) {
        Outcome<BookingId> outcome = idempotent.run(
                "booking-payment:" + user.id(),
                key,
                new PaymentAttempt(id, request.paymentMethod()),
                BookingId.class,
                () -> commands.pay(new BookingId(id), user.id(), request.paymentMethod(), key.value())
                        .id());
        BookingResponse body = BookingResponse.from(queries.get(outcome.value(), user.id()), clock.instant());
        if (outcome.replayed()) {
            return ResponseEntity.ok().header(REPLAYED, "true").body(body);
        }
        return ResponseEntity.ok(body);
    }

    @GetMapping(path = "/{id}", version = "1")
    @PreAuthorize("hasRole('CUSTOMER')")
    @Operation(operationId = "getBooking", summary = "Kendi rezervasyonunu döner")
    @ApiResponse(responseCode = "200", description = "Rezervasyon")
    @ApiResponse(responseCode = "404", description = "Rezervasyon yok ya da başkasının (`BKG-BUS-0003`)")
    BookingResponse get(@PathVariable UUID id, AuthenticatedUser user) {
        return BookingResponse.from(queries.get(new BookingId(id), user.id()), clock.instant());
    }

    @GetMapping(version = "1")
    @PreAuthorize("hasRole('CUSTOMER')")
    @Operation(
            operationId = "listBookings",
            summary = "Kendi rezervasyonlarını sayfa sayfa listeler",
            description = "Eskiden yeniye. Sonraki sayfa için yanıttaki next değeri after olarak gönderilir.")
    @ApiResponse(responseCode = "200", description = "Bir sayfa rezervasyon")
    @ApiResponse(responseCode = "400", description = "limit 1 ile 100 arasında değil (`PLT-VAL-0001`)")
    BookingPageResponse list(
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int limit,
            @RequestParam(required = false) @Nullable UUID after,
            AuthenticatedUser user) {
        var page = queries.list(after == null ? null : new BookingId(after), limit, user.id());
        return BookingPageResponse.from(page, clock.instant());
    }
}
