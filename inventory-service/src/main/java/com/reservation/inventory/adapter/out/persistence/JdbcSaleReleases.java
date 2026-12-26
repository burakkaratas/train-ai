package com.reservation.inventory.adapter.out.persistence;

import com.reservation.inventory.application.port.out.SaleReleases;
import com.reservation.inventory.domain.HoldId;
import java.time.Instant;
import java.util.Optional;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** {@link SaleReleases} portu: {@code sale.released_at} (V13). */
@Repository
class JdbcSaleReleases implements SaleReleases {

    private final SaleRows sales;

    JdbcSaleReleases(SaleRows sales) {
        this.sales = sales;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Instant> releasedAt(HoldId id) {
        return sales.releasedAt(id);
    }
}
