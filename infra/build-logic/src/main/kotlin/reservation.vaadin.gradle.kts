// Convention plugin: Vaadin Flow arayüzü (ADR-0089). Sunucuda çalışan Java arayüzü; tarayıcıya giden JavaScript Vaadin'in
// hazır paketinden gelir, projede ön yüz kodu yok.
//
//   Spring entegrasyonu, Flow çekirdeği    -> vaadin-spring-boot-starter (Vaadin BOM'u), bileşen kataloğu olmadan
//   arayüz bileşenleri                     -> serviste, yalnızca kullanılanlar (katalogdaki bundle)
//   giriş, rol, token relay               -> platform-starter (reservation.security.mode=login)
//   arayüz testleri                       -> tarayıcısız testler (browserless-test-spring), test suite'inde

plugins {
    java
    id("com.vaadin.flow")
}

dependencies {
    implementation(platform(library("vaadin-bom")))
    implementation(library("vaadin-spring-boot-starter")) {
        // Starter Vaadin'in bütün bileşenlerini getirir (kırk modül ve collaboration-engine): kullanılmayan kod jar'da ve
        // bağımlılık taramasında kalırdı. Servis kullandığı bileşenleri kendisi ekler.
        exclude(group = "com.vaadin", module = "vaadin-core-components")
    }
    testImplementation(platform(library("vaadin-bom")))
    testImplementation(library("browserless-test-spring"))
    testImplementation(library("spring-security-test"))
    // Tarayıcısız testin taban sınıfı her bileşenin test sarmalayıcısını (test(Select), test(Upload), ...) imzasında taşır;
    // bileşenler onun "provided" bağımlılığı, derleyici sınıflarını ister. Yalnızca test sınıf yolunda; Vaadin'in ücretsiz
    // bileşenleri (ticari olanlar, ör. Charts, yok), sürüm Vaadin BOM'undan.
    listOf(
        "accordion", "avatar", "breadcrumbs", "button", "card", "checkbox", "combo-box", "confirm-dialog", "context-menu",
        "date-picker", "date-time-picker", "details", "dialog", "form-layout", "grid", "icons", "list-box", "login",
        "markdown", "master-detail-layout", "menu-bar", "messages", "notification", "popover", "radio-button", "select",
        "side-nav", "slider", "split-layout", "tabs", "text-field", "time-picker", "upload", "virtual-list",
    ).forEach { testImplementation("com.vaadin:vaadin-$it-flow") }
}

vaadin {
    // Her build üretim modunda: arayüz yalnızca Vaadin'in hazır bileşenlerini kullanır, projede ön yüz kodu yok; Vaadin
    // önceden derlenmiş üretim paketini (vaadin-prod-bundle) kullanır, npm ve Vite çalışmaz. bootRun da aynı paketle
    // açılır (vaadin-dev, sıcak yükleme yok): değişiklik yeniden başlatmayla görünür.
    productionMode = true
}
