package in.millos.edge;

public record OutboxCommand(long sequence, String idempotencyKey, String payload) {}
