(ns dev.arkaitz.uikit-base.shake-checks-test
  "Whether the kit's sheets, cut to the classes a page writes, draw that page as the whole
  sheets do is judged by real engines: test/browser/shake-check.mjs loads each gallery page
  twice, with the whole sheets and with the cut ones, and compares every element's computed
  style; test/resources/shake-checks.edn records what it saw. This holds the record to the
  bytes — the sheets, the script, the cut, the check and the pages it read — so a change to
  any reds here until the checks run again, since no JVM test can see a page drawn."
  (:require [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.test :refer [deftest is]])
  (:import (java.security MessageDigest)))

(def ^:private record (edn/read-string (slurp (io/file "test/resources/shake-checks.edn"))))

(def ^:private files
  {"kit.css"          "resources/dev/arkaitz/uikit_base/public/kit.css"
   "ui-utilities.css" "resources/dev/arkaitz/uikit_base/public/ui-utilities.css"
   "ui.js"            "resources/dev/arkaitz/uikit_base/public/ui.js"
   "shake.clj"        "src/dev/arkaitz/uikit_base/shake.clj"
   "shake-check.mjs"  "test/browser/shake-check.mjs"
   "shake_probe.clj"  "test/dev/arkaitz/uikit_base/shake_probe.clj"
   "gallery.clj"      "test/dev/arkaitz/uikit_base/gallery.clj"
   "uikit_base.clj"   "src/dev/arkaitz/uikit_base.clj"})

(defn- sha256 [path]
  (let [d (.digest (MessageDigest/getInstance "SHA-256") (.readAllBytes (io/input-stream (io/file path))))]
    (apply str (map #(format "%02x" (bit-and % 0xff)) d))))

(deftest the-shake-checks-were-run-against-these-bytes
  (is (= (set (keys files)) (set (keys (:files record)))) "witness: the record names the files it was run against")
  (doseq [[f path] files]
    (is (= (get-in record [:files f]) (sha256 path))
        (str f " changed since the shake checks ran: run test/browser/shake-check.mjs in each engine and regenerate shake-checks.edn"))))

(defn- declared
  "The names shake-check.mjs gives its controls, read from its source."
  [src]
  (map #(str/replace (second %) "\\'" "'") (re-seq #"(?m)^\s*\['((?:[^'\\]|\\.)*)', '/" src)))

(deftest every-page-was-drawn-the-same-by-the-cut-sheets--and-the-comparison-can-fail
  (let [runs     (:runs record)
        controls (declared (slurp "test/browser/shake-check.mjs"))]
    (is (= #{"chromium" "webkit"} (set (map :engine runs))) "witness: both engines were run")
    (is (= 4 (count controls) (count (set controls))) "witness: the check declares its four controls, each by its own name")
    (doseq [{:keys [engine pages] recorded :controls} runs]
      ;; Eight pages, narrow and wide, and the gallery itself in the dark scheme too.
      (is (= 18 (count pages)) (str engine " recorded every page the check reads, " (count pages)))
      (is (= [] (sort (keep (fn [[page {:keys [equal]}]] (when-not (true? equal) page)) pages)))
          (str "pages " engine " drew differently with the cut sheets"))
      (is (every? (fn [[_ {:keys [elements classes served smaller]}]] (and (pos? elements) (pos? classes) (<= 2 served) (true? smaller))) pages)
          (str "witness: on every page " engine " compared elements, kept classes, was served both cut sheets, and the cut kit.css was the smaller"))
      (is (< 2000 (reduce + (map :elements (vals pages)))) (str "witness: " engine " compared thousands of elements in all"))
      (is (= (set controls) (set (keys recorded))) (str engine " recorded exactly the controls the check declares"))
      (doseq [[control {:keys [equal had differing]}] recorded]
        (is (true? had) (str "witness: " engine ", " control ": the page had the class that was left out"))
        (is (and (false? equal) (pos? differing))
            (str engine " told the page apart once " control " — the comparison can fail"))))))

(defn- declared-icon-controls
  "The names shake-check.mjs gives its icon controls, read from its source."
  [src]
  (map #(str/replace (second %) "\\'" "'") (re-seq #"\[\['((?:[^'\\]|\\.)*)', '/" src)))

(deftest every-icon-was-drawn-the-same-by-the-cut-sprite--and-the-comparison-can-fail
  ;; Five pages that draw icons: two narrow and wide, three narrow only, where their one icon shows. The sprite is the generated one, which this
  ;; record cannot hash (it is built, never committed); icons_test holds it to its pinned sha256.
  (let [runs     (:runs record)
        controls (declared-icon-controls (slurp "test/browser/shake-check.mjs"))]
    (is (= 1 (count controls) (count (set controls))) "witness: the check declares its icon control, by its own name")
    (doseq [{:keys [engine icons iconControls]} runs]
      (is (= 7 (count icons)) (str engine " recorded every page the sprite check reads, " (count icons)))
      (is (= [] (sort (keep (fn [[page {:keys [equal]}]] (when-not (true? equal) page)) icons)))
          (str "pages " engine " drew icons differently with the cut sprite"))
      (doseq [[page {:keys [icons inked named symbols served smaller]}] icons]
        (is (and (pos? icons) (= icons inked)) (str engine ", " page ": every icon compared bore a mark of its own, " inked " of " icons))
        (is (and (pos? named) (= named symbols)) (str engine ", " page ": the cut held exactly the " named " icons the page named, " symbols))
        (is (and (<= 1 served) (true? smaller)) (str engine ", " page ": the cut sprite was served, " served " times, and was the smaller")))
      (is (= (set controls) (set (keys iconControls))) (str engine " recorded exactly the icon controls the check declares"))
      (doseq [[control {:keys [equal had differing]}] iconControls]
        (is (true? had) (str "witness: " engine ", " control ": the page drew the icon that was left out"))
        (is (and (false? equal) (pos? differing))
            (str engine " told the page apart once " control " — the comparison can fail"))))))
