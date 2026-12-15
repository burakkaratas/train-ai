package com.ticketing.event.adapter.in.web;

import com.ticketing.event.application.port.in.EventCommands;
import com.ticketing.event.application.port.in.EventCommands.CreateEventCommand;
import com.ticketing.event.application.port.in.EventQueries;
import com.ticketing.event.domain.EventId;
import com.ticketing.event.domain.Requester;
import com.ticketing.platform.security.AuthenticatedUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.headers.Header;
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
 *   <li>Yetki (ADR-0014): rol uç noktada ({@code @PreAuthorize}), sahiplik domain'de. Okuma CUSTOMER, değiştirme
 *       ORGANIZER ister; hiyerarşi sayesinde ADMIN her ikisine de girer.
 *   <li>Belge (ADR-0015): {@code @Operation} her işlemin kalıcı adını ({@code operationId}; üretilen istemcide metot
 *       adı olur, Java metodunun adı değişse de değişmez) ve özetini verir. {@code @ApiResponse}, koddan
 *       çıkarılamayan yanıtları yazar: 201 ve iş kurallarından gelen 400/404/409, hata kodlarıyla. Hata gövdesi
 *       her zaman ProblemDetail'dir (ADR-0016), burada yazılmaz. Rol, 401 ve 403 belgeye
 *       {@code @PreAuthorize}'dan kendiliğinden girer.
 * </ul>
 *
 * <p>Controller HTTP'yi çevirir, iş kuralı içermez: istek DTO'su -> komut, domain nesnesi -> yanıt DTO'su.
 */
@Tag(name = "events", description = "Etkinlikler: oluşturma, yayınlama, erteleme, iptal ve listeleme")
@RestController
@RequestMapping("/api/v{version}/events")
class EventController {

    private final EventCommands commands;
    private final EventQueries queries;

    EventController(EventCommands commands, EventQueries queries) {
        this.commands = commands;
        this.queries = queries;
    }

    @PostMapping(version = "1")
    @PreAuthorize("hasRole('ORGANIZER')")
    @Operation(
            operationId = "createEvent",
            summary = "Taslak etkinlik oluşturur",
            description = "Etkinlik DRAFT durumunda doğar ve yayınlanana kadar yalnızca sahibi ile ADMIN görür."
                    + " Sahibi, token'daki kullanıcıdır.")
    @ApiResponse(
            responseCode = "201",
            description = "Oluşturuldu",
            headers = @Header(name = "Location", description = "Yeni etkinliğin adresi"))
    @ApiResponse(
            responseCode = "400",
            description = "Gövde geçersiz (`PLT-VAL-0001`) ya da başlangıç zamanı geçmişte (`EVT-VAL-0004`)")
    ResponseEntity<EventResponse> create(@Valid @RequestBody CreateEventRequest request, AuthenticatedUser user) {
        var event = commands.create(
                new CreateEventCommand(request.name(), request.venue(), request.startsAt(), request.capacity()),
                requester(user));
        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}")
                .buildAndExpand(event.id())
                .toUri();
        return ResponseEntity.created(location).body(EventResponse.from(event));
    }

    @GetMapping(path = "/{id}", version = "1")
    @PreAuthorize("hasRole('CUSTOMER')")
    @Operation(operationId = "getEvent", summary = "Tek etkinliği döner")
    @ApiResponse(responseCode = "200", description = "Etkinlik")
    @ApiResponse(
            responseCode = "404",
            description = "Etkinlik yok ya da başkasının taslağı (`EVT-BUS-0001`). İkisi ayırt edilmez: taslağın"
                    + " varlığı sızmaz.")
    ResponseEntity<EventResponse> get(@PathVariable UUID id, AuthenticatedUser user) {
        return ResponseEntity.ok(EventResponse.from(queries.get(new EventId(id), requester(user))));
    }

    @GetMapping(version = "1")
    @PreAuthorize("hasRole('CUSTOMER')")
    @Operation(
            operationId = "listEvents",
            summary = "Etkinlikleri sayfa sayfa listeler",
            description = "Kullanıcının görebildiği etkinlikler: yayınlanmış ve iptal edilmiş olanlar ile kendi"
                    + " taslakları. Sonraki sayfa için yanıttaki next değeri after olarak gönderilir.")
    @ApiResponse(responseCode = "200", description = "Bir sayfa etkinlik")
    @ApiResponse(responseCode = "400", description = "limit 1 ile 100 arasında değil (`PLT-VAL-0001`)")
    EventPageResponse list(
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int limit,
            @RequestParam(required = false) @Nullable UUID after,
            AuthenticatedUser user) {
        var page = queries.list(after == null ? null : new EventId(after), limit, requester(user));
        return EventPageResponse.from(page);
    }

    @PostMapping(path = "/{id}/publish", version = "1")
    @PreAuthorize("hasRole('ORGANIZER')")
    @Operation(operationId = "publishEvent", summary = "Taslağı yayınlar; etkinlik herkese görünür olur")
    @ApiResponse(responseCode = "200", description = "Yayınlandı")
    @ApiResponse(responseCode = "404", description = "Etkinlik yok ya da başkasının taslağı (`EVT-BUS-0001`)")
    @ApiResponse(responseCode = "409", description = "Etkinlik taslak değil (`EVT-BUS-0002`)")
    EventResponse publish(@PathVariable UUID id, AuthenticatedUser user) {
        return EventResponse.from(commands.publish(new EventId(id), requester(user)));
    }

    @PostMapping(path = "/{id}/reschedule", version = "1")
    @PreAuthorize("hasRole('ORGANIZER')")
    @Operation(operationId = "rescheduleEvent", summary = "Etkinliği yeni bir zamana erteler")
    @ApiResponse(responseCode = "200", description = "Ertelendi")
    @ApiResponse(
            responseCode = "400",
            description = "Yeni zaman geçmişte (`EVT-VAL-0004`) ya da gövde geçersiz (`PLT-VAL-0001`)")
    @ApiResponse(responseCode = "404", description = "Etkinlik yok ya da başkasının taslağı (`EVT-BUS-0001`)")
    @ApiResponse(responseCode = "409", description = "Etkinlik iptal edilmiş (`EVT-BUS-0003`)")
    EventResponse reschedule(
            @PathVariable UUID id, @Valid @RequestBody RescheduleEventRequest request, AuthenticatedUser user) {
        return EventResponse.from(commands.reschedule(new EventId(id), request.startsAt(), requester(user)));
    }

    @PostMapping(path = "/{id}/cancel", version = "1")
    @PreAuthorize("hasRole('ORGANIZER')")
    @Operation(operationId = "cancelEvent", summary = "Etkinliği iptal eder")
    @ApiResponse(responseCode = "200", description = "İptal edildi")
    @ApiResponse(responseCode = "404", description = "Etkinlik yok ya da başkasının taslağı (`EVT-BUS-0001`)")
    @ApiResponse(responseCode = "409", description = "Etkinlik zaten iptal edilmiş (`EVT-BUS-0003`)")
    EventResponse cancel(@PathVariable UUID id, AuthenticatedUser user) {
        return EventResponse.from(commands.cancel(new EventId(id), requester(user)));
    }

    /** Token'daki kullanıcı -> domain'in kavramı. Domain Spring Security'yi bilmez (ADR-0010, ADR-0014). */
    private static Requester requester(AuthenticatedUser user) {
        return new Requester(user.id(), user.isAdmin());
    }
}
