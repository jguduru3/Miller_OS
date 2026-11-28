package in.millos.domain.gate;

import java.time.Instant;

/** Immutable record of a stage change; becomes an audit entry and an outbox event. */
public record GateEvent(int token, String type, String actor, String detail, Instant at) {}
