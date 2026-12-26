# Changelog

Versions are `0.MINOR.PATCH` while the API settles. A **patch** fixes a defect and never
changes what a working host sees. A **minor** adds, and may break: when it does, the entry
opens with **Breaking** and says what a host must change. Every release is on Clojars as
`dev.arkaitz/uikit-base` and tagged `vX.Y.Z`.

## 0.13.0 — 2026-12-26

- **Breaking: an attribute's name no browser reads as one name is refused**, naming it: empty,
  or with a space, a control character, a quote, `>`, `/` or `=`. Such a key, `" aria-label"`
  say, was written as it came, and the browser read it as a second `aria-label` beside the
  component's and kept the first, the caller's, past every attribute a component keeps for
  itself. **In your app:** nothing, but for a typo it now names. `:hx-on:click`, `"@click"` and
  their kin are names like any other.

## 0.12.2 — 2026-12-26

- **Fixed: `ui/icon` let a caller's `aria-labelledby` through.** It outranks an `aria-label`,
  so a screen reader read the text it pointed at in place of the icon's `:label`. An icon
  drops it now, as `ui/svg` does: `:label` is its only name. Nothing changes for an icon
  given none.

## 0.12.1 — 2026-12-24

- **Fixed: a native binary answered `GET /ui/svg` with a listing of names.** The jar
  registered `public/*` for GraalVM, which since 0.12.0 also matched the directory its icons'
  files sit in, and an image serves a registered directory as a listing: 200, where a jar
  answers 404. It registers `public/*.*` now — a name with an extension, which every file the
  kit serves has. Nothing changes on a JVM.
- **Changed:** uikit-base depends on web-base 0.34.1, which does the same for `/wb/svg`.

## 0.12.0 — 2026-12-23

SVGs by directory: the kit's icons are Lucide's files, copied, served by web-base 0.34.0
with every other SVG of a host, each group one file; a drawing with colours of its own is
drawn too, as an image.

- **Breaking:** an icon is named after its file under `svg/icons/`: `:lucide/x` is
  `:icons.lucide/x`. A keyword of any other namespace is refused by `ui/icon`, saying so.
- **Breaking:** uikit-base depends on web-base 0.34.0, and a component that draws an icon —
  `icon`, `close-button`, `alert`, `notice`, `toast`, `navbar`, `carousel`, `dialog`,
  `offcanvas` — needs the request web-base hands a handler: it names the sprite through
  `wb/svg-href`, which reads the groups from it. A test rendering one with a bare map gives
  it what web-base would.
- **Breaking:** the jar carries no sprite. `/ui/icons.svg` is gone, with `clojure -T:build
  icons`, `build/icons.edn` and `shake/cut-sprite`: the kit ships its eight icons as
  Lucide's own files under `svg/icons/lucide/`, Lucide's `LICENSE` beside them, and web-base
  serves them as `/wb/svg/icons.lucide.svg`, one sprite with yours.
- **Breaking:** `shake/kept-classes` and `shake/cut!` take `:roots`, the asset roots
  `optimise!` is given, and read the SVG groups from them; `:safelist-icons #{"star"}` is
  `:safelist-svg #{:icons.lucide/star}`, keywords of any group; what they answer under
  `:icons` is `:svg`, a set of keywords. `cut!` writes the sheets and the script only: the
  sprites are `optimise!`'s, cut by its `:svg {:keep …}` to `(:kept (:svg cut))`.
- **Breaking:** `testing/icons` is `testing/svgs`, and answers keywords —
  `#{:icons.lucide/x :flags/es}` — of every web-base sprite a page draws from.
- New: `(ui/svg request :flags/es opts?)` draws an SVG of a group outside `svg/icons/` in
  its own colours, as an `<img>` of its view in web-base's stack (through a `<use>` Safari
  draws no gradient, pattern, clip or mask), its size the caller's — both `:width` and
  `:height`, in its proportion — its `alt` empty unless `:label` names it, and with
  `:border? true` set off by a 1px edge in the kit's strong border (`ui-svg--border`, the
  edge audited at 3:1). An icon's keyword is refused there.
