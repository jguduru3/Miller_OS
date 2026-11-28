import { useQuery } from '@tanstack/react-query';
import type { BillRow } from '../api/types';
import { useAuth } from '../auth/auth';
import { Card, Chip, Kpi, Skeleton } from '../components/ui';
import { useI18n } from '../i18n/i18n';
import { inr, num, rupees } from '../lib/format';
import { PageHead } from '../shell/Shell';
import { purchaseType } from './Gate';

export function Purchase() {
  const { api } = useAuth();
  const { t, ts } = useI18n();
  const q = useQuery({ queryKey: ['bills'], queryFn: () => api.get<BillRow[]>('/api/v1/purchase/bills?limit=100') });
  const bills = q.data ?? [];
  const due = bills.filter((b) => b.status === 'DUE');
  const status = (s: string) => (s === 'DUE' ? t('Due') : s === 'PAID' ? t('Paid') : s === 'CANCELLED' ? t('Cancelled') : s);
  return (
    <>
      <PageHead eyebrow={t('Paddy intake')} title={t('Paddy purchase')} sub={t('Bills come from weighed gate tokens with deductions, hamali, commission and advances worked out')} />
      {q.isError && <div className="notice bad">{ts((q.error as Error).message)}</div>}
      <div className="grid g4">
        <Kpi label={t('Bills')} value={num(bills.length)} foot={t('recent')} />
        <Kpi label={t('Payable quantity')} value={num(bills.reduce((a, b) => a + Number(b.payableQtl), 0), 1)} unit={t('qtl')} foot={t('all listed bills')} />
        <Kpi label={t('Paddy value')} value={inr(bills.reduce((a, b) => a + Number(b.paddyValue), 0))} foot={t('before advances')} />
        <Kpi label={t('Due to sellers')} value={inr(due.reduce((a, b) => a + Number(b.netPayable), 0))} foot={t('{n} bills', { n: due.length })} />
      </div>
      <Card className="mt" title={t('Purchase bills')} sub={t('Generate a bill from a token at the Billing stage on the gate board')}>
        {q.isLoading ? <Skeleton /> : bills.length === 0 ? <p className="muted">{t('No bills yet.')}</p> : (
          <div className="tblwrap"><table className="tbl"><thead><tr><th>{t('Bill')}</th><th>{t('Token')}</th><th>{t('Party')}</th><th>{t('Type')}</th><th className="num">{t('Payable qtl')}</th><th className="num">{t('Rate')}</th><th className="num">{t('Value')}</th><th className="num">{t('Advance')}</th><th className="num">{t('Commission')}</th><th className="num">{t('Net payable')}</th><th>{t('Status')}</th></tr></thead>
            <tbody>{bills.map((b) => <tr key={b.id}><td><b>{b.billNo}</b></td><td>#{b.tokenNo}</td><td>{b.party}</td><td>{purchaseType(t, b.purchaseType)}</td><td className="num">{num(Number(b.payableQtl), 2)}</td><td className="num">₹{num(Number(b.ratePerQtl))}</td>
              <td className="num">{rupees(Number(b.paddyValue))}</td><td className="num">{Number(b.advanceAdjusted) ? `− ${rupees(Number(b.advanceAdjusted))}` : '–'}</td><td className="num">{Number(b.brokerCommission) ? rupees(Number(b.brokerCommission)) : '–'}</td>
              <td className="num"><b>{rupees(Number(b.netPayable))}</b></td><td><Chip tone={b.status === 'PAID' ? 'ok' : b.status === 'CANCELLED' ? 'mute' : 'warn'}>{status(b.status)}</Chip></td></tr>)}</tbody></table></div>)}
      </Card>
    </>
  );
}
