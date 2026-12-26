(ns dev.arkaitz.uikit-base.script-checks-test
  "Whether the kit's script, cut as a release ships it, still does on a page what the whole
  script does is judged by real engines: test/browser/gallery-check.mjs is run against the
  gallery served with the cut script (`clojure -M:shake-probe <port> <sections>`), and
  test/resources/script-checks.edn records what each run saw. This holds the record: the
  script without its comments passes every check, its core alone fails the checks of the four
  components left out and no other, the script each run was served — read by the run itself —
  is the cut the build writes, and the record is of these bytes — so a change to the script,
  the cut, the checks or the pages reds here until the runs are made again."
  (:require [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.test :refer [deftest is]]
            [dev.arkaitz.uikit-base.pages :as pages]
            [dev.arkaitz.uikit-base.shake :as shake])
  (:import (java.security MessageDigest)))

(def ^:private record (edn/read-string (slurp (io/file "test/resources/script-checks.edn"))))

(def ^:private files
  {"ui.js"             "resources/dev/arkaitz/uikit_base/public/ui.js"
   "kit.css"           "resources/dev/arkaitz/uikit_base/public/kit.css"
   "ui-utilities.css"  "resources/dev/arkaitz/uikit_base/public/ui-utilities.css"
   "shake.clj"         "src/dev/arkaitz/uikit_base/shake.clj"
   "gallery-check.mjs" "test/browser/gallery-check.mjs"
   "shake_probe.clj"   "test/dev/arkaitz/uikit_base/shake_probe.clj"
   "gallery.clj"       "test/dev/arkaitz/uikit_base/gallery.clj"
   "ui-colors.css"     "resources/dev/arkaitz/uikit_base/public/ui-colors.css"
   "wb.css"            "dev/arkaitz/web_base/public/wb.css"
   "htmx.min.js"       "dev/arkaitz/web_base/public/htmx.min.js"
   "nav.js"            "dev/arkaitz/web_base/public/nav.js"})

