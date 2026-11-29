import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import type { AgeingRow, CountResult, CountRow, MinimumRow, MovementRow, StockLocation, StockRow } from '../api/types';
import { useAuth } from '../auth/auth';
import { Card, Chip, Kpi, SegBar, Skeleton, StatBars, useToast } from '../components/ui';
import { useI18n } from '../i18n/i18n';
import type { MessageKey } from '../i18n/messages';
import { can } from '../lib/access';
import { dateTime, inr, num } from '../lib/format';
import { PageHead, usePlant } from '../shell/Shell';

const KIND_LABEL: Record<string, MessageKey> = { SILO: 'Silo', GODOWN: 'Godown', YARD: 'Yard', BIN: 'Bin', OTHER: 'Other' };
const MOVE_LABEL: Record<string, MessageKey> = {
  OPENING: 'Opening', RECEIPT: 'Receipt', ISSUE: 'Issue', CONSUMPTION: 'Consumption', OUTPUT: 'Output', DISPATCH: 'Dispatch',
  TRANSFER_IN: 'Transfer in', TRANSFER_OUT: 'Transfer out', ADJUSTMENT: 'Adjustment',
};
const COUNT_TONE = { POSTED: 'ok', PENDING: 'warn', REJECTED: 'mute' } as const;
const COUNT_LABEL: Record<string, MessageKey> = { POSTED: 'Posted', PENDING: 'Waiting for approval', REJECTED: 'Rejected' };

