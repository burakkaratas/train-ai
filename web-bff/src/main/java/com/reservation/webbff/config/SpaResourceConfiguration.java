package com.reservation.webbff.config;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.resource.PathResourceResolver;

/**
 * React uygulamalarının statik dosyaları jar'dan (ADR-0095): Gradle {@code webBuild} görevi {@code apps/customer/dist}'i
 * {@code static/} altına, {@code apps/provider/dist}'i {@code static/provider/} altına koyar.
 *
 * <ul>
 *   <li><b>SPA geri dönüşü:</b> dosya yoksa yol uygulamanın rotasıdır ({@code /bookings/42}); {@code index.html} döner,
 *       yönlendirme (router) yolu tarayıcıda çözer. {@code /provider/**} sağlayıcı uygulamasının {@code index.html}'ine.
 *   <li><b>Geri dönüş yalnızca sayfalara:</b> {@code /api/**} ve dosya uzantılı yollar ({@code /assets/x.js}) düşerse 404;
 *       bir API yanlış yolu HTML almaz, eksik bir varlık sessizce kabuk olmaz.
 *   <li><b>Önbellek:</b> Vite'in adına özet eklediği {@code assets/*} bir yıl; {@code index.html} hiç (yeni sürüm hemen).
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
class SpaResourceConfiguration implements WebMvcConfigurer {

    static final String STATIC_ROOT = "classpath:/static/";
    private static final String PROVIDER = "provider";
    private static final String INDEX = "index.html";
    private static final CacheControl IMMUTABLE =
            CacheControl.maxAge(Duration.ofDays(365)).immutable();

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        // İşleyiciye kalıbın ** kısmı gider (/assets/index-abc.js -> index-abc.js); konum kalıbın kökünü taşır.
        registry.addResourceHandler("/assets/**")
                .addResourceLocations(STATIC_ROOT + "assets/")
                .setCacheControl(IMMUTABLE);
        registry.addResourceHandler("/provider/assets/**")
                .addResourceLocations(STATIC_ROOT + PROVIDER + "/assets/")
                .setCacheControl(IMMUTABLE);
        registry.addResourceHandler("/**")
                .addResourceLocations(STATIC_ROOT)
                .setCacheControl(CacheControl.noCache())
                .resourceChain(true)
                .addResolver(new SpaFallbackResolver());
    }

    /** Dosya varsa dosya; yoksa sayfa yoluysa uygulamanın {@code index.html}'i; değilse yok (404). */
    static final class SpaFallbackResolver extends PathResourceResolver {

        @Override
        protected @Nullable Resource getResource(String resourcePath, Resource location) throws IOException {
            Resource requested = location.createRelative(resourcePath);
            if (requested.exists() && requested.isReadable()) {
                return requested;
            }
            String fallback = fallbackFor(resourcePath);
            return fallback == null ? null : location.createRelative(fallback);
        }

        /** Geri dönülecek kabuk; API ve dosya uzantılı yollar için yok. Yol başında {@code /} yoktur. */
        static @Nullable String fallbackFor(String resourcePath) {
            if (resourcePath.startsWith("api/") || resourcePath.equals("api") || hasExtension(resourcePath)) {
                return null;
            }
            if (resourcePath.equals(PROVIDER) || resourcePath.startsWith(PROVIDER + "/")) {
                return PROVIDER + "/" + INDEX;
            }
            return INDEX;
        }

        private static boolean hasExtension(String path) {
            String last = List.of(path.split("/", -1)).getLast();
            return last.contains(".");
        }
    }
}
