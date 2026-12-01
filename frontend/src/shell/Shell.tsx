import { useQuery } from '@tanstack/react-query';
import { applyBranding, type Branding } from '../lib/brand';
import { createContext, useContext, useEffect, useState, type ReactNode } from 'react';
import { NavLink, useLocation } from 'react-router-dom';
import type { Me } from '../api/types';
import { useAuth } from '../auth/auth';
import { Icon, type IconName } from '../components/Icon';
import { useI18n } from '../i18n/i18n';
import type { MessageKey } from '../i18n/messages';
import { LANGUAGES, type Lang } from '../i18n/translate';
import { ROLE_LABEL } from '../lib/roles';
import { navFor, type Page } from '../lib/access';
import { useOffline } from '../offline/OfflineProvider';

const NAV: Record<Page, { label: MessageKey; icon: IconName; section: MessageKey }> = {
  dashboard: { label: 'Dashboard', icon: 'home', section: 'Overview' },
  reports: { label: 'Owner’s report', icon: 'bill', section: 'Overview' },
  gate: { label: 'Gate & weighbridge', icon: 'gate', section: 'Operations' },
  production: { label: 'Production', icon: 'production', section: 'Operations' },
  qc: { label: 'QC lab', icon: 'flask', section: 'Operations' },
  stock: { label: 'Inventory', icon: 'stock', section: 'Operations' },
  maintenance: { label: 'Maintenance', icon: 'wrench', section: 'Operations' },
  energy: { label: 'Energy', icon: 'bolt', section: 'Operations' },
  labour: { label: 'Labour', icon: 'user', section: 'Operations' },
  purchase: { label: 'Paddy purchase', icon: 'purchase', section: 'Commercial' },
  sales: { label: 'Sales & dispatch', icon: 'truck', section: 'Commercial' },
  notes: { label: 'Credit & debit notes', icon: 'undo', section: 'Commercial' },
  accounts: { label: 'Accounts', icon: 'bill', section: 'Commercial' },
  gst: { label: 'GST returns', icon: 'bill', section: 'Commercial' },
  cmr: { label: 'CMR & government', icon: 'cmr', section: 'Commercial' },
  parties: { label: 'Parties', icon: 'link', section: 'Commercial' },
  users: { label: 'Users & roles', icon: 'key', section: 'Settings' },
  settings: { label: 'Mill settings', icon: 'grid', section: 'Settings' },
  weighbridges: { label: 'Weighbridges', icon: 'key', section: 'Settings' },
  audit: { label: 'Audit log', icon: 'key', section: 'Settings' },
  import: { label: 'Import from Excel', icon: 'unload', section: 'Settings' },
  branding: { label: 'Branding', icon: 'grid', section: 'Settings' },
  items: { label: 'Items and grades', icon: 'stock', section: 'Settings' },
  plan: { label: 'Production plan', icon: 'production', section: 'Operations' },
  bank: { label: 'Bank stock statement', icon: 'bill', section: 'Commercial' },
  messaging: { label: 'WhatsApp and SMS', icon: 'bell', section: 'Settings' },
  analytics: { label: 'Analytics', icon: 'chart', section: 'Overview' },
  ledger: { label: 'Final accounts', icon: 'bill', section: 'Commercial' },
  mills: { label: 'Mills on MillOS', icon: 'grid', section: 'Platform' },
};
const ORDER: Page[] = ['dashboard', 'reports', 'analytics', 'gate', 'plan', 'production', 'qc', 'stock', 'maintenance', 'energy', 'labour', 'purchase', 'sales', 'notes', 'accounts', 'ledger', 'bank', 'gst', 'cmr', 'parties', 'users', 'settings', 'weighbridges', 'audit', 'import', 'branding', 'items', 'messaging', 'mills'];

const PlantCtx = createContext<{ plantId: string; me: Me }>({ plantId: '', me: {} as Me });
export const usePlant = () => useContext(PlantCtx);

