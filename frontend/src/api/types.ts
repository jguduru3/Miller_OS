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
export interface Device { code: string; kind: string; plant: string; lastSeenAt: string | null; revoked: boolean }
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
export interface Customer { id: string; name: string; gstin: string | null; stateCode: string | null; creditLimitInr: number | null; phone: string | null; address: string | null; outstanding: number; lastInvoice: string | null }
export type OrderStatus = 'QUOTATION' | 'CONFIRMED' | 'CLOSED' | 'CANCELLED';
export interface OrderRow { id: string; orderNo: string; status: OrderStatus; customer: string; total: number; createdBy: string; createdAt: string; creditOverrideBy: string | null; orderedMt: number; dispatchedMt: number }
export interface OrderLine { id: number; lineNo: number; item: string; qtyMt: number; ratePerQtl: number; gstPct: number; dispatchedMt: number }
export interface OrderDetail { id: string; orderNo: string; status: OrderStatus; customerId: string; customer: string; gstin: string | null; placeOfSupply: string; taxable: number; cgst: number; sgst: number; igst: number; total: number;
  createdBy: string; createdAt: string; creditOverrideBy: string | null; creditOverrideReason: string | null; cancelReason: string | null; lines: OrderLine[];
  dispatches: { id: string; invoiceNo: string; invoiceDate: string; vehicleNo: string; ewayBillNo: string | null; total: number; complianceMode: string }[] }
export interface OrderView { id: string; orderNo: string; status: OrderStatus; total: number; creditOverride: boolean; notice?: string | null }
export interface DispatchView { id: string; invoiceNo: string; total: number; ewayBillNo: string | null; irn: string | null; complianceMode: string; orderStatus: OrderStatus }
export interface DispatchRow { id: string; invoiceNo: string; invoiceDate: string; customer: string; vehicleNo: string; ewayBillNo: string | null; total: number; complianceMode: string; orderNo: string }
export interface Invoice { id: string; invoiceNo: string; invoiceDate: string; vehicleNo: string; transporter: string | null; distanceKm: number | null; ewayBillNo: string | null; ewayValidUntil: string | null;
  irn: string | null; complianceMode: string; taxable: number; cgst: number; sgst: number; igst: number; total: number; orderNo: string; placeOfSupply: string; seller: string; sellerGstin: string | null;
  sellerState: string | null; plant: string; buyer: string; buyerGstin: string | null; buyerState: string | null; buyerAddress: string | null;
  lines: { item: string; qtyMt: number; ratePerQtl: number; gstPct: number; lotNo: string | null; hsn: string; taxable: number }[] }
export interface AgeingTotals { d0to30: number; d31to60: number; d61to90: number; over90: number; total: number }
export interface ReceivableRow { dispatchId: string; invoiceNo: string; invoiceDate: string; customer: string; total: number; settled: number; due: number; bucket: string; days: number }
export interface Receivables { invoices: ReceivableRow[]; customers: (AgeingTotals & { customer: string })[]; total: AgeingTotals }
export interface PayableRow { billId: string; billNo: string; billDate: string; payee: string; purchaseType: string; netPayable: number; paid: number; pending: number; due: number; bucket: string }
export interface Payables { bills: PayableRow[]; total: AgeingTotals }
export interface ReceiptRow { id: string; receiptNo: string; customer: string; amount: number; mode: string; reference: string | null; receivedOn: string; createdBy: string; settled: number; cancelledBy: string | null; cancelReason: string | null }
export interface ReceiptView { id: string; receiptNo: string; settled: { invoiceNo: string; amount: number }[]; onAccount: number }
export interface PaymentRow { id: string; paymentNo: string; payee: string; payeeKind: string; amount: number; mode: string; reference: string | null; status: 'PENDING' | 'PAID' | 'REJECTED';
  requestedBy: string; requestedAt: string; decidedBy: string | null; decisionReason: string | null; paidOn: string | null; bills: string | null }
export interface PaymentView { id: string; paymentNo: string; status: 'PENDING' | 'PAID' | 'REJECTED'; payee: string; amount: number }
export interface DayBookRow { type: 'Sales' | 'Purchase' | 'Receipt' | 'Payment'; no: string; party: string; amount: number; at: string; by: string | null }
export interface AppUser { id: string; displayName: string; email: string | null; phone: string | null; active: boolean; invitedBy: string | null; createdAt: string; lastSeenAt: string | null; roles: string[]; status: 'ACTIVE' | 'INVITED' | 'DISABLED' }
export interface MillSetting { group: string; key: string; label: string; type: 'NUMBER' | 'BOOLEAN' | 'CHOICE'; sensitive: boolean; min: number | null; max: number | null; choices: string[];
  default: number | boolean | string; value: number | boolean | string; updatedBy?: string; updatedAt?: string }
