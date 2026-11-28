package in.millos.domain.purchase;

/** How paddy enters the mill. CMR and job work are custody stock owned by someone else. */
public enum PurchaseType {
  DIRECT, BROKER, CMR, JOB_WORK;
  public boolean isCustody() { return this == CMR || this == JOB_WORK; }
}
