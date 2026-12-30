package com.reservation.backoffice.application.port.out;

import com.reservation.backoffice.application.PlanDetail;
import java.util.UUID;

/** Üyelik planının sahibi (membership-service, ADR-0103): yönetici her planı ve üyelerini okur. */
public interface Plans {

    PlanDetail plan(UUID planId);
}
