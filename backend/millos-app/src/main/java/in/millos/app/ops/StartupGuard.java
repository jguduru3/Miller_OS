package in.millos.app.ops;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * Refuses to start in a setup that would be unsafe in production. The 'local' profile turns on developer sign-in (anyone
 * can mint a token) and demo data; on Cloud Run (K_SERVICE is set there) that must never happen.
 */
@Component
public class StartupGuard {
  public StartupGuard(Environment env) {
    List<String> p = problems(Set.copyOf(Arrays.asList(env.getActiveProfiles())), System.getenv());
    if (!p.isEmpty()) throw new IllegalStateException("MillOS will not start: " + String.join("; ", p));
  }

  public static List<String> problems(Set<String> profiles, Map<String, String> env) {
    List<String> out = new ArrayList<>();
    boolean cloudRun = env.get("K_SERVICE") != null;
    if (cloudRun && profiles.contains("local")) out.add("the 'local' profile (developer sign-in and demo data) is active on Cloud Run service " + env.get("K_SERVICE"));
    if (cloudRun && !profiles.contains("gcp")) out.add("running on Cloud Run without the 'gcp' profile");
    if (profiles.contains("local") && profiles.contains("gcp")) out.add("the 'local' and 'gcp' profiles are both active");
    return out;
  }
}
