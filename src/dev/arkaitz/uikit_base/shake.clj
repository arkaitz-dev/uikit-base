(ns dev.arkaitz.uikit-base.shake
  "The kit's stylesheets cut to what a host uses (since 0.9.0), and its script (since
  0.10.0): a build step, run by the host's `build.clj` before web-base's `optimise!`,
  never at run time. `cut!` reads the host's sources as text, works out which of the kit's
  classes the host can write, and writes into the build's output, where `optimise!` reads
  them in place of the jar's, `kit.css` and `ui-utilities.css` without the rules no kept
  class can match, `ui.js` without the sections of the components the host cannot draw, and
  `icons.svg` (since 0.11.0) with only the icons it can draw.

  It is the kit's own tool and reads the kit's own sheets: a strict CSS it is held to by a
  test, and refuses anything else rather than guess what a parser would make of it."
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [dev.arkaitz.web-base.optimise :as optimise])
  (:import [java.io File IOException PushbackReader]
           [java.nio.file Files FileVisitOption LinkOption]))

(def ^:private kit-namespace "dev.arkaitz.uikit-base")
(def ^:private public-root "dev/arkaitz/uikit_base/public")

(def sheets
  "The sheets `cut!` cuts, by file name under the kit's public root."
  ["kit.css" "ui-utilities.css"])

;; --- What each component can write --------------------------------------------------------

