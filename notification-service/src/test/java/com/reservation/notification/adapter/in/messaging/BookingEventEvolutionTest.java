package com.reservation.notification.adapter.in.messaging;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.events.booking.BookingEvent;
import com.reservation.events.booking.BookingEventType;
import com.reservation.events.booking.Money;
import com.reservation.events.booking.Recipient;
import com.reservation.events.booking.SlotAllocation;
import com.reservation.platform.messaging.AvroEventTrust;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.apache.avro.Schema;
import org.apache.avro.SchemaCompatibility;
import org.apache.avro.SchemaCompatibility.SchemaCompatibilityType;
import org.apache.avro.generic.GenericData;
import org.apache.avro.generic.GenericDatumReader;
import org.apache.avro.generic.GenericDatumWriter;
import org.apache.avro.generic.GenericRecord;
import org.apache.avro.io.DecoderFactory;
import org.apache.avro.io.EncoderFactory;
import org.apache.avro.specific.SpecificDatumReader;
import org.apache.avro.specific.SpecificDatumWriter;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Şema evrimi (ADR-0072, FULL_TRANSITIVE): booking'in sonraki sürümü olaya varsayılanlı bir alan ve yeni bir tür ekler.
 * Eski olay yeni okuyucuda, yeni olay bu sürümde (eski okuyucu) okunur; varsayılansız alan uyumsuzdur. Kayıt servisi ve
 * {@code checkAvroCompatibility} aynı kuralı (Avro'nun {@code SchemaCompatibility}'si) uygular.
 */
class BookingEventEvolutionTest {

    private static final Schema CURRENT = BookingEvent.getClassSchema();

    /** Okuyucu üretilen sınıfı şemadaki adından yükler; Avro yalnızca güvenilir paketi yükler (uygulamada platform kurar). */
    @BeforeAll
    static void trustTheEvents() {
        AvroEventTrust.install();
    }

    @Test
    void anOldEventIsReadByTheNextVersionWithTheDefault() throws IOException {
        BookingEvent event = event();

        GenericRecord read = readGeneric(write(event), CURRENT, next(true));

        assertThat(read.get("channel")).hasToString("email");
        assertThat(read.get("bookingId")).hasToString(event.getBookingId());
    }

    /** Yeni tür bu sürümde UNKNOWN okunur (enum'un varsayılanı), yeni alan yok sayılır: tüketici düşmez, olayı atlar. */
    @Test
    void aNewEventIsReadByThisVersion() throws IOException {
        BookingEvent event = event();
        Schema next = next(true);
        GenericRecord newer = readGeneric(write(event), CURRENT, next);
        newer.put("channel", "sms");
        newer.put("type", new GenericData.EnumSymbol(next.getField("type").schema(), "TRANSFERRED"));

        BookingEvent read = readSpecific(writeGeneric(newer, next), next);

        assertThat(read.getType()).isEqualTo(BookingEventType.UNKNOWN);
        assertThat(read.getBookingId()).isEqualTo(event.getBookingId());
        assertThat(BookingEventMapper.toNotice(read)).isEmpty();
    }

    /** Varsayılansız alan: yeni okuyucu eski olayda o alanı bulamaz; kayıt servisi 409, build checkAvroCompatibility'de düşer. */
    @Test
    void aFieldWithoutDefaultIsIncompatible() {
        assertThat(SchemaCompatibility.checkReaderWriterCompatibility(next(false), CURRENT)
                        .getType())
                .isEqualTo(SchemaCompatibilityType.INCOMPATIBLE);
        assertThat(SchemaCompatibility.checkReaderWriterCompatibility(next(true), CURRENT)
                        .getType())
                .isEqualTo(SchemaCompatibilityType.COMPATIBLE);
        assertThat(SchemaCompatibility.checkReaderWriterCompatibility(CURRENT, next(true))
                        .getType())
                .isEqualTo(SchemaCompatibilityType.COMPATIBLE);
    }

    /** Bugünkü şema, bir alan ({@code channel}) ve bir tür ({@code TRANSFERRED}; {@code CANCELLED} step-16.1'de gerçekten eklendi) eklenmiş hâliyle. */
    private static Schema next(boolean withDefault) {
        List<Schema.Field> fields = new ArrayList<>();
        for (Schema.Field field : CURRENT.getFields()) {
            if (field.name().equals("type")) {
                Schema type = field.schema();
                List<String> symbols = new ArrayList<>(type.getEnumSymbols());
                symbols.add("TRANSFERRED");
                fields.add(new Schema.Field(
                        field,
                        Schema.createEnum(
                                type.getName(), type.getDoc(), type.getNamespace(), symbols, type.getEnumDefault())));
            } else {
                fields.add(new Schema.Field(field, field.schema()));
            }
        }
        Schema text = Schema.create(Schema.Type.STRING);
        fields.add(
                withDefault
                        ? new Schema.Field("channel", text, "Bildirim kanalı", "email")
                        : new Schema.Field("channel", text, "Bildirim kanalı"));
        return Schema.createRecord(CURRENT.getName(), CURRENT.getDoc(), CURRENT.getNamespace(), false, fields);
    }

    private static byte[] write(BookingEvent event) throws IOException {
        var bytes = new ByteArrayOutputStream();
        var encoder = EncoderFactory.get().binaryEncoder(bytes, null);
        new SpecificDatumWriter<>(BookingEvent.class).write(event, encoder);
        encoder.flush();
        return bytes.toByteArray();
    }

    private static byte[] writeGeneric(GenericRecord record, Schema schema) throws IOException {
        var bytes = new ByteArrayOutputStream();
        var encoder = EncoderFactory.get().binaryEncoder(bytes, null);
        new GenericDatumWriter<GenericRecord>(schema).write(record, encoder);
        encoder.flush();
        return bytes.toByteArray();
    }

    private static GenericRecord readGeneric(byte[] bytes, Schema writer, Schema reader) throws IOException {
        return new GenericDatumReader<GenericRecord>(writer, reader)
                .read(null, DecoderFactory.get().binaryDecoder(bytes, null));
    }

    private static BookingEvent readSpecific(byte[] bytes, Schema writer) throws IOException {
        return new SpecificDatumReader<BookingEvent>(writer, CURRENT)
                .read(null, DecoderFactory.get().binaryDecoder(bytes, null));
    }

    private static BookingEvent event() {
        return BookingEvent.newBuilder()
                .setEventId(UUID.randomUUID().toString())
                .setType(BookingEventType.CREATED)
                .setOccurredAt(Instant.parse("2026-12-21T10:00:00Z"))
                .setBookingId(UUID.randomUUID().toString())
                .setCustomerId(UUID.randomUUID().toString())
                .setProviderId(UUID.randomUUID().toString())
                .setAllocation(new SlotAllocation(
                        UUID.randomUUID().toString(), UUID.randomUUID().toString()))
                .setPrice(new Money(new BigDecimal("250.00"), "TRY"))
                .setExpiresAt(Instant.parse("2026-12-21T10:10:00Z"))
                .setRecipient(new Recipient("john@reservation.test", "tr"))
                .build();
    }
}
