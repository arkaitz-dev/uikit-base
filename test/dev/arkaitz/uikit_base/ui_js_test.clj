(ns dev.arkaitz.uikit-base.ui-js-test
  "The kit's one script, read as source: what a browser does with it no JVM sees (the
  browser checks do), but what it is allowed to contain is decided here. It writes no
  markup and no text — the server rendered both, escaped — evaluates no string, fetches
  nothing, and positions through single CSSOM properties, which `style-src 'self'` allows.
  Its size is the user's bound: 217 lines of code. Every class and data attribute it names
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
  ;; The user's bound is 217 lines of code: a comment or a blank line is not one. Counted by
  ;; newlines, since splitting into lines drops the empty ones at the end.
  (let [lines (str/split source #"\n" -1)
        code  (remove #(re-matches #"\s*(//.*)?" %) lines)]
    (is (= "" (last lines)) "witness: the file ends with a newline, so the count is of whole lines")
    (is (< 20 (count code)) (str "witness: the script was read, " (count code) " lines of code"))
    (is (<= (count code) 217) (str "ui.js is " (count code) " lines of code (" (dec (count lines)) " in all); the user's bound is 217, readable, never minified — raised from 150 to 153 for S2: an open navbar panel cannot leave the top layer by CSS when the window widens past its breakpoint (user decision 2026-11-17); then raised to 154: in WebKit a deferred ui.js can run before kit.css applies, so a scrollspy under a sticky navbar read no scroll-padding; every init re-runs on load, as they already do on each swap (user decision 2026-11-17); then raised to 162: a navbar collapses to its toggle when its items do not fit on its one row, which only a measurement can tell (a ResizeObserver; no CSS on the two-year floor exposes a content's natural width), and the fallback places its panel against the bar, bounded by its measured top (user decision 2026-11-17); then raised to 168: a navbar re-fits when its content changes (a late font, an out-of-band count, a link shortened while collapsed) without a ResizeObserver loop error, clears place()'s inline bound once inline, and keeps the focus on its toggle when a collapse hides the focused link (user decision 2026-11-17); then raised to 169: a navbar is fitted as ui.js starts, so a page loaded at a width where its items do not fit paints no overflowing frame (user decision 2026-11-17); then raised to 173: where anchor positioning is missing, place() opens a dropdown up, beside its button at its inline start or end, or lined with its inline end, flipped to fit, as the stylesheet's areas do (user decision 2026-11-20); then raised to 175: a button that replaces its dialog with another closes its own, and the other gives the focus back to what opened the first, which WebKit does not do across the two (measured); no element does it alone (user decision 2026-11-24); then raised to 179: the replaced dialog gives up its opener, since its close event lands after the next has opened and WebKit lets a button beneath that modal take the focus (measured; user decision 2026-11-25); then raised to 198: a carousel's indicators go to their slide and follow the one shown however it moved (a scroll by hand, the keyboard, a swipe), and a fading carousel shows its slide in place with the others inert, which no CSS on the two-year floor can do (::scroll-marker is missing in Safari and Firefox; user decision 2026-11-25, raised by what they measured), and one line more, 199, for the slides a fade sets inert as it starts, whose transitions would otherwise fade them out on load (measured in Chromium); then lowered to 189: the invoker commands' fallback is gone, every browser of the one-year floor having them (user decision 2026-11-28), and the bound follows what is left so the lines cannot grow back unseen; then raised to 190: a carousel's press counts from the slide it aimed at until its scroll's scrollend, not for a declared second, which a smooth scroll of two slides outlasted in Chromium (measured over 1.2 s) and a hand scroll inside it left stale (the carousel's raise, user decision 2026-11-25); then raised to 192: an end between two slides is a scroll another press cut short, not a rest, since mandatory snap rests the row on a slide's start, and WebKit reports it mid the scroll that replaced it, where it marked the slide passed and let a third press count from the scroll (measured; the carousel's raise); then raised to 195: a link chosen in an open offcanvas closes the sheet, which a swap of <main> keeps open over the new page, and no element closes a dialog from a link (invoker commands sit on buttons, and a wb/link is an <a>; user decision 2026-11-29, unit A3, at most three lines); then raised to 200: the script is in sections, a component's own each, so a release ships those a host draws, and the listeners the toast and the carousel shared with the rest are their own, each declaration on a line this file's tests can read (user decision 2026-12-03, unit J1, by what the split measured, at most eight); then raised to 208: each section is a function of its own, two lines each, so what it declares is its alone by the language and no reading of the script's words has to hold it (user decision 2026-12-04); then raised to 210: a carousel press a focus() that scrolls stopped dead between two slides goes on to the slide it aimed at, which no element does (measured in both engines; user decision 2026-12-06); then raised to 211: it does so once the row has stood still a frame, since a re-aim in flight makes WebKit report another end in the same frame and the re-aims chain (measured; user decision 2026-12-08); then raised to 212: a scroll no press started (a host's scrollTo, a hand's momentum), stopped dead between two slides by a focus() that scrolls, goes on to the nearest slide while the row snaps (measured in both engines; F-S5, the residuals round, user decision 2026-12-08); then raised to 217: an end on a slide other than the one pressed, with the press pending, ends it only once the row is still four frames on and no newer press was made — another scroll's end a Chromium withholding frames delivers late, before the press's scroll first moves the row (its third frame; WebKit's second, measured), WebKit's end mid the press's, or a stop's, had ended it at once, marking the slide passed and letting a second press count from the scroll (measured in both engines; U6, user decision 2026-12-14)"))
    (is (= [] (filter #(< 120 (count %)) (str/split source #"\n"))) "lines crammed past 120 characters")))

(def ^:private components ["tooltip" "toast" "carousel" "scrollspy"])

(defn- section-of-each-line
  "The section each line of the script lies in, by the markers of the raw source: \"core\"
  before the first, and a marker's own line belongs to the section it opens. Read here and
  not through the build's cutter, so the two cannot agree by sharing a mistake."
  ([] (section-of-each-line source))
  ([text]
   (rest (reductions (fn [section line] (or (second (re-matches #"  // \[([a-z]+)\]" line)) section))
                     "core" (str/split-lines text)))))

(deftest the-sections-markers-are-well-formed
  ;; A release ships the first part and the sections a host draws: a marker misspelt, set
  ;; twice or missing moves code into a section it is not of, and nothing else would say so.
  (let [lines  (str/split-lines source)
        marks  (filter #(re-find #"//\s*\[[^\]]*\]\s*$" %) lines)
        names  (map #(second (re-matches #"  // \[(tooltip|toast|carousel|scrollspy|core)\]" %)) marks)
        code?  #(not (re-matches #"\s*(//.*)?" %))
        coded  (frequencies (for [[section line] (map vector (section-of-each-line) lines) :when (code? line)] section))]
    (is (= 5 (count marks)) (str "witness: the markers were read: " (vec marks)))
    (is (= [] (remove #(re-matches #"  // \[(tooltip|toast|carousel|scrollspy|core)\]" %) marks))
        "a marker is a line of its own, `  // [name]`, and names a section the build knows")
    (is (= (zipmap components (repeat 1)) (frequencies (remove #{"core"} names))) "each component's section opens once")
    (is (= "core" (last names)) "the script ends in the part every release ships, where every init is run")
    (is (= [] (remove #(pos? (get coded % 0)) (conj components "core"))) (str "witness: every section holds code: " coded))))

(defn- strings-blanked
  "`text`, already without its comments, with what each string holds as spaces: a word
  inside a string names no binding."
  [^String text]
  (let [out (StringBuilder.)]
    (loop [i 0 quote nil]
      (if (>= i (count text))
        (str out)
        (let [c (.charAt text i)]
          (cond (and quote (= c \\))    (do (.append out "  ") (recur (+ i 2) quote))
                (and quote (= c quote)) (do (.append out c) (recur (inc i) nil))
                quote                   (do (.append out \space) (recur (inc i) quote))
                (#{\" \'} c)            (do (.append out c) (recur (inc i) c))
                :else                   (do (.append out c) (recur (inc i) nil))))))))

(defn- depths
  "For each line of `blanked` — a script without comments, its strings blanked — the depth
  of braces before it, the least it reaches within it, and the depth after it."
  [blanked]
  (rest (reductions (fn [[_ _ before] line]
                      (let [steps (reductions + before (keep {\{ 1 \} -1} line))]
                        [before (apply min steps) (last steps)]))
                    [0 0 0] (str/split blanked #"\n" -1))))

(defn- wrapper-faults
  "What keeps a section of the script `text` from being one function of its own, called
  where it stands, as `[section line what]`; none when every section is. Read from the
  script's lines without their comments: the section's first line of code opens the function
  and nothing else, its last closes and calls it and nothing else, the function's body is
  never left in between — judged brace by brace, not line by line — and the line of code
  before it ends its own statement with a semicolon, so the parenthesis that opens the function
  calls nothing: a line ending in `}` may close a function expression, which it would call."
  [text]
  (let [lexed    (str/split (:code (code text)) #"\n" -1)
        sections (section-of-each-line text)
        rows     (map vector (range 1 (inc (count sections))) sections lexed (depths (strings-blanked (str/join "\n" lexed))))
        coded    (remove (fn [[_ _ line _]] (str/blank? line)) rows)]
    (for [section (distinct (remove #{"core"} sections))
          :let [mine (filter #(= section (second %)) coded)
                [n-first _ first-line [before _ _]] (first mine)
                [n-last _ last-line [_ _ after]]    (last mine)
                [_ _ line-before _]                 (last (take-while #(< (first %) n-first) coded))]
          fault (concat
                 (when (not= "  (function () {" first-line) [[section n-first "its first line of code is not `  (function () {` and nothing else"]])
                 (when (not= "  })();" last-line) [[section n-last "its last line of code is not `  })();` and nothing else"]])
                 (when (not= [1 1] [before after]) [[section n-first "its function does not stand at the script's top level"]])
                 (when-not (re-find #";$" (str line-before)) [[section n-first "the line of code before it does not end its statement, so this function would be its argument"]])
                 (for [[n _ _ [_ least _]] (rest (butlast mine)) :when (< least 2)]
                   [section n "the function's body ends here, before the section does: what follows stands beside it"]))]
      fault)))

(deftest each-section-is-one-function-of-its-own
  ;; A release drops whole sections. Each is a function called where it stands, so what it
  ;; declares is its alone by the language: no other part of the script can name it, and a
  ;; name used that is nowhere declared fails the same in every release, the whole script's
  ;; among them, where every browser check runs. What a section can still share is state it
  ;; writes outside itself — a name of the first part, a property of an element, of `inits`
  ;; or of `window`; that is the browser's to judge: script_checks_test holds the gallery's
  ;; checks run against the core alone and against the script with each section left out.
  (let [{lexed :code open :open refused :refused} (code source)
        _     (is (= (count (str/split source #"\n" -1)) (count (str/split lexed #"\n" -1)))
                  "witness: the lexer kept every line, so each is read in its own section")
        coded (remove str/blank? (str/split lexed #"\n"))
        per   (frequencies (for [[section line] (map vector (section-of-each-line) (str/split lexed #"\n" -1)) :when (not (str/blank? line))] section))]
    (is (and (nil? open) (nil? refused)) "witness: the lexer read the script to its end, so no brace counted here is a string's or a comment's")
    (is (= ["(function () {" "  \"use strict\";"] (take 2 coded))
        "the script is strict from its first statement: a name assigned and nowhere declared throws, and makes no global for another part to read")
    (is (= [0 0 0] (last (depths (strings-blanked lexed)))) "witness: the braces of the script balance, so the depths read are the script's")
    (is (= [] (remove #(< 2 (get per % 0)) components)) (str "witness: each section holds more than its function's two lines: " per))
    (is (= [] (wrapper-faults source)) "a section of ui.js that is not one function of its own, called where it stands"))
  (let [good  (str/join "\n" ["(function () {" "  \"use strict\";" "  a();" "  // [toast]" "  (function () {" "  var t = { k: 1 };" "  })();"
                              "  // [tooltip]" "  // its comment" "  (function () {" "  function p() { return \"}\"; }" "  })();" "  // [core]" "  end();" "})();" ""])
        bad   (fn [what from to] [what (str/replace-first good from to)])]
    (is (= [] (wrapper-faults good)) "witness: a script whose sections are each one function has no fault, a brace in a string not counted")
    (doseq [[what text expected]
            [(conj (bad "a statement beside the function, on its last line" "  })();\n  // [tooltip]" "  })(); var leak = 1;\n  // [tooltip]") [["toast" 7]])
             (conj (bad "a statement on its first line" "  (function () {\n  var t" "  (function () { var x;\n  var t") [["toast" 5]])
             (conj (bad "the function closed and another opened on one line inside it" "  var t = { k: 1 };" "  })(); var leak = 1; (function () {") [["toast" 6]])
             (conj (bad "the function never called" "  })();\n  // [tooltip]" "  });\n  // [tooltip]") [["toast" 7]])
             (conj (bad "an arrow in its place" "  (function () {\n  var t" "  (() => {\n  var t") [["toast" 5]])
             (conj (bad "a named function" "  (function () {\n  var t" "  (function toast() {\n  var t") [["toast" 5]])
             (conj (bad "code before the function" "  (function () {\n  var t" "  var early = 1;\n  (function () {\n  var t") [["toast" 5] ["toast" 6]])
             (conj (bad "code after the function" "  })();\n  // [tooltip]" "  })();\n  late();\n  // [tooltip]") [["toast" 8] ["toast" 7]])
             (conj (bad "no function at all" "  (function () {\n  var t = { k: 1 };\n  })();" "  var t = { k: 1 };") [["toast" 5] ["toast" 5]])
             (conj (bad "the statement before it left open" "  a();" "  a()") [["toast" 5]])
             (conj (bad "a function expression before it, which it would call" "  a();" "  var f = function () { return a; }") [["toast" 5]])
             (conj (bad "the sections inside a block of the first part" "  a();" "  if (a) {") [["toast" 5] ["toast" 5] ["tooltip" 10]])]]
      (is (not= good text) (str "witness: the fixture was changed: " what))
      (is (= (frequencies expected) (frequencies (map (comp vec (partial take 2)) (wrapper-faults text))))
          (str "reported, by section and line: " what)))))

(deftest a-name-a-section-declares-is-written-nowhere-else
  ;; An early warning and no more: each section is a function of its own (the test above),
  ;; so a name it declares cannot be reached from outside, and one written there all the same
  ;; is undefined in every release. Read as words, with what such a reading misses.
  (let [lexed    (:code (code source))
        lines    (str/split (strings-blanked lexed) #"\n" -1)
        rows     (map vector (range 1 (inc (count lines))) (section-of-each-line) (depths (strings-blanked lexed)) lines)
        declared (reduce (fn [m [_ section [before _ _] line]]
                           (if-let [[_ nm] (and (not= "core" section) (= 2 before) (re-find #"^\s*(?:function\s+|var\s+)([\w$]+)" line))]
                             (update m section (fnil conj #{}) nm)
                             m))
                         {} rows)
        ;; A name after one dot is a property; after three, a spread of the name itself.
        word     #(re-pattern (str "(?<![\\w$])(?<!(?<!\\.)\\.)" (java.util.regex.Pattern/quote %) "(?![\\w$])"))]
    (is (and (str/includes? lexed "\"show-modal\"") (not (str/includes? (str/join "\n" lines) "show-modal")))
        "witness: a string's words are blanked, the carousel's `show` in the first part's \"show-modal\" among them")
    (is (= {"tooltip" #{"tipOf" "showTip" "hideTip"} "toast" #{"dismiss"}
            "carousel" #{"stillMotion" "go" "show" "rotate" "frames"} "scrollspy" #{"spies" "spy"}}
           declared)
        "witness: the names each section declares at the top of its function, read from the script")
    (is (= [] (for [[owner names] (sort declared) nm (sort names)
                    [n section _ line] rows
                    :when (and (not= section owner) (re-find (word nm) line))]
                [nm (str "declared in " owner) (str "written in " section " at line " n)]))
        "a name one section declares, written in another part of the script: undefined there, in every release")))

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
