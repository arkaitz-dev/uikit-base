(ns dev.arkaitz.uikit-base.bundle-checks-test
  "Whether the kit still does on a page what it does when a release serves it — every
  stylesheet joined in one bundle and every script in another, each linked with its
  integrity (web-base 0.31.0) — is judged by real engines: test/browser/gallery-check.mjs is
  run against `clojure -M:bundle-probe`, and test/resources/bundle-checks.edn records what each
  run saw, what its page linked and the bytes it was served. This holds the record: it is of
  these bytes and of the bundles a build writes today, every run's page linked those two and
  nothing they join, and every check passed in both engines and every mode.

  The sheets here are whole: a release cuts them first (`shake/cut!`), and what a cut sheet
  draws is shake-checks.edn's, what a cut script does script-checks.edn's. The manifest reaches
  the gallery as a map; how web-base reads one from a file, re-checks it at boot and serves its
  compressed variants is web-base's own suite."
  (:require [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.test :refer [deftest is use-fixtures]]
            [dev.arkaitz.uikit-base.bundle-probe :as probe]
            [dev.arkaitz.uikit-base.gallery :as gallery]
            [dev.arkaitz.uikit-base.pages :as pages]
            [dev.arkaitz.web-base.optimise :as optimise]
            [ring.mock.request :as mock])
  (:import (java.io File)
           (java.net URL URLClassLoader)
           (java.nio.file Files)
           (java.nio.file.attribute FileAttribute)
           (java.security MessageDigest)
           (java.util Base64)))

(def ^:private record (edn/read-string (slurp (io/resource "bundle-checks.edn"))))

(def ^:private files
  {"kit.css"           "resources/dev/arkaitz/uikit_base/public/kit.css"
   "ui-utilities.css"  "resources/dev/arkaitz/uikit_base/public/ui-utilities.css"
   "ui-colors.css"     "resources/dev/arkaitz/uikit_base/public/ui-colors.css"
   "ui.js"             "resources/dev/arkaitz/uikit_base/public/ui.js"
   "gallery-check.mjs" "test/browser/gallery-check.mjs"
   "gallery.clj"       "test/dev/arkaitz/uikit_base/gallery.clj"
   "bundle_probe.clj"  "test/dev/arkaitz/uikit_base/bundle_probe.clj"
   "wb.css"            "dev/arkaitz/web_base/public/wb.css"
   "htmx.min.js"       "dev/arkaitz/web_base/public/htmx.min.js"
   "nav.js"            "dev/arkaitz/web_base/public/nav.js"})

