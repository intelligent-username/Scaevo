// Run with Node and playwright-core on NODE_PATH.
const assert = require('node:assert/strict');
const path = require('node:path');
const { pathToFileURL } = require('node:url');
const { chromium } = require('playwright-core');

const url = pathToFileURL(path.resolve(__dirname, '../notes/ui/scaevo-style-guide.html')).href;

(async () => {
  const browser = await chromium.launch({ executablePath: process.env.CHROME_PATH });
  try {
    const page = await browser.newPage({ viewport: { width: 1440, height: 1000 } });
    await page.goto(url);
    await page.locator('#deviceWidth').fill('800');

    const result = await page.evaluate(() => {
      const phone = document.querySelector('.rail').getBoundingClientRect();
      const settings = document.querySelector('.guide').getBoundingClientRect();
      const verificationLink = document.querySelector('.bar a');
      return {
        phoneRight: phone.right,
        settingsLeft: settings.left,
        verificationHref: verificationLink.getAttribute('href'),
        verificationDecoration: getComputedStyle(verificationLink).textDecorationLine
      };
    });

    assert.ok(result.phoneRight <= result.settingsLeft, `Phone overlaps settings: ${JSON.stringify(result)}`);
    assert.equal(result.verificationHref, '../../.opencode/skills/verify-scaevo/notes/Verification.html');
    assert.equal(result.verificationDecoration, 'underline');
    console.log('Desktop layout and verification link passed', result);
  } finally {
    await browser.close();
  }
})().catch(error => {
  console.error(error);
  process.exitCode = 1;
});
