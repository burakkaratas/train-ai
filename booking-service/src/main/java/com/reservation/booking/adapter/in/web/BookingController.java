package com.reservation.booking.adapter.in.web;

import com.reservation.booking.application.port.in.BookingCommands;
import com.reservation.booking.application.port.in.BookingCommands.Placement;
import com.reservation.booking.application.port.in.BookingQueries;
import com.reservation.booking.domain.Booking;
import com.reservation.booking.domain.BookingId;
import com.reservation.booking.domain.Contact;
import com.reservation.platform.concurrency.ExpectedVersion;
import com.reservation.platform.idempotency.IdempotencyKey;
import com.reservation.platform.idempotency.IdempotentRequests;
import com.reservation.platform.idempotency.IdempotentRequests.Outcome;
import com.reservation.platform.security.AuthenticatedUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.net.URI;
import java.time.Clock;
import java.time.LocalDate;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.format.annotation.DateTimeFormat.ISO;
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
 * Rezervasyon REST API'si, sürüm 1 (ADR-0046, ödeme ADR-0047, iptal ADR-0094). Müşteri yalnızca kendi rezervasyonlarını görür; başkasınınki "yok".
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

    /** İptal isteğinin özeti: yalnızca yol; aynı anahtar başka bir rezervasyona kullanılırsa 422. */
    record CancellationAttempt(UUID bookingId) {}

    static final String ETAG = "Rezervasyonun sürümü (ADR-0028); iptal isteğinde If-Match ile geri gönderilir";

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
            headers =
                    @Header(name = "Location", description = "Rezervasyonun adresi", schema = @Schema(type = "string")))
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
            summary = "Rezervasyonun ödemesini ister",
            description =
                    "Ödeme beklemeden kabul edilir (202): rezervasyon PAYING olur, para alınması ve satış olaylarla"
                            + " ilerler (ADR-0074). Sonuç rezervasyonun kendisinden okunur (GET, `Location`): para alınıp"
                            + " satılırsa CONFIRMED; satılamazsa para iade edilir, FAILED; para alınamazsa (ret, sağlayıcıya"
                            + " ulaşılamadı) yeniden PENDING_PAYMENT, nedeni `paymentFailure`'da, başka bir yöntemle ve yeni bir"
                            + " anahtarla denenir. Aynı Idempotency-Key ile tekrarlanan istek yeniden ödeme istemez,"
                            + " rezervasyonun şimdiki halini döner (`Idempotent-Replayed: true`).")
    @ApiResponse(
            responseCode = "202",
            description = "Ödeme istendi (PAYING); sonucu `Location`'daki rezervasyondan sorgulayın",
            headers =
                    @Header(name = "Location", description = "Rezervasyonun adresi", schema = @Schema(type = "string")))
    @ApiResponse(
            responseCode = "400",
            description = "Gövde geçersiz (`PLT-VAL-0001`), Idempotency-Key yok ya da geçersiz (`PLT-VAL-0011`)")
    @ApiResponse(responseCode = "404", description = "Rezervasyon yok ya da başkasının (`BKG-BUS-0003`)")
    @ApiResponse(
            responseCode = "409",
            description = "Rezervasyon ödeme beklemiyor: ödendi, düştü ya da ödemesi sürüyor (`BKG-BUS-0004`)")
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
        URI location = ServletUriComponentsBuilder.fromCurrentContextPath()
                .path("/api/v1/bookings/{id}")
                .buildAndExpand(body.id())
                .toUri();
        ResponseEntity.BodyBuilder accepted = ResponseEntity.accepted().location(location);
        if (outcome.replayed()) {
            accepted.header(REPLAYED, "true");
        }
        return accepted.body(body);
    }

    @PostMapping(path = "/{id}/cancel", version = "1")
    @PreAuthorize("hasRole('CUSTOMER')")
    @Operation(
            operationId = "cancelBooking",
            summary = "Onaylı rezervasyonun iptalini ister",
            description = "Beklemeden kabul edilir (202): rezervasyon CANCELLING olur, satışın geri alınması ve iade"
                    + " olaylarla ilerler (ADR-0094). Sonuç rezervasyonun kendisinden okunur (GET, `Location`): satış"
                    + " geri alınıp para iade edilirse CANCELLED; inventory geri almayı reddederse (etkinlik ya da aralık"
                    + " başlamış) yeniden CONFIRMED. Yalnızca CONFIRMED rezervasyon iptal edilir; ödeme bekleyen"
                    + " rezervasyon için tutma bırakılır. `If-Match` isteğe bağlı: rezervasyonun ETag'i tutmazsa 412."
                    + " Aynı Idempotency-Key ile tekrarlanan istek yeniden iptal istemez, rezervasyonun şimdiki halini"
                    + " döner (`Idempotent-Replayed: true`).")
    @ApiResponse(
            responseCode = "202",
            description = "İptal istendi (CANCELLING); sonucu `Location`'daki rezervasyondan sorgulayın",
            headers = {
                @Header(name = "Location", description = "Rezervasyonun adresi", schema = @Schema(type = "string")),
                @Header(name = "ETag", description = ETAG, schema = @Schema(type = "string"))
            })
    @ApiResponse(responseCode = "400", description = "Idempotency-Key yok ya da geçersiz (`PLT-VAL-0011`)")
    @ApiResponse(responseCode = "404", description = "Rezervasyon yok ya da başkasının (`BKG-BUS-0003`)")
    @ApiResponse(
            responseCode = "409",
            description =
                    "Rezervasyon onaylı değil: ödeme bekliyor, ödemesi ya da iptali sürüyor, satılamadı, düştü ya da"
                            + " zaten iptal edildi (`BKG-BUS-0008`)")
    @ApiResponse(responseCode = "412", description = "`If-Match` rezervasyonun sürümüyle tutmuyor (`PLT-BUS-0002`)")
    ResponseEntity<BookingResponse> cancel(
            @PathVariable UUID id, IdempotencyKey key, ExpectedVersion expected, AuthenticatedUser user) {
        Outcome<BookingId> outcome = idempotent.run(
                "booking-cancel:" + user.id(),
                key,
                new CancellationAttempt(id),
                BookingId.class,
                () -> commands.cancel(new BookingId(id), user.id(), expected).id());
        Booking booking = queries.get(outcome.value(), user.id());
        URI location = ServletUriComponentsBuilder.fromCurrentContextPath()
                .path("/api/v1/bookings/{id}")
                .buildAndExpand(booking.id().value())
                .toUri();
        ResponseEntity.BodyBuilder accepted =
                ResponseEntity.accepted().location(location).eTag(ExpectedVersion.etag(booking.version()));
        if (outcome.replayed()) {
            accepted.header(REPLAYED, "true");
        }
        return accepted.body(BookingResponse.from(booking, clock.instant()));
    }

    @GetMapping(path = "/daily-totals", version = "1")
    @PreAuthorize("hasRole('SERVICE')")
    @Operation(
            operationId = "bookingDailyTotals",
            summary = "Günün açılan rezervasyonlarının durum başına sayısı ve tutarı (servis hesabı)",
            description = "Okuma modelinin günlük mutabakatı için (ADR-0087). Gün UTC; durum ve para birimi başına bir"
                    + " satır, rezervasyon olmayan durum yok.")
    @ApiResponse(responseCode = "200", description = "Günün toplamları")
    @ApiResponse(responseCode = "403", description = "Servis hesabı değil (`PLT-SEC-0002`)")
    DailyTotalsResponse dailyTotals(
            @Parameter(description = "Gün, UTC (ör. 2026-12-23)") @RequestParam @DateTimeFormat(iso = ISO.DATE)
                    LocalDate day) {
        return DailyTotalsResponse.from(day, queries.dailyTotals(day));
    }

    @GetMapping(path = "/{id}", version = "1")
    @PreAuthorize("hasRole('CUSTOMER')")
    @Operation(operationId = "getBooking", summary = "Kendi rezervasyonunu döner")
    @ApiResponse(
            responseCode = "200",
            description = "Rezervasyon",
            headers = @Header(name = "ETag", description = ETAG, schema = @Schema(type = "string")))
    @ApiResponse(responseCode = "404", description = "Rezervasyon yok ya da başkasının (`BKG-BUS-0003`)")
    ResponseEntity<BookingResponse> get(@PathVariable UUID id, AuthenticatedUser user) {
        Booking booking = queries.get(new BookingId(id), user.id());
        return ResponseEntity.ok()
                .eTag(ExpectedVersion.etag(booking.version()))
                .body(BookingResponse.from(booking, clock.instant()));
    }

    @GetMapping(version = "1")
    @PreAuthorize("hasRole('CUSTOMER')")
    @Operation(
            operationId = "listBookings",
            summary = "Kendi rezervasyonlarını sayfa sayfa listeler",
            description = "Eskiden yeniye; `newestFirst=true` ile yeniden eskiye. Sonraki sayfa için yanıttaki next"
                    + " değeri after olarak, aynı sırayla gönderilir.")
    @ApiResponse(responseCode = "200", description = "Bir sayfa rezervasyon")
    @ApiResponse(responseCode = "400", description = "limit 1 ile 100 arasında değil (`PLT-VAL-0001`)")
    BookingPageResponse list(
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int limit,
            @RequestParam(required = false) @Nullable UUID after,
            @Parameter(description = "Yeniden eskiye sırala (ADR-0099)") @RequestParam(defaultValue = "false")
                    boolean newestFirst,
            AuthenticatedUser user) {
        var page = queries.list(after == null ? null : new BookingId(after), limit, newestFirst, user.id());
        return BookingPageResponse.from(page, clock.instant());
    }
}
