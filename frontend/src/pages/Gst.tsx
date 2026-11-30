import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import type { GstFiling, GstInvoiceRows, GstReport } from '../api/types';
import { useAuth } from '../auth/auth';
import { Card, Chip, Skeleton, useToast } from '../components/ui';
import { useI18n } from '../i18n/i18n';
import type { MessageKey } from '../i18n/messages';
import { can } from '../lib/access';
import { date, num, rupees } from '../lib/format';
import { PageHead, usePlant } from '../shell/Shell';

const month = (n = 0) => { const d = new Date(Date.now() + 5.5 * 3600e3); d.setUTCDate(1); d.setUTCMonth(d.getUTCMonth() + n); return d.toISOString().slice(0, 7); };
const SECTIONS: [string, MessageKey][] = [['b2b', 'B2B'], ['b2cl', 'B2C large'], ['b2cs', 'B2C others'], ['exempt', 'Exempt'], ['hsn', 'HSN summary'], ['docs', 'Documents']];

function download(name: string, text: string, type: string) {
  const a = document.createElement('a');
  a.href = URL.createObjectURL(new Blob([text], { type }));
  a.download = name; document.body.appendChild(a); a.click(); a.remove();
}
const csv = (rows: (string | number)[][]) => rows.map((r) => r.map((v) => (/[",\n]/.test(String(v)) ? `"${String(v).replace(/"/g, '""')}"` : String(v))).join(',')).join('\n');

export function Gst() {
  const { api } = useAuth();
  const { me } = usePlant();
  const { t, ts } = useI18n();
  const toast = useToast();
  const qc = useQueryClient();
  const [period, setPeriod] = useState(month(-1));
  const [section, setSection] = useState('b2b');
  const q = useQuery({ queryKey: ['gst', period], queryFn: () => api.get<{ report: GstReport; filings: GstFiling[] }>(`/api/v1/gst/returns?period=${period}`) });
  const file = useMutation({ mutationFn: (body: unknown) => api.post<Record<string, unknown>>('/api/v1/gst/filings', body),
    onSuccess: () => { qc.invalidateQueries({ queryKey: ['gst'] }); toast(t('Filing recorded')); setF({ ...f, arn: '' }); }, onError: (e: Error) => toast(ts(e.message), true) });
  const [f, setF] = useState({ returnType: 'GSTR1', arn: '', filedOn: '' });
  const r = q.data?.report;
  const errors = (r?.checks ?? []).filter((c) => c.level === 'ERROR');
  const invRows = (list: GstInvoiceRows[]) => list.flatMap((i) => i.rows.map((x) => ({ ...i, ...x })));
  const exportCsv = () => {
    if (!r) return;
    download(`GSTR1-B2B-${period}.csv`, csv([['GSTIN of recipient', 'Receiver name', 'Invoice number', 'Invoice date', 'Invoice value', 'Place of supply', 'Rate', 'Taxable value', 'IGST', 'CGST', 'SGST'],
      ...invRows(r.b2b).map((x) => [x.customerGstin ?? '', x.customerName, x.invoiceNo, x.date, x.value, x.placeOfSupply, x.rate, x.taxable, x.igst, x.cgst, x.sgst])]), 'text/csv');
    download(`GSTR1-HSN-${period}.csv`, csv([['Section', 'HSN', 'Description', 'UQC', 'Quantity', 'Rate', 'Total value', 'Taxable value', 'IGST', 'CGST', 'SGST'],
      ...r.hsn.map((h) => [h.b2b ? 'B2B' : 'B2C', h.hsn, h.description, 'MTS', h.qtyMt, h.rate, h.value, h.taxable, h.igst, h.cgst, h.sgst])]), 'text/csv');
  };
  const exportJson = async () => {
    try { const j = await api.get<unknown>(`/api/v1/gst/returns/portal-json?period=${period}`); download(`GSTR1-${period}.json`, JSON.stringify(j, null, 2), 'application/json'); toast(t('JSON downloaded: import it into the GST offline tool and check before uploading')); }
    catch (e) { toast(ts((e as Error).message), true); }
  };
  return (
    <>
      <PageHead eyebrow={t('Accounts')} title={t('GST returns')} sub={t('GSTR-1 and GSTR-3B outward supplies from your tax invoices. Check, file on the GST portal, then record the ARN here.')}
        actions={<input type="month" aria-label={t('Month')} value={period} max={month(0)} onChange={(e) => setPeriod(e.target.value)} style={{ width: 'auto' }} />} />
      {q.isError ? <div className="notice bad">{ts((q.error as Error).message)}</div> : !r ? <Skeleton /> : (<>
        {r.checks.length > 0 && (
          <Card title={t('Check before filing')} sub={errors.length ? t('Errors must be corrected before GSTR-1 is recorded as filed') : t('Warnings to look at; they do not stop filing')}>
            <div className="tblwrap"><table className="tbl"><tbody>{[...r.checks].sort((a, b) => a.level.localeCompare(b.level)).map((c, i) => (
              <tr key={i}><td style={{ width: 1 }}><Chip tone={c.level === 'ERROR' ? 'bad' : 'warn'}>{t(c.level === 'ERROR' ? 'Error' : 'Warning')}</Chip></td><td><b>{c.invoiceNo}</b></td><td>{ts(c.message)}</td></tr>))}</tbody></table></div>
          </Card>)}
        <div className="grid g2 mt">
          <Card title={t('GSTR-3B: outward supplies')} sub={t('Input tax credit is not recorded in MillOS; your accountant adds table 4')}>
            <div className="kv">
              <div><small>{t('Taxable value')}</small>{rupees(r.gstr3b.taxable)}</div><div><small>IGST</small>{rupees(r.gstr3b.igst)}</div>
              <div><small>CGST</small>{rupees(r.gstr3b.cgst)}</div><div><small>SGST</small>{rupees(r.gstr3b.sgst)}</div>
              <div><small>{t('Exempt supplies')}</small>{rupees(r.gstr3b.exempt)}</div><div><small>{t('Invoices')}</small>{num(r.invoices)}</div>
            </div>
            {Object.keys(r.gstr3b.interStateUnregisteredByState).length > 0 && <p className="muted" style={{ fontSize: 12 }}>{t('Table 3.2, to unregistered buyers in other states: {list}', {
              list: Object.entries(r.gstr3b.interStateUnregisteredByState).map(([s, v]) => `${s}: ${rupees(v[0])} (IGST ${rupees(v[1])})`).join('; ') })}</p>}
          </Card>
          <Card title={t('Download')} sub={t('GSTIN {gstin}', { gstin: r.gstin })}>
            <div className="actions"><button className="btn primary" onClick={exportJson}>{t('GSTR-1 JSON (offline tool)')}</button><button className="btn" onClick={exportCsv}>{t('CSV for your accountant')}</button></div>
            <p className="muted" style={{ fontSize: 12 }}>{t('MillOS does not file with the portal. Import the JSON into the GST offline tool, compare with these figures, and upload from there.')}</p>
          </Card>
        </div>
        <Card className="mt" title={t('GSTR-1')} right={<div className="segctl" role="group" aria-label={t('Section')}>{SECTIONS.map(([k, l]) => <button key={k} className={section === k ? 'on' : ''} aria-pressed={section === k} onClick={() => setSection(k)}>{t(l)}</button>)}</div>}>
          <div className="tblwrap"><table className="tbl">
            {(section === 'b2b' || section === 'b2cl') && <>
              <thead><tr><th>{t('Invoice')}</th><th>{t('Buyer')}</th><th>{t('Place of supply')}</th><th className="num">{t('Rate')}</th><th className="num">{t('Taxable value')}</th><th className="num">{t('Tax')}</th></tr></thead>
              <tbody>{invRows(section === 'b2b' ? r.b2b : r.b2cl).map((x, i) => (
                <tr key={i}><td><b>{x.invoiceNo}</b><div className="muted" style={{ fontSize: 12 }}>{date(x.date)} · {rupees(x.value)}</div></td><td>{x.customerName}<div className="muted" style={{ fontSize: 12 }}>{x.customerGstin ?? ''}</div></td>
                  <td>{x.placeOfSupply}</td><td className="num">{x.rate}%</td><td className="num">{rupees(x.taxable)}</td><td className="num">{rupees(x.igst + x.cgst + x.sgst)}</td></tr>))}</tbody></>}
            {section === 'b2cs' && <>
              <thead><tr><th>{t('Supply')}</th><th>{t('Place of supply')}</th><th className="num">{t('Rate')}</th><th className="num">{t('Taxable value')}</th><th className="num">{t('Tax')}</th></tr></thead>
              <tbody>{r.b2cs.map((c, i) => <tr key={i}><td>{t(c.supplyType === 'INTER' ? 'Other state' : 'Within the state')}</td><td>{c.placeOfSupply}</td><td className="num">{c.rate}%</td><td className="num">{rupees(c.taxable)}</td><td className="num">{rupees(c.igst + c.cgst + c.sgst)}</td></tr>)}</tbody></>}
            {section === 'exempt' && <>
              <thead><tr><th>{t('Supply')}</th><th className="num">{t('Exempt value')}</th></tr></thead>
              <tbody>{r.exempt.map((e) => <tr key={e.supplyType}><td>{e.supplyType}</td><td className="num">{rupees(e.value)}</td></tr>)}</tbody></>}
            {section === 'hsn' && <>
              <thead><tr><th>{t('Section')}</th><th>HSN</th><th className="num">{t('Quantity (MT)')}</th><th className="num">{t('Rate')}</th><th className="num">{t('Taxable value')}</th><th className="num">{t('Tax')}</th></tr></thead>
              <tbody>{r.hsn.map((h, i) => <tr key={i}><td>{h.b2b ? 'B2B' : 'B2C'}</td><td><b>{h.hsn}</b> <span className="muted">{h.description}</span></td><td className="num">{num(h.qtyMt, 3)}</td><td className="num">{h.rate}%</td>
                <td className="num">{rupees(h.taxable)}</td><td className="num">{rupees(h.igst + h.cgst + h.sgst)}</td></tr>)}</tbody></>}
            {section === 'docs' && <>
              <thead><tr><th>{t('Series')}</th><th>{t('From')}</th><th>{t('To')}</th><th className="num">{t('Issued')}</th><th className="num">{t('Missing numbers')}</th></tr></thead>
              <tbody>{r.documents.map((d) => <tr key={d.prefix}><td>{d.prefix}</td><td>{d.from}</td><td>{d.to}</td><td className="num">{d.issued}</td><td className="num">{d.missingNumbers}</td></tr>)}</tbody></>}
          </table></div>
        </Card>
        <Card className="mt" title={t('Filed returns')}>
          {(q.data?.filings ?? []).length === 0 ? <p className="muted">{t('Nothing recorded as filed for this month.')}</p> : (
            <div className="tblwrap"><table className="tbl"><tbody>{q.data!.filings.map((x) => (
              <tr key={x.returnType}><td><b>{x.returnType === 'GSTR1' ? 'GSTR-1' : 'GSTR-3B'}</b></td><td>ARN {x.arn}</td><td>{date(x.filedOn)} · {x.filedBy}</td><td className="num">{rupees(Number(x.taxable))} · {t('tax')} {rupees(Number(x.tax))}</td></tr>))}</tbody></table></div>)}
          {can(me.roles, 'ACCOUNTS', 'CREATE') && (
            <form className="formgrid mt" onSubmit={(e) => { e.preventDefault(); file.mutate({ period, returnType: f.returnType, arn: f.arn, filedOn: f.filedOn || null }); }}>
              <label className="f">{t('Return')}<select value={f.returnType} onChange={(e) => setF({ ...f, returnType: e.target.value })}><option value="GSTR1">GSTR-1</option><option value="GSTR3B">GSTR-3B</option></select></label>
              <label className="f">ARN<input required pattern="[A-Za-z0-9]{15}" value={f.arn} onChange={(e) => setF({ ...f, arn: e.target.value })} /></label>
              <label className="f">{t('Filed on')}<input type="date" value={f.filedOn} onChange={(e) => setF({ ...f, filedOn: e.target.value })} /></label>
              <div className="actions" style={{ alignSelf: 'end' }}><button className="btn primary" disabled={file.isPending}>{t('Record as filed')}</button></div>
            </form>)}
          <p className="muted" style={{ fontSize: 12 }}>{t('Once GSTR-1 for a month is recorded as filed, no invoice can be dated in that month.')}</p>
        </Card>
      </>)}
    </>
  );
}
