(ns dev.arkaitz.uikit-base.native-test
  "The native-image metadata this jar ships, so a host's image serves the kit's stylesheet
  without being told its path. What only a build proves — that GraalVM reads it — the host
  template's native build does; this holds the globs to the files beside them, which is
  where they drift: a stylesheet added without its glob is a 404 in the binary alone."
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.test :refer [deftest is]]))

(def ^:private metadata-path "META-INF/native-image/dev.arkaitz/uikit-base/reachability-metadata.json")

(defn- globs
  "The resource globs of the metadata on the classpath, where a jar carries it."
  []
  (some->> (io/resource metadata-path) slurp (re-seq #"\"glob\"\s*:\s*\"([^\"]+)\"") (mapv second)))

(defn- glob->regex
  "GraalVM's resource glob: `**` crosses directories, `*` stays within one. Translated in
  one pass, so the `.*` of a `**` is never rewritten by the `*` rule."
  [glob]
  (re-pattern (str/replace (java.util.regex.Pattern/quote glob) #"\*\*|\*"
                           #(if (= "**" %) "\\E.*\\Q" "\\E[^/]*\\Q"))))

(defn- shipped
  "Every file under `dir` of resources/, which build.clj copies whole into the jar."
  [dir]
  (let [root (io/file "resources")]
    (->> (file-seq (io/file root dir))
         (filter #(.isFile ^java.io.File %))
         (mapv #(str/replace (str (.relativize (.toPath root) (.toPath ^java.io.File %))) "\\" "/")))))

(deftest glob-translation-crosses-directories-only-for-a-double-star
  (is (re-matches (glob->regex "a/**") "a/b/c.css") "** crosses directories")
  (is (not (re-matches (glob->regex "a/*") "a/b/c.css")) "* stays within one")
  (is (re-matches (glob->regex "a/*") "a/c.css") "and matches a file of that one")
  (is (not (re-matches (glob->regex "a/*.css") "a/cxcss")) "the rest of a glob is literal: a dot is a dot")
  (is (re-matches (glob->regex "a/**/*.css") "a/b/c/d.css") "both stars in one glob, each by its own rule"))

(deftest every-file-the-kit-serves-is-registered-for-a-native-image--and-nothing-else
  ;; Its SVGs under svg/ are sources, not files it serves: web-base's optimise! reads them at
  ;; build time and a release serves the sprite it writes, so an image needs none of them.
  (let [gs      (globs)
        all     (shipped "dev/arkaitz/uikit_base/public")
        source? #(str/starts-with? % "dev/arkaitz/uikit_base/public/svg/")
        files   (remove source? all)
        hit?    (fn [path] (some #(re-matches (glob->regex %) path) gs))
        ;; Every directory from public/ down to a shipped file's own.
        dirs    (->> all
                     (mapcat #(rest (take-while some? (iterate (fn [p] (.getParent (io/file p))) %))))
                     (map #(str/replace % "\\" "/"))
                     (filter #(str/starts-with? % "dev/arkaitz/uikit_base/public"))
                     distinct
                     sort)]
    (is (seq gs) (str "the metadata is on the classpath at " metadata-path))
    (is (= 4 (count files)) (str "witness: the files the kit serves, read from resources/ — its sheets and its script: " (vec files)))
    (is (= 9 (count (filter source? all))) (str "witness: and its SVG sources, eight icons and their licence: " (vec (filter source? all))))
    (is (= [] (remove hit? files)) "every file it serves is matched by a glob")
    (is (= [] (filter hit? (filter source? all))) "and no SVG source is: the image carries the sprite a release writes, not them")
    (is (= ["dev/arkaitz/uikit_base/public" "dev/arkaitz/uikit_base/public/svg"
            "dev/arkaitz/uikit_base/public/svg/icons" "dev/arkaitz/uikit_base/public/svg/icons/lucide"]
           dirs)
        "witness: the directories the kit ships under public/")
    (is (= [] (filter hit? dirs))
        "and no directory is matched: a registered directory is served as a listing of its names")
    (is (= [] (remove (fn [g] (some #(re-matches (glob->regex g) %) files)) gs))
        "no glob names something the kit does not serve")))
