(ns dev.arkaitz.uikit-base.browser-checks-test
  "What a browser saw of the kit, held to the bytes it saw. test/browser/gallery-check.mjs runs
  the gallery in real engines and test/resources/browser-checks.edn records each check; this
  holds that every recorded check passed, and that the stylesheets (web-base's wb.css too, as
  the classpath brings it: the gallery's header is laid out by it), the script, the checks
  themselves and what the gallery answers are still the ones they were run against — a change to any reds here until the
  checks are run again, since no JVM test can see what they see."
  (:require [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.test :refer [deftest is]]
            [dev.arkaitz.uikit-base.pages :as pages])
  (:import (java.security MessageDigest)))

(def ^:private record (edn/read-string (slurp (io/resource "browser-checks.edn"))))

(def ^:private files
  "Every file the gallery's page links, by its name, the check and the gallery itself; web-base's
  three as the gallery serves them, from the jar the classpath names."
  {"kit.css"           "resources/dev/arkaitz/uikit_base/public/kit.css"
   "ui-utilities.css"  "resources/dev/arkaitz/uikit_base/public/ui-utilities.css"
   "ui-colors.css"     "resources/dev/arkaitz/uikit_base/public/ui-colors.css"
   "ui.js"             "resources/dev/arkaitz/uikit_base/public/ui.js"
   "gallery-check.mjs" "test/browser/gallery-check.mjs"
   "gallery.clj"       "test/dev/arkaitz/uikit_base/gallery.clj"
   "wb.css"            "dev/arkaitz/web_base/public/wb.css"
   "htmx.min.js"       "dev/arkaitz/web_base/public/htmx.min.js"
   "nav.js"            "dev/arkaitz/web_base/public/nav.js"})

(defn- sha256 [path]
  (let [src (if (str/starts-with? path "dev/arkaitz/web_base/") (io/resource path) (io/file path))
        d   (.digest (MessageDigest/getInstance "SHA-256") (.readAllBytes (io/input-stream src)))]
    (apply str (map #(format "%02x" (bit-and % 0xff)) d))))

(deftest the-browser-checks-were-run-against-these-bytes
  (is (= (conj (set (keys files)) "gallery pages") (set (keys (:files record)))) "witness: the record names the files it was run against")
  (doseq [[f sha] (assoc (update-vals files sha256) "gallery pages" @pages/now)]
    (is (= (get-in record [:files f]) sha)
        (str f " changed since the browser checks ran: run test/browser/gallery-check.mjs in each engine and regenerate browser-checks.edn"))))

(deftest every-recorded-browser-check-passed
  (let [runs (:runs record)]
    (is (= #{"webkit" "chromium"} (set (map :engine runs))) "witness: both engines were run")
    (doseq [{:keys [engine modes]} runs]
      (is (every? (set (keys modes)) ["native" "older-floor"]) (str "witness: " engine " ran natively and with the floor's gaps forced"))
      (doseq [[mode checks] modes]
        (is (<= 12 (count checks)) (str "witness: " engine " " mode " recorded its checks, " (count checks)))
        (is (= [] (sort (keep (fn [[check pass]] (when-not (true? pass) check)) checks)))
            (str "checks that failed in " engine " " mode))))))

(deftest every-check-the-script-declares-was-recorded
  ;; A pass is only read for a check the record holds: one dropped from a run, or renamed and
  ;; never run under its new name, would leave nothing to fail. Every name the script gives
  ;; check(…), and the two it writes itself, must be recorded in every engine and mode.
  (let [src      (slurp (io/file (files "gallery-check.mjs")))
        names    (map #(str/replace (second %) "\\'" "'") (re-seq #"(?:check\(|r\[)'((?:[^'\\]|\\.)*)'" src))
        declared (set names)]
    (is (< 40 (count declared)) (str "witness: the script's checks were read, " (count declared)))
    (is (= (count names) (count declared)) "no two checks share a name, which would record one over the other")
    (is (= (count (re-seq #"\bcheck\s*\(" src)) (count (re-seq #"\bcheck\('" src)))
        "every check( names its check in single quotes, the only spelling read here")
    (doseq [{:keys [engine modes]} (:runs record)]
      (is (seq modes) (str "witness: " engine " recorded its modes")))
    (doseq [{:keys [engine modes]} (:runs record) [mode checks] modes]
      (is (= [] (sort (remove (set (keys checks)) declared))) (str "checks the script declares and " engine " " mode " did not record"))
      (is (= [] (sort (remove declared (keys checks)))) (str "checks " engine " " mode " recorded that the script no longer declares")))))

(def ^:private separate
  "What the gallery links without a manifest, in its order: the files themselves, no integrity."
  {:css [["/wb/wb.css" nil] ["/ui/ui-colors.css" nil] ["/ui/kit.css" nil] ["/ui/ui-utilities.css" nil]]
   :js  [["/wb/htmx.min.js" nil] ["/wb/nav.js" nil] ["/ui/ui.js" nil]]})

(deftest every-run-was-of-the-gallerys-own-files--as-its-page-linked-and-was-served-them
  ;; Read by gallery-check.mjs in the run itself: a run against another server — the bundle
  ;; probe, a cut script — passes the same checks, and only this says which page was checked.
  (doseq [{:keys [engine modes linked]} (:runs record)]
    (is (= (set (keys modes)) (set (keys linked))) (str "witness: " engine " recorded what its page linked in each mode"))
    (doseq [[mode {:keys [css js served]}] linked
            :let [where (str engine " " mode)]]
      (is (= separate {:css css :js js}) (str where ": the page linked each file, without a manifest"))
      (is (= (set (map first (concat css js))) (set (keys served))) (str "witness: " where " read what was served for each"))
      (doseq [[path sha] served
              :let [f (last (str/split path #"/"))]]
        (is (= (get-in record [:files f]) sha) (str where ": " path " was served as the bytes the record names for " f))))))