(def ^:private class-token
  "A class of the kit, or the start of one, where it begins a name."
  #"(?<![A-Za-z0-9_-])ui-[A-Za-z0-9_-]*")

(defn- kit-forms
  "The top-level forms of the components' source, read and never evaluated."
  []
  (let [resource (or (io/resource "dev/arkaitz/uikit_base.clj")
                     (throw (ex-info "uikit-base shake: the components' source is not on the classpath" {})))
        scratch  (create-ns (gensym "uikit-shake-read"))]
    (try
      (with-open [reader (PushbackReader. (io/reader resource :encoding "UTF-8"))]
        (binding [*ns* scratch *read-eval* false]
          (loop [forms []]
            (let [form (read {:eof ::eof} reader)]
              (cond (= ::eof form) forms
                    (and (seq? form) (= 'ns (first form)))
                    (do (doseq [clause (filter seq? form) :when (= :require (first clause))
                                [lib & {:keys [as]}] (filter vector? (rest clause)) :when as]
                          (.addAlias ^clojure.lang.Namespace scratch as (create-ns lib)))
                        (recur forms))
                    :else (recur (conj forms form)))))))
      (finally (remove-ns (ns-name scratch))))))

(defn- definition
  "`[name public? body]` of a top-level `def`, `defn` or `defn-` form, its docstring left
  out: what a docstring says of another component's class is no class this one writes."
  [form]
  (when (and (seq? form) ('#{def defn defn-} (first form)) (symbol? (second form)))
    (let [[head sym & more] form
          body (if (and (string? (first more)) (next more)) (rest more) more)]
      [sym (and (not= 'defn- head) (not (:private (meta sym)))) body])))

(defn registry
  "What each public var of the kit can write: `{qualified-symbol {:classes #{…} :prefixes
  #{…} :icons #{…}}}`, derived from the components' own source. A var's classes are the
  `ui-` names in its strings and keywords and in those of every var of the kit it names,
  however deep. A name that is the start of a class put together at run time is a prefix,
  and keeps every class that starts so: one ending in `-`, and any handed to `str` or
  `format` — as `(str \"ui-btn--\" (name variant))` and `(str \"ui-card--horizontal\" (when
  at …))` are. Its icons are the names of the `:lucide/…` keywords it reaches the same way."
  []
  (let [definitions (keep definition (kit-forms))
        bodies      (into {} (map (fn [[sym _ body]] [sym body]) definitions))
        tokens-of   (fn [body]
                      (set (mapcat #(re-seq class-token (if (keyword? %) (subs (str %) 1) %))
                                   (filter #(or (string? %) (keyword? %)) (tree-seq coll? seq body)))))
        icons-of    (fn [body]
                      (set (for [k (tree-seq coll? seq body) :when (and (keyword? k) (= "lucide" (namespace k)))] (name k))))
        ;; The names a call that builds a string is handed: each may be only the start of a class.
        built-from  (fn [body]
                      (set (mapcat #(re-seq class-token %)
                                   (for [form (tree-seq coll? seq body)
                                         :when (and (seq? form) ('#{str format} (first form)))
                                         arg (rest form) :when (string? arg)]
                                     arg))))
        named-by    (fn [body] (set (filter bodies (filter symbol? (tree-seq coll? seq body)))))
        reach       (fn [sym] (loop [seen #{} todo [sym]]
                                (if-let [s (first todo)]
                                  (if (seen s) (recur seen (rest todo)) (recur (conj seen s) (into (rest todo) (named-by (bodies s)))))
                                  seen)))]
    (into (sorted-map)
          (for [[sym public? _] definitions :when public?
                :let [reached (map bodies (reach sym))
                      tokens  (set (mapcat tokens-of reached))
                      starts  (into (set (filter #(str/ends-with? % "-") tokens)) (mapcat built-from reached))]]
            (do (when (contains? tokens "ui-")
                  (throw (ex-info (str "uikit-base shake: " sym " builds a class from the bare prefix; no cut could keep it") {:var sym})))
                [(symbol kit-namespace (name sym))
                 {:classes  (set (remove #(str/ends-with? % "-") tokens))
                  :prefixes starts
                  :icons    (set (mapcat icons-of reached))}])))))

;; --- The kit's icons ----------------------------------------------------------------------

(def ^:private sprite-name "icons.svg")

(defn- sprite-source []
  (slurp (or (io/resource (str public-root "/" sprite-name))
             (throw (ex-info (str "uikit-base shake: " sprite-name " is not on the classpath; in a checkout of the kit, run: clojure -T:build icons") {})))
         :encoding "UTF-8"))

(defn- sprite-lines
  "`sprite`, the kit's `icons.svg`, as `[head symbols tail]`: the lines before the first
  symbol, `[[name line] …]` one per symbol in the order written, and the closing tag. The
  build writes it one symbol to a line; any other shape is refused rather than guessed at."
  [sprite]
  (let [lines   (str/split-lines sprite)
        symbol  (fn [line] (second (re-matches #"<symbol id=\"([a-z0-9]+(?:-[a-z0-9]+)*)\"[^>]*>(?:(?!<symbol[\s>]|</symbol>).)*</symbol>" line)))
        [head more] (split-with #(not (str/starts-with? % "<symbol")) lines)
        [body tail] (split-with #(str/starts-with? % "<symbol") more)]
    (when-not (and (= ["</svg>"] tail) (some-> (first head) (str/starts-with? "<svg")) (every? symbol body))
      (throw (ex-info (str "uikit-base shake: " sprite-name " is not the sprite the build writes — an <svg> line, one <symbol> to a line, then </svg>") {})))
    [head (mapv (juxt symbol identity) body) tail]))

(defn cut-sprite
  "`sprite`, the kit's `icons.svg`, with exactly the symbols named in `kept`, in the order the
  sprite holds them, and its head — the licence included — whole. Refuses a name the sprite
  does not hold: a page drawing it would paint nothing."
  [sprite kept]
  (let [[head symbols tail] (sprite-lines sprite)
        held (set (map first symbols))
        kept (set kept)]
    (when-let [missing (seq (remove held kept))]
      (throw (ex-info (str "uikit-base shake: the sprite has no icon " (str/join ", " (sort missing))) {:missing (set missing)})))
    (str (str/join "\n" (concat head (keep (fn [[n line]] (when (kept n) line)) symbols) tail)) "\n")))

(defn- sprite-icons
  "The names of the icons the kit's sprite holds."
  []
  (set (map first (second (sprite-lines (sprite-source))))))

(def script-sections
  "The sections of the kit's script a release leaves out when the host draws no such
  component, each with the class that component's markup always carries. The script marks
  where each opens, a comment line `// [name]`; `// [core]` returns to the part every
  release ships, which is also what stands before the first marker."
  {"tooltip" "ui-tooltip" "toast" "ui-toast" "carousel" "ui-carousel" "scrollspy" "ui-scrollspy"})

(defn- script-source []
  (slurp (or (io/resource (str public-root "/ui.js"))
             (throw (ex-info "uikit-base shake: ui.js is not on the classpath" {})))
         :encoding "UTF-8"))

(defn cut-script
  "`script`, the kit's `ui.js`, as a release ships it: the part every release ships and the
  sections named in `kept` (names of `script-sections`), without the lines that are only a
  comment or blank. A section left out takes its listeners with it and nothing else: a test
  of the kit holds that no part of the script uses a name another section declares.
  Refuses a section it does not know, in `kept` or in a marker, one opened twice or never,
  a comment that opens with a bracket and is no marker written exactly so, and a script that
  does not end in core."
  [script kept]
  (let [known  (set (keys script-sections))
        kept   (set kept)
        refuse (fn [why data] (throw (ex-info (str "uikit-base shake: ui.js " why) data)))
        lines  (str/split script #"\n" -1)]
    (when-let [unknown (seq (remove known kept))]
      (refuse (str "has no section " (str/join ", " (sort unknown)) " to keep") {:unknown (set unknown)}))
    (loop [[line & more] lines n 1 section "core" opened [] out []]
      (if (nil? line)
        (cond (not= "core" section) (refuse (str "ends inside its section " section ", where what runs every init must be core's") {:section section})
              (not= known (set opened)) (refuse (str "never opens its section " (str/join ", " (sort (remove (set opened) known)))) {:opened opened})
              :else (str (str/join "\n" out) "\n"))
        (let [[_ marker] (re-matches #"  // \[([a-z]+)\]" line)]
          (cond
            (and marker (not= "core" marker) (not (known marker)))
            (refuse (str "line " n " opens a section the build does not know, " marker) {:line n :section marker})
            (and marker (some #{marker} opened))
            (refuse (str "line " n " opens its section " marker " a second time") {:line n :section marker})
            marker
            (recur more (inc n) marker (if (= "core" marker) opened (conj opened marker)) out)
            (re-find #"//\s*\[[^\]]*\]" line)
            (refuse (str "line " n " holds what reads as a section marker and is not written as one: `  // [name]`, alone on its"
                         " line, two spaces before it and nothing after; a comment may not open with a bracket") {:line n})
            (or (re-matches #"\s*(//.*)?" line) (not (or (= "core" section) (contains? kept section))))
            (recur more (inc n) section opened out)
            :else
            (recur more (inc n) section opened (conj out line))))))))

(defn script-classes
  "The classes the kit's own script names: it adds some at run time, on elements a
  component drew, so a host keeps those of the script it ships. With `sections`, those of
  the script cut to them; without, of the whole script."
  ([] (script-classes (set (keys script-sections))))
  ([sections] (set (re-seq class-token (cut-script (script-source) (set sections))))))

;; --- What a host keeps --------------------------------------------------------------------

(defn- source-files
  "Every regular file under `dir`, a source directory of the host, links followed."
  [dir]
  (let [dir (io/file dir)]
    (when-not (.isDirectory dir)
      (throw (ex-info (str "uikit-base shake: :sources names " dir ", which is no directory") {:source (str dir)})))
    (try
      (with-open [paths (Files/walk (.toPath dir) (into-array FileVisitOption [FileVisitOption/FOLLOW_LINKS]))]
        (vec (sort (for [^java.nio.file.Path f (iterator-seq (.iterator paths))
                         :when (Files/isRegularFile f (make-array LinkOption 0))]
                     (.toFile f)))))
      (catch java.io.UncheckedIOException e
        (throw (ex-info (str "uikit-base shake: cannot read " dir ": " (.getMessage e)) {:source (str dir)} e)))
      (catch IOException e
        (throw (ex-info (str "uikit-base shake: cannot read " dir ": " (.getMessage e)) {:source (str dir)} e))))))

(defn- read-text
  "`file` as text, whatever it holds: bytes that are no UTF-8 read as marks, never an
  error, and without its NULs, so a UTF-16 template's class names read too."
  ^String [^File file]
  (try (str/replace (String. (Files/readAllBytes (.toPath file)) "UTF-8") "\u0000" "")
       (catch IOException e
         (throw (ex-info (str "uikit-base shake: cannot read " file ": " (.getMessage e)) {:source (str file)} e)))))

(def ^:private written-token
  "A class of the kit, or the start of one, as a host's file writes it: where a name
  begins, or right after a string's escape — in \"a\\nui-x\" the n is no letter of a name,
  nor are the four digits of a \\u escape."
  #"(?:(?<![A-Za-z0-9_-])|(?<=\\[A-Za-z])|(?<=\\u[0-9A-Fa-f]{4}))(ui-[A-Za-z0-9_-]*)")

(defn- names?
  "Whether `text` holds `word` as a whole name — not inside a longer one."
  [^String text ^String word]
  (boolean (re-find (re-pattern (str "(?<![A-Za-z0-9_*+!?<>=.-])" (java.util.regex.Pattern/quote word) "(?![A-Za-z0-9_*+!?<>=-]|\\.[A-Za-z])"))
                    text)))

(defn- names-the-kit?
  "Whether `text` names the kit's namespace: whole, or cut at one of its dots into two
  words, as a prefix list of `require` writes it."
  [^String text]
  (or (names? text kit-namespace)
      (some (fn [i] (and (= \. (.charAt ^String kit-namespace (int i)))
                         (names? text (subs kit-namespace 0 i))
                         (names? text (subs kit-namespace (inc i)))))
            (range (count kit-namespace)))))

(defn- bare-prefix-line
  "The line of `text` where `ui-` stands as a name of its own."
  [^String text]
  (let [m (re-matcher #"(?:(?<![A-Za-z0-9_-])|(?<=\\[A-Za-z])|(?<=\\u[0-9A-Fa-f]{4}))ui-(?![A-Za-z0-9_-])" text)]
    (inc (count (re-seq #"\n" (subs text 0 (if (.find m) (.start m) 0)))))))

(def ^:private icon-token
  "An icon of the kit as a host's file writes it, `:lucide/<name>`, its name everything up to
  what ends a keyword: a name Lucide lacks is caught whole, never read as a shorter one. The
  marks that end it are a sentence's or a markup's, as in a comment's \"draw :lucide/star.\"
  or \"**:lucide/star**?\": no name of Lucide's holds one. A markup's `>` or an `=` before it does not hide it, nor its `<`
  after; a bare `:lucide/`, or one followed by a placeholder's `<`, names nothing and is not
  read."
  #"(?<![A-Za-z0-9.:/-]):lucide/([^\s,;()\[\]{}<>\"'`^@~\\]+?)[.?!:*_]*(?=[\s,;()\[\]{}<>\"'`^@~\\]|$)")

(defn- line-of
  "The line of `text` where index `i` stands."
  [^String text i]
  (inc (count (re-seq #"\n" (subs text 0 i)))))

(defn- written-icons
  "The names of the icons `text`, the host's `file`, writes as `:lucide/<name>`. Refuses one
  the kit's sprite does not hold, naming the file and the line: drawn, it would be refused."
  [^File file ^String text held]
  (let [m (re-matcher icon-token text)]
    (loop [names #{}]
      (if (.find m)
        (let [n (.group m 1)]
          (when-not (held n)
            (throw (ex-info (str "uikit-base shake: " file " line " (line-of text (.start m)) " writes :lucide/" n
                                 ", and the kit's sprite holds no icon of that name")
                            {:source (str file) :icon n})))
          (recur (conj names n)))
        names))))

(declare keeper)

(defn- with-script-sections
  "`kept`, what the host's sources and safelist keep, with the sections of the kit's script
  it therefore ships and the classes those name. A section is shipped when the host keeps
  its component's class or any class the section itself names: it errs towards shipping.
  Chosen before any class of the script is added: the script's first part names a tooltip's
  class, which must not keep the tooltips'."
  [kept]
  (let [keep?    (keeper kept)
        core     (script-classes #{})
        sections (set (for [[section class] script-sections
                            :when (some keep? (conj (remove core (script-classes #{section})) class))]
                        section))]
    (-> kept (update :classes into (script-classes sections)) (assoc :sections sections))))

(defn kept-classes
  "What a host keeps of the kit's sheets and its sprite, as `{:classes #{…} :prefixes #{…}
  :icons #{…}}`, worked out from the files under `:sources`, read as text and never loaded.
  It errs towards keeping, since a class cut and then written is a page drawn wrong:

  - a component's entry in `registry` is kept when a file names the kit's namespace
    anywhere and holds the component's own name as a word: in full, through an alias, a
    `:refer`, a `:use`, a `resolve`, a keyword. A file that uses the kit and has a local of
    a component's name keeps that component;
  - every `ui-` name anywhere in a file of any kind keeps every class that starts so:
    `\"ui-btn\"` keeps `ui-btn--lg` too, so a class put together at run time from a whole
    name is kept. The bare `ui-` is refused, naming the file and the line: a class built
    from it could be any, and keeping every one is no cut;
  - `:safelist`, a set of classes;
  - the classes the kit's script names, in the sections the host keeps: a section of
    `script-sections` is kept when all of the above keeps its component's class or a class
    that section names, and `:sections` answers which.

  Its icons are those of the registry's entries it keeps, every `:lucide/<name>` written in
  a file, and `:safelist-icons`, a set of names. A name the sprite does not hold is refused,
  naming the file and line, or the safelist — prose included: a comment that misspells
  an icon is refused like code that does. What no file under `:sources` writes
  goes in `:safelist-icons`: an icon whose keyword is put together at run time — `(keyword
  \"lucide\" n)` —, one written in a file outside `:sources`, one a component of another
  library draws.

  What it cannot see goes in `:safelist`: a class whose name is put together from pieces
  that are not `ui-` names, and what a component writes when the file that calls it never
  names the kit's namespace or the component — reached through a namespace of the host's
  that copies the kit's vars wholesale, or by walking its publics. `:sources` with no file
  at all, or a directory that is none, is refused: nothing read is nothing kept."
  [{:keys [sources safelist safelist-icons]}]
  (let [files   (mapcat source-files sources)
        entries (registry)
        held    (sprite-icons)]
    (when (empty? files)
      (throw (ex-info (str "uikit-base shake: :sources " (pr-str (mapv str sources)) " hold no file — the cut reads the host's"
                           " sources, and nothing read would be nothing kept")
                      {:sources (mapv str sources)})))
    (when-let [unknown (seq (remove held safelist-icons))]
      (throw (ex-info (str "uikit-base shake: :safelist-icons names " (str/join ", " (sort unknown)) ", and the kit's sprite holds no icon of that name")
                      {:safelist-icons (set unknown)})))
    (with-script-sections
     (apply merge-with into
            {:classes (set safelist) :prefixes #{} :icons (set safelist-icons)}
            (for [^File file files
                  :let [text   (read-text file)
                        tokens (set (map second (re-seq written-token text)))
                        kit?   (names-the-kit? text)
                        used   (for [[sym entry] entries :when (and kit? (names? text (name sym)))] entry)]]
              (do (when (contains? tokens "ui-")
                    (throw (ex-info (str "uikit-base shake: " file " line " (bare-prefix-line text) " writes the bare prefix \"ui-\""
                                         " — a class built from it could be any, and keeping every one is no cut; write the"
                                         " class whole, or word the comment otherwise")
                                    {:source (str file)})))
                  {:classes  (set (mapcat :classes used))
                   :prefixes (into tokens (mapcat :prefixes used))
                   :icons    (into (written-icons file text held) (mapcat :icons used))}))))))

(defn keeper
  "The predicate `cut-css` takes, from what `kept-classes` answers: a class is kept when it
  is one of `:classes` or starts with one of `:prefixes`."
  [{:keys [classes prefixes]}]
  (fn [^String class] (boolean (or (contains? classes class) (some #(str/starts-with? class %) prefixes)))))

;; --- The cut ------------------------------------------------------------------------------

(defn- unreadable
  "The refusal of a sheet that is not the strict CSS the cut reads, naming why."
  [why]
  (throw (ex-info (str "uikit-base shake: the cut does not read this sheet — " why) {:shake why})))

(defn- statements
  "`css`, minified, cut after every `{`, `}` and `;`: preludes, declarations and block
  ends. Refused unless it is the strict CSS the kit writes: no escape and no comment,
  every string closed on its line, every parenthesis and bracket closed where it opens and
  none holding a `{`, `}` or `;`."
  [^String css]
  (let [n (count css)]
    (loop [i 0 start 0 ^Character quote nil stack () out []]
      (if (>= i n)
        (cond quote        (unreadable "a string is never closed")
              (seq stack)  (unreadable "a parenthesis or a bracket is never closed")
              (< start n)  (conj out (subs css start))
              :else        out)
        (let [c (.charAt css i)]
          (cond
            (= c \\)                 (unreadable "an escape: the kit writes none")
            quote                    (cond (= c (.charValue quote)) (recur (inc i) start nil stack out)
                                           (= c \newline) (unreadable "a string is never closed")
                                           :else (recur (inc i) start quote stack out))
            (or (= c \") (= c \'))   (recur (inc i) start (Character/valueOf c) stack out)
            (and (= c \/) (< (inc i) n) (= \* (.charAt css (inc i)))) (unreadable "a comment a minifier keeps: the kit writes none")
            (or (= c \() (= c \[))   (recur (inc i) start nil (conj stack c) out)
            (or (= c \)) (= c \]))   (if (= (peek stack) (if (= c \)) \( \[))
                                       (recur (inc i) start nil (pop stack) out)
                                       (unreadable (str "a " c " closes what it did not open")))
            (or (= c \{) (= c \}) (= c \;))
            (if (seq stack)
              (unreadable (str "a " c " stands inside a parenthesis or a bracket"))
              (recur (inc i) (inc i) nil stack (conj out (subs css start (inc i)))))
            :else                    (recur (inc i) start nil stack out)))))))

(defn- opens? [^String statement] (str/ends-with? statement "{"))
(defn- closes? [^String statement] (str/ends-with? statement "}"))

(defn- at-rule-name [^String statement]
  (when-let [[_ ^String at] (re-find #"^@(-?[A-Za-z][A-Za-z-]*)" statement)]
    (.toLowerCase at java.util.Locale/ROOT)))

(defn- block-end
  "The index of the statement that closes the block statement `i` opens."
  [statements i]
  (loop [j (inc i) depth 1]
    (cond (>= j (count statements)) (unreadable "a block is never closed")
          (opens? (nth statements j)) (recur (inc j) (inc depth))
          (closes? (nth statements j)) (if (= 1 depth) j (recur (inc j) (dec depth)))
          :else (recur (inc j) depth))))

(defn- outside
  "`selector` without what stands in its parentheses, brackets and strings: where a class
  is one the selector requires."
  [^String selector]
  (loop [i 0 depth 0 ^Character quote nil out (StringBuilder.)]
    (if (>= i (count selector))
      (str out)
      (let [c (.charAt selector i)]
        (cond quote                      (recur (inc i) depth (when-not (= c (.charValue quote)) quote) out)
              (or (= c \") (= c \'))     (recur (inc i) depth (Character/valueOf c) out)
              (or (= c \() (= c \[))     (recur (inc i) (inc depth) nil out)
              (or (= c \)) (= c \]))     (recur (inc i) (dec depth) nil out)
              (zero? depth)              (recur (inc i) depth nil (.append out c))
              :else                      (recur (inc i) depth nil out))))))

(defn- selectors
  "A prelude cut at each comma outside parentheses, brackets and strings."
  [^String prelude]
  (loop [i 0 start 0 depth 0 ^Character quote nil out []]
    (if (>= i (count prelude))
      (conj out (subs prelude start))
      (let [c (.charAt prelude i)]
        (cond quote                              (recur (inc i) start depth (when-not (= c (.charValue quote)) quote) out)
              (or (= c \") (= c \'))             (recur (inc i) start depth (Character/valueOf c) out)
              (or (= c \() (= c \[))             (recur (inc i) start (inc depth) nil out)
              (or (= c \)) (= c \]))             (recur (inc i) start (dec depth) nil out)
              (and (= c \,) (zero? depth))       (recur (inc i) (inc i) depth nil (conj out (subs prelude start i)))
              :else                              (recur (inc i) start depth nil out))))))

(defn- selector-kept?
  "Whether a selector can match once only the classes `keep?` takes are ever written: every
  `ui-` class it requires — outside parentheses, so not one inside `:not()`, `:is()`,
  `:where()` or `:has()`, which it may do without — is kept."
  [selector keep?]
  (every? keep? (filter #(str/starts-with? % "ui-") (map second (re-seq #"\.([A-Za-z0-9_-]+)" (outside selector))))))

(def ^:private group-rules
  "The at-rules whose block holds rules, and is cut as a sheet is."
  #{"media" "supports" "layer" "container" "starting-style"})

(defn- cut-statements
  "The statements from `from` up to `to`, a list of rules, without the style rules no kept
  class can match: a rule goes only when none of its selectors can apply, and otherwise
  stays as written — its list is never cut, since one selector an engine refuses voids the
  whole rule. A group rule is cut inside and goes once empty, but an `@layer`, which stays
  empty: where a layer is first named sets its order. `@keyframes` and every other at-rule
  stay whole. What is no rule where one is expected, a rule holding rules of its own, and
  an `@import`, `@namespace` or `@charset` — whose force depends on what stands before it
  — are not the kit's CSS, and are refused."
  [statements from to keep?]
  (loop [i from out []]
    (if (>= i to)
      out
      (let [^String statement (nth statements i)
            at (at-rule-name statement)]
        (cond
          (#{"import" "namespace" "charset"} at)
          (unreadable (str "an @" at ": the kit writes none"))

          (not (opens? statement))
          (if (and at (str/ends-with? statement ";"))
            (recur (inc i) (conj out statement))
            (unreadable (str (pr-str statement) " stands where a rule is expected")))

          :else
          (let [end   (block-end statements i)
                whole (subvec statements i (inc end))]
            (cond
              (group-rules at)
              (do (when-not (= "}" (nth statements end))
                    (unreadable (str "a declaration stands in an @" at ", among its rules")))
                  (let [inner (cut-statements statements (inc i) end keep?)]
                    (recur (inc end)
                           (if (and (empty? inner) (< (inc i) end) (not= "layer" at))
                             out
                             (-> out (conj statement) (into inner) (conj "}"))))))

              at (recur (inc end) (into out whole))

              (some opens? (rest whole))
              (unreadable (str "the rule " (pr-str statement) " holds rules of its own"))

              :else
              (recur (inc end)
                     (if (some #(selector-kept? % keep?) (selectors (subs statement 0 (dec (count statement)))))
                       (into out whole)
                       out)))))))))

(defn cut-css
  "`css`, one of the kit's sheets, minified and without the style rules that cannot apply
  in a host that only ever writes the classes `keep?` takes. A rule naming no `ui-` class
  is always kept; a selector can apply when every `ui-` class it requires is kept — one
  inside `:not()`, `:is()`, `:where()` or `:has()` is not required — and a rule goes only
  when none of its selectors can. With every class kept, this is the minified sheet.

  It reads the strict CSS the kit writes and refuses any other, saying why: an escape, a
  comment a minifier keeps, a rule nested in a rule, a declaration among a group's rules,
  an `@import`. A test holds the kit's sheets to it."
  ^String [^String css keep?]
  (let [all (statements (optimise/minify-css css))]
    (apply str (cut-statements all 0 (count all) keep?))))

;; --- The step -----------------------------------------------------------------------------

(defn cut!
  "Writes the kit's sheets, its script and its icon sprite, cut to what the host under
  `:sources` keeps, into `:out` — the build's class directory, which web-base's `optimise!`
  reads before the kit's jar — and answers what it did: `{:kept {…} :sheets {name {:before n
  :after m}} :script {:sections #{…} :before n :after m} :icons {:kept #{…} :before n :after
  m}}`, sizes in characters of the minified sheet, of the script without its comments, whole
  and cut, and in icons of the sprite. `:safelist` is a set of classes, and
  `:safelist-icons` one of icon names, kept whatever the sources say. Run it before
  `optimise!`, on a clean `:out`."
  [{:keys [sources out safelist safelist-icons]}]
  (let [kept  (kept-classes {:sources sources :safelist safelist :safelist-icons safelist-icons})
        keep? (keeper kept)
        ;; Every sheet and the script cut before any is written: one refused leaves nothing behind.
        cuts  (vec (for [sheet sheets
                         :let [css (slurp (or (io/resource (str public-root "/" sheet))
                                              (throw (ex-info (str "uikit-base shake: " sheet " is not on the classpath") {:sheet sheet})))
                                          :encoding "UTF-8")]]
                     [sheet (count (optimise/minify-css css)) (cut-css css keep?)]))
        source (script-source)
        script (cut-script source (:sections kept))
        sprite (sprite-source)
        icons  (cut-sprite sprite (:icons kept))]
    (doseq [[written _ text] (conj cuts ["ui.js" nil script] [sprite-name nil icons])
            :let [file (io/file out public-root written)]]
      (io/make-parents file)
      (spit file text :encoding "UTF-8"))
    {:kept   kept
     :script {:sections (:sections kept) :before (count (cut-script source (set (keys script-sections)))) :after (count script)}
     :icons  {:kept (:icons kept) :before (count (second (sprite-lines sprite))) :after (count (:icons kept))}
     :sheets (into (sorted-map) (for [[sheet before ^String cut] cuts] [sheet {:before before :after (count cut)}]))}))
