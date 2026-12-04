const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs/promises');
const os = require('node:os');
const path = require('node:path');
const { spawn } = require('node:child_process');
const { once } = require('node:events');
const { chromium } = require(process.env.PLAYWRIGHT_MODULE || 'playwright');
const { tracks, history } = require('./year-recap-fixture.cjs');

test(
  'December posters open, animate, export, respect settings and expire while open',
  { timeout: 90000 },
  async (t) => {
    const dir = await fs.mkdtemp(path.join(os.tmpdir(), 'pain-year-'));
    const data = path.join(dir, 'data');
    await fs.mkdir(data);
    const files = {
      library: { tracks },
      stats: history(2026),
      'network-preferences': { autoUpdates: false },
      'genre-preferences': { enabled: false },
      'lyrics-preferences': { enabled: false },
      'discord-presence': { enabled: false }
    };
    for (const [file, value] of Object.entries(files))
      await fs.writeFile(path.join(data, file + '.json'), JSON.stringify(value));
    const child = spawn(
      process.execPath,
      [
        '-e',
        "const server=require('./src/server');server.once('listening',()=>process.send(server.address().port))"
      ],
      {
        cwd: path.join(__dirname, '..'),
        stdio: ['ignore', 'ignore', 'pipe', 'ipc'],
        env: {
          ...process.env,
          OPEN_BROWSER: 'false',
          PAIN_DATA_DIR: dir,
          PAIN_DISCOVERY: 'false',
          PAIN_PULSEFLOW_AUTO_INDEX: 'false'
        }
      }
    );
    let browser;
    t.after(async () => {
      await browser?.close();
      if (child.exitCode === null && child.signalCode === null) {
        const end = once(child, 'exit');
        child.kill();
        await end;
      }
      await fs.rm(dir, { recursive: true, force: true });
    });
    const [port] = await once(child, 'message', { signal: AbortSignal.timeout(10000) });
    browser = await chromium.launch({ executablePath: process.env.CHROMIUM_PATH, headless: true });
    const page = await browser.newPage({ viewport: { width: 1366, height: 900 } });
    page.setDefaultTimeout(7500);
    const errors = [];
    page.on('pageerror', (err) => errors.push(err.message));
    const base = 'http://127.0.0.1:' + port;
    await page.addInitScript(() => localStorage.setItem('pain_lang', 'ru'));
    await page.clock.setFixedTime(new Date(2026, 11, 3, 12));
    await page.goto(base);
    const open = page.locator('[data-recap-open]').first();
    await open.click();
    const view = page.frameLocator('#recapDialog iframe');
    const poster = view.locator('#poster');
    await poster.waitFor().catch(async (err) => {
      throw Error(
        err.message + ' | ' + JSON.stringify(errors) + ' | ' + (await view.locator('body').innerText())
      );
    });
    assert.equal(await view.locator('#chapters button').count(), 17);
    const readImage = () => poster.evaluate((canvas) => canvas.toDataURL());
    const firstFrame = await readImage();
    await page.waitForTimeout(1200);
    assert.notEqual(await readImage(), firstFrame);
    const previewDir = process.env.RECAP_PREVIEWS;
    if (previewDir) {
      await fs.mkdir(previewDir, { recursive: true });
      await page.screenshot({ path: path.join(previewDir, 'desktop.png') });
    }
    for (const [width, height] of [
      [1914, 1079],
      [1366, 768],
      [900, 650],
      [768, 460],
      [390, 800]
    ]) {
      await page.setViewportSize({ width, height });
      const box = await page.locator('#recapDialog').boundingBox();
      assert.ok(
        Math.abs(2 * box.x + box.width - width) <= 2 && Math.abs(2 * box.y + box.height - height) <= 2,
        'centered dialog ' + width
      );
      const dimensions = await poster.evaluate((canvas) => {
        const bounds = (id) => document.getElementById(id).getBoundingClientRect();
        const p = canvas.getBoundingClientRect(),
          footer = bounds('save');
        return {
          p: p.toJSON(),
          stage: bounds('stage').toJSON(),
          footer: footer.toJSON(),
          height: innerHeight,
          scroll: document.documentElement.scrollHeight
        };
      });
      const { p, stage, footer } = dimensions;
      assert.ok(
        p.top >= stage.top - 1 &&
          p.bottom <= stage.bottom + 1 &&
          p.bottom <= footer.top &&
          footer.bottom <= dimensions.height + 1 &&
          dimensions.scroll <= dimensions.height + 1,
        'poster fits ' + JSON.stringify(dimensions)
      );
      if (previewDir && width === 1914)
        await page.screenshot({ path: path.join(previewDir, 'centered-desktop.png') });
    }
    await page.setViewportSize({ width: 1366, height: 900 });
    await page.emulateMedia({ reducedMotion: 'reduce' });
    const images = new Set();
    for (let i = 0; i < 17; i++) {
      await view.locator('#chapters button').nth(i).click();
      assert.equal(await view.locator('#position').textContent(), i + 1 + ' / 17');
      const url = await readImage();
      images.add(url);
      if (previewDir)
        await fs.writeFile(
          path.join(previewDir, 'slide-' + String(i + 1).padStart(2, '0') + '.png'),
          Buffer.from(url.split(',')[1], 'base64')
        );
    }
    assert.equal(images.size, 17);
    const downloaded = page.waitForEvent('download');
    await view.locator('#save').click();
    const file = await downloaded.catch(async (e) => {
      throw Error(
        e.message + ' | ' + (await view.locator('#announcement').textContent()) + ' | ' + errors.join(',')
      );
    });
    assert.equal(file.suggestedFilename(), 'PAIN-2026-17-final.png');
    const bytes = await fs.readFile(await file.path());
    assert.equal(bytes.subarray(1, 4).toString(), 'PNG');
    assert.equal(bytes.readUInt32BE(16), 1080);
    assert.equal(bytes.readUInt32BE(20), 1920);
    if (previewDir) await fs.writeFile(path.join(previewDir, 'year-poster.png'), bytes);
    await page.setViewportSize({ width: 390, height: 800 });
    await view.locator('#back').click();
    assert.equal(await view.locator('#position').textContent(), '16 / 17');
    for (const id of ['poster', 'back', 'next', 'save', 'close']) {
      const rect = await view.locator('#' + id).boundingBox();
      assert.ok(
        rect && rect.x >= 0 && rect.x + rect.width <= 391 && rect.y >= 0 && rect.y + rect.height <= 801,
        id + ': ' + JSON.stringify(rect)
      );
    }
    if (previewDir) await page.screenshot({ path: path.join(previewDir, 'mobile.png') });
    await view.locator('#close').click();
    await page.setViewportSize({ width: 1366, height: 900 });
    await page.locator('#settingsToggleBtn').click();
    const switchLabel = page.locator('label[for="recapEnabled"]');
    await switchLabel.click();
    assert.equal(await open.isVisible(), false);
    await page.reload();
    await page.locator('#settingsToggleBtn').click();
    assert.equal(await page.locator('#recapEnabled').isChecked(), false);
    await switchLabel.click();
    await page.locator('#settingsDoneBtn').click();
    await open.click();
    await poster.waitFor();
    await view.locator('#close').press('Escape');
    await page.clock.install({ time: new Date(2026, 11, 31, 23, 59, 50) });
    await page.reload();
    await open.click();
    await poster.waitFor();
    await page.clock.fastForward(11000);
    assert.equal(await open.isVisible(), false);
    assert.equal(await page.locator('#recapDialog[open]').count(), 0);
    assert.deepEqual(errors, []);
  }
);