(defn- digest ^bytes [^bytes b] (.digest (MessageDigest/getInstance "SHA-256") b))
(defn- hex [^bytes d] (apply str (map #(format "%02x" (bit-and % 0xff)) d)))

(defn- bytes-at
  "A file of the tree, or one of web-base's read from the jar the classpath names."
  ^bytes [path]
  (.readAllBytes (io/input-stream (if (str/starts-with? path "dev/arkaitz/web_base/") (io/resource path) (io/file path)))))

(deftest the-bundle-checks-were-run-against-these-bytes
  (is (= (conj (set (keys files)) "gallery pages") (set (keys (:files record)))) "witness: the record names the files it was run against")
  (doseq [[f sha] (assoc (update-vals files (comp hex digest bytes-at)) "gallery pages" @pages/now)]
    (is (= (get-in record [:files f]) sha)
        (str f " changed since the checks ran against the bundles (a web-base upgrade changes its three): run"
             " test/browser/gallery-check.mjs against `clojure -M:bundle-probe` in each engine and regenerate bundle-checks.edn"))))

(defn- temp-dir ^File [] (.toFile (Files/createTempDirectory "uikit-bundle-test" (make-array FileAttribute 0))))

(defn- delete-tree! [^File dir]
  (doseq [^File f (reverse (file-seq dir))] (.delete f)))

(def ^:private built
  "The gallery's bundles as a build writes them today, and the directory they were written to."
  (delay (let [out (temp-dir)] {:out out :manifest (probe/build! out)})))

(use-fixtures :once (fn [tests] (try (tests) (finally (when (realized? built) (delete-tree! (:out @built)))))))

(defn- sri [^bytes b] (str "sha256-" (.encodeToString (Base64/getEncoder) (digest b))))

(defn- joined
  "Bundle `kind` as the files above make it: the sheets joined by a newline, each minified by
  web-base's own `minify-css`, the scripts joined by a `;` on a line of its own, each as
  web-base's `script-member` carries it in a release (since 0.32.1, without its lines that are
  only a comment) — what minifying and that cut do is web-base's to prove, which file went in
  is this one's."
  [kind]
  (let [text #(String. (bytes-at (files %)) "UTF-8")]
    (if (= :css kind)
      (str/join "\n" (map (comp optimise/minify-css text) ["wb.css" "ui-colors.css" "kit.css" "ui-utilities.css"]))
      (binding [*err* (java.io.StringWriter.)]
        (str/join "\n;\n" (map #(#'optimise/script-member % (text %)) ["htmx.min.js" "nav.js" "ui.js"]))))))

(deftest the-bundles-the-runs-were-served-are-the-ones-a-build-writes-today
  (let [{:keys [out manifest]} @built
        bundle (fn [path] (io/file out "dev/arkaitz/web_base/public" (subs path 4)))]
    (is (= ["/wb/wb.css" "/ui/ui-colors.css" "/ui/kit.css" "/ui/ui-utilities.css"] (get-in manifest [:css :members]))
        "the stylesheet bundle joins the base's sheet and the kit's three, in the order the gallery links them")
    (is (= ["/wb/htmx.min.js" "/wb/nav.js" "/ui/ui.js"] (get-in manifest [:js :members]))
        "the script bundle joins htmx, nav.js and the kit's script, in that order")
    (doseq [k [:css :js]
            :let [{:keys [path integrity]} (get manifest k)
                  b (.readAllBytes (io/input-stream (bundle path)))]]
      (is (= (String. b "UTF-8") (joined k))
          (str path ": the bundle joins the very files the record holds, in order — none read from elsewhere on the class path"))
      (is (= integrity (sri b)) (str path ": the build's integrity is that of the bytes it wrote, by this test's own digest"))
      (doseq [{:keys [engine linked]} (:runs record)
              [mode l] linked
              :let [where (str engine " " mode)]]
        (is (= [[path integrity]] (get l k)) (str where ": the page linked this build's " (name k) " bundle with its integrity, and nothing else of its kind"))
        (is (= (hex (digest b)) (get-in l [:served path])) (str where ": and was served the very bytes this build writes"))))))

(defn- asset-tags
  "The stylesheets and scripts `html` links, as `[path integrity]`: a page's own sheet aside —
  one the gallery writes into a page's head, outside /wb/ and /ui/."
  [html]
  (for [[_ tag attrs] (re-seq #"<(link|script)([^>]*)>" html)
        :let [path (second (re-find #"(?:href|src)=\"([^\"]+)\"" attrs))]
        :when (and path (re-find #"^/(wb|ui)/" path) (or (= tag "script") (str/includes? attrs "stylesheet")))]
    [path (second (re-find #"integrity=\"([^\"]+)\"" attrs))]))

(deftest the-gallery-served-with-the-manifest-links-the-two-bundles-and-no-file-they-join--on-every-page-the-checks-visit
  (let [{:keys [out manifest]} @built
        src    (slurp (io/file (files "gallery-check.mjs")))
        routes (into ["/"] (distinct (map second (re-seq #"(?:new URL\(|pageAt\(\d+, )'(/[^']*)'" src))))
        thread (Thread/currentThread)
        before (.getContextClassLoader thread)
        want   [[(get-in manifest [:css :path]) (get-in manifest [:css :integrity])]
                [(get-in manifest [:js :path]) (get-in manifest [:js :integrity])]]]
    (is (<= 7 (count routes)) (str "witness: the pages the checks visit were read from the script, " (count routes)))
    ;; Asked before the build's output is on the class path: only a release has it there, and it
    ;; always names its manifest — web-base refuses a release's compressed sprites as drawings.
    (is (= 7 (count (asset-tags (str (:body ((gallery/handler) (mock/request :get "/")))))))
        "control: without the manifest the same page links its seven files")
    (.setContextClassLoader thread (URLClassLoader. (into-array URL [(.toURL (.toURI ^File out))]) before))
    (try
      (let [app (gallery/handler manifest)]
        (doseq [route routes
                :let [r (app (mock/request :get route))]]
          (is (= [200 want] [(:status r) (vec (asset-tags (str (:body r))))])
              (str route ": the page links the two bundles with their integrity and no file they join — the manifest reached it")))
        (doseq [[path] want]
          (is (= 200 (:status (app (mock/request :get path)))) (str path ": served"))))
      (finally (.setContextClassLoader thread before)))))

(def ^:private whole (into {} (for [{:keys [engine modes version]} (:runs (edn/read-string (slurp (io/resource "browser-checks.edn"))))]
                                [engine {:modes modes :version version}])))

(deftest every-check-passed-against-the-bundles--in-both-engines--in-every-mode
  (is (= #{"webkit" "chromium"} (set (map :engine (:runs record)))) "witness: both engines were run")
  (is (= 2 (count (:runs record))) "witness: one run each")
  (doseq [{:keys [engine version modes linked]} (:runs record)
          :let [w (whole engine)]]
    (is (= (:version w) version) (str engine ": the engine's version is the one the separate files were checked in"))
    (is (= (set (keys (:modes w))) (set (keys modes)) (set (keys linked))) (str engine ": each of the engine's modes was run, and read what its page linked"))
    (doseq [[mode {:keys [checks failed]}] modes]
      (is (= (count (get-in w [:modes mode])) checks) (str engine " " mode ": as many checks ran as against the separate files — a run cut short is no pass"))
      (is (= [] failed) (str "checks that failed against the bundles in " engine " " mode)))))
