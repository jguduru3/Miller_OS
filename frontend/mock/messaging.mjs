// WhatsApp/SMS settings and sending for the mock API (same contract and rules as MessagingService). The mock has no
// internet: a send is simulated (SENT with a pretend message id; a key containing "fail" simulates the provider refusing).
const recip = (raw) => { const out = []; for (const r of raw ?? []) { let d = String(r).replace(/[\s()+-]/g, ''); if (/^0?[6-9]\d{9}$/.test(d)) d = '91' + d.slice(-10);
  if (!/^91[6-9]\d{9}$/.test(d)) throw new Error(`'${r}' is not an Indian mobile number`); if (!out.includes(d)) out.push(d); } return out; };

export function messagingRoute({ p, m, body, ctx, mill, rule, need, dailyText }) {
  if (!p.startsWith('/api/v1/messaging')) return undefined;
  mill.messageLog ??= [];
  const view = () => { const c = mill.messaging; return { serverCanKeepKeys: true, ...(c ? { provider: c.provider, enabled: c.enabled, senderId: c.senderId, template: c.template, language: c.language,
    recipients: c.recipients, dailyAt: c.dailyAt, keySet: !!c.key, keyHint: c.key ? c.key.slice(-4) : null, updatedBy: c.updatedBy } : {}) }; };
  const send = (kind, text) => { const c = mill.messaging; rule(c, 'Set up messaging first'); rule(c.key, 'Enter the API key first');
    return c.recipients.map((to) => { const failed = c.key.includes('fail'), row = { kind, provider: c.provider, recipient: to, status: failed ? 'FAILED' : 'SENT', http_status: failed ? 401 : 200,
      provider_ref: failed ? null : 'wamid.mock' + Math.floor(Math.random() * 1e6), error: failed ? '{"error":"Authentication failure"}' : null, text_sent: text.replace(/\s*\n+\s*/g, ' | ').slice(0, 1000), sent_by: ctx.user, sent_at: new Date().toISOString() };
      mill.messageLog.unshift(row); return { to, status: row.status, httpStatus: row.http_status, error: row.error }; }); };
  if (p === '/api/v1/messaging/config' && m === 'GET') return view();
  if (p === '/api/v1/messaging/log' && m === 'GET') return mill.messageLog.slice(0, 100);
  if (p === '/api/v1/messaging/config' && m === 'PUT') {
    need(ctx, ['OWNER']);
    const provider = (body.provider ?? '').toUpperCase(); rule(['WHATSAPP_CLOUD', 'MSG91'].includes(provider), 'Provider is WHATSAPP_CLOUD (Meta) or MSG91 (SMS)');
    let to; try { to = recip(body.recipients); } catch (e) { rule(false, e.message); }
    rule(to.length > 0, 'Add at least one mobile number to send to');
    rule((body.template ?? '').trim(), provider === 'MSG91' ? 'Give the DLT template ID from MSG91' : 'Give the name of your WhatsApp template approved by Meta');
    rule(provider !== 'WHATSAPP_CLOUD' || /^\d{6,20}$/.test((body.senderId ?? '').trim()), "Give the WhatsApp phone number ID (digits, from Meta's WhatsApp Manager)");
    const key = (body.apiKey ?? '').trim() || mill.messaging?.key || null;
    rule(!body.enabled || key, 'Enter the API key before turning sending on');
    mill.messaging = { provider, enabled: !!body.enabled, senderId: (body.senderId ?? '').trim() || null, template: body.template.trim(), language: body.language || 'en', recipients: to,
      dailyAt: body.dailyAt || '20:00', key, updatedBy: ctx.user };
    mill.audit?.(ctx.user, 'messaging.settings', provider, null, `${body.enabled ? 'on' : 'off'} · ${to.length} numbers${body.apiKey ? ' · new API key' : ''}`, null);
    return view();
  }
  if (p === '/api/v1/messaging/test' && m === 'POST') { need(ctx, ['OWNER']); return send('TEST', `MillOS test message for ${mill.name}`); }
  if (/^\/api\/v1\/messaging\/plants\/[^/]+\/daily$/.test(p) && m === 'POST') return send('DAILY', dailyText(mill));
  return undefined;
}
