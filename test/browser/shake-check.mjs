// Whether the kit's sheets, cut to the classes a page writes, draw that page as the whole
// sheets do — judged by a real engine. Run against `clojure -M:shake-probe [port]`:
//
//   PLAYWRIGHT_CORE=<path to playwright-core/index.mjs> node test/browser/shake-check.mjs <engine> <url>
//
// For each gallery page, at a narrow and a wide window — the gallery itself light and dark: the page is loaded
// with the whole sheets and the computed style of every element, and of its ::before and
// ::after, is read; the classes the DOM holds are sent to the probe, which answers both sheets
// cut to exactly those; the same document's links are pointed at the cut sheets (not a second
// load: see `compare`), and every style must be the one read before. The browser names what is kept, so the cut is judged
// apart from the scan of a host's sources. Motion is asked reduced, and each page is read once
// it has settled, so no style is read in the middle of a change.
//
// The controls prove the comparison can fail: the same pages with a class they use left out
// of the kept set must come out different.
//
// What it does not see: :hover, :focus and the other states nobody is in while a style is
// read, and classes the kit's script adds later — the probe keeps every class the script names.
// The icons' sprite, web-base's /wb/svg/icons.lucide.svg, is judged the same way, by pixels
// since no style sees inside a <use>: each page with icons is drawn with the whole sprite and
// with the sprite cut by web-base to the icons its <use>s of that sprite name, and every icon must come out byte for byte the same, each with a mark of its own; the
// control drops one icon the page draws, and those icons must come out different.
//
// Prints `{engine version pages {name {...}} controls {name {...}} icons {name {...}}
// iconControls {name {...}}}` as JSON, recorded in test/resources/shake-checks.edn and held to
// the bytes by shake_checks_test.
const { webkit, chromium } = await import(process.env.PLAYWRIGHT_CORE || 'playwright-core');

const [engine, base = 'http://localhost:3017'] = process.argv.slice(2);
const type = { webkit, chromium }[engine];
if (!type) { console.error('usage: shake-check.mjs webkit|chromium <url>'); process.exit(2); }
const launch = (opts = {}) => type.launch({ ...opts, ...(engine === 'chromium' && process.env.CHROMIUM ? { executablePath: process.env.CHROMIUM } : {}) });
const browser = await launch();
// The icons are held equal byte for byte, and headless Chromium drawing with the GPU does not always
// draw one page the same twice (measured: gallery-check.mjs says how often); without it, it does.
const steady = engine === 'chromium' ? await launch({ args: ['--disable-gpu'] }) : browser;

const routes = ['/', '/second', '/toasts', '/lists', '/cards', '/nav', '/aside', '/aside/bare'];
const widths = [390, 1280];
const schemes = ['light', 'dark'];

// Every element's computed style, and its pseudo-elements', as one number each: a hash of
// every property and its value, so a page of a thousand elements is a thousand numbers.
const read = (page) => page.evaluate(() => {
  // Its properties in name order: an engine lists custom properties in the order the sheets
  // declare them, which a cut changes while every value stays the same.
  const hash = (el, pseudo, h) => { const s = getComputedStyle(el, pseudo); for (const p of [...s].sort()) { const t = p + ':' + s.getPropertyValue(p) + ';'; for (let i = 0; i < t.length; i++) h = (Math.imul(h, 31) + t.charCodeAt(i)) | 0; } return h; };
  return [...document.querySelectorAll('*')].map(el => hash(el, '::after', hash(el, '::before', hash(el, null, 7))));
});
// The styles once the page has settled: a page marks its section in view and ends its opening
// transition a moment after it loads, so they are read until two readings agree.
const styles = async (page) => {
  let last = await read(page);
  for (let i = 0; i < 40; i++) {
    await page.waitForTimeout(150);
    const now = await read(page);
    if (now.length === last.length && now.every((h, j) => h === last[j])) return now;
    last = now;
  }
  throw new Error('the page never settled');
};
const classes = (page) => page.evaluate(() =>
  [...new Set([...document.querySelectorAll('[class]')].flatMap(el => [...el.classList]).filter(c => c.startsWith('ui-')))].sort());
const tags = (page) => page.evaluate(() => [...document.querySelectorAll('*')].map(el => el.tagName + '.' + (el.getAttribute('class') ?? '')).join('\n'));
// The elements whose styles differ, named, so a red says which part of the page moved: a
// difference that comes and goes is a race until one of these says otherwise.
const named = (shape, before, after) => { const lines = shape.split('\n');
  return before.flatMap((h, i) => h === after[i] ? [] : [lines[i]]).slice(0, 5); };

