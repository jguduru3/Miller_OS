// Maintenance for the mock API, same contract and rules as the Spring API (MaintenanceService, MaintenanceRules).
import { randomUUID } from 'node:crypto';

const VIEW = ['OWNER', 'MILL_MANAGER', 'MAINTENANCE'];
const WORK = ['OWNER', 'MILL_MANAGER', 'MAINTENANCE'];
const PROD_VIEW = ['OWNER', 'MILL_MANAGER', 'PRODUCTION_MANAGER', 'QC_MANAGER', 'STORE_MANAGER', 'MAINTENANCE'];
const PROD_WORK = ['OWNER', 'MILL_MANAGER', 'PRODUCTION_MANAGER', 'MAINTENANCE'];
const APPROVE = ['OWNER', 'MILL_MANAGER'];
const KINDS = ['PRECLEANER', 'DESTONER', 'HUSKER', 'SEPARATOR', 'WHITENER', 'POLISHER', 'GRADER', 'SORTER', 'DRYER', 'BOILER', 'PARBOILING', 'ELEVATOR', 'CONVEYOR', 'GENERATOR', 'WEIGHBRIDGE', 'COMPRESSOR', 'OTHER'];
const istDay = (n = 0) => new Date(Date.now() + 5.5 * 3600e3 + n * 864e5).toISOString().slice(0, 10);
const daysBetween = (a, b) => Math.round((Date.parse(b) - Date.parse(a)) / 864e5);

export function seedMaintenance(mill) {
  const at = (h) => new Date(Date.now() - h * 3600e3).toISOString();
  const mk = (code, name, kind, line, hours) => ({ id: randomUUID(), code, name, kind, line, installedOn: null, status: 'ACTIVE', readings: hours == null ? [] : [{ hours, at: at(2) }] });
  mill.machines = [mk('HUSK-1', 'Husker 1', 'HUSKER', 'Line 1', 1888), mk('HUSK-2', 'Husker 2', 'HUSKER', 'Line 2', 950), mk('WHIT-1', 'Whitener 1', 'WHITENER', 'Line 1', 2210),
    mk('SORT-1', 'Colour sorter 1', 'SORTER', 'Line 1', 1630), mk('BOIL-1', 'Boiler 1', 'BOILER', null, null), mk('WB-1M', 'Weighbridge 1', 'WEIGHBRIDGE', null, null)];
  const m = (code) => mill.machines.find((x) => x.code === code).id;
  const task = (code, title, days, hours, statutory, done) => ({ id: randomUUID(), machineId: m(code), title, intervalDays: days, intervalHours: hours, statutory, active: true, done: done ? [done] : [] });
  mill.maintTasks = [
    task('HUSK-1', 'Change husker rubber rolls', null, 400, false, { doneOn: istDay(-12), meterHours: 1520, doneBy: 'yadagiri', certificateNo: null, certificateValidTo: null }),
    task('HUSK-2', 'Change husker rubber rolls', null, 400, false, { doneOn: istDay(-3), meterHours: 900, doneBy: 'yadagiri', certificateNo: null, certificateValidTo: null }),
    task('WHIT-1', 'Replace whitener stones and screens', 60, null, false, { doneOn: istDay(-64), meterHours: null, doneBy: 'yadagiri', certificateNo: null, certificateValidTo: null }),
    task('SORT-1', 'Calibrate sorter ejectors and clean cameras', 7, null, false, { doneOn: istDay(-2), meterHours: null, doneBy: 'yadagiri', certificateNo: null, certificateValidTo: null }),
    task('BOIL-1', 'Boiler inspection (IBR)', null, null, true, { doneOn: istDay(-361), meterHours: null, doneBy: 'owner', certificateNo: 'IBR/TS/2025/0932', certificateValidTo: istDay(4) }),
    task('WB-1M', 'Legal Metrology stamping', null, null, true, { doneOn: istDay(-240), meterHours: null, doneBy: 'owner', certificateNo: 'LM/NLG/2026/4471', certificateValidTo: istDay(125) }),
  ];
  mill.breakdowns = [{ id: randomUUID(), machineId: m('HUSK-2'), severity: 'STOPPED', description: 'Rolls slipping, husking poor', startedAt: at(24 * 6 + 5), reportedBy: 'srinu',
    endedAt: at(24 * 6 + 2), action: 'Replaced both rubber rolls and set the gap', cause: 'Rolls worn early: paddy too dry', costInr: 18500, closedBy: 'yadagiri', downtimeMinutes: 180 }];
}

