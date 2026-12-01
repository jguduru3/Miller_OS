package com.fasterxml.jackson.databind;

import java.util.Map;

/** Test stand-in for the JsonNode calls MillOS uses (hasNonNull, get, asText, asBoolean, asLong). */
public final class JsonNode {
  final Object v;
  JsonNode(Object v) { this.v = v; }
  @SuppressWarnings("unchecked")
  public JsonNode get(String k) { return v instanceof Map<?, ?> m && m.containsKey(k) ? new JsonNode(((Map<String, Object>) m).get(k)) : null; }
  public boolean hasNonNull(String k) { JsonNode n = get(k); return n != null && n.v != null; }
  public String asText() { return v == null ? "null" : v.toString(); }
  public boolean asBoolean() { return v instanceof Boolean b ? b : Boolean.parseBoolean(asText()); }
  public long asLong() { return v instanceof Number n ? n.longValue() : Long.parseLong(asText()); }
  @Override public String toString() { return ObjectMapper.write(v); }
}
