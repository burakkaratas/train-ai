package com.reservation.platform.logging;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.json.JsonWriter.MemberPath;

class SensitiveKeysJsonMembersCustomizerTest {

    @ParameterizedTest
    @ValueSource(
            strings = {
                "password",
                "Password",
                "db_password",
                "passwd",
                "secret",
                "clientSecret",
                "token",
                "accessToken",
                "refresh_token",
                "authorization",
                "Authorization",
                "cookie",
                "Set-Cookie",
                "api_key",
                "apiKey",
                "email",
                "e-mail",
                "card",
                "cardNumber",
                "card_number",
                "pan",
                "cvv",
                "cvc",
                "iban",
                "address",
                "phone",
                "phoneNumber"
            })
    void sensitiveNamesAreRecognised(String name) {
        assertThat(SensitiveKeysJsonMembersCustomizer.isSensitiveName(name)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "id",
                "user.id",
                "trace.id",
                "span.id",
                "errorCode",
                "message",
                "level",
                "logger",
                "path",
                "method",
                "status_code",
                "route",
                "duration",
                "action",
                "outcome",
                "booking.id",
                "span",
                "panel",
                "expanded",
                "tokens_total"
            })
    void ordinaryNamesPass(String name) {
        // "span" ve "panel": parça eşleşir, alt dize eşleşmez. "tokens_total": "tokens" değil "token" aranır.
        assertThat(SensitiveKeysJsonMembersCustomizer.isSensitiveName(name)).isFalse();
    }

    /** Biçimleyicinin gördüğü yol iç içe nesneye açılmıştır: yalnızca son parça bakılır. */
    @ParameterizedTest
    @ValueSource(strings = {"http.request.headers.authorization", "user.email", "customer.card_number"})
    void onlyTheLastSegmentOfThePathMatters(String path) {
        assertThat(SensitiveKeysJsonMembersCustomizer.isSensitive(MemberPath.of(path)))
                .isTrue();
        assertThat(SensitiveKeysJsonMembersCustomizer.isSensitive(MemberPath.of("user.id")))
                .isFalse();
        assertThat(SensitiveKeysJsonMembersCustomizer.isSensitive(null)).isFalse();
    }
}
