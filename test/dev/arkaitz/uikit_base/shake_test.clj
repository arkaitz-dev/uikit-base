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
  (is (= {:classes #{"ui-btn-group"} :prefixes #{} :icons #{}} (entry "button-group"))
      "button-group writes one class (uikit_base.clj, button-group)")
  (is (= {:classes #{"ui-card-group"} :prefixes #{} :icons #{}} (entry "card-group")) "card-group writes one class")
  (is (= {:classes #{"ui-spinner" "ui-spinner--grow" "ui-sr-only"} :prefixes #{"ui-spinner--grow" "ui-spinner--"} :icons #{}} (entry "spinner"))
      "spinner: its class, the two it hands to str — each the start of a class — and the keyword's ui-sr-only")
  (is (= {:classes #{"ui-badge" "ui-badge--corner" "ui-sr-only"} :prefixes #{"ui-badge" "ui-badge--"} :icons #{}} (entry "badge"))
      "badge: what it hands to str, the corner class, and ui-sr-only through the private subject-of")
  (is (= {:classes #{"ui-icon" "ui-icon--flip"} :prefixes #{"ui-icon" "ui-icon--"} :icons #{}} (entry "icon"))
      "icon: the two it hands to str, each the start of a class (a tone's), and the mirror's literal; no icon of its own")
  (is (= {:classes #{"ui-close" "ui-sr-only" "ui-icon" "ui-icon--flip"} :prefixes #{"ui-icon" "ui-icon--"} :icons #{"x"}} (entry "close-button"))
      "close-button: its class, the keyword's, and what icon writes, since it draws one: the x")
  (is (not (contains? (:classes (entry "badge")) "ui-position-relative"))
      "a docstring names no class the component writes: badge's speaks of ui-position-relative")
  (is (contains? (:classes (entry "button")) "ui-btn") "button writes ui-btn, which only its private btn-class spells")
  (is (contains? (:prefixes (entry "button")) "ui-btn--") "and every ui-btn-- class, put together from a variant")
  (is (contains? (:classes (entry "dialog")) "ui-close") "dialog draws a close-button, and writes what that writes")
  (is (not (contains? (:classes (entry "badge")) "ui-btn")) "an entry holds its own component's classes, not every one")
  ;; The icons, read from each component: kind-icons is a private value notice, alert and
  ;; toast reach; toast reaches the x only through close-button.
  (let [kinds #{"circle-check" "info" "triangle-alert" "circle-x"}]
    (is (= kinds (:icons (entry "notice"))) "notice draws its kind's icon, one of four, through the private kind-icons")
    (is (= (conj kinds "x") (:icons (entry "alert"))) "alert: its kind's icon and the x of its dismiss")
    (is (= (conj kinds "x") (:icons (entry "toast"))) "toast: its kind's icon, and the x of the close-button it draws")
    (is (= #{"menu"} (:icons (entry "navbar"))) "navbar: its toggle's menu")
    (is (= #{"chevron-left" "chevron-right"} (:icons (entry "carousel"))) "carousel: its previous and next")
    (is (= (into kinds #{"x" "menu" "chevron-left" "chevron-right"}) (set (mapcat :icons (vals (shake/registry)))))
        "every icon the kit draws of its own, and no other: a new one reds here until it is read and listed"))
  (let [registry (shake/registry)]
    (is (= #{"dev.arkaitz.uikit-base"} (set (map namespace (keys registry)))) "every key is a var of the components' namespace")
    (is (every? #(nil? (get registry (symbol "dev.arkaitz.uikit-base" %))) ["btn-class" "subject-of" "with-attrs" "fills" "badge-kinds"])
        "a private function or value has no entry")
    (is (< 40 (count registry)) "witness: the registry holds the kit's components, not a handful")))

(deftest registry-reads-the-source-as-these-forms-show
  ;; The cases the real source cannot isolate, through the reader's own seam.
  (let [derived (fn [forms] (with-redefs [shake/kit-forms (fn [] forms)] (shake/registry)))
        of      (fn [forms name] (get (derived forms) (symbol "dev.arkaitz.uikit-base" name)))]
    (is (= {:classes #{"ui-x"} :prefixes #{} :icons #{}} (of '[(def m {:a "ui-x"}) (defn f [] (m :a))] "f")) "a class reached through a value of the kit")
    (is (= {:classes #{"ui-z"} :prefixes #{} :icons #{}} (of '[(def s "ui-z")] "s")) "a def whose value is a string writes it: it is no docstring")
    (is (= {:classes #{} :prefixes #{} :icons #{}} (of '[(defn f "writes ui-doc" [] nil)] "f")) "a docstring is not counted")
    (is (= {:classes #{"ui-y"} :prefixes #{"ui-y"} :icons #{}} (of '[(defn f [k] (format "ui-y%s" k))] "f")) "what format is handed is the start of a class")
    (is (= {:classes #{} :prefixes #{"ui-q-"} :icons #{}} (of '[(defn f [k] (keyword (name k) "ui-q-"))] "f")) "a name ending in - is a start, wherever it stands")
    (is (= {:classes #{} :prefixes #{} :icons #{}} (of '[(defn f [] "menu-ui-x")] "f")) "ui- inside a longer name starts no class")
    (is (= {:classes #{"ui-y"} :prefixes #{"ui-y"} :icons #{}} (of '[(defn- h [k] (str "ui-y" k)) (defn f [k] (h k))] "f"))
        "a start of a class built in a helper is the caller's too")
    (is (= {:classes #{"ui-a" "ui-b"} :prefixes #{} :icons #{}} (of '[(defn a [] (b) "ui-a") (defn b [] (a) "ui-b")] "a"))
        "two vars that name each other are read once each")
    (is (= #{"star"} (:icons (of '[(def ^:private m {:a :lucide/star}) (defn f [] (m :a))] "f")))
        "an icon reached through a private value of the kit")
    (is (= #{} (:icons (of '[(defn f [] [:feather/star ":lucide/star" 'lucide/star])] "f")))
        "a keyword of another namespace, a string and a symbol name no icon")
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

(def ^:private core-script-classes
  "The classes the part of ui.js every release ships names, written here by reading it."
  #{"ui-dropdown--align-end" "ui-dropdown--end" "ui-dropdown--start" "ui-dropdown--up" "ui-dropdown__menu" "ui-navbar"
    "ui-navbar--collapsed" "ui-navbar__brand" "ui-navbar__panel" "ui-offcanvas" "ui-popover" "ui-tooltip"})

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
    (is (= (conj core-script-classes "ui-zsafe") (:classes answer))
        "a host that writes nothing keeps its :safelist and the classes the script's first part names, as whole names")
    (is (= #{} (:sections answer)) "and no section of the script")
    (is (= #{} (:prefixes answer)) "and no start of a class")
    (is (contains? (:classes answer) "ui-navbar--collapsed") "witness: among the script's, the class it adds to a navbar")))

(deftest kept-classes-keeps-the-sections-of-the-script-whose-component-the-host-can-draw
  (let [kit      "(ns a (:require [dev.arkaitz.uikit-base :as ui])) "
        carousel #{"ui-carousel" "ui-carousel--fade" "ui-carousel__controls" "ui-carousel__indicator" "ui-carousel__indicators"
                   "ui-carousel__next" "ui-carousel__rotate" "ui-carousel__slide" "ui-carousel__viewport"}
        nothing  (kept {"a.clj" "(ns a)"})
        calls    (kept {"a.clj" (str kit "(ui/carousel {} [])")})
        safe     (kept {"a.clj" "(ns a)"} :safelist #{"ui-carousel"})]
    (is (= #{"tooltip" "toast" "carousel" "scrollspy"} (set (keys shake/script-sections))) "witness: the sections the script is cut by")
    (is (= #{"carousel"} (:sections calls)) "a host that calls the carousel keeps its section, and no other")
    (is (= [] (sort (remove (:classes calls) carousel))) "with every class that section names")
    (is (= [#{} #{}] [(:sections nothing) (set (filter #(str/starts-with? % "ui-carousel") (:classes nothing)))])
        "a host that names no carousel keeps neither the section nor a class of it")
    (doseq [[section class] {"tooltip" "ui-tooltip" "toast" "ui-toast" "carousel" "ui-carousel" "scrollspy" "ui-scrollspy"}]
      (is (= #{section} (:sections (kept {"a.clj" "(ns a)"} :safelist #{class}))) (str class ", the class every " section " carries, kept by name alone keeps its section")))
    (doseq [[section class] {"tooltip" "ui-tooltip-wrap" "toast" "ui-toast__close" "carousel" "ui-carousel__viewport"}]
      (is (= #{section} (:sections (kept {"a.clj" "(ns a)"} :safelist #{class})))
          (str class ", a class the " section "'s script names, kept by name alone keeps its section: a host that reaches the"
               " component unseen and safelists what it draws must not ship it without its script")))
    (is (= #{} (:sections (kept {"a.clj" "(ns a)"} :safelist #{"ui-navbar" "ui-dropdown__menu" "ui-popover"})))
        "a class the first part names keeps no section")
    (is (= #{} (:sections (kept {"a.clj" (str kit "(ui/toasts)")})))
        "the region toasts appear in is no toast: a host that draws the region and never a toast ships no script for one")
    (is (contains? (:classes safe) "ui-carousel__viewport")
        "and the classes the section names, which nothing else brought here: the safelist names one class, no component is called")
    (is (contains? core-script-classes "ui-tooltip") "witness: the script's first part names a tooltip's class, for the Esc that hides them")
    (is (= [true #{} false] [(contains? (:classes nothing) "ui-tooltip") (:sections nothing) (contains? (:classes nothing) "ui-tooltip-wrap")])
        "which does not keep the tooltips' section: sections are chosen before the script's own classes are added")
    (is (= #{"tooltip"} (:sections (kept {"a.clj" (str kit "(ui/tooltip {} 1 2)")}))) "a host that calls tooltip keeps its section")
    (is (= #{"toast"} (:sections (kept {"a.clj" "(ns a) [:div.ui-toast]"}))) "a class written by hand keeps its section")
    (is (= #{"toast" "scrollspy"} (:sections (kept {"a.clj" (str kit "(ui/toast r {} 1) (ui/scrollspy {} [])")}))) "each component its own")))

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

;; --- the script ----------------------------------------------------------------------------

(def ^:private script-fixture
  (str/join "\n" ["(function () {" "  // head" "  var u = \"// x\";" "  a(); // t" "" "  // [toast]" "  function t() {}"
                  "  // [carousel]" "  function c() {}" "  // of the carousel" "  // [tooltip]" "  function p() {}"
                  "  // [scrollspy]" "" "  function s() {}" "  // [core]" "  end();" "})();" ""]))

;; --- the icons a host keeps -------------------------------------------------------------------

(def ^:private kind-icons #{"circle-check" "info" "triangle-alert" "circle-x"})

(defn- refusal-of [f] (try (f) ::returned (catch ExceptionInfo e [(ex-message e) (ex-data e)])))

(deftest kept-classes-keeps-the-icons-the-host-can-draw
  (let [kit "(ns a (:require [dev.arkaitz.uikit-base :as ui])) "]
    (doseq [[label files expected]
            [["a host that calls notice keeps the four kinds' icons" {"a.clj" (str kit "(ui/notice r :ok \"Saved.\")")} kind-icons]
             ["a host that calls only button keeps none" {"a.clj" (str kit "(ui/button {} \"Go\")")} #{}]
             ["an icon the host writes, in a file that never names the kit" {"a.clj" "(ns a) (def i :lucide/star)"} #{"star"}]
             ["a longer name is read whole" {"a.clj" "(ns a) [:lucide/circle-check-big]"} #{"circle-check-big"}]
             ["a sentence's dot ends no name" {"a.clj" "(ns a) ; draw :lucide/house."} #{"house"}]
             ["every file, the union" {"a.clj" "(ns a) :lucide/star" "sub/b.cljc" "(ns b) {:i :lucide/zap}"} #{"star" "zap"}]
             ["inside another name it is no icon" {"a.clj" "(ns a) 'my:lucide/star"} #{}]
             ["after a markup's > or an =" {"t.html" "<code>:lucide/star</code>" "c.edn" "{:k=:lucide/zap}"} #{"star" "zap"}]
             ["prose's marks around a name" {"README.md" "Draw **:lucide/star**, or is it :lucide/zap?"} #{"star" "zap"}]
             ["a bare :lucide/, or a placeholder, names nothing" {"a.clj" "(ns a) ; :lucide/ is the namespace, as in :lucide/<name>"} #{}]]]
      (is (= expected (:icons (kept files))) (str "kept-classes :icons: " label)))
    (let [answer (kept {"a.clj" (str kit "(ui/button {} \"Go\")")})]
      (is (contains? (:prefixes answer) "ui-btn--") "witness: the button-only host's file was read and its component kept"))
    (is (= (conj kind-icons "zap") (:icons (kept {"a.clj" (str kit "(ui/notice r :ok 1)")} :safelist-icons #{"zap"})))
        ":safelist-icons is kept beside what the sources keep")
    (is (= ["uikit-base shake: " " line 3 writes :lucide/x-nope, and the kit's sprite holds no icon of that name" "x-nope"]
           (let [[m d] (refusal-of #(kept {"app/views.clj" "(ns app.views)\n\n(def i :lucide/x-nope)"}))
                 file (:source d)]
             [(subs m 0 (str/index-of m file)) (subs m (+ (str/index-of m file) (count file))) (:icon d)]))
        "an icon the sprite lacks is refused, naming the file and its line")
    (is (str/ends-with? (:source (second (refusal-of #(kept {"app/views.clj" "(ns app.views)\n\n(def i :lucide/x-nope)"})))) "app/views.clj")
        "witness: the file named is the one that writes it")
    (is (= ["uikit-base shake: " " line 1 writes :lucide/stra, and the kit's sprite holds no icon of that name" "stra"]
           (let [[m d] (refusal-of #(kept {"a.clj" ";; draw :lucide/stra."}))
                 file (:source d)]
             [(subs m 0 (str/index-of m file)) (subs m (+ (str/index-of m file) (count file))) (:icon d)]))
        "prose is read: a comment that misspells an icon is refused, as the docstring says")
    (is (= ["uikit-base shake: :safelist-icons names nope, zed, and the kit's sprite holds no icon of that name" {:safelist-icons #{"nope" "zed"}}]
           (refusal-of #(kept {"a.clj" "(ns a)"} :safelist-icons #{"zed" "nope" "star"})))
        "a safelisted icon the sprite lacks is refused, naming it")))

;; --- the cut of the sprite -------------------------------------------------------------------

(def ^:private toy-sprite
  "A sprite of the shape the build writes, its symbols deliberately out of order."
  (str "<svg xmlns=\"http://www.w3.org/2000/svg\">\n<!-- licence -->\n"
       "<symbol id=\"b\" viewBox=\"0 0 24 24\"><path d=\"M1\"/></symbol>\n"
       "<symbol id=\"a\" viewBox=\"0 0 24 24\"><path d=\"M2\"/></symbol>\n"
       "<symbol id=\"a-b\" viewBox=\"0 0 24 24\"><path d=\"M3\"/></symbol>\n"
       "</svg>\n"))

(deftest cut-sprite-keeps-exactly-the-icons-named-in-the-sprites-order
  (let [head "<svg xmlns=\"http://www.w3.org/2000/svg\">\n<!-- licence -->\n"]
    (is (= (str head "<symbol id=\"a\" viewBox=\"0 0 24 24\"><path d=\"M2\"/></symbol>\n</svg>\n") (shake/cut-sprite toy-sprite #{"a"}))
        "one icon: the head, the licence, its symbol and the close — a-b, which starts so, is not kept")
    (is (= (str head "<symbol id=\"b\" viewBox=\"0 0 24 24\"><path d=\"M1\"/></symbol>\n<symbol id=\"a-b\" viewBox=\"0 0 24 24\"><path d=\"M3\"/></symbol>\n</svg>\n")
           (shake/cut-sprite toy-sprite ["a-b" "b"]))
        "two icons, in the order the sprite holds them, not the order asked")
    (is (= (str head "</svg>\n") (shake/cut-sprite toy-sprite #{})) "none: the head and the close only")
    (is (= ["uikit-base shake: the sprite has no icon nope, zed" {:missing #{"nope" "zed"}}] (refusal-of #(shake/cut-sprite toy-sprite #{"a" "zed" "nope"})))
        "a name the sprite lacks is refused, naming it"))
  (let [sprite (sheet "icons.svg")
        ids    (set (map second (re-seq #"<symbol id=\"([^\"]+)\"" sprite)))]
    (is (< 1000 (count ids)) "witness: the kit's sprite holds Lucide's set")
    (is (= sprite (shake/cut-sprite sprite ids)) "every icon kept is the kit's sprite, byte for byte"))
  (let [shape "uikit-base shake: icons.svg is not the sprite the build writes — an <svg> line, one <symbol> to a line, then </svg>"]
    (doseq [[label sprite]
            [["no close" (str/replace toy-sprite "</svg>\n" "")]
             ["text after the close" (str toy-sprite "<x/>\n")]
             ["no <svg> line" (str/replace toy-sprite "<svg xmlns=\"http://www.w3.org/2000/svg\">\n" "")]
             ["no head at all" (subs toy-sprite (str/index-of toy-sprite "<symbol"))]
             ["a comment between symbols" (str/replace toy-sprite "<symbol id=\"a\"" "<!-- x -->\n<symbol id=\"a\"")]
             ["two symbols on one line" (str/replace toy-sprite "</symbol>\n<symbol id=\"a\"" "</symbol><symbol id=\"a\"")]
             ["an id outside Lucide's spelling" (str/replace toy-sprite "id=\"a-b\"" "id=\"A_b\"")]]]
      (is (= [shape {}] (refusal-of #(shake/cut-sprite sprite #{}))) (str "refused: " label)))))

(defn- fixture-cut [& sections]
  (str/join "\n" (concat ["(function () {" "  var u = \"// x\";" "  a(); // t"] sections ["  end();" "})();" ""])))

(deftest cut-script-ships-the-first-part-and-the-sections-kept--without-comment-lines
  (is (= (fixture-cut) (shake/cut-script script-fixture #{}))
      "no section kept: the first part and the last, a `//` in a string and a comment after code left as they are")
  (is (= (fixture-cut "  function t() {}" "  function s() {}") (shake/cut-script script-fixture #{"toast" "scrollspy"}))
      "the sections kept, in the script's order, and no other")
  (is (= (fixture-cut "  function t() {}" "  function c() {}" "  function p() {}" "  function s() {}")
         (shake/cut-script script-fixture (set (keys shake/script-sections))))
      "every section kept is the whole script without its comment lines and its blank ones")
  (is (= (fixture-cut "  function t() {}" "  function s() {}") (shake/cut-script script-fixture ["toast" "scrollspy"]))
      "the sections to keep may be any collection of names"))

(def ^:private section-code-lines
  "The lines of code of each section of ui.js, counted by reading it (2026-12-08; the carousel's
  one more 2026-12-11, its scrollend re-aim of a scroll no press started)."
  {"tooltip" 18 "toast" 20 "carousel" 68 "scrollspy" 19})

(def ^:private section-names
  "What each section of ui.js declares. ui_js_test reads the same from the script and holds
  its own copy to it; this one is held to the sections the build knows, below."
  {"tooltip" ["tipOf" "showTip" "hideTip"] "toast" ["dismiss"] "carousel" ["stillMotion" "go" "show" "rotate"] "scrollspy" ["spies" "spy"]})

(defn- uses?
  "Whether `script` declares, calls or reads `nm` as a name of its own: a property of that
  name, or a longer word, is another thing."
  [script nm]
  (boolean (re-find (re-pattern (str "(?<![\\w$.\"-])" nm "(?![\\w$-])")) script)))

(defn- in-order?
  "Whether `part` is `whole` with some of its items left out, the rest in their order."
  [part whole]
  (loop [part (seq part) whole (seq whole)]
    (cond (nil? part) true
          (nil? whole) false
          (= (first part) (first whole)) (recur (next part) (next whole))
          :else (recur part (next whole)))))

(deftest cut-script-of-the-kits-own-script
  (let [source (sheet "ui.js")
        all    (set (keys shake/script-sections))
        code   (vec (remove #(re-matches #"\s*(//.*)?" %) (str/split-lines source)))
        whole  (shake/cut-script source all)]
    (is (= 212 (count code)) "witness: the script's lines of code, read here by this test's own rule")
    (is (= all (set (keys section-names)) (set (keys section-code-lines))) "witness: every section the build knows is counted and named here")
    (is (and (in-order? [1 3] [1 2 3]) (not (in-order? [3 1] [1 2 3])) (not (in-order? [1 4] [1 2 3]))) "witness: in-order? tells a line moved or foreign")
    (is (= code (str/split-lines whole)) "every section kept: exactly the script's lines of code, in order")
    (is (and (str/ends-with? whole "})();\n") (str/starts-with? whole "(function () {\n")) "from its first line to its last, ending in a newline")
    (doseq [[section names] section-names]
      (is (every? #(uses? whole %) names) (str "witness: the whole script uses what " section " declares: " names)))
    (doseq [dropped (sort all)
            :let [cut (shake/cut-script source (disj all dropped)) lines (str/split-lines cut)]]
      (is (= (- (count code) (section-code-lines dropped)) (count lines)) (str "without " dropped ", its lines of code are gone and no other"))
      (is (in-order? lines code) (str "without " dropped ", what is left is the script's own lines in their order"))
      (is (= [] (filter #(uses? cut %) (section-names dropped))) (str "without " dropped ", nothing left uses a name it declared"))
      (is (every? #(uses? cut %) (mapcat section-names (disj all dropped))) (str "without " dropped ", every other section is whole"))
      (is (str/includes? cut "\n  init();\n") (str "without " dropped ", the inits still run")))
    (let [core (shake/cut-script source #{})]
      (is (= 87 (count (str/split-lines core))) "no section kept: the 87 lines every release ships")
      (is (= [] (filter #(uses? core %) (mapcat val section-names))) "which use no name a section declares")
      (is (= core-script-classes (set (re-seq #"(?<![A-Za-z0-9_-])ui-[A-Za-z0-9_-]*" core))) "and name these classes, read from the script"))))

(deftest cut-script-refuses-a-script-or-a-section-it-cannot-place
  (let [refused (fn [script kept] (try (shake/cut-script script kept) ::returned (catch ExceptionInfo e [(ex-message e) (ex-data e)])))
        without #(str/replace script-fixture % "")]
    (is (= ["uikit-base shake: ui.js has no section core, toasts to keep" {:unknown #{"toasts" "core"}}] (refused script-fixture #{"toasts" "core" "toast"}))
        "a section asked for that the script does not have, core among them: it is no section to keep or leave")
    (is (= ["uikit-base shake: ui.js line 6 opens a section the build does not know, toasts" {:line 6 :section "toasts"}]
           (refused (str/replace script-fixture "// [toast]" "// [toasts]") #{}))
        "a marker naming no section")
    (is (= ["uikit-base shake: ui.js line 8 opens its section toast a second time" {:line 8 :section "toast"}]
           (refused (str/replace script-fixture "// [carousel]" "// [toast]") #{}))
        "a section opened twice")
    (is (= ["uikit-base shake: ui.js never opens its section tooltip" {:opened ["toast" "carousel" "scrollspy"]}] (refused (without "  // [tooltip]\n") #{}))
        "a section never opened")
    (is (= ["uikit-base shake: ui.js ends inside its section scrollspy, where what runs every init must be core's" {:section "scrollspy"}]
           (refused (without "  // [core]\n") #{}))
        "a script that does not end in core")
    (doseq [[label script line] [["after code" (str/replace script-fixture "  a(); // t" "  a(); // [toast]") 4]
                                 ["with spaces inside, which would leave what follows in the section before" (str/replace script-fixture "  // [core]" "  // [ core ]") 16]
                                 ["at another indentation" (str/replace script-fixture "  // [toast]" "// [toast]") 6]
                                 ["written tight" (str/replace script-fixture "  // [toast]" "  //[toast]") 6]
                                 ["with words after it, which would leave what follows in the section before"
                                  (str/replace script-fixture "  // [core]" "  // [core] again\n  // [core]") 16]]]
      (is (= [(str "uikit-base shake: ui.js line " line " holds what reads as a section marker and is not written as one: `  // [name]`,"
                   " alone on its line, two spaces before it and nothing after; a comment may not open with a bracket")
              {:line line}]
             (refused script #{}))
          (str "a marker " label)))))

;; --- the step -------------------------------------------------------------------------------

(deftest cut-writes-both-sheets-cut-to-what-the-host-keeps
  (let [base (temp-dir) src (io/file base "src") out (io/file base "out")
        public (io/file out "dev/arkaitz/uikit_base/public")]
    (put! src "app/views.clj" "(ns app.views (:require [dev.arkaitz.uikit-base :as ui]))\n(defn page [] [:div.ui-stack.ui-d-none (ui/card-group)])")
    (let [result (shake/cut! {:sources [src] :out out :safelist #{"ui-m-3"}})
          kit    (slurp (io/file public "kit.css") :encoding "UTF-8")
          utils  (slurp (io/file public "ui-utilities.css") :encoding "UTF-8")]
      (is (= #{"kit.css" "ui-utilities.css" "ui.js" "icons.svg"} (set (.list public))) "both sheets, the script and the sprite are written under the kit's public root, and nothing else")
      (let [script (slurp (io/file public "ui.js") :encoding "UTF-8")]
        (is (str/includes? (sheet "ui.js") "function go(") "witness: the whole script holds the carousel's")
        (is (not (str/includes? script "function go(")) "which is gone from the script of a host that draws none")
        (is (str/includes? script "\n  init();\n") "the part every release ships is there")
        (is (= [] (filter #(re-matches #"\s*(//.*)?" %) (str/split-lines script))) "and no line is a comment or blank")
        (is (= {:sections #{}
                :before (count (str (str/join "\n" (remove #(re-matches #"\s*(//.*)?" %) (str/split-lines (sheet "ui.js")))) "\n"))
                :after  (count script)}
               (:script result))
            "it answers the sections kept and the script's size, whole without its comments and as written")
        (is (< (:after (:script result)) (:before (:script result)) (count (sheet "ui.js"))) "smaller than the whole without comments, which is smaller than the source"))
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
    (let [out4 (io/file base "out4")]
      (put! src "app/slides.clj" "(ns app.slides (:require [dev.arkaitz.uikit-base :as ui]))\n(defn slides [] (ui/carousel {} []))")
      (is (= #{"carousel"} (:sections (:script (shake/cut! {:sources [src] :out out4})))) "a host that calls the carousel keeps its section")
      (is (str/includes? (slurp (io/file out4 "dev/arkaitz/uikit_base/public/ui.js") :encoding "UTF-8") "function go(") "and its script holds it"))
    (let [out5 (io/file base "out5")]
      (put! src "app/notes.clj" "(ns app.notes (:require [dev.arkaitz.uikit-base :as ui]))\n(defn note [r] (ui/toast r {} 1))")
      (let [result (shake/cut! {:sources [src] :out out5})
            script (slurp (io/file out5 "dev/arkaitz/uikit_base/public/ui.js") :encoding "UTF-8")]
        (is (= #{"carousel" "toast"} (:sections (:script result))) "a host that draws two keeps both sections")
        (is (= [true true false false]
               (mapv #(str/includes? script %) ["function go(" "function dismiss(" "function spy(" "function showTip("]))
            "and its script holds those two, and neither of the others")
        (is (= (count script) (:after (:script result))) "its size as written")))
    ;; Whichever of its cuts of the script is refused, nothing is written — but the last,
    ;; made once everything is on disk, for the size cut! answers.
    (let [real  shake/cut-script
          calls (atom 0)
          run   (fn [out refused-call]
                  (reset! calls 0)
                  (try (with-redefs [shake/cut-script (fn [& args] (if (= refused-call (swap! calls inc)) (throw (ex-info "script refused" {})) (apply real args)))]
                         (shake/cut! {:sources [src] :out out}))
                       ::returned
                       (catch ExceptionInfo e (ex-message e))))
          total (do (run (io/file base "out7") 0) @calls)]
      (is (< 2 total) (str "witness: cut! cuts the script " total " times, choosing its sections and writing it"))
      (doseq [k (range 1 total) :let [out (io/file base (str "out6-" k))]]
        (is (= "script refused" (run out k)) (str "witness: the script's cut number " k " of " total " is refused"))
        (is (not (.exists out)) (str "a script refused at its cut number " k " leaves the sheets unwritten too")))
      (let [out (io/file base "out6-last")]
        (is (= "script refused" (run out total)) "witness: the last cut is refused too")
        (is (= #{"kit.css" "ui-utilities.css" "ui.js" "icons.svg"} (set (.list (io/file out "dev/arkaitz/uikit_base/public"))))
            "witness: only the last cut comes after the files are written, so every cut that decides what is written came before")))
    (let [base (temp-dir) src (io/file base "src") out (io/file base "out")
          whole (sheet "icons.svg")
          line-of (into {} (map (juxt #(second (re-find #"<symbol id=\"([^\"]+)\"" %)) identity)
                                (filter #(str/starts-with? % "<symbol") (str/split-lines whole))))]
      (put! src "app/notes.clj" "(ns app.notes (:require [dev.arkaitz.uikit-base :as ui]))\n(defn note [r] (ui/notice r :ok \"Saved.\"))")
      (let [result (shake/cut! {:sources [src] :out out :safelist-icons #{"zap"}})
            cut    (slurp (io/file out "dev/arkaitz/uikit_base/public/icons.svg") :encoding "UTF-8")
            lines  (str/split-lines cut)
            kept   #{"circle-check" "info" "triangle-alert" "circle-x" "zap"}]
        (is (= kept (set (map second (re-seq #"<symbol id=\"([^\"]+)\"" cut)))) "the sprite written holds the notice's four icons and the safelisted one, and no other")
        (is (= (take 2 (str/split-lines whole)) (take 2 lines)) "with the sprite's head, its licence included")
        (is (every? #(= (line-of (second (re-find #"<symbol id=\"([^\"]+)\"" %))) %) (filter #(str/starts-with? % "<symbol") lines))
            "each symbol byte for byte the kit's")
        (is (= "</svg>" (last lines)) "and closed")
        (is (= {:kept kept :before (count line-of) :after 5} (:icons result)) "it answers the icons kept and the sprite's count, whole and cut")
        (is (< 1000 (count line-of)) "witness: the whole sprite is Lucide's set"))
      (let [out9 (io/file base "out9")]
        (is (thrown-with-msg? ExceptionInfo #":safelist-icons names nope" (shake/cut! {:sources [src] :out out9 :safelist-icons #{"nope"}}))
            "an icon the sprite lacks stops the step")
        (is (not (.exists out9)) "with nothing written"))
      (let [out10 (io/file base "out10")]
        (is (thrown-with-msg? ExceptionInfo #"sprite refused"
                              (with-redefs [shake/cut-sprite (fn [& _] (throw (ex-info "sprite refused" {})))]
                                (shake/cut! {:sources [src] :out out10})))
            "witness: the sprite's cut is refused")
        (is (not (.exists out10)) "a sprite refused leaves the sheets and the script unwritten too")))
    (let [out2 (io/file base "out2")]
      (put! src "bare.clj" "(ns bare) (str \"ui-\" x)")
      (is (thrown-with-msg? ExceptionInfo #"writes the bare prefix" (shake/cut! {:sources [src] :out out2})) "a host it refuses stops the step")
      (is (not (.exists out2)) "with nothing written"))))
