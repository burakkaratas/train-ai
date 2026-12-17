package com.reservation.platform.openapi;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.Schema;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springdoc.core.customizers.GlobalOpenApiCustomizer;

/**
 * Hata gövdesinin belgedeki şeması (ADR-0016): {@code components.schemas.ProblemDetail}. Her 4xx/5xx yanıtı
 * {@code application/problem+json} olarak bu şemayı gösterir ({@link ProblemResponseCustomizer}).
 *
 * <p>Şema elle yazılır: Spring'in {@code ProblemDetail} sınıfı {@code errorCode} ve {@code traceId} alanlarını
 * bilmez, onları bir {@code properties} haritasında tutar. Sınıftan üretilen şema bu yüzden yanlış olurdu. Alanları
 * {@code ProblemFactory} üretir; bu şemayla uyumunu {@code ProblemDetailIT} ve servislerin sözleşme testi denetler.
 */
final class ProblemSchema implements GlobalOpenApiCustomizer {

    static final String NAME = "ProblemDetail";
    static final String MEDIA_TYPE = org.springframework.http.MediaType.APPLICATION_PROBLEM_JSON_VALUE;

    /** Bir hata yanıtının gövdesi: şemaya referans. */
    static Content content() {
        return new Content()
                .addMediaType(MEDIA_TYPE, new MediaType().schema(new Schema<>().$ref("#/components/schemas/" + NAME)));
    }

    @Override
    public void customise(OpenAPI openApi) {
        Components components = openApi.getComponents() == null ? new Components() : openApi.getComponents();
        components.addSchemas(NAME, schema());
        openApi.setComponents(components);
    }

    static Schema<Object> schema() {
        Schema<Object> fieldProblem = object();
        fieldProblem.addProperty("field", property("string", "Alan ya da parametre adı", null));
        fieldProblem.addProperty("code", property("string", "Kısıtın hata kodu; çevrilmez", "PLT-VAL-0110"));
        fieldProblem.addProperty("message", property("string", "Alanın neden geçersiz olduğu, isteğin dilinde", null));
        fieldProblem.setRequired(List.of("field", "code", "message"));

        Schema<Object> errors = property("array", "Yalnızca PLT-VAL-0001'de: geçersiz alanların listesi", null);
        errors.setItems(fieldProblem);

        Schema<Object> errorCode = property(
                "string",
                "Hata kodu: SERVİS-TİP-NUMARA. Yayınlandıktan sonra anlamı değişmez; çevrilmez",
                "PLT-SEC-0002");
        errorCode.setPattern("^[A-Z]{3}-(BUS|VAL|API|SYS|SEC)-[0-9]{4}$");

        Schema<Object> traceId = property(
                "string",
                "İsteğin izi (W3C Trace Context). Destek ekibi logdaki kaydı bununla bulur",
                "4bf92f3577b34da6a3ce929d0e0e4736");
        traceId.setPattern("^[0-9a-f]{32}$");

        Schema<Object> status = property("integer", "HTTP durum kodu", 403);
        status.setFormat("int32");

        Schema<Object> problem = object();
        problem.setDescription("RFC 9457 hata gövdesi. `type` yazılmaz (about:blank): sorunun türünü HTTP durumu ve"
                + " `errorCode` söyler. İstemci `detail` metnini değil `errorCode` değerini karşılaştırır.");
        problem.addProperty(
                "title",
                property(
                        "string",
                        "HTTP durumunun ifadesi, isteğin dilinde (Content-Language); aynı durumda değişmez",
                        "Erişim reddedildi"));
        problem.addProperty("status", status);
        problem.addProperty(
                "detail",
                property(
                        "string",
                        "Kullanıcıya gösterilecek mesaj, hata kataloğundan, isteğin dilinde",
                        "Bu işlem için yetkiniz yok."));
        problem.addProperty("errorCode", errorCode);
        problem.addProperty("traceId", traceId);
        problem.addProperty("errors", errors);
        problem.setRequired(List.of("detail", "errorCode", "status", "title"));
        return problem;
    }

    private static Schema<Object> object() {
        return typed("object");
    }

    private static Schema<Object> property(String type, String description, @Nullable Object example) {
        Schema<Object> schema = typed(type);
        schema.setDescription(description);
        if (example != null) {
            schema.setExample(example);
        }
        return schema;
    }

    // OpenAPI 3.1: tip "types" kümesiyle yazılır; "type" da verilir ki 3.0 okuyucular da anlasın.
    private static Schema<Object> typed(String type) {
        Schema<Object> schema = new Schema<>();
        schema.setType(type);
        schema.setTypes(Set.of(type));
        return schema;
    }
}
