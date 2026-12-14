(ns dev.arkaitz.uikit-base.kit-test
  "The kit's stylesheet as a host meets it: every rule inside the one layer, so a host's
  own stylesheet always wins; every variable it reads defined; every text it paints
  readable — an audited pair of basaku's, and 4.5 by a WCAG written in this test, in each
  of the nineteen palettes, light and dark — and every control's edge visible. Then the
  plugin, through a real web-base handler: linked in order, served byte for byte."
  (:require [dev.arkaitz.uikit-base.oracle :as o]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [dev.arkaitz.uikit-base :as ui]
            [dev.arkaitz.uikit-base.audit :as audit]
            [dev.arkaitz.uikit-base.corpus :as corpus]
            [dev.arkaitz.uikit-base.brand :as brand]
            [dev.arkaitz.uikit-base.web :as web]
            [dev.arkaitz.web-base :as wb]
            [dev.arkaitz.web-base.response :as response]
            [dev.arkaitz.web-base.security :as security]
            [dev.arkaitz.web-base.shell :as shell]
            [ring.mock.request :as mock])
  (:import [java.util Arrays]))

(def ^:private kit (slurp (io/resource "dev/arkaitz/uikit_base/public/kit.css")))
(def ^:private css (str/replace kit #"(?s)/\*.*?\*/" ""))
(def ^:private utilities-file (slurp (io/resource "dev/arkaitz/uikit_base/public/ui-utilities.css")))
(def ^:private utilities-css (str/replace utilities-file #"(?s)/\*.*?\*/" ""))
(def ^:private both
  "The two stylesheets in the order the plugin links them: the kit, then its utilities."
  (str css "\n" utilities-css))
;; A pair basaku lists twice (a status fill and its ink at AA, and again at AAA) is held to the
;; stricter rule, whatever the order of the list.
(def ^:private port-audited
  (reduce (fn [m [bg fg rule]] (update m [bg fg] #(if (= :aaa %) % rule))) {} audit/pairs))
(def ^:private corpus-themes (delay (concat (seq @corpus/themes) @corpus/option-themes)))
(def ^:private palette (set (keys (brand/theme {:primary "#2563eb"}))))
(def ^:private scale-names
  "Every scale the generated file publishes — spacing, radius, type, shadows, motion — by
  its name without `--ui-`, as the kit's own default colours file holds them."
  (set (remove palette (map (comp keyword second) (re-seq #"--ui-([a-z0-9-]+)\s*:" (slurp (io/resource "dev/arkaitz/uikit_base/public/ui-colors.css")))))))

(defn- comma-items
  "`v` cut at its commas outside any parentheses: a selector list, as `:is(a, b)` is one
  selector to a browser; a background's layers, a gradient's arguments."
  [v]
  (let [[out cur] (reduce (fn [[out cur depth] c]
                            (cond (and (= c \,) (zero? depth)) [(conj out (str cur)) (StringBuilder.) depth]
                                  :else (do (.append ^StringBuilder cur c)
                                            [out cur (case c \( (inc depth) \) (dec depth) depth)])))
                          [[] (StringBuilder.) 0] v)]
    (mapv str/trim (conj out (str cur)))))

(defn- top-level
  "The top-level items of a stylesheet: each block's prelude, each statement's text."
  [text]
  (loop [i 0 depth 0 start 0 items []]
    (if (= i (count text))
      {:items items :depth depth :rest (subs text start)}
      (let [ch (.charAt ^String text i)]
        (cond (and (= ch \{) (zero? depth)) (recur (inc i) 1 start (conj items (str/trim (subs text start i))))
              (= ch \{) (recur (inc i) (inc depth) start items)
              (and (= ch \}) (= depth 1)) (recur (inc i) 0 (inc i) items)
              (= ch \}) (recur (inc i) (dec depth) start items)
              (and (= ch \;) (zero? depth)) (recur (inc i) 0 (inc i) (conj items (str/trim (subs text start i))))
              :else (recur (inc i) depth start items))))))

(defn- parse-css
  "The stylesheet as its rules, in order: each `{:selectors :decls :index :layer :conditions}`,
  `:layer` the path of named layers it sits in (`[\"uikit\" \"components\"]`), `:conditions`
  the preludes of the `@media` and `@starting-style` blocks around it, and the order the
  layers were named in, per parent, as `:layer-order`. A `@keyframes` block is no rule: its
  name is kept, in `:keyframes`, and its steps are not read as selectors. A rule nested in
  a rule is refused: the regex this replaces read one as a selector."
  [text]
  (let [order (atom {}) out (atom []) frames (atom #{})
        note1 (fn [parent nm] (swap! order update parent #(if (some #{nm} %) % (conj (or % []) nm))))
        ;; A dotted name, `uikit.utilities`, is the sub-layer `utilities` of `uikit`: each
        ;; of its parts is named under the ones before it.
        parts (fn [nm] (str/split (str/trim nm) #"\."))
        note! (fn [parent nm] (reduce (fn [p part] (note1 p part) (conj p part)) parent (parts nm)))]
    (letfn [(block-end [t from]
              (loop [i from depth 1]
                (let [c (.charAt ^String t i)]
                  (cond (= c \{) (recur (inc i) (inc depth))
                        (= c \}) (if (= 1 depth) i (recur (inc i) (dec depth)))
                        :else (recur (inc i) depth)))))
            (walk [t layer conds]
              (loop [t (str/trim t)]
                (when (seq t)
                  (let [brace (str/index-of t "{") semi (str/index-of t ";")]
                    (if (and semi (or (nil? brace) (< semi brace)))
                      (let [stmt (str/trim (subs t 0 semi))]
                        (when-let [[_ names] (re-matches #"@layer\s+(.+)" stmt)]
                          (doseq [n (str/split names #"\s*,\s*")] (note! layer n)))
                        (recur (str/trim (subs t (inc semi)))))
                      (let [prelude (str/trim (subs t 0 brace)) end (block-end t (inc brace))
                            body (subs t (inc brace) end) rest (str/trim (subs t (inc end)))]
                        (cond
                          (str/starts-with? prelude "@layer")
                          (let [nm (str/trim (subs prelude 6))] (walk body (note! layer nm) conds))
                          (or (str/starts-with? prelude "@media") (str/starts-with? prelude "@starting-style"))
                          (walk body layer (conj conds prelude))
                          (str/starts-with? prelude "@keyframes")
                          (swap! frames conj (str/trim (subs prelude 10)))
                          (str/includes? body "{")
                          (throw (ex-info "kit.css: a rule nested in a rule" {:selector prelude}))
                          :else
                          (swap! out conj {:selectors (comma-items prelude)
                                           :decls (into {} (for [d (str/split body #";") :let [[k v] (str/split d #":" 2)] :when v] [(str/trim k) (str/trim v)]))
                                           :layer layer :conditions conds}))
                        (recur rest)))))))]
      (walk text [] [])
      {:rules (vec (map-indexed #(assoc %2 :index %1) @out)) :layer-order @order :keyframes @frames})))

(def ^:private parsed (parse-css both))
(def ^:private kit-parsed (parse-css css))
(def ^:private utilities-parsed (parse-css utilities-css))

(defn- rank-key
  "Where a rule's layer stands in the cascade, compared element by element: a later-named
  sub-layer wins over an earlier one, and a rule directly in a layer (its missing depths
  read as the highest rank) wins over every one of that layer's sub-layers."
  [order layer]
  (let [r (vec (for [i (range 1 (inc (count layer)))]
                 (.indexOf ^java.util.List (get order (subvec layer 0 (dec i)) []) (nth layer (dec i)))))]
    (vec (concat r (repeat (- 4 (count r)) Integer/MAX_VALUE)))))

(defn- leaf-rules
  "Every rule as [selectors decls index layer conditions]."
  []
  (mapv (juxt :selectors :decls :index :layer :conditions) (:rules parsed)))

(def ^:private environments
  "Where the kit is read: six widths, both schemes, either motion preference."
  (for [w [360 640 768 1024 1280 1536] scheme [:light :dark] motion [:no-preference :reduce]]
    {:width w :scheme scheme :motion motion}))

(defn- holds?
  "Whether one media condition holds in `env`; an unknown one is refused, so a new query is
  modelled before it is trusted."
  [prelude env]
  (cond
    (str/starts-with? prelude "@starting-style") false
    ;; Every environment here is a screen: what is only for paper never holds in one.
    (= "@media print" (str/trim prelude)) false
    :else
    (let [q (str/trim (str/replace prelude #"^@media" ""))]
      (every? (fn [part]
                (let [part (str/trim part)]
                  ;; Widths in em only, as the kit writes them: a media query's em is the
                  ;; browser's default font size, 16px in every environment here. A query
                  ;; in px or rem is not the kit's, and the model refuses it by name.
                  (if-let [[_ f n] (or (re-matches #"\((min|max)-width:\s*([\d.]+)em\)" part)
                                       (when-let [[_ n] (re-matches #"\(width\s*<\s*([\d.]+)em\)" part)] [nil "lt" n]))]
                    (let [px (* (Double/parseDouble n) 16)]
                      (case f "min" (>= (:width env) px) "max" (<= (:width env) px) "lt" (< (:width env) px)))
                    (if-let [[_ f v] (re-matches #"\((prefers-color-scheme|prefers-reduced-motion):\s*([a-z-]+)\)" part)]
                      (= v (name (if (= f "prefers-color-scheme") (:scheme env) (:motion env))))
                      ;; No environment of the sweep forces its colours, so the kit's palette is
                      ;; what is read; a test that asks for forced colours names :forced :active.
                      (if-let [[_ v] (re-matches #"\(forced-colors:\s*(active|none)\)" part)]
                        (= v (name (:forced env :none)))
                        (throw (ex-info "kit_test: a media condition the model does not know" {:condition part})))))))
              (str/split q #"\s+and\s+")))))

(defn- in-env
  "The rules that apply in `env`."
  [rules env]
  (filterv (fn [[_ _ _ _ conds]] (every? #(holds? % env) conds)) rules))

(defn- palette-var
  "The palette token a value reads, skipping the kit's own scales (`outline: var(--ui-ring)
  solid var(--ui-focus-ring)` reads two)."
  [v]
  (some #(palette (keyword (second %))) (re-seq #"var\(--ui-([a-z-]+)\)" (str v))))

(deftest every-rule-sits-in-a-sub-layer-the-kit-names
  ;; A rule directly in `uikit` would beat base, components and utilities alike, so a
  ;; utility would lose to it whatever the layers say.
  (is (= ["base" "components" "utilities"] (get (:layer-order parsed) ["uikit"])) "the order the sub-layers are named in")
  (is (= ["base" "components" "utilities"] (get (:layer-order utilities-parsed) ["uikit"]))
      "the utilities file names the same order itself, so it cannot reorder them if linked alone")
  (is (< 100 (count (:rules kit-parsed))) "witness: the kit's rules were read")
  (is (< 100 (count (:rules utilities-parsed))) "witness: the utilities' rules were read")
  (is (= (+ (count (:rules kit-parsed)) (count (:rules utilities-parsed))) (count (:rules parsed))) "witness: the two read as one")
  (is (= [] (for [{:keys [layer selectors]} (:rules parsed) :when (not= 2 (count layer))] [layer selectors]))
      "each in exactly one of them")
  (is (= #{["uikit" "components"]} (set (map :layer (:rules kit-parsed))))
      "what the kit draws in components; base holds nothing yet, the scales living with the colours")
  (is (= #{["uikit" "utilities"]} (set (map :layer (:rules utilities-parsed))))
      "and every utility in utilities"))

(declare cascaded specificity implied)

(declare ^:private top-level-split)

(deftest the-tests-model-of-the-cascade-knows-layers-media-and-specificity
  ;; The model every other test here stands on, checked against stylesheets whose cascade
  ;; is known: if it mis-ranked layers or ignored a query, those tests would audit the
  ;; wrong winner and stay green.
  (let [p (parse-css "@layer k { @layer base, components, utilities; @layer utilities { .x { color: u; } } @layer components { .w .x { color: c; } } .d .e { color: d; } @layer base { .d .e { color: b; } } .m { color: narrow; } @media (min-width: 48em) and (prefers-color-scheme: dark) { .m { color: wide; } } }")
        rules (mapv (juxt :selectors :decls :index :layer :conditions) (:rules p))
        win (fn [env sel] (cascaded (:layer-order p) (in-env rules env) sel ["color"]))]
    (is (= {["k"] ["base" "components" "utilities"]} (dissoc (:layer-order p) []))
        "witness: the sub-layers in the order they were named")
    (is (= "u" (win {:width 360 :scheme :light :motion :reduce} ".w .x"))
        "a later sub-layer wins over a more specific rule of an earlier one")
    (is (= "d" (win {:width 360 :scheme :light :motion :reduce} ".d .e"))
        "a rule directly in a layer wins over that layer's sub-layers")
    (is (= ["k" "base"] (:layer (first (:rules (parse-css "@layer k.base { .a { color: x; } }")))))
        "a dotted layer name is the sub-layer it names")
    (is (= {[] ["k"] ["k"] ["base" "components"]} (:layer-order (parse-css "@layer k.base, k.components;")))
        "and a dotted statement names each part under the ones before it")
    (is (= ["wide" "narrow" "narrow"] (mapv #(win % ".m") [{:width 768 :scheme :dark :motion :reduce} {:width 767 :scheme :dark :motion :reduce} {:width 1024 :scheme :light :motion :reduce}]))
        "a query applies where it holds and nowhere else, its conditions all at once"))
  (is (= #{".ui-btn--outline-primary:hover" ".ui-btn:hover" ".ui-btn--outline-primary" ".ui-btn"} (set (implied ".ui-btn--outline-primary:hover")))
      "a modifier of more than one word implies its base, as a one-word modifier does")
  (is (= [[0 0 0] [0 1 0] [0 2 0] [0 1 1]] (mapv specificity [":where(.a, .b)" ":is(.a, a)" ".x:has(.a)" "a:not(.b)"]))
      "where counts nothing; is, has and not their most specific argument")
  (is (= [0 2 2] (specificity ".t > tbody > tr:nth-child(odd) > *")) "a pseudo-class's argument is no element, and * counts nothing")
  (is (= [[0 2 0] [0 3 0]] (mapv specificity [".x:not(:is(.a, .b), :disabled)" ".x:not(:is(.a, .b.c), :disabled)"]))
      "a list nested in a :not counts as one argument, its most specific")
  (is (= ["a" " :is(b, c)" " d"] (top-level-split "a, :is(b, c), d")) "a selector list is cut at its own commas only")
  (is (= {:rules [".a"] :keyframes #{"spin"}}
         (let [p (parse-css "@layer k { @keyframes spin { from { opacity: 0; } to { opacity: 1; } } .a { animation: spin 1s; } }")]
           {:rules (mapcat :selectors (:rules p)) :keyframes (:keyframes p)}))
      "a keyframes block is a name, never rules named from and to")
  (is (= "kit.css: a rule nested in a rule" (try (parse-css ".a { color: x; .b { color: y; } }") nil (catch clojure.lang.ExceptionInfo e (ex-message e)))))
  (is (= "kit_test: a media condition the model does not know" (try (holds? "@media (hover: hover)" (first environments)) nil (catch clojure.lang.ExceptionInfo e (ex-message e)))))
  (is (= [] (filter #(holds? "@media print" %) environments)) "print holds in no screen")
  (is (= [false true true] (mapv #(holds? "@media (min-width:80em)" {:width %}) [1024 1280 1536])) "a breakpoint written without a space")
  (is (= [[false true] [true false]] [(mapv #(holds? "@media (min-width:48em)" {:width %}) [767 768])
                                      (mapv #(holds? "@media (max-width: 40em)" {:width %}) [640 641])])
      "an em is sixteen px of viewport, the default the environments assume, both edges inclusive")
  (is (= [true false] (mapv #(holds? "@media (width < 40em)" {:width %}) [639 640])) "below a breakpoint is strictly below: its own width is not")
  (is (= [{:condition "(min-width: 768px)"} {:condition "(max-width: 40rem)"}]
         (for [q ["@media (min-width: 768px)" "@media (max-width: 40rem)"]]
           (try (holds? q (first environments)) nil (catch clojure.lang.ExceptionInfo e (ex-data e)))))
      "a width in px or rem is not the kit's: the model refuses it, naming it")
  (is (= 24 (count environments)) "witness: six widths, two schemes, two motions"))

(deftest every-rule-sits-in-the-one-layer-and-nothing-is-important
  (let [{:keys [items depth rest]} (top-level css)]
    (is (= ["@layer uikit"] items) "one top-level item: the layer")
    (is (and (zero? depth) (str/blank? rest)) "balanced, nothing after it")
    (is (not (str/includes? css "!important")) "nothing forced: a layered !important would beat the host's")
    (is (< 40 (count (leaf-rules))) (str "witness: the rules were parsed (" (count (leaf-rules)) ")"))))

(deftest every-utility-sits-in-its-layer-and-nothing-is-important
  (let [{:keys [items depth rest]} (top-level utilities-css)]
    (is (= ["@layer uikit.base, uikit.components, uikit.utilities" "@layer uikit.utilities"] items)
        "the layers' order, then one block: the utilities' layer")
    (is (and (zero? depth) (str/blank? rest)) "balanced, nothing after it")
    (is (not (str/includes? utilities-css "!important")) "nothing forced: a utility wins by its layer")))

(def ^:private host-knobs
  "The kit's own properties, each a host's to change in its own sheet, named one by one with
  its reason, each a quoted string, which carries no colour (user decision 2026-11-27, N5f)."
  {"--ui-crumbs-divider" "the mark between two crumbs, Bootstrap's --bs-breadcrumb-divider"})

(deftest every-variable-the-kit-reads-exists
  (let [read     (set (map (comp keyword second) (re-seq #"var\(--ui-([a-z0-9-]+)" both)))
        declared scale-names]
    (is (= 73 (count palette)) "witness: the palette's 73 tokens, basaku's 72 and :surface-active")
    (is (< 30 (count read)) "witness: the references were found")
    (is (= 70 (count declared)) "witness: the seventy scales basaku writes, a count measured once")
    (is (= [] (remove (some-fn palette declared #(host-knobs (str "--ui-" (name %)))) read))
        "every variable read is the palette's, a scale the generated file publishes, or a named host knob")
    (is (= [] (filter palette declared)) "no scale shadows a palette token")))

(def ^:private compound-re #"[^\s>+~]+")
(def ^:private state-re #"(::?[a-z-]+(\([^)]*\))?|\[[^\]]*\])")

(defn- top-level-split
  "`s` cut at its commas outside any parentheses: a selector list's selectors, where
  `:is(.a, .b), :disabled` is two."
  [s]
  (loop [cs (seq s) depth 0 cur [] out []]
    (if-let [ch (first cs)]
      (cond (and (= ch \,) (zero? depth)) (recur (rest cs) depth [] (conj out (apply str cur)))
            (= ch \() (recur (rest cs) (inc depth) (conj cur ch) out)
            (= ch \)) (recur (rest cs) (max 0 (dec depth)) (conj cur ch) out)
            :else (recur (rest cs) depth (conj cur ch) out))
      (conj out (apply str cur)))))

(defn- specificity
  "A selector's specificity, [ids classes elements]: a class, an attribute and a
  pseudo-class are one class each, a type or a pseudo-element one element; `:where(…)`
  counts nothing, and `:is(…)`, `:not(…)` and `:has(…)` count their most specific
  argument."
  [sel]
  (let [m (re-matcher #":(is|where|not|has)\(" sel)]
    (if (.find m)
      (let [start (.start m) open (dec (.end m))
            close (loop [i (inc open) d 1] (let [c (.charAt ^String sel i)] (cond (= c \() (recur (inc i) (inc d)) (= c \)) (if (= d 1) i (recur (inc i) (dec d))) :else (recur (inc i) d))))
            inner (subs sel (inc open) close)
            outer (str (subs sel 0 start) (subs sel (inc close)))
            arg (if (= "where" (.group m 1)) [0 0 0] (last (sort (map #(specificity (str/trim %)) (top-level-split inner)))))]
        (mapv + (specificity outer) arg))
      [(count (re-seq #"#[\w-]+" sel))
       (count (re-seq #"\.[\w-]+|\[[^\]]*\]|(?<!:):[a-z-]+" sel))
       ;; Past :is, :where, :not and :has, a parenthesis holds no selector — `:nth-child(odd)`
       ;; — so what follows one is no element.
       (+ (count (re-seq #"(?:^|[\s>+~])[a-z][a-z0-9]*" sel)) (count (re-seq #"::[a-z-]+" sel)))])))

(defn- implied
  "Every compound an element matching `compound` also matches among the kit's rules: its
  modifier implies its base (`.ui-btn--primary` is a `.ui-btn`), and each subset of its
  states (`:hover`, `[aria-invalid]`) applies with or without the others. A
  pseudo-element stays: it is another box."
  [compound]
  (let [pe     (re-find #"::[a-z-]+$" compound)
        c      (if pe (subs compound 0 (- (count compound) (count pe))) compound)
        core   (str/replace c #"(:[a-z-]+(\([^)]*\))?|\[[^\]]*\])+$" "")
        states (map first (re-seq state-re (subs c (count core))))
        subsets (reduce (fn [acc st] (concat acc (map #(conj % st) acc))) [[]] states)]
    (distinct (for [k (distinct [core (str/replace core #"--[a-z][a-z-]*$" "")]) st subsets] (str k (apply str st) pe)))))

(defn- selectors-implied
  "Every selector an element matching `sel` also matches: the product of each compound's
  implications, the combinators kept, and the same with any leading ancestors dropped —
  what matches `.w .x` matches `.x` too, which is how a utility meets a component's rule."
  [sel]
  (let [parts  (vec (re-seq #"[^\s>+~]+|\s*[>+~]\s*|\s+" (str/trim sel)))
        starts (cons 0 (keep-indexed (fn [i p] (when (re-matches #"\s*[>+~]?\s*" p) (inc i))) parts))]
    (distinct
      (for [st starts
            implied-sel (map str/join (reduce (fn [acc part] (for [a acc x (if (re-matches compound-re part) (implied part) [part])] (conj a x)))
                                              [[]] (subvec parts st)))]
        implied-sel))))

(defn- cascaded
  "The value the cascade gives `sel` for the first of `props` any rule sets: among the
  rules that apply to it, the one of the highest layer, then of highest specificity, then
  the last. Nil when none sets it. `order` is the layers' naming order, the kit's unless
  given."
  ([rules sel props] (cascaded (:layer-order parsed) rules sel props))
  ([order rules sel props]
  (let [applies (set (selectors-implied sel))]
    (some-> (last (sort-by (fn [[s i _ layer]] [(rank-key order layer) (specificity s) i])
                           (for [[sels decls i layer] rules s sels :when (applies s) p props :when (contains? decls p)] [s i (get decls p) layer])))
            (nth 2)))))

(defn- resolved
  "The palette token the cascade gives `sel` for one of `props`. With none, a
  pseudo-element takes its element's, and a descendant its ancestor's: the colour it
  inherits, the background that shows through."
  [rules sel props]
  (let [winner (cascaded rules sel props)]
    (cond winner (palette-var winner)
          (re-find #"::[a-z-]+$" sel) (resolved rules (str/replace sel #"::[a-z-]+$" "") props)
          (re-find #"[\s>+~]" (str/trim sel)) (resolved rules (str/trim (str/replace (str/trim sel) #"\s*[>+~]?\s*[^\s>+~]+$" "")) props))))

(defn- on-element
  "The value the cascade gives `prop` on one element, among `rules` (one environment's):
  of the rules that reach it by one of the three shapes the utilities write — `.c` for a
  class of its own, `.p>*` for a class of its parent's, `.c:has(>.d)` for its own class
  over a child's — the one of the highest layer, then specificity, then the last. Nil when
  none sets it."
  [rules {:keys [classes parent children]} prop]
  (let [reaches? (fn [s] (or (when-let [[_ c] (re-matches #"\.([\w-]+)" s)] (contains? classes c))
                             (when-let [[_ p] (re-matches #"\.([\w-]+)>\*" s)] (contains? (set parent) p))
                             (when-let [[_ c d] (re-matches #"\.([\w-]+):has\(>\.([\w-]+)\)" s)] (and (contains? classes c) (contains? (set children) d)))))]
    (some-> (last (sort-by (fn [[s i _ layer]] [(rank-key (:layer-order parsed) layer) (specificity s) i])
                           (for [[sels decls i layer] rules s sels :when (reaches? s) :when (contains? decls prop)] [s i (get decls prop) layer])))
            (nth 2))))

(def ^:private breakpoint-px
  "basaku's breakpoints, by the user's decision for 0.6.0 — a named deviation from
  Bootstrap's 576/768/992/1200/1400."
  [["sm" 640] ["md" 768] ["lg" 1024] ["xl" 1280] ["xxl" 1536]])

(def ^:private tiers "The unconditioned tier, then one per breakpoint." (cons [nil 0] breakpoint-px))

(def ^:private spacing-steps
  "A step's scale: 0..5 read the kit's spacing, so a brand's density scales them."
  {0 "0" 1 "var(--ui-spacing-xs)" 2 "var(--ui-spacing-sm)" 3 "var(--ui-spacing-md)" 4 "var(--ui-spacing-lg)" 5 "var(--ui-spacing-xl)"})

(defn- cls [prefix bp v] (str "ui-" prefix (when bp (str "-" bp)) (when (some? v) (str "-" v))))

(def ^:private env-rules (delay (into {} (for [env environments] [env (in-env (leaf-rules) env)]))))

(defn- misses
  "Every case `[env tier value]` whose observed value is not the expected one, and how many
  cases were checked: `f` answers `[expected observed]` for one."
  [values f]
  (let [cases (for [env environments [bp px] tiers v values] [env bp px v])]
    {:checked (count cases)
     :misses  (vec (for [[env bp px v] cases :let [[want got] (f (@env-rules env) env bp px v)] :when (not= want got)]
                     [(:width env) bp v :want want :got got]))}))

(def ^:private width-query
  "A width query the kit writes: a breakpoint's min or max in whole em, or strictly below one."
  #"\((?:(min|max)-width:\s*(\d+)em|width\s*<\s*(\d+)em)\)")

(deftest the-breakpoints-are-basakus-own
  ;; Every width query, read from the parsed conditions whatever its unit, so one left in px
  ;; or rem is an offender rather than a query a unit-bound regex never sees.
  (let [colors   (str/replace (slurp (io/resource "dev/arkaitz/uikit_base/public/ui-colors.css")) #"(?s)/\*.*?\*/" "")
        parts    (fn [p] (for [{:keys [conditions]} (:rules p) c conditions
                               part (str/split (str/trim (str/replace c #"^@media" "")) #"\s+and\s+") :when (str/includes? part "width")]
                           (str/trim part)))
        read     (fn [p] (let [ps (distinct (parts p))]
                           {:offenders (vec (remove #(re-matches width-query %) ps))
                            :widths    (set (keep #(when-let [[_ f n g] (re-matches width-query %)] (if f [f (Long/parseLong n)] ["below" (Long/parseLong g)])) ps))}))
        preludes (fn [text] (count (re-seq #"@media[^{]*(-width|\(width)" text)))]
    (is (= [17 5 6] (mapv preludes [css utilities-css colors])) "witness: the width queries each file holds, counted in its text — the kit's 4, then N2's responsive offcanvas at sm, md and lg, 3, then N4's dialog full screen below sm, md and lg, 3, then N5d's list group in a row from sm, md and lg, 3, then N5e's card in a row from sm, md and lg, 3; then A2's sticky menu in web-base's aside from 48em, 1")
    (is (= {:offenders [] :widths #{["min" 40] ["min" 48] ["min" 64] ["max" 40] ["below" 40] ["below" 48] ["below" 64]}} (read kit-parsed))
        "the kit's own queries: its navbar's three, the page head's and a dialog's three below a breakpoint, all in whole em")
    (is (= {:offenders [] :widths #{["min" 40] ["min" 48] ["min" 64] ["min" 80] ["min" 96]}} (read utilities-parsed))
        "every query of the utilities is one of the five, in whole em")
    (is (= {:offenders [] :widths #{["min" 40] ["min" 64]}} (read (parse-css colors)))
        "the scales grow at two of them, in em too")
    (is (= (map #(* 16 %) [40 48 64 80 96]) (map second breakpoint-px))
        "basaku's breakpoints, at the default sixteen px to an em")
    (is (= (set (map :width environments)) (conj (set (map second breakpoint-px)) 360))
        "and the model reads the page at each, and on a phone below them")))

(deftest a-span-holds-from-its-breakpoint-up-and-a-full-row-below
  (let [{:keys [checked misses]} (misses (range 1 13) (fn [rules env bp px n]
                                                         [(if (>= (:width env) px) (str "span " n) "span 12")
                                                          (on-element rules {:classes #{(cls "col" bp n)} :parent ["ui-layout"]} "grid-column-end")]))]
    (is (= 1728 checked) "witness: 24 environments, six tiers, twelve spans")
    (is (= [] misses) "ui-col-[bp-]n spans n tracks of twelve from its breakpoint, the whole row below it")))

(deftest an-offset-holds-from-its-breakpoint-up-and-keeps-the-span-beside-it
  (let [{:keys [checked misses]} (misses (range 0 12) (fn [rules env bp px n]
                                                         (if (and (nil? bp) (zero? n))
                                                           [nil (on-element rules {:classes #{"ui-offset-0"} :parent ["ui-layout"]} "grid-column-start")]
                                                           [(when (>= (:width env) px) (if (zero? n) "auto" (str (inc n))))
                                                            (on-element rules {:classes #{(cls "offset" bp n)} :parent ["ui-layout"]} "grid-column-start")])))]
    (is (= 1728 checked) "witness: 24 environments, six tiers, twelve offsets")
    (is (= [] misses) "ui-offset-[bp-]n starts after n tracks from its breakpoint; there is no unconditioned offset-0, as in Bootstrap"))
  (doseq [[env rules] @env-rules :let [el {:classes #{"ui-col-md-6" "ui-offset-2"} :parent ["ui-layout"]}]]
    (is (= [(if (>= (:width env) 768) "span 6" "span 12") "3"] [(on-element rules el "grid-column-end") (on-element rules el "grid-column-start")])
        (str "a span from md and an offset from below it hold together " (:width env)))))

(deftest a-container-is-as-wide-as-its-tier-allows
  (let [want (fn [w tier] (some (fn [[i [_ px]]] (when (and (>= i tier) (>= w px)) (str (quot px 16) "rem"))) (reverse (map-indexed vector breakpoint-px))))
        {:keys [checked misses]} (misses [nil] (fn [rules env bp _ _]
                                                 (let [c (if bp (cls "container" bp nil) "ui-container")
                                                       tier (if bp (.indexOf ^java.util.List (mapv first breakpoint-px) bp) 0)]
                                                   [[(want (:width env) tier) "100%"]
                                                    [(on-element rules {:classes #{c}} "max-width") (on-element rules {:classes #{c}} "width")]])))]
    (is (= 144 checked) "witness: 24 environments, the plain container and five tiers")
    (is (= "96rem" (want 1536 0)) "witness: the test's own reading of a tier, in rem so it stays the breakpoint's width at any default font size")
    (is (= [] misses) "full width below its tier, then no wider than the largest breakpoint reached")
    (doseq [[env rules] @env-rules]
      (is (= [nil "100%"] [(on-element rules {:classes #{"ui-container-fluid"}} "max-width") (on-element rules {:classes #{"ui-container-fluid"}} "width")])
          (str "the fluid one is never bounded " (:width env))))))

(deftest layout-columns-divide-the-layout-from-their-breakpoint-up
  (let [twelve "repeat(12,minmax(0,1fr))"
        {:keys [checked misses]} (misses (range 1 7) (fn [rules env bp px n]
                                                        (let [layout ["ui-layout" (cls "layout-cols" bp n)] on? (>= (:width env) px)]
                                                          [[(if on? (str "repeat(" n ",minmax(0,1fr))") twelve) (if on? "span 1" "span 12")]
                                                           [(on-element rules {:classes (set layout)} "grid-template-columns")
                                                            (on-element rules {:classes #{"x"} :parent layout} "grid-column-end")]])))]
    (is (= 864 checked) "witness: 24 environments, six tiers, six counts")
    (is (= [] misses) "n equal tracks, a child in each, from the breakpoint; twelve and a full row below"))
  (let [{:keys [misses]} (misses ["auto"] (fn [rules env bp px _]
                                            (let [layout ["ui-layout" (cls "layout-cols" bp "auto")] on? (>= (:width env) px)]
                                              [[(if on? "flex" "grid") (when on? "0 0 auto")]
                                               [(on-element rules {:classes (set layout)} "display") (on-element rules {:classes #{"x"} :parent layout} "flex")]])))]
    (is (= [] misses) "auto: a wrapping line of content-sized children, from the breakpoint"))
  (doseq [[env rules] @env-rules]
    (is (= (if (>= (:width env) 768) "grid" "flex") (on-element rules {:classes #{"ui-layout" "ui-layout-cols-auto" "ui-layout-cols-md-3"}} "display"))
        (str "a count from md makes a grid again of a layout auto below it " (:width env)))))

(deftest shared-and-content-sized-columns-turn-their-layout-into-a-line
  (doseq [[kind flex] [[nil "1 0 0"] ["auto" "0 0 auto"]]]
    (let [{:keys [misses]} (misses [kind] (fn [rules env bp px k]
                                            (let [c (cls "col" bp k) on? (>= (:width env) px)]
                                              [[(if on? "flex" "grid") (if on? "wrap" nil) (when on? flex)]
                                               [(on-element rules {:classes #{"ui-layout"} :children #{c}} "display")
                                                (on-element rules {:classes #{"ui-layout"} :children #{c}} "flex-wrap")
                                                (on-element rules {:classes #{c} :parent ["ui-layout"]} "flex")]])))]
      (is (= [] misses) (str "ui-col" (when kind "-auto") ": from its breakpoint the layout wraps a line, the column " flex))))
  (doseq [[env rules] @env-rules]
    (is (= "grid" (on-element rules {:classes #{"ui-layout"} :children #{"ui-col-6"}} "display")) "witness: a span leaves the layout a grid")))

(deftest a-gutter-is-the-layouts-gap-on-the-axes-it-names
  (let [default ["var(--ui-spacing-lg)" "0"]]
    (doseq [[prefix axes] [["g" [true true]] ["gx" [true false]] ["gy" [false true]]]]
      (let [{:keys [checked misses]} (misses (range 6) (fn [rules env bp px n]
                                                          (let [on? (>= (:width env) px) el {:classes #{"ui-layout" (cls prefix bp n)}}]
                                                            [(mapv (fn [axis d] (if (and on? axis) (spacing-steps n) d)) axes default)
                                                             [(on-element rules el "column-gap") (on-element rules el "row-gap")]])))]
        (is (= 864 checked) (str "witness: " prefix " across 24 environments, six tiers, six steps"))
        (is (= [] misses) (str "ui-" prefix "-[bp-]n: the kit's spacing step on " ({[true true] "both axes" [true false] "columns" [false true] "rows"} axes)
                               ", Bootstrap's 1.5rem columns and no rows otherwise"))))))

(deftest order-places-an-item-from-its-breakpoint-up
  (let [values (into {"first" "-1" "last" "6"} (for [n (range 6)] [(str n) (str n)]))
        {:keys [checked misses]} (misses (keys values) (fn [rules env bp px v]
                                                          [(when (>= (:width env) px) (values v)) (on-element rules {:classes #{(cls "order" bp v)}} "order")]))]
    (is (= 1152 checked) "witness: 24 environments, six tiers, eight places")
    (is (= [] misses) "first, 0..5 and last, from the breakpoint")))

(def ^:private backgrounds ["background" "background-color"])

(def ^:private backdrops
  "What dims the page behind the top layer: a `::backdrop` has no content, so it paints no
  text and marks nothing on a track. Named one by one, so a new one is decided."
  #{".ui-dialog::backdrop"})

(defn- disabled-selector?
  "Whether `s` selects a control that cannot be used: `:disabled` or `aria-disabled` outside
  a `:not()`, which names what a rule leaves alone (`:hover:not(:disabled)` is the hover of
  an enabled one)."
  [s]
  (let [bare (loop [t s] (if-let [i (str/index-of t ":not(")]
                           (let [close (loop [j (+ i 5) d 1] (cond (>= j (count t)) (count t)
                                                                   (= \( (.charAt ^String t j)) (recur (inc j) (inc d))
                                                                   (= \) (.charAt ^String t j)) (if (= d 1) (inc j) (recur (inc j) (dec d)))
                                                                   :else (recur (inc j) d)))]
                             (recur (str (subs t 0 i) (subs t close))))
                           t))]
    (boolean (or (str/includes? bare ":disabled") (str/includes? bare "aria-disabled")))))

(deftest the-disabled-predicate-reads-a-not-as-what-a-rule-leaves-alone
  (is (= [true true true false false]
         (mapv disabled-selector? [".ui-btn:disabled" ".ui-btn[aria-disabled=\"true\"]" ".ui-toast--filled .ui-close:disabled"
                                   ".ui-toast__close:hover:not(:disabled)" ".ui-btn:hover"])))
  (is (= [false true] (mapv disabled-selector? [".x:not(:is(.a, .b), :disabled)" ".x:not(:is(.a)):disabled"]))
      "a :not's argument is read whole, parentheses and all"))

(deftest every-text-the-kit-paints-is-an-audited-pair-and-reads-at-its-rule
  ;; The port's audit, basaku's pairs as raised and added (audit.clj), measured over the
  ;; corpus's 291 palettes: an AA pair at 4.5, an AAA one at 7, a disabled one under 4.5.
  (let [pairs  (distinct (for [env environments :let [rules (in-env (leaf-rules) env)] [sels decls] rules s sels
                               :when (some #(contains? decls %) (cons "color" backgrounds))
                               :when (not (backdrops s))
                               :let [fg (resolved rules s ["color"]) bg (resolved rules s backgrounds)]
                               :when fg
                               bg (if bg [bg] [:background :surface :surface-alt])]
                           [s bg fg]))
        disabled? (fn [[s]] (disabled-selector? s))]
    (is (= backdrops (set (for [[sels decls] (leaf-rules) s sels :when (backdrops s) :when (palette-var (get decls "background-color"))] s)))
        "every backdrop named is still drawn, on a palette token")
    (is (= [0 2 1] (specificity ".ui-pager a:focus-visible")) "witness: the test's specificity")
    (is (= #{".ui-btn--primary:hover" ".ui-btn--primary" ".ui-btn:hover" ".ui-btn"} (set (selectors-implied ".ui-btn--primary:hover")))
        "witness: a variant's hover is also the base's hover")
    (is (= 289 (count pairs)) (str "witness: every painted pair found — the kit's 175 (0.5.0's 80; K9's six outlines in three states, the link button in three, the pressed one and the pressed one hovered, the close button in two; K10's floating label on three canvases and the input group's text; K12's stripe, hovered row, current page, current pill, the list group, its link on three canvases, hovered and current; K13's card nav on its own ground, the figure's caption and the collapse's summary on three canvases each, the accordion and its open summary; K16's dialog; K17's menu and popover, the menu's link on three canvases and hovered, the tooltip; K18's toast; K19's scrollspy link on three canvases; N1's bar, its brand and its panel, its link on three canvases and hovered; then a host's own link in the items on three canvases and hovered, and a dropdown's toggle drawn as a link and hovered; then the rail design's 24 navbar pairs in place of those 13: the bar, its brand and its panel, the quiet ink of a link and of a dropdown's toggle on the bar, both hovered and focused on the hover ground, a link current as page, true or location, and inline both hovered and focused on the bar's ground at each of three breakpoints; then the hover ground's net -12: those 12 inline ones gone, as inline the item keeps the panel's hover ground, and the three current ones on the hover ground instead of the bar's; N2's responsive offcanvas drawn in the page at three breakpoints, the page's ink on its ground, 3; N2's dropdown header in muted ink on the three canvases, 3, and its disabled item, at rest and hovered, on the audited disabled pair, 2; N3's plaintext ink on the three canvases, since it paints no ground of its own, 3; N3's refused check, its label's and a radio choice's danger ink on the three canvases, 6; N3's client message in danger ink on the three canvases, 3; N3's file button, the kit's plain button at rest, hovered and disabled, 3), then the utilities' 46: seven fills, five link and eight text inks on three canvases each, then N5b's filled toasts, 12: each kind's toast and its close on the kind's fill, and the close hovered on its hover; then N5c's 3: the primary badge on its fill, and a disabled close plain and in a filled toast on the audited disabled pair; then N5d's 3: a plain action alone in a list-group row on the row's ground, and a disabled linked item at rest and hovered on the audited disabled pair; then N5e's 6: a card's subtitle in muted ink on the three canvases, an overlaid card's band, and its subtitle and links in the band's ink; then N5f's 3: a pager's gap in muted ink on the three canvases — a count measured once: ; then A2's 16, a count measured once: a sidenav's links, summary and header at rest, hovered, focused and current; then H2's 3: a responsive offcanvas's title in the page, in muted ink on the page's ground, at three breakpoints; then U2's 22: an icon's six tones on the three canvases, 18, and a kind's icon in its family's ink on a toast, 4" (count pairs)))
    (is (= 21.0 (o/contrast "#000000" "#ffffff")) "witness: the test's WCAG")
    (doseq [[s bg fg :as p] pairs]
      (testing s
        (let [rule (port-audited [bg fg])]
          (if (disabled? p)
            (is (= :below-aa rule) "disabled is the audited below-AA pair")
            (is (#{:aa :aaa} rule) (str [bg fg] " is a pair the audit holds for text")))
          (is (= [] (take 3 (for [[who t] @corpus-themes [scheme i] [[:light 0] [:dark 1]]
                                  :let [r (o/contrast (get-in t [bg i]) (get-in t [fg i]))]
                                  :when (case rule :below-aa (>= r 4.5) :aaa (< r 7.0) (< r 4.5))]
                              [who scheme [bg fg rule] (format "%.2f" r)])))
              "it reads at its rule on every palette of the corpus"))))))

;; --- icons: AAA, decorative or not ---------------------------------------------------------

(def ^:private kind-classes ["ok" "info" "warning" "error"])
(def ^:private family-ink {"ok" :success-ink "info" :info-ink "warning" :warning-ink "error" :danger-ink})
(def ^:private family-fill {"ok" :success "info" :info "warning" :warning "error" :danger})

(def ^:private tones ["primary" "muted" "success" "info" "warning" "danger"])

(def ^:private toned
  "A tone's rule, as the sheet spells it: off inside a pressed button, whose ground is no
  canvas, so its icon keeps the button's ink there, and off inside a control that cannot be
  used, whose icon takes its words' disabled ink (user decision 2026-12-13)."
  (into {} (for [t tones] [t (str ".ui-icon--" t ":not(:where(.ui-btn:active, .ui-btn[aria-pressed=\"true\"], :disabled, [aria-disabled=\"true\"]) *)")])))

(def ^:private icon-places
  "Every place the kit draws an icon, by the component that draws it there, as the selector
  of the icon in that place: the cascade's colour for it is what it is painted in, and its
  ground what shows through. The navbar's toggle and the carousel's buttons are the kit's
  buttons and read as one; a colour rule of their own would be a new place, and
  `every-place-the-kit-draws-an-icon-is-named` says so. A control that cannot be used is
  left out on purpose: the kit draws it below AA, its icon with its words."
  {"icon"         (concat (vals toned)
                          (for [t tones s [":active" "[aria-pressed=\"true\"]"]] (str ".ui-btn" s " > .ui-icon--" t)))
   "close-button" [".ui-close > .ui-icon" ".ui-close:hover > .ui-icon"]
   "notice"       (for [k kind-classes] (str ".ui-notice--" k " > .ui-icon"))
   "alert"        (concat (for [k kind-classes] (str ".ui-notice--" k " > .ui-icon")) [".ui-close > .ui-icon" ".ui-close:hover > .ui-icon"])
   "toast"        (concat (for [k kind-classes] (str ".ui-toast--" k ":not(.ui-toast--filled) > .ui-icon"))
                          (for [k kind-classes] (str ".ui-toast--filled.ui-toast--" k " > .ui-icon"))
                          (for [k kind-classes s ["" ":hover:not(:disabled)"]] (str ".ui-toast--filled.ui-toast--" k " .ui-toast__close" s " > .ui-icon"))
                          [".ui-close > .ui-icon" ".ui-close:hover > .ui-icon"])
   "navbar"       [".ui-btn > .ui-icon" ".ui-btn:hover > .ui-icon" ".ui-btn:active > .ui-icon"]
   "carousel"     [".ui-btn--sm > .ui-icon" ".ui-btn--sm:hover > .ui-icon" ".ui-btn--sm:active > .ui-icon"]})

(deftest every-place-the-kit-draws-an-icon-is-named
  (let [src   (slurp (clojure.java.io/resource "dev/arkaitz/uikit_base.clj"))
        draws (set (for [[_ n body] (re-seq #"(?s)\n\(defn-? ([a-z-]+!?)(.*?)(?=\n\(def|\z)" src)
                         :when (re-find #"\(icon\s+[\w-]+\s" body)]
                     n))]
    (is (contains? draws "notice") "witness: the source is read, a component that draws an icon found")
    (is (= (disj (set (keys icon-places)) "icon") (disj draws "icon")) "every component that draws an icon has its places named")
    (is (= [] (for [[sels decls] (leaf-rules) s sels
                    :when (re-find #"ui-navbar__toggle|ui-carousel__(prev|next)" s)
                    :when (some #(contains? decls %) (cons "color" backgrounds))]
                s))
        "the toggle and the carousel's buttons paint no colour of their own: they are the kit's buttons")))

(deftest every-icon-the-kit-draws-reads-at-aaa-on-every-ground-it-draws-it-on
  ;; User decision 2026-12-12, "es una seña de identidad nuestra": an icon is held to 7:1, as
  ;; the kit's text is, decorative or not — never WCAG's 3:1 for non-text.
  (let [seen (distinct (for [env environments :let [rules (in-env (leaf-rules) env)]
                             place (distinct (apply concat (vals icon-places)))
                             :let [fg (resolved rules place ["color"]) bg (resolved rules place backgrounds)]
                             g (if bg [bg] [:background :surface :surface-alt :surface-hover])]
                         [place g fg]))]
    (is (= [] (filter (fn [[_ g fg]] (or (nil? g) (nil? fg))) seen)) "witness: every place resolves to an ink and a ground")
    (is (= [] (for [[place _ fg] seen :when (str/starts-with? place ".ui-btn")
                    :when (#{:link :text-muted :success-ink :info-ink :warning-ink :danger-ink} fg)]
                [place fg]))
        "a tone is off in a pressed button: its icon keeps the button's ink there")
    ;; The cascade model gives a compound only its own spelling, so a kind's rule that lost its
    ;; :not would never reach a filled toast's icon there, and would paint the ink on the fill.
    ;; Read off the sheet instead: a kind's icon colour stays off a filled toast.
    (is (= [] (for [[sels decls] (leaf-rules) s sels
                    :when (and (contains? decls "color") (re-find #"\.ui-toast--(ok|info|warning|error)\b" s)
                               (re-find #"\.ui-icon\b" s) (not (str/includes? s "ui-toast--filled")))]
                s))
        "a kind's icon colour names the filled toast it leaves out: on its fill the icon keeps the fill's ink")
    (is (= (set (for [k kind-classes] [(str ".ui-toast--" k ":not(.ui-toast--filled) > .ui-icon") :surface (family-ink k)]))
           (set (filter #(re-find #"^\.ui-toast--[a-z]+:not\(" (first %)) seen)))
        "witness: a kind's icon on a plain toast is read in its family's ink on the toast's ground")
    (is (= (set (for [k kind-classes] [(str ".ui-toast--filled.ui-toast--" k " > .ui-icon") (family-fill k) (keyword (str "on-" (name (family-fill k))))]))
           (set (filter #(re-find #"^\.ui-toast--filled\.ui-toast--[a-z]+ > " (first %)) seen)))
        "witness: on a filled toast it is read in the fill's ink on the fill")
    (is (= 64 (count seen)) (str "witness: the places and grounds read — six tones on four canvases and off in a pressed button at rest and pressed by aria (12), the close at rest and hovered, four notices, four kinds on a plain toast and four filled with their close at rest and hovered, and a button and a small one at rest, hovered and pressed, a count measured once: " (count seen)))
    (doseq [[place g fg] seen]
      (testing place
        (is (= :aaa (port-audited [g fg])) (str [g fg] " is a pair the audit holds at AAA"))
        (is (= [] (take 3 (for [[who t] @corpus-themes [scheme i] [[:light 0] [:dark 1]]
                                :let [r (o/contrast (get-in t [g i]) (get-in t [fg i]))]
                                :when (< r 7.0)]
                            [who scheme [g fg] (format "%.2f" r)])))
            "7:1 on every palette of the corpus")))))

(deftest a-plain-buttons-states-paint-the-canvas-states
  ;; User decision 2026-11-26: a plain control's hover and pressed grounds are the canvas
  ;; states (surface-hover, surface-active), a step apart (palette_test holds the steps); the
  ;; pressed one is no longer the cards' elevation tier, which in light stood lighter than the rest.
  (doseq [env environments :let [rules (in-env (leaf-rules) env)]]
    (is (= [:surface-alt :surface-hover :surface-active :surface-active]
           (map #(resolved rules % backgrounds) [".ui-btn" ".ui-btn:hover" ".ui-btn:active" ".ui-btn[aria-pressed=\"true\"]"]))
        (str "rest, hover, pressed and toggled on, " env))))

(def ^:private canvases #{:background :surface :surface-alt})

(def ^:private controls-on-a-raised-ground
  "The rules that paint a ground beyond the three canvases under a control's own text, which
  the same rule sets: what a host puts there is the control's label, never other content.
  Named one by one, so a new raised ground is decided."
  #{".ui-btn:hover" ".ui-btn:active" ".ui-btn[aria-pressed=\"true\"]" ".ui-btn[aria-pressed=\"true\"]:hover"
    ".ui-close:hover" ".ui-input:enabled::file-selector-button:hover" ".ui-dropdown__item:hover"
    ".ui-list-group__action:hover"
    ".ui-navbar .ui-navbar__items > li > a:hover" ".ui-navbar .ui-navbar__items > li > a:focus-visible"
    ".ui-navbar .ui-navbar__items > li > a[aria-current=\"page\"]" ".ui-navbar .ui-navbar__items > li > a[aria-current=\"true\"]"
    ".ui-navbar .ui-navbar__items > li > a[aria-current=\"location\"]"
    ".ui-navbar .ui-navbar__items > li > .ui-dropdown > .ui-btn:hover"
    ".ui-navbar .ui-navbar__items > li > .ui-dropdown > .ui-btn:focus-visible"
    ".ui-sidenav .ui-sidenav__link:hover" ".ui-sidenav .ui-sidenav__link:focus-visible"
    ".ui-sidenav .ui-sidenav__summary:hover" ".ui-sidenav .ui-sidenav__summary:focus-visible"
    ".ui-sidenav .ui-sidenav__link[aria-current=\"page\"]" ".ui-sidenav .ui-sidenav__link[aria-current=\"true\"]"
    ".ui-sidenav .ui-sidenav__link[aria-current=\"location\"]"})

(def ^:private content-grounds
  "The grounds beyond the three canvases the kit paints under content a host puts inside,
  where a link keeps its own ink: a hovered table row's cells. Named one by one, so a new
  one is decided (user decision 2026-11-26: the link at AAA on every ground the kit paints
  it on or under it)."
  {".ui-table--hover > tbody > tr:hover > *" :surface-hover})

(def ^:private fill-grounds
  "Every ground the kit paints beyond the canvas family: fills, edges and the inverse
  surface, each painted under an ink of its own or under no text at all. A link a host
  puts inside one is the host's to colour, as with Bootstrap's own `text-bg-*`, through
  the link utilities; so none is a link ground. Named token by token, so a new one is
  decided. A new rule on one of these tokens that holds content is named either way: with
  an ink of its own, by the painted-pair count above; with none, by `inkless-grounds`."
  #{:border :border-strong :disabled-bg :neutral :overlay :surface-inverse
    :primary :primary-hover :primary-active :primary-border
    :secondary :secondary-hover :secondary-active
    :success :success-hover :success-active :success-border
    :danger :danger-hover :danger-active :danger-border
    :info :info-hover :info-active
    :warning :warning-hover :warning-active :warning-border})

(def ^:private inkless-grounds
  "Every rule that paints a ground under no ink of its own: the canvas utilities, a host's
  own content on a canvas, and the widgets that hold no text — a check's box, a meter's and
  a progress bar's parts and its sweep with no value, a placeholder, a rule, a spinner, the header behind a sticky bar,
  and a dialog's backdrop.
  Named one by one, so a box that would hold a host's text on a fill is decided."
  #{".ui-bg-body" ".ui-bg-body-secondary" ".ui-bg-body-tertiary" ".ui-bg-surface" ".ui-bg-surface-alt"
    ".ui-check" ".ui-check:checked" ".ui-check:is([aria-invalid=\"true\"], :user-invalid):checked"
    ".ui-check:is([aria-invalid=\"true\"], :user-invalid):where([type=\"checkbox\"]:not(.ui-switch)):indeterminate"
    ".ui-check:where([type=\"checkbox\"]:not(.ui-switch)):indeterminate"
    ".ui-meter" ".ui-meter:-moz-meter-optimum::-moz-meter-bar" ".ui-meter:-moz-meter-sub-optimum::-moz-meter-bar"
    ".ui-meter:-moz-meter-sub-sub-optimum::-moz-meter-bar" ".ui-meter::-webkit-meter-bar"
    ".ui-meter::-webkit-meter-even-less-good-value" ".ui-meter::-webkit-meter-optimum-value"
    ".ui-meter::-webkit-meter-suboptimum-value" ".ui-placeholder"
    ".ui-progress--animated" ".ui-progress--striped" ".ui-progress--striped::-moz-progress-bar"
    ".ui-progress--striped::-webkit-progress-bar" ".ui-progress--striped::-webkit-progress-value"
    ".ui-progress--striped:indeterminate" ".ui-progress--striped:indeterminate::-webkit-progress-bar"
    ".ui-spinner--grow" ".ui-vr" ".wb-header:has(> .ui-navbar--sticky)" ".ui-dialog::backdrop"
    ".ui-progress:not(.ui-progress--striped, .ui-progress--animated):indeterminate"})

(def ^:private link-painters
  "Every rule whose own text the cascade colours as the link, and the ground the same
  cascade gives it: nil where the rule paints none, so the link sits on whichever canvas
  holds it."
  {".ui-btn--outline-primary" :surface ".ui-btn--link" :background ".ui-btn--link:hover" :background
   ".ui-btn--link:active" :background ".ui-pager a" nil ".ui-crumbs a" nil ".ui-tabs a" nil
   ".ui-list-group__action" nil ".ui-collapse__summary" nil ".ui-dropdown__item" nil
   ".ui-scrollspy a" nil ".ui-prose a" nil ".ui-link-primary" nil ".ui-text-primary" nil (toned "primary") nil})

(deftest every-ground-the-kit-paints-the-link-on-or-under-is-held-at-aaa-by-the-audit
  ;; The audit's pairs are where the palette is held (palette_test measures each over the
  ;; corpus); this ties them to the stylesheet, so the day the kit paints the link on a new
  ;; ground the audit is not left measuring the old ones. What the model cannot see is a
  ;; host's composition beyond the grounds named here.
  (let [per-env  (for [env environments :let [rules (in-env (leaf-rules) env)]] rules)
        painters (into {} (for [rules per-env [sels decls] rules s sels
                                :when (contains? decls "color")
                                :when (= :link (resolved rules s ["color"]))]
                            [s (resolved rules s backgrounds)]))
        raised   (distinct (for [rules per-env [sels decls] rules s sels
                                 :when (some #(contains? decls %) backgrounds)
                                 :let [g (resolved rules s backgrounds)]
                                 :when (and (palette g) (str/starts-with? (name g) "surface") (not (canvases g)) (not= :surface-inverse g))]
                             s))
        others   (set (for [rules per-env [sels decls] rules s sels
                                :when (some #(contains? decls %) backgrounds)
                                :let [g (resolved rules s backgrounds)]
                                :when (and (palette g) (not (canvases g)) (not (str/starts-with? (name g) "surface")))]
                            g))
        inkless  (set (for [rules per-env [sels decls] rules s sels
                            :when (some #(contains? decls %) backgrounds)
                            :when (palette (resolved rules s backgrounds))
                            ;; Its own ink, never an ancestor's: an ancestor's ink on a fill is
                            ;; the very box this names (`.w { color } .w > .x { fill }`).
                            :when (nil? (palette-var (cascaded rules s ["color"])))]
                        s))
        grounds  (into (set (vals content-grounds)) (mapcat #(if % [%] canvases) (vals painters)))
        rule-of  (fn [pair] (set (for [[bg fg rule] audit/pairs :when (= pair [bg fg])] rule)))]
    (is (= 21.0 (o/contrast "#000000" "#ffffff")) "witness: the test's WCAG")
    (is (= link-painters painters) "the rules that colour their text as the link, each on its ground")
    (is (= (set (concat controls-on-a-raised-ground (keys content-grounds))) (set raised))
        "every raised ground the kit paints is a control's own or a named content ground")
    (is (= (disj fill-grounds :surface-inverse) others) "every ground beyond the canvas family is a named fill")
    (is (some #(= :surface-inverse (resolved % ".ui-tooltip" backgrounds)) per-env) "witness: the inverse surface is painted, as a fill")
    (is (= inkless-grounds inkless) "every ground painted under no ink of its own is a named canvas utility or a widget that holds no text")
    (doseq [[s g] content-grounds]
      (is (= g (some #(resolved % s backgrounds) per-env)) (str s " still paints " g)))
    (is (= #{:background :surface :surface-alt :surface-hover} grounds) "witness: the grounds the link is painted on or under")
    (doseq [g grounds]
      (is (= #{:aaa} (rule-of [g :link])) (str [g :link] " is held at AAA by the audit")))
    (is (= #{:aa} (rule-of [:surface-high :link])) "control: the dark tiers, which the kit never paints the link on, keep basaku's AA")
    (doseq [f [both]]
      (is (not (re-find #"--ui-link-inverse" f)) "nothing paints the inverse link: the day something does, it is decided"))))

(deftest muted-text-on-every-content-ground-is-held-at-aaa-by-the-audit
  ;; Muted text, like the link, keeps its own ink inside a content ground the kit paints;
  ;; the grounds themselves are held named by the link's test above.
  (is (= #{:surface-hover} (set (vals content-grounds))) "witness: the content grounds beyond the canvases")
  (doseq [g (vals content-grounds)]
    (is (= #{:aaa} (set (for [[bg fg rule] audit/pairs :when (= [g :text-muted] [bg fg])] rule)))
        (str [g :text-muted] " is held at AAA by the audit"))))

(def ^:private undecorated-link-controls
  "The link-coloured rules that take the underline off: navigation controls, each a block of
  its own, never a word inside running text, where WCAG F73 asks a link for a cue beyond
  colour that a 7:1 link cannot get from colour alone (measured: 2:1 against body text).
  Named one by one, so a new one is decided."
  #{".ui-btn--outline-primary"
    ".ui-tabs a" ".ui-tabs a:focus-visible" ".ui-tabs a[aria-current=\"page\"]" ".ui-tabs a[aria-current=\"page\"]:focus-visible"
    ".ui-tabs--pills a" ".ui-tabs--vertical a" ".ui-tabs--vertical a[aria-current=\"page\"]"
    ".ui-tabs--vertical a[aria-current=\"page\"]:focus-visible"
    ".ui-list-group__action" ".ui-list-group__action:focus-visible"
    ".ui-dropdown__item" ".ui-dropdown__item:focus-visible"
    ".ui-scrollspy a" ".ui-scrollspy a:focus-visible" ".ui-scrollspy a[aria-current=\"location\"]"})

(def ^:private link-coloured-non-anchors
  "Link-coloured rules whose subject is not an anchor, so a decoration left unset is the
  element's own: a disclosure's summary, whose marker is its cue, and two utilities a host
  puts on whatever element it chooses, and an icon in the primary tone."
  #{".ui-collapse__summary" ".ui-collapse__summary:focus-visible" ".ui-link-primary" ".ui-text-primary"
    ;; An icon in the primary tone draws strokes, and has no text to underline.
    (toned "primary")})

(def ^:private decoration-removers
  "Every rule of either stylesheet that sets a text decoration without an underline."
  #{".ui-btn" ".ui-close" ".ui-pager a[aria-current=\"page\"]" ".ui-tabs a" ".ui-list-group__action" ".ui-dropdown__item"
    ".ui-navbar .ui-navbar__brand" ".ui-navbar .ui-navbar__items > li > a"
    ".ui-navbar .ui-navbar__items > li > .ui-dropdown > .ui-btn" ".ui-scrollspy a"
    ".ui-sidenav .ui-sidenav__link" ".ui-sidenav .ui-sidenav__summary"
    ".ui-text-decoration-none" ".ui-text-decoration-line-through"})

(deftest a-link-in-running-text-keeps-its-underline
  ;; Two observations, since each is blind where the other sees: the cascade, for a rule that
  ;; inherits the removal (an outline button from `.ui-btn`), and the declarations, for one
  ;; the model does not know is link-coloured (a pager's inner list).
  (let [deco    ["text-decoration" "text-decoration-line"]
        anchor? #(re-find #"(?:^|[\s>+~])a(?::[a-z-]+(?:\([^)]*\))?|\[[^\]]*\])*$" %)
        rows    (distinct (for [env environments :let [rules (in-env (leaf-rules) env)] [sels _] rules s sels
                                :when (= :link (palette-var (cascaded rules s ["color"])))]
                            [s (cascaded rules s deco)]))
        ;; An underline is a cue only in an ink that shows: the link's own, never a ground's.
        deco-ink (fn [rules s] (some palette-var [(cascaded rules s ["text-decoration-color"]) (cascaded rules s ["text-decoration"])]))
        inks    (distinct (for [env environments :let [rules (in-env (leaf-rules) env)] [sels _] rules s sels
                                :when (= :link (palette-var (cascaded rules s ["color"])))
                                :let [d (deco-ink rules s)] :when d]
                            [s d]))
        by      (group-by (fn [[s d]] (cond (nil? d) (if (anchor? s) :anchor-ua :unset) (str/includes? d "underline") :underline :else :none)) rows)
        removers (set (for [[sels decls] (leaf-rules) s sels
                            [p v] decls :when (#{"text-decoration" "text-decoration-line" "all"} p)
                            :when (not (str/includes? v "underline"))]
                        s))]
    (is (= 33 (count rows)) (str "witness: the link-coloured rules found, " (count rows) " (N5d's list group took its first and last link's corners into its own rule, 2 fewer; U2's icon in the primary tone, 1 more)"))
    (is (= [] (for [[s] rows :when (str/includes? (loop [x s] (let [y (str/replace x #"\([^()]*\)" "")] (if (= x y) x (recur y)))) ",")] s))
        "witness: one selector per row (a comma inside an argument, as :where's, joins no two)")
    (is (= undecorated-link-controls (set (map first (:none by)))) "link-coloured, the underline taken off: only the named controls")
    (is (= link-coloured-non-anchors (set (map first (:unset by)))) "link-coloured, not an anchor, the decoration unset: only the named ones")
    (is (every? (set (map first (:anchor-ua by))) [".ui-prose a" ".ui-crumbs a" ".ui-pager a"])
        "a link in prose, a breadcrumb, a pager keeps the user agent's underline")
    (is (= decoration-removers removers) "every rule that removes a decoration is named")
    (is (= [[".ui-link-primary" :link]] inks) "a link's underline, where an ink is given it, is drawn in the link's own")
    ;; Read by declaration too, since a rule may colour an underline it does not colour the
    ;; text of (`.ui-prose :any-link`): every decoration ink is a text ink, never a ground.
    (is (= #{:link :success-ink :info-ink :warning-ink :danger-ink}
           (set (for [[_ decls] (leaf-rules) [p v] decls :when (str/starts-with? p "text-decoration")
                      [_ t] (re-seq #"var\(--ui-([a-z-]+)\)" v)] (keyword t))))
        "every decoration is drawn in a text ink")
    (is (anchor? ".ui-x a:hover") "witness: an anchor subject with its states is an anchor")
    (is (not (anchor? ".ui-x:has(> a:hover)")) "witness: a rule whose subject merely holds an anchor is not one")))

(def ^:private colour-bearing
  #"^(color|background(-color)?|border(-(top|right|bottom|left|block|inline)(-(start|end))?)?(-color)?|outline(-color)?|accent-color|caret-color|fill|stroke|box-shadow|text-decoration-color|background-image)$")

(def ^:private shadows
  "The scales that hold a colour literal: the shadows', which no palette token is, read only
  by `box-shadow`."
  #{:shadow-sm :shadow-md :shadow-lg :shadow-xl})

(def ^:private see-through
  "The declarations that let the palette's ground beneath show instead of painting one: a
  plaintext field, a value read as text, with neither edge nor ground of its own, and the
  clear halves of the squares a select's arrow is cut from, and a carousel's indicator, a
  button whose bar is drawn on the carousel's own ground, and the track parts of a progress
  with no value, cleared so the element's own sweeping ground is the one seen. Named by selector and property,
  so a transparent ink — text nobody sees — or a new one is decided."
  #{[".ui-input--plaintext[readonly]" "border-color"] [".ui-input--plaintext[readonly]" "background"]
    ["select.ui-input:not([multiple]):not([size])" "background-image"]
    [".ui-carousel__indicator" "background"]
    [".ui-progress:not(.ui-progress--striped, .ui-progress--animated):indeterminate::-webkit-progress-bar" "background"]
    [".ui-progress:not(.ui-progress--striped, .ui-progress--animated):indeterminate::-moz-progress-bar" "background"]})

(defn- gradients
  "The gradients a `background-image` paints, each as its arguments; any other layer, an image
  above all, as itself, which no colour check takes."
  [v]
  (for [layer (comma-items v) :when (not= "none" layer)]
    (if-let [[_ inner] (re-matches #"(?:repeating-)?(?:linear|radial|conic)-gradient\((.*)\)" layer)]
      (comma-items inner)
      [layer])))

(deftest a-responsive-offcanvas-is-drawn-alike-at-each-of-its-breakpoints
  ;; The sm, md and lg rules are copies, each in its own media query, and the gallery shows md
  ;; alone: held equal here, with the breakpoint's name and width taken out, so one copy cannot
  ;; drift from the others unseen.
  (let [blocks (re-seq #"(?m)^    @media \(min-width: (\d+)em\) \{\n((?:      \.ui-offcanvas--responsive-(?:sm|md|lg)[^\n]*\n(?:        [^\n]*\n)*(?:      \}\n)?)+)    \}" kit)
        shapes (for [[_ em body] blocks] [em (str/replace body #"--responsive-(sm|md|lg)" "--responsive-X")])]
    (is (= ["40" "48" "64"] (map first shapes)) "witness: the three blocks found, at 40, 48 and 64em")
    (is (= 1 (count (set (map second shapes)))) "the three blocks differ beyond their breakpoint")
    (is (every? #(str/includes? (second %) "--responsive-X:not([open]) > .ui-dialog__head > .ui-close { display: none; }") shapes)
        "witness: each block hides the close of the title it shows")))

(deftest every-colour-comes-from-the-palette
  (let [rules    (leaf-rules)
        decls    (for [[sels ds] rules [k v] ds] [sels k v])
        clear?   (fn [sels k v] (and (= "transparent" v) (every? #(see-through [% k]) sels)))
        angle    #"-?[\d.]+deg"
        scales   scale-names
        token-ok (fn [t] (or (re-matches #"-?[\d.]+(px|rem|em|%)?" t)
                             (#{"solid" "dashed" "dotted" "none" "inset" "inherit" "currentcolor" ","} t)
                             (when-let [[_ n] (re-matches #"var\(--ui-([a-z0-9-]+)\)" t)] (or (palette (keyword n)) (scales (keyword n))))))
        tokens   (fn [v] (map first (re-seq #"[^\s(]+(\([^)]*\))?" v)))
        bearing  (filter (fn [[_ k]] (re-find colour-bearing k)) decls)
        painted  (for [[_ k v] bearing :when (= "background-image" k) g (gradients v)] g)
        stops    (for [g painted arg g :when (not (re-matches angle arg))] arg)
        ;; A gradient's angle is no colour: dropped there, and only there.
        read     (fn [k v] (if (= "background-image" k) (mapcat tokens (remove #(re-matches angle %) (apply concat (gradients v)))) (tokens v)))]
    (is (= [8 26] [(count painted) (count stops)])
        (str "witness: the gradients read — the select's arrow, two halves of a square of two stops each, the striped progress's four of four stops, and N5h's bar with no value, its segment of two stops and its still stripes of four: " [(count painted) (count stops)]))
    (is (= 516 (count bearing)) (str "witness: the colour-bearing declarations, the kit's 355 (0.5.0's 119; the striped progress with no value 2; K9's 42 outline, 4 link, 6 pressed (one hovered) and 5 close; K10's 13: touched edges, switch, range, floating label, group text; K11's 19: progress 6, meter 10, spinner 2, placeholder 1; K12's 21: table 5, pager 2, pills 5, list group 9; K13's 12: card nav 4, figure 1, collapse 1, accordion 6; K16's 7: dialog 4, backdrop 1, head and foot lines 2; K17's 10: menu and popover 4, the menu's link 3, the tooltip 3; K18's 9: the toast 5, its kinds 4; K19's 3: the scrollspy link's ink and edge, the current edge; N1's 21: the bar 3, the sticky header's ground 1, the brand 1, the bars' two edges 2, the panel 5, the link 1 and hovered 2, and at each of the three breakpoints the panel's border and shadow taken away 6; then 4 for a dropdown's toggle drawn as a link, its ground and no edge, hovered ink and ground; then the rail design's net 14: 7 in place of the old link rules' 7, then at each breakpoint the inline hover ground, the rail's start edge taken away and its bottom edge, and the current rail's colour, 12, and the caret's two edges in the button's ink, 2; then the inline items' ring drawn inside them, its inset halo at each breakpoint, 3; then the hover ground's net -5: the current item's ground, 1, and the toggle's rail, the neutral hover rail and the inline hover ground taken back gone, the current rail's colour folded into the inline rail, 13 rules out and 7 in; N2's vertical tabs, 6: the column's line and the bottom one taken back, the current one's rail and its shadow taken back, its focus halo, and the pills' line taken back; N2's responsive offcanvas at three breakpoints, its ink, ground, edge and shadow each, 12; N2's dropdown: the header's ink, the divider's line, the disabled item's ink and ground, 4; N3's plaintext field, its clear edge, its ink and its clear ground, 3; then background images read too, 5: the striped progress's four, which were there, and N3's select arrow, one; N3's checks drawn by the kit, net 4: the native check's accent and the switch's six rules of its own gone, then the box's ground and edge and the checked one's, which the switch shares, the marks' edge, the knob's edge and its checked one, and refused the danger edge, the checked ground, the marks' edge, the knob's too, and the label's ink; N3's file button, 10: its ink, ground, edge and separator, hovered ink and ground, disabled ink and ground, and each engine's swatch's edge taken away; N5a's 2: the growing dot's ground, and the ring's edge it takes away) and the utilities' 72, a count measured once: ; then C13's badge edges, 5: the neutral badge in the strong border and the four status families in their own; then N5b's filled toasts, 28: each kind's ink, fill and edge, its close's ink and ground, and hovered its ink and ground; then N5c's 5: the primary badge's ink, fill and edge, and the disabled close's ink and ground; then N5d's 13: the row button's ink, ground and cleared edge, the disabled linked item's ink and ground, and a row of items' two edges at each of four widths; then N5e's 6: the subtitle's ink, the band's ink and ground, the band's ink on its subtitle and links, and a flush list's two lines in a card; then N5f's 1: a pager's gap's ink; then N5g's 4: a carousel indicator's cleared edge and ground, its bar and the shown one's; then N5h's 6: the bar with no value's cleared edge, ground and segment, its two cleared track parts, and its still stripes; then A2's 7: a sidenav link's and summary's quiet ink, their hovered and focused ink and ground, the current link's ink and ground, its rail, and the header's ink; then H2's 6: a responsive offcanvas's head in the page, its line taken away and its title's muted ink, at three breakpoints; then U2's net 8: an icon's six tones and a kind's icon on a toast, 4, and the toggle's two bars gone" (count bearing)))
    (is (= see-through (set (for [[sels k v] decls :when (re-find #"\btransparent\b" v) s sels] [s k])))
        "transparent is declared where it is named and nowhere else")
    (is (= [] (for [[sels k v] bearing t (read k v) :when (not (token-ok t)) :when (not (clear? sels k t))] [sels k t]))
        "a colour is a palette token: no literal, no keyword, nothing else")
    (is (= [] (for [[sels k v] bearing :when (#{"color" "background" "background-color"} k) :when (not (palette-var v)) :when (not (clear? sels k v))] [sels k v]))
        "a colour and a background read one")
    (is (= [] (for [[sels k v] decls :when (not (str/starts-with? k "--")) :when (re-find #"#[0-9a-fA-F]{3,8}\b|\b(rgba?|hsla?|hwb|lab|lch|oklab|oklch|color|color-mix)\(" v)] [sels k v]))
        "no other property holds a colour literal either")
    (is (= [] (for [[sels k] decls :when (str/starts-with? k "--") :when (not (host-knobs k))] [sels k]))
        "the kit declares no property of its own but the named host knobs: a colour smuggled through one would escape this test")
    (is (= (set (keys host-knobs)) (set (for [[_ k] decls :when (host-knobs k)] k))) "witness: each named knob is declared")
    (is (= [] (for [[sels k v] decls :when (host-knobs k) :when (not (re-matches #"\"[^\"]*\"" (str/trim v)))] [sels k v]))
        "a host knob holds a quoted string, which carries no colour")
    (let [colour-scales (set (for [[_ n v] (re-seq #"--ui-([a-z0-9-]+)\s*:([^;]*);" (slurp (io/resource "dev/arkaitz/uikit_base/public/ui-colors.css")))
                                   :when (not (palette (keyword n))) :when (re-find #"#[0-9a-fA-F]{3,8}\b|rgba?\(" v)] (keyword n)))]
      (is (= shadows colour-scales) "the scales holding a colour are the shadows, and only those")
      (is (= #{"box-shadow"} (set (for [[_ k v] decls :when (some #(str/includes? v (str "var(--ui-" (name %) ")")) shadows)] k)))
          "and only a shadow reads them"))))

(def ^:private dividers
  "Lines that separate, not edges that bound a control: drawn in `border`, which is no
  audited non-text pair, and named here one by one so a new one is decided, not inherited."
  #{[".ui-table th" :border] [".ui-table td" :border] [".ui-row" :border] [".ui-card" :border] [".ui-tabs ul" :border] [".ui-card__foot" :border]
    [".ui-table--bordered" :border] [".ui-table--bordered > * > tr > *" :border]
    [".ui-list-group" :border] [".ui-list-group__item + .ui-list-group__item" :border]
    [".ui-card > * + .ui-list-group--flush" :border] [".ui-card__body > * + .ui-list-group--flush" :border]
    [".ui-card > .ui-list-group--flush:has(+ *)" :border] [".ui-card__body > .ui-list-group--flush:has(+ *)" :border]
    [".ui-list-group--horizontal > .ui-list-group__item + .ui-list-group__item" :border]
    [".ui-list-group--horizontal-sm > .ui-list-group__item + .ui-list-group__item" :border]
    [".ui-list-group--horizontal-md > .ui-list-group__item + .ui-list-group__item" :border]
    [".ui-list-group--horizontal-lg > .ui-list-group__item + .ui-list-group__item" :border]
    [".ui-card__nav" :border] [".ui-accordion" :border] [".ui-accordion__item + .ui-accordion__item" :border]
    [".ui-dialog" :border] [".ui-dialog__head" :border] [".ui-dialog__foot" :border]
    [".ui-dropdown__menu" :border] [".ui-popover" :border] [".ui-toast" :border]
    [".ui-scrollspy a" :border] [".ui-navbar" :border] [".ui-navbar__panel" :border] [".ui-tabs--vertical > ul" :border] [".ui-dropdown__divider" :border]})

(declare ^:private indicators)

(deftest every-control-edge-is-visible
  (let [found (distinct (for [[sels decls] (leaf-rules) s sels
                              :when (str/starts-with? s ".ui-")
                              :when (not (disabled-selector? s))
                              [k v] decls :when (re-find #"^(border|outline|accent-color)" k)
                              :let [t (palette-var v)] :when t]
                          [s t]))
        ;; A mark on a track of its own is read against that track, by its own test.
        knobs (set (map second indicators))
        edges (remove #(or (dividers %) (knobs (first %))) found)
        ;; A mark drawn on a check's ::before sits on that check's own ground, and is read
        ;; there: a pair basaku audits for text clears the non-text bar too.
        mark? (fn [s] (re-find #"^\.ui-check.*::before$" s))
        grounds (fn [s] (if-let [g (and (mark? s) (resolved (leaf-rules) (str/replace s #"::before$" "") backgrounds))] [g] [:background :surface :surface-alt]))]
    (is (= dividers (set (filter dividers found))) "every divider named is still drawn")
    (is (= 103 (count edges)) (str "witness: the edges — the kit's 75 (0.5.0's 27; K9's six outline edges, the pressed edge and the close button's ring; K10's touched edges in success and danger, the switch's two, the range's accent and ring, the group's text; K11's progress accent and the spinner's two; K12's list link's ring, its lines named dividers; K13's rings on the collapse's and the accordion's summaries and the scroller; K16's ring on a scrollable dialog's body, its lines named dividers; K17's ring on a menu's link, the menu's and popover's edges named dividers; K18's toast edge and its four kinds, the carousel viewport's ring, the toast's outer line a divider; K19's ring on a scrollspy link and the current one's edge, the others' a divider; N1's rings on the navbar's brand, its links and any link in its items, and the toggle's two bars, the bar's and the panel's lines named dividers; the rail: its start edge in primary-border on a link and on a dropdown's toggle, 2, and inline at each breakpoint its bottom edge in border-strong on both, 6, and in primary-border on a link current as page, true or location, 9; then the hover ground's net -13: the toggle's rails, 4, and the neutral hover rails, 3, gone, and the current rail's colour at each breakpoint, 9, folded into the inline rail in primary-border, 3; N2's vertical tab current as page, its edge at the inline end in primary-border, its column's line a divider; N3's checks drawn by the kit, net 5: the native accent and the switch's two edges gone, then the box's edge and the checked one's, which the switch shares, the indeterminate edge, the checked mark and the indeterminate one, and refused the danger edge, the mark on danger and the indeterminate one's mark on danger; the switch's knob, a border now, is read on its track among the indicators; N3's file button's separator, the line between it and the file's name, 1), then the utilities' five borders, six edge colours and the ring — a count measured once: ; then C13's badge edges, 5: the neutral badge in the strong border and the four status families in their own; then N5b's filled toasts, 4: each kind's toast edged in its family's border; then N5c's primary badge in the brand's border; then N5g's 3: a carousel indicator's ring, its bar in the strong border and the shown one's in the brand's; then A2's 5: a sidenav link's and summary's ring, and the current link's rail in the brand's, as page, true or location; then U2's -2: the toggle's two bars gone, its icon drawn in the button's ink" (count edges)))
    (doseq [[s t] edges bg (grounds s)]
      (testing (str s " " t " on " bg)
        (is ((if (mark? s) #{:ui :aa :aaa} #{:ui}) (port-audited [bg t])) "an audited non-text pair, or a text pair for a mark")
        (is (= [] (take 3 (for [[who tokens] @corpus-themes [scheme i] [[:light 0] [:dark 1]]
                                :let [r (o/contrast (get-in tokens [bg i]) (get-in tokens [t i]))] :when (< r 3.0)]
                            [who scheme (format "%.2f" r)])))
            "at 3:1 on every palette of the corpus")))))

(deftest a-filled-toast-paints-its-own-kind
  ;; The audits above hold every pair a filled toast paints to its rule, and stay green when
  ;; one kind paints another's colours or the close's hover is the fill itself: each of those
  ;; is an audited pair too. So the pairs and edges are named here, kind by kind, and in
  ;; every environment: a filled rule held behind a width or a scheme would leave the toast
  ;; plain there while the audits, which take pairs across environments, stayed green.
  (let [kinds  {"ok" "success" "info" "info" "warning" "warning" "error" "danger"}
        want-p (set (for [[k f] kinds :let [t (str ".ui-toast--filled.ui-toast--" k)]
                          [sel bg] [[t f] [(str t " .ui-toast__close") f] [(str t " .ui-toast__close:hover:not(:disabled)") (str f "-hover")]]]
                      [sel (keyword bg) (keyword (str "on-" f))]))
        ;; A disabled close keeps the disabled look on any fill, at rest and hovered.
        want-p (conj want-p [".ui-toast--filled .ui-close:disabled" :disabled-bg :disabled-fg])
        want-e (set (for [[k f] kinds] [(str ".ui-toast--filled.ui-toast--" k) "border-color" (keyword (str f "-border"))]))
        filled (fn [s] (str/includes? s "ui-toast--filled"))]
    (is (= 24 (count environments)) "witness: the six widths, both schemes, either motion preference")
    (doseq [env environments :let [rules (in-env (leaf-rules) env)]]
      (testing (str (:width env) " " (:scheme env) " " (:motion env))
        ;; Each declares its ink and its ground itself: the model resolves an undeclared one
        ;; from the toast around it, which the close's own .ui-close would not.
        (is (= want-p (set (for [[sels decls] rules s sels :when (filled s)
                                 :when (and (contains? decls "color") (some #(contains? decls %) backgrounds))]
                             [s (resolved rules s backgrounds) (resolved rules s ["color"])])))
            "each kind's toast and its close on its own fill, the close hovered on its own hover, in its own ink")
        (is (= want-e (set (for [[sels decls] rules s sels :when (filled s) [k v] decls :when (re-find #"^border" k)] [s k (palette-var v)])))
            "each kind's toast edged in its own family's border, on every side")))))

(deftest a-disabled-close-keeps-the-disabled-look-on-any-ground-and-under-the-pointer
  ;; The model cannot write a close inside a filled toast as one element (it does not split a
  ;; compound's classes), so the cascade is checked as the browser runs it: every rule that
  ;; paints a close mark and can reach a disabled one loses to the disabled rule that reaches
  ;; it too, by specificity, then by coming later, in every environment. The filled hovers
  ;; reach no disabled one: they are :hover:not(:disabled).
  (let [paints?   (fn [decls] (some #(contains? decls %) ["color" "background" "background-color"]))
        kinds     ["ok" "info" "warning" "error"]
        exempt    (set (for [k kinds] (str ".ui-toast--filled.ui-toast--" k " .ui-toast__close:hover:not(:disabled)")))
        plain     #{".ui-close" ".ui-close:hover"}
        filled    (into plain (for [k kinds] (str ".ui-toast--filled.ui-toast--" k " .ui-toast__close")))]
    (is (= [[0 2 0] [0 3 0] [0 5 0]] (mapv specificity [".ui-close:disabled" ".ui-toast--filled .ui-close:disabled" (first (sort exempt))]))
        "witness: the test's specificity, the argument of a :not counted")
    (doseq [env environments :let [rules (in-env (leaf-rules) env)
                                   ;; The browser weighs each property apart, and a selector written twice where
                                   ;; it comes last: so for the ink and for the ground, the last rule of the
                                   ;; selector that sets that property.
                                   at    (fn [sel props] (last (sort (for [[sels decls i] rules :when (some #(contains? decls %) props) :when (some #{sel} sels)]
                                                                      [(specificity sel) i]))))
                                   close (distinct (for [[sels decls] rules s sels :when (paints? decls)
                                                         :when (re-find #"ui-close|ui-toast__close" s)
                                                         :when (not (disabled-selector? s))] s))
                                   reach (set (remove #(str/includes? % ":not(:disabled)") close))
                                   loses (fn [competitors winner] (for [s competitors props [["color"] backgrounds]
                                                                        :let [c (at s props)] :when c :when (not (neg? (compare c (at winner props))))] [s (first props)]))
                                   where (str (:width env) " " (:scheme env) " " (:motion env))]]
      (is (= #{["uikit" "components"]} (set (for [[sels decls _ layer] rules :when (paints? decls) s sels :when (re-find #"ui-close|ui-toast__close" s)] layer)))
          (str "witness: every close rule in one layer, where specificity and order decide " where))
      (is (= [] (for [[sels decls] rules s sels :when (re-find #"ui-close|ui-toast__close" s) :when (not (str/ends-with? s ":focus-visible"))
                      p ["background-image" "box-shadow"] :when (contains? decls p)] [s p]))
          (str "witness: no close rule paints a ground the ink and ground weighed here would miss, an image or an inset shadow " where))
      (is (= exempt (set (filter #(str/includes? % ":not(:disabled)") close))) (str "the filled hovers, and only they, leave a disabled close alone " where))
      (is (= filled reach) (str "witness: the close rules that can paint a disabled close " where))
      (is (= [] (loses plain ".ui-close:disabled")) (str "a disabled close outranks every close rule, ink and ground each " where))
      (is (= [] (loses filled ".ui-toast--filled .ui-close:disabled")) (str "and in a filled toast every filled close rule too " where))
      (is (= [:disabled-bg :disabled-fg] [(resolved rules ".ui-close:disabled" backgrounds) (resolved rules ".ui-close:disabled" ["color"])])
          (str "in the disabled pair " where)))))

(deftest a-plain-action-alone-in-a-list-row-rests-on-the-row-and-yields-to-every-state-variant-and-the-disabled-look
  ;; Its states the model reads whole; a variant's colours on the same button it cannot (it
  ;; does not split a compound's classes), so those are checked as the browser runs them:
  ;; for the ink and for the ground apart, the row rule outranks the plain button's rest and
  ;; every other button rule that paints outranks the row rule.
  (let [R        ":where(.ui-list-group__item--action > .ui-action) > .ui-btn"
        paints?  (fn [decls] (some #(contains? decls %) ["color" "background" "background-color"]))
        variants ["primary" "secondary" "success" "danger" "warning" "info" "link"
                  "outline-primary" "outline-secondary" "outline-success" "outline-danger" "outline-warning" "outline-info"]
        buttons  (into #{".ui-btn" ".ui-btn:hover" ".ui-btn:active" ".ui-btn:disabled" ".ui-btn[aria-disabled=\"true\"]"
                         ".ui-btn[aria-pressed=\"true\"]" ".ui-btn[aria-pressed=\"true\"]:hover"}
                       (for [v variants st ["" ":hover" ":active"]] (str ".ui-btn--" v st)))]
    (is (= [0 1 0] (specificity R) (specificity ".ui-btn")) "witness: the row rule adds nothing to the button's class")
    (is (= 46 (count buttons)) "witness: seven states of the plain button and thirteen variants in three")
    (doseq [env environments :let [rules (in-env (leaf-rules) env)
                                   at    (fn [sel props] (last (sort (for [[sels decls i] rules :when (some #(contains? decls %) props) :when (some #{sel} sels)] [(specificity sel) i]))))
                                   where (str (:width env) " " (:scheme env) " " (:motion env))]]
      (is (= buttons (set (for [[sels decls] rules s sels :when (paints? decls)
                                :when (re-matches #"\.ui-btn(--[a-z-]+)?(:[a-z-]+|\[[^\]]*\])*" s)] s)))
          (str "witness: every button rule that paints, named " where))
      (is (= #{["uikit" "components"]} (set (for [[sels decls _ layer] rules :when (paints? decls) s sels :when (or (buttons s) (= R s))] layer)))
          (str "witness: one layer, where specificity and order decide " where))
      (is (= #{R} (set (for [[sels decls] rules s sels :when (str/includes? s "ui-list-group") :when (str/includes? s ".ui-btn")
                            p ["color" "background" "background-color" "background-image" "box-shadow"] :when (contains? decls p)] s)))
          (str "witness: the row rule alone colours a row's button " where))
      (is (= [] (for [props [["color"] backgrounds]
                      [lo hi] (cons [".ui-btn" R] (for [b (disj buttons ".ui-btn")] [R b]))
                      :let [l (at lo props) h (at hi props)] :when (and l h)
                      :when (not (neg? (compare l h)))]
                  [lo hi (first props)]))
          (str "the row rule over the plain rest, and every other button rule that sets the same over the row rule, ink and ground each " where))
      (is (= [[:surface :on-surface] [:surface-hover :on-surface] [:surface-active :on-surface] [:disabled-bg :disabled-fg]]
             (for [st ["" ":hover" ":active" ":disabled"]] [(resolved rules (str R st) backgrounds) (resolved rules (str R st) ["color"])]))
          (str "the row's ground at rest, the canvas states, the disabled look " where)))))

(deftest a-disabled-linked-item-keeps-the-disabled-look-under-the-pointer
  (let [off ".ui-list-group__action[aria-disabled=\"true\"]"]
    (doseq [env environments :let [rules (in-env (leaf-rules) env) where (str (:width env) " " (:scheme env) " " (:motion env))]]
      (is (= :surface-hover (resolved rules ".ui-list-group__action:hover" backgrounds)) (str "witness: a linked item's hover paints " where))
      (is (= [[:disabled-bg :disabled-fg "default"] [:disabled-bg :disabled-fg "default"]]
             (for [s [off (str off ":hover")]] [(resolved rules s backgrounds) (resolved rules s ["color"]) (cascaded rules s ["cursor"])]))
          (str "at rest and under the pointer " where)))))

(deftest a-horizontal-list-group-turns-its-lines-from-its-breakpoint-up
  (doseq [[suffix bp] [["" 0] ["-sm" 640] ["-md" 768] ["-lg" 1024]]
          env environments
          :let [rules (in-env (leaf-rules) env) row? (>= (:width env) bp)
                list (str ".ui-list-group--horizontal" suffix) line (str list " > .ui-list-group__item + .ui-list-group__item")
                where (str list " at " (:width env))]]
    (is (= (if row? "flex" nil) (cascaded rules list ["display"])) (str "a row from its width, a column below it, " where))
    (is (= (if row? ["0" "1px solid var(--ui-border)"] ["1px solid var(--ui-border)" nil])
           [(cascaded rules line ["border-block-start"]) (cascaded rules line ["border-inline-start"])])
        (str "the line between two items at their start in a row, above them in a column, " where))
    (is (= (if row? ["0" "var(--ui-radius-md)" "0" "var(--ui-radius-md)"] ["var(--ui-radius-md)" nil "var(--ui-radius-md)" nil])
           [(cascaded rules (str list " > .ui-list-group__item:first-child") ["border-start-end-radius"]) (cascaded rules (str list " > .ui-list-group__item:first-child") ["border-end-start-radius"])
            (cascaded rules (str list " > .ui-list-group__item:last-child") ["border-end-start-radius"]) (cascaded rules (str list " > .ui-list-group__item:last-child") ["border-start-end-radius"])])
        (str "the corners turned to the row's ends " where))
    (is (= (if row? "var(--ui-radius-md)" nil) (cascaded rules (str list " > .ui-list-group__item:first-child:last-child") ["border-radius"]))
        (str "a lone item in a row keeps all its corners " where))))

(deftest a-horizontal-card-sets-its-image-beside-its-content-from-its-breakpoint-up
  (doseq [[suffix bp] [["" 0] ["-sm" 640] ["-md" 768] ["-lg" 1024]]
          env environments
          :let [rules (in-env (leaf-rules) env) row? (>= (:width env) bp)
                card (str ".ui-card--horizontal" suffix) img (str card " > .ui-card__img") body (str card " > .ui-card__body")
                where (str card " at " (:width env))]]
    (is (= (if row? ["flex" "0"] [nil "var(--ui-spacing-md)"]) [(cascaded rules card ["display"]) (cascaded rules card ["padding"])])
        (str "a row on no padding of its own from its width, a padded card below it, " where))
    (is (= (if row? ["0 0 calc(100% / 3)" "0" "0" "0" "cover"] [nil "calc(100% + 2 * var(--ui-spacing-md))" nil "calc(-1 * var(--ui-spacing-md)) calc(-1 * var(--ui-spacing-md)) var(--ui-spacing-md)" nil])
           (for [p ["flex" "inline-size" "min-inline-size" "margin" "object-fit"]] (cascaded rules img [p])))
        (str "the image a third wide, sized by that third alone, set flush; on top, edge to edge, below it, " where))
    (is (= (if row? ["1 1 0" "0" "var(--ui-spacing-md)"] [nil nil nil]) (for [p ["flex" "min-inline-size" "padding"]] (cascaded rules body [p])))
        (str "the content padded beside it, adding nothing below it, " where))
    (is (= (if row? ["inherit" "inherit"] ["inherit" nil]) [(cascaded rules img ["border-start-start-radius"]) (cascaded rules img ["border-end-start-radius"])])
        (str "the image takes its start corners from the card, which a card group squares: both beside, the top one on top, " where))))

(deftest an-overlaid-cards-band-is-the-inverse-surface-at-the-images-foot-and-everything-on-it-takes-its-ink
  (let [link ".ui-card .ui-card__overlay a:not([class])"]
    (is (= [[0 3 1] [0 1 1]] [(specificity link) (specificity ".ui-prose a")]) "witness: the band's link rule outranks prose's link rule")
    (is (some #{link} (mapcat :selectors (:rules kit-parsed))) "witness: it reaches only a link with no class of its own, never a link button or a list's link")
    (doseq [env environments :let [rules (in-env (leaf-rules) env) where (str (:width env) " " (:scheme env) " " (:motion env))]]
      (is (= ["grid" "0" "hidden"] (for [p ["display" "padding" "overflow"]] (cascaded rules ".ui-card--overlay" [p]))) (str "one cell, clipped to its corners " where))
      (is (= ["1 / 1" "start" "100%" "0" "inherit"] (for [p ["grid-area" "align-self" "inline-size" "margin" "border-radius"]] (cascaded rules ".ui-card--overlay > .ui-card__img" [p])))
          (str "the image on top of the cell, the card's width and corners " where))
      (is (= ["1 / 1" "end" "var(--ui-spacing-sm) var(--ui-spacing-md)" "anywhere"] (for [p ["grid-area" "align-self" "padding" "overflow-wrap"]] (cascaded rules ".ui-card__overlay" [p])))
          (str "the band in the same cell, at its foot, its text off its edges and broken rather than widening it " where))
      (is (= "minmax(0, 1fr)" (cascaded rules ".ui-card--overlay" ["grid-template-columns"])) (str "the cell no wider than the card " where))
      (is (= [nil nil] (for [p ["position" "inset"]] (cascaded rules ".ui-card__overlay" [p]))) (str "laid out, never placed over the cell, so a taller band grows the card " where))
      (is (= [[:surface-inverse :on-surface-inverse] [:surface-inverse :on-surface-inverse] [:surface-inverse :on-surface-inverse]]
             (for [s [".ui-card__overlay" ".ui-card__overlay .ui-card__subtitle" link]] [(resolved rules s backgrounds) (resolved rules s ["color"])]))
          (str "the band, its subtitle and its links in the one inverse pair held at 7:1 " where))
      (is (nil? (cascaded rules link ["text-decoration" "text-decoration-line"])) (str "its links keep the user agent's underline " where)))))

(deftest a-cards-subtitle-is-muted-ink-close-under-its-title-and-its-last-block-sits-on-the-padding
  (doseq [env environments :let [rules (in-env (leaf-rules) env) where (str (:width env) " " (:scheme env))]]
    (is (= [:surface :text-muted] [(resolved rules ".ui-card .ui-card__subtitle" backgrounds) (resolved rules ".ui-card__subtitle" ["color"])]) (str "muted ink on the card " where))
    (is (= "var(--ui-spacing-xxs)" (cascaded rules ".ui-card__head:has(+ .ui-card__subtitle)" ["margin-block-end"])) (str "the title close above it " where)))
  (is (= [[#{".ui-card > :last-child" ".ui-card__body > :last-child" ".ui-card__overlay > :last-child"} {"margin-block-end" "0"}]]
         (for [[sels decls] (leaf-rules) :when (some #(str/ends-with? % ":last-child") sels) :when (some #(str/starts-with? % ".ui-card") sels)] [(set sels) decls]))
      "the last block of a card, of a row card's content and of a band carries no margin under it"))

(deftest a-flush-list-group-in-a-card-runs-edge-to-edge
  (let [rules (leaf-rules)
        decl  (fn [sel p] (some (fn [[sels decls]] (when (some #{sel} sels) (get decls p))) rules))
        token (fn [v] (second (re-find #"var\((--ui-spacing-[a-z]+)\)" (str v))))]
    (is (= [(token (decl ".ui-card" "padding")) (token (decl ".ui-card--horizontal > .ui-card__body" "padding"))]
           [(token (decl ".ui-card > .ui-list-group--flush" "margin-inline")) (token (decl ".ui-card__body > .ui-list-group--flush" "margin-inline"))])
        "it runs out over exactly the card's padding, in a card and beside a card's image")
    (is (= [(str "calc(-1 * " (decl ".ui-card" "padding") ")") (str "calc(-1 * " (decl ".ui-card--horizontal > .ui-card__body" "padding") ")")]
           [(decl ".ui-card > .ui-list-group--flush" "margin-inline") (decl ".ui-card__body > .ui-list-group--flush" "margin-inline")])
        "outward, by the whole padding")))

(deftest each-host-knob-is-declared-once-and-read-only-where-it-names
  ;; A knob is a host's door into one property: declared where its default lives, read by
  ;; the one rule it changes, and never where a colour is read.
  (let [rules (leaf-rules)]
    (is (= [[[".ui-crumbs"] "\"/\""]] (for [[sels decls] rules :when (contains? decls "--ui-crumbs-divider")] [sels (get decls "--ui-crumbs-divider")]))
        "the crumbs' divider is declared on the crumbs alone, a slash unless a host says otherwise")
    (is (= [[[".ui-crumbs li + li::before"] "content"]]
           (for [[sels decls] rules [k v] decls :when (str/includes? (str v) "var(--ui-crumbs-divider)")] [sels k]))
        "and read by the mark between two steps, as its content alone")))

(deftest a-badge-paints-its-own-kind
  ;; The audits hold a badge's pair to its rule whichever family it paints, so each kind's
  ;; fill, ink and edge are named, in every environment.
  (let [kinds {".ui-badge--primary" "primary" ".ui-badge--success" "success" ".ui-badge--danger" "danger"
               ".ui-badge--warning" "warning" ".ui-badge--info" "info"}]
    (doseq [env environments :let [rules (in-env (leaf-rules) env)] [sel f] kinds]
      (is (= [(keyword f) (keyword (str "on-" f)) (keyword (str f "-border"))]
             [(resolved rules sel backgrounds) (resolved rules sel ["color"]) (resolved rules sel ["border-color"])])
          (str sel " at " (:width env) " " (:scheme env) " " (:motion env))))))

(defn- space-items
  "`v` cut at its whitespace outside any parentheses: a shorthand's values, as
  `calc(var(--x) - 1px)` is one value to a browser."
  [v]
  (loop [cs (seq (str/trim v)) depth 0 cur [] out []]
    (if-let [ch (first cs)]
      (cond (and (Character/isWhitespace ^char ch) (zero? depth))
            (recur (rest cs) depth [] (if (seq cur) (conj out (apply str cur)) out))
            (= ch \() (recur (rest cs) (inc depth) (conj cur ch) out)
            (= ch \)) (recur (rest cs) (max 0 (dec depth)) (conj cur ch) out)
            :else (recur (rest cs) depth (conj cur ch) out))
      (if (seq cur) (conj out (apply str cur)) out))))

(deftest nothing-is-pinned-to-a-physical-side
  ;; A page in a right-to-left language mirrors every inline start and end; a left or a
  ;; right stays put, on the wrong side. Top and bottom are not this rule's: no host
  ;; writes vertically.
  (let [decls (for [[sels ds] (leaf-rules) [k v] ds] [sels k v])
        four  #"^(margin|padding|inset|border-width|border-style|border-color)$"]
    (is (< 80 (count decls)) "witness: the declarations were read")
    (is (= ["0" "calc(var(--a) - 1px)" "0" "2px"] (space-items " 0 calc(var(--a) - 1px)  0 2px")) "witness: a calc() is one value")
    (is (= [] (for [[sels k v] decls
                    :when (or (re-find #"(^|-)(left|right)(-|$)" k)
                              (some #{"left" "right"} (str/split v #"\s+"))
                              (when (re-find four k) (let [t (space-items v)] (and (= 4 (count t)) (not= (t 1) (t 3))))))]
                [sels k v]))
        "every side is a logical one: inline start and end")))

(defn- input-states
  "Every combination of the states the kit styles on `.ui-input`, as one compound each. A
  `[type=…]` is which control it is, not a state it enters: `a-type-changes-no-states-colours`
  reads every state of each type the kit styles."
  []
  (let [states (distinct (for [[sels] (leaf-rules) s sels :let [[_ st] (re-matches #"\.ui-input((?::[a-z-]+(?:\([^)]*\))?|\[[^\]]*\])+)" s)] :when st
                               x (map first (re-seq state-re st)) :when (not (str/starts-with? x "[type="))] x))]
    (map #(str ".ui-input" (apply str %)) (reduce (fn [acc st] (concat acc (map #(conj % st) acc))) [[]] states))))

(deftest every-webkit-swatch-rule-has-its-firefox-twin
  ;; The browser checks run WebKit and Chromium only; Firefox, inside the browser floor, reads
  ;; the swatch through its own pseudo-element, which an engine's selector list would void.
  ;; Keyed by selector AND the conditions it applies under, so a twin moved under another
  ;; media query is a different rule, and read both ways, so a rule of one engine alone shows.
  (let [by-key (reduce (fn [m [sels decls _ _ conds]] (reduce #(update %1 [%2 conds] merge decls) m sels)) {} (leaf-rules))
        swatch (fn [engine] (filter (fn [[sel]] (and (str/includes? sel (str "::-" engine "-color-swatch")) (not (str/includes? sel "-wrapper")))) (keys by-key)))
        twin   (fn [[sel conds] from to] [(str/replace sel (str "::-" from "-color-swatch") (str "::-" to "-color-swatch")) conds])]
    (is (= 2 (count (swatch "webkit"))) (str "witness: the swatch's rules, at rest and disabled: " (vec (swatch "webkit"))))
    (is (= [] (for [k (swatch "webkit") :let [t (twin k "webkit" "moz")] :when (not= (by-key k) (by-key t))] [k (by-key k) t (by-key t)]))
        "a swatch rule says the same to Firefox, under the same conditions")
    (is (= [] (for [k (swatch "moz") :let [t (twin k "moz" "webkit")] :when (not (contains? by-key t))] k))
        "and Firefox has no swatch rule WebKit and Chromium lack")))

(deftest a-type-changes-no-states-colours
  (let [types  (set (for [[sels] (leaf-rules) s sels :let [[_ t] (re-find #"^\.ui-input\[type=\"([a-z]+)\"\]" s)] :when t] t))
        states (input-states)]
    (is (= #{"file" "color"} types) "witness: the types the kit styles on an input")
    (is (= #{":focus-visible" ":hover" ":where(:required)" ":user-valid" ":user-invalid" "[aria-invalid=\"true\"]" "[readonly]" ":disabled"}
           (set (for [s states x (map first (re-seq state-re (subs s (count ".ui-input"))))] x)))
        "witness: the eight states, named, and no type among them")
    (doseq [env environments :let [rules (in-env (leaf-rules) env)
                                   look (fn [s] (mapv #(resolved rules s %) [["color"] backgrounds ["border-color" "border"]]))]]
      (is (= ["hidden" "3rem"] [(cascaded rules ".ui-input[type=\"file\"]" ["overflow"]) (cascaded rules ".ui-input[type=\"color\"]" ["inline-size"])])
          (str "witness: the model reads a type's own rules " env))
      (is (= [] (for [t types s states :let [typed (str ".ui-input[type=\"" t "\"]" (subs s (count ".ui-input")))]
                      :when (not= (look typed) (look s))] [typed (look typed) (look s)]))
          (str "a file or a colour control takes every state's ink, ground and edge as any input does " env)))))

(deftest a-refused-control-keeps-its-danger-edge-in-every-state
  (doseq [env environments :let [rules (in-env (leaf-rules) env)]]
  (let [
        live  (remove #(str/includes? % ":disabled") (filter #(str/includes? % "[aria-invalid=\"true\"]") (input-states)))]
    (is (= 64 (count live)) (str "witness: the refused states — every combination of focus, hover, required, touched valid and invalid, read-only — a count measured once: " (vec live)))
    (is (= [] (for [s live :let [t (resolved rules s ["border-color" "border"])] :when (not= :danger-border t)] [s t]))
        (str "hovered, read-only or not, a refused control is edged in danger " env)))))

(deftest a-disabled-input-looks-disabled-in-every-state
  (doseq [env environments :let [rules (in-env (leaf-rules) env)]]
  (let [
        look  (fn [s] (mapv #(resolved rules s %) [["color"] backgrounds ["border-color" "border"]]))
        dead  (filter #(str/includes? % ":disabled") (input-states))]
    (is (= [:disabled-fg :disabled-bg :disabled-bg] (look ".ui-input:disabled")) "witness: the disabled look")
    (is (= 128 (count dead)) (str "witness: the disabled states, every combination of the seven others, a count measured once: " (count dead)))
    (is (= [] (for [s dead :let [l (look s)] :when (not= l (look ".ui-input:disabled"))] [s l]))
        (str "no hover, refusal or read-only shows through a disabled control " env)))))

(deftest a-plaintext-field-shows-the-ground-beneath-with-no-edge-but-a-refusals
  (let [p      ".ui-input--plaintext[readonly]"
        states (map #(str p (subs % (count ".ui-input"))) (input-states))
        has?   (fn [s xs] (some #(str/includes? s %) xs))
        ;; Read-only is barred from constraint validation: :user-valid and :user-invalid never
        ;; match it, so their edges are not this control's states.
        judged [":user-valid" ":user-invalid"]]
    (is (contains? (set (selectors-implied (str p ":hover"))) ".ui-input:hover") "witness: the model sees a plaintext control as a hovered input")
    (is (= 256 (count states)) "witness: every combination of the eight states the kit styles on an input")
    (doseq [env environments :let [rules (in-env (leaf-rules) env)]]
      (testing env
        (is (= :primary-border (resolved rules ".ui-input:hover" ["border-color" "border"])) "witness: an input hovered draws an edge")
        (is (= [:surface-alt :on-surface-alt] [(resolved rules ".ui-input[readonly]" backgrounds) (resolved rules ".ui-input[readonly]" ["color"])])
            "witness: a read-only input has a ground and an ink of its own")
        (let [clear (remove #(has? % (conj judged "[aria-invalid" ":disabled")) states)]
          (is (= 16 (count clear)) "witness: the plaintext states with no refusal, a count measured once")
          (is (= [] (for [s clear :let [v (cascaded rules s ["border-color" "border"])] :when (not= "transparent" v)] [s v]))
              "hovered or focused, it draws no edge"))
        (let [refused (filter #(str/includes? % "[aria-invalid=\"true\"]") (remove #(has? % (conj judged ":disabled")) states))]
          (is (= 16 (count refused)) "witness: the refused ones")
          (is (= [] (for [s refused :let [t (resolved rules s ["border-color" "border"])] :when (not= :danger-border t)] [s t]))
              "a server's refusal edges it in danger, hovered or not"))
        (let [live (remove #(str/includes? % ":disabled") states)]
          (is (= [] (for [s live :let [l [(cascaded rules s backgrounds) (resolved rules s ["color"])]] :when (not= ["transparent" :text-muted-strong] l)] [s l]))
              "it paints no ground, so the page's shows, and its value in the ink audited on all three"))
        (let [look (fn [s] (mapv #(resolved rules s %) [["color"] backgrounds ["border-color" "border"]]))]
          (is (= [] (for [s (filter #(str/includes? % ":disabled") states) :when (not= (look s) [:disabled-fg :disabled-bg :disabled-bg])] [s (look s)]))
              "disabled, it looks disabled like any input"))))))

(deftest an-input-and-a-button-share-one-box
  ;; Only the declarations are compared: a browser alone measures pixels.
  (doseq [env environments :let [rules (in-env (leaf-rules) env)]]
  (let [box   (fn [s] [(cascaded rules s ["font-size"]) (cascaded rules s ["line-height"])
                       (some-> (cascaded rules s ["padding-block" "padding"]) (str/split #"\s+") first)
                       (some-> (cascaded rules s ["border-width" "border"]) (str/split #"\s+") first)
                       (cascaded rules s ["height" "min-height"])])]
    (is (= ["var(--ui-font-size-base)" "1.25" "var(--ui-spacing-sm)" "1px" nil] (box ".ui-btn")) "witness: the button's box")
    (is (= (box ".ui-btn") (box ".ui-input")) (str "an inline input sits level with the button beside it " env))
    (is (= ["var(--ui-font-size-sm)" "var(--ui-spacing-xs)"] ((juxt first #(nth % 2)) (box ".ui-btn--sm"))) "witness: a small button's box")
    (doseq [z ["sm" "lg"]]
      (is (= (box (str ".ui-btn--" z)) (box (str ".ui-input--" z))) (str "and a " z " input with a " z " button " env))))))

(deftest a-control-shows-a-refusal-only-once-touched-or-when-the-server-refused-it
  ;; :invalid paints an empty required field red before anybody reached it; :user-invalid
  ;; waits for the person to leave it, and the server's aria-invalid is the other door.
  (let [edged (fn [t] (set (for [[sels decls] (leaf-rules) s sels :when (str/starts-with? s ".ui-input")
                                 :when (= t (palette-var (get decls "border-color"))) ] s)))]
    (is (= #{".ui-input:user-invalid" ".ui-input[aria-invalid=\"true\"]"} (edged :danger-border))
        "danger: once the person left it invalid, or when the server refused it")
    (is (= #{".ui-input:where(:required):user-valid"} (edged :success-border))
        "success: only a required control the person filled validly")
    (is (= [] (for [[sels] (leaf-rules) s sels :when (re-find #"(?<!user-):(in)?valid\b" s)] s))
        "never :invalid or :valid, which hold before the person touched anything")))

(def ^:private indicators
  "Each mark the kit draws on a track of its own, as [track mark]: it must read against the
  track at 3:1, an audited pair, like an edge against its canvas. Chromium and WebKit draw a
  progress or meter's track as a pseudo-element; Gecko draws it as the element."
  ;; A switch is a .ui-check too, whose rule paints its checked track; its knob is a border.
  [[".ui-check" ".ui-switch::before"] [".ui-check:checked" ".ui-switch:checked::before"]
   [".ui-progress--striped::-webkit-progress-bar" ".ui-progress--striped::-webkit-progress-value"]
   [".ui-progress--striped" ".ui-progress--striped::-moz-progress-bar"]
   [".ui-meter::-webkit-meter-bar" ".ui-meter::-webkit-meter-optimum-value"]
   [".ui-meter::-webkit-meter-bar" ".ui-meter::-webkit-meter-suboptimum-value"]
   [".ui-meter::-webkit-meter-bar" ".ui-meter::-webkit-meter-even-less-good-value"]
   [".ui-meter" ".ui-meter:-moz-meter-optimum::-moz-meter-bar"]
   [".ui-meter" ".ui-meter:-moz-meter-sub-optimum::-moz-meter-bar"]
   [".ui-meter" ".ui-meter:-moz-meter-sub-sub-optimum::-moz-meter-bar"]])

(def ^:private motion-props #{"transition" "transition-property" "animation" "animation-name"})

(deftest every-motion-stops-where-the-reader-asked-for-none
  ;; WCAG 2.3.3: what moves on its own, or as it changes, keeps still for a reader who said
  ;; so. Read per selector, through the cascade, in every width and scheme with reduce.
  (let [moving (distinct (for [[sels decls _ _ conds] (leaf-rules)
                               :when (not-any? #(str/includes? % "prefers-reduced-motion") conds)
                               s sels [k v] decls :when (motion-props k) :when (not= "none" v)] [s k]))]
    (is (= 23 (count moving)) (str "witness: what moves — the button, a file's button, the fades of the dialog, the menu, the popover, the tooltip and the toast, the switch's knob, the floating label, the icon link's arrow, the progress stripes twice and twice more with no value, the spinner and the placeholder; then a navbar link's and a dropdown toggle's ink, a link's rail (the toggle draws none since the hover ground), and the dropdown's caret; then N5a's growing dot; then N5g's fading slide; then N5h's sweeping bar with no value; a count measured once: " (vec moving)))
    (doseq [env environments :when (= :reduce (:motion env)) :let [rules (in-env (leaf-rules) env)] [s k] moving]
      (is (= "none" (cascaded rules s [k])) (str s " still has " k " where reduced motion was asked for, " (:width env) " " (:scheme env))))))

(deftest every-animation-names-keyframes-the-kit-defines
  (let [frames (into (:keyframes kit-parsed) (:keyframes utilities-parsed))
        named  (distinct (for [[_ decls] (leaf-rules) [k v] decls :when (#{"animation" "animation-name"} k) :when (not= "none" v)]
                           (first (str/split v #"\s+"))))]
    (is (= #{"ui-stripes" "ui-spin" "ui-glow" "ui-grow" "ui-sweep"} frames) "witness: the kit's keyframes")
    (is (= [] (remove frames named)) "an animation naming nothing defined runs nothing, and says nothing")))

(deftest every-indicator-reads-against-its-track
  (let [drawn (set (for [[sels decls] (leaf-rules) s sels :when (str/includes? s "::") :when (not (backdrops s))
                         :when (str/starts-with? s ".ui-") :when (palette-var (get decls "background-color"))] s))]
    (is (= drawn (set (filter drawn (mapcat identity indicators))))
        (str "every pseudo-element the kit paints a ground on is a track or mark here, so a new one is decided: " (vec (sort drawn))))
    (doseq [env environments :let [rules (in-env (leaf-rules) env)] [track mark] indicators
            :let [t (resolved rules track backgrounds) m (or (resolved rules mark ["border-color" "border"]) (resolved rules mark backgrounds))]]
      (testing (str track " " env)
        (is (and t m) (str "witness: both resolve to a palette token " [t m]))
        (is (#{:ui :aa :aaa} (port-audited [t m])) (str [t m] " is an audited pair"))
        (is (= [] (take 3 (for [[who tokens] @corpus-themes [scheme i] [[:light 0] [:dark 1]]
                                :let [r (o/contrast (get-in tokens [t i]) (get-in tokens [m i]))] :when (< r 3.0)]
                            [who scheme (format "%.2f" r)])))
            "at 3:1 on every palette of the corpus")))))

(deftest the-sweeping-bar-reads-against-its-track
  ;; N5h: a progress with no value draws its segment as a gradient on its own ground, a pair
  ;; `indicators`' pseudo-element entries cannot name. Where motion is allowed, the segment's
  ;; colour, read from the gradient the cascade gives the bar, reads against that ground at
  ;; 3:1, an audited pair, on every palette of the corpus.
  (let [sel ".ui-progress:not(.ui-progress--striped, .ui-progress--animated):indeterminate"]
    (doseq [env environments :when (= :no-preference (:motion env))
            :let [rules  (in-env (leaf-rules) env)
                  ground (palette-var (cascaded rules sel ["background-color"]))
                  stops  (distinct (map palette-var (first (gradients (or (cascaded rules sel ["background-image"]) "none")))))
                  seg    (first stops)]]
      (testing (str (:width env) " " (:scheme env))
        (is (and ground seg (= 1 (count stops))) (str "witness: one ground and one segment colour, palette tokens " [ground stops]))
        ;; DELIBERATE: the witness above already reds a missing token; this only spares a throw.
        (when (and ground seg)
          (is (#{:ui :aa :aaa} (port-audited [ground seg])) (str [ground seg] " is an audited pair"))
          (is (= [] (take 3 (for [[who tokens] @corpus-themes [scheme i] [[:light 0] [:dark 1]]
                                  :let [r (o/contrast (get-in tokens [ground i]) (get-in tokens [seg i]))] :when (< r 3.0)]
                              [who scheme (format "%.2f" r)])))
              "at 3:1 on every palette of the corpus"))))))

(deftest screen-reader-text-is-hidden-from-the-eye-and-not-from-the-reader
  (let [d (some (fn [[sels decls]] (when (= [".ui-sr-only"] sels) decls)) (leaf-rules))]
    (is (= {"position" "absolute" "width" "1px" "height" "1px" "overflow" "hidden" "clip" "rect(0, 0, 0, 0)"}
           (select-keys d ["position" "width" "height" "overflow" "clip"]))
        "out of the flow, one pixel (a zero-sized box some readers skip), clipped")
    (is (= {} (select-keys d ["display" "visibility" "content-visibility" "opacity"]))
        "never what hides it from a screen reader as well")
    (is (= [] (for [[sels decls] (leaf-rules) s sels :when (str/includes? s "ui-sr-only") :when (not= [".ui-sr-only"] sels)] [sels decls]))
        "and no other rule reaches it")))

(deftest a-region-that-scrolls-contains-what-it-hides
  ;; Text hidden for the eye is `position: absolute`; with no positioned ancestor its box
  ;; is placed against the page, escapes the region's clip, and widens the page (measured:
  ;; 366px on a 360px phone, a confirm's subject inside a scrolling table).
  (let [scrolling (for [[sels decls] (leaf-rules) s sels
                        :when (some #(re-find #"\b(auto|scroll)\b" (str (get decls %))) ["overflow" "overflow-x" "overflow-y"])]
                    [s (get decls "position")])]
    (is (seq scrolling) "witness: a rule that scrolls was found")
    (is (= [] (remove (fn [[_ p]] (#{"relative" "absolute" "fixed" "sticky"} p)) scrolling))
        "each is positioned, so what it holds is clipped by it")))

(def ^:private bootstrap
  "Bootstrap 5.3.8's utilities and grid (MIT; test/resources/bootstrap-5.3.8, downloaded with
  the user's permission), read by this test's own parser."
  (delay (parse-css (str/replace (str (slurp (io/file "test/resources/bootstrap-5.3.8/bootstrap-utilities.css")) "\n"
                                      (slurp (io/file "test/resources/bootstrap-5.3.8/bootstrap-grid.css")))
                                 #"(?s)/\*.*?\*/" ""))))

(def ^:private bootstrap-widths
  "Bootstrap's breakpoints on basaku's, by the user's decision."
  {"576px" "40em" "768px" "48em" "992px" "64em" "1200px" "80em" "1400px" "96em"})

(def ^:private logical-properties
  "Bootstrap's physical sides on the logical ones: start and end are inline, top and bottom stay."
  {"margin-left" "margin-inline-start" "margin-right" "margin-inline-end" "padding-left" "padding-inline-start"
   "padding-right" "padding-inline-end" "left" "inset-inline-start" "right" "inset-inline-end"
   "border-left" "border-inline-start" "border-right" "border-inline-end"
   "border-top-left-radius" "border-start-start-radius" "border-top-right-radius" "border-start-end-radius"
   "border-bottom-right-radius" "border-end-end-radius" "border-bottom-left-radius" "border-end-start-radius"})

(def ^:private logical-values {"float" {"left" "inline-start" "right" "inline-end"} "text-align" {"left" "start" "right" "end"}})

(def ^:private kit-values
  "Bootstrap's values on the kit's, by the properties each table applies to. A value no table
  names is compared as it is."
  (let [spacing #{"margin" "margin-top" "margin-bottom" "margin-inline" "margin-inline-start" "margin-inline-end"
                  "padding" "padding-top" "padding-bottom" "padding-inline" "padding-inline-start" "padding-inline-end"
                  "gap" "row-gap" "column-gap"}
        radius  #{"border-radius" "border-start-start-radius" "border-start-end-radius" "border-end-end-radius" "border-end-start-radius"}
        rgba    (fn [kind suffix] (str "rgba(var(--bs-" kind "-rgb), var(--bs-" suffix "))"))]
    [[spacing {"0.25rem" "var(--ui-spacing-xs)" "0.5rem" "var(--ui-spacing-sm)" "1rem" "var(--ui-spacing-md)"
               "1.5rem" "var(--ui-spacing-lg)" "3rem" "var(--ui-spacing-xl)"}]
     ;; Six of basaku's sizes top down; Bootstrap's fs-5 and fs-6 land a step lower (base, sm).
     [#{"font-size"} {"calc(1.375rem + 1.5vw)" "var(--ui-font-size-xxxl)" "calc(1.325rem + 0.9vw)" "var(--ui-font-size-xxl)"
                      "calc(1.3rem + 0.6vw)" "var(--ui-font-size-xl)" "calc(1.275rem + 0.3vw)" "var(--ui-font-size-lg)"
                      "1.25rem" "var(--ui-font-size-base)" "1rem" "var(--ui-font-size-sm)"}]
     [#{"font-weight"} {"300" "var(--ui-font-weight-light)" "400" "var(--ui-font-weight-regular)" "500" "var(--ui-font-weight-medium)"
                        "600" "var(--ui-font-weight-semibold)" "700" "var(--ui-font-weight-bold)"}]
     [#{"line-height"} {"1" "var(--ui-line-height-none)" "1.25" "var(--ui-line-height-tight)" "1.5" "var(--ui-line-height-normal)" "2" "var(--ui-line-height-loose)"}]
     [radius {"var(--bs-border-radius)" "var(--ui-radius-md)" "var(--bs-border-radius-sm)" "var(--ui-radius-sm)"
              "var(--bs-border-radius-lg)" "var(--ui-radius-lg)" "var(--bs-border-radius-xl)" "var(--ui-radius-xl)"
              "var(--bs-border-radius-pill)" "var(--ui-radius-full)"}]
     [#{"box-shadow"} {"var(--bs-box-shadow)" "var(--ui-shadow-md)" "var(--bs-box-shadow-sm)" "var(--ui-shadow-sm)" "var(--bs-box-shadow-lg)" "var(--ui-shadow-lg)"}]
     [#{"border-width"} {"1px" "var(--ui-border-width-default)" "2px" "var(--ui-border-width-thick)"}]
     [#{"border" "border-top" "border-bottom" "border-inline-start" "border-inline-end"}
      {"var(--bs-border-width) var(--bs-border-style) var(--bs-border-color)" "var(--ui-border-width-default) solid var(--ui-border-strong)"}]
     ;; A fixed bar is the kit's banner, a sticky one its sticky.
     [#{"z-index"} {"1030" "var(--ui-z-index-banner)" "1020" "var(--ui-z-index-sticky)"}]
     [#{"font-family"} {"var(--bs-font-monospace)" "var(--ui-font-family-mono)"}]
     [#{"transform"} {"var(--bs-icon-link-transform, translate3d(0.25em, 0, 0))" "translate3d(0.25em, 0, 0)"}]
     ;; The colours: each to the audited token the restricted utilities paint.
     [#{"color"} (into {"var(--bs-secondary-color)" "var(--ui-text-muted)" "var(--bs-emphasis-color)" "var(--ui-text-muted-strong)"}
                       (for [[k ink] [["primary" "link"] ["success" "success-ink"] ["info" "info-ink"] ["warning" "warning-ink"] ["danger" "danger-ink"]]]
                         [(rgba k "text-opacity") (str "var(--ui-" ink ")")]))]
     [#{"text-decoration-color"} (into {"rgba(var(--bs-link-color-rgb), var(--bs-link-opacity, 0.5))" "currentcolor"}
                                       (for [[k ink] [["primary" "link"] ["success" "success-ink"] ["info" "info-ink"] ["warning" "warning-ink"] ["danger" "danger-ink"]]]
                                         [(rgba k "link-underline-opacity") (str "var(--ui-" ink ")")]))]
     [#{"background-color"} {(rgba "body-bg" "bg-opacity") "var(--ui-background)" (rgba "secondary-bg" "bg-opacity") "var(--ui-surface-alt)"
                             (rgba "tertiary-bg" "bg-opacity") "var(--ui-surface)"}]
     [#{"border-color"} (into {} (for [k ["primary" "secondary" "success" "info" "warning" "danger"]] [(rgba k "border-opacity") (str "var(--ui-" k "-border)")]))]]))

(defn- canonical-condition [c] (str/replace (str/trim c) #":\s+" ":"))
(defn- canonical-selector [s] (-> (str/trim s) (str/replace #"\s*>\s*" ">") (str/replace #"\s+" " ")))

(defn- normalised
  "One Bootstrap declaration block as the kit writes it: `!important` dropped (a utility wins
  by its layer); vendor prefixes and Bootstrap's own custom properties dropped (the floor
  browsers need none, and the kit declares none); physical sides made logical, a start and
  an end of one value folded into the `-inline` shorthand; then each value through
  `kit-values`."
  [decls]
  (let [d (into {} (for [[k v] decls :when (not (str/starts-with? k "-"))]
                     [(logical-properties k k) (str/trim (str/replace v #"\s*!important$" ""))]))
        d (into {} (for [[k v] d] [k (get-in logical-values [k v] v)]))
        d (reduce (fn [d base] (let [s (str base "-inline-start") e (str base "-inline-end")]
                                 (if (and (contains? d s) (= (d s) (d e))) (-> d (dissoc s e) (assoc (str base "-inline") (d s))) d)))
                  d ["margin" "padding" "inset"])]
    (into {} (for [[k v] d] [k (or (some (fn [[props table]] (when (props k) (table v))) kit-values) v)]))))

(defn- first-class [sel] (second (re-find #"^\.(-?[a-zA-Z][\w-]*)" (str/trim sel))))

(defn- by-class
  "Each class that opens a selector, with the set of `[conditions selector declarations]` of
  every rule it opens."
  [rows]
  (reduce (fn [m [c row]] (update m c (fnil conj #{}) row)) {} rows))

(defn- bootstrap-view []
  (by-class (for [{:keys [selectors decls conditions]} (:rules @bootstrap) s selectors :let [c (first-class s)] :when c
                  :let [conds (mapv #(canonical-condition (str/replace % #"(min-width:\s*)(\d+px)" (fn [[_ p w]] (str p (bootstrap-widths w w))))) conditions)]
                  ;; RFS's fluid caps: basaku's sizes grow by their own variables.
                  :when (not (and (= ["@media (min-width:80em)"] conds) (= #{"font-size"} (set (keys decls)))))]
              [c [conds (canonical-selector (-> s (str/replace #"\.bi(?![\w-])" "svg") (str/replace #"\.(-?[a-zA-Z][\w-]*)" ".ui-$1")))
                  (normalised decls)]])))

(defn- kit-view []
  (by-class (for [{:keys [selectors decls conditions]} (:rules utilities-parsed) s selectors :let [c (first-class s)] :when c]
              [c [(mapv canonical-condition conditions) (canonical-selector s) decls]])))

(def ^:private infixes [nil "sm" "md" "lg" "xl" "xxl"])
(defn- bs [prefix bp v] (str prefix (when bp (str "-" bp)) (when (some? v) (str "-" v))))

(def ^:private deviations
  "Every Bootstrap class the kit does not generate as `ui-<name>` with Bootstrap's
  declarations under the stated normalisation: `[:absent why]`, not generated; `[:reshaped
  why]`, generated differently; `[:renamed to why]`, generated under another name."
  (let [k      (fn [kind why classes] (for [c classes] [c [kind why]]))
        colours ["primary" "secondary" "success" "info" "warning" "danger" "light" "dark"]]
    (into {}
      (concat
        (k :absent "no ink of that colour is audited at AA on every canvas a background utility paints"
           (concat (map #(str "text-" %) ["secondary" "light" "dark" "black" "white" "body" "black-50" "white-50" "body-tertiary"])
                   (map #(str "text-" % "-emphasis") colours)))
        (k :absent "inherit is no palette token, and every colour the kit writes is one" ["text-reset"])
        (k :absent "an opacity of a colour: the palette has no alpha tokens, and the kit declares no custom property"
           (concat (map #(str "text-opacity-" %) [25 50 75 100])
                   (map #(str "bg-opacity-" %) [10 25 50 75 100])
                   (map #(str "border-opacity-" %) [10 25 50 75 100])
                   (for [v [10 25 50 75 100] h ["" "-hover"]] (str "link-opacity-" v h))
                   (for [v [0 10 25 50 75 100] h ["" "-hover"]] (str "link-underline-opacity-" v h))
                   ["link-underline"]))
        (k :absent "a background utility paints a neutral canvas alone; a fill comes with its audited ink through ui-text-bg-*"
           (concat (map #(str "bg-" %) (concat colours ["black" "white"])) (map #(str "bg-" % "-subtle") colours)))
        (k :absent "transparent is no palette token" ["bg-transparent"])
        (k :absent "a gradient is no palette token" ["bg-gradient"])
        (k :absent "no audited edge of that colour" (concat (map #(str "border-" %) ["light" "dark" "black" "white"]) (map #(str "border-" % "-subtle") colours)))
        (k :absent "no link ink of that colour is audited on every canvas"
           (concat (map #(str "link-" %) ["secondary" "light" "dark" "body-emphasis"]) (map #(str "link-underline-" %) ["secondary" "light" "dark"])))
        (k :absent "the kit has one focus ring, in the audited focus colour" (map #(str "focus-ring-" %) colours))
        (k :absent "a light fill is a canvas: ui-bg-* paints it, and ui-text-* inks it" ["text-bg-light"])
        (k :absent "basaku's radii stop at xl and full" (cons "rounded-5" (map #(str "rounded-" % "-5") ["top" "end" "bottom" "start"])))
        (k :reshaped "the fill's own audited ink, not Bootstrap's fixed black or white" (map #(str "text-bg-" %) ["primary" "secondary" "success" "info" "warning" "danger" "dark"]))
        (k :reshaped "no hover ink in the palette: the link keeps its audited ink when hovered" (map #(str "link-" %) ["primary" "success" "info" "warning" "danger"]))
        (k :reshaped "the kit's one ring, both bands, on :focus-visible" ["focus-ring"])
        (k :reshaped "the platform's aspect-ratio, not a padding through a custom property" ["ratio" "ratio-1x1" "ratio-4x3" "ratio-16x9" "ratio-21x9"])
        (k :reshaped "an audited edge colour at full opacity, not currentcolor at a quarter" ["vr"])
        (k :reshaped "a region that scrolls is positioned, so what it hides is clipped by it" (for [p ["overflow" "overflow-x" "overflow-y"] v ["auto" "scroll"]] (str p "-" v)))
        (k :reshaped "a shadow keeps the focus ring's halo beneath it when its element is focused" ["shadow" "shadow-sm" "shadow-lg" "shadow-none"])
        (k :reshaped "a container is bounded at basaku's breakpoints, as wide as the one it reached, its gutters the kit's spacing"
           (concat ["container" "container-fluid"] (map #(str "container-" %) (rest infixes))))
        (k :reshaped "a twelve-track CSS grid, not a flex row with negative margins: a span is grid-column-end, an offset grid-column-start, a gutter the gap"
           (concat (for [bp infixes v (cons "auto" (range 1 13))] (bs "col" bp v))
                   (for [bp infixes n (range (if bp 0 1) 12)] (bs "offset" bp n))
                   (for [p ["g" "gx" "gy"] bp infixes n (range 6)] (bs p bp n))))
        [["row" [:renamed "ui-layout" "ui-row is the kit's rows component"]]]
        (for [bp infixes v (cons "auto" (range 1 7))] [(bs "row-cols" bp v) [:renamed (str "ui-" (bs "layout-cols" bp v)) "ui-row is the kit's rows component"]])))))

(def ^:private extras
  "Every class the utilities generate that Bootstrap has not, with no Bootstrap name to take:
  the neutral canvases past Bootstrap's three, so a background utility reaches each."
  #{"ui-bg-surface" "ui-bg-surface-alt"})

(deftest every-bootstrap-utility-is-the-kits-or-a-named-deviation
  (let [bv (bootstrap-view) kv (kit-view)
        unmatched (set (for [[c rows] bv :when (not= rows (get kv (str "ui-" c)))] c))
        renamed (set (for [[_ [kind to]] deviations :when (= :renamed kind)] to))]
    (is (= 1705 (count bv)) (str "witness: the classes that open a Bootstrap selector, a count measured once: " (count bv)))
    (is (= 444 (count deviations)) "witness: the deviations, counted")
    (is (= #{} (set (remove (set (keys bv)) (keys deviations)))) "every deviation names a class Bootstrap has")
    (is (= (set (keys deviations)) unmatched)
        (str "every class Bootstrap has is the kit's, equal after normalisation, or a named deviation. Unnamed: "
             (vec (sort (remove (set (keys deviations)) unmatched))) " — named but equal: " (vec (sort (remove unmatched (keys deviations))))))
    (doseq [[c [kind to]] deviations]
      (case kind
        :absent   (is (nil? (get kv (str "ui-" c))) (str c " is absent, as its deviation says"))
        :reshaped (is (seq (get kv (str "ui-" c))) (str c " is generated, reshaped, as its deviation says"))
        :renamed  (is (and (nil? (get kv (str "ui-" c))) (seq (get kv to))) (str c " is generated as " to ", and only so"))))
    (is (= extras (set (remove (into renamed (map #(str "ui-" %) (keys bv))) (keys kv))))
        "and the utilities generate nothing else but the named extras")))


(deftest every-colour-utility-combination-is-an-audited-pair-in-every-palette
  ;; A host may put any text utility on any background utility, on one element: each such
  ;; pair, and each fill with its own ink, must be one basaku audits for text and must read
  ;; at 4.5 in every palette it was measured in, light and dark.
  (let [single  (for [{:keys [selectors decls conditions]} (:rules utilities-parsed) s selectors
                      :when (empty? conditions) :when (re-matches #"\.ui-[\w-]+" s)] [s decls])
        token   (fn [d k] (palette-var (get d k)))
        inks    (vec (for [[s d] single :when (token d "color") :when (not (token d "background-color"))] [s (token d "color")]))
        grounds (vec (for [[s d] single :when (token d "background-color") :when (not (token d "color"))] [s (token d "background-color")]))
        fills   (vec (for [[s d] single :when (token d "color") :when (token d "background-color")] [s [(token d "background-color") (token d "color")]]))
        canvases (remove (fn [[s]] (= ".ui-vr" s)) grounds)
        pairs   (distinct (concat (for [[_ ink] inks [_ bg] canvases] [bg ink]) (map second fills)))
        palettes (map second @corpus-themes)]
    (is (= [13 6 7] (mapv count [inks grounds fills])) "witness: thirteen text utilities, six backgrounds, seven fills")
    (is (= [".ui-vr"] (remove #(str/starts-with? % ".ui-bg-") (map first grounds)))
        "the one background that is no canvas: a rule, which paints no text")
    (is (= #{:background :surface :surface-alt} (set (map second canvases)))
        "the canvases are the three neutral surfaces every edge is audited on, and only those")
    (is (= 65 (* (count inks) (count canvases))) "witness: the class combinations a host can write")
    (is (= 28 (count pairs)) "witness: seven inks on three canvases, and seven fills")
    (is (= 291 (count palettes)) "witness: the corpus's 90 seeds and 201 option cases")
    (is (= [] (remove #(#{:aa :aaa} (port-audited %)) pairs)) "each an audited text pair")
    (is (= [] (take 6 (for [[bg fg] pairs t palettes [scheme i] [[:light 0] [:dark 1]]
                            :let [r (o/contrast (get-in t [bg i]) (get-in t [fg i]))]
                            :when (< r (if (= :aaa (port-audited [bg fg])) 7.0 4.5))]
                        [bg fg scheme (format "%.2f" r)])))
        "and each reads at its rule in every palette, light and dark")))

(deftest every-border-utility-is-a-visible-edge-on-every-background-utility
  ;; A border a host writes beside a background a host writes, on one element: the edge
  ;; must read at 3:1 there, or the box it draws is not seen.
  (let [single (for [{:keys [selectors decls conditions]} (:rules utilities-parsed) s selectors
                     :when (empty? conditions) :when (re-matches #"\.ui-[\w-]+" s)] [s decls])
        edge   (fn [d] (some #(palette-var (get d %)) ["border-color" "border" "border-top" "border-inline-start" "border-bottom" "border-inline-end"]))
        borders (distinct (for [[s d] single :when (str/starts-with? s ".ui-border") :let [t (edge d)] :when t] t))
        grounds (distinct (for [[s d] single :when (str/starts-with? s ".ui-bg-") :let [t (palette-var (get d "background-color"))] :when t] t))
        palettes (map second @corpus-themes)]
    (is (seq borders) "witness: border colours were found")
    (is (= #{:background :surface :surface-alt} (set grounds)) "witness: the backgrounds")
    (is (= [] (for [b borders g grounds :when (not= :ui (port-audited [g b]))] [g b])) "each an audited edge pair")
    (is (= [] (for [b borders g grounds t palettes [scheme i] [[:light 0] [:dark 1]]
                    :let [r (o/contrast (get-in t [g i]) (get-in t [b i]))] :when (< r 3.0)] [g b scheme r]))
        "and each at 3:1 in every palette, light and dark")))

(def ^:private req
  {::security/csrf-stored true :anti-forgery-token "T" ::security/csrf-used (volatile! false)
   :wb/tr (fn [k args] (str k args))})

(def ^:private fixtures
  "Every component, drawn with everything it can make focusable."
  {'button    [(ui/button "x") (ui/button {:variant :primary} "x") (ui/button {:variant :outline-danger :block? true} "x") (ui/button {:variant :link} "x")]
   'toggle-button [(ui/toggle-button req "/a" {:label "x" :pressed? true})]
   'button-group [(ui/button-group {:label "g"} (ui/button "a") (ui/action req "/a" {:label "b"}))]
   'close-button [(ui/close-button req)]
   'link-button [(ui/link-button "/a" {:variant :primary} "x") (ui/link-button "/f.csv" {:download? true} "x")]
   'action    [(ui/action req "/a" {:label "x" :hidden {:a 1}})]
   'confirm   [(ui/confirm req "/a" {:label "x" :confirm-label "y"})]
   'empty     [(ui/empty "x")]
   'pairs     [(ui/pairs [["a" "b"]])]
   'time      [(ui/time (java.time.LocalDate/of 2026 1 15) "x")]
   'page-head [(ui/page-head {:title "t" :subtitle "s" :actions [(ui/link-button "/a" "x")]})]
   'crumbs    [(ui/crumbs req {:items [["/a" "A"] [nil "B"]]})]
   'tabs-nav  [(ui/tabs-nav req {:label "S" :items [["/a" "A"] ["/b" "B"]] :current "/a"}) (ui/tabs-nav req {:label "P" :items [["/a" "A"]] :current "/a" :style :pills :fill? true})]
   'list-group [(ui/list-group {:items [["/a" "A"] ["/b" "B"] [nil "C"]] :current "/a"})]
   'secret    [(ui/secret req {:id "s" :label "S" :value "v"})]
   'sentence  [(ui/sentence {:wb/tr (wb/translator {:default-locale :en :dict {:en {:k {:d "Due %1"}}}} [:en])} :k/d (ui/time 0 "x"))]
   'thread    [(ui/thread (ui/message {:meta "m"} "x"))]
   'message   [(ui/message {:meta "m"} "x")]
   'post-form [(ui/post-form req "/a" (ui/button "x"))]
   'field     (concat (for [t [nil "select" "textarea" "file" "checkbox" "radio" "switch" "range"]] (ui/field req {:id "f" :label "F" :type t :options [["a" "A"]] :error :e :hint "h" :required? true}))
                      [(ui/field req {:id "f" :label "F" :floating? true :attrs {:placeholder "p"}}) (ui/field req {:id "f" :label "F" :before "€" :after (ui/button "x")})])
   'input-group [(ui/input-group {:before "€"} [:input {:class "ui-input"}])]
   'notice    [(ui/notice req :ok "x")]
   'icon      [(ui/icon req :lucide/x) (ui/icon req :lucide/info {:label "About" :tone :info :flip? true})]
   'table     [(ui/table {:caption "c" :head ["h"] :rows [["a"]] :row-header? true :scroll-label "s"})]
   'rows      [(ui/rows (ui/row "x"))]
   'row       [(ui/row "x")]
   'pager     [(ui/pager req {:previous "/a" :next "/b" :where "w" :pages [["/a" 1] ["/b" 2]] :current 2})]
   'badge     [(ui/badge :info "x")]
   'card      [(ui/card "x")]
   'card-group [(ui/card-group (ui/card {:image {:src "/i.png" :alt "i"} :nav (ui/tabs-nav req {:label "C" :items [["/a" "A"]]})} "x") (ui/card "y"))]
   'figure    [(ui/figure {:image {:src "/i.png" :alt "i"} :caption "c"})]
   'collapse  [(ui/collapse {:summary "s" :name "g"} "x")]
   'accordion [(ui/accordion {:items [["a" "x"] ["b" "y"]] :name "g" :open 0})]
   'scroller  [(ui/scroller {:label "s"} "a" "b")]
   'alert     [(ui/alert req :ok {:heading "h" :dismiss-href "/a"} "x")]
   'progress  [(ui/progress {:label "p" :value 1})]
   'meter     [(ui/meter {:label "m" :value 0.5})]
   'spinner   [(ui/spinner req)]
   'placeholder [(ui/placeholder req)]
   'dialog    [(ui/dialog req {:id "d" :title "t" :scrollable? true :footer (ui/button "x")} "x")]
   'dialog-button [(ui/dialog-button {:dialog "d"} "x")]
   'offcanvas [(ui/offcanvas req {:id "o" :title "t" :side :end} "x")]
   'dropdown  [(ui/dropdown {:id "m" :label "m" :items [["/a" "A"] [nil (ui/action req "/a" {:label "b"})]]})]
   'popover   [(ui/popover {:id "p" :label "p" :title "t"} "x")]
   'tooltip   [(ui/tooltip {:id "tt" :text "t"} (ui/button {:type "button"} "x"))]
   'toasts    [(ui/toasts (ui/toast req {:kind :ok :timeout-ms 5000} "x"))]
   'toast     [(ui/toast req {:kind :error :heading "h"} "x")]
   'carousel  [(ui/carousel req {:label "c" :slides ["a" "b"] :interval-ms 5000})]
   'scrollspy [(ui/scrollspy {:label "s" :items [["#a" "A"] ["#b" "B"]]})]
   'sidenav   [(ui/sidenav req {:label "Site" :current "/b" :items [["/a" "A"] [:header "H"] ["/b" "B"] [:group "G" [["/c" "C"]]]]})]
   'navbar-link [(ui/navbar-link ["/x" "X" {:id "x"}] {:oob? true})]
   'navbar    [(ui/navbar req {:id "n" :brand ["/" "B"] :label "Main" :current "/a" :sticky? true :end (ui/button "x")
                               :items [["/a" "A"] ["/b" "B" {:id "b"}] [nil (ui/dropdown {:id "nm" :label "More" :items [["/c" "C"]]})]
                                       [nil [:a {:href "/r" :hx-swap-oob "true"} "R"]]]})]})

(defn- elements
  "Every element of a Hiccup tree as [tag attrs classes ancestors' classes]."
  [node ancestors]
  (cond (and (vector? node) (keyword? (first node)))
        (let [[t & more] node
              [_ tag cls] (re-matches #"([a-z0-9]+)(?:#[^.]*)?((?:\.[^.#]+)*)" (name t))
              attrs   (if (map? (first more)) (first more) {})
              classes (into (set (remove str/blank? (str/split (subs (or cls "") (min 1 (count (or cls "")))) #"\."))) (str/split (str (:class attrs "")) #" "))
              classes (set (filter #(str/starts-with? % "ui-") classes))]
          (cons [tag attrs classes ancestors]
                (mapcat #(elements % (concat classes ancestors)) (if (map? (first more)) (rest more) more))))
        (sequential? node) (mapcat #(elements % ancestors) node)
        :else nil))

(defn- focusable? [[tag attrs]]
  (or (and (= "a" tag) (:href attrs)) (#{"button" "select" "textarea" "summary"} tag)
      (and (= "input" tag) (not= "hidden" (:type attrs))) (contains? attrs :tabindex)))

(deftest everything-focusable-the-kit-emits-wears-the-focus-ring
  (let [ringed (set (for [[sels decls] (leaf-rules) s sels
                          :when (str/ends-with? s ":focus-visible")
                          :when (= :focus-ring (palette-var (get decls "outline")))]
                      (str/replace s #":focus-visible$" "")))
        found  (filter focusable? (mapcat #(elements % ()) (vals fixtures)))
        bare   (for [[tag _ classes ancestors :as e] found
                     :when (not (or (some #(ringed (str "." %)) classes)
                                    (some #(ringed (str "." % " " tag)) ancestors)))]
                 [tag classes (first ancestors)])]
    (is (= (set (keys fixtures)) (set (remove '#{words cell} (keys (ns-publics 'dev.arkaitz.uikit-base)))))
        "every public component is drawn here, so a new one needs its fixture")
    (is (= 77 (count found)) (str "witness: the focusables — 0.5.0's 22, then K9's two buttons, the toggle, the group's two and the close, K10's switch, range, floating input, a grouped field's input and button, and the input group's, K11's alert dismiss link, K12's pill, two list links and two numbered pages, K13's card nav link, a collapse's summary, an accordion's two and the scroller, K16's dialog close, scrollable body and footer button and its dialog-button, K17's offcanvas close and body, the dropdown's button, link and action, the popover's button and the tooltip's trigger, K18's two toast closes, the carousel's three buttons and its viewport, K19's two scrollspy links, N1's brand, toggle, two links, its dropdown's button and link, a host's own link and the end's button; then A2's 4: a sidenav's three links and its group's summary; then 0.8.0's navbar-link, one link — a count measured once: " (vec (map (juxt first #(nth % 2)) found))))
    (is (= [] bare) "each wears the ring, through a class of its own or its kit ancestor's")
    (is (= [] (for [[sels decls] (leaf-rules) :let [v (get decls "outline")] :when v :when (not= :focus-ring (palette-var v))] [sels v]))
        "no rule takes the ring away: an outline is the ring")
    (let [rules  (leaf-rules)
          shaded (distinct (for [[sels decls] rules s sels :when (contains? decls "box-shadow")
                                 :when (not (str/ends-with? s ":focus-visible"))
                                 ;; What a variant draws is drawn on its base too: `.ui-tabs--pills a` is a `.ui-tabs a`.
                                 :when (or (some (fn [r] (some #(str/starts-with? % r) (selectors-implied s))) ringed)
                                           ;; A utility may sit on anything focusable.
                                           (and (re-matches #"\.ui-[\w-]+" s) (some #{s} (mapcat :selectors (:rules utilities-parsed)))))] s))]
      (is (seq shaded) "witness: a focusable that casts a shadow of its own was found")
      (is (= #{".ui-shadow" ".ui-shadow-sm" ".ui-shadow-lg" ".ui-shadow-none"} (set (filter #(str/starts-with? % ".ui-shadow") shaded)))
          "witness: and every shadow utility, which a host may put on a focusable")
      (is (= [] (for [s shaded :let [v (cascaded rules (str s ":focus-visible") ["box-shadow"])]
                      :when (not (str/includes? (str v) "var(--ui-focus-ring-halo)"))] [s v]))
          "and its shadow never takes the ring's halo away: the ring is two bands"))))

(deftest every-top-layer-element-paints-its-own-colours
  ;; The user agent paints a dialog and a popover Canvas and CanvasText, which no palette
  ;; is: one that set neither would be white on a dark page.
  (let [top (distinct (for [[tag attrs classes] (mapcat #(elements % ()) (vals fixtures))
                            :when (or (= "dialog" tag) (contains? attrs :popover))] classes))]
    (is (= 6 (count top)) (str "witness: the top-layer elements the kit draws — the dialog, the offcanvas, the menu, the popover, the tooltip and, N1's, the navbar's panel — a count measured once: " (vec top)))
    (doseq [[env rules] @env-rules classes top]
      (let [own (fn [props] (some #(palette-var (on-element rules {:classes classes} %)) props))]
        (is (and (own ["color"]) (own backgrounds)) (str (vec (sort classes)) " sets both its ink and its ground " (:width env) " " (:scheme env)))))))

(def ^:private rotate-classes
  "The kit classes of a carousel's rotation button, as `carousel` renders it."
  (some (fn [[_ _ classes]] (when (classes "ui-carousel__rotate") classes))
        (elements (ui/carousel req {:label "c" :slides ["a"] :interval-ms 5000}) ())))

(deftest a-carousels-rotation-button-says-what-it-will-do-and-is-gone-under-reduced-motion
  (is (contains? rotate-classes "ui-btn") (str "witness: the rotation button is a kit button, " rotate-classes))
  ;; Its two labels are the server's; the script only flags the carousel as turning, and
  ;; the stylesheet shows the one that names what a press would do.
  (doseq [[env rules] @env-rules
          :let [shown (fn [sel] (cascaded rules sel ["display"]))]]
    (is (= ["none" nil nil "none"]
           [(shown ".ui-carousel[data-ui-rotating] .ui-carousel__start") (shown ".ui-carousel[data-ui-rotating] .ui-carousel__stop")
            (shown ".ui-carousel:not([data-ui-rotating]) .ui-carousel__start") (shown ".ui-carousel:not([data-ui-rotating]) .ui-carousel__stop")])
        (str "turning, it says stop; standing, start " (:width env)))
    ;; The button is a .ui-btn too, whose own display it must win over: read on the element,
    ;; its classes as the component renders them.
    (is (= (if (= :reduce (:motion env)) "none" "inline-flex")
           (on-element rules {:classes rotate-classes} "display"))
        (str "a carousel never turns where reduced motion was asked for, so its button is not offered " (:motion env)))))

(def ^:private group-classes
  "The kit classes of a button-group's own element, as `button-group` renders it."
  (some (fn [[_ _ classes]] (when (classes "ui-btn-group") classes))
        (elements (ui/button-group {:label "g"} (ui/button "a") (ui/confirm req "/d" {:label "Delete" :confirm-label "Yes"})) ())))

(deftest a-button-group-lets-each-item-keep-its-own-height
  (is (= #{"ui-btn-group"} group-classes) "witness: the group's element carries the kit's class, and only it")
  ;; A confirm opens below its summary; a row that stretched its items would draw every
  ;; button beside it as tall as the open confirm (academy U-B2, measured in a browser).
  (doseq [[env rules] @env-rules]
    (is (= ["inline-flex" "flex-start"] (mapv #(on-element rules {:classes group-classes} %) ["display" "align-items"]))
        (str "a button-group is a row that does not stretch its items to the tallest " (:width env) " " (:scheme env)))))

(deftest no-text-travels-through-a-data-attribute
  ;; ui.js reads data-* as numbers and flags; text it shows is the server's, rendered and
  ;; escaped in the markup, never carried in an attribute for a script to place.
  (let [data (for [[_ attrs] (mapcat #(elements % ()) (vals fixtures)) [k v] attrs
                   :when (re-find #"^data-" (name k))] [k v])]
    (is (= #{:data-timeout-ms :data-interval-ms :data-wb-nav} (set (map first data)))
        "witness: the data attributes the kit emits — two numbers, and N1's flag that hands a navbar's nav to web-base's nav.js")
    (is (= [] (remove (fn [[_ v]] (or (int? v) (true? v))) data)) "each a whole number or a flag")))

(deftest the-disabled-look-wins-over-every-variant-by-coming-last
  (let [rules (leaf-rules)
        paints? (fn [decls] (some #(contains? decls %) ["color" "background" "border-color"]))
        idx   (fn [pred] (keep (fn [[sels decls i]] (when (and (paints? decls) (some pred sels)) i)) rules))]
    (is (< (apply max (idx #(and (str/starts-with? % ".ui-btn") (not (str/includes? % "disabled")))))
           (apply min (idx #(str/includes? % ".ui-btn:disabled"))))
        "every button rule that paints comes before the disabled one: equal specificity, so order decides")))

(deftest the-plugin-links-and-serves-the-kit
  (let [app   (wb/handler {:routes [["/" {:get #(response/ok (shell/page {:request % :title "t" :content [:p "x"]}))}]]
                           :session {:key (byte-array 16 (byte 7))} :plugins [(web/plugin)] :i18n {:default-locale :en}
                           :stylesheets ["/ui-colors.css" "/app.css"]
                           :security {:csp "default-src 'self'; script-src 'nonce-{nonce}'; style-src 'self'"}})
        page  (app (mock/request :get "/"))
        bytes (fn [in] (with-open [i (io/input-stream in)] (.readAllBytes i)))]
    (is (= 200 (:status page)) "witness: the page answered")
    (is (= ["/wb/wb.css" "/ui/ui-colors.css" "/ui/kit.css" "/ui/ui-utilities.css" "/ui-colors.css" "/app.css"]
           (map second (re-seq #"<link href=\"([^\"]+)\" rel=\"stylesheet\">" (:body page))))
        "web-base's, the kit's colours, the kit and its utilities, then the host's colours and its own sheet")
    (let [policy (get-in page [:headers "Content-Security-Policy"])
          nonce  (second (re-find #"'nonce-([^']+)'" (str policy)))]
      (is (some? nonce) "witness: the page's policy carries a nonce")
      (is (= [["/wb/htmx.min.js" nonce] ["/wb/nav.js" nonce] ["/ui/ui.js" nonce]]
             (for [tag (re-seq #"<script[^>]*>" (:body page))]
               [(second (re-find #"src=\"([^\"]+)\"" tag)) (second (re-find #"nonce=\"([^\"]+)\"" tag))]))
          "web-base's two scripts, then the kit's, each under the page's nonce")
      (is (re-find #"<script defer nonce=\"[^\"]+\" src=\"/ui/ui.js\">" (:body page)) "deferred, so it runs once the page is parsed"))
    (let [swap (app (-> (mock/request :get "/") (mock/header "hx-request" "true") (mock/header "hx-request-type" "full") (mock/header "hx-target" "main")))]
      (is (= 200 (:status swap)) "a swap of <main> is answered with the page, not sent to load it as a document: the kit's script does not make a page its own")
      (is (str/includes? (:body swap) "<main") "witness: the swap's answer holds the page"))
    (doseq [f ["kit.css" "ui-colors.css" "ui-utilities.css" "ui.js"]]
      (let [r (app (mock/request :get (str "/ui/" f))) want (bytes (io/resource (str "dev/arkaitz/uikit_base/public/" f)))]
        (is (= 200 (:status r)) f)
        (is (pos? (alength ^bytes want)) "witness: a file with bytes")
        (is (Arrays/equals ^bytes want ^bytes (bytes (:body r))) (str f " served byte for byte"))))
    (is (= 404 (:status (app (mock/request :get "/ui/nope.css")))) "and nothing else under /ui/")))

(deftest every-button-answers-the-pointer
  ;; Found by the user in Chrome: a pressed toggle looked the same under the pointer, since
  ;; its state's rule outranks `.ui-btn:hover`. Every button the kit draws changes some
  ;; part of its look — ground, ink, edge or underline — when hovered, in every environment.
  (let [look   (fn [rules sel] (mapv #(cascaded rules sel %) [backgrounds ["color"] ["border-color" "border"] ["text-decoration-thickness"]]))
        kinds  (concat [".ui-btn" ".ui-btn[aria-pressed=\"true\"]"]
                       (for [v ["primary" "secondary" "success" "danger" "warning" "info" "link"]] (str ".ui-btn--" v))
                       (for [v ["primary" "secondary" "success" "danger" "warning" "info"]] (str ".ui-btn--outline-" v)))
        still  (for [env environments k kinds :let [rules (@env-rules env)] :when (= (look rules k) (look rules (str k ":hover")))]
                 [k (select-keys env [:scheme :width])])]
    (is (some? (first (look (@env-rules (first environments)) ".ui-btn[aria-pressed=\"true\"]"))) "witness: the pressed state paints a ground")
    (is (= [] (distinct (map first still))) (str "buttons that look the same under the pointer, first in " (second (first still))))))

(deftest a-meters-and-a-progress-bars-own-parts-leave-no-user-agent-image
  ;; Found by the user's eye in Chrome: a meter's track and fill kept the user agent's grey
  ;; and yellow gradients, since background-color paints under a background-image it does
  ;; not clear. Each vendor part the kit paints sets its ground with the background
  ;; shorthand, or names its own image, so no gradient of the browser's survives.
  (let [part   #"::-(webkit-meter|webkit-progress|moz-meter|moz-progress)-[a-z-]+"
        parts  (for [{:keys [selectors decls]} (:rules kit-parsed) s selectors :when (re-find part s)
                     :when (some #(contains? decls %) ["background" "background-color" "background-image"])]
                 [s decls])
        leaks  (for [[s decls] parts :when (not (or (contains? decls "background") (contains? decls "background-image")))] s)]
    (is (<= 9 (count parts)) (str "witness: the meter's and the progress bar's painted parts were found, " (count parts)))
    (is (= [] leaks) "parts painted by background-color alone, under the user agent's image")))

(deftest a-navbars-panel-is-inline-and-its-toggle-gone-from-its-breakpoint-up-unless-collapsed
  ;; Below the breakpoint the panel is a closed popover the user agent hides, until the toggle
  ;; opens it; from it up the kit's author rule outranks the user agent's display: none — unless
  ;; ui.js found the row too narrow and set ui-navbar--collapsed. The model reads a selector's
  ;; :not() as a state the element may lack, so `X:not(.collapsed) .panel` is a bar without the
  ;; class, and plain `X .panel` reaches only the rules no :not() gates: a bar with it.
  (let [cases (for [env environments [bp px] [["sm" 640] ["md" 768] ["lg" 1024]]] [env bp px])
        seen  (fn [rules x] [(cascaded rules (str x " .ui-navbar__toggle") ["display"])
                             (cascaded rules (str x " .ui-navbar__panel") ["display"])
                             (cascaded rules (str x " .ui-navbar__panel") ["position"])])]
    (is (= 72 (count cases)) "witness: 24 environments, three breakpoints")
    ;; The toggle is a .ui-btn too: where the navbar's rules set no display, the button's shows it.
    (is (contains? (some (fn [[_ _ classes]] (when (classes "ui-navbar__toggle") classes)) (elements (first (fixtures 'navbar)) ())) "ui-btn")
        "witness: the toggle is a kit button")
    (doseq [[env bp px] cases :let [rules (@env-rules env) x (str ".ui-navbar--expand-" bp)]]
      (is (= "inline-flex" (on-element rules {:classes #{"ui-btn"}} "display")) "witness: a kit button is shown")
      (is (= (if (>= (:width env) px) ["none" "flex" "static"] [nil nil "fixed"]) (seen rules (str x ":not(.ui-navbar--collapsed)")))
          (str "expand " bp " at " (:width env) "px, not collapsed: [toggle display, panel display, panel position]; below, a nil display leaves the button's own and the user agent's closed popover, and the panel is fixed, as the user agent draws a popover"))
      (is (= [nil nil "fixed"] (seen rules x))
          (str "expand " bp " at " (:width env) "px, collapsed by ui.js: drawn as below the breakpoint, whatever the width")))))

(deftest a-navbar-is-one-row-whatever-it-holds
  ;; The user's decision of 2026-11-17: the bar never wraps. Its brand is cut short, and what
  ;; does not fit beside it collapses to the toggle (ui.js) rather than wrapping to a second
  ;; row — which is what makes a sticky bar's scroll padding its own size.
  (let [cases (for [env environments [bp px] [["sm" 640] ["md" 768] ["lg" 1024]]] [env bp px])]
    (doseq [[env rules] @env-rules]
      (is (= "nowrap" (cascaded rules ".ui-navbar" ["flex-wrap"])) (str "the bar is one row " (:width env)))
      (is (= ["nowrap" "hidden" "ellipsis" "0"] (mapv #(cascaded rules ".ui-navbar .ui-navbar__brand" [%]) ["white-space" "overflow" "text-overflow" "min-inline-size"]))
          (str "the brand stays on one line, cut short, and may shrink to let the rest fit " (:width env))))
    (doseq [[env bp px] cases :when (>= (:width env) px)
            :let [rules (@env-rules env) x (str ".ui-navbar--expand-" bp ":not(.ui-navbar--collapsed) ")]]
      (is (= ["nowrap" "nowrap" "nowrap" "nowrap" "nowrap"]
             [(cascaded rules (str x ".ui-navbar__panel") ["flex-wrap"]) (cascaded rules (str x ".ui-navbar__items") ["flex-wrap"])
              (cascaded rules (str x ".ui-navbar__items") ["white-space"]) (cascaded rules (str x ".ui-navbar__end") ["flex-wrap"])
              (cascaded rules (str x ".ui-navbar__end") ["white-space"])])
          (str "inline, the panel, its items and its end each keep to the bar's row, expand " bp " at " (:width env))))))

(declare decl-of)

(deftest a-navbars-open-panel-ends-at-the-screens-bottom-and-scrolls-inside-itself
  ;; WCAG 1.4.10: a panel taller than the screen would hide its last items. Natively 100% is
  ;; the anchor area under the bar, which ends at the viewport's bottom; where a browser has no
  ;; anchor positioning, ui.js writes the bound from the top it measured (ui_js_test).
  (let [cases (for [env environments [bp px] [["sm" 640] ["md" 768] ["lg" 1024]]] [env bp px])]
    (is (= 72 (count cases)) "witness: 24 environments, three breakpoints")
    (doseq [[env bp px] cases :let [rules (@env-rules env) sel (str ".ui-navbar--expand-" bp ":not(.ui-navbar--collapsed) .ui-navbar__panel")
                                    got (mapv #(cascaded rules sel %) [["position"] ["inset"] ["max-block-size" "max-height"] ["overflow-y" "overflow"]])]]
      (is (= (if (>= (:width env) px) ["static" "auto" "none" "visible"] ["fixed" "auto" "100%" "auto"]) got)
          (str "expand " bp " at " (:width env) "px: [position, inset, max block size, overflow-y]")))))

(def ^:private wb-parsed
  "web-base's own stylesheet, as the shell's header is padded by it."
  (parse-css (str/replace (slurp (io/resource "dev/arkaitz/web_base/public/wb.css")) #"(?s)/\*.*?\*/" "")))

(defn- decl-of [parsed sel prop]
  (some (fn [{:keys [selectors decls]}] (when (some #{sel} selectors) (get decls prop))) (:rules parsed)))

(deftest a-navbar-bleeds-over-the-shells-header-padding-and-its-toggle-is-a-compact-button
  ;; The header's padding is wb.css's, unlayered, which no rule of the kit can take back: the
  ;; bar's negative margins must be that very padding, read from web-base's own file, or a
  ;; phone's bar sits inset while its panel spans the page. The toggle is a kit button as it
  ;; renders — its edge and radius — that never shrinks, centred in the bar by the bar's own
  ;; alignment: the panel is placed against the bar, never the toggle.
  (let [pad-inline (decl-of wb-parsed ".wb-header" "padding-inline") pad-block (decl-of wb-parsed ".wb-header" "padding-block")]
    (is (and (some? pad-inline) (some? pad-block)) (str "witness: wb.css pads the shell's header " [pad-inline pad-block]))
    (is (= [(str "calc(-1 * " pad-block ")") (str "calc(-1 * " pad-inline ")")]
           [(decl-of kit-parsed ".wb-header > .ui-navbar" "margin-block") (decl-of kit-parsed ".wb-header > .ui-navbar" "margin-inline")])
        "the bar's margins cancel the header's padding on both axes, exactly")
    (doseq [[env rules] @env-rules :let [toggle (fn [p] (on-element rules {:classes #{"ui-btn" "ui-navbar__toggle"}} p))]]
      (is (= [nil "var(--ui-radius-md)" "1px solid var(--ui-border-strong)" "0" "center"]
             [(toggle "align-self") (toggle "border-radius") (toggle "border") (toggle "flex-shrink") (cascaded rules ".ui-navbar" ["align-items"])])
          (str "the toggle keeps the button's edge and radius, does not shrink, and is centred in the bar " (:width env))))))

(deftest a-sticky-navbars-scroll-padding-is-the-headers-own-block-size
  ;; WCAG 2.4.11: a fragment or a focus scrolled to must stop below a sticky bar. No number is
  ;; invented: the bar is at least its brand's row — the brand's line box and block padding —
  ;; and its one-pixel edge. The header holding it is that, or twice the host's gap when wb.css's
  ;; padding (the gap above and below, which the bar's negative margins cancel only down to an
  ;; empty content box) is the taller: measured 48px under a 24px gap (gallery /aside/themed),
  ;; where the bar is 37.8. The scroll padding is the header's.
  (let [brand  (some (fn [{:keys [selectors decls]}] (when (= [".ui-navbar .ui-navbar__brand"] selectors) decls)) (:rules kit-parsed))
        edge   (first (str/split (decl-of kit-parsed ".ui-navbar" "border-block-end") #"\s+"))
        row    (str (brand "font-size") " * " (brand "line-height") " + 2 * " (brand "padding-block") " + " edge)]
    (is (every? some? (map brand ["font-size" "line-height" "padding-block"])) "witness: the brand declares its line and padding")
    (is (= "1px" edge) "witness: the bar's edge")
    (is (= (str "calc(" row ")") (decl-of kit-parsed ".ui-navbar" "min-block-size")) "the bar's least block size is the brand's row and its edge")
    (is (= (str "max(" row ", 2 * var(--wb-gap, 1rem))") (decl-of kit-parsed ":root:has(.ui-navbar--sticky)" "scroll-padding-block-start"))
        "a sticky bar's scroll padding is its header's block size: the bar's row and edge, or twice the host's gap")))

(def ^:private nav-link ".ui-navbar .ui-navbar__items > li > a")
(def ^:private nav-more ".ui-navbar .ui-navbar__items > li > .ui-dropdown > .ui-btn")

(defn- inline-of
  "The inline value of a padding shorthand: its second token, or its only one."
  [v]
  (let [t (str/split (str v) #"\s+")] (get t 1 (first t))))

(deftest a-navbars-items-and-end-share-one-inset-and-its-dropdown-reads-as-a-link
  (doseq [[env rules] @env-rules]
    (let [inline (fn [sel] (inline-of (cascaded rules sel ["padding"])))
          link   (inline nav-link) toggle (inline nav-more) end (inline ".ui-navbar__end")
          bar    (inline ".ui-navbar")
          panel  (cascaded rules ".ui-navbar__panel" ["padding-inline"])
          ink    (fn [sel] (cascaded rules sel ["color"]))]
      (is (some? link) "witness: a link's inset")
      ;; DELIBERATE: below every breakpoint only, where the panel is a panel; inline, the end
      ;; is pushed to the bar's end with no inset, and the bar's rhythm is the links' own.
      (when (= 360 (:width env))
        (is (= [link link] [toggle end]) "the dropdown's toggle and the end sit at the links' inset")
        (is (= (str "calc(" bar " - " link ")") panel) "and the panel's edge plus that inset is the bar's, so they line up with the brand"))
      (is (= (ink nav-link) (ink nav-more)) (str "a dropdown's toggle in the items takes the links' ink " (:width env)))
      (is (= ["flex" "flex-start" "start"] (mapv #(cascaded rules nav-more [%]) ["display" "justify-content" "text-align"]))
          (str "and its text starts where a link's does " (:width env))))))

(deftest a-navbars-quiet-ink-reads-weaker-than-its-current-ink-in-every-palette
  ;; Measured in a browser: muted-strong, the first quiet ink, is darker than on-surface in the
  ;; light schemes, so the quiet items read stronger than the current one. The quiet ink must
  ;; stand off the bar's surface less than the current ink does, in every seed and scheme.
  (let [rules  (@env-rules (first environments))
        token  (fn [sel] (palette-var (cascaded rules sel ["color"])))
        quiet  (token nav-link) current (token (str nav-link "[aria-current=\"page\"]"))
        ground :surface
        losers (for [[seed tokens] @corpus-themes [scheme i] [[:light 0] [:dark 1]]
                     :let [q (o/contrast (get-in tokens [ground i]) (get-in tokens [quiet i]))
                           c (o/contrast (get-in tokens [ground i]) (get-in tokens [current i]))]
                     :when (not (< q c))] [seed scheme q c])]
    (is (= [:text-muted :on-surface] [quiet current]) "witness: the quiet and current inks, read through the cascade")
    (is (= 291 (count @corpus-themes)) "witness: the corpus's palettes were read")
    (is (= [] losers) "quiet items contrast with the bar less than the current one, in every seed, light and dark")))

(deftest a-navbars-items-are-quiet-and-its-brand-the-strongest-ink
  (doseq [[env rules] @env-rules]
    (is (= ["var(--ui-text-muted)" "var(--ui-font-weight-medium)"] [(cascaded rules nav-link ["color"]) (cascaded rules nav-link ["font-weight"])])
        (str "a link is navigation, not a hyperlink: the quiet ink, medium " (:width env)))
    (is (= "var(--ui-on-surface)" (cascaded rules (str nav-link ":hover") ["color"])) (str "and the strong ink under the pointer, never a weaker one " (:width env)))
    (is (= ["var(--ui-on-surface)" "var(--ui-font-weight-bold)"]
           [(cascaded rules ".ui-navbar .ui-navbar__brand" ["color"]) (cascaded rules ".ui-navbar .ui-navbar__brand" ["font-weight"])])
        (str "the brand is the bar's strongest ink and weight " (:width env)))))

(deftest a-navbar-marks-the-current-item-with-weight-and-a-rail-never-colour-alone
  ;; Forced colours drop inks: the mark is the weight and the rail, an edge, which they keep.
  (let [cases (for [env environments [bp px] [["sm" 640] ["md" 768] ["lg" 1024]] v ["page" "true" "location"]] [env bp px v])]
    (is (= 216 (count cases)) "witness: 24 environments, three breakpoints, three values")
    (doseq [[env bp px v] cases
            :let [rules (@env-rules env) cur (str "[aria-current=\"" v "\"]")
                  x (str ".ui-navbar--expand-" bp ":not(.ui-navbar--collapsed) .ui-navbar__items > li > a" cur "::after")]]
      (is (= ["var(--ui-on-surface)" "var(--ui-font-weight-semibold)" "1"]
             [(cascaded rules (str nav-link cur) ["color"]) (cascaded rules (str nav-link cur) ["font-weight"]) (cascaded rules (str nav-link cur "::after") ["opacity"])])
          (str v ": the strong ink, semibold, and its rail shown " (:width env)))
      (if (>= (:width env) px)
        (is (= [:primary-border "0"] [(palette-var (cascaded rules x ["border-block-end-color" "border-block-end"])) (cascaded rules x ["border-inline-start"])])
            (str v ", inline: the rail on the bar's edge in primary, none at its start, expand " bp " at " (:width env)))
        (is (= :primary-border (palette-var (cascaded rules (str nav-link cur "::after") ["border-inline-start"])))
            (str v ", in the panel: the rail at the row's start in primary " (:width env)))))
    (doseq [[env rules] @env-rules v ["page" "true" "location"] :let [sel (str ".ui-dropdown__item[aria-current=\"" v "\"]")]]
      (is (= ["600" "underline"] [(cascaded rules sel ["font-weight"]) (cascaded rules sel ["text-decoration"])])
          (str sel " is weighted and underlined, never colour alone " (:width env))))))

(deftest a-sidenav-marks-the-current-link-with-weight-and-a-rail-never-colour-alone
  ;; Forced colours drop inks: the mark is the weight and the rail, an edge, which they keep.
  (let [cases (for [env environments v ["page" "true" "location"]] [env v])]
    (is (= 72 (count cases)) "witness: 24 environments, three values")
    (doseq [[env v] cases
            :let [rules (@env-rules env) cur (str ".ui-sidenav .ui-sidenav__link[aria-current=\"" v "\"]")]]
      (is (= [:on-surface "var(--ui-font-weight-semibold)" :primary-border]
             [(palette-var (cascaded rules cur ["color"])) (cascaded rules cur ["font-weight"])
              (palette-var (cascaded rules (str cur "::after") ["border-inline-start"]))])
          (str v ": the strong ink, semibold, and the rail at its inline start in the brand's " (:width env) " " (:scheme env))))))

(deftest a-navbars-rail-lies-on-the-bars-bottom-edge
  ;; Inline, an item stretches to the bar's content box (no block padding on the bar, the panel,
  ;; its nav, list and items), so its bottom is the top of the bar's own divider. The rail ends
  ;; that divider's width below it — read from the bar, never invented — so its thick edge
  ;; covers the divider beneath the item and lies flush on the bar's bottom edge.
  (let [edge (first (str/split (decl-of kit-parsed ".ui-navbar" "border-block-end") #"\s+"))]
    (is (= "1px" edge) "witness: the bar's divider")
    (doseq [[env rules] @env-rules [bp px] [["sm" 640] ["md" 768] ["lg" 1024]] :when (>= (:width env) px)
            :let [x (str ".ui-navbar--expand-" bp ":not(.ui-navbar--collapsed) .ui-navbar__items > li > a")]]
      ;; The panel is the bar's own flex item (its wrapper is display: contents) and the bar
      ;; centres its items: unless the panel itself stretches, the whole chain starts short of
      ;; the bar's edge (measured: items 8.6 to 36.1 in a bar 0 to 45.8, in Chromium). And a
      ;; stretch applies only to an auto block size, which the user agent's [popover] sets to
      ;; fit-content, outside this model: measured 0 to 27.5 until the kit set it back.
      (is (= "auto" (cascaded rules (str ".ui-navbar--expand-" bp ":not(.ui-navbar--collapsed) .ui-navbar__panel") ["block-size" "height"]))
          (str "inline, the panel's block size is auto again, or it cannot stretch, expand " bp " at " (:width env)))
      (is (= [(str "auto -" edge) "var(--ui-spacing-sm)" "center" "stretch" "stretch" "0"]
             [(cascaded rules (str x "::after") ["inset-block"]) (cascaded rules (str x "::after") ["inset-inline"])
              (cascaded rules ".ui-navbar" ["align-items"])
              (cascaded rules (str ".ui-navbar--expand-" bp ":not(.ui-navbar--collapsed) .ui-navbar__panel") ["align-self"])
              (cascaded rules (str ".ui-navbar--expand-" bp ":not(.ui-navbar--collapsed) .ui-navbar__panel") ["align-items"])
              (cascaded rules x ["padding-block"])])
          (str "the rail ends the divider's width below an item that spans the bar's row, inset to its text, expand " bp " at " (:width env)))
      (is (str/starts-with? (str (cascaded rules (str x "::after") ["border-block-end"])) "var(--ui-border-width-thick) solid")
          (str "the rail is the kit's thick edge " (:width env)))
      (is (= "var(--ui-radius-sm)" (cascaded rules x ["border-radius"])) (str "and the item rounded, so the ring is too " (:width env)))
      ;; The item spans the bar's whole row from its top edge, so a ring drawn outside it was cut
      ;; there (seen in Chromium at 1024px): inline, its two bands are drawn inside it.
      (is (= ["calc(-2 * var(--ui-focus-outline-width))" "inset 0 0 0 var(--ui-focus-outline-width) var(--ui-focus-ring-halo)"]
             [(cascaded rules (str x ":focus-visible") ["outline-offset"]) (cascaded rules (str x ":focus-visible") ["box-shadow"])])
          (str "a focused item's ring and halo are drawn inside it, expand " bp " at " (:width env))))))

(deftest a-navbars-current-and-hovered-items-lie-on-the-hover-ground-and-the-rail-is-the-current-items-alone
  ;; The ground is one shade off the bar and reinforces; the rail marks. So the rail is read
  ;; against the ground it actually lies on, through the cascade, in every palette of the corpus:
  ;; the generic edge audit reads each edge against the canvases only.
  (let [cases (for [env environments [bp px] [[nil 0] ["sm" 640] ["md" 768] ["lg" 1024]] :when (>= (:width env) px)] [env bp])
        token (fn [rules sel props] (palette-var (cascaded rules sel props)))]
    (is (= 291 (count @corpus-themes)) "witness: the corpus's palettes were read")
    (is (= 24 (count (filter (comp nil? second) cases))) "witness: 24 environments read in the panel")
    (is (< 24 (count cases)) "witness: and inline, from each breakpoint up")
    (doseq [[env bp] cases
            :let [rules (@env-rules env)
                  x     (if bp (str ".ui-navbar--expand-" bp ":not(.ui-navbar--collapsed) .ui-navbar__items > li") ".ui-navbar .ui-navbar__items > li")
                  link  (str x " > a") more (str x " > .ui-dropdown > .ui-btn")
                  where (str (if bp (str "inline, expand " bp) "in the panel") " at " (:width env) " " (:scheme env))]]
      (is (= "\"\"" (cascaded rules (str link "::after") ["content"])) (str "witness: a link's rail is drawn, " where))
      (doseq [state [":hover" ":focus-visible"] sel [link more]]
        (is (= :surface-hover (token rules (str sel state) ["background" "background-color"]))
            (str sel state " lies on the hover ground, " where " — read " (cascaded rules (str sel state) ["background" "background-color"]))))
      (doseq [v ["page" "true" "location"]
              :let [cur    (str link "[aria-current=\"" v "\"]")
                    ground (token rules cur ["background" "background-color"])
                    rail   (token rules (str cur "::after") (if bp ["border-block-end-color" "border-block-end"] ["border-inline-start"]))
                    ;; DELIBERATE: no ratio for a missing token; the assertion below names it.
                    losers (for [[seed tokens] @corpus-themes [scheme i] [[:light 0] [:dark 1]] :when (and ground rail)
                                 :let [r (o/contrast (get-in tokens [ground i]) (get-in tokens [rail i]))] :when (< r 3.0)] [seed scheme r])]]
        (is (= [:surface-hover :primary-border "1"] [ground rail (cascaded rules (str cur "::after") ["opacity"])])
            (str v ": on the hover ground, its rail shown in primary, " where))
        (is (= :ui (port-audited [ground rail])) (str [ground rail] " is a pair the audit holds as an edge, " where))
        (is (= [] losers) (str v ": its rail reads at 3:1 on its own ground in every seed, light and dark, " where)))
      (is (= ["0" "0"] [(cascaded rules (str link ":hover::after") ["opacity"]) (cascaded rules (str link ":focus-visible::after") ["opacity"])])
          (str "a hovered or focused item shows no rail: the ground is its mark, " where))
      (is (= "none" (cascaded rules (str link ":hover") ["text-decoration"])) (str "and no underline outside forced colours, " where))
      ;; A toggle's ring cascades to it from `.ui-btn:focus-visible`, which the model implies. A
      ;; link's is declared on `.ui-navbar__items a`, a descendant form the model does not imply
      ;; from the item's own: that rule is read, and the item's lineage, here or at a breakpoint,
      ;; must not redraw the ring over it.
      (doseq [[sel ring lineage] [[link (token rules ".ui-navbar__items a:focus-visible" ["outline-color" "outline"])
                                   (cascaded rules (str link ":focus-visible") ["outline" "outline-color" "outline-style" "outline-width"])]
                                  [more (token rules (str more ":focus-visible") ["outline-color" "outline"]) nil]]
              :let [losers (for [[seed tokens] @corpus-themes [scheme i] [[:light 0] [:dark 1]] :when ring
                                 :let [r (o/contrast (get-in tokens [:surface-hover i]) (get-in tokens [ring i]))] :when (< r 3.0)] [seed scheme r])]]
        (is (= [:focus-ring nil] [ring lineage])
            (str "a focused item's ring is the kit's, and " sel " does not redraw it, " where))
        (is (= [] losers) (str "the ring reads at 3:1 on the hover ground a focused item lies on, in every seed, light and dark, " where)))
      (is (= [nil nil] [(cascaded rules (str more "::after") ["content"]) (cascaded rules (str more ":hover::after") ["content"])])
          (str "a dropdown's toggle draws no rail, " where)))
    ;; Forced colours drop the ground, and a hover has no rail: there, and only there, an item
    ;; under the pointer is underlined, so it never goes unmarked — read through the cascade,
    ;; in the panel and inline, so a later rule that takes the underline back is seen.
    (doseq [[env bp] cases
            :let [rules (in-env (leaf-rules) (assoc env :forced :active))
                  x     (if bp (str ".ui-navbar--expand-" bp ":not(.ui-navbar--collapsed) .ui-navbar__items > li") ".ui-navbar .ui-navbar__items > li")]]
      (is (= ["underline" "underline" "none" "none"]
             (mapv #(cascaded rules (str x %) ["text-decoration-line" "text-decoration"])
                   [" > a:hover" " > .ui-dropdown > .ui-btn:hover" " > a" " > .ui-dropdown > .ui-btn"]))
          (str "under forced colours a hovered link or dropdown toggle is underlined, and a resting one is not, "
               (if bp (str "inline, expand " bp) "in the panel") " at " (:width env) " " (:scheme env))))))

(deftest an-aligned-bars-ground-reaches-the-window-in-its-own-colours-and-not-under-forced-ones
  ;; Under :aligned the bar paints its ground and line past its box as an image (that it
  ;; reaches the window is the browser check's to see). Forced colours replace the bar's
  ;; colours but not an image's, which would ring the bar in the palette's: there, none.
  (let [bar ".wb-header--aligned > .ui-navbar"]
    (doseq [[env rules] @env-rules
            :let [forced (in-env (leaf-rules) (assoc env :forced :active))
                  where  (str (:width env) " " (:scheme env) " " (:motion env))]]
      (is (re-find #"var\(--ui-border\) 1px, var\(--ui-surface\) 1px" (str (cascaded rules bar ["border-image"])))
          (str "the ground is the bar's surface and its line the bar's border, " where))
      (is (= "none" (cascaded forced bar ["border-image"])) (str "under forced colours the bar paints nothing past itself, " where)))))

(deftest a-dropdowns-caret-is-a-chevron-that-turns-over-while-its-menu-is-open
  (doseq [[env rules] @env-rules :let [c ".ui-dropdown > .ui-btn::before"]]
    (is (= ["1" "45deg" "var(--ui-border-width-thick) solid" "var(--ui-border-width-thick) solid"]
           (mapv #(cascaded rules c [%]) ["order" "rotate" "border-block-end" "border-inline-end"]))
        (str "after the label, two edges in the button's own ink, turned to point down " (:width env)))
    (is (= ["225deg" "-45deg" "-225deg"]
           [(cascaded rules ".ui-dropdown:has(> .ui-dropdown__menu:popover-open) > .ui-btn::before" ["rotate"])
            (cascaded rules ".ui-dropdown > .ui-btn:dir(rtl)::before" ["rotate"])
            (cascaded rules ".ui-dropdown:has(> .ui-dropdown__menu:popover-open) > .ui-btn:dir(rtl)::before" ["rotate"])])
        (str "turned over while its menu is open, and the other way in a right-to-left page " (:width env)))))

