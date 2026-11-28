import { useQuery } from '@tanstack/react-query';
import type { CmrRow } from '../api/types';
import { useAuth } from '../auth/auth';
import { Card, Chip, Kpi, Skeleton } from '../components/ui';
import { useI18n } from '../i18n/i18n';
import { date, num } from '../lib/format';
import { PageHead } from '../shell/Shell';

const tone = { HIGH: 'bad', MEDIUM: 'warn', LOW: 'ok' } as const;

export function Cmr() {
  const { api } = useAuth();
  const { t, ts } = useI18n();
  const q = useQuery({ queryKey: ['cmr'], queryFn: () => api.get<CmrRow[]>('/api/v1/cmr/control-tower') });
  const rows = q.data ?? [];
  const risk = (r: CmrRow['position']['risk']) => (r === 'HIGH' ? t('High risk') : r === 'MEDIUM' ? t('Medium risk') : t('Low risk'));
  return (
    <>
      <PageHead eyebrow={t('Custom milling for the state')} title={t('CMR control tower')} sub={t('Rice owed at the agreed outturn, delivered (accepted acknowledgements only), pace needed and projected shortfall at current capacity')} />
      {q.isError && <div className="notice bad">{ts((q.error as Error).message)}</div>}
      {q.isLoading ? <Skeleton /> : rows.map((r) => {
        const p = r.position, o = r.obligation;
        const due = Number(p.riceDueMt);
        return (
          <Card key={r.agreementId} className="mt" title={`${r.riceType} · ${r.season}`} sub={`${r.agency} · ${t('deadline {date}', { date: date(o.deadline) })}`} right={<Chip tone={tone[p.risk]}>{risk(p.risk)}</Chip>}>
            <div className="grid g4">
              <Kpi label={t('Rice due')} value={num(due, 1)} unit="MT" foot={t('{paddy} MT paddy × {pct}%', { paddy: num(Number(o.paddyReceivedMt)), pct: num(Number(o.outturnPct)) })} />
              <Kpi label={t('Delivered')} value={num(Number(o.deliveredAcceptedMt), 1)} unit="MT" foot={t('accepted at depot')}
                meter={{ value: Number(o.deliveredAcceptedMt), max: due, target: null, caption: t('{pct}% of due', { pct: due > 0 ? num((Number(o.deliveredAcceptedMt) / due) * 100) : '–' }) }} />
              <Kpi label={t('Balance')} value={num(Number(p.balanceMt), 1)} unit="MT" foot={p.daysLeft >= 0 ? t('{days} days left', { days: p.daysLeft }) : t('Deadline passed')} />
              <Kpi label={t('Pace needed')} value={num(Number(p.requiredPaceMtPerDay), 1)} unit={t('MT/day')} foot={t('capacity {mt} MT/day', { mt: num(Number(o.riceCapacityMtPerDay), 1) })}
                meter={{ value: Number(p.requiredPaceMtPerDay), max: Math.max(Number(p.requiredPaceMtPerDay), Number(o.riceCapacityMtPerDay), 1e-9) * 1.15, target: Number(o.riceCapacityMtPerDay), caption: t('capacity'), colour: p.risk === 'HIGH' ? 'var(--bad)' : 'var(--blue)' }} />
            </div>
            {Number(p.projectedShortfallMt) > 0 && <div className="notice bad mt">{t('At current capacity the mill will be {mt} MT short on the deadline. Add a milling shift, prioritise this agreement, or ask the agency for an extension now.', { mt: num(Number(p.projectedShortfallMt), 1) })}</div>}
          </Card>);
      })}
      {!q.isLoading && !q.isError && rows.length === 0 && <Card><p className="muted">{t('No CMR agreements.')}</p></Card>}
    </>
  );
}
