(ns dev.arkaitz.uikit-base.pages
  "What the gallery answers, as one digest: the records under test/resources/ name it beside
  the files the browser checks were run against, so a change to a component asks for those
  checks again only when it changes something a browser receives. The components' source is
  not hashed for that: a comment in it would ask for four hours of browsers.

  `clojure -M:pages` prints the digest, for test/browser/battery.mjs; `clojure -M:pages <file>`
  writes there every answer it is made of too, so two trees' can be compared with `diff`.

  The pages are the ones linked without a manifest. The bundle probe serves the same with the
  bundles' links and the sprites' release paths in place of these, which bundle_checks_test holds."
  (:require [clojure.string :as str]
            [dev.arkaitz.uikit-base.gallery :as gallery]
            [ring.core.protocols :as protocols])
  (:import (java.io ByteArrayOutputStream)
           (java.security MessageDigest)))

(def routes
  "Every page the gallery declares, read from its source; the bump apart, which answers only a
  page's own request."
  (vec (sort (remove #{"/sections-bump"} (map second (re-seq #"\[\"(/[^\"]*)\" \{:get " (slurp "test/dev/arkaitz/uikit_base/gallery.clj")))))))

(def ^:private own-entry
  "What the records name by itself, each under its own file."
  #"^/(ui|wb)/[^/]+\.(css|js)$")

(def ^:private told
  "The headers a browser acts on. Not all of them: a static file's say when it was written."
  ["Cache-Control" "Content-Security-Policy" "Content-Type" "HX-Redirect" "Location" "Vary"])

(defn- body-text [response]
  (let [out (ByteArrayOutputStream.)]
    (protocols/write-body-to-stream (:body response) response out)
    (.toString out "UTF-8")))

(defn- without-nonce
  "`text` with the request's own nonce, as its policy names it, replaced: the one value that
  is new on every request."
  [text response]
  (if-let [[_ nonce] (re-find #"'nonce-([^']+)'" (str (get-in response [:headers "Content-Security-Policy"])))]
    (str/replace text nonce "NONCE")
    text))

(defn- answer [handler {:keys [uri headers]}]
  (let [[path query] (str/split uri #"\?" 2)
        r (handler {:request-method :get :uri path :query-string query :scheme :http :protocol "HTTP/1.1"
                    :server-name "localhost" :server-port 80 :remote-addr "127.0.0.1"
                    :headers (merge {"host" "localhost" "accept" "text/html"} headers)})]
    {:status  (:status r)
     :headers (into (sorted-map) (for [h told :let [v (get-in r [:headers h])] :when v] [h (without-nonce (str v) r)]))
     :body    (without-nonce (body-text r) r)}))

(defn- linked
  "The gallery's own addresses `html` names, the bump apart."
  [html]
  (->> (re-seq #"\s(?:href|src|hx-get)=\"(/[^\"#]*)" html)
       (map #(str/replace (second %) "&amp;" "&"))
       (remove #(or (re-find own-entry %) (str/starts-with? % "/sections-bump")))))

(defn- crawled
  "`{request answer}` of `uris` and of everything they link, each asked with `headers`."
  [handler uris headers]
  (loop [todo (into clojure.lang.PersistentQueue/EMPTY uris) seen {}]
    (if-let [uri (peek todo)]
      (let [request {:uri uri :headers headers}]
        (if (seen request)
          (recur (pop todo) seen)
          (let [a (answer handler request)]
            (recur (into (pop todo) (when (str/starts-with? (str (get-in a [:headers "Content-Type"])) "text/html") (linked (:body a))))
                   (assoc seen request a)))))
      seen)))

(defn answers
  "`{request answer}`: every page and what it links, in both languages; every page as a link
  of its own asks for it, by htmx; and the bump, from each page of its section."
  ([] (answers (gallery/handler)))
  ([handler]
   (let [by-htmx (fn [uri current] {:uri uri :headers {"hx-request" "true" "hx-request-type" "full" "hx-target" "main"
                                                       "hx-current-url" (str "http://localhost" current)}})
         asked   (concat (for [uri routes] (by-htmx uri uri))
                         (for [uri routes :when (str/starts-with? uri "/sections")] (by-htmx "/sections-bump?n=2" uri)))]
     (merge (crawled handler routes {"accept-language" "en"})
            (crawled handler routes {"accept-language" "es"})
            (into {} (map (juxt identity #(answer handler %))) asked)))))

(defn text
  "`answers` in one text, in an order of its own."
  [answers]
  (str/join "\n" (sort (for [[{:keys [uri headers]} {:keys [status body] :as a}] answers]
                         (str "== GET " uri " " (pr-str (into (sorted-map) headers)) "\n" status " " (pr-str (:headers a)) "\n" body)))))

(defn digest
  "The sha256 of `text`, in hexadecimal."
  [^String text]
  (apply str (map #(format "%02x" (bit-and % 0xff)) (.digest (MessageDigest/getInstance "SHA-256") (.getBytes text "UTF-8")))))

(def now
  "The digest of what this tree's gallery answers, once for the suite."
  (delay (digest (text (answers)))))

(defn -main [& [file]]
  (let [t (text (answers))]
    (when file (spit file t))
    (println (digest t))
    (shutdown-agents)))
