package com.reservation.events.outbox;

import java.io.Serial;
import org.apache.avro.Schema;
import org.apache.avro.SchemaBuilder;
import org.apache.avro.specific.SpecificRecordBase;
import org.jspecify.annotations.Nullable;

/**
 * Şemadan üretilmiş bir olay sınıfının yerine (ADR-0075): paketi {@code com.reservation.events} altında, Avro'nun
 * sınıftan okuduğu {@code SCHEMA$} alanı ve alanlara sırayla erişimi var. Servislerin olay sınıflarını build-logic
 * üretir; platformun kendi olayı yok.
 */
@SuppressWarnings("checkstyle:constantname")
public final class OutboxTestEvent extends SpecificRecordBase {

    /** Avro'nun aradığı şema: {@code eventId} boş olabilir, outbox'ın boş kimliği reddetmesi denensin diye. */
    public static final Schema SCHEMA$ = SchemaBuilder.record("OutboxTestEvent")
            .namespace("com.reservation.events.outbox")
            .fields()
            .name("eventId")
            .type()
            .nullable()
            .stringType()
            .noDefault()
            .requiredString("name")
            .endRecord();

    @Serial
    private static final long serialVersionUID = 1L;

    private @Nullable String eventId;
    private @Nullable String name;

    /** Avro okurken boş nesneyi alanlarıyla doldurur (dizeler {@code Utf8} gelir, {@code String}'e çevrilir). */
    public OutboxTestEvent() {}

    public OutboxTestEvent(@Nullable String eventId, String name) {
        this.eventId = eventId;
        this.name = name;
    }

    public String name() {
        return String.valueOf(name);
    }

    @Override
    public Schema getSchema() {
        return SCHEMA$;
    }

    @Override
    public @Nullable Object get(int field) {
        return switch (field) {
            case 0 -> eventId;
            case 1 -> name;
            default -> throw new IndexOutOfBoundsException(field);
        };
    }

    @Override
    public void put(int field, @Nullable Object value) {
        switch (field) {
            case 0 -> eventId = value == null ? null : value.toString();
            case 1 -> name = value == null ? null : value.toString();
            default -> throw new IndexOutOfBoundsException(field);
        }
    }
}
