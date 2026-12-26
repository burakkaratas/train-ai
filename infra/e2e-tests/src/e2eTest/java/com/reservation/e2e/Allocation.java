package com.reservation.e2e;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;

/**
 * Bir ayırma türünün uçtan uca yüzü: sağlayıcının hazırladığı kaynak (ve etkinlik), müşterinin tutması, rezervasyon
 * isteğinin gövdesi ve tutulan birimin inventory'deki hali. Her test kendi kaynağını açar: testler birbirinin yerine
 * dokunmaz, sırası önemsizdir.
 */
sealed interface Allocation permits Allocation.Slot, Allocation.Quantity, Allocation.Range {

    enum Kind {
        SLOT,
        QUANTITY,
        RANGE
    }

    /** Tutulan birim inventory'de. */
    enum State {
        /** Kimse tutmuyor, satılmadı. */
        FREE,
        /** Tutuluyor ya da satıldı: başkası alamaz. */
        TAKEN,
        SOLD
    }

    static Allocation prepare(Kind kind, Gateway gateway, String provider) {
        return switch (kind) {
            case SLOT -> Slot.prepare(gateway, provider);
            case QUANTITY -> Quantity.prepare(gateway, provider);
            case RANGE -> Range.prepare(gateway, provider);
        };
    }

    /** Müşterinin tutma isteği (201 ya da ret). */
    Response hold(String customer);

    /** Rezervasyon isteğinin gövdesi, türün alanlarıyla (ADR-0071). */
    String bookingRequest(String holdId);

    /** Müşteri tutmayı bırakır (204). */
    Response release(String customer, String holdId);

    State state(String customer);

    /** Rezervasyonun beklenen fiyatı (inventory'nin teklifi). */
    BigDecimal price();

    /**
     * Sağlayıcı tutulanın kaynağını iptal eder: etkinliğin iptali (If-Match ile, ADR-0028) ya da aralık türünde kaynağın
     * kapatılması (ADR-0094). Onaylı rezervasyonlar iptal saga'sına girer, yeni tutma {@link #closedCode()} ile reddedilir.
     */
    void cancel(String provider);

    /** İptal edilen etkinlikte ya da kapatılan kaynakta yeni tutmanın hata kodu. */
    String closedCode();

    /** Sağlayıcının iptalinin rezervasyondaki nedeni ({@code cancellationReason}). */
    String cancellationReason();

    /** {@code days} gün ve {@code hours} saat sonra, saat başı. */
    private static Instant inDays(int days, int hours) {
        return Instant.now()
                .plus(days, ChronoUnit.DAYS)
                .truncatedTo(ChronoUnit.HOURS)
                .plus(hours, ChronoUnit.HOURS);
    }

    private static String event(Gateway gateway, String provider, String resourceId, String section, int amount) {
        String eventId = gateway.post("/api/v1/events", provider, """
                        {"name":"Uçtan uca","resourceId":"%s","startsAt":"%s","endsAt":"%s",\
                        "prices":[{"section":"%s","amount":%s,"currency":"TRY"}]}""".formatted(
                                resourceId, inDays(30, 0), inDays(30, 2), section, amount))
                .expect(201)
                .text("id");
        gateway.post("/api/v1/events/" + eventId + "/publish", provider, null).expect(200);
        return eventId;
    }

    private static void cancelEvent(Gateway gateway, String provider, String eventId) {
        String path = "/api/v1/events/" + eventId;
        String etag = gateway.get(path, provider)
                .expect(200)
                .header("ETag")
                .orElseThrow(() -> new AssertionError("etkinliğin ETag'i yok"));
        gateway.post(path + "/cancel", provider, null, Map.of("If-Match", etag)).expect(200);
    }

    /** Yerli bölüm: iki slotluk tek sıra, müşteri ilk slotu tutar. */
    record Slot(Gateway gateway, String eventId, String slotId) implements Allocation {

        static final int AMOUNT = 200;

        static Slot prepare(Gateway gateway, String provider) {
            String resourceId =
                    gateway.post("/api/v1/resources", provider, """
                            {"name":"Uçtan uca sahne","sections":[{"code":"A","rows":[{"label":"1","slots":2}]}]}""").expect(201).text("id");
            String eventId = event(gateway, provider, resourceId, "A", AMOUNT);
            String slotId = gateway.get("/api/v1/events/" + eventId + "/sections/A/slots", provider)
                    .expect(200)
                    .body()
                    .path("slots")
                    .path(0)
                    .path("id")
                    .asString();
            return new Slot(gateway, eventId, slotId);
        }

        @Override
        public Response hold(String customer) {
            return gateway.post("/api/v1/events/" + eventId + "/holds", customer, "{\"slotIds\":[\"" + slotId + "\"]}");
        }

        @Override
        public String bookingRequest(String holdId) {
            return "{\"kind\":\"SLOT\",\"holdId\":\"%s\",\"eventId\":\"%s\"}".formatted(holdId, eventId);
        }

        @Override
        public Response release(String customer, String holdId) {
            return gateway.delete("/api/v1/events/" + eventId + "/holds/" + holdId, customer);
        }

        @Override
        public State state(String customer) {
            for (var slot : gateway.get("/api/v1/events/" + eventId + "/sections/A/slots", customer)
                    .expect(200)
                    .body()
                    .path("slots")) {
                if (slot.path("id").asString().equals(slotId)) {
                    return switch (slot.path("status").asString()) {
                        case "AVAILABLE" -> State.FREE;
                        case "SOLD" -> State.SOLD;
                        default -> State.TAKEN;
                    };
                }
            }
            throw new AssertionError("slot listede yok: " + slotId);
        }