// The cut sheets take the whole ones' place in the SAME document, through its own <link>s,
// rather than in a second load of the page: two loads of one page with the very same whole
// sheets drew it differently in WebKit 26 (measured 2026-12-14, whole against whole: the
// label of an inline field 32.59 then 32.02 px wide, a few loads in a hundred; swapped in
// place, none), so a second load compared the engine with itself as much as the cut with the
// whole. What this gives up is the cut sheets at the page's first paint: what the script reads
// once at load (the bar's fit, the spy's padding) are styles this reads in the same document.
// Each cut sheet is served ending in a rule that matches nothing, read back from the document,
// so a sheet never swapped, or a whole one left beside it, cannot pass for the cut.
const mark = '@media not all{.shake-cut{}}';
const swap = (page, names) => page.evaluate((names) => Promise.all(names.map(name => new Promise((ok, no) => {
  const links = [...document.querySelectorAll('link[rel="stylesheet"]')].filter(l => new URL(l.href).pathname === '/ui/' + name);
  if (links.length !== 1) return no(new Error(links.length + ' links to /ui/' + name));
  const t = setTimeout(() => no(new Error('the cut ' + name + ' never loaded')), 10000);
  links[0].addEventListener('load', () => { clearTimeout(t); ok(); }, { once: true });
  links[0].addEventListener('error', () => { clearTimeout(t); no(new Error('the cut ' + name + ' failed to load')); }, { once: true });
  links[0].href = '/ui/' + name + '?cut';
}))).then(() => { const ui = [...document.styleSheets].filter(s => s.href && names.includes(new URL(s.href).pathname.slice(4)));
  return { applied: ui.filter(s => new URL(s.href).search === '?cut' && s.cssRules[s.cssRules.length - 1]?.cssText.includes('shake-cut')).length,
           stale: ui.filter(s => new URL(s.href).search !== '?cut').length }; }), names);

async function compare(route, width, scheme, drop) {
  const context = await browser.newContext({ viewport: { width, height: 900 }, colorScheme: scheme, reducedMotion: 'reduce' });
  try {
    const page = await context.newPage();
    await page.goto(base + route, { waitUntil: 'load' });
    await page.waitForTimeout(200);
    const found = await classes(page), kept = found.filter(c => c !== drop);
    const before = await styles(page), shape = await tags(page);
    const answer = await context.request.post(base + '/__cut', { data: kept.join('\n'), headers: { 'Content-Type': 'text/plain' } });
    if (!answer.ok()) throw new Error('the probe refused the cut: ' + answer.status());
    const sheets = await answer.json();
    let served = 0;
    for (const [name, css] of Object.entries(sheets))
      await page.route(u => new URL(u).pathname === '/ui/' + name && new URL(u).search === '?cut',
                       r => { served++; return r.fulfill({ status: 200, contentType: 'text/css', body: css + '\n' + mark }); });
    const { applied, stale } = await swap(page, Object.keys(sheets));
    const after = await styles(page), shapeAfter = await tags(page);
    const differing = before.reduce((n, s, i) => n + (s === after[i] ? 0 : 1), 0);
    const whole_len = (await (await context.request.get(base + '/ui/kit.css')).text()).length;
    return { equal: shape === shapeAfter && before.length === after.length && differing === 0, elements: before.length, differing,
             ...(differing ? { which: named(shape, before, after) } : {}),
             classes: kept.length, served, applied, stale, smaller: sheets['kit.css'].length < whole_len, had: drop === null || found.includes(drop) };
  } finally { await context.close(); }
}

// Each drops one class the page uses, so the cut sheet lacks rules the page needs.
const controls = {};
for (const [name, route, width, drop] of [
  ['a component\'s class left out', '/second', 1280, 'ui-btn'],
  ['a class whose rules stand in a media query, left out', '/aside', 1280, 'ui-sidenav'],
  ['a utility left out', '/aside', 1280, 'ui-d-md-none'],
  ['a layout class a host writes, left out', '/second', 1280, 'ui-stack']]) {
  try { const r = await compare(route, width, 'light', drop); controls[name] = { equal: r.equal, differing: r.differing, elements: r.elements, had: r.had, which: r.which, served: r.served, applied: r.applied, stale: r.stale }; }
  catch (e) { controls[name] = { equal: true, error: String(e).split('\n')[0] }; }
}

// Every page narrow and wide; the dark scheme on the gallery itself, which holds every component.
const pages = {};
for (const route of routes) for (const width of widths) for (const scheme of (route === '/' ? schemes : ['light'])) {
  const name = `${route} ${width} ${scheme}`;
  try { pages[name] = await compare(route, width, scheme, null); }
  catch (e) { pages[name] = { equal: false, error: String(e).split('\n')[0] }; }
}

