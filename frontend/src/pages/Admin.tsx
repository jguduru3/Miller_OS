import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import type { AppUser, MillSetting, PartyRow } from '../api/types';
import { useAuth } from '../auth/auth';
import { Card, Chip, Skeleton, useToast } from '../components/ui';
import { useI18n } from '../i18n/i18n';
import type { MessageKey } from '../i18n/messages';
import { can } from '../lib/access';
import { dateTime } from '../lib/format';
import { PageHead, usePlant } from '../shell/Shell';

const ROLES: [string, MessageKey][] = [['OWNER', 'Owner'], ['MILL_MANAGER', 'Mill manager'], ['GATE_WATCHMAN', 'Gate watchman'], ['WEIGHBRIDGE_OPERATOR', 'Weighbridge operator'],
  ['QC_MANAGER', 'QC manager'], ['PURCHASE_MANAGER', 'Purchase manager'], ['PRODUCTION_MANAGER', 'Production manager'], ['STORE_MANAGER', 'Store manager'], ['SALES', 'Sales'],
  ['ACCOUNTANT', 'Accountant'], ['CA', 'Chartered accountant'], ['MAINTENANCE', 'Maintenance']];
const ROLE_LABEL = Object.fromEntries(ROLES) as Record<string, MessageKey>;
const STATUS_TONE = { ACTIVE: 'ok', INVITED: 'warn', DISABLED: 'mute' } as const;
const STATUS_LABEL: Record<string, MessageKey> = { ACTIVE: 'Active', INVITED: 'Invited', DISABLED: 'Switched off' };
const KINDS: [string, MessageKey][] = [['FARMER', 'Farmer'], ['BROKER', 'Broker'], ['TRADER', 'Trader'], ['SUPPLIER', 'Supplier'], ['TRANSPORTER', 'Transporter'], ['AGENCY', 'Agency']];
const KIND_LABEL = Object.fromEntries(KINDS) as Record<string, MessageKey>;
const GROUP_LABEL: Record<string, MessageKey> = { purchase: 'Paddy purchase', weighbridge: 'Weighbridge', production: 'Production', inventory: 'Inventory', accounts: 'Accounts', compliance: 'E-way bill and e-invoice', energy: 'Energy', labour: 'Labour' };

function usePost() {
  const { api } = useAuth();
  const { ts } = useI18n();
  const toast = useToast();
  const qc = useQueryClient();
  return useMutation({ mutationFn: ({ path, body }: { path: string; body: unknown }) => api.post<unknown>(path, body),
    onSuccess: () => ['admin-users', 'admin-settings', 'parties'].forEach((k) => qc.invalidateQueries({ queryKey: [k] })), onError: (e: Error) => toast(ts(e.message), true) });
}

function RolePicker({ value, onChange }: { value: string[]; onChange: (v: string[]) => void }) {
  const { t } = useI18n();
  return (
    <div style={{ display: 'flex', flexWrap: 'wrap', gap: 8 }}>
      {ROLES.map(([r, label]) => (
        <label key={r} className="chipcheck" style={{ display: 'inline-flex', alignItems: 'center', gap: 6, fontSize: 13 }}>
          <input type="checkbox" style={{ width: 15, height: 15 }} checked={value.includes(r)} onChange={(e) => onChange(e.target.checked ? [...value, r] : value.filter((x) => x !== r))} />{t(label)}
        </label>))}
    </div>
  );
}

