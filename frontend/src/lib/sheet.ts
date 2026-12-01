// Reads the first sheet of an .xlsx workbook, or a .csv file, into rows keyed by the header row. No third-party code:
// an .xlsx is a zip of XML files, unpacked with the browser's own DecompressionStream.
export interface Sheet { headers: string[]; rows: Record<string, string>[] }

/** Header text to a field key: "Daily rate (₹)" -> "daily_rate". */
export const key = (h: string) => h.trim().toLowerCase().replace(/\(.*?\)/g, '').trim().replace(/[^a-z0-9]+/g, '_').replace(/^_|_$/g, '');

function toSheet(table: string[][]): Sheet {
  const [head = [], ...body] = table;
  const headers = head.map(key);
  const rows = body.filter((r) => r.some((c) => c && c.trim())).map((r) => Object.fromEntries(headers.map((h, i) => [h, (r[i] ?? '').trim()]).filter(([h]) => h)));
  return { headers: headers.filter(Boolean), rows };
}

export function parseCsv(text: string): Sheet {
  const t = text.replace(/^\uFEFF/, '');
  const table: string[][] = []; let row: string[] = []; let cell = ''; let q = false;
  for (let i = 0; i < t.length; i++) {
    const ch = t[i];
    if (q) { if (ch === '"' && t[i + 1] === '"') { cell += '"'; i++; } else if (ch === '"') q = false; else cell += ch; continue; }
    if (ch === '"') q = true;
    else if (ch === ',') { row.push(cell); cell = ''; }
    else if (ch === '\n' || ch === '\r') { if (ch === '\r' && t[i + 1] === '\n') i++; row.push(cell); table.push(row); row = []; cell = ''; }
    else cell += ch;
  }
  if (cell || row.length) { row.push(cell); table.push(row); }
  return toSheet(table);
}

const unescapeXml = (s: string) => s.replace(/&lt;/g, '<').replace(/&gt;/g, '>').replace(/&quot;/g, '"').replace(/&apos;/g, "'").replace(/&#(\d+);/g, (_, d) => String.fromCodePoint(Number(d))).replace(/&amp;/g, '&');
const texts = (xml: string) => [...xml.matchAll(/<t(?:\s[^>]*)?>([\s\S]*?)<\/t>/g)].map((m) => unescapeXml(m[1])).join('');
const colIndex = (ref: string) => [...ref.replace(/\d+$/, '')].reduce((n, c) => n * 26 + (c.charCodeAt(0) - 64), 0) - 1;

async function unzip(buf: ArrayBuffer): Promise<Map<string, string>> {
  const v = new DataView(buf), out = new Map<string, string>(), dec = new TextDecoder();
  let eocd = -1;
  for (let i = buf.byteLength - 22; i >= Math.max(0, buf.byteLength - 65557); i--) if (v.getUint32(i, true) === 0x06054b50) { eocd = i; break; }
  if (eocd < 0) throw new Error('This file is not an Excel workbook (.xlsx)');
  let p = v.getUint32(eocd + 16, true);
  const n = v.getUint16(eocd + 10, true);
  for (let e = 0; e < n; e++) {
    const method = v.getUint16(p + 10, true), size = v.getUint32(p + 20, true), nameLen = v.getUint16(p + 28, true);
    const extraLen = v.getUint16(p + 30, true), commentLen = v.getUint16(p + 32, true), local = v.getUint32(p + 42, true);
    const name = dec.decode(new Uint8Array(buf, p + 46, nameLen));
    p += 46 + nameLen + extraLen + commentLen;
    if (!/\.(xml|rels)$/.test(name)) continue;
    const start = local + 30 + v.getUint16(local + 26, true) + v.getUint16(local + 28, true);
    const data = new Uint8Array(buf, start, size);
    if (method === 0) out.set(name, dec.decode(data));
    else if (method === 8) {
      const raw = new ReadableStream<Uint8Array>({ start(c) { c.enqueue(data); c.close(); } });
      out.set(name, await new Response(raw.pipeThrough(new DecompressionStream('deflate-raw') as unknown as TransformStream<Uint8Array, Uint8Array>)).text());
    }
  }
  return out;
}

export async function parseXlsx(buf: ArrayBuffer): Promise<Sheet> {
  const files = await unzip(buf);
  const shared = [...(files.get('xl/sharedStrings.xml') ?? '').matchAll(/<si>([\s\S]*?)<\/si>/g)].map((m) => texts(m[1]));
  // The first sheet in the workbook's order, found through the workbook's relationships (relative or absolute paths).
  const firstId = /<sheet\b[^>]*\br:id="([^"]+)"/.exec(files.get('xl/workbook.xml') ?? '')?.[1];
  const rel = [...(files.get('xl/_rels/workbook.xml.rels') ?? '').matchAll(/<Relationship\b[^>]*>/g)].map((m) => m[0]).find((r) => r.includes(`Id="${firstId}"`));
  const target = rel ? /Target="([^"]+)"/.exec(rel)?.[1] ?? '' : '';
  const path = target.startsWith('/') ? target.slice(1) : 'xl/' + target;
  const xml = files.get(path) ?? files.get('xl/worksheets/sheet1.xml');
  if (!xml) throw new Error('The workbook has no sheet to read');
  const table: string[][] = [];
  for (const r of xml.matchAll(/<row\b[^>]*>([\s\S]*?)<\/row>/g)) {
    const row: string[] = [];
    for (const c of r[1].matchAll(/<c\b([^>]*?)(?:\/>|>([\s\S]*?)<\/c>)/g)) {
      const attrs = c[1], inner = c[2] ?? '';
      const ref = /\br="([A-Z]+\d+)"/.exec(attrs)?.[1], type = /\bt="([^"]+)"/.exec(attrs)?.[1];
      const value = /<v>([\s\S]*?)<\/v>/.exec(inner)?.[1];
      let text = '';
      if (type === 's') text = shared[Number(value)] ?? '';
      else if (type === 'inlineStr') text = texts(inner);
      else if (type === 'b') text = value === '1' ? 'TRUE' : 'FALSE';
      else text = value != null ? unescapeXml(value) : '';
      row[ref ? colIndex(ref) : row.length] = text;
    }
    table.push(Array.from(row, (x) => x ?? ''));
  }
  return toSheet(table);
}

export async function readSpreadsheet(file: File): Promise<Sheet> {
  if (/\.csv$/i.test(file.name)) return parseCsv(await file.text());
  if (/\.xlsx$/i.test(file.name)) return parseXlsx(await file.arrayBuffer());
  throw new Error('Choose an Excel workbook (.xlsx) or a CSV file');
}
