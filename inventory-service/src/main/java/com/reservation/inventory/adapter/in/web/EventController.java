package com.reservation.inventory.adapter.in.web;

import com.reservation.inventory.application.port.in.EventCommands;
import com.reservation.inventory.application.port.in.EventCommands.CreateEventCommand;
import com.reservation.inventory.application.port.in.EventQueries;
import com.reservation.inventory.domain.Event;
import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.Requester;
import com.reservation.inventory.domain.ResourceId;
import com.reservation.inventory.domain.SectionCode;
import com.reservation.platform.concurrency.ExpectedVersion;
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
 * Etkinlik REST API'si, sürüm 1 (ADR-0011).
 *
 * <p>Kurallar:
 *
 * <ul>
 *   <li>Sürüm yolda: {@code /api/v1/...}. Spring Framework 7'nin yerleşik versiyonlaması {@code version = "1"}
 *       özniteliğiyle eşler; desteklenmeyen sürüm (ör. {@code /api/v9}) 400 döner. Eşleme {@code v{version}}
 *       yazılır, {@code {version}} değil (ADR-0015): yalnızca {@code /api/v1} geçerli adrestir ({@code /api/1} ve
 *       {@code /api/V1} 404) ve OpenAPI belgesi yolu doğru yazar.
 *   <li>Kaynaklar çoğul isimdir: {@code /events}. Kimlik UUID v7'dir.
 *   <li>Değişiklik CRUD alanı güncellemesiyle değil, iş anlamı taşıyan <b>komutlarla</b> yapılır:
 *       {@code POST /events/{id}/publish}, {@code /reschedule}, {@code /cancel}.
 *   <li>Oluşturma {@code 201 Created} ve {@code Location} başlığı döner.
 *   <li>Liste cursor ile sayfalanır: {@code ?limit=20&after=<id>}.
 *   <li>Tek etkinlik yanıtı sürümü {@code ETag} başlığında taşır; değiştiren komutlar {@code If-Match} alabilir
 *       (ADR-0028). Başlık ve 412 belgeye platformdan kendiliğinden girer.
 *   <li>Yetki (ADR-0014): rol uç noktada ({@code @PreAuthorize}), sahiplik domain'de. Okuma CUSTOMER, değiştirme
 *       PROVIDER ister; hiyerarşi sayesinde ADMIN her ikisine de girer.
 *   <li>Belge (ADR-0015): {@code @Operation} her işlemin kalıcı adını ({@code operationId}; üretilen istemcide metot
 *       adı olur, Java metodunun adı değişse de değişmez) ve özetini verir. {@code @ApiResponse}, koddan
 *       çıkarılamayan yanıtları yazar: 201 ve iş kurallarından gelen 400/404/409, hata kodlarıyla. Hata gövdesi
 *       her zaman ProblemDetail'dir (ADR-0016), burada yazılmaz. Rol, 401 ve 403 belgeye
 *       {@code @PreAuthorize}'dan kendiliğinden girer.
 * </ul>
 *
 * <p>Controller HTTP'yi çevirir, iş kuralı içermez: istek DTO'su -> komut, domain nesnesi -> yanıt DTO'su.
 */
@Tag(name = "events", description = "Etkinlikler: oluşturma, yayınlama, erteleme, iptal, listeleme ve slotlar")
@RestController
@RequestMapping("/api/v{version}/events")
class EventController {

    private static final String ETAG = "Etkinliğin sürümü, ör. `\"0\"`. Değiştiren komutun If-Match başlığına yazılır.";

    private final EventCommands commands;
    private final EventQueries queries;

    EventController(EventCommands commands, EventQueries queries) {
        this.commands = commands;
        this.queries = queries;
    }

