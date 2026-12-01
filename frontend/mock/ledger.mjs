// Final accounts for the mock API (same contract and posting rules as LedgerService): each record a balanced voucher,
// journals that must balance, stock valued as on the bank statement.
import { bankStatement } from './bank.mjs';
const STD = [['1100', 'Cash in hand', 'ASSET', 'Current assets'], ['1110', 'Bank', 'ASSET', 'Current assets'], ['1200', 'Sundry debtors (customers)', 'ASSET', 'Current assets'],
  ['1210', 'Advances to suppliers', 'ASSET', 'Current assets'], ['1220', 'Advances to workers', 'ASSET', 'Current assets'], ['2100', 'Sundry creditors (paddy sellers)', 'LIABILITY', 'Current liabilities'],
  ['2110', 'Brokerage payable', 'LIABILITY', 'Current liabilities'], ['2120', 'Wages payable', 'LIABILITY', 'Current liabilities'], ['2130', 'PF payable', 'LIABILITY', 'Current liabilities'],
  ['2140', 'ESI payable', 'LIABILITY', 'Current liabilities'], ['2200', 'Output CGST', 'LIABILITY', 'Duties and taxes'], ['2210', 'Output SGST', 'LIABILITY', 'Duties and taxes'],
  ['2220', 'Output IGST', 'LIABILITY', 'Duties and taxes'], ['3100', 'Capital', 'EQUITY', 'Capital'], ['3200', 'Opening balances', 'EQUITY', 'Capital'], ['4100', 'Sales', 'INCOME', 'Revenue from operations'],
  ['4110', 'Sales returns and allowances (credit notes)', 'INCOME', 'Revenue from operations'], ['4120', 'Sales adjustments (debit notes)', 'INCOME', 'Revenue from operations'],
  ['4200', 'Hamali recovered from sellers', 'INCOME', 'Other income'], ['5100', 'Paddy purchases', 'EXPENSE', 'Cost of materials'], ['5110', 'Opening stock brought in', 'EXPENSE', 'Cost of materials'],
  ['5200', 'Wages and labour', 'EXPENSE', 'Employee and labour costs'], ['5300', 'Brokerage', 'EXPENSE', 'Direct expenses'], ['5900', 'Rounding differences', 'EXPENSE', 'Other expenses']];
const r2 = (n) => Math.round(n * 100) / 100;
const day = (iso) => new Date(Date.parse(iso) + 5.5 * 3600e3).toISOString().slice(0, 10);

function accounts(mill) { const m = new Map(STD.map(([code, name, kind, group]) => [code, { code, name, kind, group, standard: true }]));
  for (const a of mill.ledgerAccounts ?? []) m.set(a.code, { ...a, standard: false }); return m; }