- New: `dev.arkaitz.uikit-base.lucide/copy!`, run as `clojure -X:lucide :names '[star …]'`,
  copies the Lucide icons a host names into `resources/public/svg/icons/lucide/`, byte for
  byte from the pinned release (1.91.0, npm's sha512 checked), with its `LICENSE`. It
  refuses a name the release lacks and an icon web-base would not admit before writing
  anything, and never writes over a file that holds something else.

### In your app

- `deps.edn`: `dev.arkaitz/uikit-base {:mvn/version "0.12.0"}` and web-base 0.34.0, and the
  `:lucide` alias of the README if you draw Lucide icons of your own.
- Every `:lucide/<name>` becomes `:icons.lucide/<name>`, and each icon you draw that the kit
  does not is copied: `clojure -X:lucide :names '[…]'`, then commit the files.
- `build.clj`: give `shake/cut!` your `:roots`, rename `:safelist-icons` to `:safelist-svg`
  with keywords, drop `"/ui/icons.svg"` from `optimise!`'s `:files`, and pass it
  `:svg {:keep (:kept (:svg cut))}`.
- `build.clj` again: what `cut!` answers under `:icons` is under `:svg` — print `(:svg cut)`.
- The native image's metadata: drop `dev/arkaitz/uikit_base/public/icons.svg` and its
  fingerprinted name; a release serves the groups `optimise!` writes.
- Tests: `ut/icons` is `ut/svgs`, `shake/kept-classes` takes your `:roots` and answers
  `:svg`, and a component rendered outside a web-base handler needs `:wb/svg` on its
  request, as web-base puts it there: `{"icons.lucide" {:path "/wb/svg/icons.lucide.svg"
  :names #{"x" …}} …}`, one entry per group.

## 0.11.3 — 2026-12-20

- **Changed:** uikit-base depends on web-base 0.32.4, where it named 0.32.3. Nothing of
  uikit-base changed, and its suite passes on it. 0.32.4 answers a query
  string in a charset the base cannot read with a 415, and a query or form holding a
  malformed percent-escape with a 400, where Ring dropped the pair in silence.

## 0.11.2 — 2026-12-19

- **Changed:** uikit-base depends on web-base 0.32.3, where it named 0.32.2. Nothing of
  uikit-base changed, and its suite passes on it. 0.32.3 answers a request body in a charset
  the base cannot read with a 415 (or a 413 for an unreadable multipart header), never a 500.

## 0.11.1 — 2026-12-16

- **Changed:** uikit-base depends on web-base 0.32.2, where it named 0.32.0. Nothing of
  uikit-base changed, and its suite passes on it. 0.32.2 bundles a release's script without
  its members' comment lines — web-base's `nav.js` and a host's own, as the kit's cut
  already did for `ui.js`.

## 0.11.0 — 2026-12-14

Icons: Lucide's, drawn from one sprite the jar carries, cut in a release to the ones a host
can draw.

- **Breaking:** uikit-base depends on web-base 0.32.0, whose `wb/asset-path` names the
  sprite under its fingerprint in a release.
- **Breaking:** `ui/notice` takes the request first, `(notice request kind attrs? & body)`,
  as `alert` and `toast` do, so its icon can refer to the sprite.
- **Breaking, to the eye:** the close button draws `x` where it wrote "×", the navbar's
  toggle `menu` where the stylesheet drew three bars, and a carousel's previous and next
  buttons chevrons where they wrote words — the words kept for screen readers. A notice,
  an alert and a kinded toast draw their kind's icon before the body: `circle-check`,
  `info`, `triangle-alert`, `circle-x`. A host test pinning that markup moves with it;
  `ut/alerts` and `ut/navbar` read the same as before.
- **Changed:** the four status inks reach 7:1 on every canvas the kit paints them on, the
  icons' AAA as the text's: lighter in the dark scheme, and darker in the light one where a
  tinted canvas left them short — for `#2563eb`, the template's brand, 0.10.3's light inks
  read 4.8 to 6.9:1 on `surface-hover`, and 0.11.0's 7.3 to 7.5.
- New: `(ui/icon request :lucide/name opts?)`, decorative unless `:label` names it, in the
  colour of the text around it, mirrored right to left with `:flip? true`. A name the
  sprite does not hold, a foreign keyword or a blank label is refused. It has no colour of
  its own: in a family's ink it is inside text in that ink (`ui-text-danger`).
- The sprite is built, never committed: `clojure -T:build icons` downloads lucide-static
  1.91.0, checks npm's sha512, and writes `public/icons.svg`, 2509 icons; its sha256 is
  pinned in `build/icons.edn`, and Lucide's licence ships beside it in the jar.
- `shake/cut!` writes `icons.svg` too, holding only the icons the host can draw: the
  components it can reach, every `:lucide/<name>` its files write, and the new
  `:safelist-icons`. A `:lucide/` name the sprite lacks is refused, naming the file and the
  line. It answers `:icons {:kept :before :after}`. New: `shake/cut-sprite`,
  `testing/icons`.
- Under forced colours an icon takes the system colour of what it stands in — the text,
  a button, a link — and no kind's ink survives there (an svg otherwise keeps its
  author's colour, so a toast's dark red stayed on a black canvas).
- **Fixed:** a carousel press could be ended by a scroll end on a slide it did not aim at —
  an earlier scroll's end a Chromium withholding frames delivered after the press began, or
  WebKit's end mid the press's own scroll as the row crossed a slide's start (both measured).
  The wrong slide was marked, and a second quick press counted from where the row happened
  to be, skipping or repeating a slide. Such an end now ends the press only once the row is
  still four frames on and no newer press was made: a smooth scroll first moves the row in
  its third frame in Chromium (still so at 16× CPU throttling) and its second in WebKit, so a
  row still in the fourth was stopped — by a hand, a host's `scrollTo`, a `focus()` — and the
  press ends there, as before. The script's bound is 217 lines of code (from 212), by the
  user's decision. A browser check holds it in every engine and mode, both directions and
  both ways along the row.

### In your app

- `deps.edn`: `dev.arkaitz/uikit-base {:mvn/version "0.11.0"}` and web-base 0.32.0.
- `build.clj`: pass the sprite to `optimise!` with `:files ["/ui/icons.svg"]`, and give
  `shake/cut!` a `:safelist-icons` if an icon is named at run time or in a file outside
  `:sources`.
