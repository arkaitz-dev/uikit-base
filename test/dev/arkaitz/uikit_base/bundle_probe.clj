(ns dev.arkaitz.uikit-base.bundle-probe
  "The gallery served as a release serves it: every stylesheet it links joined in one bundle
  and every script in another, each with its integrity (web-base's `optimise!`, since
  0.31.0), so test/browser/gallery-check.mjs can be run against the bundles.
  `clojure -M:bundle-probe [port]`. The bundles are built when it starts, into a temporary
  directory put first on the context class path, and their manifest is printed."
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [dev.arkaitz.uikit-base.gallery :as gallery]
            [dev.arkaitz.uikit-base.web :as web]
            [dev.arkaitz.web-base :as wb]
            [dev.arkaitz.web-base.assets :as assets]
            [dev.arkaitz.web-base.optimise :as optimise]
            [dev.arkaitz.web-base.server :as server]
            [dev.arkaitz.web-base.shell :as shell]
            [dev.arkaitz.web-base.svg :as svg])
  (:import [java.io File]
           [java.net URL URLClassLoader]
           [java.nio.file Files]
           [java.nio.file.attribute FileAttribute]))

(defn build!
  "The gallery's bundles, built into `out`, and the sprite of each SVG group whole — the
  gallery draws the kit, not a host's cut of it: the manifest `optimise!` answers."
  [^File out]
  (let [{:keys [assets stylesheets scripts]} (wb/expand {:routes [] :plugins [(web/plugin)] :i18n {:default-locale :en}})
        roots (concat [assets/base-root] assets [{:path "/" :root "public"}])]
    (optimise/optimise! {:roots     roots
                         :classpath (str/split (System/getProperty "java.class.path") (re-pattern File/pathSeparator))
                         :out       out
                         :bundles   (shell/linked stylesheets scripts)
                         :svg       {:keep (set (for [[group {:keys [symbols]}] (svg/groups roots) n (keys symbols)] (keyword group n)))}})))

(defn -main [& [port]]
  (let [out      (.toFile (Files/createTempDirectory "uikit-bundle-probe" (make-array FileAttribute 0)))
        manifest (build! out)
        thread   (Thread/currentThread)]
    (.setContextClassLoader thread (URLClassLoader. (into-array URL [(.toURL (.toURI out))]) (.getContextClassLoader thread)))
    (let [{:keys [port]} (server/start (gallery/handler manifest) {:port (if port (Long/parseLong port) 3030)})]
      (prn manifest)
      (println (str "uikit-base bundle probe on http://localhost:" port "/")))))
