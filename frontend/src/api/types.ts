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

export type Fraction = 'HEAD_RICE' | 'BROKEN' | 'REJECTION' | 'BRAN' | 'HUSK' | 'MOISTURE_LOSS' | 'OTHER';
export interface MassBalance { headRiceYieldPct: number; totalRiceOutturnPct: number; unaccountedKg: number; unaccountedPct: number; exception: boolean }
export interface LotRow { id: string; lotNo: string; kind: string; variety: string | null; machine: string | null; status: 'OPEN' | 'CLOSED'; custody: boolean | null; plannedMt: number | null; inputKg: number; headRiceKg: number; openedAt: string; closedAt: string | null; massBalanceException: boolean | null }
export interface LotView { id: string; lotNo: string; kind: string; status: 'OPEN' | 'CLOSED'; custody: boolean | null; inputKg: number; outputsKg: Partial<Record<Fraction, number>>; version: number; balance: MassBalance | null }
export interface LotMovement { id: number; kind: 'INPUT' | 'OUTPUT' | 'REVERSAL'; fraction: string | null; kg: number; location: string | null; item: string | null; actor: string; reason: string | null; reverses: number | null; at: string }
export interface LotDetail { id: string; lotNo: string; kind: string; variety: string | null; machine: string | null; status: 'OPEN' | 'CLOSED'; custody: boolean | null; plannedMt: number | null; version: number; plant: string;
  openedAt: string; openedBy: string | null; closedAt: string | null; closedBy: string | null; closeReason: string | null; closeResult: (MassBalance & { tolerancePct: number }) | null;
  inputKg: number; outputsKg: Partial<Record<Fraction, number>>; balance: MassBalance | null; movements: LotMovement[]; qc: { reportNo: string; verdict: string; at: string }[]; upstream: string[]; downstream: string[] }
export interface Device { code: string; kind: string; plant: string; lastSeenAt: string | null }
export type Verdict = 'PASS' | 'WATCH' | 'FAIL';
export type QcLotState = 'NOT_TESTED' | 'RELEASED' | 'HELD' | 'RELEASED_UNDER_CONCESSION';
export interface QcLimit { parameter: string; min?: number | null; max?: number | null; severity: 'FAIL' | 'WATCH' }
export interface QcSpecRow { id: string; code: string; name: string; variety: string | null; buyer: string | null; limits: string; active: boolean; version: number; updatedAt: string }
export interface QcBreach { parameter: string; value: number; min?: number | null; max?: number | null; severity: 'FAIL' | 'WATCH' }
export interface QcTestRow { id: string; reportNo: string; verdict: Verdict; results: string; breaches: string | null; shift: string | null; sampleRef: string | null; testedBy: string | null;
  testedAt: string; retestOf: string | null; lotNo: string | null; lotId: string | null; specCode: string | null; lotState: QcLotState | null }
export interface QcTestView { id: string; reportNo: string; verdict: Verdict; breaches: QcBreach[]; lotState: QcLotState | null }
export interface QcLotStatus { lotId: string; state: QcLotState; latest: { id: string; reportNo: string; verdict: Verdict; testedBy: string; testedAt: string } | null;
  concessions: { releasedBy: string; reason: string; at: string; reportNo: string }[] }
export interface QcCertificate { id: string; reportNo: string; verdict: Verdict; results: string; spec: string; breaches: string | null; testedBy: string | null; testedAt: string;
  sampleRef: string | null; shift: string | null; lotNo: string | null; variety: string | null; plant: string | null; mill: string | null; gstin: string | null; concession: string | null; concessionBy: string | null }
export interface StockLocation { id: string; code: string; kind: string; capacityMt: number | null; active: boolean; qtyMt: number }
export interface CountResult extends StockVariance { id: string; status: 'POSTED' | 'PENDING' | 'REJECTED' }
export interface CountRow { id: string; location: string; item: string; bookMt: number; physicalMt: number; varianceMt: number; variancePct: number; varianceValue: number;
  status: 'POSTED' | 'PENDING' | 'REJECTED'; countedBy: string; countedAt: string; decidedBy: string | null; decidedAt: string | null; decisionReason: string | null; postedMt: number | null }
export interface AgeingRow { location: string; item: string; qtyMt: number; upTo30: number; d31to90: number; d91to180: number; over180: number; oldestDays: number | null }
export interface MinimumRow { item: string; minMt: number; qtyMt: number; below: boolean }
export interface MovementRow { id: number; location: string; item: string; movement: string; qtyMt: number; bags: number | null; reference: string; lotRef: string | null; transferRef: string | null; at: string }
