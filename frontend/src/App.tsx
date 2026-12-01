import { useQuery } from '@tanstack/react-query';
import { Navigate, Route, Routes } from 'react-router-dom';
import type { Me } from './api/types';
import { useAuth } from './auth/auth';
import { Skeleton } from './components/ui';
import { useI18n } from './i18n/i18n';
import { navFor } from './lib/access';
import { Cmr } from './pages/Cmr';
import { Dashboard } from './pages/Dashboard';
import { Gate } from './pages/Gate';
import { Login } from './pages/Login';
import { Production } from './pages/Production';
import { Purchase } from './pages/Purchase';
import { Qc } from './pages/Qc';
import { Sales } from './pages/Sales';
import { Accounts } from './pages/Accounts';
import { Parties, Settings, Users } from './pages/Admin';
import { Reports } from './pages/Reports';
import { Maintenance } from './pages/Maintenance';
import { Energy } from './pages/Energy';
import { Labour } from './pages/Labour';
import { Gst } from './pages/Gst';
import { Notes } from './pages/Notes';
import { Audit } from './pages/Audit';
import { Import } from './pages/Import';
import { Branding } from './pages/Branding';
import { Platform } from './pages/Platform';
import { Items } from './pages/Items';
import { Plan } from './pages/Plan';
import { Bank } from './pages/Bank';
import { Messaging } from './pages/Messaging';
import { Analytics } from './pages/Analytics';
import { Ledger } from './pages/Ledger';
import { Stock } from './pages/Stock';
import { Weighbridges } from './pages/Weighbridges';
import { Shell } from './shell/Shell';

export function App() {
  const { token, api, signOut } = useAuth();
  const { t, ts } = useI18n();
  const me = useQuery({ queryKey: ['me', token], queryFn: () => api.get<Me>('/api/v1/me'), enabled: !!token, retry: false });
  if (!token) return <Login />;
  if (me.isError) return <div className="login"><div className="card"><div className="notice bad">{ts((me.error as Error).message)}</div><button className="btn" onClick={signOut}>{t('Back to sign-in')}</button></div></div>;
  if (!me.data) return <div className="login"><div className="card"><Skeleton /></div></div>;
  const pages = navFor(me.data.roles);
  if (pages.length === 0) {
    // Signed in, but the mill has not given this person a role (not invited yet, or switched off).
    return (
      <div className="login"><div className="card" style={{ display: 'grid', gap: 14, maxWidth: 460 }}>
        <h2 style={{ margin: 0 }}>{t('No access to {mill}', { mill: me.data.tenantName })}</h2>
        <p className="muted" style={{ margin: 0 }}>{t('You are signed in as {user}, but this mill has not given you a role. Ask the mill owner to invite you, or to switch your access back on.', { user: me.data.user })}</p>
        <div><button className="btn" onClick={signOut}>{t('Sign out')}</button></div>
      </div></div>
    );
  }
  const home = pages[0];
  return (
    <Shell me={me.data}>
      <Routes>
        {pages.includes('dashboard') && <Route path="/dashboard" element={<Dashboard />} />}
        {pages.includes('items') && <Route path="/items" element={<Items />} />}
        {pages.includes('ledger') && <Route path="/ledger" element={<Ledger />} />}
        {pages.includes('analytics') && <Route path="/analytics" element={<Analytics />} />}
        {pages.includes('messaging') && <Route path="/messaging" element={<Messaging />} />}
        {pages.includes('bank') && <Route path="/bank" element={<Bank />} />}
        {pages.includes('plan') && <Route path="/plan" element={<Plan />} />}
        {pages.includes('branding') && <Route path="/branding" element={<Branding />} />}
        {/* /mills, not /platform: /platform/** is the platform API's path */}
        {pages.includes('mills') && <Route path="/mills" element={<Platform />} />}
        {pages.includes('import') && <Route path="/import" element={<Import />} />}
        {pages.includes('audit') && <Route path="/audit" element={<Audit />} />}
        {pages.includes('notes') && <Route path="/notes" element={<Notes />} />}
        {pages.includes('gst') && <Route path="/gst" element={<Gst />} />}
        {pages.includes('labour') && <Route path="/labour" element={<Labour />} />}
        {pages.includes('energy') && <Route path="/energy" element={<Energy />} />}
        {pages.includes('maintenance') && <Route path="/maintenance" element={<Maintenance />} />}
        {pages.includes('reports') && <Route path="/reports" element={<Reports />} />}
        {pages.includes('gate') && <Route path="/gate" element={<Gate />} />}
        {pages.includes('production') && <Route path="/production" element={<Production />} />}
        {pages.includes('qc') && <Route path="/qc" element={<Qc />} />}
        {pages.includes('purchase') && <Route path="/purchase" element={<Purchase />} />}
        {pages.includes('sales') && <Route path="/sales" element={<Sales />} />}
        {pages.includes('accounts') && <Route path="/accounts" element={<Accounts />} />}
        {pages.includes('parties') && <Route path="/parties" element={<Parties />} />}
        {pages.includes('users') && <Route path="/users" element={<Users />} />}
        {pages.includes('settings') && <Route path="/settings" element={<Settings />} />}
        {pages.includes('stock') && <Route path="/stock" element={<Stock />} />}
        {pages.includes('cmr') && <Route path="/cmr" element={<Cmr />} />}
        {pages.includes('weighbridges') && <Route path="/weighbridges" element={<Weighbridges />} />}
        <Route path="*" element={<Navigate to={`/${home}`} replace />} />
      </Routes>
    </Shell>
  );
}
