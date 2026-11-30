import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { describe, expect, it } from 'vitest';
import { key, parseCsv, parseXlsx } from './sheet';

const fixture = (n: string) => { const b = readFileSync(resolve(process.cwd(), 'src/lib/__fixtures__', n)); return b.buffer.slice(b.byteOffset, b.byteOffset + b.byteLength) as ArrayBuffer; };
const expected = [
  { kind: 'FARMER', name: 'Ramaiah', mobile: '+91 98480 22338', pan: '', gstin: '', address: 'Nalgonda, "Main" road' },
  { kind: 'BROKER', name: 'Venkat & Sons', mobile: '9848011122', pan: 'ABCPV1234K', gstin: '', address: '' },
  { kind: 'TRADER', name: 'Laxmi Traders', mobile: '', pan: '', gstin: '36AABCS1234K1Z5', address: 'Miryalguda' },
];

describe('spreadsheet import reader', () => {
  it('header text becomes field keys', () => {
    expect(key('Daily rate (₹)')).toBe('daily_rate');
    expect(key(' Qty MT ')).toBe('qty_mt');
    expect(key('ESI no.')).toBe('esi_no');
  });
  it('reads an .xlsx with inline strings and absolute paths (as some tools write)', async () => {
    const s = await parseXlsx(fixture('parties.xlsx'));
    expect(s.headers).toEqual(['kind', 'name', 'mobile', 'pan', 'gstin', 'address']);
    expect(s.rows).toEqual(expected);
  });
  it('reads an .xlsx with shared strings, relative paths and sparse cells (as Excel writes)', async () => {
    const s = await parseXlsx(fixture('parties-excel-style.xlsx'));
    expect(s.rows).toEqual(expected);
  });
  it('reads CSV with quotes, commas, CRLF, a byte-order mark and blank lines', () => {
    const csv = '\uFEFFKind,Name,Mobile,PAN,GSTIN,Address\r\nFARMER,Ramaiah,+91 98480 22338,,,"Nalgonda, ""Main"" road"\r\nBROKER,Venkat & Sons,9848011122,ABCPV1234K,,\r\n,,,,,\r\nTRADER,Laxmi Traders,,,36AABCS1234K1Z5,Miryalguda\r\n';
    expect(parseCsv(csv).rows).toEqual(expected);
  });
  it('refuses a file that is not a workbook', async () => {
    await expect(parseXlsx(new TextEncoder().encode('not a zip at all').buffer as ArrayBuffer)).rejects.toThrow(/not an Excel workbook/);
  });
});
