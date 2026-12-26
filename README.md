# uikit-base

The look of a [web-base](https://github.com/arkaitz-dev/web-base) application, decided
once. You give a brand colour; you get an accessible palette, light and dark, basaku's
scales, a CSS kit whose classes are its contract, Bootstrap's utilities and a grid, and
Hiccup components that put those classes on correct markup. Your own CSS always wins over
the kit.

It is not a theme system. The knobs are basaku's and closed: up to three seed colours, a
presence, and four personality axes, each one of a few levels. Everything else is decided
in the kit. Anything you want different, you write in your own stylesheet, and it
overrides the kit without a fight.

```clojure
dev.arkaitz/uikit-base {:mvn/version "0.13.0"}
```

It needs web-base 0.25.0 or later, 0.27.0 or later from uikit-base 0.7.0, 0.28.0 or later from 0.8.0, 0.32.0 from 0.11.0, 0.32.2 from 0.11.1, 0.32.3 from 0.11.2, 0.32.4 from 0.11.3, 0.34.0 from 0.12.0, and 0.34.1 from 0.12.1.

## In a host

1. **The plugin**, beside web-base's others:

   ```clojure
   (wb/handler {:plugins     [(uikit-web/plugin) …]
                :stylesheets ["/ui-colors.css" "/app.css"]
                :static      {:root "public"} …})
   ```

   It serves `/ui/` and links, after `wb.css`, the kit's default colours, the kit and its
   utilities; your colours and your stylesheet come after, in your `:stylesheets`. It
   loads the kit's one script, `/ui/ui.js`, on every page. It brings the kit's own words
   (English, Spanish) as a dictionary, so your `:i18n` names a `:default-locale`; a word
   of yours under `:uikit-base/…` replaces the kit's.

2. **Your brand**, in `brand.edn` at the project's root. Only `:primary` is required:

   ```clojure
   {:primary    "#2563eb"
    :secondary  "#64748b"        ; and :tertiary; both derived from :primary when absent
    :presence   :balanced        ; :calm (default) :balanced :vivid
    :density    :compact         ; :compact :cozy (default) :comfortable
    :roundness  :round           ; :sharp :soft (default) :round
    :typography :serif           ; :sans (default) :serif :mono
    :elevation  :raised}         ; :flat :normal (default) :raised
   ```

   Presence is how much of the brand the canvases carry. Density scales the spacing,
   roundness the radii, typography the families and their leading, elevation the shadows
   and the dark surfaces' tiers. A key the kit does not know, a seed that is no `#rrggbb`
   colour, or a level an axis does not have is refused, naming it.

3. **Your colours**, generated once and committed (`resources/public/ui-colors.css`),
   never by hand and never at run time. The file holds the palette and the scales your
   brand shapes:

   ```clojure
   (require 'dev.arkaitz.uikit-base.build)
   (dev.arkaitz.uikit-base.build/write! "brand.edn" "resources/public/ui-colors.css")
   ```

   A palette that would break an audited contrast pair is refused, naming the pair, and
   nothing is written. Add a test that holds the file to the brand, so one never changes
   without the other:

   ```clojure
   (is (= (build/expected "brand.edn") (slurp "resources/public/ui-colors.css")))
   ```

   The engine (`color`, `brand`, `scales`, `audit`, `emit`, `build`, `utilities`) is in
   the jar, but a running host never loads it.

4. **For a release, the kit cut to what you use** (since 0.9.0). In development and in tests
   the kit's sheets are served whole. In your `build.clj`, before web-base's `optimise!`
   and on a clean class directory:

   ```clojure
   (require 'dev.arkaitz.uikit-base.shake)
   (dev.arkaitz.uikit-base.shake/cut! {:sources ["src"] :out "target/classes"})
   ```

   It reads every file under `:sources` as text — never loading it — and writes `kit.css`
   and `ui-utilities.css` without the rules no class you can write would match, and since
   0.10.0 `ui.js` without its comments and without the sections of the components you do
   not draw (see "The script"), where `optimise!` finds them before the jar's,
   minifies the sheets, and fingerprints and compresses all three. Measured with Brotli on one of the set's
   hosts, a shop: `kit.css` is 17.4 KB as written and 8.2 KB minified, and 5.8 KB cut; the
   utilities, 4.8 KB minified, come to under 100 bytes; `ui.js`, 5.9 KB as written, is
   1.9 KB for a host that draws no tooltip, toast, carousel or scrollspy.

   What it keeps errs towards keeping, since a rule cut and then needed is a page drawn
   wrong:

   - **a component you can reach keeps everything it can write**, in every variant: a file
     that names the kit's namespace and holds a component's name as a word — through an
     alias, a `:refer`, a `resolve`, a keyword — keeps it. What each component can write is
     read from the kit's own source, never listed by hand;
   - **every `ui-` name in your files keeps every class that starts so**, wherever it
     stands: `"ui-stack"`, `:div.ui-d-none`, a class in a template or a script of yours.
     `(str "ui-col-" n)` keeps every `ui-col-` class. The bare `"ui-"` is refused, naming
     the file and the line: a class built from it could be any;
   - the classes the kit's script names, in the part of it every release ships and in the
     sections you keep: a section is kept when any of the above keeps its component's
     class (`ui-tooltip`, `ui-toast`, `ui-carousel`, `ui-scrollspy`) or any class that
     section itself names, so it errs towards shipping the script;
   - `:safelist #{"ui-m-3" …}`, for what no file spells: a class whose name is put together
     from pieces that are not `ui-` names, or a component reached without ever naming the
     kit's namespace in the file that calls it.

   Add a test that every class your pages draw is one the cut keeps — render your pages,
   read their classes, and ask `(shake/keeper (shake/kept-classes {:sources ["src"]}))`:
   it is the witness that nothing your suite draws would be cut.

   The cut reads the kit's own sheets and no other: your stylesheet and your colours are
   minified and compressed by `optimise!`, never cut.

   Since 0.12.0 it also says which SVGs you draw, for web-base's `optimise!` to cut each
   group's sprite to (see "Icons and other SVGs"): those of the components you can reach (a
   notice keeps its four kinds, a close button its `x`), every `:<group>/<name>` your files
   write whose group is one web-base serves, prose and markup included, and
   `:safelist-svg #{:flags/es …}` for the rest — a keyword you build at run time with
   `(keyword "flags" code)`, a file outside `:sources`, or a drawing another library's
   component draws. A keyword of a served group that does not hold that name is refused,
   naming the file and the line. It reads the groups from `:roots`, the very roots you give
   `optimise!`, so `cut!` is given them too:

   ```clojure
   (let [cut (shake/cut! {:sources ["src"] :out "target/classes" :roots asset-roots})]
     (optimise! {:roots asset-roots … :svg {:keep (:kept (:svg cut))}}))
   ```

   `cut!` answers `:svg {:kept #{:icons.lucide/x …} :before 8 :after 5}`: what it keeps,
   and how many drawings the groups hold and how many it kept. Add them to your witness: every keyword `(ut/svgs html)`
   reads from a page is one the cut keeps.

