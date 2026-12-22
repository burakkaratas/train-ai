package com.reservation.platform.profile;

import java.util.Set;
import org.springframework.core.env.Environment;

/**
 * Ortam profilleri (ADR-0045). Profilin anlamı platformdadır; servis yalnızca kendine özgü farkı
 * {@code application-<profil>.yaml}'a yazar.
 *
 * <table>
 *   <caption>Ortamlar</caption>
 *   <tr><th></th><th>profilsiz, {@code prod}</th><th>{@code test}</th><th>{@code dev}</th></tr>
 *   <tr><td>log</td><td>ECS JSON</td><td>ECS JSON</td><td>okunur satır</td></tr>
 *   <tr><td>parolalar, gizli anahtar</td><td>ortamdan, zorunlu</td><td>ortamdan, zorunlu</td><td>compose'daki</td></tr>
 *   <tr><td>API belgesi, Swagger UI</td><td>kapalı</td><td>açık</td><td>açık</td></tr>
 *   <tr><td>actuator</td><td>{@code health}, {@code info}</td><td>{@code health}, {@code info}</td>
 *       <td>geliştirmeye yarayan uçlar</td></tr>
 * </table>
 *
 * <p>Profilsiz çalışma {@code prod} kadar sıkıdır: profil unutulursa sistem gevşemez. {@code prod} bunu açıkça seçer.
 *
 * <p>{@code training} bir ortam değil, bir koşu biçimidir (ADR-0067): imaj alınırken buildpack uygulamayı bir kez bu
 * profille açar, Spring context yenilenince JVM çıkar ve yüklenen sınıflar AOT cache'e yazılır. Build konteynerinde
 * altyapı yoktur; profil veritabanına, Redis'e ve Keycloak'a dokunan her şeyi kapatır, geri kalan her ayarı profilsiz
 * çalışma gibi bırakır ({@code TrainingDefaultsEnvironmentPostProcessor}).
 */
public final class ReservationProfiles {

    /** Geliştirici makinesi ve docker compose; {@code bootRun}'un varsayılanı (build-logic). */
    public static final String DEV = "dev";

    /** Ortak test ortamı: CI'daki imaj, smoke ve uçtan uca testler. JUnit testleri profil kullanmaz. */
    public static final String TEST = "test";

    /** Üretim. Profilsiz çalışmayla aynı. */
    public static final String PROD = "prod";

    /** AOT cache eğitim koşusu (ADR-0067): altyapısız açılış, context yenilenince çıkış. Yalnızca imaj alınırken. */
    public static final String TRAINING = "training";

    /** Bilinen adlar; başka bir adla servis açılmaz ({@link ProfileEnvironmentPostProcessor}). */
    public static final Set<String> KNOWN = Set.of(DEV, TEST, PROD, TRAINING);

    private ReservationProfiles() {}

    /** Geliştirici makinesi mi: compose'daki parolalar ve okunur log. */
    public static boolean isDev(Environment environment) {
        return environment.matchesProfiles(DEV);
    }

    /** AOT cache eğitim koşusu mu: altyapıya bağlanılmaz, ısınma yapılmaz. */
    public static boolean isTraining(Environment environment) {
        return environment.matchesProfiles(TRAINING);
    }

    /** API belgesi ve Swagger UI açık mı: yalnızca {@code dev} ve {@code test}. */
    public static boolean documentsApi(Environment environment) {
        return isDevOrTest(environment);
    }

    /** Üretim dışı mı ({@code dev} ya da {@code test}): geliştiriciye yönelik denetimler (ör. bağlantı sızıntısı tespiti) açık. */
    public static boolean isDevOrTest(Environment environment) {
        return environment.matchesProfiles(DEV, TEST);
    }
}