- Regenerate your colours (`build/write!`): the status inks moved.
- Every `ui/notice` call takes the request first.
- Your witness test can hold the icons too: every name `(ut/icons html)` reads is in the
  cut's `:icons :kept`.

## 0.10.3 — 2026-12-11

- **Changed:** uikit-base depends on web-base 0.31.1, where it named 0.31.0. Nothing of
  uikit-base changed; web-base's served files are byte for byte the same, so the browser
  records stand, and the suite passes on it.

## 0.10.2 — 2026-12-11

- **Fixed:** a carousel scroll no press started — a host's `scrollTo`, a hand's momentum —
  that a `focus()` stopped dead stayed at rest between two slides, in both engines (measured:
  Chromium 145 about 95px off a slide, WebKit 26.0 about 240px, every run, left to right and
  right to left). While the row snaps, it now goes on to the slide nearest where it stopped;
  a host that turned snapping off still has its row rest wherever it stops. The script's bound
  is 212 lines of code (from 211), within what the user decided for this round.
- A browser check holds it in every engine and mode, both directions and both ways along the
  row, after a press has left its slide behind.

## 0.10.1 — 2026-12-06

- **Fixed:** a rotating carousel whose scroll a `focus()` stopped dead — its viewport focused by
  a host's script or an assistive technology in the task after the scroll began — stayed
  at rest between two slides, with its indicator on the slide aimed at and the press never
  ended, in both engines (measured: 12 of 12 in Chromium 145, 4 of 4 in WebKit 26.4, left to
  right and right to left). The row, still a frame on, now goes on to the slide it aimed at,
  and its indicator marks it; a scroll still in flight is left to end on its own, since WebKit
  reports one re-aimed mid-flight as ended in the same frame. Only a host that draws a carousel ships that part of the script. The script's
  bound is 211 lines of code (from 208), by the user's decision.
- A browser check holds it in every engine and mode, both directions.

## 0.10.0 — 2026-12-03

The kit's script cut to what a host draws, for a release.

- `ui.js` is in sections: `tooltip`, `toast`, `carousel` and `scrollspy` each hold what serves
  that component alone, and the rest is what every page needs. `shake/cut!` now writes
  `ui.js` too: the core and the sections whose component the host can draw, without the
  lines that are only a comment. Measured with Brotli: 5.9 KB as written, 3.4 KB whole
  without comments, 1.9 KB for a host that draws none of the four. A host adopts it by
  moving to this version: its `build.clj` does not change. Development and tests serve the
  script whole, as before.
- A section is kept when the host's sources or its `:safelist` keep its component's class or
  a class that section names;
  `kept-classes` answers them under `:sections`, and keeps the classes the script names in
  the kept sections only, where 0.9.0 kept every class the script names. `cut!` answers
  `:script {:sections … :before … :after …}`. New: `shake/script-sections`,
  `shake/cut-script`, and `(shake/script-classes sections)`.
- The listeners the toast and the carousel shared with the dropdown, the navbar and the
  modals are their own now, in their sections; nothing a page does changed. Each section is
  a function of its own, called where it stands, so what it declares is its alone by the
  language. The script's bound is 208 lines of code (from 195), by the user's decisions, for
  those listeners and those functions.
- `ui_js_test` holds that each section is one function of its own and the script strict;
  the gallery's browser checks were run against the whole script, against it without
  comments, against its core alone and against it with each section left out in turn.
- **Fixed, in the browser checks:** the check of two quick presses on a rotating carousel read
  the slide it started from 1.3 s after stopping the rotation, which a tick's long scroll back
  from the last slide to the first outlasts; read mid-way, it expected the wrong slide (2 of 9
  runs in Chromium against the script without comments; the script was right). It now reads the
  row once it rests.

## 0.9.0 — 2026-12-03

The kit cut to what a host uses, for a release.

- `dev.arkaitz.uikit-base.shake/cut!`, a step for a host's build, run before web-base 0.30.0's
  `optimise!`: it reads the host's sources as text, works out which of the kit's classes the
  host can write, and writes `kit.css` and `ui-utilities.css` without the rules no kept class
  can match. Measured with Brotli on one of the set's hosts: `kit.css`, 8.2 KB minified, is
  5.8 KB cut; the utilities, 4.8 KB minified, under 100 bytes. Development and tests serve the sheets whole, as before.
- What a component can write is derived from the components' own source (`shake/registry`),
  and a test holds that every class `kit.css` names is a component's, the script's, or one of
  the five a host writes by hand (`ui-form`, `ui-grid`, `ui-num`, `ui-prose`, `ui-stack`).
- A host keeps what every component it can reach writes, every class a `ui-` name in its files
  can start, the classes the script names and its `:safelist`. The bare `"ui-"` is refused.
- The cut reads the strict CSS the kit writes and refuses any other, saying why; a rule goes
  only when none of its selectors can apply. Whether a cut sheet draws a page as the whole one
  does is judged by WebKit and Chromium over the gallery (`test/browser/shake-check.mjs`).
- Tests and the gallery run on web-base 0.30.0.

## 0.8.1 — 2026-11-30