## The palette

The colours are not a theme to pick from: they are derived. From the one to three colours
you choose, the engine builds the palette that is best for accessibility and for function,
and the kit paints with nothing else.

From the seeds come the 72 colours of basaku's `brandTheme` — `--ui-background`,
`--ui-surface`, `--ui-on-surface`, `--ui-primary`, `--ui-on-primary`, `--ui-primary-hover`,
`--ui-danger`, `--ui-danger-ink`, `--ui-focus-ring`, … — and one of the kit's own,
`--ui-surface-active`. The engine is basaku's, held to its output for nineteen seeds and 201
cases of its options wherever this palette keeps basaku's colour; where it improves on it,
the change is registered and held by properties measured over 291 brands, in light and in
dark:

- every text the kit paints reads at 7:1 (AAA) on the ground it paints it on — body, muted,
  links and every button's label;
- each state of a fill is a visible step from the last (ΔE_OK 0.10). A brand fill's hover
  and pressed states move its lightness; a status fill's hover desaturates it, and its
  pressed state is a step further;
- a plain control's hover and pressed grounds stand a visible step apart (ΔE_OK 0.05), and
  the pressed one sinks, in both schemes;
- the status colours turn toward your brand by a rule of their own — half the hue
  difference, at most 15° and never out of their family — while staying distinguishable
  under the three colour-vision deficiencies and clear of your primary. Where one cannot,
  it keeps basaku's colour and the build says so, in the colours file's header and on
  stderr: your brand sits in that status's family;
- boundaries read at 3:1 and the focus ring against its halo at 9:1.

The dark canvas is basaku's, darkened only as far as muted text at 7:1 needs (at most 0.012
in OKLab lightness, none for most brands).

Dark follows `prefers-color-scheme`; a page with `class="dark"` or `class="light"` on
`<html>` says it instead. web-base's own `--wb-*` follow the palette, so the shell and
auth-base's pages wear the brand too.

## The scales

basaku's, under the kit's prefix, in your colours file: `--ui-spacing-xxs` …
`--ui-spacing-xxxl`, `--ui-radius-none` … `--ui-radius-full`, `--ui-font-size-xs` …
`--ui-font-size-xxxl`, `--ui-shadow-sm` … `--ui-shadow-xl`, `--ui-font-family-*`,
`--ui-line-height-*`, `--ui-font-weight-*`, `--ui-duration-fast` `-normal` `-slow`,
`--ui-easing-*`, `--ui-z-index-*`, `--ui-opacity-*`, `--ui-focus-outline-width` and
`-offset`. Spacing, type and shadows grow at 40em and 64em (640px and 1024px at the default
font size, and later for a reader who raised it); shadows differ by scheme.
Use them in your own CSS and they follow the brand.

## The kit's classes

