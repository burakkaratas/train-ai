package com.reservation.platform.error;

/**
 * platform-starter'ın kendi hata kodları. Mesajları {@code errors/platform-messages.properties} dosyasında.
 *
 * <p>Servisler kodu doğrudan string olarak yazar ({@code "INV-BUS-0001"}); hata başına sabit tanımlanmaz. Burada sabit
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

    /** Hata mesajı değişikliği (ADR-0026): dil desteklenmiyor ya da bölgeli ({@code en-GB}). */
    public static final String LANGUAGE_UNSUPPORTED = "PLT-VAL-0008";
    /** Hata mesajı değişikliği: mesaj geçerli bir {@code MessageFormat} değil. */
    public static final String MESSAGE_FORMAT_INVALID = "PLT-VAL-0009";
    /** Hata mesajı değişikliği: parametre sayısı dosyadaki mesajınkinden farklı. */
    public static final String MESSAGE_ARGUMENTS_MISMATCH = "PLT-VAL-0010";

    /** Tekrarlanabilir istek (ADR-0047): {@code Idempotency-Key} başlığı yok ya da 1-255 görünür ASCII değil. */
    public static final String IDEMPOTENCY_KEY_INVALID = "PLT-VAL-0011";

    /** Hata kataloğunda böyle bir anahtar yok (404). */
    public static final String CATALOG_KEY_UNKNOWN = "PLT-BUS-0001";
    /** Koşullu istek: {@code If-Match} kaynağın güncel sürümüyle uyuşmuyor (412, ADR-0028). */
    public static final String VERSION_STALE = "PLT-BUS-0002";
    /** Kaynak aynı anda başka bir istekle değiştiriliyor: kilit beklemesi zaman aşımı ya da sürüm çakışması (409). */
    public static final String CONCURRENT_MODIFICATION = "PLT-BUS-0003";
    /** Aynı {@code Idempotency-Key} başka gövdeli bir istekle kullanılmış (422, ADR-0047). */
    public static final String IDEMPOTENCY_KEY_REUSED = "PLT-BUS-0004";
    /** Aynı {@code Idempotency-Key} ile ilk istek hâlâ sürüyor (409, ADR-0047). */
    public static final String IDEMPOTENT_REQUEST_IN_PROGRESS = "PLT-BUS-0005";
    /**
     * İstemci izin verilen istek sayısını aştı (429, ADR-0077): gateway'in istek sınırı. Yanıtın {@code Retry-After}
     * başlığı pencerenin bitişine kalan süredir.
     */
    public static final String TOO_MANY_REQUESTS = "PLT-BUS-0006";

    /** Token yok, geçersiz ya da süresi dolmuş (401). */
    public static final String AUTHENTICATION_REQUIRED = "PLT-SEC-0001";
    /** Token geçerli ama rol yetmiyor (403). Sahiplik reddi servisin kendi kodudur. */
    public static final String ACCESS_DENIED = "PLT-SEC-0002";

    /**
     * Bağımlı servise ulaşılamadı ya da zamanında yanıt vermedi (502, ADR-0053): bağlantı reddi, bağlanma, başlık ya da
     * gövde okuma süresi, kopan bağlantı. Yeniden denemek anlamlı.
     */
    public static final String DOWNSTREAM_UNREACHABLE = "PLT-API-0001";
    /** Bağımlı servis bir hata yanıtı döndü ve çağıran onu kendi kararına çevirmedi (502, ADR-0041). */
    public static final String DOWNSTREAM_REJECTED = "PLT-API-0002";
    /**
     * Bağımlı servis yanıt verdi ama yanıt okunamadı (502, ADR-0053): bozuk JSON, beklenmeyen içerik türü ya da gövde.
     * Sözleşme hatası; yeniden denemek aynı yanıtı getirir.
     */
    public static final String DOWNSTREAM_RESPONSE_INVALID = "PLT-API-0003";
    /**
     * Bağımlı servisin devresi açık (503, ADR-0069): servis art arda düştü, çağrı denenmeden reddedildi. Yanıtın
     * {@code Retry-After} başlığı devrenin bekleme süresidir; o süre dolunca yeniden denemek anlamlı.
     */
    public static final String DOWNSTREAM_UNAVAILABLE = "PLT-API-0004";

    /** Yakalanmamış her exception. */
    public static final String UNEXPECTED = "PLT-SYS-0001";
    /** Güvenlik zinciri geçti ama kimlik okunamadı: yapılandırma hatası. */
    public static final String IDENTITY_UNREADABLE = "PLT-SYS-0002";
    /** Uygulama yanlış yapılandırılmış ve açılamıyor (ör. varsayılan dil desteklenen diller arasında değil). */
    public static final String CONFIGURATION_INVALID = "PLT-SYS-0003";
    /**
     * Olay bir işlem dışında outbox'a yazıldı (ADR-0075): durumla birlikte geri alınamazdı. Programlama hatası; yazma ile
     * olay aynı işlemde olmalı.
     */
    public static final String OUTBOX_WITHOUT_TRANSACTION = "PLT-SYS-0004";
    /**
     * Outbox olayı kodlanamadı ya da okunamadı (ADR-0075): {@code eventId} yok, tür olay paketinde değil, yük bozuk.
     * Yayınlayıcı böyle satırı kenara koyar ({@code failed_at}).
     */
    public static final String OUTBOX_EVENT_UNREADABLE = "PLT-SYS-0005";
    /**
     * Okuma modelinin bir göçü kurala uymuyor ya da uygulanmış göçle çelişiyor (ADR-0080): ad, yeniden koşulamayan ifade,
     * aynı sürüm, değişmiş ya da silinmiş uygulanmış göç, uygulanmış göçten eski yeni göç. Açılış durur; düzeltme yeni
     * bir göç dosyasıdır.
     */
    public static final String CLICKHOUSE_MIGRATION_INVALID = "PLT-SYS-0006";
    /** Okuma modelinin göçü koşamadı (ADR-0080): ClickHouse ifadeyi reddetti ya da ulaşılamıyor. Açılış durur. */
    public static final String CLICKHOUSE_MIGRATION_FAILED = "PLT-SYS-0007";

    private PlatformErrorCodes() {}
}