export function Stock() {
  const { api } = useAuth();
  const { plantId, me } = usePlant();
  const { t, ts } = useI18n();
  const toast = useToast();
  const qc = useQueryClient();
  const q = useQuery({ queryKey: ['stock', plantId], queryFn: () => api.get<StockRow[]>(`/api/v1/stock/plants/${plantId}/balance`), enabled: !!plantId });
  const locs = useQuery({ queryKey: ['stock-locations', plantId], queryFn: () => api.get<StockLocation[]>(`/api/v1/stock/plants/${plantId}/locations`), enabled: !!plantId });
  const counts = useQuery({ queryKey: ['stock-counts', plantId], queryFn: () => api.get<CountRow[]>(`/api/v1/stock/plants/${plantId}/counts`), enabled: !!plantId });
  const ageing = useQuery({ queryKey: ['stock-ageing', plantId], queryFn: () => api.get<AgeingRow[]>(`/api/v1/stock/plants/${plantId}/ageing`), enabled: !!plantId });
  const mins = useQuery({ queryKey: ['stock-minimums', plantId], queryFn: () => api.get<MinimumRow[]>(`/api/v1/stock/plants/${plantId}/minimums`), enabled: !!plantId });
  const [moveLoc, setMoveLoc] = useState('');
  const moves = useQuery({ queryKey: ['stock-moves', plantId, moveLoc], queryFn: () => api.get<MovementRow[]>(`/api/v1/stock/plants/${plantId}/movements${moveLoc ? `?location=${encodeURIComponent(moveLoc)}` : ''}`), enabled: !!plantId });
  const refresh = () => ['stock', 'stock-locations', 'stock-counts', 'stock-ageing', 'stock-minimums', 'stock-moves'].forEach((k) => qc.invalidateQueries({ queryKey: [k] }));
  const post = useMutation({
    mutationFn: ({ path, body }: { path: string; body: unknown }) => api.post<unknown>(path, body),
    onSuccess: () => refresh(), onError: (e: Error) => toast(ts(e.message), true),
  });

  const rows = q.data ?? [];
  const locations = locs.data ?? [];
  const work = can(me.roles, 'INVENTORY', 'CREATE');
  const manage = can(me.roles, 'INVENTORY', 'APPROVE');
  const approver = me.roles.some((r) => r === 'OWNER' || r === 'MILL_MANAGER');
  const pending = (counts.data ?? []).filter((c) => c.status === 'PENDING');
  const below = (mins.data ?? []).filter((m) => m.below);
  const byItem = Object.entries(rows.reduce<Record<string, number>>((a, r) => ({ ...a, [r.item]: (a[r.item] ?? 0) + Number(r.qty_mt) }), {}));

  const [move, setMove] = useState<{ from: string; item: string; to: string; qtyMt: string } | null>(null);
  const [count, setCount] = useState({ key: '', physicalMt: '', ratePerQuintal: '2300' });
  const [result, setResult] = useState<CountResult | null>(null);
  const [loc, setLoc] = useState({ code: '', kind: 'GODOWN', capacityMt: '' });
  const [min, setMin] = useState({ item: '', minMt: '' });
  const [reject, setReject] = useState<{ id: string; reason: string } | null>(null);

  return (
    <>
      <PageHead eyebrow={t('Stock control')} title={t('Inventory')} sub={t('Book stock is the sum of an append-only ledger; physical counts are reconciled and valued')} />
      {q.isError && <div className="notice bad">{ts((q.error as Error).message)}</div>}
      <div className="grid g4">
        <Kpi icon="stock" label={t('Stock on hand')} value={num(rows.reduce((a, r) => a + Number(r.qty_mt), 0), 1)} unit="MT" />
        <Kpi icon="grid" label={t('Locations')} value={num(locations.filter((l) => l.active).length)} />
        <Kpi icon="warn" label={t('Counts waiting for approval')} value={num(pending.length)} />
        <Kpi icon="alert" label={t('Items below minimum')} value={num(below.length)} />
      </div>

      <div className="grid g21 mt">
        <Card title={t('Stock by location and item')} sub={t('MT, from the ledger')}>
          {q.isLoading ? <Skeleton /> : rows.length === 0 ? <p className="muted">{t('No stock yet.')}</p> : (
            <div className="tblwrap"><table className="tbl"><thead><tr><th>{t('Location')}</th><th>{t('Item')}</th><th className="num">{t('Qty MT')}</th><th className="num">{t('Bags')}</th><th>{t('Last movement')}</th><th /></tr></thead>
              <tbody>{rows.map((r) => <tr key={r.location + '|' + r.item}><td><b>{r.location}</b></td><td>{r.item}</td><td className="num">{num(Number(r.qty_mt), 3)}</td><td className="num">{num(Number(r.bags))}</td>
                <td className="muted">{dateTime(r.last_movement_at)}</td>
                <td>{work && Number(r.qty_mt) > 0 && <button className="btn sm" onClick={() => setMove({ from: r.location, item: r.item, to: '', qtyMt: '' })}>{t('Move')}</button>}</td></tr>)}</tbody></table></div>)}
          {move && (
            <form className="formgrid mt" onSubmit={(e) => { e.preventDefault(); post.mutate({ path: '/api/v1/stock/transfers', body: { plantId, from: move.from, to: move.to, item: move.item, qtyMt: Number(move.qtyMt) } },
              { onSuccess: (r) => { toast(t('Moved: {ref}', { ref: String((r as { transferRef: string }).transferRef) })); setMove(null); } }); }}>
              <div className="eyebrow" style={{ gridColumn: '1 / -1' }}>{t('Move {item} from {from}', { item: move.item, from: move.from })}</div>
              <label className="f">{t('To')}<select required value={move.to} onChange={(e) => setMove({ ...move, to: e.target.value })}><option value="">{t('Choose…')}</option>
                {locations.filter((l) => l.active && l.code !== move.from).map((l) => <option key={l.id} value={l.code}>{l.code}</option>)}</select></label>
              <label className="f">{t('Quantity (MT)')}<input required type="number" min="0.001" step="0.001" value={move.qtyMt} onChange={(e) => setMove({ ...move, qtyMt: e.target.value })} /></label>
              <div className="actions" style={{ alignSelf: 'end' }}><button className="btn primary" disabled={post.isPending}>{t('Move stock')}</button><button type="button" className="btn" onClick={() => setMove(null)}>{t('Cancel')}</button></div>
            </form>)}
        </Card>
        <Card title={t('By item')} sub="MT">
          <StatBars format={(v) => `${num(v, 1)} MT`} items={byItem.map(([label, value], i) => ({ label, value, colour: `var(--c${(i % 6) + 1})` }))} />
        </Card>
      </div>

      <Card className="mt" title={t('Locations')} sub={t('Capacity is enforced: a location is never filled beyond it')}>
        {locs.isLoading ? <Skeleton /> : (
          <div className="tblwrap"><table className="tbl"><thead><tr><th>{t('Location')}</th><th>{t('Type')}</th><th className="num">{t('Holds MT')}</th><th className="num">{t('Capacity MT')}</th><th style={{ width: '30%' }}>{t('How full')}</th></tr></thead>
            <tbody>{locations.map((l) => (
              <tr key={l.id}><td><b>{l.code}</b>{!l.active && <> <Chip tone="mute">{t('Closed')}</Chip></>}</td><td>{KIND_LABEL[l.kind] ? t(KIND_LABEL[l.kind]) : l.kind}</td>
                <td className="num">{num(Number(l.qtyMt), 3)}</td><td className="num">{l.capacityMt == null ? '–' : num(Number(l.capacityMt), 0)}</td>
                <td>{l.capacityMt != null && <SegBar value={Number(l.qtyMt)} max={Number(l.capacityMt)} target={null} n={10} label={`${l.code} ${num(Number(l.qtyMt) / Number(l.capacityMt) * 100, 0)}%`}
                  colour={Number(l.qtyMt) / Number(l.capacityMt) > 0.9 ? 'var(--bad)' : undefined} />}</td></tr>))}</tbody></table></div>)}
        {manage && (
          <form className="formgrid mt" onSubmit={(e) => { e.preventDefault(); post.mutate({ path: '/api/v1/stock/locations', body: { plantId, code: loc.code.trim(), kind: loc.kind, capacityMt: loc.capacityMt ? Number(loc.capacityMt) : null, active: true } },
            { onSuccess: () => { toast(t('Location saved')); setLoc({ code: '', kind: 'GODOWN', capacityMt: '' }); } }); }}>
            <label className="f">{t('Location')}<input required value={loc.code} onChange={(e) => setLoc({ ...loc, code: e.target.value })} placeholder="Godown C" /></label>
            <label className="f">{t('Type')}<select value={loc.kind} onChange={(e) => setLoc({ ...loc, kind: e.target.value })}>{Object.entries(KIND_LABEL).map(([k, v]) => <option key={k} value={k}>{t(v)}</option>)}</select></label>
            <label className="f">{t('Capacity MT')}<input type="number" min="0.001" step="0.001" value={loc.capacityMt} onChange={(e) => setLoc({ ...loc, capacityMt: e.target.value })} /></label>
            <div style={{ alignSelf: 'end' }}><button className="btn primary" disabled={post.isPending}>{t('Save location')}</button></div>
          </form>)}
      </Card>

      <Card className="mt" title={t('Physical count')} sub={t('Within tolerance the book is corrected at once; beyond it the owner or mill manager decides')}>
        {work && (
          <form className="formgrid" onSubmit={(e) => { e.preventDefault(); setResult(null); const sep = count.key.indexOf('|');
            post.mutate({ path: '/api/v1/stock/counts', body: { plantId, location: count.key.slice(0, sep), item: count.key.slice(sep + 1), physicalMt: Number(count.physicalMt), ratePerQuintal: Number(count.ratePerQuintal) } },
              { onSuccess: (r) => setResult(r as CountResult) }); }}>
            <label className="f">{t('Location and item')}<select required value={count.key} onChange={(e) => setCount({ ...count, key: e.target.value })}><option value="">{t('Choose…')}</option>{rows.map((r) => <option key={r.location + '|' + r.item} value={`${r.location}|${r.item}`}>{r.location} · {r.item}</option>)}</select></label>
            <label className="f">{t('Physical quantity (MT)')}<input required type="number" step="0.001" min="0" value={count.physicalMt} onChange={(e) => setCount({ ...count, physicalMt: e.target.value })} /></label>
            <label className="f">{t('Value rate (₹ per quintal)')}<input required type="number" min="0" step="0.01" value={count.ratePerQuintal} onChange={(e) => setCount({ ...count, ratePerQuintal: e.target.value })} /></label>
            <div style={{ alignSelf: 'end' }}><button className="btn primary" disabled={post.isPending}>{t('Reconcile')}</button></div>
          </form>)}
        {result && (
          <div className={`notice mt ${result.needsOwnerApproval ? 'bad' : ''}`}>
            {t('Book {book} MT · physical {physical} MT · variance', { book: num(Number(result.bookMt), 3), physical: num(Number(result.physicalMt), 3) })}{' '}
            <b>{num(Number(result.varianceMt), 3)} MT ({num(Number(result.variancePct), 2)}%)</b> {t('worth')} <b>{inr(Number(result.varianceValue))}</b>{' '}
            <Chip tone={COUNT_TONE[result.status]}>{t(COUNT_LABEL[result.status])}</Chip>
          </div>)}
        {(counts.data ?? []).length > 0 && (
          <div className="tblwrap mt"><table className="tbl"><thead><tr><th>{t('Location and item')}</th><th className="num">{t('Book MT')}</th><th className="num">{t('Counted MT')}</th><th className="num">{t('Variance')}</th><th>{t('Status')}</th><th>{t('Counted')}</th><th /></tr></thead>
            <tbody>{(counts.data ?? []).slice(0, 30).map((c) => (
              <tr key={c.id}><td><b>{c.location}</b> · {c.item}</td><td className="num">{num(Number(c.bookMt), 3)}</td><td className="num">{num(Number(c.physicalMt), 3)}</td>
                <td className="num">{num(Number(c.varianceMt), 3)} ({num(Number(c.variancePct), 2)}%)<div className="muted" style={{ fontSize: 12 }}>{inr(Number(c.varianceValue))}</div></td>
                <td><Chip tone={COUNT_TONE[c.status]}>{t(COUNT_LABEL[c.status])}</Chip>{c.decisionReason && <div className="muted" style={{ fontSize: 12 }}>{c.decisionReason}</div>}</td>
                <td className="muted">{c.countedBy}<div style={{ fontSize: 12 }}>{dateTime(c.countedAt)}</div></td>
                <td style={{ whiteSpace: 'nowrap' }}>{approver && c.status === 'PENDING' && <>
                  <button className="btn sm primary" disabled={post.isPending} onClick={() => post.mutate({ path: `/api/v1/stock/counts/${c.id}/decision`, body: { approve: true } }, { onSuccess: () => toast(t('Count approved; book corrected')) })}>{t('Approve')}</button>{' '}
                  <button className="btn sm" onClick={() => setReject({ id: c.id, reason: '' })}>{t('Reject')}</button></>}</td></tr>))}</tbody></table></div>)}
        {reject && (
          <div className="formgrid mt">
            <label className="f" style={{ gridColumn: '1 / -1' }}>{t('Reason for rejecting (the stock will be counted again)')}<input autoFocus value={reject.reason} onChange={(e) => setReject({ ...reject, reason: e.target.value })} /></label>
            <div className="actions"><button className="btn danger" disabled={post.isPending || !reject.reason.trim()} onClick={() => post.mutate({ path: `/api/v1/stock/counts/${reject.id}/decision`, body: { approve: false, reason: reject.reason.trim() } }, { onSuccess: () => setReject(null) })}>{t('Reject')}</button>
              <button className="btn" onClick={() => setReject(null)}>{t('Cancel')}</button></div>
          </div>)}
      </Card>

      <div className="grid g21 mt">
        <Card title={t('Stock ageing')} sub={t('Oldest stock is used first; what remains is aged from its receipt')}>
          {ageing.isLoading ? <Skeleton /> : (ageing.data ?? []).length === 0 ? <p className="muted">{t('No stock yet.')}</p> : (
            <div className="tblwrap"><table className="tbl"><thead><tr><th>{t('Location and item')}</th><th className="num">0–30</th><th className="num">31–90</th><th className="num">91–180</th><th className="num">180+</th><th className="num">{t('Oldest (days)')}</th></tr></thead>
              <tbody>{(ageing.data ?? []).map((a) => (
                <tr key={a.location + a.item}><td><b>{a.location}</b> · {a.item}</td><td className="num">{num(Number(a.upTo30), 1)}</td><td className="num">{num(Number(a.d31to90), 1)}</td>
                  <td className="num">{num(Number(a.d91to180), 1)}</td><td className="num" style={Number(a.over180) > 0 ? { color: 'var(--bad)', fontWeight: 600 } : undefined}>{num(Number(a.over180), 1)}</td>
                  <td className="num">{a.oldestDays ?? '–'}</td></tr>))}</tbody></table></div>)}
        </Card>
        <Card title={t('Minimum stock')} sub={t('Items to replenish are listed first')}>
          {(mins.data ?? []).length === 0 ? <p className="muted">{t('No minimum levels set.')}</p> : (
            <div className="tblwrap"><table className="tbl"><thead><tr><th>{t('Item')}</th><th className="num">{t('On hand')}</th><th className="num">{t('Minimum')}</th></tr></thead>
              <tbody>{(mins.data ?? []).map((m) => <tr key={m.item}><td><b>{m.item}</b>{m.below && <> <Chip tone="bad">{t('Below minimum')}</Chip></>}</td>
                <td className="num">{num(Number(m.qtyMt), 1)}</td><td className="num">{num(Number(m.minMt), 1)}</td></tr>)}</tbody></table></div>)}
          {manage && (
            <form className="formgrid mt" onSubmit={(e) => { e.preventDefault(); post.mutate({ path: '/api/v1/stock/minimums', body: { plantId, item: min.item.trim(), minMt: Number(min.minMt) } }, { onSuccess: () => setMin({ item: '', minMt: '' }) }); }}>
              <label className="f">{t('Item')}<input required list="stock-items" value={min.item} onChange={(e) => setMin({ ...min, item: e.target.value })} />
                <datalist id="stock-items">{[...new Set(rows.map((r) => r.item))].map((i) => <option key={i} value={i} />)}</datalist></label>
              <label className="f">{t('Minimum (MT)')}<input required type="number" min="0" step="0.001" value={min.minMt} onChange={(e) => setMin({ ...min, minMt: e.target.value })} /></label>
              <div style={{ alignSelf: 'end' }}><button className="btn primary" disabled={post.isPending}>{t('Save minimum')}</button></div>
            </form>)}
        </Card>
      </div>

      <Card className="mt" title={t('Movements')} right={
        <select aria-label={t('Location')} style={{ width: 'auto', minWidth: 160 }} value={moveLoc} onChange={(e) => setMoveLoc(e.target.value)}>
          <option value="">{t('All locations')}</option>{locations.map((l) => <option key={l.id} value={l.code}>{l.code}</option>)}</select>}>
        {moves.isLoading ? <Skeleton /> : (
          <div className="tblwrap"><table className="tbl"><thead><tr><th>{t('When')}</th><th>{t('Location')}</th><th>{t('Item')}</th><th>{t('Movement')}</th><th className="num">{t('Qty MT')}</th><th>{t('Reference')}</th></tr></thead>
            <tbody>{(moves.data ?? []).slice(0, 100).map((m) => <tr key={m.id}><td className="muted">{dateTime(m.at)}</td><td>{m.location}</td><td>{m.item}</td>
              <td>{MOVE_LABEL[m.movement] ? t(MOVE_LABEL[m.movement]) : m.movement}</td><td className="num">{num(Number(m.qtyMt), 3)}</td><td className="muted">{m.transferRef ?? m.lotRef ?? m.reference}</td></tr>)}</tbody></table></div>)}
      </Card>
    </>
  );
}
