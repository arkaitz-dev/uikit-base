// The gallery's behaviour, checked in a real engine: what no JVM test can see. Run against a
// gallery served by `clojure -M:gallery [port]`:
//
//   PLAYWRIGHT_CORE=<path to playwright-core/index.mjs> node test/browser/gallery-check.mjs <engine> <url>
//
// <engine> is `webkit` or `chromium` (CHROMIUM=<executable> to use one Playwright did not
// install). Each engine runs natively and with the gaps of an older browser of the floor
// forced: `closedBy` deleted, anchor positioning faked away together with the stylesheet's
// anchor properties, which a browser without them would ignore. Invoker commands are on the
// floor (since 2026-11-28), so no mode takes them away. A dialog's `closedby` cannot be
// switched off from script, so the shim's decision is read from the Escape keydown's
// `defaultPrevented`. Prints `{engine url version modes {mode {check {pass … seen …}}} linked {mode
// {css js served}}}` as JSON: `linked`, the stylesheets and scripts the gallery's page linked in that
// mode, each with its integrity, and the SHA-256 of what the server answered for each.
const { webkit, chromium } = await import(process.env.PLAYWRIGHT_CORE || 'playwright-core');
const { inflateSync } = await import('node:zlib');

// The pixel rows of a PNG screenshot, RGB, so a check can see what no computed style says
// (a user agent's own image on a control's part).
function pixels(png) {
  let i = 8, w = 0, h = 0, bpp = 4; const idat = [];
  while (i < png.length) {
    const n = png.readUInt32BE(i), t = png.toString('latin1', i + 4, i + 8), c = png.subarray(i + 8, i + 8 + n); i += 12 + n;
    if (t === 'IHDR') { w = c.readUInt32BE(0); h = c.readUInt32BE(4); bpp = c[9] === 6 ? 4 : 3; }
    if (t === 'IDAT') idat.push(c);
  }
  const raw = inflateSync(Buffer.concat(idat)), st = w * bpp, rows = []; let prev = Buffer.alloc(st), o = 0;
  for (let y = 0; y < h; y++) {
    const f = raw[o++], line = Buffer.from(raw.subarray(o, o + st)); o += st;
    for (let x = 0; x < st; x++) {
      const a = x >= bpp ? line[x - bpp] : 0, b = prev[x], c = x >= bpp ? prev[x - bpp] : 0;
      const p = a + b - c, pa = Math.abs(p - a), pb = Math.abs(p - b), pc = Math.abs(p - c);
      line[x] = (line[x] + [0, a, b, (a + b) >> 1, pa <= pb && pa <= pc ? a : pb <= pc ? b : c][f]) & 255;
    }
    rows.push(line); prev = line;
  }
  return { w, h, at: (x, y) => [...rows[y].subarray(x * bpp, x * bpp + 3)].join(',') };
}

const [engine, url = 'http://localhost:3010/'] = process.argv.slice(2);
const base = `window.__err=[];addEventListener("error",e=>window.__err.push(String(e.message)));window.__csp=[];document.addEventListener("securitypolicyviolation",e=>window.__csp.push(e.violatedDirective));
  window.__esc=[];window.addEventListener('keydown',e=>{if(e.key==='Escape')window.__esc.push(e.defaultPrevented);});`;
const noClosedBy = `delete HTMLDialogElement.prototype.closedBy;`;
const noAnchor = `{const s=CSS.supports.bind(CSS); CSS.supports=(a,b)=>/anchor/.test(String(a))?false:s(a,b);}
  document.addEventListener('DOMContentLoaded',()=>{const sh=new CSSStyleSheet();
    sh.replaceSync('.ui-dropdown__menu,.ui-popover,.ui-tooltip{position-area:none;position-anchor:auto;position-try-fallbacks:none}');
    document.adoptedStyleSheets=[...document.adoptedStyleSheets,sh];});`;
const noScope = `{const s=CSS.supports.bind(CSS); CSS.supports=(a,b)=>/anchor-scope/.test(String(a))?false:s(a,b);}`;
const modes = { native: '', 'older-floor': noClosedBy + noAnchor, ...(engine === 'chromium' ? { 'anchor-without-scope': noScope } : {}) };

const type = { webkit, chromium }[engine];
if (!type) { console.error('engine: webkit or chromium'); process.exit(2); }
const launch = (opts = {}) => type.launch({ ...opts, ...(process.env.CHROMIUM && engine === 'chromium' ? { executablePath: process.env.CHROMIUM } : {}) });
// For a check that holds two shots equal byte for byte. Headless Chromium drawing with the GPU does
// not always draw one page the same twice (measured on 145, the same page in the same scheme: a
// gradient one level off in 94 pixels in 6 of 2600 shots, an icon's edge in 1 of 5040); without it,
// none in as many. WebKit needs no such browser.
let steadyBrowser = null;
const steadily = () => (steadyBrowser ??= launch({ args: ['--disable-gpu'] }).catch(e => { steadyBrowser = null; throw e; }));
// Headless Chromium hides scrollbars; one launched without that flag lays out a styled 15px one
// every time, so a page beside a scrollbar is measured there. Headless WebKit lays one out on
// the gallery's tall page in some runs and not others (measured: 1455 and 1470 for the same
// page), so it measures none; web-base's own check holds its side of it in WebKit.
const scrolling = engine === 'chromium'
  ? await type.launch({ ignoreDefaultArgs: ['--hide-scrollbars'], ...(process.env.CHROMIUM ? { executablePath: process.env.CHROMIUM } : {}) }) : null;
const result = { engine, url, modes: {} };

// Each mode in a browser of its own: headless WebKit, given every page of one mode and then of
// the next in one process, stops loading pages part way through the second (measured: 60 of 60
// with that mode alone, 20 of 60 after the native one, every page.goto timing out from one
// check on), which no reader's browser is ever asked to do. Within one mode too: one headless
// WebKit process loads no page after about sixty, closed or not (measured: the 63rd about:blank
// never loads, while the server still answers), so the pages each check opens fresh come from a
// browser of their own, replaced every 40 — a margin under the 62 measured.
for (const [mode, init] of Object.entries(modes)) {
  const browser = await launch();
  result.version = browser.version();
  const ctx = await browser.newContext({ viewport: { width: 1024, height: 768 } });
  await ctx.addInitScript(base + init);
  let spare = null, spareCtx = null, served = 0, relaunch = null, over = false; const retired = [];
  const context = async (b, opts = {}) => { const c = await b.newContext({ viewport: { width: 1024, height: 768 }, ...opts }); await c.addInitScript(base + init); return c; };
  // `own` gives the page a context of its own: page.clock is the context's, so a clock paused on
  // one page freezes every page the context opens after it (measured: their setTimeout never fired).
  // `opts` too: a context of its own with those options, such as a device scale to see a mark's shape.
  // A Chromium just launched draws no frames for up to seconds right after its first smooth
  // scroll's first frame (measured headless: the scroll, and rAF with it, stalled 0.2 to 3.2 s on
  // the first page of a fresh browser, never on a later one; gone with --disable-gpu). A spare is
  // therefore warmed by one smooth scroll run to its scrollend before any check gets a page.
  const warm = async (b) => {
    if (engine !== 'chromium') return;
    const c = await b.newContext(), w = await c.newPage();
    await w.setContent('<div id="s" style="overflow:auto;width:100px;height:50px"><div style="width:5000px;height:10px"></div></div>');
    const ended = await w.evaluate(() => new Promise(r => { const s = document.getElementById('s');
      s.addEventListener('scrollend', () => r(true), { once: true }); setTimeout(() => r(false), 10000); s.scrollTo({ left: 4000, behavior: 'smooth' }); }));
    await c.close();
    if (!ended) throw new Error('the spare Chromium ran no smooth scroll to its end in 10 s');
  };
  // A check given up at its hang guard goes on running, beside the ones after it and past the end of
  // its mode. Two that need a new browser at once share one launch, and none is launched once the
  // mode is over: a browser nobody closes keeps this process from ever exiting, its record written.
  const fresh = async (own = false, opts = null) => {
    // A browser retired after its 40th page may still hold a page a running check opened before
    // asking for this one (a check that opens a second page mid-way): it is closed once its last
    // page has gone, never under one.
    for (const old of [...retired]) if (retired.includes(old) && old.contexts().every(c => c.pages().length === 0)) { retired.splice(retired.indexOf(old), 1); await old.close(); }
    if (over) throw new Error('the mode is over: no page for a check that was given up');
    // A spare that failed to launch or warm is never kept, nor null retired: the next check gets a new one.
    if (spare && served === 40) { retired.push(spare); spare = null; }
    if (!spare) await (relaunch ??= (async () => {
      const b = await launch();
      try { await warm(b); spareCtx = await context(b); } catch (e) { await b.close(); throw e; }
      spare = b; served = 0;
    })().finally(() => { relaunch = null; }));
    served++;
    if (!(own || opts)) return spareCtx.newPage();
    // A context of its own goes when its page does, so none outlives the check that made it.
    const { steady = false, ...rest } = opts || {};
    const c = await context(steady && engine === 'chromium' ? await steadily() : spare, rest), page = await c.newPage(), close = page.close.bind(page);
    page.close = async (o) => { await close(o); await c.close(); };
    return page;
  };
  const p = await ctx.newPage();
  const errors = []; p.on('pageerror', e => errors.push(String(e)));
  await p.goto(url);
  const r = {};
  // A hang guard, never a pass criterion: Playwright's evaluate has no deadline of its own, and
  // one WebKit run stood on a single call for seventeen hours. The stderr line names the check.
  const check = async (name, f, pass) => {
    const began = Date.now(); let timer;
    const hang = new Promise((_, reject) => { timer = setTimeout(() => reject(new Error('HANG: no answer in 180 s')), 180000); });
    try { const seen = await Promise.race([f(), hang]); r[name] = { pass: pass(seen), seen }; }
    catch (e) { r[name] = { pass: false, seen: 'ERROR ' + String(e).split('\n')[0] }; }
    finally { clearTimeout(timer); console.error(mode, Date.now() - began, 'ms', name.slice(0, 60)); }
  };
  const isOpen = id => p.evaluate(id => document.getElementById(id).open, id);
  const popOpen = id => p.evaluate(id => document.getElementById(id).matches(':popover-open'), id);
  const opener = p.locator('button[commandfor=g-dialog][command=show-modal]').first();

  await check('badges: each outlined in its family\'s border, every kind still one line box high', async () => p.evaluate(() => {
    // The edge gives a status fill its shape on any canvas (a dark danger fill measured 1.37:1
    // from the background); it is taken back from the line, so a badge stands where it stood.
    const probe = v => { const d = document.createElement('div'); d.style.color = `var(${v})`; document.body.append(d); const c = getComputedStyle(d).color; d.remove(); return c; };
    const bs = [...document.querySelectorAll('.ui-badge')];
    return bs.map(b => {
      const cs = getComputedStyle(b), kind = (b.className.match(/ui-badge--(primary|success|danger|warning|info)/) || [])[1];
      return { kind: kind || 'neutral', h: b.getBoundingClientRect().height, box: parseFloat(cs.fontSize) * 1.6,
               edge: cs.borderTopWidth, ink: cs.borderTopColor === probe(kind ? `--ui-${kind}-border` : '--ui-border-strong') };
    });
  }), s => s.length >= 4 && s.some(b => b.kind === 'neutral') && s.filter(b => b.kind !== 'neutral').length >= 3
       && s.every(b => Math.abs(b.h - b.box) < 0.5 && b.edge === '1px' && b.ink));
  await check('dialog: opens by keyboard, Esc closes, focus returns to its button', async () => {
    await opener.focus(); await p.keyboard.press('Enter');
    const open = await isOpen('g-dialog'), inside = await p.evaluate(() => document.getElementById('g-dialog').contains(document.activeElement));
    await p.keyboard.press('Escape');
    return { open, inside, closed: !(await isOpen('g-dialog')), focus: await p.evaluate(() => document.activeElement?.matches('button[command=show-modal][commandfor=g-dialog]')) };
  }, s => s.open && s.inside && s.closed && s.focus);
  await check('dialog: centred in the viewport, inside a ui-stack as a page puts it', async () => {
    // Measured in Chrome: `.ui-stack > *` zeroed the user agent's auto margins and the modal
    // sat at the top of the window; no check looked at where it sat.
    await opener.click();
    const r = await p.locator('#g-dialog').boundingBox(), vw = 1024, vh = 768;
    const inStack = await p.evaluate(() => !!document.getElementById('g-dialog').closest('.ui-stack'));
    await p.keyboard.press('Escape');
    return { inStack, dy: Math.round(r.y - (vh - r.height) / 2), dx: Math.round(r.x - (vw - r.width) / 2) };
  }, s => s.inStack && Math.abs(s.dy) <= 1 && Math.abs(s.dx) <= 1);
  await check('dialog: a press on the backdrop closes, a drag out of it does not, the x closes', async () => {
    await opener.click(); await p.mouse.click(5, 5);
    const press = !(await isOpen('g-dialog'));
    await opener.click();
    const inp = await p.locator('#g-dialog input:not([type=hidden])').first().boundingBox();
    await p.mouse.move(inp.x + 5, inp.y + inp.height / 2); await p.mouse.down(); await p.mouse.move(5, 5, { steps: 5 }); await p.mouse.up();
    const drag = await isOpen('g-dialog');
    await p.locator('#g-dialog .ui-close').click();
    return { press, drag, x: !(await isOpen('g-dialog')) };
  }, s => s.press && s.drag && s.x);
  await check('static dialog: two Esc and a backdrop press leave it open, the x closes it', async () => {
    await p.locator('button[commandfor=g-static][command=show-modal]').click();
    await p.evaluate(() => { window.__esc = []; });
    await p.keyboard.press('Escape'); await p.waitForTimeout(50); await p.keyboard.press('Escape'); await p.mouse.click(5, 5);
    const holds = await isOpen('g-static'), esc = await p.evaluate(() => window.__esc);
    const native = await p.evaluate(() => 'closedBy' in HTMLDialogElement.prototype);
    await p.locator('#g-static .ui-close').click();
    return { holds, esc, native, x: !(await isOpen('g-static')) };
    // Where closedby is missing the script refuses each Esc itself (its keydown prevented);
    // where it is native the platform holds the dialog and the script prevents nothing.
  }, s => s.holds && s.x && JSON.stringify(s.esc) === JSON.stringify(s.native ? [false, false] : [true, true]));
  await check('static dialog: a popover inside closes on Esc, a modal stacked above closes on Esc', async () => {
    await p.evaluate(() => { const st = document.getElementById('g-static'); st.append(document.querySelector('.ui-popover-wrap'));
      const b = document.createElement('button'); b.id = 'stack'; b.setAttribute('commandfor', 'g-dialog'); b.setAttribute('command', 'show-modal'); st.append(b); });
    await p.locator('button[commandfor=g-static][command=show-modal]').click();
    await p.locator('#g-static button[popovertarget=g-pop]').click(); await p.waitForTimeout(80);
    await p.keyboard.press('Escape'); await p.waitForTimeout(50);
    const pop = !(await popOpen('g-pop')), held = await isOpen('g-static');
    // A static dialog that Esc closed holds no button to stack another from: say so, rather than
    // wait out the click's timeout on a button that is gone, a red that names nothing.
    if (!held) return { pop, held, stacked: 'not tried: the static dialog closed', still: false };
    await p.locator('#stack').click(); await p.waitForTimeout(50); await p.keyboard.press('Escape'); await p.waitForTimeout(50);
    const stacked = !(await isOpen('g-dialog')), still = await isOpen('g-static');
    await p.locator('#g-static .ui-close').click();
    return { pop, held, stacked, still };
  }, s => s.pop && s.held && s.stacked && s.still);
  // N4: an extra large dialog, one full screen below its breakpoint only, at the top above it.
  const tokenPx = (q, t) => q.evaluate((t) => { const d = document.createElement('div'); d.style.setProperty('inline-size', `var(--ui-spacing-${t})`);
    document.body.append(d); const w = d.getBoundingClientRect().width; d.remove(); return w; }, t);
  const shown = async (q, id) => { await q.locator(`#${id}-open`).evaluate(b => b.scrollIntoView({ block: 'center' })); await q.locator(`#${id}-open`).click();
    const seen = await q.evaluate((id) => { const d = document.getElementById(id), r = d.getBoundingClientRect(), c = getComputedStyle(d);
      const foot = d.querySelector(':scope > .ui-dialog__foot')?.getBoundingClientRect();
      return { open: d.open, x: r.x, y: r.y, w: r.width, h: r.height, border: c.borderTopWidth, radius: c.borderTopLeftRadius, vw: innerWidth, vh: innerHeight,
        footBottom: foot ? foot.bottom : null }; }, id);
    await q.keyboard.press('Escape'); return seen; };
  await check('dialog: extra large is 71.25rem, bounded by the window; full screen below its breakpoint only, and at the top, not in the middle, from it up; at the top a long one keeps its foot on the screen; a side sheet takes the kit\'s room on a phone', async () => {
    const q = await fresh(true); const s = { xl: {}, fs: {} }; const failed = [];
    try {
      // 360 and 1024 are where the window, not 71.25rem, bounds it: the user agent's own cap on a
      // modal (100% less 6px and 2em) would win there unless the kit lifts it.
      for (const width of [360, 1024, 1280, 1536]) {
        await q.setViewportSize({ width, height: 740 }); await q.goto(url);
        s.xl[width] = { ...(await shown(q, 'g-xl')), md: await tokenPx(q, 'md') };
      }
      for (const width of [360, 639, 640, 767, 768, 1023, 1024]) {
        await q.setViewportSize({ width, height: 740 }); await q.goto(url);
        const xl = await tokenPx(q, 'xl'), md = await tokenPx(q, 'md');
        for (const bp of ['sm', 'md', 'lg']) s.fs[`${bp}@${width}`] = { bp, width, xl, md, ...(await shown(q, `g-fs-${bp}`)) };
      }
      // A long dialog at the top keeps its foot on the screen; a side sheet takes the kit's room
      // at a phone's width, not the user agent's cap on a modal.
      for (const width of [360, 1024]) {
        await q.setViewportSize({ width, height: 740 }); await q.goto(url);
        s[`tall@${width}`] = { xl: await tokenPx(q, 'xl'), md: await tokenPx(q, 'md'), ...(await shown(q, 'g-top-tall')) };
      }
      await q.setViewportSize({ width: 360, height: 740 }); await q.goto(url);
      s.side = { xl: await tokenPx(q, 'xl'), ...(await shown(q, 'g-start')) };
    } finally { await q.close(); }
    const below = { sm: 640, md: 768, lg: 1024 };
    for (const width of [360, 1024]) {
      const t = s[`tall@${width}`];
      if (!t.open || t.vw !== width) { failed.push(`tall-setup@${width}`); continue; }
      // Witness: as tall as it may be, so the bound is what is read.
      if (Math.abs(t.y - t.xl) > 0.5) failed.push(`tallTop@${width} (${t.y})`);
      if (Math.abs(t.y + t.h - (t.vh - t.md)) > 0.5) failed.push(`tallBottom@${width} (bottom ${t.y + t.h}, ${t.vh - t.md} wanted)`);
      // The foot itself on the screen: its bottom is the dialog's, less its 1px edge, not scrolled away.
      if (t.footBottom === null || Math.abs(t.footBottom - (t.y + t.h - 1)) > 0.5) failed.push(`foot@${width} (${t.footBottom})`);
    }
    if (!s.side.open || Math.abs(s.side.w - Math.min(384, s.side.vw - s.side.xl)) > 0.5) failed.push(`side@360 (${s.side.w})`);
    for (const [w, x] of Object.entries(s.xl)) {
      // Witnesses: the window is the width asked, and the dialog opened.
      if (x.vw !== Number(w) || !x.open) { failed.push(`xl-setup@${w}`); continue; }
      if (Math.abs(x.w - Math.min(1140, x.vw - 2 * x.md)) > 0.5) failed.push(`xl@${w} (${x.w})`);
    }
    for (const [k, f] of Object.entries(s.fs)) {
      if (f.vw !== f.width || !f.open) { failed.push(`fs-setup:${k}`); continue; }
      const full = f.width < below[f.bp];
      if (full) {
        if (!(f.x === 0 && f.y === 0 && f.w === f.vw && f.h === f.vh && f.border === '0px' && f.radius === '0px')) failed.push(`full:${k}`);
      } else {
        // Full screen where it should be boxed is named as such, before the height witness.
        if (f.x === 0 && f.w === f.vw) { failed.push(`fullAbove:${k}`); continue; }
        // Witness: short enough that "not in the middle" means something.
        if (!(f.h < f.vh - 2 * f.xl)) { failed.push(`tall:${k}`); continue; }
        if (Math.abs(f.w - Math.min(512, f.vw - 2 * f.md)) > 0.5 || f.border !== '1px') failed.push(`boxed:${k}`);
        if (Math.abs(f.y - f.xl) > 0.5) failed.push(`top:${k} (${f.y}, ${f.xl} wanted)`);
      }
    }
    return { ...s, failed };
  }, s => s.failed.length === 0);
  // N4: a button that replaces its dialog, by the platform's invoker commands.
  await check('dialog: a replacing button closes its own dialog and opens the next, and the focus goes back to what opened the first, by Esc and by the close button, opened by key and by mouse, alone and from inside another modal', async () => {
    const q = await fresh(true); const s = { runs: [] }; const failed = [];
    try {
      await q.goto(url);
      s.native = await q.evaluate(() => 'commandForElement' in HTMLButtonElement.prototype);
      // Whether the button a click lands on already holds the focus: WebKit's mouse rounds are
      // the ones only the script can answer, and only while that stays false (asserted below).
      await q.evaluate(() => window.addEventListener('click', (e) => { const b = e.target.closest('button'); if (b) window.__focusedAtClick = document.activeElement === b; }, true));
      // Opened from the keyboard, the engine itself hands the focus back in both (the first's
      // close restores it to the opener before the second's showModal records it). Opened by a
      // mouse click, WebKit never focused the button, so only the script's record of who opened
      // the first can give it back: those rounds are what the script's lines answer for. The
      // host rounds open the first from inside another modal, which must stay open and keep
      // the focus's way back: the first's opener is inside it. They run first, so the last round
      // leaves a visible opener behind for the scripted probe below to be lured by.
      const rounds = [['esc', 'mouse', 'host'], ['close', 'key', 'host'], ['esc', 'key'], ['close', 'key'], ['esc', 'mouse'], ['close', 'mouse']];
      for (const [how, by, host] of rounds) {
       const name = `${how}/${by}${host ? '/host' : ''}`;
       try {
        // A round that left a dialog open would make the next round's opener inert and its click
        // wait out Playwright's timeout, a red that names nothing: each round starts with none
        // open, and what the last one left is already in its own labels. The close events of
        // the leftovers are awaited, bounded, so none lands in the new round's record.
        await q.evaluate(() => Promise.race([Promise.all([...document.querySelectorAll('dialog[open]')].map(d => {
          const p = new Promise(r => d.addEventListener('close', r, { once: true })); d.close(); return p; })), new Promise(r => setTimeout(r, 2000))]));
        await q.evaluate(() => { window.__closed = []; ['g-host', 'g-first', 'g-second'].forEach(id => document.getElementById(id).addEventListener('close', () => window.__closed.push(id), { once: true })); });
        await q.evaluate(() => { document.activeElement?.blur(); window.__focusedAtClick = null; });
        if (host) { const h = q.locator('#g-host-open'); await h.evaluate(b => b.scrollIntoView({ block: 'center' })); await h.focus(); await q.keyboard.press('Enter'); }
        const openerId = host ? 'g-host-first' : 'g-first-open';
        const opener = q.locator(`#${openerId}`); await opener.evaluate(b => b.scrollIntoView({ block: 'center' }));
        if (by === 'key') { await opener.focus(); await q.keyboard.press('Enter'); } else await opener.click({ timeout: 2000 });
        const focusedAtClick = await q.evaluate(() => window.__focusedAtClick);
        const first = await q.evaluate(() => document.getElementById('g-first').open);
        await q.locator('#g-next').click({ timeout: 2000 });
        // The first's close event is a queued task, and the focus is handed back after it: wait
        // for it, bounded, then read. DELIBERATE: a timeout is not thrown here but read below,
        // where firstStays and secondCloses name it.
        await q.waitForFunction(() => window.__closed.includes('g-first'), null, { timeout: 2000 }).catch(() => {});
        const after = await q.evaluate(() => ({ first: document.getElementById('g-first').open, second: document.getElementById('g-second').open, host: document.getElementById('g-host').open,
          modals: document.querySelectorAll(':modal').length, inside: document.getElementById('g-second').contains(document.activeElement) }));
        if (how === 'esc') await q.keyboard.press('Escape'); else await q.locator('#g-second .ui-close').click({ timeout: 2000 });
        await q.waitForFunction(() => window.__closed.includes('g-second'), null, { timeout: 2000 }).catch(() => {});
        const end = await q.evaluate((id) => ({ second: document.getElementById('g-second').open, host: document.getElementById('g-host').open,
          back: document.activeElement === document.getElementById(id),
          focus: document.activeElement?.id || document.activeElement?.tagName, closed: window.__closed.slice() }), openerId);
        s.runs.push({ how: name, by, host: !!host, focusedAtClick, first, after, end });
       } catch (e) { s.runs.push({ how: name, stuck: String(e.message).split('\n')[0] }); }
      }
      // A dialog the page opens by script, after a round through the buttons, names no opener:
      // its close must not send the focus to the button of a dialog closed long before.
      s.scripted = await q.evaluate(() => new Promise((resolve) => {
        document.querySelectorAll('dialog[open]').forEach(d => d.close()); document.activeElement?.blur();
        const d = document.getElementById('g-second'); d.showModal();
        d.addEventListener('close', () => setTimeout(() => resolve({ focus: document.activeElement?.id || document.activeElement?.tagName }), 0), { once: true });
        d.close(); setTimeout(() => resolve({ focus: 'timeout' }), 2000); }));
    } finally { await q.close(); }
    for (const r of s.runs) {
      if (r.stuck) { failed.push(`stuck:${r.how} (${r.stuck})`); continue; }
      if (!r.first) { failed.push(`opened:${r.how}`); continue; }
      if (engine === 'webkit' && r.by === 'mouse' && r.focusedAtClick !== false) failed.push(`mouse-setup:${r.how} (focused at click: ${r.focusedAtClick})`);
      if (r.after.first) failed.push(`firstStays:${r.how}`);
      if (!(r.after.second && r.after.modals === (r.host ? 2 : 1) && r.after.inside)) failed.push(`second:${r.how} (${r.after.modals} modal)`);
      if (r.host && !(r.after.host && r.end.host)) failed.push(`hostStays:${r.how}`);
      if (r.end.second || !r.end.closed.includes('g-second')) failed.push(`secondCloses:${r.how}`);
      if (!r.end.back) failed.push(`focusBack:${r.how} (on ${r.end.focus})`);
    }
    if (s.scripted.focus === 'g-first-open' || s.scripted.focus === 'timeout') failed.push(`scripted (on ${s.scripted.focus})`);
    // Witness of the path taken: the platform's commands, in every mode (both engines have
    // them, measured), so the script's part is the opener it keeps; the mutants measure that.
    if (!s.native) failed.push('native');
    return { ...s, failed };
  }, s => s.failed.length === 0);
  await check('forms: fields apart by the kit\'s spacing without ui-form, a form of only a button left inline', async () => {
    // Measured in the user's Chrome: a post-form without ui-form drew its fields touching (0px).
    return await p.evaluate(() => {
      const f = document.querySelector('#forms form'), kids = [...f.children].filter(e => e.type !== 'hidden');
      const md = (() => { const d = document.createElement('div'); d.style.setProperty('inline-size', 'var(--ui-spacing-md)');
        document.body.append(d); const w = d.getBoundingClientRect().width; d.remove(); return w; })();
      const gaps = kids.slice(1).map((e, i) => Math.round(e.getBoundingClientRect().top - kids[i].getBoundingClientRect().bottom));
      // A form of only a button, an action in a row, is never made a stack of its own.
      const actions = [...document.querySelectorAll('form.ui-action')].map(a => getComputedStyle(a).display);
      return { uiForm: f.classList.contains('ui-form'), md: Math.round(md), gaps: [...new Set(gaps)], actions: [...new Set(actions)] };
    });
  }, s => !s.uiForm && s.md > 0 && s.gaps.length === 1 && s.gaps[0] === s.md && s.actions.length > 0 && !s.actions.includes('grid'));
  // Measured twice: wide, where the three choices fit and must share one row, and at 320px, where
  // they do not and must wrap inside the group. Room is each choice's natural width, read off a
  // hidden copy, so a layout that stretches the choices never passes for a narrow window. The
  // inline text field beside them is the control: the new rule is the radio group's alone.
  const radioRows = (q) => q.evaluate(() => {
    const rect = (e) => { if (!e) return null; const r = e.getBoundingClientRect(); return { top: r.top, bottom: r.bottom, left: r.left, right: r.right, width: r.width, height: r.height }; };
    const token = (t) => { const d = document.createElement('div'); d.style.setProperty('inline-size', `var(--ui-spacing-${t})`);
      document.body.append(d); const w = d.getBoundingClientRect().width; d.remove(); return w; };
    const natural = (e) => { const c = e.cloneNode(true); c.querySelectorAll('[id]').forEach(n => n.removeAttribute('id'));
      Object.assign(c.style, { position: 'absolute', visibility: 'hidden', inlineSize: 'max-content' });
      document.body.append(c); const w = c.getBoundingClientRect().width; c.remove(); return w; };
    const group = (id) => { const fs = document.getElementById(id)?.closest('fieldset'); if (!fs) return { found: false };
      const choices = [...fs.querySelectorAll(':scope > .ui-field__choice')];
      return { found: true, cls: [...fs.classList], clientWidth: fs.clientWidth, box: rect(fs), legend: rect(fs.querySelector(':scope > legend')),
        hint: rect(fs.querySelector(':scope > .ui-field__hint')), error: rect(fs.querySelector(':scope > .ui-field__error')),
        choices: choices.map(rect), natural: choices.map(natural) }; };
    const input = document.getElementById('find'), field = input?.closest('.ui-field');
    return { inline: group('plan-0'), plain: group('size-0'), md: token('md'), sm: token('sm'), xs: token('xs'), width: innerWidth,
      field: field ? { cls: [...field.classList], label: rect(field.querySelector('.ui-field__label')), control: rect(input) } : null };
  });
  const radioVerdict = (s, wide) => {
    const g = s.inline, c = g.choices || [], q = s.plain.choices || [], f = s.field;
    const room = (g.natural || []).reduce((w, x) => w + x, 0) + 2 * s.md;
    const witness = {
      groups: g.found && s.plain.found && g.cls.includes('ui-field--group') && g.cls.includes('ui-field--inline') && !s.plain.cls.includes('ui-field--inline'),
      counts: c.length === 3 && q.length === 2,
      sized: [g.legend, g.hint, g.error, ...c, ...q].every(r => r && r.width > 0 && r.height > 0),
      tokens: s.md > s.sm && s.sm > s.xs && s.xs > 0, window: s.width === (wide ? 1024 : 320),
      [wide ? 'room' : 'crowded']: wide ? room < g.clientWidth : room > g.clientWidth,
      field: !wide || (f && f.cls.includes('ui-field--inline') && !f.cls.includes('ui-field--group') && f.label?.width > 0 && f.control?.width > 0) };
    const failed = Object.keys(witness).filter(k => !witness[k]).map(k => 'witness:' + k);
    if (failed.length) return { failed, ...s };
    const top = Math.min(...c.map(r => r.top)), bottom = Math.max(...c.map(r => r.bottom)), same = (a, b) => Math.round(a) === Math.round(b);
    const next = c.slice(1).map((r, i) => [c[i], r]);
    const layout = {
      order: g.legend.bottom <= g.hint.top && g.hint.bottom <= top && bottom <= g.error.top,
      fullRows: same(g.hint.width, g.clientWidth) && same(g.error.width, g.clientWidth),
      rhythm: same(top - g.hint.bottom, s.xs) && same(g.error.top - bottom, s.xs),
      inside: c.every(r => r.left >= g.box.left - 0.5 && r.right <= g.box.right + 0.5),
      natural: c.every((r, i) => same(r.width, g.natural[i])),
      plainStacked: q[1].top >= q[0].bottom };
    if (wide) Object.assign(layout, {
      row: next.every(([a, b]) => b.top < a.bottom && b.bottom > a.top && b.left >= a.right),
      gap: next.every(([a, b]) => same(b.left - a.right, s.md)),
      fieldBeside: f.control.top < f.label.bottom && f.control.bottom > f.label.top && same(f.control.left - f.label.right, s.sm) });
    else Object.assign(layout, {
      wrapped: next.some(([a, b]) => b.top >= a.bottom),
      rowGap: next.filter(([a, b]) => b.top >= a.bottom).every(([a, b]) => same(b.top - a.bottom, s.xs)) });
    failed.push(...Object.keys(layout).filter(k => !layout[k]));
    return { failed, ...s };
  };
  await check('radio group: inline, its radios side by side apart by the kit\'s gap, legend, hint and error each on a row of their own; the plain group still stacked', async () =>
    radioVerdict(await radioRows(p), true), s => s.failed.length === 0);
  await check('button-group: an open confirm leaves its neighbours their own height', async () => {
    // Measured in academy: a confirm opened in a group stretched the Edit beside it.
    const g = p.locator('#g-group-confirm');
    await g.scrollIntoViewIfNeeded();
    const edit = g.locator('a.ui-btn').first(), before = (await edit.boundingBox()).height;
    await g.locator('summary').click(); await p.waitForTimeout(100);
    const open = await g.locator('details').evaluate(d => d.open), after = (await edit.boundingBox()).height;
    await g.locator('summary').click();
    return { open, before: Math.round(before), after: Math.round(after) };
  }, s => s.open && s.before > 0 && s.before === s.after);
  await check('meter: its fill and its track are the palette\'s, the fill the track\'s whole height', async () => {
    // Measured in the user's Chrome: the user agent's grey and yellow gradients showed under
    // the kit's colours, and Blink centred a fill half the track's height.
    // On a page of its own: Playwright's element screenshot injects a <style> in WebKit,
    // whatever its options (measured), which the CSP refuses; the gallery's page stays clean.
    const q = await fresh(); await q.goto(url);
    const m = q.locator('meter').first();
    await m.scrollIntoViewIfNeeded();
    const want = await q.evaluate(() => Object.fromEntries(['--ui-warning-border', '--ui-surface-alt'].map(v => {
      const d = document.createElement('div'); d.style.setProperty('background-color', `var(${v})`); document.body.append(d);
      const c = getComputedStyle(d).backgroundColor.match(/\d+/g).slice(0, 3).join(','); d.remove(); return [v, c]; })));
    const img = pixels(await m.screenshot()), mid = [2, Math.floor(img.h / 2), img.h - 3];
    await q.close();
    const fill = mid.map(y => img.at(Math.floor(img.w * 0.3), y)), track = mid.map(y => img.at(Math.floor(img.w * 0.9), y));
    return { fill, track, want };
  }, s => s.fill.every(c => c === s.want['--ui-warning-border']) && s.track.every(c => c === s.want['--ui-surface-alt']));
  await check('offcanvas: the top and bottom sheets span the width at their edge, as tall as their content', async () => {
    const sheet = async (id) => {
      await p.locator(`button[commandfor=${id}][command=show-modal]`).click();
      const s = await p.evaluate((id) => { const d = document.getElementById(id), r = d.getBoundingClientRect();
        const content = [...d.children].reduce((h, c) => h + c.getBoundingClientRect().height, 0);
        return { open: d.matches(':modal'), left: r.left, width: r.width, top: r.top, bottom: r.bottom, height: r.height, content: Math.round(content) }; }, id);
      await p.keyboard.press('Escape'); return { ...s, closed: !(await isOpen(id)) };
    };
    return { top: await sheet('g-top'), bottom: await sheet('g-bottom') };
  }, s => [s.top, s.bottom].every(x => x.open && x.closed && x.left === 0 && x.width === 1024 && x.height < 400 && Math.abs(Math.round(x.height) - x.content) <= 1)
       && s.top.top === 0 && s.bottom.bottom === 768);
  await check('offcanvas: responsive from md, closed, its body in the page under its title alone, no close, its link reachable, its button hidden', async () => {
    return p.evaluate(() => {
      const d = document.getElementById('g-side'), r = d.getBoundingClientRect(), link = d.querySelector('a');
      const before = d.previousElementSibling.previousElementSibling.getBoundingClientRect(); link.focus();
      return { open: d.open, display: getComputedStyle(d).display, position: getComputedStyle(d).position, inFlow: Math.round(r.top) >= Math.round(before.bottom),
        head: getComputedStyle(d.querySelector('.ui-dialog__head')).display, close: getComputedStyle(d.querySelector('.ui-close')).display,
        linkShown: link.getBoundingClientRect().height > 0, focused: document.activeElement === link,
        button: getComputedStyle(document.querySelector('button[commandfor=g-side][command=show-modal]')).display, border: getComputedStyle(d).borderTopWidth };
    });
  }, s => !s.open && s.display === 'block' && s.position === 'static' && s.inFlow && s.head === 'flex' && s.close === 'none' && s.linkShown && s.focused && s.button === 'none' && s.border === '0px');
  await check('offcanvas: the end sheet at the inline end, full height', async () => {
    await p.locator('button[commandfor=g-end][command=show-modal]').click();
    const b = await p.locator('#g-end').boundingBox(); await p.keyboard.press('Escape');
    return { right: Math.round(b.x + b.width), height: Math.round(b.height), closed: !(await isOpen('g-end')) };
  }, s => s.right === 1024 && s.height === 768 && s.closed);
  await check('tabs-nav: vertical, its items a column on one line at the inline end, the current one\'s rail on it; pills draw neither', async () => {
    const look = (label) => p.evaluate((label) => {
      const nav = document.querySelector(`nav[aria-label="${label}"]`); nav.scrollIntoView();
      const ul = nav.querySelector('ul'), ur = ul.getBoundingClientRect(), us = getComputedStyle(ul);
      const items = [...ul.querySelectorAll('a')].map(a => a.getBoundingClientRect());
      const cur = ul.querySelector('a[aria-current="page"]'), cr = cur.getBoundingClientRect(), after = getComputedStyle(cur, '::after');
      const probe = document.createElement('div'); probe.style.color = 'var(--ui-primary-border)'; document.body.append(probe);
      const primary = getComputedStyle(probe).color; probe.remove();
      return { stacked: items.every((r, i) => i === 0 || (Math.round(r.top) >= Math.round(items[i - 1].bottom) && Math.round(r.left) === Math.round(items[0].left))),
        lineEnd: us.borderRightWidth, lineBottom: us.borderBottomWidth, lineColour: us.borderRightColor,
        rail: after.content !== 'none' ? { width: after.borderRightWidth, colour: after.borderRightColor === primary,
          // The rail's own box, in the link's padding box: its right edge on the line's inner side.
          right: Math.round(cr.left + parseFloat(after.left) + parseFloat(after.width) + parseFloat(after.borderRightWidth)) === Math.round(ur.right - parseFloat(us.borderRightWidth)) && Math.round(cr.right) === Math.round(ur.right - parseFloat(us.borderRightWidth)), height: Math.round(parseFloat(after.height)) === Math.round(cr.height) } : null,
        shadow: getComputedStyle(cur).boxShadow, fill: getComputedStyle(cur).backgroundColor };
    }, label);
    return { tabs: await look('Vertical views'), pills: await look('Vertical pills') };
  }, s => s.tabs.stacked && s.tabs.lineEnd === '1px' && s.tabs.lineBottom === '0px' && s.tabs.rail?.width === '2px' && s.tabs.rail.colour
       && s.tabs.rail.right && s.tabs.rail.height && s.tabs.shadow === 'none'
       && s.pills.stacked && s.pills.lineEnd === '0px' && s.pills.lineBottom === '0px' && s.pills.rail === null && s.pills.fill !== 'rgba(0, 0, 0, 0)');
  await check('dropdown: below its button at the inline start, closed by Esc', async () => {
    const dd = p.locator('button[popovertarget=g-menu]');
    await dd.scrollIntoViewIfNeeded(); await dd.click(); await p.waitForTimeout(150);
    const b = await dd.boundingBox(), m = await p.locator('#g-menu').boundingBox();
    const open = await popOpen('g-menu'); await p.keyboard.press('Escape');
    return { open, below: Math.round(m.y - (b.y + b.height)), dx: Math.round(m.x - b.x), closed: !(await popOpen('g-menu')) };
  }, s => s.open && s.below >= 0 && s.below <= 8 && s.dx === 0 && s.closed);
  await check('tooltip: shown on hover and focus, above, reachable by the pointer, hidden on leave and Esc', async () => {
    const trig = p.locator('.ui-tooltip-wrap > :first-child');
    await trig.scrollIntoViewIfNeeded();
    const tb = await trig.boundingBox();
    await p.mouse.move(tb.x + tb.width / 2, tb.y + tb.height / 2); await p.waitForTimeout(150);
    const hover = await popOpen('g-tip'), t = await p.locator('#g-tip').boundingBox();
    await p.mouse.move(t.x + t.width / 2, t.y + t.height / 2, { steps: 4 }); await p.waitForTimeout(400);
    const reachable = await popOpen('g-tip');
    await p.mouse.move(5, 760); await p.waitForTimeout(400);
    const leaves = !(await popOpen('g-tip'));
    await trig.focus(); await p.waitForTimeout(100);
    const focus = await popOpen('g-tip'); await p.keyboard.press('Escape');
    return { hover, above: Math.round(tb.y - (t.y + t.height)), reachable, leaves, focus, esc: !(await popOpen('g-tip')) };
  }, s => s.hover && s.above >= 0 && s.above <= 8 && s.reachable && s.leaves && s.focus && s.esc);
  await check('carousel: no scrollbar of its own once its buttons drive it, one without them', async () => {
    // Measured in the user's Chrome: the viewport's overlay scrollbar flashed at every slide.
    // Without the script the row is scrolled by hand, and the bar says it scrolls.
    const bar = (label) => p.locator(`section.ui-carousel[aria-label=${label}] .ui-carousel__viewport`).evaluate(v => getComputedStyle(v).scrollbarWidth);
    const driven = await bar('Featured');
    await p.evaluate(() => { document.querySelector('section.ui-carousel[aria-label=Still] .ui-carousel__controls').hidden = true; });
    const bare = await bar('Still');
    await p.evaluate(() => { document.querySelector('section.ui-carousel[aria-label=Still] .ui-carousel__controls').hidden = false; });
    return { driven, bare };
  }, s => s.driven === 'none' && s.bare !== 'none');
  await check('carousel: rotating until the focus enters it, then two quick Next presses move two slides', async () => {
    const c = p.locator('section.ui-carousel[aria-label=Featured]');
    await c.scrollIntoViewIfNeeded(); await p.mouse.move(5, 5);
    const shown = await c.locator('.ui-carousel__controls').isVisible();
    const rotating = () => c.evaluate(el => el.hasAttribute('data-ui-rotating'));
    const before = await rotating();
    // The focus in its viewport stops the rotation for good, so no tick of its own races
    // the presses below (measured: one did, between reading `from` and the first press). It is
    // given without scrolling: a focus() that scrolls, landing mid-way through the rotation's
    // smooth scroll, stops it dead between two slides in both engines (measured in Chromium 145
    // 6 of 6, a click, Tab and Shift+Tab 0 of 6; in WebKit 26.4 too), and the script then sends
    // the row on to the slide aimed at, a second scroll this check would have to wait out. That
    // is the next check's subject. The row is already in view.
    await c.locator('.ui-carousel__viewport').evaluate(v => v.focus({ preventScroll: true })); await p.waitForTimeout(1300);
    const stopped = !(await rotating());
    const at = () => c.locator('.ui-carousel__viewport').evaluate(v => [Math.round(Math.abs(v.scrollLeft) / v.clientWidth), v.children.length]);
    // A tick just before the focus may have started the long scroll back from the last slide to
    // the first, which outlasts the wait above; read mid-way, the row is at a slide the script
    // is not counting from (measured: read at the second, the script aiming at the first, two
    // presses rightly ended at the third). So the row is read once it rests on a slide's start:
    // twice at the same place, 150 ms apart, within 6 s.
    const rested = await c.locator('.ui-carousel__viewport').evaluate(v => new Promise(done => { let last = -1, reads = 0;
      const timer = setInterval(() => { const a = Math.abs(v.scrollLeft), onSlide = Math.abs(a - Math.round(a / v.clientWidth) * v.clientWidth) <= 1;
        if (onSlide && a === last) { clearInterval(timer); done(true); } else if (++reads > 40) { clearInterval(timer); done(false); }
        last = a; }, 150); }));
    const [from, n] = await at();
    // The second press must come before the first one's scroll ends, or counting from the scroll
    // would pass too: each click takes the count of the viewport's scrollends as it lands, and
    // where the row is. The second must land where a count from the row's rounded position ends
    // elsewhere than two slides on (`apart`): anywhere but nearest the next slide. From the last
    // slide the row crosses two on its way to the first, so a press past half a slide still
    // tells the two apart (measured in WebKit on a slow machine: at 0.62, a count from there
    // ending at the third slide, not the second).
    const motion = await p.evaluate(() => matchMedia('(prefers-reduced-motion: reduce)').matches);
    await c.evaluate(el => { const v = el.querySelector('.ui-carousel__viewport'); el.__ends = 0; el.__atClick = [];
      el.__posAt = [];
      v.addEventListener('scrollend', () => el.__ends++); el.querySelector('.ui-carousel__next').addEventListener('click', () => { el.__atClick.push(el.__ends); el.__posAt.push(Math.abs(v.scrollLeft) / v.clientWidth); }, { capture: true }); });
    // Two presses of the mouse at one point, the second as soon as the row has moved: a locator's
    // click waits for the button to hold still first, long enough on a slow machine for the
    // second to land too late, and two with no wait land before the row moves, where WebKit
    // never reports the end mid-scroll a press in flight has to outlive.
    const nb = await c.locator('.ui-carousel__next').boundingBox(), nx = nb.x + nb.width / 2, ny = nb.y + nb.height / 2;
    await p.mouse.move(nx, ny); const moved = c.locator('.ui-carousel__viewport').evaluate(v => new Promise(done => { v.addEventListener('scroll', () => done(true), { once: true }); setTimeout(() => done(false), 5000); }));
    await p.mouse.click(nx, ny); const inFlight = await moved;
    await p.mouse.click(nx, ny); await p.waitForTimeout(1300);
    const ends = await c.evaluate(el => ({ atClick: el.__atClick, posAt: el.__posAt, total: el.__ends }));
    const apart = (Math.round(ends.posAt[1]) + 1) % n !== (from + 2) % n;
    return { shown, before, stopped, rested, motion, ends, inFlight, apart, from, n, to: (await at())[0] };
  }, s => s.shown && s.before && s.stopped && s.rested && !s.motion && s.ends.atClick.length === 2 && s.ends.atClick[1] === s.ends.atClick[0]
        && s.ends.posAt.length === 2 && s.inFlight && s.ends.posAt[1] !== s.from && s.apart && s.ends.total >= 1 && s.to === (s.from + 2) % s.n);
  await check('carousel: a focus that scrolls, landing mid the rotation\'s scroll, leaves the row at rest on the slide aimed at', async () => {
    // A focus() that scrolls, given in the task after a scroll event of the rotation's smooth
    // scroll, stops that scroll dead between two slides in both engines, mandatory snap or not
    // (measured unfixed: 12 of 12 in Chromium 145, 4 of 4 in WebKit 26.4, ltr and rtl; given
    // within the scroll event itself, or in the next frame, the engine finishes on a slide). A
    // host's script or an assistive technology can focus the viewport so. The press stays
    // pending, so the row must go on to the slide the rotation aimed at, and its indicator mark it.
    const failed = [], seen = {};
    // A frame late can carry the row past the middle before the focus lands, where the rest is
    // still judged, or draw no event mid the scroll at all, where no focus was given. Either way
    // the cell is arranged again, on a page of its own; five in a row are a red.
    const cells = [['ltr', 1], ['rtl', 1]];
    for (const [dir, attempt] of cells) {
      const again = (why) => { (seen.leaps ??= []).push(`${dir}: ${why}`); if (attempt < 5) cells.push([dir, attempt + 1]); return attempt < 5; };
      const q = await fresh(true, { reducedMotion: 'no-preference' }); await q.goto(url);
      const c = q.locator('section.ui-carousel[aria-label=Featured]');
      await c.evaluate((el, dir) => { el.dir = dir; }, dir); await c.scrollIntoViewIfNeeded(); await q.mouse.move(5, 5);
      const s = seen[dir] = await c.evaluate(el => new Promise(done => {
        const v = el.querySelector('.ui-carousel__viewport'), w = v.clientWidth, on = () => el.hasAttribute('data-ui-rotating');
        const marks = () => [...el.querySelectorAll('.ui-carousel__indicator')].flatMap((b, i) => b.getAttribute('aria-current') ? [i] : []);
        // The slide whose start is nearest the viewport's, by the same 1px reading as the script's.
        const nearest = () => { const edge = v.getBoundingClientRect().left + v.clientLeft;
          return [...v.children].map((sl, k) => ({ k, off: Math.abs(sl.getBoundingClientRect().left - edge) })).sort((a, b) => a.off - b.off)[0]; };
        const out = { motion: matchMedia('(prefers-reduced-motion: reduce)').matches, rotating0: on(), dirSeen: getComputedStyle(v).direction, w, offEnds: 0, focus: null };
        v.addEventListener('scrollend', () => { const n = nearest(); if (!out.focus && el.uiAt !== 0 && n.off <= 1 && n.k === el.uiAt) out.passed = true; if (n.off > 1 && !out.offEnds++) out.stoppedNear = n.k; });
        // At rest wherever it is: three equal reads 150 ms apart, within 6 s.
        const settle = () => { let last = null, same = 0, reads = 0;
          const t = setInterval(() => { const a = v.scrollLeft; same = a === last ? same + 1 : 0; last = a;
            if (same === 2 || ++reads > 40) { clearInterval(t);
              done({ ...out, timedOut: same !== 2, sl: v.scrollLeft, ...nearest(), marks: marks(), pressing: el.uiPressing, rotating: on(), active: document.activeElement === v }); } }, 150); };
        v.addEventListener('scroll', () => {
          // Not a scroll aimed at the first slide: there the sign of a right-to-left row's
          // position, which the script's re-aim needs, cannot be seen (0 is 0 either way). In
          // WebKit a row given `dir` after load stands at its last slide, so the first tick aims at 0.
          if (out.focus || el.uiAt === 0 || nearest().off < 0.1 * w) return;
          out.focus = { sl: v.scrollLeft, off: nearest().off, pressing: el.uiPressing, aimed: el.uiAt, rotating: on() };
          setTimeout(() => { out.focus.offAtFocus = nearest().off; v.focus(); settle(); }, 0);
        });
        // A scroll aimed past the first slide begins by the second tick at the latest.
        setTimeout(() => { if (!out.focus) done({ ...out, noScroll: true }); }, 2 * Number(el.dataset.intervalMs) + 3000);
      }));
      await q.close();
      const f = s.focus;
      if (s.motion) { failed.push(`${dir}: arrange: reduced motion in force, no rotation to focus into`); continue; }
      if (s.noScroll && s.passed && again('no event mid the scroll')) continue;
      if (s.noScroll) { failed.push(`${dir}: arrange: no rotation scroll aimed past the first slide within two intervals (rotating ${s.rotating0})`); continue; }
      if (!(s.dirSeen === dir && f.pressing === true && f.rotating && Number.isInteger(f.aimed) && f.offAtFocus > 1)) {
        failed.push(`${dir}: arrange: the focus did not land mid the rotation's scroll (dir ${s.dirSeen}, ${f.offAtFocus} px off a slide of ${s.w}, pressing ${f.pressing}, aimed ${f.aimed}, rotating ${f.rotating})`); continue; }
      if (!s.active || s.rotating) { failed.push(`${dir}: arrange: the focus was not taken, or the rotation not stopped (active ${s.active}, rotating ${s.rotating})`); continue; }
      if (s.timedOut) { failed.push(`${dir}: never came to rest in 6 s (offEnds ${s.offEnds}, at ${s.sl})`); continue; }
      // The scroll the focus stopped ended between slides, or the fix was never asked for: an
      // engine that finishes the scroll on its own leaves this check unable to see the fix.
      if (s.offEnds < 1) { failed.push(`${dir}: arrange: the focus never stopped the scroll between slides, so the re-aim was not exercised`); continue; }
      // Stopped nearer the slide it left than the one aimed at, or settling on the nearest slide
      // would pass for going on to the aimed one. WebKit most often stops the scroll a frame or two
      // after the focus, past the middle (measured: 23 of 30 runs, at 470 to 484 px of 736), where
      // the two are one slide; Chromium stops it where the focus lands, and tells them apart there.
      s.toldApart = s.stoppedNear !== f.aimed;
      if (!s.toldApart && engine === 'chromium' && !again(`focus at ${Math.round(f.sl)}px, stopped nearest slide ${s.stoppedNear}`)) { failed.push(`${dir}: arrange: the scroll stopped nearest slide ${s.stoppedNear}, the one aimed at, so going on to it is not told apart from settling`); continue; }
      if (s.off > 1) { failed.push(`${dir}: at rest between slides: ${s.sl} of ${s.w}, ${s.off} px off a slide's start (aimed ${f.aimed}, offEnds ${s.offEnds})`); continue; }
      if (s.k !== f.aimed) failed.push(`${dir}: rests on slide ${s.k}, the rotation aimed at ${f.aimed}`);
      if (s.marks.length !== 1 || s.marks[0] !== s.k) failed.push(`${dir}: the indicators mark ${s.marks}, the row rests on ${s.k}`);
      if (s.pressing !== false) failed.push(`${dir}: the press is still pending at rest`);
    }
    return { failed, seen };
  }, s => s.failed.length === 0);
  await check('carousel: a scroll no press started, stopped dead by a focus that scrolls, leaves the row at rest on the slide nearest where it stopped', async () => {
    // The sibling of the check above with no press pending: a host's scrollTo, or a hand's
    // momentum, is stopped dead between two slides by a focus() just as the rotation's is (measured
    // unfixed: Chromium 145 ~95px off a slide of 736, WebKit 26 ~240px, every run, ltr and rtl).
    // With nothing aimed at, the row goes to the nearest slide. The slide expected is fixed before
    // anything moves: stopped before the middle, the slide it left; past it, the one it headed for.
    // Each way along the row (first to second, last to the one before), so that no rounding toward
    // one end can pass for the nearest; and after a press to the far end has come to rest, so that
    // the slide a press once aimed at (`uiAt`, which nothing clears) cannot pass for it either.
    // WebKit stops the scroll at the frame after the focus, and its second frame of a slide's scroll
    // is already past the middle (measured: scroll events at 0.21 then 0.56 of a width, the stop at
    // the second), so no stop before the middle can be arranged there; its stops past the middle
    // still tell the nearest apart from each wrong answer below, which `apart` holds engine by engine.
    const phases = engine === 'webkit' ? ['past'] : ['before', 'past'];
    const failed = [], seen = {}, apart = { left: 0, uiAt: 0, floor: 0, ceil: 0 };
    // A frame late carries the row past the stretch a phase names, before the focus lands,
    // where nothing was stopped and there is nothing to judge, or after it, where the rest is
    // judged by the slide nearest the stop. Either way the cell is arranged again, on a page of
    // its own; five in a row are a red.
    const cells = [];
    for (const dir of ['ltr', 'rtl']) for (const travel of ['up', 'down']) for (const phase of phases) cells.push([dir, travel, phase, 1]);
    for (const [dir, travel, phase, attempt] of cells) {
      const again = (why) => { (seen.leaps ??= []).push(`${dir} ${travel} ${phase}: ${why}`); if (attempt < 5) cells.push([dir, travel, phase, attempt + 1]); return attempt < 5; };
      const key = `${dir} ${travel} ${phase}`, q = await fresh(true, { reducedMotion: 'no-preference' }); await q.goto(url);
      const c = q.locator('#g-carousel-dots');
      await c.evaluate((el, dir) => { el.dir = dir; }, dir); await c.scrollIntoViewIfNeeded(); await q.mouse.move(5, 5);
      const s = seen[key] = await c.evaluate((el, [travel, phase]) => new Promise(done => {
        const v = el.querySelector('.ui-carousel__viewport'), w = v.clientWidth, n = v.children.length;
        const marks = () => [...el.querySelectorAll('.ui-carousel__indicator')].flatMap((b, i) => b.getAttribute('aria-current') ? [i] : []);
        const nearest = () => { const edge = v.getBoundingClientRect().left + v.clientLeft;
          return [...v.children].map((sl, k) => ({ k, off: Math.abs(sl.getBoundingClientRect().left - edge) })).sort((a, b) => a.off - b.off)[0]; };
        const sign = getComputedStyle(v).direction === 'rtl' ? -1 : 1;
        const from = travel === 'up' ? 0 : n - 1, to = travel === 'up' ? 1 : n - 2;
        const stale = travel === 'up' ? n - 1 : 0;
        const out = { motion: matchMedia('(prefers-reduced-motion: reduce)').matches, snap: getComputedStyle(v).scrollSnapType,
          rotating: el.hasAttribute('data-ui-rotating'), dirSeen: getComputedStyle(v).direction, w, n, from, to, stale,
          want: phase === 'before' ? from : to, offEnds: 0, focus: null, moves: [], scrolls: [] };
        // The script's own scrolls once the row has stopped: the rest must be one of them, not the engine's.
        const own = v.scrollTo.bind(v);
        v.scrollTo = (o) => { if (out.stop) out.scrolls.push([o && o.left, o && o.behavior]); return own(o); };
        // At rest wherever it is: three equal reads 150 ms apart, within 6 s.
        const settle = (then) => { let last = null, same = 0, reads = 0;
          const t = setInterval(() => { const a = v.scrollLeft; same = a === last ? same + 1 : 0; last = a;
            if (same === 2 || ++reads > 40) { clearInterval(t); then(same !== 2); } }, 150); };
        // The arrange: at the slide it starts from at once, then a press of the far end's indicator,
        // which leaves `uiAt` there, then back by a scroll of the script's own. Each of the two
        // smooth scrolls is awaited to its end, which also lets a Chromium just launched draw the
        // frames it can withhold from its first smooth scroll (measured: that scroll's first event
        // already at 0.99 of a width; see `warm`).
        // The end awaited is the one on the slide asked for, not the first: a Chromium withholding
        // frames delivers the instant scroll's scrollend only after the press below has begun, with
        // the row still on the slide it started from (measured: 3 of 120 arranges, one frame drawn
        // in the 450 ms before the press). A row that never gets there is still a red, in 10 s.
        const ended = (k) => new Promise(r => { const at = () => { const nb = nearest(); if (nb.k === k && nb.off <= 1) { v.removeEventListener('scrollend', at); r(true); } };
          v.addEventListener('scrollend', at); setTimeout(() => { v.removeEventListener('scrollend', at); r(false); }, 10000); });
        v.scrollTo({ left: sign * from * w, behavior: 'instant' });
        settle(() => { const pressed = ended(stale); el.querySelectorAll('.ui-carousel__indicator')[stale].click();
        pressed.then(okPress => { out.pressedTo = { ok: okPress, k: nearest().k, pressing: el.uiPressing };
        const back = ended(from); own({ left: sign * from * w, behavior: 'smooth' });
        back.then(ok => { out.warmed = ok;
        settle(startTimedOut => {
          const at = nearest(); out.start = { sl: v.scrollLeft, k: at.k, off: at.off, timedOut: startTimedOut };
          out.uiAt = el.uiAt || 0;
          v.addEventListener('scrollend', () => { const nb = nearest();
            if (nb.off > 1 && !out.offEnds++) out.stop = { frac: Math.abs(v.scrollLeft) / w, k: nb.k, pressing: el.uiPressing }; });
          v.addEventListener('scroll', () => {
            const moved = Math.abs(v.scrollLeft - out.start.sl) / w; out.moves.push(Math.round(moved * 100) / 100);
            if (out.focus || (phase === 'before' ? !(moved > 0.1 && moved < 0.3) : !(moved > 0.6 && moved < 0.85))) return;
            out.focus = { moved, pressing: el.uiPressing };
            setTimeout(() => { out.focus.offAtFocus = nearest().off; v.focus();
              settle(timedOut => done({ ...out, timedOut, sl: v.scrollLeft, ...nearest(), marks: marks(), pressing: el.uiPressing, active: document.activeElement === v })); }, 0);
          });
          requestAnimationFrame(() => own({ left: sign * to * w, behavior: 'smooth' }));
          // A Chromium just launched can draw no frame for seconds after its first smooth scroll (see `warm`).
          setTimeout(() => { if (!out.focus) done({ ...out, noScroll: true }); }, 6000);
        }); }); }); });
      }), [travel, phase]);
      await q.close();
      const f = s.focus, st = s.stop;
      if (s.motion || s.rotating || s.snap === 'none' || s.dirSeen !== dir) {
        failed.push(`${key}: arrange: not a still, snapping row in ${dir} (reduced motion ${s.motion}, rotating ${s.rotating}, snap ${s.snap}, dir ${s.dirSeen})`); continue; }
      if (!(s.pressedTo.ok && s.pressedTo.k === s.stale && !s.pressedTo.pressing)) { failed.push(`${key}: arrange: the press of indicator ${s.stale} did not come to rest there: ${JSON.stringify(s.pressedTo)}`); continue; }
      if (!s.warmed) { failed.push(`${key}: arrange: the row's smooth scroll back to the slide it starts from never ended in 10 s`); continue; }
      if (s.uiAt !== s.stale) { failed.push(`${key}: arrange: the press left uiAt at ${s.uiAt}, not ${s.stale}, so a stale press is not told apart`); continue; }
      if (s.start.timedOut || s.start.k !== s.from || s.start.off > 1) { failed.push(`${key}: arrange: the row did not start at rest on slide ${s.from}: ${JSON.stringify(s.start)}`); continue; }
      const over = phase === 'before' ? 0.3 : 0.85, k0 = s.moves.findIndex(m => m >= over);
      if (s.noScroll && k0 >= 0 && again(`moved ${JSON.stringify(s.moves.slice(0, k0 + 1))}`)) continue;
      if (s.noScroll) { failed.push(`${key}: arrange: the scroll never reached the window the focus waits for in 6 s (moved ${JSON.stringify(s.moves.slice(0, 12))})`); continue; }
      if (f.pressing || !(f.offAtFocus > 1)) { failed.push(`${key}: arrange: the focus did not land mid a scroll no press started (pressing ${f.pressing}, ${f.offAtFocus} px off a slide)`); continue; }
      if (!s.active) { failed.push(`${key}: arrange: the focus was not taken`); continue; }
      if (s.timedOut) { failed.push(`${key}: never came to rest in 6 s (offEnds ${s.offEnds}, at ${s.sl}, script scrolls ${JSON.stringify(s.scrolls)})`); continue; }
      // The focus stopped the scroll between slides, or the re-aim was never asked for.
      if (!st) { failed.push(`${key}: arrange: the focus never stopped the scroll between slides, so the re-aim was not exercised`); continue; }
      // Stopped on the side of the middle the phase names, with no press pending at the stop either.
      const strayed = !st.pressing && st.k !== s.want && (st.k === s.from || st.k === s.to) && again(`stopped at ${st.frac.toFixed(2)} widths`), k = strayed ? st.k : s.want;
      if (st.k !== k || st.pressing) { failed.push(`${key}: arrange: the scroll stopped at ${st.frac.toFixed(2)} widths, nearest slide ${st.k}, where this cell expects ${k} (pressing ${st.pressing})`); continue; }
      const floor = Math.floor(st.frac), ceil = Math.ceil(st.frac);
      if (!strayed) { if (k !== s.from) apart.left++; if (k !== s.uiAt) apart.uiAt++; if (k !== floor) apart.floor++; if (k !== ceil) apart.ceil++; }
      if (s.off > 1) { failed.push(`${key}: at rest between slides: ${s.sl} of ${s.w}, ${s.off} px off a slide's start (stopped at ${st.frac.toFixed(2)} widths, script scrolls ${JSON.stringify(s.scrolls)})`); continue; }
      if (s.k !== k) failed.push(`${key}: rests on slide ${s.k}, the nearest to the stop at ${st.frac.toFixed(2)} widths was ${k} (left ${s.from}, headed for ${s.to}, uiAt ${s.uiAt})`);
      else if (!s.scrolls.length || s.scrolls.some(([l, b]) => l !== s.sl || b !== 'smooth'))
        failed.push(`${key}: at rest on slide ${k}, but not by the script's smooth scroll to it, motion being welcome: script scrolls ${JSON.stringify(s.scrolls)} for ${s.sl}`);
      if (s.marks.length !== 1 || s.marks[0] !== s.k) failed.push(`${key}: the indicators mark ${s.marks}, the row rests on ${s.k}`);
      if (s.pressing) failed.push(`${key}: a press is pending at rest, where none was made`);
    }
    // Every wrong answer this check names must differ from the right one in some cell, or it could pass for it.
    for (const [what, count] of Object.entries(apart)) if (!count) failed.push(`arrange: no cell told the nearest slide apart from ${what}`);
    seen.apart = apart;
    return { failed, seen };
  }, s => s.failed.length === 0);
  await check('carousel: an end on a slide the press did not aim at leaves the press standing while the row moves or a newer press stands, and ends it there once the row is still four frames on', async () => {
    // Ends reach the script with a press pending and the row on a slide it did not aim at
    // (measured): an earlier instant scroll's, which a Chromium withholding frames delivered after
    // the press began and before its own scroll moved the row; WebKit's, mid the press's own scroll
    // as the row crossed a slide's start; and the end of a stop (a host's scrollTo, a focus() that
    // scrolls), before the row moved or after. The script waits four frames — a smooth scroll first
    // moves the row in the third after its press (Chromium; WebKit the second) — and ends the press
    // only if the row is still and no newer press was made. The listener reads only the row, so a
    // dispatched scrollend is such an end. A: one in the press's own task; the press stands four
    // frames on, and a second press mid-flight counts from the slide aimed at. B: a press stopped
    // mid-flight back on its start; four frames on it has ended there, and the next counts from
    // the row. C: one mid-flight, with the start slide moved under the viewport's edge for that task
    // (WebKit's crossed slide); the press stands four frames on. D: a press stopped before it moved,
    // an end, and a second press three frames on; four frames on the second stands. Each way along the
    // row, so rtl's negative positions bite. Not covered: that engines deliver such ends (measured);
    // in WebKit, D's second press has moved the row by the fourth frame, so only Chromium tells the
    // newer press apart from the row; and a real end comes inside a frame, an injected one between.
    // A Chromium short of frames can carry the row past the half width A and C act within, or all the
    // way to the slide B stops it short of, with no scroll event inside (measured: 4 of 288 cells in
    // a battery on a quiet machine, 9 of 64 with other programs at work), or end the press's scroll
    // within the four frames (2 of 160). The second is judged: the press stands until that end and is
    // over after it. The first leaves A without its second press, B without its stop and C without
    // its injected end: what it did show is judged, and only when all of it holds is the cell
    // arranged again, on a fresh page, five times at most; a fifth leap is a red.
    const failed = [], seen = {}, leaps = [], cells = [];
    for (const dir of ['ltr', 'rtl']) for (const travel of ['up', 'down']) for (const kase of ['A', 'B', 'C', 'D']) cells.push([dir, travel, kase, 1]);
    for (const [dir, travel, kase, attempt] of cells) {
      const key = `${kase} ${dir} ${travel}${attempt > 1 ? ` (arrange ${attempt})` : ''}`, q = await fresh(true, { reducedMotion: 'no-preference' }); await q.goto(url);
      const c = q.locator('#g-carousel-dots');
      await c.evaluate((el, dir) => { el.dir = dir; }, dir); await c.scrollIntoViewIfNeeded(); await q.mouse.move(5, 5);
      const s = seen[key] = await c.evaluate((el, [travel, kase]) => new Promise(done => {
        const v = el.querySelector('.ui-carousel__viewport'), w = v.clientWidth, n = v.children.length;
        const dots = [...el.querySelectorAll('.ui-carousel__indicator')];
        const marks = () => dots.flatMap((b, i) => b.getAttribute('aria-current') ? [i] : []);
        const edge = () => v.getBoundingClientRect().left + v.clientLeft;
        const nearest = () => [...v.children].map((sl, k) => ({ k, off: Math.abs(sl.getBoundingClientRect().left - edge()) })).sort((a, b) => a.off - b.off)[0];
        const sign = getComputedStyle(v).direction === 'rtl' ? -1 : 1;
        const button = el.querySelector(travel === 'up' ? '.ui-carousel__next' : '.ui-carousel__prev');
        const from = travel === 'up' ? 0 : n - 1, to = travel === 'up' ? 1 : n - 2, to2 = travel === 'up' ? 2 : n - 3;
        const out = { motion: matchMedia('(prefers-reduced-motion: reduce)').matches, snap: getComputedStyle(v).scrollSnapType,
          rotating: el.hasAttribute('data-ui-rotating'), dirSeen: getComputedStyle(v).direction, w, n, from, to, to2, trusted: [], scrolls: [], moves: [] };
        // The script's own scrolls once the arrange is done, so a re-aim chain is named.
        const own = v.scrollTo.bind(v); let recording = false;
        v.scrollTo = (o) => { if (recording) out.scrolls.push([o && o.left, o && o.behavior]); return own(o); };
        v.addEventListener('scrollend', (e) => { if (e.isTrusted) { const nb = nearest(); out.trusted.push([nb.k, Math.round(nb.off), v.scrollLeft]); } });
        // The press as the script held it just before the engine's first end on the slide aimed at: a
        // capturing listener on an ancestor runs before the script's own on the row.
        let base = null;
        el.addEventListener('scrollend', (e) => { const nb = nearest();
          if (base !== null && e.isTrusted && !out.before && nb.k === to && nb.off <= 1) out.before = state(); }, true);
        // Registered after the script's own, so its frames run after the script's.
        const frames = (k, f) => requestAnimationFrame(() => k > 1 ? frames(k - 1, f) : f());
        const state = () => ({ pressing: el.uiPressing, marks: marks(), uiAt: el.uiAt, sl: v.scrollLeft,
          // The first press's own end: after a second press aims elsewhere, it says nothing of that one.
          arrived: base !== null && el.uiAt === to && out.trusted.slice(base).some(([k, off]) => k === to && off <= 1) });
        // The press on each of the four frames after an injected end, the fourth as `four`.
        let framed = Promise.resolve();
        const watch = (then) => { let read; framed = new Promise(r => { read = r; }); out.stood = []; const next = (k) => requestAnimationFrame(() => { out.stood.push(state());
          if (k < 4) next(k + 1); else { out.four = out.stood[3]; read(); then && then(); } }); next(1); };
        const settle = (then) => { let last = null, same = 0, reads = 0;
          const t = setInterval(() => { const a = v.scrollLeft; same = a === last ? same + 1 : 0; last = a;
            if (same === 2 || ++reads > 40) { clearInterval(t); then(same !== 2); } }, 150); };
        // An engine's own end with the row on slide k, within 10 s.
        const ended = (k) => new Promise(r => { const at = (e) => { const nb = nearest(); if (e.isTrusted && nb.k === k && nb.off <= 1) { v.removeEventListener('scrollend', at); r(true); } };
          v.addEventListener('scrollend', at); setTimeout(() => { v.removeEventListener('scrollend', at); r(false); }, 10000); });
        const finish = (extra) => settle(timedOut => done({ ...out, ...extra, timedOut, rest: nearest(), sl: v.scrollLeft, marks: marks(), pressing: el.uiPressing }));
        const inject = () => v.dispatchEvent(new Event('scrollend'));
        const there = nearest().k === from && nearest().off <= 1;
        const started = there ? Promise.resolve(true) : ended(from);
        if (!there) own({ left: sign * from * w, behavior: 'instant' });
        started.then(okStart => settle(startTimedOut => {
          out.start = { ok: okStart, k: nearest().k, off: nearest().off, timedOut: startTimedOut };
          // An injected end reaches the script: with no press pending it marks the slide the row is on.
          dots.forEach((b, i) => b.toggleAttribute('aria-current', i === to)); inject();
          out.reach = marks();
          base = out.trusted.length; const start = v.scrollLeft; recording = true;
          // Past every wait below (10 s for an end, 6 s to settle): only a hang reaches it.
          setTimeout(() => done({ ...out, window: true }), 25000);
          const flight = (f) => v.addEventListener('scroll', () => { const moved = Math.abs(v.scrollLeft - start) / w;
            out.moves.push(Math.round(moved * 100) / 100); f(moved); });
          const atClick = () => { out.atClick = { uiAt: el.uiAt, pressing: el.uiPressing, moved: v.scrollLeft !== start, off: nearest().off, k: nearest().k }; };
          // Under way, and short of the half width past which the row rounds to the slide aimed at:
          // where a press counted from the row, or an end on the slide it left, is told apart. The
          // first event past it, nothing done, is a leap; B's, whose stop lands anywhere short of the
          // slide aimed at, is a first event on that slide.
          const leap = (moved) => { out.leapt = moved; Promise.all([ended(to), framed]).then(([ok]) => finish({ endedOk: ok })); };
          const within = (moved, act) => { if (out.leapt || moved <= 0.1) return; if (moved < 0.5) act(); else leap(moved); };
          if (kase === 'A') {
            flight(moved => { if (out.second) return; within(moved, () => {
              out.second = { moved, off: nearest().off, ends: out.trusted.length - base, pressing: el.uiPressing, before: marks() };
              const last = ended(to2); button.click(); out.second.uiAt = el.uiAt;
              last.then(ok => finish({ endedOk: ok })); }); });
            button.click(); atClick(); inject(); watch();
          } else if (kase === 'B') {
            flight(moved => { if (out.stop || out.leapt || !(moved > 0.1)) return;
              if (nearest().off <= 1) return leap(moved);
              out.stop = { moved, off: nearest().off, ends: out.trusted.length - base, pressing: el.uiPressing };
              // WebKit takes the stop and, rarely, a frame later puts the row where the stopped scroll
              // had got to and ends it there (measured: 0, then -250 at 33 ms; 1 in 160 with the CPU
              // busy). The row is then not where this case puts it: it is stopped again, unless the
              // script has scrolled since, whose doing is what is judged.
              const pressed = out.scrolls.length; out.restops = 0;
              const again = (e) => { if (!e.isTrusted || Math.abs(v.scrollLeft - start) <= 1 || out.scrolls.length !== pressed) return;
                out.restops++; own({ left: sign * from * w, behavior: 'instant' }); };
              // After ended's own listener, which would else take the undone stop's end for the new one's.
              const back = ended(from); v.addEventListener('scrollend', again);
              own({ left: sign * from * w, behavior: 'instant' });
              back.then(ok => { v.removeEventListener('scrollend', again); out.back = { ok, at: v.scrollLeft };
                frames(4, () => { out.four = { ...state(), at: out.back.at };
                  const last = ended(to); button.click(); out.next = { uiAt: el.uiAt }; last.then(ok2 => finish({ endedOk: ok2 })); }); }); });
            button.click();
          } else if (kase === 'C') {
            flight(moved => { if (out.mid) return; within(moved, () => {
              const slide = v.children[from], d = edge() - slide.getBoundingClientRect().left;
              slide.style.translate = d + 'px 0'; const on = nearest(), pressing = el.uiPressing; inject(); slide.style.translate = '';
              out.mid = { moved, on, pressing, after: state(), ends: out.trusted.length - base };
              const last = ended(to); watch(() => last.then(ok => finish({ endedOk: ok }))); }); });
            button.click();
          } else {
            button.click(); atClick(); own({ left: sign * from * w, behavior: 'instant' }); out.stopped = v.scrollLeft; inject();
            const last = ended(to2);
            frames(3, () => { button.click(); out.second = { uiAt: el.uiAt, sl: v.scrollLeft }; });
            frames(4, () => { out.four = { ...state(), moved: v.scrollLeft !== start }; last.then(ok => finish({ endedOk: ok })); });
          }
        }));
      }), [travel, kase]);
      await q.close();
      const ends = JSON.stringify(s.trusted), scrolls = JSON.stringify(s.scrolls);
      // Pending, its slide marked, until the engine's own end on that slide; over, and there, after it.
      const stands = (f) => f && f.pressing === !f.arrived && JSON.stringify(f.marks) === JSON.stringify([f.uiAt])
        && (!f.arrived || (f.uiAt === s.to && Math.abs(Math.abs(f.sl) - s.to * s.w) <= 1));
      const fell = () => { const k = (s.stood || []).findIndex(f => !stands(f)); return k < 0 ? null : `on frame ${k + 1}: ${JSON.stringify(s.stood[k])}`; };
      const restsOn = (k) => s.endedOk && !s.timedOut && s.rest.k === k && s.rest.off <= 1 && JSON.stringify(s.marks) === JSON.stringify([k]) && s.pressing === false;
      const atRest = (k) => `at rest on ${s.rest && s.rest.k} (${s.rest && Math.round(s.rest.off)} px off), marks ${JSON.stringify(s.marks)}, pressing ${s.pressing}, for slide ${k}: ends ${ends}, script scrolls ${scrolls}`;
      if (s.window) { failed.push(`${key}: arrange: the 25 s window closed first, reached ${JSON.stringify(Object.keys(s).filter(k => ['start', 'atClick', 'second', 'stop', 'back', 'mid', 'four', 'next'].includes(k)))}: moves ${JSON.stringify(s.moves.slice(0, 12))}, ends ${ends}`); continue; }
      if (s.motion || s.rotating || s.snap === 'none' || s.dirSeen !== dir) {
        failed.push(`${key}: arrange: not a still, snapping row in ${dir} (reduced motion ${s.motion}, rotating ${s.rotating}, snap ${s.snap}, dir ${s.dirSeen})`); continue; }
      if (!s.start || !s.start.ok || s.start.timedOut || s.start.k !== s.from || s.start.off > 1) { failed.push(`${key}: arrange: the row did not start at rest on slide ${s.from}: ${JSON.stringify(s.start)}`); continue; }
      if (JSON.stringify(s.reach) !== JSON.stringify([s.from])) { failed.push(`${key}: arrange: an injected scrollend did not reach the script (marks ${JSON.stringify(s.reach)}, not [${s.from}])`); continue; }
      const a = s.atClick, f = s.four;
      if ((kase === 'A' || kase === 'D') && (!a || a.moved || a.k !== s.from || a.off > 1 || a.uiAt !== s.to || a.pressing !== true)) {
        failed.push(`${key}: arrange: the end was not injected with a press to ${s.to} pending and the row still on slide ${s.from}: ${JSON.stringify(a)}`); continue; }
      if (kase === 'A' && (!f || fell())) failed.push(`${key}: after an end on slide ${s.from}, injected before the press's scroll moved the row, the press did not stand (pressing, marks [uiAt]) ${fell() || 'with fewer than four frames read'}`);
      if (s.leapt) {
        const reds = failed.length, bf = s.before;
        if (JSON.stringify(s.scrolls) !== JSON.stringify([[(dir === 'rtl' ? -1 : 1) * s.to * s.w, 'smooth']])) failed.push(`${key}: the row leapt to ${s.leapt.toFixed(2)} widths, not by one smooth scroll of the script's to slide ${s.to}: script scrolls ${scrolls}`);
        if (!bf || bf.pressing !== true || JSON.stringify(bf.marks) !== JSON.stringify([s.to])) failed.push(`${key}: the press had ended before the engine's end on slide ${s.to}: ${JSON.stringify(bf)}`);
        if (!restsOn(s.to)) failed.push(`${key}: ${atRest(s.to)}`);
        // Judged above, whatever this attempt was for: a red of the script's own is never arranged again.
        if (failed.length > reds || failed.some(m => m.startsWith(key + ':'))) continue;
        leaps.push([key, s.moves.slice(0, 6)]);
        if (attempt < 5) cells.push([dir, travel, kase, attempt + 1]);
        else failed.push(`${key}: arrange: the row leapt past where this case acts five times: ${JSON.stringify(leaps.filter(([k]) => k.startsWith(`${kase} ${dir} ${travel}`)))}`);
        continue;
      }
      if (kase === 'A') {
        const sec = s.second;
        if (!sec) { failed.push(`${key}: arrange: the row never passed 0.1 to 0.5 widths for the second press (moved ${JSON.stringify(s.moves.slice(0, 12))})`); continue; }
        if (sec.off <= 1 || sec.ends) { failed.push(`${key}: arrange: the second press came on a slide or after an end of the engine's: ${JSON.stringify(sec)}, ends ${ends}`); continue; }
        if (sec.pressing !== true || JSON.stringify(sec.before) !== JSON.stringify([s.to]))
          failed.push(`${key}: mid-flight the press had ended (pressing ${sec.pressing}, marks ${JSON.stringify(sec.before)}) on an end on slide ${s.from} before its scroll began`);
        if (sec.uiAt !== s.to2) failed.push(`${key}: the second press aimed ${sec.uiAt}, counted from the scroll, not from ${s.to}, the slide aimed at`);
        if (!restsOn(s.to2)) failed.push(`${key}: ${atRest(s.to2)}`);
      } else if (kase === 'B') {
        const st = s.stop;
        if (!st) { failed.push(`${key}: arrange: the row never passed 0.1 widths (moved ${JSON.stringify(s.moves.slice(0, 12))})`); continue; }
        if (st.pressing !== true || st.off <= 1 || st.ends) { failed.push(`${key}: arrange: the stop did not land mid the press: ${JSON.stringify(st)}, ends ${ends}`); continue; }
        if (!s.back || !s.back.ok) { failed.push(`${key}: arrange: no end of the engine's on slide ${s.from} after the stop in 10 s: ends ${ends}`); continue; }
        if (!f) { failed.push(`${key}: arrange: no four frames read after the stop`); continue; }
        if (f.sl !== f.at) { failed.push(`${key}: arrange: the row moved after the stop (${f.at} then ${f.sl}), so it was not still: ends ${ends}`); continue; }
        if (f.pressing !== false || JSON.stringify(f.marks) !== JSON.stringify([s.from]))
          failed.push(`${key}: four frames after the row stopped still on slide ${s.from}, pressing ${f.pressing}, marks ${JSON.stringify(f.marks)}`);
        if (!s.next) { failed.push(`${key}: arrange: the next press was never made: ends ${ends}`); continue; }
        if (s.next.uiAt !== s.to) failed.push(`${key}: the next press aimed ${s.next.uiAt}, not ${s.to}, counted from where the row stopped`);
        if (!restsOn(s.to)) failed.push(`${key}: ${atRest(s.to)}`);
      } else if (kase === 'C') {
        const m = s.mid;
        if (!m) { failed.push(`${key}: arrange: the row never passed 0.1 to 0.5 widths (moved ${JSON.stringify(s.moves.slice(0, 12))})`); continue; }
        if (m.on.k !== s.from || m.on.off > 1 || m.pressing !== true || m.ends) { failed.push(`${key}: arrange: the end was not injected mid-flight with slide ${s.from} on the edge and the press pending: ${JSON.stringify(m)}, ends ${ends}`); continue; }
        if (m.after.pressing !== true || JSON.stringify(m.after.marks) !== JSON.stringify([s.to])) failed.push(`${key}: an end on slide ${s.from} mid the press's scroll ended the press at once: ${JSON.stringify(m.after)}`);
        if (!f || fell()) failed.push(`${key}: after an end on slide ${s.from} mid the press's scroll, the press did not stand (pressing, marks [uiAt]) ${fell() || 'with fewer than four frames read'}`);
        if (!s.before || s.before.pressing !== true || JSON.stringify(s.before.marks) !== JSON.stringify([s.to])) failed.push(`${key}: the press had ended before the engine's end on slide ${s.to}: ${JSON.stringify(s.before)}`);
        if (!restsOn(s.to)) failed.push(`${key}: ${atRest(s.to)}`);
      } else {
        if (Math.abs(Math.abs(s.stopped) - s.from * s.w) > 1) { failed.push(`${key}: arrange: the stop did not hold the row on slide ${s.from}: ${s.stopped}`); continue; }
        if (!s.second || s.second.uiAt !== s.to2) { failed.push(`${key}: the second press, three frames after an end on slide ${s.from}, aimed ${s.second && s.second.uiAt}, not ${s.to2}: the first had ended`); continue; }
        if (!stands(f)) failed.push(`${key}: four frames after an end on slide ${s.from}, the first press's rest ended the second (row ${f && f.moved ? 'moving' : 'still'}): ${JSON.stringify(f)}`);
        if (!restsOn(s.to2)) failed.push(`${key}: ${atRest(s.to2)}`);
      }
    }
    return { failed, leaps, seen };
  }, s => s.failed.length === 0);
  await check('spinner and placeholder: a bar takes its width over the last bar\'s shorter one and its size\'s height; spinners take their size; the growing dot runs, and stands whole, filled, where motion was stopped', async () => {
    const failed = [];
    // LayoutUnit is 1/64 px in both engines: a width or a height is exact to that.
    const near = (a, b) => Math.abs(a - b) <= 1 / 64;
    const ph = await p.evaluate(() => Object.fromEntries(['g-ph', 'g-ph-w', 'g-ph-xs', 'g-ph-sm', 'g-ph-lg'].map(id => {
      const e = document.getElementById(id);
      return [id, { w: e ? e.getBoundingClientRect().width : 0, em: e ? parseFloat(getComputedStyle(e).fontSize) : 0,
        bars: e ? [...e.querySelectorAll('.ui-placeholder')].map(b => { const r = b.getBoundingClientRect(); return [r.width, r.height]; }) : [] }];
    })));
    const want = { 'g-ph': [[1, 1], [0.6, 1]], 'g-ph-w': [[1, 1], [0.5, 1], [1, 1]],
      'g-ph-xs': [[1, 0.6], [1, 0.6], [0.6, 0.6]], 'g-ph-sm': [[1, 0.8], [1, 0.8], [0.6, 0.8]], 'g-ph-lg': [[1, 1.2], [1, 1.2], [0.6, 1.2]] };
    for (const [id, bars] of Object.entries(want)) {
      const got = ph[id];
      if (got.w === 0 || got.bars.length !== bars.length) { failed.push(`${id}:found (${got.bars.length} bars, ${got.w}px)`); continue; }
      bars.forEach(([fw, fh], i) => {
        const [w, h] = got.bars[i];
        if (!near(w, fw * got.w)) failed.push(`${id}:bar${i}:width (${w}, ${fw * got.w} wanted)`);
        if (!near(h, fh * got.em)) failed.push(`${id}:bar${i}:height (${h}, ${fh * got.em} wanted)`);
      });
    }
    const spin = async (q) => q.evaluate(() => {
      const rem = parseFloat(getComputedStyle(document.documentElement).fontSize);
      return Object.fromEntries(['g-spin-sm', 'g-spin-lg', 'g-grow', 'g-grow-lg'].map(id => {
        const e = document.getElementById(id); if (!e) return [id, null];
        // The layout box: a bounding rectangle is the turned ring's or the swelling dot's.
        const c = getComputedStyle(e);
        return [id, { size: [e.offsetWidth / rem, e.offsetHeight / rem], anim: c.animationName, opacity: c.opacity, transform: c.transform, border: c.borderTopWidth }];
      }));
    });
    const sizes = { 'g-spin-sm': 1, 'g-spin-lg': 2.5, 'g-grow': 1.5, 'g-grow-lg': 2.5 };
    const moving = await spin(p);
    for (const [id, rem] of Object.entries(sizes)) {
      const s = moving[id]; if (!s) { failed.push(id + ':found'); continue; }
      if (!(near(s.size[0], rem) && near(s.size[1], rem))) failed.push(`${id}:size (${s.size})`);
    }
    // The control: where motion was not stopped, the dot runs its own frames, from nothing to whole.
    for (const id of ['g-grow', 'g-grow-lg']) {
      const s = moving[id]; if (!s) continue;
      if (s.anim !== 'ui-grow' || s.border !== '0px') failed.push(`${id}:moving (${s.anim}, ${s.border})`);
    }
    const frames = await p.evaluate(() => {
      const a = document.getElementById('g-grow')?.getAnimations()[0]; if (!a) return null;
      a.pause(); const e = document.getElementById('g-grow'), at = (t) => { a.currentTime = t; const c = getComputedStyle(e); return [c.transform, c.opacity]; };
      const r = { start: at(0), half: at(375) }; a.play(); return r;
    });
    if (!frames || frames.start[0] !== 'matrix(0, 0, 0, 0, 0, 0)' || frames.half[0] !== 'none' || frames.half[1] !== '1') failed.push(`frames (${JSON.stringify(frames)})`);
    const q = await fresh(true, { reducedMotion: 'reduce' }); await q.goto(url);
    const still = await spin(q);
    const fill = await q.evaluate(() => { const d = document.createElement('div'); d.style.setProperty('background-color', 'var(--ui-primary-border)'); document.body.append(d);
      const c = getComputedStyle(d).backgroundColor.match(/\d+/g).slice(0, 3).join(','); d.remove(); return c; });
    for (const id of ['g-grow', 'g-grow-lg']) {
      const s = still[id]; if (!s) { failed.push(id + ':still:found'); continue; }
      if (s.anim !== 'none' || s.opacity !== '1' || s.transform !== 'none') failed.push(`${id}:still (${s.anim}, ${s.opacity}, ${s.transform})`);
      const el = q.locator('#' + id); await el.scrollIntoViewIfNeeded();
      const img = pixels(await el.screenshot()), mid = img.at(Math.floor(img.w / 2), Math.floor(img.h / 2));
      if (mid !== fill) failed.push(`${id}:still:painted (${mid}, ${fill} wanted)`);
    }
    await q.close();
    return { failed };
  }, s => s.failed.length === 0);
  await check('toasts: the timed one goes after its time, the x removes the other', async () => {
    await p.mouse.move(5, 5); await p.waitForTimeout(8500);
    const timed = await p.locator('.ui-toast[data-timeout-ms]').count();
    await p.locator('.ui-toast .ui-toast__close').first().click();
    return { timed, left: await p.locator('.ui-toast').count() };
  }, s => s.timed === 0 && s.left === 0);
  // A pixel of `sel` on page `q` at (x, y) of its image, or null when another element lies over
  // that point, so a box moved over another reads as covered and not as a wrong colour.
  const pixelOf = async (q, sel, x, y) => { const b = await q.locator(sel).boundingBox(); const img = pixels(await q.screenshot({ clip: b, animations: 'disabled' }));
    const px = x(img), py = y(img), mine = await q.evaluate(([sel, cx, cy]) => document.querySelector(sel).contains(document.elementFromPoint(cx, cy)), [sel, b.x + px * b.width / img.w, b.y + py * b.height / img.h]);
    return mine ? img.at(Math.round(px), Math.round(py)).split(',').map(Number) : null; };
  // N5b: each of the nine regions on /toasts, at a width where a 22rem column leaves room
  // on both sides (1024, in ltr and rtl) and at a phone's (360, where the three columns are
  // one box, so only overflow and the block axis are asserted there). Expected edges come
  // from the spacing token read apart from the kit's rules; LayoutUnit snaps each of at most
  // three terms to 1/64 px. The height witness keeps the middle honest: a region stretched
  // over the screen has its top at the middle of its own height too.
  await check('toasts: each region stands where its placement says, as tall as its toast, inside the screen', async () => {
    const failed = [], eps = 3 / 64, seen = {};
    const want = ['top-start', 'top-center', 'top-end', 'middle-start', 'middle-center', 'middle-end', 'bottom-start', 'bottom-center', 'bottom-end'];
    for (const [w, h, dir] of [[1024, 768, 'ltr'], [1024, 768, 'rtl'], [360, 740, 'ltr']]) {
      const cell = `${w}${dir}`, q = await fresh(true, { reducedMotion: 'reduce' });
      await q.setViewportSize({ width: w, height: h }); await q.goto(new URL('/toasts', url).href);
      const m = await q.evaluate(([dir, want]) => {
        document.documentElement.dir = dir;
        const d = document.createElement('div'); d.style.marginLeft = 'var(--ui-spacing-md)'; document.body.append(d); const md = parseFloat(getComputedStyle(d).marginLeft); d.remove();
        const box = e => { const r = e.getBoundingClientRect(); return { l: r.left, r: r.right, t: r.top, b: r.bottom, w: r.width, h: r.height }; };
        return { md, vw: document.documentElement.clientWidth, vh: document.documentElement.clientHeight, rem: parseFloat(getComputedStyle(document.documentElement).fontSize),
          direction: getComputedStyle(document.body).direction, n: document.querySelectorAll('.ui-toasts').length,
          regions: Object.fromEntries(want.map(p => { const g = document.getElementById('g-toasts-' + p), t = document.getElementById('g-toast-' + p);
            if (!g || !t || g.children.length !== 1 || t.parentElement !== g) return [p, null];
            const body = t.querySelector('.ui-toast__body');
            return [p, { cls: g.className, op: getComputedStyle(t).opacity, g: box(g), t: box(t), lines: body.getBoundingClientRect().height / parseFloat(getComputedStyle(body).lineHeight) }]; })) };
      }, [dir, want]);
      seen[cell] = { md: m.md, vw: m.vw, vh: m.vh };
      if (m.vw !== w || m.vh !== h) { failed.push(`${cell}:viewport (${m.vw}x${m.vh})`); await q.close(); continue; }
      if (m.direction !== dir) failed.push(`${cell}:direction (${m.direction})`);
      // WebKit returns the probe's margin snapped to its LayoutUnit (18.390625 for 18.4): one 1/64 px step.
      if (Math.abs(m.md - (w >= 1024 ? 1.15 : 0.85) * m.rem) > 1 / 64) failed.push(`${cell}:md token (${m.md})`);
      if (m.n !== 9) failed.push(`${cell}:found (${m.n} regions)`);
      const colW = Math.min(22 * m.rem, w - 2 * m.md), near = (a, b) => Math.abs(a - b) <= eps, heights = [];
      for (const p of want) {
        const r = m.regions[p]; if (!r) { failed.push(`${cell}:${p}:found`); continue; }
        if (r.op !== '1') failed.push(`${cell}:${p}:faded (${r.op})`);
        if (Math.abs(r.lines - 1) > 0.01) failed.push(`${cell}:${p}:wrapped (${r.lines.toFixed(2)} lines)`);
        if (p === 'bottom-end' && r.cls !== 'ui-toasts') failed.push(`${cell}:default class (${r.cls})`);
        const { g, t } = r; heights.push(t.h);
        if (!near(g.h, t.h)) failed.push(`${cell}:${p}:region ${g.h} tall around a ${t.h} toast`);
        if (!near(g.w, colW)) failed.push(`${cell}:${p}:width ${g.w}≠${colW}`);
        if (g.l < -eps || g.r > w + eps) failed.push(`${cell}:${p}:outside (${g.l}, ${g.r})`);
        const [block, line] = p.split('-'), side = dir === 'rtl' ? { start: 'end', end: 'start', center: 'center' }[line] : line;
        const top = { top: m.md, middle: (h - t.h) / 2, bottom: h - m.md - t.h }[block];
        if (!near(t.t, top)) failed.push(`${cell}:${p}:top ${t.t}≠${top}`);
        if (w === 1024) {
          const left = { start: m.md, center: (w - colW) / 2, end: w - m.md - colW }[side];
          if (!near(g.l, left)) failed.push(`${cell}:${p}:left ${g.l}≠${left}`);
        }
      }
      if (heights.length && heights.some(x => !near(x, heights[0]))) failed.push(`${cell}:toast heights differ (${heights})`);
      await q.close();
    }
    return { seen, failed };
  }, s => s.failed.length === 0);
  // N5b: filled toasts under sentinel colours, so a kind painted in another's colours, or a
  // close hovered onto the fill itself, cannot pass by two tokens that happen to agree. At
  // 1280 the three top regions do not overlap, so the pointer reaches each close.
  await check('filled toasts: each paints its kind\'s fill, ink and edge; the close mark sits on the fill and takes the fill\'s hover; a plain toast is unchanged', async () => {
    const failed = [], seen = {};
    const sent = { success: [200, 40, 40], 'success-hover': [40, 200, 40], 'success-border': [40, 40, 200], 'on-success': [250, 250, 0],
      info: [200, 40, 200], 'info-hover': [40, 200, 200], 'info-border': [120, 60, 0], 'on-info': [0, 120, 60],
      warning: [240, 120, 0], 'warning-hover': [0, 240, 120], 'warning-border': [120, 0, 240], 'on-warning': [90, 90, 90],
      danger: [255, 170, 170], 'danger-hover': [170, 255, 170], 'danger-border': [170, 170, 255], 'on-danger': [10, 10, 10] };
    const rgb = c => `rgb(${c.join(', ')})`, near = (a, b) => a.reduce((t, v, i) => t + (v - b[i]) ** 2, 0) <= 3 * 6 ** 2;
    const q = await fresh(true, { deviceScaleFactor: 4, reducedMotion: 'reduce' }); const errs = []; q.on('pageerror', e => errs.push(String(e)));
    await q.setViewportSize({ width: 1280, height: 768 }); await q.goto(new URL('/toasts', url).href); await q.mouse.move(0, 0);
    await q.evaluate(sent => { for (const [t, c] of Object.entries(sent)) document.documentElement.style.setProperty('--ui-' + t, `rgb(${c.join(', ')})`); }, sent);
    const tok = await q.evaluate(() => Object.fromEntries(['surface', 'on-surface', 'border', 'surface-alt', 'success', 'success-border'].map(t => {
      const d = document.createElement('div'); d.style.color = `var(--ui-${t})`; document.body.append(d); const c = getComputedStyle(d).color; d.remove(); return [t, c]; })));
    if (tok.success !== rgb(sent.success)) failed.push(`tokens:sentinels not applied (${tok.success})`);
    // A heading in each, as a host draws one: the fixture's toasts carry none.
    await q.evaluate(() => document.querySelectorAll('#g-toasts-top-start, #g-toasts-top-center, #g-toasts-top-end, #g-toasts-middle-start, #g-toasts-middle-center')
      .forEach(g => { const h = document.createElement('p'); h.className = 'ui-toast__heading'; h.textContent = 'Heading'; g.querySelector('.ui-toast__body').prepend(h); }));
    const read = id => q.evaluate(id => { const t = document.getElementById(id), c = t.querySelector('.ui-toast__close'), s = getComputedStyle(t), k = getComputedStyle(c);
      return { bg: s.backgroundColor, ink: s.color, edges: [s.borderTopColor, s.borderRightColor, s.borderBottomColor, s.borderLeftColor], start: s.borderInlineStartWidth, top: s.borderTopWidth,
        closeBg: k.backgroundColor, closeInk: k.color, head: getComputedStyle(t.querySelector('.ui-toast__heading')).color }; }, id);
    const shot = (sel, x, y) => pixelOf(q, sel, x, y);
    for (const [kind, fam, id] of [['ok', 'success', 'g-toast-top-start'], ['info', 'info', 'g-toast-top-center'], ['warning', 'warning', 'g-toast-top-end'], ['error', 'danger', 'g-toast-middle-start']]) {
      const s = await read(id), close = `#${id} .ui-toast__close`; seen[kind] = s;
      if (s.bg !== rgb(sent[fam])) failed.push(`${kind}:ground ${s.bg}≠${rgb(sent[fam])}`);
      if (s.ink !== rgb(sent['on-' + fam])) failed.push(`${kind}:ink ${s.ink}`);
      if (s.head !== rgb(sent['on-' + fam])) failed.push(`${kind}:heading ink ${s.head}`);
      if (s.edges.some(e => e !== rgb(sent[fam + '-border']))) failed.push(`${kind}:edges ${s.edges}`);
      if (s.start !== '4px' || s.top !== '1px') failed.push(`${kind}:edge widths ${s.start} ${s.top}`);
      if (s.closeBg !== rgb(sent[fam]) || s.closeInk !== rgb(sent['on-' + fam])) failed.push(`${kind}:close at rest ${s.closeBg} ${s.closeInk}`);
      // The fill read from pixels in the toast's end padding, beside its close.
      const px = await shot('#' + id, img => img.w - 8, img => img.h / 2);
      if (!px) failed.push(`${kind}:toast covered`); else if (!near(px, sent[fam])) failed.push(`${kind}:painted ground ${px}`);
      const restPx = await shot(close, img => img.w / 2, () => 3);
      if (!restPx) failed.push(`${kind}:close covered`); else if (!near(restPx, sent[fam])) failed.push(`${kind}:close painted at rest ${restPx}`);
      const b = await q.locator(close).boundingBox(), cx = b.x + b.width / 2, cy = b.y + b.height / 2;
      await q.mouse.move(cx, cy);
      const on = await q.evaluate(([sel, cx, cy]) => { const c = document.querySelector(sel); return [c.contains(document.elementFromPoint(cx, cy)), c.matches(':hover'), getComputedStyle(c).backgroundColor, getComputedStyle(c).color]; }, [close, cx, cy]);
      if (!on[0] || !on[1]) { failed.push(`hover:${kind}:covered (${on[0]}, ${on[1]})`); }
      else {
        if (on[2] !== rgb(sent[fam + '-hover']) || on[3] !== rgb(sent['on-' + fam])) failed.push(`${kind}:close hovered ${on[2]} ${on[3]}`);
        const hovPx = await shot(close, img => img.w / 2, () => 3);
        if (!hovPx) failed.push(`${kind}:close covered hovered`); else if (!near(hovPx, sent[fam + '-hover'])) failed.push(`${kind}:close painted hovered ${hovPx}`);
      }
      await q.mouse.move(0, 0);
      const back = await q.evaluate(sel => getComputedStyle(document.querySelector(sel)).backgroundColor, close);
      if (back !== rgb(sent[fam])) failed.push(`${kind}:close after leaving ${back}`);
    }
    const plain = await read('g-toast-middle-center'); seen.plain = plain;
    if (plain.bg !== tok.surface || plain.ink !== tok['on-surface'] || plain.edges[0] !== tok.border || plain.closeBg !== tok['surface-alt']) failed.push(`plain:${JSON.stringify(plain)}`);
    if (plain.edges[3] !== tok['success-border']) failed.push(`plain:start edge ${plain.edges[3]}`);
    if (plain.head !== tok['on-surface']) failed.push(`plain:heading ink ${plain.head}`);
    if (errs.length) failed.push(`errors:${errs}`);
    await q.close();
    return { seen, failed };
  }, s => s.failed.length === 0);
  // N5c: a progress shown with its name. Its name is read from its attributes, from
  // Playwright's accessible-name computation (getByRole, exact) and, in Chromium only, from the
  // engine's accessibility tree through CDP; WebKit's own tree is not reachable from here.
  // Measured: a label element wrapping the bar named it in Chromium's tree and not in
  // Playwright's computation, which is why the bar carries the shown text as its aria-label. A
  // control takes that away and watches the exact-name reading lose the bar.
  await check('progress field: named by its visible name alone, the name above the bar and the value at the line\'s end, mirrored right to left (WebKit\'s own accessibility tree not read)', async () => {
    const failed = [], seen = {};
    for (const dir of ['ltr', 'rtl']) {
      const q = await fresh(true, { reducedMotion: 'reduce' }); const errs = []; q.on('pageerror', e => errs.push(String(e)));
      await q.setViewportSize({ width: 1024, height: 768 }); await q.goto(url);
      const m = await q.evaluate(dir => {
        document.documentElement.dir = dir;
        const bar = document.getElementById('g-progress-shown'), busy = document.getElementById('g-progress-shown-busy');
        if (!bar || !busy) return null;
        const field = bar.closest('.ui-progress-field'), head = field?.querySelector('.ui-progress-field__head'), name = head?.firstElementChild, value = head?.querySelector('.ui-progress-field__value');
        const r = e => { const b = e.getBoundingClientRect(); return { l: b.left, r: b.right, t: b.top, b: b.bottom, w: b.width, h: b.height }; };
        const d = document.createElement('div'); d.style.marginLeft = 'var(--ui-spacing-xxs)'; document.body.append(d); const xxs = parseFloat(getComputedStyle(d).marginLeft); d.remove();
        return { lang: document.documentElement.lang, field: !!field && bar.parentElement === field,
          own: [bar.getAttribute('aria-label'), bar.getAttribute('aria-labelledby')], hidden: head?.getAttribute('aria-hidden'), text: value?.textContent,
          name: name?.textContent, head: r(head), nameBox: r(name), valueBox: r(value), bar: r(bar), xxs, lh: parseFloat(getComputedStyle(head).lineHeight),
          tabular: getComputedStyle(value).fontVariantNumeric, busyValue: !!busy.closest('.ui-progress-field')?.querySelector('.ui-progress-field__value'), busyField: !!busy.closest('.ui-progress-field'),
          busyIndeterminate: busy.matches(':indeterminate'), busyLabelled: busy.getAttribute('aria-label') === busy.closest('.ui-progress-field')?.querySelector('.ui-progress-field__head')?.textContent };
      }, dir);
      if (!m) { failed.push(`${dir}:fixtures missing`); await q.close(); continue; }
      seen[dir] = m;
      if (m.lang !== 'es') failed.push(`${dir}:lang ${m.lang}`);
      if (!m.field) failed.push(`${dir}:not in its field`);
      if (m.own[0] !== m.name || m.own[1] !== null) failed.push(`${dir}:named ${JSON.stringify(m.own)}, not by the text shown (${m.name})`);
      if (m.hidden !== 'true') failed.push(`${dir}:shown text heard (${m.hidden})`);
      if (m.text !== '40 %' || m.name !== 'Upload') failed.push(`${dir}:texts ${JSON.stringify([m.name, m.text])}`);
      if (Math.abs(m.bar.t - m.head.b - m.xxs) > 0.5) failed.push(`${dir}:gap ${m.bar.t - m.head.b}≠${m.xxs}`);
      if (Math.abs(m.head.l - m.bar.l) > 3 / 64 || Math.abs(m.head.w - m.bar.w) > 3 / 64) failed.push(`${dir}:head and bar not one column (${m.head.l},${m.head.w} / ${m.bar.l},${m.bar.w})`);
      if (!(m.nameBox.w + m.valueBox.w < m.head.w)) failed.push(`${dir}:no room between name and value`);
      if (m.head.h >= 2 * m.lh || m.nameBox.t >= m.valueBox.b || m.valueBox.t >= m.nameBox.b) failed.push(`${dir}:not one line`);
      const start = dir === 'ltr' ? ['l', 'r'] : ['r', 'l'];
      if (Math.abs(m.nameBox[start[0]] - m.head[start[0]]) > 3 / 64) failed.push(`${dir}:name not at the line's start`);
      if (Math.abs(m.valueBox[start[1]] - m.head[start[1]]) > 3 / 64) failed.push(`${dir}:value not at the line's end`);
      if (!m.tabular.includes('tabular-nums')) failed.push(`${dir}:figures ${m.tabular}`);
      if (!m.busyField || m.busyValue || !m.busyIndeterminate || !m.busyLabelled) failed.push(`${dir}:busy ${JSON.stringify([m.busyField, m.busyValue, m.busyIndeterminate, m.busyLabelled])}`);
      if (dir === 'ltr') {
        const ids = await q.getByRole('progressbar', { name: 'Upload', exact: true }).evaluateAll(es => es.map(e => e.id));
        await q.evaluate(() => document.getElementById('g-progress-shown').removeAttribute('aria-label'));
        const control = await q.getByRole('progressbar', { name: 'Upload', exact: true }).evaluateAll(es => es.map(e => e.id));
        await q.evaluate(() => document.getElementById('g-progress-shown').setAttribute('aria-label', 'Upload'));
        seen.names = { ids, control };
        if (!ids.includes('g-progress-shown')) failed.push(`name:${JSON.stringify(ids)}`);
        if (control.includes('g-progress-shown')) failed.push(`name control: the bar kept its name without its aria-label (${control})`);
        if (engine === 'chromium') {
          const cdp = await q.context().newCDPSession(q);
          const { root } = await cdp.send('DOM.getDocument'); const { nodeId } = await cdp.send('DOM.querySelector', { nodeId: root.nodeId, selector: '#g-progress-shown' });
          const { nodes } = await cdp.send('Accessibility.getPartialAXTree', { nodeId, fetchRelatives: false });
          const ax = nodes.find(n => n.role?.value === 'progressbar'); seen.ax = ax?.name?.value;
          if (seen.ax !== 'Upload') failed.push(`ax name ${seen.ax}`);
        }
      }
      if (errs.length) failed.push(`${dir}:errors ${errs}`);
      await q.close();
    }
    return { seen, failed };
  }, s => s.failed.length === 0);
  // N5c: a disabled close mark under sentinel colours, plain on the gallery and in each kind of
  // toast on /toasts, at rest and under the pointer; an enabled one and a filled one before it
  // is disabled show the page is live.
  await check('disabled close: the disabled ground and ink at rest and under the pointer, plain and in each kind of toast', async () => {
    const failed = [], seen = {};
    const sent = { 'disabled-fg': [210, 20, 120], 'disabled-bg': [20, 210, 120], 'surface-hover': [120, 20, 210], 'on-surface': [250, 230, 10],
      'surface-alt': [10, 120, 250], 'on-surface-alt': [250, 120, 10], success: [200, 40, 40], 'success-hover': [40, 200, 40], 'on-success': [250, 250, 0] };
    const rgb = c => `rgb(${c.join(', ')})`, near = (a, b) => a.reduce((t, v, i) => t + (v - b[i]) ** 2, 0) <= 3 * 6 ** 2;
    const page = async (path) => { const q = await fresh(true, { deviceScaleFactor: 4, reducedMotion: 'reduce' }); await q.setViewportSize({ width: 1280, height: 768 });
      await q.goto(new URL(path, url).href); await q.mouse.move(0, 0);
      await q.evaluate(sent => { for (const [t, c] of Object.entries(sent)) document.documentElement.style.setProperty('--ui-' + t, `rgb(${c.join(', ')})`); }, sent);
      const took = await q.evaluate(() => { const d = document.createElement('div'); d.style.color = 'var(--ui-disabled-bg)'; document.body.append(d); const c = getComputedStyle(d).color; d.remove(); return c; });
      if (took !== rgb(sent['disabled-bg'])) failed.push(`${path}:tokens:sentinels not applied (${took})`);
      return q; };
    const look = (q, sel) => q.evaluate(sel => { const c = document.querySelector(sel), k = getComputedStyle(c); return { bg: k.backgroundColor, ink: k.color, cursor: k.cursor, off: c.matches(':disabled') }; }, sel);
    const hover = async (q, sel, who) => { const b = await q.locator(sel).boundingBox(), cx = b.x + b.width / 2, cy = b.y + b.height / 2; await q.mouse.move(cx, cy);
      const on = await q.evaluate(([sel, cx, cy]) => { const c = document.querySelector(sel); return [c.contains(document.elementFromPoint(cx, cy)), c.matches(':hover')]; }, [sel, cx, cy]);
      if (!on[0] || !on[1]) { failed.push(`hover:${who}:covered (${on})`); return null; }
      return look(q, sel); };
    const disabledLook = async (q, sel, who) => {
      const rest = await look(q, sel); seen[who] = { rest };
      if (!rest.off) failed.push(`${who}:not disabled`);
      if (rest.bg !== rgb(sent['disabled-bg']) || rest.ink !== rgb(sent['disabled-fg']) || rest.cursor !== 'not-allowed') failed.push(`${who}:at rest ${JSON.stringify(rest)}`);
      const restPx = await pixelOf(q, sel, img => img.w / 2, () => 3);
      if (!restPx) failed.push(`${who}:covered`); else if (!near(restPx, sent['disabled-bg'])) failed.push(`${who}:painted at rest ${restPx}`);
      const hov = await hover(q, sel, who); seen[who].hov = hov;
      if (hov && (hov.bg !== rgb(sent['disabled-bg']) || hov.ink !== rgb(sent['disabled-fg']) || hov.cursor !== 'not-allowed')) failed.push(`${who}:hovered ${JSON.stringify(hov)}`);
      if (hov) { const px = await pixelOf(q, sel, img => img.w / 2, () => 3); if (!px) failed.push(`${who}:covered hovered`); else if (!near(px, sent['disabled-bg'])) failed.push(`${who}:painted hovered ${px}`); }
      await q.mouse.move(0, 0); };
    let q = await page('/');
    const on = await hover(q, '#g-close-on', 'enabled'); seen.enabled = on;
    if (on && on.bg !== rgb(sent['surface-hover'])) failed.push(`enabled:hovered ${JSON.stringify(on)} (the control)`);
    await q.mouse.move(0, 0);
    await disabledLook(q, '#g-close-off', 'plain');
    await q.close();
    q = await page('/toasts');
    const live = await hover(q, '#g-toast-top-start .ui-toast__close', 'filled control'); seen.control = live;
    if (live && live.bg !== rgb(sent['success-hover'])) failed.push(`filled control:hovered ${JSON.stringify(live)}`);
    await q.mouse.move(0, 0);
    for (const [kind, id] of [['ok', 'g-toast-top-start'], ['info', 'g-toast-top-center'], ['warning', 'g-toast-top-end'], ['error', 'g-toast-middle-start'], ['plain', 'g-toast-middle-center']]) {
      const sel = `#${id} .ui-toast__close`;
      await q.evaluate(sel => { document.querySelector(sel).disabled = true; }, sel);
      await disabledLook(q, sel, 'toast ' + kind);
    }
    await q.close();
    return { seen, failed };
  }, s => s.failed.length === 0);
  // A sheet adopted beside the page's own (and the harness's, which a mode may add) for as long
  // as `f` runs, then taken back: the others stay as they were.
  // Each call takes back its own sheet alone, so calls nest.
  const withSheet = async (q, css, f) => {
    const id = await q.evaluate(css => { const sh = new CSSStyleSheet(); sh.replaceSync(css); window.__sheets = window.__sheets || new Map();
      const id = window.__sheets.size + 1 + Math.random(); window.__sheets.set(id, sh); document.adoptedStyleSheets = [...document.adoptedStyleSheets, sh]; return id; }, css);
    try { return await f(); } finally { await q.evaluate(id => { const sh = window.__sheets.get(id); window.__sheets.delete(id); document.adoptedStyleSheets = document.adoptedStyleSheets.filter(x => x !== sh); }, id); }
  };
  // N5h: the value-less bar is the kit's, not the browser's, whose native one Blink repaints on
  // a timer. A third-wide segment sweeps the track on a CSS animation the page can pause: paused
  // at a time T, the painted middle row must hold the segment where an easing computed HERE
  // (not read back from the engine) puts it, and right to left mirrors it. Colours are
  // sentinels, so segment, ground and stripes are told apart by value. Paused, the picture must
  // not move: a layer the page cannot pause (the track part painted on its own) would.
  await check('progress with no value: the kit draws it, a third-wide segment sweeping start to end on the painted layer, mirrored right to left; striped and still where motion is reduced; native under forced colours (Chromium only); valued and striped bars untouched', async () => {
    const failed = [], seen = {};
    const SEG = [255, 0, 200], GROUND = [0, 200, 255], ACTIVE = [255, 200, 0];
    const sentinels = `html:root:root:root { --ui-primary-border: rgb(${SEG}); --ui-surface-alt: rgb(${GROUND}); --ui-primary-active: rgb(${ACTIVE}); }`;
    const bezier = (x1, y1, x2, y2) => t => { let lo = 0, hi = 1, s = 0.5;
      for (let i = 0; i < 60; i++) { s = (lo + hi) / 2; if (3 * (1 - s) ** 2 * s * x1 + 3 * (1 - s) * s * s * x2 + s ** 3 < t) lo = s; else hi = s; }
      return 3 * (1 - s) ** 2 * s * y1 + 3 * (1 - s) * s * s * y2 + s ** 3; };
    const ease = bezier(0.42, 0, 0.58, 1);
    // Each column of the middle row, named by the sentinel it is nearest to.
    const row = img => { const y = img.h >> 1, out = [];
      for (let x = 0; x < img.w; x++) { const c = img.at(x, y).split(',').map(Number), d = k => k.reduce((s, v, i) => s + (v - c[i]) ** 2, 0);
        out.push([['seg', SEG], ['ground', GROUND], ['active', ACTIVE]].sort((a, b) => d(a[1]) - d(b[1]))[0][0]); }
      return out; };
    const open = async (opts, dir = 'ltr') => {
      const q = await fresh(true, opts); const errs = []; q.on('pageerror', e => errs.push(String(e)));
      await q.setViewportSize({ width: 1024, height: 768 }); await q.goto(url);
      const ok = await q.evaluate(dir => { document.documentElement.dir = dir; const e = document.getElementById('g-progress-shown-busy'); e?.scrollIntoView({ block: 'center' });
        return { busy: !!e && e.matches(':indeterminate'), valued: !!document.getElementById('g-progress-shown'), striped: !!document.querySelector('.ui-progress--animated:indeterminate'),
          still: !!document.getElementById('g-progress-striped-busy')?.matches('.ui-progress--striped:not(.ui-progress--animated):indeterminate'),
          dir: getComputedStyle(document.documentElement).direction }; }, dir);
      return [q, errs, ok];
    };
    const style = q => q.evaluate(() => { const e = document.getElementById('g-progress-shown-busy'), c = getComputedStyle(e);
      return { appearance: c.appearance, name: c.animationName, duration: c.animationDuration, fn: c.animationTimingFunction, count: c.animationIterationCount,
        direction: c.animationDirection, h: e.getBoundingClientRect().height, rem: parseFloat(getComputedStyle(document.documentElement).fontSize),
        probe: (() => { const d = document.createElement('div'); d.style.color = 'var(--ui-primary-border)'; d.style.background = 'var(--ui-surface-alt)'; document.body.append(d); const r = [getComputedStyle(d).color, getComputedStyle(d).backgroundColor]; d.remove(); return r; })() }; });
    const shot = async q => pixels(await q.locator('#g-progress-shown-busy').screenshot());
    const fixtures = (tag, ok) => { if (!ok.busy || !ok.valued || !ok.striped || !ok.still) { failed.push(`${tag}:fixtures missing ${JSON.stringify(ok)}`); return false; } return true; };
    const sentinelsTook = (tag, s) => { if (s.probe[0] !== `rgb(${SEG.join(', ')})` || s.probe[1] !== `rgb(${GROUND.join(', ')})`) { failed.push(`${tag}:sentinel: tokens not applied (${s.probe})`); return false; } return true; };

    for (const dir of ['ltr', 'rtl']) {
      const [q, errs, ok] = await open({}, dir);
      if (fixtures(dir, ok)) {
        if (ok.dir !== dir) failed.push(`${dir}:fixture dir ${ok.dir}`);
        await withSheet(q, sentinels, async () => {
          const s = await style(q); seen[dir] = { ...s };
          if (!sentinelsTook(dir, s)) return;
          if (s.appearance !== 'none') { failed.push(`${dir}:native bar still drawn (appearance ${s.appearance})`); return; }
          if (s.name !== 'ui-sweep' || s.duration !== '1.5s' || s.fn !== 'ease-in-out' || s.count !== 'infinite') { failed.push(`${dir}:no sweep on the element (${s.name} ${s.duration} ${s.fn} ${s.count})`); return; }
          if (s.h !== s.rem) failed.push(`${dir}:height ${s.h}, wanted 1rem = ${s.rem}`);
          const pause = T => q.evaluate(T => { const e = document.getElementById('g-progress-shown-busy');
            const as = document.getAnimations().filter(a => a.effect?.target === e && !a.effect.pseudoElement && a.animationName === 'ui-sweep'); as.forEach(a => { a.pause(); a.currentTime = T; }); return as.length; }, T);
          // 1875 is in the second turn, where a sweep that bounces back (`alternate`) parts from one
          // that starts over from the start edge; the first turn cannot tell them apart.
          for (const T of [375, 750, 1125, 1875]) {
            const n = await pause(T);
            if (n !== 1) { failed.push(`${dir}:T=${T}: ${n} sweeps on the element to pause, wanted 1`); continue; }
            const first = await shot(q); await q.waitForTimeout(300); const second = await shot(q);
            if (first.w !== second.w || [...Array(first.w).keys()].some(x => first.at(x, first.h >> 1) !== second.at(x, second.h >> 1))) { failed.push(`${dir}:T=${T}: layer control: the picture moved while the sweep was paused, so a part the page cannot pause is painting`); continue; }
            const cols = row(first), W = first.w, seg = cols.flatMap((k, x) => k === 'seg' ? [x] : []);
            const a = W * (-1 / 3 + 4 / 3 * ease((T % 1500) / 1500)), b = a + W / 3;
            let want = [Math.max(0, Math.floor(a)), Math.min(W - 1, Math.ceil(b) - 1)];
            if (dir === 'rtl') want = [W - 1 - want[1], W - 1 - want[0]];
            const got = seg.length ? [seg[0], seg.at(-1)] : null;
            seen[`${dir}@${T}`] = { W, got, want };
            if (!got) failed.push(`${dir}:T=${T}: no segment column (invisible, or the track's colour)`);
            else if (seg.length !== got[1] - got[0] + 1) failed.push(`${dir}:T=${T}: the segment is not one run (${seg.length} columns over [${got}])`);
            else if (got[0] === 0 && got[1] === W - 1) failed.push(`${dir}:T=${T}: whole row segment (the segment fills the track)`);
            else if (Math.abs(got[0] - want[0]) > 2 || Math.abs(got[1] - want[1]) > 2) failed.push(`${dir}:T=${T}: segment at [${got}], wanted [${want}] of ${W}`);
            if (got && cols.some((k, x) => (x < got[0] || x > got[1]) && k !== 'ground')) failed.push(`${dir}:T=${T}: something else than the ground beside the segment`);
          }
          const variants = await q.evaluate(() => { const v = getComputedStyle(document.getElementById('g-progress-shown')), st = getComputedStyle(document.querySelector('.ui-progress--animated:indeterminate')),
            still = getComputedStyle(document.getElementById('g-progress-striped-busy'));
            return { valued: [v.appearance, v.animationName], striped: st.animationName, still: [still.animationName, still.backgroundSize] }; });
          seen[`${dir}:variants`] = variants;
          if (variants.striped !== 'ui-stripes') failed.push(`${dir}:variant swept (${variants.striped})`);
          if (variants.still[0] !== 'none' || variants.still[1] !== '16px 16px') failed.push(`${dir}:still striped bar swept (${variants.still})`);
          if (variants.valued[0] === 'none' || variants.valued[1] !== 'none') failed.push(`${dir}:valued bar caught (${variants.valued})`);
        });
      }
      if (errs.length) failed.push(`${dir}:errors ${errs}`);
      await q.close();
    }

    {
      const [q, errs, ok] = await open({ reducedMotion: 'reduce' });
      if (fixtures('reduced', ok)) await withSheet(q, sentinels, async () => {
        const s = await style(q); seen.reduced = s;
        if (!sentinelsTook('reduced', s)) return;
        if (s.appearance !== 'none') { failed.push(`reduced:native bar still drawn (appearance ${s.appearance})`); return; }
        const running = await q.evaluate(() => document.getAnimations().filter(a => a.effect?.target === document.getElementById('g-progress-shown-busy')).length);
        if (s.name !== 'none' || running) { failed.push(`reduced:still moving (${s.name}, ${running} animations)`); return; }
        const first = await shot(q); await q.waitForTimeout(500); const second = await shot(q);
        if ([...Array(first.w).keys()].some(x => first.at(x, first.h >> 1) !== second.at(x, second.h >> 1))) failed.push('reduced:frames differ');
        const cols = row(first), third = Math.floor(cols.length / 3);
        if (cols.includes('ground')) failed.push(`reduced:ground showing (a frozen segment, not stripes): ${cols.filter(k => k === 'ground').length} columns`);
        for (let i = 0; i < 3; i++) { const part = cols.slice(i * third, (i + 1) * third); if (!part.includes('seg') || !part.includes('active')) failed.push(`reduced:no stripes in third ${i + 1}`); }
      });
      if (errs.length) failed.push(`reduced:errors ${errs}`);
      await q.close();
    }

    if (engine === 'chromium') {
      const [q, errs, ok] = await open({});
      await q.emulateMedia({ forcedColors: 'active' });
      if (fixtures('forced', ok)) {
        const m = await q.evaluate(() => { const c = getComputedStyle(document.getElementById('g-progress-shown-busy')); return { media: matchMedia('(forced-colors: active)').matches, appearance: c.appearance, name: c.animationName }; });
        seen.forced = m;
        if (!m.media) failed.push('forced:media not emulated');
        else if (m.appearance !== 'auto' || m.name !== 'none') failed.push(`forced:appearance ${m.appearance}, animation ${m.name}: the system's bar, still, was wanted`);
      }
      if (errs.length) failed.push(`forced:errors ${errs}`);
      await q.close();
    }
    return { seen, failed };
  }, s => s.failed.length === 0);
  // N5d: list groups and a flush accordion on /lists.
  const listsAt = async (width, opts = {}) => { const q = await fresh(true, { reducedMotion: 'reduce', ...opts }); const errs = []; q.on('pageerror', e => errs.push(String(e)));
    await q.setViewportSize({ width, height: 900 }); await q.goto(new URL('/lists', url).href); await q.mouse.move(0, 0); return [q, errs]; };
  const probeColour = (q, t) => q.evaluate(t => { const d = document.createElement('div'); d.style.color = `var(--ui-${t})`; document.body.append(d); const c = getComputedStyle(d).color; d.remove(); return c; }, t);
  // A2: a sidenav in web-base's aside, as its docstring writes the recipe: from 48em beside
  // <main>, sticky below the sticky navbar, scrolling inside itself; narrower, a sheet a button
  // in the aside, above <main> there, opens. /aside, /aside/two, /aside/three, /aside/four are
  // its pages; /aside/bare holds the sidenav with no offcanvas, /aside/plain a navbar not sticky.
  const asideAt = async (path, width, height = 700, dir = 'ltr', opts = {}) => {
    const q = await fresh(true, { reducedMotion: 'reduce', ...opts }); const errs = []; q.on('pageerror', e => errs.push(String(e)));
    await q.setViewportSize({ width, height }); await q.goto(new URL(path, url).href);
    await q.evaluate(dir => { document.documentElement.dir = dir; window.__loaded = 1; }, dir);
    return [q, errs];
  };
  const asideGeometry = q => q.evaluate(() => {
    const R = e => { if (!e) return null; const r = e.getBoundingClientRect(); return { l: r.left, r: r.right, t: r.top, b: r.bottom, w: r.width, h: r.height }; };
    const nav = document.getElementById('g-sidenav'), dlg = document.getElementById('g-aside');
    const box = document.querySelector('.wb-aside > .ui-sidenav, .wb-aside > .ui-offcanvas'), btn = document.getElementById('g-aside-open');
    const links = [...nav.querySelectorAll('a.ui-sidenav__link')];
    return { nav: R(nav), main: R(document.querySelector('main.wb-main')), sticky: R(box), header: R(document.querySelector('header.wb-header')), first: R(links[0]),
      headShown: dlg ? getComputedStyle(dlg.querySelector('.ui-dialog__head')).display : null, modal: !!dlg?.matches(':modal'),
      head: R(dlg?.querySelector('.ui-dialog__head')), title: dlg?.querySelector('.ui-dialog__title')?.textContent ?? null,
      close: dlg ? getComputedStyle(dlg.querySelector('.ui-close')).display : null,
      mainTop: (m => m.getBoundingClientRect().top + parseFloat(getComputedStyle(m).paddingTop))(document.querySelector('main.wb-main')),
      scrollPad: parseFloat(getComputedStyle(document.documentElement).scrollPaddingTop),
      gap: (() => { const d = document.createElement('div'); d.style.paddingTop = 'var(--wb-gap)'; document.body.append(d); const g = parseFloat(getComputedStyle(d).paddingTop); d.remove(); return g; })(),
      button: btn ? getComputedStyle(btn).display : null, buttonBox: R(btn),
      current: links.filter(a => a.getAttribute('aria-current') === 'page').map(a => a.getAttribute('href')),
      shownLinks: links.filter(a => a.checkVisibility()).length,
      position: getComputedStyle(box).position, overflowY: getComputedStyle(box).overflowY, scrollY: window.scrollY, csp: window.__csp || [] };
  });
  await check('sidenav wide: in the aside beside <main> from 48em (right to left at the inline start), its sheet\'s head and its button gone, its links clear of the edge a ring needs', async () => {
    const out = {}, failed = [];
    for (const [dir, width] of [['ltr', 1470], ['rtl', 1470], ['ltr', 768]]) {
      const tag = `${dir}@${width}`;
      const [q, errs] = await asideAt('/aside', width, 700, dir); const g = await asideGeometry(q); out[tag] = g;
      if (!g.nav || !g.main) failed.push(`${tag}: fixture: no sidenav or main`);
      else {
        if (dir === 'ltr' ? !(g.nav.r <= g.main.l) : !(g.nav.l >= g.main.r)) failed.push(`${tag}: the sidenav is not beside main at its inline start (nav ${g.nav.l}..${g.nav.r}, main ${g.main.l}..${g.main.r})`);
        if (!(g.nav.t < g.main.b && g.nav.b > g.main.t)) failed.push(`${tag}: the sidenav and main do not share a row`);
        if (g.modal || g.button !== 'none') failed.push(`${tag}: drawn as a sheet, or its button shown (modal ${g.modal}, button ${g.button})`);
        if (g.headShown === 'none' || g.title !== 'Site menu' || g.close !== 'none') failed.push(`${tag}: its title is not shown over the menu alone (head ${g.headShown}, title ${g.title}, close ${g.close})`);
        if (Math.abs(g.sticky.t - g.mainTop) > 0.5) failed.push(`${tag}: the menu starts at ${g.sticky.t}, not level with <main>'s content at ${g.mainTop}`);
        if (g.shownLinks !== 2) failed.push(`${tag}: ${g.shownLinks} links shown, wanted the two outside the closed group`);
        // The ring is 2px wide and drawn 2px out (kit.css's focus rule): 4px on each side.
        // The title stands where a link would, 4px in from the block start, and the links follow it.
        const inset = [dir === 'ltr' ? g.first.l - g.sticky.l : g.sticky.r - g.first.r, dir === 'ltr' ? g.sticky.r - g.first.r : g.first.l - g.sticky.l, g.head ? g.head.t - g.sticky.t : null];
        if (inset.some(v => v !== 4)) failed.push(`${tag}: the first link stands ${inset.slice(0, 2)} px in from the scrolling menu's inline start and end, and its title ${inset[2]} px from its block start, wanted 4 each`);
        if (g.head && g.first.t !== g.head.b) failed.push(`${tag}: the first link starts at ${g.first.t}, not under its title at ${g.head.b}`);
      }
      if (errs.length || g.csp.length) failed.push(`${tag}: errors ${errs} csp ${g.csp}`);
      await q.close();
    }
    const [q, errs] = await asideAt('/aside', 767); const g = await asideGeometry(q); out['ltr@767'] = { shownLinks: g.shownLinks, button: g.button };
    if (g.shownLinks !== 0 || g.button === 'none') failed.push(`ltr@767: below 48em the menu shows ${g.shownLinks} links and its button is ${g.button}`);
    if (errs.length) failed.push(`767: errors ${errs}`);
    await q.close();
    return { out, failed };
  }, s => s.failed.length === 0);
  await check('sidenav current link: the strong ink and weight, and the rail in the brand\'s colour at its inline start (right to left too, and under forced colours in Chromium), which a link not current lacks; a group holding it open', async () => {
    const failed = [], seen = {};
    for (const dir of ['ltr', 'rtl']) {
      const [q, errs] = await asideAt('/aside/two', 1470, 700, dir);
      const brand = await probeColour(q, 'primary-border');
      const m = await q.evaluate(() => { const cur = document.querySelector('#g-sidenav a[aria-current="page"]'), other = document.querySelector('#g-sidenav a[href="/aside"]');
        const a = cur && getComputedStyle(cur, '::after');
        return { cur: cur?.getAttribute('href'), weight: cur && getComputedStyle(cur).fontWeight, otherWeight: getComputedStyle(other).fontWeight,
          rail: a && [a.content, a.borderInlineStartStyle, a.borderInlineStartWidth, a.borderInlineStartColor], otherRail: getComputedStyle(other, '::after').content }; });
      seen[dir] = m;
      if (m.cur !== '/aside/two') failed.push(`${dir}: fixture: the current link is ${m.cur}`);
      else {
        if (!(Number(m.weight) > Number(m.otherWeight))) failed.push(`${dir}: weight ${m.weight} not above ${m.otherWeight}`);
        if (!m.rail || m.rail[0] !== '""' || m.rail[1] !== 'solid' || parseFloat(m.rail[2]) <= 0 || m.rail[3] !== brand) failed.push(`${dir}: rail ${JSON.stringify(m.rail)}, wanted a solid edge in ${brand}`);
        if (m.otherRail !== 'none') failed.push(`${dir}: a link not current draws a rail (${m.otherRail})`);
        const shot = async sel => pixels(await q.locator(sel).screenshot());
        const [c, o] = [await shot('#g-sidenav a[aria-current="page"]'), await shot('#g-sidenav a[href="/aside"]')];
        const rgb = brand.match(/\d+/g).join(','), x = img => dir === 'ltr' ? 0 : img.w - 1;
        if (c.at(x(c), c.h >> 1) !== rgb) failed.push(`${dir}: the rail is not painted at the link's inline start: ${c.at(x(c), c.h >> 1)} vs ${rgb}`);
        if (o.at(x(o), o.h >> 1) === rgb) failed.push(`${dir}: a link not current is painted in the rail's colour at its inline start`);
      }
      if (errs.length) failed.push(`${dir}: errors ${errs}`);
      await q.close();
    }
    if (engine === 'chromium') {
      const [q, errs] = await asideAt('/aside/two', 1470); await q.emulateMedia({ forcedColors: 'active' });
      const f = await q.evaluate(() => { const a = getComputedStyle(document.querySelector('#g-sidenav a[aria-current="page"]'), '::after');
        return { media: matchMedia('(forced-colors: active)').matches, rail: [a.content, a.display, a.borderInlineStartStyle, a.borderInlineStartWidth, a.borderInlineStartColor] }; });
      seen.forced = f;
      if (!f.media) failed.push('forced: media not emulated');
      else {
        if (f.rail[0] !== '""' || f.rail[1] === 'none' || f.rail[2] !== 'solid' || parseFloat(f.rail[3]) <= 0 || /rgba\(0, 0, 0, 0\)|transparent/.test(f.rail[4])) failed.push(`forced: the rail is lost (${f.rail})`);
        // What the eye gets: the current link's first column differs from a link's not current.
        const shot = async sel => pixels(await q.locator(sel).screenshot());
        const [c, o] = [await shot('#g-sidenav a[aria-current="page"]'), await shot('#g-sidenav a[href="/aside"]')];
        if (c.at(0, c.h >> 1) === o.at(0, o.h >> 1)) failed.push(`forced: no rail painted at the current link's start (${c.at(0, c.h >> 1)} as a link not current)`);
      }
      if (errs.length) failed.push(`forced: errors ${errs}`);
      await q.close();
    }
    const [q, errs] = await asideAt('/aside/three', 1470);
    const gr = await q.evaluate(() => { const cur = document.querySelector('#g-sidenav a[aria-current="page"]');
      return { cur: cur?.getAttribute('href'), open: cur?.closest('details')?.open, visible: cur?.checkVisibility() }; });
    seen.group = gr;
    if (gr.cur !== '/aside/three' || gr.open !== true || gr.visible !== true) failed.push(`a group holding the current page: ${JSON.stringify(gr)}, wanted it open and the link shown`);
    if (errs.length) failed.push(`group: errors ${errs}`);
    await q.close();
    return { seen, failed };
  }, s => s.failed.length === 0);
  await check('sidenav across swaps: a link in it swaps <main> only, the same menu stays and its mark moves; Back moves it back', async () => {
    const [q, errs] = await asideAt('/aside', 1470); const failed = [], seen = {};
    await q.evaluate(() => { window.__nav = document.getElementById('g-sidenav'); window.__nav.__k = 1; });
    const state = () => q.evaluate(() => ({ path: location.pathname, same: document.getElementById('g-sidenav') === window.__nav && window.__nav.__k === 1, loaded: window.__loaded,
      current: [...document.querySelectorAll('#g-sidenav a[aria-current="page"]')].map(a => a.getAttribute('href')), h1: document.getElementById('g-aside-heading')?.textContent }));
    const settled = p => q.waitForFunction(p => location.pathname === p && document.getElementById('g-aside-heading')?.textContent === 'Page ' + p
      && document.querySelector('#g-sidenav a[aria-current="page"]')?.getAttribute('href') === p, p, { timeout: 5000 }).catch(() => {});
    seen.before = await state();
    await q.locator('#g-sidenav a[href="/aside/two"]').click(); await settled('/aside/two');
    seen.swapped = await state();
    await q.goBack(); await settled('/aside');
    seen.back = await state();
    // htmx 4 restores a page from its history whole (measured, and web-base's nav check holds
    // the mark after Back, never the node), so Back is held to the mark alone. A wait that
    // runs out falls through to the state below, which then names what did not happen.
    const marked = (s, p) => s.path === p && s.loaded === 1 && s.current.length === 1 && s.current[0] === p && s.h1 === 'Page ' + p;
    if (!(marked(seen.before, '/aside') && seen.before.same)) failed.push(`fixture: before ${JSON.stringify(seen.before)}`);
    if (!(marked(seen.swapped, '/aside/two') && seen.swapped.same)) failed.push(`after the swap ${JSON.stringify(seen.swapped)}`);
    if (!marked(seen.back, '/aside')) failed.push(`after Back ${JSON.stringify(seen.back)}`);
    if (errs.length) failed.push(`errors ${errs}`);
    await q.close(); return { seen, failed };
  }, s => s.failed.length === 0);
  await check('sidenav sticky: scrolled, the menu stands at a sticky navbar\'s bottom edge (at 1470 and at 800, in an offcanvas or bare), at the window\'s top under a navbar that scrolls away, its first link uncovered', async () => {
    const failed = [], seen = {};
    for (const [path, width, top] of [['/aside', 1470, 'header'], ['/aside', 800, 'header'], ['/aside/bare', 1470, 'header'], ['/aside/plain', 1470, 'window'], ['/aside/themed', 1470, 'header']]) {
      const tag = `${path}@${width}`;
      const [q, errs] = await asideAt(path, width);
      const before = await asideGeometry(q);
      await q.evaluate(() => scrollTo(0, 600)); await q.waitForTimeout(100);
      const after = await asideGeometry(q);
      const hit = await q.evaluate(() => { const a = document.querySelector('#g-sidenav a'), r = a.getBoundingClientRect(); return a.contains(document.elementFromPoint(r.left + r.width / 2, r.top + r.height / 2)); });
      seen[tag] = { before: before.sticky, after: after.sticky, header: after.header };
      // A gap below the bar or the window's top, the page's own (16px, or the host's 24 on /aside/themed):
      // where wb.css's gap puts it unscrolled.
      const want = (top === 'header' ? after.header.b : 0) + after.gap;
      if (after.gap !== (path === '/aside/themed' ? 24 : 16)) failed.push(`${tag}: fixture: the page's gap is ${after.gap}`);
      // A fragment stops below the sticky header, however tall a host's gap makes it (WCAG 2.4.11).
      if (top === 'header' && Math.abs(after.scrollPad - after.header.b) > 0.5) failed.push(`${tag}: the scroll padding is ${after.scrollPad}, not the sticky header's ${after.header.b}`);
      if (after.scrollY !== 600) failed.push(`${tag}: fixture: the page scrolled to ${after.scrollY}, not 600`);
      else {
        if (after.position !== 'sticky') failed.push(`${tag}: the menu is ${after.position}, not sticky`);
        if (before.main.t - after.main.t !== 600) failed.push(`${tag}: witness: <main> moved ${before.main.t - after.main.t}px, not the page's 600`);
        if (Math.abs(before.sticky.t - before.mainTop) > 0.5) failed.push(`${tag}: unscrolled, the menu starts at ${before.sticky.t}, not level with <main>'s content at ${before.mainTop}`);
        if (Math.abs(after.sticky.t - want) > 0.5) failed.push(`${tag}: the menu stands at ${after.sticky.t}, wanted ${want} (a gap below ${top === 'header' ? 'the sticky navbar\'s bottom' : 'the window\'s top'})`);
        if (!hit) failed.push(`${tag}: the first link is covered at its centre`);
      }
      if (errs.length) failed.push(`${tag}: errors ${errs}`);
      await q.close();
    }
    return { seen, failed };
  }, s => s.failed.length === 0);
  await check('sidenav taller than the window: it ends at the window\'s bottom and the wheel scrolls it inside itself, the page unmoved (in an offcanvas, bare, and under a navbar that scrolls away)', async () => {
    const failed = [], seen = {};
    for (const path of ['/aside', '/aside/bare', '/aside/plain']) {
      const [q, errs] = await asideAt(path, 1470, 300);
      // Measured once the page has scrolled the menu to where it sticks: under a navbar that
      // scrolls away it starts below the navbar at the top of the page, a window tall.
      const m = await q.evaluate(() => {
        const ul = document.querySelector('#g-sidenav > ul'), box = document.querySelector('.wb-aside > .ui-sidenav, .wb-aside > .ui-offcanvas');
        for (let i = 0; i < 30; i++) { const li = ul.firstElementChild.cloneNode(true); li.querySelector('a').removeAttribute('aria-current'); ul.append(li); }
        scrollTo(0, 600);
        const r = box.getBoundingClientRect();
        return { sh: box.scrollHeight, ch: box.clientHeight, bottom: r.bottom, ih: innerHeight, y: window.scrollY, overflowY: getComputedStyle(box).overflowY, cx: r.left + r.width / 2, cy: r.top + Math.min(r.height, innerHeight - r.top) / 2 };
      });
      // The wheel's scroll lands on a rendering frame, which a headless Chromium can stall: measured
      // 71 to 2060 ms, always the menu's 120px. Waited on it, polled off the frame loop; 5 s is a hang guard.
      await q.mouse.move(m.cx, m.cy); await q.mouse.wheel(0, 120);
      await q.waitForFunction(() => document.querySelector('.wb-aside > .ui-sidenav, .wb-aside > .ui-offcanvas').scrollTop > 0, null, { timeout: 5000, polling: 50 }).catch(() => {});
      await q.waitForTimeout(100);
      const w = await q.evaluate(() => { const box = document.querySelector('.wb-aside > .ui-sidenav, .wb-aside > .ui-offcanvas'), ul = document.querySelector('#g-sidenav > ul');
        const scrolled = box.scrollTop, y = window.scrollY; box.scrollTop = box.scrollHeight; const last = ul.lastElementChild.getBoundingClientRect();
        return { scrolled, y, lastTop: last.top, lastBottom: last.bottom, endGap: box.getBoundingClientRect().bottom - last.bottom }; });
      seen[path] = { ...m, ...w };
      if (!(m.sh > m.ch)) failed.push(`${path}: fixture: the menu (${m.sh}) is no taller than its box (${m.ch})`);
      else {
        if (!(m.bottom <= m.ih)) failed.push(`${path}: the menu ends at ${m.bottom}, below the window's ${m.ih}`);
        if (!(w.scrolled > 0)) failed.push(`${path}: the wheel did not scroll the menu (overflow-y ${m.overflowY})`);
        if (w.y !== m.y) failed.push(`${path}: the wheel moved the page from ${m.y} to ${w.y}`);
        if (!(w.lastBottom <= m.ih && w.lastTop >= 0)) failed.push(`${path}: the last link, scrolled to, is not in the window (${w.lastTop}..${w.lastBottom})`);
        // scrollTop is a whole number and the content's height is not: scrolled to its end, the
        // last link stands up to 1px further from the bottom than the 4 the ring takes.
        if (!(w.endGap >= 4 && w.endGap < 5)) failed.push(`${path}: scrolled to its end, the last link stands ${w.endGap}px from the menu's bottom, wanted the ring's 4 (up to 1px more)`);
      }
      if (errs.length) failed.push(`${path}: errors ${errs}`);
      await q.close();
    }
    return { seen, failed };
  }, s => s.failed.length === 0);
  await check('sidenav narrow: no menu in the page, the aside\'s button above <main> opens it as a sheet with its links', async () => {
    const [q, errs] = await asideAt('/aside', 360); const failed = [];
    const before = await asideGeometry(q);
    if (before.shownLinks !== 0) failed.push(`the menu shows in the page below 48em (${before.shownLinks} links)`);
    if (before.button === 'none' || !(before.buttonBox.w > 0) || !(before.buttonBox.b <= before.main.t)) failed.push(`the button that opens it is hidden or not above <main> (${JSON.stringify(before.buttonBox)})`);
    else {
      await q.locator('#g-aside-open').click(); await q.waitForFunction(() => document.getElementById('g-aside').matches(':modal'), null, { timeout: 2000 }).catch(() => {});
      const after = await asideGeometry(q);
      if (!after.modal) failed.push('the button did not open the sheet');
      else {
        if (after.headShown === 'none') failed.push('the sheet has no head');
        if (after.shownLinks !== 2) failed.push(`${after.shownLinks} links shown in the sheet, wanted the two outside the closed group`);
        if (!(after.first.l >= after.sticky.l && after.first.r <= after.sticky.r)) failed.push('the first link lies outside the sheet');
      }
    }
    if (errs.length || before.csp.length) failed.push(`errors ${errs} csp ${before.csp}`);
    await q.close(); return { before, failed };
  }, s => s.failed.length === 0);
  // A3: below 48em the menu is a modal sheet, and a link in it swaps <main> alone, which would
  // leave the sheet open over the new page: ui.js closes the sheet on a link chosen in it, on
  // nothing else in it, and never a plain dialog on a link in it.
  await check('sidenav narrow: a link in the open sheet closes it and swaps <main>, the same page\'s link by Enter too; a summary, the sheet\'s body or a dropdown\'s item in it leaves it open; a link in a plain dialog leaves that open', async () => {
    const [q, errs] = await asideAt('/aside', 360); const failed = [], seen = {};
    const sheet = () => q.evaluate(() => { const d = document.getElementById('g-aside'), links = [...d.querySelectorAll('a.ui-sidenav__link')];
      return { open: d.open, modal: d.matches(':modal'), shown: links.filter(a => a.checkVisibility()).length, h1: document.getElementById('g-aside-heading')?.textContent,
        loaded: window.__loaded, current: links.filter(a => a.getAttribute('aria-current') === 'page').map(a => a.getAttribute('href')),
        focusMain: document.activeElement?.matches('main.wb-main') }; });
    const openSheet = async () => { await q.locator('#g-aside-open').click();
      await q.waitForFunction(() => document.getElementById('g-aside').matches(':modal'), null, { timeout: 2000 }).catch(() => {}); return sheet(); };
    const settled = p => q.waitForFunction(p => document.getElementById('g-aside-heading')?.textContent === 'Page ' + p && !document.getElementById('g-aside').open
      && document.activeElement?.matches('main.wb-main'), p, { timeout: 5000 }).catch(() => {});
    // Each step runs only while the sheet is as the step before left it: a step's own failure
    // is named, and never surfaces as the next click timing out on a sheet in another state.
    const swapped = (s, p) => s.h1 === 'Page ' + p && s.loaded === 1 && s.current.length === 1 && s.current[0] === p;
    const steps = async () => {
      seen.opened = await openSheet();
      if (!seen.opened.modal || seen.opened.shown !== 2) return failed.push(`fixture: the sheet never opened with its two links (${JSON.stringify(seen.opened)})`);
      await q.locator('#g-aside summary.ui-sidenav__summary').click(); seen.summary = await sheet();
      if (!seen.summary.open || !seen.summary.modal) return failed.push('a group\'s summary closed the sheet');
      if (seen.summary.shown !== 4) return failed.push(`witness: the summary's click did not open its group (${seen.summary.shown} links shown)`);
      await q.locator('#g-aside .ui-dialog__title').click(); seen.body = await sheet();
      if (!seen.body.open || !seen.body.modal) return failed.push('a click on the sheet\'s title closed it');
      // A dropdown in the sheet keeps its own way: its item closes the dropdown, not the sheet.
      seen.dropdown = await q.evaluate(() => { const m = document.createElement('div'); m.id = 'g-aside-menu'; m.className = 'ui-dropdown__menu'; m.popover = 'auto';
        const b = document.createElement('button'); b.type = 'button'; b.id = 'g-aside-menu-item'; b.textContent = 'Action'; m.append(b);
        document.querySelector('#g-aside .ui-dialog__body').append(m); m.showPopover(); return m.matches(':popover-open'); });
      await q.locator('#g-aside-menu-item').click();
      const dd = await q.evaluate(() => ({ menu: document.getElementById('g-aside-menu').matches(':popover-open'), open: document.getElementById('g-aside').open }));
      await q.evaluate(() => document.getElementById('g-aside-menu').remove());
      if (!seen.dropdown) return failed.push('fixture: the dropdown in the sheet did not open');
      if (dd.menu) return failed.push('a dropdown\'s item in the sheet left its dropdown open');
      if (!dd.open) return failed.push('a dropdown\'s item in the sheet closed the sheet');
      await q.locator('#g-aside a[href="/aside/two"]').click(); await settled('/aside/two'); seen.link = await sheet();
      if (!swapped(seen.link, '/aside/two')) return failed.push(`the link did not swap <main> in place (${JSON.stringify(seen.link)})`);
      if (seen.link.open || seen.link.modal) return failed.push('the sheet is still open over the new page');
      if (!seen.link.focusMain) return failed.push('the focus is not on <main> after the swap');
      seen.reopened = await openSheet();
      if (!seen.reopened.modal) return failed.push('fixture: the sheet did not open again');
      // Chosen from the keyboard this time: Enter on a focused link is a click.
      await q.locator('#g-aside a[href="/aside/two"]').focus(); await q.keyboard.press('Enter'); await settled('/aside/two'); seen.same = await sheet();
      if (seen.same.open || seen.same.modal || !swapped(seen.same, '/aside/two')) return failed.push(`the same page's link, chosen by Enter, left the sheet open or swapped nothing (${JSON.stringify(seen.same)})`);
    };
    await steps();
    if (errs.length) failed.push(`errors ${errs}`);
    await q.close();
    // A plain dialog keeps its links: a fragment link added to the gallery's Rename dialog.
    const [d, derrs] = await asideAt('/', 1024);
    seen.dialog = await d.evaluate(async () => { const g = document.getElementById('g-dialog'); g.showModal();
      const a = document.createElement('a'); a.href = '#g-dialog'; a.id = 'g-dialog-link'; a.textContent = 'here'; g.append(a); return { before: g.open }; });
    await d.locator('#g-dialog-link').click(); await d.waitForTimeout(100);
    seen.dialog.after = await d.evaluate(() => document.getElementById('g-dialog').open);
    if (!seen.dialog.before) failed.push('fixture: the plain dialog did not open');
    else if (!seen.dialog.after) failed.push('a link in a plain dialog closed it');
    if (derrs.length) failed.push(`dialog: errors ${derrs}`);
    await d.close();
    return { seen, failed };
  }, s => s.failed.length === 0);
  // G: the gallery's own sections in its aside, as a sidenav stands there: a scrollspy in a
  // responsive offcanvas, the aside's button opening it below 48em. A link from / to a page of
  // another aside loads that page whole (the gallery answers the swap with HX-Redirect), since a
  // swap keeps the aside of the page it leaves.
  const contentsGeometry = q => q.evaluate(() => {
    const R = e => { if (!e) return null; const r = e.getBoundingClientRect(); return { l: r.left, r: r.right, t: r.top, b: r.bottom }; };
    const spy = document.getElementById('g-scrollspy'), dlg = document.getElementById('g-contents'), btn = document.getElementById('g-contents-open');
    const box = document.querySelector('.wb-aside > #g-contents'), links = spy ? [...spy.querySelectorAll('a')] : [];
    return { spy: R(spy), main: R(document.querySelector('main.wb-main')), box: R(box), header: R(document.querySelector('header.wb-header')),
      inAside: !!spy?.closest('.wb-aside'), inMain: !!document.querySelector('main.wb-main #g-scrollspy'),
      headShown: dlg ? getComputedStyle(dlg.querySelector('.ui-dialog__head')).display : null, title: dlg?.querySelector('.ui-dialog__title')?.textContent ?? null,
      close: dlg ? getComputedStyle(dlg.querySelector('.ui-close')).display : null,
      titleInk: dlg ? getComputedStyle(dlg.querySelector('.ui-dialog__title')).color : null, headLine: dlg ? getComputedStyle(dlg.querySelector('.ui-dialog__head')).borderBlockEndWidth : null,
      muted: (() => { const d = document.createElement('div'); d.style.color = 'var(--ui-text-muted)'; document.body.append(d); const c = getComputedStyle(d).color; d.remove(); return c; })(),
      mainTop: (m => m ? m.getBoundingClientRect().top + parseFloat(getComputedStyle(m).paddingTop) : null)(document.querySelector('main.wb-main')),
      button: btn ? getComputedStyle(btn).display : null, modal: !!dlg?.matches(':modal'), open: !!dlg?.open,
      shownLinks: links.filter(a => a.checkVisibility()).length, position: box ? getComputedStyle(box).position : null,
      marks: links.filter(a => a.hasAttribute('aria-current')).map(a => a.getAttribute('href') + '=' + a.getAttribute('aria-current')),
      scrollY: window.scrollY, padding: parseFloat(getComputedStyle(document.documentElement).scrollPaddingTop) || 0, csp: window.__csp || [] };
  });
  await check('gallery contents wide: its sections in the aside beside <main> from 48em (right to left at the inline start), the button gone, sticky under the navbar, the section in view marked', async () => {
    const out = {}, failed = [];
    for (const [dir, width] of [['ltr', 1024], ['rtl', 1024], ['ltr', 768]]) {
      const tag = `${dir}@${width}`;
      const [q, errs] = await asideAt('/', width, 700, dir); const g = await contentsGeometry(q); out[tag] = { g };
      if (!g.spy || !g.main || !g.box) failed.push(`${tag}: no section list in the page (${!!g.spy}), no main (${!!g.main}) or no sheet in the aside holding it (${!!g.box})`);
      else {
        if (!g.inAside || g.inMain) failed.push(`${tag}: the section list is not in the aside (in aside ${g.inAside}, in main ${g.inMain})`);
        if (dir === 'ltr' ? !(g.spy.r <= g.main.l) : !(g.spy.l >= g.main.r)) failed.push(`${tag}: the list is not beside main at its inline start (list ${g.spy.l}..${g.spy.r}, main ${g.main.l}..${g.main.r})`);
        if (!(g.spy.t < g.main.b && g.spy.b > g.main.t)) failed.push(`${tag}: the list and main do not share a row`);
        if (g.button !== 'none' || g.modal) failed.push(`${tag}: its button is shown (${g.button}) or the list drawn as a sheet (modal ${g.modal})`);
        if (g.shownLinks !== 10) failed.push(`${tag}: ${g.shownLinks} of the ten sections' links shown`);
        if (g.headShown === 'none' || g.title !== 'Contents' || g.close !== 'none') failed.push(`${tag}: its title is not shown over the list alone (head ${g.headShown}, title ${g.title}, close ${g.close})`);
        if (g.titleInk !== g.muted || g.headLine !== '0px') failed.push(`${tag}: its title is not the quiet heading, muted ink and no line under it (ink ${g.titleInk} vs ${g.muted}, line ${g.headLine})`);
        if (Math.abs(g.box.t - g.mainTop) > 0.5) failed.push(`${tag}: the list starts at ${g.box.t}, not level with <main>'s content at ${g.mainTop}`);
        await q.evaluate(() => scrollTo(0, 600)); await q.waitForTimeout(100);
        const a = await contentsGeometry(q); out[tag].scrolled = a;
        const hit = await q.evaluate(() => { const l = document.querySelector('#g-scrollspy a'), r = l.getBoundingClientRect(); return l.contains(document.elementFromPoint(r.left + r.width / 2, r.top + r.height / 2)); });
        if (a.scrollY !== 600) failed.push(`${tag}: fixture: the page scrolled to ${a.scrollY}, not 600`);
        else {
          if (g.main.t - a.main.t !== 600) failed.push(`${tag}: witness: <main> moved ${g.main.t - a.main.t}px, not the page's 600`);
          if (a.position !== 'sticky') failed.push(`${tag}: the aside's box is ${a.position}, not sticky`);
          if (Math.abs(a.box.t - (a.header.b + 16)) > 0.5) failed.push(`${tag}: the list stands at ${a.box.t}, wanted a gap below the sticky navbar's bottom, ${a.header.b + 16}`);
          if (!hit) failed.push(`${tag}: its first link is covered at its centre`);
        }
        // The observer reports on a rendering frame, which a headless Chromium can stall for seconds
        // (measured: no report at all a second after load). Waited on the mark, polled off the frame
        // loop; the 5 s is a hang guard, and the marks are then held exact.
        const t0 = Date.now();
        await q.evaluate(() => document.getElementById('cards').scrollIntoView({ block: 'start' }));
        await q.waitForFunction(() => document.querySelector('#g-scrollspy a[aria-current]')?.getAttribute('href') === '#cards', null, { timeout: 5000, polling: 50 }).catch(() => {});
        await q.waitForTimeout(100);
        const m = await contentsGeometry(q); out[tag].marks = m.marks; out[tag].markMs = Date.now() - t0;
        if (!(m.marks.length === 1 && m.marks[0] === '#cards=location')) failed.push(`${tag}: with #cards at the top the marks are ${JSON.stringify(m.marks)}`);
      }
      if (errs.length || g.csp.length) failed.push(`${tag}: errors ${errs} csp ${g.csp}`);
      await q.close();
    }
    const [q, errs] = await asideAt('/', 767); const g = await contentsGeometry(q); out['ltr@767'] = { shownLinks: g.shownLinks, button: g.button };
    if (g.shownLinks !== 0 || g.button === 'none') failed.push(`ltr@767: below 48em the list shows ${g.shownLinks} links and its button is ${g.button}`);
    if (errs.length) failed.push(`767: errors ${errs}`);
    await q.close();
    return { out, failed };
  }, s => s.failed.length === 0);
  await check('gallery contents narrow: no list in the page, the aside\'s button opens it as a sheet, and a section\'s link closes the sheet, brings that section under the bar and marks it', async () => {
    const [q, errs] = await asideAt('/', 360); const failed = [], seen = {};
    seen.before = await contentsGeometry(q);
    if (seen.before.button === null || !seen.before.spy) failed.push(`the aside has no button (${seen.before.button}) or no section list (${!!seen.before.spy})`);
    else if (seen.before.shownLinks !== 0 || seen.before.button === 'none') failed.push(`below 48em the list is in the page, not in a sheet its button opens (${seen.before.shownLinks} links shown, button ${seen.before.button})`);
    else {
      await q.locator('#g-contents-open').click(); await q.waitForFunction(() => document.getElementById('g-contents').matches(':modal'), null, { timeout: 3000 }).catch(() => {});
      seen.opened = await contentsGeometry(q);
      if (!seen.opened.modal || seen.opened.shownLinks !== 10) failed.push(`the button did not open the sheet with the ten links (modal ${seen.opened.modal}, ${seen.opened.shownLinks} shown)`);
      else {
        await q.locator('#g-scrollspy a[href="#tables"]').click();
        // Settled on its state: the sheet closed, the hash moved and the scroll at rest; the 3 s is a hang guard.
        await q.waitForFunction(() => { const d = document.getElementById('g-contents'); if (d.open || location.hash !== '#tables') return false;
          const y = window.scrollY; if (window.__lastY !== y) { window.__lastY = y; window.__still = 0; return false; } return ++window.__still > 5; }, null, { timeout: 3000, polling: 50 }).catch(() => {});
        await q.waitForFunction(() => document.querySelector('#g-scrollspy a[aria-current]')?.getAttribute('href') === '#tables', null, { timeout: 5000, polling: 50 }).catch(() => {});
        await q.waitForTimeout(100);
        seen.after = await contentsGeometry(q);
        seen.after.hash = await q.evaluate(() => location.hash); seen.after.loaded = await q.evaluate(() => window.__loaded);
        seen.after.section = await q.evaluate(() => document.getElementById('tables').getBoundingClientRect().top);
        if (seen.after.open) failed.push('the sheet is still open after its link was chosen');
        if (seen.after.hash !== '#tables') failed.push(`the link did not reach its section: hash ${seen.after.hash}`);
        if (seen.after.loaded !== 1) failed.push('the page reloaded');
        if (Math.abs(seen.after.section - seen.after.padding) > 1 || Math.abs(seen.after.padding - seen.after.header.b) > 1)
          failed.push(`the section stands at ${seen.after.section}, wanted the scroll padding ${seen.after.padding} at the bar's bottom ${seen.after.header.b}`);
        if (!(seen.after.marks.length === 1 && seen.after.marks[0] === '#tables=location')) failed.push(`the marks are ${JSON.stringify(seen.after.marks)}, wanted #tables alone`);
      }
    }
    if (errs.length) failed.push(`errors ${errs}`);
    await q.close(); return { seen, failed };
  }, s => s.failed.length === 0);
  await check('gallery contents across pages: a link from / to a page of no aside, back, and from /aside to /, loads the page whole with its own aside; within /aside\'s pages a link still swaps', async () => {
    const failed = [], seen = {};
    const leg = async (tag, from, click, to, want, first) => {
      const [q, errs] = await asideAt(from, 1024); const redirects = [], loads = [];
      // A section's link chosen first leaves its hash in location.href, which htmx sends as HX-Current-URL.
      const shown = async sel => (await q.locator(sel).count()) > 0 && await q.locator(sel).first().isVisible();
      if (first && !await shown(first)) { failed.push(`${tag}: no ${first} shown to choose`); await q.close(); return; }
      if (first) { const hash = first.match(/href="(#[^"]+)"/)[1]; await q.locator(first).click(); await q.waitForFunction(h => location.hash === h, hash, { timeout: 3000 }).catch(() => {});
        if (await q.evaluate(() => location.hash) !== hash) failed.push(`${tag}: fixture: the section's link left the hash ${await q.evaluate(() => location.hash)}, not ${hash}`); }
      q.on('response', r => { const h = r.headers()['hx-redirect']; if (h !== undefined && r.request().headers()['hx-request'] === 'true') redirects.push(h); });
      q.on('load', () => loads.push(1)); const currents = [];
      q.on('request', r => { const h = r.headers(); if (h['hx-request'] === 'true') currents.push(h['hx-current-url']); });
      await q.evaluate(() => { window.__mark = 1; window.__nav = document.getElementById('g-sidenav'); });
      if (!await shown(click)) { failed.push(`${tag}: no ${click} shown to follow`); await q.close(); return; }
      await q.locator(click).first().click();
      await q.waitForFunction(p => location.pathname === p && document.readyState === 'complete', to, { timeout: 5000 }).catch(() => {});
      await q.waitForTimeout(300);
      const s = await q.evaluate(() => ({ path: location.pathname, mark: window.__mark, asides: document.querySelectorAll('.wb-aside').length,
        spy: !!document.querySelector('.wb-aside #g-scrollspy'), sidenav: !!document.getElementById('g-sidenav'), sameNav: !!window.__nav && document.getElementById('g-sidenav') === window.__nav,
        h: document.querySelector('main h1, main h2')?.textContent }));
      seen[tag] = { ...s, redirects, currents, loads: loads.length };
      const named = want(seen[tag]); if (named) failed.push(`${tag}: ${named}`);
      if (errs.length) failed.push(`${tag}: errors ${errs}`);
      await q.close();
    };
    const whole = (to, extra) => s => s.path !== to ? `ended on ${s.path}`
      : !(s.redirects.length === 1 && s.redirects[0] === to) ? `the swap was not answered with HX-Redirect to ${to} (${JSON.stringify(s.redirects)})`
      : s.mark !== undefined || s.loads !== 1 ? `the page was not loaded whole (mark ${s.mark}, ${s.loads} loads)` : extra(s);
    await leg('/ → /second', '/', '.ui-navbar__link[href="/second"]', '/second',
      whole('/second', s => s.asides !== 0 ? `/'s aside stayed beside /second (${s.asides})` : s.h !== 'Second page' ? `main shows ${s.h}` : null));
    await leg('/#tables → /second', '/', '.ui-navbar__link[href="/second"]', '/second',
      whole('/second', s => !(s.currents.length === 1 && s.currents[0]?.endsWith('/#tables')) ? `witness: the swap did not carry the section's hash as HX-Current-URL (${JSON.stringify(s.currents)})`
        : s.asides !== 0 ? `/'s aside stayed beside /second (${s.asides})` : null), '#g-scrollspy a[href="#tables"]');
    await leg('/second → /', '/second', '.ui-navbar__link[href="/"]', '/',
      whole('/', s => !s.spy ? '/ has no section list in its aside' : null));
    await leg('/aside → /', '/aside', '.ui-navbar__link[href="/"]', '/',
      whole('/', s => s.sidenav ? "/aside's sidenav stayed beside /" : !s.spy ? '/ has no section list in its aside' : null));
    await leg('/aside → /aside/two (control)', '/aside', '#g-sidenav a[href="/aside/two"]', '/aside/two',
      s => s.path !== '/aside/two' ? `ended on ${s.path}` : s.redirects.length ? `a link between pages of one aside was answered with HX-Redirect ${JSON.stringify(s.redirects)}`
        : s.mark !== 1 || s.loads !== 0 ? `it reloaded (mark ${s.mark}, ${s.loads} loads)` : !s.sameNav ? 'the sidenav node was replaced' : null);
    return { seen, failed };
  }, s => s.failed.length === 0);
  await check('list group in a row: a column below its width, a row from it, at each of its widths', async () => {
    const failed = [], seen = {};
    const ids = ['g-lg-row', 'g-lg-row-sm', 'g-lg-row-md', 'g-lg-row-lg'];
    const want = w => new Set(['g-lg-row', ...(w >= 640 ? ['g-lg-row-sm'] : []), ...(w >= 768 ? ['g-lg-row-md'] : []), ...(w >= 1024 ? ['g-lg-row-lg'] : [])]);
    for (const w of [360, 639, 640, 767, 768, 1023, 1024]) {
      const [q, errs] = await listsAt(w);
      const m = await q.evaluate(ids => ({ vw: document.documentElement.clientWidth, over: document.documentElement.scrollWidth > document.documentElement.clientWidth,
        lists: Object.fromEntries(ids.map(id => [id, [...document.getElementById(id).children].map(li => { const r = li.getBoundingClientRect(); return [r.left, r.top, r.width]; })])) }), ids);
      seen[w] = m;
      if (m.vw !== w) failed.push(`${w}:viewport ${m.vw}`);
      if (m.over) failed.push(`${w}:the page scrolls sideways`);
      const rows = new Set();
      for (const id of ids) {
        const b = m.lists[id];
        if (b.length !== 3 || b.some(x => !(x[2] > 0))) { failed.push(`${w}:${id}:items ${b.length}`); continue; }
        const row = b.every(x => Math.abs(x[1] - b[0][1]) <= 0.5) && b[0][0] < b[1][0] && b[1][0] < b[2][0];
        const col = b.every(x => Math.abs(x[0] - b[0][0]) <= 0.5) && b[0][1] < b[1][1] && b[1][1] < b[2][1];
        if (!row && !col) failed.push(`${w}:${id}:neither a row nor a column`);
        if (row) rows.add(id);
      }
      const exp = want(w);
      for (const id of ids) if (exp.has(id) !== rows.has(id)) failed.push(`${w}:${id}:${rows.has(id) ? 'a row' : 'a column'}, ${exp.has(id) ? 'a row' : 'a column'} wanted`);
      if (errs.length) failed.push(`${w}:errors ${errs}`);
      await q.close();
    }
    return { seen, failed };
  }, s => s.failed.length === 0);
  await check('list group in a row: its lines and corners turn to the row\'s ends, mirrored right to left; its links take their item\'s corners', async () => {
    const failed = [], seen = {};
    for (const [w, dir] of [[1280, 'ltr'], [1280, 'rtl'], [360, 'ltr']]) {
      const [q] = await listsAt(w);
      const m = await q.evaluate(dir => { document.documentElement.dir = dir;
        const px = v => parseFloat(v), info = el => { const c = getComputedStyle(el);
          return { b: [c.borderTopWidth, c.borderRightWidth, c.borderBottomWidth, c.borderLeftWidth].map(px), bc: [c.borderLeftColor, c.borderRightColor],
            r: [c.borderTopLeftRadius, c.borderTopRightRadius, c.borderBottomRightRadius, c.borderBottomLeftRadius].map(px) }; };
        const of = id => { const ul = document.getElementById(id); return { ul: info(ul), lis: [...ul.children].map(li => ({ ...info(li), a: li.firstElementChild ? info(li.firstElementChild) : null })) }; };
        return { lg: of('g-lg-row-lg'), always: of('g-lg-row'), one: of('g-lg-row-one'), column: of('g-lg-disabled'), flush: of('g-lg-flush'), flushRow: of('g-lg-flush-row'), flushOne: of('g-lg-flush-one') };
      }, dir);
      const border = await probeColour(q, 'border'); seen[`${w}${dir}`] = m;
      const R = m.always.ul.r[0], cell = `${w}${dir}`;
      if (!(R > 0)) failed.push(`${cell}:the list's radius ${R}`);
      const rowCase = w === 1280, start = dir === 'ltr' ? 3 : 1, end = dir === 'ltr' ? 1 : 3;
      for (const [name, g] of [['always', m.always], ['lg', m.lg]]) {
        const asRow = name === 'always' || rowCase, L = g.lis;
        if (L.some(x => x.b[0] !== 0 && asRow)) failed.push(`${cell}:${name}:a top line in a row`);
        if (asRow) {
          if (L[0].b.some(v => v !== 0)) failed.push(`${cell}:${name}:first item edged ${L[0].b}`);
          for (const x of L.slice(1)) { if (x.b[start] !== 1 || x.b[end] !== 0 || x.bc[start === 3 ? 0 : 1] !== border) failed.push(`${cell}:${name}:line not at the start ${x.b} ${x.bc}`); }
          const [f, mid, l] = [L[0].r, L[1].r, L[2].r]; // TL TR BR BL
          const fw = dir === 'ltr' ? [R, 0, 0, R] : [0, R, R, 0], lw = dir === 'ltr' ? [0, R, R, 0] : [R, 0, 0, R];
          if (f.join() !== fw.join() || l.join() !== lw.join() || mid.some(v => v !== 0)) failed.push(`${cell}:${name}:corners ${JSON.stringify([f, mid, l])}`);
        } else {
          for (const x of L.slice(1)) if (x.b[0] !== 1 || x.b[1] !== 0 || x.b[3] !== 0) failed.push(`${cell}:${name}:column line ${x.b}`);
          if (L[0].r.join() !== [R, R, 0, 0].join() || L[2].r.join() !== [0, 0, R, R].join()) failed.push(`${cell}:${name}:column corners ${JSON.stringify([L[0].r, L[2].r])}`);
        }
        for (const x of L) if (x.a && x.a.r.join() !== x.r.join()) failed.push(`${cell}:${name}:a link's corners ${x.a.r} not its item's ${x.r}`);
      }
      if (rowCase && m.one.lis[0].r.join() !== [R, R, R, R].join()) failed.push(`${cell}:one item's corners ${m.one.lis[0].r}`);
      const C = m.column.lis; if (C[0].a.r.join() !== C[0].r.join() || C[2].a.r.join() !== C[2].r.join()) failed.push(`${cell}:column links' corners`);
      // Flush, in a column, in a row, and a lone item in a row (the corner rule it must outrank
      // is as specific as it): no corner on the list, its items or their links.
      for (const [name, g] of [['flush', m.flush], ['flush row', m.flushRow], ['flush lone', m.flushOne]]) {
        const corners = [g.ul.r, ...g.lis.flatMap(x => [x.r, x.a.r])];
        if (corners.some(r => r.some(v => v !== 0))) failed.push(`${cell}:${name}:a corner ${JSON.stringify(corners)}`);
      }
      await q.close();
    }
    return { seen, failed };
  }, s => s.failed.length === 0);
  await check('list group numbered: an ordered list, each number at the start of its content, for the eye alone, and the link\'s hover covering it', async () => {
    const failed = [], seen = {};
    const [q, errs] = await listsAt(1024, { deviceScaleFactor: 2 });
    const kinds = await q.evaluate(() => { const ol = document.getElementById('g-lg-numbered'); return { tag: ol.tagName, items: [...ol.children].map(li => li.querySelector(':scope > .ui-list-group__action') ? 'a' : li.querySelector(':scope > .ui-action > .ui-btn') ? 'button' : 'li') }; });
    seen.kinds = kinds;
    if (kinds.tag !== 'OL') failed.push(`tag ${kinds.tag}`);
    if (kinds.items.join() !== 'a,a,a,li,li,a,button') failed.push(`fixture ${kinds.items}`);
    const host = (k, kind) => `#g-lg-numbered > li:nth-child(${k})${kind === 'a' ? ' > .ui-list-group__action' : kind === 'button' ? ' > .ui-action > .ui-btn' : ''}`;
    for (const [i, kind] of kinds.items.entries()) {
      const k = i + 1, li = `#g-lg-numbered > li:nth-child(${k})`;
      const shot = async () => (await q.locator(li).screenshot({ animations: 'disabled' })).toString('base64');
      const plain = await shot();
      const as = (text) => withSheet(q, `${host(k, kind)}::before { content: "${text}" / "" !important; }`, shot);
      const same = await as(`${k}.`), other = await as(`${k + 1}.`);
      if (same !== plain) failed.push(`item ${k}:its number is not "${k}."`);
      if (other === plain) failed.push(`item ${k}:control: a different number did not show`);
    }
    // One number per item: a row whose link or button carries it shows none of its own, and
    // the figures are of one width, so the items' starts line up past nine.
    const own = await q.evaluate(() => [...document.getElementById('g-lg-numbered').children].map(li => {
      const host = li.querySelector(':scope > .ui-list-group__action, :scope > .ui-action > .ui-btn');
      return { li: getComputedStyle(li, '::before').content, host: host ? getComputedStyle(host, '::before').fontVariantNumeric : getComputedStyle(li, '::before').fontVariantNumeric }; }));
    seen.own = own;
    own.forEach((o, i) => { const k = kinds.items[i];
      if (k !== 'li' && o.li !== 'none') failed.push(`item ${i + 1}:a number of its own beside its ${k}'s (${o.li})`);
      if (!/tabular-nums/.test(o.host)) failed.push(`item ${i + 1}:figures ${o.host}`); });
    const geo = await q.evaluate(() => { const ol = document.getElementById('g-lg-numbered'), lis = [...ol.children];
      const textStart = el => { const w = document.createTreeWalker(el, NodeFilter.SHOW_TEXT); let n; while ((n = w.nextNode())) if (n.textContent.trim()) { const r = document.createRange(); r.selectNodeContents(n); return r.getBoundingClientRect().left; } return null; };
      return lis.map(li => ({ start: textStart(li), li: li.getBoundingClientRect().left, a: li.querySelector('.ui-list-group__action')?.getBoundingClientRect() })); });
    seen.geo = geo;
    const starts = [geo[0], geo[1], geo[3], geo[6]].map(g => g.start);
    if (starts.some(x => x === null || Math.abs(x - starts[0]) > 0.5)) failed.push(`text starts ${starts}: a linked, a plain and an action's row should line up`);
    // Mixed content stays one run of text: the item is no flex or grid box that would make each
    // piece an item of its own, its spaces lost, and it lies on one line.
    const mixed = await q.evaluate(() => { const li = document.querySelector('#g-lg-numbered > li:nth-child(5)'), r = document.createRange(); r.selectNodeContents(li);
      const tops = [...r.getClientRects()].map(x => Math.round(x.top)); return { display: getComputedStyle(li).display, lines: new Set(tops).size, text: li.textContent }; });
    seen.mixed = mixed;
    if (/flex|grid/.test(mixed.display) || mixed.lines !== 1 || mixed.text !== 'A bold word') failed.push(`mixed content ${JSON.stringify(mixed)}`);
    const a = '#g-lg-numbered > li:nth-child(1) > .ui-list-group__action', b = await q.locator(a).boundingBox(); await q.mouse.move(b.x + b.width - 4, b.y + b.height / 2);
    const hov = await q.evaluate(a => { const e = document.querySelector(a), li = e.parentElement.getBoundingClientRect(), r = e.getBoundingClientRect(); return { hover: e.matches(':hover'), full: Math.abs(r.left - li.left) <= 0.5 && Math.abs(r.right - li.right) <= 0.5, bg: getComputedStyle(e).backgroundColor }; }, a);
    const hoverBg = await q.evaluate(() => { const d = document.createElement('div'); d.style.backgroundColor = 'var(--ui-surface-hover)'; document.body.append(d); const c = getComputedStyle(d).backgroundColor; d.remove(); return c; });
    if (!hov.hover || !hov.full || hov.bg !== hoverBg) failed.push(`hovered link ${JSON.stringify(hov)}: it should fill its row, number and all`);
    if (engine === 'chromium') {
      const cdp = await q.context().newCDPSession(q); const { nodes } = await cdp.send('Accessibility.getFullAXTree');
      const names = nodes.filter(n => n.role?.value === 'link').map(n => n.name?.value);
      seen.ax = names.slice(0, 4);
      if (!names.includes('Home') || names.some(n => /^\d*\.\s?\S/.test(n ?? ''))) failed.push(`ax names ${names.slice(0, 6)}`);
    }
    if (errs.length) failed.push(`errors ${errs}`);
    await q.close();
    return { seen, failed };
  }, s => s.failed.length === 0);
  await check('list group disabled link: no address, out of the keyboard\'s way, a click goes nowhere, the disabled look at rest and under the pointer', async () => {
    const failed = [], seen = {};
    const [q] = await listsAt(1024, { deviceScaleFactor: 4 });
    const off = '#g-lg-gone > .ui-list-group__action';
    const dom = await q.evaluate(off => { const a = document.querySelector(off); return { href: a.hasAttribute('href'), role: a.getAttribute('role'), dis: a.getAttribute('aria-disabled'), tab: a.getAttribute('tabindex') }; }, off);
    seen.dom = dom;
    if (dom.href || dom.role !== 'link' || dom.dis !== 'true' || dom.tab !== null) failed.push(`markup ${JSON.stringify(dom)}`);
    // Focus asked of each link: WebKit on macOS tabs to no link unless the reader turned that
    // on, so Tab is walked in Chromium only, and focus() is asked in both.
    const focusable = await q.evaluate(() => [...document.querySelectorAll('#g-lg-disabled .ui-list-group__action')].map(a => { a.focus(); return [a.textContent, document.activeElement === a]; }));
    seen.focusable = focusable;
    if (JSON.stringify(focusable) !== JSON.stringify([['Home', true], ['Gone', false], ['Open items', true]])) failed.push(`focus ${JSON.stringify(focusable)}`);
    if (engine === 'chromium') {
      await q.evaluate(() => { const b = document.createElement('button'); b.id = 'g-before'; b.textContent = 'before'; document.getElementById('g-lg-disabled').before(b); b.focus(); });
      const order = []; for (let i = 0; i < 2; i++) { await q.keyboard.press('Tab'); order.push(await q.evaluate(() => document.activeElement.textContent)); }
      seen.order = order;
      if (order.join('|') !== 'Home|Open items') failed.push(`tab order ${order}`);
    }
    const reqs = []; q.on('request', r => reqs.push(r.url()));
    const at = q.url(); await q.locator(off).click({ force: true }); await q.waitForTimeout(500);
    if (q.url() !== at || reqs.length) failed.push(`a click went somewhere ${q.url()} ${reqs}`);
    const fg = await probeColour(q, 'disabled-fg'), bgc = (await probeColour(q, 'disabled-bg')).match(/\d+/g).map(Number);
    for (const st of ['rest', 'hover']) {
      if (st === 'hover') { const b = await q.locator(off).boundingBox(); await q.mouse.move(b.x + b.width / 2, b.y + b.height / 2); }
      const c = await q.evaluate(off => { const a = document.querySelector(off), k = getComputedStyle(a); return { ink: k.color, cursor: k.cursor, hover: a.matches(':hover') }; }, off);
      const px = await pixelOf(q, off, img => img.w - 6, img => img.h / 2);
      if (c.ink !== fg || c.cursor !== 'default' || (st === 'hover' && !c.hover)) failed.push(`${st}:${JSON.stringify(c)}`);
      if (!px || px.reduce((t, v, i) => t + (v - bgc[i]) ** 2, 0) > 3 * 6 ** 2) failed.push(`${st}:ground ${px}`);
    }
    const ctrl = []; q.on('request', r => ctrl.push(r.url()));
    await q.mouse.move(0, 0); await q.locator('#g-lg-disabled a[href="/open"]').click(); await q.waitForTimeout(500);
    if (!ctrl.length && q.url() === at) failed.push('control: the enabled link did not go either');
    await q.close();
    return { seen, failed };
  }, s => s.failed.length === 0);
  await check('list group row action: fills its row as a link does; plain on the row\'s ground, then hover and pressed; a variant its fill; a disabled one the disabled look; text beside an action keeps its padding', async () => {
    const failed = [], seen = {};
    const sent = { surface: [200, 40, 40], 'on-surface': [250, 250, 0], 'surface-hover': [40, 200, 40], 'surface-active': [40, 40, 200], 'surface-alt': [200, 40, 200],
      danger: [240, 120, 0], 'on-danger': [0, 120, 60], 'danger-hover': [120, 0, 240], 'disabled-bg': [20, 210, 120], 'disabled-fg': [210, 20, 120] };
    const rgb = c => `rgb(${c.join(', ')})`, near = (a, b) => a && a.reduce((t, v, i) => t + (v - b[i]) ** 2, 0) <= 3 * 6 ** 2;
    const [q, errs] = await listsAt(1024, { deviceScaleFactor: 4 });
    await q.evaluate(sent => { for (const [t, c] of Object.entries(sent)) document.documentElement.style.setProperty('--ui-' + t, `rgb(${c.join(', ')})`); }, sent);
    if ((await probeColour(q, 'surface')) !== rgb(sent.surface)) failed.push('tokens:sentinels not applied');
    const geo = await q.evaluate(() => { const g = id => { const f = document.getElementById(id), li = f.closest('li'), b = f.querySelector('.ui-btn'), c = getComputedStyle(b), lc = getComputedStyle(li), fr = b.getBoundingClientRect(), o = li.getBoundingClientRect();
        // The item's box inside its own edge: a line above every item but the first.
        const lr = { left: o.left + li.clientLeft, top: o.top + li.clientTop, right: o.left + li.clientLeft + li.clientWidth, bottom: o.top + li.clientTop + li.clientHeight, height: li.clientHeight, width: li.clientWidth };
        const t = document.createTreeWalker(b, NodeFilter.SHOW_TEXT).nextNode(), r = document.createRange(); r.selectNodeContents(t);
        return { pad: [lc.paddingTop, lc.paddingRight, lc.paddingBottom, lc.paddingLeft], form: getComputedStyle(f).display, fill: [fr.left - lr.left, lr.right - fr.right, fr.top - lr.top, lr.bottom - fr.bottom].map(v => Math.round(v * 64) / 64),
          edges: [c.borderTopWidth, c.borderRightWidth, c.borderBottomWidth, c.borderLeftWidth], text: r.getBoundingClientRect().left, h: lr.height, w: fr.width, lw: lr.width,
          radii: [c.borderTopLeftRadius, c.borderTopRightRadius, c.borderBottomRightRadius, c.borderBottomLeftRadius].join(),
          liRadii: [lc.borderTopLeftRadius, lc.borderTopRightRadius, lc.borderBottomRightRadius, lc.borderBottomLeftRadius].join() }; };
      const link = document.getElementById('g-lg-act-link'), la = link.querySelector('a'), t = document.createTreeWalker(la, NodeFilter.SHOW_TEXT).nextNode(), r = document.createRange(); r.selectNodeContents(t);
      return { plain: g('g-lg-act-plain'), danger: g('g-lg-act-danger'), off: g('g-lg-act-off'), link: { text: r.getBoundingClientRect().left, h: link.clientHeight },
        mixed: [g('g-lg-mixed-text'), g('g-lg-mixed-before')] }; });
    seen.geo = geo;
    for (const k of ['plain', 'danger', 'off']) { const g = geo[k];
      if (g.pad.some(p => p !== '0px') || g.form !== 'block' || g.fill.some(v => Math.abs(v) > 3 / 64) || g.edges.some(e => e !== '0px')) failed.push(`${k}:does not fill its row ${JSON.stringify(g)}`);
      if (Math.abs(g.text - geo.link.text) > 0.5 || Math.abs(g.h - geo.link.h) > 0.5) failed.push(`${k}:not a link's row (text at ${g.text} vs ${geo.link.text}, ${g.h} tall vs ${geo.link.h})`);
      if (g.radii !== g.liRadii) failed.push(`${k}:corners ${g.radii}, its item's ${g.liRadii}`); }
    if (!/[1-9]/.test(geo.plain.liRadii) || !/[1-9]/.test(geo.off.liRadii)) failed.push(`witness: the first and last rows have corners (${geo.plain.liRadii} / ${geo.off.liRadii})`);
    for (const g of geo.mixed) if (g.pad.every(p => p === '0px') || Math.abs(g.w - g.lw) <= 0.5) failed.push(`mixed:filled its row ${JSON.stringify(g.pad)} ${g.w}/${g.lw}`);
    const look = sel => q.evaluate(sel => { const b = document.querySelector(sel), c = getComputedStyle(b); return { bg: c.backgroundColor, ink: c.color, cursor: c.cursor, hover: b.matches(':hover'), active: b.matches(':active') }; }, sel);
    const cells = [['plain', '#g-lg-act-plain .ui-btn', [['rest', 'surface', 'on-surface'], ['hover', 'surface-hover', 'on-surface'], ['press', 'surface-active', 'on-surface']]],
                   ['danger', '#g-lg-act-danger .ui-btn', [['rest', 'danger', 'on-danger'], ['hover', 'danger-hover', 'on-danger']]],
                   ['off', '#g-lg-act-off .ui-btn', [['rest', 'disabled-bg', 'disabled-fg'], ['hover', 'disabled-bg', 'disabled-fg']]]];
    const at = q.url();
    for (const [k, sel, states] of cells) {
      for (const [st, bg, ink] of states) {
        await q.locator(sel).scrollIntoViewIfNeeded(); const b = await q.locator(sel).boundingBox();
        if (st !== 'rest') await q.mouse.move(b.x + b.width - 8, b.y + b.height / 2);
        if (st === 'press') await q.mouse.down();
        const c = await look(sel), px = await pixelOf(q, sel, img => img.w - 6, img => img.h / 2);
        if (st === 'press') { await q.mouse.move(0, 0); await q.mouse.up(); }
        if ((st === 'hover' && !c.hover) || (st === 'press' && !c.active)) failed.push(`${k}:${st}:state not reached ${JSON.stringify(c)}`);
        else if (c.bg !== rgb(sent[bg]) || c.ink !== rgb(sent[ink]) || !near(px, sent[bg])) failed.push(`${k}:${st} ${JSON.stringify(c)} ${px}`);
        if (k === 'off' && c.cursor !== 'default') failed.push(`off:${st}:cursor ${c.cursor}, the disabled button's default wanted`);
        await q.mouse.move(0, 0);
      }
    }
    if (q.url() !== at) failed.push('a press posted the form');
    if (errs.length) failed.push(`errors ${errs}`);
    await q.close();
    return { seen, failed };
  }, s => s.failed.length === 0);
  await check('accordion flush: no outer edge or corners, its dividers kept', async () => {
    const [q] = await listsAt(1024);
    const flush = await q.evaluate(() => { const c = getComputedStyle(document.getElementById('g-acc-flush')), d = getComputedStyle(document.querySelector('#g-acc-flush > details + details'));
      return { edges: [c.borderTopWidth, c.borderRightWidth, c.borderBottomWidth, c.borderLeftWidth], radii: [c.borderTopLeftRadius, c.borderBottomRightRadius], divider: d.borderTopWidth }; });
    await q.close();
    const q2 = await fresh(true); await q2.goto(url);
    const framed = await q2.evaluate(() => { const c = getComputedStyle(document.querySelector('.ui-accordion:not(.ui-accordion--flush)')); return { edge: c.borderTopWidth, radius: parseFloat(c.borderTopLeftRadius) }; });
    await q2.close();
    return { flush, framed };
  }, s => s.flush.edges.every(e => e === '0px') && s.flush.radii.every(r => r === '0px') && s.flush.divider === '1px' && s.framed.edge === '1px' && s.framed.radius > 0);
  // N5e: cards on /cards.
  const cardsAt = async (width, opts = {}) => { const q = await fresh(true, { reducedMotion: 'reduce', ...opts }); const errs = []; q.on('pageerror', e => errs.push(String(e)));
    await q.setViewportSize({ width, height: 900 }); await q.goto(new URL('/cards', url).href);
    await q.waitForFunction(() => [...document.images].every(i => i.complete && i.naturalWidth > 0), null, { timeout: 10000 }).catch(() => errs.push('images not loaded'));
    await q.mouse.move(0, 0); return [q, errs]; };
  const inner = el => { const o = el.getBoundingClientRect(); return { l: o.left + el.clientLeft, t: o.top + el.clientTop, r: o.left + el.clientLeft + el.clientWidth, b: o.top + el.clientTop + el.clientHeight, w: el.clientWidth, h: el.clientHeight }; };
  await check('card in a row: its image on top below its width, beside its content from it, a third wide and as tall as the card, its start corners the card\'s', async () => {
    const failed = [], seen = {};
    const ids = ['g-card-row', 'g-card-row-sm', 'g-card-row-md', 'g-card-row-lg'];
    const want = w => new Set(['g-card-row', ...(w >= 640 ? ['g-card-row-sm'] : []), ...(w >= 768 ? ['g-card-row-md'] : []), ...(w >= 1024 ? ['g-card-row-lg'] : [])]);
    for (const [w, dir] of [[360, 'ltr'], [639, 'ltr'], [640, 'ltr'], [767, 'ltr'], [768, 'ltr'], [1023, 'ltr'], [1024, 'ltr'], [1024, 'rtl']]) {
      const [q, errs] = await cardsAt(w);
      const m = await q.evaluate(([ids, dir, inner]) => { document.documentElement.dir = dir; const box = eval(inner);
        const r = e => { const b = e.getBoundingClientRect(); return { l: b.left, t: b.top, r: b.right, b: b.bottom, w: b.width, h: b.height }; };
        const plain = document.getElementById('g-card-plain-img');
        const d = document.createElement('div'); d.style.marginLeft = 'var(--ui-spacing-md)'; document.body.append(d); const md = parseFloat(getComputedStyle(d).marginLeft); d.remove();
        return { md, vw: document.documentElement.clientWidth, over: document.documentElement.scrollWidth > document.documentElement.clientWidth,
          plain: { gap: plain.querySelector('h2').getBoundingClientRect().top - plain.querySelector('img').getBoundingClientRect().bottom, ratio: plain.querySelector('img').getBoundingClientRect().width / plain.clientWidth },
          cards: Object.fromEntries(ids.map(id => { const c = document.getElementById(id), img = c.querySelector(':scope > .ui-card__img'), body = c.querySelector(':scope > .ui-card__body'), cs = getComputedStyle(img);
            return [id, { card: box(c), img: r(img), body: r(body), fit: cs.objectFit, radius: getComputedStyle(c).borderTopLeftRadius,
              radii: [cs.borderTopLeftRadius, cs.borderTopRightRadius, cs.borderBottomRightRadius, cs.borderBottomLeftRadius], head: body.querySelector('h2').getBoundingClientRect().top, natural: img.naturalWidth,
              pad: parseFloat(getComputedStyle(body).paddingTop) }]; })),
          group: [...document.querySelectorAll('#g-card-group > .ui-card')].map(c => { const k = getComputedStyle(c), i = getComputedStyle(c.querySelector('img'));
            return { card: [k.borderTopLeftRadius, k.borderTopRightRadius, k.borderBottomRightRadius, k.borderBottomLeftRadius].join(), img: [i.borderTopLeftRadius, i.borderTopRightRadius, i.borderBottomRightRadius, i.borderBottomLeftRadius].join() }; }) };
      }, [ids, dir, `(${inner.toString()})`]);
      const cell = `${w}${dir}`; seen[cell] = m;
      if (m.vw !== w) failed.push(`${cell}:viewport ${m.vw}`);
      if (m.over) failed.push(`${cell}:the page scrolls sideways`);
      const rows = new Set(), near = (a, b) => Math.abs(a - b) <= 0.5;
      for (const id of ids) { const c = m.cards[id];
        if (!(c.natural > 0)) { failed.push(`${cell}:${id}:image not loaded`); continue; }
        const startOk = dir === 'ltr' ? near(c.img.l, c.card.l) : near(c.img.r, c.card.r);
        const beside = near(c.img.t, c.card.t) && startOk && (dir === 'ltr' ? c.body.l >= c.img.r - 0.5 : c.body.r <= c.img.l + 0.5);
        const onTop = c.img.b <= c.body.t + 0.5 && near(c.img.w, c.card.w);
        if (beside) { rows.add(id);
          if (!near(c.img.w, c.card.w / 3)) failed.push(`${cell}:${id}:image ${c.img.w} wide, a third of ${c.card.w} wanted`);
          if (!near(c.img.h, c.card.h)) failed.push(`${cell}:${id}:image ${c.img.h} tall in a card ${c.card.h} tall`);
          if (c.fit !== 'cover') failed.push(`${cell}:${id}:fit ${c.fit}`);
          const R = c.radius, wantR = dir === 'ltr' ? [R, '0px', '0px', R] : ['0px', R, R, '0px'];
          if (c.radii.join() !== wantR.join()) failed.push(`${cell}:${id}:corners ${c.radii}`);
          if (!near(c.pad, m.md) || !near(c.head - c.body.t, m.md)) failed.push(`${cell}:${id}:content ${c.head - c.body.t} under the top of its box (padding ${c.pad}), the card's padding ${m.md} wanted`);
        } else if (onTop) {
          if (!near(c.head - c.img.b, m.plain.gap)) failed.push(`${cell}:${id}:on top, its content ${c.head - c.img.b} under the image, a plain card's ${m.plain.gap}`);
        } else failed.push(`${cell}:${id}:neither beside nor on top`);
      }
      for (const id of ids) if (want(w).has(id) !== rows.has(id)) failed.push(`${cell}:${id}:${rows.has(id) ? 'beside' : 'on top'}, ${want(w).has(id) ? 'beside' : 'on top'} wanted`);
      // In a card group the second card's start corners are squared, and its image's with them.
      if (m.group.length !== 2) failed.push(`${cell}:witness: the group's cards ${m.group.length}`);
      else { const g = m.group[1], startOf = (r, d) => { const v = r.split(','); return d === 'ltr' ? [v[0], v[3]] : [v[1], v[2]]; };
        if (startOf(g.card, dir).some(v => v !== '0px')) failed.push(`${cell}:witness: the group squares its second card ${g.card}`);
        if (startOf(g.img, dir).some(v => v !== '0px')) failed.push(`${cell}:the second card's image keeps rounded start corners ${g.img} on a squared card ${g.card}`); }
      if (errs.length) failed.push(`${cell}:errors ${errs}`);
      await q.close();
    }
    return { seen, failed };
  }, s => s.failed.length === 0);
  await check('card overlaid: the band at the image\'s foot inside the card\'s corners, the image above it, its text and links in the band\'s ink, a longer band growing the card, a long word broken; a classed link keeps its own colours and prose does not reach into the band', async () => {
    const failed = [], seen = {};
    const sent = { 'surface-inverse': [200, 40, 40], 'on-surface-inverse': [250, 250, 0], 'text-muted': [40, 200, 40], link: [40, 40, 200], 'link-inverse': [0, 240, 120] };
    const rgb = c => `rgb(${c.join(', ')})`, near = (a, b) => a && a.reduce((t, v, i) => t + (v - b[i]) ** 2, 0) <= 3 * 6 ** 2;
    for (const w of [360, 1024]) {
      const [q, errs] = await cardsAt(w, { deviceScaleFactor: 4 });
      await q.evaluate(sent => { for (const [t, c] of Object.entries(sent)) document.documentElement.style.setProperty('--ui-' + t, `rgb(${c.join(', ')})`); }, sent);
      if ((await probeColour(q, 'surface-inverse')) !== rgb(sent['surface-inverse'])) failed.push(`${w}:tokens:sentinels not applied`);
      const m = await q.evaluate(inner => { const box = eval(inner);
        const o = id => { const c = document.getElementById(id), img = c.querySelector(':scope > .ui-card__img'), band = c.querySelector(':scope > .ui-card__overlay'), r = e => e.getBoundingClientRect();
          return { inner: box(c), img: r(img), band: r(band), bandBg: getComputedStyle(band).backgroundColor, clip: band.scrollHeight > band.clientHeight,
            inks: [...band.querySelectorAll('h2, p, .ui-card__subtitle, a:not([class])')].map(e => getComputedStyle(e).color), under: [...band.querySelectorAll('a:not([class])')].map(a => getComputedStyle(a).textDecorationLine),
            texts: [...band.querySelectorAll('h2, p')].map(e => { const rr = document.createRange(); rr.selectNodeContents(e); const b = rr.getBoundingClientRect(); return [b.top, b.bottom]; }) }; };
        const btn = document.getElementById('g-card-over-button'), bc = getComputedStyle(btn);
        const word = document.getElementById('g-card-over-word'), wh = word.querySelector('h2'), wr = document.createRange(); wr.selectNodeContents(wh);
        return { over: o('g-card-over'), long: o('g-card-over-long'), prose: o('g-card-over-prose'), word: o('g-card-over-word'), button: [bc.color, bc.backgroundColor],
          wordText: [...wr.getClientRects()].map(r => [r.left, r.right]), wordCard: word.getBoundingClientRect().width, page: [document.documentElement.scrollWidth, document.documentElement.clientWidth] };
      }, `(${inner.toString()})`);
      seen[w] = m;
      if (m.page[0] > m.page[1]) failed.push(`${w}:the page scrolls sideways ${m.page}`);
      if (m.wordText.some(([l, r]) => l < m.word.inner.l - 0.5 || r > m.word.inner.r + 0.5)) failed.push(`${w}:word:a long word runs out of the band ${JSON.stringify(m.wordText)}`);
      for (const [name, c] of [['over', m.over], ['long', m.long], ['prose', m.prose], ['word', m.word]]) {
        const n = (a, b) => Math.abs(a - b) <= 0.5;
        if (!n(c.band.left, c.inner.l) || !n(c.band.right, c.inner.r) || !n(c.band.bottom, c.inner.b)) failed.push(`${w}:${name}:the band is not across the card's foot`);
        if (!n(c.img.top, c.inner.t) || !n(c.img.left, c.inner.l) || !n(c.img.right, c.inner.r)) failed.push(`${w}:${name}:the image is not the card's width at its top`);
        if (c.clip || c.texts.some(([t, b]) => t < c.band.top - 0.5 || b > c.band.bottom + 0.5 || t < c.inner.t - 0.5)) failed.push(`${w}:${name}:text clipped or outside the band`);
        if (c.bandBg !== rgb(sent['surface-inverse']) || c.inks.some(x => x !== rgb(sent['on-surface-inverse']))) failed.push(`${w}:${name}:band ${c.bandBg} inks ${c.inks}`);
        if (c.under.some(u => !u.includes('underline'))) failed.push(`${w}:${name}:a link without its underline`);
      }
      if (!(m.over.band.top > m.over.img.top + 1)) failed.push(`${w}:over:the band covers the whole image`);
      await q.locator('#g-card-over').scrollIntoViewIfNeeded();
      const top = await pixelOf(q, '#g-card-over', img => img.w / 2, () => 12), foot = await pixelOf(q, '#g-card-over', () => 16, img => img.h - 12);
      if (!top || near(top, sent['surface-inverse'])) failed.push(`${w}:over:the image does not show above the band (${top})`);
      if (!near(foot, sent['surface-inverse'])) failed.push(`${w}:over:the band's ground ${foot}`);
      // Read straight from the image: the point lies outside the corner's curve, where no
      // element of the card is hit, so a coverage-checked read would see nothing at all.
      const shotAt = async (sel, x, y) => { const b = await q.locator(sel).boundingBox(); const img = pixels(await q.screenshot({ clip: b, animations: 'disabled' })); return img.at(Math.round(x(img)), Math.round(y(img))).split(',').map(Number); };
      const corner = await shotAt('#g-card-over', () => 6, img => img.h - 7), inside = await shotAt('#g-card-over', () => 48, img => img.h - 7);
      if (!near(inside, sent['surface-inverse'])) failed.push(`${w}:over:witness: the band's ground near its corner ${inside}`);
      if (near(corner, sent['surface-inverse'])) failed.push(`${w}:over:the band runs past the card's rounded corner ${corner}`);
      if (w === 360 && !(m.long.band.height > m.long.img.height)) failed.push(`360:long:witness: the long band should be taller than its image (${m.long.band.height} vs ${m.long.img.height})`);
      if (w === 360 && !(Math.abs(m.long.inner.b - m.long.band.bottom) <= 0.5 && m.long.inner.h >= m.long.band.height - 0.5)) failed.push(`360:long:the card did not grow to its band`);
      if (m.button[0] === rgb(sent['on-surface-inverse'])) failed.push(`${w}:a link button in the band took the band's ink ${m.button}`);
      if (errs.length) failed.push(`${w}:errors ${errs}`);
      await q.close();
    }
    return { seen, failed };
  }, s => s.failed.length === 0);
  await check('card subtitle and last block: the subtitle muted and close under its title; the last block of a card, of its content and of its band on the padding', async () => {
    const failed = [], seen = {};
    for (const w of [360, 1024]) {
      const [q] = await cardsAt(w);
      const m = await q.evaluate(() => { const px = v => parseFloat(v), probe = (prop, v) => { const d = document.createElement('div'); d.style[prop] = v; document.body.append(d); const c = getComputedStyle(d)[prop]; d.remove(); return c; };
        const sub = document.querySelector('#g-card-sub .ui-card__subtitle'), head = document.querySelector('#g-card-sub .ui-card__head'), lone = document.querySelector('#g-card-row-sm .ui-card__head');
        const holders = [...document.querySelectorAll('.ui-card, .ui-card__body, .ui-card__overlay')].filter(h => !h.matches('.ui-card--horizontal, .ui-card--horizontal-sm, .ui-card--horizontal-md, .ui-card--horizontal-lg, .ui-card--overlay') || getComputedStyle(h).display !== 'flex' && !h.matches('.ui-card--overlay'));
        return { ink: getComputedStyle(sub).color, muted: probe('color', 'var(--ui-text-muted)'), gap: sub.getBoundingClientRect().top - head.getBoundingClientRect().bottom,
          xxs: px(probe('marginLeft', 'var(--ui-spacing-xxs)')), sm: px(probe('marginLeft', 'var(--ui-spacing-sm)')), lone: px(getComputedStyle(lone).marginBottom), subMb: px(getComputedStyle(sub).marginBottom),
          firstP: px(getComputedStyle(document.querySelector('#g-card-sub > p')).marginBottom),
          // The holder's padding box ends its padding under its last block, no more.
          lasts: holders.map(h => { const l = h.lastElementChild, hb = h.getBoundingClientRect();
            // A row card's content is stretched to its image's height, so its foot is no measure.
            const stretched = h.matches('.ui-card__body') && getComputedStyle(h.parentElement).display === 'flex';
            return { id: h.id || h.className, stretched, mb: getComputedStyle(l).marginBottom, gap: hb.top + h.clientTop + h.clientHeight - l.getBoundingClientRect().bottom, pad: px(getComputedStyle(h).paddingBottom) }; }) };
      });
      seen[w] = m;
      if (m.ink !== m.muted) failed.push(`${w}:subtitle ink ${m.ink}`);
      if (Math.abs(m.gap - m.xxs) > 0.5 || Math.abs(m.subMb - m.sm) > 0.5 || Math.abs(m.lone - m.sm) > 0.5 || m.xxs === m.sm) failed.push(`${w}:subtitle spacing gap ${m.gap} xxs ${m.xxs} mb ${m.subMb} lone ${m.lone} sm ${m.sm}`);
      if (!(m.firstP > 0)) failed.push(`${w}:witness: a paragraph that is not last keeps its margin`);
      if (m.lasts.length < 8) failed.push(`${w}:witness: ${m.lasts.length} holders found`);
      for (const l of m.lasts) if (l.mb !== '0px' || (!l.stretched && Math.abs(l.gap - l.pad) > 0.5)) failed.push(`${w}:${l.id}:last block margin ${l.mb}, ${l.gap} above the foot, ${l.pad} wanted`);
      if (m.lasts.filter(l => !l.stretched).length < 8) failed.push(`${w}:witness: too few holders measured at their foot`);
      await q.close();
    }
    return { seen, failed };
  }, s => s.failed.length === 0);
  await check('card flush list group: edge to edge, a line between it and what is beside it, none at an open end', async () => {
    const failed = [], seen = {};
    for (const [w, dir] of [[1024, 'ltr'], [1024, 'rtl'], [360, 'ltr']]) {
      const [q] = await cardsAt(w);
      const m = await q.evaluate(([dir, inner]) => { document.documentElement.dir = dir; const box = eval(inner);
        // Edge to edge of what holds it: a row card's content beside its image, else the card's
        // inner box (a row card stacked below its width included).
        const l = id => { const e = document.getElementById(id), body = e.closest('.ui-card__body'), beside = body && parseFloat(getComputedStyle(body).paddingLeft) > 0,
            cs = getComputedStyle(e), b = e.getBoundingClientRect(), hb = beside ? body.getBoundingClientRect() : box(e.closest('.ui-card'));
          return { beside, l: b.left, r: b.right, cl: hb.left ?? hb.l, cr: hb.right ?? hb.r, lines: [cs.borderTopWidth, cs.borderBottomWidth], sides: [cs.borderLeftWidth, cs.borderRightWidth], colour: cs.borderTopColor, items: e.children.length }; };
        const d = document.createElement('div'); d.style.color = 'var(--ui-border)'; document.body.append(d); const border = getComputedStyle(d).color; d.remove();
        return { border, mid: l('g-card-list-1'), end: l('g-card-list-2'), row: l('g-card-list-3'), first: l('g-card-list-0') };
      }, [dir, `(${inner.toString()})`]);
      const cell = `${w}${dir}`; seen[cell] = m;
      if (m.row.beside !== (w >= 768)) failed.push(`${cell}:witness: the row card's content beside its image ${m.row.beside}`);
      for (const [name, x, lines] of [['mid', m.mid, ['1px', '1px']], ['end', m.end, ['1px', '0px']], ['row', m.row, ['1px', '1px']], ['first', m.first, ['0px', '1px']]]) {
        if (x.items < 2) failed.push(`${cell}:${name}:witness: items ${x.items}`);
        if (Math.abs(x.l - x.cl) > 0.5 || Math.abs(x.r - x.cr) > 0.5) failed.push(`${cell}:${name}:not edge to edge (${x.l}-${x.r} in ${x.cl}-${x.cr})`);
        if (x.lines.join() !== lines.join() || x.sides.some(v => v !== '0px')) failed.push(`${cell}:${name}:lines ${x.lines} sides ${x.sides}, ${lines} wanted`);
        if (lines.includes('1px') && x.lines[0] === '1px' && x.colour !== m.border) failed.push(`${cell}:${name}:line colour ${x.colour}`);
      }
      await q.close();
    }
    return { seen, failed };
  }, s => s.failed.length === 0);
  // N5f: a pager's runs left out, and the crumbs' divider, on /nav.
  const navAt = async (width, opts = {}) => { const q = await fresh(true, { reducedMotion: 'reduce', ...opts }); const errs = []; q.on('pageerror', e => errs.push(String(e)));
    await q.setViewportSize({ width, height: 700 }); await q.goto(new URL('/nav', url).href); await q.mouse.move(0, 0); return [q, errs]; };
  const axNames = async (q, sel) => { const cdp = await q.context().newCDPSession(q);
    const { root } = await cdp.send('DOM.getDocument'); const { nodeId } = await cdp.send('DOM.querySelector', { nodeId: root.nodeId, selector: sel });
    const { nodes } = await cdp.send('Accessibility.getPartialAXTree', { nodeId, fetchRelatives: false });
    const all = (await cdp.send('Accessibility.getFullAXTree')).nodes, byId = new Map(all.map(n => [n.nodeId, n])), top = all.find(n => n.backendDOMNodeId === nodes[0]?.backendDOMNodeId);
    const out = []; const walk = n => { if (!n) return; if (!n.ignored) out.push([n.role?.value, n.name?.value ?? '']); (n.childIds || []).forEach(c => walk(byId.get(c))); }; walk(top);
    await cdp.detach(); return out; };
  // N5g: a carousel's indicators, on a still one of three slides, and a fading one.
  await check('carousel indicators: a 24px target per slide, shown by the script, the one in view alone current however it got there — an indicator, Next, a scroll by hand — its bar thicker, an edge forced colours keep, ringed when focused', async () => {
    const failed = [], seen = {};
    const q = await fresh(true); const errs = []; q.on('pageerror', e => errs.push(String(e)));
    await q.goto(url); await q.locator('#g-carousel-dots').scrollIntoViewIfNeeded();
    const state = () => q.evaluate(() => { const c = document.getElementById('g-carousel-dots'), v = c.querySelector('.ui-carousel__viewport');
      return { at: Math.round(Math.abs(v.scrollLeft) / v.clientWidth), sl: v.scrollLeft, w: v.clientWidth, n: v.children.length,
        marks: [...c.querySelectorAll('.ui-carousel__indicator')].map(b => b.getAttribute('aria-current')) }; });
    // Settled when the step's own scroll has ended: the viewport's scrollend, after ui.js's own
    // handler (added at init, so it runs first) has marked it. Quiet for a while was no proof:
    // a browser just launched stops drawing frames for 200 to 430 ms right after a smooth scroll's
    // first one (measured in headless Chromium: rAF stalls with it; gone with --disable-gpu or a
    // warm GPU process), which outlasted a 300 ms quiet and read the row before it moved.
    // 40 reads of 100 ms bound a step at 4 s; past it the step is unsettled, a red.
    // The viewport's own scrolls are recorded too: the page's, as a click brings its target into
    // view, are not the press's.
    await q.evaluate(() => { const v = document.querySelector('#g-carousel-dots .ui-carousel__viewport');
      window.__scrolled = 0; window.__ends = 0; window.__during = []; window.__trace = [];
      v.addEventListener('scroll', () => { window.__scrolled = performance.now();
        window.__during.push(JSON.stringify([...document.querySelectorAll('#g-carousel-dots .ui-carousel__indicator')].map(b => b.getAttribute('aria-current'))));
        window.__trace.push([Math.round(performance.now()), Math.round(v.scrollLeft)]); });
      v.addEventListener('scrollend', () => { window.__ends++; window.__trace.push(['end', Math.round(performance.now()), Math.round(v.scrollLeft)]); }); });
    // `act` moves the row; `ends` is how many of its scrolls end (a press then a hand: two).
    // Every scroll that ends is a step's own: one ending between steps (a re-snap, say) would be
    // counted as the next step's and read it early, so it is a red of its own.
    let counted = 0;
    const settle = async (act, ends, step) => { const before = await q.evaluate(() => window.__ends);
      if (before !== counted) failed.push(`${step}: ${before - counted} scrollend outside any step`);
      await act();
      for (let i = 0; i < 40; i++) { if (await q.evaluate(n => window.__ends >= n, before + ends)) { counted = before + ends; return state(); } await q.waitForTimeout(100); }
      counted = await q.evaluate(() => window.__ends); return { ...(await state()), unsettled: true }; };
    const want = (step, at, act = null, ends = 1) => { return async () => { const s = act ? await settle(act, ends, step) : await state(); const marks = [0, 1, 2].map(k => k === at ? 'true' : null);
      seen[step] = s; if (s.unsettled || s.at !== at || JSON.stringify(s.marks) !== JSON.stringify(marks)) failed.push(`${step}: at ${s.at}, marks ${JSON.stringify(s.marks)}${s.unsettled ? ', unsettled: no scrollend in 4 s' : ''}`); }; };
    const dot = k => q.locator('#g-carousel-dots .ui-carousel__indicator').nth(k);
    const rem = await q.evaluate(() => parseFloat(getComputedStyle(document.documentElement).fontSize));
    const [strong, brand, ring] = [await probeColour(q, 'border-strong'), await probeColour(q, 'primary-border'), await probeColour(q, 'focus-ring')];
    const look = () => q.evaluate(() => [...document.querySelectorAll('#g-carousel-dots .ui-carousel__indicator')].map(b => {
      const r = b.getBoundingClientRect(), bar = getComputedStyle(b, '::before'), cs = getComputedStyle(b);
      return { w: r.width, h: r.height, hit: document.elementFromPoint(r.x + r.width / 2, r.y + r.height / 2) === b, ground: cs.backgroundColor,
        bar: [bar.borderTopStyle, bar.borderTopWidth, bar.width, bar.borderTopColor], current: b.getAttribute('aria-current') }; }));
    seen.group = await q.evaluate(() => { const g = document.querySelector('#g-carousel-dots .ui-carousel__indicators'); return [g.hidden, g.getBoundingClientRect().height]; });
    if (seen.group[0] || !(seen.group[1] > 0)) failed.push('shown: ' + JSON.stringify(seen.group));
    seen.look = await look();
    if (seen.look.length !== 3) failed.push('count: ' + seen.look.length);
    for (const [k, b] of seen.look.entries()) {
      // 2rem by 1.5rem: at the default size above WCAG 2.5.8's 24 by 24, which the height meets exactly.
      if (b.w !== 2 * rem || b.h !== 1.5 * rem || !(b.h >= 24) || !b.hit) failed.push(`target ${k}: ${b.w}x${b.h} hit ${b.hit}`);
      if (b.ground !== 'rgba(0, 0, 0, 0)') failed.push(`ground ${k}: ${b.ground}`);
      const cur = b.current === 'true', bar = ['solid', `${(cur ? 0.5 : 0.25) * rem}px`, `${b.w}px`, cur ? brand : strong];
      if (JSON.stringify(b.bar) !== JSON.stringify(bar)) failed.push(`bar ${k}: ${JSON.stringify(b.bar)} for ${JSON.stringify(bar)}`);
    }
    await want('load', 0)();
    // While its scroll runs, the slide pressed stays the one marked: the scroll passes the others.
    // The press's trace of the viewport's positions, kept to name the cause if it reds.
    await q.evaluate(() => { window.__during = []; window.__trace = [['press', Math.round(performance.now())]]; });
    await want('indicator 3', 2, () => dot(2).click())();
    seen.trace = await q.evaluate(() => window.__trace);
    if (seen['indicator 3'].at !== 2) failed.push('trace of indicator 3: ' + JSON.stringify(seen.trace));
    seen.during = await q.evaluate(() => window.__during);
    if (!seen.during.length || seen.during.some(m => m !== '[null,null,"true"]')) failed.push('during indicator 3: ' + JSON.stringify(seen.during));
    await want('indicator 1', 0, () => dot(0).click())();
    await want('next', 1, () => q.locator('#g-carousel-dots .ui-carousel__next').click())();
    // A scroll by hand, alone: the slide it ends on is marked.
    await want('by hand', 2, () => q.evaluate(() => { const v = document.querySelector('#g-carousel-dots .ui-carousel__viewport'); v.scrollTo({ left: 2 * v.clientWidth, behavior: 'instant' }); }))();
    // A viewport of a fractional width, as a scaled display lays one out: its slides start
    // between whole pixels, and the slide in view is the nearest, never the one before.
    // The sheet comes and goes with the row at its start, a snap point at either width: anywhere
    // else the width's change re-snaps it, and that scroll's end is no step's (measured: removed
    // at the third slide, its late scrollend was read as the next step's).
    const toFirst = () => q.evaluate(() => document.querySelector('#g-carousel-dots .ui-carousel__viewport').scrollTo({ left: 0, behavior: 'instant' }));
    await want('fractional width, first', 0, toFirst)();
    await withSheet(q, '#g-carousel-dots .ui-carousel__viewport { inline-size: calc(100% - 0.4px); }', async () => {
      await want('fractional width, third', 2, async () => { seen.fraction = await q.evaluate(() => { const v = document.querySelector('#g-carousel-dots .ui-carousel__viewport');
        v.scrollTo({ left: 2 * v.clientWidth, behavior: 'instant' }); return [v.getBoundingClientRect().width, v.clientWidth, v.scrollLeft]; }); })();
      // The fixture discriminates only where the slide's start falls short of two whole widths
      // (measured: a 735.6px viewport reads 736 wide, and its third slide starts at 1471).
      if (!(seen.fraction[2] < 2 * seen.fraction[1])) failed.push('fraction fixture: ' + JSON.stringify(seen.fraction));
      await want('fractional width, back', 0, toFirst)();
    });
    // Presses mid a scroll, clicked in the page at the first scroll event past a point, so the
    // point is the row's and not a round trip's: Next at a width into indicator 3's scroll, where
    // that first event rounds to the second slide (measured: 1.06 to 1.49 widths), then Next at
    // 0.9 widths on the way back, near where WebKit ends the scroll the first Next cut short
    // (measured: 0.9 to 1.21, between slides; the rests below pin that it is none). Each counts
    // from the slide aimed at, the first then the second; from the scroll they would take the
    // third, then the third again. The marks
    // are read at every scroll and end of each phase, so one that passes another slide reds too.
    seen.motion = await q.evaluate(() => matchMedia('(prefers-reduced-motion: reduce)').matches);
    if (seen.motion) failed.push('mid-scroll presses: reduced motion in force, no scroll to press in');
    // A frame late on a busy machine carries the row up to 390px at once in WebKit, over the
    // 368px where the first Next tells the two rules apart (measured: past it, at 1107 to
    // 1123px of 736, in 4 of 92 runs beside other work; in none of 80 quiet ones). A press past
    // that stretch is judged on all it can show, and the step begins again at the first slide:
    // five such in a row are a red.
    // The second Next has such a stretch too: under half a width both rules give the second slide.
    for (let turn = 1, leapt = true; leapt; turn++) {
      if (await q.evaluate(() => window.__ends) !== counted) failed.push('mid-scroll presses: a scrollend outside any step');
      seen.midPress = await q.evaluate(() => new Promise(done => {
        const car = document.getElementById('g-carousel-dots'), v = car.querySelector('.ui-carousel__viewport'), w = v.clientWidth;
        const marks = () => [...car.querySelectorAll('.ui-carousel__indicator')].map(b => b.getAttribute('aria-current') ? 1 : 0).join('');
        const t0 = performance.now(), t = () => Math.round(performance.now() - t0), phases = [[], [], []], presses = [];
        let phase = 0;
        // Every scroll the script asks of the row, a press's own or a re-aim.
        const scrolls = [], ways = []; v.scrollTo = function (o) { scrolls.push(Math.round(o.left)); ways.push(o.behavior); return Element.prototype.scrollTo.apply(this, arguments); };
        const press = () => { presses.push({ ms: t(), sl: Math.round(v.scrollLeft), ends: window.__ends }); car.querySelector('.ui-carousel__next').click(); phase++; phases[phase].push(marks()); };
        const onScroll = () => { const a = Math.abs(v.scrollLeft);
          if (phase === 0 && a > w || phase === 1 && a < 0.9 * w) press(); else phases[phase].push(marks()); };
        // The scrolls are read two frames on, when a re-aim that rest left pending has been asked.
        const finish = (timedOut) => { v.removeEventListener('scroll', onScroll); v.removeEventListener('scrollend', onEnd); clearTimeout(timer);
          const r = { timedOut, presses, phases: phases.map(p => [...new Set(p)]), endsFrom: ends0, ends: window.__ends, sl: v.scrollLeft, w,
            at: Math.round(Math.abs(v.scrollLeft) / w), marks: marks() };
          requestAnimationFrame(() => requestAnimationFrame(() => { delete v.scrollTo; done({ ...r, scrolls, ways }); })); };
        // At rest on a slide's start after both presses; 4 s bounds it, as every step here.
        const onEnd = () => { phases[phase].push(marks()); const a = Math.abs(v.scrollLeft);
          if (phase === 2 && Math.abs(a - Math.round(a / w) * w) <= 1) finish(false); };
        const ends0 = window.__ends, timer = setTimeout(() => finish(true), 4000);
        v.addEventListener('scroll', onScroll); v.addEventListener('scrollend', onEnd);
        car.querySelectorAll('.ui-carousel__indicator')[2].click();
      }));
      counted = await q.evaluate(() => window.__ends);
      // The first Next is judged before the second is asked for: one that counted from the scroll
      // sends the row on to the third slide, which never comes back under 0.9 widths to press.
      const m = seen.midPress, [first, second] = m.presses;
      leapt = !!first && first.ends === m.endsFrom && (Math.abs(first.sl) >= 1.5 * m.w || !!second && Math.abs(second.sl) < 0.5 * m.w);
      if (leapt) (seen.midLeaps ??= []).push(m.presses.map(p => p.sl));
      // A row that jumps would pass for one that leapt.
      if (m.ways.some(b => b !== 'smooth')) failed.push(`mid-scroll presses: scrolled ${JSON.stringify(m.ways)}, not smoothly each time`);
      if (leapt && turn === 5) { leapt = false; failed.push(`mid-scroll presses: fixture, five times a Next came where counting from the scroll gives the same slide, the first past 1.5 widths or the second under 0.5: at ${JSON.stringify(seen.midLeaps)} of ${m.w}px`); }
      if (!m.presses.length) failed.push(`mid-scroll presses: fixture, the row never passed a width: ${JSON.stringify(m)}`);
      else if (m.presses[0].ends !== m.endsFrom) failed.push(`mid-scroll presses: fixture, the first Next came after its scroll ended: ${JSON.stringify(m)}`);
      else if (JSON.stringify(m.phases[1]) !== '["100"]') failed.push(`mid-scroll presses: the first Next marked ${JSON.stringify(m.phases[1])}, not the first slide: ${JSON.stringify(m)}`);
      else if (m.presses.length !== 2) failed.push(`mid-scroll presses: fixture, the row never came back under 0.9 widths: ${JSON.stringify(m)}`);
      else if (m.timedOut || m.at !== 1 || JSON.stringify(m.phases) !== JSON.stringify([['001'], ['100'], ['010']]))
        failed.push(`mid-scroll presses: at ${m.at}, marks by phase ${JSON.stringify(m.phases)} for [["001"],["100"],["010"]]${m.timedOut ? ', no rest in 4 s' : ''}: ${JSON.stringify(m.presses)}`);
      // The row never rests between slides here, every press's scroll going on or cut short by
      // the next, so the script scrolls it once per press and re-aims none (measured: a re-aim
      // in flight makes WebKit report another end in the same frame, three to six re-aims chained;
      // Chromium reports none mid-flight, so there this names nothing a re-aim could break).
      if (m.presses.length === 2 && !m.timedOut && JSON.stringify(m.scrolls) !== JSON.stringify([2 * m.w, 0, m.w]))
        failed.push(`mid-scroll presses: the script scrolled the row to ${JSON.stringify(m.scrolls)}, not once per press to ${JSON.stringify([2 * m.w, 0, m.w])}: a re-aim while a scroll was in flight`);
      await want('first again after the presses', 0, toFirst)();
    }
    // A rest is a slide's start, to within a pixel (measured: a snapped row rests exactly on one,
    // down to a device scale of 0.25): with snapping taken away, an end 2px past the second
    // slide's start, the nearest whole offset beyond that pixel, is no rest and moves no mark,
    // where an end 1px past it is one and marks it (the control, and the pixel's own edge).
    // The sheet comes and goes at the first slide.
    const restAt = (dx) => q.evaluate(dx => { const v = document.querySelector('#g-carousel-dots .ui-carousel__viewport'); v.scrollTo({ left: v.clientWidth + dx, behavior: 'instant' }); }, dx);
    await withSheet(q, '#g-carousel-dots .ui-carousel__viewport { scroll-snap-type: none; }', async () => {
      for (const [step, dx, marks] of [['an end 2px off a slide', 2, '[true,null,null]'], ['an end 1px off a slide', 1, '[null,true,null]']]) {
        const s = await settle(() => restAt(dx), 1, step); seen[step] = s;
        if (s.unsettled || s.sl !== s.w + dx || JSON.stringify(s.marks.map(m => m === 'true' || null)) !== marks)
          failed.push(`${step}: at ${s.sl}px of a ${s.w}px slide, marks ${JSON.stringify(s.marks)}${s.unsettled ? ', unsettled: no scrollend in 4 s' : ''}`);
      }
      await want('first again after the rests', 0, toFirst)();
    });
    // A press counts from the slide it aimed at only until its scroll ends: a hand that then
    // moves the row decides both the mark and where the next press counts from. Under reduced
    // motion a press scrolls at once, so each scroll has ended before the next begins in either
    // engine; mid-scroll WebKit drops an instant scroll (measured: the smooth one stopped at
    // 583px, between slides, and the instant one never landed).
    await q.emulateMedia({ reducedMotion: 'reduce' });
    seen.still = await q.evaluate(() => matchMedia('(prefers-reduced-motion: reduce)').matches);
    if (!seen.still) failed.push('reduced motion not in force');
    const next = () => q.locator('#g-carousel-dots .ui-carousel__next').click();
    const handTo = k => q.evaluate(k => { window.__during = []; const v = document.querySelector('#g-carousel-dots .ui-carousel__viewport');
      v.scrollTo({ left: (getComputedStyle(v).direction === 'rtl' ? -1 : 1) * k * v.clientWidth, behavior: 'instant' }); }, k);
    // Press, hand, Next, each on the scrollend before it, in the page: a few frames apart, so a
    // press held for any time longer than that shows here (the Next counts from the press, to
    // the third), and one held for less than the mid-scroll presses above shows there.
    if (await q.evaluate(() => window.__ends) !== counted) failed.push('press, hand, next: a scrollend outside any step');
    seen.chain = await q.evaluate(() => new Promise(done => {
      const car = document.getElementById('g-carousel-dots'), v = car.querySelector('.ui-carousel__viewport'), w = v.clientWidth;
      const state = () => ({ at: Math.round(Math.abs(v.scrollLeft) / w), marks: [...car.querySelectorAll('.ui-carousel__indicator')].map(b => b.getAttribute('aria-current') ? 1 : 0).join('') });
      const t0 = performance.now(), got = [], steps = [() => v.scrollTo({ left: 0, behavior: 'instant' }), () => car.querySelector('.ui-carousel__next').click()];
      const stop = (timedOut) => { v.removeEventListener('scrollend', onEnd); clearTimeout(timer); done({ got, timedOut }); };
      const onEnd = () => { got.push({ ...state(), ms: Math.round(performance.now() - t0) }); const s = steps.shift(); if (s) s(); else stop(false); };
      const timer = setTimeout(() => stop(true), 4000);
      v.addEventListener('scrollend', onEnd); car.querySelector('.ui-carousel__next').click();
    }));
    counted = await q.evaluate(() => window.__ends);
    { const got = seen.chain.got.map(g => [g.at, g.marks]);
      if (seen.chain.timedOut || JSON.stringify(got) !== JSON.stringify([[1, '010'], [0, '100'], [1, '010']]))
        failed.push(`press, hand, next: ${JSON.stringify(seen.chain)} for press at 1, hand at 0, next at 1${seen.chain.timedOut ? ', a step without its scrollend in 4 s' : ''}`); }
    await q.emulateMedia({ reducedMotion: 'no-preference' });
    seen.hidden = await q.evaluate(() => { const g = document.querySelector('#g-carousel-dots .ui-carousel__indicators'); g.hidden = true; const d = getComputedStyle(g).display; g.hidden = false; return d; });
    if (seen.hidden !== 'none') failed.push('hidden: ' + seen.hidden);
    // Reached by the keyboard from its viewport, the next stop: by Option-Tab in WebKit, whose Tab
    // skips buttons on macOS as Safari's does unless the reader asked for every control.
    await q.locator('#g-carousel-dots .ui-carousel__viewport').focus(); await q.keyboard.press(engine === 'webkit' ? 'Alt+Tab' : 'Tab');
    seen.focus = await q.evaluate(() => { const b = document.activeElement, o = document.querySelectorAll('#g-carousel-dots .ui-carousel__indicator')[1];
      const w = getComputedStyle(document.documentElement).getPropertyValue('--ui-focus-outline-width'), probe = document.createElement('div');
      probe.style.outline = `${w} solid`; document.body.append(probe); const width = getComputedStyle(probe).outlineWidth; probe.remove();
      const cs = getComputedStyle(b); return { first: b === document.querySelector('#g-carousel-dots .ui-carousel__indicator'), visible: b.matches(':focus-visible'),
        outline: [cs.outlineStyle, cs.outlineWidth, cs.outlineColor], width, other: getComputedStyle(o).outlineStyle }; });
    const f = seen.focus;
    if (!f.first || !f.visible || JSON.stringify(f.outline) !== JSON.stringify(['solid', f.width, ring]) || f.other !== 'none') failed.push('focus: ' + JSON.stringify(f) + ' ring ' + ring);
    if (engine === 'chromium') {
      await q.emulateMedia({ forcedColors: 'active' });
      seen.forced = await q.evaluate(() => ({ on: matchMedia('(forced-colors: active)').matches, page: getComputedStyle(document.body).backgroundColor,
        bars: [...document.querySelectorAll('#g-carousel-dots .ui-carousel__indicator')].map(b => { const s = getComputedStyle(b, '::before'), r = b.getBoundingClientRect();
          return [b.getAttribute('aria-current'), s.borderTopStyle, s.borderTopWidth, s.width === `${r.width}px`, s.borderTopColor]; }) }));
      const fo = seen.forced;
      if (!fo.on || fo.bars.some(([cur, st, w, full, col]) => st !== 'solid' || w !== `${(cur ? 0.5 : 0.25) * rem}px` || !full || col === fo.page)) failed.push('forced: ' + JSON.stringify(fo));
      await q.emulateMedia({ forcedColors: 'none' });
    }
    // A press by the pointer draws no ring: the kit rings what the keyboard reached. Chromium
    // focuses the button it presses, which is the witness; WebKit focuses none, as Safari.
    await want('pressed slide', 2, () => dot(2).click())();
    seen.pressed = await q.evaluate(() => { const b = document.querySelectorAll('#g-carousel-dots .ui-carousel__indicator')[2]; return [document.activeElement === b, getComputedStyle(b).outlineStyle]; });
    if ((engine === 'chromium' && !seen.pressed[0]) || seen.pressed[1] !== 'none') failed.push('pressed: ' + JSON.stringify(seen.pressed));
    // Right to left, the row scrolls the other way: an indicator, Next, a hand and Next again
    // each reach their slide, at a scrollLeft of minus as many widths. Whatever the switch moves
    // ends within the wait, its own; where it leaves the row differs (measured: WebKit keeps the
    // physical offset, so the start becomes the third slide; Chromium goes to the first), so the
    // first leg is to the second slide, a move from either.
    await want('back to the first', 0, () => dot(0).click())();
    await q.evaluate(() => { document.getElementById('g-carousel-dots').dir = 'rtl'; });
    await q.waitForTimeout(1100);
    counted = await q.evaluate(() => window.__ends);
    seen.rtl = await q.evaluate(() => getComputedStyle(document.querySelector('#g-carousel-dots .ui-carousel__viewport')).direction);
    if (seen.rtl !== 'rtl') failed.push('rtl fixture: ' + seen.rtl);
    await want('rtl indicator 2', 1, () => dot(1).click())();
    await want('rtl next', 2, next)();
    await want('rtl hand', 1, () => handTo(1))();
    await want('rtl next after a hand scroll', 2, next)();
    for (const leg of ['rtl indicator 2', 'rtl next', 'rtl hand', 'rtl next after a hand scroll']) {
      const g = seen[leg]; if (Math.abs(g.sl + g.at * g.w) > 1) failed.push(`${leg} scroll: ${g.sl} for ${-g.at * g.w}`); }
    if (errs.length) failed.push('errors: ' + errs.join(' | '));
    await q.close();
    return { failed, seen };
  }, s => s.failed.length === 0);
  await check('carousel fade: scripted, the slides share one box as tall as the tallest, the one shown alone neither inert nor faded, crossfading where motion is welcome and at once where it is not, no fade-out on load; without the script, a row that scrolls', async () => {
    const failed = [], seen = {};
    const open = async (opts = {}) => { const q = await fresh(true, opts); const errs = []; q.on('pageerror', e => errs.push(String(e)));
      await q.goto(url); await q.locator('#g-carousel-fade').scrollIntoViewIfNeeded(); return [q, errs]; };
    const read = q => q.evaluate(() => { const c = document.getElementById('g-carousel-fade'), v = c.querySelector('.ui-carousel__viewport'), sl = [...v.children];
      const vr = v.getBoundingClientRect(), hit = document.elementFromPoint(vr.x + vr.width / 2, vr.y + vr.height / 2);
      return { fade: c.hasAttribute('data-ui-fade'), inert: sl.map(s => s.inert), opacity: sl.map(s => getComputedStyle(s).opacity),
        moving: sl.map(s => s.getAnimations().filter(a => a.transitionProperty === 'opacity' && a.playState === 'running').length),
        rects: sl.map(s => { const r = s.getBoundingClientRect(); return [r.x, r.y, r.width, r.height].join(); }), vh: vr.height,
        scroll: [v.scrollLeft, v.scrollWidth, v.clientWidth], hit: sl.findIndex(s => s.contains(hit)),
        marks: [...c.querySelectorAll('.ui-carousel__indicator')].map(b => b.getAttribute('aria-current')) }; });
    const done = q => q.evaluate(() => Promise.all(document.getAnimations().filter(a => a.effect?.target?.matches?.('#g-carousel-fade .ui-carousel__slide')).map(a => a.finished)));
    let [q, errs] = await open();
    // At once after load: nothing fading out, the others already clear.
    seen.load = await read(q);
    if (!seen.load.fade || JSON.stringify(seen.load.inert) !== '[false,true,true]' || JSON.stringify(seen.load.opacity) !== '["1","0","0"]' || seen.load.moving.some(m => m))
      failed.push('load: ' + JSON.stringify(seen.load));
    // The fixture tells a shared box from a first slide's: its slides are of different heights.
    seen.natural = await withSheet(q, '#g-carousel-fade .ui-carousel__slide { align-self: start; }', () => q.evaluate(() =>
      [...document.querySelectorAll('#g-carousel-fade .ui-carousel__slide')].map(s => s.getBoundingClientRect().height)));
    const tallest = Math.max(...seen.natural);
    if (!(seen.natural[0] < tallest)) failed.push('fixture: ' + JSON.stringify(seen.natural));
    const step = async (name, act, shown, left, swap = false) => {
      await act(); const now = await read(q);
      // A swap elsewhere on the page while the crossfade runs: htmx re-runs every init, which
      // must leave the transitions running. A carousel added unscripted shows the init ran.
      if (swap) { seen.swap = await q.evaluate(() => {
          const moving = () => [...document.querySelectorAll('#g-carousel-fade .ui-carousel__slide')].map(sl => sl.getAnimations().filter(a => a.transitionProperty === 'opacity' && a.playState === 'running').length);
          const extra = document.querySelector('section.ui-carousel[aria-label=Still]').cloneNode(true); extra.removeAttribute('aria-label');
          extra.querySelector('.ui-carousel__controls').hidden = true; document.body.append(extra);
          const before = moving(); document.dispatchEvent(new Event('htmx:after:swap'));
          const out = { before, after: moving(), ran: !extra.querySelector('.ui-carousel__controls').hidden }; extra.remove(); return out; });
        const cross = JSON.stringify([0, 1, 2].map(k => k === shown || k === left ? 1 : 0));
        if (!seen.swap.ran || JSON.stringify(seen.swap.before) !== cross || JSON.stringify(seen.swap.after) !== cross) failed.push(`${name} swap: ${JSON.stringify(seen.swap)} for ${cross}`); }
      await done(q); const s = await read(q); seen[name] = { now, s };
      const inert = [0, 1, 2].map(k => k !== shown), marks = [0, 1, 2].map(k => k === shown ? 'true' : null), op = [0, 1, 2].map(k => k === shown ? '1' : '0');
      if (JSON.stringify(s.inert) !== JSON.stringify(inert) || JSON.stringify(s.marks) !== JSON.stringify(marks) || JSON.stringify(s.opacity) !== JSON.stringify(op)) failed.push(`${name}: ${JSON.stringify(s)}`);
      if (new Set(s.rects).size !== 1 || Math.abs(s.vh - tallest) > 1 / 64) failed.push(`${name} box: ${JSON.stringify([s.rects, s.vh, tallest])}`);
      // In place: nothing to scroll, so a scroll would show as neither.
      if (s.scroll[0] !== 0 || s.scroll[1] !== s.scroll[2]) failed.push(`${name} scroll: ${s.scroll}`);
      if (s.hit !== shown) failed.push(`${name} hit: ${s.hit}`);
      // Motion welcome: as the press returns the slide coming in fades in and the one leaving
      // fades out, the two at once, and the third stays still.
      const cross = [0, 1, 2].map(k => k === shown || k === left ? 1 : 0);
      if (JSON.stringify(now.moving) !== JSON.stringify(cross)) failed.push(`${name} crossfade: ${JSON.stringify(now.moving)} for ${JSON.stringify(cross)}`);
    };
    const btn = sel => () => q.locator(`#g-carousel-fade ${sel}`).click();
    await step('next', btn('.ui-carousel__next'), 1, 0);
    if (engine === 'chromium') {
      seen.ax = (await axNames(q, '#g-carousel-fade .ui-carousel__viewport')).map(([, n]) => n).join('|');
      seen.axControl = (await axNames(q, 'section[aria-label=Featured] .ui-carousel__viewport')).map(([, n]) => n).join('|');
      if (!/\bTwo\b/.test(seen.ax) || /\bOne\b|\bThree\b/.test(seen.ax)) failed.push('ax: ' + seen.ax);
      if (!(/\bOne\b/.test(seen.axControl) && /\bTwo\b/.test(seen.axControl) && /\bThree\b/.test(seen.axControl))) failed.push('ax control: ' + seen.axControl);
    }
    await step('indicator 3', () => q.locator('#g-carousel-fade .ui-carousel__indicator').nth(2).click(), 2, 1);
    // A fade's row never scrolls, so no scrollend ends its press: past the second the old window
    // held a press for, it still counts from the slide it aimed at. Counting from its scroll,
    // which never moves, it would go to the second slide and not wrap to the first.
    await q.waitForTimeout(1100);
    await step('next wraps', btn('.ui-carousel__next'), 0, 2, true);
    await step('previous wraps', btn('.ui-carousel__prev'), 2, 0);
    if (errs.length) failed.push('errors: ' + errs.join(' | '));
    await q.close();
    [q, errs] = await open({ reducedMotion: 'reduce' });
    await q.locator('#g-carousel-fade .ui-carousel__next').click();
    seen.still = await read(q);
    if (JSON.stringify(seen.still.opacity) !== '["0","1","0"]' || seen.still.moving.some(m => m)) failed.push('reduced: ' + JSON.stringify(seen.still));
    if (errs.length) failed.push('errors: ' + errs.join(' | '));
    await q.close();
    [q, errs] = await open({ javaScriptEnabled: false });
    seen.bare = await q.evaluate(() => { const c = document.getElementById('g-carousel-fade'), v = c.querySelector('.ui-carousel__viewport');
      return { fade: c.hasAttribute('data-ui-fade'), inert: [...v.children].map(s => s.inert), opacity: [...v.children].map(s => getComputedStyle(s).opacity),
        scroll: [v.scrollWidth, v.clientWidth], parts: ['.ui-carousel__indicators', '.ui-carousel__controls'].map(s => getComputedStyle(c.querySelector(s)).display),
        // Wide is not enough: a clipped row is as wide, so the reader's own scroll must move it.
        overflow: getComputedStyle(v).overflowX, moved: (v.scrollTo({ left: v.clientWidth, behavior: 'instant' }), v.scrollLeft) }; });
    const b = seen.bare;
    // A row of three slides each the viewport's width, to the pixel each one's rounding may cost.
    if (b.fade || b.inert.some(Boolean) || b.opacity.some(o => o !== '1') || Math.abs(b.scroll[0] - 3 * b.scroll[1]) > 3 || b.parts.some(d => d !== 'none')
        || !['auto', 'scroll'].includes(b.overflow) || b.moved !== b.scroll[1])
      failed.push('without the script: ' + JSON.stringify(b));
    await q.close();
    return { failed, seen };
  }, s => s.failed.length === 0);
  await check('pager gap: muted ink in a page number\'s box on the numbers\' line, in its place, out of the accessibility tree', async () => {
    const failed = [], seen = {};
    for (const [w, dir] of [[1280, 'ltr'], [1280, 'rtl'], [360, 'ltr']]) {
      const [q, errs] = await navAt(w);
      const m = await q.evaluate(dir => { document.documentElement.dir = dir;
        const ul = document.querySelector('#g-pager-gaps .ui-pager__pages'), lis = [...ul.children], r = e => e.getBoundingClientRect();
        const glyph = el => { const t = document.createTreeWalker(el, NodeFilter.SHOW_TEXT).nextNode(), rr = document.createRange(); rr.selectNodeContents(t); return rr.getBoundingClientRect(); };
        const d = document.createElement('div'); d.style.color = 'var(--ui-text-muted)'; document.body.append(d); const muted = getComputedStyle(d).color; d.remove();
        const gaps = lis.filter(li => li.classList.contains('ui-pager__gap')), four = lis[2];
        return { n: lis.length, at: lis.map((li, i) => li.classList.contains('ui-pager__gap') ? i : -1).filter(i => i >= 0), muted,
          gaps: gaps.map(g => ({ ink: getComputedStyle(g).color, bg: getComputedStyle(g).backgroundColor, w: r(g).width, h: r(g).height, glyph: glyph(g), box: r(g), hidden: g.getAttribute('aria-hidden') })),
          four: { w: r(four.firstElementChild).width, h: r(four.firstElementChild).height, glyph: glyph(four), ink: getComputedStyle(four.firstElementChild).color },
          lefts: lis.map(li => r(li).left), nav: r(document.getElementById('g-pager-gaps')),
          // A large pager's gap in its number's box too.
          lg: (() => { const l = [...document.querySelectorAll('#g-pager-gaps-lg .ui-pager__pages > li')]; return { n: l.length, gap: r(l[1]), four: r(l[2].firstElementChild) }; })() };
      }, dir);
      const cell = `${w}${dir}`; seen[cell] = m;
      if (m.n !== 7 || m.at.join() !== '1,5') { failed.push(`${cell}:fixture ${m.n} items, gaps at ${m.at}`); await q.close(); continue; }
      for (const g of m.gaps) {
        if (g.ink !== m.muted || g.bg !== 'rgba(0, 0, 0, 0)' || m.four.ink === m.muted) failed.push(`${cell}:gap ink ${g.ink} on ${g.bg}`);
        if (Math.abs(g.w - m.four.w) > 0.5 || Math.abs(g.h - m.four.h) > 0.5) failed.push(`${cell}:gap box ${g.w}x${g.h}, a page number's ${m.four.w}x${m.four.h}`);
        if (w === 1280 && Math.abs(g.glyph.bottom - m.four.glyph.bottom) > 0.5) failed.push(`${cell}:gap off the numbers' line`);
        if (Math.abs((g.glyph.left + g.glyph.right) / 2 - (g.box.left + g.box.right) / 2) > 0.5) failed.push(`${cell}:gap not centred in its box`);
        if (g.box.right > m.nav.right + 0.5) failed.push(`${cell}:gap outside the pager`);
        if (g.hidden !== 'true') failed.push(`${cell}:gap heard`);
      }
      // In one line at 1280; at 360 the numbers wrap, and only staying inside the pager is asked.
      if (m.lg.n !== 7 || Math.abs(m.lg.gap.width - m.lg.four.width) > 0.5 || Math.abs(m.lg.gap.height - m.lg.four.height) > 0.5)
        failed.push(`${cell}:large gap box ${m.lg.gap.width}x${m.lg.gap.height}, its number's ${m.lg.four.width}x${m.lg.four.height}`);
      const L = m.lefts, ordered = dir === 'ltr' ? L.every((x, i) => i === 0 || x > L[i - 1]) : L.every((x, i) => i === 0 || x < L[i - 1]);
      if (w === 1280 && !ordered) failed.push(`${cell}:items out of order ${L}`);
      if (engine === 'chromium' && w === 1280 && dir === 'ltr') {
        const names = await axNames(q, '#g-pager-gaps .ui-pager__pages');
        const items = names.filter(([r]) => r === 'listitem').length, links = names.filter(([r]) => r === 'link').map(([, n]) => n);
        await q.evaluate(() => document.querySelectorAll('#g-pager-gaps .ui-pager__gap').forEach(g => g.removeAttribute('aria-hidden')));
        const control = await axNames(q, '#g-pager-gaps .ui-pager__pages');
        seen.ax = { items, links, control: control.filter(([r]) => r === 'listitem').length };
        if (items !== 5 || links.join() !== '1,4,5,6,10' || names.some(([, n]) => n.includes('…'))) failed.push(`ax ${JSON.stringify(seen.ax)}`);
        if (control.filter(([r]) => r === 'listitem').length !== 7 || !control.some(([, n]) => n.includes('…'))) failed.push(`ax control: a heard gap did not show (${JSON.stringify(control)})`);
      }
      if (errs.length) failed.push(`${cell}:errors ${errs}`);
      await q.close();
    }
    return { seen, failed };
  }, s => s.failed.length === 0);
  await check('crumbs divider: a slash between steps for the eye alone, muted; a host\'s own sheet changes it', async () => {
    const failed = [], seen = {};
    for (const [w, dir] of [[1280, 'ltr'], [1280, 'rtl']]) {
      const [q, errs] = await navAt(w, { deviceScaleFactor: 2 });
      await q.evaluate(dir => { document.documentElement.dir = dir; }, dir);
      const cell = `${w}${dir}`;
      const fx = await q.evaluate(() => ({ a: document.querySelectorAll('#g-crumbs li').length, b: document.querySelectorAll('#g-crumbs-arrow li').length, sheet: [...document.styleSheets].some(x => (x.href || '').endsWith('/width-crumbs.css') && x.cssRules.length > 0) }));
      if (fx.a !== 3 || fx.b !== 3 || !fx.sheet) { failed.push(`${cell}:fixture ${JSON.stringify(fx)}`); await q.close(); continue; }
      // Only the mark is compared: the strip from the step's inline start to where its text
      // starts, which holds the mark and its margin. The text's underline can end on a fraction
      // of a pixel, and Chromium rasterises that pixel differently between two captures under
      // load (measured: 2 device pixels at the underline's end, 5 runs in 96 with the whole step
      // shot, 11 in 96 with the step's box grown to whole pixels). So the strip's edge on the
      // text's side is rounded away from the text, and its other edge into the empty gap
      // between steps; the witness says so before any shot is compared.
      const clipOf = (li) => q.evaluate(li => { const e = document.querySelector(li); e.scrollIntoView({ block: 'nearest', inline: 'nearest' });
        const r = e.getBoundingClientRect(), t = document.createRange(); t.selectNodeContents(document.createTreeWalker(e, NodeFilter.SHOW_TEXT).nextNode());
        const tb = t.getBoundingClientRect(), rtl = getComputedStyle(e).direction === 'rtl';
        const [x0, x1] = rtl ? [Math.ceil(tb.right), Math.ceil(r.right)] : [Math.floor(r.left), Math.floor(tb.left)];
        const y = Math.floor(r.top), clip = { x: x0, y, width: x1 - x0, height: Math.ceil(r.bottom) - y };
        const sibs = [...e.parentElement.children].filter(s => s !== e).map(s => s.getBoundingClientRect());
        const ok = clip.x >= 0 && clip.y >= 0 && clip.x + clip.width <= innerWidth && clip.y + clip.height <= innerHeight
          && !sibs.some(s => s.right > clip.x && s.left < clip.x + clip.width && s.bottom > clip.y && s.top < clip.y + clip.height);
        return { clip, ok, room: clip.width >= 1, boxed: tb.width > 0, box: [r.left, r.top, r.right, r.bottom], text: [tb.left, tb.right], sibs: sibs.map(s => [s.left, s.right]) }; }, li);
      const shot = async (clip) => { const png = await q.screenshot({ clip, animations: 'disabled' });
        return png.readUInt32BE(16) === clip.width * 2 && png.readUInt32BE(20) === clip.height * 2 ? png.toString('base64') : `size ${png.readUInt32BE(16)}x${png.readUInt32BE(20)}`; };
      const ab = async (list, k, mark, other) => { const li = `#${list} li:nth-child(${k})`, at = await clipOf(li);
        if (!at.boxed) return `fixture: the step's first text has no box ${JSON.stringify(at)}`;
        if (!at.room) return `no mark before the step: its text starts at its edge ${JSON.stringify(at)}`;
        if (!at.ok) return `fixture clip ${JSON.stringify(at)}`;
        const plain = await shot(at.clip);
        if (plain.startsWith('size')) return `fixture shot ${plain} for ${JSON.stringify(at.clip)} at scale 2`;
        if (plain !== await shot(at.clip)) return 'unstable render';
        const same = await withSheet(q, `${li}::before { content: "${mark}" / "" !important; }`, () => shot(at.clip));
        const diff = await withSheet(q, `${li}::before { content: "${other}" / "" !important; }`, () => shot(at.clip));
        // Another mark can move the text, so it alone does not prove the strip sees the mark:
        // the mark's own ink taken away, its advance kept, must change the strip too.
        const inkless = await withSheet(q, `${li}::before { color: transparent !important; }`, () => shot(at.clip));
        return same !== plain ? `its divider is not "${mark}"` : inkless === plain ? 'control: the strip does not see the mark' : diff === plain ? 'control: another mark did not show' : null; };
      for (const k of [2, 3]) {
        const a = await ab('g-crumbs', k, '/', '|'); if (a) failed.push(`${cell}:crumbs ${k}:${a}`);
        const b = await ab('g-crumbs-arrow', k, '›', '/'); if (b) failed.push(`${cell}:arrow ${k}:${b}`);
      }
      // The mark keeps its margin before the step it leads: the step's text starts exactly the
      // margin further from the line's start (the right in rtl) than with the margin taken
      // away. Layout, not ink, which a slanted glyph overhangs. Which physical side the margin
      // takes is kit_test's to hold (nothing pinned to a physical side).
      const textFrom = (li) => q.evaluate(([li, dir]) => { const e = document.querySelector(li), t = document.createTreeWalker(e, NodeFilter.SHOW_TEXT).nextNode(), r = document.createRange(); r.selectNodeContents(t);
        const tb = r.getBoundingClientRect(), lb = e.getBoundingClientRect(); return dir === 'ltr' ? tb.left - lb.left : lb.right - tb.right; }, [li, dir]);
      // The margin is the xs step, read apart from the kit's rules, at the end alone: the
      // control takes both inline margins away and the step still moves by the end's.
      const xs = await q.evaluate(() => { const d = document.createElement('div'); d.style.marginLeft = 'var(--ui-spacing-xs)'; document.body.append(d); const v = parseFloat(getComputedStyle(d).marginLeft); d.remove(); return v; });
      for (const k of [2, 3]) {
        const li = `#g-crumbs li:nth-child(${k})`;
        const margin = await q.evaluate(li => parseFloat(getComputedStyle(document.querySelector(li), '::before').marginInlineEnd), li);
        const kept = await textFrom(li), none = await withSheet(q, `${li}::before { margin-inline: 0 !important; }`, () => textFrom(li));
        if (!(xs > 0) || Math.abs(margin - xs) > 1 / 64 || Math.abs(kept - none - xs) > 0.5) failed.push(`${cell}:crumbs ${k}:the step starts ${kept - none}px further for its mark's margin ${margin}, the xs step ${xs} wanted`);
      }
      const marks = await q.evaluate(() => { const d = document.createElement('div'); d.style.color = 'var(--ui-text-muted)'; document.body.append(d); const muted = getComputedStyle(d).color; d.remove();
        return { muted, firsts: [...document.querySelectorAll('.ui-crumbs li:first-child')].map(li => getComputedStyle(li, '::before').content),
          inks: [...document.querySelectorAll('.ui-crumbs li + li')].map(li => getComputedStyle(li, '::before').color) }; });
      seen[cell] = marks;
      if (marks.firsts.some(c => c !== 'none')) failed.push(`${cell}:a mark before the first step ${marks.firsts}`);
      if (marks.inks.some(c => c !== marks.muted)) failed.push(`${cell}:mark ink ${marks.inks}`);
      // The documented door: a host's own sheet, one class, on .ui-crumbs.
      const door = await withSheet(q, '.ui-crumbs { --ui-crumbs-divider: "•"; }', async () => ({ dot: await ab('g-crumbs', 2, '•', '/'), arrow: await ab('g-crumbs-arrow', 2, '›', '•') }));
      if (door.dot) failed.push(`${cell}:a host's .ui-crumbs rule:${door.dot}`);
      if (door.arrow) failed.push(`${cell}:the arrow list under the host's rule:${door.arrow}`);
      if (engine === 'chromium' && dir === 'ltr') {
        const names = await axNames(q, '#g-crumbs');
        const texts = names.filter(([r]) => r === 'StaticText').map(([, n]) => n);
        const control = await withSheet(q, '#g-crumbs li + li::before { content: "/" !important; }', () => axNames(q, '#g-crumbs'));
        seen.ax = { texts, control: control.filter(([r]) => r === 'StaticText').map(([, n]) => n) };
        if (texts.join('|') !== 'Home|Navigation|Here' || names.some(([, n]) => /[/›]/.test(n))) failed.push(`ax ${JSON.stringify(seen.ax)}`);
        if (!control.some(([r, n]) => r === 'StaticText' && n.includes('/'))) failed.push(`ax control: a heard divider did not show ${JSON.stringify(seen.ax.control)}`);
      }
      if (errs.length) failed.push(`${cell}:errors ${errs}`);
      await q.close();
    }
    return { seen, failed };
  }, s => s.failed.length === 0);
  await check('scrollspy: the section in view is aria-current=location', async () => {
    await p.evaluate(() => document.getElementById('cards').scrollIntoView({ block: 'start' }));
    // The observer reports on a rendering frame, which can stall for seconds: waited on the mark,
    // 5 s a hang guard, and the marks then held exact.
    await p.waitForFunction(() => document.querySelector('.ui-scrollspy [aria-current]')?.getAttribute('href') === '#cards', null, { timeout: 5000, polling: 50 }).catch(() => {});
    await p.waitForTimeout(100);
    return await p.evaluate(() => [...document.querySelectorAll('.ui-scrollspy [aria-current]')].map(a => a.getAttribute('href') + '=' + a.getAttribute('aria-current')));
  }, s => s.length === 1 && s[0] === '#cards=location');
  // The older floor's premise: closedby is gone there, so the script's stand-in is what ran;
  // Chromium has it natively (WebKit 26.0 does not, measured), the control that the deletion is the mode's.
  const closedBy = await p.evaluate(() => 'closedBy' in HTMLDialogElement.prototype);
  r['forced: closedby deleted in the older floor, native elsewhere in Chromium'] = { pass: mode === 'older-floor' ? !closedBy : engine !== 'chromium' || closedBy, seen: closedBy };
  const csp = await p.evaluate(() => window.__csp);
  r['no CSP violation, no script error'] = { pass: csp.length === 0 && errors.length === 0, seen: { csp, errors } };
  // The navbar, on pages of its own so the gallery's page above stays where its checks left it.
  // Level is within one layout unit, 1/64px: Chromium rounds a text input's inner box apart
  // from its neighbours' by exactly that at the large size (62.765625 against 62.78125).
  const level = (a, b) => Math.abs(a - b) <= 1 / 64;
  // fit() runs a frame after a resize, and a headless frame can stall: wait for frames, not for a fixed time.
  const frames = (q) => q.evaluate(() => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(() => requestAnimationFrame(r)))));
  const pageAt = async (width, path, own = false) => {
    const q = await fresh(own); await q.setViewportSize({ width, height: 740 });
    const errs = []; q.on('pageerror', e => errs.push(String(e)));
    await q.goto(new URL(path, url).href); return [q, errs];
  };
  // The pause WCAG 2.2.2 asks for. By the keyboard: a click would leave the pointer on the
  // carousel, whose hover holds the advance by itself and would empty the stopped window below.
  // The focus is given apart from the press, since focus anywhere else in a carousel stops it:
  // the button must be the exception, or pressing it would stop and then restart the rotation.
  await check('carousel: its rotate button, focused then pressed, stops the advance for a whole interval; pressed again, restarts it', async () => {
    const [q, errs] = await pageAt(1024, '/');
    const c = q.locator('section.ui-carousel[aria-label=Featured]'), button = c.locator('.ui-carousel__rotate');
    await c.scrollIntoViewIfNeeded(); await q.mouse.move(5, 5);
    const state = () => c.evaluate(el => ({ rotating: el.hasAttribute('data-ui-rotating'), live: el.querySelector('.ui-carousel__viewport').getAttribute('aria-live'),
      label: el.querySelector('.ui-carousel__rotate').innerText.trim(), index: [...el.querySelectorAll('.ui-carousel__indicator')].findIndex(b => b.hasAttribute('aria-current')),
      active: document.activeElement === el.querySelector('.ui-carousel__rotate'), lang: document.documentElement.lang }));
    const witness = { shown: await c.locator('.ui-carousel__controls').isVisible(), hover: await c.evaluate(el => el.matches(':hover')),
      motion: await q.evaluate(() => matchMedia('(prefers-reduced-motion: reduce)').matches), ...(await state()) };
    await button.evaluate(b => b.focus({ preventScroll: true }));
    const afterFocus = await state();
    await q.keyboard.press('Enter');
    const pressed = await state();
    // Any window as long as the interval holds one of its ticks; 600 ms is margin for the timer.
    await q.waitForTimeout(5600);
    const stopped = { ...(await state()), indexBefore: pressed.index };
    await q.keyboard.press('Enter');
    const resumed = await state();
    const advanced = await c.evaluate((el, from) => new Promise(done => { const t0 = performance.now();
      const timer = setInterval(() => { const i = [...el.querySelectorAll('.ui-carousel__indicator')].findIndex(b => b.hasAttribute('aria-current'));
        if (i !== from) { clearInterval(timer); done(true); } else if (performance.now() - t0 > 5600) { clearInterval(timer); done(false); } }, 100); }), resumed.index);
    await q.close();
    return { witness, afterFocus, stopped, restarted: { ...resumed, advanced }, errs };
  }, s => { // The kit's own words, in the page's language: the browser's locale picks it.
    const [stop, start] = { en: ['Stop automatic slide show', 'Start automatic slide show'], es: ['Detener el pase automático', 'Iniciar el pase automático'] }[s.witness.lang] || [];
    return !!stop && s.witness.shown && !s.witness.hover && !s.witness.motion && s.witness.rotating && s.witness.live === 'off' && s.witness.label === stop
        && s.afterFocus.active && s.afterFocus.rotating && s.afterFocus.live === 'off'
        && !s.stopped.rotating && s.stopped.live === 'polite' && s.stopped.label === start && s.stopped.index === s.stopped.indexBefore
        && s.restarted.rotating && s.restarted.live === 'off' && s.restarted.label === stop && s.restarted.advanced && s.errs.length === 0; });
  await check('radio group: inline at 320px, its radios wrap inside the group, a row apart by the kit\'s gap', async () => {
    const [q, errs] = await pageAt(320, '/'); const s = radioVerdict(await radioRows(q), false); await q.close();
    if (errs.length) s.failed.push('errors'); return s;
  }, s => s.failed.length === 0);
  // N3d: WebKit lays a native select out at a height of its own, padding ignored (measured 23px
  // beside 38px inputs and buttons): a select of one value draws its own arrow instead. Chromium
  // honoured the padding either way, so this check's signal is WebKit's.
  await check('select: level with an input and a button; a floating one as tall as a floating input, its label up and clear of its value', async () => {
    const s = await p.evaluate(() => {
      const h = (el) => el.getBoundingClientRect().height, $ = (q) => document.querySelector(q);
      const fsel = $('#fsel'), flab = $('#fsel + .ui-field__label'), ilab = $('#float + .ui-field__label'), cs = getComputedStyle(fsel);
      const text = (el) => { const r = document.createRange(); r.selectNodeContents(el.firstChild); return r.getBoundingClientRect(); };
      const probe = document.createElement('span'); probe.style.setProperty('font-size', 'var(--ui-font-size-xs)'); document.body.append(probe);
      const xs = getComputedStyle(probe).fontSize; probe.remove();
      return { value: fsel.value, shown: fsel.selectedOptions[0].text, focused: document.activeElement === fsel,
        appearance: ['#kind', '#tags', '#fsellist'].map(q => getComputedStyle($(q)).appearance),
        level: [h($('#kind')), h($('#name')), h([...document.querySelectorAll('.ui-input-group .ui-btn')].find(b => b.textContent === 'Go'))],
        sized: [h($('#fselsm')), h($('#small')), h($('#fsellg')), h($('#large'))],
        floating: [h(fsel), h($('#float'))], xs, labelSize: getComputedStyle(flab).fontSize, restingSize: getComputedStyle(ilab).fontSize,
        labelBottom: text(flab).bottom - fsel.getBoundingClientRect().top };
    });
    // Where the value is drawn, read from pixels with the label hidden: what is in question is
    // whether the engine honours the padding, so the padding cannot be the measure. On a page of
    // its own: an element screenshot injects a style WebKit's CSP refuses.
    const q = await fresh(); await q.goto(url);
    const el = q.locator('#fsel'); await el.scrollIntoViewIfNeeded();
    const ink = await el.evaluate(e => { e.nextElementSibling.style.setProperty('visibility', 'hidden');
      const rgb = (c) => c.match(/[\d.]+/g).slice(0, 3).map(Number), cs = getComputedStyle(e); return [rgb(cs.color), rgb(cs.backgroundColor)]; });
    const img = pixels(await el.screenshot()); await q.close();
    const d = (a, b) => a.reduce((t, v, i) => t + (v - b[i]) ** 2, 0), glyphRows = [];
    // Columns clear of the edges and of the 32px the arrow owns; rows clear of the border.
    for (let y = 3; y < img.h - 3; y++) for (let x = 6; x < img.w - 36; x++) {
      const c = img.at(x, y).split(',').map(Number); if (d(c, ink[0]) < d(c, ink[1])) { glyphRows.push(y); break; } }
    s.glyphTop = glyphRows[0]; s.glyphRows = glyphRows.length;
    const failed = [];
    // Witnesses: the value is there to be covered, nothing focused floats the label, the two
    // label sizes differ (else "up" says nothing), the lists keep their native look.
    if (s.value !== 'b' || s.shown !== 'Beta') failed.push('value');
    if (s.focused) failed.push('focused');
    if (s.restingSize === s.xs) failed.push('restingSize');
    if (s.appearance[0] !== 'none' || s.appearance[1] === 'none' || s.appearance[2] === 'none') failed.push('appearance');
    if (s.level[1] !== 38 || s.level[2] !== 38) failed.push('inputAndButton');
    if (!(s.glyphRows >= 6)) failed.push('glyphsSeen');
    // Layout.
    if (s.level[0] !== s.level[1]) failed.push('level');
    // Each size level with the input of that size: the size's padding reaches the select too,
    // which WebKit's native layout ignored. The sizes differ from the default, else level says
    // nothing.
    if (!(level(s.sized[0], s.sized[1]) && s.sized[1] < s.level[1])) failed.push('smallLevel');
    if (!(level(s.sized[2], s.sized[3]) && s.sized[3] > s.level[1])) failed.push('largeLevel');
    if (s.floating[0] !== s.floating[1]) failed.push('floatingHeight');
    if (s.labelSize !== s.xs) failed.push('labelUp');
    if (!(s.labelBottom <= s.glyphTop)) failed.push('labelClear');
    return { ...s, failed };
  }, s => s.failed.length === 0);
  await check('select: its arrow points down at its inline end — the start under rtl — in its own ink in every state, never tiled; a list draws none, and forced colours bring the native one back (Chromium)', async () => {
    // On a page of its own: an element screenshot injects a style WebKit's CSP refuses.
    const q = await fresh(); await q.goto(url);
    const arrow = async (sel) => {
      const el = q.locator(sel); await el.scrollIntoViewIfNeeded();
      const m = await el.evaluate(e => { const cs = getComputedStyle(e), r = e.getBoundingClientRect();
        const rgb = (c) => c.match(/[\d.]+/g).slice(0, 3).map(Number);
        return { ink: rgb(cs.color), ground: rgb(cs.backgroundColor), w: Math.round(r.width), rtl: e.matches(':dir(rtl)'), disabled: e.disabled,
          pad: [cs.paddingInlineEnd, cs.paddingLeft, cs.paddingRight] }; });
      const img = pixels(await el.screenshot()), d = (a, b) => a.reduce((s, v, i) => s + (v - b[i]) ** 2, 0);
      // Inked or not by the nearer of the select's own two colours, the arrow's diagonals being
      // antialiased. Scanned: 4 to 32px from the end edge, the arrow's end inside the padding no
      // text enters, and rows 4px clear of the edges — the screenshot's rounded corners and the
      // extra row it rounds up to are the page's, not the select's.
      const xs = [...Array(29).keys()].map(i => m.rtl ? 4 + i : img.w - 5 - i);
      const rows = [];
      let exact = 0;
      for (let y = 4; y < img.h - 4; y++) { const ink = xs.filter(x => { const c = img.at(x, y).split(',').map(Number); if (d(c, m.ink) <= 3 * 6 ** 2) exact++; return d(c, m.ink) < d(c, m.ground); }); if (ink.length) rows.push([y, ink]); }
      const cols = rows.flatMap(([, ink]) => ink);
      return { ...m, h: img.h, iw: img.w, rows: rows.length, exact, top: rows[0]?.[1].length, bottom: rows.at(-1)?.[1].length,
        from: Math.min(...cols), to: Math.max(...cols), middle: rows.length ? (rows[0][0] + rows.at(-1)[0]) / 2 : null };
    };
    const out = { kind: await arrow('#kind'), fsel: await arrow('#fsel'), off: await arrow('#fseloff'), rtl: await arrow('#fselrtl') };
    out.lists = await q.evaluate(() => ['#tags', '#fsellist'].map(s => getComputedStyle(document.querySelector(s)).backgroundImage));
    if (engine === 'chromium') { await q.emulateMedia({ forcedColors: 'active' });
      out.forced = await q.evaluate(() => { const cs = getComputedStyle(document.querySelector('#kind'));
        return [matchMedia('(forced-colors: active)').matches, cs.appearance, cs.backgroundImage]; }); }
    await q.close();
    const failed = [];
    for (const [k, a] of Object.entries({ kind: out.kind, fsel: out.fsel, off: out.off, rtl: out.rtl })) {
      // Witnesses: two colours to tell apart, the state each claims to be.
      if (a.ink.join() === a.ground.join()) failed.push(k + ':colours');
      if ((k === 'off') !== a.disabled || (k === 'rtl') !== a.rtl) failed.push(k + ':state');
      // The arrow: rows of ink, wide at the top and a point below, centred on the control, inside
      // the 11–23px from its end edge the two halves fill, and the text kept clear by 32px.
      if (!(a.rows >= 3 && a.top >= 8 && a.bottom <= 3)) failed.push(k + ':shape');
      // Nearer the ink than the ground says nothing about which ink: the arrow's solid core is
      // the state's own colour, within 6 a channel.
      if (!(a.exact >= 3)) failed.push(k + ':ink');
      if (Math.abs(a.middle - a.h / 2) > 2) failed.push(k + ':centred');
      const [lo, hi] = a.rtl ? [a.from, a.to] : [a.iw - 1 - a.to, a.iw - 1 - a.from];
      if (!(lo >= 10 && hi <= 23)) failed.push(k + ':place');
      if (a.pad[0] !== '32px' || a.pad[a.rtl ? 1 : 2] !== '32px') failed.push(k + ':room');
    }
    if (out.lists.some(i => i !== 'none')) failed.push('lists');
    if (engine === 'chromium' && !(out.forced[0] && out.forced[1] === 'auto')) failed.push('forced');
    // The premise: under forced colours the gradient is gone, so without the native arrow none.
    if (engine === 'chromium' && !/^none(, none)*$/.test(out.forced[2])) failed.push('forcedGradient');
    return { ...out, failed };
  }, s => s.failed.length === 0);
  // N3e: an input-group of several controls and parts, and a sized one.
  await check('input-group: two controls share its width, every edge between its five parts joined, square inside and round outside — mirrored under rtl — as tall as an input; at 320px they still fit the column', async () => {
    const s = await p.evaluate(() => {
      const g = document.getElementById('g-two'), kids = [...g.children], inputs = kids.filter(k => k.matches('.ui-input'));
      const rad = (e) => { const c = getComputedStyle(e); return [c.borderStartStartRadius, c.borderEndStartRadius, c.borderStartEndRadius, c.borderEndEndRadius]; };
      // What the two would take unshared: their own width, flex set aside for the reading.
      const set = (v) => inputs.forEach(i => { for (const p of ['flex', 'inline-size']) v ? i.style.setProperty(p, v[p]) : i.style.removeProperty(p); });
      set({ flex: 'none', 'inline-size': 'auto' }); const own = inputs.map(i => i.getBoundingClientRect().width); set(null);
      const r = kids.map(k => k.getBoundingClientRect());
      const rk = [...document.getElementById('g-rtl').children], rr = rk.map(k => k.getBoundingClientRect());
      const rtl = { dir: getComputedStyle(rk[0]).direction, n: rk.length, lefts: rr.map(x => x.left), rights: rr.map(x => x.right),
        physical: rk.map(k => { const c = getComputedStyle(k); return [[c.borderTopLeftRadius, c.borderBottomLeftRadius], [c.borderTopRightRadius, c.borderBottomRightRadius]]; }) };
      return { rtl, n: kids.length, inputs: inputs.length, inner: g.clientWidth, own, widths: r.map(x => x.width), lefts: r.map(x => x.left), rights: r.map(x => x.right),
        heights: r.map(x => x.height), radii: kids.map(rad), nameRadius: rad(document.getElementById('name'))[0], tall: document.getElementById('name').getBoundingClientRect().height, order: kids.map(k => k.textContent || k.getAttribute('aria-label')) };
    });
    const failed = [], zero = (rs) => rs.every(x => x === '0px'), none = (rs) => rs.every(x => x !== '0px');
    // Witnesses: the group as the gallery draws it, radii there to square, room left to share.
    if (!(s.n === 5 && s.inputs === 2 && s.order.join('|') === 'Name|First name|Last name|@|Add')) failed.push('groupFound');
    if (s.nameRadius === '0px') failed.push('radiusIsReal');
    if (!(s.inner > s.widths[0] + s.own[0] + s.own[1] + s.widths[3] + s.widths[4])) failed.push('roomToShare');
    // The two controls take the room left, alike; the five fill the group, each 1px over the one before.
    if (Math.abs(s.widths[1] - s.widths[2]) > 0.5 || !(s.widths[1] > s.own[0])) failed.push('shared');
    if (Math.abs(s.widths.reduce((a, b) => a + b, 0) - 4 - s.inner) > 0.5) failed.push('filled');
    if (![1, 2, 3, 4].every(i => Math.abs(s.lefts[i] - (s.rights[i - 1] - 1)) < 0.01)) failed.push('joined');
    if (!(none(s.radii[0].slice(0, 2)) && zero(s.radii[0].slice(2)) && [1, 2, 3].every(i => zero(s.radii[i])) && zero(s.radii[4].slice(0, 2)) && none(s.radii[4].slice(2)))) failed.push('radii');
    if (!s.heights.every(h => h === s.tall)) failed.push('height');
    // Under rtl the parts run right to left, each 1px over the one before it, round on the outside:
    // the first's right corners, the last's left ones.
    if (!(s.rtl.dir === 'rtl' && s.rtl.n === 3)) failed.push('rtlFound');
    if (![1, 2].every(i => Math.abs(s.rtl.rights[i] - (s.rtl.lefts[i - 1] + 1)) < 0.01)) failed.push('rtlJoined');
    // Each side's two corners, top and bottom: [left, right].
    const sq = (side) => side.every(x => x === '0px'), rd = (side) => side.every(x => x !== '0px'), [f, m, l] = s.rtl.physical;
    if (!(sq(f[0]) && rd(f[1]) && sq(m[0]) && sq(m[1]) && rd(l[0]) && sq(l[1]))) failed.push('rtlRadii');
    // At 320px the two still fit the page's column: their own widths would push it wider.
    const [q, errs] = await pageAt(320, '/');
    s.narrow = await q.evaluate(() => { const g = document.getElementById('g-two'), m = g.parentElement.getBoundingClientRect();
      return { scroll: document.documentElement.scrollWidth, right: g.getBoundingClientRect().right, column: m.right }; });
    await q.close();
    if (!(s.narrow.scroll <= 320 && s.narrow.right <= s.narrow.column) || errs.length) failed.push('narrow');
    return { ...s, failed };
  }, s => s.failed.length === 0);
  await check('input-group: a sized one sizes its every part — text, control, button — as the control and the button of that size outside a group, keeps a select\'s arrow room, and stands as tall as that control', async () => {
    const s = await p.evaluate(() => {
      const $ = (q) => document.querySelector(q), cs = (e) => getComputedStyle(e);
      const box = (e) => { const c = cs(e); return [c.fontSize, c.lineHeight, c.paddingBlockStart, c.paddingBlockEnd, c.paddingInlineStart]; };
      const alone = (t) => [...document.querySelectorAll('.ui-btn')].find(b => b.textContent === t && !b.closest('.ui-input-group'));
      const groups = { sm: [$('#gsm').parentElement, $('#g-sm'), $('#gselsm').parentElement], lg: [$('#g-lg')] };
      const ref = { sm: { input: $('#small'), button: alone('sm') }, lg: { input: $('#large'), button: alone('lg') } };
      const out = { fonts: [$('#small'), $('#name'), $('#large')].map(e => cs(e).fontSize), found: {}, parts: {}, arrowRoom: cs($('#gselsm')).paddingInlineEnd };
      for (const [k, gs] of Object.entries(groups)) {
        out.found[k] = gs.map(g => [g.className, g.children.length]);
        out.parts[k] = gs.flatMap(g => [...g.children].map(c => {
          const kind = c.matches('.ui-btn') ? 'button' : c.matches('.ui-input') ? 'input' : 'text';
          return { kind, box: box(c), want: box(ref[k][kind === 'button' ? 'button' : 'input']), h: c.getBoundingClientRect().height,
            tall: ref[k].input.getBoundingClientRect().height, gh: g.getBoundingClientRect().height };
        }));
      }
      return out;
    });
    const failed = [];
    // Witnesses: three sizes to tell apart, and the groups as drawn — a field's, with its two texts, and two of the group's own.
    if (new Set(s.fonts).size !== 3) failed.push('sizesDiffer');
    const want = { sm: [['ui-input-group ui-input-group--sm', 4], ['ui-input-group ui-input-group--sm', 2], ['ui-input-group ui-input-group--sm', 2]], lg: [['ui-input-group ui-input-group--lg', 3]] };
    for (const k of ['sm', 'lg']) {
      if (JSON.stringify(s.found[k]) !== JSON.stringify(want[k])) failed.push(k + ':found');
      for (const kind of ['text', 'input', 'button'])
        if (s.parts[k].filter(x => x.kind === kind).some(x => x.box.join() !== x.want.join())) failed.push(k + ':' + kind);
      if (!['text', 'input', 'button'].every(kind => s.parts[k].some(x => x.kind === kind))) failed.push(k + ':kinds');
      if (!s.parts[k].every(x => level(x.h, x.tall) && level(x.gh, x.tall))) failed.push(k + ':height');
    }
    // A select in a sized group keeps the room its own arrow is drawn in.
    if (s.arrowRoom !== '32px') failed.push('selectArrowRoom');
    return { ...s, failed };
  }, s => s.failed.length === 0);
  // N3f: the kit draws the checkbox and the radio, as it draws the switch. Read from pixels at
  // four device pixels to one, against tokens resolved apart from the kit's rules.
  const checkPage = async (tokens = {}, opts = {}) => {
    const q = await fresh(true, { deviceScaleFactor: 4, ...opts }); const errs = []; q.on('pageerror', e => errs.push(String(e)));
    await q.goto(url); await q.mouse.move(0, 0);
    await q.evaluate((tokens) => { for (const [t, v] of Object.entries(tokens)) document.documentElement.style.setProperty('--ui-' + t, v); }, tokens);
    const tok = await q.evaluate(() => {
      const probe = (v) => { const d = document.createElement('div'); d.style.setProperty('color', `var(${v})`); document.body.append(d);
        const c = getComputedStyle(d).color.match(/[\d.]+/g).slice(0, 3).map(Number); d.remove(); return c; };
      return Object.fromEntries(['surface', 'primary', 'primary-border', 'on-primary', 'border-strong', 'danger', 'danger-border', 'on-danger', 'danger-ink']
        .map(t => [t, probe('--ui-' + t)]));
    });
    return [q, errs, tok];
  };
  const cdist = (a, b) => a.reduce((t, v, i) => t + (v - b[i]) ** 2, 0), closeTo = (c, t) => cdist(c, t) <= 3 * 6 ** 2;
  // An element's image, and the pixels of its interior near a colour: the edge is the outer
  // 4 device pixels (its 1px border), so the interior starts 5 in.
  // An element's image, and where in it the box lies: an element screenshot is a fraction
  // larger than the box and offset by it, so the box is found as what differs from the page's
  // ground in its corner, outside every rounded edge. The edge is the box's outer 4 device
  // pixels (its 1px border), so the interior starts 5 in, and an edge is read 2 in.
  const shotOf = async (q, sel) => { const el = q.locator(sel); await el.scrollIntoViewIfNeeded();
    // At rest: a knob moved a moment ago is still travelling, and its end is what is asserted.
    const img = pixels(await el.screenshot({ animations: 'disabled' })), g = pxAt(img, 0, 0); let x0 = img.w, x1 = -1, y0 = img.h, y1 = -1;
    for (let y = 0; y < img.h; y++) for (let x = 0; x < img.w; x++) if (cdist(pxAt(img, x, y), g) > 3 * 6 ** 2) { x0 = Math.min(x0, x); x1 = Math.max(x1, x); y0 = Math.min(y0, y); y1 = Math.max(y1, y); }
    return { ...img, x0, x1, y0, y1, cx: (x0 + x1 + 1) / 2, cy: (y0 + y1 + 1) / 2, page: g }; };
  const pxAt = (img, x, y) => img.at(Math.round(x), Math.round(y)).split(',').map(Number);
  const markOf = (img, colour) => { const out = [];
    for (let y = img.y0 + 5; y <= img.y1 - 5; y++) for (let x = img.x0 + 5; x <= img.x1 - 5; x++) if (closeTo(pxAt(img, x, y), colour)) out.push([x, y]); return out; };
  const edgeMids = (img) => [pxAt(img, img.cx, img.y0 + 2), pxAt(img, img.cx, img.y1 - 2), pxAt(img, img.x0 + 2, img.cy), pxAt(img, img.x1 - 2, img.cy)];
  const groundOf = (img) => pxAt(img, img.x0 + 6, img.cy);
  // What differs from the most common colour among some cells: a mark on its ground, wherever
  // the ground's colour comes from.
  const oddOf = (cells) => { const tally = {}; cells.forEach(([, , c]) => { tally[c] = (tally[c] || 0) + 1; });
    const g = Object.entries(tally).sort((a, b) => b[1] - a[1])[0][0].split(',').map(Number);
    return cells.filter(([, , c]) => cdist(c.split(',').map(Number), g) > 3 * 40 ** 2); };
  // A box's cells 6 device pixels clear of its edge, as if its ends were round: a disc in a
  // check's box, a pill in a switch's track. Every mark and the knob fit inside it.
  const insideOf = (i) => { const r = Math.min(i.x1 - i.x0 + 1, i.y1 - i.y0 + 1) / 2, out = [], clamp = (v, a, b) => Math.min(Math.max(v, a), b);
    for (let y = i.y0; y <= i.y1; y++) for (let x = i.x0; x <= i.x1; x++) {
      const dx = x + 0.5 - clamp(x + 0.5, i.x0 + r, i.x1 + 1 - r), dy = y + 0.5 - clamp(y + 0.5, i.y0 + r, i.y1 + 1 - r);
      if (dx * dx + dy * dy <= (r - 6) ** 2) out.push([x, y, i.at(x, y)]); }
    return out; };
  await check('check: the kit draws its mark — a check, the same under rtl; a bar when indeterminate, ticked or not, and nothing new on a switch; a radio round, its dot too — each box\'s middle level with its label\'s capitals, none moves its box off its label\'s line, disabled is faded, and forced colours keep the switch\'s knob (Chromium)', async () => {
    const [q, errs, tok] = await checkPage(); const s = {}; const failed = [];
    try {
      await q.evaluate(() => { document.getElementById('agreeoff').indeterminate = true; });
      s.indeterminate = await q.evaluate(() => { const e = document.getElementById('agreeoff'); return e.indeterminate && e.matches(':indeterminate'); });
      s.line = await q.evaluate(() => ['agree', 'agreeoff', 'agreereq'].map(id => { const e = document.getElementById(id);
        return e.getBoundingClientRect().top - e.nextElementSibling.getBoundingClientRect().top; })
        .concat(['size-0', 'size-1'].map(id => { const e = document.getElementById(id); return e.getBoundingClientRect().top - e.parentElement.getBoundingClientRect().top; })));
      // Each box's middle against its label's capitals': the baseline read off an empty inline
      // block, the capital's height off a canvas in the label's font, both apart from the kit.
      s.capMiddle = await q.evaluate(() => ['agree', 'wifi', 'size-1', 'plan-0', 'agreertl'].map(id => {
        const e = document.getElementById(id), l = e.nextElementSibling?.tagName === 'LABEL' ? e.nextElementSibling : e.parentElement;
        const probe = document.createElement('span'); probe.style.cssText = 'display:inline-block;width:0;height:0'; l.prepend(probe);
        const base = probe.getBoundingClientRect().bottom; probe.remove();
        const cs = getComputedStyle(l), ctx = document.createElement('canvas').getContext('2d'); ctx.font = `${cs.fontWeight} ${cs.fontSize} ${cs.fontFamily}`;
        const cap = ctx.measureText('H').actualBoundingBoxAscent, r = e.getBoundingClientRect();
        return { id, cap, off: (r.top + r.bottom) / 2 - (base - cap / 2) }; }));
      const img = { agree: await shotOf(q, '#agree'), rtl: await shotOf(q, '#agreertl'), bar: await shotOf(q, '#agreeoff'), dot: await shotOf(q, '#size-1'),
        none: await shotOf(q, '#size-0'), off: await shotOf(q, '#agreeoffd') };
      s.scale = [img.agree.x1 - img.agree.x0 + 1, img.agree.y1 - img.agree.y0 + 1];
      const shape = (pts, i) => { const ys = pts.map(p => p[1]), lo = Math.max(...ys), hi = Math.min(...ys), mean = (y) => { const r = pts.filter(p => p[1] === y); return r.reduce((t, p) => t + p[0], 0) / r.length; };
        return { n: pts.length, vertex: mean(lo) - i.cx, top: mean(hi) - i.cx, rows: lo - hi + 1, box: [i.x1 - i.x0 + 1, i.y1 - i.y0 + 1],
          cx: pts.reduce((t, p) => t + p[0], 0) / pts.length - i.cx, cy: pts.reduce((t, p) => t + p[1], 0) / pts.length - i.cy,
          wide: Math.max(...pts.map(p => p[0])) - Math.min(...pts.map(p => p[0])) + 1 }; };
      const marked = (i) => shape(markOf(i, tok['on-primary']), i);
      s.check = marked(img.agree); s.rtl = marked(img.rtl); s.bar = marked(img.bar); s.dot = marked(img.dot);
      s.none = markOf(img.none, tok['on-primary']).length;
      // A radio is round, its dot too: the box's corner is the page's, and a disc fills less of
      // the square around it than a square does.
      // The area its edge encloses: on each row, from its first pixel apart from the page to its
      // last — its ground may be too near the page's to tell apart, its edge is not.
      { const i = img.none; let n = 0;
        for (let y = i.y0; y <= i.y1; y++) { let a = -1, b = -1;
          for (let x = i.x0; x <= i.x1; x++) if (cdist(pxAt(i, x, y), i.page) > 3 * 6 ** 2) { if (a < 0) a = x; b = x; }
          if (a >= 0) n += b - a + 1; }
        s.radioFill = n / ((i.x1 - i.x0 + 1) * (i.y1 - i.y0 + 1)); }
      // A radio whose group has none checked matches :indeterminate, and draws nothing.
      s.emptyGroup = { set: await q.evaluate(() => document.getElementById('plan-0').matches(':indeterminate')), odd: oddOf(insideOf(await shotOf(q, '#plan-0'))).length };
      // Ticked and indeterminate, a box shows the bar, as a native one does. A switch has no
      // third state: it is drawn as it is ticked or not, and what :checked says of a ticked
      // indeterminate one is the engine's (true in WebKit, false in Chromium, measured).
      const wifi = q.locator('#wifi'), still = () => wifi.screenshot({ animations: 'disabled' }), setWifi = (c, i) => q.evaluate(([c, i]) => { const e = document.getElementById('wifi'); e.checked = c; e.indeterminate = i; }, [c, i]);
      const ticked = await still(); await setWifi(false, false); const unticked = await still(); await setWifi(true, true);
      await q.evaluate(() => { document.getElementById('agree').indeterminate = true; document.getElementById('agreertl').indeterminate = true; });
      s.bothSet = await q.evaluate(() => ['agree', 'agreertl', 'wifi'].every(id => { const e = document.getElementById(id); return e.checked && e.matches(':indeterminate'); }));
      s.both = marked(await shotOf(q, '#agree')); s.bothRtl = marked(await shotOf(q, '#agreertl'));
      s.switchChecked = await q.evaluate(() => document.getElementById('wifi').matches(':checked'));
      s.switchAsState = (await still()).equals(s.switchChecked ? ticked : unticked);
      s.switchStatesDiffer = !ticked.equals(unticked);
      await setWifi(true, false); await q.evaluate(() => { document.getElementById('agree').indeterminate = false; document.getElementById('agreertl').indeterminate = false; });
      // The faded one's ground, between the checked one's and the page's behind it.
      s.grounds = { checked: groundOf(img.agree), faded: groundOf(img.off), page: img.off.page };
      if (engine === 'chromium') {
        await q.emulateMedia({ forcedColors: 'active' });
        s.forcedActive = await q.evaluate(() => matchMedia('(forced-colors: active)').matches);
        // Inside the track's ring, what differs from its ground is the knob: there, and at the end.
        const knobOf = async () => { const k = await shotOf(q, '#wifi'), knob = oddOf(insideOf(k));
          return { n: knob.length, cx: knob.reduce((t, p) => t + p[0], 0) / (knob.length || 1) - k.cx }; };
        s.knob = await knobOf(); await setWifi(false, false); s.knobOff = await knobOf(); await setWifi(true, false);
        // Each mark, in whatever ink the system gives it, apart from its box's ground; an empty box has none.
        s.forcedMark = {};
        for (const [name, sel] of [['check', '#agree'], ['bar', '#agreeoff'], ['dot', '#size-1'], ['box', '#agreereq'], ['radio', '#size-0'], ['emptyGroup', '#plan-0']])
          s.forcedMark[name] = oddOf(insideOf(await shotOf(q, sel))).length;
      }
      s.errs = errs;
    } finally { await q.close(); }
    // Witnesses: four device pixels to one, a mark to read in each, the bar set, two grounds apart.
    if (s.scale.join() !== '64,64') failed.push('scale');
    if (!s.indeterminate) failed.push('indeterminateSet');
    for (const k of ['check', 'rtl', 'bar', 'dot']) if (!(s[k].n >= 20)) failed.push('marked:' + k);
    if (cdist(tok.surface, tok['on-primary']) <= 3 * 6 ** 2) failed.push('distinct:surface');
    // A check: its vertex below and left of the middle, its long arm up to the right — under rtl
    // too. The long arm is 8 device pixels by 32, turned 45°, so its top lies 32·sin 45° ≈ 22.6
    // right of the vertex; a hook on the short arm, 16, would put it ≈ 11.3 there. 17 is between.
    // Its long arm alone, 32 by 8 at 2px, is 256 pixels: a thinner stroke has fewer than that.
    const isCheck = (m) => m.vertex < -2 && m.top > 2 && m.top - m.vertex >= 17 && m.n >= 256;
    if (!isCheck(s.check)) failed.push('checkShape');
    if (!(isCheck(s.rtl) && Math.abs(s.rtl.vertex - s.check.vertex) <= 2 && Math.abs(s.rtl.top - s.check.top) <= 2)) failed.push('rtlShape');
    // A bar: 0.5rem by 2px, so 32 device columns and 8 rows, a row of antialiasing either way, centred.
    const isBar = (m) => m.rows >= 7 && m.rows <= 9 && Math.abs(m.wide - 32) <= 1 && Math.abs(m.cx) <= 2 && Math.abs(m.cy) <= 2;
    if (!isBar(s.bar)) failed.push('bar');
    if (!s.bothSet) failed.push('bothSet');
    if (!isBar(s.both) || !isBar(s.bothRtl)) failed.push('checkedIndeterminate');
    if (!(s.emptyGroup.set && s.emptyGroup.odd === 0)) failed.push('emptyGroup');
    if (!s.switchStatesDiffer) failed.push('switchStatesDiffer');
    if (!s.switchAsState) failed.push('switchIndeterminate');
    if (!(Math.abs(s.dot.wide - s.dot.rows) <= 4 && Math.abs(s.dot.cx) <= 2 && Math.abs(s.dot.cy) <= 2) || s.none !== 0) failed.push('dot');
    // A disc fills π/4 ≈ 0.79 of its square, a square all of it; a box squared at the kit's
    // next radius, 6px of 16, fills 1 − (1 − π/4)·(24/64)² ≈ 0.88. 0.83 is between.
    if (!(s.dot.n / (s.dot.rows * s.dot.wide) < 0.9 && s.radioFill < 0.83)) failed.push('radioRound');
    // Its middle is its label's capitals' middle, within half a pixel: a box on the baseline is
    // 2.4px high, one lowered by the control's own font instead of the label's is 1 to 1.8px off.
    if (!s.capMiddle.every(m => m.cap > 8)) failed.push('capMeasured');
    if (!s.capMiddle.every(m => Math.abs(m.off) <= 0.5)) failed.push('capMiddle');
    // No mark moves its box: the box's place against its label is one, marked or not.
    if (!(s.line[0] === s.line[2] && s.line[1] === s.line[2] && s.line[3] === s.line[4])) failed.push('line');
    // Faded: each channel strictly between the two it is mixed from, where they differ.
    const between = (f, a, b) => a === b ? f === a : (f - a) * (f - b) < 0, { faded: f, checked: c, page: g } = s.grounds;
    if (!(c.join() !== g.join() && [0, 1, 2].every(i => between(f[i], c[i], g[i])))) failed.push('faded');
    if (engine === 'chromium') {
      if (!s.forcedActive) failed.push('forcedActive');
      // The knob: a disc 48 device pixels across, ≈ 1810 of them, on a track 128 wide behind a
      // 4-pixel edge and an 8-pixel inset, so its centre lies 64 − (4 + 8 + 24) = 28 past the
      // track's when ticked and 28 short of it when not. Half its area.
      // Its centre within half a CSS pixel, 2 device pixels, of where it belongs, ticked and not.
      if (!(s.knob.n >= 900 && s.knobOff.n >= 900 && Math.abs(s.knob.cx - 28) <= 2 && Math.abs(s.knobOff.cx + 28) <= 2)) failed.push('forcedKnob');
      // Half the smallest mark, the bar's 32 by 8: 128.
      const fm = s.forcedMark;
      if (!(fm.check >= 128 && fm.bar >= 128 && fm.dot >= 128 && fm.box === 0 && fm.radio === 0 && fm.emptyGroup === 0)) failed.push('forcedMark');
    }
    if (s.errs.length) failed.push('errors');
    return { ...s, failed };
  }, s => s.failed.length === 0);
  await check('check: a refused one says so — its edge in danger, a ticked one\'s ground in danger under an on-danger mark, the switch\'s too, an indeterminate one\'s ground and bar as a ticked one\'s, its label\'s ink in danger, nobody else\'s — whether the server refused it or the browser judged it once touched', async () => {
    // This palette's on-danger is its on-primary, so a mark left in on-primary would pass for
    // one in on-danger: the page is given an on-danger of its own, which only the refusal's rules use.
    const [q, errs, tok] = await checkPage({ 'on-danger': 'rgb(255, 200, 0)' }); const s = {}; const failed = [];
    const ink = (sel) => q.evaluate((sel) => getComputedStyle(document.querySelector(sel)).color.match(/[\d.]+/g).slice(0, 3).map(Number), sel);
    try {
      s.distinct = { edge: cdist(tok['danger-border'], tok['border-strong']) > 108, ground: cdist(tok.danger, tok.primary) > 108,
        checkedEdge: cdist(tok['danger-border'], tok['primary-border']) > 108 };
      s.distinct.markInk = cdist(tok['on-danger'], tok['on-primary']) > 108;
      const bad = await shotOf(q, '#agreebad'), badOn = await shotOf(q, '#agreebadon'), sw = await shotOf(q, '#wifibad'), ok = await shotOf(q, '#agree');
      s.bad = { edges: edgeMids(bad), ground: groundOf(bad) };
      s.badOn = { edges: edgeMids(badOn), ground: groundOf(badOn), mark: markOf(badOn, tok['on-danger']).length };
      s.sw = { ground: groundOf(sw), knob: markOf(sw, tok['on-danger']).length };
      s.ok = { edges: edgeMids(ok) };
      // Refused and indeterminate: the edge, the ground and the bar of a refused ticked one.
      await q.evaluate(() => { document.getElementById('agreebad').indeterminate = true; });
      const badBar = await shotOf(q, '#agreebad');
      s.badBar = { set: await q.evaluate(() => document.getElementById('agreebad').matches(':indeterminate')),
        edges: edgeMids(badBar), ground: groundOf(badBar), mark: markOf(badBar, tok['on-danger']).length };
      await q.evaluate(() => { document.getElementById('agreebad').indeterminate = false; });
      s.labels = { bad: await ink('#agreebad + label'), badOn: await ink('#agreebadon + label'), sw: await ink('#wifibad + label'),
        plan: await Promise.all([0, 1, 2].map(i => ink(`label:has(> #plan-${i})`))), plain: await ink('#agree + label'), size: await ink('label:has(> #size-0)') };
      s.planEdges = await Promise.all([0, 1, 2].map(async i => edgeMids(await shotOf(q, `#plan-${i}`))));
      // Judged by the browser: a person ticks and unticks the required one and leaves it; and,
      // left ticked with a custom refusal, a box the browser judges while checked.
      s.before = { judged: await q.evaluate(() => document.getElementById('agreereq').matches(':user-invalid')), edges: edgeMids(await shotOf(q, '#agreereq')), label: await ink('#agreereq + label') };
      await q.locator('#agreereq').click(); await q.locator('#agreereq').click(); await q.locator('#agreereq').blur();
      s.after = { judged: await q.evaluate(() => { const e = document.getElementById('agreereq'); return e.matches(':user-invalid') && !e.hasAttribute('aria-invalid'); }),
        edges: edgeMids(await shotOf(q, '#agreereq')), label: await ink('#agreereq + label') };
      await q.evaluate(() => document.getElementById('agree').setCustomValidity('x'));
      await q.locator('#agree').click(); await q.locator('#agree').click(); await q.locator('#agree').blur();
      const judged = await shotOf(q, '#agree');
      s.judgedTicked = { judged: await q.evaluate(() => { const e = document.getElementById('agree'); return e.checked && e.matches(':user-invalid') && !e.hasAttribute('aria-invalid'); }),
        ground: groundOf(judged), mark: markOf(judged, tok['on-danger']).length };
      s.errs = errs;
    } finally { await q.close(); }
    const all = (cs, t) => cs.every(c => closeTo(c, t)), same = (a, b) => a.join() === b.join();
    // Witnesses: the colours told apart; the browser's judgement, before and after, with no attribute of the server's.
    for (const k of Object.keys(s.distinct)) if (!s.distinct[k]) failed.push('distinct:' + k);
    if (s.before.judged || !s.after.judged || !s.judgedTicked.judged) failed.push('judged');
    // The server's refusal.
    if (!all(s.bad.edges, tok['danger-border']) || !closeTo(s.bad.ground, tok.surface)) failed.push('edge');
    if (!all(s.badOn.edges, tok['danger-border']) || !closeTo(s.badOn.ground, tok.danger)) failed.push('ground');
    if (!(s.badOn.mark >= 20)) failed.push('mark');
    if (!s.badBar.set) failed.push('badBarSet');
    if (!all(s.badBar.edges, tok['danger-border']) || !closeTo(s.badBar.ground, tok.danger) || !(s.badBar.mark >= 128)) failed.push('refusedIndeterminate');
    if (!closeTo(s.sw.ground, tok.danger) || !(s.sw.knob >= 20)) failed.push('switch');
    if (![s.labels.bad, s.labels.badOn, s.labels.sw].every(c => same(c, tok['danger-ink']))) failed.push('label');
    if (!s.labels.plan.every(c => same(c, tok['danger-ink'])) || !s.planEdges.every(e => all(e, tok['danger-border']))) failed.push('radio');
    // Nobody else's.
    if (!all(s.ok.edges, tok['primary-border']) || same(s.labels.plain, tok['danger-ink']) || same(s.labels.size, tok['danger-ink'])) failed.push('others');
    // The browser's judgement.
    if (!all(s.before.edges, tok['border-strong']) || same(s.before.label, tok['danger-ink'])) failed.push('untouched');
    if (!all(s.after.edges, tok['danger-border'])) failed.push('touchedEdge');
    if (!same(s.after.label, tok['danger-ink'])) failed.push('touchedLabel');
    if (!closeTo(s.judgedTicked.ground, tok.danger)) failed.push('touchedGround');
    if (!(s.judgedTicked.mark >= 20)) failed.push('touchedMark');
    if (s.errs.length) failed.push('errors');
    return { ...s, failed };
  }, s => s.failed.length === 0);
  // N3g: a field's own message, shown by the stylesheet once the browser judges the field.
  await check('field: its own message once the browser judges it — none at first, none for a server\'s refusal alone, shown in danger ink once left invalid, gone once mended, mistyped as well as missing, every invalid one\'s after a blocked send beside a server\'s error, a radio group\'s and a wrapped control\'s too, each on a row of its own the field\'s width, and no control described by it', async () => {
    // A danger ink of the page's own, so the message cannot pass in another token that happens to equal it.
    const [q, errs, tok] = await checkPage({ 'danger-ink': 'rgb(180, 0, 150)' }); const s = {}; const failed = [];
    const ids = ['im-text', 'im-notes', 'im-kind', 'im-agree', 'im-wifi', 'im-plan-0', 'im-price', 'im-bad', 'im-ok', 'im-mail'];
    // Which messages have a box: display none leaves a colour to read but no box.
    const boxed = () => q.evaluate((ids) => ids.filter(id => {
      const m = document.getElementById(id).closest('.ui-field').querySelector(':scope > .ui-field__invalid');
      return m && m.getClientRects().length > 0; }), ids);
    const judged = (id) => q.evaluate((id) => document.getElementById(id).matches(':user-invalid'), id);
    // The gallery's words in the page's language, which the browser negotiated.
    const words = { en: ['Fill this in.', 'Saved.'], es: ['Rellena esto.', 'Guardado.'] };
    try {
      s.lang = await q.evaluate(() => document.documentElement.lang);
      const [needed, saved] = words[s.lang] || ['?', '?'];
      s.text = await q.evaluate(() => { const d = document.createElement('div'); d.style.color = 'var(--ui-text)'; document.body.append(d);
        const c = getComputedStyle(d).color.match(/[\d.]+/g).slice(0, 3).map(Number); d.remove(); return c; });
      s.present = await q.evaluate(([ids, needed]) => ids.filter(id => {
        const f = document.getElementById(id).closest('.ui-field'), m = f.querySelectorAll(':scope > .ui-field__invalid');
        return m.length === 1 && m[0].textContent === needed && m[0] === f.lastElementChild; }), [ids, needed]);
      s.needed = needed; s.saved = saved;
      s.inForm = await q.evaluate(() => document.querySelectorAll('#g-im .ui-field__invalid').length);
      s.load = { invalid: await q.evaluate(() => document.getElementById('im-text').matches(':invalid')), judged: await judged('im-text'),
        refused: await q.evaluate(() => document.getElementById('im-bad').getAttribute('aria-invalid')), boxed: await boxed() };
      // A person types and deletes, then leaves the field.
      await q.locator('#im-text').click(); await q.keyboard.type('a'); await q.keyboard.press('Backspace'); await q.keyboard.press('Tab');
      s.left = { judged: await judged('im-text'), boxed: await boxed(),
        ink: await q.evaluate(() => getComputedStyle(document.querySelector('#im-text ~ .ui-field__invalid')).color.match(/[\d.]+/g).slice(0, 3).map(Number)) };
      await q.locator('#im-text').click(); await q.keyboard.type('x'); await q.keyboard.press('Tab');
      s.mended = { judged: await judged('im-text'), boxed: await boxed() };
      // Not missing but mistyped: an address the person leaves malformed, in a field nobody requires.
      await q.locator('#im-mail').click(); await q.keyboard.type('a'); await q.keyboard.press('Tab');
      s.mistyped = { judged: await q.evaluate(() => { const e = document.getElementById('im-mail'); return e.matches(':user-invalid') && e.validity.typeMismatch && !e.required; }),
        boxed: await boxed() };
      const at = q.url(); await q.locator('#im-send').click();
      s.send = { stayed: q.url() === at, judged: await Promise.all(['im-plan-0', 'im-wifi', 'im-kind', 'im-price'].map(judged)), boxed: await boxed() };
      // Where each shown message sits: a row of its own, below everything else in its field, as
      // wide as the field's content — not squeezed into a check's box column, not beside the radios.
      s.place = await q.evaluate((ids) => Object.fromEntries(ids.map(id => {
        const f = document.getElementById(id).closest('.ui-field'), m = f.querySelector(':scope > .ui-field__invalid');
        if (!m || !m.getClientRects().length) return [id, null];
        const c = getComputedStyle(f), fw = f.clientWidth - parseFloat(c.paddingLeft) - parseFloat(c.paddingRight), r = m.getBoundingClientRect();
        const above = Math.max(...[...f.children].filter(e => e !== m && e.getClientRects().length).map(e => e.getBoundingClientRect().bottom));
        return [id, { w: r.width, fw, below: r.top >= above - 0.5 }]; })), ids);
      s.bothShown = await q.evaluate(() => document.getElementById('im-bad-error').getClientRects().length > 0);
      // What each control is described by, as aria-describedby names it, and whether a message has an id to be named by.
      s.describes = await q.evaluate((ids) => Object.fromEntries(ids.map(id => {
        const c = document.getElementById(id), t = (c.getAttribute('aria-describedby') || '').split(/\s+/).filter(Boolean)
          .map(r => document.getElementById(r)?.textContent ?? '').join(' ');
        return [id, t + (c.getAttribute('aria-description') || '')]; })), ids);
      s.ids = await q.evaluate(() => [...document.querySelectorAll('#g-im .ui-field__invalid')].filter(m => m.id).length);
      s.errs = errs;
    } finally { await q.close(); }
    const same = (a, b) => a.join() === b.join();
    // Witnesses: the fixtures, the ink told apart, and the browser's judgement at each step.
    if (!words[s.lang]) failed.push('lang');
    for (const id of ids) if (!s.present.includes(id)) failed.push('present:' + id);
    if (s.inForm !== 10) failed.push('inForm');
    if (!(cdist(tok['danger-ink'], tok.danger) > 108 && cdist(tok['danger-ink'], tok['danger-border']) > 108 && cdist(tok['danger-ink'], s.text) > 108)) failed.push('distinct');
    if (!s.load.invalid || s.load.judged || s.load.refused !== 'true') failed.push('judged:load');
    if (!s.left.judged) failed.push('judged:left');
    if (s.mended.judged) failed.push('judged:mended');
    if (!s.mistyped.judged) failed.push('judged:mistyped');
    if (!s.send.stayed || !s.send.judged.every(Boolean)) failed.push('judged:send');
    // The invariant: a message has a box iff its own field holds a control the browser judged invalid.
    if (s.load.boxed.length) failed.push('load');
    if (s.load.boxed.includes('im-bad') || s.send.boxed.includes('im-ok')) failed.push('refusedOrValid');
    if (!same(s.left.boxed, ['im-text'])) failed.push('left');
    if (!same(s.left.ink, tok['danger-ink'])) failed.push('ink');
    if (s.mended.boxed.length) failed.push('mended');
    if (!same(s.mistyped.boxed, ['im-mail'])) failed.push('mistyped');
    if (!same(s.send.boxed, ['im-notes', 'im-kind', 'im-agree', 'im-wifi', 'im-plan-0', 'im-price', 'im-bad', 'im-mail'])) failed.push('send');
    for (const [id, pl] of Object.entries(s.place)) if (pl && !(pl.below && Math.abs(pl.w - pl.fw) <= 1)) failed.push('place:' + id);
    // A refused field the browser judged too shows the server's error beside its own message.
    if (!s.bothShown) failed.push('both');
    // Never a description: the refused one's description is its error alone, the positive control.
    if (s.describes['im-bad'] !== s.saved || Object.values(s.describes).some(d => d.includes(s.needed)) || s.ids) failed.push('describes');
    if (s.errs.length) failed.push('errors');
    return { ...s, failed };
  }, s => s.failed.length === 0);
  // N3h: a file's button and a colour's swatch, read from pixels at four device pixels to one.
  await check('file and colour: a file\'s button flush with its control\'s edges at its start — the end under rtl — at every size, its corners clipped, a line at its end, hovered on its own ground and disabled with the control; a colour a 3rem swatch as tall as a text control of its size, the colour filling it inside its padding, rounded, and faded when disabled', async () => {
    // The button's ground and its hover ground get colours of the page's own, which nothing
    // else on a control paints, so a run of them is the button and nothing else.
    const yellow = [255, 200, 0], cyan = [0, 200, 255], value = [47, 111, 79];
    // Read at rest with reduced motion: the token change would start the button's ground
    // transition, which no screenshot fast-forwards on a pseudo-element (measured in both
    // engines), and the kit stops it there. The hover is read with motion, below.
    const [q, errs] = await checkPage({ 'surface-alt': 'rgb(255, 200, 0)', 'surface-hover': 'rgb(0, 200, 255)' }, { reducedMotion: 'reduce' }); const s = {}; const failed = [];
    // The toasts sit fixed over the page's inline end, over the rtl control's button.
    await q.evaluate(() => document.querySelectorAll('.ui-toast').forEach(t => t.remove()));
    const box = (img, c) => { let x0 = img.w, x1 = -1, y0 = img.h, y1 = -1, n = 0;
      for (let y = img.y0; y <= img.y1; y++) for (let x = img.x0; x <= img.x1; x++) if (closeTo(pxAt(img, x, y), c)) { n++; x0 = Math.min(x0, x); x1 = Math.max(x1, x); y0 = Math.min(y0, y); y1 = Math.max(y1, y); }
      return { n, x0, x1, y0, y1 }; };
    try {
      s.tok = await q.evaluate(() => { const probe = (p, v) => { const d = document.createElement('div'); d.style.setProperty(p, v); document.body.append(d);
          const c = getComputedStyle(d)[p]; d.remove(); return p === 'opacity' ? Number(c) : c.match(/[\d.]+/g).slice(0, 3).map(Number); };
        return { strong: probe('color', 'var(--ui-border-strong)'), disabledBg: probe('color', 'var(--ui-disabled-bg)'), surface: probe('color', 'var(--ui-surface)'),
          alpha: probe('opacity', 'var(--ui-opacity-disabled)') }; });
      // The button's inline padding at each size, in CSS px, read apart from the kit's rules.
      s.pad = await q.evaluate(() => Object.fromEntries(['sm', 'md', 'lg'].map(k => { const d = document.createElement('div');
        d.style.paddingLeft = `var(--ui-spacing-${k})`; document.body.append(d); const v = parseFloat(getComputedStyle(d).paddingLeft); d.remove(); return [k, v]; })));
      s.heights = await q.evaluate(() => Object.fromEntries([['upload', 'name'], ['uploadsm', 'small'], ['uploadlg', 'large'], ['tint', 'name'], ['tintsm', 'small'], ['tintlg', 'large']]
        .map(([c, t]) => [c, [document.getElementById(c).getBoundingClientRect().height, document.getElementById(t).getBoundingClientRect().height]])));
      s.widths = await q.evaluate(() => ['tint', 'tintsm', 'tintlg', 'tintgroup'].map(id => document.getElementById(id).getBoundingClientRect().width));
      s.file = {};
      const run = (img, x, y, dx, dy, c) => { let n = 0; while (x >= 0 && y >= 0 && x < img.w && y < img.h && closeTo(pxAt(img, x, y), c)) { n++; x += dx; y += dy; } return n; };
      const near1 = (img, x, y, d, dx, dy, c) => { for (let k = -d; k <= d; k++) if (closeTo(pxAt(img, x + k * dx, y + k * dy), c)) return [x + k * dx, y + k * dy]; return null; };
      // The fields carry their size on the control, the bare groups on the group alone. In a group
      // the control's corners are square, so only a field on its own is read for a clipped corner.
      for (const [id, size, rtl, alone] of [['upload', 'md', false, true], ['uploadsm', 'sm', false, true], ['uploadlg', 'lg', false, true], ['uploadrtl', 'md', true, true],
                                            ['upgroup', 'md', false, false], ['upgroupsm', 'sm', false, false], ['upgrouplg', 'lg', false, false],
                                            ['uprawsm', 'sm', false, false], ['uprawlg', 'lg', false, false]]) {
        // Cut on whole CSS pixels around the control, so where its box falls in the image is known;
        // everything is then read from the control's own border lines, not from the crop's edge,
        // which in a group holds the neighbouring text on the button's ground.
        // Centred, so the cut stays inside the viewport a page screenshot is limited to.
        const el = q.locator('#' + id); await el.evaluate(e => e.scrollIntoView({ block: 'center' })); const r = await el.boundingBox();
        const ox = Math.floor(r.x) - 3, oy = Math.floor(r.y) - 3;
        const img = pixels(await q.screenshot({ clip: { x: ox, y: oy, width: Math.ceil(r.width) + 6, height: Math.ceil(r.height) + 6 } }));
        const xs = Math.round((r.x - ox) * 4), xe = Math.round((r.x + r.width - ox) * 4) - 1, ys = Math.round((r.y - oy) * 4), ye = Math.round((r.y + r.height - oy) * 4) - 1;
        const dir = rtl ? -1 : 1, ym = Math.round((ys + ye) / 2), f = { size, alone, rtl, want: s.pad[size] * 4 };
        // Witness: the button's ground settled, read inside the control's own box only, since in a
        // group the neighbouring text paints that ground too.
        f.settled = box(Object.assign(img, { x0: xs + 5, x1: xe - 5, y0: ys + 5, y1: ye - 5 }), yellow).n > 0;
        // The control's start border where its box begins, then the first column inside it.
        const e = near1(img, rtl ? xe : xs, ym, 2, dir, 0, s.tok.strong);
        f.edge = e ? run(img, e[0], ym, dir, 0, s.tok.strong) : 0;
        const b0 = e ? e[0] + f.edge * dir : null;
        if (b0 !== null) {
          f.inline = closeTo(pxAt(img, b0, ym), yellow);
          // Top and bottom against the control's own lines, 8 CSS px into the button: past the
          // control's 6px corner radius, where its edge is straight.
          const bx = b0 + 32 * dir, t = near1(img, bx, ys, 2, 0, 1, s.tok.strong), u = near1(img, bx, ye, 2, 0, -1, s.tok.strong);
          const tEnd = t ? t[1] + run(img, bx, t[1], 0, 1, s.tok.strong) : null, uTop = u ? u[1] - run(img, bx, u[1], 0, -1, s.tok.strong) : null;
          // Within half a CSS pixel, the policy the heights hold to: WebKit's large file control
          // stands 0.39px taller than its button, which leaves that sliver at its top.
          const within = (y, dy) => [0, 1, 2].some(k => closeTo(pxAt(img, bx, y + k * dy), yellow));
          f.top = tEnd !== null && within(tEnd, 1);
          f.bottom = uTop !== null && within(uTop, -1);
          // The separator: the button's ground along a row of its top padding, from where the
          // control's edge is straight, then the line.
          const rowT = tEnd === null ? ym : tEnd + 4, ground = 32 + run(img, bx, rowT, dir, 0, yellow);
          f.line = pxAt(img, b0 + (ground + 1) * dir, rowT);
          // Where the button's words begin, from its first column, in the middle rows: its inline
          // padding, unless a margin that cancels more than the control's padding clipped part of it.
          const band = Math.round((ye - ys) / 8); f.text = null;
          for (let k = 0; k < ground && f.text === null; k++) for (let y = ym - band; y <= ym + band; y++) if (cdist(pxAt(img, b0 + k * dir, y), yellow) > 3 * 60 ** 2) { f.text = k; break; }
        }
        f.corner = pxAt(img, (rtl ? xe : xs) + 5 * dir, ys + 5);
        s.file[id] = f;
      }
      await q.emulateMedia({ reducedMotion: 'no-preference' });
      await q.locator('#upload').hover({ position: { x: 12, y: 12 } });
      s.hovered = await q.evaluate(() => document.getElementById('upload').matches(':hover'));
      // Chromium's screenshot does not fast-forward a pseudo-element's transition: read until it
      // ends, within a bound far past the kit's duration, and keep the last reading either way.
      for (let i = 0; i < 20; i++) { const hov = await shotOf(q, '#upload'); s.hover = { cyan: box(hov, cyan).n, yellow: box(hov, yellow).n, reads: i + 1 };
        if (s.hover.cyan > 400) break; await q.waitForTimeout(100); }
      await q.mouse.move(0, 0);
      const off = await shotOf(q, '#uploadoff'), row = off.y0 + 8; let line = 0;
      for (let x = off.x0 + 8; x <= off.x1 - 8; x++) if (closeTo(pxAt(off, x, row), s.tok.strong)) line++;
      s.off = { yellow: box(off, yellow).n, ground: pxAt(off, off.x0 + 10, row), line };
      s.swatch = {};
      for (const id of ['tint', 'tintsm', 'tintlg']) {
        const img = await shotOf(q, '#' + id), b = box(img, value), pad = await q.evaluate((id) => parseFloat(getComputedStyle(document.getElementById(id)).paddingTop), id);
        s.swatch[id] = { found: b.n > 0, inset: [b.x0 - img.x0, img.x1 - b.x1, b.y0 - img.y0, img.y1 - b.y1], want: (1 + pad) * 4,
          centre: pxAt(img, (img.x0 + img.x1) / 2, (img.y0 + img.y1) / 2), corner: b.n > 0 ? pxAt(img, b.x0, b.y0) : null };
      }
      const toff = await shotOf(q, '#tintoff');
      s.faded = { centre: pxAt(toff, (toff.x0 + toff.x1) / 2, (toff.y0 + toff.y1) / 2),
        want: value.map((v, i) => Math.round(s.tok.alpha * v + (1 - s.tok.alpha) * s.tok.disabledBg[i])) };
      s.errs = errs;
    } finally { await q.close(); }
    const near = (a, b) => Math.abs(a - b) <= 2;
    // Witnesses: the colours told apart, the hover reached, a fade that shows.
    if (!(cdist(yellow, s.tok.surface) > 108 && cdist(s.tok.strong, yellow) > 108 && cdist(s.tok.strong, s.tok.surface) > 108)) failed.push('distinct');
    if (!s.hovered) failed.push('hovered');
    if (!(s.tok.alpha < 1 && cdist(s.faded.want, value) > 108)) failed.push('fadeShows');
    // Height: WebKit floors a text control's line box and not a file's, measured 0.39px apart at lg; half a pixel is the policy.
    for (const [id, [a, t]] of Object.entries(s.heights)) if (!(Math.abs(a - t) < 0.5)) failed.push('height:' + id);
    if (!s.widths.every(w => w === 48)) failed.push('width');
    for (const [id, f] of Object.entries(s.file)) {
      // Witnesses first: the ground settled, and the control's own 1px start line found where its
      // box begins (four device pixels, one either side for the grid's snapping).
      if (!f.settled) { failed.push('settled:' + id); continue; }
      if (!(f.edge >= 3 && f.edge <= 5)) { failed.push(`edge:${id} (the start line ${f.edge} device px wide, 4 expected)`); continue; }
      for (const side of ['inline', 'top', 'bottom']) if (!f[side]) failed.push(`flush-${side}:${id}`);
      // A glyph starts after its pen position by its side bearing: measured 1 to 4 device pixels here.
      if (!(f.text !== null && f.text - f.want >= -1 && f.text - f.want <= 8)) failed.push('padding:' + id);
      if (!closeTo(f.line, s.tok.strong)) failed.push('line:' + id);
      if (f.alone && closeTo(f.corner, yellow)) failed.push('corner:' + id);
    }
    if (!(s.hover.cyan > 400 && s.hover.yellow === 0)) failed.push(`hover (${s.hover.reads} reads, ${s.hover.cyan} cyan, ${s.hover.yellow} yellow)`);
    if (s.off.yellow !== 0) failed.push('disabled-live-ground');
    if (!closeTo(s.off.ground, s.tok.disabledBg)) failed.push('disabled-ground');
    if (!(s.off.line >= 3)) failed.push('disabled-line');
    for (const [id, w] of Object.entries(s.swatch)) {
      // Witness: a swatch of the value is there to be measured at all.
      if (!w.found) { failed.push('swatch:' + id); continue; }
      if (!w.inset.every(i => near(i, w.want))) failed.push('fills:' + id);
      if (!closeTo(w.centre, value)) failed.push('value:' + id);
      if (closeTo(w.corner, value)) failed.push('rounded:' + id);
    }
    if (!closeTo(s.faded.centre, s.faded.want)) failed.push('faded');
    if (s.errs.length) failed.push('errors');
    return { ...s, failed };
  }, s => s.failed.length === 0);
  await check('plaintext: no ground and no edge at rest or hovered, its value in the kit\'s ink, level with the field above; a refused one keeps its danger edge', async () => {
    const look = async (sel) => p.evaluate((sel) => {
      const e = document.querySelector(sel), c = getComputedStyle(e), r = e.getBoundingClientRect();
      return { hover: e.matches(':hover'), readonly: e.readOnly, bg: c.backgroundColor, color: c.color,
        edges: [c.borderTopColor, c.borderRightColor, c.borderBottomColor, c.borderLeftColor],
        left: r.left, width: r.width, height: r.height, pad: c.paddingInlineStart, border: c.borderInlineStartWidth };
    }, sel);
    const hover = async (sel) => { const b = await p.locator(sel).boundingBox(); await p.mouse.move(b.x + b.width / 2, b.y + b.height / 2); return look(sel); };
    await p.locator('#pt').scrollIntoViewIfNeeded(); await p.mouse.move(0, 0);
    const tok = await p.evaluate(() => {
      const probe = (prop, v) => { const d = document.createElement('div'); d.style.setProperty(prop, `var(${v})`); document.body.append(d);
        const c = getComputedStyle(d)[prop === 'color' ? 'color' : 'backgroundColor']; d.remove(); return c; };
      return { ink: probe('color', '--ui-text-muted-strong'), altInk: probe('color', '--ui-on-surface-alt'), primary: probe('color', '--ui-primary-border'), danger: probe('color', '--ui-danger-border') };
    });
    const s = { tok, rest: await look('#pt'), plain: await look('#name'), ro: await look('#ro'), notes: await look('#ptnotes'),
      plainHovered: await hover('#name'), hovered: await hover('#pt'), refused: await look('#ptbad'), refusedHovered: await hover('#ptbad'),
      small: await look('#ptsm'), smallPlain: await look('#small'), req: await look('#ptreq') };
    await p.mouse.move(0, 0);
    // On a page of its own, as it leaves fields touched: a person's edit and a blur make a
    // required, empty field :user-invalid, and read-only bars a plaintext one from that
    // judgement. No Backspace on the read-only one: WebKit takes it there as Back.
    const [q, errs] = await pageAt(1024, '/');
    try {
      const touch = async (sel, keys) => { await q.locator(sel).focus(); for (const k of keys) await q.keyboard.press(k); await q.locator(sel).blur();
        return q.evaluate((sel) => { const e = document.querySelector(sel), c = getComputedStyle(e);
          return { judged: e.matches(':user-invalid'), bg: c.backgroundColor, edges: [c.borderTopColor, c.borderRightColor, c.borderBottomColor, c.borderLeftColor] }; }, sel); };
      s.plainTouched = await touch('#name', ['a', 'Backspace']); s.req = { ...s.req, ...(await touch('#ptreq', ['a'])) };
      s.touchErrs = errs; s.sameDoc = await q.evaluate(() => location.pathname === '/' && !!document.getElementById('ptreq'));
    } finally { await q.close(); }
    const clear = 'rgba(0, 0, 0, 0)', none = (x) => x.bg === clear && x.edges.every((e) => e === clear);
    const failed = [];
    const witness = { distinctInk: tok.ink !== tok.altInk, hoverApplied: s.hovered.hover && s.plainHovered.hover && s.refusedHovered.hover,
      plainHoverEdge: s.plainHovered.edges.every((e) => e === tok.primary), roGround: s.ro.bg !== clear, readonly: [s.rest, s.notes, s.refused, s.req, s.small].every((x) => x.readonly),
      atRest: !s.rest.hover, plainJudged: s.plainTouched.judged, sameDoc: s.sameDoc && s.touchErrs.length === 0 };
    failed.push(...Object.keys(witness).filter((k) => !witness[k]));
    const layout = { restClear: none(s.rest), hoveredClear: none(s.hovered), notesClear: none(s.notes), ink: [s.rest, s.hovered, s.notes].every((x) => x.color === tok.ink),
      level: ['left', 'width', 'height', 'pad', 'border'].every((k) => s.rest[k] === s.plain[k]),
      smallLevel: ['left', 'width', 'height', 'pad', 'border'].every((k) => s.small[k] === s.smallPlain[k]),
      refusedEdge: [s.refused, s.refusedHovered].every((x) => x.edges.every((e) => e === tok.danger)),
      refusedClear: s.refused.bg === clear && s.refused.color === tok.ink,
      requiredUnjudged: !s.req.judged && none(s.req) };
    failed.push(...Object.keys(layout).filter((k) => !layout[k]));
    return { failed, ...s };
  }, s => s.failed.length === 0);
  const navState = (q) => q.evaluate(() => {
    const panel = document.getElementById('g-nav'), toggle = document.querySelector('.ui-navbar__toggle'), bar = document.querySelector('.ui-navbar');
    const pr = panel.getBoundingClientRect(), br = bar.getBoundingClientRect();
    return { open: panel.matches(':popover-open'), shown: getComputedStyle(panel).display !== 'none' && pr.height > 0,
      toggleShown: getComputedStyle(toggle).display !== 'none', expanded: toggle.getAttribute('aria-expanded'),
      // Under the bar, edge to edge with it (a dropdown's own link to the page may be current too).
      under: pr.top - br.bottom, left: pr.left, width: pr.width, barLeft: br.left, barWidth: br.width, vw: document.documentElement.clientWidth,
      current: [...document.querySelectorAll('.ui-navbar__link[aria-current="page"]')].map(a => a.getAttribute('href')), path: location.pathname };
  });
  await check('offcanvas: responsive from md, below it a sheet its button opens; widened while open it stays a sheet until closed, then sits in the page', async () => {
    const [q, errs] = await pageAt(600, '/');
    const state = () => q.evaluate(() => { const d = document.getElementById('g-side'), r = d.getBoundingClientRect();
      const before = d.previousElementSibling.previousElementSibling.getBoundingClientRect();
      return { open: d.open, modal: d.matches(':modal'), display: getComputedStyle(d).display, head: getComputedStyle(d.querySelector('.ui-dialog__head')).display,
        close: getComputedStyle(d.querySelector('.ui-close')).display,
        position: getComputedStyle(d).position, inFlow: Math.round(r.top) >= Math.round(before.bottom),
        left: Math.round(r.left), height: Math.round(r.height), vh: innerHeight }; });
    const closed = await state();
    const button = await q.evaluate(() => getComputedStyle(document.querySelector('button[commandfor=g-side][command=show-modal]')).display);
    await q.locator('button[commandfor=g-side][command=show-modal]').click(); const opened = await state();
    await q.setViewportSize({ width: 1024, height: 740 }); await frames(q); const widened = await state();
    await q.keyboard.press('Escape'); await frames(q); const after = await state();
    await q.close(); return { closed, button, opened, widened, after, errs };
  }, s => !s.closed.open && s.closed.display === 'none' && s.button !== 'none'
       && s.opened.modal && s.opened.head !== 'none' && s.opened.close !== 'none' && s.opened.left === 0 && s.opened.height === s.opened.vh
       && s.widened.modal && s.widened.head !== 'none' && s.widened.close !== 'none' && !s.after.open && s.after.display === 'block' && s.after.head === 'flex' && s.after.close === 'none' && s.after.position === 'static' && s.after.inFlow && s.errs.length === 0);
  // A dropdown's placement, measured on a page of its own with its wrapper pinned where the
  // check needs it (CSSOM, which the page's CSP allows), so no other check moves with it.
  const dropAt = async (id, pin, rtl) => {
    const [q, errs] = await pageAt(1024, '/');
    const s = await q.evaluate(async ({ id, pin, rtl }) => {
      if (rtl) document.documentElement.dir = 'rtl';
      const menu = document.getElementById(id), wrap = menu.parentElement, btn = wrap.firstElementChild;
      Object.entries({ position: 'fixed', ...pin }).forEach(([k, v]) => wrap.style.setProperty(k, v));
      // The caret turns by a transition: read it once every running one has finished.
      const settled = async () => { await new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r))); await Promise.race([Promise.all(document.getAnimations().filter(a => a instanceof CSSTransition).map(a => a.finished)),
        new Promise(r => setTimeout(r, 2000))]); };
      const caret = () => getComputedStyle(btn, '::before').rotate;
      // The caret's offset, [x, y] in px: the side its V is moved to so the V sits centred.
      const shift = () => { const [x, y = '0'] = getComputedStyle(btn, '::before').translate.split(' '); return [parseFloat(x) || 0, parseFloat(y) || 0]; };
      await settled(); const closed = caret(), shiftClosed = shift(); btn.click(); await settled();
      const b = btn.getBoundingClientRect(), m = menu.getBoundingClientRect(), opened = caret(), shiftOpened = shift();
      const before = getComputedStyle(btn, '::before'), order = before.order;
      const items = [...menu.querySelectorAll('li')].map(li => ({ cls: li.className, role: li.getAttribute('role'), border: getComputedStyle(li).borderTopWidth }));
      const off = menu.querySelector('[aria-disabled="true"]'); let offFocus = null;
      if (off) { off.focus(); offFocus = { href: off.hasAttribute('href'), focused: document.activeElement === off }; }
      return { open: menu.matches(':popover-open'), closed, opened, shiftClosed, shiftOpened, order, items, offFocus,
        above: Math.round(b.top - m.bottom), below: Math.round(m.top - b.bottom), toStart: Math.round(b.left - m.right), toEnd: Math.round(m.left - b.right),
        dTop: Math.round(m.top - b.top), dLeft: Math.round(m.left - b.left), dRight: Math.round(m.right - b.right) };
    }, { id, pin, rtl });
    await q.close(); return { ...s, errs };
  };
  // The gap is the kit's --ui-spacing-xs, 0.25rem: 4px at the default font size, and the 4
  // place() writes where anchor positioning is missing.
  const near = (n) => n === 4;
  const clean = (s) => Object.values(s).every(x => x.errs.length === 0);
  const sign = Math.sign;
  await check('dropdown: up above its button, lined with its start or its end, flipped below at the top, and down lined with its end; its caret points up, down while open; a header, a line and a disabled item that takes no focus', async () => {
    return { up: await dropAt('g-up', { top: '400px', left: '300px' }), flipped: await dropAt('g-up', { top: '0px', left: '300px' }),
      upStart: await dropAt('g-up-start', { top: '400px', left: '300px' }), downEnd: await dropAt('g-down-end', { top: '300px', left: '300px' }) };
  }, s => s.upStart.open && near(s.upStart.above) && s.upStart.dLeft === 0 && s.downEnd.open && near(s.downEnd.below) && s.downEnd.dRight === 0
       && s.up.open && near(s.up.above) && s.up.dRight === 0 && s.up.closed === '225deg' && s.up.opened === '45deg'
       && s.up.items[0].cls === 'ui-dropdown__header' && s.up.items.some(i => i.role === 'separator' && i.border === '1px')
       && s.up.offFocus && !s.up.offFocus.href && !s.up.offFocus.focused
       && s.flipped.open && near(s.flipped.below) && s.flipped.dRight === 0
       && sign(s.up.shiftClosed[1]) === 1 && sign(s.up.shiftOpened[1]) === -1 && s.up.shiftClosed[0] === 0 && clean(s));
  await check('dropdown: beside its button at its inline start or end, at its top, flipped to the other side at the edge; its caret before the label pointing there, or after it', async () => {
    return { start: await dropAt('g-beside-start', { top: '300px', left: '400px' }), startFlipped: await dropAt('g-beside-start', { top: '300px', left: '0px' }),
      end: await dropAt('g-beside-end', { top: '300px', left: '300px' }), endFlipped: await dropAt('g-beside-end', { top: '300px', right: '0px' }) };
  }, s => s.start.open && near(s.start.toStart) && s.start.dTop === 0 && s.start.closed === '135deg' && s.start.opened === '135deg' && s.start.order === '-1'
       && s.startFlipped.open && near(s.startFlipped.toEnd) && s.startFlipped.dTop === 0
       && s.end.open && near(s.end.toEnd) && s.end.dTop === 0 && s.end.closed === '-45deg' && s.end.opened === '-45deg' && s.end.order === '1'
       && s.endFlipped.open && near(s.endFlipped.toStart) && s.endFlipped.dTop === 0
       && sign(s.start.shiftClosed[0]) === 1 && s.start.shiftClosed[1] === 0 && sign(s.end.shiftClosed[0]) === -1 && s.end.shiftClosed[1] === 0 && clean(s));
  await check('dropdown: right to left, the inline start is the right and the end the left, its carets turned to match', async () => {
    return { start: await dropAt('g-beside-start', { top: '300px', left: '400px' }, true), end: await dropAt('g-beside-end', { top: '300px', left: '400px' }, true),
      up: await dropAt('g-up', { top: '400px', left: '300px' }, true), upStart: await dropAt('g-up-start', { top: '400px', left: '300px' }, true),
      downEnd: await dropAt('g-down-end', { top: '300px', left: '300px' }, true),
      startFlipped: await dropAt('g-beside-start', { top: '300px', right: '0px' }, true) };
  }, s => s.upStart.open && near(s.upStart.above) && s.upStart.dRight === 0 && s.downEnd.open && near(s.downEnd.below) && s.downEnd.dLeft === 0
       && s.start.open && near(s.start.toEnd) && s.start.dTop === 0 && s.start.closed === '-135deg' && s.start.opened === '-135deg'
       && s.end.open && near(s.end.toStart) && s.end.closed === '45deg' && s.end.opened === '45deg'
       && sign(s.start.shiftClosed[0]) === -1 && sign(s.end.shiftClosed[0]) === 1
       && s.startFlipped.open && near(s.startFlipped.toStart) && s.startFlipped.dTop === 0 && clean(s)
       && s.up.open && near(s.up.above) && s.up.dLeft === 0 && s.up.closed === '-225deg' && s.up.opened === '-45deg');
  // Measured: a tooltip outside a modal, still inside its 150 ms hide, took the modal's Esc. The
  // clock is paused so that hide never fires, and the page records, around ui.js's own listener
  // (on document, capturing), whether the tip was open, whether it is after, and the decision.
  // A paused clock stops animation frames too, so the pointer and the focus move raw, never
  // through a locator's actionability wait.
  const escAt = async (arrange) => {
    const [q, errs] = await pageAt(1024, '/', true);
    try { await q.clock.install(); await q.clock.pauseAt(Date.now() + 1000);
    await q.evaluate(() => { const tip = () => document.getElementById('g-tip').matches(':popover-open'); window.__tipEsc = [];
      addEventListener('keydown', e => { if (e.key === 'Escape') window.__tipEsc.push({ at: tip() }); }, true);
      addEventListener('keydown', e => { if (e.key === 'Escape') Object.assign(window.__tipEsc.at(-1), { after: tip(), prevented: e.defaultPrevented }); }); });
    await arrange(q);
    const open = () => q.evaluate(() => ({ end: document.getElementById('g-end').open, dialog: document.getElementById('g-dialog').open }));
    const before = await open(); await q.keyboard.press('Escape');
    const once = await open(); await q.keyboard.press('Escape');
    const twice = await open(), esc = await q.evaluate(() => window.__tipEsc);
    return { before, once, twice, esc, errs }; } finally { await q.context().close(); }
  };
  const centre = (q, sel) => q.evaluate((sel) => { const e = document.querySelector(sel); e.scrollIntoView({ block: 'center' });
    const r = e.getBoundingClientRect(); return [r.x + r.width / 2, r.y + r.height / 2]; }, sel);
  const endButton = 'button[commandfor=g-end][command=show-modal]', focusTip = (q, sel) => q.evaluate((sel) => document.querySelector(sel).focus(), sel);
  const openEnd = async (q) => { const [x, y] = await centre(q, endButton); await q.mouse.click(x, y); };
  await check('tooltip: Esc hides it; the modal it is in stays, a modal it is not in closes', async () => ({
    // Hovered, then left for the end sheet's button: its hide is pending when Esc comes.
    outside: await escAt(async (q) => { const [x, y] = await centre(q, '.ui-tooltip-wrap > :first-child'); await q.mouse.move(x, y); await openEnd(q); }),
    // Inside the end sheet, shown by the focus.
    inside: await escAt(async (q) => { await q.evaluate(() => document.querySelector('#g-end .ui-dialog__body').append(document.querySelector('.ui-tooltip-wrap')));
      await openEnd(q); await focusTip(q, '#g-end .ui-tooltip-wrap > :first-child'); }),
    // Inside the second of two open modals, later in the document than the first.
    stacked: await escAt(async (q) => { await q.evaluate(() => document.querySelector('#g-dialog .ui-dialog__body').append(document.querySelector('.ui-tooltip-wrap')));
      await openEnd(q); await q.evaluate(() => document.getElementById('g-dialog').showModal()); await focusTip(q, '#g-dialog .ui-tooltip-wrap > :first-child'); }),
  }), s => Object.values(s).every(x => x.errs.length === 0 && x.esc.length === 2 && x.esc[0].at && !x.esc[0].after && !x.esc[1].at)
       && s.outside.before.end && !s.outside.esc[0].prevented && !s.outside.once.end
       && s.inside.before.end && s.inside.esc[0].prevented && s.inside.once.end && !s.inside.twice.end
       && s.stacked.before.end && s.stacked.before.dialog && s.stacked.esc[0].prevented && s.stacked.once.dialog && s.stacked.once.end
       && !s.stacked.twice.dialog && s.stacked.twice.end);
  await check('navbar: from its breakpoint up, its panel inline in the bar, its toggle gone, no popover open', async () => {
    const [q, errs] = await pageAt(1024, '/'); const s = await navState(q);
    const sameRow = await q.evaluate(() => { const l = document.querySelector('.ui-navbar__link').getBoundingClientRect(), b = document.querySelector('.ui-navbar').getBoundingClientRect(); return l.top >= b.top && l.bottom <= b.bottom; });
    const csp = await q.evaluate(() => window.__csp); await q.close();
    return { ...s, sameRow, csp, errs };
  }, s => s.shown && !s.open && !s.toggleShown && s.sameRow && s.current.length === 1 && s.current[0] === '/' && s.csp.length === 0 && s.errs.length === 0);
  // From /third to /second: both stand beside no aside, so a link between them swaps <main>,
  // where one from / loads whole (the gallery's crossing rule). /third is in the dropdown alone:
  // nav.js marks the dropdown's own link to the page, so its move is the mark's move.
  const swapState = q => q.evaluate(() => ({ path: location.pathname, mark: window.__mark, sameBar: document.querySelector('.ui-navbar') === window.__bar,
    bar: [...document.querySelectorAll('.ui-navbar__link[aria-current="page"]')].map(a => a.getAttribute('href')),
    more: [...document.querySelectorAll('#g-nav-more a[aria-current="page"]')].map(a => a.getAttribute('href')),
    h2: document.querySelector('main h2')?.textContent, third: !!document.getElementById('third'),
    open: ['g-nav', 'g-nav-more'].filter(id => document.getElementById(id).matches(':popover-open')) }));
  const swapFromThird = async (width) => {
    const [q, errs] = await pageAt(width, '/third'); const loads = [];
    await q.evaluate(() => { window.__mark = 1; window.__bar = document.querySelector('.ui-navbar'); });
    q.on('load', () => loads.push(1));
    return [q, errs, loads, await swapState(q)];
  };
  const swappedToSecond = q => q.waitForFunction(() => location.pathname === '/second' && document.querySelector('main h2')?.textContent === 'Second page', null, { timeout: 5000 }).catch(() => {});
  const beforeOk = b => b.path === '/third' && b.bar.length === 0 && b.more.length === 1 && b.more[0] === '/third' && b.h2 === 'Third page';
  const afterOk = (a, loads) => a.path === '/second' && a.bar.length === 1 && a.bar[0] === '/second' && a.more.length === 1 && a.more[0] === '/second'
    && a.h2 === 'Second page' && !a.third && a.mark === 1 && a.sameBar && loads.length === 0;
  await check('navbar: a link swaps <main> and the current mark moves with it, no reload', async () => {
    const [q, errs, loads, before] = await swapFromThird(1024);
    await q.locator('.ui-navbar__link[href="/second"]').click(); await swappedToSecond(q);
    const after = await swapState(q); const csp = await q.evaluate(() => window.__csp); await q.close();
    return { before, after, loads: loads.length, csp, errs };
  }, s => beforeOk(s.before) && afterOk(s.after, { length: s.loads }) && s.csp.length === 0 && s.errs.length === 0);
  await check('navbar: narrow, the panel hidden until its toggle opens it, under the bar, both as wide as the page; Esc and a press outside close it', async () => {
    const [q, errs] = await pageAt(360, '/');
    const before = await navState(q);
    await q.locator('.ui-navbar__toggle').click(); await q.waitForTimeout(150); const opened = await navState(q);
    await q.keyboard.press('Escape'); await q.waitForTimeout(100); const escaped = await navState(q);
    await q.locator('.ui-navbar__toggle').click(); await q.waitForTimeout(150);
    await q.mouse.click(180, 700); await q.waitForTimeout(150); const outside = await navState(q);
    const csp = await q.evaluate(() => window.__csp); await q.close();
    return { before, opened, escaped, outside, csp, errs };
  }, s => !s.before.shown && s.before.toggleShown && s.opened.open && s.opened.shown && Math.abs(s.opened.under) <= 0.5
        && s.opened.barLeft === 0 && s.opened.barWidth === s.opened.vw && s.opened.left === 0 && s.opened.width === s.opened.vw && !s.escaped.open && !s.outside.open && s.csp.length === 0 && s.errs.length === 0);
  await check('navbar: narrow, its dropdown opens inside the open panel, and a link chosen closes the panel and swaps the page', async () => {
    const [q, errs, loads, before] = await swapFromThird(360);
    await q.locator('.ui-navbar__toggle').click(); await q.waitForTimeout(150);
    await q.locator('[popovertarget="g-nav-more"]').click(); await q.waitForTimeout(150);
    const both = await q.evaluate(() => [document.getElementById('g-nav').matches(':popover-open'), document.getElementById('g-nav-more').matches(':popover-open')]);
    await q.keyboard.press('Escape'); await q.waitForTimeout(100);
    const panelBefore = await q.evaluate(() => document.getElementById('g-nav').matches(':popover-open'));
    await q.locator('.ui-navbar__link[href="/second"]').click(); await swappedToSecond(q);
    const after = await swapState(q); const csp = await q.evaluate(() => window.__csp); await q.close();
    return { before, both, panelBefore, after, loads: loads.length, csp, errs };
  }, s => beforeOk(s.before) && s.both[0] && s.both[1] && s.panelBefore && s.after.open.length === 0 && afterOk(s.after, { length: s.loads }) && s.csp.length === 0 && s.errs.length === 0);
  await check('navbar: a link of its dropdown, inside the open panel, closes the panel too', async () => {
    const [q, errs, loads, before] = await swapFromThird(360);
    await q.locator('.ui-navbar__toggle').click(); await q.waitForTimeout(150);
    await q.locator('[popovertarget="g-nav-more"]').click(); await q.waitForTimeout(150);
    const both = await q.evaluate(() => [document.getElementById('g-nav').matches(':popover-open'), document.getElementById('g-nav-more').matches(':popover-open')]);
    await q.locator('#g-nav-more a[href="/second"]').click(); await swappedToSecond(q);
    const after = await swapState(q);
    await q.close(); return { before, both, after, loads: loads.length, errs };
  }, s => beforeOk(s.before) && s.both[0] && s.both[1] && s.after.open.length === 0 && afterOk(s.after, { length: s.loads }) && s.errs.length === 0);
  await check('navbar: opened narrow, then the window widens past its breakpoint: closed, its links inline in the bar', async () => {
    // As the widened check above: the close comes a frame after the bar's ResizeObserver, which
    // a cold page pushed past the fixed 250 ms this waited (measured: 67 ms warm, 348 ms cold).
    // Each wait ends on its state, its 3 s deadline only a hang guard.
    const [q, errs] = await pageAt(360, '/');
    await q.locator('.ui-navbar__toggle').click();
    const opened = await q.waitForFunction(() => document.getElementById('g-nav').matches(':popover-open'), null, { timeout: 3000 }).then(() => true, () => false);
    await q.setViewportSize({ width: 1024, height: 740 });
    const closed = await q.waitForFunction(() => !document.getElementById('g-nav').matches(':popover-open'), null, { timeout: 3000 }).then(() => true, () => false);
    await frames(q);
    const s = await q.evaluate(() => {
      const l = document.querySelector('.ui-navbar__link').getBoundingClientRect(), b = document.querySelector('.ui-navbar').getBoundingClientRect();
      return { open: document.getElementById('g-nav').matches(':popover-open'), inBar: l.top >= b.top && l.bottom <= b.bottom };
    });
    await q.close(); return { opened, closed, ...s, errs };
  }, s => s.opened && s.closed && !s.open && s.inBar && s.errs.length === 0);
  await check('navbar: on a short screen with many links, the open panel ends at the screen\'s bottom and its last link is reached by scrolling it', async () => {
    const q = await fresh(); await q.setViewportSize({ width: 320, height: 256 }); await q.goto(url);
    await q.evaluate(() => { const ul = document.querySelector('.ui-navbar__items'), li = ul.querySelector('li');
      for (let i = 0; i < 10; i++) { const c = li.cloneNode(true); c.querySelector('a').textContent = 'Extra ' + i; c.querySelector('a').removeAttribute('aria-current'); ul.append(c); } });
    await q.locator('.ui-navbar__toggle').click(); await q.waitForTimeout(150);
    const s = await q.evaluate(() => {
      const panel = document.getElementById('g-nav'), r = panel.getBoundingClientRect(), overflows = panel.scrollHeight > panel.clientHeight;
      panel.scrollTop = 1e6; const links = panel.querySelectorAll('.ui-navbar__items > li'), last = links[links.length - 1].getBoundingClientRect();
      const bar = document.querySelector('.ui-navbar').getBoundingClientRect().bottom;
      return { open: panel.matches(':popover-open'), bottom: r.bottom, vh: innerHeight, overflows, lastTop: last.top, lastBottom: last.bottom, top: r.top, under: r.top - bar };
    });
    await q.close(); return s;
  }, s => s.open && Math.abs(s.under) <= 0.5 && s.bottom <= s.vh + 0.5 && s.overflows && s.lastTop >= s.top && s.lastBottom <= s.vh + 0.5);
  await check('navbar: narrow, its links, its dropdown\'s button, its end and its brand start their text at one inset', async () => {
    const [q, errs] = await pageAt(360, '/');
    await q.locator('.ui-navbar__toggle').click(); await q.waitForTimeout(150);
    const s = await q.evaluate(() => {
      // Where the text itself starts (a Range over its first text node), so a box at the inset with its text centred is caught.
      const start = (el) => { const w = document.createTreeWalker(el, NodeFilter.SHOW_TEXT, { acceptNode: n => n.data.trim() ? 1 : 3 });
        const r = document.createRange(); r.selectNodeContents(w.nextNode()); return Math.round(r.getBoundingClientRect().left * 2) / 2; };
      const endKid = document.querySelector('.ui-navbar__end').firstElementChild;
      return { brand: start(document.querySelector('.ui-navbar__brand')), link: start(document.querySelector('.ui-navbar__link')),
        raw: start(document.getElementById('g-nav-raw')), more: start(document.querySelector('[popovertarget="g-nav-more"]')),
        end: Math.round(endKid.getBoundingClientRect().left * 2) / 2, endKid: Math.round(endKid.getBoundingClientRect().left * 2) / 2 };
    });
    await q.close(); return { ...s, errs };
  }, s => s.brand === s.link && s.raw === s.link && s.more === s.link && s.end === s.link && s.endKid === s.link);
  await check('navbar: a host\'s plain link is painted as its links are, and a section mark looks like the page mark', async () => {
    const [q, errs] = await pageAt(1024, '/');
    // The inks transition; with motion reduced the kit has none, so what is read is the resting look.
    await q.emulateMedia({ reducedMotion: 'reduce' });
    await q.keyboard.press('Shift');
    const s = await q.evaluate(() => {
      const link = document.querySelector('.ui-navbar__link[href="/second"]'), raw = document.getElementById('g-nav-raw');
      const look = (el) => { const cs = getComputedStyle(el), rail = getComputedStyle(el, '::after'); return { color: cs.color, weight: cs.fontWeight, rail: rail.opacity, railColor: rail.borderBottomColor }; };
      const ring = (el) => { el.focus(); const cs = getComputedStyle(el); const o = { style: cs.outlineStyle, color: cs.outlineColor, width: cs.outlineWidth, fv: el.matches(':focus-visible') }; el.blur(); return o; };
      const page = look(document.querySelector('.ui-navbar__link[aria-current="page"]'));
      const plain = look(link), rawLook = look(raw), linkRing = ring(link), rawRing = ring(raw);
      link.setAttribute('aria-current', 'true'); const section = look(link);
      link.setAttribute('aria-current', 'location'); const location = look(link);
      return { page, plain, rawLook, section, location, linkRing, rawRing };
    });
    await q.close(); return { ...s, errs };
  }, s => s.rawLook.color === s.plain.color && s.rawLook.weight === s.plain.weight
        && s.linkRing.fv && s.rawRing.fv && s.linkRing.style !== 'none' && JSON.stringify(s.rawRing) === JSON.stringify(s.linkRing)
        && s.page.weight === '600' && s.page.rail === '1' && s.plain.weight !== '600' && s.plain.rail === '0' && s.page.color !== s.plain.color
        && JSON.stringify(s.section) === JSON.stringify(s.page) && JSON.stringify(s.location) === JSON.stringify(s.page));
  // The shell's :header-width (web-base 0.27.0). The column is 48rem = 768px and --wb-gap 16px,
  // so at 1470 it is 351..1119 and its text 367..1103; at 360 every inset is the gap.
  const widthAt = async (width, path) => {
    const [q, errs] = await pageAt(width, path);
    const s = await q.evaluate(() => {
      const R = (sel) => { const e = document.querySelector(sel); if (!e) return null; const r = e.getBoundingClientRect(); return [r.left, r.right]; };
      return { cw: document.documentElement.clientWidth, sw: document.documentElement.scrollWidth, header: R('header.wb-header'), bar: R('.ui-navbar'),
        brand: R('.ui-navbar__brand'), end: R('.ui-navbar__end'), text: R('#width-text') };
    });
    await q.close(); return { ...s, errs };
  };
  const eq = (a, b) => a !== null && a[0] === b[0] && a[1] === b[1];
  await check('navbar: under :full it spans the window, under :aligned and :measure the column, and under :aligned its content stands over main\'s text', async () =>
    ({ full: await widthAt(1470, '/'), aligned: await widthAt(1470, '/aligned'), measure: await widthAt(1470, '/measure'), narrow: await widthAt(360, '/aligned') }),
  ({ full, aligned, measure, narrow }) => [full, aligned, measure].every(s => s.cw === 1470 && s.errs.length === 0) && narrow.cw === 360 && narrow.errs.length === 0
    && [aligned, narrow].every(s => s.sw === s.cw)
    && eq(full.header, [0, 1470]) && eq(full.bar, [0, 1470])
    && eq(aligned.header, [0, 1470]) && eq(aligned.bar, [351, 1119]) && eq(aligned.text, [367, 1103]) && aligned.brand[0] === 367 && aligned.end[1] === 1103
    && eq(measure.header, [351, 1119]) && eq(measure.bar, [351, 1119])
    && eq(narrow.bar, [0, 360]) && eq(narrow.text, [16, 344]) && narrow.brand[0] === 16);
  await check('navbar: under :aligned its ground and its line reach the window\'s edges and nowhere else, and under :measure they keep to the column', async () => {
    // A page of its own: Playwright's screenshot injects a <style> in WebKit, which the CSP refuses.
    const shot = async (path) => {
      const q = await fresh(); await q.setViewportSize({ width: 1470, height: 740 }); await q.goto(new URL(path, url).href);
      const s = await q.evaluate(() => {
        const probe = (v) => { const d = document.createElement('div'); d.style.setProperty('background-color', `var(${v})`); document.body.append(d);
          const c = getComputedStyle(d).backgroundColor.match(/\d+/g).slice(0, 3).join(','); d.remove(); return c; };
        const r = document.querySelector('.ui-navbar').getBoundingClientRect();
        return { surface: probe('--ui-surface'), border: probe('--ui-border'), page: probe('--ui-background'), mid: Math.floor((r.top + r.bottom) / 2), line: Math.ceil(r.bottom) - 1 };
      });
      const img = pixels(await q.screenshot({ caret: 'initial' })); await q.close();
      // Device pixels: the context's scale is 1, so a CSS pixel is one. x 2, 200, 1300 and 1467
      // are outside the column (351..1119), 360 inside it and before the brand's ink (367 or
      // 369.4); below the line, beside main's text.
      return { ...s, ground: [2, 200, 360, 1300, 1467].map(x => img.at(x, s.mid)), rule: [2, 200, 360, 1300, 1467].map(x => img.at(x, s.line)),
        below: [2, 200, 1467].map(x => img.at(x, s.line + 3)) };
    };
    return { aligned: await shot('/aligned'), measure: await shot('/measure') };
  }, ({ aligned: a, measure: m }) => a.surface !== a.border && a.surface !== a.page
    && a.ground.every(c => c === a.surface) && a.rule.every(c => c === a.border) && a.below.every(c => c === a.page)
    && [0, 1, 3, 4].every(i => m.ground[i] === m.page && m.rule[i] === m.page) && m.ground[2] === m.surface && m.rule[2] === m.border);
  await check('navbar: under :aligned its brand, its links and its end start their text where main\'s does, and under :measure where its brand does — narrow, collapsed wide, under a host\'s own gap and measure, and (Chromium) beside a scrollbar — its panel inset alike on both sides', async () => {
    const starts = (q) => q.evaluate(() => {
      const start = (el) => { const w = document.createTreeWalker(el, NodeFilter.SHOW_TEXT, { acceptNode: n => n.data.trim() ? 1 : 3 });
        const r = document.createRange(); r.selectNodeContents(w.nextNode()); return Math.round(r.getBoundingClientRect().left * 2) / 2; };
      return { cw: document.documentElement.clientWidth, brand: start(document.querySelector('.ui-navbar__brand')), link: start(document.querySelector('.ui-navbar__link')),
        more: start(document.querySelector('[popovertarget="g-nav-more"]')), end: Math.round(document.querySelector('.ui-navbar__end').firstElementChild.getBoundingClientRect().left * 2) / 2,
        text: start(document.getElementById('width-text')),
        sides: (cs => [cs.paddingInlineStart, cs.paddingInlineEnd, cs.paddingLeft, cs.paddingRight])(getComputedStyle(document.querySelector('.ui-navbar__panel'))) };
    });
    // Collapsed by type three times the bar's width (as the widening check derives it), then opened.
    const collapsed = async (q) => {
      await frames(q);
      await q.evaluate(() => { const bar = document.querySelector('.ui-navbar'), items = bar.querySelector('.ui-navbar__items');
        const px = parseFloat(getComputedStyle(items).fontSize) * 3 * bar.clientWidth / items.getBoundingClientRect().width;
        const sheet = new CSSStyleSheet(); sheet.replaceSync(`.ui-navbar__items { font-size: ${px}px; }`); document.adoptedStyleSheets = [...document.adoptedStyleSheets, sheet]; });
      await q.waitForFunction(() => document.querySelector('.ui-navbar').classList.contains('ui-navbar--collapsed'), null, { timeout: 3000 });
      await q.locator('.ui-navbar__toggle').click(); await q.waitForTimeout(150);
      return starts(q);
    };
    const errs = [], at = async (width, path) => { const [q, e] = await pageAt(width, path); errs.push(...e); return q; };
    const n = await at(360, '/aligned'); await n.locator('.ui-navbar__toggle').click(); await n.waitForTimeout(150);
    const narrow = await starts(n); await n.close();
    const w = await at(1100, '/aligned'); const wide = await collapsed(w); await w.close();
    const t = await at(1100, '/aligned/themed'); const themed = await collapsed(t); await t.close();
    const m = await at(1100, '/measure'); const measure = await collapsed(m); await m.close();
    const mt = await at(1100, '/measure/themed'); const measureThemed = await collapsed(mt); await mt.close();
    const m8 = await at(800, '/measure'); const measure800 = await collapsed(m8); await m8.close();
    const mn = await at(360, '/measure'); await mn.locator('.ui-navbar__toggle').click(); await mn.waitForTimeout(150);
    const measureNarrow = await starts(mn); await mn.close();
    // Beside a 15px scrollbar, in Chromium only (see `scrolling`): a context of its own, native.
    const beside = async (path) => { const c = await scrolling.newContext({ viewport: { width: 1470, height: 740 } }); const b = await c.newPage();
      b.on('pageerror', e => errs.push(String(e))); await b.goto(new URL(path, url).href); const o = await collapsed(b); await c.close(); return o; };
    const scrollbar = scrolling ? await beside('/aligned/tall') : null, measureScrollbar = scrolling ? await beside('/measure/tall') : null;
    return { engine, narrow, wide, themed, scrollbar, measure, measureThemed, measure800, measureNarrow, measureScrollbar, errs };
  }, s => {
    const aligned = [s.narrow, s.wide, s.themed, ...(s.scrollbar ? [s.scrollbar] : [])], measure = [s.measure, s.measureThemed, s.measure800, s.measureNarrow, ...(s.measureScrollbar ? [s.measureScrollbar] : [])];
    const one = (o, at) => o.brand === at && o.link === at && o.more === at && o.end === at;
    return s.errs.length === 0 && [...aligned, ...measure].every(o => o.sides[0] === o.sides[1] && o.sides[2] === o.sides[3])
      // :aligned, main's text: (1100 - 768) / 2 + 16; a host's (1100 - 640) / 2 + 24; beside the scrollbar (1455 - 768) / 2 + 16.
      && aligned.every(o => one(o, o.text)) && s.narrow.text === 16 && s.wide.text === 182 && s.themed.text === 254
      // :measure, the brand: the column's edge plus the bar's padding (--ui-spacing-md: 1.15rem from 1024, 1rem from 640,
      // 0.85rem below), to the half pixel: 166 + 18.4; (1100 - 640) / 2 + 18.4; 16 + 16; 0 + 13.6; (1455 - 768) / 2 + 18.4.
      && one(s.measure, 184.5) && one(s.measureThemed, 248.5) && one(s.measure800, 32) && one(s.measureNarrow, 13.5)
      && (s.engine === 'chromium' ? s.scrollbar.cw === 1455 && s.scrollbar.text === 359.5 && s.measureScrollbar.cw === 1455 && one(s.measureScrollbar, 362)
                                  : s.scrollbar === null && s.measureScrollbar === null);
  });
  await check('navbar: under :aligned, items that outgrow the column by a little collapse it', async () => {
    const [q, errs] = await pageAt(1470, '/aligned'); await frames(q);
    // Type that makes the items about 60px wider than the room the column leaves them.
    const room = await q.evaluate(() => {
      const bar = document.querySelector('.ui-navbar'), items = bar.querySelector('.ui-navbar__items'), cs = getComputedStyle(bar);
      const content = bar.clientWidth - parseFloat(cs.paddingLeft) - parseFloat(cs.paddingRight);
      const used = [...bar.children].filter(c => c.checkVisibility()).reduce((a, c) => a + c.getBoundingClientRect().width, 0);
      const fs = parseFloat(getComputedStyle(items).fontSize), iw = items.getBoundingClientRect().width, px = fs * (iw + content - used + 60) / iw;
      const before = bar.classList.contains('ui-navbar--collapsed');
      const sheet = new CSSStyleSheet(); sheet.replaceSync(`.ui-navbar__items { font-size: ${px}px; }`); document.adoptedStyleSheets = [...document.adoptedStyleSheets, sheet];
      return { content, used, px, before };
    });
    const after = await q.waitForFunction(() => document.querySelector('.ui-navbar').classList.contains('ui-navbar--collapsed'), null, { timeout: 3000 }).then(() => true, () => false);
    await q.close(); return { ...room, after, errs };
  }, s => !s.before && s.content === 736 && s.used > 0 && s.after && s.errs.length === 0);
  await check('navbar: sticky, its header stays at the top as the page scrolls, and a jump to a section lands below it', async () => {
    const [q, errs] = await pageAt(1024, '/');
    const s = await q.evaluate(async () => {
      const header = document.querySelector('.wb-header'), frame = () => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r)));
      scrollTo(0, 2000); await frame(); const scrolledTop = header.getBoundingClientRect().top, scrolled = scrollY;
      // A section from the middle, so the page can scroll it to the top: one near the end would sit low whatever the padding.
      const all = [...document.querySelectorAll('main section[id]')], target = all[Math.floor(all.length / 2)];
      scrollTo(0, 0); await frame(); location.hash = target.id; await frame();
      return { scrolled, scrolledTop, targetTop: target.getBoundingClientRect().top, headerBottom: header.getBoundingClientRect().bottom, y: scrollY };
    });
    await q.close(); return { ...s, errs };
  }, s => s.scrolled > 0 && Math.abs(s.scrolledTop) <= 0.5 && s.y > 0 && s.targetTop >= s.headerBottom - 0.5 && s.errs.length === 0);
  await check('navbar: opened narrow, a resize that stays below its breakpoint leaves it open', async () => {
    const [q, errs] = await pageAt(360, '/');
    await q.locator('.ui-navbar__toggle').click(); await q.waitForTimeout(150);
    await q.setViewportSize({ width: 420, height: 700 });
    // Read once the resize has been fitted: observed in one frame, fitted in the next. A fixed
    // wait would read an open panel a stalled frame had yet to close.
    await q.waitForFunction(() => innerWidth === 420, null, { timeout: 5000, polling: 50 }); await frames(q); await q.waitForTimeout(250);
    const open = await q.evaluate(() => document.getElementById('g-nav').matches(':popover-open')); await q.close(); return { open, errs };
  }, s => s.open && s.errs.length === 0);
  // Icons, judged by their pixels at two device pixels a CSS pixel against a swatch of the colour
  // their rule names, painted on the same page by the same engine: equal bytes, no tolerance. A
  // pixel wholly inside a stroke at any angle needs a stroke 1.5·√2 = 2.13 device pixels wide (at
  // 45°); Lucide's is 2 units of 24, so a 20px icon's is 3.33 there and 1.67 at one: `stroke` is
  // that width, measured on each icon's own box.
  const iconPage = async (path, width, opts = {}) => {
    const q = await fresh(true, { deviceScaleFactor: 2, reducedMotion: 'reduce', ...opts }); const errs = []; q.on('pageerror', e => errs.push(String(e)));
    await q.setViewportSize({ width, height: 740 }); const resp = await q.goto(new URL(path, url).href); return [q, errs, resp];
  };
  const swatch = async (q, colour) => {
    await q.evaluate(c => { const d = document.createElement('div'); d.id = '__swatch';
      Object.assign(d.style, { position: 'fixed', top: '0', left: '0', width: '20px', height: '20px', zIndex: '2147483647', background: c, forcedColorAdjust: 'none' });
      document.body.append(d); }, colour);
    const img = pixels(await q.locator('#__swatch').screenshot()); await q.evaluate(() => document.getElementById('__swatch').remove());
    return img.at(img.w >> 1, img.h >> 1);
  };
  // The symbol an icon names, read from the sprite the page fetched, and the box its paths draw in
  // the symbol's own units: where the mark must stand, whatever colour it is painted.
  const iconInfo = (el, ctx) => el.evaluate(async (e, ctx) => {
    const r = e.getBoundingClientRect(), use = e.querySelector('use'), abs = use && new URL(use.href.baseVal, location.href);
    const src = abs && abs.href.split('#')[0], id = abs && abs.hash.slice(1), cache = (window.__sprites = window.__sprites || {});
    if (src && !(src in cache)) { const res = await fetch(src); cache[src] = { ok: res.ok, text: res.ok ? await res.text() : '' }; }
    let geo = null;
    if (src && cache[src].ok) {
      const sym = new DOMParser().parseFromString(cache[src].text, 'image/svg+xml').getElementById(id);
      if (sym) { const NS = 'http://www.w3.org/2000/svg', box = document.createElementNS(NS, 'svg'), g = document.createElementNS(NS, 'g');
        box.setAttribute('viewBox', sym.getAttribute('viewBox')); [...sym.childNodes].forEach(n => g.append(document.importNode(n, true)));
        box.append(g); document.body.append(box); const b = g.getBBox(); box.remove();
        geo = { x: b.x, y: b.y, w: b.width, h: b.height, units: +sym.getAttribute('viewBox').trim().split(/\s+/)[2] }; } }
    return { w: r.width, h: r.height, id, spriteOk: !!(src && cache[src].ok), geo, ctx: ctx ? getComputedStyle(ctx === 'parent' ? e.parentElement : e.closest(ctx)).color : null };
  }, ctx);
  // How many of an icon's pixels are exactly `want`, as drawn and with the icon made transparent,
  // and whether those pixels stand where its symbol's paths do: inside the paths' box grown by half
  // a stroke, reaching within one stroke of each of its edges (a pixel either side for rounding).
  const inkOf = async (q, sel, spec, want = null) => {
    const el = q.locator(sel).first();
    if (await el.count() === 0) return { sel, missing: true };
    await el.scrollIntoViewIfNeeded();
    const info = await iconInfo(el, spec.ctx);
    want = want || await swatch(q, spec.token ? `var(${spec.token})` : info.ctx);
    const shot = async () => pixels(await el.screenshot({ animations: 'disabled' }));
    const shown = await shot(); await el.evaluate(e => { e.style.opacity = '0'; });
    const hidden = await shot(); await el.evaluate(e => { e.style.opacity = ''; });
    let ink = 0, hiddenInk = 0, own = 0, x0 = Infinity, x1 = -1, y0 = Infinity, y1 = -1;
    for (let y = 0; y < shown.h; y++) for (let x = 0; x < shown.w; x++) {
      const under = y < hidden.h && x < hidden.w ? hidden.at(x, y) : null;
      if (shown.at(x, y) === want) { ink++; x0 = Math.min(x0, x); x1 = Math.max(x1, x); y0 = Math.min(y0, y); y1 = Math.max(y1, y); if (under !== want) own++; }
      if (under === want) hiddenInk++; }
    const g = info.geo, s = g && shown.w / g.units, sw = 2 * s;
    const fits = !!g && ink > 0 && [[x0, x1, g.x, g.w], [y0, y1, g.y, g.h]].every(([a, b, o, l]) => {
      const lo = o * s, hi = (o + l) * s; return a >= lo - sw / 2 - 1 && a <= lo + sw + 1 && b <= hi + sw / 2 + 1 && b >= hi - sw - 1; });
    return { sel, id: info.id, want, ink, hiddenInk, own, fits, spriteOk: info.spriteOk, stroke: +(info.w * 2 * 2 / 24).toFixed(2), ctx: info.ctx };
  };
  // What each icon is painted in: a palette token where its rule names one, else the colour of the
  // element it stands in, since it follows `currentColor`.
  const inkedIcons = {
    '/ 1024': [['#g-icons > .ui-icon:first-child', { ctx: '#g-icons' }],
               ['.ui-notice--ok:not(.ui-alert) > .ui-icon', { token: '--ui-success-ink' }],
               ['.ui-notice--error > .ui-icon', { token: '--ui-danger-ink' }],
               ['.ui-alert.ui-notice--warning > .ui-icon', { token: '--ui-warning-ink' }],
               ['.ui-alert.ui-notice--warning .ui-close > .ui-icon', { ctx: '.ui-close' }]],
    '/toasts 1024': [['#g-toast-top-start > .ui-icon', { token: '--ui-on-success' }], ['#g-toast-top-center > .ui-icon', { token: '--ui-on-info' }],
                     ['#g-toast-top-end > .ui-icon', { token: '--ui-on-warning' }], ['#g-toast-middle-start > .ui-icon', { token: '--ui-on-danger' }],
                     ['#g-toast-middle-center > .ui-icon', { token: '--ui-success-ink' }], ['#g-toast-middle-end > .ui-icon', { token: '--ui-info-ink' }],
                     ['#g-toast-bottom-start > .ui-icon', { token: '--ui-warning-ink' }], ['#g-toast-bottom-center > .ui-icon', { token: '--ui-danger-ink' }]],
    '/ 360': [['.ui-navbar__toggle > .ui-icon', { ctx: '.ui-navbar__toggle' }]] };
  // The carousel's chevrons exist only once its script has drawn its buttons, so they are judged
  // by checks of the carousel's own: a release without that section must not fail the others.
  const chevronIcons = { '/ 1024': [['.ui-carousel__prev > .ui-icon', { ctx: '.ui-carousel__prev' }],
                                    ['.ui-carousel__next > .ui-icon', { ctx: '.ui-carousel__next' }]] };
  // The gallery's own toasts stand fixed over the page, over the icons read there (measured): on
  // `/` they are taken away first, and the toasts' icons are read on /toasts.
  const iconsAt = async (at, opts) => { const [path, width] = at.split(' '), [q, errs] = await iconPage(path, +width, opts);
    if (path === '/') await q.evaluate(() => document.querySelectorAll('.ui-toasts').forEach(t => t.remove()));
    return [q, errs]; };
  const inkFailures = (row, where) => [
    row.missing && `${where} ${row.sel}: not on the page`,
    !row.missing && !row.spriteOk && `${where} ${row.sel}: the sprite it names did not load`,
    !row.missing && row.stroke < 2.13 && `${where} ${row.sel}: a stroke of ${row.stroke} device pixels, too thin to hold one pixel of its ink`,
    !row.missing && row.hiddenInk !== 0 && `${where} ${row.sel}: ${row.hiddenInk} pixels of ${row.want} with the icon transparent — its ground carries the ink`,
    !row.missing && row.ink === 0 && `${where} ${row.sel} (${row.id}): no pixel in ${row.want}`,
    !row.missing && row.ink > 0 && !row.fits && `${where} ${row.sel} (${row.id}): its ink stands outside its symbol's paths`].filter(Boolean);
  const inkRows = async (table) => {
    const failed = [], rows = {};
    for (const scheme of ['light', 'dark']) for (const [at, icons] of Object.entries(table)) {
      const [q, errs] = await iconsAt(at, { colorScheme: scheme });
      if ((await q.evaluate(() => matchMedia('(prefers-color-scheme: dark)').matches)) !== (scheme === 'dark')) failed.push(`${scheme} ${at}: the page is not in that scheme`);
      // Read before any shot: in WebKit each of Playwright's screenshots adds a <style> the policy
      // refuses (measured: one style-src-elem per shot, whatever its options), the harness's own.
      await frames(q); const csp = await q.evaluate(() => [...window.__csp]);
      for (const [sel, spec] of icons) {
        const row = await inkOf(q, sel, spec); rows[`${scheme} ${at} ${sel}`] = row; failed.push(...inkFailures(row, `${scheme} ${at}`));
      }
      await q.close();
      if (errs.length || csp.length) failed.push(`${scheme} ${at}: errors ${errs.join('; ')} policy ${csp.join(' ')}`);
    }
    return { failed, rows: Object.keys(rows).length };
  };
  await check('icon: each one the kit and the gallery draw paints its mark in its rule\'s ink, light and dark', () => inkRows(inkedIcons),
    s => s.failed.length === 0 && s.rows === 2 * Object.values(inkedIcons).flat().length);
  // Forced colours: an svg keeps an author's colour there (its UA rule), so the kit lets it take the
  // system's; each icon is then painted in the colour forced on what it stands in, and no kind's ink
  // survives. Chromium alone emulates forced colours; WebKit has nothing to emulate them with.
  const forcedRows = async (table) => {
    const failed = []; let rows = 0;
    for (const scheme of ['light', 'dark']) for (const at of Object.keys(table)) {
      const [q, errs] = await iconsAt(at, { colorScheme: scheme });
      const inks = {}; for (const [sel, spec] of table[at]) if (spec.token) inks[sel] = await swatch(q, `var(${spec.token})`);
      await q.emulateMedia({ forcedColors: 'active' }); await frames(q);
      if (!(await q.evaluate(() => matchMedia('(forced-colors: active)').matches))) failed.push(`${scheme} ${at}: forced colours are not active`);
      for (const [sel, spec] of table[at]) {
        const row = await inkOf(q, sel, { ctx: 'parent' }); rows++; failed.push(...inkFailures(row, `forced ${scheme} ${at}`));
        if (inks[sel] && inks[sel] !== row.want) { const kept = await inkOf(q, sel, {}, inks[sel]);
          if (kept.own > 0) failed.push(`forced ${scheme} ${at} ${sel}: ${kept.own} of its pixels still in its ink ${inks[sel]}`); }
      }
      await q.close(); if (errs.length) failed.push(`${scheme} ${at}: ${errs.join('; ')}`);
    }
    return { failed, rows };
  };
  await check('icon: under forced colours each one is painted in the colour forced on what it stands in, and no kind\'s ink survives',
    async () => engine === 'chromium' ? forcedRows({ '/ 1024': inkedIcons['/ 1024'], '/toasts 1024': inkedIcons['/toasts 1024'] }) : { engine, failed: [], rows: 0 },
    s => s.failed.length === 0 && (s.engine === 'webkit' || s.rows === 2 * (inkedIcons['/ 1024'].length + inkedIcons['/toasts 1024'].length)));
  await check('carousel: its Previous and Next draw their chevrons in their button\'s ink, light and dark, and under forced colours in the colour forced on it', async () => {
    const ink = await inkRows(chevronIcons), forced = engine === 'chromium' ? await forcedRows(chevronIcons) : { failed: [], rows: 0 };
    return { failed: [...ink.failed, ...forced.failed], rows: ink.rows, forcedRows: forced.rows };
  }, s => s.failed.length === 0 && s.rows === 4 && s.forcedRows === (engine === 'chromium' ? 4 : 0));
  // Right to left: an icon drawn with :flip? is mirrored, one without it is not. A mirror is not
  // the same pixels flipped (measured: the scaled stroke rasterises differently, 78 pixels apart in
  // Chromium, 1 in WebKit), so a chevron's direction is read from its ink: the apex is the side whose
  // outermost column of ink is the shorter. An icon with no mirror in force is the very same pixels
  // with its scale taken away, so the kind's icon is compared byte for byte.
  await check('carousel: under rtl its chevrons, drawn with :flip?, are mirrored and point the other way, and an icon without :flip? is not', async () => {
    const [q, errs] = await iconsAt('/ 1024', {}), failed = [];
    const same = (a, b) => a.w === b.w && a.h === b.h && Array.from({ length: a.h }, (_, y) => y).every(y => { for (let x = 0; x < a.w; x++) if (a.at(x, y) !== b.at(x, y)) return false; return true; });
    const points = (img) => { const g = img.at(0, 0), cols = [];
      for (let x = 0; x < img.w; x++) { let t = Infinity, b = -1; for (let y = 0; y < img.h; y++) if (img.at(x, y) !== g) { t = Math.min(t, y); b = Math.max(b, y); } if (b >= 0) cols.push(b - t); }
      return cols.length < 2 ? 'nowhere' : cols[0] < cols[cols.length - 1] ? 'left' : cols[0] > cols[cols.length - 1] ? 'right' : 'neither'; };
    const pair = async (sel) => { const el = q.locator(sel).first(); await el.scrollIntoViewIfNeeded();
      const dir = await el.evaluate(e => e.matches(':dir(rtl)')), a = pixels(await el.screenshot({ animations: 'disabled' }));
      await el.evaluate(e => e.style.setProperty('scale', 'none', 'important')); const b = pixels(await el.screenshot({ animations: 'disabled' }));
      await el.evaluate(e => e.style.removeProperty('scale')); return { a, b, dir }; };
    const icons = { prev: '.ui-carousel__prev > .ui-icon', next: '.ui-carousel__next > .ui-icon', kind: '.ui-notice--ok:not(.ui-alert) > .ui-icon' };
    const seen = {};
    for (const [n, sel] of Object.entries(icons)) { const { a, b } = await pair(sel); seen['ltr ' + n] = points(a); if (!same(a, b)) failed.push(`ltr ${n}: a scale in force`); }
    await q.evaluate(() => { document.documentElement.dir = 'rtl'; }); await frames(q);
    for (const n of ['prev', 'next']) { const { a, b, dir } = await pair(icons[n]); seen['rtl ' + n] = points(a); seen['rtl ' + n + ' unscaled'] = points(b);
      if (!dir) failed.push(`rtl ${n}: not :dir(rtl)`); }
    { const { a, b } = await pair(icons.kind); if (!same(a, b)) failed.push('rtl kind: mirrored, without :flip?'); }
    // The comparison can tell: the kind's icon given the flip class is no longer the same pixels.
    await q.evaluate(s => document.querySelector(s).classList.add('ui-icon--flip'), icons.kind);
    { const { a, b } = await pair(icons.kind); if (same(a, b)) failed.push('rtl kind with ui-icon--flip: the same pixels, so a mirror cannot be seen'); }
    for (const [k, want] of [['ltr prev', 'left'], ['ltr next', 'right'], ['rtl prev', 'right'], ['rtl next', 'left'], ['rtl prev unscaled', 'left'], ['rtl next unscaled', 'right']])
      if (seen[k] !== want) failed.push(`${k}: points ${seen[k]}, where it should point ${want}`);
    await q.close(); return { failed, seen, errs };
  }, s => s.failed.length === 0 && s.errs.length === 0
        && s.seen['ltr prev'] === 'left' && s.seen['ltr next'] === 'right' && s.seen['rtl prev'] === 'right' && s.seen['rtl next'] === 'left'
        && s.seen['rtl prev unscaled'] === 'left' && s.seen['rtl next unscaled'] === 'right');
  // Every <use> on every page names a symbol the sprite it points at holds, read from that sprite as
  // the server answered it. The kit refuses an unknown name when it renders; this sees the path,
  // the fragment and the file served. The control: an absent id is named, and paints nothing.
  const usesOf = (q) => q.evaluate(async () => {
    const uses = [...document.querySelectorAll('use')].map(u => new URL(u.href.baseVal, location.href)), ids = {};
    for (const src of new Set(uses.map(u => u.href.split('#')[0]))) { const res = await fetch(src);
      ids[src] = res.ok ? [...new DOMParser().parseFromString(await res.text(), 'image/svg+xml').querySelectorAll('symbol')].map(s => s.id) : null; }
    return { count: uses.length, paths: [...new Set(uses.map(u => u.pathname))], named: [...new Set(uses.map(u => u.hash.slice(1)))],
      missing: [...new Set(uses.filter(u => !(ids[u.href.split('#')[0]] || []).includes(u.hash.slice(1))).map(u => u.hash.slice(1)))] }; });
  await check('icon: every <use> on every gallery page names a symbol of the sprite it points at, and an absent one is named and paints nothing', async () => {
    const failed = [], named = new Set(), kit = ['x', 'menu', 'chevron-left', 'chevron-right', 'circle-check', 'info', 'triangle-alert', 'circle-x', 'star', 'arrow-right'];
    for (const path of ['/', '/second', '/third', '/toasts', '/lists', '/cards', '/nav', '/aside', '/aside/bare', '/no-items', '/sections']) {
      const [q, errs] = await pageAt(1024, path), u = await usesOf(q); await q.close();
      if (u.missing.length) failed.push(`${path}: ${u.missing.join(', ')} not in the sprite`);
      // web-base's sprite of the icons, under a release's fingerprint when one serves it: an SVG
      // of another group is an <img>, never a <use>.
      if (u.paths.some(p => !/^\/wb\/svg\/icons\.lucide(\.[0-9a-f]{8})?\.svg$/.test(p))) failed.push(`${path}: a sprite at ${u.paths.join(', ')}`);
      if (errs.length) failed.push(`${path}: ${errs.join('; ')}`);
      u.named.forEach(n => named.add(n));
    }
    const unseen = kit.filter(n => !named.has(n)); if (unseen.length) failed.push(`never drawn: ${unseen.join(', ')}`);
    const [q] = await pageAt(1024, '/');
    await q.evaluate(() => { const src = document.querySelector('#g-icons use').href.baseVal.split('#')[0], d = document.createElement('p');
      d.innerHTML = `<svg id="g-absent" class="ui-icon" aria-hidden="true"><use href="${src}#no-such-icon"></use></svg>`; document.querySelector('main').prepend(d); });
    const control = await usesOf(q), img = pixels(await q.locator('#g-absent').screenshot()); await q.close();
    let marked = 0; for (let y = 0; y < img.h; y++) for (let x = 0; x < img.w; x++) if (img.at(x, y) !== img.at(0, 0)) marked++;
    return { failed, named: named.size, control: control.missing, marked };
  }, s => s.failed.length === 0 && s.control.length === 1 && s.control[0] === 'no-such-icon' && s.marked === 0);
  // An SVG of a group other than icons/ keeps its own colours: the same pixels light and dark,
  // where an icon follows the text's ink and changes; its gradient drawn by an <img> of its view
  // in web-base's stack — through a <use> of another file WebKit draws no gradient (measured); and the edge :border? asks for is the kit's strong border, 1px,
  // which kit_test audits at 3:1 against every ground. The controls: the icon beside it changes
  // between the schemes, and the SVG without :border? has no edge at all.
  await check('svg: one of another group is drawn in its own colours, its gradient too, the same light and dark; :border? adds the kit\'s strong edge', async () => {
    const shots = {}, failed = [], seen = {};
    for (const scheme of ['light', 'dark']) {
      const [q, errs] = await iconsAt('/ 1024', { colorScheme: scheme, steady: true }); await frames(q);
      const plain = q.locator('#g-svgs > .ui-svg').nth(0), edged = q.locator('#g-svgs > .ui-svg').nth(1);
      await plain.scrollIntoViewIfNeeded();
      seen[scheme] = await q.evaluate(() => { const [a, b] = document.querySelectorAll('#g-svgs > .ui-svg'), d = document.createElement('div');
        d.style.setProperty('color', 'var(--ui-border-strong)'); document.body.append(d); const strong = getComputedStyle(d).color; d.remove();
        const edge = (e) => { const c = getComputedStyle(e); return [c.borderTopWidth, c.borderTopStyle, c.borderTopColor].join(' '); };
        return { plain: edge(a), edged: edge(b), strong, box: [a.getBoundingClientRect().width, a.getBoundingClientRect().height],
                 imgs: [a, b].map(e => e.tagName === 'IMG' && /^\/wb\/svg\/scenes(\.[0-9a-f]{8})?\.svg#sunrise$/.test(new URL(e.src).pathname + new URL(e.src).hash) && e.naturalWidth > 0) }; });
      // The image, not its box: at a fractional y each engine draws it snapped to the nearest
      // whole pixel (measured: 639.156 → 639 in WebKit, 638.875 → 639 in Chromium), where an
      // element's screenshot rounds outward and takes a 33rd row of the page's ground.
      const at = await plain.evaluate(e => { const r = e.getBoundingClientRect(); return { x: Math.round(r.x), y: Math.round(r.y), width: r.width, height: r.height }; });
      const img = pixels(await q.screenshot({ clip: at, animations: 'disabled' })), colours = new Set();
      for (let y = 0; y < img.h; y++) for (let x = 0; x < img.w; x++) colours.add(img.at(x, y));
      // The sky's top row covers the first 1/32 of its gradient, sampled at the row's centre: from
      // the first stop to 1/32 of the way to the last, a pixel of rounding either side.
      const sun = await swatch(q, '#ffd966'), snow = await swatch(q, '#ffffff');
      const [s0, s1, top] = [await swatch(q, '#1d4e89'), await swatch(q, '#f6b26b'), img.at(img.w >> 1, 0)].map(c => c.split(',').map(Number));
      const inBand = top.every((v, i) => { const lo = Math.min(s0[i], s0[i] + (s1[i] - s0[i]) / 32), hi = Math.max(s0[i], s0[i] + (s1[i] - s0[i]) / 32); return v >= lo - 1 && v <= hi + 1; });
      // Its gradient, drawn: the sky runs from #1d4e89 to #f6b26b over 32 units, its red rising
      // 217 over 32 rows — more than one level a row at any scale — so down column 4, clear of
      // the sun (x 17-31) and above the snow (from row 24), the red rises row by row. A flat sky
      // rises nowhere; one drawn upside down falls.
      const scale = img.h / 32, rises = [];
      for (let y = 1; y < 24 * scale; y++) rises.push(Number(img.at(4 * scale, y).split(',')[0]) > Number(img.at(4 * scale, y - 1).split(',')[0]));
      const flatAt = rises.indexOf(false);
      shots[scheme] = { img, colours: colours.size, sun: colours.has(sun), snow: colours.has(snow), top: inBand, topSeen: top.join(','), flatAt, rows: rises.length,
                        icon: pixels(await q.locator('#g-icons > .ui-icon').first().screenshot({ animations: 'disabled' })) };
      await q.close(); if (errs.length) failed.push(`${scheme}: ${errs.join('; ')}`);
    }
    const same = (a, b) => a.w === b.w && a.h === b.h && Array.from({ length: a.h }, (_, y) => y).every(y => { for (let x = 0; x < a.w; x++) if (a.at(x, y) !== b.at(x, y)) return false; return true; });
    for (const scheme of ['light', 'dark']) { const s = shots[scheme], e = seen[scheme];
      if (!s.sun || !s.snow || !s.top) failed.push(`${scheme}: its own colours not all drawn — sun ${s.sun}, snow ${s.snow}, sky's top ${s.top} (${s.topSeen})`);
      if (s.rows < 23 || s.flatAt !== -1) failed.push(`${scheme}: no gradient drawn — down column 4 the sky's red stops rising at row ${s.flatAt} of ${s.rows}`);
      if (e.box[0] !== 48 || e.box[1] !== 32) failed.push(`${scheme}: a box of ${e.box}, not the 48×32 it was given`);
      if (!e.imgs.every(Boolean)) failed.push(`${scheme}: not both an <img> of scenes' stack at #sunrise, loaded: ${e.imgs}`);
      if (!/^0px none /.test(e.plain)) failed.push(`${scheme}: an edge without :border?: ${e.plain}`);
      if (e.edged !== `1px solid ${e.strong}`) failed.push(`${scheme}: the edge with :border? is ${e.edged}, not 1px solid ${e.strong}`); }
    const own = same(shots.light.img, shots.dark.img), iconMoved = !same(shots.light.icon, shots.dark.icon);
    const rowsApart = []; { const a = shots.light.img, b = shots.dark.img;
      if (a.w === b.w && a.h === b.h) for (let y = 0; y < a.h; y++) for (let x = 0; x < a.w; x++) if (a.at(x, y) !== b.at(x, y)) { rowsApart.push(y); break; } }
    if (!own) failed.push(`the SVG is drawn differently light and dark, rows ${rowsApart.join(' ') || 'of another size'} of ${shots.light.img.h}: its colours are not its own, or the clip took the page's ground`);
    if (!iconMoved) failed.push('control: the icon beside it is the same pixels light and dark, so a change could not be seen');
    return { failed, colours: shots.light.colours, own, iconMoved, strong: [seen.light.strong, seen.dark.strong] };
  }, s => s.failed.length === 0 && s.own && s.iconMoved && s.strong[0] !== s.strong[1]);
  // Under the template's policy the same-origin sprite loads with no directive objecting, and its
  // icons paint; the witness that an objection would be heard is an image from another origin, which
  // the policy refuses. Measured and pinned (2026-12-13): a <use> pointing at another origin paints
  // nothing in either engine and no directive objects to it — the same-origin rule of <use> stops it
  // before the policy is asked (Chromium asks the network and is refused by origin; WebKit never asks).
  await check('icon: under the template\'s policy the sprite loads unobjected; a sprite of another origin paints nothing, by origin and not by the policy', async () => {
    const [q, errs, resp] = await iconPage('/', 1024), asked = []; q.on('request', r => asked.push(r.url()));
    const policy = (await resp.allHeaders())['content-security-policy'] || '';
    // Every reading of the policy's reports comes before the first shot: in WebKit each of
    // Playwright's screenshots adds a <style> the policy refuses (measured), the harness's own.
    await frames(q); const before = await q.evaluate(() => [...window.__csp]);
    const other = new URL(url); other.hostname = other.hostname === 'localhost' ? '127.0.0.1' : 'localhost';
    const at = (path) => other.origin + path;
    // The icons' sprite as the page names it: a release serves it under its fingerprint alone.
    const sprite = await q.evaluate(() => new URL(document.querySelector('#g-icons use').href.baseVal, location.href).pathname);
    const serves = (await q.request.get(at(sprite))).status();
    await q.evaluate(src => { const d = document.createElement('p'); d.innerHTML = `<svg id="g-foreign" class="ui-icon" aria-hidden="true"><use href="${src}#star"></use></svg>`; document.querySelector('main').prepend(d); },
                     at(sprite));
    await q.waitForTimeout(1000); const foreignPolicy = await q.evaluate(() => [...window.__csp]);
    await q.evaluate(src => { const i = document.createElement('img'); i.alt = ''; i.src = src; document.querySelector('main').prepend(i); }, at('/ui/missing.png'));
    await q.waitForTimeout(500); const control = await q.evaluate(() => [...window.__csp]);
    const img = pixels(await q.locator('#g-foreign').screenshot()); let marked = 0;
    for (let y = 0; y < img.h; y++) for (let x = 0; x < img.w; x++) if (img.at(x, y) !== img.at(0, 0)) marked++;
    const star = await inkOf(q, '#g-icons > .ui-icon:first-child', { ctx: '#g-icons' }); await q.close();
    return { policy: policy.replace(/'nonce-[^']+'/, "'nonce-…'"), before, star: inkFailures(star, '/'), serves, foreignPolicy, marked,
             sprite, foreignAsked: asked.some(u => u.startsWith(other.origin + sprite)), control, errs };
  }, s => s.policy === "default-src 'self'; script-src 'nonce-…'; style-src 'self'; img-src 'self' data:; frame-ancestors 'none'; base-uri 'self'; form-action 'self'"
        && /^\/wb\/svg\/icons\.lucide(\.[0-9a-f]{8})?\.svg$/.test(s.sprite) && s.before.length === 0 && s.star.length === 0 && s.serves === 200 && s.foreignPolicy.length === 0 && s.marked === 0
        && s.control.length === 1 && s.control[0] === 'img-src' && s.errs.length === 0);
  await check('navbar: its toggle a compact button, a target of 24px at least, clear of the bar\'s edges and centred in it', async () => {
    // 24px is WCAG 2.5.8's target. Clear is declared: the scale's smallest step, spacing-xxs, on
    // each side within the bar's row, which is the bar less its one-pixel bottom edge.
    const [q, errs] = await pageAt(360, '/');
    const s = await q.evaluate(() => { const t = document.querySelector('.ui-navbar__toggle').getBoundingClientRect(), b = document.querySelector('.ui-navbar').getBoundingClientRect();
      const d = document.createElement('div'); d.style.setProperty('inline-size', 'var(--ui-spacing-xxs)'); document.body.append(d); const step = d.getBoundingClientRect().width; d.remove();
      return { h: t.height, bar: b.height, step, above: t.top - b.top, below: b.bottom - t.bottom }; });
    await q.close(); return { ...s, errs };
  }, s => s.step > 0 && s.h >= 24 && s.h <= s.bar - 1 - 2 * s.step && Math.abs(s.above - s.below) <= 1.5);
  // A bar with no items (a sign-in page's): its end is the bar's own child, with no panel to sit
  // in. From 48em the expand query already draws an end inline, so the narrow cases carry the
  // new rule's signal; rtl because the end is placed by a logical margin. Narrow, a long brand
  // (squeezed: the one-row claim) fills the row whatever the end's margin, so a short brand
  // with room left over is what shows the end pushed to the inline end. The row is the bar's
  // own min-block-size, read through a probe of that expression, so it follows the tokens; the
  // 0.5px and 1px are sub-pixel rounding (the 1 subtracted below the end is the bar's edge).
  await check('navbar: with no items, its end stands inline at the bar\'s inline end at every width, one row, mirrored under rtl', async () => {
    const out = {}, failed = [];
    for (const [w, dir, path] of [[360, 'ltr', '/no-items'], [360, 'rtl', '/no-items'], [1024, 'ltr', '/no-items'], [1024, 'rtl', '/no-items'],
                                  [360, 'ltr', '/no-items/short'], [360, 'rtl', '/no-items/short']]) {
      const short = path.endsWith('/short'), tag = `${w}/${dir}${short ? '/short' : ''}`;
      const [q, errs] = await pageAt(w, path);
      await q.evaluate((d) => { document.documentElement.dir = d; }, dir); await frames(q);
      const g = await q.evaluate(() => {
        const bar = document.querySelector('.ui-navbar'); if (!bar) return null;
        const r = (e) => { const b = e.getBoundingClientRect(); return { l: b.left, r: b.right, t: b.top, b: b.bottom, w: b.width, h: b.height }; };
        const end = bar.querySelector('.ui-navbar__end'), brand = bar.querySelector('.ui-navbar__brand');
        const d = document.createElement('div'); d.style.setProperty('block-size', 'calc(var(--ui-font-size-xl) * var(--ui-line-height-tight) + 2 * var(--ui-spacing-xs) + 1px)');
        document.body.append(d); const row = d.getBoundingClientRect().height; d.remove();
        const cs = getComputedStyle(bar), ecs = end && getComputedStyle(end);
        const a = end?.querySelector('a'), btn = end?.querySelector('.ui-btn');
        return { row, bar: r(bar), padL: parseFloat(cs.paddingLeft), padR: parseFloat(cs.paddingRight),
          toggles: bar.querySelectorAll('.ui-navbar__toggle').length, panels: bar.querySelectorAll('.ui-navbar__panel, [popover]').length, navs: bar.querySelectorAll('nav').length,
          endOwn: !!end && end.parentElement === bar, end: end && r(end), endPad: ecs && [ecs.paddingTop, ecs.paddingRight, ecs.paddingBottom, ecs.paddingLeft], endDir: ecs?.direction,
          endOver: end ? end.scrollWidth - end.clientWidth : null, a: a && r(a), btn: btn && r(btn),
          brand: brand && r(brand), squeezed: !!brand && brand.scrollWidth > brand.clientWidth };
      });
      await q.close(); out[tag] = g;
      if (errs.length) failed.push(`${tag}: page errors ${errs.join('; ')}`);
      if (!g) { failed.push(`${tag}: no bar on ${path}`); continue; }
      if (g.toggles || g.panels || g.navs) failed.push(`${tag}: a bar with no items draws a toggle (${g.toggles}), a panel (${g.panels}) or a nav (${g.navs})`);
      if (!g.endOwn || !g.a || !g.btn || !(g.a.h > 0 && g.btn.h > 0)) { failed.push(`${tag}: no end of the bar's own holding its link and button (own ${g.endOwn}, link ${!!g.a}, button ${!!g.btn})`); continue; }
      if (g.endDir !== dir) failed.push(`${tag}: the page is not ${dir} (the end reads ${g.endDir})`);
      if (w === 360 && !short && !g.squeezed) failed.push(`${tag}: the brand is not cut short, so the row is not squeezed and staying one row proves nothing`);
      const room = dir === 'ltr' ? g.end.l - g.brand.r : g.brand.l - g.end.r;
      if (short && (g.squeezed || !(room > 0))) failed.push(`${tag}: the short brand leaves no room before the end (cut short ${g.squeezed}, room ${room}), so the end's place proves nothing`);
      const want = dir === 'ltr' ? g.bar.r - g.padR : g.bar.l + g.padL, got = dir === 'ltr' ? g.end.r : g.end.l;
      if (Math.abs(got - want) > 0.5) failed.push(`${tag}: the end is not at the bar's inline end (its ${dir === 'ltr' ? 'right' : 'left'} ${got}, the bar's content edge ${want})`);
      if (g.endPad.some(v => v !== '0px')) failed.push(`${tag}: the end keeps a padding of its own (${g.endPad.join(' ')}), the panel's`);
      if (Math.abs((g.end.t - g.bar.t) - (g.bar.b - 1 - g.end.b)) > 1) failed.push(`${tag}: the end is not centred in the row (${g.end.t - g.bar.t} above, ${g.bar.b - 1 - g.end.b} below)`);
      if (Math.abs(g.bar.h - g.row) > 0.5) failed.push(`${tag}: the bar is ${g.bar.h}px tall, not its one row of ${g.row}px`);
      if (Math.abs((g.a.t + g.a.b) / 2 - (g.btn.t + g.btn.b) / 2) > 1 || (dir === 'ltr' ? g.a.r > g.btn.l : g.btn.r > g.a.l) || g.endOver > 0)
        failed.push(`${tag}: the link and the button are not side by side in the end (link ${g.a.l}..${g.a.r}@${g.a.t}, button ${g.btn.l}..${g.btn.r}@${g.btn.t}, overflow ${g.endOver})`);
      if (dir === 'ltr' ? g.brand.r > g.end.l : g.end.r > g.brand.l) failed.push(`${tag}: the brand and the end overlap or stand in the wrong order (brand ${g.brand.l}..${g.brand.r}, end ${g.end.l}..${g.end.r})`);
    }
    return { out, failed, seen: Object.keys(out).length };
  }, s => s.seen === 6 && s.failed.length === 0);
  // :sections? — the server marks what web-base's nav.js marks, so the script changes nothing on
  // load: each page's marks are read twice, from the HTML the server sent (fetched again) and
  // from the DOM once nav.js has run, and both must equal the rule's answer, written out here.
  const secMarks = async (q) => q.evaluate(() => Object.fromEntries([...document.querySelectorAll('nav[aria-label="Sections"] a')]
    .filter(a => a.getAttribute('aria-current')).map(a => [a.getAttribute('href'), a.getAttribute('aria-current')])));
  const secServed = async (q, path) => q.evaluate(async (path) => {
    const doc = new DOMParser().parseFromString(await (await fetch(path)).text(), 'text/html');
    return Object.fromEntries([...doc.querySelectorAll('nav[aria-label="Sections"] a')]
      .filter(a => a.getAttribute('aria-current')).map(a => [a.getAttribute('href'), a.getAttribute('aria-current')]));
  }, path);
  const sameMarks = (a, b) => JSON.stringify(Object.entries(a).sort()) === JSON.stringify(Object.entries(b).sort());
  await check('navbar sections: on every page the server marks the page or its section as nav.js does, so the script changes nothing', async () => {
    const want = { '/sections': { '/sections': 'page' }, '/sections/items': { '/sections/items': 'page' }, '/sections/items/3': { '/sections/items': 'true' },
      '/sections/docs': { '/sections/docs': 'page' }, '/sections/docs/a/b': { '/sections/docs': 'true' }, '/sections/docsx/1': { '/sections': 'true' } };
    const out = {}, failed = [];
    for (const [path, w] of Object.entries(want)) {
      const [q, errs] = await pageAt(1024, path);
      const dom = await secMarks(q), served = await secServed(q, path); await q.close(); out[path] = { dom, served };
      if (errs.length) failed.push(`${path}: page errors ${errs.join('; ')}`);
      if (!sameMarks(served, w)) failed.push(`${path}: the server marked ${JSON.stringify(served)}, the rule ${JSON.stringify(w)}`);
      if (!sameMarks(dom, w)) failed.push(`${path}: after nav.js the marks are ${JSON.stringify(dom)}, the rule ${JSON.stringify(w)}`);
    }
    return { out, failed, seen: Object.keys(out).length };
  }, s => s.seen === 6 && s.failed.length === 0);
  await check('navbar sections: a link that swaps <main> moves the section mark, with no reload', async () => {
    const [q, errs] = await pageAt(1024, '/sections/items/3');
    await q.evaluate(() => { window.__secLoaded = 1; });
    const before = await secMarks(q);
    await q.locator('main a.sec-to[data-to="/sections/docs/a/b"]').click();
    await q.waitForFunction(() => document.getElementById('sec-label')?.textContent === '/sections/docs/a/b', null, { timeout: 5000, polling: 50 });
    await q.waitForTimeout(150);
    const after = await secMarks(q), same = await q.evaluate(() => window.__secLoaded === 1); await q.close();
    return { before, after, same, errs };
  }, s => sameMarks(s.before, { '/sections/items': 'true' }) && sameMarks(s.after, { '/sections/docs': 'true' }) && s.same && s.errs.length === 0);
  await check('navbar-link out of band: an answer aimed elsewhere replaces the bar\'s link with the very same link, its new text only', async () => {
    const [q, errs] = await pageAt(1024, '/sections/items/3');
    const read = () => q.evaluate(() => { const a = document.querySelectorAll('#items-link'), l = document.querySelector('nav[data-wb-nav="sections"] #items-link');
      return { count: a.length, inTarget: document.querySelectorAll('#sec-bumped a').length, text: l?.textContent ?? null,
        attrs: l ? Object.fromEntries([...l.attributes].map(x => [x.name, x.value])) : null, color: l && getComputedStyle(l).color,
        rail: l && getComputedStyle(l, '::after').opacity }; });
    const before = await read();
    await q.locator('#sec-bump').click();
    // The answer's own part landing says it came back; its out-of-band link is applied in the same
    // swap, so 150 ms later anything else is a failure read and named, never a timeout. Here the
    // item is the section, which navbar-link cannot know: the answer comes unmarked and nav.js
    // marks it, so its ink and rail run the kit's transition back to the current look (measured
    // mid-way in Chromium at 150 ms). The look compared is the one it settles on.
    await q.waitForFunction(() => document.querySelector('#sec-bumped span')?.textContent === 'bumped', null, { timeout: 5000, polling: 50 });
    await q.waitForTimeout(150);
    await q.evaluate(() => Promise.all((document.getElementById('items-link')?.getAnimations({ subtree: true }) ?? []).map(a => a.finished)));
    const after = await read(); await q.close();
    const failed = [], key = (o) => JSON.stringify(Object.entries(o || {}).sort());
    if (before.count !== 1 || before.text !== 'Items (0)' || before.attrs?.['aria-current'] !== 'true') failed.push(`witness: before the bump the bar holds one Items (0) marked as the section (${JSON.stringify(before)})`);
    if (after.inTarget) failed.push(`the link landed in the answer's target, not in the bar: it was not swapped out of band`);
    if (after.count !== 1) failed.push(`${after.count} elements carry the link's id after the swap`);
    if (after.text !== 'Items (2)') failed.push(`the bar's link reads ${JSON.stringify(after.text)}, not the answer's Items (2)`);
    if (key(after.attrs) !== key(before.attrs)) failed.push(`the bar's link changed attributes: ${key(before.attrs)} → ${key(after.attrs)}`);
    if (after.color !== before.color || after.rail !== before.rail) failed.push(`its look changed: ink ${before.color} → ${after.color}, rail ${before.rail} → ${after.rail}`);
    if (errs.length) failed.push(`page errors ${errs.join('; ')}`);
    return { before, after, failed };
  }, s => s.failed.length === 0);
  // On the page the item is, the answer itself must carry the page's mark, read from htmx's
  // HX-Current-URL: nav.js re-marks the chrome after every swap and would hide a missing one, so
  // what is observed is whether the script had to touch the inserted link's aria-current at all.
  await check('navbar-link out of band, on the page its item is: the answer carries the page\'s mark itself, nav.js changes nothing', async () => {
    const [q, errs] = await pageAt(1024, '/sections/items');
    await q.evaluate(() => { window.__marks = [];
      new MutationObserver(rs => rs.forEach(r => { if (r.type === 'attributes' && r.target.id === 'items-link') window.__marks.push([r.oldValue, r.target.getAttribute('aria-current')]); }))
        .observe(document.querySelector('nav[data-wb-nav="sections"]'), { subtree: true, attributes: true, attributeFilter: ['aria-current'], attributeOldValue: true }); });
    const before = await q.evaluate(() => document.getElementById('items-link')?.getAttribute('aria-current') ?? null);
    await q.locator('#sec-bump').click();
    await q.waitForFunction(() => document.querySelector('#sec-bumped span')?.textContent === 'bumped', null, { timeout: 5000, polling: 50 });
    await q.waitForTimeout(150);
    const after = await q.evaluate(() => ({ text: document.getElementById('items-link')?.textContent ?? null, mark: document.getElementById('items-link')?.getAttribute('aria-current') ?? null, touched: window.__marks }));
    await q.close();
    const failed = [];
    if (before !== 'page') failed.push(`witness: on its own page the item is marked page before the bump (${before})`);
    if (after.text !== 'Items (2)') failed.push(`the answer was not swapped into the bar (it reads ${JSON.stringify(after.text)})`);
    if (after.mark !== 'page') failed.push(`the swapped link reads ${after.mark}, not page`);
    if (after.touched.length) failed.push(`nav.js had to mark the answer's link (${JSON.stringify(after.touched)}): the answer came without the page's mark`);
    if (errs.length) failed.push(`page errors ${errs.join('; ')}`);
    return { before, after, failed };
  }, s => s.failed.length === 0);
  // /second's need is wherever its items stop fitting; it is found, not assumed: the narrowest
  // width from its sm breakpoint to the gallery's 768px container at which the bar is inline,
  // swept upward 2px at a time, once per mode. The checks that work around it read it: under
  // it by 10px the bar is collapsed, past it by 20px it is inline. A need under 650px would put
  // that collapse below the sm breakpoint, collapsed by it rather than by the items: those reds.
  let needFound;
  const secondNeed = async () => {
    if (needFound !== undefined) return needFound;
    const [q] = await pageAt(640, '/second'); needFound = null;
    for (let w = 640; w <= 768 && needFound === null; w += 2) {
      await q.setViewportSize({ width: w, height: 740 }); await q.waitForTimeout(100); await frames(q);
      if (await q.evaluate(() => { const l = document.querySelector('.ui-navbar__link').getBoundingClientRect(), b = document.querySelector('.ui-navbar').getBoundingClientRect();
        return l.height > 0 && l.top >= b.top && l.bottom <= b.bottom; })) needFound = w;
    }
    await q.close(); return needFound;
  };
  await check('navbar: past its breakpoint it collapses to its toggle while its items do not fit, inline once they do, and stays one row', async () => {
    const [q, errs] = await pageAt(640, '/second');
    const state = () => q.evaluate(() => { const bar = document.querySelector('.ui-navbar'), t = document.querySelector('.ui-navbar__toggle'), l = document.querySelector('.ui-navbar__link').getBoundingClientRect(), b = bar.getBoundingClientRect();
      return { collapsed: bar.classList.contains('ui-navbar--collapsed'), toggle: getComputedStyle(t).display !== 'none', linkInBar: l.height > 0 && l.top >= b.top && l.bottom <= b.bottom, h: b.height,
        row: parseFloat(getComputedStyle(document.documentElement).scrollPaddingTop) }; });
    // One row is the bar's own row at that width — the brand's line, its padding and the edge,
    // which the sticky bar's scroll padding repeats — and the brand's size is the scale's, which
    // grows past 640px, so the bar is held to the row of each width, never to one height.
    const at = async (w) => { await q.setViewportSize({ width: w, height: 740 }); await q.waitForTimeout(100); await frames(q); return state(); };
    const need = await secondNeed(); if (need !== null) await at(need);
    if (need === null) { await q.close(); return { need, errs }; }
    const fits = await state(), under = await at(need - 6), s600 = await at(600), s320 = await at(320), back = await at(need), wide = await at(1024);
    await q.close(); return { need, fits, under, s600, s320, back, wide, errs };
  }, s => s.need >= 646 && !s.fits.collapsed && !s.fits.toggle && s.under.collapsed && s.under.toggle && !s.under.linkInBar
        && s.s600.toggle && !s.s600.linkInBar && s.s320.toggle && !s.back.collapsed && !s.back.toggle && s.back.linkInBar && s.wide.linkInBar
        && [s.fits, s.under, s.s600, s.s320, s.back, s.wide].every(x => x.row > 0 && Math.abs(x.h - x.row) <= 0.5) && s.errs.length === 0);
  await check('navbar: with a banner above its header and many links, the open panel starts at the bar and ends within the screen', async () => {
    const q = await fresh(); await q.setViewportSize({ width: 320, height: 400 }); await q.goto(url);
    await q.evaluate(() => { const ban = document.createElement('div'); ban.style.blockSize = '120px'; document.body.prepend(ban);
      const ul = document.querySelector('.ui-navbar__items'), li = ul.querySelector('li');
      for (let i = 0; i < 10; i++) { const c = li.cloneNode(true); c.querySelector('a').removeAttribute('aria-current'); ul.append(c); } });
    await q.locator('.ui-navbar__toggle').click(); await q.waitForTimeout(150);
    const s = await q.evaluate(() => { const p = document.getElementById('g-nav'), r = p.getBoundingClientRect(), b = document.querySelector('.ui-navbar').getBoundingClientRect();
      return { open: p.matches(':popover-open'), under: r.top - b.bottom, barTop: b.top, bottom: r.bottom, vh: innerHeight, overflows: p.scrollHeight > p.clientHeight }; });
    await q.close(); return s;
  }, s => s.open && s.barTop >= 119 && Math.abs(s.under) <= 0.5 && s.bottom <= s.vh + 0.5 && s.overflows);
  // A ResizeObserver loop is reported as a window error event (Chromium), not always as a page error: both are read.
  const growShrink = async (q, w) => { await q.setViewportSize({ width: w, height: 740 }); await q.waitForTimeout(100); await frames(q);
    for (let i = 0; i < 10; i++) {
      await q.evaluate(() => { document.querySelector('.ui-navbar__link[href="/second"]').textContent = 'Second page with a much longer name'; }); await q.waitForTimeout(60);
      await q.evaluate(() => { document.querySelector('.ui-navbar__link[href="/second"]').textContent = 'Second page'; }); await q.waitForTimeout(60);
    } };
  await check('navbar: its items growing and shrinking around the width they need raise no error', async () => {
    const need = await secondNeed(); if (need === null) return { need };
    const [q, errs] = await pageAt(need + 20, '/second');
    for (const w of [need - 10, need - 2, need + 20]) await growShrink(q, w);
    const err = await q.evaluate(() => window.__err); await q.close(); return { need, err, errs };
  }, s => s.need >= 650 && s.err.length === 0 && s.errs.length === 0);
  await check('navbar: wide, an item grown past the row collapses it, and shrunk back while collapsed it is inline again', async () => {
    const [q, errs] = await pageAt(1024, '/second');
    const set = async (t) => { await q.evaluate(t => { document.querySelector('.ui-navbar__link[href="/second"]').textContent = t; }, t); await q.waitForTimeout(100); await frames(q);
      return q.evaluate(() => ({ collapsed: document.querySelector('.ui-navbar').classList.contains('ui-navbar--collapsed'), toggle: document.querySelector('.ui-navbar__toggle').checkVisibility() })); };
    const grown = await set('A second page whose name is far too long to share one row with all the others'), shrunk = await set('X');
    const err = await q.evaluate(() => window.__err); await q.close(); return { grown, shrunk, err, errs };
  }, s => s.grown.collapsed && s.grown.toggle && !s.shrunk.collapsed && !s.shrunk.toggle && s.err.length === 0 && s.errs.length === 0);
  await check('navbar: opened narrow, then widened, its inline panel keeps none of the placement written for the popover', async () => {
    const [q, errs] = await pageAt(360, '/');
    // ui.js closes the panel one frame after the bar's ResizeObserver delivers, which a loaded
    // machine can push past any fixed sleep; each wait ends on the state it waits for, and its
    // deadline only bounds a hang — the verdict reads the state, never the time.
    await q.locator('.ui-navbar__toggle').click();
    const opened = await q.waitForFunction(() => document.getElementById('g-nav').matches(':popover-open'), null, { timeout: 3000 }).then(() => true, () => false);
    await frames(q);
    // ui.js places the popover itself only where it finds no anchor positioning; read with the
    // same predicate, through the page's CSS.supports that each mode patches.
    const { placed, scripted } = await q.evaluate(() => ({ placed: document.getElementById('g-nav').style.length,
      scripted: !(CSS.supports('anchor-name: --a') && CSS.supports('anchor-scope: all')) }));
    await q.setViewportSize({ width: 1024, height: 740 });
    const closed = await q.waitForFunction(() => !document.getElementById('g-nav').matches(':popover-open'), null, { timeout: 3000 }).then(() => true, () => false);
    await frames(q);
    const s = await q.evaluate(() => { const p = document.getElementById('g-nav'), cs = getComputedStyle(p);
      return { inline: p.style.length, max: cs.maxBlockSize, position: cs.position, open: p.matches(':popover-open') }; });
    await q.close(); return { opened, scripted, placed, closed, ...s, errs };
  }, s => s.opened && (s.scripted ? s.placed > 0 : s.placed === 0) && s.closed && s.inline === 0 && s.max === 'none' && s.position === 'static' && !s.open && s.errs.length === 0);
  await check('navbar: when it collapses while a link of its row has the focus, the focus goes to its toggle', async () => {
    const need = await secondNeed(); if (need === null) return { need };
    const [q, errs] = await pageAt(need + 20, '/second');
    await q.keyboard.press('Shift'); await q.evaluate(() => document.querySelector('.ui-navbar__link[href="/"]').focus());
    const before = await q.evaluate(() => document.activeElement.getAttribute('href'));
    await q.setViewportSize({ width: need - 10, height: 740 }); await q.waitForTimeout(100); await frames(q);
    const after = await q.evaluate(() => document.activeElement.className); await q.close(); return { need, before, after, errs };
  }, s => s.need >= 650 && s.before === '/' && /ui-navbar__toggle/.test(s.after) && s.errs.length === 0);
  await check('navbar: collapsed past its breakpoint, its toggle opens the panel and it stays open, through a change of its content too', async () => {
    const need = await secondNeed(); if (need === null) return { need };
    const [q, errs] = await pageAt(need - 10, '/second'); await frames(q);
    const collapsed = await q.evaluate(() => document.querySelector('.ui-navbar').classList.contains('ui-navbar--collapsed'));
    await q.locator('.ui-navbar__toggle').click(); await q.waitForTimeout(1000); await frames(q);
    const opened = await q.evaluate(() => document.getElementById('g-nav').matches(':popover-open'));
    await q.evaluate(() => document.querySelector('.ui-navbar__end').append(document.createElement('span'))); await q.waitForTimeout(300); await frames(q);
    const afterEdit = await q.evaluate(() => document.getElementById('g-nav').matches(':popover-open'));
    const err = await q.evaluate(() => window.__err); await q.close(); return { need, collapsed, opened, afterEdit, err, errs };
  }, s => s.need >= 650 && s.collapsed && s.opened && s.afterEdit && s.err.length === 0 && s.errs.length === 0);
  // E1: the breakpoints are in em, a media query's em being the browser's default font size.
  // Chromium takes that size through CDP (Page.setFontSizes); WebKit has no such setting, so
  // there the check holds the 16px half only. `/` draws its bar from :md, 48em: 768px at 16,
  // 960px at 20. Below it the toggle shows by the query alone — ui.js's fit adds
  // ui-navbar--collapsed only to a bar its query already made inline — so a shown toggle with
  // no class is the breakpoint's doing. Each width is read on a page of its own, the setting
  // made before it loads.
  await check('navbar: its breakpoint follows the reader\'s default font size — below 48em its toggle shows by the query alone, never by fit (Chromium at a 20px default; WebKit has no setting and holds the 16px half only)', async () => {
    const at = async (width, size) => {
      const q = await fresh(); await q.setViewportSize({ width, height: 740 });
      const errs = []; q.on('pageerror', e => errs.push(String(e)));
      if (size) await (await q.context().newCDPSession(q)).send('Page.setFontSizes', { fontSizes: { standard: size } });
      await q.goto(url); await frames(q);
      const s = await q.evaluate(() => {
        const bar = document.querySelector('.ui-navbar'), items = bar.querySelector('.ui-navbar__items'), end = bar.querySelector('.ui-navbar__end');
        const span = document.createElement('span'); span.style.fontSize = 'medium'; document.documentElement.append(span);
        const medium = getComputedStyle(span).fontSize; span.remove();
        return { medium, mq: matchMedia('(min-width: 48em)').matches, toggleShown: getComputedStyle(bar.querySelector('.ui-navbar__toggle')).display !== 'none',
          collapsed: bar.classList.contains('ui-navbar--collapsed'), linkInBar: items.checkVisibility() && items.getBoundingClientRect().height > 0 && !bar.querySelector('.ui-navbar__panel').matches(':popover-open'),
          free: end.firstElementChild.getBoundingClientRect().left - items.getBoundingClientRect().right };
      });
      await q.close(); return { ...s, errs };
    };
    const knob = engine === 'chromium';
    const out = { engine, s760: await at(760), s780: await at(780) };
    if (knob) { out.s950 = await at(950, 20); out.s970 = await at(970, 20);
      // A page after them, with no setting of its own: the size does not leak to the next check.
      const after = await at(780); out.leak = after.medium; }
    return out;
  }, o => {
    const below = (s, size) => s.medium === size && !s.mq && s.toggleShown && !s.collapsed && !s.linkInBar && s.errs.length === 0;
    // 20px between the two widths of each pair, over which no token of the bar changes: room
    // of 20 at the wider one is room at the narrower one, so the query alone made the toggle.
    const above = (s, size) => s.medium === size && s.mq && !s.toggleShown && !s.collapsed && s.linkInBar && s.free >= 20 && s.errs.length === 0;
    return below(o.s760, '16px') && above(o.s780, '16px')
      && (o.engine === 'chromium' ? below(o.s950, '20px') && above(o.s970, '20px') && o.leak === '16px' : o.s950 === undefined);
  });
  await check('navbar: a stylesheet that widens its items collapses it, with no error', async () => {
    const [q, errs] = await pageAt(1100, '/'); await frames(q);
    const before = await q.evaluate(() => document.querySelector('.ui-navbar').classList.contains('ui-navbar--collapsed'));
    // The bar spans the window, so the widening is derived from it: type that makes the items'
    // text three times the bar's width, whatever that width is.
    const scale = await q.evaluate(() => {
      const bar = document.querySelector('.ui-navbar'), items = bar.querySelector('.ui-navbar__items');
      const fs = parseFloat(getComputedStyle(items).fontSize), w = bar.clientWidth, iw = items.getBoundingClientRect().width;
      const px = fs * 3 * w / iw; const sheet = new CSSStyleSheet(); sheet.replaceSync(`.ui-navbar__items { font-size: ${px}px; }`);
      document.adoptedStyleSheets = [...document.adoptedStyleSheets, sheet]; return { fs, w, iw, px };
    });
    await q.waitForTimeout(300); await frames(q);
    const after = await q.evaluate(() => document.querySelector('.ui-navbar').classList.contains('ui-navbar--collapsed'));
    const err = await q.evaluate(() => window.__err); await q.close(); return { before, scale, after, err, errs };
  }, s => !s.before && s.scale.iw > 0 && s.scale.w > 0 && s.after && s.err.length === 0 && s.errs.length === 0);
  await check('navbar: a node added to it and removed in one task raises no error', async () => {
    const [q, errs] = await pageAt(1024, '/'); await frames(q);
    await q.evaluate(() => { const span = document.createElement('span'); document.querySelector('.ui-navbar__end').append(span); span.append(document.createElement('b')); span.remove(); });
    await q.waitForTimeout(300); await frames(q);
    const err = await q.evaluate(() => window.__err); await q.close(); return { err, errs };
  }, s => s.err.length === 0 && s.errs.length === 0);
  await check('navbar: a link\'s text edited in place collapses it when too long and lets it expand when short again', async () => {
    const [q, errs] = await pageAt(1024, '/second'); await frames(q);
    const set = async (t) => { await q.evaluate(t => { document.querySelector('.ui-navbar__link[href="/second"]').firstChild.data = t; }, t); await q.waitForTimeout(150); await frames(q);
      return q.evaluate(() => document.querySelector('.ui-navbar').classList.contains('ui-navbar--collapsed')); };
    const grown = await set('A second page whose name is far too long to share one row with all the others'), shrunk = await set('X');
    const err = await q.evaluate(() => window.__err); await q.close(); return { grown, shrunk, err, errs };
  }, s => s.grown && !s.shrunk && s.err.length === 0 && s.errs.length === 0);
  await check('navbar: a host\'s own inline style on its panel survives the bar fitting itself', async () => {
    const [q, errs] = await pageAt(1024, '/'); await frames(q);
    await q.evaluate(() => document.getElementById('g-nav').style.setProperty('outline-offset', '3px'));
    await q.setViewportSize({ width: 1000, height: 740 }); await q.waitForTimeout(100); await frames(q);
    await q.evaluate(() => document.querySelector('.ui-navbar__end').append(document.createElement('span'))); await q.waitForTimeout(100); await frames(q);
    const kept = await q.evaluate(() => document.getElementById('g-nav').style.getPropertyValue('outline-offset')); await q.close(); return { kept, errs };
  }, s => s.kept === '3px' && s.errs.length === 0);
  await check('navbar: without a brand it still collapses when its items do not fit and expands when they do, with no error', async () => {
    const [q, errs] = await pageAt(1024, '/second'); await frames(q);
    await q.evaluate(() => document.querySelector('.ui-navbar__brand').remove()); await q.waitForTimeout(100); await frames(q);
    const set = async (t) => { await q.evaluate(t => { document.querySelector('.ui-navbar__link[href="/second"]').textContent = t; }, t); await q.waitForTimeout(100); await frames(q);
      return q.evaluate(() => document.querySelector('.ui-navbar').classList.contains('ui-navbar--collapsed')); };
    const grown = await set('A second page whose name is far too long to share one row with all the others'), shrunk = await set('X');
    const err = await q.evaluate(() => window.__err); await q.close(); return { grown, shrunk, err, errs };
  }, s => s.grown && !s.shrunk && s.err.length === 0 && s.errs.length === 0);
  await check('navbar: a collapse leaves alone a focus that was not in its row', async () => {
    const need = await secondNeed(); if (need === null) return { need };
    const [q, errs] = await pageAt(need + 20, '/second'); await frames(q);
    const inline = await q.evaluate(() => !document.querySelector('.ui-navbar').classList.contains('ui-navbar--collapsed'));
    await q.evaluate(() => { const i = document.createElement('input'); i.id = 'outside'; document.querySelector('main').prepend(i); i.focus(); });
    await q.setViewportSize({ width: need - 10, height: 740 }); await q.waitForTimeout(100); await frames(q);
    const s = await q.evaluate(() => ({ collapsed: document.querySelector('.ui-navbar').classList.contains('ui-navbar--collapsed'), focus: document.activeElement.id }));
    await q.close(); return { need, inline, ...s, errs };
  }, s => s.need >= 650 && s.inline && s.collapsed && s.focus === 'outside' && s.errs.length === 0);
  await check('navbar: swaps of the page leave one content observer on its bar', async () => {
    const q = await fresh(); await q.setViewportSize({ width: 1024, height: 740 });
    await q.addInitScript(() => { const observe = MutationObserver.prototype.observe; window.__barObservers = new Set();
      MutationObserver.prototype.observe = function (target, options) { if (target.matches && target.matches('.ui-navbar')) window.__barObservers.add(this); return observe.call(this, target, options); }; });
    // Between /third and /second, pages of no aside, so every link is a swap; /third is the dropdown's.
    await q.goto(new URL('/third', url).href); await frames(q); await q.evaluate(() => { window.__mark = 1; });
    const go = async (path) => { if (path === '/third') { await q.locator('[popovertarget="g-nav-more"]').click(); await q.locator('#g-nav-more a[href="/third"]').click(); }
      else await q.locator(`.ui-navbar__link[href="${path}"]`).click();
      await q.waitForFunction(p => location.pathname === p && document.querySelector('main h2')?.textContent === (p === '/third' ? 'Third page' : 'Second page'), path, { timeout: 5000 }).catch(() => {}); await frames(q); };
    for (const path of ['/second', '/third', '/second']) await go(path);
    const s = await q.evaluate(() => ({ n: window.__barObservers.size, mark: window.__mark, path: location.pathname })); await q.close(); return s;
  }, s => s.mark === 1 && s.path === '/second' && s.n === 1);
  // What each frame paints: a ResizeObserver on a 1px element that every frame's first rAF resizes is
  // delivered after every rAF callback (the kit's deferred fit too) and after layout, just before
  // paint. A frame counts when the bar is drawn inline, overflows or cuts its brand, and lacks the
  // class, once ui.js has started (bar.uiMo): a frame painted before a deferred script runs is no
  // script's to prevent.
  await check('navbar: a page loaded at a width where its items do not fit paints no overflowing frame once ui.js runs', async () => {
    const sampler = `window.__paint=[];(function(){let d,k=0;const ro=new ResizeObserver(()=>{const bar=document.querySelector('.ui-navbar');if(!bar)return;
      const t=bar.querySelector('.ui-navbar__toggle'),b=bar.querySelector('.ui-navbar__brand');
      const over=!t.checkVisibility()&&(bar.scrollWidth>bar.clientWidth||(b&&b.scrollWidth>b.clientWidth))&&!bar.classList.contains('ui-navbar--collapsed');
      window.__paint.push([over?1:0,bar.uiMo?1:0]);});
      (function tick(){if(!d&&document.body){d=document.createElement('div');d.style.setProperty('position','absolute');d.style.setProperty('height','1px');document.body.append(d);ro.observe(d);}
        if(d)d.style.setProperty('width',(1+(k++%2))+'px');requestAnimationFrame(tick);})();})();`;
    const loads = [];
    for (let i = 0; i < 4; i++) {
      const c = await browser.newContext({ viewport: { width: 650, height: 700 } }); await c.addInitScript(base + init); await c.addInitScript(sampler);
      if (process.env.MUT_PATH) { const fs = await import('node:fs'); const body = fs.readFileSync(process.env.MUT_FILE, 'utf8'); await c.route('**' + process.env.MUT_PATH, rt => rt.fulfill({ status: 200, contentType: 'text/javascript', body })); }
      const q = await c.newPage(); await q.goto(new URL('/second', url).href);
      await q.waitForFunction(() => window.__paint.length > 40, null, { timeout: 10000 });
      loads.push(await q.evaluate(() => ({ frames: window.__paint.length, overAfterUi: window.__paint.filter(x => x[0] && x[1]).length,
        collapsed: document.querySelector('.ui-navbar').classList.contains('ui-navbar--collapsed'), err: window.__err.length })));
      await c.close();
    }
    return loads;
  }, s => s.every(l => l.frames > 40 && l.overAfterUi === 0 && l.collapsed && l.err === 0));
  await check('navbar: wide, the current item\'s rail lies on the bar\'s bottom edge, and the caret of its dropdown stands apart from its label', async () => {
    const [q, errs] = await pageAt(1024, '/'); await frames(q);
    const s = await q.evaluate(() => {
      const a = document.querySelector('.ui-navbar__link[aria-current="page"]'), cs = getComputedStyle(a, '::after');
      const more = document.querySelector('[popovertarget="g-nav-more"]'), range = document.createRange(); range.selectNodeContents(more.firstChild);
      const label = range.getBoundingClientRect().right, caret = more.getBoundingClientRect().right - parseFloat(getComputedStyle(more).paddingRight);
      return { railBottom: a.getBoundingClientRect().bottom - parseFloat(cs.insetBlockEnd), barBottom: document.querySelector('.ui-navbar').getBoundingClientRect().bottom,
        railShown: cs.opacity, labelRight: label, moreRight: caret };
    });
    await q.close(); return { ...s, errs };
  }, s => Math.abs(s.railBottom - s.barBottom) <= 0.5 && s.railShown === '1' && s.moreRight - s.labelRight >= 8 && s.errs.length === 0);
  await check('navbar: wide, under forced colours, a hovered item is underlined and the current one keeps its rail', async () => {
    // Forced colours drop the hover ground, and a hover has no rail: the underline is its mark there.
    const [q, errs] = await pageAt(1024, '/'); await q.emulateMedia({ forcedColors: 'active', reducedMotion: 'reduce' }); await frames(q);
    const look = (sel) => q.evaluate((sel) => { const el = document.querySelector(sel), r = getComputedStyle(el, '::after');
      return { forced: matchMedia('(forced-colors: active)').matches, hovered: el.matches(':hover'), line: getComputedStyle(el).textDecorationLine, rail: r.opacity, railStyle: r.borderBottomStyle }; }, sel);
    const link = '.ui-navbar__link[href="/second"]', more = '[popovertarget="g-nav-more"]';
    await q.mouse.move(0, 400); await frames(q); const resting = await look(link), current = await look('.ui-navbar__link[aria-current="page"]');
    await q.hover(link); await frames(q); const hovered = await look(link);
    await q.hover(more); await frames(q); const moreHovered = await look(more);
    await q.close(); return { resting, current, hovered, moreHovered, errs };
  }, s => s.resting.forced && s.resting.line === 'none' && s.hovered.hovered && s.hovered.line === 'underline'
        && s.moreHovered.hovered && s.moreHovered.line === 'underline' && s.current.rail === '1' && s.current.railStyle === 'solid' && s.errs.length === 0);
  await check('navbar: wide, a kit button of the default size at its end keeps the bar to its row', async () => {
    const [q, errs] = await pageAt(1024, '/'); await frames(q);
    // A host's identity is a sign-out form, so the button is put inside one, as auth-base's is.
    const s = await q.evaluate(() => new Promise(done => { const bar = document.querySelector('.ui-navbar'), btn = bar.querySelector('.ui-navbar__end .ui-btn');
      const row = () => parseFloat(getComputedStyle(document.documentElement).scrollPaddingTop);
      const small = btn.classList.contains('ui-btn--sm'); btn.classList.remove('ui-btn--sm');
      const form = document.createElement('form'); btn.before(form); form.append(btn);
      requestAnimationFrame(() => requestAnimationFrame(() => done({ small, sized: !btn.classList.contains('ui-btn--sm'), nested: btn.parentElement.tagName === 'FORM',
        h: bar.getBoundingClientRect().height, row: row(), inline: !bar.classList.contains('ui-navbar--collapsed') }))); }));
    await q.close(); return { ...s, errs };
  }, s => s.small && s.sized && s.nested && s.inline && s.row > 0 && Math.abs(s.h - s.row) <= 0.5 && s.errs.length === 0);
  await check('navbar: wide, the current item and a hovered or focused one lie on the hover ground, and only the current one shows a rail', async () => {
    const [q, errs] = await pageAt(1024, '/'); await frames(q);
    // The grounds and the rail transition; with motion reduced the kit has none, so what is read is the settled look.
    await q.emulateMedia({ reducedMotion: 'reduce' });
    const probe = await q.evaluate(() => Object.fromEntries(['--ui-surface-hover', '--ui-surface', '--ui-surface-high', '--ui-primary-border', '--ui-focus-ring'].map((v) => {
      const d = document.createElement('div'); d.style.setProperty('background-color', `var(${v})`); document.body.append(d);
      const c = getComputedStyle(d).backgroundColor; d.remove(); return [v, c]; })));
    const look = (sel) => q.evaluate((sel) => { const el = document.querySelector(sel), cs = getComputedStyle(el), r = getComputedStyle(el, '::after');
      return { ground: cs.backgroundColor, rail: r.opacity, railColor: r.borderBottomColor, after: r.content, hovered: el.matches(':hover'), focused: el.matches(':focus-visible'),
        ring: [cs.outlineStyle, cs.outlineColor] }; }, sel);
    const cur = '.ui-navbar__link[aria-current="page"]', link = '.ui-navbar__link[href="/second"]', more = '[popovertarget="g-nav-more"]';
    await q.mouse.move(0, 400); await frames(q);
    const collapsed = await q.evaluate(() => document.querySelector('.ui-navbar').classList.contains('ui-navbar--collapsed'));
    const current = await look(cur), resting = await look(link);
    await q.hover(link); await frames(q); const hovered = await look(link);
    await q.hover(more); await frames(q); const moreHovered = await look(more);
    await q.mouse.move(0, 400); await q.keyboard.press('Shift'); await q.focus(link); await frames(q); const focused = await look(link);
    await q.close(); return { probe, collapsed, current, resting, hovered, moreHovered, focused, errs };
  }, s => { const g = s.probe['--ui-surface-hover'];
    return g !== s.probe['--ui-surface'] && g !== s.probe['--ui-surface-high'] && !s.collapsed
      && s.current.ground === g && s.current.rail === '1' && s.current.railColor === s.probe['--ui-primary-border']
      && s.resting.ground !== g && s.resting.rail === '0'
      && s.hovered.hovered && s.hovered.ground === g && s.hovered.rail === '0'
      && s.moreHovered.hovered && s.moreHovered.ground === g && s.moreHovered.after === 'none'
      && s.focused.focused && !s.focused.hovered && s.focused.ground === g && s.focused.rail === '0'
      && s.focused.ring[0] === 'solid' && s.focused.ring[1] === s.probe['--ui-focus-ring']
      && s.errs.length === 0; });
  // What the gallery's page linked and was served, read in this run: the record is then of the
  // files the checks ran against — never of another server's, which would pass them all alike.
  {
    const [q] = await pageAt(1024, '/');
    (result.linked ??= {})[mode] = await q.evaluate(async () => {
      const sha = async (path) => [...new Uint8Array(await crypto.subtle.digest('SHA-256', await (await fetch(path)).arrayBuffer()))]
        .map(b => b.toString(16).padStart(2, '0')).join('');
      const css = [...document.querySelectorAll('link[rel=stylesheet]')].map(l => [new URL(l.href).pathname, l.getAttribute('integrity')]);
      const js = [...document.querySelectorAll('script[src]')].map(e => [new URL(e.src).pathname, e.getAttribute('integrity')]);
      const served = {};
      for (const [path] of [...css, ...js]) served[path] = await sha(path);
      return { css, js, served };
    });
    await q.close();
  }
  result.modes[mode] = r;
  over = true;
  await ctx.close();
  if (relaunch) await relaunch.catch(() => {});
  if (spare) await spare.close();
  for (const old of retired) await old.close();
  await browser.close();
}
if (scrolling) await scrolling.close();
if (steadyBrowser) await (await steadyBrowser).close();
console.log(JSON.stringify(result, null, 1));
