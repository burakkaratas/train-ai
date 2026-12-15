package com.ticketing.platform;

import com.ticketing.platform.test.AbstractErrorCatalogTest;
import java.nio.file.Path;

/** Platform'un kendi kodları ({@code PLT-...}) ve yanıt başlıkları. */
class ErrorCatalogTest extends AbstractErrorCatalogTest {

    @Override
    protected Path catalog() {
        return Path.of("src", "main", "resources", "errors", "platform-messages.properties");
    }
}
