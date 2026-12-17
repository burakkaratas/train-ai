package com.ticketing.event;

import com.ticketing.platform.test.AbstractStartsWithoutRedisIT;

/** Redis'e ulaşılamazken servis açılır (ADR-0033): duyuru aboneliği arka planda yeniden denenir. */
class StartsWithoutRedisIT extends AbstractStartsWithoutRedisIT {}
