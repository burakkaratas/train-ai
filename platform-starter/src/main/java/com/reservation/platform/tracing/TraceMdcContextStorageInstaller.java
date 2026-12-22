package com.reservation.platform.tracing;

import io.opentelemetry.context.ContextStorage;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.ConfigurableEnvironment;

/**
 * {@link TraceMdcContextStorage}'ı OpenTelemetry'nin bağlam saklayıcısının üstüne takar (ADR-0061). Bir
 * {@code EnvironmentPostProcessor} olarak uygulamanın en başında, ilk bean'den ve ilk span'den önce çalışır:
 * {@link ContextStorage#addWrapper} yalnızca saklayıcı ilk kez kullanılmadan önce etki eder. JVM başına bir kez
 * (testte art arda açılan bağlamlar yeniden takmaz).
 *
 * <p>ServiceLoader ile sağlayıcı yazmak yerine sarmalayıcı: sınıf yolunda başka bir sağlayıcı da olabilir (OpenTelemetry'nin
 * test kütüphanesi kendininkini getirir) ve o zaman seçim ona kalırdı; sarmalayıcı hangisi seçilirse onun üstüne biner.
 */
public final class TraceMdcContextStorageInstaller implements EnvironmentPostProcessor {

    private static final AtomicBoolean INSTALLED = new AtomicBoolean();

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        install();
    }

    /**
     * Saklayıcıyı takar; ikinci çağrı bir şey yapmaz. Spring'siz bir test bağlamı kullanmadan önce bunu çağırır, yoksa
     * aynı JVM'de sonra açılan uygulamalar sarmalayıcısız kalır.
     */
    public static void install() {
        if (INSTALLED.compareAndSet(false, true)) {
            ContextStorage.addWrapper(TraceMdcContextStorage::new);
        }
    }
}
