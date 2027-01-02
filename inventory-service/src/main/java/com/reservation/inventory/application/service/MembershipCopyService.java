package com.reservation.inventory.application.service;

import com.reservation.inventory.application.port.in.MembershipCopies;
import com.reservation.inventory.application.port.out.MembershipRepository;
import com.reservation.inventory.domain.Membership;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
class MembershipCopyService implements MembershipCopies {

    private static final Logger LOG = LoggerFactory.getLogger(MembershipCopyService.class);

    private final MembershipRepository memberships;

    MembershipCopyService(MembershipRepository memberships) {
        this.memberships = memberships;
    }

    @Override
    public void remove(UUID membership) {
        memberships.delete(membership);
    }

    @Override
    public void apply(Membership membership) {
        if (!memberships.saveIfNewer(membership)) {
            LOG.debug("Membership {} version {} is not newer, skipped", membership.id(), membership.version());
        }
    }
}