| Class | What it is |
|---|---|
| `ui-btn`, `ui-btn--primary` `--secondary` `--success` `--danger` `--warning` `--info`, `ui-btn--sm` `--lg` | buttons, and links that look like them |
| `ui-btn--outline-primary` … `--outline-info`, `ui-btn--link`, `ui-btn--block` | a fill's outline, a button that reads as a link, one as wide as its container |
| `ui-btn-group`, `ui-close` | buttons drawn as one control; a close mark |
| `ui-action`, `ui-confirm` | a row's one-button form; the same that asks first |
| `ui-form` | a form's stacked layout |
| `ui-field`, `ui-field__label`, `ui-input`, `ui-field__hint`, `ui-field__req`, `ui-field__error` | a field, its label, control, hint, required mark and error |
| `ui-field--inline`, `ui-field--check`, `ui-check` | a field on one line, or a radio group's radios side by side; a checkbox field and its box |
| `ui-field--group`, `ui-field__choice` | a radio group and each of its choices |
| `ui-input--sm` `--lg`, `ui-input--code` | a control level with a small or large button; one in figures of one width |
| `ui-input--plaintext` | a read-only value read as text, with no edge or ground of its own, level with the fields beside it |
| `ui-switch`, `ui-range`, `ui-field--floating` | an on-off switch, a slider, a label floating inside its control — a text control's, a textarea's or a select's |
| `ui-input-group`, `ui-input-group__text`, `ui-input-group--sm` `--lg` | text or buttons joined to the edges of one control or several; a size for all its parts |
| `ui-notice`, `ui-notice--ok` `--info` `--warning` `--error` | what an action answered |
| `ui-alert`, `ui-alert__body` `__heading` `__dismiss` | a notice with a heading and a way out |
| `ui-page-head`, `ui-page-head__title` `__sub` `__actions` | a page's own heading |
| `ui-navbar`, `ui-navbar__brand` `__items` `__link` `__end` `__panel` `__toggle`, `ui-navbar--expand-sm` `-md` `-lg` `--sticky` `--collapsed` | the bar at the top of every page, its panel below a breakpoint or when its items do not fit |
| `ui-sidenav`, `ui-sidenav__items` `__link` `__header` `__group` `__summary` | a column of the site's pages, for the shell's aside |
| `ui-crumbs`, `ui-tabs`, `ui-tabs--pills` `--fill` `--justify` `--vertical` | where a page sits; the views of one list, as tabs or pills, in a line or a column |
| `ui-table`, `ui-table-wrap`, `ui-num`, `ui-table--striped` `--hover` `--bordered` `--compact` | a table, the region that scrolls a wide one, a number's cell, its variants |
| `ui-rows`, `ui-row`, `ui-rows--plain` | a list of rows that wrap; one with no line, padding or border |
| `ui-list-group`, `ui-list-group__item` `__action`, `ui-list-group__item--action`, `ui-list-group--flush` `--numbered` `--horizontal` `--horizontal-sm` `-md` `-lg` | items in one bordered column, linked or held, numbered, or in a row |
| `ui-pairs` | a description list |
| `ui-empty` | what a list says when it has nothing |
| `ui-thread`, `ui-message`, `ui-message__meta` | a conversation, a message and who wrote it when |
| `ui-pager`, `ui-pager__where`, `ui-pager__pages` `__gap`, `ui-pager--sm` `--lg` | the links to the page before and after, where the reader is, the numbered pages and a run left out |
| `ui-badge`, `ui-badge--primary` `--success` `--danger` `--warning` `--info`, `ui-badge--corner` | a status as a label; one on its container's corner |
| `ui-progress`, `ui-progress--striped` `--animated`, `ui-progress-field`, `ui-progress-field__head` `__value`, `ui-meter` | the platform's progress and meter; a progress shown with its name and value |
| `ui-spinner`, `ui-spinner--grow` `--sm` `--lg`, `ui-placeholders`, `ui-placeholders--xs` `--sm` `--lg`, `ui-placeholder`, `ui-placeholder--w25` `--w50` `--w75` `--w100` | something loading, a ring or a growing dot; bars standing in for content, each sized |
| `ui-card`, `ui-card__head` `__subtitle` `__body` `__foot` `__img` `__nav` `__overlay`, `ui-card--horizontal` `--horizontal-sm` `-md` `-lg` `--overlay`, `ui-card-group` | a raised surface, its heading, subtitle, body, footer, image and nav; one beside its image or over it; cards joined side by side |
| `ui-figure`, `ui-figure__img` `__caption` | an image and what it is |
| `ui-collapse`, `ui-collapse__summary` `__body`, `ui-accordion`, `ui-accordion__item` `__summary` `__body`, `ui-accordion--flush` | details that open and close; a column of them |
| `ui-scroller`, `ui-scroller__list` `__item` | one line that scrolls sideways and snaps |
| `ui-dialog`, `ui-dialog__head` `__title` `__body` `__foot`, `ui-dialog--sm` `--lg` `--xl` `--fullscreen` `--fullscreen-sm` `-md` `-lg` `--top` `--scrollable` | a modal dialog |
| `ui-offcanvas`, `ui-offcanvas--start` `--end` `--top` `--bottom`, `ui-offcanvas--responsive-sm` `-md` `-lg` | a dialog drawn as a sheet along one side; in the page from a breakpoint up |
| `ui-dropdown`, `ui-dropdown__menu` `__items` `__item` `__header` `__divider`, `ui-dropdown--up` `--start` `--end` `--align-end`, `ui-popover-wrap`, `ui-popover`, `ui-popover__head` | a menu of links and actions; a box beside its button |
| `ui-tooltip-wrap`, `ui-tooltip` | a control and the text that describes it |
| `ui-toasts`, `ui-toasts--top-start` `--top-center` `--top-end` `--middle-start` `--middle-center` `--middle-end` `--bottom-start` `--bottom-center`, `ui-toast`, `ui-toast--ok` `--info` `--warning` `--error` `--filled`, `ui-toast__body` `__heading` `__close` | where toasts appear, at the bottom end unless placed elsewhere; a toast, edged or filled |
| `ui-carousel`, `ui-carousel__controls` `__viewport` `__slide` `__prev` `__next` `__rotate` `__indicators` `__indicator`, `ui-carousel--fade` | slides shown one at a time, a button per slide, or fading in place |
| `ui-scrollspy` | links to this page's sections, the one in view marked |
| `ui-stack`, `ui-cluster`, `ui-grid` | blocks one under another; items that wrap; as many columns as fit |
| `ui-sr-only` | text a screen reader reads and the eye does not see |
| `ui-prose` | text you write: headings, links, code |

## Utilities and the grid

`ui-utilities.css` is Bootstrap 5.3.8's utilities as `ui-<name>`: display, flex, spacing,
sizing, position, borders, radii, shadows, type, text, colours and the helpers
(`ui-d-flex`, `ui-mt-3`, `ui-text-center`, `ui-visually-hidden`, `ui-ratio-16x9`, …). The
grid is twelve CSS grid tracks:

```html
<div class="ui-container">
  <div class="ui-layout ui-g-3">
    <div class="ui-col-12 ui-col-md-8">…</div>
    <div class="ui-col-12 ui-col-md-4">…</div>
  </div>
</div>
```

A span is `ui-col-*`, an offset `ui-offset-*`, a gutter `ui-g-*` `ui-gx-*` `ui-gy-*`;
`ui-layout-cols-*` gives every child one track of so many, and `ui-col`, `ui-col-auto` and
`ui-layout-cols-auto` make the line a wrapping flex one. Breakpoints are basaku's, in em so they
follow a reader's default font size: `sm` 40em, `md` 48em, `lg` 64em, `xl` 80em, `xxl` 96em
(640 to 1536px at the default). Write a host's own queries in em too, or they part from the
kit's for that reader. A `ui-container` is bounded at the breakpoint it reached, in rem
(40 to 96rem), so its line length holds for that reader as well. Spacing steps 0 to 5 read the spacing
scale, so a brand's density scales them.

