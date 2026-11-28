package in.millos.app.cmr;

import in.millos.domain.cmr.CmrControlTower;
import in.millos.domain.cmr.CmrObligation;
import in.millos.domain.cmr.CmrPosition;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** CMR control tower: one row per agreement with obligation, progress, pace and projected shortfall. */
@Service
public class CmrService {
  private final JdbcClient jdbc;
  private final Clock clock;
  private final CmrControlTower tower = new CmrControlTower();

  public CmrService(JdbcClient jdbc, Clock clock) { this.jdbc = jdbc; this.clock = clock; }

  public record AgreementRisk(UUID agreementId, String season, String agency, String riceType, CmrObligation obligation, CmrPosition position) {}

  @Transactional(readOnly = true)
  public List<AgreementRisk> controlTower() {
    BigDecimal paddyCapacity = jdbc.sql("select coalesce(sum(capacity_mt_per_day),0) from plant").query(BigDecimal.class).single();
    LocalDate today = LocalDate.now(clock);
    return jdbc.sql("""
        select a.id, a.season, a.agency, a.rice_type, a.paddy_received_mt, a.outturn_pct, a.deadline,
               coalesce((select sum(k.rice_mt) from cmr_ack k where k.agreement_id = a.id and k.result in ('ACCEPTED','REDELIVERED')), 0) as delivered
        from cmr_agreement a order by a.deadline""")
        .query((rs, n) -> {
          BigDecimal outturn = rs.getBigDecimal("outturn_pct");
          BigDecimal riceCapacity = paddyCapacity.multiply(outturn).divide(BigDecimal.valueOf(100), 3, RoundingMode.HALF_UP);
          CmrObligation o = new CmrObligation(rs.getBigDecimal("paddy_received_mt"), outturn, rs.getBigDecimal("delivered"),
              rs.getDate("deadline").toLocalDate(), riceCapacity);
          return new AgreementRisk(rs.getObject("id", UUID.class), rs.getString("season"), rs.getString("agency"), rs.getString("rice_type"), o, tower.assess(o, today));
        }).list();
  }
}
