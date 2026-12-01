import { useMutation } from '@tanstack/react-query';
import { useState } from 'react';
import { useAuth } from '../auth/auth';
import { Card, Chip, useToast } from '../components/ui';
import { useI18n } from '../i18n/i18n';
import type { MessageKey } from '../i18n/messages';
import { canImport, IMPORTS } from '../lib/access';
import { num } from '../lib/format';
import { readSpreadsheet, type Sheet } from '../lib/sheet';
import { PageHead, usePlant } from '../shell/Shell';

type Kind = (typeof IMPORTS)[number]['kind'];
interface Result { kind: string; rows: number; imported: boolean; problems: { row: number; message: string }[] }

const LABEL: Record<Kind, MessageKey> = { parties: 'Parties', customers: 'Customers', workers: 'Workers', 'opening-stock': 'Opening stock' };
const TEMPLATE: Record<Kind, { columns: string[]; example: string[]; note: MessageKey }> = {
  parties: { columns: ['kind', 'name', 'mobile', 'pan', 'gstin', 'address'], example: ['FARMER', 'Ramaiah', '9848022338', '', '', 'Nalgonda'],
    note: 'Kind is FARMER, BROKER, TRADER, SUPPLIER, TRANSPORTER or AGENCY.' },
  customers: { columns: ['name', 'gstin', 'state_code', 'credit_limit', 'mobile', 'address'], example: ['Deccan Rice Company', '36AAECD4321K1Z9', '', '500000', '', 'Secunderabad'],
    note: 'State code is taken from the GSTIN when left empty; without a GSTIN give it (36 for Telangana).' },
  workers: { columns: ['code', 'name', 'kind', 'daily_rate', 'gang', 'leader', 'uan', 'esi_no', 'mobile'], example: ['W-101', 'Mallesh', 'HAMALI', '', 'Mallesh gang', 'yes', '', '', ''],
    note: 'Kind is PERMANENT, CASUAL or HAMALI. Hamali workers need a gang; new gangs are created. One leader per gang.' },
  'opening-stock': { columns: ['location', 'item', 'qty_mt', 'bags', 'rate_per_qtl'], example: ['Silo 1', 'PADDY-1121', '120.5', '2410', '2300'],
    note: 'Locations must already exist (Inventory). One opening balance per location and item.' },
};

export function Import() {
  const { api } = useAuth();
  const { plantId, me } = usePlant();
  const { t, ts } = useI18n();
  const toast = useToast();
  const kinds = IMPORTS.map((i) => i.kind).filter((k) => canImport(me.roles, k));
  const [kind, setKind] = useState<Kind>(kinds[0] ?? 'parties');
  const [file, setFile] = useState<{ name: string; sheet: Sheet } | null>(null);
  const [result, setResult] = useState<Result | null>(null);
  const send = useMutation({
    // The file is passed in, not read from state: a preview starts in the same moment the file is chosen.
    mutationFn: ({ commit, f }: { commit: boolean; f: { name: string; sheet: Sheet } }) =>
      api.post<Result>(`/api/v1/import/${kind}?commit=${commit}`, { plantId, fileName: f.name, rows: f.sheet.rows }),
    onSuccess: (r) => { setResult(r); if (r.imported) { toast(t('Imported {n} rows', { n: num(r.rows) })); setFile(null); } },
    onError: (e: Error) => toast(ts(e.message), true),
  });
  const template = () => {
    const tp = TEMPLATE[kind];
    const csv = [tp.columns, tp.example].map((r) => r.map((c) => (/[",]/.test(c) ? `"${c.replace(/"/g, '""')}"` : c)).join(',')).join('\r\n') + '\r\n';
    const a = document.createElement('a'); a.href = URL.createObjectURL(new Blob(['\uFEFF' + csv], { type: 'text/csv' })); a.download = `millos-${kind}-template.csv`;
    document.body.appendChild(a); a.click(); a.remove();
  };
  const choose = async (f: File | undefined) => {
    setResult(null); setFile(null);
    if (!f) return;
    try { const sheet = await readSpreadsheet(f); const picked = { name: f.name, sheet }; setFile(picked); send.mutate({ commit: false, f: picked }); }
    catch (e) { toast(ts((e as Error).message), true); }
  };
  const missing = file ? TEMPLATE[kind].columns.filter((c) => ['kind', 'name', 'code', 'location', 'item', 'qty_mt'].includes(c) && !file.sheet.headers.includes(c)) : [];
  if (!kinds.length) return <PageHead eyebrow={t('Settings')} title={t('Import from Excel')} sub={t('You cannot import any kind of record.')} />;
  return (
    <>
      <PageHead eyebrow={t('Settings')} title={t('Import from Excel')} sub={t('Set a mill up from a spreadsheet. Every row is checked first; nothing is written unless all rows are correct.')}
        actions={<div className="segctl" role="group" aria-label={t('What to import')}>{kinds.map((k) => <button key={k} className={kind === k ? 'on' : ''} aria-pressed={kind === k}
          style={{ whiteSpace: 'nowrap' }} onClick={() => { setKind(k); setFile(null); setResult(null); }}>{t(LABEL[k])}</button>)}</div>} />
      <Card title={t('1. Fill the template')} sub={t(TEMPLATE[kind].note)}>
        <p className="muted" style={{ fontSize: 13 }}>{t('Columns')}: <code>{TEMPLATE[kind].columns.join(', ')}</code></p>
        <button className="btn" onClick={template}>{t('Download template')}</button>
      </Card>
      <Card className="mt" title={t('2. Choose the file')} sub={t('An Excel workbook (.xlsx; the first sheet is read) or a CSV file. Row 1 is the header.')}>
        <label className="f">{t('Spreadsheet')}<input type="file" accept=".xlsx,.csv" onChange={(e) => choose(e.target.files?.[0])} /></label>
        {missing.length > 0 && <div className="notice bad">{t('Missing columns: {cols}', { cols: missing.join(', ') })}</div>}
      </Card>
      {file && result && (
        <Card className="mt" title={t('3. Check and import')} sub={t('{file}: {n} rows read', { file: file.name, n: num(file.sheet.rows.length) })}>
          {result.problems.length === 0
            ? <div className="notice">{t('All {n} rows are correct.', { n: num(result.rows) })}</div>
            : <>
              <div className="notice bad">{t('{n} rows need correcting in the file; nothing has been imported.', { n: num(result.problems.length) })}</div>
              <div className="tblwrap"><table className="tbl"><thead><tr><th className="num">{t('Row')}</th><th>{t('Problem')}</th></tr></thead>
                <tbody>{result.problems.map((p) => <tr key={p.row}><td className="num"><Chip tone="bad">{p.row}</Chip></td><td>{ts(p.message)}</td></tr>)}</tbody></table></div>
            </>}
          <div className="actions mt">
            <button className="btn primary" disabled={send.isPending || result.problems.length > 0} onClick={() => file && send.mutate({ commit: true, f: file })}>{t('Import {n} rows', { n: num(result.rows) })}</button>
          </div>
        </Card>)}
    </>
  );
}
