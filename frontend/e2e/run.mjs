// End-to-end: starts the mock API + Vite, drives a full gate intake in a real browser, takes screenshots.
//   npm run e2e            (needs: npx playwright install chromium — once)
// Against your own running stack instead:  E2E_BASE=http://localhost:5173 npm run e2e
import { spawn } from 'node:child_process';
import { mkdirSync } from 'node:fs';
import { createRequire } from 'node:module';

const { chromium } = createRequire(import.meta.url)('playwright');

const OUT = 'e2e/screens';
mkdirSync(OUT, { recursive: true });
const procs = [];
class RealStackDone extends Error {}
let BASE = process.env.E2E_BASE;
if (!BASE) {
  procs.push(spawn('node', ['mock/server.mjs'], { env: { ...process.env, MOCK_PORT: '8091' }, stdio: 'ignore' }));
  // Run Vite's own script with this Node: 'npx' is npx.cmd on Windows and cannot be spawned without a shell.
  // --bypass-lock: Vite 8 refuses a second dev server per project, but this one (on the mock API) is meant to run
  // beside a developer's own `npm run dev`.
  const vite = spawn(process.execPath, ['node_modules/vite/bin/vite.js', '--port', '5179', '--strictPort', '--bypass-lock'],
    { env: { ...process.env, VITE_API_TARGET: 'http://localhost:8091', VITE_EDGE_URL: 'http://localhost:8091/edge' }, stdio: ['ignore', 'ignore', 'pipe'] });
  let viteErr = ''; vite.stderr.on('data', (d) => { viteErr += d; });
  procs.push(vite);
  BASE = 'http://localhost:5179';
  let up = false;
  for (let i = 0; i < 60 && !up; i++) { try { up = (await fetch(BASE + '/dev/mills')).ok; } catch { /* starting */ } if (!up) await new Promise((r) => setTimeout(r, 500)); }
  if (!up) { procs.forEach((p) => p.kill()); console.error('E2E FAILED: app did not start on ' + BASE + '\n' + viteErr); process.exit(1); }
}
const stopAll = () => procs.forEach((p) => p.kill());
const step = (s) => console.log('  ✓ ' + s);

