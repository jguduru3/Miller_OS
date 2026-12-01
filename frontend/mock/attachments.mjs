// Attachment records for the mock API (same contract and rules as AttachmentService): files stay on the device.
import { randomUUID } from 'node:crypto';
const TYPES = ['GATE_TOKEN', 'PURCHASE_BILL', 'INVOICE', 'MACHINE', 'CMR_ACK', 'PARTY', 'WORKER', 'OTHER'];
const MIME = ['image/jpeg', 'image/png', 'image/webp', 'application/pdf'];

export function attachmentsRoute({ p, m, url, body, ctx, mill, rule }) {
  mill.attachments ??= [];
  let r;
  if (p === '/api/v1/attachments' && m === 'GET') {
    const type = (url.searchParams.get('recordType') ?? '').toUpperCase(), id = url.searchParams.get('recordId');
    return mill.attachments.filter((a) => a.record_type === type && a.record_id === id);
  }
  if (p === '/api/v1/attachments/expiring' && m === 'GET') {
    const until = new Date(Date.now() + 5.5 * 3600e3 + Number(url.searchParams.get('days') ?? 30) * 864e5).toISOString().slice(0, 10);
    return mill.attachments.filter((a) => !a.removed_at && a.valid_until && a.valid_until <= until);
  }
  if (p === '/api/v1/attachments' && m === 'POST') {
    const type = (body.recordType ?? '').toUpperCase();
    rule(TYPES.includes(type), 'Attach to a gate entry, purchase bill, invoice, machine, CMR acknowledgement, party, worker or other record');
    rule(body.recordId, 'Choose the record to attach to');
    rule((body.title ?? '').trim().length >= 2, 'Give the attachment a title, for example Boiler IBR certificate');
    rule(MIME.includes(body.mimeType), 'Attach a photo (JPEG, PNG, WebP) or a PDF');
    rule(body.sizeBytes > 0 && body.sizeBytes <= 20e6, 'A file is at most 20 MB');
    const sha = (body.sha256 ?? '').toLowerCase(); rule(/^[0-9a-f]{64}$/.test(sha), "The file's fingerprint (SHA-256) is missing");
    rule(/^[A-Za-z0-9-]{8,64}$/.test(body.deviceId ?? ''), 'The device that holds the file is not identified');
    rule(!mill.attachments.some((a) => a.record_type === type && a.record_id === String(body.recordId) && a.sha256 === sha && !a.removed_at), 'This file is already attached to this record');
    const a = { id: randomUUID(), record_type: type, record_id: String(body.recordId), title: body.title.trim(), file_name: body.fileName ?? 'file', mime_type: body.mimeType,
      size_bytes: body.sizeBytes, sha256: sha, doc_no: body.docNo || null, doc_date: body.docDate || null, valid_until: body.validUntil || null, amount_inr: body.amountInr ?? null,
      note: body.note || null, stored_on: 'DEVICE', device_id: body.deviceId, device_label: body.deviceLabel || null, created_by: ctx.user, created_at: new Date().toISOString(),
      removed_at: null, removed_by: null, removed_reason: null };
    mill.attachments.push(a);
    mill.audit?.(ctx.user, 'attachment.add', `${type} ${a.record_id}`, null, `${a.title} · ${sha.slice(0, 12)}`, null);
    return { id: a.id, sha256: sha };
  }
  if ((r = p.match(/^\/api\/v1\/attachments\/([^/]+)\/remove$/)) && m === 'POST') {
    const a = mill.attachments.find((x) => x.id === r[1]); rule(a, 'No such attachment');
    rule((body.reason ?? '').trim().length >= 5, 'Give the reason for removing it (at least 5 characters)');
    rule(!a.removed_at, 'This attachment was already removed');
    Object.assign(a, { removed_at: new Date().toISOString(), removed_by: ctx.user, removed_reason: body.reason.trim() });
    return null;
  }
  return undefined;
}
