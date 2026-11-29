package com.fasterxml.jackson.databind;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Test stand-in: a small strict JSON reader/writer for the ObjectMapper calls MillOS uses. */
public class ObjectMapper {
  public JsonNode readTree(String s) { return new JsonNode(new Reader(s).value()); }
  @SuppressWarnings("unchecked")
  public <T> T readValue(String s, Class<T> t) { if (t != JsonNode.class) throw new UnsupportedOperationException(t.getName()); return (T) readTree(s); }
  public String writeValueAsString(Object o) { return write(o); }

  static String write(Object o) {
    if (o == null) return "null";
    if (o instanceof String s) return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    if (o instanceof Number || o instanceof Boolean) return o.toString();
    if (o instanceof Map<?, ?> m) { StringBuilder b = new StringBuilder("{"); for (var e : m.entrySet()) { if (b.length() > 1) b.append(','); b.append(write(e.getKey().toString())).append(':').append(write(e.getValue())); } return b.append('}').toString(); }
    if (o instanceof Iterable<?> it) { StringBuilder b = new StringBuilder("["); for (Object x : it) { if (b.length() > 1) b.append(','); b.append(write(x)); } return b.append(']').toString(); }
    return write(o.toString());
  }

  private static final class Reader {
    final String s; int i;
    Reader(String s) { this.s = s; }
    void ws() { while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++; }
    Object value() {
      ws(); char c = s.charAt(i);
      if (c == '{') { i++; Map<String, Object> m = new LinkedHashMap<>(); ws(); if (s.charAt(i) == '}') { i++; return m; }
        while (true) { ws(); String k = (String) value(); ws(); i++; m.put(k, value()); ws(); if (s.charAt(i++) == '}') return m; } }
      if (c == '[') { i++; List<Object> l = new ArrayList<>(); ws(); if (s.charAt(i) == ']') { i++; return l; }
        while (true) { l.add(value()); ws(); if (s.charAt(i++) == ']') return l; } }
      if (c == '"') { StringBuilder b = new StringBuilder(); i++; while (s.charAt(i) != '"') { char x = s.charAt(i++); if (x == '\\') x = s.charAt(i++); b.append(x); } i++; return b.toString(); }
      if (s.startsWith("true", i)) { i += 4; return true; }
      if (s.startsWith("false", i)) { i += 5; return false; }
      if (s.startsWith("null", i)) { i += 4; return null; }
      int st = i; while (i < s.length() && "+-0123456789.eE".indexOf(s.charAt(i)) >= 0) i++;
      return new BigDecimal(s.substring(st, i));
    }
  }
}