- **Fixed:** `navbar` refused `:sections? true` on a bar with no items, so a host that draws one
  bar for every page, passing the option always, threw on its sign-in and error pages, which
  have no links. The option now does nothing there. Found adopting 0.8.0 in a host (academy
  U-D1).

## 0.8.0 — 2026-11-30

What adopting the navbar in four applications found missing.

**Breaking:**
- **`page-head` is the page's `h1` unless told** (`:level` defaults to 1; it was 2). The
  shell's header was the page's `h1` when it held the application's name; the navbar holds a
  link there, so a page drawn with `page-head` had no `h1`. A page that drew its own `h1` above
  a `page-head` passes `:level 2`.
- **web-base 0.28.0 is required**, for the section marks below.
- **The bar's page mark is judged as `nav.js` judges it**, so a page loads already marked as
  the script would leave it: an item whose path is the page but for its query (`/orders?all`
  on `/orders`) is marked `page`, a link to a fragment never is, and a host's own `"true"` or
  `"location"` on the current item is kept rather than replaced by `page`. Each was a
  disagreement the script corrected after the load.

**New:**
- **`navbar` `:sections? true`** marks the section a page belongs to: when no item is the page,
  the item whose path is the longest prefix of `:current` at a segment boundary is
  `aria-current="true"`, and the nav asks web-base's `nav.js` (0.28.0) to keep that mark right
  across swaps. A host's `"location"` on the section stands for the mark; a host's own `"true"`
  beside the option is refused.
- **`navbar-link`**, the link the bar draws for an item, which the bar now draws its items
  with. `:oob? true` adds `hx-swap-oob`, so an htmx answer aimed elsewhere — a cart's count —
  replaces the bar's link with the very same link: its class, its htmx and its mark survive the
  swap, which a host's own `[:a]` could not keep.
- **`testing/navbar`** reads the bar from a page as a reader meets it — brand, the nav's name,
  each item's href, text and mark, the end's text — so a host's test pins which links the bar
  offers rather than its markup.

**In your app:** bump web-base to 0.28.0; a page whose title was drawn by `page-head` now has it
as its `h1`, and one that drew an `h1` of its own above a `page-head` gives the latter `:level 2`.
A nav whose section mark you computed takes `:sections? true` instead; an item an answer updates
out of band is drawn with `navbar-link`.

## 0.7.0 — 2026-11-30

A navbar and a side menu, the variants of Bootstrap 5.3 the kit had left out with no reason
recorded, and a palette at AAA.

**Breaking:**
- **Every brand's colours change.** Regenerate your `ui-colors.css`
  (`(build/write! "brand.edn" "resources/public/ui-colors.css")`) and commit it with your
  `look_test`. Nothing in your markup changes. What changed is under *The palette* below.
- **web-base 0.27.0 is required**: the navbar follows its shell's `:header-width`, the side
  menu stands in its `:aside`, and its `nav.js` moves a nav's current mark after a swap.
- **The browser floor is about a year** (it was two): Chrome 142, Firefox 145, Safari 26.1.
  Invoker commands (`commandfor`) are the platform's, and the script's stand-in for them is
  gone, so in a Safari 26.1 never updated to 26.2 a `dialog-button` opens nothing.
- **Changes you will see**, with nothing to change in your code:
  - the breakpoints are in em (40, 48, 64, 80, 96em) and a container's bound in rem: at the
    default font size nothing moves, and a reader who raised it keeps the narrow layout as
    long as the text needs it. Write a host's own queries in em too;
  - the kit draws the checkbox and the radio, as it drew the switch, alike in every engine;
  - a select of one value draws its own arrow, level with the inputs beside it;
  - a progress with no value is the kit's: a third of the track sweeps across it, in stripes
    under reduced motion, the system's bar under forced colours;
  - a link chosen in an open offcanvas closes it, and the focus stays where the link took it.

**New:**
- **`navbar`**, passed as the shell's `:header`: a brand, items that are `wb/link`s (their
  attributes kept, so an out-of-band target survives) or a dropdown, and an `:end` for the
  identity. Below `:expand` (`:sm`, `:md`, `:lg`), and whenever its items do not fit its one
  row, they fold into a panel a toggle opens; `:sticky? true` keeps it at the top, with the
  scroll padding a fragment needs. It follows `:full`, `:measure` and `:aligned`. With no
  items, as on a sign-in or an error page, it is the brand and the end alone, with no nav.
- **`sidenav`**, a column of the site's pages for the shell's `:aside`, with headers and one
  level of groups, and the recipe that puts it in a responsive offcanvas: the menu in the
  page from 48em, sticky below the bar, titled; a sheet below it.
- **`offcanvas`** `:side :top` and `:bottom`, and `:responsive :sm|:md|:lg`, its body in the
  page from that breakpoint up under its title.
- **`dropdown`** `:direction :up|:start|:end`, `:align :end`, `:current`, disabled items,
  `[:header …]` and `:divider`, and a caret on every dropdown.
- **`tabs-nav`** `:vertical? true`.
- **Forms:** an inline radio group; `select` `:multiple? true`; `:plaintext? true`; a
  floating select; an `input-group` of several controls and parts, at one `:size`; a
  refused or touched-invalid check drawn in danger; `:invalid-message`, shown by the
  stylesheet once the browser judges the field; a file field's button as the kit's, a colour
  as a swatch.
