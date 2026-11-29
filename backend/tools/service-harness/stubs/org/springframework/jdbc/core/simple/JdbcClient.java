package org.springframework.jdbc.core.simple;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.RowMapper;

/**
 * Test stand-in for Spring's JdbcClient over one JDBC connection (the harness's current transaction). Implements only
 * the fluent calls MillOS uses, with Spring's semantics: single() needs exactly one row, SQLState 23xxx becomes
 * DataIntegrityViolationException, single-column results are converted to the requested type.
 */
public class JdbcClient {
  private static final ThreadLocal<Connection> CURRENT = new ThreadLocal<>();
  public static void bind(Connection c) { CURRENT.set(c); }
  public static Connection current() { Connection c = CURRENT.get(); if (c == null) throw new IllegalStateException("no transaction"); return c; }

  public Spec sql(String sql) { return new Spec(sql); }

  public static final class Spec {
    private final String sql; private final List<Object> params = new ArrayList<>();
    Spec(String sql) { this.sql = sql; }
    public Spec param(Object v) { params.add(v); return this; }
    public Spec params(Object... vs) { for (Object v : vs) params.add(v); return this; }
    public Rows query() { return new Rows(run(rs -> { List<Map<String, Object>> out = new ArrayList<>(); ResultSetMetaData md = rs.getMetaData();
      while (rs.next()) { Map<String, Object> m = new LinkedHashMap<>(); for (int i = 1; i <= md.getColumnCount(); i++) m.put(md.getColumnLabel(i), rs.getObject(i)); out.add(m); } return out; })); }
    public <T> Mapped<T> query(Class<T> type) { return new Mapped<>(run(rs -> { List<T> out = new ArrayList<>(); while (rs.next()) out.add(convert(rs.getObject(1), type)); return out; })); }
    public <T> Mapped<T> query(RowMapper<T> m) { return new Mapped<>(run(rs -> { List<T> out = new ArrayList<>(); int n = 0; while (rs.next()) out.add(m.mapRow(rs, n++)); return out; })); }
    public int update() {
      try (PreparedStatement ps = prepare()) { return ps.executeUpdate(); } catch (SQLException e) { throw translate(e); }
    }
    private interface Reader<R> { R read(ResultSet rs) throws SQLException; }
    private <R> R run(Reader<R> r) {
      try (PreparedStatement ps = prepare(); ResultSet rs = ps.executeQuery()) { return r.read(rs); } catch (SQLException e) { throw translate(e); }
    }
    private PreparedStatement prepare() throws SQLException {
      PreparedStatement ps = current().prepareStatement(sql);
      for (int i = 0; i < params.size(); i++) { Object v = params.get(i); if (v == null) ps.setNull(i + 1, Types.NULL); else ps.setObject(i + 1, v); }
      return ps;
    }
  }

  static RuntimeException translate(SQLException e) {
    if (e.getSQLState() != null && e.getSQLState().startsWith("23")) return new DataIntegrityViolationException(e.getMessage(), e);
    return new IllegalStateException("SQL failed: " + e.getMessage(), e);
  }

  @SuppressWarnings("unchecked")
  static <T> T convert(Object v, Class<T> t) {
    if (v == null || t.isInstance(v)) return (T) v;
    if (t == Long.class && v instanceof Number n) return (T) Long.valueOf(n.longValue());
    if (t == Integer.class && v instanceof Number n) return (T) Integer.valueOf(n.intValue());
    if (t == BigDecimal.class && v instanceof Number n) return (T) new BigDecimal(n.toString());
    if (t == String.class) return (T) v.toString();
    if (t == UUID.class) return (T) UUID.fromString(v.toString());
    if (t == Boolean.class) return (T) Boolean.valueOf(v.toString());
    throw new IllegalArgumentException("cannot convert " + v.getClass() + " to " + t);
  }

  public static final class Rows {
    private final List<Map<String, Object>> rows;
    Rows(List<Map<String, Object>> rows) { this.rows = rows; }
    public List<Map<String, Object>> listOfRows() { return rows; }
    public Map<String, Object> singleRow() { if (rows.size() != 1) throw new IllegalStateException("expected 1 row, got " + rows.size()); return rows.get(0); }
  }

  public static final class Mapped<T> {
    private final List<T> list;
    Mapped(List<T> list) { this.list = list; }
    public List<T> list() { return list; }
    public T single() { if (list.size() != 1) throw new IllegalStateException("expected 1 row, got " + list.size()); return list.get(0); }
    public Optional<T> optional() { if (list.size() > 1) throw new IllegalStateException("expected at most 1 row, got " + list.size()); return list.isEmpty() ? Optional.empty() : Optional.ofNullable(list.get(0)); }
  }
}
