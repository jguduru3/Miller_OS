package in.millos.domain.trace;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/** Directed acyclic graph of material movements: gate token to paddy lot to batches to packing to invoice. */
public final class LotGenealogy {
  private final Map<String, Set<String>> children = new HashMap<>();
  private final Map<String, Set<String>> parents = new HashMap<>();

  public void link(String parent, String child) {
    if (parent.equals(child) || downstream(child).contains(parent)) throw new IllegalArgumentException("Link " + parent + " -> " + child + " would create a cycle");
    children.computeIfAbsent(parent, k -> new LinkedHashSet<>()).add(child);
    parents.computeIfAbsent(child, k -> new LinkedHashSet<>()).add(parent);
  }

  public Set<String> upstream(String id) { return walk(id, parents); }
  public Set<String> downstream(String id) { return walk(id, children); }

  private static Set<String> walk(String start, Map<String, Set<String>> edges) {
    Set<String> seen = new LinkedHashSet<>();
    Deque<String> q = new ArrayDeque<>(edges.getOrDefault(start, Set.of()));
    while (!q.isEmpty()) {
      String n = q.poll();
      if (seen.add(n)) q.addAll(edges.getOrDefault(n, Set.of()));
    }
    return seen;
  }
}
