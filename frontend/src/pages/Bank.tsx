import { useQuery } from '@tanstack/react-query';
import { useState } from 'react';
import { useAuth } from '../auth/auth';
import { Card, Chip, Skeleton } from '../components/ui';
import { useI18n } from '../i18n/i18n';
import { num } from '../lib/format';

/** Exact rupees and paise: a statement filed with the bank is not rounded to lakhs or crores. */
const inr = (n: number) => '₹' + Number(n).toLocaleString('en-IN', { minimumFractionDigits: 2, maximumFractionDigits: 2 });
import { PageHead, usePlant } from '../shell/Shell';

interface Line { item: string; qty_mt: number; bags: number; rate_per_qtl: number | null; basis: string | null; value: number | null }
interface Statement { asOf: string; stock: Line[]; custody: Line[]; unpriced: string[]; stockValue: number; receivablesEligible: number; receivablesOlder: number;
  receivableMaxAgeDays: number; creditors: number; stockMarginPct: number; receivablesMarginPct: number; stockAfterMargin: number; receivablesAfterMargin: number;
  computed: number; sanctionedLimit: number | null; drawingPower: number }
const istDay = () => new Date(Date.now() + 5.5 * 3600e3).toISOString().slice(0, 10);
const csvCell = (v: unknown) => { const s = v == null ? '' : String(v); return /[",\n]/.test(s) ? `"${s.replace(/"/g, '""')}"` : s; };

export function Bank() {
  const { api } = useAuth();
  const { plantId, me } = usePlant();
  const { t } = useI18n();
  const [asOf, setAsOf] = useState(istDay());
  const q = useQuery({ queryKey: ['bank-statement', plantId, asOf], queryFn: () => api.get<Statement>(`/api/v1/accounts/plants/${plantId}/bank-statement?asOf=${asOf}`) });
  const s = q.data;
  const csv = () => {
    if (!s) return;
    const rows = [['Stock statement', me.tenantName, 'as of', s.asOf], [], ['Item', 'Quantity (MT)', 'Bags', 'Rate (per quintal)', 'Basis', 'Value'],
      ...s.stock.map((l) => [l.item, l.qty_mt, l.bags, l.rate_per_qtl ?? '', l.basis ?? 'no rate', l.value ?? '']), [], ['Stock value', s.stockValue],
      [`Less stock margin ${s.stockMarginPct}%`, s.stockAfterMargin], [`Receivables up to ${s.receivableMaxAgeDays} days`, s.receivablesEligible],
      [`Less margin ${s.receivablesMarginPct}%`, s.receivablesAfterMargin], ['Less sundry creditors', s.creditors], ['Drawing power', s.drawingPower]];
    const a = document.createElement('a'); a.href = URL.createObjectURL(new Blob(['\uFEFF' + rows.map((r) => r.map(csvCell).join(',')).join('\r\n')], { type: 'text/csv' }));
    a.download = `stock-statement-${s.asOf}.csv`; document.body.appendChild(a); a.click(); a.remove();
  };
  return (
    <>
      <PageHead eyebrow={t('Commercial')} title={t('Bank stock statement')} sub={t('Stock, receivables and creditors on a date, with the drawing power on your cash-credit limit. Margins and the limit are mill settings from your sanction letter.')}
        actions={<div className="actions"><input type="date" aria-label={t('Statement date')} value={asOf} max={istDay()} onChange={(e) => setAsOf(e.target.value)} style={{ width: 'auto' }} />
          <button className="btn" disabled={!s} onClick={csv}>{t('Download CSV')}</button><button className="btn" disabled={!s} onClick={async () => { if (!s) return; const { bankStatementPdf, shareOrSave } = await import('../lib/pdf');
            await shareOrSave(bankStatementPdf(s, me.tenantName), `Stock-statement-${s.asOf}.pdf`, `${me.tenantName}: stock statement as on ${s.asOf}`); }}>{t('PDF / Share')}</button>
          <button className="btn" disabled={!s} onClick={() => window.print()}>{t('Print')}</button></div>} />
      {!s ? <Skeleton /> : <>
        {s.unpriced.length > 0 && <div className="notice bad">{t('No rate for {items}: not sold or bought in the last 90 days and no opening rate. They are left out of the value; record an opening rate or a sale.', { items: s.unpriced.join(', ') })}</div>}
        <div className="grid2">
          <Card title={t('Drawing power')} sub={t('As of {date}', { date: s.asOf })}>
            <table className="tbl"><tbody>
              <tr><td>{t('Stock value')}</td><td className="num">{inr(s.stockValue)}</td></tr>
              <tr><td>{t('Less stock margin {pct}%', { pct: String(Number(s.stockMarginPct)) })}</td><td className="num">{inr(s.stockAfterMargin)}</td></tr>
              <tr><td>{t('Receivables up to {days} days old', { days: String(s.receivableMaxAgeDays) })}</td><td className="num">{inr(s.receivablesEligible)}</td></tr>
              <tr><td>{t('After margin {pct}%', { pct: String(Number(s.receivablesMarginPct)) })}</td><td className="num">{inr(s.receivablesAfterMargin)}</td></tr>
              <tr><td>{t('Less sundry creditors')}</td><td className="num">− {inr(s.creditors)}</td></tr>
              {s.sanctionedLimit != null && <tr><td>{t('Sanctioned limit')}</td><td className="num">{inr(s.sanctionedLimit)}</td></tr>}
              <tr><td><b>{t('Drawing power')}</b></td><td className="num" data-testid="drawing-power"><b>{inr(s.drawingPower)}</b></td></tr>
            </tbody></table>
            {s.receivablesOlder > 0 && <p className="muted" style={{ fontSize: 12 }}>{t('{amount} of receivables is older and not counted.', { amount: inr(s.receivablesOlder) })}</p>}
          </Card>
          <Card title={t('Custody stock (not the mill’s)')} sub={t('Government paddy and rice under CMR; banks do not lend on it.')}>
            {s.custody.length === 0 ? <p className="muted">{t('None.')}</p> : <table className="tbl"><tbody>{s.custody.map((c) => <tr key={c.item}><td>{c.item}</td><td className="num">{num(Number(c.qty_mt))} MT</td></tr>)}</tbody></table>}
          </Card>
        </div>
        <Card className="mt" title={t('Stock')}>
          <div className="tblwrap"><table className="tbl">
            <thead><tr><th>{t('Item')}</th><th className="num">MT</th><th className="num">{t('Bags')}</th><th className="num">{t('Rate (₹ per quintal)')}</th><th>{t('Basis')}</th><th className="num">{t('Value')}</th></tr></thead>
            <tbody>{s.stock.map((l) => <tr key={l.item}><td>{l.item}</td><td className="num">{num(Number(l.qty_mt))}</td><td className="num">{num(Number(l.bags))}</td>
              <td className="num">{l.rate_per_qtl != null ? num(Number(l.rate_per_qtl)) : <Chip tone="bad">{t('no rate')}</Chip>}</td><td className="muted">{l.basis ?? ''}</td>
              <td className="num">{l.value != null ? inr(l.value) : '—'}</td></tr>)}</tbody>
          </table></div>
        </Card>
      </>}
    </>
  );
}
