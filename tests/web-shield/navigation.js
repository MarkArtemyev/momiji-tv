// Run with node tests/web-shield/navigation.js. Uses the actual home assets and page navigation script.
'use strict';
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { chromium } = require('playwright');

const assets = path.resolve(__dirname, '../../momiji-browser/app/src/main/assets');
const home = 'https://appassets.androidplatform.net/assets/home/';
const pageScript = path.join(assets, 'browser/page.js');
const store = fs.readFileSync(path.join(assets, '../java/app/momiji/tv/Store.kt'), 'utf8');
const tiles = [...store.matchAll(/Tile\("([^"]+)", "([^"]+)"\)/g)].map(([, title, url]) => ({ title, url }));
const recent = Array.from({ length: 12 }, (_, i) => ({
  title: 'Серия ' + (i + 1) + ' — Возвращение домой',
  url: 'https://show' + i + '.example/watch?season=1&ep=' + i + '#play',
}));
const state = { tiles, recent, resume: recent[0], engine: 'yandex', reducedMotion: true, rememberRecent: true, historyAvailable: true };

async function checkHome(page, commands, width) {
  const render = changes => page.evaluate(d => window.momiji.render(d), { ...state, ...changes });
  const press = key => page.keyboard.press(key);
  const focused = () => page.evaluate(() => document.activeElement.id);
  const back = async () => assert.equal(await page.evaluate(() => window.momiji.back()), true);
  const snapshot = async name => {
    if (process.env.MOMIJI_CAPTURE_DIR) {
      await page.screenshot({ path: path.join(process.env.MOMIJI_CAPTURE_DIR, 'nav-' + name + '-' + width + '.png') });
    }
  };
  const command = async (name, params = {}) => {
    for (let i = 0; !commands.length && i < 20; i++) await page.waitForTimeout(25);
    assert.deepEqual(commands.splice(0), ['momiji://' + name + (Object.keys(params).length ? '?' + new URLSearchParams(params) : '')]);
  };
  const hold = async repeat => {
    await page.keyboard.down('Enter');
    await page.waitForTimeout(600);
    if (repeat) await page.keyboard.down('Enter');
    await page.keyboard.up('Enter');
    await command('menu');
    assert.equal(await page.locator('#confirm').isVisible(), false);
  };
  await page.goto(home + 'index.html');
  await render();
  await page.waitForSelector('#scene.art');
  await page.evaluate(() => document.fonts.ready);
  assert.equal(await page.locator('#tiles .ico svg').count(), 12);
  assert.ok(await page.evaluate(() => document.querySelector('#winter').naturalWidth >= 1500));
  // Match the TV's initial input configuration, including a stationary pointer after layout.
  await page.evaluate(() => window.momiji.setInputMode('keys'));
  await page.dispatchEvent('body', 'pointermove', { pointerType: 'mouse', movementX: 0, movementY: 0 });
  assert.equal(await focused(), 'search', 'A stationary pointer must not steal the initial D-pad focus');
  assert.equal(await page.locator('#tiles button').count(), 12);
  assert.equal(await page.locator('#recent button').count(), 12);
  assert.equal(await page.locator('#resume span').textContent(), state.resume.title);
  assert.equal(await page.locator('#engine').textContent(), 'Поиск: Яндекс');
  assert.ok(await page.evaluate(() => {
    const main = document.querySelector('main');
    return main.scrollHeight === innerHeight && main.scrollWidth === innerWidth &&
      [...document.querySelectorAll('header button, .searchrow button, .tile, footer button')].every(button => {
        const b = button.getBoundingClientRect();
        return b.left >= 0 && b.top >= 0 && b.right <= innerWidth && b.bottom <= innerHeight;
      });
  }), 'All home controls should fit within the TV viewport at ' + width);
  await snapshot('home');
  assert.equal(await page.locator('#snow').isVisible(), false);
  await page.focus('#landscape');
  await press('Enter');
  assert.ok(await page.evaluate(() => document.documentElement.classList.contains('landscape')));
  await press('Enter');
  assert.equal(await focused(), 'landscape');
  assert.ok(await page.evaluate(() => !document.documentElement.classList.contains('landscape')));
  await press('Enter');
  await back();
  await page.focus('#search');
  await hold(true);
  await press('Enter');
  await command('search');
  await press('ArrowUp');
  assert.equal(await focused(), 'resume');
  await press('Enter');
  await command('resume');
  await page.focus('#search');
  await press('ArrowRight');
  await press('ArrowRight');
  assert.equal(await focused(), 'menu');
  await press('Enter');
  await command('menu');
  await press('ArrowDown');
  assert.ok(await page.locator('.tile:focus').count());
  await hold(false);
  await press('ArrowDown');
  await press('ArrowDown');
  assert.ok(await page.locator('#recent button:focus').count());
  await press('ArrowDown');
  assert.ok(await page.locator('footer button:focus').count());
  for (let i = 0; i < 5; i++) await press('ArrowLeft');
  assert.equal(await focused(), 'edit');
  await press('Enter');
  await snapshot('edit');
  await press('Enter');
  assert.equal(await focused(), 'no');
  await back();
  assert.ok(await page.locator('.tile:focus').count());
  await press('Enter');
  await press('ArrowLeft');
  await press('Enter');
  await command('remove', { url: tiles[0].url });
  await render({ tiles: tiles.slice(1) });
  assert.equal(await page.locator('.tile:focus').getAttribute('data-key'), 't:' + tiles[1].url);
  await press('Enter');
  await render({ tiles: tiles.slice(2) });
  assert.equal(await page.locator('#confirm').isVisible(), false, 'A data refresh cancels outstanding confirmations');
  await page.locator('#recent button').first().focus();
  for (let i = 1; i < recent.length; i++) await press('ArrowRight');
  assert.equal(await page.locator('#recent button:focus').getAttribute('data-key'), 'r:' + recent.at(-1).url);
  assert.ok(await page.evaluate(() => {
    const rect = document.activeElement.getBoundingClientRect();
    const row = document.querySelector('#recent').getBoundingClientRect();
    return rect.left >= row.left && rect.right <= row.right;
  }), 'The last recent page must be fully visible');
  await press('Enter');
  await press('ArrowLeft');
  await press('Enter');
  await command('forget', { url: recent.at(-1).url });
  await render({ recent: recent.slice(0, -1) });
  assert.equal(await page.locator('#recent button:focus').getAttribute('data-key'), 'r:' + recent.at(-2).url);
  await back();
  assert.equal(await focused(), 'edit');
  await press('ArrowRight');
  await press('Enter');
  assert.equal(await focused(), 'remember');
  await snapshot('history');
  await press('Enter');
  await command('remember', { enabled: 0 });
  await render({ rememberRecent: false });
  assert.equal(await page.locator('#resume').isVisible(), false);
  assert.equal(await page.locator('#recent button').count(), 0);
  assert.equal(await focused(), 'remember');
  await press('Enter');
  await command('remember', { enabled: 1 });
  await render();
  await press('ArrowRight');
  await press('Enter');
  assert.equal(await focused(), 'no');
  await back();
  assert.equal(await focused(), 'clear');
  await press('Enter');
  await press('ArrowLeft');
  await press('Enter');
  await command('clear-recent');
  await render({ recent: [], resume: null });
  assert.equal(await focused(), 'history');
  assert.equal(await page.locator('#recentWrap').isVisible(), false);
  assert.equal(await page.locator('#resume').isVisible(), false);
  assert.ok(await page.evaluate(() => Array.from(document.querySelectorAll('#tiles .name, footer span, #search span'))
    .every(el => el.clientWidth >= el.scrollWidth)), 'Default labels must fit without truncation');
  if (width === 1280) {
    await render({ reducedMotion: false, recent: [], resume: null });
    await page.waitForFunction(() => document.getElementById('snow').width > 500);
    const hasSnow = () => page.evaluate(() => {
      const c = document.getElementById('snow');
      return c.getContext('2d').getImageData(0, 0, c.width, c.height).data.some(v => v);
    });
    await page.waitForTimeout(250);
    assert.ok(await hasSnow());
    await page.evaluate(() => window.momiji.setActive(false));
    await page.waitForTimeout(100);
    assert.equal(await hasSnow(), false, 'Hidden WebView must stop rendering particles');
    await page.evaluate(() => window.momiji.setActive(true));
    await page.waitForTimeout(250);
    assert.ok(await hasSnow());
  }
  await render({ historyAvailable: false });
  assert.equal(await page.locator('#history').isDisabled(), true);
  assert.equal(await page.locator('#recent button').count(), 0);
  assert.equal(await focused(), 'search');
  await snapshot('offline');
  assert.equal(await page.evaluate(() => window.momiji.back()), false);
  await render({ tiles: [], recent: [], resume: null });
  assert.equal(await page.locator('#edit').isVisible(), false);
  await page.click('#history');
  await page.click('#done');
  await page.click('#menu');
  await command('menu');
}

