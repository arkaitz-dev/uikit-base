(ns dev.arkaitz.uikit-base.shake-emitted-test
  "Every class a component writes is one its own entry of the registry keeps. The partition
  in shake_test asks only that SOME entry claims each class of kit.css; a host that calls one
  component keeps one entry, so this asks it of each: the gallery is rendered with every
  public component wrapped, and what each call wrote — beyond the classes it was handed — is
  held against that component's entry alone."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is]]
            [dev.arkaitz.uikit-base.gallery :as gallery]
            [dev.arkaitz.uikit-base.shake :as shake]
            [ring.mock.request :as mock]))

(defn- nodes [x] (tree-seq #(or (coll? %) (instance? java.util.Map$Entry %)) seq x))

(defn- class-names [c]
  (cond (nil? c) [] (string? c) (str/split (str/trim c) #"\s+") (keyword? c) [(name c)] (coll? c) (mapcat class-names c) :else [(str c)]))

(defn- written
  "The classes the Hiccup `h` carries: a tag's `.a.b` and every `:class`."
  [h]
  (set (mapcat (fn [n]
                 (cond (and (vector? n) (keyword? (first n)) (not (map-entry? n)))
                       (rest (str/split (first (str/split (name (first n)) #"#")) #"\."))
                       (and (map-entry? n) (#{:class "class"} (key n))) (class-names (val n))
                       :else nil))
               (nodes h))))

(defn- handed
  "The class names among a call's arguments: what the caller wrote, not the component."
  [args]
  (set (mapcat (fn [n] (cond (string? n) (str/split n #"[\s.]+") (keyword? n) (str/split (subs (str n) 1) #"[\s.#]+") :else nil))
               (nodes args))))

(def ^:private pages
  ["/" "/second" "/third" "/no-items" "/no-items/short" "/sections" "/sections/items/3" "/toasts" "/lists" "/cards" "/nav"
   "/aside" "/aside/two" "/aside/bare" "/aside/plain" "/aside/themed" "/aligned" "/aligned/tall" "/measure" "/measure/themed"])

(defn- drawn-svgs
  "The SVGs the Hiccup `h` draws, as the keywords that name them: `:<group>/<name>` for every
  `<use>` of a web-base sprite, `/wb/svg/<group>.svg#<name>`, it holds."
  [h]
  (set (keep (fn [n] (when (and (vector? n) (= :use (first n)) (map? (second n)))
                       (when-let [[_ group nm] (re-find #"/wb/svg/([a-z0-9.-]+?)(?:\.[0-9a-f]{8})?\.svg#(.+)$" (str (:href (second n))))]
                         (keyword group nm))))
             (nodes h))))

(defn- handed-svgs
  "The SVGs among a call's arguments: a `:<group>/<name>` keyword the caller named, or one it
  had already drawn and handed in — what the caller drew, not the component."
  [args]
  (into (drawn-svgs args) (filter #(and (keyword? %) (namespace %)) (nodes args))))

(defn- emitted-by-component
  "`{qualified-symbol #{…}}`: what each public component of the kit wrote of its own while
  the gallery's pages were rendered — its `ui-` classes, or with `:svg` the SVGs it drew."
  ([] (emitted-by-component :classes))
  ([what]
  (let [seen     (atom {})
        publics  (filter #(fn? @(val %)) (ns-publics 'dev.arkaitz.uikit-base))
        wrapped  (into {} (for [[sym v] publics
                                :let [f @v qualified (symbol "dev.arkaitz.uikit-base" (name sym))]]
                            [v (fn [& args]
                                 (let [result (apply f args)]
                                   (swap! seen update qualified (fnil into #{})
                                          (if (= :svg what)
                                            (remove (handed-svgs args) (drawn-svgs result))
                                            (remove (handed args) (filter #(str/starts-with? % "ui-") (written result)))))
                                   result))]))]
    (with-redefs-fn wrapped
      (fn []
        (let [handler (gallery/handler)]
          (doseq [page pages
                  :let [response (handler (mock/request :get page))]]
            (when-not (= 200 (:status response))
              (throw (ex-info (str "the gallery did not answer " page) {:status (:status response)})))
            ;; The body is rendered lazily by some pages: read it inside the redefinition.
            (doall (str (:body response)))))))
    @seen)))

(defn- not-kept
  "`[component class]` for every class a component wrote that `registry`'s entry for it does not keep."
  [emitted registry]
  (sort (for [[sym classes] emitted
              :let [keep? (if-let [entry (get registry sym)] (shake/keeper entry) (constantly false))]
              class classes :when (not (keep? class))]
          [sym class])))

(deftest every-class-a-component-writes-is-one-its-own-entry-keeps
  (let [emitted  (emitted-by-component)
        registry (shake/registry)]
    (is (< 40 (count emitted)) (str "witness: the gallery called the kit's components, " (count emitted)))
    (is (< 200 (count (set (mapcat val emitted)))) "witness: and they wrote the kit's classes")
    (is (contains? (get emitted 'dev.arkaitz.uikit-base/badge) "ui-badge--info") "witness: among them a class put together from an option")
    (is (= [] (not-kept emitted registry))
        "a class a component writes and its own entry does not keep is a rule cut from a host that calls only that component")
    ;; The gallery draws a badge of each of these four kinds, and a neutral one, which has no class of its kind.
    (is (= #{"ui-badge--danger" "ui-badge--info" "ui-badge--primary" "ui-badge--success"}
           (set (map second (filter #(= 'dev.arkaitz.uikit-base/badge (first %))
                                    (not-kept emitted (update registry 'dev.arkaitz.uikit-base/badge assoc :prefixes #{}))))))
        "witness: with badge's entry weakened, every badge kind the gallery drew is named — the comparison can fail")))

(deftest every-svg-a-component-draws-is-one-its-own-entry-keeps
  ;; `icon` and `svg` themselves net to nothing: every SVG they draw is the one their caller named.
  (let [emitted  (emitted-by-component :svg)
        registry (shake/registry)
        missing  (fn [registry] (sort (for [[sym svgs] emitted k svgs :when (not (contains? (:svg (get registry sym)) k))] [sym k])))]
    (is (= #{:icons.lucide/circle-check :icons.lucide/circle-x} (get emitted 'dev.arkaitz.uikit-base/notice))
        "witness: the gallery's notices drew the icons of their two kinds")
    (is (= #{:icons.lucide/chevron-left :icons.lucide/chevron-right} (get emitted 'dev.arkaitz.uikit-base/carousel)) "witness: its carousel drew both chevrons")
    (is (contains? (get emitted 'dev.arkaitz.uikit-base/navbar) :icons.lucide/menu) "witness: its navbar drew the menu")
    (is (contains? (get emitted 'dev.arkaitz.uikit-base/close-button) :icons.lucide/x) "witness: a close-button drew the x it was not handed")
    (is (= [#{} #{}] [(get emitted 'dev.arkaitz.uikit-base/icon) (get emitted 'dev.arkaitz.uikit-base/svg)])
        "witness: icon and svg drew, and drew only what they were handed")
    (is (= [] (missing registry))
        "an SVG a component draws and its own entry does not keep is a symbol cut from the sprite of a host that calls only that component")
    (is (= '[[dev.arkaitz.uikit-base/notice :icons.lucide/circle-check] [dev.arkaitz.uikit-base/notice :icons.lucide/circle-x]]
           (filter #(= 'dev.arkaitz.uikit-base/notice (first %)) (missing (assoc-in registry ['dev.arkaitz.uikit-base/notice :svg] #{}))))
        "witness: with notice's SVGs emptied, the two it drew are named — the comparison can fail")))
