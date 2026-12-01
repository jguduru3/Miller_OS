import { useEffect, useState } from 'react';
import { useAuth } from '../auth/auth';
import { useI18n } from '../i18n/i18n';
import { LANGUAGES, type Lang } from '../i18n/translate';
import { ROLE_LABEL } from '../lib/roles';

const ROLES = ['OWNER', 'MILL_MANAGER', 'GATE_WATCHMAN', 'WEIGHBRIDGE_OPERATOR', 'QC_MANAGER', 'STORE_MANAGER', 'PURCHASE_MANAGER', 'ACCOUNTANT', 'CA', 'PLATFORM_ADMIN'] as const;

/** Development sign-in (backend 'local' profile or the mock). Production uses Google Identity Platform with the same token claims. */
export function Login() {
  const { signIn } = useAuth();
  const { t, ts, lang, setLang } = useI18n();
  const [mills, setMills] = useState<{ code: string; name: string }[]>([]);
  const [mill, setMill] = useState('DEMO');
  const [role, setRole] = useState('OWNER');
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    fetch('/dev/mills').then((r) => (r.ok ? r.json() : Promise.reject(r.status)))
      .then((m: { code: string; name: string }[]) => { setMills(m); if (m.length && !m.some((x) => x.code === 'DEMO')) setMill(m[0].code); })
      .catch(() => setError('api'));
  }, []);

  async function submit(e: React.FormEvent) {
    e.preventDefault();
    setError(null); setBusy(true);
    try {
      const r = await fetch('/dev/login', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ millCode: mill, role }) }).catch(() => null);
      if (!r || !r.ok) { const body = r ? await r.json().catch(() => null) : null; setError(body?.detail ? ts(body.detail) : 'failed'); return; }
      signIn((await r.json()).token);
    } finally { setBusy(false); }
  }

  const message = error === 'api' ? t('Cannot reach the API. Start the backend (port 8080) or run "npm run dev:mock".') : error === 'failed' ? t('Sign-in failed') : error;

  return (
    <div className="login">
      <form className="card" onSubmit={submit}>
        <div className="hero"><div className="eyebrow" style={{ color: '#a6a6a6' }}>MillOS</div><h1>{t('Sign in')}</h1><p>{t('Development sign-in: choose a mill and a desk role.')}</p></div>
        <label className="f">{t('Language')}<select value={lang} onChange={(e) => setLang(e.target.value as Lang)}>{Object.entries(LANGUAGES).map(([code, l]) => <option key={code} value={code}>{l.name}</option>)}</select></label>
        <label className="f">{t('Mill')}<select value={mill} onChange={(e) => setMill(e.target.value)}>{mills.map((m) => <option key={m.code} value={m.code}>{m.name}</option>)}</select></label>
        <label className="f">{t('Role')}<select value={role} onChange={(e) => setRole(e.target.value)}>{ROLES.map((v) => <option key={v} value={v}>{t(ROLE_LABEL[v])}</option>)}</select></label>
        {message && <div className="notice bad">{message}</div>}
        <button className="btn primary" type="submit" disabled={!mills.length || busy}>{t('Continue')}</button>
        <p className="muted" style={{ fontSize: 12.5 }}>{t('In production this screen is replaced by Google sign-in; the mill and roles come from the account.')}</p>
      </form>
    </div>
  );
}
