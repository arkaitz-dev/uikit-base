(ns dev.arkaitz.uikit-base.icons-test
  "The icon generator of `build/icons.clj`: reading a gzipped tar in memory, turning a Lucide
  file into a `<symbol>` and refusing anything else, trusting only the pinned tarball, and
  refusing a release other than the pinned one. Archives are written here by a tar writer of
  the test's own, checked once against the system's `tar`; digests are literals from
  `openssl`, never from the code under test."
  (:require [clojure.java.io :as io]
            [clojure.java.shell :as shell]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [icons])
  (:import [clojure.lang ExceptionInfo]
           [java.io ByteArrayOutputStream File]
           [java.nio.file Files]
           [java.nio.file.attribute FileAttribute]
           [java.util Arrays]
           [java.util.zip GZIPOutputStream]))

;; --- an archive of the test's own --------------------------------------------------

(defn- put-ascii! [^bytes h at ^String s]
  (let [b (.getBytes s "US-ASCII")] (System/arraycopy b 0 h at (alength b))))

(defn- header
  "One ustar header: `name` split at its last `/` into prefix and name when `:prefix?`,
  and a checksum the system's tar accepts."
  [name size kind {:keys [prefix? ustar?] :or {ustar? true}}]
  (let [h (byte-array 512)
        [pre nm] (if prefix? (let [i (str/last-index-of name "/")] [(subs name 0 i) (subs name (inc i))]) [nil name])]
    (put-ascii! h 0 nm)
    (put-ascii! h 100 "0000644")
    (put-ascii! h 108 "0000000")
    (put-ascii! h 116 "0000000")
    (put-ascii! h 124 (format "%011o" size))
    (put-ascii! h 136 "00000000000")
    (aset-byte h 156 (byte (int kind)))
    (when ustar? (put-ascii! h 257 "ustar") (put-ascii! h 263 "00"))
    (when pre (put-ascii! h 345 pre))
    (when-not ustar? (put-ascii! h 345 "JUNK-NOT-A-PREFIX"))
    (put-ascii! h 148 "        ")
    (put-ascii! h 148 (format "%06o\u0000 " (reduce + (map #(bit-and % 0xff) h))))
    h))

(defn- tar-bytes
  "The tar of `entries` — `[name content kind opts]`, content bytes or a string — and its
  two end blocks, ungzipped."
  [entries]
  (let [out (ByteArrayOutputStream.)]
    (doseq [[name content kind opts] entries
            :let [^bytes b (if (string? content) (.getBytes ^String content "UTF-8") content)]]
      (.write out ^bytes (header name (alength b) (or kind \0) opts))
      (.write out b)
      (.write out (byte-array (mod (- 512 (mod (alength b) 512)) 512))))
    (.write out (byte-array 1024))
    (.toByteArray out)))

(defn- gz [^bytes b]
  (let [out (ByteArrayOutputStream.)]
    (with-open [g (GZIPOutputStream. out)] (.write g b))
    (.toByteArray out)))

(defn- tgz [entries] (gz (tar-bytes entries)))

(defn- outcome [f]
  (try [:ok (f)] (catch ExceptionInfo e [:refused (ex-message e) (ex-data e)])
       (catch Throwable t [:threw (.getName (class t)) (ex-message t)])))

(defn- as-text [files] (update-vals files #(String. ^bytes % "UTF-8")))

(def ^:private big (apply str (repeat (* 5 1024 1024) "x")))

(def ^:private archive
  [["package/one" "1" \0 {}]
   ["package/five-twelve" (apply str (repeat 512 "a")) \0 {}]
   ["package/five-thirteen" (apply str (repeat 513 "b")) \0 {}]
   ["package/deeply/nested/prefixed.svg" "prefixed" \0 {:prefix? true}]
   ["package/old-style" "pre-ustar" \0 {:ustar? false}]
   ["package/nul-kind" "nul" (char 0) {}]
   ["package/a-dir" "dir-body" \5 {}]
   ["package/a-link" "link-body" \2 {}]
   ["package/a-pax" "pax-body" \x {}]
   ["package/huge-skipped" big \0 {}]
   ["package/after" "after all" \0 {}]])

(deftest the-test-writer-writes-what-the-system-tar-reads
  (let [f (File/createTempFile "icons-test" ".tgz")]
    (try
      ;; The directory, link and pax entries carry bodies on purpose, so the reader is seen
      ;; to skip them; the system's tar calls such an archive damaged, so it checks the
      ;; header format — checksum, prefix, padding — on the regular entries alone.
      (io/copy (tgz (filter #(#{\0 (char 0)} (nth % 2)) archive)) f)
      (let [{:keys [exit out]} (shell/sh "tar" "tzf" (str f))]
        (is (= 0 exit) "witness: the system's tar reads the test's archive")
        (is (some #{"package/deeply/nested/prefixed.svg"} (str/split-lines out))
            "witness: and joins the ustar prefix as the reader under test must"))
      (finally (.delete f)))))

(deftest tar-files-reads-exactly-the-wanted-regular-files
  (let [seen (atom [])
        wanted? #(do (swap! seen conj %) (not= % "package/huge-skipped"))
        files (icons/tar-files (tgz archive) wanted?)]
    (is (= {"package/one" "1" "package/five-twelve" (apply str (repeat 512 "a"))
            "package/five-thirteen" (apply str (repeat 513 "b"))
            "package/deeply/nested/prefixed.svg" "prefixed" "package/old-style" "pre-ustar"
            "package/nul-kind" "nul" "package/after" "after all"}
           (as-text files))
        "every wanted regular file, whole and unpadded, its prefix joined only under ustar; no directory, link or pax body; the file after a skipped 5 MB one")
    (is (= ["package/one" "package/five-twelve" "package/five-thirteen" "package/deeply/nested/prefixed.svg"
            "package/old-style" "package/nul-kind" "package/huge-skipped" "package/after"]
           @seen)
        "only regular files are offered to wanted?, the large one included")))

(deftest tar-files-refuses-what-it-cannot-read--naming-why
  (let [good (tar-bytes [["package/a.svg" "aaaa" \0 {}] ["package/skip" (apply str (repeat 2000 "s")) \0 {}]])
        refused (fn [b wanted?] (let [[k m] (outcome #(icons/tar-files b wanted?))] [k (some-> m (str/replace "uikit-base icons: " ""))]))]
    (is (= :ok (first (outcome #(icons/tar-files (gz good) (constantly true))))) "control: the whole archive reads")
    (doseq [[label b fragment]
            [["no bytes at all" (byte-array 0) "uikit-base icons"]
             ["bytes that are no gzip" (.getBytes "not a gzip" "UTF-8") "uikit-base icons"]]]
      (let [[k m] (outcome #(icons/tar-files b (constantly true)))]
        (is (= [:refused true] [k (str/includes? (str m) "is no gzip, or a corrupt one")]) (str label ": refused as no gzip, not " k))))
    (doseq [[label cut msg]
            [["cut inside a header" 100 "the tarball ends inside a header"]
             ["cut inside a wanted entry" 514 "the tarball ends inside the entry package/a.svg"]
             ["cut inside a skipped entry" 1800 "the tarball ends inside the entry package/skip"]]]
      (is (= [:refused msg] (let [[k m] (outcome #(icons/tar-files (gz (Arrays/copyOf ^bytes good (int cut)))
                                                                   (fn [n] (= n "package/a.svg"))))]
                              [k (some-> m (str/replace "uikit-base icons: " ""))]))
          (str label ": refused, naming where")))
    (let [gzipped (gz good)
          truncated (Arrays/copyOf ^bytes gzipped (int (- (alength gzipped) 6)))]
      (is (= :refused (first (outcome #(icons/tar-files truncated (constantly false)))))
          "a gzip cut before its trailer is refused even when nothing in it is wanted: it is read to its end"))
    (let [gzipped (gz good)
          flipped (doto (aclone ^bytes gzipped) (aset-byte (- (alength gzipped) 8) (unchecked-byte 0x55)))]
      (is (= :refused (first (outcome #(icons/tar-files flipped (constantly false)))))
          "a checksum that does not match is refused even when nothing in it is wanted"))
    (is (= [:refused "uikit-base icons: the tarball's entry package/big is 4194305 bytes, more than an icon or a licence"]
           (take 2 (outcome #(icons/tar-files (tgz [["package/big" (byte-array (inc (* 4 1024 1024))) \0 {}]]) (constantly true)))))
        "a wanted entry one byte over 4 MiB is refused, naming it and its size")
    (is (= [:ok 4194304]
           (let [[k f] (outcome #(icons/tar-files (tgz [["package/big" (byte-array (* 4 1024 1024)) \0 {}]]) (constantly true)))]
             [k (some-> f (get "package/big") alength)]))
        "control: one of exactly 4 MiB is read")
    (is (= [:refused "uikit-base icons: the tarball holds package/a twice"]
           (take 2 (outcome #(icons/tar-files (tgz [["package/a" "1" \0 {}] ["package/a" "2" \0 {}]]) (constantly true)))))
        "a wanted name twice is refused, not the last one kept")
    (let [h (header "package/n" 1 \0 {})]
      (put-ascii! h 124 "9999xyz\u0000\u0000\u0000\u0000\u0000")
      (is (= :refused (first (outcome #(icons/tar-files (gz (byte-array (concat h (byte-array 512) (byte-array 1024)))) (constantly true)))))
          "a size no tar reader can read is refused"))
    (is (= [:refused "the tarball ends inside a header"] (refused (gz (byte-array 0)) (constantly true)))
        "an empty tar inside a valid gzip is refused: it has not even its end blocks")))

;; --- an icon -------------------------------------------------------------------------

(def ^:private circle-dot
  "Lucide 1.91.0's circle-dot.svg, as the tarball holds it."
  "<!-- @license lucide-static v1.91.0 - ISC -->
<svg
  class=\"lucide lucide-circle-dot\"
  xmlns=\"http://www.w3.org/2000/svg\"
  width=\"24\"
  height=\"24\"
  viewBox=\"0 0 24 24\"
  fill=\"none\"
  stroke=\"currentColor\"
  stroke-width=\"2\"
  stroke-linecap=\"round\"
  stroke-linejoin=\"round\"
>
  <circle cx=\"12\" cy=\"12\" r=\"10\" />
  <circle cx=\"12\" cy=\"12\" r=\"1\" />
</svg>
")

(def ^:private symbol-open
  "<symbol id=\"circle-dot\" viewBox=\"0 0 24 24\" fill=\"none\" stroke=\"currentColor\" stroke-width=\"2\" stroke-linecap=\"round\" stroke-linejoin=\"round\">")

(defn- with-element [el] (str/replace circle-dot "</svg>" (str el "\n</svg>")))

(deftest symbol-of-gives-lucides-drawing-and-refuses-anything-else--naming-the-icon-and-why
  (is (= (str symbol-open "<circle cx=\"12\" cy=\"12\" r=\"10\"/><circle cx=\"12\" cy=\"12\" r=\"1\"/></symbol>")
         (icons/symbol-of "circle-dot" circle-dot))
      "a real Lucide file: its elements in order, Lucide's paint on the symbol")
  (is (= (str symbol-open "<circle cx=\"12\" cy=\"12\" r=\"10\"/><circle cx=\"12\" cy=\"12\" r=\"1\"/>"
              "<circle cx=\"4\" cy=\"5\" fill=\"currentColor\" r=\"2\"/><rect height=\"3\" rx=\"1\" width=\"4\" x=\"1\" y=\"2\"/></symbol>")
         (icons/symbol-of "circle-dot" (with-element "<circle r=\"2\" fill=\"currentColor\" cy=\"5\" cx=\"4\"/><rect y=\"2\" x=\"1\" width=\"4\" rx=\"1\" height=\"3\"/>")))
      "a filled dot and optional attributes are kept, each element's attributes in order")
  (is (= (str symbol-open "<circle cx=\"12\" cy=\"12\" r=\"10\"/><circle cx=\"12\" cy=\"12\" r=\"1\"/></symbol>")
         (icons/symbol-of "circle-dot" (str/replace circle-dot "  class=\"lucide lucide-circle-dot\"\n" "")))
      "a root without Lucide's class is Lucide's")
  (doseq [[label text fragment]
          [["a script" (with-element "<script/>") "draws a <script>"]
           ["a style" (with-element "<style/>") "draws a <style>"]
           ["a use" (with-element "<use href=\"#x\"/>") "draws a <use>"]
           ["a foreignObject" (with-element "<foreignObject/>") "draws a <foreignObject>"]
           ["an href on a path" (with-element "<path d=\"M1 1\" href=\"#x\"/>") "\"href\""]
           ["an event handler" (with-element "<path d=\"M1 1\" onclick=\"x\"/>") "\"onclick\""]
           ["a javascript: value" (with-element "<path d=\"javascript:alert(1)\"/>") "a value a drawing does not need: \"javascript:alert(1)\""]
           ["a red fill" (with-element "<circle cx=\"1\" cy=\"1\" r=\"1\" fill=\"red\"/>") "fill=\"red\""]
           ["a url fill" (with-element "<circle cx=\"1\" cy=\"1\" r=\"1\" fill=\"url(#a)\"/>") "fill=\"url(#a)\""]
           ["an entity" (with-element "<path d=\"M1&amp;1\"/>") "a value a drawing does not need"]
           ["text" (with-element "hello") "draws something other than Lucide's elements: \"\\nhello"]
           ["an inner comment" (with-element "<!-- x -->") "draws something other than Lucide's elements"]
           ["a duplicate attribute" (with-element "<path d=\"M1 1\" d=\"M2 2\"/>") "attributes Lucide does not write"]
           ["a single-quoted value" (with-element "<path d='M1 1'/>") "attributes Lucide does not write"]
           ["an empty path" (with-element "<path/>") "where it carries (\"d\")"]
           ["a path with no drawing" (with-element "<path d=\"\"/>") "where it carries (\"d\")"]
           ["a circle with no radius" (with-element "<circle cx=\"1\" cy=\"1\"/>") "where it carries (\"cx\" \"cy\" \"r\")"]
           ["an open element" (with-element "<path d=\"M1 1\">") "draws something other than Lucide's elements"]
           ["a root with an attribute more" (str/replace circle-dot "fill=\"none\"" "fill=\"none\" onload=\"x\"") "has a root other than Lucide's"]
           ["a root painting red" (str/replace circle-dot "stroke=\"currentColor\"" "stroke=\"red\"") "has a root other than Lucide's"]
           ["another icon's class" (str/replace circle-dot "lucide-circle-dot" "lucide-x") "has a root other than Lucide's"]
           ["something after the root" (str circle-dot "<script/>") "is not one <svg> element"]
           ["no drawing at all" (str/replace circle-dot #"(?s)>\s*<circle.*</svg>" "></svg>") "draws nothing"]]]
    (let [[k m d] (outcome #(icons/symbol-of "circle-dot" text))]
      (is (= [:refused "circle-dot" true] [k (:icon d) (str/includes? (str m) fragment)])
          (str label ": refused naming the icon and " (pr-str fragment) ", not " k " " m))))
  (let [[k m] (outcome #(icons/symbol-of "x" (str "<svg" (apply str (repeat 200000 " a=\"1\"")) "></svg>")))]
    (is (= [:refused true] [k (str/includes? (str m) "icon x has a root other than Lucide's")])
        (str "a root of 200 000 attributes is refused, not a " k)))
  (let [[k m] (outcome #(icons/symbol-of "x" (with-element (apply str (repeat 200000 " a=\"1\"")))))]
    (is (= :refused k) (str "200 000 attributes in a body are refused, not a " k " " m))))

;; --- the tarball -----------------------------------------------------------------------

(def ^:private A (.getBytes "tarball-A" "UTF-8"))
(def ^:private B (.getBytes "tarball-B" "UTF-8"))
(def ^:private pin-A "sha512-xs8soAC1IK/ZZxQsceYfSYxnqHN3IPtCDyesrSltO2YOaiHECP0v0pPBGOwcOeo8b3gN1B7LSpn2stdkQW+e+Q==")
(def ^:private pin-B "sha512-LHIdAD4pm+5HyM74YKPa+GC819Pj2WPYY5WkqAgcE2DEto7/PZniqywbRfxqSt1C8Q8mwITJ3D53NXc1xX1cmQ==")
(def ^:private url "https://example.invalid/r/-/lucide-static-9.9.9.tgz")

(defn- temp-dir [] (.toFile (Files/createTempDirectory "icons-cache" (make-array FileAttribute 0))))

(defn- listing [^File dir] (sort (vec (or (.list dir) []))))

(defn- cache-text [^File dir] (slurp (io/file dir "lucide-static-9.9.9.tgz")))

(deftest tarball-trusts-only-the-pinned-digest
  (is (= [pin-A pin-B] [(icons/integrity A) (icons/integrity B)]) "witness: npm's spelling of the digests, against openssl's")
  (testing "a cached copy with the pinned digest is used, and nothing is fetched"
    (let [dir (temp-dir) calls (atom [])]
      (spit (io/file dir "lucide-static-9.9.9.tgz") "tarball-A")
      (is (= ["tarball-A" []] [(String. ^bytes (icons/tarball! {:url url :integrity pin-A} dir #(do (swap! calls conj %) B)) "UTF-8") @calls]))))
  (testing "a cached copy with another digest is fetched again, and the cache now holds the pinned bytes"
    (let [dir (temp-dir) calls (atom [])]
      (spit (io/file dir "lucide-static-9.9.9.tgz") "tarball-B")
      (is (= ["tarball-A" [url] "tarball-A" ["lucide-static-9.9.9.tgz"]]
             [(String. ^bytes (icons/tarball! {:url url :integrity pin-A} dir #(do (swap! calls conj %) A)) "UTF-8")
              @calls (cache-text dir) (listing dir)]))))
  (testing "fetched bytes with another digest are refused, and nothing is cached, no temporary file either"
    (let [dir (temp-dir)
          [k m] (outcome #(icons/tarball! {:url url :integrity pin-A} dir (constantly B)))]
      (is (= [:refused (str "uikit-base icons: " url " is not the pinned release: its digest is " pin-B ", the pin " pin-A) []]
             [k m (listing dir)]))))
  (testing "a cached copy with another digest, fetched again with another digest, is left as it was"
    (let [dir (temp-dir)]
      (spit (io/file dir "lucide-static-9.9.9.tgz") "tarball-B")
      (is (= [:refused "tarball-B" ["lucide-static-9.9.9.tgz"]]
             [(first (outcome #(icons/tarball! {:url url :integrity pin-A} dir (constantly B)))) (cache-text dir) (listing dir)])))))

;; --- a release ---------------------------------------------------------------------------

(def ^:private x-svg
  "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"24\" height=\"24\" viewBox=\"0 0 24 24\" fill=\"none\" stroke=\"currentColor\" stroke-width=\"2\" stroke-linecap=\"round\" stroke-linejoin=\"round\"><path d=\"M18 6 6 18\"/><path d=\"m6 6 12 12\"/></svg>")

(def ^:private release
  [["package/LICENSE" "THE TERMS\n" \0 {}]
   ["package/icons/x.svg" x-svg \0 {}]
   ["package/icons/circle-dot.svg" circle-dot \0 {}]
   ["package/icons/Bad_Name.svg" "<script/>" \0 {}]
   ["package/font/x.svg" "<script/>" \0 {}]])

(def ^:private sprite-text
  "The sprite of `release`, written out by hand."
  (str "<svg xmlns=\"http://www.w3.org/2000/svg\">\n"
       "<!-- Lucide 9.9.9 (https://lucide.dev): ISC License, Copyright (c) 2026 Lucide Icons and Contributors;"
       " icons derived from Feather: MIT License, Copyright (c) 2013-present Cole Bemis."
       " Full text: LUCIDE-LICENSE in dev.arkaitz/uikit-base. -->\n"
       symbol-open "<circle cx=\"12\" cy=\"12\" r=\"10\"/><circle cx=\"12\" cy=\"12\" r=\"1\"/></symbol>\n"
       "<symbol id=\"x\" viewBox=\"0 0 24 24\" fill=\"none\" stroke=\"currentColor\" stroke-width=\"2\" stroke-linecap=\"round\" stroke-linejoin=\"round\">"
       "<path d=\"M18 6 6 18\"/><path d=\"m6 6 12 12\"/></symbol>\n"
       "</svg>\n"))

(def ^:private sprite-sha
  "shasum -a 256 of `sprite-text`."
  "efae600a897112958365b02f7243ab5f9d3b02b6ff405a4ee3487c5e84609bb9")

(deftest generate-gives-the-pinned-sprite-and-refuses-a-release-other-than-the-pinned
  (let [tarball (tgz release)
        spec {:version "9.9.9" :count 2 :sha256 sprite-sha}]
    (is (= [:ok sprite-text] (outcome #(icons/generate spec tarball "THE TERMS\n")))
        "control: the release's icons, and only its icons, as the hand-written sprite")
    (doseq [[label spec' tarball' license fragment]
            [["a licence other than the committed one" spec tarball "THE TERMS\n\n" "the release's LICENSE is not"]
             ["a release without a licence" spec (tgz (rest release)) "THE TERMS\n" "the release's LICENSE is not"]
             ["one icon more pinned than the release holds" (assoc spec :count 3) tarball "THE TERMS\n" "the release holds 2 icons, the pin 3"]
             ["a sprite hashing other than pinned" (assoc spec :sha256 (str (subs sprite-sha 0 63) "0")) tarball "THE TERMS\n"
              (str "the sprite hashes to " sprite-sha)]]]
      (let [[k m] (outcome #(icons/generate spec' tarball' license))]
        (is (= [:refused true] [k (str/includes? (str m) fragment)]) (str label ": refused naming " (pr-str fragment) ", not " k " " m))))))

;; --- bounds on hostile input -----------------------------------------------------------

(defn- within
  "`(f)`'s outcome, or `::hung` when it has not returned in `ms` — a guard against a hang,
  not the criterion: each caller asserts the outcome."
  [ms f]
  (let [p (promise) t (doto (Thread. ^Runnable (fn [] (deliver p (outcome f)))) (.setDaemon true) (.start))
        r (deref p ms ::hung)]
    (when (= ::hung r) (.interrupt t))
    r))

(deftest symbol-of-refuses-a-long-run-after-a-tag-opening-in-linear-time
  ;; 200 000 letters after a `<`: refused in about 30 ms by the possessive pattern, about four
  ;; minutes by the backtracking one it replaced (measured 9.6 s at 40 000, quadratic), so a
  ;; 10 s guard tells the two apart with a margin either way.
  (let [r (within 10000 #(icons/symbol-of "circle-dot" (with-element (str "<" (apply str (repeat 200000 "a"))))))]
    (is (= [:refused true] [(first r) (str/includes? (str (second r)) "icon circle-dot draws something other than Lucide's elements")])
        (str "refused naming the icon, not " (if (= ::hung r) "still running after 10 s" r)))))

(deftest tar-files-refuses-an-archive-past-its-bounds
  (let [arch (tgz [["package/a" (apply str (repeat 3000 "a")) \0 {}] ["package/b" (apply str (repeat 3000 "b")) \0 {}]])]
    (is (= :ok (first (outcome #(icons/tar-files arch (constantly true))))) "control: within the bounds it reads")
    (with-redefs [icons/max-unpacked-bytes 5000]
      (is (= [:refused "uikit-base icons: the tarball unpacks to more than 5000 bytes"]
             (take 2 (outcome #(icons/tar-files arch (constantly false)))))
          "an archive that unpacks past its bound is refused, even with nothing wanted"))
    (with-redefs [icons/max-wanted-bytes 5000]
      (is (= [:refused "uikit-base icons: the tarball's wanted entries come to more than 5000 bytes"]
             (take 2 (outcome #(icons/tar-files arch (constantly true)))))
          "wanted entries past their bound together are refused, though each is under its own"))))

;; --- the pin -----------------------------------------------------------------------------

(deftest read-spec-takes-the-pin-and-refuses-anything-else
  (let [good {:version "1.91.0" :url "https://registry.npmjs.org/lucide-static/-/lucide-static-1.91.0.tgz"
              :integrity pin-A :count 2509 :sha256 (apply str (repeat 64 "a"))}
        read (fn [spec] (let [f (File/createTempFile "icons" ".edn")]
                          (try (spit f (pr-str spec)) (outcome #(icons/read-spec (str f))) (finally (.delete f)))))]
    (is (= [:ok good] (read good)) "control: the pin as build/icons.edn writes it")
    (is (= :ok (first (read (assoc good :sha256 "unpinned")))) "before its first run a pin may say it has no sha256 yet")
    (doseq [[label spec] [["a key missing" (dissoc good :count)]
                          ["a key more" (assoc good :x 1)]
                          ["an http url" (assoc good :url "http://registry.npmjs.org/a/-/a-1.0.0.tgz")]
                          ["a url to no tarball" (assoc good :url "https://registry.npmjs.org/a/")]
                          ["a count of none" (assoc good :count 0)]
                          ["a version that would close the sprite's comment" (assoc good :version "1 --><script>x</script><!--")]
                          ["an integrity that is no sha512" (assoc good :integrity "sha1-abc")]
                          ["a sha256 that is no hex" (assoc good :sha256 "ZZ")]]]
      (let [[k m] (read spec)]
        (is (= [:refused true] [k (str/includes? (str m) "is {:version :url :integrity :count :sha256}")])
            (str label ": refused, not " k))))))

;; --- the fetch ---------------------------------------------------------------------------

(defn- serve!
  "A local HTTP server answering every path with `(handler exchange)`; answers it and the
  port. Its threads are daemons, and the caller stops it."
  [handler]
  (let [server (com.sun.net.httpserver.HttpServer/create (java.net.InetSocketAddress. "127.0.0.1" 0) 0)]
    (.createContext server "/" (reify com.sun.net.httpserver.HttpHandler (handle [_ ex] (handler ex))))
    (.setExecutor server (java.util.concurrent.Executors/newCachedThreadPool
                          (reify java.util.concurrent.ThreadFactory
                            (newThread [_ r] (doto (Thread. ^Runnable r) (.setDaemon true))))))
    (.start server)
    [server (.getPort (.getAddress server))]))

(defn- answer! [^com.sun.net.httpserver.HttpExchange ex status ^bytes body]
  (.sendResponseHeaders ex status (if (pos? (alength body)) (alength body) -1))
  (with-open [o (.getResponseBody ex)] (.write o body)))

(deftest http-get-answers-the-body-within-one-deadline-or-refuses-naming-why
  (let [[server port] (serve! (fn [^com.sun.net.httpserver.HttpExchange ex]
                                (let [path (.getPath (.getRequestURI ex))]
                                  (case path
                                    "/ok.tgz" (answer! ex 200 A)
                                    "/gone.tgz" (answer! ex 404 (byte-array 0))
                                    "/silent.tgz" (do (.sendResponseHeaders ex 200 1000000)
                                                      (doto (.getResponseBody ex) (.write (.getBytes "abc")) (.flush))
                                                      (Thread/sleep 30000))
                                    (if-let [[_ n] (re-matches #"/hop(\d+)\.tgz" path)]
                                      (do (Thread/sleep 700)
                                          (.add (.getResponseHeaders ex) "Location" (str "/hop" (inc (parse-long n)) ".tgz"))
                                          (answer! ex 302 (byte-array 0)))
                                      (answer! ex 500 (byte-array 0)))))))
        get* (fn [path ms] (within 20000 #(#'icons/http-get (str "http://127.0.0.1:" port path) ms)))]
    (try
      (is (= "tarball-A" (let [[k b] (get* "/ok.tgz" 5000)] (when (= :ok k) (String. ^bytes b "UTF-8"))))
          "control: the body of a 200")
      (is (= [:refused (str "uikit-base icons: fetching http://127.0.0.1:" port "/gone.tgz answered 404")]
             (take 2 (get* "/gone.tgz" 5000)))
          "another status is refused, naming it")
      (is (= [:refused (str "uikit-base icons: fetching http://127.0.0.1:" port "/silent.tgz did not end within 1000 ms")]
             (take 2 (get* "/silent.tgz" 1000)))
          "a body that stops arriving is refused at the deadline, not waited for")
      (is (= [:refused (str "uikit-base icons: fetching http://127.0.0.1:" port "/hop0.tgz did not answer within 1500 ms")]
             (take 2 (get* "/hop0.tgz" 1500)))
          "redirects of 700 ms each are refused at one deadline for the whole exchange, not one per hop")
      (with-redefs [icons/max-tarball-bytes 5]
        (is (= [:refused (str "uikit-base icons: http://127.0.0.1:" port "/ok.tgz is larger than 5 bytes")]
               (take 2 (get* "/ok.tgz" 5000)))
            "a body past the bound is refused"))
      (finally (.stop ^com.sun.net.httpserver.HttpServer server 0)))))

(deftest tarball-fetches-again-a-cached-copy-too-large-to-be-the-release
  (let [dir (temp-dir) calls (atom 0)]
    (spit (io/file dir "lucide-static-9.9.9.tgz") "tarball-A")
    (with-redefs [icons/max-tarball-bytes 5]
      (icons/tarball! {:url url :integrity pin-A} dir (fn [_] (swap! calls inc) A)))
    (is (= 1 @calls) "a cached copy past the bound is not read, but fetched again")))

(deftest tar-files-skips-an-entry-whose-kind-is-a-high-byte
  (let [odd (doto ^bytes (header "package/odd" 3 \0 {}) (aset-byte 156 (unchecked-byte 0xff)))]
    ;; The checksum is recomputed after the kind changes, so the header is well formed.
    (put-ascii! odd 148 "        ")
    (put-ascii! odd 148 (format "%06o\u0000 " (reduce + (map #(bit-and % 0xff) odd))))
    (is (= [:ok {"package/next" "next"}]
           (let [[k f] (outcome #(icons/tar-files (gz (byte-array (concat odd (.getBytes "odd") (byte-array 509)
                                                                         (tar-bytes [["package/next" "next" \0 {}]]))))
                                                  (constantly true)))]
             [k (some-> f as-text)]))
        "an entry of kind 0xff is no regular file: skipped, and the entry after it read")))
