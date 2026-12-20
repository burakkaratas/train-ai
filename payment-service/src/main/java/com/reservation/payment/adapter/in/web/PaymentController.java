package com.reservation.payment.adapter.in.web;

import com.reservation.payment.application.port.in.PaymentCommands;
import com.reservation.payment.application.port.in.PaymentQueries;
import com.reservation.payment.domain.PaymentId;
import com.reservation.platform.idempotency.IdempotencyKey;
import com.reservation.platform.idempotency.IdempotentRequests;
import com.reservation.platform.idempotency.IdempotentRequests.Outcome;
import com.reservation.platform.security.AuthenticatedService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.UUID;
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
 * Ödeme REST API'si, sürüm 1 (ADR-0047). Yalnızca servisler çağırır (booking-service); müşteri ödemeyi booking'in
 * {@code POST /bookings/{id}/payment} uç noktasıyla yapar.
 *
 * <p>Para alan istek {@code Idempotency-Key} ister. Anahtar çağıran servisle birlikte saklanır
 * ({@code payments:<clientId>}): iki servisin aynı anahtarı birbirine karışmaz. Saklanan sonuç ödemenin kimliğidir;
 * tekrarlanan istek ödemeyi güncel durumuyla okur.
 */
@Tag(name = "payments", description = "Ödeme: rezervasyonun parasının alınması ve iadesi")
@RestController
@RequestMapping("/api/v{version}/payments")
class PaymentController {

    /** Yanıt tekrarlanan bir isteğin: iş yeniden yapılmadı. */
    static final String REPLAYED = "Idempotent-Replayed";

    private final PaymentCommands commands;
    private final PaymentQueries queries;
    private final IdempotentRequests idempotent;

    PaymentController(PaymentCommands commands, PaymentQueries queries, IdempotentRequests idempotent) {
        this.commands = commands;
        this.queries = queries;
        this.idempotent = idempotent;
    }

