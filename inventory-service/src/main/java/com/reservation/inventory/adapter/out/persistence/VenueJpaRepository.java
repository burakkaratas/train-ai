package com.reservation.inventory.adapter.out.persistence;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** Spring Data JPA deposu: salonlar. */
interface VenueJpaRepository extends JpaRepository<VenueEntity, UUID> {}
