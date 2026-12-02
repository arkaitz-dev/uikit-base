(ns dev.arkaitz.uikit-base.shake-test
  "The kit's sheets cut to what a host uses. What each component can write is derived from
  the components' own source and pinned here by reading them; every class `kit.css` names is
  one a component writes, one the script names, or one a host writes by hand; the cut reads
  the strict CSS the kit writes and refuses any other; and what a host keeps is read from
  its files as text. Whether a cut sheet draws a page as the whole one does is judged by real
  engines, in the browser checks."
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.test :refer [deftest is use-fixtures]]
            [dev.arkaitz.uikit-base.shake :as shake]
            [dev.arkaitz.web-base.optimise :as optimise])
  (:import [clojure.lang ExceptionInfo]
           [java.io File]
           [java.nio.file Files]
           [java.nio.file.attribute FileAttribute]))

;; --- temporary directories ------------------------------------------------------------------

(def ^:private temp-dirs (atom []))

(defn- temp-dir []
  (let [d (.toFile (Files/createTempDirectory "uikit-shake-test" (make-array FileAttribute 0)))]
    (swap! temp-dirs conj d)
    d))

(defn- delete-tree! [^File dir]
  (when (.exists dir)
    (with-open [paths (Files/walk (.toPath dir) (make-array java.nio.file.FileVisitOption 0))]
      (doseq [^java.nio.file.Path p (reverse (iterator-seq (.iterator paths)))]
        (Files/deleteIfExists p)))))

(use-fixtures :once (fn [tests] (try (tests) (finally (run! delete-tree! @temp-dirs) (reset! temp-dirs [])))))

(defn- put! [^File base rel ^String text]
  (let [f (io/file base rel)] (io/make-parents f) (spit f text :encoding "UTF-8") f))

(defn- sheet [name] (slurp (io/resource (str "dev/arkaitz/uikit_base/public/" name)) :encoding "UTF-8"))

;; --- the registry ---------------------------------------------------------------------------

(defn- entry [name] (get (shake/registry) (symbol "dev.arkaitz.uikit-base" name)))

