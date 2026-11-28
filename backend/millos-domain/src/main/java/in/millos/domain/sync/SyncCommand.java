package in.millos.domain.sync;

/** A change made on a mill device, possibly while offline. idempotencyKey = deviceId:deviceSequence. */
public record SyncCommand(String idempotencyKey, String aggregateId, CommandKind kind, long baseVersion) {}