// Each visible icon of a page as PNG bytes, at two device pixels a CSS pixel; a hidden one as null.
const iconShots = (page) => page.locator('svg.ui-icon').all().then(async (els) => {
  const out = [];
  for (const el of els) { const box = await el.boundingBox(); out.push(box && box.width > 0 ? await el.screenshot({ animations: 'disabled' }) : null); }
  return out;
});
// Whether a PNG holds more than one colour: a mark on its ground. The decoder is gallery-check's.
const { inflateSync } = await import('node:zlib');
const marked = (png) => {
  let i = 8, w = 0, h = 0, bpp = 4; const idat = [];
  while (i < png.length) {
    const n = png.readUInt32BE(i), t = png.toString('latin1', i + 4, i + 8), c = png.subarray(i + 8, i + 8 + n); i += 12 + n;
    if (t === 'IHDR') { w = c.readUInt32BE(0); h = c.readUInt32BE(4); bpp = c[9] === 6 ? 4 : 3; }
    if (t === 'IDAT') idat.push(c);
  }
  const raw = inflateSync(Buffer.concat(idat)), st = w * bpp; let prev = Buffer.alloc(st), o = 0, first = null;
  for (let y = 0; y < h; y++) {
    const f = raw[o++], line = Buffer.from(raw.subarray(o, o + st)); o += st;
    for (let x = 0; x < st; x++) {
      const a = x >= bpp ? line[x - bpp] : 0, b = prev[x], c = x >= bpp ? prev[x - bpp] : 0;
      const p = a + b - c, pa = Math.abs(p - a), pb = Math.abs(p - b), pc = Math.abs(p - c);
      line[x] = (line[x] + [0, a, b, (a + b) >> 1, pa <= pb && pa <= pc ? a : pb <= pc ? b : c][f]) & 255;
    }
    for (let x = 0; x < w; x++) { const px = line.subarray(x * bpp, x * bpp + 3).join(','); if (first === null) first = px; else if (px !== first) return true; }
    prev = line;
  }
  return false;
};

async function compareIcons(route, width, drop) {
  const options = { viewport: { width, height: 900 }, deviceScaleFactor: 2, reducedMotion: 'reduce' };
  // A toast on a timer leaves while the page is shot: the pages are read without them.
  const still = (page) => page.evaluate(() => document.querySelectorAll('.ui-toast[data-timeout-ms]').forEach(t => t.remove()));
  const wholeContext = await steady.newContext(options);
  let named, whole, wholeLength, cut;
  try {
    const page = await wholeContext.newPage(); await page.goto(base + route, { waitUntil: 'load' }); await still(page); await page.waitForTimeout(200);
    named = await page.evaluate(() => [...new Set([...document.querySelectorAll('use')].map(u => new URL(u.href.baseVal, location.href))
                                         .filter(u => u.pathname === '/wb/svg/icons.lucide.svg').map(u => u.hash.slice(1)))].sort());
    whole = await iconShots(page);
    wholeLength = (await (await wholeContext.request.get(base + '/wb/svg/icons.lucide.svg')).text()).length;
    const kept = named.filter(n => n !== drop);
    const answer = await wholeContext.request.post(base + '/__cut-sprite', { data: kept.join('\n'), headers: { 'Content-Type': 'text/plain' } });
    if (!answer.ok()) throw new Error('the probe refused the sprite cut: ' + answer.status());
    cut = await answer.text();
  } finally { await wholeContext.close(); }
  // A context of its own, so no sprite the whole page fetched is reused from its cache.
  const cutContext = await steady.newContext(options);
  try {
    let served = 0;
    await cutContext.route('**/wb/svg/icons.lucide.svg*', r => { served++; return r.fulfill({ status: 200, contentType: 'image/svg+xml', body: cut }); });
    const page = await cutContext.newPage(); await page.goto(base + route, { waitUntil: 'load' }); await still(page); await page.waitForTimeout(200);
    const after = await iconShots(page), drawn = whole.filter(Boolean);
    const differing = whole.reduce((n, w, i) => n + ((w === null) === (after[i] === null) && (w === null || w.equals(after[i])) ? 0 : 1), 0);
    return { equal: whole.length === after.length && differing === 0, icons: drawn.length, differing, inked: drawn.filter(marked).length,
             named: named.length, symbols: (cut.match(/<symbol /g) || []).length, served, smaller: cut.length < wholeLength,
             had: drop === null || named.includes(drop) };
  } finally { await cutContext.close(); }
}

// Wide, these three pages draw no icon at all (the navbar's toggle is hidden), so they are read narrow only.
const iconRoutes = [['/', widths], ['/toasts', widths], ['/second', [390]], ['/aside', [390]], ['/aside/bare', [390]]];
const icons = {};
for (const [route, at] of iconRoutes) for (const width of at) {
  const name = `${route} ${width}`;
  try { icons[name] = await compareIcons(route, width, null); }
  catch (e) { icons[name] = { equal: false, error: String(e).split('\n')[0] }; }
}
// Drops an icon the page draws: the icons drawing it must come out different.
const iconControls = {};
for (const [name, route, width, drop] of [['an icon the page draws, left out of the sprite', '/', 1280, 'circle-check']]) {
  try { const r = await compareIcons(route, width, drop); iconControls[name] = { equal: r.equal, differing: r.differing, had: r.had }; }
  catch (e) { iconControls[name] = { equal: true, error: String(e).split('\n')[0] }; }
}

console.log(JSON.stringify({ engine, version: browser.version(), pages, controls, icons, iconControls }));
if (steady !== browser) await steady.close();
await browser.close();
