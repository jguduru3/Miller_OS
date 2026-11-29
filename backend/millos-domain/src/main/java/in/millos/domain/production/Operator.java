package in.millos.domain.production;

/** Someone working on the floor. Approvers (owner, mill manager, production manager) sign off exceptions and corrections. */
public record Operator(String name, boolean approver) {}