    @PostMapping(version = "1")
    @PreAuthorize("hasRole('PROVIDER')")
    @Operation(
            operationId = "createEvent",
            summary = "Taslak etkinlik oluşturur",
            description = "Etkinlik DRAFT durumunda doğar ve yayınlanana kadar yalnızca sahibi ile ADMIN görür."
                    + " Sahibi, token'daki kullanıcıdır.")
    @ApiResponse(
            responseCode = "201",
            description = "Oluşturuldu",
            headers = {
                @Header(name = "Location", description = "Yeni etkinliğin adresi", schema = @Schema(type = "string")),
                @Header(name = "ETag", description = ETAG, schema = @Schema(type = "string"))
            })
    @ApiResponse(
            responseCode = "400",
            description =
                    "Gövde geçersiz (`PLT-VAL-0001`), başlangıç zamanı geçmişte (`INV-VAL-0004`), bitiş başlangıçtan"
                            + " sonra değil (`INV-VAL-0024`) ya da fiyatlar"
                            + " kaynağın bölümleriyle uyuşmuyor (`INV-VAL-0012`, `INV-VAL-0013`, `INV-VAL-0018`), tutar ya da para"
                            + " birimi geçersiz (`INV-VAL-0014`, `INV-VAL-0015`, `INV-VAL-0016`, `INV-VAL-0019`)")
    @ApiResponse(responseCode = "403", description = "Kaynak başkasının (`INV-BUS-0007`)")
    @ApiResponse(responseCode = "409", description = "Kaynakta slot yok (`INV-BUS-0015`)")
    @ApiResponse(responseCode = "404", description = "Kaynak yok (`INV-BUS-0006`)")
    ResponseEntity<EventResponse> create(@Valid @RequestBody CreateEventRequest request, AuthenticatedUser user) {
        var event = commands.create(
                new CreateEventCommand(
                        request.name(),
                        new ResourceId(request.resourceId()),
                        request.startsAt(),
                        request.endsAt(),
                        request.sectionPrices(),
                        request.saleOpensAt()),
                requester(user));
        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}")
                .buildAndExpand(event.id())
                .toUri();
        return ResponseEntity.created(location).eTag(etag(event)).body(EventResponse.from(event));
    }

    /**
     * SERVICE da okur (ADR-0057): booking, sağlayıcısı yazılmamış eski rezervasyonları etkinliğin sağlayıcısıyla
     * doldurur. Servis yönetici değil: başkasının taslağı ona da "yok".
     */
    @GetMapping(path = "/{id}", version = "1")
    @PreAuthorize("hasAnyRole('CUSTOMER', 'SERVICE')")
    @Operation(operationId = "getEvent", summary = "Tek etkinliği döner")
    @ApiResponse(
            responseCode = "200",
            description = "Etkinlik",
            headers = @Header(name = "ETag", description = ETAG, schema = @Schema(type = "string")))
    @ApiResponse(
            responseCode = "404",
            description = "Etkinlik yok ya da başkasının taslağı (`INV-BUS-0001`). İkisi ayırt edilmez: taslağın"
                    + " varlığı sızmaz.")
    ResponseEntity<EventResponse> get(@PathVariable UUID id, AuthenticatedUser user) {
        return withVersion(queries.get(new EventId(id), requester(user)));
    }

    @GetMapping(version = "1")
    @PreAuthorize("hasRole('CUSTOMER')")
    @Operation(
            operationId = "listEvents",
            summary = "Etkinlikleri sayfa sayfa listeler",
            description = "Kullanıcının görebildiği etkinlikler: yayınlanmış ve iptal edilmiş olanlar ile kendi"
                    + " taslakları, eskiden yeniye. mine=true: yalnızca kullanıcının kendi etkinlikleri, taslaklar ve iptal"
                    + " edilenler dahil, yeniden eskiye (ADR-0098); sahip token'dan gelir. Sonraki sayfa için yanıttaki"
                    + " next değeri after olarak gönderilir.")
    @ApiResponse(responseCode = "200", description = "Bir sayfa etkinlik")
    @ApiResponse(responseCode = "400", description = "limit 1 ile 100 arasında değil (`PLT-VAL-0001`)")
    EventPageResponse list(
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int limit,
            @RequestParam(required = false) @Nullable UUID after,
            @Parameter(description = "true: yalnızca token'daki kullanıcının kendi etkinlikleri, yeniden eskiye")
                    @RequestParam(defaultValue = "false")
                    boolean mine,
            AuthenticatedUser user) {
        var cursor = after == null ? null : new EventId(after);
        return EventPageResponse.from(
                mine
                        ? queries.listOwned(cursor, limit, requester(user))
                        : queries.list(cursor, limit, requester(user)));
    }

    @GetMapping(path = "/{id}/sections/{section}/slots", version = "1")
    @PreAuthorize("hasRole('CUSTOMER')")
    @Operation(
            operationId = "listSectionSlots",
            summary = "Bir bölümün fiyatını ve slotlarını döner",
            description = "Slotlar sıra ve numara sırasıyla. Tutulmuş slot HELD görünür, kimin tuttuğu yazılmaz;"
                    + " Redis'e ulaşılamazsa yalnızca tabloya yazılmış tutmalar görünür.")
    @ApiResponse(responseCode = "200", description = "Bölümün fiyatı ve slotları")
    @ApiResponse(
            responseCode = "400",
            description = "Kaynakta böyle bir bölüm yok (`INV-VAL-0013`) ya da kod geçersiz (`INV-VAL-0019`)")
    @ApiResponse(responseCode = "404", description = "Etkinlik yok ya da başkasının taslağı (`INV-BUS-0001`)")
    @ApiResponse(
            responseCode = "409",
            description = "Etkinlik taslak; slotlar yayınlanınca oluşur (`INV-BUS-0008`). Bölüm ayakta, slotu yok;"
                    + " havuzundan adet tutulur (`INV-BUS-0018`)")
    SectionSlotsResponse slots(@PathVariable UUID id, @PathVariable String section, AuthenticatedUser user) {
        return SectionSlotsResponse.from(queries.slots(new EventId(id), new SectionCode(section), requester(user)));
    }

    @PostMapping(path = "/{id}/publish", version = "1")
    @PreAuthorize("hasRole('PROVIDER')")
    @Operation(
            operationId = "publishEvent",
            summary = "Taslağı yayınlar; etkinlik herkese görünür olur",
            description = "Etkinliğin slotları kaynağın düzeninden bu anda oluşur, hepsi AVAILABLE.")
    @ApiResponse(
            responseCode = "200",
            description = "Yayınlandı",
            headers = @Header(name = "ETag", description = ETAG, schema = @Schema(type = "string")))
    @ApiResponse(responseCode = "404", description = "Etkinlik yok ya da başkasının taslağı (`INV-BUS-0001`)")
    @ApiResponse(
            responseCode = "409",
            description = "Etkinlik taslak değil (`INV-BUS-0002`) ya da kaynakta aynı aralıkta yayınlanmış başka bir"
                    + " etkinlik var (`INV-BUS-0013`)")
    ResponseEntity<EventResponse> publish(@PathVariable UUID id, ExpectedVersion expected, AuthenticatedUser user) {
        return withVersion(commands.publish(new EventId(id), expected, requester(user)));
    }

    @PostMapping(path = "/{id}/reschedule", version = "1")
    @PreAuthorize("hasRole('PROVIDER')")
    @Operation(operationId = "rescheduleEvent", summary = "Etkinliği yeni bir zamana erteler")
    @ApiResponse(
            responseCode = "200",
            description = "Ertelendi",
            headers = @Header(name = "ETag", description = ETAG, schema = @Schema(type = "string")))
    @ApiResponse(
            responseCode = "400",
            description = "Yeni zaman geçmişte (`INV-VAL-0004`) ya da gövde geçersiz (`PLT-VAL-0001`)")
    @ApiResponse(responseCode = "404", description = "Etkinlik yok ya da başkasının taslağı (`INV-BUS-0001`)")
    @ApiResponse(
            responseCode = "409",
            description = "Etkinlik iptal edilmiş (`INV-BUS-0003`) ya da yeni aralıkta kaynak dolu (`INV-BUS-0013`)")
    ResponseEntity<EventResponse> reschedule(
            @PathVariable UUID id,
            @Valid @RequestBody RescheduleEventRequest request,
            ExpectedVersion expected,
            AuthenticatedUser user) {
        return withVersion(commands.reschedule(new EventId(id), request.startsAt(), expected, requester(user)));
    }

    @PostMapping(path = "/{id}/cancel", version = "1")
    @PreAuthorize("hasRole('PROVIDER')")
    @Operation(operationId = "cancelEvent", summary = "Etkinliği iptal eder")
    @ApiResponse(
            responseCode = "200",
            description = "İptal edildi",
            headers = @Header(name = "ETag", description = ETAG, schema = @Schema(type = "string")))
    @ApiResponse(responseCode = "404", description = "Etkinlik yok ya da başkasının taslağı (`INV-BUS-0001`)")
    @ApiResponse(responseCode = "409", description = "Etkinlik zaten iptal edilmiş (`INV-BUS-0003`)")
    ResponseEntity<EventResponse> cancel(@PathVariable UUID id, ExpectedVersion expected, AuthenticatedUser user) {
        return withVersion(commands.cancel(new EventId(id), expected, requester(user)));
    }

    /** Tek etkinlik yanıtı, sürümü {@code ETag} başlığında (ADR-0028). */
    private static ResponseEntity<EventResponse> withVersion(Event event) {
        return ResponseEntity.ok().eTag(etag(event)).body(EventResponse.from(event));
    }

    private static String etag(Event event) {
        return ExpectedVersion.etag(event.version());
    }

    /** Token'daki kullanıcı -> domain'in kavramı. Domain Spring Security'yi bilmez (ADR-0010, ADR-0014). */
    private static Requester requester(AuthenticatedUser user) {
        return new Requester(user.id(), user.isAdmin());
    }
}