    @PostMapping(version = "1")
    @PreAuthorize("hasRole('SERVICE')")
    @Operation(
            operationId = "createPayment",
            summary = "Rezervasyonun parasını alır",
            description = "Sonuç CAPTURED ya da DECLINED; ikisi de 201. Aynı Idempotency-Key ve aynı gövdeyle"
                    + " tekrarlanan istek parayı yeniden almaz, aynı ödemeyi döner (200, `Idempotent-Replayed: true`).")
    @ApiResponse(
            responseCode = "201",
            description = "Ödeme yapıldı: para alındı ya da reddedildi",
            headers = @Header(name = "Location", description = "Ödemenin adresi"))
    @ApiResponse(
            responseCode = "200",
            description = "Tekrarlanan istek: ilk isteğin ödemesi, güncel durumuyla",
            headers = @Header(name = REPLAYED, description = "`true`"))
    @ApiResponse(
            responseCode = "400",
            description = "Gövde geçersiz (`PLT-VAL-0001`), para birimi ISO 4217'de yok (`PAY-VAL-0001`),"
                    + " Idempotency-Key yok ya da geçersiz (`PLT-VAL-0011`)")
    @ApiResponse(responseCode = "403", description = "Servis değil (`PLT-SEC-0002`)")
    @ApiResponse(
            responseCode = "409",
            description = "Rezervasyonun sürmekte olan ya da alınmış bir ödemesi var (`PAY-BUS-0001`)")
    @ApiResponse(
            responseCode = "502",
            description = "Ödeme sağlayıcısına ulaşılamıyor; para alınmadı, aynı anahtarla yeniden denenebilir"
                    + " (`PAY-API-0001`)")
    ResponseEntity<PaymentResponse> create(
            @Valid @RequestBody CreatePaymentRequest request, IdempotencyKey key, AuthenticatedService caller) {
        Outcome<PaymentId> outcome = idempotent.run(
                "payments:" + caller.clientId(),
                key,
                request,
                PaymentId.class,
                () -> commands.pay(
                                request.bookingId(),
                                request.customerId(),
                                request.providerId(),
                                request.amount().money(),
                                request.method())
                        .id());
        PaymentResponse body = PaymentResponse.from(queries.get(outcome.value()));
        if (outcome.replayed()) {
            return ResponseEntity.ok().header(REPLAYED, "true").body(body);
        }
        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}")
                .buildAndExpand(body.id())
                .toUri();
        return ResponseEntity.created(location).body(body);
    }

    @GetMapping(version = "1")
    @PreAuthorize("hasRole('SERVICE')")
    @Operation(
            operationId = "listPayments",
            summary = "Rezervasyonun ödemelerini döner",
            description = "Açılış sırasıyla; etkin olan (PENDING ya da CAPTURED) en çok biridir. booking-service'in"
                    + " süre aşımı işi, parası alınmış ama rezervasyona yazılamamış ödemeyi böyle bulur.")
    @ApiResponse(responseCode = "200", description = "Ödemeler; yoksa boş liste")
    @ApiResponse(responseCode = "400", description = "bookingId yok ya da UUID değil (`PLT-VAL-0002`)")
    @ApiResponse(responseCode = "403", description = "Servis değil (`PLT-SEC-0002`)")
    PaymentListResponse list(@RequestParam UUID bookingId) {
        return PaymentListResponse.from(queries.listByBooking(bookingId));
    }

    /**
     * Geçiş uç noktası (ADR-0057, genişlet, doldur, daralt): sütun {@code NOT NULL} olunca (daraltma) kaldırılır; belgede
     * {@code deprecated}.
     */
    @PostMapping(path = "/provider-assignments", version = "1")
    @PreAuthorize("hasRole('SERVICE')")
    @Operation(
            operationId = "assignPaymentProvider",
            summary = "Rezervasyonun eski ödemelerine sağlayıcısını yazar",
            deprecated = true,
            description =
                    "Sağlayıcısı yazılmamış (step-05.15'ten önce açılmış) ödemelere yazılır; yazılmışa dokunulmaz,"
                            + " ödemesi olmayan rezervasyon için bir şey yapılmaz. Tekrarlanabilir. booking-service'in"
                            + " doldurma işi çağırır; geçiş bitince kaldırılır.")
    @ApiResponse(responseCode = "204", description = "Yazıldı ya da yazılacak ödeme yoktu")
    @ApiResponse(responseCode = "400", description = "Gövde geçersiz (`PLT-VAL-0001`)")
    @ApiResponse(responseCode = "403", description = "Servis değil (`PLT-SEC-0002`)")
    ResponseEntity<Void> assignProvider(@Valid @RequestBody ProviderAssignmentRequest request) {
        commands.assignProvider(request.bookingId(), request.providerId());
        return ResponseEntity.noContent().build();
    }

    @GetMapping(path = "/{id}", version = "1")
    @PreAuthorize("hasRole('SERVICE')")
    @Operation(operationId = "getPayment", summary = "Ödemeyi döner")
    @ApiResponse(responseCode = "200", description = "Ödeme")
    @ApiResponse(responseCode = "403", description = "Servis değil (`PLT-SEC-0002`)")
    @ApiResponse(responseCode = "404", description = "Ödeme yok (`PAY-BUS-0002`)")
    PaymentResponse get(@PathVariable UUID id) {
        return PaymentResponse.from(queries.get(new PaymentId(id)));
    }

    @PostMapping(path = "/{id}/refund", version = "1")
    @PreAuthorize("hasRole('SERVICE')")
    @Operation(
            operationId = "refundPayment",
            summary = "Alınmış parayı geri verir",
            description = "Durumla tekrarlanabilir: iade edilmiş ödemeye tekrarlanan istek aynı ödemeyi döner, para"
                    + " ikinci kez geri verilmez. Anahtar gerekmez.")
    @ApiResponse(responseCode = "200", description = "İade edildi ya da zaten edilmişti")
    @ApiResponse(responseCode = "403", description = "Servis değil (`PLT-SEC-0002`)")
    @ApiResponse(responseCode = "404", description = "Ödeme yok (`PAY-BUS-0002`)")
    @ApiResponse(responseCode = "409", description = "Para alınmamış: reddedilmiş ya da başarısız (`PAY-BUS-0003`)")
    @ApiResponse(
            responseCode = "502",
            description = "Ödeme sağlayıcısına ulaşılamıyor; ödeme alınmış kalır, yeniden denenebilir (`PAY-API-0001`)")
    PaymentResponse refund(@PathVariable UUID id) {
        return PaymentResponse.from(commands.refund(new PaymentId(id)));
    }
}
