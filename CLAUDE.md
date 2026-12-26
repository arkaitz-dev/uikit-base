# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in
this repository.

## What this is

`dev.arkaitz/uikit-base` — the look of a web-base host, decided once: a colour engine
that derives an accessible palette, light and dark, from one brand colour; a CSS kit
whose classes are its contract; and Hiccup components that put those classes on the
markup web-base already knows how to make correct. A plugin of web-base, the root of
the set, like db-base and auth-base.

The colour engine is a port of the user's own, in `../../zig/basaku` (`src/css/brand.zig`,
`color_space.zig`, `state_colors.zig`, `boundary.zig`, `cvd.zig`, `wcag_audit.zig`).
Their lesson, which this library exists to keep: **a colour system and a well-designed
kit beat a theme system.** The knobs are basaku's own and closed — the colours, a
presence, and four personality axes (since 0.6.0) — everything else is decided once; hand
CSS can always fine-tune anything.

The plan this repository was built from is the last section of
`~/.claude/plans/snazzy-imagining-sketch.md` ("uikit-base").

## The rules that must survive contact with code

**1 · The engine is never loaded at run time.** A host generates its colours with
`uikit-base.build`, commits the file, and a test of its own regenerates it and compares.
The components and the plugin never require `color`, `brand`, `audit`, `emit` or
`build`, and `structure_test` holds them to it.

**2 · Fidelity to basaku is measured, and every departure is registered.** The port answers
the same hex as basaku for every token, seed and scheme of the golden table in
`test/resources`, which basaku itself produced (its commit sha is recorded beside it) —
except where `test/resources/improved-tokens.edn` registers an improvement the user
decided (2026-11-26: AAA text, perceptible states, status colours by our own rule, canvas
states, and their consequences). Each entry names the token and the scheme, the decision,
why, and the properties that hold it instead, which `palette_test` measures over a corpus
of 291 brands with an oracle written apart from the engine. A change no entry names reds; so
does an entry that changes nothing; tokens and audited pairs the palette adds are registered
too. Improve where it is better, never to differ: `StrictMath`, exact equality, no tolerance
for an unregistered token — a mismatch is a bug to diagnose.

**3 · Hand CSS always wins.** Every rule of `kit.css` is inside `@layer uikit` and none
carries `!important`; a host's unlayered stylesheet therefore overrides any of them with
no specificity to match. The one exception is deliberate: the bridge that maps web-base's
`--wb-*` onto the palette is **unlayered**, in the generated colours file, because
`wb.css` is unlayered and an unlayered rule beats every layered one.

**4 · The knobs are basaku's, closed, and nothing else.** A brand names up to three
seeds, a `:presence`, and the four personality axes `:density`, `:roundness`,
`:typography` and `:elevation`, each one of basaku's levels; `read-brand` refuses
anything else. The scales they shape (spacing, radius, type, shadows, motion) are basaku's
own, generated into the host's file beside the colours, and held to basaku's output by
`scales_test`. Changed from "colour is the only knob" by the user's decision of 2026-11-15
(the 0.6.0 plan, "Adoptar las escalas de basaku"). A new option needs the user's decision
and a paper trail.

**5 · Layers decide, not specificity.** `@layer uikit` names `base`, `components` and
`utilities`, in that order, and every rule sits in one of them: a utility wins over a
component by its layer, with no `!important`, and the host's unlayered CSS still wins over
all three. `kit_test`'s cascade model ranks by layer first; a rule left directly in
`uikit` is refused.

## Traps already identified

- **A layered remap of `--wb-*`** loses silently to `wb.css` and leaves the shell
  neutral with every test green. Only a computed-style check in a browser sees it.
- **A plugin stylesheet outside the plugin's `:assets` path** is refused by web-base
  (`plugin.clj:84-89`); the per-host colours file is the host's own stylesheet.
- **Native images** serve only what the metadata's globs name; `native_test` holds the
  globs to the files.
- **`color-scheme`** must be declared, or form controls and scrollbars stay light under
  dark tokens.

Commands go here only once they have been run and observed to work. Observed:

    clojure -M:test                        # whole suite; prints "Ran N tests containing M assertions."
    clojure -M:test -n <namespace>         # one namespace
    clojure -M:build-test                  # the release guards, against real git
    clojure -X:lucide :names '[x menu]'    # Lucide's icons the kit draws, copied beside its components
    node test/browser/battery.mjs run webkit      # the browser checks, all nine jobs; then `run chromium`
    node test/browser/battery.mjs records         # the four test/resources/*-checks.edn, from what both saw

**The kit's icons are files, committed** (since 0.12.0, when the generated sprite went):
`resources/…/public/svg/icons/lucide/` holds exactly the ones its components draw, byte for
byte Lucide's, with its `LICENSE`; `icons_test` holds them to it. `lucide.clj` pins the
release and its digest.

**The browser battery** (`PLAYWRIGHT_CORE` and `CHROMIUM` as README, "Browsers", says) is what
turns a `*_checks_test` green again after a change to a file it hashes, never an edit of the
record. The components' source is not one of those files: the records hold the digest of what the
gallery answers (`pages.clj`; `clojure -M:pages [file]` prints it), so run the suite first, and
the battery only if a `*_checks_test` reds. It takes some four hours and its checks time frames. On 2026-12-24 the Mac lost mains
power near the end, low power mode came on, and the two Chromium jobs that ran after it redded on
carousel and navbar checks their cut does not touch, taking twice their time. Repeated on mains the
next day both came out as expected, under a load average of 8 to 32: check the power first
(`pmset -g`), and run again only the jobs that need it, `battery.mjs run chromium sc-no-toast`.

The default colours the kit ships (`resources/…/public/ui-colors.css`, from
`default-brand.edn`) are regenerated, after a change to the engine or the brand, by

    java -cp "$(clojure -Spath -M:test)" clojure.main -e "(require 'dev.arkaitz.uikit-base.build) (dev.arkaitz.uikit-base.build/write! \"default-brand.edn\" \"resources/dev/arkaitz/uikit_base/public/ui-colors.css\")"

and `build_test` reds until they are.

The utilities and the grid (`resources/…/public/ui-utilities.css`) are regenerated, after a
change to `dev.arkaitz.uikit-base.utilities`, by

    java -cp "$(clojure -Spath -M:test)" clojure.main -e "(require 'dev.arkaitz.uikit-base.utilities) (dev.arkaitz.uikit-base.utilities/write! \"resources/dev/arkaitz/uikit_base/public/ui-utilities.css\")"

and `utilities_test` reds until they are.

The goldens (`test/resources/basaku-goldens.edn`, `basaku-audit-pairs.edn`) are basaku's
own output, printed by a temporary `src/golden_export.zig` in a scratch clone of basaku
(never in basaku itself): `zig test src/golden_export.zig --test-filter "export …"`.

`structure_test` starts a fresh JVM to see what the runtime namespaces load: a test JVM
has already loaded whatever the other tests needed, so only a new one can testify.
