import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { useAuth } from '../auth/auth';
import { Card, Skeleton, useToast } from '../components/ui';
import { useI18n } from '../i18n/i18n';
import type { MessageKey } from '../i18n/messages';
import { can } from '../lib/access';
import { PageHead, usePlant } from '../shell/Shell';

type Line = { code: string; name: string; group: string; amount: number };
interface PL { from: string; to: string; income: Line[]; totalIncome: number; expenses: Line[]; totalExpenses: number; openingStock: number; closingStock: number; stockChange: number; unpricedStock: string[]; netProfit: number }
interface BS { asOf: string; assets: Line[]; liabilities: Line[]; equity: Line[]; totalAssets: number; totalLiabilitiesAndEquity: number; balanced: boolean }
interface TB { asOf: string; rows: { code: string; name: string; kind: string; debit: number; credit: number }[]; totalDebit: number; totalCredit: number; balanced: boolean }
interface Acc { code: string; name: string; kind: string; group: string; standard: boolean }
interface Jv { id: string; entry_no: string; entry_date: string; narration: string; created_by: string; lines: string }
const rupees = (n: number) => (Number(n) < 0 ? '−' : '') + '₹' + Math.abs(Number(n)).toLocaleString('en-IN', { minimumFractionDigits: 2, maximumFractionDigits: 2 });
const istDay = (o = 0) => new Date(Date.now() + 5.5 * 3600e3 + o * 864e5).toISOString().slice(0, 10);
const fyStart = () => { const d = istDay(); const y = Number(d.slice(0, 4)) - (Number(d.slice(5, 7)) < 4 ? 1 : 0); return `${y}-04-01`; };
const TABS: [string, MessageKey][] = [['pl', 'Profit and loss'], ['bs', 'Balance sheet'], ['tb', 'Trial balance'], ['jv', 'Journal'], ['coa', 'Chart of accounts']];

function Rows({ rows, total, label }: { rows: Line[]; total: number; label: string }) {
  return <table className="tbl"><tbody>{rows.map((r) => <tr key={r.code}><td>{r.name}<div className="muted" style={{ fontSize: 11 }}>{r.group}</div></td><td className="num">{rupees(r.amount)}</td></tr>)}
    <tr><td><b>{label}</b></td><td className="num"><b>{rupees(total)}</b></td></tr></tbody></table>;
}