The rule: every Bootstrap class is the kit's, equal after a stated normalisation, or a
named deviation with its reason, and a test holds all 1705 to it. The deviations are
logical sides only (`ui-ms-*` is `margin-inline-start`), no `!important`, colour only from
audited pairs (a text utility on a background utility, a fill `ui-text-bg-*` with its own
ink), the grid a CSS grid (`row` is `ui-layout`, since `ui-row` is the kit's rows), and no
opacity or subtle colour variants. The full list is `deviations` in
`test/dev/arkaitz/uikit_base/kit_test.clj`. Utilities sit in a later layer than the
components, so a utility always wins over a component's rule.

## Components

```clojure
(require '[dev.arkaitz.uikit-base :as ui])

(ui/post-form request "/things" {:class "ui-form"}
  (ui/field request {:id "name" :label "Name" :value v :error (:name errors)})
  (ui/button {:variant :primary} "Save"))
(ui/notice request :ok "Saved.")
(ui/table {:caption "Orders" :head ["Ref" "Total"] :rows rows
          :row-attrs (fn [r] {:id (str "order-" (first r))})})
(ui/table {:head ["Hour" (when other? "Your time") "Booked by" ""]       ; nil: no column
           :rows [[h (ui/cell {:class "yours"} t) who form]]})
(ui/rows (for [l lines] (ui/row {:id (str "line-" (:id l))} [:span (:name l)] …)))
(ui/rows {:plain? true :ordered? true} (for [e events] (ui/row (:text e))))
(ui/field request {:id "on-sale" :label "On sale" :type "checkbox" :value on-sale?})
(ui/field request {:id "qty" :label "Qty" :type "number" :value 2 :inline? true})
(ui/pager request {:previous p :next n :where "page 2 of 5"})
(ui/badge :success "Paid")
(ui/card {:title "Totals" :footer (ui/link-button "/orders" "All orders")} …)
(ui/field request {:id "kind" :label "Kind" :type "radio" :options [["bug" "Bug"] ["idea" "Idea"]]
                   :hint "What it is" :required? true :value kind :error (:kind errors)})
(ui/link-button "/things/new" {:variant :primary} "New thing")
(ui/link-button "/orders.csv" {:download? true} "CSV")                   ; loads as a document
(ui/action request "/lines/7/remove" {:label "Remove" :subject "Algebra" :hidden {:back here}})
(ui/confirm request "/lessons/7/delete" {:label "Delete" :confirm-label "Yes, delete" :subject "Week 1"})
(ui/page-head {:title "Orders" :subtitle "Placed today" :actions [(ui/link-button "/new" "New")]})
(ui/crumbs request {:items [["/courses" "Courses"] ["/courses/1" "Algebra"] [nil "Week 1"]]})
(ui/tabs-nav request {:label "Status" :items [["/o" "All"] ["/o?s=open" "Open"]] :current here})
(ui/table {:rows rows :scroll-label "Orders"})                            ; a wide one scrolls
(ui/pairs [["Ref" ref] ["Paid" (when paid? (ui/time paid-at shown))]])
(ui/time instant "15 Jan, 20:00")                ; or epoch millis; datetime for machines
(ui/empty "No orders yet.")
(ui/thread (for [m messages] (ui/message {:meta [:span (:who m) " · " (:when m)]} (:text m))))
(ui/secret request {:id "token" :label "Your token" :value token})
```

Since 0.6.0, with no script:

```clojure
(ui/button {:variant :outline-danger} "Discard")                          ; or :link, :block? true
(ui/toggle-button request "/bold" {:label "Bold" :pressed? bold? :hidden {:on (not bold?)}})
(ui/button-group {:label "Alignment"} (ui/button "Start") (ui/button "End"))   ; a confirm too
(ui/close-button request)
(ui/field request {:id "wifi" :label "Wi-Fi" :type "switch" :value on?})  ; or "range"
(ui/field request {:id "price" :label "Price in euros" :before "€" :size :lg})
(ui/field request {:id "name" :label "Name" :floating? true :attrs {:placeholder "Name"}})
(ui/field request {:id "kind" :label "Kind" :type "select" :floating? true :options [["a" "A"] ["b" "B"]]})
(ui/input-group {:after (ui/button "Go")} [:input.ui-input {:aria-label "Search" :name "q"}])
(ui/input-group {:before "Name" :after ["@" (ui/button "Add")] :size :sm}   ; several parts, several controls
                [:input.ui-input {:aria-label "First name" :name "first"}] [:input.ui-input {:aria-label "Last name" :name "last"}])
(ui/alert request :warning {:heading "Heads up" :dismiss-href "/orders"} "Something to read.")
(ui/alert request :ok {:dismiss-param "outcome"} "Saved.")   ; back to this page and its query, without ?outcome=
(ui/badge :danger {:corner? true :label "new"} 9)       ; in a ui-position-relative container
(ui/progress {:value 0.4 :label "Upload"})               ; :striped? :animated?
(ui/meter {:value 7 :max 10 :low 3 :high 8 :optimum 10 :label "Places taken"})
(ui/spinner request) (ui/placeholder request {:lines 2})
(ui/spinner request {:grow? true :size :sm})              ; a dot that swells and fades; :sm or :lg
(ui/placeholder request {:widths [100 75 50] :size :lg})  ; a bar per width (25, 50, 75, 100); :xs, :sm or :lg
(ui/list-group {:items [["/" "Home"] [nil "Plain"]] :current "/"})        ; :flush?
(ui/list-group {:items (for [c courses] [(path c) (:title c) {:id (str "course-" (:id c)) :data-course (:id c)}])})
(ui/table {:rows rows :striped? true :hover? true})       ; :bordered? :compact?
(ui/pager request {:previous p :next n :pages [["/?p=1" 1] ["/?p=2" 2]] :current 2})
(ui/tabs-nav request {:label "Views" :style :pills :fill? true :items items :current here})
(ui/card {:title "One" :image {:src src :alt "What it shows"} :nav nav} …)
(ui/card-group card-a card-b)
(ui/figure {:image {:src src :alt "What it shows"} :caption "A figure."})
(ui/collapse {:summary "More"} "Hidden until opened.")
(ui/accordion {:name "faq" :open 0 :items [["First" "One."] ["Second" "Two."]]})
(ui/scroller {:label "Cards"} "One" "Two" "Three")
```

And with `ui.js` for what a browser lacks:

```clojure
(ui/dialog-button {:dialog "rename" :variant :primary} "Rename")
(ui/dialog request {:id "rename" :title "Rename" :footer (ui/button {:type "button" :commandfor "rename" :command "close"} "Cancel")}
  (ui/post-form request "/rename" {:class "ui-form"} …))                ; :size :fullscreen? :fullscreen :align :scrollable? :static?
(ui/offcanvas request {:id "nav" :title "Navigation" :side :start} …)
(ui/dropdown {:id "more" :label "Actions" :items [["/open" "Open"] [nil (ui/action request "/archive" {:label "Archive"})]]})
(ui/popover {:id "what" :label "What is this?" :title "Orders"} [:p "…"])
(ui/tooltip {:id "tip" :text "Saves the draft, not the page"} (ui/button {:type "button"} "Save draft"))
(ui/toasts (ui/toast request {:kind :ok :heading "Saved" :timeout-ms 8000} "It is in Drafts too."))
(ui/carousel request {:label "Featured" :interval-ms 5000 :slides [a b c]})
(ui/scrollspy {:label "On this page" :items [["#buttons" "Buttons"] ["#forms" "Forms"]]})
```

Since 0.7.0:

```clojure
(shell/page request {:header (ui/navbar request {:brand ["/" "Shop"] :label "Main" :current (:uri request)
                                                 :items [["/orders" "Orders"] ["/cart" "Cart" {:id "cart-link"}]
                                                         [nil (ui/dropdown {:id "more" :label "More" :items more})]]
                                                 :end sign-out-form :expand :md :sticky? true})
                     :content …})
(ui/navbar request {:brand ["/" "Shop"] :end sign-in-link :sticky? true})   ; no items: a sign-in page's
```

Since 0.8.0:

```clojure
(ui/navbar request {… :current (:uri request) :sections? true})          ; /courses marked on /courses/7
(ui/navbar-link ["/cart" (str "Cart (" n ")") {:id "cart-link"}]           ; in an htmx answer: replaces
                {:current page-path :oob? true})                           ; the bar's link, out of band
(ui/page-head {:title "Orders"})                                           ; the page's h1 (since 0.8.0)
(ui/dropdown {:id "acts" :label "Actions" :direction :up :align :end
              :items [[:header "Order"] ["/open" "Open"] ["/old" "Archived" {:disabled? true}] :divider [nil archive]]})
(ui/offcanvas request {:id "filters" :title "Filters" :side :bottom} …)   ; :top too
(ui/tabs-nav request {:label "Settings" :items items :current here :vertical? true})
(ui/field request {:id "size" :label "Size" :type "radio" :inline? true :options sizes})
(ui/field request {:id "tags" :label "Tags" :type "select" :multiple? true :options tags :value ["a" "c"]})
(ui/field request {:id "ref" :label "Reference" :value ref :plaintext? true})
(ui/field request {:id "qty" :label "Qty" :type "number" :invalid-message :error/qty})
(ui/dialog request {:id "big" :title "Details" :size :xl :fullscreen :md :align :top} …)
(ui/dialog-button {:dialog "next-step" :replace? true} "Next")        ; inside an open dialog
(ui/toasts {:placement :top-center} (ui/toast request {:kind :error :filled? true} "Not saved."))
(ui/progress request {:value 0.29 :label "Upload" :show-label? true})   ; "Upload", then "29%"
(ui/badge :primary "New")
(ui/close-button request {:disabled true})
(ui/list-group {:items items :numbered? true :horizontal :md})          ; :flush? in a card
(ui/accordion {:flush? true :items [["First" "One."] ["Second" "Two."]]})
(ui/card {:title "Ada" :subtitle "Engineer" :image img :horizontal :md} …)   ; or :overlay? true
(ui/pager request {:previous p :next n :current 4
                   :pages [["/?p=1" 1] :ellipsis ["/?p=4" 4] ["/?p=5" 5] :ellipsis ["/?p=9" 9]]})
(ui/carousel request {:label "Featured" :slides slides :indicators? true :fade? true})
```

The mark between two crumbs is the host's to change, for the eye alone:
`.ui-crumbs { --ui-crumbs-divider: "›"; }` in its own stylesheet. Quote it: an unquoted
value is no string, and the mark is silently gone.

**A side menu.** web-base's shell `:aside` (0.27.0) stands beside `<main>` from 48em,
against the window's inline-start edge, and every `wb/link` swap keeps it, since a swap
replaces `<main>` alone. The kit fills it with three pieces:

```clojure
(shell/page request
  {:header  (ui/navbar request {…})
   :aside   (list (ui/dialog-button {:dialog "side" :class "ui-d-md-none"} "Menu")
                  (ui/offcanvas request {:id "side" :title "Site" :responsive :md}
                    (ui/sidenav request {:label "Site" :current (:uri request)
                                         :items [["/docs" "Overview"]
                                                 [:header "Guides"]
                                                 ["/docs/start" "Getting started"]
                                                 [:group "Reference" [["/docs/api" "API"] ["/docs/css" "CSS"]]]]})))
   :content …})
```

From 48em the sheet's body is drawn in the page under its title, a quiet heading with no
close, and stays in view as the page scrolls, a gap below a sticky navbar; below 48em the
button opens it as a sheet, and a link chosen in it closes it. The button belongs in the
aside, never in a navbar's `:end`, which a narrow navbar with items folds into its own panel. A page's
own contents fit the same three pieces with a `scrollspy` in place of the `sidenav`, as the
gallery's `/` does. Pages that do not share an aside should then load whole when a link
crosses between them, or the aside keeps the contents of a page it no longer stands beside:
the gallery answers such a swap with `HX-Redirect`, reading htmx's `HX-Current-URL`.

Every component takes its own attributes. A name no browser reads as one — empty, or with a
space, a control character, a quote, `>`, `/` or `=` — is refused (since 0.13.0). A `:class` is
added to the kit's, and anything else wins, except what correctness needs, which no attribute
changes:

- `post-form` always posts to its action, with its CSRF field first. It refuses the htmx
  attributes that would send it another way (`hx-get`, `hx-method`, `hx-action`,
  `hx-config`, with any modifier). `button` refuses `formaction`, `formmethod` and `form`.
- `field` marks a refused control `aria-invalid` and describes it by its error, which is
  a word of your dictionary (`:error/taken` or `[:error/long 80]`), then by its hint,
  then by your own `aria-describedby`, joined. A `:required?` one stays required. A
  floating label needs a placeholder, but over a select, which always shows a value, it is
  always up, and a select that is a list (`:multiple? true`, or `multiple` or `size` in its
  attrs) is refused one. A select of one value, with no `size`, draws its own arrow in its text's ink, so it
  sits level with the inputs and buttons beside it in every engine; forced colours bring the
  native one back. A `:multiple? true` select stays multiple and
  selects every value it is given, as Ring hands a refused form back: a string for one
  option, a vector for several, `nil` for none. A `:plaintext? true` field stays
  `readonly` — read-only, not disabled, so the form sends it — on a textarea or an input
  whose value read-only holds (text, email, number, a date…), never in an input-group.
  A checkbox, a radio and a switch are drawn by the kit in its palette, alike in every
  engine: refused, or left invalid once the person touched it, a check's edge and its label
  turn to danger, and a ticked or indeterminate one's ground. An indeterminate checkbox
  shows its bar, ticked or not, as a native one does. A switch has no third state: an
  indeterminate one is drawn as the browser's `:checked` says, and Chromium says a ticked
  indeterminate checkbox is not checked, so there it looks off while it still sends its
  value — leave a switch's `indeterminate` alone. Under forced colours every mark, and
  the switch's knob, keeps the system's ink, and printing keeps their grounds.
  `:invalid-message`, a word of your dictionary like `:error`, is shown under the control,
  with no script, once the browser judges it: left invalid after the person touched it, or
  a send it blocked. It is one message for every way the field can be invalid, since a
  stylesheet cannot tell which constraint failed, so say what the field wants. It describes
  no control — a description is read even while hidden — so a screen reader hears the
  browser's own message instead. It is apart from `:error`: a refused field the person
  leaves invalid again shows both. A `"file"` field's button is the kit's plain button,
  inside the control at its start and flush with its edges at every `:size`, its words the
  browser's; a `"color"` field is a 3rem swatch as tall as a text control of its size, faded
  when disabled.
- `input-group` holds one control or several, which share its width, with one part or a
  sequence of them `:before` and `:after` — a vector is one part when it is Hiccup, its first
  a keyword. Its `:size` sizes every control, text and button in it alike, and a field with
  `:before` or `:after` hands the group its own `:size`. Its text stands as tall as a
  control, so a group sits level with the inputs and buttons beside it.
- `action` and `confirm` are `post-form`s; a `:subject` names what a repeated "Remove"
  acts on for a screen reader. `confirm` posts only from its second step, and its two
  labels differ. Neither stops a second submit: make the handler harmless to repeat.
  `toggle-button`'s `aria-pressed` is the server's `:pressed?`, and it takes no variant.
- `link-button`, `crumbs`, `tabs-nav`, `list-group`, `dropdown` and `pager` link through
  `wb/link`, so every path is web-base's to refuse. `tabs-nav` is named by your label;
  `crumbs` by the kit's word.
- `table`'s `:scroll-label` and `scroller`'s `:label` name a region the keyboard reaches;
  `time`'s `datetime` is its value's; a `secret` has no name, so no form sends it, and is
  never disabled.
- `notice` and `alert` speak an error as an alert, and everything else as a status. An
  alert's way out is `:dismiss-href`, or `:dismiss-param`, never both: the request's own
  `:uri` and `:query-string` with every pair of that name taken out and the others copied
  as they came, nothing re-encoded; a pair's name is compared as Ring decodes it, so
  `out%63ome` goes as `outcome` does, and one that does not decode is kept as spelt. A
  request with no `:uri` is refused. An empty pair, or one holding a backslash, whitespace or
  a control character, is dropped rather than let `wb/link` refuse the whole link.
- A `list-group` item's attrs, a map, go on its `<li>`, its `:class` joined to the
  kit's; the link inside stays the kit's.
- A `button-group` lets each item keep its own height, so an open `confirm` in it
  stretches none of its neighbours.
- `pager` names its links and itself in the reader's language (the kit's words, or yours,
  or English), so a link never goes unnamed; a label you give wins.
