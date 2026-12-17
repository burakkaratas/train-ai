package com.ticketing.event.application.port.in;

import com.ticketing.event.domain.Requester;
import com.ticketing.event.domain.Section;
import com.ticketing.event.domain.Venue;
import java.util.List;

/** Giriş portu: salon tanımlamak (ADR-0031). Salon tanımlandıktan sonra değişmez; değiştiren komut yok. */
public interface VenueCommands {

    /** Salonun sahibi, isteği yapan kullanıcı olur. */
    Venue define(DefineVenueCommand command, Requester requester);

    record DefineVenueCommand(String name, List<Section> sections) {}
}
