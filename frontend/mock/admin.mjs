// Users, mill settings and parties for the mock API, same rules as the Spring API. Once a mill keeps users, sign-in
// roles come from this list (see directoryRoles), so the browser run can check that switching someone off works at once.
import { randomUUID } from 'node:crypto';

const ASSIGNABLE = ['OWNER', 'MILL_MANAGER', 'GATE_WATCHMAN', 'WEIGHBRIDGE_OPERATOR', 'QC_MANAGER', 'PURCHASE_MANAGER', 'PRODUCTION_MANAGER', 'STORE_MANAGER', 'SALES', 'ACCOUNTANT', 'CA', 'MAINTENANCE'];
const KINDS = ['FARMER', 'BROKER', 'TRADER', 'SUPPLIER', 'TRANSPORTER', 'AGENCY'];
const SETTINGS = [
  ['purchase', 'moistureStandardPct', 'NUMBER', 10, 25, 17, 'Moisture standard (%) before deduction', false],
  ['purchase', 'moistureRejectPct', 'NUMBER', 12, 30, 21, 'Moisture at which paddy is rejected (%)', false],
  ['purchase', 'foreignMatterStandardPct', 'NUMBER', 0, 5, 1, 'Foreign matter standard (%) before deduction', false],
  ['purchase', 'bagWeightKg', 'NUMBER', 0, 2, 0.65, 'Empty bag weight (kg)', false],
  ['purchase', 'hamaliPerBag', 'NUMBER', 0, 50, 6, 'Hamali per bag (₹)', false],
  ['purchase', 'hamaliBorneBy', 'CHOICE', ['MILL', 'SELLER'], null, 'MILL', 'Who bears hamali', false],
  ['purchase', 'brokerCommissionPct', 'NUMBER', 0, 5, 2.5, 'Broker commission (%)', false],
  ['weighbridge', 'requireSignedReadings', 'BOOLEAN', null, null, true, 'Accept only signed weighbridge readings', true],
  ['weighbridge', 'maxReadingAgeSeconds', 'NUMBER', 60, 3600, 900, 'Oldest weighbridge reading accepted (seconds)', true],
  ['production', 'massBalanceTolerancePct', 'NUMBER', 0.1, 5, 1.0, 'Mass balance tolerance when closing a lot (%)', true],
  ['inventory', 'countApprovalPct', 'NUMBER', 0, 10, 0.5, 'Stock count variance needing approval (%)', true],
  ['accounts', 'paymentApprovalInr', 'NUMBER', 0, 10000000, 100000, 'Payments above this need approval (₹)', true],
  ['compliance', 'mode', 'CHOICE', ['MANUAL', 'TEST', 'LIVE'], null, 'MANUAL', 'E-way bill and e-invoice mode', true],
  ['energy', 'gridRatePerKwh', 'NUMBER', 0, 30, 7.5, 'Grid energy charge (₹ per kWh)', false],
  ['energy', 'demandChargePerKvaMonth', 'NUMBER', 0, 2000, 475, 'Demand charge (₹ per kVA per month)', false],
  ['energy', 'contractDemandKva', 'NUMBER', 0, 10000, 0, 'Contract demand (kVA)', false],
  ['energy', 'dieselPricePerLitre', 'NUMBER', 50, 200, 92, 'Diesel price (₹ per litre)', false],
  ['energy', 'targetKwhPerMt', 'NUMBER', 10, 150, 45, 'Target energy use (kWh per tonne of paddy)', false],
  ['labour', 'minimumWagePerDay', 'NUMBER', 0, 5000, 0, 'Minimum wage per day (₹; 0 = not set)', true],
  ['labour', 'pfApplies', 'BOOLEAN', null, null, false, 'Deduct Provident Fund (PF)', true],
  ['labour', 'pfEmployeePct', 'NUMBER', 0, 12, 12, 'PF: employee share (%)', true],
  ['labour', 'pfEmployerPct', 'NUMBER', 0, 13, 12, 'PF: employer share (%)', true],
  ['labour', 'pfWageCeilingMonthly', 'NUMBER', 0, 100000, 15000, 'PF: wage ceiling per month (₹)', true],
  ['labour', 'esiApplies', 'BOOLEAN', null, null, false, "Deduct Employees' State Insurance (ESI)", true],
  ['labour', 'esiEmployeePct', 'NUMBER', 0, 5, 0.75, 'ESI: employee share (%)', true],
  ['labour', 'esiEmployerPct', 'NUMBER', 0, 10, 3.25, 'ESI: employer share (%)', true],
  ['labour', 'esiWageLimitMonthly', 'NUMBER', 0, 100000, 21000, 'ESI: covers wages up to (₹ per month)', true],
  ['bank', 'stockMarginPct', 'NUMBER', 0, 75, 25, 'Bank margin on stock (%)', true],
  ['bank', 'receivablesMarginPct', 'NUMBER', 0, 75, 40, 'Bank margin on receivables (%)', true],
  ['bank', 'receivableMaxAgeDays', 'NUMBER', 30, 180, 90, 'Receivables counted for drawing power: up to (days old)', true],
  ['bank', 'sanctionedLimitInr', 'NUMBER', 0, 10000000000, 0, 'Sanctioned cash-credit limit (₹; 0 = not set)', true],
].map((a) => a[2] === 'CHOICE' ? { group: a[0], key: a[1], type: a[2], choices: a[3], min: null, max: null, default: a[5], label: a[6], sensitive: a[7] }
  : { group: a[0], key: a[1], type: a[2], choices: [], min: a[3], max: a[4], default: a[5], label: a[6], sensitive: a[7] });

