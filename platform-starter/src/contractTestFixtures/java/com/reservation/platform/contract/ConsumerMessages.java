package com.reservation.platform.contract;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import org.apache.avro.Conversions;
import org.apache.avro.Schema;
import org.apache.avro.generic.GenericData;
import org.apache.avro.generic.GenericDatumWriter;
import org.apache.avro.generic.GenericRecord;
import org.apache.avro.io.DecoderFactory;
import org.apache.avro.io.EncoderFactory;
import org.apache.avro.specific.SpecificData;
import org.apache.avro.specific.SpecificDatumReader;
import org.apache.avro.specific.SpecificRecord;
import org.jspecify.annotations.Nullable;
import sh.stubborn.contract.verifier.converter.YamlContract;
import sh.stubborn.contract.verifier.messaging.MessageVerifierSender;
import sh.stubborn.contract.verifier.messaging.avro.AvroRecords;
import tools.jackson.databind.json.JsonMapper;

/**
 * Mesaj sözleşmesinin tüketici tarafı (ADR-0048, ADR-0072): stub runner sözleşmenin gövdesini gönderir, bu sınıf onu
 * olayın şemasıyla Avro kaydına çevirir, Avro'nun ikili biçimine yazıp üretilen sınıfa okur (deserializer'ın yaptığı
 * gibi) ve dinleyiciye verir. Şemaya uymayan gövde burada düşer. Broker, kayıt servisi ve Docker yok.
 *
 * <pre>
 * &#64;Bean
 * MessageVerifierSender&lt;Object&gt; sender(PaymentEventListener listener) {
 *     return ConsumerMessages.sender(Map.of(
 *             "payment.events", payload -&gt; listener.on(ConsumerMessages.read(payload, PaymentEvent.class))));
 * }
 * </pre>
 */
public final class ConsumerMessages {

    private static final JsonMapper JSON = new JsonMapper();

    private ConsumerMessages() {}

    /** Sözleşmenin gövdesinden olay sınıfına, şemanın denetiminden geçerek. */
    public static <T extends SpecificRecord> T read(Object payload, Class<T> type) {
        Schema schema = SpecificData.get().getSchema(type);
        Object body = payload instanceof String text ? JSON.readValue(text, Object.class) : payload;
        GenericRecord record = AvroRecords.toRecord(strict(body, schema), schema);
        var data = new GenericData();
        data.addLogicalTypeConversion(new Conversions.DecimalConversion());
        try {
            var bytes = new ByteArrayOutputStream();
            var encoder = EncoderFactory.get().binaryEncoder(bytes, null);
            new GenericDatumWriter<GenericRecord>(record.getSchema(), data).write(record, encoder);
            encoder.flush();
            return new SpecificDatumReader<>(type)
                    .read(null, DecoderFactory.get().binaryDecoder(bytes.toByteArray(), null));
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    /**
     * Kayıt birleşiminin dalı gövdenin anahtarlarıyla seçilir. Stubborn'un çeviricisi kaydın tanımadığı anahtarları yok
     * sayar ve birleşimin ilk uyan dalını alır: {@code allocation}'da {@code SlotAllocation} (eventId, holdId) önde,
     * {@code QuantityAllocation}'ın gövdesi (eventId, section, holdId) de ona uyar, adet ayırması slot okunurdu
     * (step-09'un bulgusu). Burada gövdenin her anahtarı dalın bir alanı olmalı; dal seçilip kayda çevrilir, Stubborn
     * hazır kaydı olduğu gibi alır.
     */
    static Object strict(Object value, Schema schema) {
        if (!(value instanceof Map<?, ?> body)) {
            return value;
        }
        return switch (schema.getType()) {
            case RECORD -> {
                Map<Object, Object> fields = new LinkedHashMap<>(body);
                for (Schema.Field field : schema.getFields()) {
                    Object fieldValue = body.get(field.name());
                    if (fieldValue != null) {
                        fields.put(field.name(), strict(fieldValue, field.schema()));
                    }
                }
                yield fields;
            }
            case UNION -> {
                for (Schema branch : schema.getTypes()) {
                    if (branch.getType() == Schema.Type.RECORD
                            && fieldNames(branch).containsAll(body.keySet())) {
                        yield AvroRecords.toRecord(strict(body, branch), branch);
                    }
                }
                yield value;
            }
            default -> value;
        };
    }

    private static Set<String> fieldNames(Schema record) {
        Set<String> names = new HashSet<>();
        for (Schema.Field field : record.getFields()) {
            names.add(field.name());
        }
        return names;
    }

    /**
     * Stub runner'ın göndericisi: mesajı topic'in dinleyicisine verir. Tanımadığı topic'e giden mesaj testi düşürür
     * (sözleşme başka bir topic'e yazıyor, tüketici onu dinlemiyor).
     */
    public static MessageVerifierSender<Object> sender(Map<String, Consumer<Object>> listeners) {
        return new MessageVerifierSender<>() {
            @Override
            public void send(Object message, String destination, @Nullable YamlContract contract) {
                send(message, Map.of(), destination, contract);
            }

            @Override
            public <T> void send(
                    T payload,
                    @Nullable Map<String, Object> headers,
                    String destination,
                    @Nullable YamlContract contract) {
                Consumer<Object> listener = listeners.get(destination);
                if (listener == null) {
                    throw new AssertionError(
                            "bu tüketici " + destination + " topic'ini dinlemiyor: " + listeners.keySet());
                }
                listener.accept(payload);
            }
        };
    }
}