export function Shell({ me, children }: { me: Me; children: ReactNode }) {
  const { t, lang, setLang } = useI18n();
  const { signOut, api } = useAuth();
  // The mill's branding: its colour everywhere, its name in the header, a banner on demo mills.
  // The platform team's console spans all mills, so it never wears one mill's brand.
  const platformOnly = me.roles.length > 0 && me.roles.every((r) => r === 'PLATFORM_ADMIN');
  const brand = useQuery({ queryKey: ['branding-shell'], queryFn: () => api.get<Branding>('/api/v1/branding'), staleTime: 300_000, enabled: !platformOnly });
  useEffect(() => { applyBranding(brand.data?.primaryColor ?? null); }, [brand.data]);
  const millName = brand.data?.displayName || me.tenantName;
  const { online, pending } = useOffline();
  const loc = useLocation();
  const [open, setOpen] = useState(false);
  const [theme, setTheme] = useState<string>(() => { try { return localStorage.getItem('millos.theme') ?? 'light'; } catch { return 'light'; } });
  const [plantId, setPlantId] = useState(() => { try { return localStorage.getItem('millos.plant') ?? me.plants[0]?.id ?? ''; } catch { return me.plants[0]?.id ?? ''; } });
  const plant = me.plants.find((p) => p.id === plantId) ?? me.plants[0];

  useEffect(() => { document.documentElement.dataset.theme = theme; try { localStorage.setItem('millos.theme', theme); } catch { /* ignore */ } }, [theme]);
  useEffect(() => { if (plant) try { localStorage.setItem('millos.plant', plant.id); } catch { /* ignore */ } }, [plant]);
  useEffect(() => setOpen(false), [loc.pathname]);

  const pages = navFor(me.roles);
  const sections = [...new Set(ORDER.filter((p) => pages.includes(p)).map((p) => NAV[p].section))];

  return (
    <PlantCtx.Provider value={{ plantId: plant?.id ?? '', me }}>
      <div className="app">
        <header className="topbar">
          <button className="iconbtn only-sm" onClick={() => setOpen((o) => !o)} aria-label={t('Menu')}><Icon name="menu" /></button>
          <div className="brand"><div className="logo">{(brand.data?.displayName || 'M').charAt(0).toUpperCase()}</div><div><b>{brand.data?.displayName ? millName : 'MillOS'}</b><small>{platformOnly ? t('Platform') : brand.data?.displayName ? 'MillOS' : me.tenantName}</small></div></div>
          <div className="grow" />
          {me.plants.length > 0 && (
            <select aria-label={t('Plant')} className="hide-sm" value={plant?.id} onChange={(e) => setPlantId(e.target.value)}>
              {me.plants.map((p) => <option key={p.id} value={p.id}>{p.name}</option>)}
            </select>
          )}
          <span className={`pill ${pending.length ? 'queued' : online ? 'online' : 'offline'}`} title={t('Connection and queued desk entries')}>
            {pending.length ? t('{n} queued', { n: pending.length }) : online ? t('Online') : t('Offline')}
          </span>
          <select aria-label={t('Language')} value={lang} onChange={(e) => setLang(e.target.value as Lang)}>
            {Object.entries(LANGUAGES).map(([code, l]) => <option key={code} value={code}>{l.name}</option>)}
          </select>
          <button className="iconbtn" onClick={() => setTheme(theme === 'dark' ? 'light' : 'dark')} aria-label={t('Toggle theme')}><Icon name={theme === 'dark' ? 'sun' : 'moon'} /></button>
        </header>
        <nav className={`side ${open ? 'open' : ''}`} aria-label={t('Main')}>
          {sections.map((s) => (
            <div key={s}>
              <div className="navsec">{t(s)}</div>
              {ORDER.filter((p) => pages.includes(p) && NAV[p].section === s).map((p) => (
                <NavLink key={p} to={`/${p}`} className={({ isActive }) => `navi ${isActive ? 'on' : ''}`}><Icon name={NAV[p].icon} /><span>{t(NAV[p].label)}</span></NavLink>
              ))}
            </div>
          ))}
          <div className="navfoot">
            {me.plants.length > 1 && (
              <select aria-label={t('Plant')} className="only-sm" style={{ marginBottom: 10 }} value={plant?.id} onChange={(e) => setPlantId(e.target.value)}>
                {me.plants.map((p) => <option key={p.id} value={p.id}>{p.name}</option>)}
              </select>)}
            <b>{me.user}</b><span className="muted">{me.roles.map((r) => (ROLE_LABEL[r] ? t(ROLE_LABEL[r]) : r)).join(', ')}</span>
            <div style={{ marginTop: 10 }}><button className="btn sm" onClick={signOut}>{t('Sign out')}</button></div>
          </div>
        </nav>
        <main className="content">{brand.data?.demo && <div className="notice" role="status" style={{ marginBottom: 12 }}>{t('Demo mill: the data here is sample data for trying MillOS.')}</div>}{children}</main>
      </div>
    </PlantCtx.Provider>
  );
}

export function PageHead({ eyebrow, title, sub, actions }: { eyebrow: string; title: string; sub?: ReactNode; actions?: ReactNode }) {
  return <div className="pagehead"><div><div className="eyebrow">{eyebrow}</div><h1>{title}</h1>{sub && <p>{sub}</p>}</div>{actions && <div className="actions">{actions}</div>}</div>;
}
