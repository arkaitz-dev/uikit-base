(ns build
  (:require [clojure.tools.build.api :as b]
            [deps-deploy.deps-deploy :as deploy*]
            [icons]
            [release]))

(def lib 'dev.arkaitz/uikit-base)
(def version "0.11.0")
(def url "https://github.com/arkaitz-dev/uikit-base")
(def class-dir "target/classes")
(def jar-file (format "target/%s-%s.jar" (name lib) version))
(def pom-file (format "%s/META-INF/maven/%s/%s/pom.xml" class-dir (namespace lib) (name lib)))
(def tag (str "v" version))

(defn- basis [] (b/create-basis {:project "deps.edn"}))

(defn clean [_]
  (b/delete {:path "target"}))

(defn icons
  "The icon sprite, generated from the pinned Lucide release — see the `icons` namespace."
  [opts]
  (icons/icons opts))

(defn jar
  "The library jar: src and resources (the kit's stylesheet, the default colours, the icon
  sprite this generates first, Lucide's licence and the native-image metadata). Tests,
  fixtures and the build never enter it."
  [_]
  (clean nil)
  (icons nil)
  (b/write-pom {:class-dir class-dir
                :lib       lib
                :version   version
                :basis     (basis)
                :src-dirs  ["src"]
                :scm       {:url                 url
                            :connection          (str "scm:git:" url ".git")
                            :developerConnection (str "scm:git:" url ".git")
                            :tag                 (str "v" version)}
                :pom-data  [[:description "A colour engine that derives an accessible palette, light and dark, from one brand colour, a CSS kit whose every rule a host can override, and Hiccup components for web-base hosts."]
                            [:url url]
                            [:licenses
                             [:license
                              [:name "MIT License"]
                              [:url "https://opensource.org/license/mit"]]]]})
  (b/copy-dir {:src-dirs ["src" "resources"] :target-dir class-dir})
  (b/jar {:class-dir class-dir :jar-file jar-file})
  (println "Built" jar-file))

(defn install
  "The jar into ~/.m2, for a consumer using :mvn/version on this machine."
  [_]
  (jar nil)
  (b/install {:basis     (basis)
              :lib       lib
              :version   version
              :jar-file  jar-file
              :class-dir class-dir})
  (println "Installed" lib version))

(defn deploy
  "The jar and its pom to Clojars, and the tag that says which commit it was.
  Credentials come from CLOJARS_USERNAME and CLOJARS_PASSWORD (a deploy token)
  in the environment.

  It refuses to publish from a state nobody could reproduce later — see
  `release/check-releasable!` — and tags **after** Clojars has accepted. Of the
  two ways to end up half done, that is the recoverable one: a tag left by a
  failed deploy would block the retry, while a publish without its tag is two
  commands away from fixed, and they are printed."
  [_]
  (release/check-releasable! nil tag)
  (jar nil)
  (deploy*/deploy {:installer      :remote
                   :artifact       jar-file
                   :pom-file       pom-file
                   :sign-releases? false})
  (let [message (str lib " " version)]
    (try
      (release/tag-release! nil tag message)
      (println "Deployed" lib version "and tagged" tag)
      (catch Exception e
        (println "⚠ Deployed" lib version "but the tag did not land:" (ex-message e))
        (println "  git tag -a" tag "-m" (pr-str message))
        (println "  git push origin" tag)
        (throw e)))))

(defn verify-release
  "After `deploy`: downloads this version from Clojars into target/verify-release, and
  holds the jar to the tag — see `release/verify-release!`."
  [_]
  (b/delete {:path "target/verify-release"})
  (println (release/verify-release! nil {:lib lib :version version :tag tag :local-dir "target/verify-release"
                                         :generated {"dev/arkaitz/uikit_base/public/icons.svg" icons/spec-file}})
           lib version))