function postings(mill, from, to) {
  const out = [], add = (dt, code, dr, cr) => { if (dt >= from && dt <= to && (dr || cr)) out.push({ dt, code, dr: r2(dr), cr: r2(cr) }); };
  for (const d of mill.dispatches ?? []) { const tax = (d.cgst ?? 0) + (d.sgst ?? 0) + (d.igst ?? 0), diff = r2(d.total - d.taxable - tax);
    add(d.invoiceDate, '1200', d.total, 0); add(d.invoiceDate, '4100', 0, d.taxable); add(d.invoiceDate, '2200', 0, d.cgst ?? 0); add(d.invoiceDate, '2210', 0, d.sgst ?? 0);
    add(d.invoiceDate, '2220', 0, d.igst ?? 0); if (diff) add(d.invoiceDate, '5900', Math.max(-diff, 0), Math.max(diff, 0)); }
  for (const b of mill.bills ?? []) { if (b.status === 'CANCELLED' || !(b.paddyValue > 0)) continue; const dt = day(b.createdAt), adv = b.advanceAdjusted ?? 0, rest = r2(b.paddyValue - adv - b.netPayable);
    add(dt, '5100', b.paddyValue, 0); add(dt, '2100', 0, b.netPayable); add(dt, '1210', 0, adv); if (rest) add(dt, '4200', Math.max(-rest, 0), Math.max(rest, 0));
    if (b.brokerCommission > 0) { add(dt, '5300', b.brokerCommission, 0); add(dt, '2110', 0, b.brokerCommission); } }
  for (const r of mill.receipts ?? []) { if (r.cancelled) continue; add(r.receivedOn, r.mode === 'CASH' ? '1100' : '1110', r.amount, 0); add(r.receivedOn, '1200', 0, r.amount); }
  for (const p of mill.payments ?? []) { if (p.status !== 'PAID') continue; const dt = p.paidOn ?? day(p.decidedAt ?? p.requestedAt); add(dt, '2100', p.amount, 0); add(dt, p.mode === 'CASH' ? '1100' : '1110', 0, p.amount); }
  for (const j of mill.journals ?? []) for (const l of j.lines) add(j.entry_date, l.account, l.debit, l.credit);
  return out;
}
const totals = (mill, from, to) => { const t = new Map(); for (const p of postings(mill, from, to)) { const e = t.get(p.code) ?? [0, 0]; e[0] = r2(e[0] + p.dr); e[1] = r2(e[1] + p.cr); t.set(p.code, e); } return t; };
const natural = (k, dr, cr) => (k === 'ASSET' || k === 'EXPENSE' ? r2(dr - cr) : r2(cr - dr));
const stockAt = (mill, d) => bankStatement(mill, d).stockValue;
const prev = (d) => new Date(Date.parse(d) - 864e5).toISOString().slice(0, 10);

