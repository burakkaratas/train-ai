package com.ticketing.platform.error;

/**
 * platform-starter'ın kendi hata kodları. Mesajları {@code errors/platform-messages.properties} dosyasında.
 *
 * <p>Servisler kodu doğrudan string olarak yazar ({@code "EVT-BUS-0001"}); hata başına sabit tanımlanmaz. Burada sabit
 * var, çünkü bu kodları birden çok sınıf kullanıyor.
 */
public final class PlatformErrorCodes {

    /** Bean Validation: istekteki alanlar geçersiz; ayrıntı {@code errors} listesinde. */
    public static final String FIELDS_INVALID = "PLT-VAL-0001";
    /** Gövde okunamadı, parametre tipi yanlış, zorunlu parametre yok. */
    public static final String REQUEST_UNREADABLE = "PLT-VAL-0002";

    public static final String API_VERSION_UNSUPPORTED = "PLT-VAL-0003";
    public static final String API_VERSION_MISSING = "PLT-VAL-0004";
    public static final String PATH_NOT_FOUND = "PLT-VAL-0005";
    public static final String METHOD_NOT_ALLOWED = "PLT-VAL-0006";
    public static final String MEDIA_TYPE_UNSUPPORTED = "PLT-VAL-0007";

    /** Token yok, geçersiz ya da süresi dolmuş (401). */
    public static final String AUTHENTICATION_REQUIRED = "PLT-SEC-0001";
    /** Token geçerli ama rol yetmiyor (403). Sahiplik reddi servisin kendi kodudur. */
    public static final String ACCESS_DENIED = "PLT-SEC-0002";

    public static final String DOWNSTREAM_UNREACHABLE = "PLT-API-0001";

    /** Yakalanmamış her exception. */
    public static final String UNEXPECTED = "PLT-SYS-0001";
    /** Güvenlik zinciri geçti ama kimlik okunamadı: yapılandırma hatası. */
    public static final String IDENTITY_UNREADABLE = "PLT-SYS-0002";
    /** Uygulama yanlış yapılandırılmış ve açılamıyor (ör. varsayılan dil desteklenen diller arasında değil). */
    public static final String CONFIGURATION_INVALID = "PLT-SYS-0003";

    private PlatformErrorCodes() {}
}
