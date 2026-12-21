package com.reservation.platform.json;

import com.fasterxml.jackson.annotation.JsonInclude;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.core.StreamWriteFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.cfg.CoercionAction;
import tools.jackson.databind.cfg.CoercionInputShape;
import tools.jackson.databind.cfg.DateTimeFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.type.LogicalType;

/**
 * Platformun JSON politikası (ADR-0071): <b>tür katı, alan esnek</b>. HTTP gövdeleri, hata yanıtı, servisler arası
 * istemciler ve idempotency kayıtları aynı {@link JsonMapper}'ı kullanır; Spring dışındaki bir yer (Kafka olayları,
 * step-08.2) aynı ayarı buradan alır.
 *
 * <ul>
 *   <li><b>Tür katı.</b> JSON'daki değerin türü alanın türüyle aynı olmalı: {@code 2.5} tamsayı alana kesilerek
 *       ({@code 2}) girmez, {@code "2"} sayıya, {@code 5} dizeye, {@code 1} {@code true}'ya, {@code 0} enum'un ilk
 *       sabitine çevrilmez. Yinelenen anahtar ({@code {"name":"A","name":"B"}}) reddedilir: hangisinin geçerli olduğu
 *       istemciden istemciye değişir. Hepsi 400 {@code PLT-VAL-0002} olur.
 *   <li><b>Alan esnek.</b> Bilinmeyen alan yok sayılır: canary'de (ADR-0068) yeni sürümün istemcisi eski sürümün
 *       sunucusuna yeni bir alan gönderebilir; sürümler birbirini kırmaz.
 *   <li><b>Yazım.</b> {@code null} alanlar yazılır ({@code "next": null} bir anlam taşır, ADR-0011); zaman ISO-8601
 *       ({@code Instant}: {@code 2027-03-01T19:00:00Z}); {@code BigDecimal} bilimsel gösterimsiz ({@code 100.00}, asla
 *       {@code 1E+2}).
 * </ul>
 *
 * <p>Jackson 3'ün kendi varsayılanlarından olanlar (sondaki fazladan karakter, {@code null} ilkel, zaman damgası
 * yerine ISO-8601) burada yine açıkça yazılır: politika tek yerde okunsun, bir sürüm yükseltmesi sessizce değiştirmesin.
 */
public final class ReservationJson {

    private ReservationJson() {}

    /** Politikayı verilen builder'a uygular ve aynı builder'ı döner. */
    public static JsonMapper.Builder configure(JsonMapper.Builder builder) {
        return builder
                // Alan esnek
                .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                // Tür katı: sayılar
                .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
                .withCoercionConfig(
                        LogicalType.Integer, rule -> rule.setCoercion(CoercionInputShape.String, CoercionAction.Fail))
                .withCoercionConfig(
                        LogicalType.Float, rule -> rule.setCoercion(CoercionInputShape.String, CoercionAction.Fail))
                // Tür katı: dize, mantıksal değer, enum
                .withCoercionConfig(
                        LogicalType.Textual,
                        rule -> rule.setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                                .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
                                .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail))
                .withCoercionConfig(
                        LogicalType.Boolean,
                        rule -> rule.setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                                .setCoercion(CoercionInputShape.String, CoercionAction.Fail))
                .withCoercionConfig(
                        LogicalType.Enum, rule -> rule.setCoercion(CoercionInputShape.Integer, CoercionAction.Fail))
                // Tür katı: belge
                .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
                // Yazım
                .changeDefaultPropertyInclusion(inclusion ->
                        JsonInclude.Value.construct(JsonInclude.Include.ALWAYS, JsonInclude.Include.ALWAYS))
                .disable(DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS)
                .enable(StreamWriteFeature.WRITE_BIGDECIMAL_AS_PLAIN);
    }
}
