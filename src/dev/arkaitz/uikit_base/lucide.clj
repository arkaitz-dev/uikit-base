(ns dev.arkaitz.uikit-base.lucide
  "Lucide's icons, copied into a host (since 0.12.0): `clojure -X:lucide :names '[star menu]'`
  writes each named icon, exactly as the pinned release ships it, to
  `resources/public/svg/icons/lucide/<name>.svg`, with the release's `LICENSE` beside them —
  where web-base serves it as `:icons.lucide/<name>`, an icon in the colour of the text
  around it. Only the icons a host copies are in its tree, and a release ships only those it
  draws.

  `release` names the tarball and its sha512 as npm publishes it, and nothing else is
  trusted: the tarball is fetched within a deadline that runs to its last byte, refused
  unless its digest is the pinned one, and read in memory, never extracted. A name the
  release has no icon of is refused, and so is writing over a file that holds something
  else, or a link: a copy is only ever added, or found already there. A build step, never
  loaded by a running host."
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [dev.arkaitz.web-base.svg :as svg])
  (:import [java.io ByteArrayInputStream File IOException InputStream]
           [java.net URI]
           [java.net.http HttpClient HttpClient$Redirect HttpRequest HttpResponse HttpResponse$BodyHandlers]
           [java.nio.charset StandardCharsets]
           [java.nio.file CopyOption FileAlreadyExistsException Files LinkOption OpenOption]
           [java.nio.file.attribute FileAttribute]
           [java.security MessageDigest]
           [java.time Duration]
           [java.util Arrays Base64]
           [java.util.concurrent ExecutionException TimeUnit TimeoutException]
           [java.util.zip GZIPInputStream]))

(def release
  "The Lucide release icons are copied from: lucide-static on npm, pinned by its sha512."
  {:version   "1.91.0"
   :url       "https://registry.npmjs.org/lucide-static/-/lucide-static-1.91.0.tgz"
   :integrity "sha512-yAqxh8H5ZiXzJunysLy+DlCrzblmbtZEd/B2dGhgE//LKKpv1DO7FmyOdypiDYoNQjlqao1fY781tFzZsiBIzg=="})

(def default-dir "resources/public/svg/icons/lucide")

;; Bounds on what a tarball may make this read, each far above the pinned release (8 MB
;; packed, 60 MB unpacked, its largest icon 4 KB) and far below what would exhaust a build.
(def ^:private max-tarball-bytes (* 64 1024 1024))
(def ^:private max-unpacked-bytes (* 512 1024 1024))
(def ^:private max-entry-bytes (* 4 1024 1024))
(def ^:private max-wanted-bytes (* 32 1024 1024))
(def ^:private max-trailer-bytes (* 1024 1024))

(defn- refuse [message data]
  (throw (ex-info (str "uikit-base lucide: " message) data)))

(defn- digest [algorithm ^bytes b]
  (.digest (MessageDigest/getInstance ^String algorithm) b))

(defn integrity
  "npm's spelling of `b`'s digest: `sha512-<base64>`."
  [^bytes b]
  (str "sha512-" (.encodeToString (Base64/getEncoder) (digest "SHA-512" b))))

(defn- write-new!
  "`b` written to `file`, which does not exist, whole or not at all: through a temporary file
  beside it, which is gone afterwards whatever happened, and moved without replacing, so a
  file that appeared in the meantime is never overwritten."
  [^File file ^bytes b]
  (let [dir (.getParentFile (.getAbsoluteFile file))
        tmp (File/createTempFile "lucide" ".part" dir)]
    (try
      (Files/write (.toPath tmp) b ^"[Ljava.nio.file.OpenOption;" (make-array OpenOption 0))
      (Files/move (.toPath tmp) (.toPath file) ^"[Ljava.nio.file.CopyOption;" (make-array CopyOption 0))
      (finally (Files/deleteIfExists (.toPath tmp))))))

;; --- the tarball ---------------------------------------------------------------------