function position(t, meter) {
  const today = istDay();
  const last = t.done[t.done.length - 1];
  const byDate = (due) => (due <= today ? 'OVERDUE' : daysBetween(today, due) <= 7 ? 'DUE_SOON' : 'OK');
  if (t.statutory) return last?.certificateValidTo ? { dueOn: last.certificateValidTo, dueAtHours: null, status: byDate(last.certificateValidTo) } : { dueOn: today, dueAtHours: null, status: 'OVERDUE' };
  if (t.intervalDays != null) { if (!last) return { dueOn: today, dueAtHours: null, status: 'OVERDUE' }; const due = new Date(Date.parse(last.doneOn) + t.intervalDays * 864e5).toISOString().slice(0, 10); return { dueOn: due, dueAtHours: null, status: byDate(due) }; }
  if (!last || last.meterHours == null) return { dueOn: null, dueAtHours: meter, status: 'OVERDUE' };
  const due = last.meterHours + t.intervalHours, soon = due - t.intervalHours / 10;
  return { dueOn: null, dueAtHours: due, status: meter == null ? 'OK' : meter >= due ? 'OVERDUE' : meter >= soon ? 'DUE_SOON' : 'OK' };
}

const meterOf = (mc) => (mc.readings.length ? mc.readings[mc.readings.length - 1].hours : null);

export function maintTasks(mill) {
  const order = { OVERDUE: 0, DUE_SOON: 1, OK: 2 };
  return mill.maintTasks.filter((t) => t.active).map((t) => { const mc = mill.machines.find((x) => x.id === t.machineId); if (mc.status !== 'ACTIVE') return null;
    const last = t.done[t.done.length - 1], p = position(t, meterOf(mc));
    return { id: t.id, machineId: mc.id, machineCode: mc.code, machineName: mc.name, title: t.title, intervalDays: t.intervalDays, intervalHours: t.intervalHours, statutory: t.statutory,
      lastDoneOn: last?.doneOn ?? null, lastDoneBy: last?.doneBy ?? null, certificateNo: last?.certificateNo ?? null, ...p, meterHours: meterOf(mc) };
  }).filter(Boolean).sort((a, b) => order[a.status] - order[b.status] || Number(b.statutory) - Number(a.statutory) || a.machineCode.localeCompare(b.machineCode));
}