export function seedAdmin(mill) {
  mill.users = []; mill.settings = {};
  mill.parties = [...(mill.farmers ?? [])].map((name) => ({ id: randomUUID(), kind: 'FARMER', name, phone: null, pan: null, gstin: null, address: null, active: true, createdAt: new Date().toISOString() }));
}

/** Roles for a signed-in subject: from the mill's list once it keeps users, otherwise from the token. */
export function directoryRoles(mill, subject, tokenRoles) {
  if (!mill.users?.length) return tokenRoles;
  const u = mill.users.find((x) => x.subject === subject || (x.subject.startsWith('invite:') && x.email === subject));
  if (!u) return [];
  if (u.subject.startsWith('invite:')) { u.subject = subject; }
  if (!u.active) return [];
  u.lastSeenAt = new Date().toISOString();
  return [...u.roles];
}

export function adminRoute({ p, m, url, body, ctx, mill, rule, need, Problem }) {
  let r;
  const OWNER = ['OWNER'];
  const otherOwners = (id) => mill.users.filter((u) => u.id !== id && u.active && u.roles.includes('OWNER')).length;
  const keep = (u, staysOwner) => {
    const wasOwner = u.active && u.roles.includes('OWNER');
    rule(!(u.subject === ctx.user && wasOwner && !staysOwner), 'You cannot remove your own owner role or switch yourself off; ask another owner');
    rule(!(wasOwner && !staysOwner && otherOwners(u.id) === 0), 'The mill must keep at least one active owner');
  };
  const roles = (rs) => { rule(Array.isArray(rs) && rs.length, 'Give the user at least one role'); rs.forEach((x) => rule(ASSIGNABLE.includes(x), `'${x}' is not a role a mill can assign`)); return [...new Set(rs)].sort(); };

  if (p === '/api/v1/admin/users' && m === 'GET') {
    need(ctx, OWNER);
    return mill.users.map((u) => ({ id: u.id, displayName: u.displayName, email: u.email, phone: u.phone, active: u.active, invitedBy: u.invitedBy, createdAt: u.createdAt, lastSeenAt: u.lastSeenAt ?? null,
      roles: u.roles, status: !u.active ? 'DISABLED' : u.subject.startsWith('invite:') ? 'INVITED' : 'ACTIVE' }));
  }
  if (p === '/api/v1/admin/users' && m === 'POST') {
    need(ctx, OWNER);
    const email = String(body.email ?? '').trim().toLowerCase();
    rule(/^[a-z0-9._%+-]+@[a-z0-9.-]+\.[a-z]{2,}$/.test(email), `'${body.email ?? ''}' is not an email address`);
    rule(body.displayName?.trim(), "Give the person's name"); const rs = roles(body.roles);
    let phone = null; if (body.phone?.trim()) { phone = body.phone.replace(/[\s-]/g, '').replace(/^(\+91|91|0)(?=\d{10}$)/, ''); rule(/^[6-9]\d{9}$/.test(phone), `'${body.phone.trim()}' is not a 10-digit Indian mobile number`); }
    rule(!mill.users.some((u) => u.email === email), `${email} is already a user of this mill`);
    if (!mill.users.length) mill.users.push({ id: randomUUID(), subject: ctx.user, email: null, phone: null, displayName: ctx.user, active: true, invitedBy: ctx.user, createdAt: new Date().toISOString(), roles: ['OWNER'] });
    const u = { id: randomUUID(), subject: `invite:${email}`, email, phone, displayName: body.displayName.trim(), active: true, invitedBy: ctx.user, createdAt: new Date().toISOString(), roles: rs };
    mill.users.push(u); return { id: u.id, email, status: 'INVITED', roles: rs };
  }
  if ((r = p.match(/^\/api\/v1\/admin\/users\/([^/]+)\/(roles|active)$/)) && m === 'POST') {
    need(ctx, OWNER); const u = mill.users.find((x) => x.id === r[1]); if (!u) throw new Problem(404, `User ${r[1]} not found`);
    if (r[2] === 'roles') { const rs = roles(body.roles); keep(u, u.active && rs.includes('OWNER')); u.roles = rs; return { id: u.id, roles: rs }; }
    if (!body.active) rule((body.reason ?? '').trim().length >= 5, 'Give the reason for switching the user off');
    keep(u, body.active && u.roles.includes('OWNER')); u.active = !!body.active; return { id: u.id, active: u.active };
  }
  if (p === '/api/v1/admin/settings' && m === 'GET') {
    need(ctx, OWNER); return SETTINGS.map((s) => { const v = mill.settings[s.group]?.[s.key]; return { ...s, value: v?.value ?? s.default, ...(v ? { updatedBy: v.by, updatedAt: v.at } : {}) }; });
  }
  if ((r = p.match(/^\/api\/v1\/admin\/settings\/([^/]+)\/([^/]+)$/)) && m === 'POST') {
    need(ctx, OWNER); const s = SETTINGS.find((x) => x.group === r[1] && x.key === r[2]); if (!s) throw new Problem(404, `There is no setting ${r[1]}.${r[2]}`);
    const raw = String(body.value ?? '').trim(); let value;
    if (s.type === 'BOOLEAN') { rule(/^(true|false)$/i.test(raw), `${s.label}: choose yes or no`); value = raw.toLowerCase() === 'true'; }
    else if (s.type === 'CHOICE') { value = raw.toUpperCase(); rule(s.choices.includes(value), `${s.label}: choose one of ${s.choices.join(', ')}`); }
    else { value = Number(raw); rule(raw !== '' && !Number.isNaN(value), `${s.label}: enter a number`); rule(value >= s.min && value <= s.max, `${s.label} must be between ${s.min} and ${s.max}`); }
    if (s.sensitive) rule((body.reason ?? '').trim().length >= 10, `Give the reason for changing "${s.label}" (at least 10 characters)`);
    if (s.group === 'purchase') { const cur = (k, d) => (k === s.key ? value : mill.settings.purchase?.[k]?.value ?? d);
      const std = cur('moistureStandardPct', 17), rej = cur('moistureRejectPct', 21); rule(rej > std, `Moisture reject level (${rej}%) must be above the deduction standard (${std}%)`); }
    const before = mill.settings[s.group]?.[s.key]?.value;
    (mill.settings[s.group] ??= {})[s.key] = { value, by: ctx.user, at: new Date().toISOString() };
    mill.audit?.(ctx.user, `admin.setting.${s.group}.${s.key}`, s.label, before === undefined ? `${s.default} (default)` : String(before), String(value), body.reason?.trim() || null);
    if (s.group === 'compliance') mill.complianceMode = value;
    return { group: s.group, key: s.key, value };
  }
  if (p === '/api/v1/admin/parties' && m === 'GET') {
    need(ctx, ['OWNER', 'MILL_MANAGER', 'PURCHASE_MANAGER', 'ACCOUNTANT', 'CA']); const k = url.searchParams.get('kind');
    return mill.parties.filter((x) => !k || x.kind === k).sort((a, b) => a.kind.localeCompare(b.kind) || a.name.localeCompare(b.name));
  }
  if (p === '/api/v1/admin/parties' && m === 'POST') {
    need(ctx, ['OWNER', 'MILL_MANAGER', 'PURCHASE_MANAGER', 'ACCOUNTANT']);
    rule(KINDS.includes(body.kind), 'Party type must be one of FARMER, BROKER, TRADER, SUPPLIER, TRANSPORTER, AGENCY');
    const name = String(body.name ?? '').trim().replace(/\s+/g, ' '); rule(name.length >= 2, 'Name is required');
    let phone = null; if (body.phone?.trim()) { phone = body.phone.replace(/[\s-]/g, '').replace(/^(\+91|91|0)(?=\d{10}$)/, ''); rule(/^[6-9]\d{9}$/.test(phone), `'${body.phone.trim()}' is not a 10-digit Indian mobile number`); }
    const pan = body.pan?.trim() ? body.pan.trim().toUpperCase() : null; if (pan) rule(/^[A-Z]{5}\d{4}[A-Z]$/.test(pan), 'PAN has 10 characters, for example ABCPK1234F');
    rule(!mill.parties.some((x) => x.kind === body.kind && x.name.toLowerCase() === name.toLowerCase() && x.id !== body.id), `There is already a ${body.kind.toLowerCase()} named ${name}; edit that one instead`);
    const party = { id: body.id ?? randomUUID(), kind: body.kind, name, phone, pan, gstin: null, address: body.address ?? null, active: true, createdAt: new Date().toISOString() };
    mill.parties = mill.parties.filter((x) => x.id !== party.id).concat(party);
    if (party.kind === 'FARMER') mill.farmers?.add(name);
    return { id: party.id, name, kind: party.kind };
  }
  return undefined;
}
