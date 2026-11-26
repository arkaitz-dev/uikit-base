(ns dev.arkaitz.uikit-base.corpus
  "The brands the palette's properties are held over, fixed and deterministic, so a red
  names a seed anyone can reproduce: basaku's golden seeds, a sweep of the hue circle at a
  dark and a light tone, and the seeds where an engine breaks first — the ends of the grey
  axis, the sRGB corners, the edges of the canvas's hue bands (brand.clj `cap-mult`) and
  each status family's own seed. `option-cases` are the colour options basaku's option
  goldens exercise. Each theme is generated once per test run and shared."
  (:require [clojure.edn :as edn]
            [clojure.java.io :as io]
            [dev.arkaitz.uikit-base.brand :as brand]
            [dev.arkaitz.uikit-base.color :as c]))

(defn- read-resource [f] (edn/read-string (slurp (io/file "test/resources" f))))

(def golden-seeds (vec (sort (keys (:seeds (read-resource "basaku-goldens.edn"))))))

(defn- at [l ch deg]
  (let [r (Math/toRadians (double deg))] (c/hex (c/rgb-at l ch [(Math/cos r) (Math/sin r)]))))

(def sweep-seeds
  "24 hues, 15° apart, at a tone that takes white ink and one that takes dark ink."
  (vec (for [l [0.45 0.70] deg (range 0 360 15)] (at l 0.12 deg))))

(def adversarial-seeds
  (vec (concat ["#000000" "#010101" "#808080" "#fefefe" "#ffffff"
                "#ff0000" "#00ff00" "#0000ff" "#ffff00" "#00ffff" "#ff00ff"
                ;; the status families' own light seeds (brand.clj `status-seeds`)
                "#15803d" "#dc2626" "#f59e0b" "#0e7490"]
               ;; either side of each canvas hue band's edge (brand.clj `cap-mult`)
               (for [edge [140 205 255 335] d [-1 1]] (at 0.55 0.12 (+ edge d))))))

(def seeds (vec (distinct (concat golden-seeds sweep-seeds adversarial-seeds))))

(def option-cases (mapv :opts (:cases (read-resource "basaku-option-goldens.edn"))))

(def themes
  "Every seed's theme with no options, by seed."
  (delay (into {} (pmap (fn [s] [s (brand/theme {:primary s})]) seeds))))

(def option-themes
  "Every option case with its theme, in the cases' order."
  (delay (vec (pmap (fn [o] [o (brand/theme o)]) option-cases))))
