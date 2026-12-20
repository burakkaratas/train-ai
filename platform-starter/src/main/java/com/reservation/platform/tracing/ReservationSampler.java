package com.reservation.platform.tracing;

import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.context.Context;
import io.opentelemetry.sdk.trace.data.LinkData;
import io.opentelemetry.sdk.trace.samplers.Sampler;
import io.opentelemetry.sdk.trace.samplers.SamplingResult;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Örnekleme kararı (ADR-0061): ebeveyne göre oran, artı iki kök kuralı.
 *
 * <ul>
 *   <li><b>Ebeveyne göre oran:</b> kararı zincirin ilk servisi verir ({@code traceparent} yoksa oranla), ötekiler
 *       ebeveynin bayrağını izler. Oran ortam başına ({@code management.tracing.sampling.probability}: dev ve test 1.0,
 *       prod 0.1).
 *   <li><b>Yoklama iz değil:</b> kökteki sunucu span'i actuator yoluna gidiyorsa düşürülür ({@code url.path}). Çocukları
 *       (güvenlik, sağlık denetiminin sorgusu ve Redis komutu) ebeveynin kararını izler: hiçbiri dışarı gitmez, yarım iz
 *       kalmaz. ADR-0056'nın {@code ActuatorObservationPredicate}'inin yerine.
 *   <li><b>Bir işin içinde olmayan sorgu iz değil:</b> kökte açılan bir veritabanı istemci span'i ({@code db.*}
 *       öznitelikli {@code CLIENT}: Quartz kümesinin tetik sorguları, bağlantı havuzunun sağlık sorgusu, Lettuce'un el
 *       sıkışması) tek span'lik bir iz olurdu; düşürülür. İstek ya da Quartz işi içindeki sorgunun ebeveyni var, oradan
 *       geçer. ADR-0056'nın {@code DetachedQueryObservationPredicate}'inin yerine.
 * </ul>
 *
 * <p>Düşürülen span yine geçerli bir {@code SpanContext} taşır (kayıt yapmayan span): hata yanıtı ve log satırı
 * {@code traceId}'yi alır, Tempo'da karşılığı olmaz.
 */
final class ReservationSampler implements Sampler {

    static final AttributeKey<String> URL_PATH = AttributeKey.stringKey("url.path");
    static final String DATABASE_PREFIX = "db.";

    private final Sampler delegate;
    private final double ratio;
    private final String actuatorBasePath;

    ReservationSampler(double ratio, String actuatorBasePath) {
        this.delegate = Sampler.parentBased(Sampler.traceIdRatioBased(ratio));
        this.ratio = ratio;
        this.actuatorBasePath = actuatorBasePath;
    }

    @Override
    public SamplingResult shouldSample(
            Context parentContext,
            String traceId,
            String name,
            SpanKind spanKind,
            Attributes attributes,
            List<LinkData> parentLinks) {
        boolean root = !Span.fromContext(parentContext).getSpanContext().isValid();
        if (root && spanKind == SpanKind.SERVER && isActuator(attributes.get(URL_PATH))) {
            return SamplingResult.drop();
        }
        if (root && spanKind == SpanKind.CLIENT && isDatabase(attributes)) {
            return SamplingResult.drop();
        }
        return delegate.shouldSample(parentContext, traceId, name, spanKind, attributes, parentLinks);
    }

    private boolean isActuator(@Nullable String path) {
        return path != null && (path.equals(actuatorBasePath) || path.startsWith(actuatorBasePath + "/"));
    }

    private static boolean isDatabase(Attributes attributes) {
        return attributes.asMap().keySet().stream().anyMatch(key -> key.getKey().startsWith(DATABASE_PREFIX));
    }

    @Override
    public String getDescription() {
        return "ReservationSampler{ratio=" + ratio + ", actuator=" + actuatorBasePath + "}";
    }
}
