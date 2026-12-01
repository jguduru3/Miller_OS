import { describe, expect, it } from 'vitest';
import type { Invoice } from '../api/types';
import { bankStatementPdf, invoicePdf, rs, rupeesInWords } from './pdf';

const inv: Invoice = { id: 'x', invoiceNo: 'U1/26-27/00001', invoiceDate: '2026-12-01', vehicleNo: 'MH 04 AB 1234', transporter: 'Sharma Roadlines', distanceKm: 620,
  ewayBillNo: '331009876543', ewayValidUntil: '2026-12-05', irn: null, complianceMode: 'MANUAL', taxable: 180000, cgst: 0, sgst: 0, igst: 9000, total: 189000, orderNo: 'SO-U1-00001',
  placeOfSupply: '27', seller: 'Demo Rice Mill', sellerGstin: '36AABCD1234E1Z5', sellerState: '36', plant: 'Unit 1 · Miryalguda', buyer: 'Aarav Foods Pvt Ltd',
  buyerGstin: '27AAKCA5678M1Z9', buyerState: '27', buyerAddress: 'Pune', lines: [{ item: 'BRAN', qtyMt: 10, ratePerQtl: 1800, gstPct: 5, lotNo: null, hsn: '2302', taxable: 180000 }] } as Invoice;

describe('PDF documents', () => {
  it('writes rupees in Indian words', () => {
    expect(rupeesInWords(189000)).toBe('Rupees One Lakh Eighty-Nine Thousand Only');
    expect(rupeesInWords(12500000.5)).toBe('Rupees One Crore Twenty-Five Lakh and Fifty Paise Only');
    expect(rupeesInWords(1999)).toBe('Rupees One Thousand Nine Hundred Ninety-Nine Only');
    expect(rupeesInWords(0)).toBe('Rupees Zero Only');
    expect(rs(189000)).toBe('Rs. 1,89,000.00');
  });
  it('makes a tax invoice with IGST, HSN and the amount in words', () => {
    const doc = invoicePdf(inv, new Date('2026-12-01T10:00:00Z'));
    const raw = doc.output();
    expect(raw.startsWith('%PDF-')).toBe(true);
    for (const s of ['TAX INVOICE', 'U1/26-27/00001', '27AAKCA5678M1Z9', 'IGST', '2302', 'Rs. 1,89,000.00', 'Rupees One Lakh Eighty-Nine Thousand Only', 'Place of supply: Maharashtra \\(27\\)'])   // PDF text escapes brackets
      expect(raw, s).toContain(s);
    expect(raw).not.toContain('CGST');
  });
  it('makes a stock statement that keeps custody stock out and names items without a rate', () => {
    const raw = bankStatementPdf({ asOf: '2026-11-30', stock: [{ item: 'RICE-1121-FULL', qty_mt: 7.8, bags: 312, rate_per_qtl: 9000, basis: 'opening rate', value: 702000 },
      { item: 'RICE-1121-DUBAR', qty_mt: 0.9, bags: 0, rate_per_qtl: null, basis: null, value: null }], custody: [{ item: 'CUSTODY-PADDY-1121', qty_mt: 5 }],
      unpriced: ['RICE-1121-DUBAR'], stockValue: 702000, receivablesEligible: 0, receivableMaxAgeDays: 90, creditors: 0, stockMarginPct: 25, receivablesMarginPct: 40,
      stockAfterMargin: 526500, receivablesAfterMargin: 0, sanctionedLimit: null, drawingPower: 526500 }, 'Veer Basmati').output();
    for (const s of ['STOCK STATEMENT', 'Rs. 7,02,000.00', 'Rs. 5,26,500.00', 'not included above: CUSTODY-PADDY-1121 5 MT', 'No rate available', 'RICE-1121-DUBAR']) expect(raw, s).toContain(s);
  });
});
