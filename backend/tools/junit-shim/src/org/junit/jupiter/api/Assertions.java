package org.junit.jupiter.api;
import java.util.Objects;
/** Sandbox-only subset of JUnit 5 Assertions with identical signatures. */
public final class Assertions {
  private Assertions() {}
  public static void assertEquals(Object e, Object a) { if (!Objects.equals(e, a)) throw new AssertionError("expected: <" + e + "> but was: <" + a + ">"); }
  public static void assertEquals(Object e, Object a, String m) { if (!Objects.equals(e, a)) throw new AssertionError(m + " ==> expected: <" + e + "> but was: <" + a + ">"); }
  public static void assertEquals(long e, long a) { if (e != a) throw new AssertionError("expected: <" + e + "> but was: <" + a + ">"); }
  public static void assertEquals(int e, int a) { if (e != a) throw new AssertionError("expected: <" + e + "> but was: <" + a + ">"); }
  public static void assertEquals(double e, double a, double d) { if (Math.abs(e - a) > d) throw new AssertionError("expected: <" + e + "> but was: <" + a + "> (delta " + d + ")"); }
  public static void assertTrue(boolean c) { if (!c) throw new AssertionError("expected: <true> but was: <false>"); }
  public static void assertTrue(boolean c, String m) { if (!c) throw new AssertionError(m); }
  public static void assertFalse(boolean c) { if (c) throw new AssertionError("expected: <false> but was: <true>"); }
  public static void assertFalse(boolean c, String m) { if (c) throw new AssertionError(m); }
  public static void assertNotNull(Object o) { if (o == null) throw new AssertionError("expected: not <null>"); }
  public static void assertNull(Object o) { if (o != null) throw new AssertionError("expected: <null> but was: <" + o + ">"); }
  public static void assertNotEquals(Object u, Object a) { if (Objects.equals(u, a)) throw new AssertionError("expected: not equal but was: <" + a + ">"); }
  public static void fail(String m) { throw new AssertionError(m); }
  @FunctionalInterface public interface Executable { void execute() throws Throwable; }
  public static <T extends Throwable> T assertThrows(Class<T> type, Executable ex) {
    try { ex.execute(); } catch (Throwable t) {
      if (type.isInstance(t)) return type.cast(t);
      throw new AssertionError("Unexpected exception type thrown, expected: <" + type.getName() + "> but was: <" + t.getClass().getName() + ">: " + t.getMessage());
    }
    throw new AssertionError("Expected " + type.getName() + " to be thrown, but nothing was thrown.");
  }
  public static <T extends Throwable> T assertThrows(Class<T> type, Executable ex, String message) {
    try { return assertThrows(type, ex); } catch (AssertionError e) { throw new AssertionError(message + " ==> " + e.getMessage()); }
  }
}
