// Runs the browser checks a change to the kit asks for, and writes the records the suite holds:
//
//   PLAYWRIGHT_CORE=<path to playwright-core/index.mjs> node test/browser/battery.mjs run <webkit|chromium> [job …]
//   node test/browser/battery.mjs records
//
// `run` serves each job's pages from a server of its own, one job after another, since the checks
// time frames and a second browser at work would disturb them. What each saw goes to
// target/battery/<job>-<engine>.json with the digest of every file it was run against. `records`
// writes the four files of test/resources from those, once every job of both engines is there and
// was run against the files as they are now. CHROMIUM and PLAYWRIGHT_BROWSERS_PATH are read as
// gallery-check.mjs says.
import { spawn, spawnSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { closeSync, existsSync, mkdirSync, openSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { createServer } from 'node:net';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const REPO = join(dirname(fileURLToPath(import.meta.url)), '..', '..');
const OUT = join(REPO, 'target', 'battery');
const ENGINES = ['webkit', 'chromium'];
const SECTIONS = ['carousel', 'scrollspy', 'toast', 'tooltip'];
const SERVER_DEADLINE = 240_000, CHECK_DEADLINE = 90 * 60_000, STOP_DEADLINE = 30_000;

// The script's cuts, in the record's order: whole without its comments, its core, each section left out.
const CUTS = { 'sc-all': SECTIONS, 'sc-core': [],
  ...Object.fromEntries(SECTIONS.map(s => [`sc-no-${s}`, SECTIONS.filter(x => x !== s)])) };
const JOBS = {
  gc: { alias: '-M:gallery', check: 'gallery-check.mjs' },
  bc: { alias: '-M:bundle-probe', check: 'gallery-check.mjs' },
  sk: { alias: '-M:shake-probe', check: 'shake-check.mjs' },
  ...Object.fromEntries(Object.entries(CUTS).map(([job, sections]) =>
    // No section named would serve the whole script: `core` names the cut with none.
    [job, { alias: '-M:shake-probe', check: 'gallery-check.mjs', args: sections.length ? sections : ['core'] }])) };

const KIT = 'resources/dev/arkaitz/uikit_base/public/', TESTS = 'test/dev/arkaitz/uikit_base/';
const FILES = {
  'kit.css': KIT + 'kit.css', 'ui-utilities.css': KIT + 'ui-utilities.css', 'ui-colors.css': KIT + 'ui-colors.css', 'ui.js': KIT + 'ui.js',
  'gallery-check.mjs': 'test/browser/gallery-check.mjs', 'shake-check.mjs': 'test/browser/shake-check.mjs',
  'gallery.clj': TESTS + 'gallery.clj', 'shake_probe.clj': TESTS + 'shake_probe.clj', 'bundle_probe.clj': TESTS + 'bundle_probe.clj',
  'shake.clj': 'src/dev/arkaitz/uikit_base/shake.clj' };
// What the gallery answers, digested by pages.clj: the kit's components, by what they draw.
const PAGES = 'gallery pages';
const WEB_BASE_FILES = ['wb.css', 'htmx.min.js', 'nav.js'];

const die = (message) => { console.error(message); process.exit(2); };

function output(command, args) {
  const r = spawnSync(command, args, { cwd: REPO, stdio: ['ignore', 'pipe', 'pipe'], timeout: SERVER_DEADLINE, maxBuffer: 1 << 26 });
  if (r.status !== 0) die(`${command} ${args.join(' ')}: ${r.error?.message ?? r.stderr}`);
  return r.stdout;
}

let webBaseJar;
function pagesDigest() {
  const printed = output('clojure', ['-M:pages']).toString().trim();
  return /^[0-9a-f]{64}$/.test(printed) ? printed : die(`clojure -M:pages printed no digest: ${printed.slice(0, 200)}`);
}
// The digest of every file a record may name, web-base's three from the jar the classpath names,
// and of the gallery's pages.
function digests() {
  webBaseJar ??= output('clojure', ['-Spath', '-M:test']).toString().trim().split(':').find(p => /\/web-base-[^/]*\.jar$/.test(p))
    ?? die('no web-base jar on the test class path');
  const sha = (bytes) => createHash('sha256').update(bytes).digest('hex');
  return Object.fromEntries([
    ...Object.entries(FILES).map(([name, path]) => [name, sha(readFileSync(join(REPO, path)))]),
    ...WEB_BASE_FILES.map(name => [name, sha(output('unzip', ['-p', webBaseJar, `dev/arkaitz/web_base/public/${name}`]))]),
    [PAGES, pagesDigest()]]);
}

const sleep = (ms) => new Promise(done => setTimeout(done, ms));
const freePort = () => new Promise((done, fail) => {
  const s = createServer().once('error', fail).listen(0, () => { const { port } = s.address(); s.close(() => done(port)); });
});

const running = new Set();
// A process of its own group, so that what it starts can be stopped with it.
function start(command, args, stdio) {
  const child = spawn(command, args, { cwd: REPO, stdio, detached: true });
  child.ended = new Promise(done => {
    child.once('error', e => { running.delete(child); done(e.message); });
    child.once('exit', (code, signal) => { running.delete(child); done(signal ?? code); });
  });
  running.add(child);
  return child;
}
// SIGINT first: Playwright answers it by closing its browsers, which are in groups of their own.
async function stop(child) {
  const signal = (name) => { try { process.kill(-child.pid, name); } catch (e) { if (e.code !== 'ESRCH') throw e; } };
  if (!running.has(child)) return;
  signal('SIGINT');
  if (await Promise.race([child.ended.then(() => true), sleep(STOP_DEADLINE)]) !== true) { signal('SIGKILL'); await child.ended; }
}
let interrupted = false;
for (const name of ['SIGINT', 'SIGTERM', 'SIGHUP']) process.on(name, async () => {
  if (interrupted) return;
  interrupted = true;
  console.error(`${name}: stopping what this run started`);
  await Promise.all([...running].map(stop));
  process.exit(130);
});

// Null once the server answers, or why it did not.
async function awaitServer(server, url) {
  let ended;
  server.ended.then(how => { ended = `the server ended before it answered (${how})`; });
  for (const until = Date.now() + SERVER_DEADLINE; Date.now() < until; await sleep(500)) {
    if (ended) return ended;
    try { if ((await fetch(url + '/', { signal: AbortSignal.timeout(2000) })).ok) return null; } catch { /* not up yet */ }
  }
  return `the server had not answered in ${SERVER_DEADLINE / 1000} s`;
}

// The checks that did not pass, mode by mode; for the shake check, the pages and icons drawn
// differently and the controls that were not.
function failures(result) {
  if (result.modes) return Object.entries(result.modes).flatMap(([mode, checks]) =>
    Object.entries(checks).filter(([, v]) => v.pass !== true).map(([name]) => `${mode}: ${name}`));
  const not = (key, equal) => Object.entries(result[key]).filter(([, v]) => v.equal !== equal).map(([name]) => `${key}: ${name}`);
  return [...not('pages', true), ...not('icons', true), ...not('controls', false), ...not('iconControls', false)];
}

// Whether the job finished and, where the whole script ran, every check passed.
async function runJob(engine, job) {
  const { alias, check, args = [] } = JOBS[job], base = join(OUT, `${job}-${engine}`), began = Date.now();
  const say = (what) => console.log(`${engine} ${job}: ${what}, ${Math.round((Date.now() - began) / 1000)} s`);
  rmSync(`${base}.json`, { force: true });
  const before = digests(), port = await freePort(), url = `http://localhost:${port}`;
  const [log, seen, err] = ['.server.log', '.out', '.err'].map(x => openSync(base + x, 'w'));
  const server = start('clojure', [alias, String(port), ...args], ['ignore', log, log]);
  try {
    const down = await awaitServer(server, url);
    if (down) { say(`NOT RUN, ${down}; see ${base}.server.log`); return false; }
    // gallery-check takes the page's URL, shake-check a base it joins paths to.
    const node = start(process.execPath, [join('test', 'browser', check), engine, check === 'gallery-check.mjs' ? url + '/' : url], ['ignore', seen, err]);
    let timer;
    const how = await Promise.race([node.ended, new Promise(done => { timer = setTimeout(done, CHECK_DEADLINE, 'late'); })]);
    clearTimeout(timer);
    if (how === 'late') { await stop(node); say(`HANG, the check had not ended in ${CHECK_DEADLINE / 1000} s; see ${base}.err`); return false; }
    if (how !== 0) { say(`NOT FINISHED, the check ended with ${how}; see ${base}.err`); return false; }
  } finally {
    await stop(server);
    [log, seen, err].forEach(closeSync);
  }
  const after = digests(), changed = Object.keys(before).filter(f => before[f] !== after[f]);
  if (changed.length) { say(`VOID, changed while it ran: ${changed.join(', ')}`); return false; }
  const result = JSON.parse(readFileSync(`${base}.out`, 'utf8')), failed = failures(result);
  writeFileSync(`${base}.json`, JSON.stringify({ files: before, result }, null, 1));
  const cut = SECTIONS.filter(s => CUTS[job] && !CUTS[job].includes(s));
  // Which checks belong to a section is script_checks_test's to say; that some must fail is known here.
  say(cut.length ? `${failed.length} failed without ${cut.join(', ')}${failed.length ? '' : ' — NOTHING FAILED, the cut took nothing away'}; script_checks_test judges which`
    : failed.length ? `${failed.length} FAILED` : 'every check passed');
  failed.forEach(f => console.log(`    ${f}`));
  return cut.length ? failed.length > 0 : failed.length === 0;
}

async function run(engine, names) {
  if (!ENGINES.includes(engine)) die('usage: battery.mjs run webkit|chromium [job …]');
  const unknown = names.filter(j => !Object.hasOwn(JOBS, j));
  if (unknown.length) die(`no such job: ${unknown.join(', ')}. The jobs: ${Object.keys(JOBS).join(' ')}`);
  mkdirSync(OUT, { recursive: true });
  const bad = [];
  for (const job of names.length ? names : Object.keys(JOBS)) {
    if (!await runJob(engine, job) && !interrupted) bad.push(job);
    if (interrupted) return;
  }
  if (bad.length) { console.log(`${engine}: look at ${bad.join(', ')}`); process.exitCode = 1; }
}

const str = (x) => '"' + x.replaceAll('\\', '\\\\').replaceAll('"', '\\"').replaceAll('\n', '\\n') + '"';
// JSON as EDN, a map's keys as keywords, or as strings where they are paths.
function edn(v, key = k => ':' + k) {
  if (v === null || v === undefined) return 'nil';
  if (typeof v === 'string') return str(v);
  if (typeof v !== 'object') return String(v);
  if (Array.isArray(v)) return '[' + v.map(x => edn(x, key)).join(' ') + ']';
  return '{' + Object.entries(v).map(([k, x]) => `${key(k)} ${edn(x, key)}`).join(' ') + '}';
}
const rows = (indent, xs) => '{' + xs.join('\n' + ' '.repeat(indent)) + '}';
const linked = (r) => rows(12, Object.entries(r.linked).map(([mode, l]) =>
  `${str(mode)} {:css ${edn(l.css)} :js ${edn(l.js)} :served ${edn(l.served, str)}}`));
const summary = (r) => rows(11, Object.entries(r.modes).map(([mode, checks]) =>
  `${str(mode)} {:checks ${Object.keys(checks).length} :failed ${edn(Object.keys(checks).filter(c => checks[c].pass !== true).sort())}}`));
const opening = (engine, r) => `:engine ${str(engine)} :version ${str(r.version)}`;

const RECORDS = {
  browser: { jobs: ['gc'], checked: true, run: (job, e, r) => `  {${opening(e, r)}\n   :modes {\n    ${
    Object.entries(r.modes).map(([mode, checks]) => `${str(mode)} ${rows(13, Object.entries(checks).map(([c, v]) => `${str(c)} ${v.pass === true}`))}`).join('\n    ')
  }}\n   :linked ${linked(r)}}` },
  bundle: { jobs: ['bc'], run: (job, e, r) => `  {${opening(e, r)}\n   :modes ${summary(r)}\n   :linked ${linked(r)}}` },
  script: { jobs: Object.keys(CUTS), run: (job, e, r) =>
    `  {:sections ${edn(CUTS[job])} ${opening(e, r)}\n   :served ${str(r.linked.native.served['/ui/ui.js'])}\n   :modes ${summary(r)}\n   :linked ${linked(r)}}` },
  shake: { jobs: ['sk'], run: (job, e, r) => `  {${opening(e, r)}\n   ${
    ['pages', 'controls', 'icons', 'iconControls'].map(k => `:${k} ${rows(11, Object.entries(r[k]).map(([n, v]) => `${str(n)} ${edn(v)}`))}`).join('\n   ')}}` } };

function records() {
  const now = digests(), wrong = [], texts = [];
  for (const [kind, { jobs, checked, run }] of Object.entries(RECORDS)) {
    const path = join(REPO, 'test', 'resources', `${kind}-checks.edn`), old = readFileSync(path, 'utf8');
    // The comment above the map, the files it names and what is unverified are written by hand.
    const head = old.slice(0, old.indexOf('\n{') + 1);
    const names = [...old.slice(0, old.indexOf(':runs')).matchAll(/"([^"]+)" "[0-9a-f]{64}"/g)].map(m => m[1]);
    const unverified = old.indexOf('\n :not-verified'), tail = unverified < 0 ? '' : old.slice(unverified).trimEnd().slice(0, -1);
    const unknown = names.filter(f => !now[f]);
    if (!names.length || unknown.length) wrong.push(`${kind}-checks.edn names ${names.length ? `files this script does not know: ${unknown.join(', ')}` : 'no file'}`);
    const runs = jobs.flatMap(job => ENGINES.map(engine => {
      const file = join(OUT, `${job}-${engine}.json`);
      if (!existsSync(file)) { wrong.push(`${engine} ${job}: not run`); return ''; }
      const { files, result } = JSON.parse(readFileSync(file, 'utf8'));
      const stale = names.filter(f => files[f] !== now[f]);
      if (stale.length) wrong.push(`${engine} ${job}: run before a change to ${stale.join(', ')}`);
      return run(job, engine, result);
    }));
    const day = new Date(), today = [day.getFullYear(), day.getMonth() + 1, day.getDate()].map(n => String(n).padStart(2, '0')).join('-');
    texts.push([path, `${head}{${checked ? `:checked "${today}"\n ` : ''}:files ${rows(9, names.map(f => `${str(f)} ${str(now[f] ?? '')}`))}\n :runs [\n${runs.join('\n')}]${tail}}\n`]);
  }
  if (wrong.length) die(['No record written:', ...wrong].join('\n  '));
  for (const [path, text] of texts) { writeFileSync(path, text); console.log(`wrote ${path}`); }
}

const [command, ...args] = process.argv.slice(2);
if (command === 'run') await run(args[0], args.slice(1));
else if (command === 'records' && !args.length) records();
else die('usage: battery.mjs run webkit|chromium [job …] | battery.mjs records');
