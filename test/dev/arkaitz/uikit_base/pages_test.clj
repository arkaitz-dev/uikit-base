(ns dev.arkaitz.uikit-base.pages-test
  "Whether `pages/now`, which the four *_checks_test hold their records to, is a digest of what
  the gallery really answers: of every page, drawn and not failed, the same when nothing
  changed and another when a component draws otherwise."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is]]
            [dev.arkaitz.uikit-base :as ui]
            [dev.arkaitz.uikit-base.pages :as pages]))

(def ^:private seen (delay (pages/answers)))

(defn- of [uri headers] (get @seen {:uri uri :headers headers}))

(deftest every-page-of-the-gallery-is-digested--drawn-not-failed--in-both-languages-and-by-htmx
  (is (= (count (re-seq #"\{:get " (slurp "test/dev/arkaitz/uikit_base/gallery.clj"))) (inc (count pages/routes)))
      "every GET route of the gallery was read from its source, and the bump apart")
  (doseq [uri pages/routes, lang ["en" "es"]]
    (is (= 200 (:status (of uri {"accept-language" lang}))) (str uri " in " lang ": answered, not failed")))
  (is (str/includes? (:body (of "/" {"accept-language" "es"})) "<html lang=\"es\">") "witness: Spanish was asked for")
  (doseq [uri pages/routes]
    (is (= [200] (for [[{u :uri h :headers} a] @seen :when (and (= u uri) (h "hx-request"))] (:status a)))
        (str uri ": asked once by htmx, and answered")))
  (is (= {"/sections" 200 "/sections/items" 200 "/sections/items/3" 200 "/sections/docs" 200 "/sections/docs/a/b" 200 "/sections/docsx/1" 200}
         (into {} (for [[{:keys [uri headers]} a] @seen :when (str/starts-with? uri "/sections-bump")]
                    [(str/replace (headers "hx-current-url") "http://localhost" "") (:status a)])))
      "the bump, from each page of its section")
  (is (= #{"/open" "/closed" "/l" "/two"} (set (for [[{:keys [uri]} a] @seen :when (not= 200 (:status a))] uri)))
      "of what the pages link, only the addresses the gallery makes up are not found")
  (is (= #{"/wb/svg/icons.lucide.svg" "/wb/svg/scenes.svg"} (set (filter #(str/starts-with? % "/wb/") (map :uri (keys @seen)))))
      "the sprites the pages draw from are digested too"))

(deftest the-digest-is-the-same-when-nothing-changed--and-another-when-a-component-draws-otherwise
  (is (= (pages/text @seen) (pages/text (pages/answers))) "asked twice, the same answers: nothing new on each request is left in them")
  (is (= @pages/now (pages/digest (pages/text @seen))) "and the digest the records are held to is of them")
  (let [icon ui/icon
        drawn (with-redefs [ui/icon (fn [& args] (assoc-in (apply icon args) [1 :data-other] "x"))] (pages/answers))]
    (is (str/includes? (:body (get drawn {:uri "/" :headers {"accept-language" "en"}})) "data-other=\"x\"") "witness: the page drew the changed icon")
    (is (not= @pages/now (pages/digest (pages/text drawn))) "an icon with one attribute more is another digest")))