export function ledgerRoute({ p, m, url, body, ctx, mill, rule, need }) {
  if (!p.startsWith('/api/v1/ledger')) return undefined;
  const acc = accounts(mill), q = (k) => url.searchParams.get(k);
  let r;
  if (p === '/api/v1/ledger/accounts' && m === 'GET') return [...acc.values()];
  if (p === '/api/v1/ledger/accounts' && m === 'POST') { need(ctx, ['OWNER', 'MILL_MANAGER', 'ACCOUNTANT']);
    rule(/^[6-9]\d{3}$/.test(body.code ?? ''), 'Your accounts use codes 6000 to 9999, for example 6100 Rent'); rule(!acc.has(body.code), `Account ${body.code} already exists`);
    rule(['ASSET', 'LIABILITY', 'EQUITY', 'INCOME', 'EXPENSE'].includes(body.kind), 'Kind is ASSET, LIABILITY, EQUITY, INCOME or EXPENSE'); rule((body.name ?? '').trim().length >= 2, 'Give the account a name');
    (mill.ledgerAccounts ??= []).push({ code: body.code, name: body.name.trim(), kind: body.kind, group: body.group || { ASSET: 'Fixed assets', LIABILITY: 'Loans', EQUITY: 'Capital', INCOME: 'Other income', EXPENSE: 'Indirect expenses' }[body.kind] });
    return { code: body.code }; }
  if (p === '/api/v1/ledger/journals' && m === 'POST') { need(ctx, ['OWNER', 'MILL_MANAGER', 'ACCOUNTANT']);
    rule((body.narration ?? '').trim().length >= 5, 'Give a narration (at least 5 characters), for example Rent for November'); rule((body.lines ?? []).length >= 2, 'A journal entry has at least two lines');
    let dr = 0, cr = 0; for (const l of body.lines) { rule(acc.has(l.accountCode), `Account ${l.accountCode} is not in the chart of accounts`); const d = l.debit ?? 0, c = l.credit ?? 0;
      rule(d >= 0 && c >= 0 && (d > 0) !== (c > 0), 'Each line is either a debit or a credit, above zero'); dr = r2(dr + d); cr = r2(cr + c); }
    rule(dr === cr, `Debits ${dr} and credits ${cr} do not balance`);
    mill.journals ??= []; const no = `JV-${String(mill.journals.length + 1).padStart(5, '0')}`;
    mill.journals.unshift({ id: no, entry_no: no, entry_date: body.date, narration: body.narration.trim(), created_by: ctx.user, lines: body.lines.map((l) => ({ account: l.accountCode, debit: l.debit ?? 0, credit: l.credit ?? 0 })) });
    return { id: no, entryNo: no }; }
  if (!(r = p.match(/^\/api\/v1\/ledger\/plants\/[^/]+\/(trial-balance|profit-and-loss|balance-sheet|journals)$/)) || m !== 'GET') return undefined;
  if (r[1] === 'journals') return (mill.journals ?? []).map((j) => ({ ...j, lines: JSON.stringify(j.lines) }));
  if (r[1] === 'trial-balance') { const rows = []; let dr = 0, cr = 0;
    for (const [code, [d, c]] of [...totals(mill, '2000-01-01', q('asOf'))].sort()) { const net = r2(d - c); if (!net) continue; const a = acc.get(code);
      rows.push({ code, name: a?.name ?? code, kind: a?.kind, debit: Math.max(net, 0), credit: Math.max(-net, 0) }); dr = r2(dr + Math.max(net, 0)); cr = r2(cr + Math.max(-net, 0)); }
    return { asOf: q('asOf'), rows, totalDebit: dr, totalCredit: cr, balanced: dr === cr }; }
  if (r[1] === 'profit-and-loss') { const income = [], expenses = []; let ti = 0, te = 0;
    for (const [code, [d, c]] of [...totals(mill, q('from'), q('to'))].sort()) { const a = acc.get(code); if (!a || (a.kind !== 'INCOME' && a.kind !== 'EXPENSE')) continue;
      const v = natural(a.kind, d, c); if (!v) continue; (a.kind === 'INCOME' ? income : expenses).push({ code, name: a.name, group: a.group, amount: v }); if (a.kind === 'INCOME') ti = r2(ti + v); else te = r2(te + v); }
    const open = stockAt(mill, prev(q('from'))), close = stockAt(mill, q('to'));
    return { from: q('from'), to: q('to'), income, totalIncome: ti, expenses, totalExpenses: te, openingStock: open, closingStock: close, stockChange: r2(close - open),
      unpricedStock: bankStatement(mill, q('to')).unpriced, netProfit: r2(ti - te + close - open) }; }
  const side = { ASSET: [], LIABILITY: [], EQUITY: [] }; let pl = 0, ta = 0, tl = 0, tq = 0;
  for (const [code, [d, c]] of [...totals(mill, '2000-01-01', q('asOf'))].sort()) { const a = acc.get(code) ?? { code, name: code, kind: 'EXPENSE', group: 'Unclassified' }, v = natural(a.kind, d, c);
    if (a.kind === 'INCOME') { pl = r2(pl + v); continue; } if (a.kind === 'EXPENSE') { pl = r2(pl - v); continue; } if (!v) continue;
    side[a.kind].push({ code, name: a.name, group: a.group, amount: v }); if (a.kind === 'ASSET') ta = r2(ta + v); else if (a.kind === 'LIABILITY') tl = r2(tl + v); else tq = r2(tq + v); }
  const stock = stockAt(mill, q('asOf'));
  side.ASSET.push({ code: 'STOCK', name: 'Closing stock (valued as on the bank statement)', group: 'Current assets', amount: stock });
  side.EQUITY.push({ code: 'PL', name: 'Profit and loss to date', group: 'Reserves and surplus', amount: r2(pl + stock) });
  ta = r2(ta + stock); tq = r2(tq + pl + stock);
  return { asOf: q('asOf'), assets: side.ASSET, liabilities: side.LIABILITY, equity: side.EQUITY, totalAssets: ta, totalLiabilitiesAndEquity: r2(tl + tq), balanced: ta === r2(tl + tq) };
}
