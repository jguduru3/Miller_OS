// Branding and the platform console for the mock API (same contracts as BrandingService and PlatformService).
const TILES = ['paddyMilled', 'headRiceYield', 'brokenInPack', 'packedRice', 'dispatchValue', 'energyIntensity'];
const lin = (c) => { const s = c / 255; return s <= 0.03928 ? s / 12.92 : ((s + 0.055) / 1.055) ** 2.4; };
const contrast = (h) => { const [r, g, b] = [1, 3, 5].map((i) => parseInt(h.slice(i, i + 2), 16)); return 1.05 / (0.2126 * lin(r) + 0.7152 * lin(g) + 0.0722 * lin(b) + 0.05); };

export function platformRoute({ p, m, body, ctx, mill, MILLS, makeMill, seedAll, rule, need }) {
  if (p === '/api/v1/branding') {
    const view = () => ({ millName: mill.name, demo: !!mill.demo, displayName: mill.branding?.displayName ?? null, primaryColor: mill.branding?.primaryColor ?? null,
      dashboardTiles: mill.branding?.dashboardTiles ?? TILES, allTiles: TILES });
    if (m === 'GET') return view();
    if (m === 'PUT') {
      need(ctx, ['OWNER']);
      const name = (body.displayName ?? '').trim().replace(/\s+/g, ' ') || null;
      rule(!name || (name.length >= 2 && name.length <= 40), 'The name on screen is 2 to 40 characters');
      let color = (body.primaryColor ?? '').trim().toLowerCase() || null;
      if (color) { rule(/^#[0-9a-f]{6}$/.test(color), `Colour ${body.primaryColor} is not a colour code like #1c69d4`);
        const r = contrast(color); rule(r >= 4.5, `White text on ${color} is hard to read (contrast ${r.toFixed(1)}:1, needs 4.5:1); choose a darker shade`); }
      const tiles = body.dashboardTiles ?? null;
      if (tiles) { rule(tiles.length > 0, 'Keep at least one dashboard tile'); rule(new Set(tiles).size === tiles.length, 'A dashboard tile is listed twice');
        tiles.forEach((t) => rule(TILES.includes(t), `Unknown dashboard tile ${t}`)); }
      mill.branding = { displayName: name, primaryColor: color, dashboardTiles: tiles };
      mill.audit?.(ctx.user, 'admin.branding', 'Branding', null, `${name} · ${color}`, null);
      return view();
    }
  }
  if (!p.startsWith('/platform/tenants')) return undefined;
  need(ctx, ['PLATFORM_ADMIN']);
  const row = (x) => ({ id: x.tenantId, code: x.code, name: x.name, gstin: x.gstin ?? null, state_code: x.stateCode ?? '36', plan_code: x.plan ?? 'CONTROL', status: x.status ?? 'ACTIVE',
    demo: !!x.demo, created_at: x.createdAt ?? new Date(Date.now() - 90 * 864e5).toISOString(), plants: 1, users: Array.isArray(x.users) ? x.users.filter((u) => u.active !== false).length : 0, owner_email: x.ownerEmail ?? `owner@${x.code.toLowerCase()}.millos.test`,
    owner_signed_in: x.ownerSignedIn ?? true, last_activity: x.lastActivity ?? new Date().toISOString(), gate_entries_30d: x.gate30 ?? x.tokens?.size ?? 0,
    invoices_30d: x.dispatches?.length ?? 0, trial_ends: x.trialEnds ?? null });
  if (p === '/platform/tenants' && m === 'GET') return MILLS.map(row).reverse();
  if (p === '/platform/tenants' && m === 'POST') {
    const code = (body.code ?? '').trim().toUpperCase();
    rule(/^[A-Z0-9]{3,12}$/.test(code), 'Mill code: 3 to 12 letters or digits, for example VEERRM');
    rule(!MILLS.some((x) => x.code === code), `Mill code ${code} is taken`);
    rule((body.name ?? '').trim(), "Give the mill's name");
    const gstin = (body.gstin ?? '').trim().toUpperCase() || null;
    rule(!gstin || /^\d{2}[A-Z]{5}\d{4}[A-Z][1-9A-Z]Z[0-9A-Z]$/.test(gstin), 'GSTIN must be 15 characters, for example 36AABCS1234K1Z5');
    const state = (body.stateCode ?? '').trim() || gstin?.slice(0, 2);
    rule(state && /^\d{2}$/.test(state), 'Give the two-digit GST state code (for example 36 for Telangana)');
    rule(!gstin || gstin.startsWith(state), `The GSTIN belongs to state ${gstin?.slice(0, 2)}, not ${state}`);
    const email = (body.ownerEmail ?? '').trim().toLowerCase();
    rule(/^[^@\s]+@[^@\s]+\.[^@\s]+$/.test(email), "Give the owner's email; they sign in with it");
    rule((body.ownerName ?? '').trim(), "Give the owner's name");
    const trialEnds = new Date(Date.now() + 5.5 * 3600e3 + 14 * 864e5).toISOString().slice(0, 10);
    const x = makeMill(code, body.name.trim(), (body.plantName ?? '').trim() || 'Unit 1', 1000 + MILLS.length * 100);
    Object.assign(x, { gstin, stateCode: state, plan: (body.plan ?? 'START').toUpperCase(), status: 'TRIAL', demo: !!body.demo, ownerEmail: email, ownerSignedIn: false,
      users: 1, createdAt: new Date().toISOString(), lastActivity: null, trialEnds, gate30: 0 });
    seedAll(x);
    x.users = [{ id: x.tenantId + '-owner', subject: 'invite:' + email, email, phone: null, displayName: body.ownerName.trim(), active: true, invitedBy: ctx.user, createdAt: new Date().toISOString(), roles: ['OWNER'] }];
    MILLS.push(x);
    return { tenantId: x.tenantId, code, status: 'TRIAL', trialEnds, demo: !!body.demo };
  }
  const r = p.match(/^\/platform\/tenants\/([^/]+)$/);
  if (r && m === 'PATCH') {
    const x = MILLS.find((y) => y.tenantId === r[1]); rule(x, `No mill ${r[1]}`);
    if (body.plan) { rule(['START', 'CONTROL', 'ENTERPRISE'].includes(body.plan.toUpperCase()), 'Plan is START, CONTROL or ENTERPRISE'); x.plan = body.plan.toUpperCase(); }
    if (body.status) { rule(['TRIAL', 'ACTIVE', 'PAST_DUE', 'SUSPENDED', 'CLOSED'].includes(body.status.toUpperCase()), 'Status is TRIAL, ACTIVE, PAST_DUE, SUSPENDED or CLOSED'); x.status = body.status.toUpperCase(); }
    return { id: x.tenantId, code: x.code, name: x.name, plan_code: x.plan ?? 'CONTROL', status: x.status ?? 'ACTIVE' };
  }
  return undefined;
}
