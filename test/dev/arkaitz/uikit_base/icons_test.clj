(ns dev.arkaitz.uikit-base.icons-test
  "The icons the kit ships (since 0.12.0): Lucide's own files, copied by
  `dev.arkaitz.uikit-base.lucide` into `svg/icons/lucide/` of its assets, exactly the ones its
  components draw, with the release's licence. The digests are literals from `shasum` over
  the files the system's `tar` extracted from lucide-static 1.91.0, never from the code under
  test; the drawn set is what the cut derives from the components' own source."
  (:require [clojure.java.io :as io]
            [clojure.test :refer [deftest is]]
            [dev.arkaitz.uikit-base.shake :as shake]
            [dev.arkaitz.web-base.svg :as svg])
  (:import [java.nio.file Files]
           [java.security MessageDigest]
           [java.util HexFormat]))

(def ^:private dir "resources/dev/arkaitz/uikit_base/public/svg/icons/lucide")

(def ^:private released
  "`shasum -a 256` of each file as lucide-static 1.91.0 ships it under package/."
  {"LICENSE"            "b495047bd93a9b06913511076f504daba17d5bbeb3e0650f3bb53a4220329c57"
   "chevron-left.svg"   "c7445655e7f7017757edf9e357997f9a42e067954c5965c47b6931fcec0e2c32"
   "chevron-right.svg"  "f954a1fe5a82bc73d29025d7ce71b8efd42487d56677e6f8df0f568142edbbc7"
   "circle-check.svg"   "0ca3cb268387e7336801c087eba5cd884181f9ed4aa8554999239dfdd6ad6e6e"
   "circle-x.svg"       "3da8fc2b83920d930783a002afdcdf8155cc4a4116321fdb6702fe77c0fdee63"
   "info.svg"           "68746258096be340eb6dab92fab4c9d7de522833d7b21ccfb88cc9be286b4192"
   "menu.svg"           "ed56b24ed9d8d8c0c91555072532140af11e8695683c39acb407e765d4c27dd7"
   "triangle-alert.svg" "059a75b5e02503d7882f688d76354b502428a49766327e12127107ee17a4639b"
   "x.svg"              "507c3a08ce529c27b4deb0525d7f983690944153c7a042a8304a6c574f6902a7"})

(defn- sha256 [f]
  (.formatHex (HexFormat/of) (.digest (MessageDigest/getInstance "SHA-256") (Files/readAllBytes (.toPath (io/file f))))))

(deftest the-kit-ships-lucides-own-files-of-exactly-the-icons-it-draws
  (let [drawn (set (mapcat :svg (vals (shake/registry))))
        files (set (.list (io/file dir)))]
    (is (= 8 (count drawn)) (str "witness: the components draw eight icons: " (sort drawn)))
    (is (= (conj (set (for [k drawn] (str (name k) ".svg"))) "LICENSE") files)
        "an icon file for each icon a component draws, and the licence: none missing, none extra")
    (is (= #{"icons.lucide"} (set (map namespace drawn))) "every one of them in the group the copies are served as")
    (is (= released (into {} (for [f files] [f (sha256 (io/file dir f))])))
        "each byte for byte the release's, the licence too")))

(deftest web-base-serves-the-kits-icons-as-icons-under-lucides-licence
  (let [{:keys [symbols licenses]} (get (svg/groups [{:path "/ui/" :root "dev/arkaitz/uikit_base/public"}]) "icons.lucide")]
    (is (= (set (for [f (keys released) :when (not= "LICENSE" f)] (subs f 0 (- (count f) 4)))) (set (keys symbols)))
        "each file a symbol of icons.lucide, admitted by web-base as an icon")
    (is (= [(slurp (io/file dir "LICENSE") :encoding "UTF-8")] licenses) "and the licence the sprite carries is the release's")))
