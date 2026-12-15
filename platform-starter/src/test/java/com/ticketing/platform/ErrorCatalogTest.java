package com.ticketing.platform;

import com.ticketing.platform.test.AbstractErrorCatalogTest;

/** Platform'un kendi kodları ({@code PLT-...}), yanıt başlıkları ve Bean Validation kısıtlarının mesajları. */
class ErrorCatalogTest extends AbstractErrorCatalogTest {

    @Override
    protected String basename() {
        return "platform-messages";
    }
}