- `button-group`, `progress`, `meter`, `scroller`, `carousel` and `scrollspy` are named by
  a label you must give; a `card`'s or `figure`'s image has an alt unless `:decorative?
  true`; a `figure` has a caption.
- A `dialog` is named by its title and opened by its button, never by `open`; Esc and a
  backdrop click close it unless `:static? true`. `:size :xl` widens it to 71.25rem, the
  window's room less a gap bounding it; `:fullscreen :sm`, `:md` or `:lg` fills the screen
  below that breakpoint only; `:align :top` sets it near the top, so one that grows as it is
  answered grows downwards. Inside it, a `dialog-button` with `:replace? true` goes on to
  another: its own closes as the next opens, and the focus returns, when that one closes, to
  the button that opened the first (`ui.js`). A `dropdown` holds links and forms, never an ARIA menu.
- A `tooltip` describes a trigger that is named already; one Tab cannot reach is refused.
- A `toast`'s timer stops while it is hovered or focused, and a toast is never the only
  copy of a message. `toasts` belongs in the page's frame: a toast is read out only when
  it is inserted into a region already on the page.
- A `carousel`'s `:interval-ms` runs from 334 to 2147483647 and is refused outside; it
  stops once the focus enters, and never starts under reduced motion.

## Icons and other SVGs

