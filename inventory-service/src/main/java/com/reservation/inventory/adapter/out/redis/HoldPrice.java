package com.reservation.inventory.adapter.out.redis;

import com.reservation.inventory.domain.Money;
import java.math.BigDecimal;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/** Tutmanın hash'indeki {@code price} alanı (ADR-0105): {@code 750.00 TRY}. Boş ya da yoksa tutmada tutar yok. */
final class HoldPrice {

    private static final String FIELD = "price";

    private HoldPrice() {}

    static String write(@Nullable Money price) {
        return price == null
                ? ""
                : price.amount().toPlainString() + " " + price.currency().getCurrencyCode();
    }

    static @Nullable Money read(Map<String, String> fields) {
        String value = fields.get(FIELD);
        if (value == null || value.isEmpty()) {
            return null;
        }
        int space = value.indexOf(' ');
        return Money.of(new BigDecimal(value.substring(0, space)), value.substring(space + 1));
    }
}