(deftest registry-says-what-each-component-can-write--pinned-by-reading-it
  ;; Each expected entry was written by reading the component and the helpers it calls in
  ;; uikit_base.clj, never from the registry's own answer.
  (is (= {:classes #{"ui-btn-group"} :prefixes #{}} (entry "button-group"))
      "button-group writes one class (uikit_base.clj, button-group)")
  (is (= {:classes #{"ui-card-group"} :prefixes #{}} (entry "card-group")) "card-group writes one class")
  (is (= {:classes #{"ui-spinner" "ui-spinner--grow" "ui-sr-only"} :prefixes #{"ui-spinner--grow" "ui-spinner--"}} (entry "spinner"))
      "spinner: its class, the two it hands to str — each the start of a class — and the keyword's ui-sr-only")
  (is (= {:classes #{"ui-badge" "ui-badge--corner" "ui-sr-only"} :prefixes #{"ui-badge" "ui-badge--"}} (entry "badge"))
      "badge: what it hands to str, the corner class, and ui-sr-only through the private subject-of")
  (is (= {:classes #{"ui-close" "ui-sr-only"} :prefixes #{}} (entry "close-button")) "close-button: its class and the keyword's")
  (is (not (contains? (:classes (entry "badge")) "ui-position-relative"))
      "a docstring names no class the component writes: badge's speaks of ui-position-relative")
  (is (contains? (:classes (entry "button")) "ui-btn") "button writes ui-btn, which only its private btn-class spells")
  (is (contains? (:prefixes (entry "button")) "ui-btn--") "and every ui-btn-- class, put together from a variant")
  (is (contains? (:classes (entry "dialog")) "ui-close") "dialog draws a close-button, and writes what that writes")
  (is (not (contains? (:classes (entry "badge")) "ui-btn")) "an entry holds its own component's classes, not every one")
  (let [registry (shake/registry)]
    (is (= #{"dev.arkaitz.uikit-base"} (set (map namespace (keys registry)))) "every key is a var of the components' namespace")
    (is (every? #(nil? (get registry (symbol "dev.arkaitz.uikit-base" %))) ["btn-class" "subject-of" "with-attrs" "fills" "badge-kinds"])
        "a private function or value has no entry")
    (is (< 40 (count registry)) "witness: the registry holds the kit's components, not a handful")))

(deftest registry-reads-the-source-as-these-forms-show
  ;; The cases the real source cannot isolate, through the reader's own seam.
  (let [derived (fn [forms] (with-redefs [shake/kit-forms (fn [] forms)] (shake/registry)))
        of      (fn [forms name] (get (derived forms) (symbol "dev.arkaitz.uikit-base" name)))]
    (is (= {:classes #{"ui-x"} :prefixes #{}} (of '[(def m {:a "ui-x"}) (defn f [] (m :a))] "f")) "a class reached through a value of the kit")
    (is (= {:classes #{"ui-z"} :prefixes #{}} (of '[(def s "ui-z")] "s")) "a def whose value is a string writes it: it is no docstring")
    (is (= {:classes #{} :prefixes #{}} (of '[(defn f "writes ui-doc" [] nil)] "f")) "a docstring is not counted")
    (is (= {:classes #{"ui-y"} :prefixes #{"ui-y"}} (of '[(defn f [k] (format "ui-y%s" k))] "f")) "what format is handed is the start of a class")
    (is (= {:classes #{} :prefixes #{"ui-q-"}} (of '[(defn f [k] (keyword (name k) "ui-q-"))] "f")) "a name ending in - is a start, wherever it stands")
    (is (= {:classes #{} :prefixes #{}} (of '[(defn f [] "menu-ui-x")] "f")) "ui- inside a longer name starts no class")
    (is (= {:classes #{"ui-y"} :prefixes #{"ui-y"}} (of '[(defn- h [k] (str "ui-y" k)) (defn f [k] (h k))] "f"))
        "a start of a class built in a helper is the caller's too")
    (is (= {:classes #{"ui-a" "ui-b"} :prefixes #{}} (of '[(defn a [] (b) "ui-a") (defn b [] (a) "ui-b")] "a"))
        "two vars that name each other are read once each")
    (is (nil? (of '[(defn- f [] "ui-a")] "f")) "a defn- has no entry")
    (is (nil? (of '[(defn ^:private f [] "ui-a")] "f")) "nor a var marked private")
    (is (= ["uikit-base shake: x builds a class from the bare prefix; no cut could keep it" {:var 'x}]
           (try (derived '[(defn x [k] (str "ui-" (name k)))]) (catch ExceptionInfo e [(ex-message e) (ex-data e)])))
        "a class built from the bare prefix is refused, naming the var")))

;; --- the partition --------------------------------------------------------------------------

(def ^:private host-written
  "The classes kit.css styles that no component writes: a host writes them by hand, and
  they are kept when its files name them. The README lists them."
  #{"ui-form" "ui-grid" "ui-num" "ui-prose" "ui-stack"})

(defn- classes-named
  "Every ui- class a sheet's text names outside its comments — read more crudely than the
  cut reads, inside :not() too."
  [css]
  (set (map second (re-seq #"\.(ui-[A-Za-z0-9_-]+)" (str/replace css #"(?s)/\*.*?\*/" "")))))

(deftest every-class-kit-css-names-is-a-components--the-scripts--or-a-hosts
  (let [registry (shake/registry)
        classes  (set (mapcat :classes (vals registry)))
        prefixes (set (mapcat :prefixes (vals registry)))
        script   (shake/script-classes)
        named    (classes-named (sheet "kit.css"))
        claimed? (fn [c] (or (classes c) (script c) (some #(str/starts-with? c %) prefixes)))]
    (is (< 200 (count named)) "witness: the classes of kit.css were read")
    (is (every? named ["ui-btn" "ui-card" "ui-navbar--collapsed" "ui-stack"]) "witness: among them a component's, the script's and a host's")
    (is (= host-written (set (remove claimed? named)))
        "the classes no component and no script claims are exactly the ones a host writes — one more is a rule the cut would drop from a host that uses it")
    (is (contains? script "ui-navbar--collapsed") "the script names the class it adds to a navbar")
    (is (not (claimed? "ui-zz-nobody")) "witness: a class nobody writes is unclaimed")))

;; --- the cut --------------------------------------------------------------------------------

(def ^:private keep-some
  "Never all nor none: ui-a, ui-c, ui-btn, and everything ui-btn--."
  (shake/keeper {:classes #{"ui-a" "ui-c" "ui-btn"} :prefixes #{"ui-btn--"}}))

(deftest cut-css-cuts-exactly-what-cannot-apply
  ;; Every expected sheet is derived by hand from the rule in cut-css's docstring; every row
  ;; holds a rule that goes and one that stays, so keeping all and dropping all both red.
  (doseq [[label input expected]
          [["a compound needs both its classes" ".ui-a.ui-x{a:1}.ui-a.ui-c{b:2}" ".ui-a.ui-c{b:2}"]
           ["every compound of a complex selector counts" ".ui-a .ui-x{a:1}.ui-x>.ui-a{b:2}.ui-a+.ui-c{c:3}" ".ui-a+.ui-c{c:3}"]
           ["a list stays whole while one of its selectors is kept, and goes with none" ".ui-x,.ui-a,.ui-y{a:1}.ui-x,.ui-y{b:2}" ".ui-x,.ui-a,.ui-y{a:1}"]
           ["a class inside :not() is not required" ".ui-a:not(.ui-x){a:1}.ui-x:not(.ui-a){b:2}" ".ui-a:not(.ui-x){a:1}"]
           ["nor one inside :is()" ":is(.ui-x,.ui-y) .ui-c{a:1}:is(.ui-a,.ui-c) .ui-x{b:2}" ":is(.ui-x,.ui-y) .ui-c{a:1}"]
           ["nor in :where() or :has()" ":where(.ui-x,.ui-y):has(> .ui-z){a:1}.ui-x{b:2}" ":where(.ui-x,.ui-y):has(> .ui-z){a:1}"]
           ["a string in an attribute is no class" "[data-t=\".ui-x, .ui-y\"]{a:1}[a=\"]\"] .ui-x{b:2}" "[data-t=\".ui-x, .ui-y\"]{a:1}"]
           ["a class is kept by its whole name, or by a kept prefix" ".ui-btn{a:1}.ui-btn-group{b:2}.ui-btnx{c:3}.ui-btn--lg{d:4}" ".ui-btn{a:1}.ui-btn--lg{d:4}"]
           ["only a class that starts with ui- is read" ".my-ui-x{a:1}#ui-x{b:2}[data-ui-x]{c:3}.wb-header>.ui-a{d:4}.ui-x{e:5}"
            ".my-ui-x{a:1}#ui-x{b:2}[data-ui-x]{c:3}.wb-header>.ui-a{d:4}"]
           ["a pseudo-class or element is no part of the name" ".ui-x:hover{a:1}.ui-a::before{b:2}.ui-c:focus-visible{c:3}" ".ui-a::before{b:2}.ui-c:focus-visible{c:3}"]
           ["a name with underscores is read whole" ".ui-a__z{a:1}.ui-a{b:2}.ui-c__d{c:3}" ".ui-a{b:2}"]
           ["a comma after a quoted ] still parts the list" "[a=\"]\"] .ui-x,.ui-a{b:2}.ui-x{c:3}" "[a=\"]\"] .ui-x,.ui-a{b:2}"]
           ["a single-quoted string holding a brace is no block" "p{content:'.ui-x{'}.ui-x{e:f}.ui-a{g:h}" "p{content:'.ui-x{'}.ui-a{g:h}"]
           ["an at-rule's name in any case" "@MEDIA print{.ui-x{a:1}}p{b:2}" "p{b:2}"]
           ["an emptied @media goes" "@media print{.ui-x{a:1}}p{b:2}" "p{b:2}"]
           ["a half-emptied one keeps the rest" "@media print{.ui-x{a:1}.ui-a{b:2}}" "@media print{.ui-a{b:2}}"]
           ["nested groups empty from the inside out" "@supports (x:y){@media print{@container (min-width:1px){.ui-x{a:1}}}}.ui-a{b:2}" ".ui-a{b:2}"]
           ["a layer statement stays, and an emptied layer stays empty" "@layer k{@layer b,c;@layer c{.ui-x{a:1}}}" "@layer k{@layer b,c;@layer c{}}"]
           ["so the order of layers never changes" "@layer a{.ui-x{c:d}}@layer b{.ui-a{c:d}}@layer a{.ui-a{c:e}}" "@layer a{}@layer b{.ui-a{c:d}}@layer a{.ui-a{c:e}}"]
           ["@starting-style is cut inside, and goes when emptied" "@starting-style{.ui-x{b:2}}p{c:3}" "p{c:3}"]
           ["@keyframes and other at-rules stay whole" "@keyframes ui-x{0%{a:1}to{a:2}}@font-face{font-family:ui-x}@property --ui-x{syntax:\"*\";inherits:false}.ui-x{z:1}"
            "@keyframes ui-x{0%{a:1}to{a:2}}@font-face{font-family:ui-x}@property --ui-x{syntax:\"*\";inherits:false}"]
           ["order and repeats are kept" ".ui-c{a:1}.ui-x{b:2}.ui-a{c:3}p{d:4}.ui-a{e:5}" ".ui-c{a:1}.ui-a{c:3}p{d:4}.ui-a{e:5}"]
           ["a string holding braces is no block" "p{content:\".ui-x{\"}.ui-x{e:f}.ui-a{g:h}" "p{content:\".ui-x{\"}.ui-a{g:h}"]]]
    (is (= input (optimise/minify-css input)) (str "witness: " label " — the row is written minified, as the cut reads it"))
    (is (not= expected input) (str "witness: " label " — the row cuts something"))
    (is (not= "" expected) (str "witness: " label " — and keeps something"))
    (is (= expected (shake/cut-css input keep-some)) (str "cut-css: " label)))
  (let [asked (atom #{})]
    (shake/cut-css ".ui-a:not(.ui-n) .ui-b[data-x=\".ui-s\"]{a:1}.my-ui-m{b:2}.ui-c{c:3}" (fn [c] (swap! asked conj c) true))
    (is (= #{"ui-a" "ui-b" "ui-c"} @asked) "keep is asked the required classes, by name, and no other")))

(deftest cut-css-refuses-what-is-not-the-kits-css
  (doseq [[label css why]
          [["an escape" ".ui-a\\:x{a:1}" "an escape: the kit writes none"]
           ["a comment a minifier keeps" "/*! k */.ui-a{a:1}" "a comment a minifier keeps: the kit writes none"]
           ["a string never closed" "p{content:\"abc\n;a:1}" "a string is never closed"]
           ["a string open at the end" "p{content:\"abc" "a string is never closed"]
           ["two strings each left open on its line" "p{a:\"abc\n;b:\"def\n}" "a string is never closed"]
           ["a block inside a parenthesis" ".ui-a:not(.ui-x{a:1}" "a { stands inside a parenthesis or a bracket"]
           ["a ; inside a bracket" "@foo [;] .ui-a{a:1}" "a ; stands inside a parenthesis or a bracket"]
           ["a parenthesis closed by a bracket" "p:is(a]{b:1}" "a ] closes what it did not open"]
           ["a bracket closed by a parenthesis" "p[a){b:1}" "a ) closes what it did not open"]
           ["a parenthesis open at the end" "p{a:1}@layer q(" "a parenthesis or a bracket is never closed"]
           ["a ; where a rule is expected" ".ui-a{a:1};.ui-x{b:2}" "\";\" stands where a rule is expected"]
           ["a word where a rule is expected" "p{a:1}q" "\"q\" stands where a rule is expected"]
           ["an at-rule with no ; at the end" "p{a:1}@layer q" "\"@layer q\" stands where a rule is expected"]
           ["a } that closes nothing" "}.ui-a{a:1}" "\"}\" stands where a rule is expected"]
           ["a block never closed" "p{a:1}@media print{.ui-a{b:2}" "a block is never closed"]
           ["a declaration among a group's rules" "@media print{.ui-a{a:1}color:red}" "a declaration stands in an @media, among its rules"]
           ["a rule holding rules of its own" ".ui-a{a:1;.ui-x{b:2}}" "the rule \".ui-a{\" holds rules of its own"]
           ["an @import" ".ui-x{a:1}@import \"a.css\";.ui-a{b:2}" "an @import: the kit writes none"]
           ["an @namespace" "@namespace \"n\";.ui-a{b:2}" "an @namespace: the kit writes none"]
           ["an @charset" "@charset \"utf-8\";.ui-a{b:2}" "an @charset: the kit writes none"]]]
    (is (= [(str "uikit-base shake: the cut does not read this sheet — " why) {:shake why}]
           (try (shake/cut-css css keep-some) (catch ExceptionInfo e [(ex-message e) (ex-data e)])))
        (str "cut-css refuses " label))))

(deftest the-kits-own-sheets-are-the-css-the-cut-reads
  (doseq [name shake/sheets
          :let [css (sheet name) asked (atom 0)]]
    (is (= (optimise/minify-css css) (shake/cut-css css (fn [_] (swap! asked inc) true)))
        (str name ": read without a refusal, and with every class kept it is the minified sheet"))
    (is (< 100 @asked) (str "witness: " name " has classes the cut asked about"))
    (let [none (shake/cut-css css (constantly false))]
      (is (< (count none) (quot (count css) 10)) (str name ": with no class kept, what is left is the little that names none")))))

;; --- what a host keeps ----------------------------------------------------------------------

(defn- kept [files & {:as options}]
  (let [dir (io/file (temp-dir) "src")]
    (doseq [[rel text] files] (put! dir rel text))
    (shake/kept-classes (merge {:sources [dir]} options))))

(defn- keeps
  "Which of `classes` a host of `files` keeps."
  [files classes]
  (set (filter (shake/keeper (kept files)) classes)))

(def ^:private probes
  "A class only that component writes, for each of a few components."
  {"ui-badge--corner" "badge" "ui-card-group" "card-group" "ui-btn-group" "button-group" "ui-crumbs" "crumbs" "ui-pager" "pager"})

(deftest kept-classes-keeps-what-every-component-the-sources-can-reach-writes
  (is (= (set (keys probes)) (set (filter #(not ((shake/script-classes) %)) (keys probes))))
      "witness: no probe class is one the script names, which would be kept whatever the sources say")
  (is (every? (fn [[class component]] (contains? (:classes (entry component)) class)) probes)
      "witness: each probe class is in its component's entry")
  (doseq [[label source expected]
          [["an :as alias" "(ns a (:require [dev.arkaitz.uikit-base :as ui])) (ui/badge :info 1)" #{"ui-badge--corner"}]
           ["a :refer" "(ns a (:require [dev.arkaitz.uikit-base :refer [card-group]])) (card-group)" #{"ui-card-group"}]
           [":refer :all" "(ns a (:require [dev.arkaitz.uikit-base :refer :all])) (button-group {})" #{"ui-btn-group"}]
           ["a prefix list" "(ns a (:require (dev.arkaitz [uikit-base :as ui]))) (ui/pager 1)" #{"ui-pager"}]
           ["a require outside ns" "(ns a) (require '[dev.arkaitz.uikit-base :as k]) (k/crumbs nil [])" #{"ui-crumbs"}]
           [":use" "(ns a (:use dev.arkaitz.uikit-base)) (badge :info 1)" #{"ui-badge--corner"}]
           ["a qualified symbol with no require" "(ns a) (dev.arkaitz.uikit-base/pager 1)" #{"ui-pager"}]
           ["a var as a value, a var quote" "(ns a (:require [dev.arkaitz.uikit-base :as ui])) (map ui/badge [1]) #'ui/pager" #{"ui-badge--corner" "ui-pager"}]
           ["a resolve by strings" "(ns a) (requiring-resolve (symbol \"dev.arkaitz.uikit-base\" \"card-group\"))" #{"ui-card-group"}]
           ["a keyword naming the var" "(ns a) {:component :dev.arkaitz.uikit-base/badge}" #{"ui-badge--corner"}]
           ["a symbol in metadata" "(ns a) ^{:render dev.arkaitz.uikit-base/pager} []" #{"ui-pager"}]
           ["either branch of a reader conditional" "(ns a (:require [dev.arkaitz.uikit-base :as ui])) #?(:cljs (ui/pager 1) :clj (ui/badge :info 1))" #{"ui-pager" "ui-badge--corner"}]
           ["a name at the end of a sentence" "(ns a) ; uses dev.arkaitz.uikit-base. It draws a pager." #{"ui-pager"}]
           ["a file that does not read as Clojure" "(ns a (:require [dev.arkaitz.uikit-base :as ui])) (defn f [ (ui/pager" #{"ui-pager"}]
           ;; The other direction: what must not be kept, so the answer is not everything.
           ["another library's badge is not the kit's" "(ns a (:require [other.lib :refer [badge]] [other.lib :as ui])) (badge) (ui/pager)" #{}]
           ["a longer namespace is another namespace" "(ns a (:require [dev.arkaitz.uikit-base.web :as w] [my.dev.arkaitz.uikit-base :as m])) (w/badge) (m/pager)" #{}]
           ["a longer name is another name" "(ns a (:require [dev.arkaitz.uikit-base :as ui])) (ui/badges) (ui/my-pager) (ui/pager-x) (ui/pager?) (ui/pager2) (ui/pager_x)" #{}]
           ["half of the kit's name is not the kit" "(ns a (:require [dev.arkaitz.web-base :as wb])) ; see the uikit-base docs\n(defn f [pager] pager)" #{}]
           ["nor the start of it alone" "(ns a) ; a dev.arkaitz project\n(defn f [pager] pager)" #{}]
           ["nor is its other half" "(ns a (:require [dev.arkaitz.auth-base :as ab])) (defn f [pager] pager)" #{}]]]
    (is (= expected (keeps {"a.clj" source} (keys probes))) (str "kept-classes: " label)))
  (is (= #{"ui-btn--lg" "ui-btn"} (keeps {"a.clj" "(ns a (:require [dev.arkaitz.uikit-base :as ui])) (ui/button {} 1)"} ["ui-btn" "ui-btn--lg" "ui-zother"]))
      "a component's entry brings the starts of the classes it builds: a host that calls button keeps every ui-btn-- class")
  (is (= #{"ui-pager"} (keeps {"a.clj" "(ns a (:require [dev.arkaitz.uikit-base :as ui])) (ui/pager 1)" "b.cljc" "(ns b (:require [other.lib :as ui])) (ui/badge)"} (keys probes)))
      "a name counts in the file that names the kit, not in another")
  (is (= #{"ui-pager" "ui-card-group"} (keeps {"a.clj" "(ns a (:require [dev.arkaitz.uikit-base :as ui])) (ui/pager 1)" "sub/b.clj" "(ns b (:require [dev.arkaitz.uikit-base :as ui])) (ui/card-group)"} (keys probes)))
      "every file contributes, in every directory")
  (is (= #{"ui-badge--corner"} (keeps {"routes.edn" "{:page dev.arkaitz.uikit-base/badge}"} (keys probes))) "a file of any kind is read: a var named in EDN")
  (let [one (io/file (temp-dir) "one") two (io/file (temp-dir) "two")]
    (put! one "a.clj" "(ns a (:require [dev.arkaitz.uikit-base :as ui])) (ui/pager 1)")
    (put! two "b.clj" "(ns b (:require [dev.arkaitz.uikit-base :as ui])) (ui/card-group)")
    (is (= #{"ui-pager" "ui-card-group"} (set (filter (shake/keeper (shake/kept-classes {:sources [one two]})) (keys probes))))
        "every directory of :sources is read")))

(deftest kept-classes-keeps-every-class-a-name-in-the-sources-can-start
  (let [asked ["ui-k1" "ui-k2" "ui-s1" "ui-s2" "ui-zbtn" "ui-zbtn--lg" "ui-zbtnx" "ui-zcol-3" "ui-zcolx" "ui-zsm:x" "ui-zw-1/2"
               "ui-zsym" "ui-zrx" "ui-zopen" "ui-ztpl" "ui-z_b" "ui-zq" "ui-zdoc" "ui-zno" "ui-zother"]]
    (doseq [[label files expected]
            [["hiccup keywords and a class string" {"a.clj" "(ns a) [:div.ui-k1.ui-k2#id {:class \"ui-s1 ui-s2\"}]"} #{"ui-k1" "ui-k2" "ui-s1" "ui-s2"}]
             ["a whole name keeps what is put after it" {"a.clj" "(ns a) (str \"ui-zbtn\" (when lg? \"--lg\"))"} #{"ui-zbtn" "ui-zbtn--lg" "ui-zbtnx"}]
             ["a name ending in - keeps what starts so" {"a.clj" "(ns a) (str \"ui-zcol-\" n)"} #{"ui-zcol-3"}]
             ["a name with : or /" {"a.clj" "(ns a) {:class \"ui-zsm:x ui-zw-1/2\"}"} #{"ui-zsm:x" "ui-zw-1/2"}]
             ["a symbol, a regex, an underscore" {"a.clj" "(ns a) (name 'ui-zsym) #\"ui-zrx\" [:p.ui-z_b]"} #{"ui-zsym" "ui-zrx" "ui-z_b"}]
             ["a script and a template of the host" {"a.js" "el.classList.add(\"ui-zopen\")" "t.html" "<p class=ui-ztpl>"} #{"ui-zopen" "ui-ztpl"}]
             ["a class after an escape in a string" {"a.clj" "(ns a) \"x\\nui-k1\" \"\\tui-k2\" \"\\u0020ui-s1\""} #{"ui-k1" "ui-k2" "ui-s1"}]
             ["a docstring and a comment: a word is a word" {"a.clj" "(ns a \"Uses ui-zdoc.\") ; ui-zdoc"} #{"ui-zdoc"}]
             ["ui- inside another name starts no class" {"a.clj" "(ns a) \"my-ui-zno\" :x.my-ui-zno 'xui-zno"} #{}]]]
      (is (= expected (keeps files asked)) (str "kept-classes: " label))))
  (let [dir (io/file (temp-dir) "s")]
    (io/make-parents (io/file dir "t.html"))
    (with-open [o (io/output-stream (io/file dir "t.html"))] (.write o (.getBytes "<p class=ui-ztpl>" "UTF-16")))
    (is (= #{"ui-ztpl"} (set (filter (shake/keeper (shake/kept-classes {:sources [dir]})) ["ui-ztpl" "ui-zother"]))) "a UTF-16 template's class is read"))
  (let [real (io/file (temp-dir) "real") dir (io/file (temp-dir) "s")]
    (put! real "v.clj" "(ns v) [:p.ui-zlinked]")
    (put! dir "a.clj" "(ns a)")
    (Files/createSymbolicLink (.toPath (io/file dir "linked")) (.toPath real) (make-array FileAttribute 0))
    (Files/createSymbolicLink (.toPath (io/file dir "one.clj")) (.toPath (put! (io/file (temp-dir) "f") "w.clj" "(ns w) [:p.ui-zfile]")) (make-array FileAttribute 0))
    (is (= #{"ui-zlinked" "ui-zfile"} (set (filter (shake/keeper (shake/kept-classes {:sources [dir]})) ["ui-zlinked" "ui-zfile" "ui-zother"])))
        "a linked source directory is followed, and a linked file read"))
  (let [answer (kept {"a.clj" "(ns a)"} :safelist #{"ui-zsafe"})]
    (is (= (conj (shake/script-classes) "ui-zsafe") (:classes answer)) "a host that writes nothing keeps the script's classes and its :safelist, as whole names")
    (is (= #{} (:prefixes answer)) "and no start of a class")
    (is (contains? (:classes answer) "ui-navbar--collapsed") "witness: among the script's, the class it adds to a navbar")))

(deftest kept-classes-refuses-what-would-keep-nothing-or-everything
  (let [refused (fn [f] (try (f) ::returned (catch ExceptionInfo e [(ex-message e) (ex-data e)])))
        dir     (io/file (temp-dir) "src")]
    (let [f (put! dir "late.clj" "(ns late)\n\"my-ui-zz\" \"ui-ok\"\n\n\n(str \"ui-\" x)")
          [m d] (refused #(shake/kept-classes {:sources [dir]}))]
      (is (and (= {:source (str f)} d) (str/starts-with? (str m) (str "uikit-base shake: " f " line 5 writes the bare prefix \"ui-\"")))
          (str "the bare prefix is refused, naming the file and its own line: " m))
      (.delete f))
    (is (= [(str "uikit-base shake: :sources " (pr-str [(str dir)]) " hold no file — the cut reads the host's sources, and nothing read would be nothing kept")
            {:sources [(str dir)]}]
           (refused #(shake/kept-classes {:sources [dir]})))
        "a directory with no file is refused: zero files read is no answer")
    (let [missing (io/file dir "nowhere")]
      (is (= [(str "uikit-base shake: :sources names " missing ", which is no directory") {:source (str missing)}]
             (refused #(shake/kept-classes {:sources [missing]})))
          "a directory that is none is refused, naming it"))
    (is (= {:sources []} (second (refused #(shake/kept-classes {:sources []})))) "no :sources at all is refused")))

;; --- the step -------------------------------------------------------------------------------

(deftest cut-writes-both-sheets-cut-to-what-the-host-keeps
  (let [base (temp-dir) src (io/file base "src") out (io/file base "out")
        public (io/file out "dev/arkaitz/uikit_base/public")]
    (put! src "app/views.clj" "(ns app.views (:require [dev.arkaitz.uikit-base :as ui]))\n(defn page [] [:div.ui-stack.ui-d-none (ui/card-group)])")
    (let [result (shake/cut! {:sources [src] :out out :safelist #{"ui-m-3"}})
          kit    (slurp (io/file public "kit.css") :encoding "UTF-8")
          utils  (slurp (io/file public "ui-utilities.css") :encoding "UTF-8")]
      (is (= #{"kit.css" "ui-utilities.css"} (set (.list public))) "both sheets are written under the kit's public root, and nothing else")
      (is (str/includes? kit ".ui-card-group{") "a rule of a component the host calls stays")
      (is (str/includes? kit ".ui-stack") "and one of a class the host writes by hand")
      (is (str/includes? (optimise/minify-css (sheet "kit.css")) ".ui-accordion{") "witness: the whole sheet styles a component the host does not call")
      (is (not (str/includes? kit ".ui-accordion{")) "whose rule is gone from the cut sheet")
      (is (and (str/includes? utils ".ui-d-none{") (str/includes? utils ".ui-m-3{")) "the utilities the host names, and its :safelist, stay")
      (is (str/includes? (optimise/minify-css (sheet "ui-utilities.css")) ".ui-d-flex{") "witness: the whole utilities sheet has others")
      (is (not (str/includes? utils ".ui-d-flex{")) "which are gone")
      (is (= {"kit.css" {:before (count (optimise/minify-css (sheet "kit.css"))) :after (count kit)}
              "ui-utilities.css" {:before (count (optimise/minify-css (sheet "ui-utilities.css"))) :after (count utils)}}
             (:sheets result))
          "it answers each sheet's size, whole and cut")
      (is (< (count kit) (quot (count (sheet "kit.css")) 2)) "witness: the cut is a real one")
      (is (= (shake/kept-classes {:sources [src] :safelist #{"ui-m-3"}}) (:kept result)) "and what it kept, as kept-classes answers it")
      (is (contains? (:classes (:kept result)) "ui-card-group") "witness: which holds what the host's component writes"))
    (let [out3 (io/file base "out3") real shake/cut-css calls (atom 0)]
      (is (thrown-with-msg? ExceptionInfo #"second sheet"
                            (with-redefs [shake/cut-css (fn [css keep?] (if (= 2 (swap! calls inc)) (throw (ex-info "second sheet refused" {})) (real css keep?)))]
                              (shake/cut! {:sources [src] :out out3})))
          "witness: the second sheet is refused")
      (is (not (.exists out3)) "a sheet refused leaves the first unwritten too"))
    (let [out2 (io/file base "out2")]
      (put! src "bare.clj" "(ns bare) (str \"ui-\" x)")
      (is (thrown-with-msg? ExceptionInfo #"writes the bare prefix" (shake/cut! {:sources [src] :out out2})) "a host it refuses stops the step")
      (is (not (.exists out2)) "with nothing written"))))