Since 0.12.0 the kit draws SVGs that web-base serves (0.34.0, its README's "SVG"): files
grouped by the directory they sit in under `svg/`, each group one file — a sprite an icon is
drawn from by a `<use>`, or a stack a drawing of colours is drawn from by an `<img>`. Where a file sits
decides its keyword and what it may be:

| File | Keyword | Drawn with | Colour |
|---|---|---|---|
| `resources/public/svg/icons/lucide/star.svg` | `:icons.lucide/star` | `ui/icon` | the text's |
| `resources/public/svg/icons/brand/logo.svg` | `:icons.brand/logo` | `ui/icon` | the text's |
| `resources/public/svg/flags/es.svg` | `:flags/es` | `ui/svg` | its own |
| `resources/public/svg/animals/farm/cow.svg` | `:animals.farm/cow` | `ui/svg` | its own |

`resources/public/` is your `:static` root: web-base reads `svg/` there and under each
plugin's root, and nowhere else — `resources/svg/` is never read.

**Under `svg/icons/…` it is an icon**, drawn with `ui/icon`:

```clojure
(ui/icon request :icons.lucide/star)                                    ; decorative: aria-hidden
(ui/icon request :icons.lucide/trash-2 {:label "Delete"})               ; role="img", named
(ui/icon request :icons.lucide/arrow-right {:flip? true})               ; mirrored right to left
[:span.ui-text-danger (ui/icon request :icons.lucide/circle-alert) " Failed"] ; in its words' ink
```

- An icon is drawn in the colour of the text around it (`currentColor`), 1.25em square, so
  it follows the words it stands beside, a button's ink, forced colours and print. It has
  no colour of its own — web-base refuses an icon file that names one — and the kit solves
  its text at 7:1 on every ground it paints it on, so its icons read at AAA there too. An
  icon in a family's ink is one inside text in that ink, as `ui-text-danger` above; a colour
  a host sets in place of the kit's is the host's to hold.
- `:label` is its only name: a caller's `role`, `aria-label`, `aria-labelledby` and
  `aria-hidden` are not kept.
- A keyword of a group outside `icons`, or of none, and a blank label are refused, naming
  them; so is a name its group does not hold, or that a release's cut left out (see
  `:safelist-svg` above), in web-base's words.
