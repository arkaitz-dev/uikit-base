(ns dev.arkaitz.uikit-base.lucide-test
  "Copying Lucide's icons into a host (`lucide`): reading a gzipped tar in memory, fetching
  within one deadline, and the copy itself — byte for byte, admitted by web-base, refusing
  what it cannot copy and writing nothing then. Archives are written here by a tar writer of
  the test's own, checked once against the system's `tar`; digests are literals from
  `openssl`, never from the code under test."
  (:require [clojure.java.io :as io]
            [clojure.java.shell :as shell]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [dev.arkaitz.uikit-base.lucide :as lucide]
            [dev.arkaitz.web-base.svg :as svg])
  (:import [clojure.lang ExceptionInfo]
           [java.io ByteArrayOutputStream File]
           [java.nio.file Files]
           [java.nio.file.attribute FileAttribute]
           [java.util Arrays]
           [java.util.zip GZIPOutputStream]))

(def ^:private A (.getBytes "tarball-A" "UTF-8"))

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
  (let [f (File/createTempFile "lucide-test" ".tgz")]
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
        files (lucide/tar-files (tgz archive) wanted?)]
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
        refused (fn [b wanted?] (let [[k m] (outcome #(lucide/tar-files b wanted?))] [k (some-> m (str/replace "uikit-base lucide: " ""))]))]
    (is (= :ok (first (outcome #(lucide/tar-files (gz good) (constantly true))))) "control: the whole archive reads")
    (doseq [[label b fragment]
            [["no bytes at all" (byte-array 0) "uikit-base lucide"]
             ["bytes that are no gzip" (.getBytes "not a gzip" "UTF-8") "uikit-base lucide"]]]
      (let [[k m] (outcome #(lucide/tar-files b (constantly true)))]
        (is (= [:refused true] [k (str/includes? (str m) "is no gzip, or a corrupt one")]) (str label ": refused as no gzip, not " k))))
    (doseq [[label cut msg]
            [["cut inside a header" 100 "the tarball ends inside a header"]
             ["cut inside a wanted entry" 514 "the tarball ends inside the entry package/a.svg"]
             ["cut inside a skipped entry" 1800 "the tarball ends inside the entry package/skip"]]]
      (is (= [:refused msg] (let [[k m] (outcome #(lucide/tar-files (gz (Arrays/copyOf ^bytes good (int cut)))
                                                                   (fn [n] (= n "package/a.svg"))))]
                              [k (some-> m (str/replace "uikit-base lucide: " ""))]))
          (str label ": refused, naming where")))
    (let [gzipped (gz good)
          truncated (Arrays/copyOf ^bytes gzipped (int (- (alength gzipped) 6)))]
      (is (= :refused (first (outcome #(lucide/tar-files truncated (constantly false)))))
          "a gzip cut before its trailer is refused even when nothing in it is wanted: it is read to its end"))
    (let [gzipped (gz good)
          flipped (doto (aclone ^bytes gzipped) (aset-byte (- (alength gzipped) 8) (unchecked-byte 0x55)))]
      (is (= :refused (first (outcome #(lucide/tar-files flipped (constantly false)))))
          "a checksum that does not match is refused even when nothing in it is wanted"))
    (is (= [:refused "uikit-base lucide: the tarball's entry package/big is 4194305 bytes, more than an icon or a licence"]
           (take 2 (outcome #(lucide/tar-files (tgz [["package/big" (byte-array (inc (* 4 1024 1024))) \0 {}]]) (constantly true)))))
        "a wanted entry one byte over 4 MiB is refused, naming it and its size")
    (is (= [:ok 4194304]
           (let [[k f] (outcome #(lucide/tar-files (tgz [["package/big" (byte-array (* 4 1024 1024)) \0 {}]]) (constantly true)))]
             [k (some-> f (get "package/big") alength)]))
        "control: one of exactly 4 MiB is read")
    (is (= [:refused "uikit-base lucide: the tarball holds package/a twice"]
           (take 2 (outcome #(lucide/tar-files (tgz [["package/a" "1" \0 {}] ["package/a" "2" \0 {}]]) (constantly true)))))
        "a wanted name twice is refused, not the last one kept")
    (let [h (header "package/n" 1 \0 {})]
      (put-ascii! h 124 "9999xyz\u0000\u0000\u0000\u0000\u0000")
      (is (= :refused (first (outcome #(lucide/tar-files (gz (byte-array (concat h (byte-array 512) (byte-array 1024)))) (constantly true)))))
          "a size no tar reader can read is refused"))
    (is (= [:refused "the tarball ends inside a header"] (refused (gz (byte-array 0)) (constantly true)))
        "an empty tar inside a valid gzip is refused: it has not even its end blocks")))

(deftest tar-files-refuses-an-archive-past-its-bounds
  (let [arch (tgz [["package/a" (apply str (repeat 3000 "a")) \0 {}] ["package/b" (apply str (repeat 3000 "b")) \0 {}]])]
    (is (= :ok (first (outcome #(lucide/tar-files arch (constantly true))))) "control: within the bounds it reads")
    (with-redefs [lucide/max-unpacked-bytes 5000]
      (is (= [:refused "uikit-base lucide: the tarball unpacks to more than 5000 bytes"]
             (take 2 (outcome #(lucide/tar-files arch (constantly false)))))
          "an archive that unpacks past its bound is refused, even with nothing wanted"))
    (with-redefs [lucide/max-wanted-bytes 5000]
      (is (= [:refused "uikit-base lucide: the tarball's wanted entries come to more than 5000 bytes"]
             (take 2 (outcome #(lucide/tar-files arch (constantly true)))))
          "wanted entries past their bound together are refused, though each is under its own"))))

(deftest tar-files-refuses-bytes-past-its-bound-after-the-end-blocks
  ;; tar-bytes writes two end blocks; the first ends the entries, so what follows it is the
  ;; second block, 512 bytes, and whatever trails.
  (let [archive (fn [trailing] (gz (byte-array (concat (tar-bytes [["package/a" "a" \0 {}]]) (byte-array trailing (byte 7))))))]
    (with-redefs [lucide/max-trailer-bytes 600]
      (is (= [:ok {"package/a" "a"}] (let [[k f] (outcome #(lucide/tar-files (archive 88) (constantly true)))] [k (some-> f as-text)]))
          "control: 600 bytes after the last entry, the bound, are read")
      (is (= [:refused "uikit-base lucide: the tarball holds more than 600 bytes after its last entry"]
             (take 2 (outcome #(lucide/tar-files (archive 89) (constantly true)))))
          "601 are refused"))))

(defn- within
  "`(f)`'s outcome, or `::hung` when it has not returned in `ms` — a guard against a hang,
  not the criterion: each caller asserts the outcome."
  [ms f]
  (let [p (promise) t (doto (Thread. ^Runnable (fn [] (deliver p (outcome f)))) (.setDaemon true) (.start))
        r (deref p ms ::hung)]
    (when (= ::hung r) (.interrupt t))
    r))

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
                                    "/five.tgz" (answer! ex 200 (.getBytes "abcde"))
                                    "/late.tgz" (do (Thread/sleep 600)
                                                    (.sendResponseHeaders ex 200 1000000)
                                                    (doto (.getResponseBody ex) (.write (.getBytes "abc")) (.flush))
                                                    (Thread/sleep 30000))
                                    "/endless.tgz" (do (.sendResponseHeaders ex 200 0)
                                                       (let [o (.getResponseBody ex) chunk (byte-array 65536)]
                                                         (try (while true (.write o chunk) (.flush o))
                                                              (catch java.io.IOException _ nil))))
                                    "/gone.tgz" (answer! ex 404 (byte-array 0))
                                    "/silent.tgz" (do (.sendResponseHeaders ex 200 1000000)
                                                      (doto (.getResponseBody ex) (.write (.getBytes "abc")) (.flush))
                                                      (Thread/sleep 30000))
                                    (if-let [[_ n] (re-matches #"/hop(\d+)\.tgz" path)]
                                      (do (Thread/sleep 700)
                                          (.add (.getResponseHeaders ex) "Location" (str "/hop" (inc (parse-long n)) ".tgz"))
                                          (answer! ex 302 (byte-array 0)))
                                      (answer! ex 500 (byte-array 0)))))))
        get* (fn [path ms] (within 20000 #(#'lucide/http-get (str "http://127.0.0.1:" port path) ms)))]
    (try
      (is (= "tarball-A" (let [[k b] (get* "/ok.tgz" 5000)] (when (= :ok k) (String. ^bytes b "UTF-8"))))
          "control: the body of a 200")
      (is (= [:refused (str "uikit-base lucide: fetching http://127.0.0.1:" port "/gone.tgz answered 404")]
             (take 2 (get* "/gone.tgz" 5000)))
          "another status is refused, naming it")
      (is (= [:refused (str "uikit-base lucide: fetching http://127.0.0.1:" port "/silent.tgz did not end within 1000 ms")]
             (take 2 (get* "/silent.tgz" 1000)))
          "a body that stops arriving is refused at the deadline, not waited for")
      (is (= [:refused (str "uikit-base lucide: fetching http://127.0.0.1:" port "/hop0.tgz did not answer within 1500 ms")]
             (take 2 (get* "/hop0.tgz" 1500)))
          "redirects of 700 ms each are refused at one deadline for the whole exchange, not one per hop")
      ;; Headers at 600 ms, then a body that stops: one deadline ends the whole fetch at 1000 ms.
      ;; A deadline per phase would wait a full second more for the body, from 600 ms: never
      ;; before 1600, the bound. 990 allows the deadline's whole-millisecond rounding.
      (let [began (System/nanoTime)
            r (get* "/late.tgz" 1000)
            took (quot (- (System/nanoTime) began) 1000000)]
        (is (= [:refused (str "uikit-base lucide: fetching http://127.0.0.1:" port "/late.tgz did not end within 1000 ms")] (take 2 r))
            "a body that stops after slow headers is refused at the deadline")
        (is (and (<= 990 took) (< took 1600)) (str "and the deadline counts the headers' wait too: refused after " took " ms")))
      (with-redefs [lucide/max-tarball-bytes 5]
        (is (= [:refused (str "uikit-base lucide: http://127.0.0.1:" port "/ok.tgz is larger than 5 bytes")]
               (take 2 (get* "/ok.tgz" 5000)))
            "a body past the bound is refused")
        (is (= "abcde" (let [[k b] (get* "/five.tgz" 5000)] (when (= :ok k) (String. ^bytes b "UTF-8"))))
            "a body of exactly the bound is read whole")
        ;; A body that never ends: reading past the bound would run on until the deadline.
        (is (= [:refused (str "uikit-base lucide: http://127.0.0.1:" port "/endless.tgz is larger than 5 bytes")]
               (take 2 (get* "/endless.tgz" 5000)))
            "a body that never ends is refused for its size once one byte past the bound has come, not read on"))
      (finally (.stop ^com.sun.net.httpserver.HttpServer server 0)))))

(deftest tar-files-skips-an-entry-whose-kind-is-a-high-byte
  (let [odd (doto ^bytes (header "package/odd" 3 \0 {}) (aset-byte 156 (unchecked-byte 0xff)))]
    ;; The checksum is recomputed after the kind changes, so the header is well formed.
    (put-ascii! odd 148 "        ")
    (put-ascii! odd 148 (format "%06o\u0000 " (reduce + (map #(bit-and % 0xff) odd))))
    (is (= [:ok {"package/next" "next"}]
           (let [[k f] (outcome #(lucide/tar-files (gz (byte-array (concat odd (.getBytes "odd") (byte-array 509)
                                                                         (tar-bytes [["package/next" "next" \0 {}]]))))
                                                  (constantly true)))]
             [k (some-> f as-text)]))
        "an entry of kind 0xff is no regular file: skipped, and the entry after it read")))

;; --- the copy ------------------------------------------------------------------------------

(defn- lucide-svg
  "An icon as Lucide ships it: a licence comment holding a non-ASCII character, the root
  Lucide writes, `body`, and a final newline — so a copy that trims, re-encodes or rewrites
  it into a symbol is not byte-identical."
  [n body]
  (str "<!-- @license lucide-static v1.91.0 - ISC · " n " -->\n"
       "<svg class=\"lucide lucide-" n "\" xmlns=\"http://www.w3.org/2000/svg\" width=\"24\" height=\"24\""
       " viewBox=\"0 0 24 24\" fill=\"none\" stroke=\"currentColor\" stroke-width=\"2\" stroke-linecap=\"round\""
       " stroke-linejoin=\"round\">\n  " body "\n</svg>\n"))

(def ^:private star-svg (lucide-svg "star" "<path d=\"M12 2 15 9 22 9 17 14 19 21 12 17 5 21 7 14 2 9 9 9z\" />"))
(def ^:private menu-svg (lucide-svg "menu" "<path d=\"M4 6h16\" /><path d=\"M4 12h16\" /><path d=\"M4 18h16\" />"))
(def ^:private x-only-svg (lucide-svg "x" "<path d=\"M18 6 6 18\" /><path d=\"m6 6 12 12\" />"))
(def ^:private bad-svg (lucide-svg "bad" "<path d=\"M1 1h2\" fill=\"red\" />"))
(def ^:private licence "ISC License\r\n\r\nCopyright (c) Lucide Icons and Contributors")

(def ^:private lucide-release
  "A release as lucide-static ships it, with decoys at every path an icon or a licence is
  not read from."
  [["package/LICENSE" licence \0 {}]
   ["package/icons/star.svg" star-svg \0 {}]
   ["package/icons/menu.svg" menu-svg \0 {}]
   ["package/icons/x.svg" x-only-svg \0 {}]
   ["package/icons/bad.svg" bad-svg \0 {}]
   ["package/star.svg" "<svg>decoy</svg>" \0 {}]
   ["package/icons/sub/star.svg" "<svg>decoy</svg>" \0 {}]
   ["other/icons/star.svg" "<svg>decoy</svg>" \0 {}]
   ["package/dist/LICENSE" "decoy licence" \0 {}]])

(defn- fresh-dir
  "A directory that does not exist yet, two levels under a new temporary one."
  []
  (io/file (.toFile (Files/createTempDirectory "lucide-copy" (make-array FileAttribute 0))) "a" "b"))

(defn- tree
  "`{relative-path text}` of every file under `dir`, nil when `dir` does not exist."
  [^File dir]
  (when (.exists dir)
    (into {} (for [^File f (file-seq dir) :when (.isFile f)]
               [(str (.relativize (.toPath dir) (.toPath f))) (String. (Files/readAllBytes (.toPath f)) "UTF-8")]))))

(defn- copy [entries names dir] (outcome #(lucide/copy-from! (tgz entries) names dir)))

(deftest copy-writes-each-named-icon-and-the-licence-byte-for-byte
  (let [dir (fresh-dir)]
    (is (= [:ok {:written ["LICENSE" "star.svg" "menu.svg"] :present []}] (copy lucide-release '[star menu] dir)))
    (is (= {"LICENSE" licence "star.svg" star-svg "menu.svg" menu-svg} (tree dir))
        "the release's own bytes, of the named icons and the licence only: no decoy, no other icon, no temporary file")
    (is (= (alength (.getBytes ^String star-svg "UTF-8")) (.length (io/file dir "star.svg")))
        "witness: the bytes, not only the text, are the release's")))

(deftest a-second-copy-writes-nothing-and-reports-all-present
  (let [dir (fresh-dir)
        inode #(Files/getAttribute (.toPath (io/file dir %)) "unix:ino" (make-array java.nio.file.LinkOption 0))]
    (is (= [:ok {:written ["LICENSE" "star.svg" "menu.svg"] :present []}] (copy lucide-release '[star menu] dir))
        "witness: the first copy writes all three")
    (let [before (mapv inode ["LICENSE" "star.svg" "menu.svg"])]
      (is (= [:ok {:written [] :present ["LICENSE" "star.svg" "menu.svg"]}] (copy lucide-release '[star "menu" star] dir))
          "a symbol, a string and a name twice: each file once, all already there")
      (is (= before (mapv inode ["LICENSE" "star.svg" "menu.svg"])) "and none was written again"))
    (is (= {"LICENSE" licence "star.svg" star-svg "menu.svg" menu-svg} (tree dir))))
  (let [dir (fresh-dir)]
    (.mkdirs dir)
    (spit (io/file dir "star.svg") star-svg)
    (is (= [:ok {:written ["LICENSE" "menu.svg"] :present ["star.svg"]}] (copy lucide-release '[star menu] dir))
        "one already there, the rest written")))

(deftest an-unknown-name-is-refused-naming-every-one--and-nothing-is-written
  (let [dir (fresh-dir)]
    (is (= [:refused "uikit-base lucide: Lucide 1.91.0 has no icon named nope, zip" {:names ["nope" "zip"]}]
           (copy lucide-release '[star nope zip] dir)))
    (is (nil? (tree dir)) "nothing is written, not even the directory"))
  (let [dir (fresh-dir)]
    (is (= [:refused "uikit-base lucide: Lucide 1.91.0 has no icon named star" {:names ["star"]}]
           (copy (remove #(= "package/icons/star.svg" (first %)) lucide-release) '[star] dir))
        "a name the release holds only outside package/icons/ is no icon of it")
    (is (nil? (tree dir)))))

(deftest the-release-without-a-licence-is-refused-and-nothing-is-written
  (is (= :ok (first (copy lucide-release '[star] (fresh-dir)))) "control: with its LICENSE the release copies")
  (let [dir (fresh-dir)]
    (is (= [:refused "uikit-base lucide: the release carries no LICENSE" {}]
           (copy (remove #(= "package/LICENSE" (first %)) lucide-release) '[star] dir))
        "a LICENSE elsewhere in the archive is not the release's")
    (is (nil? (tree dir)))))

(deftest every-icon-is-admitted-by-web-base-before-any-write
  (is (= :ok (first (copy lucide-release '[star] (fresh-dir)))) "control: an admitted icon copies")
  (doseq [names ['[bad star] '[star bad]]]
    (let [dir (fresh-dir)]
      (is (= [:refused (str "web-base svg: Lucide's bad.svg is an icon and gives fill=\"red\": an icon has no colour"
                            " of its own, only none or currentColor")]
             (take 2 (copy lucide-release names dir)))
          (str names ": web-base's refusal of a coloured icon, whatever its place among the names"))
      (is (nil? (tree dir)) (str names ": and nothing is written")))))

(deftest a-file-in-the-way-refuses-the-copy-and-writes-nothing
  (doseq [[label file plant] [["other bytes, after a file that is absent" "menu.svg" #(spit % "mine")]
                              ["the licence with other bytes" "LICENSE" #(spit % "mine")]
                              ["the right length, the last byte other"
                               "menu.svg" #(spit % (str (subs menu-svg 0 (dec (count menu-svg))) "X"))]
                              ["the right bytes and more" "menu.svg" #(spit % (str menu-svg " "))]]]
    (let [dir (doto (fresh-dir) (.mkdirs))
          f (io/file dir file)]
      (plant f)
      (let [planted (tree dir)]
        (is (= [:refused (str "uikit-base lucide: " f " is there and holds something else: move it, or delete it, to copy Lucide's")
                {:file (str f)}]
               (copy lucide-release '[star menu] dir))
            label)
        (is (= planted (tree dir)) (str label ": nothing written, the planted file as it was")))))
  (let [dir (doto (fresh-dir) (.mkdirs))
        f (doto (io/file dir "menu.svg") (.mkdirs))]
    (spit (io/file f "keep") "k")
    (is (= [:refused (str "uikit-base lucide: " f " is there and holds something else: move it, or delete it, to copy Lucide's")
            {:file (str f)}]
           (copy lucide-release '[star menu] dir))
        "a directory where an icon goes")
    (is (= {"menu.svg/keep" "k"} (tree dir))))
  (doseq [[label target] [["a link to nothing" "nowhere.svg"] ["a link to the right bytes" "elsewhere.svg"]]]
    (let [dir (doto (fresh-dir) (.mkdirs))
          link (io/file dir "menu.svg")]
      (spit (io/file (.getParentFile dir) "elsewhere.svg") menu-svg)
      (Files/createSymbolicLink (.toPath link) (.toPath (io/file (.getParentFile dir) target)) (make-array FileAttribute 0))
      (is (= [:refused (str "uikit-base lucide: " link " is a link: move it, or delete it, to copy Lucide's") {:file (str link)}]
             (copy lucide-release '[star menu] dir))
          label)
      (is (= ["menu.svg"] (vec (.list dir))) (str label ": nothing written beside it"))
      (is (Files/isSymbolicLink (.toPath link)) (str label ": the link left as it was")))))

(deftest a-name-twice-in-the-release-is-refused-and-nothing-is-written
  (let [dir (fresh-dir)]
    (is (= [:refused "uikit-base lucide: the tarball holds package/icons/star.svg twice"]
           (take 2 (copy (conj lucide-release ["package/icons/star.svg" star-svg \0 {}]) '[star] dir))))
    (is (nil? (tree dir)))))

(deftest names-of-takes-symbols-and-strings-and-refuses-everything-else
  (let [names-of #'lucide/names-of]
    (is (= ["star" "menu"] (names-of '[star "menu" star])))
    (is (= ["a-b" "2x"] (names-of (list 'a-b "2x"))))
    (doseq [v [nil [] 'star "star" '#{star} [:star] ["star" 3] '[a/b] ["../x"] ["Star"] [""] ["a--b"] ["-a"] ["a-"]
               ["x\n"] '[star.svg] ["a b"]]]
      (is (= [:refused (str "uikit-base lucide: :names is the icons to copy, as Lucide names them — '[star menu] — not " (pr-str v))
              {:names v}]
             (outcome #(names-of v)))
          (pr-str v)))))

;; --- the command ---------------------------------------------------------------------------

(defn- sha512 [^bytes b]
  (str "sha512-" (.encodeToString (java.util.Base64/getEncoder) (.digest (java.security.MessageDigest/getInstance "SHA-512") b))))

(defn- serving
  "`(f url hits)` with a local server answering `body` at /lucide-static-1.91.0.tgz, and
  counting the requests it got, a control request of the test's own excluded."
  [^bytes body f]
  (let [hits (atom 0)
        [server port] (serve! (fn [ex] (swap! hits inc) (answer! ex 200 body)))
        url (str "http://127.0.0.1:" port "/lucide-static-1.91.0.tgz")]
    (try
      (is (= 200 (.statusCode (.send (java.net.http.HttpClient/newHttpClient)
                                     (.build (java.net.http.HttpRequest/newBuilder (java.net.URI/create url)))
                                     (java.net.http.HttpResponse$BodyHandlers/discarding))))
          "witness: the server answers")
      (reset! hits 0)
      (f url hits)
      (finally (.stop ^com.sun.net.httpserver.HttpServer server 0)))))

(deftest the-pin-is-a-decision
  (is (= {:version "1.91.0" :url "https://registry.npmjs.org/lucide-static/-/lucide-static-1.91.0.tgz"
          :integrity "sha512-yAqxh8H5ZiXzJunysLy+DlCrzblmbtZEd/B2dGhgE//LKKpv1DO7FmyOdypiDYoNQjlqao1fY781tFzZsiBIzg=="}
         lucide/release)
      "a change of the pinned release is made here too, on purpose"))

(deftest copy!-refuses-a-malformed-names-before-it-fetches
  (serving (tgz lucide-release)
           (fn [url hits]
             (with-redefs [lucide/release (assoc lucide/release :url url)]
               (is (= [:refused "uikit-base lucide: :names is the icons to copy, as Lucide names them — '[star menu] — not \"star\""]
                      (take 2 (outcome #(lucide/copy! {:names "star" :dir (str (fresh-dir))})))))
               (is (= 0 @hits) "and nothing was fetched")))))

(deftest copy!-refuses-a-tarball-that-is-not-the-pinned-one-before-copying
  (let [b (tgz lucide-release) got (sha512 b) want (sha512 A) dir (fresh-dir)]
    (serving b (fn [url hits]
                 (with-redefs [lucide/release (assoc lucide/release :url url :integrity want)]
                   (is (= [:refused (str "uikit-base lucide: " url " is not the pinned release: its digest is " got ", the pin " want)
                           {:url url :got got}]
                          (outcome #(lucide/copy! {:names '[star] :dir (str dir)}))))
                   (is (= 1 @hits) "witness: it was fetched")
                   (is (nil? (tree dir)) "and nothing copied from it"))))))

(deftest copy!-copies-the-pinned-tarball-and-says-what-it-did
  (let [b (tgz lucide-release) dir (fresh-dir)]
    (serving b (fn [url _]
                 (with-redefs [lucide/release (assoc lucide/release :url url :integrity (sha512 b))]
                   (let [out (with-out-str (is (= {:written ["LICENSE" "star.svg"] :present []}
                                                  (lucide/copy! {:names '[star] :dir (str dir)}))))]
                     (is (= (str "Lucide 1.91.0 into " dir " — copied: LICENSE star.svg\n") out)))
                   (is (= {"LICENSE" licence "star.svg" star-svg} (tree dir)))
                   (is (= (str "Lucide 1.91.0 into " dir " — copied: nothing — already there: LICENSE star.svg\n")
                          (with-out-str (lucide/copy! {:names '[star] :dir (str dir)})))))))))

(deftest copy!-fetches-within-the-deadline-it-is-given-into-the-directory-it-is-given--or-the-defaults
  ;; Neither the network nor the tree: the fetch and the copy are stood in for, so what is held
  ;; is which deadline and which directory copy! hands them.
  (let [b (.getBytes "tarball") seen (atom [])]
    (with-redefs [lucide/release (assoc lucide/release :integrity (sha512 b))
                  lucide/http-get (fn [url ms] (swap! seen conj [:fetch ms]) b)
                  lucide/copy-from! (fn [_ _ dir] (swap! seen conj [:copy dir]) {:written [] :present []})]
      (with-out-str (lucide/copy! {:names '[star] :dir "x/y" :timeout-ms 1234}))
      (with-out-str (lucide/copy! {:names '[star]}))
      (is (= [[:fetch 1234] [:copy "x/y"] [:fetch 60000] [:copy lucide/default-dir]] @seen)
          "the deadline and the directory given, else 60 s and the icons' group")
      (is (= "resources/public/svg/icons/lucide" lucide/default-dir) "witness: that default is the group's directory"))))

(deftest the-default-directory-is-the-group-the-icons-are-admitted-as
  (is (= "resources/public/svg/icons/lucide" lucide/default-dir) "the pin of where a host's copies go")
  (let [root (.toFile (Files/createTempDirectory "lucide-root" (make-array FileAttribute 0)))
        dir (io/file root (subs lucide/default-dir (count "resources/")))]
    (is (= :ok (first (copy lucide-release '[star] dir))) "control")
    (with-open [loader (java.net.URLClassLoader. (into-array java.net.URL [(.toURL (.toURI root))]) nil)]
      (let [g (get (svg/groups [{:root "public"}] loader) "icons.lucide")]
        (is (= [#{"star"} [licence]] [(set (keys (:symbols g))) (:licenses g)])
            "web-base reads the copied files as the icons.lucide group, the release's licence its own")))))

(deftest write-new-never-replaces-a-file-and-leaves-no-temporary-one
  (let [d (.toFile (Files/createTempDirectory "lucide-write" (make-array FileAttribute 0)))
        there (io/file d "star.svg")]
    (spit there "k")
    (is (= [:threw "java.nio.file.FileAlreadyExistsException"]
           (take 2 (outcome #(#'lucide/write-new! there (.getBytes "x" "UTF-8")))))
        "a file that appeared after the copy looked is not written over")
    (is (= {"star.svg" "k"} (tree d)) "it is as it was, and no temporary file is left beside it")))
