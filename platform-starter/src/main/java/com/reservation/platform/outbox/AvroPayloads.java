package com.reservation.platform.outbox;

import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.SystemException;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.UUID;
import org.apache.avro.Schema;
import org.apache.avro.io.BinaryEncoder;
import org.apache.avro.io.DecoderFactory;
import org.apache.avro.io.EncoderFactory;
import org.apache.avro.specific.SpecificDatumReader;
import org.apache.avro.specific.SpecificDatumWriter;
import org.apache.avro.specific.SpecificRecord;
import org.jspecify.annotations.Nullable;

/**
 * Olayın outbox'taki biçimi: Avro ikili kodlaması, şemasız. Şema sınıfın kendisinde; kayıt servisinin kimliğini
 * yayınlayıcının serializer'ı gönderirken ekler. Okurken sınıfın adı tablodan gelir: yalnızca olay paketindeki
 * ({@value #EVENTS_PACKAGE}) {@link SpecificRecord} sınıfları yüklenir.
 */
final class AvroPayloads {

    static final String EVENTS_PACKAGE = "com.reservation.events.";

    static final String EVENT_ID = "eventId";

    private AvroPayloads() {}

    static byte[] encode(SpecificRecord event) {
        var bytes = new ByteArrayOutputStream(256);
        BinaryEncoder encoder = EncoderFactory.get().binaryEncoder(bytes, null);
        try {
            new SpecificDatumWriter<SpecificRecord>(event.getSchema()).write(event, encoder);
            encoder.flush();
        } catch (IOException | RuntimeException unwritable) {
            throw unreadable(event.getSchema().getFullName() + " cannot be encoded", unwritable);
        }
        return bytes.toByteArray();
    }

    /**
     * Yükü sınıfıyla okur.
     *
     * @throws SystemException ({@value PlatformErrorCodes#OUTBOX_EVENT_UNREADABLE}) sınıf olay paketinde değilse,
     *     bulunamazsa ya da yük okunamazsa
     */
    static SpecificRecord decode(String type, byte[] payload) {
        Class<? extends SpecificRecord> eventClass = eventClass(type);
        try {
            return new SpecificDatumReader<>(eventClass)
                    .read(null, DecoderFactory.get().binaryDecoder(payload, null));
        } catch (IOException | RuntimeException unreadable) {
            throw unreadable("payload of " + type + " is unreadable", unreadable);
        }
    }

    /** Olayın {@code eventId} alanı; yoksa ya da UUID değilse çağıran hatası. */
    static UUID eventId(SpecificRecord event) {
        Schema.Field field = event.getSchema().getField(EVENT_ID);
        if (field == null) {
            throw unreadable(event.getSchema().getFullName() + " has no " + EVENT_ID, null);
        }
        Object value = event.get(field.pos());
        if (value == null) {
            throw unreadable(event.getSchema().getFullName() + "." + EVENT_ID + " is empty", null);
        }
        try {
            return UUID.fromString(value.toString());
        } catch (IllegalArgumentException notUuid) {
            throw unreadable(event.getSchema().getFullName() + "." + EVENT_ID + " is not a UUID", notUuid);
        }
    }

    private static Class<? extends SpecificRecord> eventClass(String type) {
        if (!type.startsWith(EVENTS_PACKAGE)) {
            throw unreadable("type " + type + " is not in " + EVENTS_PACKAGE, null);
        }
        try {
            return Class.forName(type, false, AvroPayloads.class.getClassLoader())
                    .asSubclass(SpecificRecord.class);
        } catch (ClassNotFoundException | ClassCastException unknown) {
            throw unreadable("type " + type + " is unknown", unknown);
        }
    }

    private static SystemException unreadable(String detail, @Nullable Throwable cause) {
        return new SystemException(PlatformErrorCodes.OUTBOX_EVENT_UNREADABLE, cause, detail);
    }
}