- The kit's own marks are icons of its own `svg/icons/lucide/`: a close button's `x`, a
  navbar's toggle `menu`, a carousel's chevrons (mirrored right to left, their words kept
  for screen readers), and a notice's, an alert's and a kinded toast's kind —
  `circle-check`, `info`, `triangle-alert`, `circle-x` — before its body, decorative, since
  the words say it. They merge with yours into one `icons.lucide` group: copying one of them
  as well is harmless, since the same bytes in two roots are one drawing.

**Anywhere else under `svg/` it keeps its own colours**, drawn with `ui/svg` as an `<img>`
of its view in web-base's stack, light and dark alike — an image, so its gradients, clips,
masks and patterns draw in Safari too:

```clojure
(ui/svg request :flags/es {:width 30 :height 20 :label "Spain"})  ; alt="Spain", named
(ui/svg request :flags/es {:width 30 :height 20})                 ; decorative: alt=""
(ui/svg request :flags/es {:width 30 :height 20 :border? true})   ; set off by a subtle edge
```

- Its size is yours: give it both `:width` and `:height`, in its drawing's proportion, or
  a class of yours that does. Its drawing scales into it by its own `viewBox`; given only a
  width, Chromium and Safari size it differently (web-base's README says how).
- Its label is its `alt`, and its `src` and `alt` are its own: a caller's are not kept, nor
  a `role`, an `aria-label`, an `aria-labelledby` or an `aria-hidden`, which would say
  something the label does not. It is an image, so
  CSS `color` or `fill` does not reach the drawing, and a `currentColor` in it is black.
- `:border? true` adds `ui-svg--border`: a 1px edge in the kit's strong border, the one the
  kit audits at 3:1 against every ground, with its small radius. Use it when a drawing's
  own edge is the colour of what is around it — a white band on a white page.
- An icon's keyword is refused here, and this one's in `ui/icon`: the colours a drawing is
  held to are decided by its directory, and the function says which you meant.

So **moving a file across that line changes two things**: its keyword, and the rules
web-base holds it to. A flag moved under `svg/icons/` is refused at start for its colours;
an icon moved out of it is drawn black unless the file says otherwise — an image takes no
colour from the text — and every call to it changes from `ui/icon` to `ui/svg`.

**Lucide's icons are copied, only those you use.** The kit pins one release, 1.91.0, by
the digest npm publishes, and copies the icons you name, byte for byte, with Lucide's
`LICENSE` beside them. Add an alias to your `deps.edn`:

```clojure
:lucide {:extra-deps {dev.arkaitz/uikit-base {:mvn/version "0.13.0"}}
         :exec-fn    dev.arkaitz.uikit-base.lucide/copy!}
```

and run it with the names [lucide.dev](https://lucide.dev/icons) gives them:

```
clojure -X:lucide :names '[star trash-2 arrow-right]'
```

It writes `resources/public/svg/icons/lucide/<name>.svg` (`:dir` to choose another) and
`LICENSE`, and commits nothing for you: the files are yours to commit. The release is
fetched within a deadline (`:timeout-ms`, 60 s), refused unless its digest is the pinned
one, and read in memory. A name the release has no icon of is refused, all of them named,
and so is every icon web-base would not admit, before anything is written. A file already
there with the same bytes is left as it is and reported; one holding anything else, or a
link, is never overwritten — move it, and run the copy again.

**An icon from somewhere else** goes in a directory of its own under `svg/icons/`, the
directory naming where it comes from — `svg/icons/brand/logo.svg` is `:icons.brand/logo`,
with that source's licence as `LICENSE` beside it if it has one. It must say no colour but
`currentColor` and `none`, as Lucide's do: an editor's export usually needs its fills and
strokes replaced by `currentColor` first. A drawing that needs its colours is not an icon:
it goes outside `svg/icons/`.

In development every drawing of a group is served; a release serves the drawings the cut
kept, each group's sprite fingerprinted and served `immutable`. The sprites are
same-origin, so the template's policy (`default-src 'self'`) serves them as they are.

## The script

`/ui/ui.js` does what some browser of the floor lacks and no element does alone. As it
loads, it detects a dialog's `closedby` and CSS anchor positioning with `anchor-scope`;
where one is missing it stands in for it: it refuses Esc on a static dialog and closes the
others on a backdrop press, and places dropdowns, popovers and tooltips. Invoker commands
(`commandfor`) are the platform's; the script hands the focus back to a dialog's opener,
which WebKit does not do after a mouse press. A browser that has them
gets the platform's own. In every browser it closes a dialog its replacing button leaves and
hands the focus back across the two, and closes an open offcanvas when a link in it is
chosen, leaving the focus where the link takes it. It fits each navbar to its one row,
collapsing it to its toggle when its items do not fit and closing its panel when the window
widens past its breakpoint. It also shows tooltips, times and closes toasts, turns carousels,
moves their indicators and their fade, and marks the scrollspy, and it runs again on load
and after every htmx swap.

It writes no markup and no text: the server rendered both, escaped. It writes no inline
style as a string, by attribute or by `style =`; it positions only through single CSSOM
properties (`style.setProperty`), which `style-src 'self'` allows. It evaluates no string,
sets no timer from a string and fetches nothing. The plugin loads it deferred, under the
page's nonce, so a CSP of `script-src 'nonce-…'` needs nothing more. It is at most 217 lines
of code, comments and blank lines excluded, and its source is never minified. The bound was 150 in 0.6.0; each
time it moved, by the user's decision, the reason is recorded in `ui_js_test`'s message: the
navbar's fit, which only a measurement can tell; the dropdown's placement up and beside its
button where anchor positioning is missing; a dialog replaced by another; a carousel's
indicators and fade, which `::scroll-marker`, missing in Safari and Firefox, cannot do; an
offcanvas closed by its link; its sections; a carousel scroll a `focus()` stopped between two
slides, sent on to the slide it aimed at, or to the nearest one when no press started it; a
scroll end on a slide a press did not aim at, which ends it only once the row is still. It came down by ten when the one-year floor made
invoker commands the platform's, so the lines cannot grow back unseen. `ui_js_test` holds the
bound and every ban above.

The script is in sections (since 0.10.0). A comment line `// [tooltip]`, `// [toast]`,
`// [carousel]` or `// [scrollspy]` opens the part that serves that component alone, and
`// [core]` returns to the part every page needs: dialogs, placement, the navbar, and what
runs every init. In development and in tests the file is served whole, as written. A
release built with `shake/cut!` ships the core and the sections of the components the host
can draw, without the lines that are only a comment. Each section is a function of its own,
called where it stands, so what it declares is its alone: no other part of the script can
name it, and leaving a section out leaves no undefined name behind (`ui_js_test` holds the
shape). What a section could still share is state it writes outside itself; WebKit and Chromium run the gallery's checks against the whole of it
without comments, against its core alone, and against it with each section left out in turn:
only the checks of what was left out may fail (`script_checks_test`).

## Browsers

The floor is about a year (since 2026-11-28; it was two): Chrome 142, Firefox 145,
Safari 26.1, with under a month's slack, which admits Safari 26.2's invoker commands and
`scrollend`. The script covers what the floor still lacks: `closedby` (Safari) and anchor
positioning with `anchor-scope` (Firefox before 147).

The gallery is every public component on one page, served by web-base under the
template's CSP:

    clojure -M:gallery [port]          # 3010 unless given

`test/browser/gallery-check.mjs` runs it in a real engine, natively and with the floor's
gaps forced, and prints what it saw as JSON:

    PLAYWRIGHT_CORE=<path to playwright-core/index.mjs> \
    PLAYWRIGHT_BROWSERS_PATH=<where Playwright's browsers are> \
    node test/browser/gallery-check.mjs <webkit|chromium> http://localhost:3010/

`CHROMIUM=<executable>` runs a Chromium Playwright did not install.

The suite holds what the engines saw in four files, `test/resources/*-checks.edn`, each with
the sha256 of the files its checks ran against and of what the gallery answers (`pages.clj`). A
change to the kit's sheets or script, to the gallery, to the cut, to the checks themselves or to
web-base's assets reds a `*_checks_test` until the checks are run again in both engines and the
files rewritten; a change to a component does when it changes a page of the gallery, and one that
leaves every page as it was does not. `clojure -M:pages <file>` writes those pages, to see with
`diff` what changed between two trees:

    PLAYWRIGHT_CORE=… node test/browser/battery.mjs run webkit     # up to two hours
    PLAYWRIGHT_CORE=… node test/browser/battery.mjs run chromium   # some two and a half hours
    node test/browser/battery.mjs records                          # writes the four files

`run` takes the jobs to run after the engine, and runs all nine unless told: the gallery
(`gc`), the gallery bundled (`bc`), the cut sheets (`sk`), and the gallery with each cut of the
script (`sc-…`), where the checks of what was left out must fail. What each saw goes to
`target/battery/`; `records` writes nothing while a job is missing or was run before a change
to a file it covers. The checks time frames: leave the machine alone meanwhile, on mains power
and out of low power mode, where Chromium drops frames. What stays unverified is written in
`browser-checks.edn`, under `:not-verified`.

## Testing your pages

```clojure
(require '[dev.arkaitz.uikit-base.testing :as ut])
(ut/actions html)   ; [{:path "/lessons/7/delete" :hidden {} :label "Yes, delete"
                    ;   :name "Yes, delete Week 1" :first {:label "Delete" :name "Delete Week 1"}} …]
(ut/alerts html)    ; [{:kind :ok :role "status" :heading "Saved" :text "Order A1 is paid."
                    ;   :dismiss {:href "/orders?day=2" :name "Close"}} …]
(ut/unaudited-pairs html)   ; [] unless an element combines colour utilities basaku never audited
(ut/navbar html)    ; {:brand {:href "/" :text "Shop"} :label "Main" :end "Sign out"
                    ;  :items [{:href "/orders" :text "Orders" :current "page"} …]}
(ut/svgs html)      ; #{:icons.lucide/x :flags/es}: the SVGs the page draws, since 0.12.0
```

A confirm is read in two places, its first step and its form; `actions` gives both.
Assert `:name`, the name a screen reader hears: `:label` stays the same when a subject
is lost. `alerts` answers each notice and alert by the kit's class, never by its role: its
body's text without the heading or the way out, and where dismissing it goes. Pin that
rather than the markup, which is the kit's to change. `unaudited-pairs` answers each element whose own classes put a text utility on a
fill, a fill on a background utility, or two fills together, with the pairs it could
paint. `(ui/sentence request :due (ui/time at shown))` puts a component inside a
translated word.

## Fine-tuning by hand

Every rule of the kit sits in `@layer uikit`, in its sub-layers `base`, `components` and
`utilities`, and none is `!important`. Your stylesheet is unlayered and linked after the
kit, so any rule of yours wins, whatever its specificity:

```css
.ui-btn { border-radius: 0; }
.ui-card { box-shadow: none; border-color: var(--ui-border-strong); }
```

Use the palette's and the scales' variables in your own rules and they follow the brand
and the scheme.