(defn- hex [^bytes digest] (apply str (map #(format "%02x" (bit-and % 0xff)) digest)))

(defn- sha256-of [^String text] (hex (.digest (MessageDigest/getInstance "SHA-256") (.getBytes text "UTF-8"))))

(defn- sha256
  "A file of the tree, or one of web-base's read from the jar the classpath names."
  [path]
  (let [src (if (str/starts-with? path "dev/arkaitz/web_base/") (io/resource path) (io/file path))]
    (hex (.digest (MessageDigest/getInstance "SHA-256") (.readAllBytes (io/input-stream src))))))

(deftest the-script-checks-were-run-against-these-bytes
  (is (= (conj (set (keys files)) "gallery pages") (set (keys (:files record)))) "witness: the record names the files it was run against")
  (doseq [[f sha] (assoc (update-vals files sha256) "gallery pages" @pages/now)]
    (is (= (get-in record [:files f]) sha)
        (str f " changed since the checks ran against the cut script: run test/browser/gallery-check.mjs against"
             " the shake probe, with every section and with core alone, in each engine, and regenerate script-checks.edn"))))

(def ^:private whole-record (:runs (edn/read-string (slurp (io/file "test/resources/browser-checks.edn")))))

(def ^:private whole-run
  "The record of the same checks against the whole script, engine by engine, mode by mode."
  (into {} (for [{:keys [engine modes]} whole-record] [engine modes])))

(def ^:private whole-version (into {} (for [{:keys [engine version]} whole-record] [engine version])))

(def ^:private needs
  "How a check that needs a section's script is named, and how many the gallery has: read
  from gallery-check.mjs. The gallery's contents list is a scrollspy; where the toasts'
  regions stand is the stylesheet's alone, and passes without the script."
  {"tooltip"   [#"^tooltip: " 2]
   "toast"     [#"^toasts: the timed one" 1]
   "carousel"  [#"^carousel( indicators| fade)?: " 10]
   "scrollspy" [#"^(scrollspy: |gallery contents (wide|narrow): )" 3]})

(defn- section-of [check] (some (fn [[section [re _]]] (when (re-find re check) section)) needs))

(def ^:private all-sections (set (keys shake/script-sections)))

(def ^:private cuts
  "The scripts the checks are run against: whole without its comments, the core alone, and
  each section left out in turn — a section must work without any other."
  (into #{all-sections #{}} (map #(disj all-sections %) all-sections)))

(deftest the-checks-told-apart-by-section-are-all-the-gallery-has
  (let [names (keys (get-in whole-run ["webkit" "native"]))]
    (is (= all-sections (set (keys needs))) "witness: every section the script is cut by is told apart here")
    (is (< 100 (count names)) (str "witness: the checks' names were read from the record of the whole script, " (count names)))
    (is (= (into {} (for [[s [_ n]] needs] [s n])) (frequencies (keep section-of names)))
        "each section's pattern names its checks and no other: a check renamed or added would be counted under none")))

(deftest every-cut-of-the-script-was-run-in-both-engines--as-a-release-would-ship-it
  (let [source (slurp (io/file (files "ui.js")) :encoding "UTF-8")]
    (is (= 6 (count cuts)) "witness: six cuts of the script")
    (doseq [engine (sort (keys whole-run))
            :let [runs (filter #(= engine (:engine %)) (:runs record))]]
      (is (= cuts (set (map (comp set :sections) runs))) (str engine " ran each cut"))
      (is (= (count cuts) (count runs)) (str engine " ran each cut once"))
      (doseq [{:keys [sections served version linked] ran :modes} runs]
        (is (= (set (keys ran)) (set (keys linked))) (str "witness: " engine ", " (vec sections) " recorded what its page linked in each mode"))
        (doseq [[mode l] linked]
          (is (= [["/wb/htmx.min.js" nil] ["/wb/nav.js" nil] ["/ui/ui.js" nil]] (:js l))
              (str engine ", " (vec sections) ", " mode ": the page linked the kit's script at its own path"))
          (is (= [["/wb/wb.css" nil] ["/ui/ui-colors.css" nil] ["/ui/kit.css" nil] ["/ui/ui-utilities.css" nil]] (:css l))
              (str engine ", " (vec sections) ", " mode ": the page linked the whole sheets, each at its own path"))
          (is (= (set (map first (concat (:css l) (:js l)))) (set (keys (:served l))))
              (str "witness: " engine ", " (vec sections) ", " mode " read what was served for each"))
          (doseq [[path sha] (dissoc (:served l) "/ui/ui.js")
                  :let [f (last (str/split path #"/"))]]
            (is (= (get-in record [:files f]) sha)
                (str engine ", " (vec sections) ", " mode ": " path " was served as the bytes the record names for " f)))
          (is (= served (get-in l [:served "/ui/ui.js"]))
              (str engine ", " (vec sections) ", " mode ": the script the browser was served in that run is the one recorded — read by the run, so a run against another server cannot pass for this cut")))
        (is (= (whole-version engine) version) (str engine ", " (vec sections) ": the engine's version is the one the whole script was run in"))
        (is (= (sha256-of (shake/cut-script source sections)) served)
            (str engine ", " (vec sections) ": the script the probe served is the one the build's cut-script writes for those sections"))
        (is (= (set (keys (whole-run engine))) (set (keys ran))) (str engine ", " (vec sections) ": each of the engine's modes was run"))
        (doseq [[mode {:keys [checks]}] ran]
          (is (= (count (get-in whole-run [engine mode])) checks)
              (str engine ", " (vec sections) ", " mode ": as many checks ran as against the whole script — a run cut short is no pass")))))))

(deftest a-cut-script-fails-the-checks-of-the-sections-left-out--and-no-other
  (is (= #{"chromium" "webkit"} (set (map :engine (:runs record)))) "witness: the record holds both engines' runs")
  (doseq [{:keys [engine sections] ran :modes} (:runs record)
          :let [left-out (remove (set sections) all-sections)]
          [mode {:keys [failed]}] ran
          :let [where (str engine ", " (if (seq sections) (str "core + " (str/join " + " (sort sections))) "core alone") ", " mode)]]
    (is (vector? failed) (str "witness: " where " recorded the checks that did not pass"))
    (is (= [] (remove (comp (set left-out) section-of) failed))
        (str where ": a check failed that needs no section left out — the cut broke what it ships"))
    (is (= (count failed) (count (set failed))) (str "witness: " where " names each failed check once"))
    (is (= (set (filter (comp (set left-out) section-of) (keys (get-in whole-run [engine mode])))) (set failed))
        (str where ": every check that needs a section left out fails without it, by name — the cut took that script away, and the checks can tell"))))
