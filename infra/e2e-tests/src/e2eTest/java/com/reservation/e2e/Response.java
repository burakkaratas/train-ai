package com.reservation.e2e;

import java.net.http.HttpHeaders;
import java.util.Optional;
import tools.jackson.databind.JsonNode;

/**
 * Bir isteğin sonucu: durum, gövde (JSON değilse boş nesne), başlıklar. Denetim tutmazsa hata isteği ve yanıtı yazar:
 * uçtan uca bir testin hatası yanıtın kendisi olmadan okunmaz.
 *
 * @param request yöntem ve yol (hata mesajı için)
 * @param status HTTP durumu
 * @param body yanıtın JSON'u
 * @param headers yanıt başlıkları
 */
record Response(String request, int status, JsonNode body, HttpHeaders headers) {

    /** Durum beklenen değilse {@link AssertionError}. */
    Response expect(int expected) {
        if (status != expected) {
            throw new AssertionError("%s: durum %s, beklenen %s%n%s".formatted(request, status, expected, body));
        }
        return this;
    }

    /** Gövdedeki alanın metni; yoksa {@link AssertionError}. */
    String text(String field) {
        JsonNode node = body.path(field);
        if (node.isMissingNode() || node.isNull()) {
            throw new AssertionError("%s: yanıtta '%s' yok%n%s".formatted(request, field, body));
        }
        return node.asString();
    }

    Optional<String> header(String name) {
        return headers.firstValue(name);
    }

    /** Hata mesajında (Awaitility son değeri yazar): istek, durum, gövde; başlıklar değil. */
    @Override
    public String toString() {
        return request + " -> " + status + " " + body;
    }
}
