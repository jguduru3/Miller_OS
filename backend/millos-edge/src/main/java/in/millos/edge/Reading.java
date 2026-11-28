package in.millos.edge;

/** One indicator frame. indicatorStable is null when the indicator does not send a stability flag. */
public record Reading(long kg, Boolean indicatorStable) {}
