(ns dev.arkaitz.uikit-base.ui-js-test
  "The kit's one script, read as source: what a browser does with it no JVM sees (the
  browser checks do), but what it is allowed to contain is decided here. It writes no
  markup and no text — the server rendered both, escaped — evaluates no string, fetches
  nothing, and positions through single CSSOM properties, which `style-src 'self'` allows.
  Its size is the user's bound: 195 lines of code. Every class and data attribute it names
  is one the kit's stylesheet or its markup carries."
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.test :refer [deftest is]]
            [dev.arkaitz.uikit-base.gallery :as gallery]
            [ring.mock.request :as mock]))

(def ^:private source (slurp (io/resource "dev/arkaitz/uikit_base/public/ui.js")))

(defn- code
  "The script with its comments blanked and its strings kept, read by a lexer of its
  quotes and comments: a comment may name what the code never does, and a `//` inside a
  string is no comment. Answers `{:code … :open … :refused …}`: `:open` the quote a string
  was left open in, `:refused` `[what index]` where the lexer met what it cannot read and
  stopped, so a desync is a red, never code blanked as a string or a comment. The rule for a
  slash is strict and has no context to get wrong: `//` and `/*` open comments, a division
  is written ` / `, a space on each side, and any other `/` — a regex literal, or a division
  written tight — is refused. A backtick, a template literal, is refused too."
  [^String text]
  (let [n (count text) out (StringBuilder.)]
    (loop [i 0 quote nil]
      (if (>= i n)
        {:code (str out) :open quote}
        (let [c (.charAt text i) nxt (when (< (inc i) n) (.charAt text (inc i)))]
          (cond
            quote (do (.append out c)
                      (cond (= c \\) (do (when nxt (.append out nxt)) (recur (+ i 2) quote))
                            (= c quote) (recur (inc i) nil)
                            :else (recur (inc i) quote)))
            (= c \`) {:code (str out) :open nil :refused [:template-literal i]}
            (#{\" \'} c) (do (.append out c) (recur (inc i) c))
            (and (= c \/) (= nxt \/)) (recur (or (str/index-of text "\n" i) n) nil)
            (and (= c \/) (= nxt \*)) (recur (+ 2 (or (str/index-of text "*/" (+ i 2)) (- n 2))) nil)
            (and (= c \/) (not (and (pos? i) (= \space (.charAt text (dec i))) (= \space nxt)
                                    (not (#{\" \' \/} (when (< (+ i 2) n) (.charAt text (+ i 2))))))))
            {:code (str out) :open nil :refused [:slash i]}
            :else (do (.append out c) (recur (inc i) nil))))))))

(deftest the-lexer-refuses-what-it-cannot-read
  ;; Each measured against an earlier lexer, which blanked the innerHTML after it.
  (is (= [:slash 10] (:refused (code "if (ok && /\\/\\//.test(s)) el.innerHTML = s;"))) "a regex after &&")
  (is (= [:slash 8] (:refused (code "if (ok) /[//]/.test(s) && (el.innerHTML = s);"))) "a regex after a closing parenthesis")
  (is (= [:slash 4] (:refused (code "x = /[/*]/.test(s); el.innerHTML = s; // */"))) "a regex holding a comment's opening")
  (doseq [[src at] [["return /a/.test(x);" 7] ["x = !/a/.test(y);" 5] ["f(a ? /b/ : c);" 6] ["[/a/];" 1] ["a; /b/.exec(c);" 3]
                    ["x = y || /z/;" 9] ["a/2" 1] ["a /2" 2] ["a/ 2" 1] ["/a/" 0]
                    ["x = / ' / .test(s); el.innerHTML = s; y = ' ';" 4] ["x = / \" /;" 4]]]
    (is (= [:slash at] (:refused (code src))) src))
  (is (= [:template-literal 4] (:refused (code "x = `${a}` + innerHTML;"))) "a template literal")
  (doseq [src ["a / 2" "(a + b) / c" "x[1] / y" "w / h // half" "a /* b */ / c"]]
    (is (nil? (:refused (code src))) (str "a division written / is read as one: " src)))
  (doseq [d ["(a.width - p.width) / 2" "Math.abs(view.scrollLeft) / view.clientWidth"]]
    (is (str/includes? source d) (str "witness: ui.js divides, written as the rule asks: " d))))

(def ^:private banned
  "Each construct the script may never contain, and why. The scan reads the raw source,
  comments included, so no misreading of the lexer can hide a word — and a comment may not
  name a banned construct either. It is lexical: it reads the script's words, so it holds the code honest and does not claim to catch an obfuscation —
  a name built by concatenation, an access through a computed key — which review must."
  [[#"\binnerHTML\b" "markup from a string"] [#"\bouterHTML\b" "markup from a string"]
   [#"\binsertAdjacentHTML\b" "markup from a string"] [#"\bdocument\s*\.\s*write" "markup from a string"]
   [#"\bsetHTMLUnsafe\b" "markup from a string"]
   [#"\bcreateContextualFragment\b" "markup from a string"] [#"\bDOMParser\b" "markup from a string"]
   [#"\btextContent\b" "text the server did not render"] [#"\binnerText\b" "text the server did not render"]
   [#"\bcreateTextNode\b" "text the server did not render"] [#"\bcreateElement(NS)?\b" "markup the server did not render"]
   [#"\.\s*(append|prepend|before|after|replaceWith|appendChild|insertBefore|replaceChildren)\s*\(" "nodes placed the server did not render"]
   [#"\binsertAdjacent(Element|Text)\b" "nodes or text placed the server did not render"]
   [#"\.\s*nodeValue\b" "text the server did not render"] [#"\bnew\s+(Option|Text)\b" "a node the server did not render"]
   [#"toggleAttribute\s*\(\s*[\"']style" "an inline style, which style-src refuses"]
   [#"\beval\b" "a string evaluated"] [#"\bFunction\s*\(" "a string evaluated"]
   [#"\bset(Timeout|Interval)\s*\((?!\s*function\s*\()" "a timer whose first argument is no function literal"]
   [#"\bReflect\s*\." "a call through reflection"] [#"\.\s*constructor\b" "a constructor reached, the road to Function"]
   [#"setAttribute(NS)?\s*\(\s*[\"']style" "an inline style, which style-src refuses"]
   [#"\bsetAttributeNS\b" "an attribute written by namespace"]
   [#"\.style\s*\.\s*(?!setProperty\b|removeProperty\b)\w+" "a style written but through setProperty or removeProperty"]
   [#"\.style\s*\[" "a style written but through setProperty"] [#"\.style\s*=" "an inline style, which style-src refuses"]
   [#"\bfetch\b" "a request of its own"] [#"\bXMLHttpRequest\b" "a request of its own"]
   [#"\bimport\s*\(" "code loaded at run time"] [#"\bRegExp\b" "a regex, which the lexer here cannot read"]
   [#"\bdataset\s*\.\s*\w+\s*=" "a data attribute written"] [#"\bdataset\s*\[" "a data attribute by a computed name"]
   [#"setAttribute\s*\(\s*[\"']data-" "a data attribute written"]])

(defn- found
  "Each banned construct in `text`, with why, read over the text as it is."
  [text]
  (for [[re why] banned :let [m (re-find re text)] :when m] [(if (string? m) m (first m)) why]))

(deftest a-construct-the-lexer-misreads-is-still-found
  ;; Measured: the lexer reads `/ a'/` as a division, the quote opens a string, and the
  ;; string's `//` then hides the rest of the line as a comment. The bans read the raw text.
  (let [text "x = / a'/.test(s); y = 'http://x'; el.innerHTML = s;"]
    (is (not (str/includes? (:code (code text)) "innerHTML")) "witness: the lexer hides it")
    (is (= [["innerHTML" "markup from a string"]] (found text)) "the bans find it all the same")))

(deftest the-lexer-reads-the-script-to-its-end
  ;; The lexer serves the line count, the names and the placement below; the bans read
  ;; the raw source (next test), so nothing it misreads can hide a banned word.
  (let [{c :code open :open refused :refused} (code source)]
    (is (nil? refused) (str "the lexer met what it cannot read in ui.js, at " refused ": rewrite it so the scan sees every word"))
    (is (nil? open) "witness: every string of the script closes, so the lexer read it to its end")
    (is (str/includes? c "on(\"htmx:after:swap\", init);") "witness: the comments went and the code stayed")
    (is (str/includes? source "so a swap of <main> re-binds nothing") "witness: the phrase below is in a comment of ui.js")
    (is (not (str/includes? c "re-binds nothing")) "witness: and the comment is gone from the code scanned")))

(deftest the-script-holds-none-of-the-banned-constructs
  (is (= [] (found source)) "constructs found in ui.js, comments included, each with why it is banned"))

(deftest the-script-is-within-its-bound
  ;; The user's bound is 195 lines of code: a comment or a blank line is not one. Counted by
  ;; newlines, since splitting into lines drops the empty ones at the end.
  (let [lines (str/split source #"\n" -1)
        code  (remove #(re-matches #"\s*(//.*)?" %) lines)]
    (is (= "" (last lines)) "witness: the file ends with a newline, so the count is of whole lines")
    (is (< 20 (count code)) (str "witness: the script was read, " (count code) " lines of code"))
    (is (<= (count code) 195) (str "ui.js is " (count code) " lines of code (" (dec (count lines)) " in all); the user's bound is 195, readable, never minified — raised from 150 to 153 for S2: an open navbar panel cannot leave the top layer by CSS when the window widens past its breakpoint (user decision 2026-11-17); then raised to 154: in WebKit a deferred ui.js can run before kit.css applies, so a scrollspy under a sticky navbar read no scroll-padding; every init re-runs on load, as they already do on each swap (user decision 2026-11-17); then raised to 162: a navbar collapses to its toggle when its items do not fit on its one row, which only a measurement can tell (a ResizeObserver; no CSS on the two-year floor exposes a content's natural width), and the fallback places its panel against the bar, bounded by its measured top (user decision 2026-11-17); then raised to 168: a navbar re-fits when its content changes (a late font, an out-of-band count, a link shortened while collapsed) without a ResizeObserver loop error, clears place()'s inline bound once inline, and keeps the focus on its toggle when a collapse hides the focused link (user decision 2026-11-17); then raised to 169: a navbar is fitted as ui.js starts, so a page loaded at a width where its items do not fit paints no overflowing frame (user decision 2026-11-17); then raised to 173: where anchor positioning is missing, place() opens a dropdown up, beside its button at its inline start or end, or lined with its inline end, flipped to fit, as the stylesheet's areas do (user decision 2026-11-20); then raised to 175: a button that replaces its dialog with another closes its own, and the other gives the focus back to what opened the first, which WebKit does not do across the two (measured); no element does it alone (user decision 2026-11-24); then raised to 179: the replaced dialog gives up its opener, since its close event lands after the next has opened and WebKit lets a button beneath that modal take the focus (measured; user decision 2026-11-25); then raised to 198: a carousel's indicators go to their slide and follow the one shown however it moved (a scroll by hand, the keyboard, a swipe), and a fading carousel shows its slide in place with the others inert, which no CSS on the two-year floor can do (::scroll-marker is missing in Safari and Firefox; user decision 2026-11-25, raised by what they measured), and one line more, 199, for the slides a fade sets inert as it starts, whose transitions would otherwise fade them out on load (measured in Chromium); then lowered to 189: the invoker commands' fallback is gone, every browser of the one-year floor having them (user decision 2026-11-28), and the bound follows what is left so the lines cannot grow back unseen; then raised to 190: a carousel's press counts from the slide it aimed at until its scroll's scrollend, not for a declared second, which a smooth scroll of two slides outlasted in Chromium (measured over 1.2 s) and a hand scroll inside it left stale (the carousel's raise, user decision 2026-11-25); then raised to 192: an end between two slides is a scroll another press cut short, not a rest, since mandatory snap rests the row on a slide's start, and WebKit reports it mid the scroll that replaced it, where it marked the slide passed and let a third press count from the scroll (measured; the carousel's raise); then raised to 195: a link chosen in an open offcanvas closes the sheet, which a swap of <main> keeps open over the new page, and no element closes a dialog from a link (invoker commands sit on buttons, and a wb/link is an <a>; user decision 2026-11-29, unit A3, at most three lines)"))
    (is (= [] (filter #(< 120 (count %)) (str/split source #"\n"))) "lines crammed past 120 characters")))

(deftest the-fallback-placement-undoes-the-stylesheets-anchor-area
  ;; A browser with anchor-name but no anchor-scope runs the script's placement, and would
  ;; apply the stylesheet's position-area as well: the box would land twice as far out.
  (let [kit (slurp (io/resource "dev/arkaitz/uikit_base/public/kit.css"))
        place (second (re-find #"(?s)function place\(pop\) \{(.*?)\n  \}" (:code (code source))))]
    (is (re-find #"position-area\s*:" kit) "witness: the stylesheet places popovers by an anchor area")
    (is (some? place) "witness: the script's placement was found")
    (is (str/includes? (str place) "\"position-area\": \"none\"") "the placement sets position-area to none before its own top and left")
    (is (re-find #"position-try-fallbacks\s*:" kit) "witness: the stylesheet flips popovers by a try fallback")
    (is (str/includes? (str place) "\"position-try-fallbacks\": \"none\"") "the placement sets position-try-fallbacks to none, or the stylesheet's flip would move its box")
    ;; Lexical, as the rest of this test: what the placement does on a page is the browser checks'.
    (is (str/includes? (str place) "gap = bar ? 0 : 4") "a navbar's panel is placed at its bar's very edge, with no gap")
    (is (str/includes? (str place) "\"max-block-size\": bar ? innerHeight - top + \"px\" : \"\"")
        "and bounded by the screen's bottom from the top measured, as the stylesheet's 100% bounds it natively")))

(defn- kebab [camel] (str/replace camel #"[A-Z]" #(str "-" (str/lower-case %))))

(deftest every-class-and-data-attribute-the-script-names-is-the-kits
  ;; A name the script reads that nothing renders is a feature that silently does nothing.
  ;; Whole names only: a class is `.name` in a rule of kit.css, its comments gone, or one
  ;; token of a class attribute of the gallery's page; a data name is `[name` there, or an
  ;; attribute of the page.
  (let [c       (:code (code source))
        strings (map second (re-seq #"\"([^\"]*)\"" c))
        classes (set (for [st strings [_ pre nm] (re-seq #"(data-)?(ui-[\w-]+)" st) :when (nil? pre)] nm))
        data    (into (set (for [st strings nm (re-seq #"data-[\w-]+" st)] nm))
                      (for [[_ k] (re-seq #"\bdataset\.(\w+)" c)] (str "data-" (kebab k))))
        css     (str/replace (slurp (io/resource "dev/arkaitz/uikit_base/public/kit.css")) #"(?s)/\*.*?\*/" "")
        page    (:body ((gallery/handler) (mock/request :get "/")))
        drawn   (set (for [[_ v] (re-seq #"class=\"([^\"]*)\"" page) t (str/split v #"\s+")] t))
        q       #(java.util.regex.Pattern/quote %)
        class?  (fn [nm] (or (drawn nm) (re-find (re-pattern (str "\\." (q nm) "(?![\\w-])")) css)))
        datum?  (fn [nm] (or (re-find (re-pattern (str "\\[" (q nm) "(?![\\w-])")) css) (re-find (re-pattern (str "<[a-z][^>\"]*(?:\"[^\"]*\"[^>\"]*)*\\s" (q nm) "(?=[=\\s>/])")) page)))]
    (is (every? classes ["ui-carousel__viewport" "ui-tooltip-wrap" "ui-toast__close" "ui-scrollspy" "ui-dropdown__menu"])
        (str "witness: the script names the classes it drives, read from its strings: " (vec (sort classes))))
    (is (= #{"data-timeout-ms" "data-interval-ms" "data-ui-rotating" "data-ui-replace" "data-ui-fade" "data-ui-slide"} data) "witness: the data attributes the script names")
    (is (= [] (sort (remove class? classes))) "classes ui.js names that neither kit.css nor the gallery's page carries whole")
    (is (= [] (sort (remove datum? data))) "data attributes ui.js names that neither kit.css nor the gallery's page carries whole")))
