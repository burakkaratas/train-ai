package com.reservation.e2e;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Bildirimin müşteriye ulaştığı yer (ADR-0072): notification-service e-postayı Mailpit'e gönderir. Arama API'si
 * gövdede de arar: rezervasyon numarası yeter.
 */
final class Mailpit {

    private final Gateway gateway;
    private final URI api;

    Mailpit(Gateway gateway, URI api) {
        this.gateway = gateway;
        this.api = api;
    }

    /** Rezervasyonun alıcıya giden e-postalarının konuları, geliş sırası önemsiz. */
    List<String> subjects(String bookingId, String recipient) {
        var response = gateway.getJson(
                        api.resolve("/api/v1/search?query=" + URLEncoder.encode(bookingId, StandardCharsets.UTF_8)))
                .expect(200);
        List<String> subjects = new ArrayList<>();
        for (var message : response.body().path("messages")) {
            for (var to : message.path("To")) {
                if (recipient.equals(to.path("Address").asString())) {
                    subjects.add(message.path("Subject").asString());
                }
            }
        }
        return subjects;
    }
}
