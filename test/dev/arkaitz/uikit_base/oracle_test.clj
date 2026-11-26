(ns dev.arkaitz.uikit-base.oracle-test
  "The oracle against published values, then the engine's own arithmetic against the oracle
  on every colour the corpus's palettes hold — so the oracle is anchored outside the code,
  and the code cannot drift from it unseen."
  (:require [clojure.test :refer [deftest is testing]]
            [dev.arkaitz.uikit-base.color :as c]
            [dev.arkaitz.uikit-base.corpus :as corpus]
            [dev.arkaitz.uikit-base.oracle :as o]))

(defn- close? [eps xs ys] (every? true? (map #(<= (Math/abs (- (double %1) (double %2))) eps) xs ys)))

(deftest the-oracle-answers-the-published-values
  (is (= 21.0 (o/contrast "#000000" "#ffffff")) "black on white is 21:1")
  (is (= 1.0 (o/contrast "#2563eb" [0x25 0x63 0xeb])) "a colour against itself is 1:1, either spelling")
  (is (and (>= (o/contrast "#ffffff" "#767676") 4.5) (< (o/contrast "#ffffff" "#777777") 4.5))
      "#767676 is the lightest grey of 4.5:1 on white, #777777 the first below it")
  ;; Ottosson's published values, six decimals.
  (doseq [[x lab] [["#ffffff" [1.0 0.0 0.0]]
                   ["#ff0000" [0.627955 0.224863 0.125846]]
                   ["#00ff00" [0.866440 -0.233888 0.179498]]
                   ["#0000ff" [0.452014 -0.032457 -0.311528]]]]
    (is (close? 1e-6 lab (o/oklab x)) (str x " " (o/oklab x))))
  (is (close? 1e-6 [(Math/sqrt (+ (* 0.627955 0.627955) (* 0.224863 0.224863) (* 0.125846 0.125846)))]
              [(o/delta-e "#000000" "#ff0000")])
      "ΔE from black is the length of the colour's OKLab vector"))

(deftest the-engines-contrast-and-oklab-agree-with-the-oracle-on-every-colour-the-corpus-holds
  (let [colours (distinct (for [[_ t] (concat @corpus/themes @corpus/option-themes) [_ pair] t h pair] h))
        off-ratio (for [h colours g ["#000000" "#ffffff" "#808080"]
                        :let [d (Math/abs (- (c/contrast (c/parse-hex h) (c/parse-hex g)) (o/contrast h g)))]
                        :when (> d 1e-9)] [h g d])
        off-lab (for [h colours :when (not (close? 1e-9 (o/oklab h) (c/srgb->oklab (c/parse-hex h))))] [h (o/oklab h) (c/srgb->oklab (c/parse-hex h))])]
    (is (< 1000 (count colours)) (str "witness: the corpus's distinct colours, " (count colours)))
    (is (= [] (take 5 off-ratio)) "the engine's WCAG ratio is the published one, to 1e-9")
    (is (= [] (take 5 off-lab)) "the engine's OKLab is Ottosson's, to 1e-9")))