export function Users() {
  const { api } = useAuth();
  const { me } = usePlant();
  const { t, ts } = useI18n();
  const toast = useToast();
  const q = useQuery({ queryKey: ['admin-users'], queryFn: () => api.get<AppUser[]>('/api/v1/admin/users') });
  const post = usePost();
  const manage = can(me.roles, 'SETTINGS', 'APPROVE');
  const [inv, setInv] = useState({ email: '', displayName: '', phone: '', roles: [] as string[] });
  const [edit, setEdit] = useState<{ id: string; name: string; roles: string[] } | null>(null);
  const [off, setOff] = useState<{ id: string; name: string; reason: string } | null>(null);
  const users = q.data ?? [];
  return (
    <>
      <PageHead eyebrow={t('Settings')} title={t('Users & roles')} sub={t('Once the mill keeps its users here, roles are read from this list on every request; switching someone off works at once')} />
      {q.isError && <div className="notice bad">{ts((q.error as Error).message)}</div>}
      {!q.isLoading && users.length === 0 && <div className="notice">{t('Roles still come from each person’s sign-in. Invite your team below; you are added as owner with the first invitation.')}</div>}
      <Card className="mt" title={t('Users')}>
        {q.isLoading ? <Skeleton /> : users.length === 0 ? <p className="muted">{t('No users yet.')}</p> : (
          <div className="tblwrap"><table className="tbl">
            <thead><tr><th>{t('Name')}</th><th>{t('Roles')}</th><th>{t('Status')}</th><th>{t('Last seen')}</th><th /></tr></thead>
            <tbody>{users.map((u) => (
              <tr key={u.id}><td><b>{u.displayName}</b><div className="muted" style={{ fontSize: 12 }}>{u.email ?? '–'}{u.phone ? ` · ${u.phone}` : ''}</div></td>
                <td>{u.roles.map((r) => <span key={r}><Chip tone={r === 'OWNER' ? 'info' : 'mute'}>{t(ROLE_LABEL[r] ?? 'Owner')}</Chip> </span>)}</td>
                <td><Chip tone={STATUS_TONE[u.status]}>{t(STATUS_LABEL[u.status])}</Chip></td>
                <td className="muted">{u.lastSeenAt ? dateTime(u.lastSeenAt) : '–'}</td>
                <td style={{ whiteSpace: 'nowrap' }}>{manage && <>
                  <button className="btn sm" onClick={() => setEdit({ id: u.id, name: u.displayName, roles: u.roles })}>{t('Change roles')}</button>{' '}
                  {u.active ? <button className="btn sm" onClick={() => setOff({ id: u.id, name: u.displayName, reason: '' })}>{t('Switch off')}</button>
                    : <button className="btn sm" onClick={() => post.mutate({ path: `/api/v1/admin/users/${u.id}/active`, body: { active: true } }, { onSuccess: () => toast(t('{name} can sign in again', { name: u.displayName })) })}>{t('Switch on')}</button>}
                </>}</td></tr>))}</tbody>
          </table></div>)}
        {edit && (
          <div className="mt" style={{ display: 'grid', gap: 12 }}>
            <div className="eyebrow">{t('Roles for {name}', { name: edit.name })}</div>
            <RolePicker value={edit.roles} onChange={(roles) => setEdit({ ...edit, roles })} />
            <div className="actions"><button className="btn primary" disabled={post.isPending || edit.roles.length === 0}
              onClick={() => post.mutate({ path: `/api/v1/admin/users/${edit.id}/roles`, body: { roles: edit.roles } }, { onSuccess: () => { toast(t('Roles saved')); setEdit(null); } })}>{t('Save roles')}</button>
              <button className="btn" onClick={() => setEdit(null)}>{t('Cancel')}</button></div>
          </div>)}
        {off && (
          <div className="formgrid mt">
            <label className="f" style={{ gridColumn: '1 / -1' }}>{t('Reason for switching {name} off', { name: off.name })}<input autoFocus value={off.reason} onChange={(e) => setOff({ ...off, reason: e.target.value })} /></label>
            <div className="actions"><button className="btn danger" disabled={post.isPending || off.reason.trim().length < 5}
              onClick={() => post.mutate({ path: `/api/v1/admin/users/${off.id}/active`, body: { active: false, reason: off.reason.trim() } }, { onSuccess: () => { toast(t('{name} is switched off', { name: off.name })); setOff(null); } })}>{t('Switch off')}</button>
              <button className="btn" onClick={() => setOff(null)}>{t('Cancel')}</button></div>
          </div>)}
      </Card>
      {manage && (
        <Card className="mt" title={t('Invite a user')} sub={t('They join when they first sign in with this email')}>
          <form style={{ display: 'grid', gap: 12 }} onSubmit={(e) => { e.preventDefault(); post.mutate({ path: '/api/v1/admin/users', body: { email: inv.email, displayName: inv.displayName, phone: inv.phone || null, roles: inv.roles } },
            { onSuccess: () => { toast(t('Invitation saved for {email}', { email: inv.email.trim().toLowerCase() })); setInv({ email: '', displayName: '', phone: '', roles: [] }); } }); }}>
            <div className="formgrid">
              <label className="f">{t('Name')}<input required value={inv.displayName} onChange={(e) => setInv({ ...inv, displayName: e.target.value })} /></label>
              <label className="f">{t('Email they sign in with')}<input required type="email" value={inv.email} onChange={(e) => setInv({ ...inv, email: e.target.value })} /></label>
              <label className="f">{t('Mobile')}<input value={inv.phone} onChange={(e) => setInv({ ...inv, phone: e.target.value })} placeholder="98480 22338" /></label>
            </div>
            <RolePicker value={inv.roles} onChange={(roles) => setInv({ ...inv, roles })} />
            <div className="actions"><button className="btn primary" disabled={post.isPending || inv.roles.length === 0}>{t('Invite')}</button></div>
          </form>
        </Card>)}
    </>
  );
}

