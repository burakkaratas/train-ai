package com.reservation.platform.outbox;

import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.SystemException;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.propagation.TextMapPropagator;
import io.opentelemetry.context.propagation.TextMapSetter;
import java.util.UUID;
import org.apache.avro.specific.SpecificRecord;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Olayı çağıranın işlemine {@code outbox_event} satırı olarak yazar; işlem commit edilince yayınlayıcıyı uyandırır.
 * Uyandırma bir hızlandırmadır, güvence değil: kaçarsa (başka pod kilidi tutuyordu, uygulama commit'ten hemen sonra
 * çöktü) yayınlayıcının taraması olayı bulur.
 */
final class JdbcOutbox implements Outbox {

    static final String TRACE_PARENT = "traceparent";

    private static final TextMapSetter<TraceHeaders> SETTER = (carrier, key, value) -> {
        if (carrier != null && TRACE_PARENT.equals(key)) {
            carrier.traceParent = value;
        }
    };

    private final JdbcClient jdbc;
    private final TextMapPropagator propagator;
    private final Runnable wake;

    JdbcOutbox(JdbcClient jdbc, TextMapPropagator propagator, Runnable wake) {
        this.jdbc = jdbc;
        this.propagator = propagator;
        this.wake = wake;
    }

    @Override
    public void add(String topic, String key, SpecificRecord event) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new SystemException(PlatformErrorCodes.OUTBOX_WITHOUT_TRANSACTION, null, topic);
        }
        UUID eventId = AvroPayloads.eventId(event);
        jdbc.sql("""
                        insert into outbox_event (event_id, topic, message_key, event_type, payload, trace_parent)
                        values (:eventId, :topic, :key, :type, :payload, :traceParent)""")
                .param("eventId", eventId)
                .param("topic", topic)
                .param("key", key)
                .param("type", event.getClass().getName())
                .param("payload", AvroPayloads.encode(event))
                .param("traceParent", traceParent())
                .update();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                wake.run();
            }
        });
    }

    /** İçinde bulunulan izin W3C {@code traceparent}'ı; iz yoksa boş. */
    private @Nullable String traceParent() {
        var headers = new TraceHeaders();
        propagator.inject(Context.current(), headers, SETTER);
        return headers.traceParent;
    }

    private static final class TraceHeaders {
        @Nullable
        String traceParent;
    }
}