export function maintenanceRoute({ p, m, url, body, ctx, mill, rule, need, Problem }) {
  let r;
  const machine = (id) => { const x = mill.machines.find((y) => y.id === id); if (!x) throw new Problem(404, `Machine ${id} not found`); return x; };
  if ((r = p.match(/^\/api\/v1\/maintenance\/plants\/([^/]+)\/machines$/)) && m === 'GET') {
    need(ctx, PROD_VIEW); const tasks = maintTasks(mill);
    return mill.machines.map((mc) => { const open = mill.breakdowns.find((b) => b.machineId === mc.id && !b.endedAt); const mine = tasks.filter((t) => t.machineId === mc.id);
      return { id: mc.id, code: mc.code, name: mc.name, kind: mc.kind, line: mc.line, installedOn: mc.installedOn, status: mc.status, meterHours: meterOf(mc), meterReadAt: mc.readings.at(-1)?.at ?? null,
        openBreakdownId: open?.id ?? null, openSeverity: open?.severity ?? null, openSince: open?.startedAt ?? null, openDescription: open?.description ?? null,
        overdue: mine.filter((t) => t.status === 'OVERDUE').length, dueSoon: mine.filter((t) => t.status === 'DUE_SOON').length }; });
  }
  if (p === '/api/v1/maintenance/machines' && m === 'POST') {
    need(ctx, APPROVE); const code = String(body.code ?? '').trim().toUpperCase().replace(/\s+/g, '-');
    rule(/^[A-Z0-9][A-Z0-9-]{0,23}$/.test(code), 'Machine code: letters, digits and dashes, for example HUSK-1'); rule(body.name?.trim(), 'Give the machine a name');
    const kind = String(body.kind ?? '').toUpperCase(); rule(KINDS.includes(kind), `Unknown machine kind ${body.kind}`);
    rule(!mill.machines.some((x) => x.code === code), `Machine ${code} already exists`);
    const mc = { id: randomUUID(), code, name: body.name.trim(), kind, line: body.line?.trim() || null, installedOn: body.installedOn || null, status: 'ACTIVE', readings: [] };
    mill.machines.push(mc); return { id: mc.id, code };
  }
  if ((r = p.match(/^\/api\/v1\/maintenance\/machines\/([^/]+)\/readings$/)) && m === 'POST') {
    need(ctx, PROD_WORK); const mc = machine(r[1]); rule(mc.status === 'ACTIVE', `Machine ${mc.code} is retired`);
    const h = Number(body.hours), prev = meterOf(mc); rule(h >= 0, 'The hour meter reading must be zero or more');
    rule(prev == null || h >= prev, `The hour meter cannot go back: last reading ${prev} h, now ${h} h`); mc.readings.push({ hours: h, at: new Date().toISOString() }); return { machineId: mc.id, hours: h };
  }
  if ((r = p.match(/^\/api\/v1\/maintenance\/machines\/([^/]+)\/tasks$/)) && m === 'POST') {
    need(ctx, APPROVE); const mc = machine(r[1]); rule(body.title?.trim(), "Give the task, for example 'Change husker rubber rolls'");
    const ways = (body.intervalDays != null ? 1 : 0) + (body.intervalHours != null ? 1 : 0);
    if (body.statutory) rule(ways === 0, 'A statutory task falls due when its certificate expires; give no interval'); else rule(ways === 1, 'Give the interval in days or in running hours (one of them)');
    const t = { id: randomUUID(), machineId: mc.id, title: body.title.trim(), intervalDays: body.intervalDays ?? null, intervalHours: body.intervalHours ?? null, statutory: !!body.statutory, active: true, done: [] };
    mill.maintTasks.push(t); return { id: t.id };
  }
  if ((r = p.match(/^\/api\/v1\/maintenance\/plants\/([^/]+)\/tasks$/)) && m === 'GET') { need(ctx, VIEW); return maintTasks(mill); }
  if ((r = p.match(/^\/api\/v1\/maintenance\/tasks\/([^/]+)\/done$/)) && m === 'POST') {
    need(ctx, WORK); const t = mill.maintTasks.find((x) => x.id === r[1]); if (!t) throw new Problem(404, `Task ${r[1]} not found`);
    const on = body.doneOn || istDay(); rule(on <= istDay(), 'Work cannot be recorded for a future date');
    if (t.statutory) { rule(body.certificateNo?.trim(), 'Statutory work needs the certificate number (boiler inspection, Legal Metrology stamping)');
      rule(body.certificateValidTo && body.certificateValidTo > on, 'Give the date the new certificate is valid to, after the date of the work'); }
    if (t.intervalHours != null) rule(body.meterHours != null, 'Give the hour meter reading when the work was done');
    const mc = machine(t.machineId);
    if (body.meterHours != null) { const prev = meterOf(mc); rule(prev == null || body.meterHours >= prev, `The hour meter cannot go back: last reading ${prev} h, now ${body.meterHours} h`);
      if (prev == null || body.meterHours > prev) mc.readings.push({ hours: body.meterHours, at: new Date().toISOString() }); }
    t.done.push({ doneOn: on, meterHours: body.meterHours ?? null, doneBy: ctx.user, certificateNo: t.statutory ? body.certificateNo.trim() : null, certificateValidTo: t.statutory ? body.certificateValidTo : null, notes: body.notes ?? null, costInr: body.costInr ?? null });
    return { taskId: t.id, doneOn: on };
  }
  if (p === '/api/v1/maintenance/breakdowns' && m === 'POST') {
    need(ctx, PROD_WORK); const mc = machine(body.machineId); const sev = String(body.severity ?? '').toUpperCase();
    rule(['STOPPED', 'DEGRADED'].includes(sev), 'Say whether the machine has STOPPED or is running DEGRADED'); rule((body.description ?? '').trim().length >= 5, 'Describe what is wrong (at least 5 characters)');
    rule(!mill.breakdowns.some((b) => b.machineId === mc.id && !b.endedAt), `${mc.code} already has an open breakdown; add to that one`);
    const b = { id: randomUUID(), machineId: mc.id, severity: sev, description: body.description.trim(), startedAt: body.startedAt || new Date().toISOString(), reportedBy: ctx.user,
      endedAt: null, action: null, cause: null, costInr: null, closedBy: null, downtimeMinutes: null };
    mill.breakdowns.push(b); return { id: b.id };
  }
  if ((r = p.match(/^\/api\/v1\/maintenance\/breakdowns\/([^/]+)\/close$/)) && m === 'POST') {
    need(ctx, WORK); const b = mill.breakdowns.find((x) => x.id === r[1]); if (!b) throw new Problem(404, `Breakdown ${r[1]} not found`);
    rule(!b.endedAt, 'This breakdown is already closed'); rule((body.action ?? '').trim().length >= 10, 'Say what was done to fix it (at least 10 characters)');
    const ended = body.endedAt || new Date().toISOString(); rule(ended >= b.startedAt, 'The machine cannot be running again before it stopped');
    Object.assign(b, { endedAt: ended, action: body.action.trim(), cause: body.cause?.trim() || null, costInr: body.costInr ?? null, closedBy: ctx.user,
      downtimeMinutes: Math.floor((Date.parse(ended) - Date.parse(b.startedAt)) / 60000) });
    return { id: b.id, downtimeMinutes: b.downtimeMinutes };
  }
  if ((r = p.match(/^\/api\/v1\/maintenance\/plants\/([^/]+)\/breakdowns$/)) && m === 'GET') {
    need(ctx, PROD_VIEW); const from = url.searchParams.get('from'), to = url.searchParams.get('to'); rule(from && to && from <= to, 'Choose a period: from date on or before to date');
    const start = Date.parse(from + 'T00:00:00+05:30'), end = Math.min(Date.parse(to + 'T00:00:00+05:30') + 864e5, Date.now()), periodH = (end - start) / 36e5;
    const list = mill.breakdowns.filter((b) => { const s = Date.parse(b.startedAt); return s >= start && s < Date.parse(to + 'T00:00:00+05:30') + 864e5; }).sort((a, b) => b.startedAt.localeCompare(a.startedAt))
      .map((b) => { const mc = machine(b.machineId); return { ...b, machineCode: mc.code, machineName: mc.name, line: mc.line }; });
    const reliability = mill.machines.filter((mc) => mc.status === 'ACTIVE').map((mc) => {
      const mine = mill.breakdowns.filter((b) => b.machineId === mc.id && b.severity === 'STOPPED' && Date.parse(b.startedAt) < end && (b.endedAt ? Date.parse(b.endedAt) : Date.now()) > start);
      const down = mine.reduce((s, b) => s + Math.max(0, (Math.min(b.endedAt ? Date.parse(b.endedAt) : Date.now(), end) - Math.max(Date.parse(b.startedAt), start)) / 6e4), 0);
      const dh = Math.round((down / 60) * 100) / 100, up = Math.max(0, periodH - dh);
      return { machineId: mc.id, machineCode: mc.code, machineName: mc.name, failures: mine.length, downtimeHours: dh, mtbfHours: mine.length ? Math.round((up / mine.length) * 100) / 100 : null,
        mttrHours: mine.length ? Math.round((dh / mine.length) * 100) / 100 : null, availabilityPct: periodH > 0 ? Math.round((up * 10000) / periodH) / 100 : null };
    }).sort((a, b) => (a.availabilityPct ?? 101) - (b.availabilityPct ?? 101));
    return { breakdowns: list, reliability, periodHours: Math.round(periodH * 100) / 100 };
  }
  return undefined;
}