export interface PartyRow { id: string; kind: string; name: string; phone: string | null; pan: string | null; gstin: string | null; address: string | null; active: boolean; createdAt: string }
export interface AlertRow { code: string; severity: 'HIGH' | 'MEDIUM' | 'LOW'; count: number; amount: number | null; quantityMt: number | null; page: string }
export interface DailySummaryView { day: string; mill: string; trucksIn: number; paddyReceivedMt: number; purchaseValue: number; paddyMilledMt: number; riceProducedMt: number;
  headRiceYieldPct: number | null; dispatchedMt: number; invoiced: number; received: number; paid: number; cashIn: number; cashOut: number; alerts: AlertRow[] }
export interface LotMarginRow { lotId: string; lotNo: string; variety: string | null; closedAt: string; custody: boolean; inputQtl: number; paddyCostPerQtl?: number | null; paddyCost?: number | null;
  outputValue?: number; margin?: number | null; marginPct?: number | null; marginPerQtlPaddy?: number | null; missingPrices?: string[]; paddyCostKnown?: boolean; complete?: boolean }
export interface CmrAgreementRow { id: string; season: string; agency: string; riceType: 'RAW' | 'BOILED'; allottedMt: number; outturnPct: number; frkRatio: number | null; frkTolerancePct: number;
  deadline: string; status: 'OPEN' | 'CLOSED'; closeReason: string | null; receivedMt: number; acceptedMt: number; pendingMt: number; rejectedToRedeliver: number; riceDueMt: number; balanceMt: number;
  risk?: 'LOW' | 'MEDIUM' | 'HIGH'; daysLeft?: number; requiredPaceMtPerDay?: number; projectedShortfallMt?: number }
export interface CmrDeliveryRow { id: string; ackNo: string; depot: string; lorryNo: string; bags: number; riceMt: number; frkKg: number | null; deliveredOn: string;
  result: 'PENDING' | 'ACCEPTED' | 'REJECTED' | 'REDELIVERED'; resultReason: string | null; resultBy: string | null; item: string | null; location: string | null; lotNo: string | null;
  createdBy: string | null; redeliveredAs: string | null; redeliveryOfAck: string | null }
export interface MachineRow { id: string; code: string; name: string; kind: string; line: string | null; installedOn: string | null; status: 'ACTIVE' | 'RETIRED';
  meterHours: number | null; meterReadAt: string | null; openBreakdownId: string | null; openSeverity: 'STOPPED' | 'DEGRADED' | null; openSince: string | null; openDescription: string | null; overdue: number; dueSoon: number }
export interface MaintTaskRow { id: string; machineId: string; machineCode: string; machineName: string; title: string; intervalDays: number | null; intervalHours: number | null; statutory: boolean;
  lastDoneOn: string | null; lastDoneBy: string | null; certificateNo: string | null; dueOn: string | null; dueAtHours: number | null; meterHours: number | null; status: 'OK' | 'DUE_SOON' | 'OVERDUE' }
export interface BreakdownRow { id: string; machineCode: string; machineName: string; line: string | null; severity: 'STOPPED' | 'DEGRADED'; description: string; startedAt: string; endedAt: string | null;
  reportedBy: string; action: string | null; cause: string | null; costInr: number | null; closedBy: string | null; downtimeMinutes: number | null }
export interface ReliabilityRow { machineId: string; machineCode: string; machineName: string; failures: number; downtimeHours: number; mtbfHours: number | null; mttrHours: number | null; availabilityPct: number | null }
export interface EnergyMeterRow { id: string; code: string; kind: 'GRID' | 'SOLAR' | 'DG'; consumerNo: string | null; multiplier: number; openingKwh: number; status: 'ACTIVE' | 'REPLACED';
  replacedReason: string | null; lastReadingDate: string | null; lastRegisterKwh: number | null }
