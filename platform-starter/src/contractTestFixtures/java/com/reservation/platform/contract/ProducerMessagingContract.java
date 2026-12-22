package com.reservation.platform.contract;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import sh.stubborn.contract.verifier.converter.YamlContract;
import sh.stubborn.contract.verifier.messaging.ContractMessage;
import sh.stubborn.contract.verifier.messaging.MessageVerifierReceiver;
import sh.stubborn.contract.verifier.messaging.MessageVerifierSender;
import sh.stubborn.contract.verifier.messaging.internal.ContractVerifierMessaging;
import sh.stubborn.contract.verifier.messaging.internal.ContractVerifierObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * Mesaj sözleşmesinin üretici tarafı (ADR-0048, ADR-0072): üretilen testin iki alanı, yakalanan kaydı veren doğrulayıcı
 * ve gövdeyi JSON'a çeviren eşleyici. Taban sınıf bunu {@code @SpringJUnitConfig} ile alır, yayıncısını
 * {@link SentMessages#outbox()} ile kurar (ADR-0075).
 *
 * <pre>
 * &#64;SpringJUnitConfig(ProducerMessagingContract.class)
 * public abstract class PaymentEventsBase {
 *     &#64;Autowired SentMessages sent;
 *     ...
 * }
 * </pre>
 */
@Configuration(proxyBeanMethods = false)
public class ProducerMessagingContract {

    @Bean
    SentMessages sentMessages() {
        return new SentMessages();
    }

    @Bean
    ContractVerifierMessaging<ContractMessage> contractVerifierMessaging(SentMessages sent) {
        MessageVerifierReceiver<ContractMessage> receiver = new MessageVerifierReceiver<>() {
            @Override
            public @Nullable ContractMessage receive(
                    String destination, long timeout, TimeUnit unit, @Nullable YamlContract contract) {
                return receive(destination, contract);
            }

            @Override
            public @Nullable ContractMessage receive(String destination, @Nullable YamlContract contract) {
                return sent.last(destination);
            }
        };
        MessageVerifierSender<ContractMessage> sender = new MessageVerifierSender<>() {
            @Override
            public void send(ContractMessage message, String destination, @Nullable YamlContract contract) {
                throw new UnsupportedOperationException("üretici sözleşmesi mesaj almaz");
            }

            @Override
            public <T> void send(
                    T payload,
                    @Nullable Map<String, Object> headers,
                    String destination,
                    @Nullable YamlContract contract) {
                throw new UnsupportedOperationException("üretici sözleşmesi mesaj almaz");
            }
        };
        return new ContractVerifierMessaging<>(sender, receiver);
    }

    /** Avro kaydının iç alanları (şema, SpecificData) gövdeye girmez; Stubborn'un Avro karışımı (mixin) ile. */
    @Bean
    ContractVerifierObjectMapper contractVerifierObjectMapper() {
        return new ContractVerifierObjectMapper(JsonMapper.builder()
                .addMixIn(org.apache.avro.specific.SpecificRecordBase.class, AvroInternals.class)
                .build());
    }

    @JsonIgnoreProperties({"schema", "specificData", "classSchema", "conversion"})
    interface AvroInternals {}
}