export function Settings() {
  const { api } = useAuth();
  const { me } = usePlant();
  const { t, ts } = useI18n();
  const toast = useToast();
  const q = useQuery({ queryKey: ['admin-settings'], queryFn: () => api.get<MillSetting[]>('/api/v1/admin/settings') });
  const post = usePost();
  const manage = can(me.roles, 'SETTINGS', 'APPROVE');
  const [draft, setDraft] = useState<Record<string, { value: string; reason: string }>>({});
  const groups = [...new Set((q.data ?? []).map((s) => s.group))];
  const show = (v: number | boolean | string) => (typeof v === 'boolean' ? t(v ? 'Yes' : 'No') : String(v));
  return (
    <>
      <PageHead eyebrow={t('Settings')} title={t('Mill settings')} sub={t('Values every module uses; out-of-range values are refused and loosening a control needs a reason')} />
      {q.isError && <div className="notice bad">{ts((q.error as Error).message)}</div>}
      {q.isLoading ? <Skeleton /> : groups.map((g) => (
        <Card key={g} className="mt" title={t(GROUP_LABEL[g] ?? 'Settings')}>
          <div style={{ display: 'grid', gap: 14 }}>
            {(q.data ?? []).filter((s) => s.group === g).map((s) => {
              const k = `${s.group}.${s.key}`; const d = draft[k];
              const set = (x: Partial<{ value: string; reason: string }>) => setDraft({ ...draft, [k]: { value: d?.value ?? String(s.value), reason: d?.reason ?? '', ...x } });
              return (
                <div key={k} style={{ display: 'grid', gridTemplateColumns: 'minmax(220px, 2fr) minmax(160px, 1fr) auto', gap: 12, alignItems: 'end' }} className="setting-row">
                  <div><b>{t(s.label as MessageKey)}</b>{s.sensitive && <> <Chip tone="warn">{t('Control')}</Chip></>}
                    <div className="muted" style={{ fontSize: 12 }}>{t('Default {value}', { value: show(s.default) })}{s.type === 'NUMBER' ? ` · ${s.min}–${s.max}` : ''}{s.updatedBy ? ` · ${t('changed by {who}', { who: s.updatedBy })}` : ''}</div></div>
                  {s.type === 'BOOLEAN' ? (
                    <select aria-label={t(s.label as MessageKey)} disabled={!manage} value={d?.value ?? String(s.value)} onChange={(e) => set({ value: e.target.value })}><option value="true">{t('Yes')}</option><option value="false">{t('No')}</option></select>
                  ) : s.type === 'CHOICE' ? (
                    <select aria-label={t(s.label as MessageKey)} disabled={!manage} value={d?.value ?? String(s.value)} onChange={(e) => set({ value: e.target.value })}>{s.choices.map((c) => <option key={c}>{c}</option>)}</select>
                  ) : (
                    <input aria-label={t(s.label as MessageKey)} disabled={!manage} type="number" step="any" min={s.min ?? undefined} max={s.max ?? undefined} value={d?.value ?? String(s.value)} onChange={(e) => set({ value: e.target.value })} />
                  )}
                  <div>{manage && d && d.value !== String(s.value) && (
                    <button className="btn primary sm" disabled={post.isPending} onClick={() => post.mutate({ path: `/api/v1/admin/settings/${s.group}/${s.key}`, body: { value: d.value, reason: d.reason || null } },
                      { onSuccess: () => { toast(t('Saved: {label}', { label: t(s.label as MessageKey) })); const n = { ...draft }; delete n[k]; setDraft(n); } })}>{t('Save')}</button>)}</div>
                  {manage && d && d.value !== String(s.value) && s.sensitive && (
                    <label className="f" style={{ gridColumn: '1 / -1' }}>{t('Reason for the change')}<input value={d.reason} onChange={(e) => set({ reason: e.target.value })} /></label>)}
                </div>);
            })}
          </div>
        </Card>))}
    </>
  );
}

