// Whether the kit's sheets, cut to the classes a page writes, draw that page as the whole
// sheets do — judged by a real engine. Run against `clojure -M:shake-probe [port]`:
//
//   PLAYWRIGHT_CORE=<path to playwright-core/index.mjs> node test/browser/shake-check.mjs <engine> <url>
//
// For each gallery page, at a narrow and a wide window — the gallery itself light and dark: the page is loaded
// with the whole sheets and the computed style of every element, and of its ::before and
// ::after, is read; the classes the DOM holds are sent to the probe, which answers both sheets
// cut to exactly those; the page is loaded again with the cut sheets in their place, and every
// style must be the one read before. The browser names what is kept, so the cut is judged
// apart from the scan of a host's sources. Motion is asked reduced, and each page is read once
// it has settled, so no style is read in the middle of a change.
//
// The controls prove the comparison can fail: the same pages with a class they use left out
// of the kept set must come out different.
//
// What it does not see: :hover, :focus and the other states nobody is in while a style is
// read, and classes the kit's script adds later — the probe keeps every class the script names.
// Prints `{engine version pages {name {...}} controls {name {...}}}` as JSON, recorded in
// test/resources/shake-checks.edn and held to the bytes by shake_checks_test.
const { webkit, chromium } = await import(process.env.PLAYWRIGHT_CORE || 'playwright-core');

const [engine, base = 'http://localhost:3017'] = process.argv.slice(2);
const type = { webkit, chromium }[engine];
if (!type) { console.error('usage: shake-check.mjs webkit|chromium <url>'); process.exit(2); }
const browser = await type.launch(engine === 'chromium' && process.env.CHROMIUM ? { executablePath: process.env.CHROMIUM } : {});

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
const tags = (page) => page.evaluate(() => [...document.querySelectorAll('*')].map(el => el.tagName + '.' + el.className).join('\n'));

async function compare(route, width, scheme, drop) {
  const context = await browser.newContext({ viewport: { width, height: 900 }, colorScheme: scheme, reducedMotion: 'reduce' });
  try {
    const whole = await context.newPage();
    await whole.goto(base + route, { waitUntil: 'load' });
    await whole.waitForTimeout(200);
    const found = await classes(whole), kept = found.filter(c => c !== drop);
    const before = await styles(whole), shape = await tags(whole);
    const answer = await context.request.post(base + '/__cut', { data: kept.join('\n'), headers: { 'Content-Type': 'text/plain' } });
    if (!answer.ok()) throw new Error('the probe refused the cut: ' + answer.status());
    const sheets = await answer.json();
    const cut = await context.newPage();
    let served = 0;
    for (const [name, css] of Object.entries(sheets))
      await cut.route('**/ui/' + name, r => { served++; return r.fulfill({ status: 200, contentType: 'text/css', body: css }); });
    await cut.goto(base + route, { waitUntil: 'load' });
    await cut.waitForTimeout(200);
    const after = await styles(cut), shapeAfter = await tags(cut);
    const differing = before.reduce((n, s, i) => n + (s === after[i] ? 0 : 1), 0);
    const whole_len = (await (await context.request.get(base + '/ui/kit.css')).text()).length;
    return { equal: shape === shapeAfter && before.length === after.length && differing === 0, elements: before.length, differing,
             classes: kept.length, served, smaller: sheets['kit.css'].length < whole_len, had: drop === null || found.includes(drop) };
  } finally { await context.close(); }
}

// Each drops one class the page uses, so the cut sheet lacks rules the page needs.
const controls = {};
for (const [name, route, width, drop] of [
  ['a component\'s class left out', '/second', 1280, 'ui-btn'],
  ['a class whose rules stand in a media query, left out', '/aside', 1280, 'ui-sidenav'],
  ['a utility left out', '/aside', 1280, 'ui-d-md-none'],
  ['a layout class a host writes, left out', '/second', 1280, 'ui-stack']]) {
  try { const r = await compare(route, width, 'light', drop); controls[name] = { equal: r.equal, differing: r.differing, elements: r.elements, had: r.had }; }
  catch (e) { controls[name] = { equal: true, error: String(e).split('\n')[0] }; }
}

// Every page narrow and wide; the dark scheme on the gallery itself, which holds every component.
const pages = {};
for (const route of routes) for (const width of widths) for (const scheme of (route === '/' ? schemes : ['light'])) {
  const name = `${route} ${width} ${scheme}`;
  try { pages[name] = await compare(route, width, scheme, null); }
  catch (e) { pages[name] = { equal: false, error: String(e).split('\n')[0] }; }
}

console.log(JSON.stringify({ engine, version: browser.version(), pages, controls }));
await browser.close();
