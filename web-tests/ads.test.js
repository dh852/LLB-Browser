// Runs ads.js in a real Chrome, like reader.test.js.
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');
const puppeteer = require('puppeteer-core');

const SCRIPT = fs.readFileSync(path.join(__dirname, '../app/src/main/assets/ads.js'), 'utf8');
let browser;

before(async () => {
  browser = await puppeteer.launch({ executablePath: process.env.CHROME || '/usr/bin/google-chrome', args: ['--no-sandbox'] });
});
after(() => browser.close());

async function open(html, csp) {
  const page = await browser.newPage();
  const meta = csp ? `<meta http-equiv="Content-Security-Policy" content="${csp}">` : '';
  await page.setContent(`<!doctype html>${meta}${html}`);
  await page.evaluate(SCRIPT);
  return page;
}
const isShown = (page, selector) => page.evaluate((s) => document.querySelector(s).checkVisibility(), selector);

test('hides by selectors, and a wrong one spoils nothing', async () => {
  const page = await open('<div class=ad>x</div><div id=text style="display:block!important">y</div><p class=promo style="display:block">z</p>', "style-src 'none'");
  await page.evaluate(() => window.__ads.hide(['.ad', 'div:strange(1)', '.promo']));
  assert.equal(await isShown(page, '.ad'), false);
  assert.equal(await isShown(page, '.promo'), false);
  assert.equal(await isShown(page, '#text'), true);
});

test('names are told once, also those that come later', async () => {
  const page = await open('<div class="a b"><svg class=c></svg></div><p id=d></p><form id=f><input name=id></form>');
  const names = () => page.evaluate(() => window.__ads.names());
  assert.deepEqual((await names()).sort(), ['#d', '#f', '.a', '.b', '.c']);
  assert.deepEqual(await names(), []);
  await page.evaluate(() => { document.querySelector('p').className = 'a late'; });
  assert.deepEqual(await names(), ['.late']);
  await page.evaluate(SCRIPT);
  assert.deepEqual(await names(), []);
});