(defn- http-get
  "The body of a GET of `url`, within `timeout-ms` of the call, the last byte included.
  The request carries no timeout of its own: the client's restarts at each redirect, and
  closed the body at the very instant this deadline passed, so which of the two spoke was a
  race (measured: half the stalled bodies said \"closed\"). The exchange is awaited against
  one deadline, a connect that outlives it is reported as the deadline, and the body is read
  on a daemon thread this waits for, and closed under it when the deadline passes."
  [^String url timeout-ms]
  (let [deadline (+ (System/nanoTime) (* 1000000 (long timeout-ms)))
        left #(max 1 (quot (- deadline (System/nanoTime)) 1000000))
        client (-> (HttpClient/newBuilder)
                   (.connectTimeout (Duration/ofMillis timeout-ms))
                   (.followRedirects HttpClient$Redirect/NORMAL)
                   (.build))
        request (-> (HttpRequest/newBuilder (URI/create url))
                    (.GET)
                    (.build))
        sending (.sendAsync client request (HttpResponse$BodyHandlers/ofInputStream))
        ^HttpResponse response
        (try (.get sending (left) TimeUnit/MILLISECONDS)
             (catch TimeoutException _
               (.cancel sending true)
               (refuse (str "fetching " url " did not answer within " timeout-ms " ms") {:url url}))
             (catch ExecutionException e
               (let [c (or (.getCause e) e)]
                 (when (<= (- deadline (System/nanoTime)) 0)
                   (refuse (str "fetching " url " did not answer within " timeout-ms " ms") {:url url}))
                 (refuse (str "fetching " url " failed: " (or (ex-message c) (.getName (class c)))) {:url url})))
             (catch InterruptedException _
               (.cancel sending true)
               (.interrupt (Thread/currentThread))
               (refuse (str "fetching " url " was interrupted") {:url url})))
        ^InputStream in (.body response)]
    (try
      (when-not (= 200 (.statusCode response))
        (refuse (str "fetching " url " answered " (.statusCode response)) {:url url :status (.statusCode response)}))
      (let [result (promise)
            reader (doto (Thread. ^Runnable (fn [] (deliver result (try (.readNBytes in (inc max-tarball-bytes))
                                                                        (catch Throwable t t)))))
                     (.setDaemon true)
                     (.start))
            b (deref result (left) ::late)]
        (cond
          (= ::late b) (do (.close in) (.interrupt reader)
                           (refuse (str "fetching " url " did not end within " timeout-ms " ms") {:url url}))
          (instance? Error b) (throw ^Error b)
          (instance? Throwable b) (refuse (str "fetching " url " failed: " (or (ex-message b) (.getName (class b)))) {:url url})
          (> (alength ^bytes b) max-tarball-bytes) (refuse (str url " is larger than " max-tarball-bytes " bytes") {:url url})
          :else b))
      (finally (.close in)))))

(defn- field [^bytes header from to]
  (let [end (loop [i from] (if (and (< i to) (not (zero? (aget header i)))) (recur (inc i)) i))]
    (String. header (int from) (int (- end from)) StandardCharsets/US_ASCII)))

(defn- octal [^bytes header from to name]
  (let [s (str/trim (field header from to))]
    (if (re-matches #"[0-7]{1,12}" s)
      (Long/parseLong s 8)
      (refuse (str "the tarball's entry " name " has no size a tar reader can read: " (pr-str s)) {:entry name}))))

(defn tar-files
  "`{name bytes}` of the regular files of the gzipped tar `b` that `wanted?` takes, read in
  memory and bounded. Any other entry is skipped; a truncated, corrupt or malformed archive
  is refused, and so is a wanted name that appears twice. The gzip is read to its end, so
  its checksum covers the entries skipped too."
  [^bytes b wanted?]
  (let [corrupt #(refuse (str "the tarball is no gzip, or a corrupt one: " (or (ex-message %) (.getName (class %)))) {})]
    (with-open [^InputStream in (try (GZIPInputStream. (ByteArrayInputStream. b)) (catch IOException e (corrupt e)))]
      (let [block (fn [n what]
                    (let [^bytes x (try (.readNBytes in (int n)) (catch IOException e (corrupt e)))]
                      (when (< (alength x) n) (refuse (str "the tarball ends inside " what) {}))
                      x))]
        (loop [files {} unpacked 0 wanted 0]
          (let [header (block 512 "a header")]
            (if (every? zero? header)
              (let [rest (try (.readNBytes in (inc max-trailer-bytes)) (catch IOException e (corrupt e)))]
                (when (> (alength ^bytes rest) max-trailer-bytes)
                  (refuse (str "the tarball holds more than " max-trailer-bytes " bytes after its last entry") {}))
                files)
              (let [prefix (when (str/starts-with? (field header 257 263) "ustar") (field header 345 500))
                    name (cond->> (field header 0 100) (seq prefix) (str prefix "/"))
                    size (octal header 124 136 name)
                    kind (char (bit-and 0xff (aget ^bytes header 156)))
                    padded (* 512 (quot (+ size 511) 512))
                    unpacked (long (+ unpacked 512 padded))]
                (when (> unpacked max-unpacked-bytes)
                  (refuse (str "the tarball unpacks to more than " max-unpacked-bytes " bytes") {}))
                (if (and (#{\0 (char 0)} kind) (wanted? name))
                  (let [wanted (long (+ wanted size))]
                    (when (> size max-entry-bytes)
                      (refuse (str "the tarball's entry " name " is " size " bytes, more than an icon or a licence") {:entry name}))
                    (when (> wanted max-wanted-bytes)
                      (refuse (str "the tarball's wanted entries come to more than " max-wanted-bytes " bytes") {}))
                    (when (contains? files name)
                      (refuse (str "the tarball holds " name " twice") {:entry name}))
                    (recur (assoc files name (Arrays/copyOf ^bytes (block padded (str "the entry " name)) (int size)))
                           unpacked wanted))
                  (do (try (.skipNBytes in padded)
                           (catch java.io.EOFException _ (refuse (str "the tarball ends inside the entry " name) {:entry name}))
                           (catch IOException e (corrupt e)))
                      (recur files unpacked wanted)))))))))))

;; --- the copy ----------------------------------------------------------------------------

(def ^:private icon-name #"[a-z0-9]+(?:-[a-z0-9]+)*")

(defn- names-of
  "The icon names `names` gives — symbols or strings, as `-X` passes them — or the refusal."
  [names]
  (let [ns (when (and (sequential? names) (seq names)) (map #(when (or (symbol? %) (string? %)) (str %)) names))]
    (when-not (and ns (every? #(and % (re-matches icon-name %)) ns))
      (refuse (str ":names is the icons to copy, as Lucide names them — '[star menu] — not " (pr-str names)) {:names names}))
    (vec (distinct ns))))

(defn copy-from!
  "Copies the icons `names` of the release tarball `tarball` — its bytes, already checked
  against the pin — into `dir`, with the release's `LICENSE`; answers `{:written [...]
  :present [...]}`. Every icon is read and admitted by web-base as an icon, and every file
  in the way looked at, before anything is written: a name the release has none of, an icon
  web-base would refuse, and a file in the way that is a link or holds other bytes refuse
  the copy and write nothing. Each file is then written whole or not at all; a copy a disk
  error stops halfway leaves whole files only, and running it again completes it."
  [^bytes tarball names dir]
  (let [names (names-of names)
        entry #(str "package/icons/" % ".svg")
        files (tar-files tarball (set (cons "package/LICENSE" (map entry names))))
        missing (remove #(contains? files (entry %)) names)
        no-follow (into-array LinkOption [LinkOption/NOFOLLOW_LINKS])
        io-refuse (fn [what f ^Exception e]
                    (refuse (str "cannot " what " " f ": " (or (ex-message e) (.getName (class e)))) {:file (str f)}))]
    (when (seq missing)
      (refuse (str "Lucide " (:version release) " has no icon named " (str/join ", " missing)) {:names (vec missing)}))
    (when-not (contains? files "package/LICENSE")
      (refuse "the release carries no LICENSE" {}))
    (doseq [n names]
      (svg/symbol-of (str "Lucide's " n ".svg") "icons.lucide" n (get files (entry n))))
    (let [planned (cons ["LICENSE" (get files "package/LICENSE")] (for [n names] [(str n ".svg") (get files (entry n))]))
          states (doall (for [[file ^bytes b] planned
                              :let [f (io/file dir file) p (.toPath f)]]
                          (cond (Files/isSymbolicLink p)
                                (refuse (str f " is a link: move it, or delete it, to copy Lucide's") {:file (str f)})
                                (not (Files/exists p no-follow)) [:written file f b]
                                (and (Files/isRegularFile p no-follow)
                                     (let [^bytes there (try (Files/readAllBytes p) (catch IOException e (io-refuse "read" f e)))]
                                       (Arrays/equals ^bytes b there)))
                                [:present file f b]
                                :else (refuse (str f " is there and holds something else: move it, or delete it, to copy Lucide's")
                                              {:file (str f)}))))]
      (when (some #(= :written (first %)) states)
        (try (Files/createDirectories (.toPath (io/file dir)) (make-array FileAttribute 0))
             (catch IOException e (io-refuse "create" (io/file dir) e))))
      (doseq [[state _ f b] states :when (= :written state)]
        (try (write-new! f b)
             (catch FileAlreadyExistsException _
               (refuse (str f " appeared while copying: look at it, then run the copy again") {:file (str f)}))
             (catch IOException e (io-refuse "write" f e))))
      {:written (vec (for [[state file] states :when (= :written state)] file))
       :present (vec (for [[state file] states :when (= :present state)] file))})))

(defn copy!
  "`clojure -X:lucide :names '[star menu]'` — see the namespace. `:dir` is where the icons go
  (`resources/public/svg/icons/lucide` unless given), `:timeout-ms` bounds the fetch (60 s)."
  [{:keys [names dir timeout-ms] :or {dir default-dir timeout-ms 60000}}]
  (names-of names)
  (let [{:keys [url] want :integrity} release
        b (http-get url timeout-ms)
        got (integrity b)]
    (when-not (= want got)
      (refuse (str url " is not the pinned release: its digest is " got ", the pin " want) {:url url :got got}))
    (let [{:keys [written present]} (copy-from! b names dir)]
      (println (str "Lucide " (:version release) " into " dir " — copied: " (if (seq written) (str/join " " written) "nothing")
                    (when (seq present) (str " — already there: " (str/join " " present)))))
      {:written written :present present})))
