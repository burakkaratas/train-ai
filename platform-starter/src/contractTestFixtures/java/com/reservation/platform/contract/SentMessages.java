package com.reservation.platform.contract;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.Nullable;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.kafka.support.SendResult;
import sh.stubborn.contract.verifier.messaging.ContractMessage;

/**
 * Mesaj sözleşmesinin üretici tarafında yayıncının gönderdikleri (ADR-0048, ADR-0072): broker yerine şablon yakalar,
 * topic başına son kaydı tutar. Üretilen test sözleşmenin tetiğini çağırır, sonra yakalanan kaydı sözleşmenin gövdesine
 * karşı sınar ({@link ProducerMessagingContract}). Docker ve broker yok.
 */
public final class SentMessages {

    private final Map<String, ContractMessage> last = new ConcurrentHashMap<>();

    /** Yayıncıya verilecek şablon: {@code send(topic, key, value)}'yu yakalar, gönderimi başarılı sayar. */
    @SuppressWarnings("unchecked")
    public <V> KafkaTemplate<String, V> template() {
        KafkaTemplate<String, V> kafka = mock(KafkaTemplate.class);
        when(kafka.send(anyString(), anyString(), any())).thenAnswer(call -> {
            String topic = call.getArgument(0);
            last.put(topic, new Sent(call.getArgument(2), Map.of(KafkaHeaders.KEY, call.getArgument(1))));
            return CompletableFuture.<SendResult<String, V>>completedFuture(null);
        });
        return kafka;
    }

    /** Topic'e gönderilen son kayıt; gönderilmediyse boş. */
    public @Nullable ContractMessage last(String topic) {
        return last.get(topic);
    }

    /** Önceki testin kayıtları unutulur: her tetik kendi kaydını üretmeli. */
    public void clear() {
        last.clear();
    }

    /** Yakalanan kayıt: değeri (olay) ve anahtarı ({@code kafka_messageKey}). */
    private record Sent(Object payload, Map<String, Object> headers) implements ContractMessage {

        @Override
        public Object getPayload() {
            return payload;
        }

        @Override
        public Map<String, Object> getHeaders() {
            return headers;
        }
    }
}