- **`dialog`** `:size :xl`, `:fullscreen :sm|:md|:lg`, `:align :top`, and
  `dialog-button :replace? true`, which goes from one dialog to another.
- **Feedback:** `spinner` `:grow?` and `:size`; `placeholder` `:widths` and `:size`; filled
  toasts and nine `toasts` placements; `progress` `:show-label?`; `badge :primary`; a
  disabled `close-button`.
- **Lists and cards:** `accordion` `:flush?`; `list-group` `:numbered?`, `:horizontal`,
  disabled items and rows that are an action; `card` `:subtitle`, `:horizontal`,
  `:overlay?`, and a flush list edge to edge.
- **Navigation:** `pager`'s `:ellipsis`; the crumbs' divider, `--ui-crumbs-divider`, a
  host's to set.
- **`carousel`** `:indicators?` and `:fade?`.
- `ui.js` grows from 150 lines of code to 195, each raise the user's decision with its
  reason in `ui_js_test`.

**Kept out, on purpose:** a dropdown is links and forms, never an ARIA menu with a roving
focus; `tabs-nav` is links between pages, never a tablist of panes a script swaps; the
crumbs' divider is a string, where Bootstrap also takes an image, whose colours no audit
reads; a card's image is at its top or beside it, never at its foot (Bootstrap's
`card-img-bottom`); no free matrix of colours, no inline style, and no `!important`, as before.

**The palette:**

- **AAA.** Every text the kit paints reads at 7:1 on the ground it paints it on: body and
  muted text, links, and every button's label, brand and status. A brand fill too near an
  end of the range for its states moves the least its states need.
- **States you see.** Each state of a fill stands ΔE_OK 0.10 from the last. A status
  button's hover desaturates (warning's also lightens), its pressed state a step further; a
  brand button's hover and pressed states keep moving its lightness.
- **Canvas states.** A plain control's hover ground stands ΔE_OK 0.05 from its rest, and a
  new token, `--ui-surface-active`, a further step where a pressed or toggled-on plain button
  sinks (it painted the cards' tier, lighter than the rest in light).
- **Status colours by our own rule.** They turn toward your primary — half the hue
  difference, at most 15°, never out of their family, none for a grey brand or one nearly
  opposite — while staying apart under every colour vision and clear of your primary. Where
  no colour holds all of it, the family keeps basaku's and the build **warns**, in the
  file's header and on stderr, naming the family, the scheme and the distance.
- **Badges** carry a 1px edge in their family's border (the neutral one in the strong
  border), so a status fill that stands near its canvas keeps its shape; the height is
  unchanged.
- The dark canvas darkens only as far as muted text at 7:1 needs; links and muted text read
  at 7:1 in a hovered table row too.

## 0.6.0 — 2026-11-16

basaku's scales and personality, Bootstrap 5.3's utilities and grid, and the components
that need a script, with the one script they need.

**Breaking:**
- **The scales are renamed** after basaku's, and kit.css declares no custom property: the
  scales live in the generated colours file now. In your own CSS:

  | 0.5.0 | 0.6.0 |
  |---|---|
  | `--ui-space-xxs` … `--ui-space-xl` | `--ui-spacing-xxs` … `--ui-spacing-xl` (new: `-xxl`, `-xxxl`) |
  | `--ui-font-xs` … `--ui-font-xl` | `--ui-font-size-xs` … `--ui-font-size-xl` (new: `-xxl`, `-xxxl`) |
  | `--ui-duration` | `--ui-duration-normal` (new: `-fast`, `-slow`) |
  | `--ui-ring` | `--ui-focus-outline-width` |

  `--ui-radius-sm` `-md` `-lg` `-full` and `--ui-shadow-sm` keep their names. An old name
  is simply unset, with no error anywhere: search your app.css for it.
- **A change you will see:** the layout scales grow with the screen, at 640px and 1024px,
  as basaku's do. Below 640px `--ui-spacing-md` is 0.85rem (it was 1rem everywhere) and
  `--ui-font-size-xl` 1.25rem (it was 1.44rem); dark shadows are darker than light ones.
- **web-base 0.25.0 is required:** the plugin loads its script through a plugin's
  `:scripts`, which 0.25.0 is the first to take.
- **A script on every page:** the plugin loads `/ui/ui.js`, deferred, under the page's
  nonce, and a third stylesheet, `/ui/ui-utilities.css`, after kit.css. A CSP that allows
  scripts by nonce needs nothing more.
- **The generated colours file holds the scales**, so a 0.5.0 file is not what
  `build/expected` answers for the same brand: your drift test reds until you regenerate.
- **brand.edn is a closed map of more keys.** `read-brand` takes `:primary` and the options
  below, and refuses anything else, naming the path and what is wrong: a file that cannot
  be read, is not EDN or holds no map; a missing `:primary`; a key the kit does not know
  (listed); a seed that is no `#rrggbb` colour; a level that is none of its axis's
  (listed). These replace 0.5.0's one message, "must hold {:primary …} and nothing else".
- **CLAUDE.md's rule 4 changed**, by the user's decision of 2026-11-15: from "colour is the
  only knob" to basaku's own closed knobs, the colours, a presence and four personality
  axes. Everything else is still decided once, and hand CSS still overrides anything.