let failed = false;
const errors = []; // page errors; shared with the catch below, which decides pass or fail
const browser = await chromium.launch();
try {
  const page = await browser.newPage({ viewport: { width: 1440, height: 900 } });
  page.on('pageerror', (e) => errors.push(e.message));

  await page.goto(BASE);
  await page.getByRole('button', { name: 'Continue' }).click();
  await page.getByText('Head rice yield').first().waitFor();
  for (const k of ['Paddy milled', 'Head rice yield', 'Broken in pack', 'Packed rice', 'Dispatch value', 'Energy intensity']) await page.getByText(k).first().waitFor();
  step('owner signs in and sees the six dashboard KPIs');
  await page.screenshot({ path: `${OUT}/01-dashboard.png`, fullPage: true });

  await page.goto(BASE + '/gate');
  await page.getByRole('button', { name: 'New gate entry' }).click();
  const vehicle = `TS 09 E2 ${1000 + Math.floor(Math.random() * 8999)}`;
  await page.getByLabel('Vehicle number').fill(vehicle);
  await page.getByLabel('Driver name').fill('Suresh');
  await page.getByLabel('Driver mobile').fill('9876543210');
  await page.getByLabel('Party (farmer / supplier)').fill('E2E Farmer');
  await page.getByLabel('Bags (declared)').fill('400');
  await page.getByRole('button', { name: 'Create token' }).click();
  await page.getByRole('button', { name: 'Send to quality desk' }).click();
  step(`token opened for ${vehicle} and sent to quality`);

  await page.getByLabel('Moisture %').fill('22');
  await page.getByRole('button', { name: 'Accept' }).click();
  await page.getByText('above the 21% limit').waitFor();
  step('wet load (22% moisture) is refused by the rule');
  await page.getByLabel('Moisture %').fill('17.6');
  await page.getByRole('button', { name: 'Accept' }).click();

  const capture = page.getByRole('button', { name: /Capture gross weight/ });
  await capture.waitFor();
  // A real gateway keeps whatever is on the platform between runs; start from an empty bridge (0 kg cannot be captured).
  await page.getByRole('button', { name: 'Clear platform' }).click();
  await page.waitForFunction(() => [...document.querySelectorAll('button')].some((b) => /Capture gross weight/.test(b.textContent ?? '') && b.disabled), null, { timeout: 15000 }).catch(() => {});
  if (!(await capture.isDisabled())) throw new Error('capture should be locked until a stable reading');
  await page.getByRole('button', { name: 'Drive a vehicle on' }).click();
  await page.getByText('Settling').waitFor({ timeout: 3000 }).catch(() => {});
  await page.screenshot({ path: `${OUT}/02-weighbridge.png` });
  await page.waitForFunction(() => [...document.querySelectorAll('button')].some((b) => /Capture gross weight/.test(b.textContent ?? '') && !b.disabled), null, { timeout: 10000 });
  await capture.click();
  step('gross weight captured only after the indicator settled');

  await page.getByRole('button', { name: 'Unloading complete' }).click();
  await page.getByRole('button', { name: 'Drive a vehicle on' }).click();
  await page.waitForFunction(() => [...document.querySelectorAll('button')].some((b) => /Capture tare weight/.test(b.textContent ?? '') && !b.disabled), null, { timeout: 10000 });
  await page.getByRole('button', { name: /Capture tare weight/ }).click();
  step('unloaded into the silo and tare captured');

  await page.getByLabel('Rate (₹ per quintal)').fill('2320');
  await page.getByRole('button', { name: 'Generate bill' }).click();
  await page.getByText('Net payable to seller').waitFor();
  await page.screenshot({ path: `${OUT}/03-bill.png` });
  step('purchase bill generated with the deduction breakdown');
  await page.getByRole('button', { name: /Issue gate pass/ }).click();
  await page.getByText('Exited').first().waitFor();
  step('gate pass issued; vehicle exited');

  await page.goto(BASE + '/purchase');
  await page.getByText('E2E Farmer').first().waitFor();
  step('bill appears in the purchase register');

  if (process.env.E2E_BASE) {
    // Against a real stack the gate flow above runs on that stack's own demo data. The module screens below use the mock
    // API's demo data (machines, meters, CMR agreements, wage sheets...) and run in the mock pass.
    throw new RealStackDone();
  }

  // Maker-checker and cancellation: a manual gross weight waits for approval; its author cannot approve it.
  await page.goto(BASE + '/gate');
  await page.getByRole('button', { name: 'New gate entry' }).click();
  const vehicle2 = `TS 09 E3 ${1000 + Math.floor(Math.random() * 8999)}`;
  await page.getByLabel('Vehicle number').fill(vehicle2);
  await page.getByLabel('Driver name').fill('Mahesh');
  await page.getByLabel('Driver mobile').fill('9876543211');
  await page.getByLabel('Party (farmer / supplier)').fill('E2E Manual');
  await page.getByLabel('Bags (declared)').fill('300');
  await page.getByRole('button', { name: 'Create token' }).click();
  await page.getByRole('button', { name: 'Send to quality desk' }).click();
  await page.getByLabel('Moisture %').fill('17.2');
  await page.getByRole('button', { name: 'Accept' }).click();
  await page.getByRole('button', { name: 'Manual entry' }).click();
  await page.getByLabel('Weight (kg)').fill('26500');
  await page.getByLabel('Reason (required, audited)').fill('Indicator display fault');
  await page.getByRole('button', { name: 'Save manual weight' }).click();
  await page.getByText('Manual weight waiting for approval by the owner or mill manager').waitFor();
  await page.getByRole('button', { name: 'Approve manual weight' }).click();
  await page.getByText('someone other than the person who entered it').first().waitFor();
  step('manual weight waits for approval and its author cannot approve it');

  await page.getByText('Cancel token').first().click();
  await page.getByLabel('Cancellation reason').fill('Vehicle left without unloading');
  await page.getByRole('button', { name: 'Cancel token' }).click();
  await page.getByText('Vehicle left without unloading').first().waitFor();
  if (await page.getByRole('button', { name: 'Approve manual weight' }).count()) throw new Error('a cancelled token must not offer approval');
  if (await page.getByText('token.cancelled').count()) throw new Error('journey shows a raw event code');
  await page.screenshot({ path: `${OUT}/04-cancelled.png` });
  step('an approver cancels the load before stock, with a reason');

  // Production: open a milling lot, issue paddy from the silo, record outputs, close with mass balance.
  await page.goto(BASE + '/production');
  await page.getByText('Lot register').waitFor();
  await page.getByLabel('Variety').fill('1121');
  await page.getByRole('button', { name: 'Open lot' }).click();
  const lotTitle = page.locator('.drawer h2');
  // The drawer opens with "Loading…" and fills in the lot number when it arrives: wait for the number, not the drawer.
  await page.locator('.drawer h2', { hasText: /^MILL-U1-\d{4}$/ }).waitFor();
  const lotNo = (await lotTitle.textContent())?.trim() ?? '';
  if (!/^MILL-U1-\d{4}$/.test(lotNo)) throw new Error('unexpected lot number ' + lotNo);
  await page.getByLabel('From stock').selectOption({ value: 'Silo 1|PADDY' });
  await page.getByLabel('Quantity (kg)').first().fill('10000');
  await page.getByRole('button', { name: 'Issue to lot' }).click();
  await page.getByText('Record output').first().waitFor();
  step(`lot ${lotNo} opened and 10 MT paddy issued from Silo 1`);

  const recordOut = async (label, kg) => {
    await page.getByLabel('Fraction').selectOption({ label });
    const qty = page.locator('form', { has: page.getByLabel('Fraction') }).getByLabel('Quantity (kg)');
    await qty.fill(String(kg));
    await page.getByRole('button', { name: 'Record', exact: true }).click();
    await page.waitForTimeout(300);
  };
  await recordOut('Head rice', 5200);
  await recordOut('Husk', 2100);
  await recordOut('Bran', 3000);
  await page.getByText(/more than the 10000 kg issued in/).first().waitFor();
  step('outputs recorded; an output beyond the input is refused');

  await page.getByRole('button', { name: 'Close lot' }).click();
  await page.getByText(/unaccounted; give the reason/).first().waitFor();
  await page.getByLabel('Reason (needed when the loss is outside tolerance)').fill('Bran and broken not weighed this shift');
  await page.getByRole('button', { name: 'Close lot' }).click();
  await page.getByText('Lot closed').first().waitFor();
  await page.getByText('Closed with reason: Bran and broken not weighed this shift').waitFor();
  await page.screenshot({ path: `${OUT}/05-production-lot.png` });
  step('a lot with 27% unaccounted closes only with a reason');
  await page.keyboard.press('Escape');
  await page.screenshot({ path: `${OUT}/06-production-register.png`, fullPage: true });

  // QC lab: a failed result holds the lot; the tester cannot concede it; a re-test within limits releases it.
  await page.goto(BASE + '/qc');
  await page.getByText('Lab register').waitFor();
  await page.locator('select:has(option:text("No lot (dispatch or outside sample)"))').selectOption({ label: `${lotNo} · 1121` });
  await page.getByRole('spinbutton', { name: 'Broken %' }).fill('5.6');
  await page.getByRole('spinbutton', { name: 'Moisture %' }).fill('12.4');
  await page.getByRole('button', { name: 'Save result' }).click();
  await page.locator('.notice').filter({ hasText: 'QC hold' }).first().waitFor();
  step('a result above the broken limit is a computed Fail and puts the lot on QC hold');
  await page.getByRole('button', { name: 'Release under concession' }).first().click();
  await page.getByLabel(/Concession reason for/).fill('Buyer accepted 5.6% broken by email');
  await page.getByRole('button', { name: 'Release under concession' }).last().click();
  await page.getByText('cannot also release it under concession').first().waitFor();
  step('the person who ran the test cannot release it under concession');
  await page.getByRole('button', { name: 'Cancel' }).last().click();
  await page.getByRole('button', { name: 'Re-test' }).first().click();
  await page.getByRole('spinbutton', { name: 'Broken %' }).fill('4.5');
  await page.getByRole('spinbutton', { name: 'Moisture %' }).fill('12.1');
  await page.getByRole('button', { name: 'Save result' }).click();
  await page.locator('.notice').filter({ hasText: 'Watch' }).filter({ hasText: 'Released' }).first().waitFor();
  step('a re-test crossing only a watch limit releases the lot');
  await page.getByRole('button', { name: 'Certificate' }).first().click();
  await page.getByText('Certificate of analysis').first().waitFor();
  await page.screenshot({ path: `${OUT}/09-qc-certificate.png` });
  await page.emulateMedia({ media: 'print' });
  await page.screenshot({ path: `${OUT}/09b-qc-certificate-print.png` });
  await page.emulateMedia({ media: 'screen' });
  await page.keyboard.press('Escape');
  await page.getByLabel('Code').fill('EXPORT-1121');
  await page.getByLabel('Variety', { exact: true }).last().fill('1121');
  await page.getByLabel('Maximum').fill('5');
  await page.getByRole('button', { name: 'Save specification' }).click();
  await page.getByText('Specification saved').first().waitFor();
  await page.screenshot({ path: `${OUT}/10-qc-lab.png`, fullPage: true });
  step('certificate printed for the released result; a variety specification added');

  // Inventory: a new godown with capacity, a transfer refused over capacity then made, a count beyond tolerance
  // that the counter cannot approve, and a minimum level alert.
  await page.goto(BASE + '/stock');
  await page.getByText('Stock ageing').waitFor();
  const locForm = page.locator('form', { has: page.getByRole('button', { name: 'Save location' }) });
  await locForm.getByLabel('Location').fill('Godown Z');
  await locForm.getByLabel('Capacity MT').fill('5');
  await page.getByRole('button', { name: 'Save location' }).click();
  await page.getByText('Location saved').first().waitFor();
  await page.locator('tr', { hasText: 'Silo 1' }).filter({ hasText: 'PADDY' }).first().getByRole('button', { name: 'Move' }).click();
  const moveForm = page.locator('form', { has: page.getByRole('button', { name: 'Move stock' }) });
  await moveForm.getByLabel('To').selectOption('Godown Z');
  await moveForm.getByLabel('Quantity (MT)').fill('6');
  await page.getByRole('button', { name: 'Move stock' }).click();
  await page.getByText(/Location over capacity: Godown Z/).first().waitFor();
  await moveForm.getByLabel('Quantity (MT)').fill('4');
  await page.getByRole('button', { name: 'Move stock' }).click();
  await page.getByText(/Moved: TR-U1-\d{5}/).first().waitFor();
  step('godown with 5 MT capacity: 6 MT refused, 4 MT moved under a transfer number');

  const countForm = page.locator('form', { has: page.getByRole('button', { name: 'Reconcile' }) });
  await countForm.locator('select').selectOption({ value: 'Godown Z|PADDY' });
  await countForm.getByLabel('Physical quantity (MT)').fill('3.5');
  await page.getByRole('button', { name: 'Reconcile' }).click();
  await page.locator('.notice').filter({ hasText: 'Waiting for approval' }).first().waitFor();
  await page.getByRole('button', { name: 'Approve' }).first().click();
  await page.getByText('cannot also approve the count').first().waitFor();
  step('a count 12.5% short waits for approval; the person who counted cannot approve it');

  const minForm = page.locator('form', { has: page.getByRole('button', { name: 'Save minimum' }) });
  await minForm.getByLabel('Item').fill('BRAN');
  await minForm.getByLabel('Minimum (MT)').fill('5000');
  await page.getByRole('button', { name: 'Save minimum' }).click();
  await page.locator('tr', { hasText: 'BRAN' }).getByText('Below minimum', { exact: true }).first().waitFor({ timeout: 8000 });
  await page.screenshot({ path: `${OUT}/11-inventory.png`, fullPage: true });
  step('minimum stock level set; the item shows below minimum');

  // Sales: an inter-state order, a dispatch refused for a fake vehicle and a missing e-way bill, then the tax invoice;
  // an order over the credit limit is kept as a quotation that its creator cannot approve.
  await page.goto(BASE + '/sales');
  await page.getByText('New order').waitFor();
  const orderForm = page.locator('form', { has: page.getByRole('button', { name: 'Create and confirm order' }) });
  await orderForm.getByLabel('Customer').selectOption({ label: 'Gulf Star Imports · 27' });
  await orderForm.getByLabel('Item').fill('BRAN');
  await orderForm.getByLabel('Quantity (MT)').fill('10');
  await orderForm.getByLabel('Rate (₹ per quintal)').fill('1800');
  await page.getByRole('button', { name: 'Create and confirm order' }).click();
  await page.getByText(/Order SO-U1-00001: Confirmed/).first().waitFor();
  step('inter-state order SO-U1-00001 confirmed within the credit limit');

  await page.locator('tr', { hasText: 'SO-U1-00001' }).getByRole('button', { name: 'Dispatch' }).click();
  const drawer = page.locator('.drawer');
  await drawer.getByLabel('Quantity (MT)').fill('10');
  await drawer.getByLabel('Bags', { exact: true }).fill('20');
  await drawer.getByLabel('Load from').selectOption({ index: 1 });
  await drawer.getByLabel('Vehicle number').fill('tgfhg');
  await drawer.getByLabel('Distance (km)').fill('700');
  await drawer.getByRole('button', { name: 'Raise invoice and dispatch' }).click();
  await page.getByText(/'tgfhg' is not a vehicle registration number/).first().waitFor();
  await drawer.getByLabel('Vehicle number').fill('mh04ab1234');
  await drawer.getByRole('button', { name: 'Raise invoice and dispatch' }).click();
  await page.getByText(/20 bags for 10 MT of BRAN is 500 kg a bag/).first().waitFor();
  await drawer.getByLabel('Bags', { exact: true }).fill('200');
  await drawer.getByRole('button', { name: 'Raise invoice and dispatch' }).click();
  await page.getByText('An e-way bill number has 12 digits').first().waitFor();
  await drawer.getByLabel('E-way bill number').fill('3310 0987 6543');
  await drawer.getByRole('button', { name: 'Raise invoice and dispatch' }).click();
  await page.getByText(/Invoice U1\/\d{2}-\d{2}\/00001 raised/).first().waitFor();
  const inv = page.locator('.drawer');
  await inv.getByText('MH 04 AB 1234').waitFor();
  await inv.getByText('IGST', { exact: true }).waitFor();
  await inv.getByText('2302').waitFor();
  await page.screenshot({ path: `${OUT}/12-sales-invoice.png`, fullPage: false });
  // The invoice as a PDF (desktop: downloaded; on Android it goes to the share sheet, e.g. WhatsApp).
  const [pdf] = await Promise.all([page.waitForEvent('download'), inv.getByRole('button', { name: 'PDF / Share' }).click()]);
  const pdfText = (await (await import('node:fs/promises')).readFile(await pdf.path())).toString('latin1');
  if (!pdfText.startsWith('%PDF-') || !pdfText.includes('TAX INVOICE') || !pdfText.includes('IGST') || !/Rupees .* Only/.test(pdfText)) throw new Error('invoice PDF incomplete');
  if (!/^Invoice-U1-\d{2}-\d{2}-00001\.pdf$/.test(pdf.suggestedFilename())) throw new Error('PDF name: ' + pdf.suggestedFilename());
  const waInvoice = await inv.getByRole('link', { name: 'Send on WhatsApp' }).getAttribute('href');
  if (!waInvoice?.startsWith('https://wa.me/?text=') || !decodeURIComponent(waInvoice).includes('Invoice U1/')) throw new Error('WhatsApp link: ' + waInvoice);
  // Attach the signed delivery copy: the photo stays in this browser; the record, its number and fingerprint go to the server.
  const png = Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAIAAAACCAYAAABytg0kAAAAFklEQVR4nGP8z8DwnwEJMCFzQBwYAwBlAwQAyb3E9QAAAABJRU5ErkJggg==', 'base64');
  const att = inv.getByTestId('attachments');
  await att.getByLabel('Photo or PDF').setInputFiles({ name: 'delivery-copy.png', mimeType: 'image/png', buffer: png });
  await att.getByLabel('Title').fill('Signed delivery copy');
  await att.getByLabel('Document number').fill('LR-55120');
  await att.getByRole('button', { name: 'Attach' }).click();
  await page.getByText('Attached; the file stays on this device').first().waitFor();
  const item = att.getByTestId('att-Signed delivery copy');
  await item.getByText('on this device').waitFor();
  await item.locator('img').waitFor();
  // Still there after a reload (device storage persists) ...
  await page.reload();
  await page.locator('tr', { hasText: /U1\/\d{2}-\d{2}\/00001/ }).first().getByRole('button', { name: 'Invoice' }).click();
  await page.getByTestId('att-Signed delivery copy').locator('img').waitFor();
  // ... and on another device (a separate browser) the record and its number show, the photo does not.
  const otherTok = (await (await fetch(BASE + '/dev/login', { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify({ millCode: 'DEMO', role: 'OWNER' }) })).json()).token;
  const other = await browser.newPage({ viewport: { width: 1280, height: 800 } });
  await other.addInitScript((tk) => localStorage.setItem('millos.token', tk), otherTok);
  await other.goto(BASE + '/sales');
  await other.locator('tr', { hasText: /U1\/\d{2}-\d{2}\/00001/ }).first().getByRole('button', { name: 'Invoice' }).click();
  const elsewhere = other.getByTestId('att-Signed delivery copy');
  await elsewhere.getByText(/kept on .* \(another device\)/).waitFor();
  await elsewhere.getByText(/LR-55120/).waitFor();
  if (await elsewhere.locator('img').count() !== 0) throw new Error('the photo appeared on another device');
  await other.close();
  step("'tgfhg', a missing e-way bill and 20 bags for 10 MT refused; tax invoice raised (IGST, HSN 2302); PDF and WhatsApp; signed copy attached, kept on this device only");
  await inv.getByRole('button', { name: 'Close' }).first().click();

  await orderForm.getByLabel('Customer').selectOption({ label: 'Gulf Star Imports · 27' });
  await orderForm.getByLabel('Item').fill('BRAN');
  await orderForm.getByLabel('Quantity (MT)').fill('50');
  await orderForm.getByLabel('Rate (₹ per quintal)').fill('2000');
  await page.getByRole('button', { name: 'Create and confirm order' }).click();
  await page.getByText(/SO-U1-00002 takes Gulf Star Imports to ₹12,39,000 against a limit of ₹10,00,000/).first().waitFor();
  await page.locator('tr', { hasText: 'SO-U1-00002' }).getByText('Quotation', { exact: true }).waitFor();
  await page.locator('tr', { hasText: 'SO-U1-00002' }).getByRole('button', { name: 'Confirm' }).click();
  await page.getByLabel(/Reason for allowing credit above the limit on SO-U1-00002/).fill('Advance received by RTGS this morning');
  await page.getByRole('button', { name: 'Approve credit and confirm' }).click();
  await page.getByText('The person who took the order cannot also approve the credit').first().waitFor();
  await page.screenshot({ path: `${OUT}/13-sales.png`, fullPage: false });
  step('over the credit limit: kept as a quotation; the person who took it cannot approve the credit');

  // Accounts: a receipt refused without its UTR, then settling the invoice with the rest kept on account; cash of ₹2 lakh
  // refused; cash to a trader above ₹10,000 refused; a big payment waiting for an approver other than its maker; Tally file.
  await page.goto(BASE + '/accounts');
  await page.getByText('Record a receipt').waitFor();
  const rcForm = page.locator('form', { has: page.getByRole('button', { name: 'Record receipt' }) });
  await rcForm.getByLabel('Customer').selectOption({ label: 'Gulf Star Imports' });
  await rcForm.getByLabel('Amount (₹)').fill('200000');
  await rcForm.getByLabel('Mode').selectOption('NEFT');
  await page.getByRole('button', { name: 'Record receipt' }).click();
  await page.getByText(/Give the bank's UTR for the NEFT transfer/).first().waitFor();
  await rcForm.getByLabel('Bank reference (UTR, UPI or cheque no.)').fill('SBIN 2261 2345 6789');
  await page.getByRole('button', { name: 'Record receipt' }).click();
  await page.getByText(/Receipt RC-U1-00001: ₹11,000\.00 kept on account/).first().waitFor();
  await rcForm.getByLabel('Amount (₹)').fill('200000');
  await rcForm.getByLabel('Mode').selectOption('CASH');
  await page.getByRole('button', { name: 'Record receipt' }).click();
  await page.getByText(/Income Tax Sec 269ST/).first().waitFor();
  step('receipt needs its UTR; ₹2 L settles the ₹1.89 L invoice and keeps ₹11,000 on account; ₹2 L cash refused (269ST)');

  await page.getByRole('checkbox', { name: /Pay PB-/ }).first().waitFor();
  const laxmi = page.locator('tr', { hasText: 'Laxmi Agro' });
  await laxmi.getByRole('checkbox').check();
  const payForm = page.locator('form', { has: page.getByRole('button', { name: 'Pay', exact: true }) });
  await payForm.getByLabel('Amount (₹)').fill('15000');
  await payForm.getByLabel('Mode').selectOption('CASH');
  await page.getByRole('button', { name: 'Pay', exact: true }).click();
  await page.getByText(/Income Tax Sec 40A\(3\)/).first().waitFor();
  await laxmi.getByRole('checkbox').uncheck();
  await page.locator('tr', { hasText: 'B. Yadaiah' }).getByRole('checkbox').check();
  if (await payForm.getByLabel('Amount (₹)').inputValue() !== '') throw new Error('amount from the previous seller carried over');
  await payForm.getByLabel('Mode').selectOption('RTGS');
  await payForm.getByLabel('Bank reference (UTR, UPI or cheque no.)').fill('HDFCR52026112912345');
  await page.getByRole('button', { name: 'Pay', exact: true }).click();
  await page.getByText(/Payment PY-U1-00001 is waiting for approval/).first().waitFor();
  await page.locator('tr', { hasText: 'PY-U1-00001' }).getByRole('button', { name: 'Approve' }).click();
  await page.getByText('The person who entered the payment cannot also approve it').first().waitFor();
  step('₹15,000 cash to a trader refused (40A(3)); full payment to a farmer waits for approval; its maker cannot approve it');

  const [download] = await Promise.all([page.waitForEvent('download'), page.getByRole('button', { name: 'Download Tally file' }).click()]);
  const tally = await (await import('node:fs/promises')).readFile(await download.path(), 'utf8');
  if (!tally.includes('VCHTYPE="Receipt"') || !tally.includes('VCHTYPE="Sales"') || !tally.startsWith('<?xml')) throw new Error('Tally file is missing vouchers');
  await page.screenshot({ path: `${OUT}/14-accounts.png`, fullPage: false });
  step(`Tally file downloaded (${download.suggestedFilename()}) with sales and receipt vouchers`);

  // Owner's report: the dashboard banner, alerts with the waiting payment, the daily message (copied and shareable),
  // and lot margins that name a missing price instead of guessing one.
  await page.goto(BASE + '/dashboard');
  await page.getByText(/Needs your attention: \d+/).first().waitFor();
  await page.locator('.notice', { hasText: 'Needs your attention' }).getByRole('link', { name: 'Owner’s report' }).click();
  await page.getByRole('heading', { name: 'Owner’s report' }).waitFor();
  await page.locator('tr', { hasText: 'Payments waiting for approval' }).waitFor();
  const msg = page.getByTestId('daily-text');
  await msg.filter({ hasText: /^Demo Rice Mill — / }).waitFor();
  await page.context().grantPermissions(['clipboard-read', 'clipboard-write']);
  await page.getByRole('button', { name: 'Copy', exact: true }).click();
  await page.getByText('Message copied').first().waitFor();
  const copied = await page.evaluate(() => navigator.clipboard.readText());
  if (!copied.includes('Dispatched:') || !copied.includes('need')) throw new Error('daily message not copied: ' + copied);
  const wa = await page.getByRole('link', { name: 'Send on WhatsApp' }).getAttribute('href');
  if (!wa?.startsWith('https://wa.me/?text=') || !decodeURIComponent(wa.split('text=')[1]).startsWith('Demo Rice Mill')) throw new Error('WhatsApp link wrong: ' + wa);
  // The demo lot closed two days ago; on the 1st or 2nd of a month "this month" does not include it, so look back 30 days.
  const ist = (d) => new Date(Date.now() + 5.5 * 3600e3 - d * 864e5).toISOString().slice(0, 10);
  await page.getByLabel('From', { exact: true }).first().fill(ist(30));
  const lot1 = page.locator('tr', { hasText: 'MILL-U1-0001' });
  await lot1.locator('xpath=following-sibling::tr[1]').getByText(/Needs a price for RICE-HEAD-BPT5204/).waitFor();
  if ((await lot1.locator('td').nth(3).textContent())?.trim() !== '–') throw new Error('a partial output value is shown as if it were the total');
  await page.screenshot({ path: `${OUT}/18-owners-report.png`, fullPage: false });
  await page.getByText('Margin per milling lot').scrollIntoViewIfNeeded(); await page.waitForTimeout(300);
  await page.screenshot({ path: `${OUT}/18b-lot-margins.png`, fullPage: false });
  step('dashboard banner leads to the owner’s report: waiting payment listed, daily message copied and ready for WhatsApp, missing price named');

  // CMR: a truck tied to its agreement at the gate; a delivery refused for wrong FRK, recorded with the suggested FRK,
  // rejected by the depot (rice back in stock), re-delivered once and accepted; closing refused while rice is owed.
  await page.goto(BASE + '/gate');
  await page.getByRole('button', { name: 'New gate entry' }).click();
  await page.getByLabel('Vehicle number').fill(`TS 09 CM ${1000 + Math.floor(Math.random() * 8999)}`);
  await page.getByLabel('Driver name').fill('Raju');
  await page.getByLabel('Driver mobile').fill('9876543210');
  await page.getByLabel('Party (farmer / supplier)').fill('State Civil Supplies Corporation');
  await page.getByLabel('Purchase type').selectOption('CMR');
  await page.getByLabel('CMR agreement').selectOption({ index: 1 });
  if (!(await page.getByLabel('CMR agreement').locator('option:checked').textContent())?.includes('MT left to receive')) throw new Error('agreement picker does not show what is left to receive');
  await page.getByLabel('Bags (declared)').fill('500');
  await page.getByRole('button', { name: 'Create token' }).click();
  await page.getByText(/Token #\d+ opened/).first().waitFor();
  step('CMR truck opened at the gate against its agreement');

  await page.goto(BASE + '/cmr');
  await page.locator('.card', { hasText: 'Boiled rice · Kharif 2026-27' }).getByText('High risk').waitFor();
  const rawCard = page.locator('.card', { hasText: 'Raw rice · Kharif 2026-27' }).first();
  await rawCard.getByRole('button', { name: 'Deliveries' }).click();
  const dr = page.locator('.drawer');
  await dr.getByText('Record a delivery').waitFor();
  const pick = async (select, re) => {
    const texts = await select.locator('option').allTextContents();
    const i = texts.findIndex((x) => re.test(x));
    if (i < 0) throw new Error(`no option matching ${re} in ${texts.join(' | ')}`);
    await select.selectOption({ index: i });
  };
  const deliver = async (ack, opts = {}) => {
    await dr.getByLabel('ACK number').fill(ack);
    await dr.getByLabel('Depot', { exact: true }).fill('Depot 2 · Miryalguda');
    await dr.getByLabel('Lorry number').fill('ts05ub8812');
    await dr.getByLabel('Bags', { exact: true }).fill('200');
    await pick(dr.getByLabel('Load from'), /Godown C · CUSTODY-RICE-HEAD-BPT5204/);
    await pick(dr.getByLabel('Lot (QC released)'), /MILL-U1-0900/);
    await dr.getByLabel('Rice (MT)').fill('10');
    if (opts.expectSuggested && await dr.getByLabel('FRK kernels (kg)').inputValue() !== '100') throw new Error('FRK not suggested from the 1:100 ratio');
    if (opts.frk) await dr.getByLabel('FRK kernels (kg)').fill(opts.frk);
    await pick(dr.getByLabel('FRK taken from'), /FRK Store/);
    if (opts.redelivery) await pick(dr.getByLabel('Re-delivery of'), new RegExp(opts.redelivery));
    await dr.getByRole('button', { name: 'Record delivery' }).click();
  };
  await deliver('ACK-E2E-1', { expectSuggested: true, frk: '80' });
  await page.getByText(/FRK for 10 MT rice should be 100 kg/).first().waitFor();
  await deliver('ACK-E2E-1', { frk: '100' });
  await page.getByText('ACK-E2E-1 recorded; waiting for the depot').first().waitFor();
  if (await dr.getByLabel('FRK kernels (kg)').inputValue() !== '') throw new Error('delivery form not cleared after saving');
  step('wrong FRK (80 kg for 10 MT) refused; delivery recorded with the suggested 100 kg');

  await dr.locator('tr', { hasText: 'ACK-E2E-1' }).getByRole('button', { name: 'Rejected' }).click();
  await dr.getByLabel(/Depot’s reason for rejecting ACK-E2E-1/).fill('Broken 27%, above the 25% limit');
  await dr.getByRole('button', { name: 'Record rejection' }).click();
  await page.getByText('ACK-E2E-1 rejected; the rice is back in stock').first().waitFor();
  await deliver('ACK-E2E-2', { redelivery: 'ACK-E2E-1' });
  await page.getByText('ACK-E2E-2 recorded; waiting for the depot').first().waitFor();
  await dr.locator('tr', { hasText: 'ACK-E2E-2' }).getByRole('button', { name: 'Accepted' }).click();
  await page.getByText('ACK-E2E-2 accepted').first().waitFor();
  await dr.locator('tr', { hasText: 'ACK-E2E-1' }).getByText('Re-delivered as ACK-E2E-2').waitFor();
  await dr.getByRole('button', { name: 'Close agreement' }).click();
  await dr.getByRole('button', { name: 'Close agreement' }).click();
  await page.getByText(/MT is still owed; give the reason for closing/).first().waitFor();
  await page.screenshot({ path: `${OUT}/19-cmr-deliveries.png`, fullPage: false });
  step('depot rejection returns the rice; the re-delivery is accepted and linked; closing refused while rice is owed');
  await dr.getByRole('button', { name: 'Cancel' }).click();
  await page.keyboard.press('Escape');
  await page.screenshot({ path: `${OUT}/19b-cmr.png`, fullPage: false });

  // Maintenance: the statutory boiler certificate due soon is renewed; a breakdown is reported and closed; a meter going
  // back is refused; a machine is registered and its upkeep scheduled.
  await page.goto(BASE + '/maintenance');
  const boiler = page.locator('tr', { hasText: 'Boiler inspection (IBR)' });
  await boiler.getByText('Due soon').waitFor();
  await boiler.getByText('Statutory').waitFor();
  await boiler.getByRole('button', { name: 'Done' }).click();
  await page.getByLabel('Certificate number').fill('IBR/TS/2026/1187');
  await page.getByLabel('Certificate valid to').fill(new Date(Date.now() + 365 * 864e5).toISOString().slice(0, 10));
  await page.getByRole('button', { name: 'Record work' }).click();
  await page.getByText('Boiler inspection (IBR) recorded').first().waitFor();
  await page.locator('tr', { hasText: 'Boiler inspection (IBR)' }).getByText('On schedule').waitFor();
  step('statutory boiler certificate due in 4 days renewed with its certificate number; now on schedule');

  await page.getByRole('button', { name: 'Machines', exact: true }).click();
  await page.locator('tr', { hasText: 'HUSK-1' }).getByRole('button', { name: 'Report breakdown' }).click();
  await page.getByLabel(/What is wrong with HUSK-1/).fill('Elevator belt slipping, no feed to husker');
  await page.locator('form').getByRole('button', { name: 'Report breakdown' }).click();
  await page.getByText('Breakdown reported on HUSK-1').first().waitFor();
  await page.locator('tr', { hasText: 'HUSK-1' }).getByText('Stopped', { exact: true }).waitFor();
  await page.locator('tr', { hasText: 'HUSK-2' }).getByRole('button', { name: 'Meter' }).click();
  await page.getByLabel(/Hour meter for HUSK-2/).fill('900');
  await page.getByRole('button', { name: 'Save', exact: true }).click();
  await page.getByText(/The hour meter cannot go back/).first().waitFor();
  await page.getByRole('button', { name: 'Cancel' }).click();
  await page.getByRole('button', { name: 'Breakdowns', exact: true }).click();
  await page.locator('tr', { hasText: 'Elevator belt slipping' }).getByRole('button', { name: 'Running again' }).click();
  await page.getByLabel(/What was done to fix HUSK-1/).fill('Tightened and re-aligned the elevator belt');
  await page.getByRole('button', { name: 'Close breakdown' }).click();
  await page.getByText(/HUSK-1 running again after/).first().waitFor();
  await page.screenshot({ path: `${OUT}/20-maintenance.png`, fullPage: false });
  step('breakdown reported on HUSK-1 and closed with the fix; an hour meter going back refused');

  await page.getByRole('button', { name: 'Register', exact: true }).click();
  await page.getByLabel('Code').fill('dest 1');
  await page.getByLabel('Name').fill('Destoner 1');
  await page.getByLabel('Kind').selectOption('DESTONER');
  await page.getByRole('button', { name: 'Add machine' }).click();
  await page.getByText('Machine DEST-1 added').first().waitFor();
  const sched = page.locator('.card', { hasText: 'Schedule upkeep' });
  await sched.locator('select').first().selectOption({ label: 'DEST-1 · Destoner 1' });
  await sched.getByLabel('Task', { exact: true }).fill('Clean destoner screens');
  await sched.getByLabel('Days', { exact: true }).fill('30');
  await page.getByRole('button', { name: 'Schedule', exact: true }).click();
  await page.getByText('Upkeep scheduled').first().waitFor();
  await page.getByRole('button', { name: 'Due work' }).click();
  await page.locator('tr', { hasText: 'Clean destoner screens' }).getByText('Overdue').waitFor();
  step('machine DEST-1 registered (code normalised) and its upkeep scheduled; never done, so due now');

  // Energy: the idle Sunday flagged; an HT reading converted through the multiplying factor; a meter going back refused;
  // a new meter added.
  await page.goto(BASE + '/energy');
  await page.getByText('Power used with no milling').first().waitFor();
  await page.screenshot({ path: `${OUT}/21a-energy-top.png`, fullPage: false });
  const htRow = page.locator('tr', { hasText: 'HT-1' });
  const lastText = (await htRow.locator('td').nth(2).textContent()) ?? '';
  const lastReg = Number(lastText.split('·').pop().replace(/[^0-9.]/g, ''));
  await htRow.getByRole('button', { name: 'Read', exact: true }).click();
  await page.getByLabel('Register (kWh on the meter)').fill(String(lastReg + 40));
  await page.getByRole('button', { name: 'Save reading' }).click();
  await page.getByText('HT-1: 8,000 kWh since the last reading').first().waitFor();
  await page.locator('tr', { hasText: 'SOL-1' }).getByRole('button', { name: 'Read', exact: true }).click();
  await page.getByLabel('Register (kWh on the meter)').fill('0');
  await page.getByRole('button', { name: 'Save reading' }).click();
  await page.getByText(/The meter cannot go back/).first().waitFor();
  await page.getByRole('button', { name: 'Cancel' }).click();
  await page.getByLabel('Meter code').fill('sub 1');
  await page.getByRole('button', { name: 'Add meter' }).click();
  await page.getByText('Meter SUB-1 added').first().waitFor();
  await page.screenshot({ path: `${OUT}/21-energy.png`, fullPage: false });
  step('idle Sunday flagged; HT-1 read (40 on the register x MF 200 = 8,000 kWh); a meter going back refused; SUB-1 added');

  // Labour: attendance marked; hamali bags beyond the gate's record refused, then accepted with a reason; last week's sheet
  // (prepared by the accountant) approved and a worker paid; a sheet the owner prepares cannot be approved by the owner.
  await page.goto(BASE + '/labour');
  for (const name of ['Mallesh', 'Raju', 'Venkat']) await page.getByRole('group', { name: `Attendance for ${name}` }).getByRole('button', { name: 'P', exact: true }).click();
  await page.getByRole('button', { name: 'Save attendance' }).click();
  await page.getByText('Attendance saved: 3').first().waitFor();
  await page.getByRole('button', { name: 'Hamali work', exact: true }).click();
  await page.getByLabel('Gang').selectOption({ label: 'Mallesh gang' });
  await page.getByLabel('Bags', { exact: true }).fill('5000');
  await page.getByRole('button', { name: 'Record work' }).click();
  await page.getByText(/The gate recorded \d+ bags unloaded/).first().waitFor();
  await page.getByLabel('Why are more bags claimed than were recorded?').fill('Second shift unloaded a lorry entered under yesterday');
  await page.getByRole('button', { name: 'Record work' }).click();
  await page.getByText('5000 bags recorded: ₹30,000.00').first().waitFor();
  step('attendance marked; 5,000 hamali bags beyond the gate record refused, then recorded with a reason');

  await page.getByRole('button', { name: 'Wage sheets', exact: true }).click();
  await page.locator('tr', { hasText: 'prepared by lakshmi' }).getByRole('button', { name: 'Open' }).click();
  await page.locator('.drawer').getByRole('button', { name: 'Approve' }).click();
  await page.getByText('Wage sheet approved').first().waitFor();
  await page.locator('.drawer tr', { hasText: 'Ramulu' }).getByRole('button', { name: 'Pay' }).click();
  await page.locator('.drawer').getByRole('button', { name: 'Record payment' }).click();
  await page.getByText(/Ramulu paid/).first().waitFor();
  await page.screenshot({ path: `${OUT}/22-wage-sheet.png`, fullPage: false });
  await page.keyboard.press('Escape');
  await page.getByRole('button', { name: 'Prepare', exact: true }).click();
  await page.getByText(/Wage sheet prepared: workers \d+/).first().waitFor();
  await page.locator('.drawer').getByRole('button', { name: 'Approve' }).click();
  await page.getByText(/approved by someone other than who prepared it/).first().waitFor();
  await page.keyboard.press('Escape');
  step('accountant’s wage sheet approved and Ramulu paid; the owner cannot approve a sheet the owner prepared');

  // GST returns for last month: 3B figures, B2C large, offline-tool JSON downloaded and read, filing recorded once.
  await page.goto(BASE + '/gst');
  await page.getByText('₹14,34,000.00').first().waitFor();
  await page.getByText('₹1,90,000.00').first().waitFor();
  await page.getByRole('button', { name: 'B2C large' }).click();
  await page.getByText('Walk-in buyer (Bengaluru)').first().waitFor();
  const [dl] = await Promise.all([page.waitForEvent('download'), page.getByRole('button', { name: 'GSTR-1 JSON (offline tool)' }).click()]);
  const gj = JSON.parse(await (await import('node:fs/promises')).readFile(await dl.path(), 'utf8'));
  if (gj.b2b.length !== 2 || gj.b2cl.length !== 1 || !gj.hsn.hsn_b2b.length || !/^\d{6}$/.test(gj.fp)) throw new Error('GSTR-1 JSON content: ' + JSON.stringify(gj).slice(0, 200));
  await page.getByLabel('ARN').fill('AA3610260123456');
  await page.getByRole('button', { name: 'Record as filed' }).click();
  await page.getByText('Filing recorded').first().waitFor();
  await page.getByText('ARN AA3610260123456').first().waitFor();
  await page.getByLabel('ARN').fill('AA3610260999999');
  await page.getByRole('button', { name: 'Record as filed' }).click();
  await page.getByText(/already recorded as filed/).first().waitFor();
  await page.screenshot({ path: `${OUT}/23-gst.png`, fullPage: false });
  step('last month: 3B taxable ₹14,34,000 and exempt ₹1,90,000; Bengaluru walk-in in B2C large; JSON with 2 B2B buyers; GSTR-1 recorded once');

  // Credit and debit notes: the owner issues a note sales asked for; raises a 2 MT return on an inter-state invoice
  // (₹80,000 + 5% IGST = ₹84,000); and cannot issue a note the owner asked for.
  await page.goto(BASE + '/notes');
  await page.locator('tr', { hasText: 'Bran moisture above contract' }).getByRole('button', { name: 'Issue', exact: true }).click();
  await page.getByText(/Issued U1\/\d{2}-\d{2}\/C00001/).first().waitFor();
  const konkan = await page.getByRole('combobox', { name: 'Invoice', exact: true }).locator('option', { hasText: 'Konkan Foods' }).first().getAttribute('value');
  await page.getByRole('combobox', { name: 'Invoice', exact: true }).selectOption(konkan);
  await page.getByRole('combobox', { name: 'For', exact: true }).selectOption('RETURN');
  await page.getByLabel('Returned goods go into').selectOption({ index: 1 });
  await page.getByLabel('Quantity on RICE-HEAD-1121').fill('2');
  await page.getByLabel('Reason, printed on the note').fill('Two MT returned: bags torn in transit');
  await page.getByRole('button', { name: 'Send for approval' }).click();
  await page.getByText('Note for ₹84,000.00 sent for approval').first().waitFor();
  await page.locator('tr', { hasText: 'bags torn in transit' }).getByRole('button', { name: 'Issue', exact: true }).click();
  await page.getByText(/approved by someone other than who asked for it/).first().waitFor();
  await page.screenshot({ path: `${OUT}/24-notes.png`, fullPage: false });
  step('owner issued the quality allowance sales asked for; 2 MT return on Konkan Foods sent for approval (₹84,000); owner cannot issue their own');

  await page.goto(BASE + '/weighbridges');
  await page.getByLabel('Weighbridge code').fill('WB-2');
  await page.getByRole('button', { name: 'Register weighbridge' }).click();
  await page.getByTestId('device-key').filter({ hasText: /^\s*[0-9a-f]{64}\s*$/ }).waitFor();
  const key = (await page.getByTestId('device-key').textContent())?.trim() ?? '';
  if (!/^[0-9a-f]{64}$/.test(key)) throw new Error('device key not shown');
  await page.getByText('WB-2').first().waitFor();
  await page.screenshot({ path: `${OUT}/07-weighbridges.png`, fullPage: true });
  step('owner registers weighbridge WB-2; the key is shown once');

  const m = await browser.newPage({ viewport: { width: 390, height: 844 }, deviceScaleFactor: 2 });
  await m.addInitScript((t) => localStorage.setItem('millos.token', t), await page.evaluate(() => localStorage.getItem('millos.token')));
  await m.goto(BASE + '/dashboard'); await m.getByText('Energy intensity').first().waitFor();
  await m.screenshot({ path: `${OUT}/04-mobile-dashboard.png`, fullPage: true });
  await m.goto(BASE + '/gate'); await m.getByText('Gate entry').first().waitFor();
  await m.goto(BASE + '/production'); await m.getByText('Lot register').first().waitFor();
  await m.screenshot({ path: `${OUT}/08-production-mobile.png`, fullPage: true });
  await m.screenshot({ path: `${OUT}/05-mobile-gate.png`, fullPage: true });
  step('mobile layouts render');

  // Mill settings: out-of-range refused, loosening a control needs a reason.
  await page.goto(BASE + '/settings');
  const pay = page.getByLabel('Payments above this need approval (₹)');
  await pay.fill('250000');
  const payRow = page.locator('.setting-row', { has: pay });
  await payRow.getByRole('button', { name: 'Save' }).click();
  await page.getByText(/Give the reason for changing "Payments above this need approval/).first().waitFor();
  await payRow.getByLabel('Reason for the change').fill('Paddy season: larger farmer payments');
  await payRow.getByRole('button', { name: 'Save' }).click();
  await page.getByText('Saved: Payments above this need approval (₹)').first().waitFor();
  const mb = page.getByLabel('Mass balance tolerance when closing a lot (%)');
  await mb.fill('12');
  const mbRow = page.locator('.setting-row', { has: mb });
  await mbRow.getByLabel('Reason for the change').fill('testing an impossible value');
  await mbRow.getByRole('button', { name: 'Save' }).click();
  await page.getByText(/must be between 0.1 and 5/).first().waitFor();
  await page.screenshot({ path: `${OUT}/15-settings.png`, fullPage: false });
  step('payment approval limit raised with a reason; a 12% mass-balance tolerance refused');

  // Party master: a farmer recorded once.
  await page.goto(BASE + '/parties');
  const partyForm = page.locator('form', { has: page.getByRole('button', { name: 'Save party' }) });
  await partyForm.getByLabel('Name').fill('Kamala  Devi');
  await partyForm.getByLabel('Mobile').fill('+91 98480 11111');
  await page.getByRole('button', { name: 'Save party' }).click();
  await page.locator('tr', { hasText: 'Kamala Devi' }).getByText('9848011111').waitFor();
  await partyForm.getByLabel('Name').fill('kamala devi');
  await page.getByRole('button', { name: 'Save party' }).click();
  await page.getByText(/There is already a farmer named kamala devi/).first().waitFor();
  step('farmer Kamala Devi recorded with a normalised mobile; a duplicate refused');

  // Users: invite an accountant; a stranger's token gets nothing; switching off works at once; owner cannot demote self.
  const tokenFor = async (role) => (await (await fetch(BASE + '/dev/login', { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify({ millCode: 'DEMO', role }) })).json()).token;
  const as = async (role) => { const pg = await browser.newPage({ viewport: { width: 1280, height: 800 } }); await pg.addInitScript((t) => localStorage.setItem('millos.token', t), await tokenFor(role)); return pg; };
  await page.goto(BASE + '/users');
  await page.getByText(/Roles still come from each person’s sign-in/).waitFor();
  const inviteForm = page.locator('form', { has: page.getByRole('button', { name: 'Invite' }) });
  await inviteForm.getByLabel('Name').fill('Lakshmi');
  await inviteForm.getByLabel('Email they sign in with').fill('Accountant@Demo.millos.test');
  await inviteForm.getByLabel('Accountant', { exact: true }).check();
  await page.getByRole('button', { name: 'Invite' }).click();
  await page.getByText('Invitation saved for accountant@demo.millos.test').first().waitFor();
  await page.locator('tr', { hasText: 'Lakshmi' }).getByText('Invited').waitFor();
  const stranger = await as('SALES');
  await stranger.goto(BASE + '/dashboard'); await stranger.getByText('No access to Demo Rice Mill').waitFor(); await stranger.screenshot({ path: `${OUT}/17-not-a-user.png` });
  if (await stranger.getByRole('link', { name: 'Sales & dispatch' }).count() > 0) throw new Error('a token not on the list still opened Sales');
  const acct = await as('ACCOUNTANT');
  await acct.goto(BASE + '/accounts'); await acct.getByRole('link', { name: 'Accounts', exact: true }).waitFor();
  await page.reload(); await page.locator('tr', { hasText: 'Lakshmi' }).getByText('Active', { exact: true }).waitFor();
  step('accountant invited and linked at first sign-in; a token not on the list opens nothing');

  await page.locator('tr', { hasText: 'Lakshmi' }).getByRole('button', { name: 'Switch off' }).click();
  await page.getByLabel(/Reason for switching Lakshmi off/).fill('Left the company');
  await page.getByRole('button', { name: 'Switch off' }).last().click();
  await page.getByText('Lakshmi is switched off').first().waitFor();
  await acct.reload(); await acct.getByText(/this mill has not given you a role/).waitFor();
  if (await acct.getByRole('link', { name: 'Accounts', exact: true }).count() > 0) throw new Error('switched-off user still sees Accounts');
  await page.locator('tr', { hasText: 'owner@demo.millos.test' }).getByRole('button', { name: 'Change roles' }).click();
  const editor = page.locator('div', { has: page.getByText(/^Roles for /) }).filter({ has: page.getByRole('button', { name: 'Save roles' }) }).last();
  await editor.getByLabel('Owner', { exact: true }).uncheck();
  await editor.getByLabel('Mill manager', { exact: true }).check();
  await page.getByRole('button', { name: 'Save roles' }).click();
  await page.getByText(/You cannot remove your own owner role/).first().waitFor();
  await page.screenshot({ path: `${OUT}/16-users.png`, fullPage: false });
  step('switching Lakshmi off takes effect on her next page; the owner cannot remove their own owner role');
  await stranger.close(); await acct.close();

  // Audit log: the chain verified; the settings history shows the approval limit change with before, after and reason.
  await page.goto(BASE + '/audit');
  await page.getByText(/Audit chain verified: \d+ entries/).first().waitFor();
  await page.getByRole('button', { name: 'Settings history' }).click();
  const change = page.locator('tr', { hasText: 'Payments above this need approval' });
  await change.getByText('250000').first().waitFor();
  await change.getByText('Reason: Paddy season: larger farmer payments').waitFor();
  await page.getByLabel('Search').fill('paddy season');
  await page.locator('tr', { hasText: 'Payments above this need approval' }).first().waitFor();
  const [csv] = await Promise.all([page.waitForEvent('download'), page.getByRole('button', { name: 'Download CSV' }).click()]);
  const csvText = await (await import('node:fs/promises')).readFile(await csv.path(), 'utf8');
  if (!csvText.includes('Paddy season: larger farmer payments')) throw new Error('audit CSV missing the change');
  await page.screenshot({ path: `${OUT}/25-audit.png`, fullPage: false });
  step('audit chain verified; settings history shows the approval limit 1,00,000 → 2,50,000 with its reason; CSV downloaded');

  // Import from Excel: a file with a bad mobile is shown row by row and nothing is imported; a real .xlsx (shared strings,
  // sparse cells) imports its three parties, which then appear under Parties.
  await page.goto(BASE + '/import');
  const fileInput = page.getByLabel('Spreadsheet');
  await fileInput.setInputFiles({ name: 'parties-bad.csv', mimeType: 'text/csv', buffer: Buffer.from('Kind,Name,Mobile\r\nFARMER,Bad Phone Farmer,12345\r\n') });
  await page.getByText(/1 rows need correcting in the file; nothing has been imported/).first().waitFor();
  await page.getByText(/'12345' is not a 10-digit Indian mobile number/).first().waitFor();
  if (await page.getByRole('button', { name: /^Import \d+ rows$/ }).isEnabled()) throw new Error('import allowed with problems');
  await fileInput.setInputFiles('src/lib/__fixtures__/parties-excel-style.xlsx');
  await page.getByText('All 3 rows are correct.').first().waitFor();
  await page.screenshot({ path: `${OUT}/26-import.png`, fullPage: false });
  await page.getByRole('button', { name: 'Import 3 rows' }).click();
  await page.getByText('Imported 3 rows').first().waitFor();
  await page.goto(BASE + '/parties');
  await page.getByText('Laxmi Traders').first().waitFor();
  step('a CSV with a bad mobile is shown by row and not imported; an Excel workbook imports 3 parties, now listed under Parties');

  // Branding: a colour too light for white text is refused before saving; the mill's name, colour and tiles apply at once.
  await page.goto(BASE + '/branding');
  await page.getByLabel('Colour code').fill('#F0A43A');
  await page.getByText(/White text is hard to read on this colour \(contrast 2\.\d:1/).first().waitFor();
  if (await page.getByRole('button', { name: 'Save branding' }).isEnabled()) throw new Error('a low-contrast colour could be saved');
  await page.getByRole('button', { name: '#0f5132' }).click();
  await page.getByText(/White text reads well on this colour/).first().waitFor();
  await page.getByLabel('Name on screen').fill('Veer Basmati');
  await page.getByRole('checkbox', { name: 'Energy intensity' }).uncheck();
  for (let i = 0; i < 4; i++) await page.getByRole('button', { name: 'Move up Dispatch value' }).click();
  await page.getByRole('button', { name: 'Save branding' }).click();
  await page.getByText('Branding saved').first().waitFor();
  await page.locator('.topbar .brand').getByText('Veer Basmati').waitFor();
  const accent = await page.evaluate(() => getComputedStyle(document.documentElement).getPropertyValue('--blue').trim());
  if (accent !== '#0f5132') throw new Error('brand colour not applied: ' + accent);
  await page.screenshot({ path: `${OUT}/27-branding.png`, fullPage: false });
  await page.goto(BASE + '/');
  await page.getByText('Dispatch value').first().waitFor();
  if (await page.getByText('Energy intensity').count() > 0) throw new Error('a removed tile still shows');
  const firstTile = await page.locator('.kpi').first().innerText();
  if (!/dispatch value/i.test(firstTile)) throw new Error('tile order not applied: ' + firstTile.slice(0, 40));   // labels are shown in capitals
  step('branding: light orange refused for white text; Veer Basmati in dark green; dashboard without energy, dispatch value first');

  // The platform console: onboard a demo mill, see it listed, suspend and reactivate it.
  const pa = await as('PLATFORM_ADMIN');
  pa.on('dialog', (d) => d.accept());
  await pa.goto(BASE + '/');
  await pa.getByRole('heading', { name: 'Mills on MillOS' }).waitFor();
  await pa.locator('tr', { hasText: 'Demo Rice Mill' }).first().waitFor();
  await pa.getByLabel('Mill code').fill('veerrm');
  await pa.getByLabel('Mill name').fill('Veer Rice Mills');
  await pa.getByLabel('GSTIN').fill('36AABCV1234K1Z5');
  await pa.getByLabel('Owner name').fill('Pragun Jain');
  await pa.getByLabel('Owner email').fill('pragun@veermills.in');
  await pa.getByLabel(/Fill with demo data/).check();
  await pa.getByRole('button', { name: 'Onboard mill' }).click();
  await pa.getByText(/Mill VEERRM onboarded; trial until \d{4}-\d{2}-\d{2}/).first().waitFor();
  const row = pa.locator('tr', { hasText: 'Veer Rice Mills' });
  await row.getByText('Not signed in yet').waitFor();
  await row.getByText('Demo', { exact: true }).waitFor();
  await row.getByRole('button', { name: 'Suspend' }).click();
  await row.getByText('SUSPENDED').waitFor();
  await pa.screenshot({ path: `${OUT}/28-platform.png`, fullPage: false });
  await row.getByRole('button', { name: 'Reactivate' }).click();
  await row.getByText('ACTIVE', { exact: true }).waitFor();
  step('platform console: Veer Rice Mills onboarded as a demo mill by owner email, suspended and reactivated');
  await pa.close();

  // Items and grades: the 1121 golden sella preset (paddy, full grain, six broken grades, bran, husk); again adds nothing.
  await page.goto(BASE + '/items');
  await page.getByLabel('Variety').fill('1121');
  await page.getByLabel('Process').selectOption('GOLDEN_SELLA');
  await page.getByRole('button', { name: 'Add items' }).click();
  await page.getByText('10 items added; 0 were already there').first().waitFor();
  const dubarItem = page.locator('tr', { hasText: 'RICE-1121-GSELLA-DUBAR' });
  await dubarItem.getByText('about 1/2 to 3/4 of a grain').waitFor();
  await dubarItem.getByText('100640').waitFor();
  await page.getByRole('button', { name: 'Add items' }).click();
  await page.getByText('0 items added; 10 were already there').first().waitFor();
  await page.screenshot({ path: `${OUT}/29-items.png`, fullPage: false });
  step('basmati preset: 1121 golden sella adds 10 items (Dubar 100640, its length band); running it again adds nothing');

  // Production plan: tomorrow's shift A for 1121; one plan per shift and variety; edited, then removed.
  const tomorrow = new Date(Date.now() + 5.5 * 3600e3 + 864e5).toISOString().slice(0, 10);
  await page.goto(BASE + '/plan');
  await page.getByRole('heading', { name: 'Production plan' }).waitFor();
  const planForm = page.locator('form', { has: page.getByRole('button', { name: 'Add plan' }) });
  await planForm.getByLabel('Day').fill(tomorrow);
  await planForm.getByLabel('Shift').selectOption('A');
  await planForm.getByLabel('Variety').fill('1121');
  await planForm.getByLabel('Paddy to mill (MT)').fill('60');
  await planForm.getByRole('button', { name: 'Add plan' }).click();
  await page.getByText('Plan saved').first().waitFor();
  const cell = page.getByTestId(`plan-${tomorrow}-A-1121`);
  await cell.getByText('Upcoming').waitFor();
  await planForm.getByLabel('Day').fill(tomorrow);
  await planForm.getByLabel('Variety').fill('1121');
  await planForm.getByLabel('Paddy to mill (MT)').fill('20');
  await planForm.getByRole('button', { name: 'Add plan' }).click();
  await page.getByText(/already has a plan for 1121/).first().waitFor();
  await cell.getByRole('button', { name: 'Edit' }).click();
  await page.getByLabel('Paddy to mill (MT)').fill('65');
  await page.getByRole('button', { name: 'Save changes' }).click();
  await cell.getByText(/65 MT at 62%/).waitFor();
  await page.screenshot({ path: `${OUT}/30-plan.png`, fullPage: false });
  await cell.getByRole('button', { name: 'Remove' }).click();
  await page.getByText('Plan removed').first().waitFor();
  await page.getByTestId(`plan-${tomorrow}-A-1121`).waitFor({ state: 'detached', timeout: 10000 }).catch(() => { throw new Error('removed plan still shown'); });
  step("production plan: tomorrow's shift A for 1121 (60 MT, 62%); a second plan for the shift refused; changed to 65 MT; removed");

  // Grades in production (through the API, as the floor's tablet would), then grade-wise yield and the bank statement.
  const otok = await tokenFor('OWNER');
  const api = async (method, path, body) => { const r = await fetch(BASE + path, { method, headers: { 'content-type': 'application/json', authorization: 'Bearer ' + otok }, body: body ? JSON.stringify(body) : undefined });
    const t = await r.text(); return { status: r.status, body: t ? JSON.parse(t) : null }; };
  const me = (await api('GET', '/api/v1/me')).body, plantId = me.plants[0].id;
  const paddy = (await api('GET', `/api/v1/stock/plants/${plantId}/balance`)).body.find((x) => x.item.startsWith('PADDY') && x.qty_mt >= 1);
  if (!paddy) throw new Error('no paddy in stock for the grades step');
  const gv = 'PB1509';   // a variety only this step mills, so its yield is this lot's alone (yield pools a variety's lots)
  await api('POST', '/api/v1/items/presets', { variety: gv, process: 'RAW', basmati: true });
  const glot = (await api('POST', '/api/v1/production/lots', { plantId, kind: 'MILLING', variety: gv, plannedMt: 1, machine: 'Line 1' })).body;
  await api('POST', `/api/v1/production/lots/${glot.id}/inputs`, { location: paddy.location, item: paddy.item, kg: 1000 });
  const wrongGrade = await api('POST', `/api/v1/production/lots/${glot.id}/outputs`, { fraction: 'HEAD_RICE', kg: 100, location: 'Godown A', item: `RICE-${gv}-DUBAR` });
  if (wrongGrade.status !== 422 || !/cannot record head rice/.test(wrongGrade.body.detail)) throw new Error('Dubar accepted as head rice: ' + JSON.stringify(wrongGrade.body));
  for (const [fraction, kg, item] of [['HEAD_RICE', 600, `RICE-${gv}-FULL`], ['BROKEN', 90, `RICE-${gv}-DUBAR`], ['BROKEN', 40, `RICE-${gv}-MONGRA`], ['BRAN', 80, null], ['HUSK', 180, null]]) {
    const r = await api('POST', `/api/v1/production/lots/${glot.id}/outputs`, { fraction, kg, location: 'Godown A', item });
    if (r.status !== 200) throw new Error(`output ${fraction} refused: ` + JSON.stringify(r.body));
  }
  const closedG = await api('POST', `/api/v1/production/lots/${glot.id}/close`, {});
  if (closedG.status !== 200) throw new Error('grade lot not closed: ' + JSON.stringify(closedG.body));
  await page.goto(BASE + '/reports');
  await page.getByLabel('From', { exact: true }).first().fill(ist(30));
  const dubarRow = page.getByTestId(`grade-${gv}-RICE-${gv}-DUBAR`);
  await dubarRow.getByText('9.0%').waitFor();
  await page.getByText('Grade-wise yield').first().scrollIntoViewIfNeeded();
  await page.screenshot({ path: `${OUT}/31-grade-yield.png`, fullPage: false });
  await page.goto(BASE + '/bank');
  await page.getByTestId('drawing-power').waitFor();
  await page.locator('tr', { hasText: `RICE-${gv}-DUBAR` }).getByText('no rate').waitFor();
  await page.screenshot({ path: `${OUT}/32-bank.png`, fullPage: false });
  step(`grades: ${gv} lot milled into full grain, Dubar 9% and Mongra (Dubar refused as head rice); grade-wise yield shown; bank statement with drawing power, Dubar flagged without a rate`);

  // WhatsApp and SMS: the owner enters the provider details and API key; the key is never shown again; a test is sent.
  await page.goto(BASE + '/messaging');
  await page.getByLabel('Phone number ID').fill('123456789012345');
  await page.getByLabel('Approved template name').fill('daily_summary');
  await page.getByLabel('Send to (mobile numbers)').fill('+91 98480 22338, 09876501234');
  await page.getByLabel('API key').fill('EAAGmocksecretvalue-5678');
  await page.getByLabel(/Send the daily summary automatically/).check();
  await page.getByRole('button', { name: 'Save', exact: true }).click();
  await page.getByText('Messaging settings saved').first().waitFor();
  if (await page.getByLabel('API key').inputValue() !== '') throw new Error('the key stayed in the field');
  if (!(await page.getByLabel('API key').getAttribute('placeholder'))?.includes('••••5678')) throw new Error('key hint not shown');
  if ((await page.content()).includes('EAAGmocksecretvalue')) throw new Error('the API key appears in the page');
  await page.getByRole('button', { name: 'Send test' }).click();
  await page.getByText('Sent to 2 numbers').first().waitFor();
  await page.getByRole('button', { name: "Send today's summary now" }).click();
  await page.locator('tr', { hasText: 'DAILY' }).first().getByText('SENT').waitFor();
  await page.screenshot({ path: `${OUT}/33-messaging.png`, fullPage: false });
  step('WhatsApp: provider, template, two numbers and the API key saved; the key shown only as ••••5678 and nowhere in the page; test and daily summary sent and logged');

  // Analytics: forecast (or why not yet), paddy cover, weekly trends, performance by shift and machine.
  await page.goto(BASE + '/analytics');
  await page.getByRole('heading', { name: 'Analytics' }).waitFor();
  await page.getByText(/Week of \d{4}-\d{2}-\d{2}|Not enough history: at least 8 weeks/).first().waitFor();
  await page.getByTestId('cover').getByText(/MT in stock, milling .* MT a day/).waitFor();
  for (const k of ['arrivals_mt', 'milled_mt', 'head_yield_pct', 'paddy_cost_per_qtl', 'rice_price_per_qtl', 'kwh_per_mt']) await page.getByTestId(`trend-${k}`).waitFor();
  await page.getByTestId('perf-Line 1').waitFor();
  await page.screenshot({ path: `${OUT}/34-analytics.png`, fullPage: true });
  step('analytics: arrivals forecast (or the reason there is none yet), paddy cover, six weekly trends, performance by shift and machine (Line 1)');

  // Final accounts: P&L, a balanced balance sheet and trial balance; the mill's own Rent account; a rent journal lowers profit by its amount.
  await page.goto(BASE + '/ledger');
  const profitOf = async () => Number((await page.getByTestId('net-profit').innerText()).replace(/[^0-9.-]/g, ''));
  const before = await (async () => { await page.getByTestId('net-profit').waitFor(); return profitOf(); })();
  await page.getByRole('button', { name: 'Balance sheet' }).click();
  await page.getByTestId('bs-check').getByText('Balanced: assets equal liabilities and capital.').waitFor();
  await page.getByRole('button', { name: 'Trial balance' }).click();
  await page.getByTestId('tb-check').getByText('Debits equal credits.').waitFor();
  await page.getByRole('button', { name: 'Chart of accounts' }).click();
  await page.getByLabel('Code').fill('6100'); await page.getByLabel('Name', { exact: true }).fill('Rent'); await page.getByLabel('Kind').selectOption('EXPENSE');
  await page.getByRole('button', { name: 'Add account' }).click();
  await page.getByText('Account 6100 added').first().waitFor();
  await page.getByRole('button', { name: 'Journal', exact: true }).click();
  await page.getByLabel('Narration').fill('Rent for November');
  await page.getByLabel('Account on line 1').selectOption('6100'); await page.getByLabel('Debit on line 1').fill('25000');
  await page.getByLabel('Account on line 2').selectOption('1110'); await page.getByLabel('Credit on line 2').fill('20000');
  if (await page.getByRole('button', { name: 'Post entry' }).isEnabled()) throw new Error('an unbalanced journal could be posted');
  await page.getByLabel('Credit on line 2').fill('25000');
  await page.getByRole('button', { name: 'Post entry' }).click();
  await page.getByText(/Journal JV-\d{5} posted/).first().waitFor();
  await page.getByRole('button', { name: 'Profit and loss' }).click();
  await page.getByRole('cell', { name: /^Rent/ }).first().waitFor();   // the cell reads 'Rent' with its group under it
  const after = await profitOf();
  if (Math.round((before - after) * 100) !== 2500000) throw new Error(`profit moved by ${before - after}, not 25,000`);
  await page.getByRole('button', { name: 'Balance sheet' }).click();
  await page.getByTestId('bs-check').getByText('Balanced: assets equal liabilities and capital.').waitFor();
  await page.getByTestId('advance-1210').getByText(/advances paid were not recorded in MillOS/).waitFor();   // the demo adjusts advances it never recorded paying
  await page.screenshot({ path: `${OUT}/35-final-accounts.png`, fullPage: false });
  step('final accounts: balance sheet and trial balance balanced; Rent account added; an unbalanced journal cannot be posted; ₹25,000 rent lowers profit by exactly that and the books still balance');


  if (errors.length) throw new Error('page errors: ' + errors.join(' | '));
  console.log(`\nE2E passed. Screenshots in ${OUT}/`);
} catch (e) {
  if (e instanceof RealStackDone && !errors.length) {
    console.log('\nE2E passed against the real stack (gate flow); module screens run in the mock pass.');
  } else {
    failed = true;
    const msg = e instanceof RealStackDone ? 'page errors: ' + errors.join(' | ') : e.message;
    console.error('\nE2E FAILED:', msg);
    if (process.env.GITHUB_ACTIONS) console.log(`::error title=Browser e2e${process.env.E2E_BASE ? ' (real stack)' : ' (mock)'}::${String(msg).replace(/\s+/g, ' ').slice(0, 900)}`);
  }
} finally {
  await browser.close();
  stopAll();
  process.exit(failed ? 1 : 0);
}
