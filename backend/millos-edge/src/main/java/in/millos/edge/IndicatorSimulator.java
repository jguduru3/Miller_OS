package in.millos.edge;

import java.util.Random;

/**
 * Stands in for a weighbridge indicator during local development and demos: after a vehicle drives on,
 * readings swing, then settle within a few kilograms of the true weight, flagged US then ST like a real indicator.
 */
public final class IndicatorSimulator {
  private final Random random;
  private double currentKg;
  private long targetKg;

  public IndicatorSimulator(long seed) { this.random = new Random(seed); }

  public synchronized void load(long targetKg) { this.targetKg = targetKg; }
  public synchronized void unload() { this.targetKg = 0; }

  public synchronized String nextFrame() {
    double diff = targetKg - currentKg;
    currentKg += diff * 0.45;
    double remaining = Math.abs(targetKg - currentKg);
    if (targetKg == 0 && remaining < 10) currentKg = 0;
    else currentKg += remaining > 50 ? (random.nextDouble() - 0.5) * remaining * 0.2 : random.nextInt(9) - 4;
    long kg = Math.round(currentKg);
    String flag = Math.abs(targetKg - kg) > 30 ? "US" : "ST";
    return String.format("%s,GS,%+08dkg", flag, kg);
  }
}
