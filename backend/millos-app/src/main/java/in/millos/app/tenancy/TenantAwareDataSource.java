package in.millos.app.tenancy;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import javax.sql.DataSource;
import org.springframework.jdbc.datasource.DelegatingDataSource;

/**
 * Stamps every borrowed connection with the current tenant (app.tenant_id) so PostgreSQL row-level security
 * filters every query, and wipes it before the connection returns to the pool. With no tenant in context the
 * setting is empty and RLS returns no rows: failure is closed, never open.
 */
public class TenantAwareDataSource extends DelegatingDataSource {

  public TenantAwareDataSource(DataSource target) { super(target); }

  @Override public Connection getConnection() throws SQLException { return stamp(super.getConnection()); }
  @Override public Connection getConnection(String u, String p) throws SQLException { return stamp(super.getConnection(u, p)); }

  private static Connection stamp(Connection c) throws SQLException {
    setTenant(c, TenantContext.current().map(Object::toString).orElse(""));
    return (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(), new Class<?>[]{Connection.class}, (proxy, method, args) -> {
      if ("close".equals(method.getName())) {
        try { if (!c.isClosed()) setTenant(c, ""); } finally { c.close(); }
        return null;
      }
      if ("unwrap".equals(method.getName()) && args != null && ((Class<?>) args[0]).isInstance(c)) return c;
      try { return method.invoke(c, args); } catch (InvocationTargetException e) { throw e.getCause(); }
    });
  }

  private static void setTenant(Connection c, String tenant) throws SQLException {
    boolean auto = c.getAutoCommit();
    try (PreparedStatement ps = c.prepareStatement("select set_config('app.tenant_id', ?, false)")) {
      ps.setString(1, tenant);
      ps.execute();
    }
    if (!auto) c.commit();
  }
}