**Added — theme.**
- brand.edn takes up to three seeds, `:primary`, `:secondary` and `:tertiary` (the last
  two derived from the primary when absent); `:presence`, `:calm` (the default),
  `:balanced` or `:vivid`; and four personality axes, each one of basaku's levels:
  `:density` (`:compact` `:cozy` `:comfortable`), `:roundness` (`:sharp` `:soft` `:round`),
  `:typography` (`:sans` `:serif` `:mono`) and `:elevation` (`:flat` `:normal` `:raised`,
  which also sets the dark surfaces' tiers). The defaults are basaku's: cozy, soft, sans,
  normal.
- The scales are basaku's: spacing `xxs`…`xxxl`, radius `none`…`full`, type `xs`…`xxxl`,
  shadows `sm`…`xl`, families, line heights, weights, motion, z-index, opacity and focus.
  Held to basaku's own output, exact: the colour options for 19 seeds by 3 presences by 3
  elevations and 30 seed cases (14472 tokens; all 201 palettes pass the full audit), and
  the scales for eleven personality cases of 99 declarations each.
- `@layer uikit` names three sub-layers, `base`, `components` and `utilities`, in that
  order: a utility beats a component by its layer, with no `!important`, and your
  unlayered stylesheet still beats all three.

**Added — utilities and grid.** `ui-utilities.css`, generated in `@layer uikit.utilities`.
- A twelve-column CSS grid: `ui-layout`; spans `ui-col-*` and `ui-col-{bp}-*`; `ui-offset-*`;
  gutters `ui-g-*` `ui-gx-*` `ui-gy-*`; `ui-order-*`; `ui-layout-cols-*`; `ui-col` and
  `ui-col-auto`; and the containers `ui-container`, `ui-container-fluid`, `ui-container-{bp}`.
- Every family of Bootstrap 5.3.8's utilities as `ui-<name>`: display (print too), flex,
  spacing on the kit's scale, sizing, position, borders, radii, shadows, type, text,
  colours, and the helpers (clearfix, ratio, fixed and sticky, stacks, visually-hidden,
  stretched-link, truncate, vr, icon-link, focus-ring).
- Breakpoints are basaku's: `sm` 640, `md` 768, `lg` 1024, `xl` 1280, `xxl` 1536.
- 79908 bytes, 10132 gzipped (Bootstrap's utilities and grid are 107938 and 70323 bytes),
  held to that plus a tenth by a test.

**Added — CSS components**, with no script.
- Buttons: `:variant` `:outline-<fill>` and `:link`, `:block? true`; `toggle-button`, its
  `aria-pressed` the server's; `button-group`, named by a required `:label`, each item
  keeping its own height, so a `confirm` that opens inside it stretches none of its
  neighbours; `close-button`,
  named by the new kit word `:uikit-base/close`.
- Forms: `field` `:size`, `:type "switch"` and `"range"`, `:before` and `:after` (an input
  group), `:floating? true` (a placeholder required); `input-group`. A text control is
  edged in danger once left invalid, and in success once a required one is filled, never
  before it was touched.
- Feedback: `alert` (a `:heading`; a way out, either `:dismiss-href` or `:dismiss-param
  "outcome"`, which goes back to the request's own path and query with every pair of that
  name, as Ring decodes it, taken out and the others kept as they came, so a page's
  `?day=` survives it);
  `badge` `:label` and `:corner?
  true`; `progress` and `meter`, named by a required label, their numbers checked;
  `spinner` and `placeholder`, saying the kit word `:uikit-base/loading`. Every motion
  stops under reduced motion.
- Lists: `list-group`, its items `[path content attrs?]`, the attrs on the item's `<li>`
  (an `id`, `data-*`, `draggable`, a hook class) with the kit's class kept; `table` `:striped?` `:hover?` `:bordered?` `:compact?`; `pager`
  `:pages`, `:current` and `:size`; `tabs-nav` `:style :pills`, `:fill?` or `:justify?`.
- Cards: `card` `:image` (an alt required unless `:decorative? true`) and `:nav`;
  `card-group`; `figure`, its caption required; `collapse` and `accordion` on the
  platform's `<details>`, `:name` for one exclusive group; `scroller`, a named,
  keyboard-reachable line that snaps.

**Added — interactive components**, on the platform's own elements, with `ui.js` for what a
browser of the floor lacks.
- `dialog` and `dialog-button`: the modal `<dialog>`, opened by an invoker command, named by
  its title; `:size`, `:fullscreen?`, `:scrollable?`, and `:static?` (`closedby=none`: only
  its own buttons close it). `offcanvas`: a dialog drawn as a sheet at the inline `:start`
  or `:end`.
- `dropdown` and `popover`: a button and the platform's popover, placed by CSS anchor
  positioning. A dropdown holds links and actions, never an ARIA menu.
- `tooltip`: the server's text in a `role=tooltip`, named first in the trigger's
  `aria-describedby`; shown on hover and focus, kept while the pointer rests on it, hidden
  150 ms after neither is hovered or focused, and by Esc (WCAG 1.4.13). A trigger that Tab
  cannot reach is refused.
- `toasts`, a polite live region, and `toast`: `:timeout-ms` counts down only while it is
  neither hovered nor focused, and a toast is never the only copy of a message (WCAG 2.2.1).
- `carousel`, as the ARIA practices draw one: without the script, a row that snaps; with it,
  previous and next buttons, and `:interval-ms` from 334 ms (WCAG 2.3.1's three changes a
  second) to 2147483647 ms (the most a browser's timer holds), refused outside. The
  rotation waits while hovered, stops for good once the focus enters, and never starts under
  reduced motion.
- `scrollspy`: `#fragment` links, the one whose section is in view `aria-current=location`.
- `ui.js`, the kit's one script: invoker commands, `closedby` and anchor positioning where
  the browser has none, detected once as it loads; the toasts' timer, the carousel, the
  scrollspy. It writes no markup, no text and no inline style as a string, evaluates no
  string, fetches nothing, and positions only through single CSSOM properties
  (`style.setProperty`), which `style-src 'self'` allows. At most
  150 lines of code, which `ui_js_test` holds.
- Seven new kit words for the carousel, in English and Spanish, beside `:close` and
  `:loading`.

**Added — testing.**
- `testing/alerts`: every notice and alert of a page, in page order, as `{:kind :role
  :heading :text :dismiss}`, the dismissal `{:href :name}` or nil: what the reader is told
  and where its way out goes, read from the kit's markup, so a host's test pins those and
  not the markup.
- `testing/unaudited-pairs`: every element of a page whose own classes combine colour
  utilities into a pair basaku never audited — a text utility on a fill, a fill on a
  background utility, two fills.
- `clojure -M:gallery [port]`: every public component on one page, served by web-base under
  the template's CSP; `gallery_test` holds that none is missing, that the page carries no
  inline style, handler or un-nonced script, and that every class it draws is defined.

**Named deviations from Bootstrap.** A parity test reads Bootstrap 5.3.8's utilities and
grid and requires each of its 1705 classes to equal the kit's, after a stated
normalisation, or to be one of 444 named deviations. They fall in these classes:
- logical sides only (`ui-ms-*` is `margin-inline-start`), no `!important`, basaku's
  breakpoints and scales;
- colour utilities only from audited pairs: inks at AA on every canvas, background
  utilities on the three neutral surfaces only, a fill with its own ink (`ui-text-bg-*`),
  edges from the audited ones; no opacity, subtle, emphasis, gradient or transparent
  variants, and one focus ring;
- the grid a CSS grid, not a flex row with negative margins: `row` is `ui-layout` and
  `row-cols-*` is `ui-layout-cols-*`, since `ui-row` is the kit's rows component;
- a scrolling region is positioned, and a shadow keeps the focus ring's halo beneath it.

The full list, each entry with its reason, is `deviations` in
`test/dev/arkaitz/uikit_base/kit_test.clj`. Beyond the utilities, there is no navbar (an
`offcanvas` holds a narrow screen's navigation), and a dropdown is never `role=menu`.

**Browser evidence.** `test/browser/gallery-check.mjs` runs the gallery in WebKit 26.4 and
Chromium 145, natively and with the floor's gaps forced (invoker commands cancelled,
`closedBy` deleted, anchor positioning faked away; in Chromium also anchor positioning
without `anchor-scope`): twelve checks per mode, all passing, recorded in
`test/resources/browser-checks.edn`. `browser_checks_test` holds that every check passed
and that kit.css, ui-utilities.css, ui.js and the script are the bytes they ran against.
Not verified:
- the `closedby` shim in a Chromium without it (131–133): Chromium's own cannot be
  switched off, so the shim's Esc decision is read from `defaultPrevented`; WebKit 26.4,
  which lacks `closedby`, runs the shim for real;
- Firefox: no engine of it was on the machine;
- a real Safari 18.x: its gaps are forced in WebKit 26.4 and Chromium, never run.

**A platform note:** in WebKit, a dialog opened by a mouse click gives the focus to
`<main>` on Esc, not to its button, since a click does not focus a button there; opened by
the keyboard it gives it back to the button (measured).

**In your app:**
1. Bump web-base to 0.25.0.
2. Rename the tokens in app.css, by the table above.
3. Take the brand options you want into brand.edn, if any, and regenerate ui-colors.css
   with `build/write!`; your drift test goes green again.

Optional: your hand-built literals of a notice or an alert in tests can become
`testing/alerts`, and the dismiss paths your views compute (`(:uri request)` and its
kin) can become `:dismiss-param "outcome"`, which also keeps the page's other parameters.

Nothing else is required. A few keys that 0.5.0 passed through as attributes are options
now: `badge`'s `:label` and `:corner?`, `card`'s `:image` and `:nav`, and `:block?` on
`button` and `link-button`.

## 0.5.0 — 2026-11-15

- **A fix you will see on a phone:** a confirm's screen-reader text inside a scrolling
  table escaped the region and widened the page (366px on a 360px screen, measured in
  booking). The region is positioned now, and a test requires every scrolling rule to be.
- `ui/sentence`: Hiccup parts where a translated word's `%1`, `%2` stand, in the
  translation's order, so a time inside "Due %1" keeps its `datetime`.
- `dev.arkaitz.uikit-base.testing`, for a host's tests: `actions` reads the kit's
  actions and confirms back from a page (path, hidden fields, visible label, the name a
  screen reader hears, a confirm's first step); `accessible-name`. Hold the name, not
  the label: the label stays the same when a subject is lost.

## 0.4.0 — 2026-11-15

More components, and better ones, adopted by every host of the set.
- **A fix you will see:** a variant button kept its own text colour only at rest; hovered
  or pressed it painted the surface's text on its own fill (1.01:1 at worst). Every
  variant now keeps its `on-` colour on hover and press. In every release since 0.1.0.
- **Behaviour change:** a refused field is described by its error *and* by your own
  `aria-describedby`, joined, the error first; it used to drop yours. With no error yours
  stands, and a blank one is no attribute.
- **Markup change:** the pager's "page 2 of 5" is `span.ui-pager__where`.
- `field`: `:hint`, `:required? true`, and `:type "radio"`, a fieldset its legend names,
  each radio refused and described like any control.
- New components: `link-button`, `action` and `confirm` (a two-step action with no
  script), `empty`, `pairs`, `time`, `page-head`, `crumbs` (kit word
  `:uikit-base/breadcrumbs`), `tabs-nav`, `secret` (kit word `:uikit-base/shown-once`),
  `thread` and `message`.
- `table` `:scroll-label` (a region the keyboard scrolls) and the `ui-num` cell; `card`
  `:title` and `:footer`.
- From the four hosts' adoption, before release: `page-head` is an `h2` unless told (the
  shell's header holds the `h1`); `confirm` takes `:first` (the opening step's variant
  and attributes, never htmx, which would post on the first press) and `:details` (the
  element's, never `open` nor a non-GET htmx verb); `link-button` takes a `:subject` and
  `:download? true` (a plain link to a path on this origin, loaded as a document);
  `secret` a `:note` in place of the kit's; `action` a `:before`; `time` epoch
  milliseconds, years 1 to 9999.
- kit.css: control states (hover, placeholder, read-only, disabled over all), an input
  the height of a button, a pressed and a busy button, `ui-stack`, `ui-cluster`,
  `ui-grid`, `ui-sr-only`, `ui-prose`; every side a logical one, so a right-to-left page
  mirrors.
- The kit's own tests now model the cascade, refuse a colour that is not the palette's
  and a focusable without the two-band ring; the defect above is what they found first.

## 0.3.0 — 2026-11-15

Additive; nothing a 0.2.0 host does changes.
- `ui/cell`: a table cell with attributes of its own, `(ui/cell {:class "yours"} …)` — a
  `<td>` in a row, the row's header `<th>` under `:row-header?`, a `scope=col` header in
  `head` (its `scope` kept whatever the attrs say). It means something only inside
  `ui/table`.
- `ui/table`: a column whose `head` entry is nil is not drawn, in the head or in any row,
  so a column shown only sometimes is `(when shown? "Label")` in the head. A column that
  is always there with an empty header is `""`. Without a head, a nil cell is an empty
  `<td>`, as before.
- `ui/rows` `{:plain? true}` (`ui-rows--plain`): rows with no line, padding or border, for
  a list that is only a list (shop's U-K10).

## 0.2.0 — 2026-11-14

From the shop's adoption (its FRICTION.md, U-K2, U-K3, U-K4, U-K6).
- **Breaking:** `ui/pager` takes the request, `(ui/pager request opts)`. Its words are the
  kit's, in the reader's language — `:uikit-base/previous`, `/next`, `/pages`, which the
  plugin brings (English, Spanish) and your dictionary overrides — in English where neither
  speaks it; a label you give still wins, and a link is never unnamed.
- **Breaking:** the plugin brings a dictionary, so a host using it names its locale,
  `:i18n {:default-locale …}`; web-base refuses the boot otherwise, naming the key.
- `ui/rows` and `ui/row`: a list of rows that wrap, each addressed by its own attributes
  (an id, what htmx targets); `{:ordered? true}` for an `<ol>`. `ui/table` takes `:row-attrs`, a function of each row.
- `ui/field` `:type "checkbox"` (ticked by `value`, sending its attrs' `:value`, the box
  before its label) and `:inline? true` (label and control on one line).
- kit.css: `.ui-rows`, `.ui-row`, `.ui-field--inline`, `.ui-field--check`, `.ui-check`.

## 0.1.0 — 2026-11-14

The first release.
- A colour engine ported from basaku: `brand/theme` derives 72 tokens, light and dark, from
  one brand colour, held to basaku's own output for nineteen seeds; `audit` holds them to
  basaku's 145 contrast pairs; `emit` writes the colours file (with the bridge that makes
  web-base's `--wb-*` follow it); `build` generates it for a host, refusing a palette that
  breaks a pair, and answers what a host's drift test compares. Never loaded at run time.
- `kit.css`: buttons, form fields, notices, tables, pager, badges, cards, the focus ring,
  basaku's scales — all in `@layer uikit`, so a host's own CSS always wins.
- Components: `button`, `post-form`, `field`, `notice`, `table`, `pager`, `badge`, `card`.
- `web/plugin`: serves `/ui/` and links the default colours and the kit.
