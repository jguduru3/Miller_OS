package in.millos.app.items;

import in.millos.app.audit.AuditService;
import in.millos.domain.items.ItemPresets;
import in.millos.domain.items.ItemPresets.Preset;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The mill's item catalogue: what it buys, makes and sells, with presets for a variety's basmati grades. */
@Service
public class ItemService {
  static final Set<String> KINDS = Set.of("PADDY", "RICE", "BROKEN", "BYPRODUCT", "OTHER");
  private final JdbcClient jdbc;
  private final AuditService audit;
  public ItemService(JdbcClient jdbc, AuditService audit) { this.jdbc = jdbc; this.audit = audit; }

  public record ItemRequest(String code, String name, String kind, String variety, String grade, String lengthBand, String hsn, Boolean active) {}
  public record PresetRequest(String variety, String process, Boolean basmati) {}

  @Transactional(readOnly = true)
  public List<Map<String, Object>> items() {
    return jdbc.sql("""
        select code, name, kind, variety, grade, length_band as "lengthBand", hsn, active from item_master where tenant_id = current_tenant()
        order by array_position(array['PADDY','RICE','BROKEN','BYPRODUCT','OTHER'], kind), variety nulls last, code""").query().listOfRows();
  }

  @Transactional
  public Map<String, Object> save(ItemRequest r, Authentication who) {
    String code = r.code() == null ? "" : r.code().trim().toUpperCase(Locale.ROOT).replaceAll("\\s+", "-");
    if (!code.matches("[A-Z0-9][A-Z0-9-]{1,39}")) throw new IllegalArgumentException("Item code: letters, digits and dashes, for example RICE-1121-DUBAR");
    String kind = r.kind() == null ? "" : r.kind().trim().toUpperCase(Locale.ROOT);
    if (!KINDS.contains(kind)) throw new IllegalArgumentException("Kind is PADDY, RICE, BROKEN, BYPRODUCT or OTHER");
    if (r.name() == null || r.name().trim().length() < 2) throw new IllegalArgumentException("Give the item's name");
    String hsn = r.hsn() == null || r.hsn().isBlank() ? null : r.hsn().replaceAll("\\s", "");
    if (hsn != null && !hsn.matches("\\d{4,8}")) throw new IllegalArgumentException("HSN is 4 to 8 digits");
    jdbc.sql("""
        insert into item_master(tenant_id, code, name, kind, variety, grade, length_band, hsn, active, created_by) values (current_tenant(), ?, ?, ?, ?, ?, ?, ?, ?, ?)
        on conflict (tenant_id, code) do update set name = excluded.name, kind = excluded.kind, variety = excluded.variety, grade = excluded.grade,
          length_band = excluded.length_band, hsn = excluded.hsn, active = excluded.active, updated_by = excluded.created_by, updated_at = now()""")
        .params(code, r.name().trim(), kind, blank(r.variety()), blank(r.grade()), blank(r.lengthBand()), hsn, r.active() == null || r.active(), who.getName()).update();
    audit.record(who.getName(), "items.save", code, null, r.name().trim() + " · " + kind, null);
    return items().stream().filter(i -> code.equals(i.get("code"))).findFirst().orElseThrow();
  }

  /** Adds a variety's standard items; items already in the catalogue are left as the mill has them. */
  @Transactional
  public Map<String, Object> applyPreset(PresetRequest r, Authentication who) {
    List<Preset> ps = Boolean.FALSE.equals(r.basmati()) ? ItemPresets.nonBasmati(r.variety()) : ItemPresets.basmati(r.variety(), r.process());
    int added = 0;
    for (Preset p : ps)
      added += jdbc.sql("""
          insert into item_master(tenant_id, code, name, kind, variety, grade, length_band, hsn, created_by) values (current_tenant(), ?, ?, ?, ?, ?, ?, ?, ?)
          on conflict (tenant_id, code) do nothing""").params(p.code(), p.name(), p.kind(), p.variety(), p.grade(), p.lengthBand(), p.hsn(), who.getName()).update();
    audit.record(who.getName(), "items.preset", r.variety(), null, added + " items added", null);
    return Map.of("added", added, "kept", ps.size() - added);
  }

  static String blank(String s) { return s == null || s.isBlank() ? null : s.trim(); }
}
