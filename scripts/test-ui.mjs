// Automated end-to-end UI test suite using Playwright (no repo node_modules required).
// Usage:
//   npm install --no-save playwright && npx playwright install chromium
//   BASE_URL=http://localhost:8080 node scripts/test-ui.mjs

import { createRequire } from 'node:module';

const BASE_URL = process.env.BASE_URL || 'http://localhost:8080';
const ADMIN_USER = process.env.APP_ADMIN_USERNAME || 'admin';
const ADMIN_PASS = process.env.APP_ADMIN_PASSWORD || 'admin123';

let chromium;
try {
  const require = createRequire(import.meta.url);
  ({ chromium } = require('playwright'));
} catch {
  console.error('Playwright is not installed. Run:\n  npm install --no-save playwright && npx playwright install chromium');
  process.exit(1);
}

function assert(cond, msg) {
  if (!cond) throw new Error('UI ASSERT FAILED: ' + msg);
  console.log('PASS:', msg);
}

const browser = await chromium.launch({ headless: true });
const page = await browser.newPage({ viewport: { width: 1280, height: 900 } });
const consoleErrors = [];
const expected404Pattern = /\/api\/v1\/candidates\/\d+\/(whereabouts|compensation)$/;
page.on('console', (msg) => {
  if (msg.type() !== 'error') return;
  const text = msg.text();
  const url = msg.location()?.url || '';
  if (expected404Pattern.test(url) && text.includes('status of 404')) return;
  consoleErrors.push(url ? `${text} [${url}]` : text);
});
page.on('pageerror', (err) => {
  consoleErrors.push(`pageerror: ${err.message}`);
});

try {
  // 1. Login screen
  await page.goto(BASE_URL, { waitUntil: 'networkidle' });
  assert(await page.locator('#view-login').isVisible(), 'Login screen visible');
  await page.fill('#login-username', ADMIN_USER);
  await page.fill('#login-password', ADMIN_PASS);
  await page.click('#login-submit');
  await page.waitForSelector('#view-list:not([hidden])');
  await page.waitForSelector('#candidate-tbody tr[data-row-id]', { timeout: 5000 });
  assert(await page.locator('#candidate-tbody tr[data-row-id]').count() > 0, 'Directory table populated');

  // 2. Import modal regression guard (no Download sample CSV button)
  await page.click('#open-csv-btn');
  await page.waitForSelector('#csv-modal[open]');
  assert((await page.locator('#download-sample-csv-btn').count()) === 0, 'Download sample CSV button removed');
  await page.click('#csv-modal [data-close-dialog="csv-modal"]');

  // 3. Export CSV button shows confirmation alert before download
  assert(await page.locator('#export-csv-btn').isVisible(), 'Export CSV button visible for ADMIN');
  await page.click('#export-csv-btn');
  await page.waitForSelector('#confirm-modal[open]');
  const exportTitle = await page.locator('#confirm-modal-title').textContent();
  assert(exportTitle && exportTitle.includes('Export candidates'), 'Export confirmation alert shown');
  await page.click('#confirm-modal [data-close-dialog="confirm-modal"]');

  // 4. Add candidate drawer defaults yearsExperience to 0
  await page.click('#open-add-btn');
  await page.waitForSelector('#candidate-drawer[open]');
  const defaultExp = await page.locator('#form-experience').inputValue();
  assert(defaultExp === '0', `Default yearsExperience is "0" (got "${defaultExp}")`);

  const stamp = Date.now();
  await page.fill('#form-first-name', 'UiTest');
  await page.fill('#form-last-name', 'Candidate');
  await page.fill('#form-email', `uitest-${stamp}@example.test`);
  await page.fill('#form-title', 'Automation Engineer');
  await page.fill('#form-skills', 'Playwright, Java');
  await page.click('#candidate-form-submit');
  await page.waitForSelector('#candidate-drawer:not([open])', { state: 'hidden' });
  const createdRow = page.locator(`#candidate-tbody:has-text("uitest-${stamp}@example.test")`);
  await createdRow.waitFor({ state: 'visible', timeout: 5000 });
  assert(await createdRow.isVisible(), 'Created candidate appears in directory');

  // 5. Candidate Details layout: Whereabouts & Compensation are inside left column
  await page.locator(`#candidate-tbody tr:has-text("uitest-${stamp}@example.test") td:nth-child(3)`).click();
  await page.waitForSelector('#view-details:not([hidden])');
  const wbInLeft = await page.locator('.lg-col-span-8 #whereabouts-card').count();
  const compInLeft = await page.locator('.lg-col-span-8 #compensation-card').count();
  assert(wbInLeft === 1 && compInLeft === 1, 'Whereabouts & Compensation cards placed in left column');

  // 6. Archive cleanup & Sign out
  await page.click('#detail-archive-btn');
  await page.waitForSelector('#confirm-modal[open]');
  await page.click('#confirm-action-btn');
  await page.waitForSelector('#view-list:not([hidden])');

  await page.click('#sign-out-btn');
  await page.waitForSelector('#view-login:not([hidden])');
  assert(consoleErrors.length === 0, `No browser console errors (${consoleErrors.join('; ')})`);
  console.log('ALL UI AUTOMATION CHECKS PASSED.');
} finally {
  await browser.close();
}