export function Parties() {
  const { api } = useAuth();
  const { me } = usePlant();
  const { t, ts } = useI18n();
  const toast = useToast();
  const [kind, setKind] = useState('');
  const q = useQuery({ queryKey: ['parties', kind], queryFn: () => api.get<PartyRow[]>(`/api/v1/admin/parties${kind ? `?kind=${kind}` : ''}`) });
  const post = usePost();
  const work = can(me.roles, 'PURCHASE', 'CREATE') || can(me.roles, 'ACCOUNTS', 'CREATE') || can(me.roles, 'SETTINGS', 'APPROVE');
  const [p, setP] = useState({ kind: 'FARMER', name: '', phone: '', pan: '', address: '' });
  return (
    <>
      <PageHead eyebrow={t('Commercial')} title={t('Parties')} sub={t('Farmers, brokers, traders and suppliers. A farmer recorded here can be paid cash for his own paddy (Income Tax Rule 6DD)')} />
      {q.isError && <div className="notice bad">{ts((q.error as Error).message)}</div>}
      <Card className="mt" title={t('Parties')} right={<select aria-label={t('Type')} style={{ width: 'auto' }} value={kind} onChange={(e) => setKind(e.target.value)}><option value="">{t('All types')}</option>{KINDS.map(([k, l]) => <option key={k} value={k}>{t(l)}</option>)}</select>}>
        {q.isLoading ? <Skeleton /> : (q.data ?? []).length === 0 ? <p className="muted">{t('No parties yet.')}</p> : (
          <div className="tblwrap"><table className="tbl">
            <thead><tr><th>{t('Name')}</th><th>{t('Type')}</th><th>{t('Mobile')}</th><th>PAN</th><th>{t('Address')}</th></tr></thead>
            <tbody>{(q.data ?? []).map((x) => <tr key={x.id}><td><b>{x.name}</b></td><td>{t(KIND_LABEL[x.kind] ?? 'Trader')}</td><td>{x.phone ?? '–'}</td><td>{x.pan ?? '–'}</td><td className="muted">{x.address ?? '–'}</td></tr>)}</tbody>
          </table></div>)}
        {work && (
          <form className="formgrid mt" onSubmit={(e) => { e.preventDefault(); post.mutate({ path: '/api/v1/admin/parties', body: { kind: p.kind, name: p.name, phone: p.phone || null, pan: p.pan || null, address: p.address || null } },
            { onSuccess: () => { toast(t('Saved: {label}', { label: p.name.trim() })); setP({ ...p, name: '', phone: '', pan: '', address: '' }); } }); }}>
            <label className="f">{t('Type')}<select value={p.kind} onChange={(e) => setP({ ...p, kind: e.target.value })}>{KINDS.map(([k, l]) => <option key={k} value={k}>{t(l)}</option>)}</select></label>
            <label className="f">{t('Name')}<input required value={p.name} onChange={(e) => setP({ ...p, name: e.target.value })} /></label>
            <label className="f">{t('Mobile')}<input value={p.phone} onChange={(e) => setP({ ...p, phone: e.target.value })} /></label>
            <label className="f">PAN<input value={p.pan} maxLength={10} onChange={(e) => setP({ ...p, pan: e.target.value.toUpperCase() })} /></label>
            <label className="f">{t('Address')}<input value={p.address} onChange={(e) => setP({ ...p, address: e.target.value })} /></label>
            <div style={{ alignSelf: 'end' }}><button className="btn primary" disabled={post.isPending}>{t('Save party')}</button></div>
          </form>)}
      </Card>
    </>
  );
}