async function checkCarousel(page, width, rowWidth) {
  await page.goto('https://show.example/carousel');
  await page.evaluate(w => {
    const row = document.querySelector('#row');
    row.style.width = w + 'px';
    for (let i = 0; i < 10; i++) {
      const button = document.createElement('button');
      button.id = 'card' + i;
      button.style.cssText = 'flex:0 0 320px;height:160px';
      row.appendChild(button);
    }
  }, rowWidth);
  await page.addScriptTag({ path: pageScript });
  await page.evaluate(() => { window.__momijiPage.configure({ focus: true, pointer: false }); document.querySelector('#card0').focus(); });
  for (const direction of [1, -1]) {
    for (let i = direction === 1 ? 1 : 8; i >= 0 && i <= 9; i += direction) {
      await page.waitForTimeout(100);
      await page.keyboard.press(direction === 1 ? 'ArrowRight' : 'ArrowLeft');
      const position = await page.evaluate(() => {
        const b = document.activeElement.getBoundingClientRect();
        return { id: document.activeElement.id, left: b.left, right: b.right, pageScroll: scrollX };
      });
      assert.equal(position.id, 'card' + i, 'D-pad stalled in ' + rowWidth + 'px carousel / ' + width + 'px viewport');
      assert.ok(position.left >= 0 && position.right <= rowWidth, 'The focused card must be visible inside the carousel');
      assert.equal(position.pageScroll, 0);
      if (i === 6 && direction === 1) {
        // Long OK opens a native toolbar. On return the item must still own OK,
        // without clicking on keydown or scrolling the row back to its beginning.
        await page.evaluate(() => {
          const card = document.activeElement;
          card.dataset.clicks = '0';
          card.onclick = () => card.dataset.clicks = String(Number(card.dataset.clicks) + 1);
          window.__momijiPage.configure({ focus: true, pointer: true, toolbar: true });
        });
        assert.equal(await page.locator('[data-momiji-focus]').count(), 0);
        await page.evaluate(() => window.__momijiPage.configure({ focus: true, pointer: false }));
        assert.equal(await page.locator('#card6:focus[data-momiji-focus]').count(), 1, 'Toolbar lost the selected card');
        await page.keyboard.down('Enter');
        assert.equal(await page.locator('#card6').getAttribute('data-clicks'), '0');
        await page.keyboard.up('Enter');
        assert.equal(await page.locator('#card6').getAttribute('data-clicks'), '1');
      }
    }
  }
}