export function Ledger() {
  const { api } = useAuth();
  const { plantId, me } = usePlant();
  const { t, ts } = useI18n();
  const toast = useToast();
  const qc = useQueryClient();
  const poster = can(me.roles, 'ACCOUNTS', 'APPROVE');
  const [tab, setTab] = useState('pl');
  const [from, setFrom] = useState(fyStart());
  const [to, setTo] = useState(istDay());
  const base = `/api/v1/ledger/plants/${plantId}`;
  const pl = useQuery({ queryKey: ['pl', plantId, from, to], queryFn: () => api.get<PL>(`${base}/profit-and-loss?from=${from}&to=${to}`), enabled: tab === 'pl' });
  const bs = useQuery({ queryKey: ['bs', plantId, to], queryFn: () => api.get<BS>(`${base}/balance-sheet?asOf=${to}`), enabled: tab === 'bs' });
  const tb = useQuery({ queryKey: ['tb', plantId, to], queryFn: () => api.get<TB>(`${base}/trial-balance?asOf=${to}`), enabled: tab === 'tb' });
  const coa = useQuery({ queryKey: ['coa'], queryFn: () => api.get<Acc[]>('/api/v1/ledger/accounts') });
  const jvs = useQuery({ queryKey: ['jv', plantId], queryFn: () => api.get<Jv[]>(`${base}/journals`), enabled: tab === 'jv' });
  const [jv, setJv] = useState({ date: istDay(), narration: '', lines: [{ code: '', debit: '', credit: '' }, { code: '', debit: '', credit: '' }] });
  const [acc, setAcc] = useState({ code: '', name: '', kind: 'EXPENSE' });
  const dr = jv.lines.reduce((a, l) => a + (Number(l.debit) || 0), 0), cr = jv.lines.reduce((a, l) => a + (Number(l.credit) || 0), 0);
  const post = useMutation({
    mutationFn: () => api.post<{ entryNo: string }>('/api/v1/ledger/journals', { plantId, date: jv.date, narration: jv.narration,
      lines: jv.lines.filter((l) => l.code).map((l) => ({ accountCode: l.code, debit: l.debit ? Number(l.debit) : null, credit: l.credit ? Number(l.credit) : null })) }),
    onSuccess: (r) => { toast(t('Journal {no} posted', { no: r.entryNo })); setJv({ date: istDay(), narration: '', lines: [{ code: '', debit: '', credit: '' }, { code: '', debit: '', credit: '' }] }); qc.invalidateQueries(); },
    onError: (e: Error) => toast(ts(e.message), true),
  });
  const addAcc = useMutation({ mutationFn: () => api.post('/api/v1/ledger/accounts', acc), onSuccess: () => { toast(t('Account {code} added', { code: acc.code })); setAcc({ code: '', name: '', kind: 'EXPENSE' }); qc.invalidateQueries({ queryKey: ['coa'] }); },
    onError: (e: Error) => toast(ts(e.message), true) });
  const pdf = async (kind: 'pl' | 'bs') => {
    const { statementPdf, shareOrSave } = await import('../lib/pdf');
    const sec = (h: string, rows: Line[], total: number, label: string) => ({ heading: h, rows: rows.map((r) => [r.name, r.amount] as [string, number]), total: [label, total] as [string, number] });
    if (kind === 'pl' && pl.data) { const p = pl.data;
      await shareOrSave(statementPdf('Profit and loss', me.tenantName, `${p.from} to ${p.to}`, [sec('Income', p.income, p.totalIncome, 'Total income'), sec('Expenses', p.expenses, p.totalExpenses, 'Total expenses'),
        { heading: 'Stock', rows: [['Opening stock', p.openingStock], ['Closing stock', p.closingStock]], total: ['Change in stock', p.stockChange] }, { heading: 'Result', rows: [], total: ['Net profit', p.netProfit] }],
        ['Management accounts from MillOS records and journal entries; stock valued as on the bank statement (custody stock excluded).', p.unpricedStock.length ? `No rate for: ${p.unpricedStock.join(', ')}.` : '']), `PnL-${p.from}-to-${p.to}.pdf`, 'Profit and loss'); }
    if (kind === 'bs' && bs.data) { const b = bs.data;
      await shareOrSave(statementPdf('Balance sheet', me.tenantName, `As on ${b.asOf}`, [sec('Assets', b.assets, b.totalAssets, 'Total assets'), sec('Liabilities', b.liabilities, b.liabilities.reduce((a, r) => a + Number(r.amount), 0), 'Total liabilities'),
        sec('Capital and reserves', b.equity, b.equity.reduce((a, r) => a + Number(r.amount), 0), 'Total capital and reserves')], ['Management accounts from MillOS records and journal entries.']), `Balance-sheet-${b.asOf}.pdf`, 'Balance sheet'); }
  };
  const accounts = coa.data ?? [];
  return (
    <>
      <PageHead eyebrow={t('Commercial')} title={t('Final accounts')} sub={t('Profit and loss, balance sheet and trial balance from what MillOS records, with journal entries for the rest. Management accounts: statutory accounts remain your CA’s.')}
 />
      <div className="segctl" role="group" aria-label={t('Statement')} style={{ marginBottom: 16, flexWrap: 'wrap' }}>{TABS.map(([k, l]) => <button key={k} className={tab === k ? 'on' : ''} aria-pressed={tab === k} onClick={() => setTab(k)} style={{ whiteSpace: 'nowrap' }}>{t(l)}</button>)}</div>
      {(tab === 'pl' || tab === 'bs' || tab === 'tb') && <div className="actions" style={{ marginBottom: 12 }}>
        {tab === 'pl' && <input type="date" aria-label={t('From')} value={from} onChange={(e) => setFrom(e.target.value)} style={{ width: 'auto' }} />}
        <input type="date" aria-label={tab === 'pl' ? t('To') : t('As on')} value={to} onChange={(e) => setTo(e.target.value)} style={{ width: 'auto' }} />
        {tab !== 'tb' && <button className="btn" onClick={() => pdf(tab as 'pl' | 'bs')}>{t('PDF / Share')}</button>}</div>}
      {tab === 'pl' && (!pl.data ? <Skeleton /> : <div className="grid2">
        <Card title={t('Income')}><Rows rows={pl.data.income} total={pl.data.totalIncome} label={t('Total income')} /></Card>
        <Card title={t('Expenses')}><Rows rows={pl.data.expenses} total={pl.data.totalExpenses} label={t('Total expenses')} />
          <table className="tbl mt"><tbody><tr><td>{t('Opening stock')}</td><td className="num">{rupees(pl.data.openingStock)}</td></tr><tr><td>{t('Closing stock')}</td><td className="num">{rupees(pl.data.closingStock)}</td></tr>
            <tr><td><b>{t('Net profit')}</b></td><td className="num" data-testid="net-profit"><b>{rupees(pl.data.netProfit)}</b></td></tr></tbody></table>
          {pl.data.unpricedStock.length > 0 && <p className="muted" style={{ fontSize: 12 }}>{t('No rate for {items}; left out of the stock value.', { items: pl.data.unpricedStock.join(', ') })}</p>}</Card></div>)}
      {tab === 'bs' && (!bs.data ? <Skeleton /> : <>
        {bs.data.assets.filter((r) => Number(r.amount) < 0 && (r.code === '1210' || r.code === '1220')).map((r) => <div key={r.code} className="notice bad" data-testid={`advance-${r.code}`}>
          {t('{account} is below zero: advances adjusted on bills or wages, but the advances paid were not recorded in MillOS. Post them with a journal: debit {code} {account}, credit Cash or Bank.', { account: r.name, code: r.code })}</div>)}
        <div className={`notice ${bs.data.balanced ? '' : 'bad'}`} data-testid="bs-check">{bs.data.balanced ? t('Balanced: assets equal liabilities and capital.') : t('Not balanced: report this to the platform team.')}</div>
        <div className="grid2"><Card title={t('Assets')}><Rows rows={bs.data.assets} total={bs.data.totalAssets} label={t('Total assets')} /></Card>
          <Card title={t('Liabilities and capital')}><Rows rows={[...bs.data.liabilities, ...bs.data.equity]} total={bs.data.totalLiabilitiesAndEquity} label={t('Total')} /></Card></div></>)}
      {tab === 'tb' && (!tb.data ? <Skeleton /> : <Card>
        <div className={`notice ${tb.data.balanced ? '' : 'bad'}`} data-testid="tb-check">{tb.data.balanced ? t('Debits equal credits.') : t('Not balanced: report this to the platform team.')}</div>
        <div className="tblwrap"><table className="tbl"><thead><tr><th>{t('Account')}</th><th className="num">{t('Debit')}</th><th className="num">{t('Credit')}</th></tr></thead>
          <tbody>{tb.data.rows.map((r) => <tr key={r.code}><td>{r.code} · {r.name}</td><td className="num">{Number(r.debit) ? rupees(r.debit) : ''}</td><td className="num">{Number(r.credit) ? rupees(r.credit) : ''}</td></tr>)}
            <tr><td><b>{t('Total')}</b></td><td className="num"><b>{rupees(tb.data.totalDebit)}</b></td><td className="num"><b>{rupees(tb.data.totalCredit)}</b></td></tr></tbody></table></div></Card>)}
      {tab === 'jv' && <>
        {poster && <Card title={t('New journal entry')} sub={t('For what MillOS does not record: expenses, fixed assets, depreciation, loans, capital, opening balances. Entries cannot be changed; reverse with another entry.')}>
          <form onSubmit={(e) => { e.preventDefault(); post.mutate(); }}>
            <div className="formgrid"><label className="f">{t('Date')}<input type="date" value={jv.date} onChange={(e) => setJv({ ...jv, date: e.target.value })} /></label>
              <label className="f">{t('Narration')}<input value={jv.narration} onChange={(e) => setJv({ ...jv, narration: e.target.value })} placeholder={t('Rent for November')} /></label></div>
            {jv.lines.map((l, i) => <div key={i} className="formgrid">
              <label className="f">{t('Account')}<select aria-label={t('Account on line {n}', { n: String(i + 1) })} value={l.code} onChange={(e) => setJv({ ...jv, lines: jv.lines.map((x, k) => (k === i ? { ...x, code: e.target.value } : x)) })}>
                <option value="">—</option>{accounts.map((a) => <option key={a.code} value={a.code}>{a.code} · {a.name}</option>)}</select></label>
              <label className="f">{t('Debit')}<input type="number" min="0" step="0.01" aria-label={t('Debit on line {n}', { n: String(i + 1) })} value={l.debit} onChange={(e) => setJv({ ...jv, lines: jv.lines.map((x, k) => (k === i ? { ...x, debit: e.target.value, credit: '' } : x)) })} /></label>
              <label className="f">{t('Credit')}<input type="number" min="0" step="0.01" aria-label={t('Credit on line {n}', { n: String(i + 1) })} value={l.credit} onChange={(e) => setJv({ ...jv, lines: jv.lines.map((x, k) => (k === i ? { ...x, credit: e.target.value, debit: '' } : x)) })} /></label></div>)}
            <div className="actions"><button type="button" className="btn" onClick={() => setJv({ ...jv, lines: [...jv.lines, { code: '', debit: '', credit: '' }] })}>{t('Add line')}</button>
              <span className={dr === cr && dr > 0 ? 'muted' : 'bad'}>{t('Debits {dr} · credits {cr}', { dr: rupees(dr), cr: rupees(cr) })}</span>
              <button className="btn primary" disabled={post.isPending || dr !== cr || dr === 0}>{t('Post entry')}</button></div>
          </form></Card>}
        <Card className="mt" title={t('Journal entries')}>{!jvs.data ? <Skeleton /> : jvs.data.length === 0 ? <p className="muted">{t('No journal entries yet.')}</p> :
          <div className="tblwrap"><table className="tbl"><tbody>{jvs.data.map((j) => <tr key={j.id}><td>{j.entry_no}<div className="muted" style={{ fontSize: 12 }}>{j.entry_date}</div></td><td>{j.narration}
            <div className="muted" style={{ fontSize: 12 }}>{(JSON.parse(j.lines) as { account: string; debit: number; credit: number }[]).map((l) => `${l.account} ${Number(l.debit) ? 'Dr ' + rupees(l.debit) : 'Cr ' + rupees(l.credit)}`).join(' · ')}</div></td><td className="muted">{j.created_by}</td></tr>)}</tbody></table></div>}</Card></>}
      {tab === 'coa' && <>
        {poster && <Card title={t('Add an account')} sub={t('Your accounts use codes 6000 to 9999, for example 6100 Rent, 7100 Plant and machinery, 8100 Term loan.')}>
          <form className="formgrid" onSubmit={(e) => { e.preventDefault(); addAcc.mutate(); }}>
            <label className="f">{t('Code')}<input value={acc.code} onChange={(e) => setAcc({ ...acc, code: e.target.value })} placeholder="6100" /></label>
            <label className="f">{t('Name')}<input value={acc.name} onChange={(e) => setAcc({ ...acc, name: e.target.value })} /></label>
            <label className="f">{t('Kind')}<select value={acc.kind} onChange={(e) => setAcc({ ...acc, kind: e.target.value })}>{['ASSET', 'LIABILITY', 'EQUITY', 'INCOME', 'EXPENSE'].map((k) => <option key={k}>{k}</option>)}</select></label>
            <div className="actions" style={{ alignSelf: 'end' }}><button className="btn">{t('Add account')}</button></div></form></Card>}
        <Card className="mt"><div className="tblwrap"><table className="tbl"><tbody>{accounts.map((a) => <tr key={a.code}><td>{a.code}</td><td>{a.name}</td><td className="muted">{a.kind} · {a.group}</td></tr>)}</tbody></table></div></Card></>}
    </>
  );
}