export interface EnergyDayRow { date: string; gridKwh: number; solarKwh: number; dgKwh: number; dieselLitres: number; kwh: number; milledMt: number; kwhPerMt: number | null; flags: string[] }
export interface EnergySummary { days: EnergyDayRow[]; metersNotRead: { code: string; kind: string; lastReadingDate: string | null }[];
  totals: { gridKwh: number; solarKwh: number; dgKwh: number; dieselLitres: number; kwh: number; milledMt: number; kwhPerMt: number | null; targetKwhPerMt: number; solarSharePct: number | null;
    cost: { gridCost: number; demandCost: number; dieselCost: number; total: number; perMt: number | null } } }
export interface LabourWorker { id: string; code: string; name: string; kind: 'PERMANENT' | 'CASUAL' | 'HAMALI'; dailyRate: number | null; gangId: string | null; gangName: string | null; leader: boolean;
  uan: string | null; esiNo: string | null; mobile: string | null; active: boolean; advanceOutstanding: number }
export interface LabourRoster { gangs: { id: string; name: string; active: boolean }[]; workers: LabourWorker[] }
export interface AttendanceRow { workerId: string; code: string; name: string; kind: string; gangName: string | null; status: 'P' | 'H' | 'A' | null; locked: boolean }
export interface PieceRow { id: string; date: string; gangName: string; activity: string; bags: number; ratePerBag: number; amount: number; recordedBags: number | null; overrideReason: string | null; recordedBy: string }
export interface WageSheetRow { id: string; fromDate: string; toDate: string; status: 'DRAFT' | 'APPROVED' | 'PAID'; preparedBy: string; approvedBy: string | null; gross: number; net: number; pfTotal: number; esiTotal: number; workers: number; belowMinimum: number }
export interface WageLine { workerId: string; code: string; name: string; kind: string; days: number; timeWages: number; pieceWages: number; gross: number; pfEmployee: number; esiEmployee: number;
  advanceRecovered: number; net: number; belowMinimum: boolean; notes: string; paidMode: 'CASH' | 'BANK' | null; paidReference: string | null; paidOn: string | null }
export interface WageSheet extends Omit<WageSheetRow, 'workers' | 'belowMinimum'> { approvalNote: string | null; lines: WageLine[] }
export interface GstRateRow { rate: number; taxable: number; igst: number; cgst: number; sgst: number }
export interface GstInvoiceRows { invoiceNo: string; date: string; customerName: string; customerGstin: string | null; placeOfSupply: string; value: number; rows: GstRateRow[] }
export interface GstReport { period: string; gstin: string; invoices: number; b2b: GstInvoiceRows[]; b2cl: GstInvoiceRows[];
  b2cs: { supplyType: string; placeOfSupply: string; rate: number; taxable: number; igst: number; cgst: number; sgst: number }[];
  exempt: { supplyType: string; value: number }[];
  hsn: { b2b: boolean; hsn: string; description: string; rate: number; qtyMt: number; value: number; taxable: number; igst: number; cgst: number; sgst: number }[];
  documents: { prefix: string; from: string; to: string; issued: number; missingNumbers: number }[];
  gstr3b: { taxable: number; igst: number; cgst: number; sgst: number; exempt: number; interStateUnregisteredByState: Record<string, [number, number]> };
  checks: { level: 'ERROR' | 'WARNING'; invoiceNo: string; message: string }[] }
export interface GstFiling { returnType: 'GSTR1' | 'GSTR3B'; arn: string; filedOn: string; filedBy: string; invoices: number; taxable: number; tax: number }
export interface NoteInvoiceLine { lineId: number; item: string; qtyMt: number; ratePerQtl: number; gstPct: number; creditedTaxable: number; debitedTaxable: number; returnedMt: number }
export interface NoteInvoice { dispatchId: string; invoiceNo: string; invoiceDate: string; customer: string; total: number; creditNoteDeadline: string; lines: NoteInvoiceLine[] }
export interface SalesNote { id: string; kind: 'CREDIT' | 'DEBIT'; reasonCode: string; reason: string; status: 'REQUESTED' | 'ISSUED' | 'REJECTED'; noteNo: string | null; noteDate: string | null;
  invoiceNo: string; customer: string; taxable: number; total: number; returnLocation: string | null; requestedBy: string; decidedBy: string | null; decisionReason: string | null; applied: number }
export interface AuditEntry { seq: number; at: string; actor: string; action: string; reference: string | null; before: string | null; after: string | null; reason: string | null }
export interface AuditPage { entries: AuditEntry[]; nextBeforeSeq: number | null }
export interface AuditVerify { verified: boolean; entries: number; brokenAt: number | null }