(async () => {
  const browser = await chromium.launch({ executablePath: process.env.MOMIJI_CHROMIUM || undefined });
  try {
    const page = await browser.newPage();
    const commands = [], errors = [], external = [];
    page.on('pageerror', e => errors.push(e.message));
    const cdp = await page.context().newCDPSession(page);
    await cdp.send('Page.enable');
    cdp.on('Page.frameRequestedNavigation', e => { if (e.url.startsWith('momiji:')) commands.push(e.url); });
    await page.route('**/*', async route => {
      const url = route.request().url();
      if (url.startsWith(home) && ['index.html', 'style.css', 'app.js', 'winter.webp',
        'brands.js', 'winter.js', 'fonts/Lora.ttf', 'fonts/Manrope.ttf'].includes(url.slice(home.length))) {
        return route.fulfill({ path: path.join(assets, 'home', url.slice(home.length)) });
      }
      if (url === 'https://show.example/carousel') {
        return route.fulfill({ contentType: 'text/html', body: '<body style="margin:0"><div id="row" style="display:flex;overflow-x:auto"></div></body>' });
      }
      external.push(url);
      await route.abort();
    });
    for (const [width, height] of [[960, 540], [1280, 720], [1920, 1080]]) {
      await page.setViewportSize({ width, height });
      await checkHome(page, commands, width);
      for (const w of [width, 650]) await checkCarousel(page, width, w);
      console.log('Home and D-pad navigation OK at ' + width + 'x' + height);
    }
    assert.deepEqual(external, [], 'The start page must work without external requests');
    assert.deepEqual(errors, []);
  } finally {
    await browser.close();
  }
})().catch(error => { console.error(error); process.exitCode = 1; });
