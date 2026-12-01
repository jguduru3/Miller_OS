package in.millos.app.branding;

import in.millos.app.audit.AuditService;
import in.millos.domain.admin.Branding;
import java.sql.Array;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The mill's branding: its name on screen, its colour and its dashboard tiles. Read by everyone in the mill; set by the owner. */
@Service
public class BrandingService {
  private final JdbcClient jdbc;
  private final AuditService audit;
  public BrandingService(JdbcClient jdbc, AuditService audit) { this.jdbc = jdbc; this.audit = audit; }

  public record BrandingRequest(String displayName, String primaryColor, List<String> dashboardTiles) {}

  static List<String> tiles(Object a) {
    try { return a == null ? null : Arrays.asList((String[]) ((Array) a).getArray()); } catch (java.sql.SQLException e) { throw new IllegalStateException(e); }
  }

  @Transactional(readOnly = true)
  public Map<String, Object> get() {
    Map<String, Object> out = new LinkedHashMap<>();
    Map<String, Object> t = jdbc.sql("select name, demo from tenant where id = current_tenant()").query().singleRow();
    Map<String, Object> b = jdbc.sql("select display_name, primary_color, dashboard_tiles from mill_branding where tenant_id = current_tenant()").query().listOfRows()
        .stream().findFirst().orElse(Map.of());
    out.put("millName", t.get("name"));
    out.put("demo", t.get("demo"));
    out.put("displayName", b.get("display_name"));
    out.put("primaryColor", b.get("primary_color"));
    List<String> tiles = tiles(b.get("dashboard_tiles"));
    out.put("dashboardTiles", tiles == null ? Branding.TILES : tiles);
    out.put("allTiles", Branding.TILES);
    return out;
  }

  @Transactional
  public Map<String, Object> save(BrandingRequest r, Authentication who) {
    String name = Branding.requireName(r.displayName()), color = Branding.requireColor(r.primaryColor());
    List<String> tiles = Branding.requireTiles(r.dashboardTiles());
    Map<String, Object> before = get();
    jdbc.sql("""
        insert into mill_branding(tenant_id, display_name, primary_color, dashboard_tiles, updated_by) values (current_tenant(), ?, ?, ?::text[], ?)
        on conflict (tenant_id) do update set display_name = excluded.display_name, primary_color = excluded.primary_color,
          dashboard_tiles = excluded.dashboard_tiles, updated_by = excluded.updated_by, updated_at = now()""")
        .params(name, color, tiles == null ? null : "{" + String.join(",", tiles) + "}", who.getName()).update();
    audit.record(who.getName(), "admin.branding", "Branding", before.get("displayName") + " · " + before.get("primaryColor") + " · " + before.get("dashboardTiles"),
        name + " · " + color + " · " + (tiles == null ? Branding.TILES : tiles), null);
    return get();
  }
}
