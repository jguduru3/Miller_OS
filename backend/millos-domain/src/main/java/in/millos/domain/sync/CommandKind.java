package in.millos.domain.sync;

/** Append-only events (weighments, stage moves) never conflict; edits to shared records can. */
public enum CommandKind { APPEND_EVENT, EDIT }
