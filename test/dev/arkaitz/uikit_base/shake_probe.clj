(ns dev.arkaitz.uikit-base.shake-probe
  "The gallery, with one more answer for `test/browser/shake-check.mjs`: the kit's sheets
  cut to a set of classes the browser names. `clojure -M:shake-probe [port]`.

  `POST /__cut`, its body the classes to keep, one to a line, answers both sheets cut to
  exactly those classes and the ones the kit's script names — whole names, no prefixes, so
  the browser decides what is kept and the cut is judged on its own. `POST /__cut-sprite`,
  its body the icons to keep, one to a line, answers the sprite of SVG group icons.lucide —
  the kit's icons and the gallery's — cut by web-base to exactly those.

  With sections named after the port — `clojure -M:shake-probe 3017 toast tooltip`, or
  `core` for none — `/ui/ui.js` is the kit's script cut to them, as a release of a host
  that draws those components ships it, so test/browser/gallery-check.mjs can be run
  against a partial script."
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [dev.arkaitz.uikit-base.gallery :as gallery]
            [dev.arkaitz.uikit-base.shake :as shake]
            [dev.arkaitz.uikit-base.served-svg :as served]
            [dev.arkaitz.web-base.server :as server]
            [dev.arkaitz.web-base.svg :as svg]))

(defn- json-string
  "`s` as a JSON string: the sheets hold no control character but the ones escaped here."
  [^String s]
  (str "\"" (-> s (str/replace "\\" "\\\\") (str/replace "\"" "\\\"") (str/replace "\n" "\\n") (str/replace "\r" "\\r") (str/replace "\t" "\\t")) "\""))

(defn- cut-answer [request]
  (let [named (set (remove str/blank? (str/split-lines (slurp (:body request) :encoding "UTF-8"))))
        keep? (shake/keeper {:classes (into (shake/script-classes) named) :prefixes #{}})]
    {:status  200
     :headers {"Content-Type" "application/json; charset=utf-8" "Cache-Control" "no-store"}
     :body    (str "{" (str/join "," (for [sheet shake/sheets]
                                       (str (json-string sheet) ":"
                                            (json-string (shake/cut-css (slurp (io/resource (str "dev/arkaitz/uikit_base/public/" sheet)) :encoding "UTF-8")
                                                                        keep?)))))
                   "}")}))

(defn- sprite-answer [request]
  (let [named (set (remove str/blank? (str/split-lines (slurp (:body request) :encoding "UTF-8"))))]
    {:status  200
     :headers {"Content-Type" "image/svg+xml; charset=utf-8" "Cache-Control" "no-store"}
     :body    (svg/sprite (update (get (svg/groups served/roots) "icons.lucide") :symbols select-keys named))}))

(defn- script-answer [sections]
  {:status  200
   :headers {"Content-Type" "text/javascript; charset=utf-8" "Cache-Control" "no-store"}
   :body    (shake/cut-script (slurp (io/resource "dev/arkaitz/uikit_base/public/ui.js") :encoding "UTF-8") sections)})

(defn handler
  "The gallery and the cut; with `sections`, a set, the script cut to them too."
  ([] (handler nil))
  ([sections]
   (let [gallery (gallery/handler)]
     (fn [request]
       (cond (and (= :post (:request-method request)) (= "/__cut" (:uri request))) (cut-answer request)
             (and (= :post (:request-method request)) (= "/__cut-sprite" (:uri request))) (sprite-answer request)
             (and sections (= :get (:request-method request)) (= "/ui/ui.js" (:uri request))) (script-answer sections)
             :else (gallery request))))))

(defn -main [& [port & sections]]
  (let [sections       (when (seq sections) (set (remove #{"core"} sections)))
        {:keys [port]} (server/start (handler sections) {:port (if port (Long/parseLong port) 3017)})]
    (println (str "uikit-base shake probe on http://localhost:" port "/"
                  (when sections (str ", its script cut to core" (apply str (map #(str " + " %) (sort sections)))))))))
