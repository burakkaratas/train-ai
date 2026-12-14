package com.ticketing.event.adapter.in.web;

import com.ticketing.event.application.port.in.EventCommands;
import com.ticketing.event.application.port.in.EventCommands.CreateEventCommand;
import com.ticketing.event.application.port.in.EventQueries;
import com.ticketing.event.domain.EventId;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.net.URI;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseEntity;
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
 *       özniteliğiyle eşler; desteklenmeyen sürüm (ör. {@code /api/v9}) 400 döner.
 *   <li>Kaynaklar çoğul isimdir: {@code /events}. Kimlik UUID v7'dir.
 *   <li>Değişiklik CRUD alanı güncellemesiyle değil, iş anlamı taşıyan <b>komutlarla</b> yapılır:
 *       {@code POST /events/{id}/publish}, {@code /reschedule}, {@code /cancel}.
 *   <li>Oluşturma {@code 201 Created} ve {@code Location} başlığı döner.
 *   <li>Liste cursor ile sayfalanır: {@code ?limit=20&after=<id>}.
 * </ul>
 *
 * <p>Controller HTTP'yi çevirir, iş kuralı içermez: istek DTO'su -> komut, domain nesnesi -> yanıt DTO'su.
 */
@RestController
@RequestMapping("/api/{version}/events")
class EventController {

    private final EventCommands commands;
    private final EventQueries queries;

    EventController(EventCommands commands, EventQueries queries) {
        this.commands = commands;
        this.queries = queries;
    }

    @PostMapping(version = "1")
    ResponseEntity<EventResponse> create(@Valid @RequestBody CreateEventRequest request) {
        var event = commands.create(
                new CreateEventCommand(request.name(), request.venue(), request.startsAt(), request.capacity()));
        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}")
                .buildAndExpand(event.id())
                .toUri();
        return ResponseEntity.created(location).body(EventResponse.from(event));
    }

    @GetMapping(path = "/{id}", version = "1")
    ResponseEntity<EventResponse> get(@PathVariable UUID id) {
        return ResponseEntity.of(queries.find(new EventId(id)).map(EventResponse::from));
    }

    @GetMapping(version = "1")
    EventPageResponse list(
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int limit,
            @RequestParam(required = false) @Nullable UUID after) {
        var page = queries.list(after == null ? null : new EventId(after), limit);
        return EventPageResponse.from(page);
    }

    @PostMapping(path = "/{id}/publish", version = "1")
    EventResponse publish(@PathVariable UUID id) {
        return EventResponse.from(commands.publish(new EventId(id)));
    }

    @PostMapping(path = "/{id}/reschedule", version = "1")
    EventResponse reschedule(@PathVariable UUID id, @Valid @RequestBody RescheduleEventRequest request) {
        return EventResponse.from(commands.reschedule(new EventId(id), request.startsAt()));
    }

    @PostMapping(path = "/{id}/cancel", version = "1")
    EventResponse cancel(@PathVariable UUID id) {
        return EventResponse.from(commands.cancel(new EventId(id)));
    }
}
