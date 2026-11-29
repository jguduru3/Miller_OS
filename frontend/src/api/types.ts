// Shapes returned by the Spring Boot API (and mirrored by the mock in mock/server.mjs).
export interface Me { user: string; roles: string[]; tenantId: string; tenantCode: string; tenantName: string; plan: string; plants: { id: string; code: string; name: string }[] }
export interface Kpi { key: string; label: string; value: number | null; unit: string; changePct: number | null; previous: number | null; target: number | null; targetLabel: string | null; goodWhen: 'up' | 'down' }
export interface CmrPosition { riceDueMt: number; balanceMt: number; daysLeft: number; requiredPaceMtPerDay: number; projectedShortfallMt: number; risk: 'LOW' | 'MEDIUM' | 'HIGH' }
export interface CmrRow { agreementId: string; season: string; agency: string; riceType: string; obligation: { paddyReceivedMt: number; outturnPct: number; deliveredAcceptedMt: number; deadline: string; riceCapacityMtPerDay: number }; position: CmrPosition }
export interface Dashboard {
  periodDays: number; kpis: Kpi[];
  gate: { arrived: number; inYard: number; rejected: number; unloaded: number; exited: number; receivedMt: number };
  money: { stockValue: number; payables: number };
  stock: { item: string; qtyMt: number; value: number }[];
  openByStage: Record<string, number>;
  lots: { lotNo: string; status: string; headRicePct: number | null; outturnPct: number | null; unaccountedPct: number | null; massBalanceException: boolean }[];
  cmr: CmrRow[];
  attention: { severity: 'critical' | 'attention'; title: string; detail: string; link: string }[];
}
export type Stage = 'GATE_ENTRY' | 'QUALITY' | 'GROSS_WEIGHT' | 'UNLOADING' | 'TARE_WEIGHT' | 'BILLING' | 'GATE_PASS' | 'EXITED' | 'REJECTED' | 'CANCELLED';
export interface BoardCard { id: string; tokenNo: number; vehicleNo: string; party: string; purchaseType: string; variety: string | null; bags: number; stage: Stage; waitingMinutes: number }
export interface TokenView { id: string; tokenNo: number; stage: Stage; version: number; netMt: number | null; manualWeight: boolean }
export interface TokenDetail {
  id: string; tokenNo: number; vehicleNo: string; driverName: string | null; driverPhone: string | null; party: string; purchaseType: string; variety: string | null; bags: number | null;
  stage: Stage; moisturePct: number | null; fmPct: number | null; godown: string | null; stack: string | null; rejectReason: string | null; version: number; openedAt: string; stageAt: string;
  manualPending?: boolean; cancelReason?: string | null;
  events: { type: string; actor: string; detail: string | null; at: string }[];
  weighments: { kind: string; kg: number; stable: boolean; manual: boolean; reason: string | null; deviceId: string; at: string }[];
  bill: { billNo: string; payableQtl: number; paddyValue: number; netPayable: number; status: string } | null;
}
export interface PurchaseBill { netWeightMt: number; bagWeightMt: number; moistureDeductionPct: number; foreignMatterDeductionPct: number; payableQuintals: number; paddyValue: number; advanceAdjusted: number; hamali: number; brokerCommission: number; netPayableToSeller: number; landedCostPerQuintal: number; custodyStock: boolean }
export interface BillRow { id: string; billNo: string; tokenNo: number; party: string; purchaseType: string; payableQtl: number; ratePerQtl: number; paddyValue: number; advanceAdjusted: number; brokerCommission: number; netPayable: number; status: string; createdAt: string }
export interface StockRow { location: string; item: string; qty_mt: number; bags: number; last_movement_at: string }
export interface StockVariance { bookMt: number; physicalMt: number; varianceMt: number; variancePct: number; varianceValue: number; needsOwnerApproval: boolean }
