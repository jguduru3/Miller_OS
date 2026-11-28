package in.millos.domain.access;

import java.time.Instant;

/** A tenant administrator's time-boxed consent for platform support to look at their data. */
public record ConsentGrant(String tenantId, Instant expiresAt) {}
