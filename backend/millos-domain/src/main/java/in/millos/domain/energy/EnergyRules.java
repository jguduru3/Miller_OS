package in.millos.domain.energy;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Electricity and diesel at a mill. Meters (grid, solar generation, diesel generator) are read as their cumulative register,
 * in date order, never backwards; a day's units are the difference times the meter's multiplying factor (HT meters read
 * through current transformers). Cost is grid units at the energy charge, the monthly demand charge on contract demand spread
 * over the days, and diesel; solar costs nothing at the margin. Unusual days are flagged against the mill's own recent normal.
 */
public final class EnergyRules {
  private EnergyRules() {}

  public static final Set<String> KINDS = Set.of("GRID", "SOLAR", "DG");
  static final BigDecimal HIGH_FACTOR = new BigDecimal("1.20");     // 20% above the recent median
  static final BigDecimal IDLE_SHARE = new BigDecimal("0.10");      // a no-milling day using over 10% of a normal day
  static final BigDecimal DG_MIN_KWH_PER_LITRE = new BigDecimal("2.5");
  static final int NORMAL_DAYS = 14, NORMAL_MIN_POINTS = 5;

  /** A reading follows the last one: a later date, a register not below it; diesel only for a generator. */
  public static void requireReading(String kind, LocalDate lastDate, BigDecimal lastRegister, LocalDate date, BigDecimal register, BigDecimal dieselLitres, LocalDate today) {
    if (date == null || date.isAfter(today)) throw new EnergyRuleViolation("A reading cannot be dated in the future");
    if (register == null || register.signum() < 0) throw new EnergyRuleViolation("Give the meter register (kWh), zero or more");
    if (lastDate != null && !date.isAfter(lastDate)) throw new EnergyRuleViolation("This meter already has a reading for " + lastDate + "; readings go in date order, one a day");
    if (lastRegister != null && register.compareTo(lastRegister) < 0)
      throw new EnergyRuleViolation("The meter cannot go back: last " + lastRegister.stripTrailingZeros().toPlainString() + " kWh, now " + register.stripTrailingZeros().toPlainString()
          + " kWh. If the meter was replaced, register the new meter");
    if (dieselLitres != null && !"DG".equals(kind)) throw new EnergyRuleViolation("Diesel is recorded only for a generator");
    if (dieselLitres != null && dieselLitres.signum() < 0) throw new EnergyRuleViolation("Diesel used cannot be negative");
  }

  /** Units since the last reading: register difference times the multiplying factor. */
  public static BigDecimal units(BigDecimal previousRegister, BigDecimal register, BigDecimal multiplier) {
    return register.subtract(previousRegister).multiply(multiplier).setScale(2, RoundingMode.HALF_UP);
  }

  public record Cost(BigDecimal gridCost, BigDecimal demandCost, BigDecimal dieselCost, BigDecimal total, BigDecimal perMt) {}

  /** Cost of a period. The demand charge is monthly: a period of N days carries N/30 of it. */
  public static Cost cost(BigDecimal gridKwh, BigDecimal ratePerKwh, BigDecimal contractKva, BigDecimal demandPerKvaMonth, int days,
                          BigDecimal dieselLitres, BigDecimal dieselPrice, BigDecimal milledMt) {
    BigDecimal grid = gridKwh.multiply(ratePerKwh).setScale(2, RoundingMode.HALF_UP);
    BigDecimal demand = contractKva.multiply(demandPerKvaMonth).multiply(BigDecimal.valueOf(days)).divide(BigDecimal.valueOf(30), 2, RoundingMode.HALF_UP);
    BigDecimal diesel = dieselLitres.multiply(dieselPrice).setScale(2, RoundingMode.HALF_UP);
    BigDecimal total = grid.add(demand).add(diesel);
    return new Cost(grid, demand, diesel, total, milledMt != null && milledMt.signum() > 0 ? total.divide(milledMt, 2, RoundingMode.HALF_UP) : null);
  }

  public static BigDecimal intensity(BigDecimal kwh, BigDecimal milledMt) {
    return milledMt == null || milledMt.signum() <= 0 ? null : kwh.divide(milledMt, 1, RoundingMode.HALF_UP);
  }

  public static BigDecimal solarSharePct(BigDecimal solarKwh, BigDecimal totalKwh) {
    return totalKwh.signum() <= 0 ? null : solarKwh.multiply(BigDecimal.valueOf(100)).divide(totalKwh, 1, RoundingMode.HALF_UP);
  }

  public record Day(LocalDate date, BigDecimal kwh, BigDecimal milledMt, BigDecimal dgKwh, BigDecimal dieselLitres) {}

  /** Flags on one day, judged against the previous 14 days' median (at least 5 such days, else nothing to judge by). */
  public static List<String> flags(Day day, List<Day> previous) {
    List<String> out = new ArrayList<>();
    List<Day> recent = previous.stream().filter(d -> d.date().isBefore(day.date()) && !d.date().isBefore(day.date().minusDays(NORMAL_DAYS))).toList();
    BigDecimal mi = median(recent.stream().map(d -> intensity(d.kwh(), d.milledMt())).filter(x -> x != null).toList());
    BigDecimal mk = median(recent.stream().filter(d -> d.milledMt() != null && d.milledMt().signum() > 0).map(Day::kwh).toList());
    BigDecimal i = intensity(day.kwh(), day.milledMt());
    if (i != null && mi != null && i.compareTo(mi.multiply(HIGH_FACTOR)) > 0) out.add("HIGH_INTENSITY");
    if ((day.milledMt() == null || day.milledMt().signum() == 0) && mk != null && day.kwh().compareTo(mk.multiply(IDLE_SHARE)) > 0) out.add("IDLE_CONSUMPTION");
    if (day.dieselLitres() != null && day.dieselLitres().signum() > 0 && day.dgKwh() != null
        && day.dgKwh().divide(day.dieselLitres(), 2, RoundingMode.HALF_UP).compareTo(DG_MIN_KWH_PER_LITRE) < 0) out.add("DG_INEFFICIENT");
    return out;
  }

  static BigDecimal median(List<BigDecimal> xs) {
    if (xs.size() < NORMAL_MIN_POINTS) return null;
    List<BigDecimal> s = xs.stream().sorted().toList();
    int n = s.size();
    return n % 2 == 1 ? s.get(n / 2) : s.get(n / 2 - 1).add(s.get(n / 2)).divide(BigDecimal.valueOf(2), 2, RoundingMode.HALF_UP);
  }
}
