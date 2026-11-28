import java.io.File;
import java.lang.reflect.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;
/** Minimal test runner for the sandbox: runs every @Test method in compiled test classes. */
public class ShimRunner {
  public static void main(String[] args) throws Exception {
    Path root = Paths.get(args[0]);
    URLClassLoader cl = new URLClassLoader(Arrays.stream(args[1].split(File.pathSeparator)).map(p -> { try { return Paths.get(p).toUri().toURL(); } catch (Exception e) { throw new RuntimeException(e); } }).toArray(URL[]::new));
    Class<? extends java.lang.annotation.Annotation> testAnn = (Class) cl.loadClass("org.junit.jupiter.api.Test");
    List<String> classes = new ArrayList<>();
    try (var s = Files.walk(root)) { s.filter(p -> p.toString().endsWith("Test.class") && !p.toString().contains("$")).forEach(p -> classes.add(root.relativize(p).toString().replace(File.separatorChar, '.').replaceAll("\\.class$", ""))); }
    Collections.sort(classes);
    int pass = 0, failN = 0; List<String> failures = new ArrayList<>();
    for (String cn : classes) {
      Class<?> c = cl.loadClass(cn);
      Method[] ms = c.getDeclaredMethods(); Arrays.sort(ms, Comparator.comparing(Method::getName));
      for (Method m : ms) {
        if (!m.isAnnotationPresent(testAnn)) continue;
        m.setAccessible(true);
        try { Constructor<?> k = c.getDeclaredConstructor(); k.setAccessible(true); m.invoke(k.newInstance()); pass++; System.out.println("  PASS " + c.getSimpleName() + "." + m.getName()); }
        catch (InvocationTargetException e) { failN++; Throwable t = e.getCause(); String msg = c.getSimpleName() + "." + m.getName() + " -> " + t.getClass().getSimpleName() + ": " + t.getMessage(); failures.add(msg); System.out.println("  FAIL " + msg); }
      }
    }
    System.out.println("\nTests: " + (pass + failN) + "  passed: " + pass + "  failed: " + failN);
    System.exit(failN == 0 ? 0 : 1);
  }
}