        @Override
        public BigDecimal price() {
            return BigDecimal.valueOf(AMOUNT);
        }

        @Override
        public void cancel(String provider) {
            cancelEvent(gateway, provider, eventId);
        }

        @Override
        public String closedCode() {
            return "INV-BUS-0009";
        }

        @Override
        public String cancellationReason() {
            return "EVENT_CANCELLED";
        }
    }

    /** Ayakta bölüm: on yerlik {@code SAHA}, müşteri iki adet tutar. */
    record Quantity(Gateway gateway, String eventId) implements Allocation {

        static final int CAPACITY = 10;
        static final int HELD = 2;
        static final int AMOUNT = 300;

        static Quantity prepare(Gateway gateway, String provider) {
            String resourceId = gateway.post(
                            "/api/v1/resources",
                            provider,
                            "{\"name\":\"Uçtan uca alan\",\"sections\":[{\"code\":\"SAHA\",\"capacity\":" + CAPACITY
                                    + "}]}")
                    .expect(201)
                    .text("id");
            return new Quantity(gateway, event(gateway, provider, resourceId, "SAHA", AMOUNT));
        }

        @Override
        public Response hold(String customer) {
            return gateway.post(
                    "/api/v1/events/" + eventId + "/sections/SAHA/holds", customer, "{\"quantity\":" + HELD + "}");
        }

        @Override
        public String bookingRequest(String holdId) {
            return "{\"kind\":\"QUANTITY\",\"holdId\":\"%s\",\"eventId\":\"%s\",\"section\":\"SAHA\"}"
                    .formatted(holdId, eventId);
        }

        @Override
        public Response release(String customer, String holdId) {
            return gateway.delete("/api/v1/events/" + eventId + "/sections/SAHA/holds/" + holdId, customer);
        }

        /**
         * Boş yer = kapasite − satılan − tutulan: tutulan ile satılan aynı sayıdan düşer, müşteriye ayrımı görünmez.
         * Testler bu türde satışı onaydan sonra okur (tutma satışa dönüşmeseydi yer geri gelirdi); onaydan önce
         * {@code SOLD} "tutuldu" demektir.
         */
        @Override
        public State state(String customer) {
            int available = gateway.get("/api/v1/events/" + eventId + "/sections/SAHA/availability", customer)
                    .expect(200)
                    .body()
                    .path("available")
                    .asInt();
            if (available == CAPACITY) {
                return State.FREE;
            }
            return available == CAPACITY - HELD ? State.SOLD : State.TAKEN;
        }

        @Override
        public BigDecimal price() {
            return BigDecimal.valueOf((long) AMOUNT * HELD);
        }

        @Override
        public void cancel(String provider) {
            cancelEvent(gateway, provider, eventId);
        }

        @Override
        public String closedCode() {
            return "INV-BUS-0009";
        }

        @Override
        public String cancellationReason() {
            return "EVENT_CANCELLED";
        }
    }

    /** Kiralık oda: saati 400 TRY, müşteri 40 gün sonra iki saat tutar. */
    record Range(Gateway gateway, String resourceId, Instant from, Instant to) implements Allocation {

        static final int HOURLY = 400;

        static Range prepare(Gateway gateway, String provider) {
            String resourceId = gateway.post("/api/v1/resources", provider, """
                            {"name":"Uçtan uca oda","turnoverMinutes":0,"rental":{"hourlyPrice":\
                            {"amount":%s,"currency":"TRY"},"incrementMinutes":30,"minMinutes":30,"maxMinutes":480}}""".formatted(HOURLY))
                    .expect(201)
                    .text("id");
            return new Range(gateway, resourceId, inDays(40, 0), inDays(40, 2));
        }

        @Override
        public Response hold(String customer) {
            return gateway.post(
                    "/api/v1/resources/" + resourceId + "/holds",
                    customer,
                    "{\"from\":\"%s\",\"to\":\"%s\"}".formatted(from, to));
        }

        @Override
        public String bookingRequest(String holdId) {
            return "{\"kind\":\"RANGE\",\"holdId\":\"%s\",\"resourceId\":\"%s\"}".formatted(holdId, resourceId);
        }

        @Override
        public Response release(String customer, String holdId) {
            return gateway.delete("/api/v1/resources/" + resourceId + "/holds/" + holdId, customer);
        }

        @Override
        public State state(String customer) {
            var entries = gateway.get(
                            "/api/v1/resources/%s/schedule?from=%s&to=%s"
                                    .formatted(resourceId, from, to.plus(1, ChronoUnit.DAYS)),
                            customer)
                    .expect(200)
                    .body()
                    .path("entries");
            if (entries.isEmpty()) {
                return State.FREE;
            }
            return "SOLD".equals(entries.path(0).path("kind").asString()) ? State.SOLD : State.TAKEN;
        }

        @Override
        public BigDecimal price() {
            return BigDecimal.valueOf((long) HOURLY * 2);
        }

        @Override
        public void cancel(String provider) {
            gateway.post("/api/v1/resources/" + resourceId + "/close", provider, null)
                    .expect(200);
        }

        @Override
        public String closedCode() {
            return "INV-BUS-0023";
        }

        @Override
        public String cancellationReason() {
            return "RESOURCE_CLOSED";
        }
    }
}
