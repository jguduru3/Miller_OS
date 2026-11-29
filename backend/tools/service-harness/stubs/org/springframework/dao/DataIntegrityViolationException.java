package org.springframework.dao;
/** Stand-in for Spring's translation of SQLState class 23 (integrity constraint violation). */
public class DataIntegrityViolationException extends RuntimeException {
  private static final long serialVersionUID = 1L;
  public DataIntegrityViolationException(String m, Throwable cause) { super(m, cause); }
  public Throwable getMostSpecificCause() { Throwable t = this; while (t.getCause() != null) t = t.getCause(); return t; }
}
