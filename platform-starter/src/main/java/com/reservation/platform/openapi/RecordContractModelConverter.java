package com.reservation.platform.openapi;

import io.swagger.v3.core.converter.AnnotatedType;
import io.swagger.v3.core.converter.ModelConverter;
import io.swagger.v3.core.converter.ModelConverterContext;
import io.swagger.v3.oas.models.media.Schema;
import java.lang.reflect.AnnotatedElement;
import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.NullUnmarked;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.type.TypeFactory;

/**
 * Java'da zaten yazılı olan sözleşmeyi belgeye taşır (ADR-0015). springdoc bunları kendiliğinden yapmaz:
 *
 * <ul>
 *   <li><b>Zorunlu alanlar.</b> Kodumuz {@code @NullMarked}: {@code @Nullable} yazılmayan her alan asla {@code null}
 *       olmaz (ADR-0009, NullAway derlemede denetler). Bu yüzden bir record'un {@code @Nullable} olmayan her bileşeni
 *       belgede {@code required} olur. Yanıtta "bu alan her zaman gelir", istekte "bu alan gönderilmeli" demektir.
 *       swagger-core yalnızca {@code @NotNull} veya {@code @NotBlank} taşıyan alanı zorunlu yazar: yanıt DTO'larının
 *       hiçbir alanı ve istekteki anotasyonsuz alanlar ({@code int capacity}) isteğe bağlı görünür; istemci gereksiz
 *       {@code null} denetimi yazar.
 *   <li><b>{@code @NotBlank} / {@code @NotEmpty}.</b> {@code @Size(max = 200)} ile birlikte yazıldığında swagger-core,
 *       {@code @Size}'ın varsayılan {@code min = 0} değerini yazar ve boş metne izin veriyormuş gibi görünür. En az bir
 *       karakter istendiği belgeye {@code minLength: 1} olarak yazılır.
 * </ul>
 *
 * <p>Yalnızca record'lara bakılır: API modelleri (DTO) record'dur (ADR-0011). {@code @Nullable} alanların
 * {@code "null"} tipi springdoc'un kendi dönüştürücüsünden gelir ({@code java-nullable-property-customizer}).
 */
final class RecordContractModelConverter implements ModelConverter {

    private static final Set<String> NON_EMPTY_CONSTRAINTS =
            Set.of("jakarta.validation.constraints.NotBlank", "jakarta.validation.constraints.NotEmpty");

    @Override
    public @Nullable Schema<?> resolve(
            AnnotatedType type, ModelConverterContext context, Iterator<ModelConverter> chain) {
        if (!chain.hasNext()) {
            return null;
        }
        Schema<?> resolved = chain.next().resolve(type, context, chain);
        Class<?> rawClass = TypeFactory.rawClass(type.getType());
        if (resolved == null || !rawClass.isRecord() || !isNullMarked(rawClass)) {
            return resolved;
        }
        Schema<?> model = modelOf(resolved, context);
        if (model == null || model.getProperties() == null) {
            return resolved;
        }
        @SuppressWarnings("rawtypes") // swagger-core'un API'si: getProperties() ham Map<String, Schema> döner.
        Map<String, Schema> properties = model.getProperties();
        List<String> required = new ArrayList<>(model.getRequired() == null ? List.of() : model.getRequired());
        for (RecordComponent component : rawClass.getRecordComponents()) {
            Schema<?> property = properties.get(component.getName());
            if (property == null) {
                // @JsonIgnore veya başka adla yazılan alan: belgede yoksa dokunulmaz.
                continue;
            }
            if (!isNullable(component) && !required.contains(component.getName())) {
                required.add(component.getName());
            }
            if (requiresNonEmpty(component) && (property.getMinLength() == null || property.getMinLength() < 1)) {
                property.setMinLength(1);
            }
        }
        model.setRequired(required.isEmpty() ? null : required);
        return resolved;
    }

    /** swagger-core modeli çoğu zaman {@code $ref} olarak döner; asıl şema bileşenler arasındadır. */
    private static @Nullable Schema<?> modelOf(Schema<?> resolved, ModelConverterContext context) {
        String ref = resolved.get$ref();
        if (ref == null) {
            return resolved;
        }
        return context.getDefinedModels().get(ref.substring(ref.lastIndexOf('/') + 1));
    }

    private static boolean isNullable(RecordComponent component) {
        return component.isAnnotationPresent(Nullable.class)
                || component.getAnnotatedType().isAnnotationPresent(Nullable.class);
    }

    /**
     * Kısıt anotasyonunun hedefleri arasında {@code RECORD_COMPONENT} yoktur: Java onu bileşenin alanına, erişim
     * metoduna ve (TYPE_USE olduğu için) tipine taşır. Üçüne de bakılır.
     */
    private static boolean requiresNonEmpty(RecordComponent component) {
        return hasNonEmptyConstraint(component)
                || hasNonEmptyConstraint(component.getAccessor())
                || hasNonEmptyConstraint(component.getAnnotatedType());
    }

    private static boolean hasNonEmptyConstraint(AnnotatedElement element) {
        for (var annotation : element.getAnnotations()) {
            if (NON_EMPTY_CONSTRAINTS.contains(annotation.annotationType().getName())) {
                return true;
            }
        }
        return false;
    }

    /** jspecify kuralı: en yakın {@code @NullMarked} / {@code @NullUnmarked} kazanır (sınıf, dış sınıf, paket). */
    static boolean isNullMarked(Class<?> type) {
        for (Class<?> current = type; current != null; current = current.getEnclosingClass()) {
            if (current.isAnnotationPresent(NullUnmarked.class)) {
                return false;
            }
            if (current.isAnnotationPresent(NullMarked.class)) {
                return true;
            }
        }
        Package pkg = type.getPackage();
        return pkg != null && pkg.isAnnotationPresent(NullMarked.class);
    }
}
