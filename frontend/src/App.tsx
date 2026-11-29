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
  const home = pages[0] ?? 'gate';
  return (
    <Shell me={me.data}>
      <Routes>
        {pages.includes('dashboard') && <Route path="/dashboard" element={<Dashboard />} />}
        {pages.includes('gate') && <Route path="/gate" element={<Gate />} />}
        {pages.includes('production') && <Route path="/production" element={<Production />} />}
        {pages.includes('qc') && <Route path="/qc" element={<Qc />} />}
        {pages.includes('purchase') && <Route path="/purchase" element={<Purchase />} />}
        {pages.includes('sales') && <Route path="/sales" element={<Sales />} />}
        {pages.includes('accounts') && <Route path="/accounts" element={<Accounts />} />}
        {pages.includes('stock') && <Route path="/stock" element={<Stock />} />}
        {pages.includes('cmr') && <Route path="/cmr" element={<Cmr />} />}
        {pages.includes('weighbridges') && <Route path="/weighbridges" element={<Weighbridges />} />}
        <Route path="*" element={<Navigate to={`/${home}`} replace />} />
      </Routes>
    </Shell>
  );
}
